"""Local end-to-end checks for the CLI event collector and SQLite importer."""
from concurrent.futures import ThreadPoolExecutor
from contextlib import closing
import json
import os
from pathlib import Path
import sqlite3
import tempfile
from threading import Barrier, Lock
import unittest
from unittest.mock import patch
from uuid import uuid4

import player_meter as meter
import player_usage as usage


def line(**event):
    return (json.dumps(event) + '\n').encode()


def turn(inputs, outputs, **details):
    return line(type='turn.completed', usage=dict(input_tokens=inputs, output_tokens=outputs, **details))


class PlayerMeterTests(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        self.spool = self.root / 'events'
        self.spool.mkdir()
        self.db = self.root / 'usage.sqlite3'
        self.requests = self.root / 'world/aicraft/engineering/requests'
        self.requests.mkdir(parents=True)
        env = patch.dict(os.environ, {'AICRAFT_METER_SPOOL': str(self.spool)})
        env.start()
        self.addCleanup(env.stop)
        self.alice, self.bob = str(uuid4()), str(uuid4())
        self.rid = uuid4().hex[:24]
        self.owner_file = self.requests / (self.rid + '.json')

    def sync(self):
        return usage.sync(self.db, self.spool, self.root)

    def rows(self, query):
        with closing(sqlite3.connect(self.db)) as con:
            return con.execute(query).fetchall()

    def report(self, **filters):
        columns, rows = usage.report(self.db, **filters)
        return [dict(zip(columns, row)) for row in rows]

    def test_completed_turns_only_no_raw_text_no_double_count(self):
        output = (line(type='thread.started', thread_id=str(uuid4())) +
                  line(type='item.completed', text='private-message', usage={'input_tokens': 999}) +
                  b'not-json\nnull\n' + turn(True, 1) + turn(-1, 2) +
                  turn(90, 12, cached_input_tokens=40, cache_write_input_tokens=5,
                       reasoning_output_tokens=7) + turn(10, 3))
        with meter.request_context({'X-AICraft-Player': self.alice, 'X-AICraft-Station': 'alchemy'}):
            counts = meter.capture(output, stage='icon', model='test', effort='medium')
            self.assertEqual(counts, dict(input_tokens=100, cached_input_tokens=40,
                                          cache_write_input_tokens=5, output_tokens=15,
                                          reasoning_output_tokens=7))
            self.assertEqual(self.sync(), (1, 0))
            meter.capture(output, stage='icon', model='test', effort='medium')
        self.assertEqual(self.sync(), (0, 0))
        self.assertEqual(self.sync(), (0, 0))
        for path in self.spool.glob('*.jsonl'):
            self.assertNotIn(b'private-message', path.read_bytes())
        self.assertEqual(self.rows('SELECT player_uuid, calls, turns, fresh_input_tokens, '
                                   'cached_input_tokens, output_tokens, reasoning_output_tokens, '
                                   'total_tokens FROM daily_usage'), [(self.alice, 1, 2, 60, 40, 15, 7, 115)])

    def test_engineering_uses_matching_server_request_even_when_it_arrives_late(self):
        self.owner_file.write_text(json.dumps(dict(request_id='wrong', requester_uuid=self.bob)))
        with meter.request_context({'X-AICraft-Request': self.rid, 'X-AICraft-Player': self.bob,
                                    'X-AICraft-Station': 'alchemy'}):
            meter.capture(turn(5, 2), stage='concept')
        meter.capture(turn(20, 3), stage='plan_review', request_id=self.rid)
        self.assertEqual(self.sync(), (2, 0))
        self.assertEqual(self.report()[0]['uuid'], 'unattributed')
        self.owner_file.write_text(json.dumps(dict(request_id=self.rid, requester_uuid=self.alice)))
        self.assertEqual(self.sync(), (0, 0))
        row, = self.report()
        self.assertEqual((row['uuid'], row['operations'], row['calls'], row['total_tokens']),
                         (self.alice, 1, 2, 30))
        self.assertEqual(self.rows('SELECT DISTINCT station FROM usage_events'), [('engineering',)])

    def test_retries_charge_observed_turns_even_on_failure_and_preserve_unknowns(self):
        def log(attempt):
            return meter.agent_log(self.root / f'cli-{attempt}', self.rid, attempt, 'test', 'medium')

        with self.assertRaises(TimeoutError), log(1) as stream:
            stream.write(turn(8, 2))
            raise TimeoutError()
        with log(2) as stream:
            stream.write(turn(4, 1) + line(type='turn.failed'))
        with log(3) as stream:
            stream.write(line(type='turn.failed'))
        with log(4) as stream:
            stream.write(turn(10, 3))
        meter.capture(b'', stage='mechanic', request_id=self.rid, attempt=5, historical=True)
        self.assertEqual(self.sync(), (4, 0))
        self.assertEqual(self.rows('SELECT attempt, status, input_tokens FROM usage_events ORDER BY attempt'),
                         [(1, 'partial', 8), (2, 'partial', 4), (3, 'unmeasured', None), (4, 'completed', 10)])
        row, = self.report()
        self.assertEqual((row['operations'], row['calls'], row['unmeasured'], row['total_tokens']),
                         (1, 4, 1, 28))

    def test_malformed_spool_rows_do_not_lose_unfinished_tail(self):
        path = self.spool / '2026-01-02.jsonl'
        event = dict(event_id='one', station='items', stage='name', model='test', effort='low',
                     status='completed', stamp=1, turns=1, input_tokens=8, output_tokens=2)
        valid = line(**event)
        path.write_bytes(b'{\n' + b'x' * 9000 + b'\n' + line(**event, cached_input_tokens=9) +
                         line(**event, reasoning_output_tokens=3) + line(**event, request_id='../bad') +
                         valid[:20])
        self.assertEqual(self.sync(), (0, 5))
        self.assertEqual(self.sync(), (0, 0))
        with path.open('ab') as stream:
            stream.write(valid[20:])
        self.assertEqual(self.sync(), (1, 0))
        self.assertEqual(self.report()[0]['total_tokens'], 10)
        self.assertEqual(self.report(days=7), [])

    def test_interleaved_requests_do_not_mix_player_operation_or_station(self):
        active = Barrier(2, timeout=5)
        writer = Lock()

        def generate(actor, station, count):
            with meter.request_context({'X-AICraft-Player': actor, 'X-AICraft-Station': station,
                                        'X-AICraft-Operation': str(uuid4())}):
                active.wait()
                for stage in ('name', 'icon'):
                    with writer:
                        meter.capture(turn(count, 1), stage=stage)
                active.wait()

        with ThreadPoolExecutor(max_workers=2) as pool:
            a = pool.submit(generate, self.alice, 'alchemy', 10)
            b = pool.submit(generate, self.bob, 'deconstructor', 20)
            a.result()
            b.result()
        with meter.request_context({'X-AICraft-Player': 'unknown'}):
            meter.capture(turn(1, 1), stage='icon')
        self.assertEqual(self.sync(), (5, 0))
        self.assertCountEqual(self.rows('SELECT player_uuid, station, count(distinct operation), '
                                        'sum(input_tokens + output_tokens) FROM usage_events '
                                        'GROUP BY player_uuid, station'),
                              [(self.alice, 'alchemy', 1, 22), (self.bob, 'deconstructor', 1, 42),
                               (None, 'items', 1, 2)])

    def test_read_only_report_by_name_or_uuid_and_time(self):
        with self.assertRaises(sqlite3.OperationalError):
            self.report()
        self.assertFalse(self.db.exists())
        (self.root / 'usercache.json').write_text(json.dumps([dict(uuid=self.alice, name='Alice')]))
        with meter.request_context({'X-AICraft-Player': self.alice}):
            meter.capture(turn(4, 3), stage='name', timestamp=1, historical=True)
            meter.capture(turn(40, 30), stage='icon')
        with meter.request_context({'X-AICraft-Player': self.bob}):
            meter.capture(turn(9, 2), stage='name')
        self.assertEqual(self.sync(), (3, 0))
        self.assertEqual(self.report(player='aLiCe'), self.report(player=self.alice))
        row, = self.report(player='Alice')
        self.assertEqual((row['historical'], row['total_tokens']), (1, 77))
        row, = self.report(player=self.alice, days=7, details=True)
        self.assertEqual((row['player'], row['stage'], row['total_tokens']), ('Alice', 'icon', 70))

    def test_limit_and_history_follow_uuid_after_rename(self):
        users = self.root / 'usercache.json'
        users.write_text(json.dumps([dict(uuid=self.alice, name='Alice')]))
        with meter.request_context({'X-AICraft-Player': self.alice}):
            meter.capture(turn(10, 5), stage='name')
        self.assertEqual(self.sync(), (1, 0))
        with closing(sqlite3.connect(self.db)) as con, con:
            con.execute('UPDATE players SET weekly_limit_tokens=100 WHERE player_uuid=?', (self.alice,))
        users.write_text(json.dumps([dict(uuid=self.alice, name='NewName'), dict(uuid=self.bob, name='Alice')]))
        self.assertEqual(self.sync(), (0, 0))
        self.assertEqual(self.report(player='Alice'), [])
        self.assertEqual(self.report(player='NewName')[0]['total_tokens'], 15)
        self.assertCountEqual(self.rows('SELECT player_uuid, weekly_limit_tokens FROM players'),
                              [(self.alice, 100), (self.bob, None)])

    def test_unavailable_spool_does_not_break_generation_or_log_raw_content(self):
        with patch.object(meter, '_append', side_effect=OSError('private-error')), self.assertLogs() as log:
            counts = meter.capture(turn(4, 1), stage='icon')
        self.assertEqual(counts['input_tokens'], 4)
        self.assertNotIn('private-error', str(log.output))


if __name__ == '__main__':
    unittest.main()
