"""Disposable server-only tests. A candidate never sees the controller's filesystem."""
from contextlib import contextmanager
import hashlib
import json
import os
from pathlib import Path
import pwd
import re
import stat
import subprocess
import time
import uuid

from virtual_test_controller import actor_uuid, validate_virtual_inputs, wait_gameplay, check_candidate_health, check_mining
from main_server_test_controller import quick_inputs, accepted_production_action

ROOT = Path('/var/lib/aicraft-nodes')
STATE = Path('/var/lib/aicraft-pool')
ENGINE = Path('/opt/aicraft-engineer')
JOBS = ENGINE/'build/engineering-agent/jobs'
LIVE = Path('/opt/minecraft-survival/world/aicraft/engineering')
GAME = Path('opt/minecraft-survival')
CONTROL = GAME/'world/aicraft/engineering'


@contextmanager
def parent(path, create=False):
    """Do not follow links even if an untrusted process swaps a parent concurrently."""
    path = Path(path)
    if not path.is_absolute() or '..' in path.parts or not path.name:
        raise ValueError('Unsafe path')
    flags = os.O_DIRECTORY | os.O_NOFOLLOW | os.O_RDONLY
    fd = os.open('/', flags)
    try:
        for part in path.parts[1:-1]:
            if create:
                try:
                    os.mkdir(part, mode=0o755, dir_fd=fd)
                except FileExistsError:
                    pass
            child = os.open(part, flags, dir_fd=fd)
            os.close(fd)
            fd = child
        yield fd, path.name
    finally:
        os.close(fd)


def bounded(path, limit=2_000_000, *, tail=False):
    with parent(path) as (fd, name):
        source = os.open(name, os.O_RDONLY | os.O_NOFOLLOW | os.O_NONBLOCK, dir_fd=fd)
    with os.fdopen(source, 'rb') as f:
        info = os.fstat(source)
        if not stat.S_ISREG(info.st_mode):
            raise ValueError('Not a regular file')
        if info.st_size > limit:
            if not tail:
                raise ValueError('File exceeds size limit')
            f.seek(-limit, os.SEEK_END)
        data = f.read(limit+1)
        if len(data)>limit:
            raise ValueError('File changed during read')
        return data


def read(path):
    try:
        return json.loads(bounded(path))
    except (FileNotFoundError, json.JSONDecodeError):
        return {}


def put(path, payload, account=None, mode=0o640):
    if not isinstance(payload,bytes):
        payload=json.dumps(payload,ensure_ascii=False).encode()
    with parent(path) as (fd,name):
        tmp = '.new-'+uuid.uuid4().hex
        with os.fdopen(os.open(tmp,os.O_WRONLY|os.O_CREAT|os.O_EXCL|os.O_NOFOLLOW,0o600,dir_fd=fd),'wb') as f:
            f.write(payload)
            f.flush()
            if account:
                user=pwd.getpwnam(account)
                os.fchown(f.fileno(),user.pw_uid,user.pw_gid)
            os.fchmod(f.fileno(),mode)
        os.replace(tmp,name,src_dir_fd=fd,dst_dir_fd=fd)


def base(node):
    if node not in ('a','b'):
        raise ValueError('Unknown node')
    return ROOT/node/'root'


def pid(node):
    base(node)
    return int(subprocess.check_output(['systemctl','show','--value','-p','MainPID','aicraft-node@'+node],timeout=5))


def heartbeat(node):
    # Minecraft truncates this file for each update. Do not flag a partial write as a dead JVM.
    for i in range(5):
        resp=read(base(node)/GAME/'fixture-server-ready.json')
        if resp.get('server_pid') and type(resp.get('tick')) is int:
            return resp['server_pid'],resp['tick']
        time.sleep(0.015)
    return None,None


def healthy(node):
    try:
        path=base(node)/GAME/'fixture-server-ready.json'
        with parent(path) as (fd,name):
            age=time.time()-os.stat(name,dir_fd=fd,follow_symlinks=False).st_mtime
        proc,tick=heartbeat(node)
        return age<12 and type(tick) is int and tick>0 and bool(proc) and pid(node)==proc
    except (OSError,ValueError,TypeError,subprocess.SubprocessError):
        return False


def reset(node):
    base(node)
    subprocess.run(['systemctl','restart','aicraft-node@'+node],check=True,timeout=40)
    end=time.monotonic()+95
    while time.monotonic()<end:
        if healthy(node):
            proc,tick=heartbeat(node)
            time.sleep(1.3)
            new_proc,new_tick=heartbeat(node)
            if proc==new_proc and new_tick and new_tick>tick:
                return
        time.sleep(1)
    raise TimeoutError('No advancing game clock after clean restart')


def diagnose(node,folder):
    messages=[]
    try:
        journal=subprocess.check_output(['journalctl','--no-pager','-q','-u','aicraft-node@'+node,
            '-n','100','-o','cat','--output-fields=MESSAGE'],timeout=4)
        text=journal[-16000:].decode(errors='replace')
        messages.extend(l[:320] for l in text.splitlines() if re.search(
            r'Exception|Error|aicraft\.dynamic\.|OutOfMemory|watchdog|Main process exited|oom-kill|Failed with result',l,re.I))
    except (OSError,subprocess.SubprocessError):
        pass
    try:
        log=bounded(base(node)/GAME/'logs/latest.log',48000,tail=True)
        (folder/'node-tail.log').write_bytes(log)
        messages.extend(l[:320] for l in log.decode(errors='replace').splitlines()
                        if re.search(r'Caused by:|aicraft\.dynamic\.|OutOfMemoryError|Exception:',l))
    except (OSError,ValueError):
        pass
    return ' '.join(dict.fromkeys(l for l in messages[-8:] if 'UnknownHostException' not in l
        and 'Yggdrasil' not in l and 'minecraftservices.com' not in l and 'local host name' not in l))[:1200]


def require_loaded(receipt, manifest, proc):
    """A load receipt from a different run, actor or restarted JVM is not usable."""
    required = ('request_id', 'test_run_id', 'target_key', 'version', 'sha256',
                'entry_class', 'test_player_uuid')
    if (not isinstance(receipt, dict) or receipt.get('status') != 'loaded'
            or receipt.get('server_pid') != proc
            or any(not manifest.get(k) or receipt.get(k) != manifest[k] for k in required)):
        raise ValueError('Missing or mismatched isolated module load receipt')


def run(node,data):
    import engineering_prd as prd
    from engineering_acceptance import effective_report,validate_coverage
    from engineering_stop import require_running
    root=base(node)
    user='aicraft-node-'+node
    actor=actor_uuid(data['request_id'])
    mc=root/GAME
    eng=root/CONTROL
    ident=data['request_id']
    version=data['version']
    digest=data['jar_sha256']
    request=data['_request']
    key=data['_pool_target']
    runid=uuid.uuid4().hex
    folder=STATE/'runs'/runid
    job=folder/'job'
    job.mkdir(parents=True,mode=0o700)
    local=root/JOBS.relative_to('/')/ident
    with parent(local) as (fd,name):
        os.mkdir(name,0o700,dir_fd=fd)
        u=pwd.getpwnam(user)
        os.chown(name,u.pw_uid,u.pw_gid,dir_fd=fd,follow_symlinks=False)
    for name,payload in data['_inputs'].items():
        put(job/name,payload)
        put(local/name,payload,user)
    start=time.monotonic()
    proc=pid(node)
    result=dict(run_id=runid,request_id=ident,version=version,jar_sha256=digest,server_pid=proc,
                test_actor_uuid=actor,test_slot=0 if node=='a' else 1,environment_mode='server_virtual_player',
                isolated_node=node,adapter_policy='owner-client-frames-v1',status='failed',visual_status='not_tested',
                client_input_status='not_tested',test_stage=data.get('test_stage','full'))
    recipe=validate_virtual_inputs(quick_inputs(read(job/'quick-input.json') or [{'tick':10,'keys':['use'],'hold_ticks':1}]))
    plan=dict(main_server=True,virtual_player=True,run_id=runid,request_id=ident,version=version,
              player_uuid=actor,item_snbt=request['item_snbt'],allow_action=False,spawn_x=1000000,
              spawn_y=200,spawn_z=1000000,target_key=key,quick_inputs=recipe)
    path=mc/'fixture-plans'/(actor+'.json')
    manifest=dict(api_version=1,request_id=ident,target_key=key,module_id=hashlib.sha256(key.encode()).hexdigest()[:24],
                  version=version,action='load',entry_class=data['entry'],sha256=digest,jar=digest+'.jar',
                  test_player_uuid=actor,requester_uuid=actor,test_run_id=runid)
    report='gameplay-'+version+'.json'
    loaded=False
    def wait(fn,seconds,stage):
        end=min(time.monotonic()+seconds,data['_deadline'])
        while time.monotonic()<end:
            require_running(LIVE,request)
            if not healthy(node) or pid(node)!=proc:
                raise RuntimeError('Test JVM stopped, restarted or stopped ticking at '+stage)
            value=fn()
            if value:
                return value
            time.sleep(0.35)
        raise TimeoutError(stage+' timed out')
    def events():
        try:
            lines=bounded(mc/'fixture-server-events.jsonl',512000,tail=True).splitlines()
        except FileNotFoundError:
            return []
        found=[]
        for line in lines:
            try: row=json.loads(line)
            except ValueError: continue
            if isinstance(row,dict) and row.get('run_id')==runid:
                found.append((row.get('stage'),row.get('tick')))
        return found
    def outcome():
        check_candidate_health(eng,manifest,proc,read)
        diag=read(local/'test-diagnostics.json')
        if diag.get('failures'):
            raise ValueError('Server predicate failed: '+str(diag['failures'])[:850])
        return read(local/report)
    try:
        require_running(LIVE,request)
        put(eng/'requests'/(ident+'.json'),request,user)
        put(eng/'modules'/manifest['jar'],data['_bytes'],user)
        put(folder/'input-plan.json',plan)
        put(path,plan,user)
        wait(lambda:any(s=='equipped' for s,_ in events()),40,'virtual actor equipment')
        data['_pool_before_load'](runid)
        loaded=True
        put(eng/'inbox'/(runid+'.json'),manifest,user)
        receipt=wait(lambda:read(eng/'responses'/(runid+'.json')),18,'isolated module load')
        require_loaded(receipt,manifest,proc)
        plan['allow_action']=True
        put(path,plan,user)
        phase={}
        result['phases']=[phase]
        gameplay=wait_gameplay(outcome,wait,recipe,data['_settings'],phase,lambda:heartbeat(node)[1],events)
        if gameplay.get('target_key')!=key or gameplay.get('status')!='passed' or not accepted_production_action(gameplay,ident,version,digest,proc):
            raise ValueError('Missing successful handler execution for this version: '+str(gameplay.get('error'))[:600])
        check_mining(recipe,phase,gameplay,digest)
        put(job/report,gameplay)
        subject={**request,'test_actor_uuid':actor}
        effective=effective_report(subject,gameplay,job)
        validate_coverage(subject,effective,job,dict(request_id=ident,target_key=key,version=version,sha256=digest,server_pid=proc),structural_only=True)
        prd.check_criteria(job,subject,effective,structural_only=True)
        check_candidate_health(eng,manifest,proc,read)
        require_running(LIVE,request)
        result.update(status='passed',production_action_observed=True,gameplay_report=str(job/report))
    except Exception as exc:
        result['error']=type(exc).__name__+': '+str(exc)[:970]
        if not healthy(node) or pid(node)!=proc:
            result['pool_failure']='crash' if loaded else 'infrastructure'
        elif not loaded and isinstance(exc,TimeoutError):
            result['pool_failure']='infrastructure'
        elif loaded and isinstance(exc,TimeoutError) and not heartbeat(node)[1]:
            result['pool_failure']='crash'
        result['error']+=' | untrusted node diagnostic: '+diagnose(node,folder)
    result['elapsed_seconds']=round(time.monotonic()-start,3)
    put(folder/'raw-result.json',result)
    return result
