import tempfile
import unittest
from pathlib import Path
from unittest.mock import Mock

from engineering_memory_gate import MemoryGate, memory_sample


class MemoryAdmissionTests(unittest.TestCase):
    def setUp(self):
        self.log = Mock()
        self.sensor = Mock(return_value=(3600, 1700, 0.1))
        self.now = 0
        self.gate = MemoryGate({}, self.log, sample=self.sensor, clock=lambda: self.now)

    def test_independent_host_service_and_pressure_limits(self):
        for sample, reason in [
                ((389, 985, 19.43), 'host_memory'),
                ((3700, 767, 0), 'service_memory'),
                ((3700, 1300, 5), 'memory_pressure')]:
            self.sensor.return_value = sample
            self.assertFalse(self.gate.allow(0))
            self.assertEqual(self.log.call_args.kwargs['reason'], reason)
        self.assertEqual(self.log.call_count, 3)

    def test_headroom_increases_with_current_jobs(self):
        self.sensor.return_value = (1536, 768, 0)
        self.assertTrue(self.gate.allow(0))
        self.assertFalse(self.gate.allow(1))
        self.sensor.return_value = (3500, 1215, 0)
        self.assertFalse(self.gate.allow(7))
        self.assertEqual(self.log.call_args.kwargs['reason'], 'service_memory')

    def test_launch_spacing_uses_monotonic_time(self):
        self.assertTrue(self.gate.allow(0))
        self.gate.started()
        self.now = 14.99
        self.assertFalse(self.gate.allow(1))
        self.now = 15
        self.assertTrue(self.gate.allow(1))

    def test_fluctuating_memory_restarts_recovery_window(self):
        self.sensor.return_value = (4096, 400, 0)
        for _ in range(10):
            self.assertFalse(self.gate.allow(1))
        self.assertEqual(self.log.call_count, 1)
        self.sensor.return_value = (4096, 1600, 0)
        self.assertFalse(self.gate.allow(1))
        self.now = 9
        self.sensor.return_value = (4096, 1600, 7)
        self.assertFalse(self.gate.allow(1))
        self.now = 10
        self.sensor.return_value = (4096, 1600, 0)
        self.assertFalse(self.gate.allow(1))
        self.now = 19
        self.assertFalse(self.gate.allow(1))
        self.now = 20
        self.assertTrue(self.gate.allow(1))
        self.assertEqual(self.log.call_args.kwargs['reason'], 'ready')

    def test_missing_telemetry_retries_without_admitting(self):
        self.sensor.side_effect = [OSError(), ValueError(), (2500, 1600, 0), (2500, 1600, 0)]
        for _ in range(3):
            self.assertFalse(self.gate.allow(0))
        self.assertEqual(self.log.call_count, 1)
        self.assertEqual(self.log.call_args.kwargs['reason'], 'metrics_unavailable')
        self.now += 12
        self.assertTrue(self.gate.allow(0))

    def test_bad_config(self):
        for key in ('min_available_mib', 'min_service_free_mib', 'extra_per_active_mib',
                    'max_pressure_avg10', 'start_interval_seconds', 'recovery_seconds'):
            with self.subTest(key=key), self.assertRaises(ValueError):
                MemoryGate({key: -1}, self.log)

    def test_linux_counters_in_service_cgroup(self):
        with tempfile.TemporaryDirectory() as tmp:
            proc, cg = Path(tmp) / 'proc', Path(tmp) / 'cgroup'
            target = cg / 'system.slice' / 'aicraft-engineer.service'
            for path in (proc / 'self', proc / 'pressure', target):
                path.mkdir(parents=True)
            (proc / 'meminfo').write_text('MemFree: 1 kB\nMemAvailable:     2097152 kB\nSwapFree: 0 kB\n')
            (proc / 'pressure/memory').write_text('some avg10=1.20 avg60=2.3\nfull avg10=0.4 avg60=1.0\n')
            (proc / 'self/cgroup').write_text('0::/system.slice/aicraft-engineer.service\n')
            (target / 'memory.max').write_text('2621440000\n')
            (target / 'memory.current').write_text('1572864000\n')
            self.assertEqual(memory_sample(proc, cg), (2048, 1000, 1.2))
            (target / 'memory.current').write_text('2621440100')
            self.assertEqual(memory_sample(proc, cg)[1], 0)
            (target / 'memory.max').write_text('max')
            self.assertEqual(memory_sample(proc, cg), (2048, 2048, 1.2))
            (proc / 'self/cgroup').write_text('0::/../bad\n')
            with self.assertRaises(ValueError):
                memory_sample(proc, cg)
