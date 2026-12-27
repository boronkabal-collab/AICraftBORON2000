"""Use the real file queue with controllable memory and agent completions."""
from concurrent.futures import Future, ThreadPoolExecutor
import tempfile
import unittest
from unittest.mock import Mock, patch

from engineering_agent import Worker, atomic_json, read_json


class Admission:
    """Each launch consumes one permit until the test releases more memory."""

    def __init__(self):
        self.permits = 0
        self.starts = 0
        self.observed = []

    def allow(self, active_count):
        self.observed.append(active_count)
        return self.permits > 0

    def started(self):
        self.starts += 1
        self.permits -= 1


class AdaptiveEngineeringQueueTests(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.gate = Admission()
        self.worker = Worker({
            "workspace": tmp.name + "/workspace", "world": tmp.name + "/world",
            "parallel_players": 8, "parallel_per_player": 2,
            "memory_admission": {"enabled": True},
        }, runner=Mock())
        self.configured_gate = self.worker.memory_gate
        self.worker.memory_gate = self.gate
        # Submit is the boundary before paid work. Complete futures explicitly
        # so the tests need no threads, sleeps, models, or game processes.
        self.worker.executor = Mock(spec=ThreadPoolExecutor)
        self.worker.executor.submit.side_effect = lambda *args: Future()
        self.records = self.worker.state["requests"]
        self.sequence = 0

    def enqueue(self, owner, phase=None):
        self.sequence += 1
        ident = f"{self.sequence:024x}"
        path = self.worker.queue / (ident + ".json")
        target = "generated:" + ident
        atomic_json(path, {
            "schema_version": 1, "action": "add_item_mechanic",
            "world_path": str(self.worker.world), "request_id": ident,
            "requester_uuid": owner, "target_key": target, "created_at": ident,
            "status": "processing" if phase else "pending",
        })
        if phase:
            self.records[ident] = {
                "request_path": str(path), "requester_uuid": owner,
                "target_key": target, "phase": phase, "attempts": 1,
                "claimed_at": ident,
            }
        return path

    def test_denial_leaves_new_work_unclaimed_until_recovery(self):
        path = self.enqueue("alice")
        original = path.read_bytes()
        with patch.object(self.worker, "claim", wraps=self.worker.claim) as claim:
            self.worker.scan_once()
            self.worker.scan_once()
            claim.assert_not_called()
        self.worker.executor.submit.assert_not_called()
        self.assertEqual(self.gate.starts, 0)
        self.assertFalse(self.records)
        self.assertEqual(path.read_bytes(), original)
        self.assertFalse(path.with_suffix(".claim").exists())

        self.gate.permits = 1
        self.worker.scan_once()
        self.worker.scan_once()
        self.worker.executor.submit.assert_called_once()
        self.assertEqual(self.gate.starts, 1)
        self.assertEqual(read_json(path)["status"], "processing")
        self.assertEqual(self.records[path.stem]["attempts"], 1)

    def test_configured_gate_recovers_and_spaces_out_real_queue_dispatches(self):
        gate = self.configured_gate
        self.worker.memory_gate = gate
        gate.clock = Mock(return_value=100.0)
        gate.sample = Mock(return_value=(389, 985, 19.43))
        paths = [self.enqueue(f"player-{i}") for i in range(9)]
        self.worker.scan_once()
        self.assertFalse(self.records)

        gate.sample.return_value = (4096, 2048, 0.0)
        self.worker.scan_once()
        self.assertFalse(self.records)
        gate.clock.return_value += gate.recovery
        for count in range(1, 9):
            self.worker.scan_once()
            self.worker.scan_once()
            self.assertEqual(set(self.worker.futures), {p.stem for p in paths[:count]})
            self.assertEqual(self.worker.executor.submit.call_count, count)
            self.assertEqual(read_json(paths[count])["status"], "pending")
            gate.clock.return_value += gate.spacing

        # Memory and spacing both allow a launch, but all eight slots are full.
        self.worker.scan_once()
        self.assertEqual(read_json(paths[-1])["status"], "pending")
        self.assertEqual(self.worker.executor.submit.call_count, 8)
        self.worker.futures[paths[0].stem].set_result({"status": "rejected"})
        self.worker.scan_once()
        self.assertEqual(set(self.worker.futures), {p.stem for p in paths[1:]})
        self.assertEqual(self.worker.executor.submit.call_count, 9)
