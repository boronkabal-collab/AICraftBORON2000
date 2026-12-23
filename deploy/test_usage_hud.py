from contextlib import closing, redirect_stderr, redirect_stdout
import io
import json
import os
from pathlib import Path
import sqlite3
import stat
import tempfile
import unittest
from unittest.mock import patch
from uuid import uuid4

import player_usage as usage


class UsageHudTests(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        self.spool = self.root / 'spool'
        self.spool.mkdir()
        self.db = self.root / 'private' / 'players.sqlite3'
        self.hud = self.root / 'public' / 'remaining.json'
        self.hud.parent.mkdir()
        self.alice, self.bob = str(uuid4()), str(uuid4())
        users = [dict(uuid=self.alice, name='Alice'), dict(uuid=self.bob, name='Bob')]
        (self.root / 'usercache.json').write_text(json.dumps(users))
        self.now = 1800000000
        self.week = 7 * 86400

    def event(self, stamp, actor, **details):
        event = dict(event_id=str(uuid4()), stamp=stamp, player=actor, station='alchemy',
                     stage='name', model='test', effort='medium', status='completed',
                     turns=1, input_tokens=100, cached_input_tokens=80,
                     output_tokens=7, reasoning_output_tokens=3)
        with (self.spool / '2026-01-02.jsonl').open('a') as stream:
            stream.write(json.dumps({**event, **details}) + '\n')

    def cli(self, *args):
        errors = io.StringIO()
        with patch.multiple(usage, DB=self.db, SPOOL=self.spool, MC=self.root, HUD_FILE=self.hud), \
                patch('sys.argv', ['player_usage.py', *args]), patch('time.time', return_value=self.now), \
                redirect_stdout(io.StringIO()), redirect_stderr(errors):
            usage.main()
        return errors.getvalue()

    def test_explicit_sync_only_and_idle_refresh(self):
        self.event(self.now, self.alice)
        self.cli('sync')
        self.assertFalse(self.hud.exists())
        with self.assertRaises(SystemExit):
            self.cli('report', '--hud-file')
        self.assertFalse(self.hud.exists())
        self.assertEqual(self.cli('sync', '--hud-file'), '')
        self.assertEqual(json.loads(self.hud.read_text())['players'][self.alice]['used'], 107)
        self.now += self.week + 1
        self.cli('sync', '--hud-file')
        self.assertEqual(json.loads(self.hud.read_text())['players'][self.alice]['used'], 0)

    def test_rolling_window_limits_no_names_and_no_double_count(self):
        self.cli('sync')
        with closing(sqlite3.connect(self.db)) as con, con:
            con.execute('UPDATE players SET weekly_limit_tokens=100 WHERE player_uuid=?', (self.alice,))
        self.event(self.now - self.week - 1, self.alice)
        self.event(self.now - self.week, self.alice, historical=True)
        self.event(self.now, self.alice, status='partial')
        self.event(self.now, self.alice, status='unmeasured')
        self.event(self.now + 1, self.alice)
        self.event(self.now, 'unknown')
        output = self.hud.with_name('custom.json')
        self.assertEqual(self.cli('sync', '--hud-file', str(output)), '')
        self.assertFalse(self.hud.exists())
        self.assertEqual(json.loads(output.read_text()), {
            'generated_at': self.now,
            'players': {self.alice: {'limit': 100, 'used': 214},
                        self.bob: {'limit': None, 'used': 0}}})
        if os.name == 'posix':
            self.assertEqual(stat.S_IMODE(output.stat().st_mode), 0o640)

    def test_failed_replace_preserves_previous_snapshot_and_import(self):
        self.cli('sync', '--hud-file')
        previous = self.hud.read_bytes()
        self.event(self.now, self.alice)
        with patch('player_usage.os.replace', side_effect=PermissionError('private path')):
            diagnostic = self.cli('sync', '--hud-file')
        self.assertIn('HUD export failed', diagnostic)
        self.assertNotIn('private path', diagnostic)
        self.assertEqual(self.hud.read_bytes(), previous)
        self.assertEqual(list(self.hud.parent.iterdir()), [self.hud])
        with closing(sqlite3.connect(self.db)) as con:
            self.assertEqual(con.execute('SELECT count(*) FROM usage_events').fetchone()[0], 1)
        self.cli('sync', '--hud-file')
        self.assertEqual(json.loads(self.hud.read_text())['players'][self.alice]['used'], 107)

    def test_cannot_replace_the_database(self):
        self.assertIn('HUD export failed', self.cli('sync', '--hud-file', str(self.db)))
        with closing(sqlite3.connect(self.db)) as con:
            self.assertEqual(con.execute('SELECT count(*) FROM players').fetchone()[0], 2)

    def test_fresh_limit_retains_history_and_rolls_after_one_week(self):
        self.event(self.now-5, self.alice)
        self.event(self.now-5, self.bob)
        self.cli('quota','--player',self.alice,'--tokens','14000000','--fresh','--hud-file')
        def hud():
            return json.loads(self.hud.read_text())['players']
        self.assertEqual(hud()[self.alice],{'limit':14000000,'used':0})
        self.assertEqual(hud()[self.bob],{'limit':None,'used':107})
        self.event(self.now+1,self.alice)
        self.now+=2
        self.cli('sync','--hud-file')
        self.assertEqual(hud()[self.alice]['used'],107)
        self.cli('quota','--player',self.alice,'--tokens','15000000','--hud-file')
        self.assertEqual(hud()[self.alice],{'limit':15000000,'used':107})
        with self.assertRaises(ValueError):
            usage.set_weekly_limit(self.db,str(uuid4()),10,fresh=True)
        with closing(sqlite3.connect(self.db)) as con:
            self.assertEqual(con.execute('SELECT count(*) FROM usage_events').fetchone()[0],3)
            self.assertEqual(con.execute('SELECT count(*) FROM quota_starts').fetchone()[0],1)
        self.now+=self.week
        self.cli('sync','--hud-file')
        self.assertEqual(hud()[self.alice],{'limit':15000000,'used':0})
        self.cli('quota','--player',self.alice,'--tokens','unlimited','--hud-file')
        self.assertIsNone(hud()[self.alice]['limit'])


if __name__ == '__main__':
    unittest.main()
