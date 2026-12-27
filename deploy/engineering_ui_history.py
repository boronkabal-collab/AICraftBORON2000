"""Player-facing observations. Never mutate the queue or grant a publication."""
from collections import OrderedDict
import datetime as dt
import json
import os
from pathlib import Path
import re
import stat
import tempfile
import time
import uuid


_DONE = {'verified', 'completed'}
_END = _DONE | {'completed_partial', 'cancelled', 'failed', 'rejected', 'needs_attention',
                'runtime_error', 'unloaded'}
_PHASES = _END | {'pending', 'claimed', 'running', 'processing', 'retry_pending',
                  'awaiting_game', 'awaiting_user', 'stopping'}
_REASONS = {'player_stop', 'safety_review', 'artifact_mismatch', 'superseded',
            'approval_required', 'delivery_timeout', 'client_offline', 'report_missing',
            'report_invalid', 'fixture_retries_exhausted', 'variant_limit', 'time_limit',
            'repair_budget_exhausted', 'implementation_failure'}
_LIMIT = 48
_seen = OrderedDict()  # Worker.publish_activity serializes calls under its activity lock.


def _owner(raw):
    if isinstance(raw, str) and len(raw) in (32, 36):
        try:
            actor = uuid.UUID(raw)
            if actor.int and raw.lower() in (str(actor), actor.hex):
                return str(actor)
        except ValueError:
            pass
    return ''


def _time(value):
    if not isinstance(value, str) or len(value) > 48:
        return 0
    try:
        value = re.sub(r'\.\d+(?=Z|[+-]\d\d:\d\d$)', '', value)
        stamp = dt.datetime.fromisoformat(value.replace('Z', '+00:00'))
        return int(stamp.timestamp()) if stamp.tzinfo else 0
    except (ValueError, OverflowError, OSError):
        return 0


def _read(path, limit=2_000_000):
    """Return only bounded regular JSON objects. Ignore malformed artifacts."""
    try:
        if not stat.S_ISREG(path.lstat().st_mode):
            return {}, 0
        flags = os.O_RDONLY | getattr(os, 'O_BINARY', 0) | getattr(os, 'O_NOFOLLOW', 0)
        with os.fdopen(os.open(path, flags | getattr(os, 'O_NONBLOCK', 0)), 'rb') as f:
            info = os.fstat(f.fileno())
            if not stat.S_ISREG(info.st_mode) or info.st_size > limit:
                return {}, 0
            data = f.read(limit + 1)
        if len(data) <= limit:
            obj = json.loads(data.decode('utf-8-sig'))
            if isinstance(obj, dict):
                return obj, int(info.st_mtime)
    except (OSError, ValueError, RecursionError):
        pass
    return {}, 0


def _event(at, progress, phase):
    return dict(at=at, progress=progress, phase=phase)


def _backfill(home, workspace, ident, record, until):
    """Once per request. Match engineering_public_progress, with actual file dates.

    Files can be overwritten by repairs. Keep their modification time as evidence
    of the available milestone, never as the start of an unobserved earlier step.
    """
    job = home / 'jobs' / ident
    sources = workspace / 'deploy/dynamic' / ident
    first = _time(record.get('claimed_at'))
    marks = {}

    def mark(at, progress):
        if 0 < at <= until and at >= first:
            marks[progress] = min(at, marks.get(progress, at))

    def artifact(name):
        data, at = _read(job / name)
        if data.get('request_id', ident) != ident or not 0 < at <= until or at < first:
            return {}, 0
        return data, at

    mark(first, 5)
    mark(_time(record.get('started_at')), 10)
    if not sources.is_symlink() and not sources.parent.is_symlink():
        for path in sources.glob('*.java'):
            try:
                info = path.lstat()
                if stat.S_ISREG(info.st_mode) and info.st_size:
                    mark(int(info.st_mtime), 45)
            except OSError:
                continue
    if not job.is_symlink() and not job.parent.is_symlink():
        _, at = artifact('quick-spec.json')
        mark(at, 20)
        data, at = artifact('prd.json')
        if data:
            mark(at, 25)
        data, at = artifact('concept-result.json')
        if data and data.get('status') not in ('failed', 'error'):
            mark(at, 35)
        build, at = artifact('prd-build.json')
        digest = build.get('jar_sha256')
        if (build.get('status') not in ('failed', 'error') and isinstance(digest, str)
                and re.fullmatch('[a-f0-9]{64}', digest)):
            mark(at, 60)
        data, at = artifact('mechanic-variants.json')
        if isinstance(data.get('variants'), list) and data['variants']:
            mark(at, 65)
        pub, at = artifact('provisional-publication.json')
        manifest = pub.get('manifest')
        if isinstance(manifest, dict):
            if manifest.get('request_id', ident) != ident:
                pub = {}
            else:
                digest = manifest.get('sha256') or digest
        if pub.get('gameplay_verified') is True:
            mark(at, 80)
            if pub.get('stage') == 'accepted':
                mark(at, 95)
        for path in job.glob('gameplay-*.json'):
            data, at = artifact(path.name)
            if data.get('status') == 'passed':
                mark(at, 70)
        if isinstance(digest, str) and re.fullmatch('[a-f0-9]{64}', digest):
            for path in job.glob('adapter-report-*.json'):
                data, at = artifact(path.name)
                if data.get('jar_sha256') == digest and data.get('input_status') == 'passed':
                    mark(at, 85)
                    if data.get('visual_status') == data.get('status') == 'passed':
                        mark(at, 90)
    events = []
    for p, at in sorted(marks.items(), key=lambda pair: (pair[1], pair[0])):
        # A later edit to an old artifact is not evidence of a regression.
        if not events or p > events[-1]['progress']:
            events.append(_event(at, p, 'claimed' if p == 5 else 'running'))
    return events


def _write(path, snapshot):
    # Temp file inherits the setgid directory's group. Never expose a partial document.
    fd, filename = tempfile.mkstemp(dir=path.parent, suffix='.tmp')
    try:
        with os.fdopen(fd, 'w', encoding='utf-8') as f:
            json.dump(snapshot, f, separators=(',', ':'))
            f.flush()
            if os.name == 'posix':
                os.fchmod(f.fileno(), 0o640)
            os.fsync(f.fileno())
        os.replace(filename, path)
    finally:
        Path(filename).unlink(missing_ok=True)


def _update(path, home, workspace, ident, owner, phase, reason, progress, record):
    now = int(time.time())
    old, _ = _read(path, 16384)
    if not old and (path.exists() or path.is_symlink()):
        raise ValueError('Unreadable previous snapshot')
    if old and (old.get('request_id') != ident or old.get('owner') != owner):
        return 0  # Never splice different owners' histories.
    events = []
    if isinstance(old.get('events'), list):
        for e in old['events'][-_LIMIT:]:
            if (isinstance(e, dict) and type(e.get('at')) is int and 0 < e['at'] <= now
                    and type(e.get('progress')) is int and -1 <= e['progress'] <= 100
                    and isinstance(e.get('phase'), str) and e['phase'] in _PHASES):
                events.append(_event(e['at'], e['progress'], e['phase']))
    finished = _time(record.get('finished_at')) if phase in _END else 0
    if not 0 < finished <= now or finished < _time(record.get('started_at')):
        finished = 0
    if not old:
        events = _backfill(home, workspace, ident, record, finished or now)

    if phase in _DONE:
        progress = 100
    elif progress < 0 or ((phase in _END or phase == 'stopping') and progress == 0):
        # A retry returns to 0%. A stop should still point to the last observed stage.
        known = [e['progress'] for e in events if 0 <= e['progress'] < 100]
        progress = next((p for p in reversed(known) if p > 0), known[-1] if known else -1)
    observed = phase not in _END or (old and old.get('phase') != phase)
    at = finished or (now if observed else 0)
    if at and (not events or (events[-1]['phase'], events[-1]['progress']) != (phase, progress)):
        if not events or at >= events[-1]['at']:
            events.append(_event(at, progress, phase))
    snapshot = dict(request_id=ident, owner=owner, phase=phase, reason=reason,
                    progress=progress, events=events[-_LIMIT:])
    if old == snapshot:
        return 0
    _write(path, snapshot)
    return 1


def publish(engineering, home, workspace, records, details):
    """Publish changed snapshots only. No raw diagnostics, prompts, names or paths.

    For one-off backfill, pass state['requests'].items() and {} as the last arguments.
    A missing or unreadable job must not prevent other players from receiving updates.
    """
    directory = Path(engineering) / 'ui-history'
    try:
        directory.mkdir(mode=0o770, exist_ok=True)
        if not stat.S_ISDIR(directory.lstat().st_mode):
            return 0
    except OSError:
        return 0
    now = time.monotonic()
    writes = 0
    for ident, record in records:
        if not isinstance(ident, str) or not re.fullmatch('[0-9a-f]{24}', ident) or not isinstance(record, dict):
            continue
        phase = record.get('phase')
        if not isinstance(phase, str) or phase not in _PHASES or record.get('operator_admin'):
            continue
        owner = _owner(record.get('requester_uuid'))
        reason = record.get('stop_reason_code')
        if phase not in _END or not isinstance(reason, str) or reason not in _REASONS:
            reason = ''
        detail = details.get(ident)
        progress = detail.get('progress') if isinstance(detail, dict) else None
        if type(progress) is not int or not 0 <= progress <= 99:
            progress = {'pending': 0, 'claimed': 5, 'retry_pending': 0}.get(phase, -1)
        key = (directory, ident)
        signature = (owner, phase, reason, progress, record.get('finished_at'), record.get('started_at'))
        previous = _seen.get(key)
        if previous and previous[0] == signature and now - previous[1] < 300:
            continue
        try:
            if not owner and record.get('requester_uuid') in (None, '', 'unknown'):
                # Legacy records may predate the requester field. Never trust a record path.
                req, _ = _read(directory.parent / 'requests' / (ident + '.json'), 262144)
                if req.get('request_id') == ident and not req.get('operator_admin'):
                    owner = _owner(req.get('requester_uuid'))
            if owner:
                writes += _update(directory / (ident + '.json'), Path(home), Path(workspace),
                                  ident, owner, phase, reason, progress, record)
            _seen[key] = (signature, now)
            if len(_seen) > 8192:
                _seen.popitem(last=False)
        except (OSError, ValueError, TypeError, RecursionError):
            _seen.pop(key, None)  # Retry failed writes on the next heartbeat.
    return writes
