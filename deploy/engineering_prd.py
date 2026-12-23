"""Durable PRD -> dependency tasks -> implement/check/repair loop.

The model may declare implementation readiness, never verified completion.
Verification is owned by the worker's existing receipt/evidence gates.
"""
from pathlib import Path
import hashlib,json,re,datetime
from engineering_acceptance import requirements,enabled as acceptance_enabled

def obj(properties):
    return {'type':'object','properties':properties,'required':list(properties),'additionalProperties':False}

TEXT={'type':'string'}
TEXTS={'type':'array','items':TEXT}
PRD_SCHEMA=obj({'goal':TEXT,'controls':TEXT,'non_goals':TEXTS,
    'architecture':obj({k:TEXT for k in ('server','client','protocol','testing','cleanup')}),
    'criteria':{'type':'array','items':obj({'id':TEXT,'source_id':TEXT,
        'method':{'type':'string','enum':['server_gameplay','client_runtime','web_reference']},
        'observable':TEXT,'expected':TEXT,'test':TEXT})},
    'tasks':{'type':'array','items':obj({'id':TEXT,'title':TEXT,'criteria':TEXTS,'depends_on':TEXTS,'files':TEXTS,'test_plan':TEXT})}})

def enabled(config,request):
    cutoff=config.get('prd_created_since')
    enrolled=request.get('require_prd_loop') or not cutoff or request.get('created_at','')>=cutoff
    return bool(config.get('prd_task_loop_enabled') and acceptance_enabled(config,request) and enrolled)

def fingerprint(request):
    fields={k:request.get(k) for k in ('request_id','target_key','requester_uuid','item_name','user_mechanic_description','visual_operator_feedback','dynamic_api_version','require_world_visual_evidence')}
    return hashlib.sha256(json.dumps(fields,sort_keys=True,ensure_ascii=False).encode()).hexdigest()

def write(path,value):
    tmp=path.with_suffix('.tmp');tmp.write_text(json.dumps(value,ensure_ascii=False,indent=2),encoding='utf-8');tmp.replace(path)

def read(path):return json.loads(path.read_text(encoding='utf-8'))

def event(job,kind,**fields):
    with (job/'ralph-progress.jsonl').open('a',encoding='utf-8') as stream:
        stream.write(json.dumps({'at':datetime.datetime.now(datetime.timezone.utc).isoformat(),'event':kind,**fields},ensure_ascii=False)+'\n')

def artifact_digest(folder):
    digest=hashlib.sha256()
    paths=list(Path(folder).glob('*.java'))
    resources=Path(folder)/'resources'
    if resources.is_dir():paths+=list(resources.rglob('*'))
    for path in sorted(p for p in paths if p.is_file()):
        digest.update(path.relative_to(folder).as_posix().encode());digest.update(path.read_bytes())
    return digest.hexdigest()

def current(job,request):
    path=job/'prd.json'
    if not path.exists():return None
    data=read(path)
    return data if data.get('request_fingerprint')==fingerprint(request) else None

def validate(plan,request):
    if not isinstance(plan,dict):raise ValueError('PRD must be an object')
    for key in ('goal',):
        if not isinstance(plan.get(key),str) or not plan[key].strip():raise ValueError('PRD requires '+key)
    if not isinstance(plan.get('non_goals'),list) or not plan['non_goals'] or any(not isinstance(x,str) or not x.strip() for x in plan['non_goals']):
        raise ValueError('PRD non_goals must be a nonempty array of strings')
    architecture=plan.get('architecture')
    if not isinstance(architecture,dict):raise ValueError('PRD requires architecture')
    for key in ('server','client','protocol','testing','cleanup'):
        if not isinstance(architecture.get(key),str) or not architecture[key].strip():raise ValueError('Architecture requires '+key)
    criteria=plan.get('criteria');tasks=plan.get('tasks')
    if not isinstance(criteria,list) or not 1<=len(criteria)<=40:raise ValueError('Expected 1..40 observable acceptance criteria')
    if not isinstance(tasks,list) or not 1<=len(tasks)<=20:raise ValueError('Expected 1..20 focused tasks')
    expected={r['id']:r for r in requirements(request)}
    criteria_ids=set();coverage={k:set() for k in expected}
    for row in criteria:
        if not isinstance(row,dict):raise ValueError('Invalid criterion')
        ident=row.get('id');source=row.get('source_id');method=row.get('method')
        if not isinstance(ident,str) or not re.fullmatch(r'AC[1-9][0-9]*',ident) or ident in criteria_ids:raise ValueError('Criterion IDs must be unique AC1, AC2, ...')
        if expected and source not in expected:raise ValueError('Criterion must reference an original req-N source_id')
        if method not in ('server_gameplay','client_runtime','web_reference'):raise ValueError('Criterion requires a real evidence method')
        if method == 'web_reference' and request.get('reference_mode') == 'offline':
            raise ValueError('Offline media reference. Keep the original text and test the requested effect via server_gameplay or client_runtime before freezing the plan.')
        for key in ('observable','expected','test'):
            if not isinstance(row.get(key),str) or len(row[key].strip())<8:raise ValueError('Criterion needs concrete '+key)
        criteria_ids.add(ident)
        if source in coverage:coverage[source].add(method)
    for ident,req in expected.items():
        if not coverage[ident]:raise ValueError('PRD omits original requirement '+ident)
        if not set(req['required_methods']).issubset(coverage[ident]):raise ValueError('PRD omits required evidence domains for '+ident)
    if request.get('require_world_visual_evidence') and not any(c['method']=='client_runtime' for c in criteria):
        raise ValueError('PRD must include the required production client/world visual acceptance criterion')
    ids=set();covered=set()
    for task in tasks:
        if not isinstance(task,dict):raise ValueError('Invalid task')
        ident=task.get('id')
        if not isinstance(ident,str) or not re.fullmatch(r'T[1-9][0-9]*',ident) or ident in ids:raise ValueError('Task IDs must be unique T1, T2, ...')
        ids.add(ident)
        for key in ('title','test_plan'):
            if not isinstance(task.get(key),str) or len(task[key].strip())<8:raise ValueError('Task needs concrete '+key)
        refs=task.get('criteria');deps=task.get('depends_on');files=task.get('files')
        if not isinstance(refs,list) or not refs or any(c not in criteria_ids for c in refs):raise ValueError('Task references unknown/empty criteria')
        if not isinstance(deps,list) or any(not isinstance(d,str) for d in deps):raise ValueError('Task needs depends_on list')
        if not isinstance(files,list) or not files or len(files)>20:raise ValueError('Task needs explicit source/resource filenames')
        for name in files:
            if not isinstance(name,str) or not re.fullmatch(r'(?:[A-Za-z_$][\w$]*\.java|resources/[A-Za-z0-9_./-]+)',name) or '..' in name.split('/'):
                raise ValueError('Task file must be a bare Java filename or safe resources/path')
            if name.startswith('resources/') and Path(name).suffix.lower() not in {
                    '.md', '.png', '.jpg', '.webp', '.mp3', '.wav', '.ogg', '.flac'}:
                raise ValueError('No writer for PRD resource: '+name)
        covered.update(refs)
    if covered!=criteria_ids:raise ValueError('Every acceptance criterion needs an implementation/test task')
    done=set()
    while len(done)<len(tasks):
        ready=[t['id'] for t in tasks if t['id'] not in done and set(t['depends_on']).issubset(done)]
        if not ready:raise ValueError('Task dependencies are cyclic or reference unknown tasks')
        done.update(ready)

def save_plan(job,request,plan):
    if len(json.dumps(plan,ensure_ascii=False))>50000:raise ValueError('Keep the PRD compact (<=50KB); do not paste source or conversation history')
    validate(plan,request)
    if current(job,request):raise ValueError('PRD is frozen for this request revision; do not rewrite requirements to match code. Work the existing tasks.')
    old=job/'prd.json'
    if old.exists():
        previous=read(old);write(job/('prd-history-'+previous['request_fingerprint'][:16]+'.json'),previous)
    data={'schema_version':1,'request_fingerprint':fingerprint(request),'original_request':request.get('user_mechanic_description',''),
        'original_requirements':requirements(request),'goal':plan['goal'],'controls':plan.get('controls') or 'Choose intuitive controls during implementation where applicable. Respect explicit player requirements.','non_goals':plan['non_goals'],
        'architecture':plan['architecture'],'criteria':plan['criteria'],
        'tasks':[{k:t[k] for k in ('id','title','criteria','depends_on','files','test_plan')}|{'status':'todo'} for t in plan['tasks']]}
    write(job/'prd.json',data);event(job,'prd_frozen',fingerprint=data['request_fingerprint'])
    return context(job,request)

def active_task(data):
    ready={t['id'] for t in data['tasks'] if t['status'] in ('implemented','verified')}
    return next((t for t in data['tasks'] if t['status'] not in ('implemented','verified') and set(t['depends_on']).issubset(ready)),None)

def context(job,request):
    data=current(job,request)
    if not data:return {'stage':'plan','next':'save_prd before editing code: original request -> observable criteria -> architecture -> dependency tasks','original_requirements':requirements(request)}
    task=active_task(data)
    return {'stage':'implement_check_repair' if task else 'integration_verification','prd':data,'active_task':task,
        'rule':'Implement the active task; compile_check compiles available sources/resources without requiring future entry classes and advances automatically. After all tasks, run integration compile_check requiring real server/client entries before publication. Implemented is NOT verified. All tasks need final actual game/client evidence; fix failures against frozen PRD.'}

def model_context(state):
    plan = state.get('prd')
    if not plan:
        return state
    task = state.get('active_task')
    criteria = set(task['criteria']) if task else None
    return {
        'stage': state['stage'],
        'rule': state['rule'],
        'goal': plan['goal'],
        'controls': plan['controls'],
        'non_goals': plan['non_goals'],
        'architecture': plan['architecture'],
        'request_fingerprint': plan['request_fingerprint'],
        'criteria': [criterion for criterion in plan['criteria']
                     if criteria is None or criterion['id'] in criteria],
        'active_task': task,
    }


def guard_edit(job,request,name):
    data=current(job,request)
    if not data:raise ValueError('PRD required before code edits. Call save_prd with criteria and dependency tasks first.')
    task=active_task(data)
    if not task:raise ValueError('All task implementations submitted. Inspect evidence; a concrete failure must reopen its task before further edits.')
    if name not in task['files']:raise ValueError('File '+name+' is outside active task '+task['id']+'. Follow the frozen task scope.')

def add_file(job,request,name):
    data=current(job,request)
    if not data or not active_task(data):raise ValueError('No active PRD task')
    task=active_task(data)
    if name not in task['files']:task['files'].append(name)
    validate(data,request)  # Only additive scope; original criteria/dependencies stay frozen.
    write(job/'prd.json',data);event(job,'task_file_added',task_id=task['id'],file=name)
    return context(job,request)

def note_build(job,sources,jar=None, args=None, *, partial=False):
    data={'artifact_digest':artifact_digest(sources),'status':'compiled_only','partial':partial}
    if jar:
        data.update(jar=str(jar),jar_sha256=hashlib.sha256(Path(jar).read_bytes()).hexdigest())
    if args is not None:
        data.update({key: args.get(key) for key in ('entry', 'client_entry', 'version')})
    write(job/'prd-build.json',data)

def complete_task(job,request,sources,ident,summary):
    data=current(job,request)
    if not data:raise ValueError('PRD required')
    task=active_task(data)
    if not task or task['id']!=ident:raise ValueError('Only the active dependency-ready task can be completed')
    if not isinstance(summary,str) or len(summary.strip())<12:raise ValueError('Describe actual changes and checks')
    contract_repair = 'Define save_test_contract before publication' in task.get('failure', '')
    assembly_repair = 'PRD missing atomic criteria_results' in task.get('failure', '')
    # Technical completion precedes publication. Validate the report recipe here,
    # never demand evidence from a version that cannot run until publication.
    # Runtime assertions, identities and visual acceptance remain worker gates.
    if contract_repair or assembly_repair:
        # Older workers reopened implementation for a missing job-level contract.
        # Validate that artifact without forcing an unrelated renderer change.
        from engineering_test_contract import save
        path = job/'test-contract.json'
        if not path.exists():
            raise ValueError('[report] Define save_test_contract before publication')
        contract = read(path)
        if contract.get('prd_fingerprint') != data['request_fingerprint']:
            raise ValueError('[report] Test contract belongs to another PRD')
        save(job, request, contract['checks'])
    if task.get('repair_digest') == artifact_digest(sources) and not (contract_repair or assembly_repair):
        raise ValueError('Repair requires source/resource changes, not another compilation. '+task.get('failure',''))
    build=job/'prd-build.json'
    if not build.exists() or read(build).get('artifact_digest')!=artifact_digest(sources):raise ValueError('Run a successful compile_check for current sources/resources before completing task')
    if any(not (sources/name).is_file() for name in task['files']):raise ValueError('Task source/resource files are missing')
    task.update(status='implemented',implementation_summary=summary)
    write(job/'prd.json',data);event(job,'task_implemented',task_id=ident,summary=summary)
    return context(job,request)

def require_publish(job,request,sources):
    data=current(job,request)
    if not data:
        raise ValueError('PRD loop: save a plan before publishing')
    task = active_task(data)
    if task:
        missing = [name for name in task['files'] if not (sources / name).is_file()]
        if missing:
            raise ValueError(f"PRD loop: {task['id']} is missing {', '.join(missing)}. Resolve the planned file paths before compiling again.")
        raise ValueError(f"PRD loop: run compile_check and complete {task['id']} before publishing. Publication and gameplay checks follow implementation.")
    path=job/'prd-build.json'
    if path.exists() and read(path).get('partial'):
        raise ValueError('PRD loop: intermediate task build is not publishable. All tasks are implemented; run integration compile_check with actual server/client entry classes.')
    if not path.exists() or read(path).get('artifact_digest')!=artifact_digest(sources):raise ValueError('PRD loop: current sources/resources need a successful local compile_check')

REPAIR_MARKERS = {
    'delivery': ('rt_missing', 'rt_ack', 'rt_done', 'chunk', 'transport', 'transfer', 'upload', 'delivery', 'no ack'),
    'report': ('fingerprint', 'identity mismatch', 'unexecuted', 'criteria_results', 'requirement_results', 'report schema', 'report format'),
    'test': ('requires player action', 'fixture', 'test hook', 'self-test', 'render contract', 'production scale'),
}


def repair_kind(diagnostic):
    for kind in ("report", "test", "delivery", "item"):
        if "["+kind+"]" in diagnostic:return kind
    explicit_kind = re.match(r'^\[(item|test|delivery|report)\]', diagnostic)
    if explicit_kind:
        return explicit_kind.group(1)
    if diagnostic.startswith('gameplay failure:') and 'AssertionError' in diagnostic:
        return 'item'
    text = diagnostic.lower()
    return next((kind for kind, markers in REPAIR_MARKERS.items()
                 if any(marker in text for marker in markers)), 'item')


def is_build_sequence_error(diagnostic):
    if re.search(r'PRD loop: run compile_check and complete T[0-9]+ before publishing', diagnostic):
        return True
    return any(message in diagnostic for message in (
        'Define save_test_contract before publication',
        'All task implementations submitted. Inspect evidence;',
        'Use a NEW version after changing the rejected model',
        'intermediate task build is not publishable',
        'Run compile_check with the exact publication entry points and version',
        'Checked JAR missing or changed; run compile_check again',
        'current sources/resources need a successful local compile_check'))

def is_visual_wait(diagnostic):
    return diagnostic.startswith('Visual review pending:')


def revalidate_visual_evidence(job,request):
    """A stricter validator can invalidate previously verified evidence, not the item."""
    data=current(job,request)
    publication=job/'publication.json'
    if not data or active_task(data) or not request.get('require_world_visual_evidence') or not publication.exists():return None
    pub=read(publication)
    receipt_path=Path(pub['receipt_path'])
    if not receipt_path.exists():return None
    receipt=read(receipt_path)
    from engineering_acceptance import current_world_frames
    try:current_world_frames(job,receipt)
    except ValueError as error:
        reason='[test] Revalidation of published visual evidence: '+str(error)
        reopen(job,request,reason)
        return reason
    return None


def restore_visual_wait_tasks(job, request, sources):
    """Recover legacy false repairs; restore technical status only, never acceptance."""
    data=current(job,request)
    build=job/'prd-build.json'
    if not data or not build.exists():return False
    if read(build).get('artifact_digest')!=artifact_digest(sources):return False
    restored=[]
    for task in data['tasks']:
        if task.get('status')=='todo' and is_visual_wait(task.get('failure','')):
            if any(not (sources/name).is_file() for name in task['files']):continue
            task['status']='implemented'
            for key in ('failure','repair_kind','repair_digest'):task.pop(key,None)
            restored.append(task['id'])
    if restored:
        write(job/'prd.json',data)
        event(job,'visual_wait_recovered',tasks=restored,reason='Awaiting review is not an implementation defect')
    return bool(restored)


def reopen(job,request,diagnostic):
    if is_build_sequence_error(diagnostic) or is_visual_wait(diagnostic):return
    data=current(job,request)
    if not data:return
    build=job/'prd-build.json'
    build_digest=read(build).get('artifact_digest','') if build.exists() else ''
    signature=hashlib.sha256((diagnostic+'\n'+build_digest).encode()).hexdigest()
    if data.get('last_repair')==signature:return
    source_ids=set(re.findall(r'\breq-[0-9]+\b',diagnostic))
    criterion_ids=set(re.findall(r'\bAC[0-9]+\b',diagnostic))
    failed={c['id'] for c in data['criteria'] if c['source_id'] in source_ids or c['id'] in criterion_ids}
    if not failed and any(w in diagnostic.lower() for w in ('client','visual','render','превью','гриб')):
        failed={c['id'] for c in data['criteria'] if c['method']=='client_runtime'}
    files=set(re.findall(r'\b[A-Za-z_$][\w$]*\.java\b',diagnostic))
    explicit=set(re.findall(r'\bT[1-9][0-9]*\b',diagnostic))
    tasks=[t for t in data['tasks'] if t['id'] in explicit]
    if not tasks:tasks=[t for t in data['tasks'] if files.intersection(t['files'])]
    if not tasks:tasks=[t for t in data['tasks'] if failed.intersection(t['criteria'])]
    kind=repair_kind(diagnostic)
    if kind != 'item' and not explicit and not files:
        hints = {
            'delivery': ('evidence', 'upload', 'transport', 'достав', 'передач'),
            'report': ('report', 'evidence', 'отчёт', 'отчет', 'доказательств'),
            'test': ('test', 'fixture', 'тест', 'проверк'),
        }[kind]
        candidates = [task for task in data['tasks'] if any(
            hint in (' '.join(task['files']) + ' ' + task['title']).lower() for hint in hints)]
        tasks = candidates[:1]
    if not tasks:tasks=[data['tasks'][-1]]
    affected={t['id'] for t in tasks}
    while kind == 'item':
        expanded=affected|{t['id'] for t in data['tasks'] if affected.intersection(t['depends_on'])}
        if expanded==affected:break
        affected=expanded
    for task in data['tasks']:
        if task['id'] in affected:task.update(status='todo',failure=diagnostic[:3000],repair_kind=kind,repair_digest=build_digest)
    data['last_repair']=signature;write(job/'prd.json',data);event(job,'repair_reopened',tasks=sorted(affected),repair_kind=kind,diagnostic=diagnostic[:3000])

def mark_verified(job,request,receipt):
    data=current(job,request)
    if not data or active_task(data):raise ValueError('PRD loop: implementation tasks are incomplete')
    for task in data['tasks']:task['status']='verified'
    data['verified_receipt']={k:receipt.get(k) for k in ('version','sha256','request_id','target_key')}
    write(job/'prd.json',data);event(job,'verified_by_worker',receipt=data['verified_receipt'])

def check_criteria(job,request,report,structural_only=False):
    def fail(message):raise ValueError('Acceptance incomplete: PRD '+message)
    data=current(job,request)
    if not data:fail('missing current frozen plan')
    if report.get('prd_fingerprint')!=data['request_fingerprint']:fail('evidence belongs to a different PRD revision')
    rows=report.get('criteria_results')
    if not isinstance(rows,list) or len(rows)!=len(data['criteria']):fail('missing atomic criteria_results')
    by_id={r.get('id'):r for r in rows if isinstance(r,dict)}
    source_rows={r.get('id'):r for r in report.get('requirement_results',[]) if isinstance(r,dict)}
    for criterion in data['criteria']:
        row=by_id.get(criterion['id'],{})
        if row.get('method')==criterion['method']=='client_runtime' and row.get('status') in ('pending','awaiting_client'):
            if structural_only:continue
            raise ValueError('Client runtime pending: PRD '+criterion['id'])
        allowed=('passed',)
        if row.get('status') not in allowed or row.get('method')!=criterion['method']:fail('unverified '+criterion['id'])
        evidence=row.get('evidence');proofs=evidence if isinstance(evidence,list) else [evidence]
        if not proofs:fail('criterion '+criterion['id']+' has no evidence')
        for proof in proofs:
            if not isinstance(proof,dict) or proof.get('method')!=criterion['method']:
                fail('criterion '+criterion['id']+' must reference its actual validated source requirement evidence')
            if criterion['method']=='server_gameplay':
                if not proof.get('check') or proof['check'] not in report.get('checks',[]):
                    fail('criterion '+criterion['id']+' names an assertion not executed in this report')
            elif criterion['method']=='client_runtime':
                parents=source_rows.get(criterion['source_id'],{}).get('evidence',[])
                if not any(isinstance(p,dict) and p.get('method')=='client_runtime' and p.get('report')==proof.get('report') for p in parents):
                    fail('criterion '+criterion['id']+' must reference its actual validated source requirement evidence')
                if proof.get('check') is not None:
                    name=proof.get('report','')
                    if not isinstance(name,str) or Path(name).name!=name:fail('invalid runtime report path')
                    runtime=read(job/name)
                    if proof['check'] not in runtime.get('checks',[]):fail('criterion '+criterion['id']+' names an unexecuted client assertion')
            elif proof not in source_rows.get(criterion['source_id'],{}).get('evidence',[]):
                fail('criterion '+criterion['id']+' must reference its actual validated source requirement evidence')
