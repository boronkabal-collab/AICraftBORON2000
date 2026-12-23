import base64
import http.client
import io
import json
import os
from pathlib import Path
import tempfile
import threading
import unittest
from unittest.mock import patch
import uuid

from PIL import Image
import item_gateway as gateway
import item_requests
from test_subscription_sprites import RING, PALETTE


def response(data):
    return {'status':'completed', 'usage':{'input_tokens':22,'output_tokens':10,
            'input_tokens_details':{'cached_tokens':8}, 'output_tokens_details':{'reasoning_tokens':2}},
            'output':[{'type':'reasoning'}, {'type':'message','role':'assistant','status':'completed',
                       'content':[{'type':'output_text','text':json.dumps(data)}]}]}


class GatewayTests(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        self.secret = os.urandom(24).hex()
        self.player = str(uuid.uuid4())
        self.working = {'model':'test', 'api_key_file':'unused'}
        self.patch(patch.dict(os.environ, {'AICRAFT_METER_SPOOL':str(self.root)}))
        self.patch(patch.multiple(gateway, CACHE=self.root/'cache',TOKEN=self.root/'token',CONFIG=self.root/'settings'))
        gateway.TOKEN.write_text(self.secret)
        gateway.CONFIG.write_text(json.dumps(self.working))
        self.remote = self.patch(patch.object(item_requests.api, 'request'))
        self.server = gateway.ThreadingHTTPServer(('127.0.0.1',0), gateway.Handler)
        self.addCleanup(self.server.server_close)
        self.thread = threading.Thread(target=lambda: self.server.serve_forever(poll_interval=0.01), daemon=True)
        self.thread.start()
        self.addCleanup(self.server.shutdown)

    def patch(self, p):
        value = p.start()
        self.addCleanup(p.stop)
        return value

    def send(self, data, path='/v1/responses', valid=True):
        conn = http.client.HTTPConnection(*self.server.server_address, timeout=5)
        try:
            headers = {'Authorization':'Bearer '+ (self.secret if valid else 'invalid'),
                       'X-AICraft-Station':'alchemy','X-AICraft-Player':self.player,
                       'X-AICraft-Operation':str(uuid.uuid4())}
            conn.request('POST', path, body=json.dumps(data).encode(), headers=headers)
            result=conn.getresponse()
            return result.status,json.loads(result.read())
        finally:
            conn.close()

    def test_text_to_sprite_and_meter(self):
        prompt='A fictional test item named texture atlas'
        self.remote.side_effect = [response({'item':'Ring'}),response({'palette':PALETTE,'rows':RING})]
        status, reply=self.send({'model':'test','stream':True,'input':prompt,'text':{'format':{'type':'json_object'}}})
        self.assertEqual(status,200)
        self.assertEqual(json.loads(reply['output'][0]['content'][0]['text']),{'item':'Ring'})
        image={'model':'aicraft-sprite','prompt':prompt,'size':'1024x1024'}
        status, reply=self.send(image,'/v1/images/generations')
        self.assertEqual(status,200)
        with Image.open(io.BytesIO(base64.b64decode(reply['data'][0]['b64_json']))) as f:
            self.assertEqual(f.size,(16,16))
        self.assertEqual(self.send(image,'/v1/images/generations')[0],200)
        self.assertEqual(self.remote.call_count,2)
        self.assertNotIn('images', self.remote.call_args.kwargs)
        logs=''.join(p.read_text() for p in self.root.glob('*.jsonl'))
        for value in (self.secret,prompt):
            self.assertNotIn(value,logs)
        events=[json.loads(line) for line in logs.splitlines()]
        self.assertEqual([e['stage'] for e in events],['name','icon'])
        for e in events:
            self.assertEqual(e['player'],self.player)
            self.assertEqual(e['cached_input_tokens'],8)
            self.assertEqual(e['reasoning_output_tokens'],2)
            self.assertNotIn(self.player,repr(self.remote.call_args_list))

    def test_token_and_route_guards(self):
        self.assertEqual(self.send({},valid=False)[0],401)
        self.assertEqual(self.send({},'/v1/other')[0],404)
        self.assertEqual(self.send({'model':'test','input':'text','tools':[{'type':'web_search'}]})[0],502)
        self.assertEqual(self.send({'model':'other','prompt':'img'},'/v1/images/generations')[0],502)
        self.remote.assert_not_called()

    def test_atlas_uses_server_config_and_cannot_follow_a_url(self):
        stream=io.BytesIO()
        Image.new('RGBA',(60,40),'orange').save(stream,'PNG')
        self.remote.return_value={'data':[{'b64_json':base64.b64encode(stream.getvalue()).decode()}]}
        data={'model':'aicraft-sprite','prompt':'texture atlas','size':'1536x1024'}
        code, reply=self.send(data,'/v1/images/generations')
        self.assertEqual(code,200)
        self.assertTrue(self.remote.call_args.kwargs['images'])
        with Image.open(io.BytesIO(base64.b64decode(reply['data'][0]['b64_json']))) as image:
            self.assertEqual(image.size,(60,40))
        self.remote.return_value={'data':[{'url':'https://example.invalid/'}]}
        self.assertEqual(self.send(dict(data,prompt='surface atlas'),'/v1/images/generations')[0],502)

    def test_upstream_error_stays_private(self):
        self.remote.side_effect=RuntimeError(self.secret)
        code, data=self.send({'model':'test','input':'sample','text':{'format':{'type':'json_object'}}})
        self.assertEqual(code,502)
        self.assertNotIn(self.secret,repr(data))
