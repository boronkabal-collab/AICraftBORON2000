"""Local numeric API usage events. Never persist prompts, CLI output or credentials here."""
from contextlib import contextmanager
from contextvars import ContextVar
from datetime import datetime, timezone
import json
import logging
import os
from pathlib import Path
import re
import uuid


_context = ContextVar('aicraft_generation', default={})
FIELDS = ('input_tokens', 'cached_input_tokens', 'cache_write_input_tokens',
          'output_tokens', 'reasoning_output_tokens')


def _spool():
    # Review tools launched inside a job may inherit a restricted environment.
    installed = Path(__file__).resolve().parent in (Path('/opt/aicraft-engineer/deploy'),
                                                   Path('/opt/aicraft-pool/lib'))
    return os.environ.get('AICRAFT_METER_SPOOL', '/var/lib/aicraft-meter' if installed else '')


def _uuid(value):
    try:
        return str(uuid.UUID(str(value)))
    except ValueError:
        return None


@contextmanager
def request_context(headers):
    """Only invoked after the local gateway authenticates the server."""
    station = headers.get('X-AICraft-Station')
    actor = _uuid(headers.get('X-AICraft-Player'))
    request = headers.get('X-AICraft-Request', '')
    if re.fullmatch('[0-9a-f]{24}', request):
        context = dict(request_id=request, station='engineering')
    else:
        context = dict(player=actor, operation=_uuid(headers.get('X-AICraft-Operation')),
                       station=station if station in ('alchemy','deconstructor','items') else 'items')
    token = _context.set(context)
    try:
        yield
    finally:
        _context.reset(token)


def _append(event):
    folder = _spool()
    if not folder:
        return
    day = datetime.now(timezone.utc).date().isoformat()
    path = Path(folder) / (day + '.jsonl')
    data = (json.dumps(event, separators=(',', ':')) + '\n').encode()
    fd = os.open(path, os.O_APPEND | os.O_CREAT | os.O_WRONLY |
                 getattr(os, 'O_NOFOLLOW', 0) | getattr(os, 'O_NONBLOCK', 0), 0o640)
    try:
        if os.write(fd, data) != len(data):
            raise IOError('short write')
    finally:
        os.close(fd)


def _label(name, *, model=False):
    pattern = r'[A-Za-z0-9_][A-Za-z0-9_.:/@+-]{0,159}' if model else r'[A-Za-z0-9_.-]{1,72}'
    return name if isinstance(name, str) and re.fullmatch(pattern, name) else 'unknown'


def capture(stdout_bytes, *, stage, model=None, effort=None, request_id=None,
            success=True, attempt=None, timestamp=None, historical=False):
    """One event per API operation, counted from completed turns only."""
    totals = dict.fromkeys(FIELDS, 0)
    turns = 0
    try:
        thread = None
        lines = (stdout_bytes or b'').splitlines() if isinstance(stdout_bytes, (str, bytes, type(None))) else stdout_bytes
        for line in lines:
            try:
                row = json.loads(line)
            except (ValueError, UnicodeError, TypeError):
                continue
            if not isinstance(row, dict):
                continue
            if row.get('type') == 'thread.started':
                thread = _uuid(row.get('thread_id')) or thread
            elif row.get('type') == 'turn.failed':
                success = False
            elif row.get('type') == 'turn.completed':
                usage = row.get('usage')
                if not isinstance(usage, dict) or not all(k in usage for k in ('input_tokens','output_tokens')):
                    continue
                if any(type(usage.get(k, 0)) is not int or usage.get(k, 0) < 0 for k in FIELDS):
                    continue
                for k in FIELDS:
                    totals[k] += usage.get(k, 0)
                turns += 1
        if historical and not turns:
            return {}
        meta = dict(_context.get())
        if request_id and re.fullmatch('[0-9a-f]{24}', str(request_id)):
            meta = dict(request_id=request_id, station='engineering')
        # A retry starts a fresh thread even if the operation/request ID is reused.
        key = thread or (f'{request_id}-{attempt}' if request_id and attempt else str(uuid.uuid4()))
        _append(dict(meta, event_id=key, stage=_label(stage), model=_label(model, model=True), effort=_label(effort),
                     attempt=attempt, turns=turns, stamp=timestamp or int(datetime.now(timezone.utc).timestamp()),
                     status=('completed' if success else 'partial') if turns else 'unmeasured',
                     historical=historical, **totals))
    except Exception as exc:
        logging.warning('AICRAFT_METER_UNAVAILABLE %s', type(exc).__name__)
    return totals if turns else {}


@contextmanager
def agent_log(path, request_id, attempt, model, effort):
    completed = False
    try:
        with path.open('wb') as stream:
            yield stream
        completed = True
    finally:
        if _spool():
            try:
                with path.open('rb') as events:
                    capture(events, stage='mechanic', request_id=request_id, attempt=attempt,
                            model=model, effort=effort, success=completed)
            except Exception as exc:
                logging.warning('AICRAFT_METER_UNAVAILABLE %s', type(exc).__name__)
