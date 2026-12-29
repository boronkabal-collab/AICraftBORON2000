"""Server-only execution. Never asserts client/render verification."""
import hashlib,json,math,time,uuid

def actor_uuid(request_id):
 return str(uuid.UUID(bytes=hashlib.md5(('AICraftVirtual:'+request_id).encode()).digest(),version=3))

def validate_virtual_inputs(recipe):
 from main_server_test_controller import quick_inputs
 for step in quick_inputs(recipe):
  keys = step['keys']
  if any(k not in ('use','attack','sneak','mine') for k in keys):
   raise ValueError('Unsupported virtual input; use sneak, mine, attack or use')
  if step['hold_ticks']!=1 and any(k not in ('sneak','mine') for k in keys):
   raise ValueError('Only sneak and mine may be held')
  if 'mine' in keys:
   if keys != ['mine']:
    raise ValueError('Use one standalone mine step per block')
   end = step['tick'] + step['hold_ticks']
   if sum(step['tick'] <= other['tick'] <= end and any(k!='sneak' for k in other['keys'])
          for other in recipe) != 1:
    raise ValueError('Mining overlaps another action or its release tick')
 return recipe

def outcome_window(recipe,settings):
 """The final input must happen before the assertion and cleanup window."""
 last=max(step['tick']+step['hold_ticks']-1 for step in recipe)
 # At 20 TPS, allow 40% extra wall time for lag and eight seconds for
 # measurement, cleanup and report polling. Keep the existing hard stop.
 seconds=math.ceil(last*7/100)+8
 return min(60,max(5,int(settings.get('outcome_wait_seconds',30)),seconds))

def run_events(path,offset,runid):
 """Read only events appended for this run, even with concurrent bots."""
 events=[]
 try:
  with path.open('rb') as stream:
   stream.seek(offset)
   for line in stream:
    try:row=json.loads(line)
    except (ValueError,UnicodeError):continue
    if isinstance(row,dict) and row.get('run_id')==runid:
     events.append((row.get('stage'),row.get('tick')))
 except OSError:pass
 return events

def wait_gameplay(outcome,wait_for,recipe,settings,phase,server_tick,events):
 seconds=outcome_window(recipe,settings)
 start=time.monotonic()
 phase.update(stage='server gameplay outcome',timeout_seconds=seconds,
              input_ticks=[a['tick'] for a in recipe],start_tick=server_tick(),status='failed')
 try:
  try:report=wait_for(outcome,seconds,phase['stage'])
  except TimeoutError:
   # wait_for polls once per second. Inspect the final interval and still
   # enforce owner cancellation, process identity and candidate health.
   report=outcome()
   if not report:
    phase['status']='timeout'
    raise
  phase['status']='report_received'
  return report
 finally:
  phase.update(seconds=round(time.monotonic()-start,3),end_tick=server_tick())
  rows=events()
  phase['executed_ticks']=[tick for stage,tick in rows if stage=='virtual_action_executed']
  phase['use_ticks']=[tick for stage,tick in rows if stage=='server_use_received']
  phase['mine_ticks']=[tick for stage,tick in rows if stage=='virtual_mine_completed']

def check_mining(recipe,phase,report,digest):
 required=sum('mine' in step['keys'] for step in recipe)
 if not required:return
 ticks=phase.get('mine_ticks',[])
 if len(ticks)!=required or any(type(t) is not int for t in ticks) or ticks!=sorted(set(ticks)):
  raise ValueError(f'Expected {required} distinct completed virtual block breaks, got {len(ticks)}; check aim, speed and hold duration')
 if not any(isinstance(row,dict) and row.get('event')=='mine' and row.get('handler_acted') is True
            and row.get('level')=='SERVER_HANDLER' and row.get('jar_sha256')==digest
            for row in report.get('action_results',[])):
  raise ValueError('Missing accepted production mine event for the tested module')

def check_candidate_health(engineering,manifest,pid,read):
 """Fail promptly; stale receipts from another run never describe this candidate."""
 receipt=read(engineering/'responses'/(manifest['test_run_id']+'.json'))
 identity=('request_id','test_run_id','target_key','version','sha256')
 if receipt and all(receipt.get(k)==manifest[k] for k in identity) and receipt.get('server_pid')==pid:
  if receipt.get('status')=='runtime_failed':
   raise ValueError('Candidate runtime failure: '+receipt.get('message','unknown failure'))
 active=read(engineering/'test-active'/(hashlib.sha256(manifest['target_key'].encode()).hexdigest()[:32]+'.json'))
 if not active or any(active.get(k)!=manifest[k] for k in identity):
  raise ValueError('Candidate unloaded or replaced before gameplay completed; run='+manifest['test_run_id'])
