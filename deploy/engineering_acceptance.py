"""Fail-closed requirement coverage, separate from smoke tests and a pretty preview."""
import json,re,hashlib,struct
from pathlib import Path

MANUAL_TEST_STAGES = frozenset({
    'awaiting_item_in_hand', 'awaiting_closed_screen', 'waiting_menu', 'waiting_focus',
})

CLIENT_PENDING={'pending','awaiting_client'}

def runtime_schema_errors(data, world=False):
    errors=[]
    if data.get('mode')!='gameplay':errors.append('mode must be gameplay')
    if data.get('status')!='passed':errors.append('status must be passed')
    if not isinstance(data.get('phases'),list) or not data['phases']:
        errors.append('missing nonempty phases array (derive from captured frames[].phase)')
    if world:
        contract=data.get('render_contract')
        contract=contract if isinstance(contract,dict) else {}
        for key in ('render_type','render_path','state_source','renderer','world_scale','capture_target'):
            if not contract.get(key):errors.append('missing render_contract.'+key)
    return errors

def effective_report(request,report,job):
    """Derive waiting client verdicts from actual received reports; never rewrite evidence."""
    if report.get('status')!='passed':return report
    from engineering_test_contract import assemble
    view=assemble(request,report,job);view=json.loads(json.dumps(view));cache={}
    def available(proof):
        if not isinstance(proof,dict) or proof.get('method')!='client_runtime':return False
        name=proof.get('report','')
        if not isinstance(name,str) or Path(name).name!=name:return False
        if name not in cache:
            try:cache[name]=json.loads((Path(job)/name).read_text(encoding='utf-8'))
            except (ValueError,OSError):cache[name]={}
        return cache[name].get('status')=='passed'
    for row in view.get('requirement_results',[]):
        proofs=row.get('evidence',[])
        client_proofs=[p for p in proofs if isinstance(p,dict) and p.get('method')=='client_runtime'] if isinstance(proofs,list) else []
        if row.get('status') in CLIENT_PENDING and client_proofs and all(available(p) for p in client_proofs):row['status']='passed'
    for row in view.get('criteria_results',[]):
        proofs=row.get('evidence');proofs=proofs if isinstance(proofs,list) else [proofs]
        if row.get('status') in CLIENT_PENDING and row.get('method')=='client_runtime' and proofs and all(available(p) for p in proofs):row['status']='passed'
    # Identity, assertions, image hashes and semantic visual review still run on this view.
    return view

def enabled(config,request):
    if config.get('publication_acceptance_mode')=='agent':return False
    if not config.get('strict_requirement_acceptance'):return False
    cutoff=config.get('strict_acceptance_created_since')
    return bool(request.get('require_strict_acceptance') or not cutoff or request.get('created_at','')>=cutoff)

# Shared helper/reference classes: their presence in a module directory is not
# evidence that the entrypoint wired the runtime test. validate_hooks ignores them.
HELPER_SOURCES = {
    'FixtureContext.java', 'ReportBuilder.java', 'PreviewBox.java', 'PreviewEvidence.java', 'FixtureSupport.java',
    'SharedTestSession.java', 'SharedClientTestSession.java',
    'SharedRuntimeEvidence.java', 'SharedRuntimeUpload.java',
    'SharedModelData.java', 'SharedModelRenderer.java', 'SharedMeshData.java',
    'SharedMeshRenderer.java', 'SharedVisualResources.java', 'SharedModuleAudio.java',
    'RenderColors.java', 'SharedEquipmentRenderer.java',
    'QuickGameplayProbe.java', 'QuickInputClient.java', 'MechanicParts.java',
}

RENDER_PATHS = {
    'first_person': ('first_person_hand', 'held_item_stack'),
    'placed_block': ('block_render', 'placed_block_state'),
    'entity': ('entity_render', 'spawned_entity_state'),
    'world_effect': ('world_event', 'live_effect_instance'),
}


def captured_frames(data,job):
    """Transport integrity only; visual conclusions belong to the reviewing agent."""
    result=[]
    frames=data.get('frames',[])
    if not isinstance(frames,list) or not frames or len(frames)>12:
        raise ValueError('[report] Missing/bounded actual client frames')
    for frame in frames:
        if not isinstance(frame,dict):raise ValueError('[report] Invalid frame metadata')
        name=frame.get('screenshot','')
        if not isinstance(name,str) or Path(name).name!=name or not name.endswith('.png'):
            raise ValueError('[report] Invalid frame path')
        path=Path(job)/name
        if path.is_symlink() or not path.is_file() or not 33<=path.stat().st_size<=400000:
            raise ValueError('[report] Missing/oversized frame')
        content=path.read_bytes()
        if content[:8]!=b'\x89PNG\r\n\x1a\n' or content[12:16]!=b'IHDR' or hashlib.sha256(content).hexdigest()!=frame.get('screenshot_sha256'):
            raise ValueError('[report] Frame checksum/PNG mismatch')
        result.append({**frame,'path':path})
    return result


def world_frames(data,job,expected_type=None,require_offscreen=False,agent_visual=False):
    """Validate captured world-render evidence; vertex counters aren't images."""
    def fail(message):raise ValueError('Acceptance incomplete: '+message)
    if agent_visual:return captured_frames(data,job)
    contract=data.get('render_contract',{})
    if require_offscreen and contract.get('capture_target')!='offscreen_box':
        fail('visual evidence must be captured in the isolated offscreen box')
    scale=contract.get('world_scale')
    if isinstance(scale,dict) and set(scale)=={'x','y','z'}:scale=[scale['x'],scale['y'],scale['z']]
    render_type = contract.get('render_type', 'world_effect')
    path = RENDER_PATHS.get(render_type) if isinstance(render_type, str) else None
    if expected_type and render_type != expected_type:
        fail('render evidence type differs from the requested render type')
    if not path or (contract.get('render_path'), contract.get('state_source')) != path or not contract.get('renderer'):
        expected={'render_type': render_type, 'render_path': path[0] if path else None,
                  'state_source': path[1] if path else None, 'renderer': 'actual fully-qualified production render method'}
        actual={key:contract.get(key) for key in expected}
        fail('[test] visual evidence requires the actual production renderer and state at production scale; '
             +json.dumps({'expected':expected,'actual':actual},ensure_ascii=False)
             +'. These are enum fields, not prose. Put explanations in a separate details field. '
             'Do not merely relabel fixture state: exercise the production effect state and renderer in the isolated box, '
             'and emit the identical contract on every frame. Preserve the item mechanic.')
    if render_type == 'world_effect' and scale != [1,1,1]:
        fail('world visuals require the live gameplay renderer/state at production scale')
    frames=data.get('frames')
    if not isinstance(frames,list) or not frames or len(frames)>12:fail('captured world phase frames required; counting vertices is insufficient')
    reported_phases=data.get('phases',[])
    if not isinstance(reported_phases,list):fail('invalid world phase report')
    phase_names=[p.get('phase') if isinstance(p,dict) else p for p in reported_phases]
    if any(not isinstance(p,str) or not p for p in phase_names):fail('invalid world phase name')
    phases=set(phase_names);seen=set();result=[];states={};ticks={};groups={}
    scenarios=data.get('scenarios')
    phase_scenarios={}
    if scenarios is not None:
        if not isinstance(scenarios,list) or not scenarios:fail('[report] scenarios must be a nonempty array')
        ids=set()
        for scenario in scenarios:
            if not isinstance(scenario,dict):fail('[report] invalid scenario')
            ident=scenario.get('id');names=scenario.get('phases')
            if not isinstance(ident,str) or not ident or ident in ids:fail('[report] scenario IDs must be unique')
            if not isinstance(names,list) or not names:fail('[report] scenario phases required')
            ids.add(ident)
            for name in names:
                if not isinstance(name,str) or name not in phases or name in phase_scenarios:fail('[report] scenario phases must partition reported phases exactly once')
                phase_scenarios[name]=ident
        if set(phase_scenarios)!=phases:fail('[report] scenarios must cover all reported phases')
    for frame in frames:
        if not isinstance(frame,dict):fail('invalid world frame')
        if not isinstance(frame.get('phase'),str) or not frame['phase']:fail('invalid world frame phase')
        name=frame.get('screenshot','');tick=frame.get('elapsed_ticks')
        if not isinstance(name,str) or Path(name).name!=name or not name.endswith('.png'):fail('world frame must be a job-local PNG')
        if frame.get('render_contract')!=contract or not frame.get('state_id'):fail('world frame renderer/state differs from gameplay contract')
        scenario=frame.get('scenario_id','default')
        if scenarios is not None and scenario!=phase_scenarios.get(frame['phase']):fail('[report] frame scenario_id differs from declared scenario for '+frame['phase'])
        if scenarios is None and scenario!='default':fail('[report] declare scenarios before using scenario_id')
        # Stable instance identity per scenario; dynamic values (stretch, rotation,
        # progress...) belong to state_snapshot and may change freely between frames.
        instance=frame.get('instance_id') or frame['state_id']
        states.setdefault(scenario,instance)
        import math
        if states[scenario]!=instance or type(tick) not in (int,float) or not math.isfinite(tick) or tick<ticks.get(scenario,0):
            fail('[test] inconsistent effect timeline: '+json.dumps({'scenario':scenario,'phase':frame['phase'],'expected_instance':states[scenario],'actual_instance':instance,'previous_tick':ticks.get(scenario),'actual_tick':tick})
                 +'. Keep one stable instance_id per scenario and put changing values into state_snapshot. Independent abilities need separate declared scenarios; do not relabel different instances as one.')
        ticks[scenario]=tick
        groups.setdefault(scenario,[]).append(frame)
        path=Path(job)/name
        if path.is_symlink() or not path.is_file() or not 33<=path.stat().st_size<=400000:fail('missing/oversized world frame')
        content=path.read_bytes();digest=hashlib.sha256(content).hexdigest()
        if content[:8]!=b'\x89PNG\r\n\x1a\n' or content[12:16]!=b'IHDR' or digest!=frame.get('screenshot_sha256'):fail('world frame checksum/PNG mismatch')
        width,height=struct.unpack('>II',content[16:24])
        if not (64<=width<=1024 and 64<=height<=1024):fail('world frame dimensions invalid')
        seen.add(frame.get('phase'));result.append({**frame,'path':path})
    if not phases or not phases.issubset(seen):fail('missing captured world frames for reported phases')
    if any(len({f['phase'] for f in group})>1 and len({f['screenshot_sha256'] for f in group})<2 for group in groups.values()):
        fail('identical world screenshots across changing phases; check camera visibility, capture timing and fresh world rendering, not palette redesign')
    from engineering_temporal import issues
    temporal=issues(result)
    if temporal:fail('[test] Temporal evidence invalid: '+'; '.join(temporal))
    return result

def current_world_frames(job,receipt,agent_visual=False):
    for path in sorted(Path(job).glob('client-runtime*.json'),reverse=True):
        data=json.loads(path.read_text(encoding='utf-8'))
        if data.get('status')=='passed' and receipt.get('sha256') and all(data.get(k)==receipt.get(k) for k in ('request_id','target_key','version','sha256')):
            return world_frames(data,job,agent_visual=agent_visual)
    raise ValueError('Client runtime pending: current client-runtime report with world frames missing')

def validate_hooks(request,sources,plan=None):
    """Cheap prepublication guard, not proof of execution or correctness."""
    expected=requirements(request)
    planned_client=bool(plan and any(c.get('method')=='client_runtime' for c in plan.get('criteria',[])))
    if not expected and not planned_client:return
    texts=[p.read_text(encoding='utf-8',errors='replace') for p in Path(sources).glob('*.java')
           if p.name not in HELPER_SOURCES]
    combined='\n'.join(texts)
    quick_wired=('new QuickGameplayProbe(' in combined and '.acted(' in combined
                 and '.measure(' in combined and '.finish(' in combined)
    if 'requirement_results' not in combined and not quick_wired:
        raise ValueError('Acceptance incomplete: implement game-produced requirement_results before publishing; compile_check remains available.')
    if planned_client or any('client_runtime' in r['required_methods'] for r in expected):
        # Reject stage values emitted by tests, not labels in help text or comments.
        runtime_sources = combined
        for stage in sorted(MANUAL_TEST_STAGES):
            if re.search(r'addProperty\s*\(\s*"stage"\s*,[^;]*"'+stage+r'"',runtime_sources):
                raise ValueError('Acceptance incomplete: automated test publishes manual stage '+stage
                                 +'. Use an isolated fixture driven by the test runner.')
        if not all(token in combined for token in ('onClientMessage','sendToServer','client_pid','phases')):
            missing=', '.join(token for token in ('onClientMessage','sendToServer','client_pid','phases') if token not in combined)
            raise ValueError('Acceptance incomplete: missing runtime reporting hooks; runtime phase reporting: client entry never wires the runtime test (missing '+missing+'). '
                             'Helper classes shipped beside the entrypoint are not wiring: create SharedClientTestSession '
                             'in the client entrypoint onLoad and route onServerMessage into receive(). Static PreviewBox '
                             'is insufficient; change the implementation before recompiling.')

def requirements(request):
    text=request.get('user_mechanic_description','').strip()
    parts=[p.strip() for p in re.split(r'(?<=[.!?;])\s+|\n+',text) if p.strip()]
    result=[]
    for i,p in enumerate(parts):
        lower=p.lower()
        domains=[]
        # A reference to a game, video or website describes the intended result.
        # Only legacy online jobs explicitly asking for research can require a web audit.
        offline = request.get('reference_mode') == 'offline'
        research = (not offline and re.match(r'^(?:найди|найти|поищи|ищи|find|search|look up)\b',lower)
                    and re.search(r'интернет|референс|источник|\breference\b|\binternet\b',lower))
        if re.search(r'выгляд|светов|гриб|облак|анимац|текстур|геометр|видим|таблич|надпис|\bcloud\b|\banimation\b|\bvisual\b|звук|музык|sound|audio',lower):domains.append('client_runtime')
        if re.search(r'урон|уничтож|разруш|удар|здоров|расход|откат|умира|damage|destroys|cooldown|consume',lower):domains.append('server_gameplay')
        # Research describes assets, not runtime behavior of those assets.
        if research:
            domains=['web_reference']
        result.append({'id':'req-'+str(i+1),'text':p,'required_methods':domains})
    return result

def _words(text):
    return {word.strip('.,;:!?()"\'«»').lower() for word in str(text).split() if len(word.strip('.,;:!?()"\'«»')) > 3}

USE_TRIGGER = re.compile(r'пкм|кликом|клик|использ\w*|прав\w*\s+клик|right.?click|\buse\b|удар\w*|атак\w*|наден\w*|надеть|экипир\w*', re.I)

def _action_gate(report, receipt):
    """Use-trigger requirements (ПКМ/удар/надевание...) must be covered by a real
    integration action from the shared runner: level=SERVER_HANDLER, acted,
    same JAR. Check strings cannot substitute the real handler path."""
    rows = report.get('requirement_results') if isinstance(report.get('requirement_results'), list) else []
    actions = report.get('action_results') if isinstance(report.get('action_results'), list) else []
    by_id = {a.get('action_id'): a for a in actions if isinstance(a, dict) and a.get('action_id')}
    for a in actions:
        if not isinstance(a, dict):
            raise ValueError('Acceptance incomplete: [report] action_results entries must be objects')
        sha = a.get('jar_sha256')
        if sha and receipt.get('sha256') and sha != receipt.get('sha256'):
            raise ValueError('Acceptance incomplete: [report] action %s belongs to a different JAR (%s)'
                             % (a.get('action_id'), str(sha)[:12]))
    for row in rows:
        if not isinstance(row, dict) or row.get('status') != 'passed':
            continue
        if not USE_TRIGGER.search(str(row.get('text', ''))):
            continue
        linked = [e for e in (row.get('evidence') or [])
                  if isinstance(e, dict) and e.get('method') == 'integration_action']
        if not linked:
            raise ValueError('Acceptance incomplete: use-requirement %s passed without integration action '
                             'evidence; strings in checks cannot substitute the real handler path'
                             % row.get('id'))
        ok = False
        for e in linked:
            action = by_id.get(e.get('action_id'))
            if not action:
                raise ValueError('Acceptance incomplete: integration action_id %s not found in action_results'
                                 % e.get('action_id'))
            if action.get('level') == 'SERVER_HANDLER' and action.get('handler_acted') is True:
                ok = True
        if not ok:
            raise ValueError('Acceptance incomplete: use-requirement %s has no acted SERVER_HANDLER action '
                             'for this artifact' % row.get('id'))

def _failed_report_gate(report):
    """A failed run cannot leave requirements passed; unchecked items stay not_run."""
    if report.get('status') != 'failed':
        return
    passed = [r.get('id') for r in (report.get('requirement_results') or [])
              if isinstance(r, dict) and r.get('status') == 'passed']
    if passed:
        raise ValueError('Acceptance incomplete: failed report cannot carry passed requirements: %s'
                         % ','.join(str(p) for p in passed))

def typed_limitations(report):
    """Normalize report limitations into typed entries.

    Legacy plain strings stay 'missing_mandatory': the previous contract rejected
    every non-empty limitation, and loosening that silently is not allowed.
    """
    entries=[]
    raw=report.get('limitations')
    if isinstance(raw,str):entries.append({'kind':'missing_mandatory','text':raw})
    elif isinstance(raw,dict):entries.append(raw)
    elif isinstance(raw,list):
        for item in raw:
            if isinstance(item,str):entries.append({'kind':'missing_mandatory','text':item})
            elif isinstance(item,dict):entries.append(item)
    for item in report.get('optional_limitations') or []:
        if isinstance(item,str):entries.append({'kind':'optional_limitations','text':item})
        elif isinstance(item,dict):entries.append({**item,'kind':'optional_limitations'})
    return [entry for entry in entries if isinstance(entry,dict) and str(entry.get('text','')).strip()]

def _limitation_gate(request,report,job,receipt):
    """Strict but typed: mandatory gaps block, optional notes are recorded, and
    'covered by other evidence' is accepted only with a matching linked report."""
    allowed=[]
    for entry in typed_limitations(report):
        kind=entry.get('kind');text=str(entry.get('text','')).strip()
        if kind in (None,'missing_mandatory'):
            raise ValueError('Acceptance incomplete: gameplay report limitations declare missing mandatory behavior: '
                             +text[:400]+'. Implement and verify it; do not report it as a limitation.')
        if kind=='optional_limitations':
            # The model cannot dodge an original requirement by relabeling it optional.
            for requirement in requirements(request):
                words=_words(requirement['text'])
                if words and words <= _words(text)|words and len(_words(text)&words)>=max(2,int(0.6*len(words))):
                    raise ValueError('Acceptance incomplete: optional limitation overlaps original requirement '
                                     +requirement['id']+'; verify that requirement instead: '+text[:300])
            allowed.append(text);continue
        if kind=='covered_by_other_evidence':
            name=str(entry.get('evidence',''))
            if not name or Path(name).name!=name:
                raise ValueError('Acceptance incomplete: covered_by_other_evidence needs a job-local report filename')
            path=Path(job)/name
            if not path.is_file() or path.is_symlink():
                raise ValueError('Acceptance incomplete: covered_by_other_evidence references missing report '+name)
            try:data=json.loads(path.read_text(encoding='utf-8'))
            except (OSError,ValueError):
                raise ValueError('Acceptance incomplete: covered_by_other_evidence report '+name+' is not valid JSON') from None
            for key in ('request_id','target_key','version'):
                if not data.get(key) or data.get(key)!=receipt.get(key):
                    raise ValueError('Acceptance incomplete: covered_by_other_evidence report '+name
                                     +' does not match the current artifact identity: '+key)
            if not data.get('sha256') or data['sha256']!=receipt.get('sha256'):
                raise ValueError('Acceptance incomplete: covered_by_other_evidence report '+name
                                 +' was produced by a different artifact build')
            if data.get('status')!='passed':
                raise ValueError('Acceptance incomplete: covered_by_other_evidence report '+name+' is not a passed report')
            allowed.append(text);continue
        raise ValueError('Acceptance incomplete: unknown limitation kind '+str(kind)
                         +'; use missing_mandatory/optional_limitations/covered_by_other_evidence')
    return allowed

def validate_coverage(request,report,job,receipt,client=None,structural_only=False):
    def fail(message):raise ValueError('Acceptance incomplete: '+message)
    # A terminal authenticated runtime failure takes precedence over aggregate pending rows.
    for path in Path(job).glob('client-runtime*.json'):
        try:data=json.loads(path.read_text(encoding='utf-8'))
        except (ValueError,OSError):continue
        if (all(data.get(k)==receipt.get(k) and receipt.get(k) is not None for k in ('request_id','target_key','version'))
            and data.get('player_uuid')==request.get('test_actor_uuid',request.get('requester_uuid'))):
            if data.get('sha256') and data['sha256']!=receipt.get('sha256'):
                continue  # A stale failure cannot invalidate the currently loaded JAR.
            if not data.get('sha256'):
                detail=str(data.get('error') or '')[:600]
                raise ValueError('[report] Client runtime report missing module sha256. '+detail)
            if not structural_only and data.get('status')=='passed':
                from engineering_media_contract import validate_runtime_media
                validate_runtime_media(request,data,report)
                # Production render gate (visual harness v3+): красивый offscreen-превью
                # не доказывает, что реальный мировой callback рисует доставленные экземпляры.
                if request.get('visual_acceptance_mode')!='agent' and request.get('require_world_visual_evidence') and data.get('harness_version'):
                    draws = data.get('production_callback_draws') or {}
                    real_ids = data.get('real_instance_ids_received') or []
                    if real_ids and not draws:
                        fail('[production] Client received real effect instances but the production render '
                             'callback drew none (production_callback_draws empty): world rendering is broken '
                             'while the component preview looks fine')
                    if not real_ids:
                        fail('[production] Production render unverified: this client session received no real '
                             'effect instances (client offline during the run?); component preview alone cannot '
                             'verify world rendering')
            if data.get('status')=='failed':
                kind=data.get('failure_kind')
                if kind not in ('test','delivery','report','item'):kind='test'
                raise ValueError(f'[{kind}] Client runtime test failed: '+str(data.get('error') or ('captured phases: '+str(data.get('phases',[]))))[:1200])
    # A successful smoke-test with explicit gaps is never full acceptance.
    # Typed gate: missing_mandatory blocks, optional notes are recorded, and
    # covered_by_other_evidence requires a matching passed linked report.
    _limitation_gate(request,report,Path(job),receipt)
    # Integration gate: use-trigger requirements need real handler-path evidence.
    _action_gate(report,receipt)
    _failed_report_gate(report)
    expected=requirements(request)
    client_sources=set()
    from engineering_prd import current
    plan=current(Path(job),request)
    if plan:client_sources={c['source_id'] for c in plan['criteria'] if c['method']=='client_runtime'}
    if not expected:return
    rows=report.get('requirement_results')
    if not isinstance(rows,list):fail('missing requirement_results for original request; inventory preview is not gameplay evidence')
    if len(rows)!=len(expected):fail('requirement_results must cover every original requirement exactly once')
    by_id={r.get('id'):r for r in rows if isinstance(r,dict)}
    checks=report.get('checks',[])
    for requirement in expected:
        row=by_id.get(requirement['id'],{})
        row_evidence=row.get('evidence')
        client_part=requirement['id'] in client_sources or 'client_runtime' in requirement['required_methods'] or (isinstance(row_evidence,list) and any(isinstance(e,dict) and e.get('method')=='client_runtime' for e in row_evidence))
        if row.get('text')==requirement['text'] and row.get('status') in CLIENT_PENDING and client_part:
            if structural_only:continue  # Proof has not arrived; do not validate nonexistent client checks.
            raise ValueError('Client runtime pending: '+requirement['id'])
        allowed=('passed',)
        if row.get('text')!=requirement['text'] or row.get('status') not in allowed:
            fail('unverified original requirement '+requirement['id']+': '+requirement['text'])
        evidence=row.get('evidence')
        if not isinstance(evidence,list) or not evidence:fail('missing real checks for '+requirement['id'])
        methods={e.get('method') for e in evidence if isinstance(e,dict)}
        if not set(requirement['required_methods']).issubset(methods):
            fail('required evidence methods for '+requirement['id']+': '+', '.join(requirement['required_methods']))
        for item in evidence:
            if not isinstance(item,dict) or item.get('method') not in ('server_gameplay','client_runtime','web_reference','integration_action'):
                fail('invalid evidence method; static GUI/compile/load is insufficient for '+requirement['id'])
            if item.get('method')=='server_gameplay':
                if not item.get('check') or item['check'] not in checks:fail('unknown gameplay assertion for '+requirement['id'])
            elif item.get('method')=='web_reference':
                audit=Path(job)/'web-research.jsonl'
                if not audit.exists() or not audit.stat().st_size:fail('requested internet research was not performed')
                records=[json.loads(line) for line in audit.read_text(encoding='utf-8').splitlines() if line.strip()]
                if not any(r.get('tool') in ('web_search','read_web') and r.get('result') and not r['result'].get('error') for r in records):
                    fail('no successful web reference evidence')
            elif item.get('method')=='integration_action':
                continue  # связка с action_results проверяется отдельным гейтом (_action_gate)
            else:
                name=item.get('report','')
                if not isinstance(name,str) or Path(name).name!=name:fail('client runtime report must be a job-local filename')
                if request.get('require_world_visual_evidence') and not name.startswith('client-runtime'):fail('world runtime evidence filename must start client-runtime')
                if structural_only:continue
                path=Path(job)/name
                if not path.is_file():raise ValueError('Client runtime pending: '+name)
                if path.is_symlink():fail('invalid client runtime evidence '+name)
                data=json.loads(path.read_text(encoding='utf-8'))
                for key in ('request_id','target_key','version','sha256'):
                    if not data.get(key) or data.get(key)!=receipt.get(key):fail('client runtime identity mismatch: '+key)
                if not client or data.get('player_uuid')!=request.get('test_actor_uuid',request.get('requester_uuid')) or str(data.get('client_pid'))!=str(client.get('client_pid')):
                    fail('client runtime report is not from requesting player/current client')
                schema_errors=runtime_schema_errors(data,request.get('require_world_visual_evidence',False) and request.get('visual_acceptance_mode')!='agent')
                if schema_errors:
                    fail('[report] Invalid client runtime metadata: '+'; '.join(schema_errors)
                         +'. Fix the report producer/shared upload contract, not item mechanics.')
                if not data.get('checks'):fail('empty client runtime assertions')
                if item.get('check') is not None and item['check'] not in data['checks']:fail('unknown client runtime assertion')
                if request.get('require_world_visual_evidence'):
                    world_frames(data,job,request.get('render_type'),
                                 require_offscreen=request.get('require_offscreen_visual_evidence',False),agent_visual=request.get('visual_acceptance_mode')=='agent')
