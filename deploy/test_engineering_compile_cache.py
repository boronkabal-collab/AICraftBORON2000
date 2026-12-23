import tempfile,unittest
from pathlib import Path
from unittest.mock import patch
import build_dynamic_module as builder

class CompileCacheTests(unittest.TestCase):
 def test_reuse_and_source_resource_invalidation(self):
  with tempfile.TemporaryDirectory() as d:
   root=Path(d);source=root/'Example.java';resources=root/'resources';resources.mkdir()
   source.write_text('package aicraft.dynamic; public class Example { public int value(){return 1;} }')
   (resources/'asset.txt').write_text('first')
   with patch.object(builder,'ROOT',root):
    first=builder.compile_jar([source],'aicraft.dynamic.Example','v1',prepare=False,resources=resources)
    with patch.object(builder.subprocess,'run',side_effect=AssertionError('Cache hit must not compile')):
     again=builder.compile_jar([source],'aicraft.dynamic.Example','v2',prepare=False,resources=resources)
     self.assertEqual(first,again)
    source.write_text(source.read_text().replace('return 1','return 2'))
    changed=builder.compile_jar([source],'aicraft.dynamic.Example','v3',prepare=False,resources=resources)
    self.assertNotEqual(first,changed)
    (resources/'asset.txt').write_text('second')
    changed_asset=builder.compile_jar([source],'aicraft.dynamic.Example','v3',prepare=False,resources=resources)
    self.assertNotEqual(changed,changed_asset)
    good=changed_asset.read_bytes();changed_asset.write_bytes(b'corrupt')
    repaired=builder.compile_jar([source],'aicraft.dynamic.Example','v3',prepare=False,resources=resources)
    import zipfile
    self.assertTrue(zipfile.is_zipfile(repaired))

if __name__=='__main__':unittest.main()
