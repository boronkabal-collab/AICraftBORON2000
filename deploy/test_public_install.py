"""Offline release checks. No system users, services, external credentials or game worlds."""
import importlib.util
import json
import os
from pathlib import Path, PurePosixPath
import stat
import sys
import tempfile
import unittest
from unittest.mock import Mock, patch
import zipfile


REPO = Path(__file__).resolve().parents[1]
spec = importlib.util.spec_from_file_location('public_installer', REPO / 'installer/install.py')
setup = importlib.util.module_from_spec(spec)
spec.loader.exec_module(setup)
spec = importlib.util.spec_from_file_location('public_key_setup', REPO / 'installer/set_key.py')
credentials = importlib.util.module_from_spec(spec)
spec.loader.exec_module(credentials)


class FreshInstallCase(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name).resolve()
        self.settings = json.loads(setup.EXAMPLE.read_text(encoding='utf-8'))
        self.paths = {k: PurePosixPath(getattr(setup, k).as_posix()) for k in
                      ('ENGINE', 'EVIDENCE', 'POOL', 'JAVA')}

    def test_controller_only_uses_private_local_nodes(self):
        cfg = self.settings
        with patch.multiple(setup, **self.paths):
            public = setup.controller_config(cfg)
            self.assertNotIn('api_key', public)
            self.assertEqual(public['api_key_file'], cfg['api_key_file'])
            self.assertEqual(public['safety_classpath_file'], '/opt/aicraft-pool/classpath.txt')
            for field, value in (('isolated_pool', False), ('enabled', False),
                                 ('url', 'https://example.invalid'), ('mode', 'unknown')):
                with self.subTest(field=field), self.assertRaises(ValueError):
                    setup.controller_config(dict(cfg, test_environment={**cfg['test_environment'], field: value}))

    def test_controller_gets_the_same_provider_as_the_worker(self):
        for protocol, url, key in (
                ('responses', 'https://api.openai.com/v1', '/etc/aicraft/openai.key'),
                ('responses', 'https://provider.example/v1', '/etc/aicraft/provider.key'),
                ('chat_completions', 'https://provider.example/v1/tenant', '/etc/aicraft/provider.key'),
                ('chat_completions', 'https://provider.example/v1', '/etc/aicraft/qwen.key'),
                ('chat_completions', 'https://provider.example/v1', '/etc/aicraft/deepseek.key'),
                ('responses', 'https://api.openai.com/v1', '')):
            with self.subTest(protocol=protocol, url=url), patch.multiple(setup, **self.paths):
                settings = dict(self.settings, api_protocol=protocol, api_base=url, api_key_file=key,
                                chat_format='prompt', chat_thinking='enable_thinking_false',
                                chat_token_limit='max_completion_tokens', model='example/small:latest',
                                safety_model='example/review')
                config = setup.controller_config(settings)
                self.assertEqual(setup.credential_path(settings), Path(key) if key else None)
                for field in ('api_protocol', 'api_base', 'api_key_file', 'model', 'safety_model',
                              'chat_format', 'chat_thinking', 'chat_token_limit'):
                    self.assertEqual(config[field], settings[field])
                self.assertNotIn('test_environment', config)
                toml = setup.game_configuration(settings).decode()
                self.assertNotIn(url, toml)
                self.assertNotIn('/etc/aicraft/', toml)
                self.assertIn('"OpenAI Text Model" = "example/small:latest"', toml)

    def test_installer_rejects_mismatched_paths(self):
        official = '/etc/aicraft/openai.key'
        alternative = '/etc/aicraft/provider.key'
        for url, key in (
                ('https://api.openai.com/v1', alternative),
                ('https://api.openai.com.example/v1', official),
                ('https://api.openai.com:8443/v1', official),
                ('https://provider.example/v1', '/tmp/unknown'),
                ('https://provider.example/v1', '/etc/aicraft/../aicraft/provider.key'),
                ('https://provider.example/v1', None),
                ('http://127.0.0.1:8080/v1', ''),
                ('http://provider.example/v1', alternative)):
            with self.subTest(url=url, key=key), patch.multiple(setup, **self.paths), \
                    self.assertRaises((ValueError, setup.provider.ProviderError)):
                setup.controller_config(dict(self.settings, api_base=url, api_key_file=key))

    def test_reserved_names_and_path_components_are_invalid(self):
        for label in ('openai', '', '.', '..', 'extra.key', '../key', 'abc/def', 'A', '1', 'x'*33, None):
            with self.subTest(label=label), self.assertRaises(ValueError):
                credentials.provider_path(label)
        self.assertEqual(credentials.provider_path('test_1-beta').as_posix(), '/etc/aicraft/test_1-beta.key')

    def test_model_interpolation_cannot_add_toml_fields(self):
        model = 'vendor/model:tag_1@value+2'
        text = setup.game_configuration(dict(self.settings, model=model)).decode()
        key = '"OpenAI Text Model" = '
        encoded, = [line[len(key):] for line in text.splitlines() if line.startswith(key)]
        self.assertEqual(json.loads(encoded), model)
        try:
            import tomllib
        except ImportError:
            pass  # The installer targets Python 3.12. Older dev hosts can check the encoding above.
        else:
            table = tomllib.loads(text)['Configs for AICraftingTable']
            self.assertEqual(table['OpenAI Text Model'], model)
            self.assertEqual(table['OpenAI API Base'], 'http://127.0.0.1:18085/v1')
        for invalid in ('', ' ', None, 1, '\ud800', 'text\x00', 'foo#bar', '"quote"', 'a'*161,
                        'text\n"OpenAI Key File" = "changed"'):
            with self.subTest(invalid=invalid), self.assertRaises(ValueError):
                setup.game_configuration(dict(self.settings, model=invalid))

    def test_key_rotation_keeps_the_other_file_and_never_echoes_a_value(self):
        first, second = self.root / 'openai.key', self.root / 'provider.key'
        third = self.root / 'qwen.key'
        with patch.multiple(credentials, KEY=first, INSTALLED=self.root/'absent'), \
                patch.object(credentials, 'check_directory'), patch.object(os, 'umask'), \
                patch.object(os, 'geteuid', return_value=0, create=True), \
                patch.object(credentials.sys.stdin, 'isatty', return_value=True), \
                patch.object(credentials.getpass, 'getpass') as prompt, patch('builtins.print') as output:
            for args, text in (([], 'x'*24), (['--provider'], 'y'*24), (['--provider'], 'z'*24),
                               (['--provider', 'qwen'], 'q'*20 + '+~/==')):
                prompt.return_value = text
                with patch.object(credentials.sys, 'argv', ['set_key.py', *args]):
                    credentials.main()
                self.assertNotIn(text, repr(output.call_args_list))
            self.assertEqual(first.read_text().strip(), 'x'*24)
            self.assertEqual(second.read_text().strip(), 'z'*24)
            self.assertEqual(third.read_text().strip(), 'q'*20 + '+~/==')
            for bad in ('x\ninvalid', 'bad key', 'キー'):
                with self.assertRaises(SystemExit) as result:
                    credentials.store(second, bad)
                self.assertNotIn(bad, str(result.exception))
            with patch.object(os, 'replace', side_effect=OSError), self.assertRaises(OSError):
                credentials.store(second, 'w'*24)
            self.assertEqual(second.read_text().strip(), 'z'*24)
            self.assertEqual(set(self.root.iterdir()), {first, second, third})

    def test_no_secret_echo_fallback_or_unknown_option_logging(self):
        with patch.multiple(credentials, KEY=self.root/'openai.key'), \
                patch.object(credentials, 'check_directory'), patch.object(os, 'umask'), \
                patch.object(os, 'geteuid', return_value=0, create=True), \
                patch.object(credentials.sys.stdin, 'isatty', return_value=True), \
                patch.object(credentials.getpass, 'getpass', side_effect=credentials.getpass.GetPassWarning) as prompt:
            for args in (['--unknown', 'sensitive'], ['--provider', '../sensitive'], []):
                with patch.object(sys, 'argv', ['set_key.py', *args]), self.assertRaises(SystemExit) as result:
                    credentials.main()
                self.assertNotIn('sensitive', str(result.exception))
            self.assertEqual(prompt.call_count, 1)
            self.assertFalse(any(self.root.iterdir()))

    def test_deferred_profile_storage_and_credential_separation(self):
        spec = importlib.util.spec_from_file_location('install_extras', setup.HERE / 'extras.py')
        extras = importlib.util.module_from_spec(spec)
        with patch.dict(sys.modules, {'pwd': Mock()}):
            spec.loader.exec_module(extras)
        for key in ('', '/etc/aicraft/openai.key', '/etc/aicraft/qwen.key'):
            with self.subTest(key=key):
                home = self.root / (Path(key).stem or 'deferred')

                def local(path):
                    return home / PurePosixPath(path).relative_to('/')

                for name in ('/opt/aicraft-engineer/build', '/opt/minecraft-survival/config', '/var/lib'):
                    local(name).mkdir(parents=True)
                expected = Path(key) if key else None
                with patch.multiple(extras, GAME=local('/opt/minecraft-survival'),
                                    ENGINE=local('/opt/aicraft-engineer'), Path=local), \
                        patch.object(extras.shutil, 'chown') as change_owner, \
                        patch.object(extras, 'grant_access') as grant, \
                        patch.object(extras.pwd, 'getpwnam', side_effect=KeyError), \
                        patch.object(extras.subprocess, 'run') as command:
                    extras.install(REPO, expected, setup.game_configuration(self.settings))
                    self.assertEqual(command.call_count, 1)
                    if key:
                        grant.assert_called_once_with(expected)
                    else:
                        grant.assert_not_called()
                    store = local('/var/lib/aicraft-providers')
                    self.assertTrue(store.is_dir())
                    self.assertFalse(any(store.iterdir()))
                    change_owner.assert_any_call(store, 'aicraft-engineer', 'aicraft-engineer')
                    if os.name == 'posix':
                        self.assertEqual(stat.S_IMODE(store.stat().st_mode), 0o700)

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
        self.assertIn('-/etc/aicraft', unit)  # Directory can be absent until the first manual key.
        self.assertIn('/var/lib/aicraft-providers', unit)
        items = (setup.HERE / 'aicraft-items.service').read_text()
        self.assertIn('/var/lib/aicraft-providers', next(x for x in items.splitlines() if x.startswith('ReadWritePaths=')))
        self.assertIn('ProtectSystem=strict', (setup.HERE / 'aicraft-engineer.service').read_text())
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
