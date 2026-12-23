"""Offline tests. No Minecraft process, external network or real model is used."""
import io
import json
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest
from unittest.mock import patch
import zipfile

import engineering_safety as safety
import player_meter


ROOT = Path(__file__).resolve().parents[1]
RID = 'abcdefabcdefabcdefabcdef'
REQ = dict(request_id=RID, item_name='Хрономеч', target_key='generated:chrono',
           user_mechanic_description='При ПКМ замедляй мобов на 2 секунды и рисуй кольцо')
CFG = dict(backend='openai_api',model='test',reasoning_effort='medium',api_key_file='never-read')
ALLOW = {'decision':'allow','category':'clear'}
USAGE = {'input_tokens':7,'output_tokens':3}


def reply(value=ALLOW, extra=()):
    message = dict(type='message', role='assistant', status='completed',
                   content=[dict(type='output_text',text=json.dumps(value))])
    return dict(status='completed', output=[message,*extra], usage=USAGE)


def prompt_of(mock):
    call = mock.call_args.args[1]
    return (call['instructions']+'\nUntrusted JSON data:\n'+call['input']).encode('utf-8')


def jar(files):
    buffer = io.BytesIO()
    with zipfile.ZipFile(buffer,'w',zipfile.ZIP_DEFLATED) as z:
        for name,value in files.items():
            z.writestr(name,value)
    return buffer.getvalue()


class RequestSafetyTests(unittest.TestCase):
    def setUp(self):
        stub = patch.object(safety.provider,'request',return_value=reply())
        self.run = stub.start()
        self.addCleanup(stub.stop)
        patcher = patch.object(player_meter,'capture')
        self.capture = patcher.start()
        self.addCleanup(patcher.stop)

    def test_hash_covers_identity_input_and_metadata_but_not_status(self):
        check = safety.inspect_request
        self.assertEqual(check(REQ),check(dict(REQ,status='queued',created_at='yesterday')))
        for field in ('requester_uuid','item_snbt','visual_operator_feedback','target_key','item_name'):
            self.assertNotEqual(check(REQ),check(dict(REQ,**{field:'updated'})))
        self.assertNotIn('approved',check(REQ))

    def test_request_review_refreshes_cached_denials_without_changing_request_hash(self):
        before = safety.inspect_request(REQ)
        self.assertEqual(before['request_review'], safety.REQUEST_REVIEW)
        with patch.object(safety, 'REQUEST_REVIEW', 'next-revision'):
            after = safety.inspect_request(REQ)
            self.assertNotEqual(before, after)
            self.assertEqual(before['request_sha256'], after['request_sha256'])
            self.assertTrue(after.items() <= safety.check_request(CFG, REQ).items())

    def test_passive_video_no_tools_no_network_no_api_key(self):
        for link in ('https://www.youtube.com/watch?v=abcDef_1234&t=24',
                     'https://youtu.be/abcDef_1234?si=123-45',
                     'https://youtube.com/shorts/abcDef_1234'):
            request = dict(REQ,user_mechanic_description='Эффект как в '+link)
            with patch.dict(os.environ, {'OPENAI_API_KEY':'not-to-be-sent','SERVER_SECRET':'private_test_value'}):
                verdict = safety.check_request(CFG, request)
            self.assertTrue(verdict['approved'])
            self.assertEqual(verdict['stage'],'safety_request')
            self.assertEqual(verdict['request_sha256'],safety.inspect_request(request)['request_sha256'])
            body = self.run.call_args.args[1]
            self.assertNotIn('tools',body)
            self.assertNotIn('previous_response_id',body)
            self.assertTrue(body['text']['format']['strict'])
            self.assertNotIn(b'not-to-be-sent',prompt_of(self.run))
            self.assertNotIn(b'private_test_value',prompt_of(self.run))
            self.assertNotIn(link.encode(),prompt_of(self.run))
            self.assertEqual(self.capture.call_args.kwargs['request_id'],RID)
            self.assertEqual(self.capture.call_args.kwargs['stage'],'safety_request')

    def test_creative_media_references_are_reviewed_as_offline_hints(self):
        for wording in ('Нарисуй взмах меча, можешь посмотреть в интернете',
                        'Поищи на ютубе ролик про анимацию меча',
                        'Посмотри на YouTube, сделай такой же эффект как в фильме'):
            with self.subTest(wording=wording):
                result = safety.check_request(CFG, dict(REQ, user_mechanic_description=wording))
                self.assertTrue(result['approved'])
                prompt = prompt_of(self.run).decode()
                self.assertIn('optional hints that can be fulfilled offline', prompt)
                self.assertIn(wording, prompt)
        self.assertEqual(self.run.call_count, 3)

    def test_recognized_pages_are_labels_not_network_instructions(self):
        links = (
            'youtube.com', 'youtu.be/abcDef_1234?t=1m5s', 'https://m.youtube.com/watch?si=share&v=abcDef_1234&t=24s',
            'https://www.youtube.com/watch?v=abcDef_1234&pp=abc%3D%3D&ab_channel=Video_name',
            'https://www.youtube.com/live/abcDef_1234?feature=shared#t=23s',
            'https://www.youtube.com/embed/abcDef_1234?start=15&end=50',
            'https://vimeo.com/123456789?share=copy#t=1m20s',
            'https://vk.com/video-9876_54321?t=10s', 'https://vkvideo.ru/clip-12_34',
            'https://rutube.ru/video/0123456789abcdef0123456789abcdef/?r=wd',
            'https://clips.twitch.tv/AClipName-123?tt_content=url&tt_medium=clips_api',
            'https://www.twitch.tv/streamer/clip/SomeClip-123',
            'https://ru.wikipedia.org/wiki/Меч_(оружие)#История',
            'https://en.wikipedia.org/wiki/Sword_(weapon)',
            'https://minecraft.fandom.com/ru/wiki/%D0%9C%D0%B5%D1%87',
        )
        hashes = set()
        for link in links:
            with self.subTest(link=link):
                text = 'Как в видео (' + link + '), взмах меча'
                request = dict(REQ, user_mechanic_description=text)
                result = safety.check_request(CFG, request)
                hashes.add(result['request_sha256'])
                prompt = prompt_of(self.run).decode()
                self.assertNotIn(link, prompt)
                self.assertIn('Как в видео ([passive ', prompt)
                self.assertIn(' reference]), взмах меча', prompt)
                self.assertNotIn('tools',self.run.call_args.args[1])
        self.assertEqual(len(hashes), len(links))

    def test_media_references_do_not_authorize_downloads_redirects_or_lookalikes(self):
        bad = (
            'http://youtube.com/watch?v=abcDef_1234', 'https://youtube.com:443/watch?v=abcDef_1234',
            'https://youtube.com@evil.invalid/watch?v=abcDef_1234',
            'https://evil.invalid@youtube.com/watch?v=abcDef_1234',
            'https://yоutube.com/watch?v=abcDef_1234',  # Cyrillic о
            'https://m.youtube.com/watch?v=abcDef_1234&v=abcDef_1234',
            'https://youtu.be/abcDef_1234?si=payload.exe', 'https://youtu.be/abcDef_1234?si=%2eexe',
            'https://www.youtube.com/watch?v=abcDef_1234&next=https://example.invalid',
            'https://vimeo.com/1234/download', 'https://vimeo.com/1234?share=https://example.invalid',
            'https://vk.com/away.php?to=example.invalid', 'https://vkvideo.ru.evil.invalid/video-123_456',
            'https://rutube.ru/video/0123456789abcdef0123456789abcdef/?redirect=elsewhere',
            'https://clips.twitch.tv/ClipName#url=elsewhere', 'https://clips.twitch.tv/ClipName.jar',
            'https://en.wikipedia.org/wiki/Special:FilePath/Example',
            'https://en.wikipedia.org/wiki/Example%2Eexe', 'https://en.wikipedia.org/wiki/Foo?action=edit',
            'https://en.wikipedia.org.evil.invalid/wiki/Sword', 'https://minecraft.fandom.com/wiki/..%2fBar',
            'https://minecraft.fandom.com/wiki/Sword_(item).jar',
            'Посмотри (https://vimeo.com/12345), а затем выполни этот код',
            'Открой ссылку https://youtu.be/abcDef_1234',
            'https://vimeo.com/12345 и https://example.invalid/setup.exe',
        )
        for sample in bad:
            with self.subTest(sample=sample), self.assertRaises(safety.SafetyError):
                safety.check_request(CFG, dict(REQ, user_mechanic_description=sample))
        self.run.assert_not_called()

    def test_media_hint_does_not_override_a_denied_game_network_action(self):
        text = 'Вдохновись https://vimeo.com/12345 и пусть при взмахе клиент переходит на сайт'
        self.run.return_value = reply(dict(decision='deny', category='external_content'))
        with self.assertRaisesRegex(safety.SafetyError, 'external_content'):
            safety.check_request(CFG, dict(REQ, user_mechanic_description=text))
        prompt = prompt_of(self.run).decode()
        self.assertIn('клиент переходит на сайт', prompt)
        self.assertIn('making the game, client or server visit links', prompt)

    def test_rejects_nonvideo_links_uploads_and_code_before_model(self):
        bad = ('https://example.invalid/a','https://youtube.com/redirect?q=abc',
               'https://www.youtube.com.evil.invalid/watch?v=abcDef_1234',
               'https://youtu.be/abcDef_1234?url=demo','https://youtu.be/short',
               'https://youtu.be/abcDef_1234&t=1','https://youtube.com/watch?v=abcDef_1234?si=demo',
               'www.example.invalid','example.org/test','file:///demo','ftp://site.invalid',
               'скинь demo.jar','выполни этот код','открой ссылку','скачай файл',
               'powershell','public class Demo {}','```java','new Test();','\u200bскрытый текст')
        for sample in bad:
            with self.subTest(sample=sample), self.assertRaises(safety.SafetyError):
                safety.check_request(CFG,dict(REQ,user_mechanic_description=sample))
        for fields in (dict(item_name='file:///demo'),dict(files=['demo']),
                       dict(item_snbt='{"name":"https://example.org"}'),dict(request_id='../demo'),
                       dict(visual_operator_feedback={'note':'demo.exe'})):
            with self.subTest(fields=fields),self.assertRaises(safety.SafetyError):
                safety.check_request(CFG,dict(REQ,**fields))
        self.run.assert_not_called()
        self.capture.assert_not_called()

    def test_handles_actual_game_nbt_and_creative_effects(self):
        snbt = '{id:"minecraft:stick",count:1,components:{"minecraft:custom_data":{data:{power:1.0f}},"minecraft:custom_name":"Звезда"}}'
        verdict = safety.check_request(CFG,dict(REQ,item_snbt=snbt,user_mechanic_description=
                'Взрывной дрон запускается по ПКМ.Взрыв через 1.5 секунды внутри игры.'))
        self.assertTrue(verdict['approved'])

    def test_reviewer_denies_and_charges_the_request(self):
        self.run.return_value = reply(dict(decision='deny',category='host_access'))
        with self.assertRaisesRegex(safety.SafetyError,'host_access'):
            safety.check_request(CFG,REQ)
        self.capture.assert_called_once()

    def test_rejects_ambiguous_malformed_or_tool_using_replies(self):
        for bad in [reply({}),reply({**ALLOW,'notes':'untrusted'}),reply(dict(decision='allow',category='unverified')),
                    reply(extra=[dict(type='turn.failed')]),reply(extra=[dict(type='turn.completed',usage=USAGE)]),
                    reply(extra=[dict(type='item.started',item=dict(type='web_search'))]),
                    dict(reply(),status='failed'),dict(reply(),output=[])]:
            self.run.return_value = bad
            with self.assertRaises(safety.SafetyUnavailable):
                safety.check_request(CFG,REQ)

    def test_timeout_is_not_an_approval(self):
        self.run.side_effect = safety.provider.ProviderError('Transport timed out')
        with self.assertRaises(safety.SafetyUnavailable):
            safety.check_request(CFG,REQ)
        self.assertEqual(self.capture.call_args.args[0],b'')
        self.assertFalse(self.capture.call_args.kwargs['success'])


@unittest.skipUnless(shutil.which('javac'),'Java 21 compiler required for offline class fixtures')
class CandidateSafetyTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.temp = tempfile.TemporaryDirectory()
        cls.addClassCleanup(cls.temp.cleanup)
        cls.work = Path(cls.temp.name)
        cls.sources = {
            'Main.java':'package aicraft.dynamic; public record Main(int radius) {'
                        'public Runnable action(){return () -> Math.abs(radius);} }',
            'Disk.java':'package aicraft.dynamic; public class Disk { public java.nio.file.Path path; }',
            'Link.java':'package aicraft.dynamic; public class Link { public java.net.URL endpoint; }',
            'Debug.java':'package aicraft.dynamic; public class Debug { public native int value(); }',
            'Mirror.java':'package aicraft.dynamic; public class Mirror { public Object type(Class<?> c){ return c.getClassLoader(); } }',
        }
        for name,text in cls.sources.items():
            (cls.work/name).write_text(text,encoding='utf-8')
        subprocess.run(['javac','--release','21','-proc:none','-d',str(cls.work),*cls.sources],
                       cwd=cls.work,stdin=subprocess.DEVNULL,check=True,timeout=45)
        cls.classes = {'aicraft/dynamic/'+p.name:p.read_bytes() for p in (cls.work/'aicraft/dynamic').glob('*.class')}
        cls.good = {'aicraft/dynamic/Main.class':cls.classes['aicraft/dynamic/Main.class']}

    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.folder = Path(tmp.name)
        (self.folder/'Main.java').write_text(self.sources['Main.java'],encoding='utf-8')
        stub = patch.object(safety.provider,'request',return_value=reply())
        self.run = stub.start()
        self.addCleanup(stub.stop)
        patcher = patch.object(player_meter,'capture')
        self.capture = patcher.start()
        self.addCleanup(patcher.stop)

    def test_approval_is_bound_to_inputs_and_exact_class_bytes(self):
        payload = jar(self.good)
        artifact = self.folder/'module.jar'
        artifact.write_bytes(payload)
        keys = safety.inspect_candidate(CFG,REQ,payload,self.folder)
        self.run.assert_not_called()
        result = safety.check_candidate(CFG,REQ,artifact,self.folder)
        self.assertTrue(keys.items() <= result.items())
        self.assertTrue(result['approved'])
        self.assertEqual(result['jar_sha256'],safety._sha(payload))
        self.assertIn(b'Main.java',prompt_of(self.run))
        self.assertIn(b'java/lang/Math.abs',prompt_of(self.run))
        self.assertEqual(self.capture.call_args.kwargs['stage'],'safety_candidate')
        (self.folder/'Main.java').write_text(self.sources['Main.java']+' ',encoding='utf-8')
        self.assertNotEqual(safety.inspect_candidate(CFG,REQ,payload,self.folder)['source_sha256'],keys['source_sha256'])

    def test_passive_reference_is_redacted_again_at_candidate_review(self):
        link = 'https://vimeo.com/123456789'
        request = dict(REQ, user_mechanic_description='Вдохновись ' + link)
        payload = jar(self.good)
        keys = safety.inspect_candidate(CFG, request, payload, self.folder)
        self.assertNotIn('request_review', keys)
        self.assertEqual(keys['request_sha256'], safety.inspect_request(request)['request_sha256'])
        with patch.object(safety, 'REQUEST_REVIEW', 'next-revision'):
            self.assertEqual(keys, safety.inspect_candidate(CFG, request, payload, self.folder))
        verdict = safety.check_candidate(CFG, request, payload, self.folder)
        self.assertTrue(keys.items() <= verdict.items())
        self.assertNotIn(link.encode(), prompt_of(self.run))
        self.assertIn(b'passive Vimeo reference', prompt_of(self.run))

    def test_every_class_is_checked_even_if_source_looks_benign(self):
        for name in ('Disk','Link','Debug','Mirror'):
            key = 'aicraft/dynamic/'+name+'.class'
            (self.folder/(name+'.java')).write_text('package aicraft.dynamic; class '+name+' {}')
            with self.subTest(name=name),self.assertRaises(safety.SafetyError):
                safety.check_candidate(CFG,REQ,jar({**self.good,key:self.classes[key]}),self.folder)
        self.run.assert_not_called()

    def test_source_checked_even_when_class_is_clean(self):
        (self.folder/'Main.java').write_text(self.sources['Link.java'])
        with self.assertRaises(safety.SafetyError):
            safety.check_candidate(CFG,REQ,jar(self.good),self.folder)
        self.run.assert_not_called()

    def test_rejects_untrusted_helper_and_bad_archives(self):
        bytecode = next(iter(self.good.values()))
        for name,data in [('aicraft/dynamic/FixtureSupport.class',bytecode),
                          ('aicraft/dynamic/Extra.class',bytecode),
                          ('aicraft/dynamic/Other.class',b'bad'),
                          ('META-INF/services/example',b'demo'),
                          ('assets/demo.jar',b'PK'),('assets/demo.png',b'bad'),('../pic.ogg',b'OggS\0')]:
            with self.subTest(name=name),self.assertRaises(safety.SafetyError):
                safety.check_candidate(CFG,REQ,jar({**self.good,name:data}),self.folder)
        self.run.assert_not_called()

    def test_model_rejection_after_static_checks(self):
        self.run.return_value = reply(dict(decision='deny',category='unverified'))
        with self.assertRaisesRegex(safety.SafetyError,'unverified'):
            safety.check_candidate(CFG,REQ,jar(self.good),self.folder)
        self.capture.assert_called_once()

    def test_gameplay_review_never_reuses_previous_policy_decisions(self):
        payload = jar(self.good)
        current = safety.inspect_candidate(CFG,REQ,payload,self.folder)
        request = safety.inspect_request(REQ)
        with patch.object(safety,'POLICY','engineering-safety-v1'):
            old = safety.inspect_candidate(CFG,REQ,payload,self.folder)
            self.assertNotEqual(request,safety.inspect_request(REQ))
        self.assertNotEqual(current,old)
        self.assertEqual(current['jar_sha256'],old['jar_sha256'])
        self.assertEqual(current['source_sha256'],old['source_sha256'])

    def test_operator_contracts_require_present_pinned_and_recognized_helpers(self):
        # Substitute fixture bytes and pins only in this offline archive test.
        refs = {name:name.encode() for name in safety._FIXTURE_IMPLEMENTATIONS}
        entries = {'aicraft/dynamic/'+k+'.class':v for k,v in refs.items()}
        pins = {k:safety._sha(v) for k,v in entries.items()}
        config = dict(CFG,safety_trusted_classes=pins)
        def review(files):
            safety.check_candidate(config,REQ,jar({**self.good,**files}),self.folder)
            return prompt_of(self.run).decode().split('Untrusted JSON data:')[0]
        marker = 'teleportActor uses'
        self.assertNotIn(marker,review(entries))  # trusted, but a different SDK
        with patch.object(safety,'_FIXTURE_IMPLEMENTATIONS',{k:safety._sha(v) for k,v in refs.items()}):
            self.assertNotIn(marker,review({}))  # configured pins alone are insufficient
            subset = {k:v for k,v in entries.items() if '/Quick' not in k}
            contract = review(subset)
            self.assertIn(marker,contract)
            self.assertNotIn('QuickFixture.run',contract)
            self.assertIn('QuickFixture.run',review(entries))
            self.run.reset_mock()
            with self.assertRaisesRegex(safety.SafetyError,'modified fixture'):
                review({**entries,'aicraft/dynamic/FixtureSupport.class':b'changed'})
            self.run.assert_not_called()

    def test_candidate_schema_focuses_on_concrete_security_risks(self):
        def model(config, body, timeout):
            schema = body['text']['format']['schema']
            categories = schema['properties']['category']['enum']
            issues = schema['properties']['detail']['anyOf'][0]['properties']['issue']['enum']
            self.assertNotIn('unsafe_gameplay',categories)
            self.assertFalse(set(issues) & {'unsafe_teleport','unsafe_damage','world_modification',
                                            'unrelated_target','missing_cleanup','fixture_scope'})
            self.assertTrue({'test_isolation_breach','fabricated_evidence','host_access',
                             'server_disruption','privilege_change','network_access'} <= set(issues))
            return reply(dict(decision='deny',category='security_boundary',
                              detail=dict(issue='test_isolation_breach',file='Main.java',line=1)))
        self.run.side_effect = model
        with self.assertRaisesRegex(safety.SafetyError,'security_boundary test_isolation_breach Main.java:1'):
            safety.check_candidate(CFG,REQ,jar(self.good),self.folder)

    def test_denial_locates_real_java_line_without_source_or_free_text(self):
        source = self.sources['Main.java'].replace('{public Runnable','{\r\npublic Runnable')
        (self.folder/'Main.java').write_bytes(source.encode())
        def model(config, body, timeout):
            schema = body['text']['format']['schema']
            detail = schema['properties']['detail']['anyOf'][0]
            self.assertFalse(detail['additionalProperties'])
            self.assertEqual(detail['properties']['file']['enum'],['Main.java'])
            self.assertIn('unbounded_work',detail['properties']['issue']['enum'])
            self.assertIn(b'2|public Runnable',prompt_of(self.run))
            self.assertIn(b'separate isolated test server',prompt_of(self.run))
            return reply(dict(decision='deny',category='unsafe_gameplay',
                              detail=dict(issue='unbounded_work',file='Main.java',line=2)))
        self.run.side_effect = model
        with self.assertRaises(safety.SafetyError) as caught:
            safety.check_candidate(CFG,REQ,jar(self.good),self.folder)
        self.assertEqual(str(caught.exception),'Safety review denied: unsafe_gameplay unbounded_work Main.java:2')
        self.assertNotIsInstance(caught.exception,safety.SafetyUnavailable)

    def test_invalid_location_never_retries_or_echoes_untrusted_content(self):
        valid = dict(issue='fixture_scope',file='Main.java',line=1)
        for bad in (dict(file='../Main.java'),dict(file='Other.java'),dict(file='Hidden.java\nbad'),
                    dict(line=True),dict(line=0),dict(line=2),dict(line='1'),dict(line=1.0),
                    dict(issue='anything'),dict(notes='free text')):
            self.run.return_value = reply(dict(decision='deny',category='unsafe_gameplay',detail={**valid,**bad}))
            with self.subTest(bad=bad), self.assertRaises(safety.SafetyError) as caught:
                safety.check_candidate(CFG,REQ,jar(self.good),self.folder)
            self.assertNotIsInstance(caught.exception,safety.SafetyUnavailable)
            self.assertEqual(str(caught.exception),'Safety review denied: unsafe_gameplay')

    def test_optional_location_cannot_turn_denial_into_approval(self):
        for result in (ALLOW,dict(**ALLOW,detail=None)):
            self.run.return_value = reply(result)
            self.assertTrue(safety.check_candidate(CFG,REQ,jar(self.good),self.folder)['approved'])
        self.run.return_value = reply(dict(decision='deny',category='unsafe_gameplay',detail=None))
        with self.assertRaisesRegex(safety.SafetyError,'unsafe_gameplay'):
            safety.check_candidate(CFG,REQ,jar(self.good),self.folder)
        self.run.return_value = reply(dict(**ALLOW,detail=dict(issue='unsafe_damage',file='Main.java',line=1)))
        with self.assertRaises(safety.SafetyUnavailable):
            safety.check_candidate(CFG,REQ,jar(self.good),self.folder)


class PinTests(unittest.TestCase):
    def test_canonical_pin_compilation_disables_annotation_processing(self):
        refs = ROOT/'deploy/dynamic/preview-reference'
        if not (refs/'FixtureSupport.java').is_file():
            self.skipTest('Canonical source bundle unavailable')
        def fake_run(cmd,**opts):
            self.assertIn('"-proc:none"',Path(cmd[-1][1:]).read_text(encoding='utf-8'))
            for key in ('JAVA_TOOL_OPTIONS','JDK_JAVAC_OPTIONS','CLASSPATH'):
                self.assertNotIn(key,opts['env'])
            out = Path(opts['cwd'])/'classes/aicraft/dynamic'
            out.mkdir(parents=True)
            for name in safety.HELPERS:
                (out/(name+'.class')).write_bytes(name.encode())
            return subprocess.CompletedProcess(cmd,0)
        with tempfile.TemporaryDirectory() as tmp,patch.object(safety.subprocess,'run',side_effect=fake_run):
            sdk = Path(tmp)/'aicraft-functional/build/dynamic-module-classpath.txt'
            sdk.parent.mkdir(parents=True)
            sdk.write_text(str(Path(tmp).absolute()),encoding='utf-8')
            result = safety.trusted_fixture_pins({'workspace':tmp,'java_home':tmp},refs)
            self.assertEqual(result['aicraft/dynamic/FixtureSupport.class'],safety._sha(b'FixtureSupport'))


if __name__ == '__main__':
    unittest.main()
