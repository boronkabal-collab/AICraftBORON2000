import json,tempfile,unittest
from pathlib import Path
import engineering_prd as prd
from engineering_test_contract import save,assemble
class ContractTests(unittest.TestCase):
 def setUp(self):
  self.tmp=tempfile.TemporaryDirectory();self.addCleanup(self.tmp.cleanup);self.job=Path(self.tmp.name)
  self.req={'request_id':'r','target_key':'t','requester_uuid':'u','user_mechanic_description':'A custom effect.'}
  self.plan={'request_fingerprint':prd.fingerprint(self.req),'criteria':[{'id':'AC1','source_id':'req-1','method':'server_gameplay'},{'id':'AC2','source_id':'req-1','method':'client_runtime'}]}
  prd.write(self.job/'prd.json',self.plan)
  self.contract=[{'id':'target','criterion_id':'AC1','method':'server_gameplay','operator':'eq','expected_json':'true'},{'id':'visible','criterion_id':'AC2','method':'client_runtime','operator':'gte','expected_json':'1'}]
  save(self.job,self.req,self.contract)
  self.report={'request_id':'r','target_key':'t','version':'v','sha256':'h','status':'passed','checks':[],'prd_fingerprint':prd.fingerprint(self.req),'assertion_results':[{'id':'target','actual':True}]}
  self.runtime={'request_id':'r','target_key':'t','version':'v','sha256':'h','player_uuid':'u','assertion_results':[{'id':'visible','actual':2}]}
 def write_runtime(self):prd.write(self.job/'client-runtime-v.json',self.runtime)
 def test_json_numeric_equality_preserves_boolean_and_value_checks(self):
  from engineering_test_contract import measured_equal
  self.assertTrue(measured_equal(6.0,6))
  self.assertTrue(measured_equal(6,6.0))
  self.assertFalse(measured_equal(True,1))
  self.assertFalse(measured_equal(6.1,6))
  self.assertFalse(measured_equal(float('nan'),float('nan')))
 def test_builds_links_without_model_written_rows(self):
  self.write_runtime();v=assemble(self.req,self.report,self.job)
  self.assertEqual(v['requirement_results'][0]['status'],'passed')
  self.assertEqual({p['method'] for p in v['requirement_results'][0]['evidence']},{'server_gameplay','client_runtime'})
  prd.check_criteria(self.job,self.req,v)
 def test_missing_runtime_waits(self):
  v=assemble(self.req,self.report,self.job);self.assertEqual(v['requirement_results'][0]['status'],'awaiting_client')
 def test_missing_measurement_is_report_error(self):
  self.runtime['assertion_results']=[];self.write_runtime()
  with self.assertRaisesRegex(ValueError,r'\[report\]'):assemble(self.req,self.report,self.job)
 def test_false_measurement_overrides_passed(self):
  self.report['assertion_results'][0]['actual']=False
  with self.assertRaisesRegex(ValueError,r'\[test\]'):assemble(self.req,self.report,self.job)
 def test_contract_cannot_be_weakened(self):
  self.contract[0]['expected_json']='false'
  with self.assertRaisesRegex(ValueError,'frozen'):save(self.job,self.req,self.contract)
 def test_other_player_not_used(self):
  self.runtime['player_uuid']='other';self.write_runtime()
  self.assertEqual(assemble(self.req,self.report,self.job)['requirement_results'][0]['status'],'awaiting_client')
 def test_boolean_cannot_pass_numeric_threshold(self):
  self.runtime['assertion_results'][0]['actual']=True;self.write_runtime()
  with self.assertRaisesRegex(ValueError,r'\[test\]'):assemble(self.req,self.report,self.job)
 def test_duplicate_measurement_rejected(self):
  self.report['assertion_results']*=2
  with self.assertRaisesRegex(ValueError,r'\[report\]'):assemble(self.req,self.report,self.job)


class AgentVisualContractTests(ContractTests):
 def use_agent_contract(self):
  (self.job/'test-contract.json').unlink()
  self.req['visual_acceptance_mode']='agent'
  self.contract[1]['operator']='agent_visual';self.contract[1]['expected_json']='true'
  save(self.job,self.req,self.contract)
  self.runtime['assertion_results']=[];self.write_runtime()
 def test_visual_needs_actual_reviewer(self):
  self.use_agent_contract()
  self.assertEqual(assemble(self.req,self.report,self.job)['criteria_results'][1]['status'],'awaiting_client')
 def test_review_replaces_visual_measurement(self):
  self.use_agent_contract()
  prd.write(self.job/'agent-visual-verdict.json',{'accepted':True,'request_id':'r','target_key':'t','version':'v','jar_sha256':'h'})
  self.assertEqual(assemble(self.req,self.report,self.job)['criteria_results'][1]['status'],'passed')
 def test_wrong_artifact_review_cannot_pass(self):
  self.use_agent_contract()
  prd.write(self.job/'agent-visual-verdict.json',{'accepted':True,'request_id':'r','target_key':'t','version':'v','jar_sha256':'other'})
  self.assertEqual(assemble(self.req,self.report,self.job)['criteria_results'][1]['status'],'awaiting_client')
 def test_visual_verdict_does_not_override_gameplay(self):
  self.use_agent_contract();self.report['assertion_results'][0]['actual']=False
  with self.assertRaisesRegex(ValueError,r'\[test\]'):assemble(self.req,self.report,self.job)


class ActionLinkRegressionTests(ContractTests):
 def action_view(self,action_id='real-use',acted=True,sha='h'):
  self.write_runtime()
  self.report['requirement_results']=[{'id':'req-1','text':self.req['user_mechanic_description'],'status':'passed','evidence':[{'method':'integration_action','action_id':action_id}]}]
  self.report['action_results']=[{'action_id':'real-use','level':'SERVER_HANDLER','handler_acted':acted,'jar_sha256':sha}]
  return assemble(self.req,self.report,self.job)
 def test_assembler_derives_fingerprint_from_validated_frozen_contract(self):
  self.report.pop('prd_fingerprint');self.write_runtime()
  v=assemble(self.req,self.report,self.job)
  self.assertEqual(v['prd_fingerprint'],self.plan['request_fingerprint'])
  self.assertNotIn('prd_fingerprint',self.report)
 def test_assembly_preserves_real_handler_proof_without_mutating_source(self):
  from engineering_acceptance import _action_gate
  v=self.action_view()
  self.assertIn({'method':'integration_action','action_id':'real-use'},v['requirement_results'][0]['evidence'])
  self.assertEqual(len(self.report['requirement_results'][0]['evidence']),1)
  v['requirement_results'][0]['text']='ПКМ — прыжок'
  _action_gate(v,{'sha256':'h'})
 def test_dangling_link_still_fails(self):
  from engineering_acceptance import _action_gate
  v=self.action_view(action_id='invented');v['requirement_results'][0]['text']='ПКМ — прыжок'
  with self.assertRaisesRegex(ValueError,'not found'):_action_gate(v,{'sha256':'h'})
 def test_non_acted_handler_still_fails(self):
  from engineering_acceptance import _action_gate
  v=self.action_view(acted=False);v['requirement_results'][0]['text']='ПКМ — прыжок'
  with self.assertRaisesRegex(ValueError,'no acted'):_action_gate(v,{'sha256':'h'})
 def test_other_jar_action_still_fails(self):
  from engineering_acceptance import _action_gate
  v=self.action_view(sha='other')
  with self.assertRaisesRegex(ValueError,'different JAR'):_action_gate(v,{'sha256':'h'})
