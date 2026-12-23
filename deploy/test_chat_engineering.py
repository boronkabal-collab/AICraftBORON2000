"""Exercise untrusted Chat Completions through the worker and both safety gates.

A loopback server supplies scripted model replies. The shared fixture simulates
Minecraft only at the controller boundary. No generated Java is executed.
"""
from contextlib import closing, ExitStack
import http.client
from http.server import BaseHTTPRequestHandler, HTTPServer
import json
import os
import socket
import sqlite3
import threading
import unittest
from unittest.mock import patch
from uuid import UUID

from engineering_agent import atomic_json, read_json
import player_usage
import provider_profiles
from test_openai_backend import CP, RID, MAIN, FIXTURE, CLIENT, PLAN, WorkflowFixture


PLAYER=str(UUID(int=1,version=4))
GENERATOR='provider/coder:7b'
REVIEWER='review/model:14b'
TEST_HOST='api.example.com'
TEST_CREDENTIAL='synthetic-credential-for-tests'
ALLOW={'decision':'allow','category':'clear'}
APPROVE_CODE=dict(ALLOW,detail=None)
DENY_CODE={'decision':'deny','category':'unverified','detail':None}
MODULE={'decision':'generate','summary':'Свечение','plan':PLAN,
        'files':[{'name':name,'content':code} for name,code in
                 [('Main.java',MAIN),('ProbeFixture.java',FIXTURE),('Client.java',CLIENT)]]}


class ChatServer(BaseHTTPRequestHandler):
    def log_message(self,*args):
        pass

    def do_POST(self):
        size=int(self.headers['Content-Length'])
        if self.path!='/v1/chat/completions' or not 0<size<2_000_000:
            self.send_error(400)
            return
        data=json.loads(self.rfile.read(size))
        self.server.calls.append((self.headers.get('Authorization'),data))
        if not self.server.script:
            self.send_error(500)
            return
        answer=self.server.script.pop(0)
        content=answer if isinstance(answer,str) else json.dumps(answer,ensure_ascii=False)
        reply=dict(id='chatcmpl-demo',object='chat.completion',model=data['model'],
                   choices=[dict(index=0,finish_reason='stop',
                                 message=dict(role='assistant',content=content))],
                   usage=dict(prompt_tokens=30,completion_tokens=10,total_tokens=40,
                              prompt_tokens_details=dict(cached_tokens=4),
                              completion_tokens_details=dict(reasoning_tokens=2)))
        body=json.dumps(reply,ensure_ascii=False).encode()
        self.send_response(200)
        self.send_header('Content-Type','application/json')
        self.send_header('Content-Length',str(len(body)))
        self.end_headers()
        self.wfile.write(body)


class ChatEngineeringTests(WorkflowFixture,unittest.TestCase):
    def setUp(self):
        self.setup_workflow(player=PLAYER,fake_provider=False)
        server=HTTPServer(('127.0.0.1',0),ChatServer)
        server.calls=[]
        server.script=[]
        self.server=server
        self.addCleanup(server.server_close)
        thread=threading.Thread(target=server.serve_forever,args=(.01,),daemon=True)
        thread.start()
        self.addCleanup(thread.join,2)
        self.addCleanup(server.shutdown)

        # Substitute only the HTTPS connection. Requests, parsing, independent
        # verdicts and accounting still pass through their production code.
        def fake_https(host,port=None,*,timeout,context,**kwargs):
            self.assertEqual(host,TEST_HOST)
            self.assertIn(port,(None,443))
            self.assertTrue(context.check_hostname)
            return http.client.HTTPConnection(*server.server_address,timeout=timeout)

        # A misconfigured fallback cannot leave this test's private listener.
        connect=socket.create_connection
        def local_only(address,*args,**kwargs):
            self.assertEqual(address,server.server_address)
            return connect(address,*args,**kwargs)
        stack=ExitStack()
        self.addCleanup(stack.close)
        stack.enter_context(patch.object(socket,'create_connection',local_only))
        stack.enter_context(patch.object(http.client,'HTTPSConnection',fake_https))
        self.spool=self.root/'usage'
        self.spool.mkdir()
        stack.enter_context(patch.dict(os.environ,AICRAFT_METER_SPOOL=str(self.spool)))
        key=self.root/'test.key'
        key.write_text(TEST_CREDENTIAL)
        key.chmod(0o600)
        self.config.update(backend='openai_api',api_protocol='chat_completions',
                           api_base=f'https://{TEST_HOST}/v1',api_key_file=str(key),
                           model=GENERATOR,safety_model=REVIEWER,chat_format='json_object',
                           chat_thinking='omit',api_timeout_seconds=8,safety_timeout_seconds=8)

    def exercise(self,script,actions):
        self.server.script=list(script)
        self.worker.dispatch(RID)
        self.assertEqual([x.args[1] for x in self.controller.call_args_list],actions)
        self.assertEqual(len(self.server.calls),len(script))
        self.assertEqual(len(self.server.script),0)
        for auth,payload in self.server.calls:
            self.assertEqual(auth,'Bearer '+TEST_CREDENTIAL)
            self.assertNotIn(TEST_CREDENTIAL,json.dumps(payload))
            self.assertNotIn('tools',payload)
            self.assertNotIn('reasoning_effort',payload)
            self.assertNotIn(PLAYER,json.dumps(payload))
        return read_json(self.path)['status']

    def check_meter(self,stages):
        db=self.root/'meter.sqlite3'
        self.assertEqual(player_usage.sync(db,self.spool,self.root),(len(stages),0))
        self.assertEqual(player_usage.sync(db,self.spool,self.root),(0,0))
        for path in self.spool.glob('*.jsonl'):
            self.assertNotIn(TEST_CREDENTIAL,path.read_text(encoding='utf-8'))
            self.assertNotIn('Main.java',path.read_text(encoding='utf-8'))
        with closing(sqlite3.connect(db)) as con:
            rows=con.execute('SELECT stage,model,input_tokens,output_tokens,cached_input_tokens,'
                             'reasoning_output_tokens FROM usage_events '
                             'WHERE operation=? AND player_uuid=? AND station=? ORDER BY rowid',
                             (RID,PLAYER,'engineering')).fetchall()
        self.assertEqual(rows,[(stage,GENERATOR if stage=='mechanic' else REVIEWER,30,10,4,2)
                               for stage in stages])

    def test_static_rejection_never_contacts_model(self):
        atomic_json(self.path,dict(read_json(self.path),attachments=['demo']))
        self.assertEqual(self.exercise([],[]),'rejected')
        self.assertFalse(any(self.spool.iterdir()))

    def test_selected_profile_drives_request_review_and_generation(self):
        fields=dict(provider_profiles.defaults('custom1'),api_base=self.config['api_base'],
                    model=GENERATOR)
        path=provider_profiles.ROOT/'profiles.json'
        atomic_json(path,dict(active='custom1',revision='first',
                              accounts={'custom1':dict(fields=fields,key=TEST_CREDENTIAL)}))
        path.chmod(0o600)
        self.config.update(api_protocol='responses',api_key_file='',model='inactive',safety_model='inactive')
        rejected=dict(decision='reject',summary='Возможности предмета ограничены',plan=None,files=[])
        self.assertEqual(self.exercise([ALLOW,rejected],['check']),'rejected')
        self.assertEqual([p['model'] for _,p in self.server.calls],[GENERATOR,GENERATOR])
        self.assertEqual(self.worker.config['model'],'inactive')

    def test_disabled_profile_does_not_fall_back_to_static_key(self):
        path=provider_profiles.ROOT/'profiles.json'
        atomic_json(path,dict(active='off',revision='second',accounts={}))
        path.chmod(0o600)
        self.assertEqual(self.exercise([],[]),'needs_attention')

    def test_invalid_safety_json_cannot_grant_generation(self):
        self.config.update(chat_format='prompt')
        raw='{"decision":"deny","decision":"allow","category":"clear"}'
        self.assertEqual(self.exercise([raw],['check']),'needs_attention')
        self.assertFalse((self.source/'Main.java').exists())
        self.check_meter(['safety_request'])

    def test_rejected_request_does_not_spend_on_generation(self):
        self.config.update(chat_format='json_schema')
        denied={'decision':'deny','category':'security_boundary'}
        self.assertEqual(self.exercise([denied],['check']),'rejected')
        self.assertEqual(self.server.calls[0][1]['response_format']['type'],'json_schema')
        self.check_meter(['safety_request'])

    def test_malformed_source_list_does_not_reach_compiler(self):
        malformed=dict(MODULE,files=[dict(name='../Main.java',content=MAIN),MODULE['files'][1]])
        self.assertEqual(self.exercise([ALLOW,malformed],['check']),'needs_attention')
        self.assertFalse((self.source.parent/'Main.java').exists())
        self.assertFalse((self.job/'quick-spec.json').exists())
        self.check_meter(['safety_request','mechanic'])

    def test_chat_json_cannot_expand_module_schema(self):
        extra=dict(MODULE,configuration={'test_environment':{'isolated_pool':False}})
        self.assertEqual(self.exercise([ALLOW,extra],['check']),'needs_attention')
        self.assertFalse((self.source/'Main.java').exists())
        self.assertFalse((self.job/'quick-spec.json').exists())
        self.assertTrue(self.config['test_environment']['isolated_pool'])

    @unittest.skipUnless(CP.exists(),'Run writeDynamicModuleClasspath to include Java integration')
    def test_denied_code_never_receives_gameplay_or_release(self):
        self.assertEqual(self.exercise([ALLOW,MODULE,DENY_CODE],['check','run']),'needs_attention')
        self.assertFalse(any(self.job.glob('gameplay-*.json')))
        self.assertFalse((self.job/'publication.json').exists())
        self.check_meter(['safety_request','mechanic','safety_candidate'])

    @unittest.skipUnless(CP.exists(),'Run writeDynamicModuleClasspath to include Java integration')
    def test_compiler_retry_preserves_plan_rechecks_and_compiles_reviewed_module(self):
        self.config.update(max_attempts=2)
        broken=dict(MODULE,files=[dict(name='Main.java',content=MAIN.replace('probe.acted(c);','probe.acted(;')),
                                  *MODULE['files'][1:]])
        script=[ALLOW,broken,ALLOW,dict(MODULE,plan=None),APPROVE_CODE]
        status=self.exercise(script,['check','check','run','publish'])
        self.assertEqual(status,'completed')
        self.assertEqual(self.record['phase'],'verified')
        self.assertEqual(read_json(self.job/'last-diagnostic.json')['attempt'],1)
        self.assertIn('[compiler]',read_json(self.job/'last-diagnostic.json')['error'])
        self.assertEqual(read_json(self.job/'quick-spec.json')['criteria'],PLAN['criteria'])
        payloads=[value for _,value in self.server.calls]
        self.assertEqual([p['model'] for p in payloads],[REVIEWER,GENERATOR,REVIEWER,GENERATOR,REVIEWER])
        for payload in payloads:
            self.assertEqual(payload['response_format']['type'],'json_object')
            self.assertNotIn('assistant',[m['role'] for m in payload['messages']])
        repair=json.dumps(payloads[3]['messages'])
        self.assertIn('[compiler]',repair)
        self.assertIn('frozen_plan',repair)
        review=json.dumps(payloads[-1]['messages'])
        for source in ('Main.java','Client.java','ProbeFixture.java'):
            self.assertIn(source,review)
        self.assertNotIn('[compiler]',review)
        self.check_meter(['safety_request','mechanic','safety_request','mechanic','safety_candidate'])
