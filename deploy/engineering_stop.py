"""Owner-bound cooperative stop. Publication is blocked before runtime cleanup."""
import json
from pathlib import Path

class StopRequested(RuntimeError):pass

def requested(engineering,request):
    path=Path(engineering)/'stop-requests'/(request['request_id']+'.json')
    try:
        if path.stat().st_size>4096:return False
        value=json.loads(path.read_text(encoding='utf-8'))
        return value.get('request_id')==request['request_id'] and value.get('requester_uuid')==request.get('requester_uuid')
    except (OSError,ValueError):return False

def require_running(engineering,request):
    if requested(engineering,request):raise StopRequested('Owner requested safe stop; preserve published artifact, finish cleanup, do not start another candidate')

def poll(worker):
    from engineering_agent import read_json,atomic_json,utc
    terminal={'verified','completed','completed_partial','cancelled','rejected','needs_attention','failed'}
    folder=worker.engineering/'stop-requests'
    changed=False
    for marker in folder.glob('*.json'):
        ident=marker.stem
        import re
        if not re.fullmatch('[0-9a-f]{24}',ident):continue
        path=worker.queue/(ident+'.json')
        try:request=read_json(path)
        except (OSError,ValueError):continue
        if not requested(worker.engineering,request):continue
        record=worker.state['requests'].get(ident)
        if record and record.get('phase') in terminal:continue
        if not record:
            if request.get('status') in terminal:continue
            record={'request_path':str(path),'target_key':request.get('target_key'),'item_name':request.get('item_name'),'requester_uuid':request.get('requester_uuid')}
            worker.state['requests'][ident]=record
        changed=True
        record.setdefault('stop_requested_at',utc());record.update(phase='stopping',wait_reason='Stopping agent and cleaning up isolated test')
        request['status']='stopping';atomic_json(path,request)
        if ident in worker.futures:continue
        active=False
        for p in (worker.engineering/'test-active').glob('*.json'):
            try:
                if read_json(p).get('request_id')==ident:active=True;break
            except (OSError,ValueError):active=True;break
        if active:continue
        from virtual_test_controller import actor_uuid
        plan=worker.world.parent/'fixture-plans'/(actor_uuid(ident)+'.json')
        if plan.exists():continue
        record.update(phase='cancelled',finished_at=utc(),stop_reason_code='player_stop',error='Stopped by owner; installed working version preserved.')
        for k in ('agent_pid','waiting_for','wait_reason','continuation_token','continuation_requested_at'):record.pop(k,None)
        request.update(status='cancelled',operator_cancelled=True,completion_summary=record['error'])
        request.pop('continuation_token',None);atomic_json(path,request)
    if changed:worker.save()
