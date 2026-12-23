"""Write-only API secret management over the authenticated game gateway.

Only the gateway process keeps the transient RSA private key. Each encrypted
update is bound to the operator, a one-time challenge and the current revision.
"""
import base64
import json
import os
import secrets
from tempfile import NamedTemporaryFile
import threading
import time
import uuid

from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import padding, rsa
from cryptography.hazmat.primitives.ciphers.aead import AESGCM

import engineering_openai as api
import provider_profiles as profiles


_lock = threading.Lock()
_pending = {}
_private = None


def _view(actor, state, config, status):
    global _private
    if _private is None:
        _private = rsa.generate_private_key(public_exponent=65537,key_size=3072)
    public = _private.public_key().public_bytes(serialization.Encoding.DER,
                                               serialization.PublicFormat.SubjectPublicKeyInfo)
    challenge = secrets.token_hex(24)
    if len(_pending)>=64:
        _pending.pop(next(iter(_pending)))
    _pending[actor] = (time.monotonic()+600, challenge, state['revision'])
    rows = []
    for name in profiles.PRESETS:
        account = state['accounts'].get(name)
        fields = account['fields'] if account else profiles.defaults(name)
        if account:
            profiles.validate(name, fields)
        rows.append(dict(fields, id=name, saved=bool(account)))
    active = state['active']
    default = bool(config.get('api_key_file'))
    if active == 'default' and not default:
        active = 'off'
    return dict(status=status, public=base64.b64encode(public).decode(), challenge=challenge,
                active=active, profiles=rows, has_default=default)


def _decrypt(actor, ciphertext, revision):
    expires, challenge, expected = _pending.pop(actor)
    if time.monotonic()>expires or expected!=revision or not isinstance(ciphertext,str) or len(ciphertext)>4096:
        raise ValueError
    encrypted = base64.b64decode(ciphertext,validate=True)
    key = _private.decrypt(encrypted[:384],padding.OAEP(mgf=padding.MGF1(hashes.SHA256()),
                                                       algorithm=hashes.SHA256(),label=None))
    data = AESGCM(key).decrypt(encrypted[384:396], encrypted[396:], challenge.encode())
    return json.loads(data,object_pairs_hook=api._unique)


def _commit(state):
    target = profiles.ROOT/'profiles.json'
    state['revision'] = secrets.token_hex(16)
    temp = None
    try:
        with NamedTemporaryFile(dir=profiles.ROOT,delete=False) as out:
            temp = out.name
            out.write(json.dumps(state,allow_nan=False).encode())
            out.flush()
            os.fsync(out.fileno())
        os.replace(temp,target)
        temp = None
    finally:
        if temp:
            os.unlink(temp)


def _change(state, message, config):
    action = message['op']
    name = message['id']
    accounts = state['accounts']
    if action=='default' and name=='default' and config.get('api_key_file'):
        state['active'] = 'default'
    elif name not in profiles.PRESETS:
        raise ValueError
    elif action=='remove':
        del accounts[name]
        if state['active']==name:
            state['active']='off'
    elif action=='save':
        fields = message['fields']
        profiles.validate(name,fields)
        previous = accounts.get(name)
        key = message['key']
        if not key:
            if not previous or previous['fields']['api_base'] != fields['api_base']:
                return 'need_key'
            key = previous['key']
        if not api.TOKEN.fullmatch(key.encode('ascii')):
            return 'need_key'
        # An existing key must never be repurposed as a public display value.
        for value in [key] + [a['key'] for a in accounts.values()]:
            if any(value in field for field in fields.values()):
                raise ValueError
        accounts[name] = dict(fields=fields,key=key)
        state['active'] = name
    else:
        raise ValueError
    _commit(state)
    return 'saved' if action=='save' else action


def handle(data, config):
    """No plaintext, paths, exception text or credential fragments leave this handler."""
    try:
        actor = str(uuid.UUID(data['actor']))
        with _lock:
            state = profiles.read()
            if data['action']=='list':
                return _view(actor,state,config,'ready')
            if data['action']!='update':
                raise ValueError
            try:
                message = _decrypt(actor,data['ciphertext'],state['revision'])
                status = _change(state,message,config)
            except Exception:
                status = 'invalid'
            return _view(actor,state,config,status)
    except Exception:
        return {'error':'unavailable'}
