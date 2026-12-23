"""Use synthetic runner callbacks only. No Minecraft or controller service."""
from concurrent.futures import ThreadPoolExecutor
from contextlib import closing
from pathlib import Path
import sqlite3
import tempfile
import threading
import time
import unittest
from unittest.mock import Mock

import virtual_pool as pool


def job(index=1, **overrides):
    task = dict(request_id=f'{index:024x}', version='1', jar_sha256=f'{index:064x}',
                _pool_fingerprint=f'{100+index:064x}', _pool_target=f'generated:{index}',
                _deadline=time.monotonic() + 5)
    return {**task, **overrides}


def passed(node, data):
    data['_pool_before_load']('1' * 32)
    return dict(status='passed', request_id=data['request_id'], version=data['version'],
                jar_sha256=data['jar_sha256'], run_id='1' * 32)


class VirtualPoolTests(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.base = Path(tmp.name)
        self.resets = []
        self.addCleanup(self.wait_clean)

    def dispatch(self, data, run=passed, healthy=lambda node: True, reset=None):
        return pool.dispatch(data, self.base, run, healthy, reset or self.resets.append)

    def wait_clean(self):
        self.assertTrue(pool.wait_for_resets(self.base, timeout=5))

    def wait_queued(self, count):
        deadline = time.monotonic() + 2
        with closing(sqlite3.connect(self.base / 'virtual-pool.sqlite3')) as con:
            while time.monotonic() < deadline:
                if con.execute("SELECT COUNT(*) FROM jobs WHERE state='queued'").fetchone()[0] == count:
                    return
                time.sleep(.005)
        self.fail('Expected queue depth ' + str(count))

    def test_invalid_identity_and_expired_request_never_reach_runner(self):
        run = Mock()
        for field, value in (('request_id', '../a'), ('jar_sha256', []), ('version', 'a\n'),
                             ('test_stage', 'load'), ('_pool_target', 'invalid\n'),
                             ('_pool_fingerprint', 'no'), ('_deadline', float('nan'))):
            with self.subTest(field=field):
                result = self.dispatch(job(**{field: value}), run)
                self.assertEqual(result['pool_failure'], 'invalid')
        self.assertEqual(self.dispatch(job(_deadline=0), run)['pool_failure'], 'infrastructure')
        run.assert_not_called()
        self.assertFalse(self.resets)

    def test_failover_preload_once_and_expired_callback_cannot_be_reused(self):
        old = []
        def run(node, data):
            if node == 'a':
                old.append(data['_pool_before_load'])
                raise TimeoutError('node startup')
            with self.assertRaises(ValueError):
                old[0]()
            return passed(node, data)
        result = self.dispatch(job(), run)
        self.assertEqual((result['status'], result['pool_node']), ('passed', 'b'))
        self.assertEqual([a['outcome'] for a in result['pool_attempts']], ['infrastructure', 'passed'])
        self.wait_clean()
        self.assertCountEqual(self.resets, ['a', 'b'])
        self.assertFalse(pool.is_quarantined(self.base, job()['jar_sha256']))

    def test_both_nodes_unavailable_is_bounded_and_not_a_mechanic_fault(self):
        run = Mock()
        result = self.dispatch(job(), run, healthy=lambda node: False)
        self.assertEqual(result['pool_failure'], 'infrastructure')
        self.assertIn('[fixture]', result['error'])
        self.assertEqual([row['node'] for row in result['pool_attempts']], ['a', 'b'])
        run.assert_not_called()
        self.assertFalse(pool.is_quarantined(self.base, job()['jar_sha256']))

    def test_quarantine_survives_restart_and_repack_then_admits_fixed_code(self):
        def crash(node, data):
            data['_pool_before_load']('e' * 32)
            return dict(status='failed', pool_failure='crash', error='Lost ticks', run_id='e' * 32)
        task = job()
        result = self.dispatch(task, crash)
        self.assertEqual(result['pool_failure'], 'crash')
        self.wait_clean()
        self.assertEqual(self.resets, ['a'])
        self.assertTrue(pool.is_quarantined(self.base, task['jar_sha256']))
        blocked = Mock()
        for retry in (task, job(2, jar_sha256=task['jar_sha256']),
                      job(3, _pool_fingerprint=task['_pool_fingerprint'])):
            self.assertTrue(pool.is_quarantined(self.base, retry['jar_sha256'], retry['_pool_fingerprint']))
            rejected = self.dispatch(retry, blocked)
            self.assertEqual(rejected['pool_failure'], 'quarantined')
            self.assertIn('Lost ticks', rejected['error'])
            self.assertIn('e' * 32, rejected['error'])
        blocked.assert_not_called()
        fixed = job(4, request_id=task['request_id'], version='2', _pool_target=task['_pool_target'])
        self.assertEqual(self.dispatch(fixed)['status'], 'passed')

    def test_failed_predicate_on_healthy_node_is_not_a_crash(self):
        def failed(node, data):
            data['_pool_before_load']()
            return dict(status='failed', error='Predicate failed')
        self.assertEqual(self.dispatch(job(), failed)['error'], 'Predicate failed')
        self.assertFalse(pool.is_quarantined(self.base, job()['jar_sha256']))
        self.assertEqual(self.dispatch(job())['status'], 'passed')

    def test_stale_replay_and_missing_or_wrong_success_identity(self):
        self.assertEqual(self.dispatch(job())['status'], 'passed')
        self.assertEqual(self.dispatch(job(2, request_id=job()['request_id'], version='2'))['status'], 'passed')
        self.assertEqual(self.dispatch(job())['pool_failure'], 'stale')
        bypass = lambda node, data: dict(data, status='passed')
        self.assertEqual(self.dispatch(job(3), bypass)['pool_failure'], 'invalid')
        wrong = lambda node, data: dict(passed(node, data), jar_sha256='0' * 64)
        self.assertEqual(self.dispatch(job(4), wrong)['status'], 'failed')

    def test_lost_health_after_load_vetoes_apparent_success(self):
        healthy = Mock(side_effect=[True, False])
        result = self.dispatch(job(), healthy=healthy)
        self.assertEqual(result['status'], 'failed')
        self.assertEqual(result['pool_failure'], 'crash')
        self.assertTrue(pool.is_quarantined(self.base, job()['jar_sha256']))
        self.assertEqual(len(result['pool_attempts']), 1)

    def test_queued_repack_is_not_run_on_peer_after_active_crash(self):
        active, release = threading.Event(), threading.Event()
        def crash(node, data):
            data['_pool_before_load']()
            active.set()
            release.wait(4)
            raise RuntimeError('node died')
        blocked = Mock()
        with ThreadPoolExecutor(2) as workers:
            first = workers.submit(self.dispatch, job(), crash)
            try:
                self.assertTrue(active.wait(2))
                retry = job(2, _pool_fingerprint=job()['_pool_fingerprint'])
                other = workers.submit(self.dispatch, retry, blocked)
                self.wait_queued(1)
                self.assertEqual(self.dispatch(job())['pool_failure'], 'duplicate')
            finally:
                release.set()
            self.assertEqual(first.result()['pool_failure'], 'crash')
            self.assertEqual(other.result()['pool_failure'], 'quarantined')
            blocked.assert_not_called()

    def test_process_interruption_during_load_forces_quarantine_and_clean_reset(self):
        def interrupted(node, data):
            data['_pool_before_load']()
            raise SystemExit()
        with self.assertRaises(SystemExit):
            self.dispatch(job(), interrupted)
        self.assertTrue(pool.is_quarantined(self.base, job()['jar_sha256']))
        # A controller reboot must recover a dirty JVM even with no test clients.
        self.assertEqual(pool.maintain(self.base, lambda node: True, self.resets.append),
                         {'a': 'resetting', 'b': 'healthy'})
        self.wait_clean()
        self.assertEqual(self.resets, ['a'])
        self.assertEqual(self.dispatch(job())['pool_failure'], 'quarantined')
        self.assertEqual(self.dispatch(job(2))['pool_node'], 'b')
        self.wait_clean()
        self.assertCountEqual(self.resets, ['a', 'b'])

    def test_idle_maintenance_recovers_dead_node_and_backs_off_failed_reset(self):
        reset = Mock(side_effect=TimeoutError())
        self.assertEqual(pool.maintain(self.base, lambda node: node == 'a', reset),
                         {'a': 'healthy', 'b': 'resetting'})
        self.wait_clean()
        self.assertEqual(pool.maintain(self.base, lambda node: True, reset)['b'], 'cooldown')
        reset.assert_called_once_with('b')
        with closing(sqlite3.connect(self.base / 'virtual-pool.sqlite3')) as con, con:
            con.execute('UPDATE nodes SET retry_after=0')
        self.assertEqual(pool.maintain(self.base, lambda node: True, self.resets.append)['b'], 'resetting')
        self.wait_clean()
        self.assertEqual(self.resets, ['b'])

    def test_idle_maintenance_skips_live_lease_and_rechecks_after_slow_heartbeat(self):
        probing, release = threading.Event(), threading.Event()
        def healthy(node):
            if node == 'a':
                probing.set()
                release.wait(4)
                return False
            return True
        def run(node, data):
            self.assertEqual(pool.maintain(self.base, lambda n: True, self.resets.append)[node], 'busy')
            return passed(node, data)
        with ThreadPoolExecutor(1) as workers:
            check = workers.submit(pool.maintain, self.base, healthy, self.resets.append)
            try:
                self.assertTrue(probing.wait(2))
                self.assertEqual(self.dispatch(job(), run)['status'], 'passed')
                self.wait_clean()
            finally:
                release.set()
            self.assertEqual(check.result()['a'], 'busy')
        self.assertEqual(self.resets, ['a'])

    def test_controller_lock_prevents_false_recovery_or_double_assignment(self):
        run = Mock()
        with pool._exclusive(self.base / 'controller.lock'):
            self.assertEqual(pool.maintain(self.base, lambda node: False, self.resets.append),
                             {'a': 'busy', 'b': 'busy'})
            self.assertEqual(self.dispatch(job(), run)['pool_failure'], 'infrastructure')
        self.assertFalse(self.resets)
        run.assert_not_called()
        self.assertEqual(self.dispatch(job())['status'], 'passed')

    def test_async_cleanup_does_not_block_response_or_reuse_dirty_node(self):
        started, release = threading.Event(), threading.Event()
        def reset(node):
            started.set()
            return release.wait(4)
        try:
            with ThreadPoolExecutor(1) as workers:
                first = workers.submit(self.dispatch, job(), reset=reset)
                self.assertTrue(started.wait(2))
                self.assertEqual(first.result(timeout=1)['pool_node'], 'a')
                self.assertEqual(self.dispatch(job(2), reset=lambda node: False)['pool_node'], 'b')
                self.assertEqual(self.dispatch(job(3, _deadline=time.monotonic()+.08))['status'], 'failed')
        finally:
            release.set()
        self.wait_clean()
        self.assertEqual(self.dispatch(job(4))['pool_node'], 'a')

    def test_target_lock_priority_and_independent_peer(self):
        active, release = threading.Event(), threading.Event()
        order = []
        def run(node, data):
            order.append(int(data['request_id'], 16))
            if data['request_id'] == job()['request_id']:
                active.set()
                release.wait(4)
            return passed(node, data)
        with ThreadPoolExecutor(4) as workers:
            first = workers.submit(self.dispatch, job(), run)
            try:
                self.assertTrue(active.wait(2))
                full = workers.submit(self.dispatch, job(2, _pool_target='generated:1'), run)
                self.wait_queued(1)
                critical = workers.submit(self.dispatch, job(3, _pool_target='generated:1',
                                                             test_stage='critical', _pool_first=True), run)
                self.wait_queued(2)
                self.assertEqual(self.dispatch(job(4), run)['pool_node'], 'b')
            finally:
                release.set()
            for future in (first, full, critical):
                self.assertEqual(future.result()['status'], 'passed')
        self.assertEqual(order, [1, 4, 3, 2])


if __name__ == '__main__':
    unittest.main()
