import json,tempfile,unittest
from pathlib import Path
from engineering_acceptance import requirements,validate_coverage

class AcceptanceTests(unittest.TestCase):
    def test_independent_scenarios_allow_separate_instances_not_timeline_switches(self):
        from engineering_acceptance import world_frames
        import struct,hashlib,copy
        contract={'render_path':'world_event','state_source':'live_effect_instance','renderer':'Water.render','world_scale':[1,1,1]}
        frames=[]
        for i,(phase,scenario,tick) in enumerate([('wave_early','wave',2),('wave_late','wave',40),('jet_active','jet',0)]):
            png=b'\x89PNG\r\n\x1a\n'+struct.pack('>I',13)+b'IHDR'+struct.pack('>II',128,128)+bytes(9)+bytes([i])
            name=str(i)+'.png';(self.job/name).write_bytes(png)
            frames.append(dict(camera={'view_matrix':[1]*16,'projection_matrix':[1]*16},effect_state={'age':tick},phase=phase,scenario_id=scenario,state_id=scenario,elapsed_ticks=tick,screenshot=name,screenshot_sha256=hashlib.sha256(png).hexdigest(),render_contract=contract))
        data={'render_contract':contract,'phases':[f['phase'] for f in frames],'frames':frames,
              'scenarios':[{'id':'wave','phases':['wave_early','wave_late']},{'id':'jet','phases':['jet_active']}]}
        self.assertEqual(len(world_frames(data,self.job)),3)
        bad=copy.deepcopy(data);bad['frames'][1]['state_id']='other-wave'
        with self.assertRaisesRegex(ValueError,'inconsistent effect timeline'):world_frames(bad,self.job)
        bad=copy.deepcopy(data);bad['frames'][1]['elapsed_ticks']=1
        with self.assertRaisesRegex(ValueError,'inconsistent effect timeline'):world_frames(bad,self.job)
        bad=copy.deepcopy(data);bad['frames'][2]['scenario_id']='wave'
        with self.assertRaisesRegex(ValueError,'scenario_id'):world_frames(bad,self.job)
        bad=copy.deepcopy(data);bad['scenarios'][0]['phases'].append('jet_active')
        with self.assertRaisesRegex(ValueError,'exactly once'):world_frames(bad,self.job)

    def test_schema_reports_all_missing_fields_as_metadata(self):
        from engineering_acceptance import runtime_schema_errors
        errors=runtime_schema_errors({'mode':'gameplay','status':'passed','render_contract':{'capture_target':'offscreen_box'}},True)
        self.assertEqual(len(errors),6)
        self.assertTrue(any('phases array' in error for error in errors))
        self.assertIn('missing render_contract.renderer',errors)

    def test_render_schema_error_identifies_actual_fields_and_layer(self):
        from engineering_acceptance import world_frames
        with self.assertRaises(ValueError) as caught:
            world_frames({'render_contract':{'render_path':'world_event: prose','state_source':'real_unspawned_living_entity'}},self.job)
        message=str(caught.exception)
        for value in ('[test]','expected','actual','live_effect_instance','world_event: prose','renderer','Do not merely relabel'):
            self.assertIn(value,message)

    def test_received_proofs_resolve_aggregate_pending_without_rewriting_it(self):
        from engineering_acceptance import effective_report
        self.report['status']='passed';row=self.report['requirement_results'][1];row.update(status='pending',evidence=[{'method':'client_runtime','report':'flight.json'}])
        effective=effective_report(self.request,self.report,self.job)
        self.assertEqual(row['status'],'pending');self.assertEqual(effective['requirement_results'][1]['status'],'passed')
        validate_coverage(self.request,effective,self.job,self.receipt,self.client)
        runtime=json.loads((self.job/'flight.json').read_text());runtime['sha256']='wrong';(self.job/'flight.json').write_text(json.dumps(runtime))
        with self.assertRaisesRegex(ValueError,'sha256'):validate_coverage(self.request,effective_report(self.request,self.report,self.job),self.job,self.receipt,self.client)
    def test_missing_or_failed_client_proof_never_resolves_pending(self):
        from engineering_acceptance import effective_report
        self.report['status']='passed';row=self.report['requirement_results'][1];row.update(status='pending',evidence=[{'method':'client_runtime','report':'missing.json'}])
        self.assertEqual(effective_report(self.request,self.report,self.job)['requirement_results'][1]['status'],'pending')
    def test_failed_report_without_sha_is_not_infinite_external_wait(self):
        self.report['requirement_results'][1].update(status='pending',evidence=[])
        data={**self.receipt,'player_uuid':'alice','status':'failed','error':'mature smoke alpha expected=242 actual=69'};data.pop('sha256')
        path=self.job/'client-runtime-current.json';path.write_text(json.dumps(data))
        with self.assertRaisesRegex(ValueError,'actual=69'):validate_coverage(self.request,self.report,self.job,self.receipt,structural_only=True)
        data['status']='passed';path.write_text(json.dumps(data))
        with self.assertRaisesRegex(ValueError,'missing module sha256'):validate_coverage(self.request,self.report,self.job,self.receipt,structural_only=True)
    def test_terminal_runtime_failure_is_not_hidden_by_pending_aggregate(self):
        self.report['requirement_results'][1].update(status='pending',evidence=[])
        failed={**self.receipt,'player_uuid':'alice','status':'failed','error':'vertex colors out of range'}
        (self.job/'client-runtime-failed.json').write_text(json.dumps(failed))
        with self.assertRaisesRegex(ValueError,'vertex colors out of range'):
            validate_coverage(self.request,self.report,self.job,self.receipt,structural_only=True)
        failed['sha256']='stale-jar'
        (self.job/'client-runtime-failed.json').write_text(json.dumps(failed))
        validate_coverage(self.request,self.report,self.job,self.receipt,structural_only=True)
        failed['sha256']=self.receipt['sha256']
        failed['version']='old';(self.job/'client-runtime-failed.json').write_text(json.dumps(failed))
        validate_coverage(self.request,self.report,self.job,self.receipt,structural_only=True)
    def test_pending_alias_with_no_client_proof_waits_but_never_passes(self):
        for status in ('pending','awaiting_client'):
            row=self.report['requirement_results'][1];row.update(status=status,evidence=[])
            validate_coverage(self.request,self.report,self.job,self.receipt,structural_only=True)
            with self.assertRaisesRegex(ValueError,'Client runtime pending'):self.validate()
        self.report['requirement_results'][0].update(status='pending',evidence=[])
        with self.assertRaisesRegex(ValueError,'unverified original'):validate_coverage(self.request,self.report,self.job,self.receipt,structural_only=True)
    def test_world_visuals_reject_probe_only_and_changed_scale(self):
        from engineering_acceptance import world_frames
        with self.assertRaisesRegex(ValueError,'production scale'):world_frames({'phases':['cloud']},self.job)
        contract={'render_path':'world_event','state_source':'live_effect_instance','renderer':'NukeModel.render','world_scale':[1,1,1]}
        data={'render_contract':contract,'phases':['cloud'],'frames':[]}
        with self.assertRaisesRegex(ValueError,'counting vertices'):world_frames(data,self.job)
        import struct,hashlib
        png=b'\x89PNG\r\n\x1a\n'+struct.pack('>I',13)+b'IHDR'+struct.pack('>II',128,128)+bytes(9)
        (self.job/'world.png').write_bytes(png)
        frame={'phase':'cloud','state_id':'effect1','elapsed_ticks':30,'screenshot':'world.png','screenshot_sha256':hashlib.sha256(png).hexdigest(),'render_contract':contract}
        data['frames']=[frame];self.assertEqual(len(world_frames(data,self.job)),1)
        frame['render_contract']={**contract,'world_scale':[.055,.055,.055]}
        with self.assertRaisesRegex(ValueError,'differs from gameplay'):world_frames(data,self.job)
        frame['render_contract']=contract;data['phases'].append('fade')
        with self.assertRaisesRegex(ValueError,'missing captured'):world_frames(data,self.job)
        contract['world_scale']={'x':1,'y':1,'z':1};data['phases']=['cloud']
        self.assertEqual(len(world_frames(data,self.job)),1)
        data['phases']=['cloud','fade'];data['frames'].append({**frame,'phase':'fade','elapsed_ticks':60})
        with self.assertRaisesRegex(ValueError,'identical world screenshots'):world_frames(data,self.job)
    def test_rollout_does_not_restart_legacy_waiting_jobs(self):
        from engineering_acceptance import enabled
        config={'strict_requirement_acceptance':True,'strict_acceptance_created_since':'2026-11-02T12:00:00Z'}
        self.assertFalse(enabled(config,{'created_at':'2026-10-01T00:00:00Z'}))
        self.assertTrue(enabled(config,{'created_at':'2026-11-03T00:00:00Z'}))
        self.assertTrue(enabled(config,{'require_strict_acceptance':True}))
    def test_publication_rejects_explicit_manual_runtime_gate(self):
        from engineering_acceptance import validate_hooks
        (self.job/'Runtime.java').write_text(
            'requirement_results onClientMessage sendToServer client_pid phases '
            'status.addProperty("stage", ready ? "capturing" : "awaiting_item_in_hand");',
            encoding='utf-8')
        plan={'criteria':[{'method':'client_runtime'}]}
        with self.assertRaisesRegex(ValueError, 'manual stage awaiting_item_in_hand'):
            validate_hooks({}, self.job, plan)

    def test_publication_preflight_catches_missing_runtime_test_hook(self):
        from engineering_acceptance import validate_hooks
        source=self.job/'Client.java';source.write_text('class Client {}')
        with self.assertRaisesRegex(ValueError,'requirement_results'):validate_hooks(self.request,self.job)
        source.write_text('class Client { String field="requirement_results"; }')
        with self.assertRaisesRegex(ValueError,'runtime reporting hooks'):validate_hooks(self.request,self.job)
    def setUp(self):
        self.temp=tempfile.TemporaryDirectory();self.addCleanup(self.temp.cleanup);self.job=Path(self.temp.name)
        self.request={'user_mechanic_description':'Explosion destroys blocks. Expanding cloud.', 'requester_uuid':'alice'}
        self.receipt={'request_id':'r','target_key':'t','version':'1','sha256':'hash'}
        self.client={'client_pid':123}
        self.report={'checks':['blocks destroyed'],'requirement_results':[
            {**r,'status':'passed','evidence':[{'method':'server_gameplay','check':'blocks destroyed'}]} for r in requirements(self.request)]}
        self.report['requirement_results'][1]['evidence']=[{'method':'client_runtime','report':'flight.json','check':'cloud expands'}]
        (self.job/'flight.json').write_text(json.dumps({**self.receipt,'player_uuid':'alice','client_pid':123,'status':'passed','mode':'gameplay','phases':['flash','expansion','cloud'],'checks':['cloud expands']}))
    def validate(self):validate_coverage(self.request,self.report,self.job,self.receipt,self.client)
    def test_mega_tnt_style_partial_success_is_rejected(self):
        self.report={'status':'passed','checks':['cooldown works'],'limitations':'Explosion, mushroom and sound not tested'}
        with self.assertRaisesRegex(ValueError,'limitations'):self.validate()
        with self.assertRaisesRegex(ValueError,'limitations'):
            validate_coverage(self.request,self.report,self.job,self.receipt,structural_only=True)

    def test_structural_check_does_not_require_connected_client(self):
        (self.job/'flight.json').unlink()
        validate_coverage(self.request,self.report,self.job,self.receipt,structural_only=True)
    def test_honest_pending_client_is_not_an_implementation_failure(self):
        self.report['requirement_results'][1]['status']='awaiting_client'
        validate_coverage(self.request,self.report,self.job,self.receipt,structural_only=True)
        with self.assertRaisesRegex(ValueError,'Client runtime pending'):self.validate()
    def test_missing_or_partial_coverage_is_rejected(self):
        self.report.pop('requirement_results')
        with self.assertRaisesRegex(ValueError,'missing requirement_results'):self.validate()
        self.report['requirement_results']=[]
        with self.assertRaisesRegex(ValueError,'every original'):self.validate()
    def test_static_preview_does_not_prove_effect(self):
        self.report['requirement_results'][1]['evidence']=[{'method':'gui_preview','check':'visible'}]
        with self.assertRaisesRegex(ValueError,'required evidence'):self.validate()
    def test_invented_game_check_is_rejected(self):
        self.report['requirement_results'][0]['evidence'][0]['check']='fictional'
        with self.assertRaisesRegex(ValueError,'unknown gameplay'):self.validate()
    def test_missing_web_research_is_rejected(self):
        self.request['user_mechanic_description']='Internet reference.'
        self.report['requirement_results']=[{**requirements(self.request)[0],'status':'passed','evidence':[{'method':'web_reference'}]}]
        self.report['requirement_results'][0]['evidence']=[{'method':'web_reference'}]
        with self.assertRaisesRegex(ValueError,'internet research'):self.validate()
    def test_client_report_requires_live_identity_and_phases(self):
        row=self.report['requirement_results'][1]
        row['evidence']=[{'method':'client_runtime','report':'flight.json','check':'cloud expands'}]
        (self.job/'flight.json').unlink()
        with self.assertRaisesRegex(ValueError,'Client runtime pending'):self.validate()
        data={**self.receipt,'player_uuid':'alice','client_pid':123,'status':'passed','mode':'gameplay','phases':['flash','expansion','cloud'],'checks':['cloud expands']}
        path=self.job/'flight.json';path.write_text(json.dumps(data));self.validate()
        data['player_uuid']='bob';path.write_text(json.dumps(data))
        with self.assertRaisesRegex(ValueError,'requesting player'):self.validate()
    def test_changed_or_unverified_requirement_is_rejected(self):
        self.report['requirement_results'][0]['text']='Simpler wish'
        with self.assertRaisesRegex(ValueError,'original requirement'):self.validate()



class AgentCaptureIntegrityTests(unittest.TestCase):
 def test_identical_images_and_changed_camera_are_for_agent_to_judge(self):
  from engineering_acceptance import world_frames
  import tempfile,hashlib,struct
  with tempfile.TemporaryDirectory() as d:
   p=Path(d)/'frame.png';content=b'\x89PNG\r\n\x1a\n'+b'\0'*4+b'IHDR'+struct.pack('>II',64,64)+b'\0'*20;p.write_bytes(content)
   frame={'screenshot':p.name,'screenshot_sha256':hashlib.sha256(content).hexdigest()}
   result=world_frames({'frames':[frame,frame]},d,agent_visual=True)
   self.assertEqual(len(result),2)
   frame['screenshot_sha256']='wrong'
   with self.assertRaisesRegex(ValueError,'checksum'):world_frames({'frames':[frame]},d,agent_visual=True)
