"""Import numeric generation events and print an owner's read-only report."""
import argparse
import csv
import datetime as dt
import json
import os
from pathlib import Path
import re
import sqlite3
import stat
import sys
import tempfile
import time
import uuid

DB = Path('/var/lib/aicraft-usage/players.sqlite3')
SPOOL = Path('/var/lib/aicraft-meter')
MC = Path('/opt/minecraft-survival')
HUD_FILE = Path('/var/lib/aicraft-usage-public/remaining.json')
READ_FLAGS = os.O_RDONLY | getattr(os,'O_NONBLOCK',0) | getattr(os,'O_NOFOLLOW',0) | getattr(os,'O_BINARY',0)
FIELDS = ('input_tokens', 'cached_input_tokens', 'cache_write_input_tokens',
          'output_tokens', 'reasoning_output_tokens')

SCHEMA = """
CREATE TABLE IF NOT EXISTS players(
    player_uuid TEXT PRIMARY KEY NOT NULL,
    name TEXT,
    weekly_limit_tokens INTEGER DEFAULT NULL CHECK(weekly_limit_tokens >= 0)
);
CREATE TABLE IF NOT EXISTS quota_starts(
    player_uuid TEXT PRIMARY KEY NOT NULL REFERENCES players(player_uuid),
    started_at INTEGER NOT NULL CHECK(started_at >= 0)
);
CREATE TABLE IF NOT EXISTS usage_events(
    event_id TEXT PRIMARY KEY NOT NULL,
    stamp INTEGER NOT NULL,
    player_uuid TEXT REFERENCES players(player_uuid),
    operation TEXT NOT NULL,
    station TEXT NOT NULL,
    stage TEXT NOT NULL,
    model TEXT NOT NULL,
    effort TEXT NOT NULL,
    attempt INTEGER,
    status TEXT NOT NULL,
    historical INTEGER NOT NULL,
    turns INTEGER NOT NULL,
    input_tokens INTEGER,
    cached_input_tokens INTEGER,
    cache_write_input_tokens INTEGER,
    output_tokens INTEGER,
    reasoning_output_tokens INTEGER
);
CREATE INDEX IF NOT EXISTS owner_time ON usage_events(player_uuid,stamp);
CREATE INDEX IF NOT EXISTS by_operation ON usage_events(operation);
CREATE TABLE IF NOT EXISTS cursors(
    filename TEXT PRIMARY KEY, inode INTEGER NOT NULL, offset INTEGER NOT NULL
);
CREATE VIEW IF NOT EXISTS daily_usage AS
SELECT date(stamp,'unixepoch') AS utc_day, player_uuid,station,stage,model,effort,
    count(*) calls, sum(turns) turns, sum(status='unmeasured') unmeasured,
    sum(input_tokens) input_tokens, sum(cached_input_tokens) cached_input_tokens,
    sum(input_tokens-cached_input_tokens) fresh_input_tokens, sum(output_tokens) output_tokens,
    sum(reasoning_output_tokens) reasoning_output_tokens,
    sum(input_tokens+output_tokens) total_tokens
FROM usage_events GROUP BY utc_day,player_uuid,station,stage,model,effort;
"""

def uid(raw):
    try:
        return str(uuid.UUID(str(raw)))
    except ValueError:
        return None


def read_json(path, limit=2_000_000):
    try:
        if not stat.S_ISREG(path.lstat().st_mode) or path.stat().st_size>limit:
            return None
        with os.fdopen(os.open(path, READ_FLAGS), 'rb') as f:
            return json.loads(f.read(limit+1))
    except (OSError,ValueError,RecursionError):
        return None


def request_owner(mc, ident):
    if not re.fullmatch('[a-f0-9]{24}', ident):
        return None
    data=read_json(mc/'world/aicraft/engineering/requests'/(ident+'.json'))
    if isinstance(data,dict) and data.get('request_id')==ident:
        return uid(data.get('requester_uuid'))
    return None


def register_players(con, mc):
    for path in [mc/'usercache.json',mc/'whitelist.json']:
        users=read_json(path)
        if not isinstance(users,list):
            continue
        for p in users:
            if not isinstance(p,dict):continue
            actor=uid(p.get('uuid'))
            name=p.get('name')
            if actor and isinstance(name,str) and re.fullmatch('[A-Za-z0-9_]{1,32}',name):
                con.execute('INSERT INTO players(player_uuid,name) VALUES (?,?) '
                            'ON CONFLICT(player_uuid) DO UPDATE SET name=excluded.name '
                            'WHERE players.name IS NOT excluded.name',(actor,name))


def save_event(con, mc, event, owners):
    def label(key):
        value=event.get(key)
        pattern = r'[A-Za-z0-9_][A-Za-z0-9_.:/@+-]{0,159}' if key=='model' else r'[A-Za-z0-9_.-]{1,72}'
        if not isinstance(value,str) or not re.fullmatch(pattern,value):
            raise ValueError(key)
        return value

    def number(key):
        value=event.get(key,0)
        if type(value) is not int or not 0<=value<=10**12:
            raise ValueError(key)
        return value

    if not isinstance(event,dict):
        raise ValueError('object')
    key=label('event_id')
    station=label('station') if event.get('station') else 'unknown'
    if station not in ('alchemy','deconstructor','items','engineering','unknown'):
        raise ValueError('station')
    status=label('status')
    if status not in ('completed','partial','unmeasured'):
        raise ValueError('status')
    ident=event.get('request_id')
    if ident:
        if not isinstance(ident,str) or not re.fullmatch('[a-f0-9]{24}',ident):
            raise ValueError('request')
        if ident not in owners:
            owners[ident]=request_owner(mc,ident)
        actor=owners[ident]
        station='engineering'
    else:
        actor=uid(event.get('player')) if station in ('alchemy','deconstructor','items') else None
    operation=ident or uid(event.get('operation')) or key
    counts=[number(k) for k in FIELDS]
    if counts[1]>counts[0] or counts[4]>counts[3]:
        raise ValueError('invalid token subset')
    if status=='unmeasured':
        counts=[None]*len(FIELDS)
    if actor:
        con.execute('INSERT OR IGNORE INTO players(player_uuid) VALUES (?)',(actor,))
    row=(key,number('stamp'),actor,operation,station,label('stage'),label('model'),label('effort'),
         number('attempt') if event.get('attempt') is not None else None,status,
         int(event.get('historical') is True),number('turns'),*counts)
    return con.execute('INSERT INTO usage_events VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?) '
                       'ON CONFLICT(event_id) DO NOTHING',row).rowcount


def sync(db=DB, spool=SPOOL, mc=MC):
    old_mask=os.umask(0o077)
    try:
        db.parent.mkdir(exist_ok=True,parents=True)
        con=sqlite3.connect(db,timeout=10)
    finally:
        os.umask(old_mask)
    added=skipped=0
    owners={}
    try:
        con.execute('PRAGMA foreign_keys=ON')
        con.execute('PRAGMA journal_mode=WAL')
        con.executescript(SCHEMA)
        con.execute('BEGIN IMMEDIATE')
        register_players(con,mc)
        for path in sorted(spool.glob('*.jsonl')):
            if not re.fullmatch(r'[0-9-]{10}\.jsonl',path.name) or not stat.S_ISREG(path.lstat().st_mode):
                continue
            with os.fdopen(os.open(path,READ_FLAGS),'rb') as f:
                info=os.fstat(f.fileno())
                last=con.execute('SELECT inode,offset FROM cursors WHERE filename=?',(path.name,)).fetchone()
                if last and last[0]==info.st_ino and last[1]<=info.st_size:
                    f.seek(last[1])
                if f.tell()==info.st_size:
                    continue
                offset=f.tell()
                while offset<info.st_size:
                    line=f.readline(8192)
                    if not line.endswith(b'\n'):
                        if len(line)<8192:
                            break
                        while line and not line.endswith(b'\n'):
                            line=f.readline(8192)
                        if not line:break
                        skipped+=1
                    else:
                        try:
                            added+=save_event(con,mc,json.loads(line),owners)
                        except (TypeError,ValueError,RecursionError):
                            skipped+=1
                    offset=f.tell()
                con.execute('INSERT OR REPLACE INTO cursors VALUES (?,?,?)',(path.name,info.st_ino,offset))
        # A request may have been written concurrently. Never infer ownership from a prompt.
        for (rid,) in con.execute("SELECT DISTINCT operation FROM usage_events WHERE player_uuid IS NULL AND station='engineering'"):
            actor=request_owner(mc,rid)
            if actor:
                con.execute('INSERT OR IGNORE INTO players(player_uuid) VALUES (?)',(actor,))
                con.execute("UPDATE usage_events SET player_uuid=? WHERE operation=? AND player_uuid IS NULL AND station='engineering'",(actor,rid))
        con.commit()
        return added, skipped
    finally:
        con.close()


def report(db,days=None,player=None,details=False):
    args=[]
    where=[]
    if days is not None:
        where.append("e.stamp>=CAST(strftime('%s','now') AS INTEGER)-?")
        args.append(days*86400)
    if player:
        where.append('(p.name=? COLLATE NOCASE OR e.player_uuid=?)')
        args.extend([player,player])
    extra=',e.station,e.stage,e.model,e.effort' if details else ''
    query="""SELECT coalesce(p.name,'?') player,coalesce(e.player_uuid,'unattributed') uuid""" + extra + """,
          count(distinct e.operation) operations,count(*) calls,
          sum(e.status='unmeasured') unmeasured,sum(e.historical) historical,
          sum(e.input_tokens-e.cached_input_tokens) fresh_input,
          sum(e.cached_input_tokens) cached_input,sum(e.output_tokens) output,
          sum(e.reasoning_output_tokens) reasoning_in_output,
          sum(e.input_tokens+e.output_tokens) total_tokens
          FROM usage_events e LEFT JOIN players p USING(player_uuid) """
    if where:query+=' WHERE '+' AND '.join(where)
    query+=' GROUP BY e.player_uuid'+extra+' ORDER BY total_tokens DESC'
    con=sqlite3.connect(db.resolve().as_uri()+'?mode=ro',uri=True)
    try:
        cur=con.execute(query,args)
        return [r[0] for r in cur.description],cur.fetchall()
    finally:
        con.close()


def set_weekly_limit(db, actor, limit, *, fresh=False):
    """Set one existing UUID's allowance without rewriting any usage records."""
    if not actor or uid(actor) != actor or (limit is not None and
            (type(limit) is not int or not 0 <= limit < 2**63)):
        raise ValueError('Expected a canonical player UUID and a nonnegative token limit')
    con = sqlite3.connect(db.resolve().as_uri() + '?mode=rw', uri=True, timeout=10)
    try:
        with con:
            con.execute('BEGIN IMMEDIATE')
            changed = con.execute('UPDATE players SET weekly_limit_tokens=? WHERE player_uuid=?',
                                  (limit, actor))
            if changed.rowcount != 1:
                raise ValueError('Unknown player UUID')
            if limit is None:
                con.execute('DELETE FROM quota_starts WHERE player_uuid=?', (actor,))
            elif fresh:
                con.execute('INSERT INTO quota_starts VALUES (?,?) ON CONFLICT(player_uuid) '
                            'DO UPDATE SET started_at=excluded.started_at', (actor, int(time.time())))
    finally:
        con.close()


def export_hud(db, path):
    """Atomically publish only per-UUID seven-day totals, including idle players."""
    now = int(time.time())
    db = db.resolve()
    if path.resolve() in (db, Path(str(db) + '-wal'), Path(str(db) + '-shm')):
        raise ValueError('HUD destination conflicts with database')
    con = sqlite3.connect(db.as_uri() + '?mode=ro', uri=True)
    players = {}
    try:
        rows = con.execute("""
            SELECT p.player_uuid, p.weekly_limit_tokens,
                   coalesce(sum(e.input_tokens + e.output_tokens), 0)
              FROM players p LEFT JOIN quota_starts q ON q.player_uuid=p.player_uuid
              LEFT JOIN usage_events e ON e.player_uuid=p.player_uuid
                AND e.stamp BETWEEN max(?,coalesce(q.started_at,0)) AND ?
             GROUP BY p.player_uuid ORDER BY p.player_uuid
        """, (now - 7 * 86400, now))
        for actor, limit, used in rows:
            if uid(actor) != actor or (limit is not None and type(limit) is not int) or type(used) is not int:
                raise ValueError('Invalid HUD record')
            players[actor] = {'limit': limit, 'used': used}
    finally:
        con.close()

    # Keep the new inode on the destination filesystem, with its setgid group.
    temporary = None
    try:
        with tempfile.NamedTemporaryFile(mode='w', encoding='utf-8', dir=path.parent,
                                         prefix='.hud-', delete=False) as output:
            temporary = Path(output.name)
            json.dump({'generated_at': now, 'players': players}, output, separators=(',', ':'))
            output.flush()
            if os.name == 'posix':
                os.fchmod(output.fileno(), 0o640)
            os.fsync(output.fileno())
        os.replace(temporary, path)
    finally:
        if temporary is not None:
            temporary.unlink(missing_ok=True)


def main():
    parser=argparse.ArgumentParser(description='Player generation usage and allowances.')
    parser.add_argument('action',choices=['sync','report','quota'])
    parser.add_argument('--tokens',help='For quota, a token count or unlimited')
    parser.add_argument('--fresh',action='store_true',help='Count only usage starting now')
    parser.add_argument('--player')
    parser.add_argument('--days',type=int)
    parser.add_argument('--details',action='store_true')
    parser.add_argument('--csv',action='store_true')
    parser.add_argument('--hud-file', type=Path, nargs='?', const=HUD_FILE,
                        help='After sync, publish the seven-day HUD snapshot at this path')
    opts=parser.parse_args()
    if opts.action=='quota':
        if not opts.player or uid(opts.player)!=opts.player or not re.fullmatch(r'unlimited|[0-9]{1,18}',opts.tokens or ''):
            parser.error('quota requires --player UUID and --tokens COUNT or unlimited')
        limit = None if opts.tokens=='unlimited' else int(opts.tokens)
        sync(DB,SPOOL,MC)
        set_weekly_limit(DB,opts.player,limit,fresh=opts.fresh)
        export_hud(DB,opts.hud_file or HUD_FILE)
        return
    if opts.tokens is not None or opts.fresh:
        parser.error('--tokens and --fresh require quota')
    if opts.action=='sync':
        added,skipped=sync(DB, SPOOL, MC)
        if added or skipped:print(f'Imported {added} events, rejected {skipped} malformed rows')
        # Refresh the rolling window even when this sync found no new events.
        if opts.hud_file is not None:
            try:
                export_hud(DB, opts.hud_file)
            except (OSError, sqlite3.Error, ValueError, RuntimeError) as error:
                print('Usage import committed. HUD export failed:', type(error).__name__, file=sys.stderr)
    else:
        if opts.hud_file is not None:
            parser.error('--hud-file requires sync')
        columns,rows=report(DB,opts.days,opts.player,opts.details)
        writer=csv.writer(sys.stdout,delimiter=',' if opts.csv else '\t',lineterminator='\n')
        writer.writerows([columns,*rows])


if __name__=='__main__':
    main()
