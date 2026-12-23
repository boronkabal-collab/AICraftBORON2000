import unittest,json
from engineering_file_limits import encode
class SizeTests(unittest.TestCase):
 def test_realistic_plan(self):
  self.assertEqual(json.loads(encode('fixture-plans/actor.json',{'item':'x'*20000}))['item'],'x'*20000)
 def test_utf8_overflow(self):
  with self.assertRaisesRegex(ValueError,'UTF-8 bytes'):
   encode('/world/aicraft/engineering/requests/id.json',{'item':'я'*140000})
 def test_compact_preserves_data(self):
  v={'rows':[0]*80000};text=encode('/world/aicraft/engineering/requests/id.json',v)
  self.assertLessEqual(len(text.encode()),262144);self.assertEqual(json.loads(text),v)
 def test_oversize_plan(self):
  with self.assertRaises(ValueError):encode('fixture-plans/actor.json',{'x':'a'*1048576})
 def test_nonprotocol_not_limited(self):
  self.assertEqual(json.loads(encode('state.json',{'x':'a'*1048576}))['x'],'a'*1048576)
