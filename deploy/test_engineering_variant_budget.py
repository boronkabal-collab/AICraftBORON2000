import json,tempfile,unittest,zipfile
from pathlib import Path
from engineering_variant_budget import reserve,status

class VariantBudgetTests(unittest.TestCase):
 def test_fifth_is_last_and_restart_does_not_reset(self):
  with tempfile.TemporaryDirectory() as d:
   root=Path(d);job=root/'job';jar=root/'candidate.jar'
   for i in range(1,6):
    with zipfile.ZipFile(jar,'w') as z:z.writestr('Entry.class',str(i))
    r=reserve(job,jar,'v'+str(i));self.assertEqual(r['current'],i)
   self.assertEqual(status(job)['remaining'],0)
   self.assertEqual(reserve(job,jar,'renamed')['used'],5)
   with zipfile.ZipFile(jar,'w') as z:z.writestr('Entry.class','sixth')
   with self.assertRaisesRegex(ValueError,'variant_limit'):reserve(job,jar,'v5')
   self.assertEqual(status(job)['used'],5)
 def test_existing_tested_versions_are_counted(self):
  with tempfile.TemporaryDirectory() as d:
   root=Path(d)
   for i in range(1,7):(root/('gameplay-v'+str(i)+'.json')).write_text(json.dumps({'version':'v'+str(i)}))
   self.assertEqual(status(root)['used'],6)
   jar=root/'candidate.jar';jar.write_bytes(b'new')
   with self.assertRaisesRegex(ValueError,'variant_limit'):reserve(root,jar,'v7')
 def test_repair_stops_after_fifth_without_resetting_counters(self):
  with tempfile.TemporaryDirectory() as d:
   job=Path(d)/'jobs'/'a';job.mkdir(parents=True)
   counters=job/'mechanic-variants.json'
   counters.write_text(json.dumps({'variants':[{'version':str(i)} for i in range(5)]}))
   before=counters.read_bytes()
   jar=Path(d)/'new.jar';jar.write_bytes(b'changed production code')
   with self.assertRaisesRegex(ValueError,'variant_limit'):
    reserve(job,jar,'v6')
   self.assertEqual(counters.read_bytes(),before)
 def test_fixture_repairs_and_version_rename_do_not_spend_model_variant(self):
  from engineering_variant_budget import implementation_fingerprint
  with tempfile.TemporaryDirectory() as d:
   root=Path(d);p=root/'Turret.java'
   p.write_text("""class Turret { String VERSION="v1";
 void fire(){damage(6);}
 void fixtureInput(){press(10);}
}""")
   a=implementation_fingerprint(root,'v1')
   p.write_text(p.read_text().replace('v1','v2').replace('press(10)','press(80)'))
   (root/'TurretFixtureClient.java').write_text('new fixture input implementation')
   self.assertEqual(a,implementation_fingerprint(root,'v2'))
   p.write_text(p.read_text().replace('damage(6)','damage(9)'))
   self.assertNotEqual(a,implementation_fingerprint(root,'v2'))
if __name__=='__main__':unittest.main()
