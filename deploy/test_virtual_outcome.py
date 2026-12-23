import json
import tempfile
import unittest
from pathlib import Path
from unittest.mock import Mock

from virtual_test_controller import outcome_window, run_events, wait_gameplay


def action(tick, hold=1):
    return dict(tick=tick, keys=['sneak' if hold > 1 else 'use'], hold_ticks=hold)


class VirtualOutcomeTests(unittest.TestCase):
    def setUp(self):
        self.recipe = [action(10), action(30), action(516)]
        self.ticks = Mock(side_effect=[4481446, 4481971])
        self.events = Mock(return_value=[('equipped', 4481422),
                                         ('server_use_received', 4481456),
                                         ('virtual_action_executed', 4481456),
                                         ('virtual_action_executed', 4481476)])
        self.phase = {}

    def wait(self, outcome, poll):
        return wait_gameplay(outcome, poll, self.recipe, {}, self.phase, self.ticks, self.events)

    def test_orb_recovery_after_500_ticks_with_lag(self):
        # A late third use and a real 511-tick measurement at 15 TPS.
        report = {'status': 'passed'}
        def poll(outcome, seconds, stage):
            self.assertEqual(seconds, 45)
            self.assertGreater(seconds, (10 + 511 + 2) / 15)
            return outcome()
        self.assertIs(self.wait(lambda: report, poll), report)
        self.assertEqual(self.phase['status'], 'report_received')
        self.assertEqual(self.phase['input_ticks'], [10, 30, 516])

    def test_short_recipes_and_bounded_long_recipes(self):
        self.assertEqual(outcome_window([action(10)], {}), 30)
        self.assertEqual(outcome_window([action(1000, 100)], {}), 60)
        self.assertEqual(outcome_window(self.recipe, {'outcome_wait_seconds': 50}), 50)
        self.assertEqual(outcome_window([action(10)], {'outcome_wait_seconds': 200}), 60)
        self.assertEqual(outcome_window([action(451, 66), action(12)], {}), 45)

    def test_timeout_keeps_actual_input_diagnostics(self):
        poll = Mock(side_effect=TimeoutError('no report'))
        with self.assertRaisesRegex(TimeoutError, 'no report'):
            self.wait(lambda: {}, poll)
        self.assertEqual(self.phase['status'], 'timeout')
        self.assertEqual(self.phase['executed_ticks'], [4481456, 4481476])
        self.assertEqual(self.phase['use_ticks'], [4481456])
        self.assertEqual(self.phase['end_tick'] - self.phase['start_tick'], 525)

    def test_last_poll_returns_unmodified_report_or_propagates_stop(self):
        report = {'status': 'failed', 'error': 'bad cooldown'}
        self.assertIs(self.wait(lambda: report, Mock(side_effect=TimeoutError)), report)
        self.ticks.reset_mock(side_effect=True)
        self.ticks.return_value = None
        with self.assertRaisesRegex(RuntimeError, 'cancelled'):
            self.wait(Mock(side_effect=RuntimeError('cancelled')), Mock(side_effect=TimeoutError))
        self.assertEqual(self.phase['status'], 'failed')

    def test_parallel_runs_and_partial_event_lines(self):
        with tempfile.TemporaryDirectory() as temp:
            path = Path(temp) / 'events.jsonl'
            row = dict(run_id='orb', stage='equipped', tick=42)
            path.write_bytes((json.dumps(row) + '\n').encode())
            offset = path.stat().st_size
            with path.open('ab') as stream:
                for event in [dict(row, run_id='other'), dict(row, tick=55)]:
                    stream.write((json.dumps(event) + '\n').encode())
                stream.write(b'{"run_id":')
            self.assertEqual(run_events(path, offset, 'orb'), [('equipped', 55)])
            self.assertEqual(run_events(path, offset, 'other'), [('equipped', 42)])
