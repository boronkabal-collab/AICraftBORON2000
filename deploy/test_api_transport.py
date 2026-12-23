"""Provider contract tests use synthetic credentials and intercept every connection."""
import http.client
import json
import os
from pathlib import Path
import ssl
import tempfile
import unittest
from unittest.mock import patch

import engineering_openai as api


SCHEMA = {
    'type': 'object', 'additionalProperties': False, 'required': ['decision', 'detail'],
    'properties': {
        'decision': {'type': 'string', 'enum': ['allow', 'deny']},
        'detail': {'anyOf': [{'type': 'string'}, {'type': 'null'}]},
    },
}
FORMAT = {'type': 'json_schema', 'name': 'demo_review', 'strict': True, 'schema': SCHEMA}
ANSWER = {'decision': 'allow', 'detail': None}
MESSAGE = {'role': 'assistant', 'content': json.dumps(ANSWER)}
CHOICE = {'index': 0, 'finish_reason': 'stop', 'message': MESSAGE}
USAGE = {'prompt_tokens': 140, 'completion_tokens': 35, 'prompt_cache_hit_tokens': 59,
         'completion_tokens_details': {'reasoning_tokens': 18}}


class ApiTransportTests(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.key = Path(tmp.name) / 'provider.key'
        self.secret = os.urandom(24).hex()
        self.key.write_text(self.secret, encoding='ascii')
        self.key.chmod(0o600)
        self.config = dict(api_base='https://api.example.com:8443/v1/tenant/',
                           api_protocol='chat_completions', api_key_file=str(self.key),
                           model='vendor/model:v2')
        self.payload = dict(model=self.config['model'], input='Test input', instructions='Assess input.',
                            text={'format': FORMAT}, reasoning={'effort': 'low'}, max_output_tokens=317)
        connection = patch.object(http.client, 'HTTPSConnection')
        self.addCleanup(connection.stop)
        self.connect = connection.start()
        # Fail rather than access a network even if the transport changes.
        network = patch('socket.create_connection', side_effect=AssertionError('Unexpected network access'))
        self.addCleanup(network.stop)
        network.start()
        self.connection = self.connect.return_value
        self.remote = self.connection.getresponse.return_value
        self.remote.status = 200
        self.set_response()

    def set_response(self, **override):
        data = dict(choices=[CHOICE], usage=USAGE)
        data.update(override)
        self.remote.read.return_value = json.dumps(data).encode()

    def request(self, **options):
        return api.request(dict(self.config, **options), self.payload)

    def body(self):
        return json.loads(self.connection.request.call_args.args[2])

    def test_chat_settings_and_destination(self):
        thinking = {
            'omit': {}, 'reasoning_effort': {'reasoning_effort': 'low'},
            'thinking_disabled': {'thinking': {'type': 'disabled'}},
            'enable_thinking_false': {'enable_thinking': False},
        }
        for how, extras in thinking.items():
            for budget in ('max_tokens', 'max_completion_tokens'):
                with self.subTest(thinking=how, token_limit=budget):
                    result = self.request(chat_thinking=how, chat_token_limit=budget)
                    self.assertEqual(json.loads(api.output_text(result)), ANSWER)
                    self.assertEqual(self.connect.call_args.args[0], 'api.example.com')
                    self.assertEqual(self.connect.call_args.kwargs['port'], 8443)
                    context = self.connect.call_args.kwargs['context']
                    self.assertTrue(context.check_hostname)
                    self.assertEqual(context.verify_mode, ssl.CERT_REQUIRED)
                    method, path, body, headers = self.connection.request.call_args.args
                    self.assertEqual((method, path), ('POST', '/v1/tenant/chat/completions'))
                    self.assertEqual(headers['Authorization'], 'Bearer ' + self.secret)
                    self.assertNotIn(self.secret.encode(), body)
                    data = json.loads(body)
                    self.assertEqual(data.pop(budget), 317)
                    self.assertEqual(data.pop('model'), self.config['model'])
                    self.assertIs(data.pop('stream'), False)
                    self.assertEqual(data.pop('response_format'), {'type':'json_object'})
                    system, user = data.pop('messages')
                    self.assertEqual(system['role'], 'system')
                    self.assertIn(self.payload['instructions'], system['content'])
                    self.assertEqual(user, dict(role='user', content=self.payload['input']))
                    self.assertEqual(data, extras)

    def test_formats_and_local_schema_check(self):
        for mode in ('json_schema', 'json_object', 'prompt'):
            with self.subTest(format=mode):
                self.set_response()
                self.assertEqual(json.loads(api.output_text(self.request(chat_format=mode))), ANSWER)
                data = self.body()
                if mode == 'json_schema':
                    self.assertEqual(data['response_format'], dict(type='json_schema', json_schema={
                        'strict': True, 'name': FORMAT['name'], 'schema': SCHEMA}))
                else:
                    self.assertIn('"decision"', data['messages'][0]['content'])
                    if mode == 'prompt':
                        self.assertNotIn('response_format', data)
                    else:
                        self.assertEqual(data['response_format'], {'type':'json_object'})
                for bad in ({}, dict(ANSWER, decision='maybe'), dict(ANSWER, detail=True),
                            dict(ANSWER, extra=1), ['allow']):
                    self.set_response(choices=[dict(CHOICE, message=dict(MESSAGE, content=json.dumps(bad)))])
                    self.assert_incomplete(self.request(chat_format=mode))

    def assert_incomplete(self, reply):
        self.assertEqual(reply['status'], 'incomplete')
        self.assertEqual(reply['output'], [])
        self.assertEqual(reply['usage'], {
            'input_tokens':140, 'output_tokens':35,
            'input_tokens_details':{'cached_tokens':59},
            'output_tokens_details':{'reasoning_tokens':18},
        })
        with self.assertRaises(api.ProviderError):
            api.output_text(reply)

    def test_reject_partial_refused_tool_and_ambiguous_responses_but_meter_usage(self):
        for reason in ('length', 'content_filter', 'tool_calls', None):
            with self.subTest(finish_reason=reason):
                self.set_response(choices=[dict(CHOICE, finish_reason=reason)])
                self.assert_incomplete(self.request())
        for changes in (dict(refusal='refused'), dict(tool_calls=[{}]), dict(function_call={'name':'x'}),
                        dict(role='user'), dict(content=None), dict(content='{"decision":"allow"'),
                        dict(content='{"decision":"deny","decision":"allow","detail":null}')):
            with self.subTest(message=changes):
                self.set_response(choices=[dict(CHOICE, message=dict(MESSAGE, **changes))])
                self.assert_incomplete(self.request())
        for changes in (dict(choices=[]), dict(choices=[CHOICE,CHOICE]), dict(error=dict(message='error'))):
            self.set_response(**changes)
            self.assert_incomplete(self.request())

    def test_one_https_origin_for_all_protocols(self):
        self.remote.read.return_value = b'{"status":"completed"}'
        result = self.request(api_protocol='responses')
        self.assertEqual(result['status'], 'completed')
        self.assertEqual(self.connection.request.call_args.args[1], '/v1/tenant/responses')
        self.assertEqual(self.body(), dict(self.payload, stream=False, store=False))
        image = {'model':'vendor/image', 'prompt':'A signet', 'size':'1536x1024'}
        api.request(self.config, image, images=True)
        self.assertEqual(self.connection.request.call_args.args[1], '/v1/tenant/images/generations')
        self.assertEqual(self.body(), image)
        self.assertEqual([call.args[0] for call in self.connect.call_args_list], ['api.example.com'] * 2)

    def test_never_follow_redirects_or_return_provider_errors_to_callers(self):
        self.remote.getheader.return_value = 'https://other.example.com/v1'
        self.remote.read.return_value = self.secret.encode()
        for status in (301, 302, 303, 307, 308, 401, 403, 429, 500, 503):
            with self.subTest(status=status):
                self.connect.reset_mock()
                self.remote.status = status
                with self.assertRaises(api.ProviderError) as failure:
                    self.request()
                self.assertNotIn(self.secret, str(failure.exception))
                self.assertEqual(self.connect.call_count, 1)
                self.assertEqual(self.connect.call_args.args[0], 'api.example.com')
                self.connection.request.assert_called_once()
                self.remote.read.assert_not_called()
                self.connection.close.assert_called_once()

    def test_reject_local_http_credentials_and_method_urls_before_connection(self):
        for base in ('http://api.example.com/v1', 'http://127.0.0.1:11434/v1',
                     'https://localhost/v1', 'https://api.localhost/v1', 'https://127.0.0.1/v1',
                     'https://[::1]:443/v1', 'https://api.internal/v1', 'https://user@api.example.com/v1',
                     'https://api.example.com/v1?key=x', 'https://api.example.com/v1#key',
                     'https://api.example.com/v1/../other', 'https://api.example.com/v1/chat/completions',
                     'https://api.example.com/v1/images/generations', 'https://api.example.com/v1/responses'):
            with self.subTest(url=base), self.assertRaises(api.ProviderError):
                self.request(api_base=base)
        self.connect.assert_not_called()

    def test_openai_key_is_never_sent_to_an_alternate_origin(self):
        official = self.key.with_name('openai.key')
        official.write_bytes(self.key.read_bytes())
        official.chmod(0o600)
        for base in ('https://api.example.com/v1', 'https://api.openai.com.example.com/v1',
                     'https://api.openai.com:8443/v1', 'https://api.openai.com/tenant'):
            with self.subTest(base=base), self.assertRaises(api.ProviderError):
                self.request(api_base=base, api_key_file=str(official))
        self.connect.assert_not_called()
        self.request(api_base='https://api.openai.com:443/v1/', api_key_file=str(official))
        self.assertEqual(self.connect.call_args.args[0], 'api.openai.com')

    def test_missing_credential_and_bad_options_do_not_issue_requests(self):
        for changes in (dict(api_key_file=''), dict(api_key_file=str(self.key.with_name('missing.key'))),
                        dict(api_protocol='other'), dict(chat_format='unknown'), dict(chat_thinking='none'),
                        dict(chat_token_limit='wrong'), dict(atlas_mode='other'),
                        dict(model='x'*161), dict(model='bad\nname'), dict(safety_model='invalid name')):
            with self.subTest(keys=tuple(changes)), self.assertRaises(api.ProviderError):
                self.request(**changes)
        self.connect.assert_not_called()


if __name__ == '__main__':
    unittest.main()
