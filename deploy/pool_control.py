"""Trusted test controller. The live world only receives signed, tested artifacts."""
import base64
import hashlib
import hmac
import io
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import tempfile
import threading
import time
import uuid
import zipfile
from http.server import BaseHTTPRequestHandler,ThreadingHTTPServer

if __name__=='__main__':
    sys.path.insert(0,str(Path(__file__).resolve().parent))

import engineering_safety as safety
import engineering_lighting
import engineering_openai as provider
import isolated_virtual_runner as runner
from isolated_virtual_runner import ENGINE, STATE, LIVE, JOBS, read, put, bounded, parent
from engineering_stop import require_running
from engineering_test_contract import require_ready
from main_server_test_controller import archive
import virtual_pool as pool

APP=Path('/opt/aicraft-pool')
POOL=STATE/'queue'
APPROVALS=Path('/var/lib/aicraft-approvals')
POLICY=APP/'controller.json'
_locks=[threading.RLock() for _ in range(64)]
_reviews=threading.BoundedSemaphore(2)
_publish=threading.RLock()


def key_for_manifest(manifest):
    fields=[manifest['sha256'],manifest['target_key'],manifest['entry_class'],manifest.get('client_entry_class') or '']
    if any(not isinstance(v,str) or any(c in v for c in '\r\n\0') for v in fields):
        raise ValueError('Unsafe module identity')
    if not re.fullmatch('[a-f0-9]{64}',fields[0]):
        raise ValueError('Invalid module digest')
    return ('AICRAFT-RELEASE-V1\n'+'\n'.join(fields)+'\n').encode()


def sign(manifest):
    from cryptography.hazmat.primitives.asymmetric.ed25519 import Ed25519PrivateKey
    from cryptography.hazmat.primitives.serialization import load_der_public_key
    message=key_for_manifest(manifest)
    key=Ed25519PrivateKey.from_private_bytes(bounded(STATE/'release.key',32))
    filename=APPROVALS/(manifest['sha256']+'.sig')
    signature=key.sign(message)
    public=load_der_public_key(bounded(APPROVALS/'public.der',256))
    public.verify(signature,message)
    if filename.exists():
        if bounded(filename,64)!=signature:
            raise ValueError('Digest already approved for a different entry or target')
    else:
        put(filename,signature,mode=0o644)


def validate_request(ident):
    if not isinstance(ident,str) or not re.fullmatch('[a-f0-9]{24}',ident):
        raise ValueError('Invalid request ID')
    req=read(LIVE/'requests'/(ident+'.json'))
    if not req or req.get('request_id')!=ident or req.get('world_path')!=str(LIVE.parents[1]):
        raise ValueError('Not a production request')
    if str(uuid.UUID(req['requester_uuid']))!=req['requester_uuid']:
        raise ValueError('Missing requester')
    if req.get('status') not in ('processing','pending','testing','in_progress'):
        raise ValueError('Request is no longer active')
    if not req.get('target_key') or str(req['target_key']).startswith('item:minecraft:'):
        raise ValueError('Invalid mechanic target')
    require_running(LIVE,req)
    return req


def source_snapshot(ident):
    folder=ENGINE/'deploy/dynamic'/ident
    with parent(folder/'source.java') as (fd,_):
        names=[s for s in os.listdir(fd) if s.endswith('.java')]
    if not names or len(names)>128 or any(not re.fullmatch(r'[A-Za-z_$][A-Za-z0-9_$]{0,120}\.java',s) for s in names):
        raise safety.SafetyError('Invalid Java snapshot')
    total=0
    sources={}
    for name in sorted(names):
        data=bounded(folder/name,safety.MAX_SOURCE-total)
        total+=len(data)
        sources[name]=data
    return sources


def fingerprint(content):
    h=hashlib.sha256()
    with zipfile.ZipFile(io.BytesIO(content)) as z:
        for info in sorted(z.infolist(),key=lambda i:i.filename):
            if info.filename.endswith('.class'):
                h.update(info.filename.encode()+b'\0'+hashlib.sha256(z.read(info)).digest())
    return h.hexdigest()


def review(config,req,content=None,sources=None):
    if content is None:
        identity=safety.inspect_request(req)
    else:
        with tempfile.TemporaryDirectory(dir=STATE) as folder:
            for name,b in sources.items():
                (Path(folder)/name).write_bytes(b)
            identity=safety.inspect_candidate(config,req,content,Path(folder))
        # Both /run and /publish, including cached approvals. Only the proposed
        # snapshot is in scope. Never regrade installed modules or stored grants.
        engineering_lighting.check_lighting(sources,content)
    identity.update(model=config.get('safety_model') or config['model'],effort=config['safety_reasoning_effort'])
    if '_profile_revision' in config:
        identity['profile_revision']=config['_profile_revision']
    # Two providers can expose the same model ID. Never reuse their verdicts
    # across gateways, even for an operator-supplied static configuration.
    endpoint={field:config.get(field) for field in ('api_base','api_protocol','chat_format','chat_thinking')}
    digest=hashlib.sha256(json.dumps([identity,endpoint],sort_keys=True).encode()).hexdigest()
    cache=STATE/'verdicts'/(digest+'.json')
    with _locks[int(digest[:2],16)%len(_locks)]:
        verdict=read(cache)
        if not verdict:
            message={'config':config,'request':req}
            if content is not None:
                message.update(jar=base64.b64encode(content).decode(),
                               sources={k:base64.b64encode(v).decode() for k,v in sources.items()})
            try:
                with _reviews:
                    result=subprocess.run(['/usr/sbin/runuser','-u','aicraft-engineer','--','/usr/bin/python3',
                        '-I','-B',str(APP/'lib/pool_security_worker.py')],input=json.dumps(message).encode(),
                        stdout=subprocess.PIPE,stderr=subprocess.DEVNULL,check=True,timeout=240,cwd='/',
                        env={'PATH':'/usr/bin:/bin','LANG':'C.UTF-8','AICRAFT_METER_SPOOL':'/var/lib/aicraft-meter',
                             'RAYON_NUM_THREADS':'2','TOKIO_WORKER_THREADS':'2'})
                verdict=json.loads(result.stdout)
            except (OSError,subprocess.SubprocessError,ValueError) as exc:
                raise safety.SafetyUnavailable('Reviewer unavailable') from exc
            if verdict.get('unavailable'):
                raise safety.SafetyUnavailable('Independent review unavailable')
            # Keep refusals too. Resubmitting identical code cannot roll the safety decision again.
            if verdict.get('approved') is False or all(verdict.get(k)==v for k,v in identity.items()):
                put(cache,verdict,mode=0o600)
        if verdict.get('approved') is not True:
            raise safety.SafetyError(str(verdict.get('error','No approval'))[:200])
        if any(verdict.get(k)!=v for k,v in identity.items()):
            raise safety.SafetyError('Approval identity mismatch')
    return digest


def inputs_for(req):
    job=JOBS/req['request_id']
    files={}
    for name in ('prd.json','test-contract.json','quick-spec.json','quick-input.json','adapter-contract.json'):
        try:
            files[name]=bounded(job/name)
        except FileNotFoundError:
            pass
    with tempfile.TemporaryDirectory(dir=STATE) as tmp:
        for name,data in files.items():
            (Path(tmp)/name).write_bytes(data)
        require_ready(Path(tmp),req)
    return files


def proposal(req,data):
    version=data['version']
    if not re.fullmatch('[a-zA-Z0-9._-]{1,80}',version):
        raise ValueError('Invalid version')
    jar=Path(data['jar_path'])
    if not jar.is_relative_to(ENGINE/'build/dynamic-modules') or '..' in jar.parts or jar.suffix!='.jar':
        raise ValueError('Expected compiled job artifact')
    content=bounded(jar,safety.MAX_JAR)
    digest=hashlib.sha256(content).hexdigest()
    if digest!=data['jar_sha256']:
        raise ValueError('Changed JAR')
    target=req['target_key']
    result=dict(api_version=1,request_id=req['request_id'],target_key=target,version=version,
                module_id=hashlib.sha256(target.encode()).hexdigest()[:24],action='load',
                entry_class=data['entry'],jar=digest+'.jar',sha256=digest)
    if data.get('client_entry'):
        result['client_entry_class']=data['client_entry']
    for key in ('entry_class','client_entry_class'):
        if key in result and not re.fullmatch(r'aicraft\.dynamic\.[A-Za-z_$][A-Za-z0-9_$]{0,120}',result[key]):
            raise ValueError('Invalid module entry')
    return result,content


def validate(config,req,data):
    manifest,content=proposal(req,data)
    digest=manifest['sha256']
    ident=req['request_id']
    stage=data.get('test_stage','full')
    if stage not in ('critical','full'):
        raise ValueError('Invalid stage')
    inputs=inputs_for(req)
    request_approval=review(config,req)
    sources=source_snapshot(ident)
    code_approval=review(config,req,content,sources)
    fp=fingerprint(content)
    if pool.is_quarantined(POOL,digest,fp):
        raise ValueError('[candidate_crash] Quarantined build. Repair the code before resubmission.')
    if shutil.disk_usage(STATE).free<512*1024*1024:
        raise RuntimeError('[fixture] Insufficient evidence storage')
    data={k:data[k] for k in ('request_id','version','jar_sha256','entry','client_entry') if k in data}
    data.update(test_stage=stage,_request=req,_bytes=content,_inputs=inputs,_settings=config['bounded_testing'],
                _pool_target=req['target_key'],_pool_fingerprint=fp,_pool_first=stage=='critical',
                _deadline=time.monotonic()+850)
    # Even a fast draft runs all server predicates. Client validation remains post-delivery.
    result=pool.dispatch(data,POOL,runner.run,runner.healthy,runner.reset)
    if result.get('status')!='passed':
        return result
    run=result['run_id']
    folder=STATE/'runs'/run
    if pool.is_quarantined(POOL,digest,fp) or read(folder/'raw-result.json').get('status')!='passed':
        raise ValueError('Stale result or quarantined candidate')
    approved=dict(manifest=manifest,run_id=run,fingerprint=fp,request_approval=request_approval,
                  code_approval=code_approval,stamp=int(time.time()),stage=stage)
    result['isolation_policy']='node-pair-v1'
    with _publish:
        if validate_request(ident)['target_key']!=manifest['target_key']:
            raise ValueError('Target changed during test')
        result=archive(folder,result)
        # Only bounded server-generated evidence is exported to the worker.
        path='gameplay-'+manifest['version']+'.json'
        put(JOBS/ident/path,bounded(Path(result['gameplay_report'])),'aicraft-engineer',0o660)
        grant=STATE/'grants'/ident/digest
        grant.mkdir(parents=True,exist_ok=True)
        put(grant/'tested.jar',content,mode=0o600)
        put(grant/'grant.json',approved,mode=0o600)
        put(grant.parent/'latest.json',{'digest':digest,'run_id':run},mode=0o600)
    return result


def publish(config,req,data):
    ident=req['request_id']
    manifest=data['manifest']
    digest=manifest['sha256']
    key_for_manifest(manifest)
    name=data['name']
    if not re.fullmatch(r'(?:[a-f0-9]{32}|redeliver-[0-9a-f]{24}-[0-9]{1,15})\.json',name):
        raise ValueError('Invalid delivery nonce')
    grant=STATE/'grants'/ident/digest
    with _publish:
        approval=read(grant/'grant.json')
        if (approval.get('manifest')!=manifest or req['target_key']!=manifest['target_key']
                or approval.get('stamp',0)<time.time()-86400):
            raise ValueError('A successful isolated test of this exact build is required')
        if pool.is_quarantined(POOL,digest,approval['fingerprint']):
            raise ValueError('Quarantined module')
        content=bounded(grant/'tested.jar',safety.MAX_JAR)
        if hashlib.sha256(content).hexdigest()!=digest:
            raise ValueError('Artifact verification failed')
        if review(config,req)!=approval['request_approval'] or review(config,req,content,source_snapshot(ident))!=approval['code_approval']:
            raise ValueError('Request or sources changed after test')
        if read(grant.parent/'latest.json')!={'digest':digest,'run_id':approval['run_id']}:
            raise ValueError('Superseded approval')
        if safety.inspect_request(validate_request(ident))!=safety.inspect_request(req):
            raise ValueError('Request changed during publication')
        with pool.release_guard(POOL,digest,approval['fingerprint']):
            require_running(LIVE,req)
            sign(manifest)
            put(LIVE/'modules'/manifest['jar'],content,'minecraft-survival')
            put(LIVE/'inbox'/name,manifest,'minecraft-survival')
            put(grant/'publication.json',dict(run_id=approval['run_id'],name=name,stamp=int(time.time())),mode=0o600)
    return {'status':'queued'}


def handle(action,data):
    config=read(POLICY)
    config['safety_trusted_classes']=read(APP/'pins.json')
    ident=(data.get('manifest') or {}).get('request_id') if action=='publish' else data.get('request_id')
    req=validate_request(ident)
    try:
        config=provider.active_config(config)
    except (provider.ProviderError,OSError,KeyError,ValueError,TypeError) as exc:
        raise safety.SafetyUnavailable('No active review profile') from exc
    if action=='check':
        review(config,req)
        return {'status':'approved','request_sha256':safety.inspect_request(req)['request_sha256']}
    if action=='run':
        return validate(config,req,data)
    if action=='publish':
        return publish(config,req,data)
    raise ValueError('Unknown action')


class Handler(BaseHTTPRequestHandler):
    def log_message(self,*args):
        pass

    def reply(self,status,result):
        body=json.dumps(result).encode()
        self.send_response(status)
        self.send_header('Content-Type','application/json')
        self.send_header('Content-Length',str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def do_POST(self):
        self.connection.settimeout(15)
        token=bounded(ENGINE/'build/test-environment-token.txt',512).decode().strip()
        if not token or not hmac.compare_digest(self.headers.get('Authorization',''),'Bearer '+token):
            return self.reply(401,{})
        if self.path not in ('/check','/run','/publish'):
            return self.reply(404,{})
        try:
            length=int(self.headers.get('Content-Length','0'))
            if not 0<length<16000:
                return self.reply(413,{})
            data=json.loads(self.rfile.read(length))
            result=handle(self.path[1:],data)
        except safety.SafetyUnavailable:
            result=dict(status='failed',unavailable=True,error='[fixture] Safety reviewer unavailable. No release.')
        except safety.SafetyError as e:
            result=dict(status='failed',error='[safety] '+str(e)[:250])
        except (ValueError,TypeError,KeyError,RuntimeError) as e:
            result=dict(status='failed',error=str(e)[:600])
        except Exception as e:
            print('POOL_FAILURE',self.path,type(e).__name__,flush=True)
            result=dict(status='failed',unavailable=True,error='[fixture] Test controller failure: '+type(e).__name__)
        self.reply(200,result)


def watchdog():
    while True:
        try:
            pool.maintain(POOL,runner.healthy,runner.reset)
        except Exception as exc:
            print('POOL_RECOVERY_ERROR',type(exc).__name__,flush=True)
        time.sleep(8)


if __name__=='__main__':
    for directory in (STATE/'runs',STATE/'grants',STATE/'verdicts',POOL):
        directory.mkdir(exist_ok=True,mode=0o700)
    server=ThreadingHTTPServer(('127.0.0.1',18086),Handler)
    threading.Thread(target=watchdog,daemon=True).start()
    server.serve_forever()
