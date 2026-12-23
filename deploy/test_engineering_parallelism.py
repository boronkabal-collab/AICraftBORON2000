"""Exercise the real queue and worker pool, with no external generation calls."""
import tempfile
import threading
import time
import unittest
from unittest.mock import patch

from engineering_agent import Worker, atomic_json, read_json


class EngineeringParallelismTests(unittest.TestCase):
    def exercise_queue(self, configured_limit):
        with tempfile.TemporaryDirectory() as root:
            started, release = {}, {}

            def runner(ident, record):
                started[ident].set()
                if not release[ident].wait(30):
                    raise TimeoutError("Test runner was not released")
                return {"status": "rejected", "summary": "End of local test"}

            worker = Worker({
                "workspace": root + "/workspace", "world": root + "/world",
                "parallel_players": configured_limit, "parallel_per_player": 2,
            }, runner=runner)

            def enqueue(owner, target=None):
                ident = f"{len(started) + 1:024x}"
                started[ident], release[ident] = threading.Event(), threading.Event()
                atomic_json(worker.queue / (ident + ".json"), {
                    "schema_version": 1, "action": "add_item_mechanic",
                    "world_path": str(worker.world), "request_id": ident,
                    "status": "pending", "created_at": ident,
                    "requester_uuid": f"player-{owner:02d}",
                    "target_key": "generated:" + (target or ident),
                })
                return ident

            first = enqueue(1)
            second = enqueue(1)
            third = enqueue(1)
            duplicate = enqueue(2, target=first)

            def after_first_poll(_seconds):
                try:
                    # Several polls with free capacity must still respect both locks.
                    worker.scan_once()
                    worker.scan_once()
                    self.assertEqual(set(worker.futures), {first, second})
                    for owner in range(3, 12):
                        enqueue(owner)
                        enqueue(owner)
                    worker.scan_once()
                    worker.scan_once()
                    self.assertEqual(len(worker.futures), 20)
                    # Submitted futures alone would miss a smaller executor pool.
                    for ident, future in worker.futures.items():
                        self.assertTrue(started[ident].wait(3), ident)
                        self.assertTrue(future.running())
                    overflow = enqueue(12)
                    worker.scan_once()
                    self.assertEqual(len(worker.futures), 20)
                    for ident in (third, duplicate, overflow):
                        self.assertEqual(read_json(worker.queue / (ident + ".json"))["status"], "pending")

                    # An unrelated completion frees exactly one slot. Both locks persist.
                    finished = next(i for i in worker.futures if i not in (first, second))
                    release[finished].set()
                    worker.futures[finished].result(timeout=3)
                    worker.scan_once()
                    self.assertEqual(len(worker.futures), 20)
                    self.assertTrue(started[overflow].wait(3))
                    self.assertFalse(started[duplicate].is_set())
                    self.assertFalse(started[third].is_set())
                finally:
                    for event in release.values():
                        event.set()
                    (worker.home / "stop.flag").touch()

            # Hook the poll interval, outside Worker.run's scan exception handler.
            with patch("engineering_agent.time", wraps=time) as clock:
                clock.sleep.side_effect = after_first_poll
                worker.run()
            self.assertNotIn("last_scan_error", worker.state)
            self.assertFalse(worker.futures)

    def test_twenty_concurrent_jobs(self):
        self.exercise_queue(20)

    def test_oversized_setting_is_capped_at_twenty(self):
        self.exercise_queue(50)
