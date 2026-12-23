"""Authenticated loopback service. Only the server-side worker knows the provider key."""
import base64
from concurrent.futures import Future
import hashlib
import hmac
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import json
import os
from pathlib import Path
import tempfile
import threading
import time

# The unit starts Python in isolated mode, with an immutable deployment directory.
if __name__ == '__main__':
    import sys
    sys.path.insert(0, str(Path(__file__).resolve().parent))

import engineering_openai as api
import item_requests
import player_meter
import subscription_sprites

ROOT = Path(__file__).resolve().parents[1]
CACHE = Path('/var/cache/aicraft-items')
TOKEN = ROOT / 'build/subscription-image-token.txt'
CONFIG = ROOT / 'deploy/cloud_engineering_config.json'
ACTIVE = {}
GUARD = threading.Lock()
SLOTS = threading.BoundedSemaphore(4)
ADMIN_SLOT = threading.BoundedSemaphore(1)


def _image_key(config, size, prompt):
    """Hash only effective generation settings. No API credentials, player IDs or request IDs."""
    mode = 'icon' if size != '1536x1024' else item_requests.atlas_mode(config)
    model = config['model'] if mode == 'icon' else item_requests.atlas_model(config)
    options = {
        'version': subscription_sprites.VERSION,
        'mode': mode, 'model': model, 'size': size, 'prompt': prompt,
        'api_base': config.get('api_base', api.BASE).rstrip('/'),
    }
    if mode != 'images':
        options['api_protocol'] = config.get('api_protocol', 'responses')
        options['effort'] = config.get('icon_reasoning_effort', 'medium')
        if options['api_protocol'] == 'chat_completions':
            for key in ('chat_format', 'chat_token_limit', 'chat_thinking'):
                options[key] = config.get(key)
    return hashlib.sha256(json.dumps(options, sort_keys=True).encode()).hexdigest() + '.png'


def image(config, data):
    if data.get('model') != 'aicraft-sprite':
        raise ValueError('Unknown image model')
    prompt = data.get('prompt')
    size = data.get('size', '1024x1024')
    if not isinstance(prompt, str) or not prompt.strip() or size not in (
            '1024x1024', '1536x1024', '1024x1536', '16x16', 'auto'):
        raise ValueError('Invalid image request')
    # Only the rectangular material request from GPTImageGenerator may call
    # the Images API. A player naming an item "texture atlas" must not do so.
    icon = size != '1536x1024'
    name = _image_key(config, size, prompt)
    dest = CACHE / name
    with GUARD:
        if dest.is_file():
            return dest.read_bytes()
        owner = name not in ACTIVE
        job = ACTIVE.setdefault(name, Future())
    if not owner:
        return job.result(timeout=510)
    try:
        if icon:
            result = subscription_sprites.generate(config, prompt)
        else:
            result = item_requests.atlas(config, prompt, size)
        CACHE.mkdir(parents=True, exist_ok=True)
        with tempfile.NamedTemporaryFile(dir=CACHE, delete=False) as fp:
            fp.write(result)
        os.replace(fp.name, dest)
        job.set_result(result)
        return result
    except Exception as error:
        job.set_exception(error)
        raise
    finally:
        with GUARD:
            del ACTIVE[name]


class Handler(BaseHTTPRequestHandler):
    timeout = 15

    def log_message(self, *args):
        pass

    def reply(self, status, data):
        raw = json.dumps(data).encode()
        self.send_response(status)
        self.send_header('Content-Type','application/json')
        self.send_header('Content-Length', str(len(raw)))
        self.end_headers()
        self.wfile.write(raw)

    def do_POST(self):
        try:
            token = TOKEN.read_bytes().strip()
        except OSError:
            return self.reply(503, {'error':{'message':'Service unavailable'}})
        given = self.headers.get('Authorization','').encode()
        if len(token) < 32 or not hmac.compare_digest(given, b'Bearer '+token):
            return self.reply(401, {'error':{'message':'Unauthorized'}})
        admin = self.path == '/v1/admin/providers'
        if not admin and self.path not in ('/v1/responses','/v1/images/generations'):
            return self.reply(404, {})
        slots = ADMIN_SLOT if admin else SLOTS
        if not slots.acquire(timeout=3):
            return self.reply(503, {'error':{'message':'Service busy'}})
        try:
            length = int(self.headers.get('Content-Length', '0'))
            if not 0 < length <= (16 if admin else 128) * 1024:
                return self.reply(413, {})
            data = json.loads(self.rfile.read(length))
            if not isinstance(data, dict):
                return self.reply(400, {})
            config = json.loads(CONFIG.read_bytes())
            if admin:
                import provider_admin
                return self.reply(200, provider_admin.handle(data, config))
            # The mod sends the original installation model even after a profile switch.
            # Only the trusted service chooses the active model, never a request body.
            if self.path == '/v1/responses' and data.get('model') != config['model']:
                return self.reply(400, {'error':{'message':'Unexpected model'}})
            config = api.active_config(config)
            with player_meter.request_context(self.headers):
                if self.path == '/v1/responses':
                    result = item_requests.response(config, dict(data, model=config['model']))
                else:
                    png = image(config, data)
                    result = {'created':int(time.time()),'data':[{'b64_json':base64.b64encode(png).decode()}]}
        except Exception as error:
            if admin:
                return self.reply(502, {'error':{'message':'Provider settings unavailable'}})
            print('AICRAFT_ITEM_FAILED', type(error).__name__, flush=True)
            return self.reply(502, {'error':{'message':'Item generation failed'}})
        finally:
            slots.release()
        self.reply(200, result)


if __name__ == '__main__':
    ThreadingHTTPServer(('127.0.0.1', 18085), Handler).serve_forever()
