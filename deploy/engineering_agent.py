"""Durable per-player engineering queue. Idle polling uses no API calls."""
from __future__ import annotations
import argparse
import contextlib
import datetime as dt
import json
import os
from pathlib import Path
import re
import sys
import time
import threading
import uuid

ROOT = Path(__file__).resolve().parents[1]
if __name__=="__main__":
    sys.path.insert(0,str(ROOT/"deploy"))
DEFAULT_CONFIG = ROOT / "deploy/cloud_engineering_config.json"
MAX_PARALLEL_REQUESTS = 20



def read_json(path):
    return json.loads(Path(path).read_text(encoding="utf-8-sig"))


def atomic_json(path, value):
    path = Path(path)
    path.parent.mkdir(parents=True, exist_ok=True)
    temp = path.with_name(path.name + "." + uuid.uuid4().hex + ".tmp")
    from engineering_file_limits import encode
    temp.write_text(encode(path,value), encoding="utf-8")
    os.replace(temp, path)


def utc():
    return dt.datetime.now(dt.timezone.utc).isoformat()


@contextlib.contextmanager
def exclusive(path):
    """OS lock, automatically released after crashes; lock files are not lock ownership."""
    path = Path(path)
    path.parent.mkdir(parents=True, exist_ok=True)
    with path.open("a+b") as handle:
        handle.seek(0, 2)
        if handle.tell() == 0:
            handle.write(b"0")
            handle.flush()
        handle.seek(0)
        try:
            if os.name == "nt":
                import msvcrt
                msvcrt.locking(handle.fileno(), msvcrt.LK_NBLCK, 1)
            else:
                import fcntl
                fcntl.flock(handle, fcntl.LOCK_EX | fcntl.LOCK_NB)
        except OSError as error:
            raise RuntimeError("Another queue worker holds the lock") from error
        try:
            yield
        finally:
            handle.seek(0)
            if os.name == "nt":
                msvcrt.locking(handle.fileno(), msvcrt.LK_UNLCK, 1)
            else:
                fcntl.flock(handle, fcntl.LOCK_UN)


class Worker:
    def __init__(self, config, runner=None):
        self.config = config
        self.workspace = Path(config["workspace"]).resolve()
        self.world = Path(config["world"]).resolve()
        self.engineering = self.world / "aicraft/engineering"
        self.queue = self.engineering / "requests"
        self.home = Path(config.get("state_directory", self.workspace / "build/engineering-agent")).resolve()
        self.home.mkdir(parents=True, exist_ok=True)
        self.state_path = self.home / "state.json"
        self.state = read_json(self.state_path) if self.state_path.exists() else {"requests": {}}
        self.activity_lock = threading.Lock()
        self.runner = runner or self.run_agent
        self.futures={}
        self.executor=None
        self.queue_cursor=""
        self.memory_gate = None
        admission = config.get("memory_admission", {})
        if admission.get("enabled"):
            from engineering_memory_gate import MemoryGate
            self.memory_gate = MemoryGate(admission, self.log)

    def parallel_limit(self):
        return max(1, min(MAX_PARALLEL_REQUESTS, int(self.config.get("parallel_players", 1))))


    def save(self):
        self.state['updated_at'] = utc()
        atomic_json(self.state_path, self.state)
        if self.state.get('worker_status') == 'watching':
            self.publish_activity()

    def publish_activity(self):
        from engineering_public_progress import progress
        with self.activity_lock:
            records = list(self.state['requests'].items())
            phases = {ident: row['phase'] for ident, row in records
                      if row['phase'] in ('claimed','running','stopping')}
            details = {ident: {'progress': progress(self.home/'jobs'/ident,phase,
                                                     self.workspace/'deploy/dynamic'/ident)}
                       for ident, phase in phases.items() if phase!='stopping'}
            atomic_json(self.engineering/'agent-status.json', {
                'schema_version':1, 'pid':os.getpid(), 'heartbeat_at':utc(),
                'worker_status':self.state.get('worker_status','stopped'),
                'phases':phases, 'details':details})
            try:
                from engineering_ui_history import publish
                publish(self.engineering,self.home,self.workspace,records,details)
            except Exception as error:
                self.log('ui_history_error',error=type(error).__name__)

    def log(self, kind, **fields):
        allowed_fields = {'request_id','error','phase'}
        if kind == 'memory_admission':
            allowed_fields.update({'reason','active','available_mib','service_free_mib','pressure_avg10'})
        entry = {k:v for k,v in fields.items() if k in allowed_fields}
        print(json.dumps({'at':utc(), 'event':kind, **entry}),flush=True)

    def validate(self, path, request):
        ident = request.get("request_id", "")
        if not re.fullmatch(r"[0-9a-f]{24}", ident):
            raise ValueError("Invalid request ID")
        if path.is_symlink() or path.resolve() != self.queue / (ident + ".json"):
            raise ValueError("Request filename mismatch")
        if Path(request["world_path"]).resolve() != self.world:
            raise ValueError("Request belongs to another world")
        if request.get("schema_version") != 1 or request.get("action") != "add_item_mechanic":
            raise ValueError("Unsupported engineering request")
        target = request.get("target_key") or ("generated:" + request["generated_item_id"]
                   if request.get("generated_item_id") else "item:" + request["item_registry_id"])
        return ident, target

    def claim(self, path):
        lock = path.with_suffix(".claim")
        try:
            fd = os.open(lock, os.O_CREAT | os.O_EXCL | os.O_WRONLY)
        except FileExistsError:
            return None
        os.close(fd)
        try:
            request = read_json(path)
            ident, target = self.validate(path, request)
            if request.get("status") != "pending" or ident in self.state["requests"]:
                return None
            if target.startswith("item:minecraft:") or str(request.get("item_registry_id", "")).startswith("minecraft:"):
                reason = "Ванильные предметы Minecraft изменять нельзя. Используй созданный в алхимическом столе предмет."
                request.update(status="rejected", rejection_reason=reason, rejected_at=utc())
                atomic_json(path, request)
                self.log("vanilla_item_rejected", request_id=ident, target_key=target)
                return None
            record = {"request_path": str(path), "target_key": target,
                      "phase": "claimed", "attempts": 0, "claimed_at": utc(),"requester_uuid":request.get("requester_uuid","unknown")}
            # Durable before mutation/dispatch: a crash cannot cause an automatic duplicate call.
            self.state["requests"][ident] = record
            self.save()
            request.update(status="processing", target_key=target, handler_id="local-engineering-agent", claimed_at=utc())
            request.update(visual_acceptance_mode='hybrid',reference_mode='offline')
            if self.config.get('test_environment',{}).get('mode')=='server_virtual_player':
                from virtual_test_controller import actor_uuid
                request['test_actor_uuid']=actor_uuid(ident)
            atomic_json(path, request)
            self.log("claimed", request_id=ident, phase="claimed")
            return ident
        finally:
            lock.unlink(missing_ok=True)


    def run_agent(self, ident, record):
        from engineering_api import run_job
        return run_job(self,ident,record)

    def dispatch(self, ident):
        record = self.state['requests'][ident]
        record.update(phase='running', attempts=record['attempts']+1)
        self.save()
        if self.executor:
            self.futures[ident] = self.executor.submit(self.runner, ident, dict(record))
        else:
            try:
                result = self.runner(ident,dict(record))
            except Exception as exc:
                self.finish_dispatch(ident,{},exc)
            else:
                self.finish_dispatch(ident,result)

    def collect_finished(self):
        for ident, future in list(self.futures.items()):
            if future.done():
                self.futures.pop(ident)
                error=future.exception()
                self.finish_dispatch(ident,{} if error else future.result(),error)

    def finish_dispatch(self, ident, result, failure=None):
        import engineering_safety as safety
        import engineering_stop
        import pool_client
        import build_dynamic_module as builder
        record=self.state['requests'][ident]
        path=Path(record['request_path'])
        phase='needs_attention'
        try:
            request=read_json(path)
            if self.validate(path,request)!=(ident,record['target_key']):
                raise ValueError('Target changed')
            if engineering_stop.requested(self.engineering,request) or isinstance(failure,engineering_stop.StopRequested):
                phase='stopping'
            elif request.get('status') not in ('processing','completed','pending'):
                phase='needs_attention'
            elif not failure and result.get('status')=='verified':
                manifest=result['manifest']
                receipt=read_json(result['receipt_path'])
                if (manifest['request_id']!=ident or manifest['target_key']!=record['target_key']
                        or receipt.get('status')!='loaded' or not builder.same_version(receipt,manifest)
                        or result.get('gameplay_verified') is not True):
                    raise ValueError('Missing release evidence')
                phase='verified'
                request.update(status='completed',completion_status='completed',completed_at=utc(),
                               verification_scope='server_gameplay',gameplay_status='passed',
                               visual_status='not_tested',client_input_status='not_tested',
                               minecraft_framebuffer_status='not_tested',
                               gameplay_report=result['gameplay_report'])
                atomic_json(path,request)
            elif request.get('status')!='completed':
                rejected=(isinstance(failure,(pool_client.Rejected,safety.SafetyError))
                          and not isinstance(failure,safety.SafetyUnavailable))
                if rejected or (not failure and result.get('status')=='rejected'):
                    phase='rejected'
                    reason=('Проверка безопасности не одобрила заявку или код.' if rejected else
                            result.get('summary') or 'Механика не подходит предмету. Уточни его свойства и желаемое действие.')
                    request.update(status=phase,rejection_reason=reason,rejected_at=utc())
                else:
                    request.update(status=phase,attention_reason='Не удалось подтвердить выпуск. Проверь API и отчёт испытаний.')
                atomic_json(path,request)
        except (KeyError,TypeError,ValueError,OSError) as exc:
            failure=exc
            phase='needs_attention'
        record.update(phase=phase,finished_at=utc())
        if failure:
            record['error']=type(failure).__name__
        self.log('finished',request_id=ident,phase=phase,error=record.get('error'))
        self.save()

    def requester(self, ident, record):
        if record.get('requester_uuid'):return record['requester_uuid']
        try:return read_json(Path(record['request_path'])).get('requester_uuid','unknown')
        except (OSError,ValueError):return 'unknown'

    def scan_once(self):
        self.collect_finished()
        from engineering_stop import poll
        poll(self)
        if (self.home/'stop.flag').exists():return
        limit = self.parallel_limit() if self.executor is not None else 1
        active=[(i,r) for i,r in self.state['requests'].items() if r['phase'] in ('running','claimed','stopping')]
        if len(active)>=limit:return
        owners={}
        for i,r in active:
            owner=self.requester(i,r);owners[owner]=owners.get(owner,0)+1
        per_player=max(1,min(2,int(self.config.get('parallel_per_player',2))))
        targets={r['target_key'] for _,r in active}
        candidates=[]
        for path in self.queue.glob('*.json'):
            try:
                if path.is_symlink() or path.stat().st_size>262144: continue
                req=read_json(path)
                if req.get('status')!='pending' or req.get('request_id') in self.state['requests']:continue
                ident,target=self.validate(path,req)
                owner=req.get('requester_uuid')
                if not isinstance(owner,str) or not isinstance(target,str):continue
                candidates.append((str(req.get('created_at',path.stat().st_mtime_ns)),ident,path,owner,target))
            except (ValueError,OSError,KeyError,TypeError,AttributeError):continue
        # Round robin between players; FIFO inside each player's queue.
        groups={}
        for entry in sorted(candidates):groups.setdefault(entry[3],[]).append(entry)
        order=sorted(groups)
        order=[p for p in order if p>self.queue_cursor]+[p for p in order if p<=self.queue_cursor]
        for owner in order:
            if len(active)>=limit:break
            if owners.get(owner,0)>=per_player:continue
            for _,ident,path,_,target in groups[owner]:
                if target in targets:continue
                queued=False
                for manifest in (self.engineering/'inbox').glob('*.json'):
                    try:
                        if read_json(manifest).get('target_key')==target:queued=True;break
                    except (OSError,ValueError):continue
                if queued:continue
                if self.memory_gate is not None and not self.memory_gate.allow(len(active)):
                    return  # Keep the request pending. No claim or paid work until memory recovers.
                ident=self.claim(path)
                if not ident:continue
                self.queue_cursor=owner
                if self.memory_gate is not None:self.memory_gate.started()
                self.dispatch(ident)
                active.append((ident,self.state['requests'][ident]));owners[owner]=owners.get(owner,0)+1;targets.add(target)
                break

    def run(self):
        with exclusive(self.home / "worker.lock"):
            for ident,record in list(self.state["requests"].items()):
                if record['phase'] in ('running','claimed'):
                    self.finish_dispatch(ident,{},InterruptedError())
            self.state.update(pid=os.getpid(), worker_status="watching", started_at=utc())
            self.save()
            limit = self.parallel_limit()
            if limit > 1:
                from concurrent.futures import ThreadPoolExecutor
                self.executor=ThreadPoolExecutor(max_workers=limit,thread_name_prefix='engineering-player')
            self.log("watcher_started", pid=os.getpid(), parallel_players=limit)
            heartbeat_stop = threading.Event()
            def heartbeat():
                while not heartbeat_stop.is_set():
                    try:
                        self.publish_activity()
                    except Exception:
                        pass
                    heartbeat_stop.wait(2)
            heartbeat_thread = threading.Thread(target=heartbeat, name="engineering-heartbeat", daemon=True)
            heartbeat_thread.start()
            try:
                while not (self.home / "stop.flag").exists():
                    try:
                        self.scan_once()
                    except Exception as error:
                        if self.state.get("last_scan_error") != type(error).__name__:
                            self.log("scan_error", error=type(error).__name__)
                            self.state["last_scan_error"] = type(error).__name__
                            self.save()
                    time.sleep(self.config.get("poll_seconds", 2))
            finally:
                if self.executor is not None:
                    self.executor.shutdown(wait=True)
                    self.collect_finished()
                heartbeat_stop.set()
                heartbeat_thread.join(timeout=3)
                self.state.update(worker_status="stopped", stopped_at=utc())
                self.save()
                self.publish_activity()
                self.log("watcher_stopped")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('action',choices=['run'])
    parser.add_argument('--config',type=Path,default=DEFAULT_CONFIG)
    args = parser.parse_args()
    config=read_json(args.config)
    if Path(config['workspace']).resolve()!=ROOT or not config['test_environment'].get('isolated_pool'):
        parser.error('Installed workspace and isolated pool required')
    if config.get('java_home'):
        os.environ['JAVA_HOME']=config['java_home']
    Worker(config).run()


if __name__=='__main__':
    main()
