"""Offline API and controller boundary tests. No network or generated JVM execution."""
from contextlib import ExitStack
import hashlib
import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

import engineering_api as api
import engineering_openai as provider
from engineering_agent import Worker, atomic_json, read_json
import engineering_safety as safety
import player_meter
import pool_client
from pool_recompile import verify_compilation

ROOT = Path(__file__).resolve().parents[1]
RID = 'a'*24
TARGET = 'generated:demo_glow'
CP = ROOT/'aicraft-functional/build/dynamic-module-classpath.txt'


class TransportTests(unittest.TestCase):
    def setUp(self):
        stack=ExitStack()
        self.addCleanup(stack.close)
        location=Path(stack.enter_context(tempfile.TemporaryDirectory()))/'credential'
        self.secret='synthetic-key-for-unit-tests'
        location.write_text(self.secret)
        location.chmod(0o600)
        self.config={'api_key_file':str(location)}
        self.conn=stack.enter_context(patch('http.client.HTTPSConnection'))
        self.reply=self.conn.return_value.getresponse.return_value
        self.reply.status=200
        self.reply.read.return_value=b'{"status":"completed"}'

    def test_fixed_endpoint_and_images(self):
        for images in (False,True):
            provider.request(self.config,{'model':'synthetic'},images=images)
            self.assertEqual(self.conn.call_args.args[0],'api.openai.com')
            method,path,body,headers=self.conn.return_value.request.call_args.args
            self.assertEqual(method,'POST')
            self.assertEqual(path,'/v1/images/generations' if images else '/v1/responses')
            self.assertEqual(headers['Authorization'],'Bearer '+self.secret)
            expected={'model':'synthetic'}
            if not images:
                expected.update(stream=False,store=False)
            self.assertEqual(json.loads(body),expected)

    def test_no_redirect_or_echo(self):
        self.reply.read.return_value=self.secret.encode()
        for status in (301,302,307,401,200):
            self.reply.status=status
            with self.assertRaises(provider.ProviderError) as err:
                provider.request(self.config,{})
            self.assertNotIn(self.secret,str(err.exception))
        self.assertEqual(self.conn.call_count,5)

    def test_malformed_refused_duplicate_and_tool_calls(self):
        message=dict(type='message',role='assistant',status='completed',
                     content=[dict(type='output_text',text='ok')])
        for output in (None,[],42,[message,message],[message,{'type':'function_call'}],
                       [dict(message,content=[{'type':'refusal'}])]):
            with self.assertRaises(provider.ProviderError):
                provider.output_text(dict(status='completed',output=output))
        self.reply.read.return_value=b'{"x":1,"x":2}'
        with self.assertRaises(provider.ProviderError):
            provider.request(self.config,{})


MAIN = """package aicraft.dynamic;
import com.watermelon0117.aicraft.dynamic.*;
import com.watermelon0117.aicraft.nativecode.*;
public final class Main implements DynamicMechanic {
  private QuickGameplayProbe probe;
  public void onLoad(ModuleScope s) {
    probe=new QuickGameplayProbe(s,"aaaaaaaaaaaaaaaaaaaaaaaa",s.generation().split("/",2)[1]);
    if(probe.active()) ProbeFixture.install(s,probe);
  }
  public boolean onEvent(NativeContext c) {
    if(!"use".equals(c.event())||c.player()==null)return false;
    c.player().setGlowingTag(true); probe.acted(c); return true;
  }
}
"""
FIXTURE = """package aicraft.dynamic;
import com.watermelon0117.aicraft.dynamic.ModuleScope;
public final class ProbeFixture {
  static void install(ModuleScope s,QuickGameplayProbe probe) {
    QuickFixture.run(s,probe,()->{},2,
     ()->probe.measure("glow",FixtureSupport.liveActor(s).isCurrentlyGlowing()),
     1,()->FixtureSupport.liveActor(s).setGlowingTag(false));
  }
}
"""
CLIENT = """package aicraft.dynamic;
import com.watermelon0117.aicraft.dynamic.client.*;
public final class Client implements DynamicClientMechanic {
  public void onLoad(ClientModuleScope s) {}
}
"""
PLAN = dict(goal='Highlight player',controls='Use held item',
            inputs=[dict(keys=['use'],tick=10,hold_ticks=1)],
            criteria=[dict(source_id='req-1',method='server_gameplay',
                           observable='actor highlights',expected='glowing tag',test='observe live state',
                           checks=[dict(id='glow',operator='eq',expected=True)])])


class WorkflowFixture:
    """Temporary world with real compilation and simulated game-server receipts."""
    def setup_workflow(self, *, player='synthetic-player', fake_provider=True):
        stack=ExitStack()
        self.addCleanup(stack.close)
        self.root=Path(stack.enter_context(tempfile.TemporaryDirectory()))
        stack.enter_context(patch('provider_profiles.ROOT',self.root/'providers'))
        self.config=cfg=read_json(ROOT/'deploy/cloud_engineering_config.example.json')
        cfg.update(workspace=str(self.root),world=str(self.root/'world'),
                   state_directory=str(self.root/'build/state'),max_attempts=1,
                   java_home=str(api.builder.JAVA_HOME))
        self.worker=Worker(cfg)
        self.worker.log=lambda *args,**kwargs:None
        self.path=self.worker.queue/(RID+'.json')
        self.job=self.worker.home/'jobs'/RID
        self.source=self.root/'deploy/dynamic'/RID
        (self.root/'deploy').mkdir()
        prompt='deploy/engineering_agent_prompt.md'
        (self.root/prompt).write_bytes((ROOT/prompt).read_bytes())
        atomic_json(self.path,dict(request_id=RID,requester_uuid=player,
                                   schema_version=1,action='add_item_mechanic',world_path=cfg['world'],
                                   item_name='Glow',user_mechanic_description='Highlight the user on use',
                                   target_key=TARGET,status='pending'))
        self.worker.claim(self.path)
        self.record=self.worker.state['requests'][RID]
        stack.enter_context(patch.object(api,'sdk',return_value=api.sdk(ROOT)))
        stack.enter_context(patch.object(api.builder,'ROOT',self.root))
        stack.enter_context(patch.object(api.builder,'prepare_classpath'))
        if fake_provider:
            self.calls=stack.enter_context(patch.object(provider,'request',side_effect=self.answer))
            self.meter=stack.enter_context(patch.object(player_meter,'capture'))
        self.controller=stack.enter_context(patch.object(pool_client,'post',side_effect=self.handle))

    def answer(self,cfg,payload,timeout):
        self.assertNotIn('tools',payload)
        self.assertNotIn('synthetic-player',payload['input'])
        stage=payload['text']['format']['name']
        if stage=='mechanic':
            value=dict(decision='generate',summary='Glow',plan=PLAN,
                       files=[dict(name='Main.java',content=MAIN),dict(name='ProbeFixture.java',content=FIXTURE),
                              dict(name='Client.java',content=CLIENT)])
        else:
            value=dict(decision='allow',category='clear')
            if stage=='safety_candidate':
                value['detail']=None
        content=dict(type='output_text',text=json.dumps(value))
        message=dict(type='message',role='assistant',status='completed',content=[content])
        return dict(status='completed',output=[message],usage=dict(input_tokens=7,output_tokens=2))

    def handle(self,cfg,action,data):
        req=read_json(self.path)
        if action=='check':
            return dict(status='approved',**safety.check_request(cfg,req))
        if action=='run':
            blob=Path(data['jar_path']).read_bytes()
            refs=ROOT/'deploy/dynamic/preview-reference'
            trusted=dict(cfg,workspace=str(ROOT))
            self.assertTrue(verify_compilation(trusted,blob,self.source,refs))
            trusted['safety_trusted_classes']=safety.trusted_fixture_pins(trusted,refs)
            decision=safety.check_candidate(trusted,req,blob,self.source)
            self.assertTrue(decision['approved'])
            digest=decision['jar_sha256']
            self.assertEqual(digest,data['jar_sha256'])
            evidence=dict(status='passed',target_key=TARGET,request_id=RID,version=data['version'],
                          jar_sha256=digest,server_pid=1234,production_action_observed=True,
                          isolation_policy='node-pair-v1',test_stage='full',run_id='synthetic-run',
                          environment_mode='server_virtual_player',
                          checks=['actor state'],assertion_results=[dict(id='glow',actual=True)],
                          requirement_results=[dict(id='req-1',text=req['user_mechanic_description'],
                              status='awaiting_client',evidence=[dict(method='integration_action',action_id='production-0')])],
                          action_results=[dict(action_id='production-0',event='use',level='SERVER_HANDLER',
                                               handler_acted=True,jar_sha256=digest)])
            atomic_json(self.job/('gameplay-'+data['version']+'.json'),evidence)
            return evidence
        if action=='publish':
            marker=hashlib.sha256(TARGET.encode()).hexdigest()[:32]+'.json'
            atomic_json(self.worker.engineering/'active'/marker,data['manifest'])
            atomic_json(self.worker.engineering/'responses'/data['name'],dict(data['manifest'],status='loaded'))
            return dict(status='queued')
        self.fail(action)


class WorkflowTests(WorkflowFixture,unittest.TestCase):
    def setUp(self):
        self.setup_workflow()

    def test_edited_request_denied(self):
        self.controller.side_effect=None
        self.controller.return_value={'status':'approved','request_sha256':'invalid'}
        with self.assertRaises(api.RequestChanged):
            self.worker.run_agent(RID,self.record)
        self.calls.assert_not_called()

    def test_mandatory_pool(self):
        self.config['test_environment']['isolated_pool']=False
        with self.assertRaises(RuntimeError):
            self.worker.run_agent(RID,self.record)
        self.calls.assert_not_called()

    def test_no_publish_on_unavailable_safety_review(self):
        self.calls.side_effect=provider.ProviderError('offline')
        self.worker.dispatch(RID)
        self.assertEqual(read_json(self.path)['status'],'needs_attention')
        self.assertEqual([x.args[1] for x in self.controller.call_args_list],['check'])

    def test_invalid_module_names(self):
        for name in ('../../Main.java','QuickGameplayProbe.java','ProbeFixture.java'):
            with self.assertRaises(ValueError):
                api.module_files({'files':[dict(name='Main.java',content=MAIN),
                                           dict(name='ProbeFixture.java',content=FIXTURE),
                                           dict(name=name,content=MAIN)]})

    @unittest.skipUnless(CP.exists(),'Run writeDynamicModuleClasspath to include Java integration')
    def test_java_compilation_independent_review_signed_boundary_and_receipts(self):
        result=self.worker.run_agent(RID,self.record)
        diagnostic=self.job/'last-diagnostic.json'
        self.assertEqual(result['status'],'verified',read_json(diagnostic) if diagnostic.exists() else '')
        self.assertEqual([x.args[1] for x in self.controller.call_args_list],['check','run','publish'])
        self.assertEqual([x.kwargs['stage'] for x in self.meter.call_args_list],
                         ['safety_request','mechanic','safety_candidate'])
        self.worker.finish_dispatch(RID,result)
        self.assertEqual(read_json(self.path)['status'],'completed')
        self.assertEqual(api.previous_sources(self.worker,read_json(self.path))['Main.java'],MAIN)
        (self.source/'Main.java').write_text(MAIN+'// changed',encoding='utf-8')
        with self.assertRaises(api.RequestChanged):
            api.previous_sources(self.worker,read_json(self.path))
