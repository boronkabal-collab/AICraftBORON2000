"""Single-controller scheduler for two isolated JVMs.

The authenticated handler supplies trusted _pool_target, _pool_fingerprint,
_pool_first and _deadline, never caller-provided private fields. The runner
must commit data['_pool_before_load'](run_id) immediately before the first
operation that can execute candidate code. Never publish from inside run().
An interrupted HTTP call can be resubmitted with the same identity. We retain
queue order, but never execute abandoned paths from disk without revalidation.
"""
from contextlib import contextmanager, closing, ExitStack
import json
import math
import os
from pathlib import Path
import re
import sqlite3
import threading
import time


_DB = 'virtual-pool.sqlite3'
_NODES = ('a', 'b')
_CV = threading.Condition()
_pools = {}
_SCHEMA = """
CREATE TABLE IF NOT EXISTS jobs (
  id INTEGER PRIMARY KEY, request_id TEXT, version TEXT, digest TEXT, fingerprint TEXT,
  target TEXT, stage TEXT, priority INTEGER, state TEXT, node TEXT, run_id TEXT,
  reason TEXT DEFAULT '', attempts TEXT DEFAULT '[]', updated INTEGER
);
CREATE INDEX IF NOT EXISTS by_request ON jobs(request_id,id);
CREATE INDEX IF NOT EXISTS by_state ON jobs(state,priority,id);
CREATE TABLE IF NOT EXISTS nodes (
  name TEXT PRIMARY KEY, dirty INTEGER DEFAULT 0, last_use INTEGER DEFAULT 0,
  retry_after INTEGER DEFAULT 0, reset_error TEXT DEFAULT ''
);
INSERT OR IGNORE INTO nodes(name) VALUES ('a'),('b');
"""


def _match(value, pattern):
    return isinstance(value, str) and re.fullmatch(pattern, value) is not None


def _digest(value):
    return _match(value, '[0-9a-f]{64}')


def _validate(data):
    if not isinstance(data, dict):
        raise ValueError('Expected test request')
    ident, version, digest = (data.get(key) for key in ('request_id', 'version', 'jar_sha256'))
    target, fingerprint = data.get('_pool_target'), data.get('_pool_fingerprint', digest)
    if fingerprint is None:
        fingerprint = digest
    stage, first = data.get('test_stage', 'full'), data.get('_pool_first', False)
    if not (_match(ident, '[0-9a-f]{24}') and _match(version, '[A-Za-z0-9._-]{1,80}')
            and _digest(digest) and _digest(fingerprint) and _match(target, '[a-zA-Z0-9_./:-]{1,512}')
            and stage in ('critical', 'full') and type(first) is bool):
        raise ValueError('Invalid test identity, target, stage or fingerprint')
    limit = time.monotonic() + 850
    deadline = data.get('_deadline', limit)
    if type(deadline) not in (int, float) or (type(deadline) is float and not math.isfinite(deadline)):
        raise ValueError('Invalid test deadline')
    priority = (0 if first else 1) if stage == 'critical' else 2
    return (ident, version, digest, fingerprint, target, stage, priority), min(deadline, limit)


def _blocked(db, digest, fingerprint, active=False):
    # An uncommitted outcome is unsafe for publication, too. Dispatchers wait
    # for conflicting active runs and check the final outcome before loading.
    return db.execute("""SELECT node,run_id,reason FROM jobs
        WHERE (state='crash' OR (? AND state='exposed')) AND (digest=? OR fingerprint=?)
        ORDER BY id DESC LIMIT 1""", (active, digest, fingerprint)).fetchone()


def is_quarantined(base, digest, fingerprint=None):
    """For the privileged publication gate. Read errors must block publication."""
    if not _digest(digest) or (fingerprint is not None and not _digest(fingerprint)):
        raise ValueError('Invalid artifact digest')
    path = Path(base) / _DB
    if not path.exists():
        return False
    with closing(sqlite3.connect(path.resolve().as_uri() + '?mode=ro', uri=True)) as db:
        return _blocked(db, digest, fingerprint, active=True) is not None


@contextmanager
def release_guard(base, digest, fingerprint):
    """Make the last receipt check atomic with respect to the next before_load."""
    with _CV:
        if is_quarantined(base, digest, fingerprint):
            raise ValueError('Quarantined module')
        yield


def _error(kind, message):
    label = {'infrastructure': 'fixture', 'quarantined': 'candidate_crash', 'crash': 'candidate_crash'}
    return dict(status='failed', pool_failure=kind, error='[' + label.get(kind, kind) + '] ' + message)


class _ControllerBusy(Exception):
    pass


@contextmanager
def _exclusive(path):
    """Kernel-held ownership of all active runs and asynchronous resets."""
    flags = os.O_RDWR | os.O_CREAT | getattr(os, 'O_NOFOLLOW', 0) | getattr(os, 'O_BINARY', 0)
    with os.fdopen(os.open(path, flags, 0o600), 'r+b', buffering=0) as lock:
        if os.name == 'nt':
            import msvcrt
            if not os.fstat(lock.fileno()).st_size:
                lock.write(b'0')
            lock.seek(0)
            try:
                msvcrt.locking(lock.fileno(), msvcrt.LK_NBLCK, 1)
            except OSError as exc:
                raise _ControllerBusy from exc
            try:
                yield
            finally:
                msvcrt.locking(lock.fileno(), msvcrt.LK_UNLCK, 1)
        else:
            import fcntl
            try:
                fcntl.flock(lock.fileno(), fcntl.LOCK_EX | fcntl.LOCK_NB)
            except BlockingIOError as exc:
                raise _ControllerBusy from exc
            yield  # Closing the descriptor releases the flock.


class _Pool:
    def __init__(self, base):
        base.mkdir(mode=0o700, exist_ok=True, parents=True)
        if os.name == 'posix' and (base.stat().st_uid != os.geteuid() or base.stat().st_mode & 0o077):
            raise PermissionError('Pool directory must be private to the controller')
        self.base, self.users, self.resets = base, 0, set()
        with ExitStack() as stack:
            stack.enter_context(_exclusive(base / 'controller.lock'))
            db = sqlite3.connect(base / _DB, check_same_thread=False)
            stack.callback(db.close)
            db.row_factory = sqlite3.Row
            db.executescript(_SCHEMA)
            # The process lock proves nobody can still commit an old lease.
            with db:
                db.execute("UPDATE jobs SET state='crash',reason='Controller interrupted after load boundary' WHERE state='exposed'")
                db.execute("UPDATE jobs SET state='detached' WHERE state IN ('queued','preparing')")
            self.db, self.stack = db, stack.pop_all()

    def close_if_idle(self):
        if not self.users and not self.resets:
            del _pools[self.base]
            self.stack.close()
        _CV.notify_all()

    def reset_node(self, node, reset):
        # Dirty was committed *before* handing the node to run(). A power
        # loss during cleanup leaves the node unavailable until a fresh reset.
        def clean():
            failure = ''
            try:
                if reset(node) is False:
                    failure = 'Reset rejected'
            except Exception as exc:
                failure = type(exc).__name__
            with _CV:
                try:
                    with self.db:
                        self.db.execute('UPDATE nodes SET dirty=?,retry_after=?,reset_error=? WHERE name=?',
                                        (bool(failure), int(time.time()) + 15 if failure else 0, failure, node))
                finally:
                    self.resets.remove(node)
                    self.close_if_idle()
        self.resets.add(node)
        try:
            threading.Thread(target=clean, name='virtual-reset-' + node, daemon=True).start()
        except Exception:
            self.resets.remove(node)
            raise

    def enqueue(self, fields):
        ident, version, digest, fingerprint, target, stage, priority = fields
        db = self.db
        last = db.execute('SELECT * FROM jobs WHERE request_id=? ORDER BY id DESC LIMIT 1', (ident,)).fetchone()
        if last and last['digest'] != digest and db.execute(
                'SELECT 1 FROM jobs WHERE request_id=? AND digest=?', (ident, digest)).fetchone():
            return _error('stale', 'Superseded candidate; use the current build')
        if last and last['digest'] == digest and last['stage'] == stage:
            if last['state'] in ('queued', 'preparing', 'exposed'):
                return _error('duplicate', 'Identical test already scheduled')
            if (last['state'] == 'detached' and last['version'] == version
                    and last['fingerprint'] == fingerprint and last['target'] == target):
                db.execute("UPDATE jobs SET state='queued',node=NULL WHERE id=?", (last['id'],))
                return last['id']
        return db.execute("""INSERT INTO jobs(request_id,version,digest,fingerprint,target,stage,priority,state,updated)
                           VALUES (?,?,?,?,?,?,?,'queued',?)""", (*fields, int(time.time()))).lastrowid

    def check(self, ticket, fields):
        ident, version, digest, fingerprint = fields[:4]
        block = _blocked(self.db, digest, fingerprint)
        if block:
            return _error('quarantined', 'Blocked on both nodes; repair the implementation before retry. '
                          f"node={block['node']} run={block['run_id']} cause={block['reason'][:600]}")
        if ticket and self.db.execute('SELECT 1 FROM jobs WHERE id>? AND request_id=? AND digest!=?',
                           (ticket, ident, digest)).fetchone():
            return _error('stale', 'A newer build replaced this candidate')

    def claim(self, ticket, reset):
        db = self.db
        busy = db.execute("SELECT * FROM jobs WHERE state IN ('preparing','exposed')").fetchall()
        taken = {job['node'] for job in busy} | self.resets
        ready = []
        for node in db.execute('SELECT * FROM nodes ORDER BY last_use,name').fetchall():
            name = node['name']
            if name in taken:
                continue
            if not node['dirty']:
                ready.append(name)
            elif node['retry_after'] <= time.time():
                self.reset_node(name, reset)
        if not ready:
            if not busy and not self.resets:
                return _error('infrastructure', 'Both test nodes awaiting recovery')
            return None
        for job in db.execute("SELECT * FROM jobs WHERE state='queued' ORDER BY priority,id"):
            if any(row[key] == job[key] for row in busy for key in ('request_id', 'target', 'digest', 'fingerprint')):
                continue
            tried = {attempt['node'] for attempt in json.loads(job['attempts'])}
            node = next((name for name in ready if name not in tried), None)
            if node is None:
                if job['id'] == ticket and not busy and not self.resets:
                    return _error('infrastructure', 'No untried test node available')
                continue
            if job['id'] != ticket:
                return None
            db.execute("UPDATE nodes SET dirty=1,last_use=? WHERE name=?", (time.time_ns(), node))
            db.execute("UPDATE jobs SET state='preparing',node=?,run_id=NULL WHERE id=?", (node, ticket))
            return node

    def maintain_node(self, node, healthy, reset):
        with _CV:
            if node in self.resets:
                return 'resetting'
            if self.db.execute("SELECT 1 FROM jobs WHERE node=? AND state IN ('preparing','exposed')",
                               (node,)).fetchone():
                return 'busy'
            state = self.db.execute('SELECT * FROM nodes WHERE name=?', (node,)).fetchone()
            if state['dirty']:
                if state['retry_after'] > time.time():
                    return 'cooldown'
                self.reset_node(node, reset)
                return 'resetting'
        # A heartbeat may involve external I/O. Never hold the scheduling lock
        # for it, nor apply its result to a subsequently claimed JVM.
        if _alive(healthy, node):
            return 'healthy'
        with _CV:
            with self.db:
                marked = self.db.execute('UPDATE nodes SET dirty=1 WHERE name=? AND dirty=0 AND last_use=?',
                                         (node, state['last_use'])).rowcount
            if not marked:
                return 'resetting' if node in self.resets else 'busy'
            self.reset_node(node, reset)
            return 'resetting'


@contextmanager
def _session(base):
    base = Path(base).resolve()
    with _CV:
        if base not in _pools:
            try:
                _pools[base] = _Pool(base)
            except _ControllerBusy:
                pass
        pool = _pools.get(base)
        if pool:
            pool.users += 1
    try:
        yield pool
    finally:
        if pool:
            with _CV:
                pool.users -= 1
                pool.close_if_idle()


def _alive(healthy, node):
    try:
        return bool(healthy(node))
    except Exception:
        return False


def maintain(base, healthy, reset):
    """One startup/watchdog pass. Call periodically in the controller process."""
    with _session(base) as pool:
        if pool is None:
            return dict.fromkeys(_NODES, 'busy')
        return {node: pool.maintain_node(node, healthy, reset) for node in _NODES}


def wait_for_resets(base, timeout=30):
    base = Path(base).resolve()
    with _CV:
        return _CV.wait_for(lambda: base not in _pools or not _pools[base].resets, timeout)


def _execute(pool, node, ticket, fields, data, run, healthy, deadline):
    exposed = False
    registered_run = None

    def before_load(run_id=None):
        nonlocal exposed, registered_run
        if run_id is not None and not _match(run_id, '[a-f0-9]{32}'):
            raise ValueError('Invalid run ID')
        with _CV, pool.db:
            if time.monotonic() >= deadline or pool.check(ticket, fields):
                raise ValueError('Expired or superseded test lease')
            changed = pool.db.execute("""UPDATE jobs SET state='exposed',run_id=?,updated=?
                WHERE id=? AND node=? AND state='preparing'""", (run_id, int(time.time()), ticket, node))
            if not changed.rowcount:
                raise ValueError('Inactive test lease')
            exposed, registered_run = True, run_id

    if not _alive(healthy, node):
        return _error('infrastructure', 'Node unavailable before candidate load')
    try:
        result = run(node, dict(data, _pool_before_load=before_load, _virtual_slot=_NODES.index(node)))
        if not isinstance(result, dict) or result.get('status') not in ('passed', 'failed'):
            raise ValueError('Invalid node result')
        if result.get('pool_failure') not in (None, 'crash', 'infrastructure', 'invalid', 'stale'):
            raise ValueError('Unknown node failure')
        if result['status'] == 'passed' and (not exposed or result.get('pool_failure')
                or (registered_run and result.get('run_id') != registered_run)
                or any(result.get(k) != data[k] for k in ('request_id', 'version', 'jar_sha256'))):
            raise ValueError('Unverified candidate identity or load')
    except Exception as exc:
        if exposed:
            return _error('crash', 'Runner interrupted after load: ' + type(exc).__name__)
        return _error('invalid' if isinstance(exc, ValueError) else 'infrastructure',
                      'Runner stopped before load: ' + type(exc).__name__)
    if not _alive(healthy, node) or result.get('pool_failure') in ('crash', 'infrastructure'):
        reason = str(result.get('error') or 'Lost node health during test')[:1000]
        return {**result, **_error('crash' if exposed else 'infrastructure', reason)}
    return result


def dispatch(data, base, run, healthy, reset):
    """Retry pre-load infrastructure failures once, always on the other node."""
    try:
        fields, deadline = _validate(data)
    except ValueError as exc:
        return _error('invalid', str(exc))
    with _session(base) as pool:
        if pool is None:
            return _error('infrastructure', 'Another controller owns the test pool')
        db = pool.db
        with _CV, db:
            blocked = pool.check(None, fields)
            if blocked:
                return blocked
            ticket = pool.enqueue(fields)
            if isinstance(ticket, dict):
                return ticket
            attempts = json.loads(db.execute('SELECT attempts FROM jobs WHERE id=?', (ticket,)).fetchone()[0])
        waited = 0
        while True:
            start = time.monotonic()
            with _CV:
                while True:
                    remaining = deadline - time.monotonic()
                    result = pool.check(ticket, fields)
                    if not result and remaining <= 0:
                        result = _error('infrastructure', 'Test queue deadline expired')
                    if not result:
                        with db:
                            claim = pool.claim(ticket, reset)
                        if claim is None:
                            _CV.wait(min(remaining, 1))
                            continue
                        if isinstance(claim, dict):
                            result = claim
                        else:
                            node = claim
                    break
                waited += time.monotonic() - start
                if result:
                    with db:
                        db.execute('UPDATE jobs SET state=?,reason=? WHERE id=?',
                                   (result['pool_failure'], result['error'], ticket))
                    _CV.notify_all()
                    return dict(result, pool_attempts=attempts, test_queue_seconds=round(waited, 3))
            result = _execute(pool, node, ticket, fields, data, run, healthy, deadline)
            with _CV:
                if result.get('pool_failure') != 'crash':
                    result = pool.check(ticket, fields) or result
                registered_run = db.execute('SELECT run_id FROM jobs WHERE id=?', (ticket,)).fetchone()[0]
                if registered_run:
                    result = dict(result, run_id=registered_run)
                outcome = result.get('pool_failure') or result['status']
                reason = str(result.get('error', ''))[:1200]
                attempts.append(dict(node=node, run_id=registered_run, outcome=outcome, error=reason))
                retry = outcome == 'infrastructure' and len(attempts) < 2
                with db:
                    db.execute('UPDATE jobs SET state=?,reason=?,attempts=?,updated=? WHERE id=?',
                               ('queued' if retry else outcome, reason, json.dumps(attempts), int(time.time()), ticket))
                pool.reset_node(node, reset)
                _CV.notify_all()
            if not retry:
                return dict(result, pool_node=node, pool_attempts=attempts, test_queue_seconds=round(waited, 3))
