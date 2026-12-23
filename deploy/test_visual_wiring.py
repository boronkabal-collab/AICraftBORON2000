import json
import tempfile
import unittest
import zipfile
from pathlib import Path
from engineering_visual_wiring import prepare, select, META, ENTRY
from report_preflight import prepare_report_sources


class Wiring(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.root = Path(self.tmp.name)

    def source(self, name, code):
        path = self.root/(name+'.java')
        path.write_text('package aicraft.dynamic;\n'+code, encoding='utf-8')
        return path

    def test_replaced_input_still_has_independent_scene(self):
        quick = self.source('QuickInputClient', 'class QuickInputClient { void onLoad(){Client.install(scope);} }')
        client = self.source('Client', 'class Client { static void install(ClientModuleScope scope){TimelinePreview.install(scope);}}')
        sources = prepare_report_sources([quick, client])
        self.assertNotEqual(next(p for p in sources if p.stem=='QuickInputClient'), quick)
        result = prepare(sources, self.root)
        wrapper = result[-1].read_text()
        self.assertEqual(wrapper.count('Client.install(scope);'), 1)
        self.assertIn('new QuickInputClient().onLoad(scope);', wrapper)
        self.assertEqual(client.read_text().count('TimelinePreview.install'), 1)

    def test_explicit_client_lifecycle_forwarded(self):
        source = self.source('Client', 'class Client implements DynamicClientMechanic {public void onLoad(ClientModuleScope scope){OwnerVisualCapture.install(scope);}}')
        wrapper = prepare([source], self.root)[-1].read_text()
        self.assertIn('delegate.onServerMessage(channel,data)', wrapper)
        self.assertIn('delegate.onUnload()', wrapper)
        self.assertEqual(wrapper.count('delegate.onLoad(scope)'), 1)

    def test_manifest_selects_wrapper_without_overriding_other_client(self):
        jar = self.root/'module.jar'
        with zipfile.ZipFile(jar,'w') as z:
            z.writestr(META,json.dumps({'entry':ENTRY,'provider':'aicraft.dynamic.Client'}))
        for requested in [None, '', 'aicraft.dynamic.QuickInputClient', 'aicraft.dynamic.Client']:
            self.assertEqual(select(jar,requested),ENTRY)
        self.assertEqual(select(jar,'aicraft.dynamic.Other'),'aicraft.dynamic.Other')

    def test_no_scene_does_not_fabricate_capture(self):
        source = self.source('Server', 'class Server {}')
        self.assertEqual(prepare([source],self.root),[source])

    def test_invalid_producer_fails_before_wait(self):
        source = self.source('Client', 'class Client {void something(){TimelinePreview.install(scope);}}')
        with self.assertRaisesRegex(ValueError,'must implement'):
            prepare([source],self.root)

    def test_multiple_producers_do_not_duplicate_capture(self):
        sources = [self.source(n,'class '+n+' {static void install(ClientModuleScope scope){TimelinePreview.install(scope);}}') for n in ['A','B']]
        with self.assertRaisesRegex(ValueError,'one scene entry'):
            prepare(sources,self.root)

    def test_parallel_assembly_is_content_addressed(self):
        a = self.source('A','class A {static void install(ClientModuleScope scope){TimelinePreview.install(scope);}}')
        b = self.source('B','class B {static void install(ClientModuleScope scope){TimelinePreview.install(scope);}}')
        self.assertNotEqual(prepare([a],self.root)[-1],prepare([b],self.root)[-1])

    def test_concurrent_identical_wrappers_are_atomic(self):
        from concurrent.futures import ThreadPoolExecutor
        source = self.source('Client','class Client {static void install(ClientModuleScope scope){TimelinePreview.install(scope);}}')
        expected = prepare([source],self.root)[-1].read_text()
        def run(_):
            path = prepare([source],self.root)[-1]
            self.assertEqual(path.read_text(),expected)
            self.assertEqual(json.loads(path.with_name('metadata.json').read_text())['entry'],ENTRY)
        with ThreadPoolExecutor(max_workers=8) as pool:
            list(pool.map(run,range(32)))


if __name__ == '__main__':
    unittest.main()
