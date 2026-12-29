"""Server-owned generation loop. The model only supplies a plan and Java source."""
import hashlib
import json
from pathlib import Path
import re
import subprocess
import uuid

import build_dynamic_module as builder
import engineering_openai as provider
import engineering_safety as safety
import pool_client
from engineering_acceptance import requirements
from engineering_agent import atomic_json
from engineering_fixture_integrity import validate_fixture_source
from engineering_prd import obj
from engineering_stop import require_running
from engineering_suitability import policy
from prepare_quick_release import prepare


TEXT = {'type':'string'}
CHECK = obj({'id':TEXT, 'operator':{'type':'string','enum':['eq','gte','lte','contains']},
             'expected':{'anyOf':[TEXT,{'type':'boolean'},{'type':'number'}]}})
CRITERION = obj({'source_id':TEXT,'method':{'type':'string','enum':['server_gameplay','client_runtime']},
                 'observable':TEXT,'expected':TEXT,'test':TEXT,'checks':{'type':'array','items':CHECK}})
STEP = obj({'tick':{'type':'integer'},'hold_ticks':{'type':'integer'},
            'keys':{'type':'array','items':{'type':'string','enum':['use','sneak','attack','mine']}}})
PLAN = obj({'goal':TEXT,'controls':TEXT,'inputs':{'type':'array','items':STEP},
            'criteria':{'type':'array','items':CRITERION}})
MODULE = obj({'decision':{'type':'string','enum':['generate','reject']}, 'summary':TEXT,
              'plan':{'anyOf':[PLAN,{'type':'null'}]},
              'files':{'type':'array','items':obj({'name':TEXT,'content':TEXT})}})

API_FILES = ('dynamic/DynamicMechanic.java', 'nativecode/NativeMechanic.java', 'nativecode/NativeContext.java',
             'dynamic/ModuleScope.java', 'dynamic/client/DynamicClientMechanic.java',
             'dynamic/client/ClientModuleScope.java')
TEST_FILES = ('FixtureContext.java', 'QuickFixture.java', 'QuickGameplayProbe.java', 'FixtureSupport.java')


class RequestChanged(RuntimeError):
    """Stop instead of applying an approval to an edited request."""


def sdk(workspace):
    root = workspace/'aicraft-functional/src/main/java/com/watermelon0117/aicraft'
    references = workspace/'deploy/dynamic/preview-reference'
    files = [root/name for name in API_FILES] + [references/name for name in TEST_FILES]
    return {path.name:safety._read(path,65536).decode('utf-8-sig') for path in files}


def previous_sources(worker, req):
    """Read only the last approved source snapshot for this exact target."""
    key = req['target_key']
    marker = worker.engineering/'active'/(hashlib.sha256(key.encode()).hexdigest()[:32]+'.json')
    if not marker.exists():
        return {}
    active = json.loads(safety._read(marker,262144))
    previous = active.get('request_id','')
    if active.get('disabled') or active.get('target_key')!=key or not re.fullmatch('[a-f0-9]{24}',previous):
        return {}
    proof = worker.home/'jobs'/previous/'publication.json'
    if not proof.exists():
        return {}
    saved = json.loads(safety._read(proof,262144))
    if not builder.same_version(active,saved['manifest']):
        return {}
    files = safety._sources(worker.workspace/'deploy/dynamic'/previous)
    if saved.get('source_sha256') != safety._digest(files):
        raise RequestChanged('Prior sources changed')
    return files


def module_files(reply):
    rows = reply.get('files')
    if not isinstance(rows,list) or not 2 <= len(rows) <= 20:
        raise ValueError('Return 2..20 complete Java sources')
    files = {}
    reserved = set(safety.HELPERS) | {'GeneratedVisualEntry','TimelinePreview','EquipmentPreview',
                                     'DisplayParts','MechanicParts','SharedModelRenderer',
                                     'SharedModelData','SharedVisualResources'}
    total = 0
    for row in rows:
        name, code = row['name'], row['content']
        if (not re.fullmatch(r'[A-Za-z][A-Za-z0-9_]{0,62}\.java',name)
                or name[:-5] in reserved or name.casefold() in {key.casefold() for key in files}):
            raise ValueError('Invalid or reserved Java filename')
        if not isinstance(code,str) or not re.search(r'\bpackage\s+aicraft\.dynamic\s*;',code):
            raise ValueError('Expected package aicraft.dynamic')
        total += len(code.encode('utf-8'))
        if total > safety.MAX_SOURCE:
            raise ValueError('Source exceeds review limit')
        files[name] = code
    if not {'Main.java','ProbeFixture.java'} <= set(files):
        raise ValueError('Supply Main.java and the real ProbeFixture.java')
    if 'QuickGameplayProbe' not in files['Main.java'] or 'QuickFixture' not in files['ProbeFixture.java']:
        raise ValueError('Attach the production gameplay probe and the isolated QuickFixture')
    validate_fixture_source(files['ProbeFixture.java'])
    return files


def freeze(path, config, job, files, plan):
    from main_server_test_controller import quick_inputs
    from virtual_test_controller import validate_virtual_inputs
    if not isinstance(plan,dict):
        raise ValueError('Provide the full initial test plan')
    validate_virtual_inputs(quick_inputs(plan['inputs']))
    if not any(row['method']=='server_gameplay' for row in plan['criteria']):
        raise ValueError('At least one measured gameplay criterion required')
    if any(row['method']=='client_runtime' for row in plan['criteria']) and 'Client.java' not in files:
        raise ValueError('Client requirements need Client.java')
    if any(not row['checks'] for row in plan['criteria']):
        raise ValueError('Missing test checks')
    spec = {name:plan[name] for name in ('goal','controls','inputs','criteria')}
    spec['files'] = sorted(files)
    prepare(path,spec,config)
    atomic_json(job/'quick-spec.json',spec)
    return spec


def current(path, worker, approved):
    req = json.loads(safety._read(path,262144))
    if safety.inspect_request(req)!=approved or req.get('status')!='processing':
        raise RequestChanged('Check the current request revision')
    worker.validate(path,req)
    require_running(worker.engineering,req)
    return req


def run_job(worker, ident, record):
    config = provider.active_config(worker.config)
    if config.get('backend')!='openai_api' or not pool_client.enabled(config):
        raise RuntimeError('A compatible API and isolated safety controller are required')
    path = Path(record['request_path'])
    req = json.loads(safety._read(path,262144))
    if worker.validate(path,req)!=(ident,record['target_key']):
        raise RequestChanged('Wrong target')
    approved, fields = safety._request(req)
    job = worker.home/'jobs'/ident
    folder = worker.workspace/'deploy/dynamic'/ident
    job.mkdir(parents=True,exist_ok=True)
    folder.mkdir(parents=True,exist_ok=True)
    if folder.is_symlink() or job.is_symlink() or (job/'publication.json').exists():
        raise RequestChanged('Uncertain workspace or pending publication')
    purpose = (worker.workspace/'deploy/engineering_agent_prompt.md').read_text(encoding='utf-8')
    instructions = purpose + '\n' + policy(config)
    api_sources = sdk(worker.workspace)
    # Only the reviewed item and wish fields go to the model.
    task = dict(request_id=ident, item=fields,
                requirements=requirements({**fields,'reference_mode':'offline'}))
    frozen = None
    if (job/'quick-spec.json').is_file():
        frozen = json.loads(safety._read(job/'quick-spec.json',262144))
    sources = previous_sources(worker,req)
    diagnostic = ''
    attempts = min(8,max(1,int(config.get('max_attempts',5))))
    for attempt in range(1,attempts+1):
        req = current(path,worker,approved)
        approval = pool_client.post(config,'check',{'request_id':ident})
        if approval.get('status')!='approved' or approval.get('request_sha256')!=approved['request_sha256']:
            raise RequestChanged('Missing matching independent review')
        current(path,worker,approved)
        version = 'v'+uuid.uuid4().hex[:16]
        context = dict(**task, version=version, sdk=api_sources, previous_sources=sources,
                       frozen_plan=frozen, diagnostic=diagnostic)
        answer = provider.structured(
            config, stage='mechanic', request_id=ident, model=config['model'],
            effort=config.get('reasoning_effort','medium'), instructions=instructions,
            data=safety._json(context), schema=MODULE,
            max_output_tokens=min(100000,max(2048,int(config.get('max_output_tokens',32768)))),
            timeout=config.get('api_timeout_seconds',240))
        current(path,worker,approved)
        try:
            reply = json.loads(answer,object_pairs_hook=safety._unique_pairs)
            if not isinstance(reply,dict):
                raise ValueError('Expected a module response')
            if reply.get('decision')=='reject' and not frozen:
                # Only expose ordinary text. No links, formatting codes or commands.
                reason=reply.get('summary','')
                if not isinstance(reason,str) or not re.fullmatch(r'[а-яА-ЯёЁa-zA-Z0-9 ,!?«»—–-]{1,179}[.!?]?',reason):
                    reason=''
                return {'status':'rejected','summary':reason}
            if reply.get('decision')!='generate':
                raise ValueError('Expected a corrected implementation')
            proposed = module_files(reply)
            if not frozen:
                frozen = freeze(path,config,job,proposed,reply.get('plan'))
            elif sorted(proposed)!=frozen['files'] or reply.get('plan') is not None:
                raise ValueError('Preserve the frozen filenames and return null plan')
            sources = proposed
            for name,code in sources.items():
                builder.atomic(folder/name,code.encode('utf-8'))
            if safety._sources(folder)!=sources:
                raise RequestChanged('Unexpected files in source snapshot')
            entry = 'aicraft.dynamic.Main'
            client = 'aicraft.dynamic.Client' if 'Client.java' in sources else None
            try:
                jar = builder.compile_jar([folder],entry,version)
            except RuntimeError as exc:
                raise ValueError('[compiler] '+str(exc)[:4000]) from exc
            current(path,worker,approved)
            publication = builder.publish(config,path,jar,entry,client,version,approved['request_sha256'])
            return {'status':'verified',**publication}
        except pool_client.Rejected:
            raise
        except (ValueError,TypeError,KeyError,subprocess.TimeoutExpired) as exc:
            diagnostic = str(exc)[:4000]
            atomic_json(job/'last-diagnostic.json',dict(attempt=attempt,version=version,
                                                       error=diagnostic))
            if '[variant_limit]' in diagnostic:
                break
    return {'status':'needs_attention'}
