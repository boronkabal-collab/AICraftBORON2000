"""Freeze a concise measured plan without an extra model round trip."""
import json
from pathlib import Path
import engineering_prd as prd
from engineering_test_contract import save as save_contract


def prepare(request_path, spec, config):
    request=json.loads(Path(request_path).read_text(encoding='utf-8'))
    job=Path(config['state_directory'])/'jobs'/request['request_id'];job.mkdir(parents=True,exist_ok=True)
    if prd.current(job,request):raise ValueError('Plan already frozen; reuse it instead of changing expectations')
    criteria=[];checks=[]
    for index,row in enumerate(spec['criteria'],1):
        ident='AC'+str(index)
        criteria.append({k:row[k] for k in ('source_id','method','observable','expected','test')}|{'id':ident})
        for check in row['checks']:
            if check['operator'] not in ('eq','gte','lte','contains'):
                raise ValueError('Check '+check['id']+': operator must be eq, gte, lte or contains; compare measured boolean for other relations')
            checks.append({'id':check['id'],'criterion_id':ident,'method':row['method'],
                           'operator':check['operator'],'expected_json':json.dumps(check['expected'],ensure_ascii=False)})
    plan={'goal':spec['goal'],'controls':spec['controls'],
          'non_goals':spec.get('non_goals',['Preserve unrelated mechanics; implement requested model, texture and animations toward the concept reference.']),
          'architecture':spec.get('architecture',{
              'server':'Authoritative production input handler, owner-bound live state, bounded effects.',
              'client':'One production renderer/live synchronized state; client visuals remain untested.',
              'protocol':'Authenticated module messages and exact artifact/session identities; no human automation.',
              'testing':'Isolated virtual player, production handlers, frozen live measurements and cleanup.',
              'cleanup':'Track owned effects/entities/blocks; normal stop/removal and scope close clean only those resources.'}),
          'criteria':criteria,'tasks':[{'id':'T1','title':'Implement, test and refine the requested mechanic',
              'criteria':[c['id'] for c in criteria],'depends_on':[],'files':spec['files'],
              'test_plan':'Prove live input, outcome and cleanup on isolated virtual actors. Report pending client evidence separately.'}]}
    prd.validate(plan,request)
    if 'inputs' in spec:
        from main_server_test_controller import quick_inputs
        quick_inputs(spec['inputs'])
    # Validate the contract in a staging job before freezing either file in the
    # real job, so malformed input cannot leave a half-frozen plan.
    import tempfile
    with tempfile.TemporaryDirectory() as folder:
        staged=Path(folder)
        prd.save_plan(staged,request,plan);save_contract(staged,request,checks)
    if not config.get('test_environment',{}).get('isolated_pool'):
        raise ValueError('Only isolated virtual-player plans are supported')
    prd.save_plan(job,request,plan)
    save_contract(job,request,checks)
    if 'inputs' in spec:prd.write(job/'quick-input.json',spec['inputs'])
    return {'status':'frozen','job':str(job),'criteria':len(criteria),'checks':len(checks),
            'independent_review':'required at final acceptance, not performed by this command'}
