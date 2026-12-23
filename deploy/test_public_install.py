"""Offline release checks. No system users, services, external credentials or game worlds."""
import importlib.util
import json
from pathlib import Path, PurePosixPath
import tempfile
import unittest
from unittest.mock import patch
import zipfile


REPO = Path(__file__).resolve().parents[1]
spec = importlib.util.spec_from_file_location('public_installer', REPO / 'installer/install.py')
setup = importlib.util.module_from_spec(spec)
spec.loader.exec_module(setup)


class FreshInstallCase(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name).resolve()

    def test_controller_only_uses_private_local_nodes(self):
        cfg = json.loads(setup.EXAMPLE.read_text(encoding='utf-8'))
        paths = {k: PurePosixPath(getattr(setup, k).as_posix()) for k in
                 ('ENGINE', 'API_KEY', 'EVIDENCE', 'POOL', 'JAVA')}
        with patch.multiple(setup, **paths):
            public = setup.controller_config(dict(cfg, api_key='unused'))
            self.assertNotIn('api_key', public)
            self.assertEqual(public['api_key_file'], '/etc/aicraft/openai.key')
            self.assertEqual(public['safety_classpath_file'], '/opt/aicraft-pool/classpath.txt')
            for field, value in (('isolated_pool', False), ('enabled', False),
                                 ('url', 'https://example.invalid'), ('mode', 'unknown')):
                with self.subTest(field=field), self.assertRaises(ValueError):
                    setup.controller_config(dict(cfg, test_environment={**cfg['test_environment'], field: value}))

    def test_only_clean_libraries_and_launcher_args_are_copied(self):
        for name in ('world/level.dat', 'mods/unrelated.jar', 'logs/latest.log', 'whitelist.json',
                     'libraries/dependencies.jar', 'libraries/example.txt', 'run.sh', setup.ARGS):
            dest = self.root / name
            dest.parent.mkdir(parents=True, exist_ok=True)
            dest.write_bytes(b'example')
        eula = self.root / 'eula.txt'
        eula.write_bytes(b'eula=false\n')
        with self.assertRaises(ValueError):
            setup.runtime_files(self.root)
        eula.write_bytes(b'eula=true\n')
        self.assertEqual(set(setup.runtime_files(self.root)),
                         {setup.ARGS, Path('libraries/dependencies.jar')})

    def test_detect_mixed_server_and_compiler_builds(self):
        package = 'com/watermelon0117/aicraft/dynamic/'
        classes = self.root / 'build/classes/java/main'
        (classes / package).mkdir(parents=True)
        bridge = classes / package / 'VirtualInputBridge.class'
        bridge.write_bytes(b'fixture')
        artifact = self.root / 'example.jar'
        with zipfile.ZipFile(artifact, 'w') as archive:
            for name in ('VirtualInputBridge', 'VirtualTestPlayer', 'DynamicModules',
                         'ReleaseSignatures', 'FixtureServerDriver'):
                archive.writestr(package + name + '.class', b'fixture')
        cp = self.root / 'build/dynamic-module-classpath.txt'
        cp.write_text(f'{classes}\n{artifact}\n', encoding='utf-8')
        self.assertEqual(setup.classpath_inputs(self.root, artifact), [artifact])
        bridge.write_bytes(b'other-build')
        with self.assertRaises(ValueError):
            setup.classpath_inputs(self.root, artifact)

    def test_installer_never_overwrites_existing_file(self):
        existing = self.root / 'example.txt'
        existing.write_bytes(b'keep')
        with self.assertRaises(FileExistsError):
            setup.write(existing, b'replace')
        self.assertEqual(existing.read_bytes(), b'keep')

    def test_runtime_files_cover_non_test_modules(self):
        listed = (setup.HERE / 'runtime-files.txt').read_text(encoding='utf-8').splitlines()
        self.assertEqual(len(set(listed)), len(listed))
        for name in listed:
            self.assertEqual(name, Path(name).name)
            self.assertFalse(name.startswith('test_'))
            self.assertTrue((REPO / 'deploy' / name).is_file(), name)
        expected = {p.name for p in (REPO / 'deploy').glob('*.py') if not p.name.startswith('test_')}
        self.assertEqual({name for name in listed if name.endswith('.py')}, expected)
        for unit in setup.SERVICES:
            self.assertTrue((setup.HERE / unit).is_file(), unit)

    def test_server_trust_and_node_separation(self):
        unit = (setup.HERE / 'minecraft-survival.service').read_text()
        self.assertIn('ExecStart=/bin/bash /opt/aicraft-pool/start-server.sh', unit)
        launch = (setup.HERE / 'start-server.sh').read_text()
        self.assertIn('-Daicraft.releaseKeys=/var/lib/aicraft-approvals', launch)
        self.assertNotIn('-Daicraft.test.', launch)
        template = (setup.HERE / 'aicraft-node@.service').read_text()
        self.assertIn('RootDirectory=/var/lib/aicraft-nodes/%i/root', template)
        self.assertIn('PrivateNetwork=yes', template)
        self.assertIn('User=aicraft-node-%i', template)
        self.assertIn('-Daicraft.test.main_server=true', template)
        self.assertNotIn('/etc/aicraft', template)
        self.assertNotIn('/var/lib/aicraft-pool', template)
        for cmd in (template, launch):
            self.assertIn('-Daicraft.items.webSearch=false', cmd)
