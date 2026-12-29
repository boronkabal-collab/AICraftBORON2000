import unittest
from unittest.mock import Mock

from main_server_test_controller import quick_inputs
from virtual_test_controller import check_mining, validate_virtual_inputs, wait_gameplay


def step(tick, key='mine', hold=24):
    return dict(tick=tick, keys=[key], hold_ticks=hold)


class MiningTests(unittest.TestCase):
    def setUp(self):
        self.kit = [step(t) for t in (10, 40, 70)]
        self.report = dict(status='passed', action_results=[dict(
            event='mine', level='SERVER_HANDLER', handler_acted=True, jar_sha256='digest')])

    def test_exact_input_and_bounded_holds(self):
        self.assertIs(validate_virtual_inputs(quick_inputs(self.kit)), self.kit)
        validate_virtual_inputs([step(2, 'sneak', 100), step(12, hold=1), step(15, hold=100)])
        for invalid in ([step(1, hold=101)], [step(1, hold=0)], [step(1, hold=True)],
                        [step(10), step(34)], [step(1), step(2, 'attack', 1)],
                        [step(31, 'use', 1), step(20)], [step(10)] * 2,
                        [dict(tick=10, keys=['mine', 'attack'], hold_ticks=1)]):
            with self.subTest(invalid=invalid), self.assertRaises(ValueError):
                validate_virtual_inputs(invalid)

    def test_recorded_removals_and_production_action_are_both_required(self):
        phase = {}
        events = [('virtual_mine_completed', t) for t in (33, 54, 91)]
        report = wait_gameplay(lambda: self.report, lambda outcome, *_: outcome(), self.kit, {},
                               phase, Mock(side_effect=[10, 118]), lambda: events)
        check_mining(self.kit, phase, report, 'digest')
        check_mining([step(10, 'use', 1)], {}, {}, 'digest')
        for ticks in ([], [33, 54], [33, 33, 91], [33, 54, 91, 100]):
            with self.subTest(ticks=ticks), self.assertRaises(ValueError):
                check_mining(self.kit, {'mine_ticks': ticks}, report, 'digest')
        for change in (dict(event='use'), dict(handler_acted=False), dict(jar_sha256='stale'), dict(level='client')):
            with self.subTest(change=change), self.assertRaises(ValueError):
                check_mining(self.kit, phase, dict(action_results=[{**report['action_results'][0], **change}]), 'digest')
