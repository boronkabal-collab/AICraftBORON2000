"""Offline controller tests using throwaway requests, a local JAR and no game/model."""
import base64
from contextlib import contextmanager
import hashlib
import io
import json
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
import unittest
from unittest.mock import Mock, patch
from uuid import uuid4
import zipfile

import engineering_prd
import provider_profiles
from engineering_stop import StopRequested

if os.name == 'nt':
    with patch.dict(sys.modules, {'pwd': Mock()}):
        import pool_control as control
else:
    import pool_control as control


def write(path, data):
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_bytes(data if isinstance(data, bytes) else json.dumps(data).encode())


class LoadReceiptCase(unittest.TestCase):
    def test_isolated_load_receipt_is_bound_to_attempt_and_build(self):
        manifest = dict(request_id=uuid4().hex[:24], test_run_id=uuid4().hex, version='v1',
                        target_key='generated:clock', sha256='d' * 64, test_player_uuid=str(uuid4()),
                        entry_class='aicraft.dynamic.Clock')
        receipt = dict(manifest, status='loaded', server_pid=42)
        control.runner.require_loaded(receipt, manifest, 42)
        for field in receipt:
            with self.subTest(field=field):
                with self.assertRaises(ValueError):
                    control.runner.require_loaded({**receipt, field: 'other'}, manifest, 42)
                partial = receipt.copy()
                del partial[field]
                with self.assertRaises(ValueError):
                    control.runner.require_loaded(partial, manifest, 42)


class ControllerCase(unittest.TestCase):
    def stub(self, obj, name, *args, **kwargs):
        replacement = patch.object(obj, name, *args, **kwargs)
        self.addCleanup(replacement.stop)
        return replacement.start()

    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        root = Path(tmp.name).resolve()
        self.root = root
        self.stub(provider_profiles, 'ROOT', root / 'profiles')
        self.ident = uuid4().hex[:24]
        state, engine, app = root / 'state', root / 'engine', root / 'app'
        live = root / 'world/aicraft/engineering'
        settings = patch.multiple(control, STATE=state, ENGINE=engine, APP=app, LIVE=live,
                                  POOL=state / 'queue', APPROVALS=root / 'approvals',
                                  POLICY=app / 'controller.json', JOBS=engine / 'jobs')
        settings.start()
        self.addCleanup(settings.stop)
        self.addCleanup(control.pool.wait_for_resets, control.POOL, 5)
        self.job = control.JOBS / self.ident
        for directory in (state / 'runs', state / 'verdicts', state / 'grants', live / 'inbox',
                          live / 'modules', control.APPROVALS, self.job):
            directory.mkdir(parents=True)
        self.config = dict(model='test', safety_reasoning_effort='medium', bounded_testing={})
        write(control.POLICY, self.config)
        write(app / 'pins.json', {})
        self.req = dict(request_id=self.ident, requester_uuid=str(uuid4()), target_key='generated:clock',
                        world_path=str(live.parents[1]), status='processing', item_name='Clock',
                        user_mechanic_description='Slow nearby mobs for two seconds')
        self.request_file = live / 'requests' / (self.ident + '.json')
        write(self.request_file, self.req)
        self.worker = self.stub(control.subprocess, 'run', side_effect=self.allow)
        self.stub(control.runner, 'healthy', return_value=True)
        self.stub(control.runner, 'reset', return_value=True)
        self.run_node = self.stub(control.runner, 'run', side_effect=AssertionError('Unexpected game run'))
        self.archive = self.stub(control, 'archive', side_effect=lambda folder, result: result)
        if os.name == 'nt':
            # Windows lacks dir_fd, fchown and pwd. Keep real files under the temporary root.
            self.stub(control, 'bounded', self.windows_read)
            self.stub(control.runner, 'bounded', self.windows_read)
            self.stub(control, 'parent', self.windows_parent)
            self.stub(control, 'put', lambda path, payload, *a, **k: write(path, payload))
        else:
            # Exercise the real no-follow and atomic file operations without system accounts.
            self.stub(control, 'put', lambda path, payload, account=None, mode=0o640:
                      control.runner.put(path, payload, mode=mode))

    @contextmanager
    def windows_parent(self, path):
        self.assertTrue(path.resolve().is_relative_to(self.root))
        yield path.parent, path.name

    def windows_read(self, path, limit=2_000_000):
        self.assertTrue(path.resolve().is_relative_to(self.root))
        data = path.read_bytes()
        if len(data) > limit:
            raise ValueError('File exceeds size limit')
        return data

    @staticmethod
    def verdict(**result):
        return subprocess.CompletedProcess(['mock-review'], 0, stdout=json.dumps(result).encode())

    def allow(self, args, **kwargs):
        body = json.loads(kwargs['input'])
        cfg, req = body['config'], body['request']
        if 'jar' in body:
            with tempfile.TemporaryDirectory(dir=self.root) as tmp:
                for name, encoded in body['sources'].items():
                    (Path(tmp) / name).write_bytes(base64.b64decode(encoded))
                identity = control.safety.inspect_candidate(cfg, req, base64.b64decode(body['jar']), Path(tmp))
            stage = 'safety_candidate'
        else:
            identity = control.safety.inspect_request(req)
            stage = 'safety_request'
        if '_profile_revision' in cfg:
            identity['profile_revision']=cfg['_profile_revision']
        return self.verdict(**identity, approved=True, stage=stage, model=cfg.get('safety_model') or cfg['model'],
                            effort=cfg['safety_reasoning_effort'])


class ControllerRequestTests(ControllerCase):
    def check(self):
        return control.handle('check', {'request_id': self.ident})

    def test_profile_switch_invalidates_cached_verdict_even_for_same_model(self):
        fields=dict(provider_profiles.defaults('custom1'),api_base='https://api.example.com/v1',
                    model='provider/coder:7b')
        profile=provider_profiles.ROOT/'profiles.json'
        for revision,expected in [('first',1),('first',1),('second',2)]:
            write(profile,dict(active='custom1',revision=revision,
                               accounts={'custom1':dict(fields=fields,key='synthetic-key-for-tests')}))
            profile.chmod(0o600)
            self.check()
            self.assertEqual(self.worker.call_count,expected)
            payload=json.loads(self.worker.call_args.kwargs['input'])
            self.assertEqual(payload['config']['safety_model'],fields['model'])
            self.assertEqual(payload['config']['_profile_revision'],revision)
            self.assertNotIn('synthetic-key-for-tests',json.dumps(payload))

    def test_only_active_production_requests_and_owner_stop(self):
        with self.assertRaises(ValueError):
            control.validate_request('../bad')
        for key, value in (('request_id', 'a' * 24), ('world_path', 'elsewhere'),
                           ('requester_uuid', 'unknown'), ('status', 'cancelled'),
                           ('target_key', 'item:minecraft:apple')):
            with self.subTest(field=key), self.assertRaises(ValueError):
                write(self.request_file, dict(self.req, **{key: value}))
                self.check()
        write(self.request_file, self.req)
        write(control.LIVE / 'stop-requests' / self.request_file.name, self.req)
        with self.assertRaises(StopRequested):
            self.check()
        self.worker.assert_not_called()

    def test_controller_rejects_missing_auth_before_request_processing(self):
        write(control.ENGINE / 'build/test-environment-token.txt', b'local-test-only')
        handler = object.__new__(control.Handler)
        handler.connection = Mock()
        handler.headers = {}
        handler.reply = Mock()
        handler.do_POST()
        handler.reply.assert_called_once_with(401, {})
        self.worker.assert_not_called()

    def test_static_check_always_precedes_review_and_cache(self):
        self.assertEqual(self.check(), {'status': 'approved',
            'request_sha256':control.safety.inspect_request(self.req)['request_sha256']})
        self.check()
        self.assertEqual(self.worker.call_count, 1)
        write(self.request_file, dict(self.req, files=['sample.jar']))
        with self.assertRaises(control.safety.SafetyError):
            self.check()
        self.assertEqual(self.worker.call_count, 1)
        write(self.request_file, dict(self.req, requester_uuid=str(uuid4())))
        self.check()
        write(control.POLICY, dict(self.config, safety_model='other-model'))
        self.check()
        self.assertEqual(self.worker.call_count, 3)

    def test_refusal_is_cached_but_unavailability_and_wrong_identity_are_not(self):
        self.worker.side_effect = [
            self.verdict(approved=False, unavailable=True),
            self.verdict(approved=True, request_id='wrong'),
            self.verdict(approved=False, error='Denied')]
        with self.assertRaises(control.safety.SafetyUnavailable):
            self.check()
        with self.assertRaisesRegex(control.safety.SafetyError, 'identity'):
            self.check()
        for _ in range(2):
            with self.assertRaisesRegex(control.safety.SafetyError, 'Denied'):
                self.check()
        self.assertEqual(self.worker.call_count, 3)


@unittest.skipUnless(shutil.which('javac'), 'A local JDK 21 compiler is required for the JAR fixture')
class ControllerReleaseTests(ControllerCase):
    SOURCE = b'package aicraft.dynamic; public class Main { public int radius() { return 2; } }'

    @classmethod
    def setUpClass(cls):
        with tempfile.TemporaryDirectory() as tmp:
            folder = Path(tmp)
            (folder / 'Main.java').write_bytes(cls.SOURCE)
            subprocess.run(['javac', '--release', '21', '-proc:none', '-d', tmp, 'Main.java'], cwd=tmp,
                           check=True, stdin=subprocess.DEVNULL, timeout=45)
            stream = io.BytesIO()
            with zipfile.ZipFile(stream, 'w') as archive:
                archive.write(folder / 'aicraft/dynamic/Main.class', 'aicraft/dynamic/Main.class')
            cls.content = stream.getvalue()

    def setUp(self):
        super().setUp()
        self.source = control.ENGINE / 'deploy/dynamic' / self.ident / 'Main.java'
        self.jar = control.ENGINE / 'build/dynamic-modules/module.jar'
        write(self.source, self.SOURCE)
        write(self.jar, self.content)
        fp = engineering_prd.fingerprint(self.req)
        write(self.job / 'prd.json', {'request_fingerprint': fp})
        write(self.job / 'test-contract.json', {'prd_fingerprint': fp, 'checks': [{'id': 'radius'}]})
        self.digest = hashlib.sha256(self.content).hexdigest()
        self.task = dict(request_id=self.ident, version='v1', entry='aicraft.dynamic.Main',
                         jar_path=str(self.jar), jar_sha256=self.digest)
        self.manifest, _ = control.proposal(self.req, self.task)
        self.grant = control.STATE / 'grants' / self.ident / self.digest
        self.nonce = uuid4().hex + '.json'
        self.run_node.side_effect = self.simulate_run

    def simulate_run(self, node, task):
        run = uuid4().hex
        task['_pool_before_load'](run)
        folder = control.STATE / 'runs' / run
        report = folder / 'job/gameplay-v1.json'
        result = dict(status='passed', request_id=self.ident, jar_sha256=self.digest, version='v1',
                      run_id=run, gameplay_report=str(report), production_action_observed=True,
                      environment_mode='server_virtual_player', isolated_node=node, test_stage='full')
        write(report, {'status': 'passed'})
        write(folder / 'raw-result.json', result)
        return result

    def validate(self, **overrides):
        return control.handle('run', {**self.task, **overrides})

    def publish(self, **changes):
        return control.handle('publish', dict(manifest={**self.manifest, **changes}, name=self.nonce))

    def assert_no_publication(self):
        for folder in ('inbox', 'modules'):
            self.assertFalse(list((control.LIVE / folder).iterdir()))
        self.assertFalse((self.grant / 'publication.json').exists())

    def test_invalid_proposal_and_missing_contract_stop_before_review(self):
        for item in (dict(jar_sha256='0' * 64), dict(entry='invalid'), dict(test_stage='skip'),
                     dict(jar_path=str(self.root / 'unknown.jar'))):
            with self.subTest(changed=item), self.assertRaises(ValueError):
                self.validate(**item)
        (self.job / 'test-contract.json').unlink()
        with self.assertRaises(ValueError):
            self.validate()
        self.worker.assert_not_called()
        self.run_node.assert_not_called()

    def test_denied_candidate_never_executes_or_creates_grant(self):
        self.worker.side_effect = [self.allow([], input=json.dumps(dict(config=self.config, request=self.req))),
                                   self.verdict(approved=False, error='Denied')]
        for _ in range(2):
            with self.assertRaises(control.safety.SafetyError):
                self.validate()
        self.assertEqual(self.worker.call_count, 2)
        self.run_node.assert_not_called()
        self.assertFalse(self.grant.exists())

    def test_lighting_failure_blocks_new_build_before_model_or_node(self):
        engineering_lighting = control.engineering_lighting
        control.handle('check', {'request_id': self.ident})
        self.worker.reset_mock()
        check = self.stub(engineering_lighting, 'check_lighting',
                          side_effect=engineering_lighting.LightingError('[lighting] Unlit item body'))
        with self.assertRaisesRegex(engineering_lighting.LightingError, r'\[lighting\]'):
            self.validate()
        check.assert_called_once_with({'Main.java': self.SOURCE}, self.content)
        self.worker.assert_not_called()
        self.run_node.assert_not_called()
        self.assertFalse(self.grant.exists())
        self.assert_no_publication()

    def test_lighting_rechecked_before_cached_retest_and_signed_delivery(self):
        engineering_lighting = control.engineering_lighting
        # A previous policy accepted these exact bytes and left both a verdict and a grant.
        self.assertEqual(self.validate()['status'], 'passed')
        self.assertTrue((self.grant / 'grant.json').is_file())
        self.run_node.reset_mock()
        self.worker.reset_mock()
        signer = self.stub(control, 'sign')
        check = self.stub(engineering_lighting, 'check_lighting',
                          side_effect=engineering_lighting.LightingError('[lighting] Unlit item body'))
        for action in (self.publish, self.validate):
            with self.subTest(action=action.__name__):
                check.reset_mock()
                with self.assertRaisesRegex(engineering_lighting.LightingError, r'\[lighting\]'):
                    action()
                check.assert_called_once_with({'Main.java': self.SOURCE}, self.content)
                self.worker.assert_not_called()
                self.run_node.assert_not_called()
                signer.assert_not_called()
                self.assert_no_publication()

    def test_no_publication_without_test_or_after_measured_failure(self):
        with self.assertRaises(ValueError):
            self.publish()
        self.run_node.side_effect = lambda node, data: dict(status='failed', error='Predicate failed')
        self.assertEqual(self.validate()['status'], 'failed')
        with self.assertRaises(ValueError):
            self.publish()
        self.archive.assert_not_called()
        self.assert_no_publication()

    def test_only_tested_snapshot_can_be_signed_and_published(self):
        try:
            from cryptography.hazmat.primitives.asymmetric.ed25519 import Ed25519PrivateKey
            from cryptography.hazmat.primitives import serialization as encoding
        except ImportError:
            self.skipTest('cryptography is required to exercise release signing')
        key = Ed25519PrivateKey.generate()
        write(control.STATE / 'release.key', key.private_bytes(encoding.Encoding.Raw, encoding.PrivateFormat.Raw,
                                                               encoding.NoEncryption()))
        write(control.APPROVALS / 'public.der', key.public_key().public_bytes(
            encoding.Encoding.DER, encoding.PublicFormat.SubjectPublicKeyInfo))
        self.assertEqual(self.validate(_pool_target='untrusted', _bytes=b'ignored')['status'], 'passed')
        task = self.run_node.call_args.args[1]
        self.assertEqual(task['_pool_target'], self.req['target_key'])
        self.assertEqual(task['_bytes'], self.content)
        self.jar.write_bytes(b'changed after completion')
        self.assertEqual(self.publish(), {'status': 'queued'})
        self.assertEqual(self.worker.call_count, 2)
        self.assertEqual((control.LIVE / 'modules' / self.manifest['jar']).read_bytes(), self.content)
        self.assertEqual(control.read(control.LIVE / 'inbox' / self.nonce), self.manifest)
        signature = (control.APPROVALS / (self.digest + '.sig')).read_bytes()
        key.public_key().verify(signature, control.key_for_manifest(self.manifest))

    def test_mismatch_expiration_or_changed_artifact_never_reach_signer(self):
        self.validate()
        signer = self.stub(control, 'sign')
        for changed in (dict(version='v2'), dict(target_key='generated:other'), dict(entry_class='aicraft.dynamic.A'),
                        dict(client_entry_class='aicraft.dynamic.Client'), dict(sha256='0' * 64)):
            with self.subTest(changed=changed), self.assertRaises(ValueError):
                self.publish(**changed)
        write(self.grant / 'tested.jar', b'changed trusted snapshot')
        with self.assertRaisesRegex(ValueError, 'verification'):
            self.publish()
        write(self.grant / 'tested.jar', self.content)
        path = self.grant / 'grant.json'
        write(path, dict(control.read(path), stamp=1))
        with self.assertRaises(ValueError):
            self.publish()
        signer.assert_not_called()
        self.assert_no_publication()

    def test_changed_request_or_source_after_test_requires_new_grant(self):
        self.validate()
        signer = self.stub(control, 'sign')
        write(self.request_file, dict(self.req, item_name='Updated'))
        with self.assertRaises(ValueError):
            self.publish()
        write(self.request_file, self.req)
        self.source.write_bytes(self.SOURCE + b'\n')
        with self.assertRaises(ValueError):
            self.publish()
        self.assertEqual(self.worker.call_count, 4)
        signer.assert_not_called()
        self.assert_no_publication()

    def test_crash_revokes_access_to_previous_grant_and_blocks_retest(self):
        self.validate()
        def crash(node, data):
            data['_pool_before_load'](uuid4().hex)
            return dict(status='failed', pool_failure='crash', error='No heartbeat')
        self.run_node.side_effect = crash
        self.assertEqual(self.validate()['pool_failure'], 'crash')
        with self.assertRaisesRegex(ValueError, 'Quarantined'):
            self.publish()
        with self.assertRaisesRegex(ValueError, 'Quarantined'):
            self.validate()
        self.assertEqual(self.run_node.call_count, 2)
        self.assert_no_publication()


if __name__ == '__main__':
    unittest.main()
