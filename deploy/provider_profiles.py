"""Only the service account can read a live profile. Never attach credentials to job configs."""
import json
import os
from pathlib import Path
import stat

import engineering_openai as api


ROOT = Path('/var/lib/aicraft-providers')
PRESETS = {
    'openai': (api.BASE, 'gpt-6.2-sol', 'responses', 'omit'),
    'deepseek': ('https://api.deepseek.com', 'deepseek-flash', 'chat_completions', 'thinking_disabled'),
    'qwen': ('https://dashscope-intl.aliyuncs.com/compatible-mode/v1', 'qwen-plus',
             'chat_completions', 'enable_thinking_false'),
    'glm': ('https://api.z.ai/api/paas/v4', 'glm-5.4', 'chat_completions', 'omit'),
    'custom1': ('', '', 'chat_completions', 'omit'),
    'custom2': ('', '', 'chat_completions', 'omit'),
}


def defaults(name):
    base, model, protocol, thinking = PRESETS[name]
    return dict(api_base=base, model=model, api_protocol=protocol,
                chat_format='json_object', chat_thinking=thinking, chat_token_limit='max_tokens')


def validate(name, fields):
    if name not in PRESETS or fields.keys() != defaults(name).keys():
        raise api.ProviderError('Invalid provider profile')
    api.validate_config(dict(fields,api_key_file=''))
    base = fields['api_base']
    if name == 'qwen':
        if not (api._endpoint(fields)[0].endswith('.aliyuncs.com') and base.endswith('/compatible-mode/v1')):
            raise api.ProviderError('Use the regional Alibaba Cloud endpoint')
    elif not name.startswith('custom') and base != PRESETS[name][0]:
        raise api.ProviderError('Unexpected endpoint')


def read():
    path = ROOT/'profiles.json'
    try:
        f = os.open(path, os.O_RDONLY | getattr(os,'O_NOFOLLOW',0) | getattr(os,'O_NONBLOCK',0))
    except FileNotFoundError:
        return {'revision':'initial', 'active':'default', 'accounts':{}}
    with os.fdopen(f,'rb') as stream:
        info = os.fstat(stream.fileno())
        if (not stat.S_ISREG(info.st_mode) or info.st_size>65536 or info.st_nlink!=1
                or (os.name=='posix' and info.st_mode & 0o077)):
            raise api.ProviderError('Invalid profile storage')
        return json.load(stream,object_pairs_hook=api._unique)


def active_config(config):
    if '_profile_revision' in config:
        return config
    state = read()
    name = state['active']
    if name == 'default':
        return config
    if name == 'off':
        raise api.ProviderError('Choose an active provider first')
    fields = state['accounts'][name]['fields']
    validate(name, fields)
    # A provider cannot change the safety policy, classpath, pool or filesystem paths.
    return dict(config, **fields, safety_model=fields['model'], api_key_file='',
                atlas_mode='auto', atlas_model='', _profile_revision=state['revision'])


def credential(config):
    state = read()
    name = state['active']
    if name not in PRESETS or state['revision'] != config['_profile_revision']:
        raise api.ProviderError('Profile changed during request')
    account = state['accounts'][name]
    fields = account['fields']
    validate(name, fields)
    if any(config.get(k)!=v for k,v in fields.items()) or not api.TOKEN.fullmatch(account['key'].encode()):
        raise api.ProviderError('Provider settings changed')
    return account['key']
