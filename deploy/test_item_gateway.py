import base64
from concurrent.futures import ThreadPoolExecutor
import http.client
import io
import json
import os
from pathlib import Path
import sys
import tempfile
import threading
import unittest
from unittest.mock import Mock, patch
import uuid

from PIL import Image
import item_gateway as gateway
import item_requests
import provider_profiles
from test_subscription_sprites import ATLAS, RING, PALETTE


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
        self.patch(patch.object(provider_profiles, 'ROOT', self.root/'profiles'))
        self.patch(patch.multiple(gateway, CACHE=self.root/'cache',TOKEN=self.root/'token',CONFIG=self.root/'settings'))
        gateway.TOKEN.write_text(self.secret)
        gateway.CONFIG.write_text(json.dumps(self.working))
        self.provider_request = item_requests.api.request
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

    def configure(self, **changes):
        self.working.update(changes)
        gateway.CONFIG.write_text(json.dumps(self.working))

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

    def test_admin_checks_token_size_and_never_uses_selected_config(self):
        admin = Mock()
        admin.handle.return_value = {'ok':True}
        path = '/v1/admin/providers'
        with patch.dict(sys.modules, {'provider_admin':admin}), patch.object(gateway.api, 'active_config') as active:
            self.assertEqual(self.send({}, path, valid=False)[0],401)
            self.assertEqual(self.send({'value':'x'*(16*1024)}, path)[0],413)
            self.assertEqual(self.send([],path)[0],400)
            admin.handle.assert_not_called()
            self.assertEqual(self.send({'action':'list'},path),(200,{'ok':True}))
            admin.handle.assert_called_once_with({'action':'list'},self.working)
            active.assert_not_called()
        self.remote.assert_not_called()

    def test_admin_failure_never_exposes_body_or_exception(self):
        admin = Mock()
        admin.handle.side_effect = ValueError(self.secret)
        with patch.dict(sys.modules, {'provider_admin':admin}), patch('builtins.print') as output:
            code, reply = self.send({'api_key':self.secret},'/v1/admin/providers')
            self.assertEqual(code,502)
            self.assertNotIn(self.secret,repr(reply))
            output.assert_not_called()
        self.remote.assert_not_called()

    def test_selected_profile_controls_credentials_and_disabled_state_blocks_cached_art(self):
        self.configure(api_key_file='')
        credential = os.urandom(24).hex()
        provider_profiles.ROOT.mkdir()
        profile_path = provider_profiles.ROOT/'profiles.json'
        fields = dict(provider_profiles.defaults('custom1'), api_base='https://api.example.com/v1',
                      model='vendor/model:v2')
        profiles = dict(revision=os.urandom(16).hex(), active='custom1',
                        accounts=dict(custom1=dict(fields=fields, key=credential)))
        profile_path.write_text(json.dumps(profiles))
        profile_path.chmod(0o600)
        data = dict(model='aicraft-sprite',prompt='Ring',size='1024x1024')
        path = '/v1/images/generations'
        with patch.object(http.client, 'HTTPSConnection') as conn, \
                patch.object(item_requests.api, 'request', self.provider_request):
            remote = conn.return_value.getresponse.return_value
            remote.status = 200
            message = dict(role='assistant', content=json.dumps(dict(palette=PALETTE, rows=RING)))
            remote.read.return_value = json.dumps(dict(
                choices=[dict(index=0, finish_reason='stop', message=message)])).encode()
            status, body = self.send(data,path)
            self.assertEqual(status,200)
            self.assertNotIn(credential, repr(body))
            self.assertEqual(conn.call_args.args[0],'api.example.com')
            method, route, payload, headers = conn.return_value.request.call_args.args
            self.assertEqual((method,route),('POST','/v1/chat/completions'))
            self.assertEqual(json.loads(payload)['model'],fields['model'])
            self.assertEqual(headers['Authorization'],'Bearer '+credential)
            self.assertNotIn(credential.encode(),payload)
            profile_path.write_text(json.dumps(dict(profiles,active='off')))
            self.assertEqual(self.send(data,path)[0],502)
            conn.assert_called_once()

    def test_profile_switch_overrides_only_the_configured_game_model(self):
        active = dict(self.working, model='vendor/model:v2', api_base='https://provider.example.invalid/v1',
                      api_protocol='chat_completions')
        text = {'model':self.working['model'],'input':'items','text':{'format':{'type':'json_object'}}}
        image = {'model':'aicraft-sprite','prompt':'Ring','size':'1024x1024'}
        self.remote.side_effect = [response({'item':'Signet'}), response({'palette':PALETTE,'rows':RING}),
                                   response(ATLAS), response({'palette':PALETTE,'rows':RING})]
        with patch.object(gateway.api, 'active_config', return_value=active) as profile:
            self.assertEqual(self.send(dict(text,model=active['model']))[0],400)
            profile.assert_not_called()
            self.assertEqual(self.send(text)[0],200)
            self.assertEqual(self.send(image,'/v1/images/generations')[0],200)
            self.assertEqual(self.send(dict(image,size='1536x1024'),'/v1/images/generations')[0],200)
            self.assertEqual(profile.call_count,3)
            self.assertEqual(self.remote.call_count,3)
            for call in self.remote.call_args_list:
                self.assertEqual(call.args[0],active)
                self.assertEqual(call.args[1]['model'],active['model'])
                self.assertFalse(call.kwargs.get('images'))
            profile.return_value = self.working
            self.assertEqual(self.send(image,'/v1/images/generations')[0],200)
            self.assertEqual(self.remote.call_count,4)
            self.assertEqual(self.remote.call_args.args[1]['model'],self.working['model'])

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

    def test_java_gateway_request_custom_model_and_material_sheet(self):
        self.configure(api_base='https://provider.example.invalid/v1', api_protocol='responses',
                       model='vendor/model:v2', icon_reasoning_effort='low')
        names = {'items':['Ring','Band','Signet'], 'translated':['Кольцо','Ободок','Перстень']}
        text = response(names)
        part = text['output'][1]['content'][0]
        part['text'] = '```json\n' + part['text'] + '\n```'
        self.remote.side_effect = [text, response({'palette':PALETTE, 'rows':RING}), response(ATLAS)]
        code, reply = self.send({'input':'Return one JSON object with items and translated',
            'model':self.working['model'], 'store':False, 'stream':True, 'max_output_tokens':600,
            'reasoning':{'effort':'none'}, 'text':{'format':{'type':'json_object'}}})
        self.assertEqual(code, 200)
        self.assertEqual(json.loads(item_requests.api.output_text(reply)), names)
        image = {'model':'aicraft-sprite', 'prompt':'Inventory icon for a signet ring', 'n':1,
                 'background':'transparent','moderation':'low','quality':'low','output_format':'png'}
        for size, target in [('1024x1024',(16,16)), ('1536x1024',(1536,1024))]:
            data = dict(image, size=size)
            code, reply = self.send(data, '/v1/images/generations')
            self.assertEqual(code, 200)
            with Image.open(io.BytesIO(base64.b64decode(reply['data'][0]['b64_json']))) as f:
                self.assertEqual(f.size, target)
            self.assertEqual(self.send(data, '/v1/images/generations')[0], 200)
        self.assertEqual(self.remote.call_count, 3)
        for call in self.remote.call_args_list:
            config, payload = call.args
            self.assertEqual(config['api_base'], self.working['api_base'])
            self.assertEqual(payload['model'], 'vendor/model:v2')
            self.assertFalse(call.kwargs.get('images'))
            for value in (self.secret, self.player, 'api.openai.com'):
                self.assertNotIn(value, repr(call))
        logs = ''.join(p.read_text() for p in self.root.glob('*.jsonl'))
        events = [json.loads(line) for line in logs.splitlines()]
        self.assertEqual([e['stage'] for e in events], ['name','icon','image'])
        self.assertTrue(all(e['player'] == self.player for e in events))
        self.assertTrue(all(e['model'] == 'vendor/model:v2' for e in events))
        self.assertEqual([e['effort'] for e in events], ['medium','low','low'])

    def test_chat_transport_for_all_item_stages_uses_only_configured_provider(self):
        key = self.root/'provider.key'
        credential = os.urandom(24).hex()
        key.write_text(credential)
        key.chmod(0o600)
        self.configure(api_base='https://api.example.com/v1/tenant', api_protocol='chat_completions',
                       model='vendor/model:v2', api_key_file=str(key), chat_format='json_object')
        names = dict(items=['Ring','Band','Signet'], translated=['Кольцо','Ободок','Перстень'])
        def chat(output):
            return json.dumps(dict(
                choices=[dict(index=0, finish_reason='stop',
                              message=dict(role='assistant', content=json.dumps(output)))],
                usage=dict(prompt_tokens=21, completion_tokens=10, total_tokens=31,
                           prompt_tokens_details=dict(cached_tokens=4),
                           completion_tokens_details=dict(reasoning_tokens=2)))).encode()
        with patch.object(http.client, 'HTTPSConnection') as conn, \
                patch.object(item_requests.api, 'request', self.provider_request):
            remote = conn.return_value.getresponse.return_value
            remote.status = 200
            remote.read.side_effect = [chat(names), chat(dict(palette=PALETTE, rows=RING)), chat(ATLAS)]
            code, reply = self.send(dict(model=self.working['model'], input='Return three names as JSON',
                                         stream=True, text={'format':{'type':'json_object'}}))
            self.assertEqual(code,200)
            self.assertEqual(json.loads(item_requests.api.output_text(reply)),names)
            for size in ('1024x1024','1536x1024'):
                data = dict(model='aicraft-sprite',prompt='A ring',size=size)
                self.assertEqual(self.send(data,'/v1/images/generations')[0],200)
            self.assertEqual(conn.call_count,3)
            for call in conn.call_args_list:
                self.assertEqual(call.args[0],'api.example.com')
            for call in conn.return_value.request.call_args_list:
                method, path, body, headers = call.args
                self.assertEqual((method,path),('POST','/v1/tenant/chat/completions'))
                self.assertEqual(headers['Authorization'],'Bearer '+credential)
                self.assertNotIn(self.player,repr(call))
                self.assertNotIn(self.secret,repr(call))
                self.assertNotIn(credential,repr(body))
                self.assertEqual(json.loads(body)['model'],self.working['model'])
        logs = ''.join(p.read_text() for p in self.root.glob('*.jsonl'))
        self.assertNotIn(credential,logs)
        events = [json.loads(line) for line in logs.splitlines()]
        self.assertEqual([e['stage'] for e in events],['name','icon','image'])
        for event in events:
            self.assertEqual((event['input_tokens'], event['output_tokens']), (21,10))
            self.assertEqual((event['cached_input_tokens'], event['reasoning_output_tokens']), (4,2))

    def test_provider_mode_and_model_control_atlas_routing(self):
        for base in ('https://api.openai.com.example.invalid/v1', 'https://other.example.invalid/v1'):
            self.assertEqual(item_requests.atlas_mode(dict(api_base=base)), 'local')
        self.assertEqual(item_requests.atlas_mode(dict(api_base='https://api.openai.com/v1/')), 'images')
        data = {'model':'aicraft-sprite','prompt':'Atlas', 'size':'1536x1024'}
        self.configure(atlas_mode='local')
        self.remote.return_value = response(ATLAS)
        self.assertEqual(self.send(data,'/v1/images/generations')[0], 200)
        self.assertFalse(self.remote.call_args.kwargs.get('images'))
        self.configure(api_base='https://api.example.invalid/v1', atlas_mode='images')
        self.assertEqual(self.send(data,'/v1/images/generations')[0], 502)
        self.assertEqual(self.remote.call_count, 1)
        self.configure(atlas_model='vendor/artist')
        sheet = io.BytesIO()
        Image.new('RGBA',(60,40),'green').save(sheet,'PNG')
        self.remote.return_value = {'data':[{'b64_json':base64.b64encode(sheet.getvalue()).decode()}]}
        self.assertEqual(self.send(data,'/v1/images/generations')[0],200)
        self.assertTrue(self.remote.call_args.kwargs['images'])
        config, payload = self.remote.call_args.args
        self.assertEqual(config['api_base'], self.working['api_base'])
        self.assertEqual(payload['model'], 'vendor/artist')
        self.configure(atlas_mode='invalid')
        self.assertEqual(self.send(data,'/v1/images/generations')[0],502)
        self.assertEqual(self.remote.call_count, 2)

    def test_cache_separates_providers_protocols_and_render_modes(self):
        data = {'model':'aicraft-sprite','prompt':'Ring','size':'1024x1024'}
        self.remote.return_value = response({'palette':PALETTE, 'rows':RING})
        for expected, changes in enumerate([
                {}, {'api_base':'https://example.invalid/v1'}, {'model':'vendor/model'},
                {'api_protocol':'chat_completions'}, {'icon_reasoning_effort':'low'}], 1):
            self.configure(**changes)
            for _ in range(2):
                self.assertEqual(self.send(data,'/v1/images/generations')[0],200)
            self.assertEqual(self.remote.call_count, expected)
        self.configure(api_key_file='rotated')
        self.assertEqual(self.send(data,'/v1/images/generations')[0],200)
        self.assertEqual(self.remote.call_count, 5)

    def test_concurrent_duplicate_only_bills_one_operation(self):
        data = {'model':'aicraft-sprite','prompt':'Ring','size':'1024x1024'}
        gate, entered = threading.Event(), threading.Event()
        def delayed(*args, **kwargs):
            entered.set()
            gate.wait(timeout=3)
            return response({'palette':PALETTE, 'rows':RING})
        self.remote.side_effect = delayed
        with ThreadPoolExecutor(max_workers=2) as pool:
            first = pool.submit(self.send, data, '/v1/images/generations')
            self.assertTrue(entered.wait(timeout=3))
            second = pool.submit(self.send, data, '/v1/images/generations')
            gate.set()
            self.assertEqual([first.result()[0],second.result()[0]], [200,200])
        self.assertEqual(self.remote.call_count,1)
        self.assertEqual(sum(len(p.read_text().splitlines()) for p in self.root.glob('*.jsonl')),1)

    def test_invalid_materials_retry_is_metered_without_image_api_fallback(self):
        self.configure(api_base='https://example.invalid/v1', model='vendor/model')
        data = {'model':'aicraft-sprite','prompt':'Surface','size':'1536x1024'}
        self.remote.side_effect = [response({'rows':[]}), response(ATLAS)]
        self.assertEqual(self.send(data,'/v1/images/generations')[0],200)
        self.assertEqual(self.remote.call_count,2)
        self.assertFalse(any(c.kwargs.get('images') for c in self.remote.call_args_list))
        logs = ''.join(p.read_text() for p in self.root.glob('*.jsonl'))
        self.assertEqual([json.loads(line)['status'] for line in logs.splitlines()],['partial','completed'])
