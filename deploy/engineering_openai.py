"""HTTPS only. The gateway supplies the provider, never the player or the AI."""
import http.client
import json
import math
import os
from pathlib import Path
import re
import ssl
import stat
from urllib.parse import urlsplit


class ProviderError(RuntimeError):
    """Only operator-safe messages, never raw response bodies or headers."""


BASE = 'https://api.openai.com/v1'
MODEL = re.compile(r'[A-Za-z0-9_][A-Za-z0-9_.:/@+-]{0,159}')
TOKEN = re.compile(rb'[A-Za-z0-9._~+/-]{16,512}={0,2}')


def _endpoint(config):
    base = config.get('api_base', BASE)
    try:
        if not isinstance(base, str) or len(base)>512 or not re.fullmatch(
                r'https://[A-Za-z0-9.-]+(?::[0-9]{1,5})?(?:/[A-Za-z0-9._~-]+)*/?', base):
            raise ValueError
        url = urlsplit(base)
        host = url.hostname
        path = url.path.rstrip('/')
        if (url.port == 0 or len(host)>253 or '.' not in host or not host.split('.')[-1].isalpha()
                or host.endswith(('.local','.localhost','.internal'))
                or any(not re.fullmatch(r'[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?', label)
                       for label in host.split('.'))
                or any(p in ('.','..') for p in path.split('/'))
                or path.endswith(('/chat/completions','/images/generations','/responses'))):
            raise ValueError
        return host, url.port or 443, path
    except (ValueError, TypeError):
        raise ProviderError('Expected an HTTPS provider base URL without credentials or method') from None


def is_official(config):
    return _endpoint(config) == ('api.openai.com', 443, '/v1')


def validate_config(config):
    official = is_official(config)
    key = config.get('api_key_file')
    if not isinstance(key, str) or (key and Path(key).name == 'openai.key' and not official):
        raise ProviderError('Check provider credential path')
    for field in ('model', 'safety_model', 'atlas_model'):
        if field in config and not (field != 'model' and config[field] == ''):
            if not isinstance(config[field],str) or not MODEL.fullmatch(config[field]):
                raise ProviderError('Invalid model identifier')
    for field, values in (
            ('api_protocol', ('responses','chat_completions')),
            ('chat_format', ('json_object','json_schema','prompt')),
            ('chat_thinking', ('omit','reasoning_effort','thinking_disabled','enable_thinking_false')),
            ('chat_token_limit', ('max_tokens','max_completion_tokens')),
            ('atlas_mode', ('auto','local','images'))):
        if config.get(field, values[0]) not in values:
            raise ProviderError('Invalid provider option: ' + field)


def active_config(config):
    import provider_profiles
    return provider_profiles.active_config(config)


def _credential(config):
    if '_profile_revision' in config:
        import provider_profiles
        return provider_profiles.credential(config)
    if not config.get('api_key_file'):
        raise ProviderError('Configure an API key first')
    path = Path(config['api_key_file'])
    flags = os.O_RDONLY | getattr(os, 'O_NOFOLLOW', 0) | getattr(os, 'O_NONBLOCK', 0)
    with os.fdopen(os.open(path, flags), 'rb') as stream:
        info = os.fstat(stream.fileno())
        if not stat.S_ISREG(info.st_mode) or info.st_size > 1024:
            raise ProviderError('Invalid API credential file')
        if os.name == 'posix' and stat.S_IMODE(info.st_mode) not in (0o400,0o440,0o600,0o640):
            raise ProviderError('Restrict API key file permissions to 0640 or 0600')
        value = stream.read(1025).strip()
    if not TOKEN.fullmatch(value):
        raise ProviderError('Missing or malformed API key')
    return value.decode('ascii')


def _unique(pairs):
    result = dict(pairs)
    if len(result) != len(pairs):
        raise ValueError('Duplicate API field')
    return result


def _matches(value, schema):
    """The closed subset used by MODULE and both independent safety reviews."""
    if 'anyOf' in schema:
        return any(_matches(value, option) for option in schema['anyOf'])
    if 'enum' in schema and value not in schema['enum']:
        return False
    kind = schema['type']
    if kind == 'object':
        props = schema['properties']
        return (type(value) is dict and set(schema['required']) <= value.keys() <= props.keys()
                and all(_matches(v, props[k]) for k,v in value.items()))
    if kind == 'array':
        return type(value) is list and all(_matches(v,schema['items']) for v in value)
    if kind == 'number':
        return type(value) is int or (type(value) is float and math.isfinite(value))
    return type(value) is {'string':str,'boolean':bool,'integer':int,'null':type(None)}.get(kind)


def _chat(config, payload):
    fmt = payload['text']['format']
    mode = config.get('chat_format','json_object')
    instructions = payload['instructions'] + '\nReturn only a JSON object, without Markdown or commentary.'
    data = {'model':payload['model'], 'stream':False,
            config.get('chat_token_limit','max_tokens'):payload['max_output_tokens']}
    if mode == 'json_schema' and fmt['type'] == 'json_schema':
        data['response_format'] = {'type':'json_schema','json_schema':{
            k:fmt[k] for k in ('name','schema','strict')}}
    else:
        if 'schema' in fmt:
            instructions += '\nFollow this JSON schema exactly:\n' + json.dumps(fmt['schema'],separators=(',',':'))
        if mode != 'prompt':
            data['response_format'] = {'type':'json_object'}
    data['messages'] = [{'role':'system','content':instructions},{'role':'user','content':payload['input']}]
    how = config.get('chat_thinking')
    if how == 'reasoning_effort':
        data['reasoning_effort'] = payload['reasoning']['effort']
    elif how == 'thinking_disabled':
        data['thinking'] = {'type':'disabled'}
    elif how == 'enable_thinking_false':
        data['enable_thinking'] = False
    return data


def _chat_result(result, payload):
    # Preserve accounting even when an answer is truncated, refused or malformed.
    envelope = {'status':'incomplete','output':[]}
    usage = result.get('usage')
    if isinstance(usage,dict) and {'prompt_tokens','completion_tokens'} <= usage.keys():
        envelope['usage'] = dict(input_tokens=usage['prompt_tokens'],output_tokens=usage['completion_tokens'],
            input_tokens_details=usage.get('prompt_tokens_details') or {'cached_tokens':usage.get('prompt_cache_hit_tokens',0)},
            output_tokens_details=usage.get('completion_tokens_details') or {})
    choices = result.get('choices')
    if result.get('error') or not isinstance(choices,list) or len(choices)!=1:
        return envelope
    choice = choices[0]
    if not isinstance(choice,dict) or choice.get('finish_reason')!='stop':
        return envelope
    message = choice.get('message')
    if (not isinstance(message,dict) or message.get('role')!='assistant'
            or any(message.get(k) for k in ('refusal','tool_calls','function_call','audio','attachments'))
            or not isinstance(message.get('content'),str)):
        return envelope
    try:
        value = json.loads(message['content'],object_pairs_hook=_unique)
        schema = payload['text']['format'].get('schema')
        if not isinstance(value,dict) or (schema and not _matches(value,schema)):
            return envelope
        text = json.dumps(value,ensure_ascii=False,allow_nan=False)
        text.encode('utf-8')
    except (ValueError,RecursionError):
        return envelope
    return dict(envelope,status='completed',output=[dict(type='message',role='assistant',
        status='completed',content=[dict(type='output_text',text=text)])])


def request(config, payload, timeout=180, *, images=False):
    """Use one origin, one request, no redirect, fallback, proxy, tools or shared state."""
    limit = 16 * 1024 * 1024
    try:
        validate_config(config)
        host,port,path = _endpoint(config)
        chat = not images and config.get('api_protocol') == 'chat_completions'
        if images:
            outgoing = payload
            path += '/images/generations'
        elif chat:
            outgoing = _chat(config,payload)
            path += '/chat/completions'
        else:
            outgoing = {**payload,'stream':False,'store':False}
            path += '/responses'
        body = json.dumps(outgoing,ensure_ascii=False,allow_nan=False).encode()
        if len(body) > limit:
            raise ProviderError('Request exceeds size limit')
        key = _credential(config)
        connection = http.client.HTTPSConnection(host, port=port,timeout=max(1,min(600,timeout)),
                                                 context=ssl.create_default_context())
        try:
            connection.request('POST', path, body,
                               {'Authorization': 'Bearer ' + key, 'Content-Type': 'application/json'})
            response = connection.getresponse()
            if response.status != 200:
                raise ProviderError('Provider returned HTTP ' + str(int(response.status)))
            raw = response.read(limit + 1)
            if len(raw) > limit or key.encode() in raw:
                raise ProviderError('Unsafe or oversized API response')
            result = json.loads(raw, object_pairs_hook=_unique)
            if not isinstance(result, dict):
                raise ProviderError('Expected API response object')
            return _chat_result(result,payload) if chat else result
        finally:
            connection.close()
    except (OSError, KeyError, ValueError, TypeError, RecursionError, http.client.HTTPException):
        raise ProviderError('Provider configuration, connection or response error') from None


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
