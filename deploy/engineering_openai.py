"""Fixed-origin, non-streaming OpenAI Responses transport for server services.

No redirects, proxy environment, shell or SDK login. The API key is read on each
request so the operator can rotate it without copying it to the game or clients.
"""
import http.client
import json
import os
from pathlib import Path
import re
import ssl
import stat


class ProviderError(RuntimeError):
    """Only operator-safe messages, never raw response bodies or headers."""


def _credential(config):
    path = Path(config['api_key_file'])
    flags = os.O_RDONLY | getattr(os, 'O_NOFOLLOW', 0) | getattr(os, 'O_NONBLOCK', 0)
    with os.fdopen(os.open(path, flags), 'rb') as stream:
        info = os.fstat(stream.fileno())
        if not stat.S_ISREG(info.st_mode) or info.st_size > 1024:
            raise ProviderError('Invalid API credential file')
        if os.name == 'posix' and stat.S_IMODE(info.st_mode) not in (0o400,0o440,0o600,0o640):
            raise ProviderError('Restrict OpenAI key file permissions to 0640 or 0600')
        value = stream.read(1025).strip()
    if not re.fullmatch(rb'[A-Za-z0-9._-]{16,512}', value):
        raise ProviderError('Missing or malformed API key')
    return value.decode('ascii')


def _unique(pairs):
    result = dict(pairs)
    if len(result) != len(pairs):
        raise ValueError('Duplicate API field')
    return result


def request(config, payload, timeout=180, *, images=False):
    """Return one Responses or image envelope. Inspect status and content before use."""
    limit = 16 * 1024 * 1024
    try:
        body = json.dumps(payload if images else {**payload, 'stream': False, 'store': False},
                          ensure_ascii=False, allow_nan=False).encode()
        if len(body) > limit:
            raise ProviderError('Request exceeds size limit')
        key = _credential(config)
        connection = http.client.HTTPSConnection('api.openai.com', timeout=max(1, min(600, timeout)),
                                                 context=ssl.create_default_context())
        try:
            connection.request('POST', '/v1/images/generations' if images else '/v1/responses', body,
                               {'Authorization': 'Bearer ' + key, 'Content-Type': 'application/json'})
            response = connection.getresponse()
            if response.status != 200:
                raise ProviderError('OpenAI API returned HTTP ' + str(int(response.status)))
            raw = response.read(limit + 1)
            if len(raw) > limit or key.encode() in raw:
                raise ProviderError('Unsafe or oversized API response')
            result = json.loads(raw, object_pairs_hook=_unique)
            if not isinstance(result, dict):
                raise ProviderError('Expected API response object')
            return result
        finally:
            connection.close()
    except (OSError, KeyError, ValueError, TypeError, RecursionError, http.client.HTTPException):
        raise ProviderError('OpenAI configuration, connection or response error') from None


def output_text(result):
    """Only a completed, unique assistant text can become a safety decision or code."""
    if not isinstance(result,dict) or not isinstance(result.get('output'),list):
        raise ProviderError('Invalid response envelope')
    if result.get('status') != 'completed' or result.get('error') or result.get('incomplete_details'):
        raise ProviderError('Incomplete API response')
    messages = []
    for item in result.get('output') or []:
        if not isinstance(item, dict):
            raise ProviderError('Invalid response item')
        if item.get('type') == 'reasoning':
            continue
        if (item.get('type') != 'message' or item.get('role') != 'assistant'
                or item.get('status') != 'completed'):
            raise ProviderError('Unexpected API response item')
        content = item.get('content')
        if (not isinstance(content, list) or len(content) != 1 or not isinstance(content[0], dict)
                or content[0].get('type') != 'output_text' or not isinstance(content[0].get('text'), str)):
            raise ProviderError('Refused or malformed API response')
        messages.append(content[0]['text'])
    if len(messages) != 1 or not messages[0].strip():
        raise ProviderError('Expected a unique API response')
    return messages[0]


def structured(config, *, stage, request_id, model, effort, instructions, data, schema,
               max_output_tokens, timeout=180):
    """No tools or shared conversation. Report usage, including incomplete responses."""
    import player_meter
    payload = {
        'model': model, 'instructions': instructions, 'input': data,
        'reasoning': {'effort': effort}, 'max_output_tokens': max_output_tokens,
        'text': {'format': {'type': 'json_schema', 'name': stage, 'strict': True, 'schema': schema}},
    }
    result = {}
    success = False
    try:
        result = request(config, payload, timeout)
        text = output_text(result)
        success = True
        return text
    finally:
        usage = result.get('usage') or {}
        events = b''
        if isinstance(usage, dict) and 'input_tokens' in usage and 'output_tokens' in usage:
            inputs = usage.get('input_tokens_details') or {}
            outputs = usage.get('output_tokens_details') or {}
            counts = dict(input_tokens=usage['input_tokens'], output_tokens=usage['output_tokens'],
                          cached_input_tokens=inputs.get('cached_tokens', 0) if isinstance(inputs,dict) else 0,
                          reasoning_output_tokens=outputs.get('reasoning_tokens', 0) if isinstance(outputs,dict) else 0)
            if all(type(number) is int and number >= 0 for number in counts.values()):
                events = json.dumps({'type': 'turn.completed', 'usage': counts}).encode()
        player_meter.capture(events, success=success, stage=stage, request_id=request_id, model=model, effort=effort)
