"""Frozen per-request predicates and infrastructure-owned report linkage."""
import json,math,hashlib
from pathlib import Path
import engineering_prd as prd


def require_ready(job,request):
    """Reject unfinished scenario preparation before reserving the bot."""
    job=Path(job);plan=prd.current(job,request)
    path=job/'test-contract.json'
    if not plan or not path.is_file():
        raise ValueError('[test setup] Freeze the plan and test contract successfully with prepare_quick_release.py BEFORE building/publishing. Do not continue a shell sequence after preparation failed.')
    contract=prd.read(path)
    if contract.get('prd_fingerprint')!=plan['request_fingerprint'] or not contract.get('checks'):
        raise ValueError('[test setup] Missing or stale frozen test contract')
    spec=job/'quick-spec.json'
    if spec.is_file():
        data=prd.read(spec)
        if 'inputs' in data:
            from main_server_test_controller import quick_inputs
            expected=quick_inputs(data['inputs']);actual=job/'quick-input.json'
            if not actual.is_file() or prd.read(actual)!=expected:
                raise ValueError('[test setup] Saved quick-input.json must match the prepared input recipe before the test starts')
    return contract

def measured_equal(actual,expected):
    if type(actual) in (int,float) and type(expected) in (int,float):
        return math.isfinite(actual) and math.isfinite(expected) and actual==expected
    return type(actual)==type(expected) and actual==expected


def save(job,request,checks):
    plan=prd.current(job,request)
    if not plan:raise ValueError('[report] Save PRD before defining test contract')
    criteria={c['id']:c for c in plan['criteria'] if c['method']!='web_reference'}
    ids=set();covered=set()
    if not isinstance(checks,list) or not checks or len(checks)>80:raise ValueError('[report] Expected 1..80 atomic checks')
    for c in checks:
        if not isinstance(c,dict) or not isinstance(c.get('id'),str) or not c['id'] or c['id'] in ids:raise ValueError('[report] Unique check IDs required')
        criterion=criteria.get(c.get('criterion_id'))
        if not criterion or c.get('method')!=criterion['method']:raise ValueError('[report] Check must reference a PRD criterion with the same evidence method')
        if c.get('operator') not in ('eq','gte','lte','contains','agent_visual'):raise ValueError('[report] Unsupported predicate')
        if c['operator']=='agent_visual' and (c['method']!='client_runtime' or request.get('visual_acceptance_mode')!='agent'):
            raise ValueError('[report] agent_visual requires agent visual policy and client_runtime criterion')
        expected=json.loads(c['expected_json'])
        if c['operator']=='agent_visual' and expected is not True:raise ValueError('[report] agent_visual expects true')
        if c['operator'] in ('gte','lte') and (type(expected) not in (int,float) or not math.isfinite(expected)):raise ValueError('[report] Numeric threshold required')
        if c['operator']=='contains' and not isinstance(expected,str):raise ValueError('[report] contains requires text')
        ids.add(c['id']);covered.add(c['criterion_id'])
    if covered!=set(criteria):raise ValueError('[report] Every non-web PRD criterion needs a measured check')
    result={'prd_fingerprint':plan['request_fingerprint'],'checks':checks}
    path=job/'test-contract.json'
    if path.exists():
        old=prd.read(path)
        if old.get('prd_fingerprint')==result['prd_fingerprint'] and old!=result:raise ValueError('[report] Test contract is frozen; do not weaken expected results to fit implementation')
    prd.write(path,result)
    return result

def assemble(request,report,job):
    job=Path(job);path=job/'test-contract.json'
    if not path.exists():return report
    contract=prd.read(path);plan=prd.current(job,request)
    if not plan or contract['prd_fingerprint']!=plan['request_fingerprint']:raise ValueError('[report] Test contract belongs to another PRD')
    view=json.loads(json.dumps(report));view['prd_fingerprint']=plan['request_fingerprint'];runtime=None;runtime_name=None
    for p in sorted(job.glob('client-runtime*.json')):
        if p.is_symlink():continue
        d=prd.read(p)
        if all(d.get(k) is not None and d.get(k)==report.get(k) for k in ('request_id','target_key','version')) and d.get('player_uuid')==request.get('test_actor_uuid',request.get('requester_uuid')):
            runtime=d;runtime_name=p.name
    generated={};diagnostics=[]
    for check in contract['checks']:
        source=report if check['method']=='server_gameplay' else runtime
        rows=(source or {}).get('assertion_results',[])
        found=[r for r in rows if isinstance(r,dict) and r.get('id')==check['id']]
        if check['operator']=='agent_visual':
            verdict=prd.read(job/'agent-visual-verdict.json') if (job/'agent-visual-verdict.json').exists() else {}
            bound=bool(runtime) and all(verdict.get(k)==runtime.get(k) and runtime.get(k) is not None for k in ('request_id','target_key','version')) and verdict.get('jar_sha256')==runtime.get('sha256')
            if bound and verdict.get('accepted') is True:
                status='passed';proof={'method':'client_runtime','report':runtime_name}
            else:status='awaiting_client';proof=None
        elif source is None:status='awaiting_client';proof=None
        elif len(found)!=1 or 'actual' not in found[0]:
            diagnostics.append({'kind':'report','check_id':check['id'],'reason':'missing or duplicate measured actual value'});status='failed';proof=None
        else:
            actual=found[0]['actual'];expected=json.loads(check['expected_json']);op=check['operator']
            passed=measured_equal(actual,expected) if op=='eq' else (isinstance(actual,str) and expected in actual) if op=='contains' else (type(actual) in (int,float) and math.isfinite(actual) and ((actual>=expected) if op=='gte' else (actual<=expected)))
            status='passed' if passed else 'failed'
            if not passed:diagnostics.append({'kind':'test','check_id':check['id'],'expected':expected,'actual':actual,'operator':op})
            # Add a derived assertion label, never trust a model-supplied passed flag.
            label='measured:'+check['id'];view.setdefault('checks',[])
            proof={'method':check['method']}
            if check['method']=='server_gameplay':
                if label not in view['checks']:view['checks'].append(label)
                proof['check']=label
            else:proof.update(report=runtime_name)
        row=generated.setdefault(check['criterion_id'],{'id':check['criterion_id'],'method':check['method'],'status':'passed','evidence':[]})
        if status!='passed':row['status']=status
        if proof:row['evidence'].append(proof)
    if diagnostics:
        prd.write(job/'test-diagnostics.json',{'version':report.get('version'),'failures':diagnostics})
        first=diagnostics[0];raise ValueError('['+first['kind']+'] Test contract '+json.dumps(first,ensure_ascii=False))
    existing={r['id']:r for r in view.get('criteria_results',[]) if isinstance(r,dict) and 'id' in r}
    # Research linkage is a derived view of freshly retrieved, hash-bound public
    # data. Never rewrite raw gameplay reports or relabel a failed test as passed.
    audit=job/'web-research.jsonl';references=[]
    if audit.exists():
        for line in audit.read_text(encoding='utf-8').splitlines():
            try:
                entry=json.loads(line)
                if not isinstance(entry,dict):continue
                source=entry.get('result',{})
            except (ValueError,TypeError):continue
            if not isinstance(source,dict):continue
            if (entry.get('tool')=='read_web' and source.get('provenance')=='native_https_reader_v1'
                and source.get('http_status')==200 and source.get('url','').startswith('https://')
                and isinstance(source.get('result'),str) and source['result'] and source.get('fetched_at') and not source.get('error')
                and hashlib.sha256(source['result'].encode()).hexdigest()==source.get('content_sha256')):
                references.append({'method':'web_reference','url':source['url'],'content_sha256':source['content_sha256']})
    for c in plan['criteria']:
        if c['method']=='web_reference' and references:
            generated[c['id']]={'id':c['id'],'method':'web_reference','status':'passed','evidence':references}
    existing.update(generated);view['criteria_results']=[existing.get(c['id'],{'id':c['id'],'status':'failed','method':c['method'],'evidence':[]}) for c in plan['criteria']]
    requirements={r['id']:r for r in view.get('requirement_results',[]) if isinstance(r,dict) and 'id' in r}
    from engineering_acceptance import requirements as original
    for req in original(request):
        rows=[existing[c['id']] for c in plan['criteria'] if c['source_id']==req['id'] and c['id'] in existing]
        proofs=[p for row in rows for p in (row.get('evidence') or []) if isinstance(p,dict)]
        # Atomic predicates add measurements; they must not erase independently
        # recorded handler-path proofs. Preserve only links for this exact source
        # requirement. _action_gate still verifies action_id, acted handler and JAR.
        original_row=requirements.get(req['id'],{})
        if original_row.get('text')==req['text']:
            for proof in original_row.get('evidence',[]):
                if isinstance(proof,dict) and proof.get('method')=='integration_action' and proof not in proofs:
                    proofs.append(json.loads(json.dumps(proof)))
        requirements[req['id']]={'id':req['id'],'text':req['text'],'status':'passed' if rows and all(r['status']=='passed' for r in rows) else 'awaiting_client','evidence':proofs}
    view['requirement_results']=list(requirements.values())
    prd.write(job/'test-assembly.json',{'version':report.get('version'),'criteria_results':view['criteria_results'],'requirement_results':view['requirement_results'],'note':'Derived linkage only; identity, media, runtime and visual gates still required.'})
    return view
