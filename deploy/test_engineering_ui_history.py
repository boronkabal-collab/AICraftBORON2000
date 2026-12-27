import datetime as dt
import json
import os
from pathlib import Path
import stat
import tempfile
import unittest
from unittest.mock import patch
from uuid import uuid4

import engineering_ui_history as history


START = 1_700_000_000


def stamp(offset):
    return dt.datetime.fromtimestamp(START + offset, dt.timezone.utc).isoformat()


class UIHistoryTests(unittest.TestCase):
    def setUp(self):
        root = tempfile.TemporaryDirectory()
        self.addCleanup(root.cleanup)
        self.addCleanup(history._seen.clear)
        self.workspace = Path(root.name)
        self.home = self.workspace / 'state'
        self.engineering = self.workspace / 'world/aicraft/engineering'
        self.ident = 'a' * 24
        self.owner = str(uuid4())
        self.record = dict(requester_uuid=self.owner, phase='running',
                           error='PRIVATE', request_path='PRIVATE', item_name='PRIVATE')
        self.events = self.engineering / 'ui-history' / (self.ident + '.json')
        self.job = self.home / 'jobs' / self.ident
        self.sources = self.workspace / 'deploy/dynamic' / self.ident
        self.job.mkdir(parents=True)
        self.sources.mkdir(parents=True)
        (self.engineering / 'requests').mkdir(parents=True)

    def publish(self, progress=None):
        return history.publish(self.engineering, self.home, self.workspace,
                               [(self.ident, self.record)], {self.ident: dict(progress=progress, reason='PRIVATE')})

    def snapshot(self):
        raw = self.events.read_text(encoding='utf-8')
        self.assertNotIn('PRIVATE', raw)
        value = json.loads(raw)
        self.assertEqual(set(value), {'request_id', 'owner', 'phase', 'reason', 'progress', 'events'})
        self.assertEqual(value['owner'], self.owner)
        self.assertEqual(value['request_id'], self.ident)
        for event in value['events']:
            self.assertEqual(set(event), {'phase', 'at', 'progress'})
        return value

    def artifact(self, name, offset, **data):
        path = self.job / name
        path.write_text(json.dumps(data), encoding='utf-8')
        os.utime(path, (START + offset,) * 2)

    def test_observed_transitions_and_owner_stop(self):
        self.assertEqual(self.publish(45), 1)
        self.assertEqual(self.publish(60), 1)
        with patch.object(history, '_read', side_effect=AssertionError('redundant job scan')):
            self.assertEqual(self.publish(60), 0)
        self.record.update(phase='retry_pending')
        self.publish(0)
        self.record.update(phase='stopping')
        self.publish()
        self.record.update(phase='cancelled', stop_reason_code='player_stop')
        self.publish(0)
        result = self.snapshot()
        self.assertEqual(result['reason'], 'player_stop')
        self.assertEqual(result['progress'], 60)
        self.assertEqual([e['progress'] for e in result['events']], [45, 60, 0, 60, 60])
        history._seen.clear()
        with patch.object(history, '_backfill', side_effect=AssertionError('rescanned artifacts')):
            self.assertEqual(self.publish(), 0)
        if os.name == 'posix':
            self.assertEqual(stat.S_IMODE(self.events.stat().st_mode), 0o640)

    def test_proven_artifacts_only_and_job_time_bounds(self):
        self.record.update(phase='needs_attention', stop_reason_code='report_missing',
                           claimed_at=stamp(10), started_at=stamp(12), finished_at=stamp(80))
        digest = '2' * 64
        self.artifact('quick-spec.json', 14)
        self.artifact('prd.json', 15, goal='PRIVATE')
        self.artifact('concept-result.json', 18, status='failed')
        self.artifact('prd-build.json', 30, jar_sha256=digest, status='compiled_only')
        self.artifact('mechanic-variants.json', 32, variants=[{'version': 'PRIVATE'}])
        self.artifact('gameplay-first.json', 35, status='failed')
        self.artifact('gameplay-wrong.json', 36, status='passed', request_id='b' * 24)
        self.artifact('gameplay-late.json', 100, status='passed')
        self.artifact('gameplay-ancient.json', 5, status='passed')
        self.artifact('adapter-report-one.json', 42, jar_sha256='1' * 64, input_status='passed')
        self.artifact('adapter-report-two.json', 46, jar_sha256=digest, input_status='passed',
                      status='failed', visual_status='failed')
        (self.job / 'gameplay-broken.json').write_text('{')
        source = self.sources / 'Main.java'
        source.write_text('PRIVATE')
        os.utime(source, (START + 21,) * 2)
        self.publish()
        result = self.snapshot()
        self.assertEqual(result['reason'], 'report_missing')
        self.assertEqual(result['progress'], 85)
        self.assertEqual([(e['at'] - START, e['progress']) for e in result['events']],
                         [(10, 5), (12, 10), (14, 20), (15, 25), (21, 45),
                          (30, 60), (32, 65), (46, 85), (80, 85)])

    def test_completed_and_partial_acceptance_are_distinct(self):
        self.record.update(phase='completed_partial', finished_at=stamp(80))
        digest = 'c' * 64
        self.artifact('concept-result.json', 12, status='ready')
        self.artifact('gameplay-pass.json', 40, status='passed')
        self.artifact('adapter-report-a.json', 45, jar_sha256=digest, input_status='passed',
                      status='passed', visual_status='passed')
        self.artifact('provisional-publication.json', 55, stage='accepted', gameplay_verified=True,
                      manifest={'sha256': digest, 'request_id': self.ident})
        self.publish()
        self.assertEqual([e['progress'] for e in self.snapshot()['events']], [35, 70, 85, 90, 95, 95])
        self.record.update(phase='verified', finished_at=stamp(100))
        self.publish()
        self.assertEqual(self.snapshot()['progress'], 100)
        self.assertEqual(self.snapshot()['events'][-1], dict(at=START + 100, progress=100, phase='verified'))

    def test_no_invented_times_or_stages_and_no_free_text(self):
        self.record.update(phase='rejected', stop_reason_code='PRIVATE', finished_at='PRIVATE')
        self.publish()
        result = self.snapshot()
        self.assertEqual((result['progress'], result['reason'], result['events']), (-1, '', []))
        history._seen.clear()
        self.assertEqual(self.publish(), 0)
        self.record.update(finished_at=stamp(50), stop_reason_code='safety_review')
        self.publish()
        self.assertEqual(self.snapshot()['events'], [dict(at=START + 50, progress=-1, phase='rejected')])

    def test_no_owner_mix_or_untrusted_paths(self):
        records = [('../bad', self.record), ('1' * 24, dict(self.record, requester_uuid='invalid')),
                   ('2' * 24, dict(self.record, phase='PRIVATE')), ('3' * 24, dict(self.record, operator_admin=True)),
                   (self.ident, dict(self.record, requester_uuid=self.owner.upper()))]
        self.assertEqual(history.publish(self.engineering, self.home, self.workspace, records, {}), 1)
        self.assertEqual(list(self.events.parent.iterdir()), [self.events])
        self.record.update(requester_uuid=str(uuid4()))
        self.assertEqual(self.publish(45), 0)
        self.snapshot()

    def test_legacy_record_uses_verified_request_and_never_mutates_it(self):
        self.record.pop('requester_uuid')
        path = self.engineering / 'requests' / self.events.name
        raw = json.dumps(dict(request_id=self.ident, requester_uuid=self.owner, status='processing'))
        path.write_text(raw, encoding='utf-8')
        self.assertEqual(self.publish(20), 1)
        self.assertEqual(self.snapshot()['progress'], 20)
        self.assertEqual(path.read_text(encoding='utf-8'), raw)

    def test_write_failure_preserves_previous_snapshot_and_retries(self):
        self.publish(25)
        with patch.object(os, 'replace', side_effect=OSError('transient')):
            self.assertEqual(self.publish(35), 0)
        self.assertEqual(self.snapshot()['progress'], 25)
        self.assertEqual(list(self.events.parent.iterdir()), [self.events])
        self.assertEqual(self.publish(35), 1)
        self.assertEqual(self.snapshot()['progress'], 35)

    def test_bounded_live_history(self):
        for i in range(60):
            self.publish(35 if i % 2 else 45)
        self.assertEqual(len(self.snapshot()['events']), 48)
        self.assertLess(self.events.stat().st_size, 4096)

    def test_unreadable_previous_snapshot_is_not_overwritten(self):
        self.publish(20)
        with patch.object(history, '_read', return_value=({}, 0)):
            self.assertEqual(self.publish(25), 0)
        self.assertEqual(self.snapshot()['progress'], 20)
        self.assertEqual(self.publish(25), 1)

    @unittest.skipUnless(os.name == 'posix', 'POSIX symlink semantics')
    def test_ignore_symlinked_artifacts_and_directories(self):
        other = self.home / 'elsewhere'
        other.mkdir()
        (other / 'prd.json').write_text('{"goal":"PRIVATE"}')
        (self.job / 'prd.json').symlink_to(other / 'prd.json')
        self.record.update(phase='failed')
        self.publish()
        self.assertEqual(self.snapshot()['progress'], -1)
        self.events.unlink()
        self.events.parent.rmdir()
        self.events.parent.symlink_to(other, target_is_directory=True)
        self.assertEqual(self.publish(10), 0)
        self.assertFalse((other / self.events.name).exists())


if __name__ == '__main__':
    unittest.main()
