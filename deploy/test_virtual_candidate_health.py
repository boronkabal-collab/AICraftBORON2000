import json,tempfile,unittest,hashlib
from pathlib import Path
from virtual_test_controller import check_candidate_health
class HealthTests(unittest.TestCase):
 def test_health_and_exact_failure(self):
  with tempfile.TemporaryDirectory() as d:
   p=Path(d);(p/'responses').mkdir();(p/'test-active').mkdir()
   m=dict(request_id='r',test_run_id='run',target_key='item:x',version='v',sha256='hash')
   def read(f):return json.loads(f.read_text()) if f.exists() else {}
   active=p/'test-active'/(hashlib.sha256(b'item:x').hexdigest()[:32]+'.json');active.write_text(json.dumps(m))
   check_candidate_health(p,m,12,read)
   receipt=p/'responses/run.json';receipt.write_text(json.dumps({**m,'server_pid':12,'status':'runtime_failed','message':'Duplicate measurement: distance'}))
   with self.assertRaisesRegex(ValueError,'Duplicate measurement'):check_candidate_health(p,m,12,read)
   receipt.write_text(json.dumps({**m,'test_run_id':'stale','server_pid':12,'status':'runtime_failed'}))
   check_candidate_health(p,m,12,read)
   active.unlink()
   with self.assertRaisesRegex(ValueError,'unloaded'):check_candidate_health(p,m,12,read)
