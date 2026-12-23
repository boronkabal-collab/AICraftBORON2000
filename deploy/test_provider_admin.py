"""Synthetic encrypted administrator requests. Nothing is sent to a provider."""
import base64
import json
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest
from unittest.mock import patch
import uuid

from cryptography.hazmat.primitives import hashes,serialization
from cryptography.hazmat.primitives.asymmetric import padding
from cryptography.hazmat.primitives.ciphers.aead import AESGCM

import engineering_openai as api
import provider_admin as admin
import provider_profiles as profiles


ACTOR = str(uuid.UUID(int=42))
CONFIG = dict(api_key_file='', model='default-model',safety_model='default-review')
CLIENT = Path(__file__).resolve().parents[1]/'aicraft-functional/src/main/java/com/watermelon0117/aicraft/client'


class Providers(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        mock = patch.object(profiles,'ROOT',self.root)
        mock.start()
        self.addCleanup(mock.stop)
        self.value = 'test-' + uuid.uuid4().hex
        self.view = self.call('list')

    def call(self,action,**kw):
        result = admin.handle(dict(action=action, actor=ACTOR, **kw),CONFIG)
        self.assertNotIn(self.value,json.dumps(result))
        self.assertNotIn(str(self.root),json.dumps(result))
        return result

    def seal(self,data,view=None):
        view = view or self.view
        public = serialization.load_der_public_key(base64.b64decode(view['public']))
        key = AESGCM.generate_key(256)
        iv = os.urandom(12)
        wrapped = public.encrypt(key,padding.OAEP(mgf=padding.MGF1(hashes.SHA256()),
                                                  algorithm=hashes.SHA256(),label=None))
        data = AESGCM(key).encrypt(iv,json.dumps(data).encode(),view['challenge'].encode())
        return base64.b64encode(wrapped+iv+data).decode()

    def change(self,**kwargs):
        self.view = self.call('update',ciphertext=self.seal(kwargs))
        return self.view['status']

    def save(self,name,key='',**kw):
        return self.change(op='save',id=name,key=key,fields=dict(profiles.defaults(name),**kw))

    def test_write_only_save_switch_rotate_delete(self):
        self.assertEqual(self.view['active'],'off')
        self.assertEqual(self.save('deepseek'),'need_key')
        self.assertEqual(self.save('deepseek',self.value),'saved')
        cfg = api.active_config(CONFIG)
        self.assertEqual(cfg['safety_model'],'deepseek-flash')
        self.assertNotIn(self.value,json.dumps(cfg))
        self.assertEqual(api._credential(cfg),self.value)
        if os.name=='posix':
            self.assertEqual((self.root/'profiles.json').stat().st_mode & 0o777,0o600)
        self.assertEqual(self.save('qwen','another-synthetic-credential'),'saved')
        with self.assertRaises(api.ProviderError):
            api._credential(cfg)
        self.assertEqual(self.save('deepseek',model='new-model'),'saved')
        self.assertEqual(api._credential(api.active_config(CONFIG)),self.value)
        self.assertEqual(self.save('deepseek','synthetic-replacement'),'saved')
        self.assertNotIn(self.value,(self.root/'profiles.json').read_text())
        self.assertEqual(self.change(op='remove',id='deepseek'),'remove')
        with self.assertRaises(api.ProviderError):
            api.active_config(CONFIG)
        self.assertEqual(self.save('qwen'),'saved')
        self.assertEqual(api._credential(api.active_config(CONFIG)),'another-synthetic-credential')

    def test_bind_endpoint_fields_and_revision(self):
        self.assertEqual(self.save('custom1',self.value,api_base='https://provider.example/v1',model='test'),'saved')
        self.assertEqual(self.save('custom1',api_base='https://changed.example/v1',model='test'),'need_key')
        self.assertEqual(self.save('glm',self.value,api_base='https://changed.example'),'invalid')
        self.assertEqual(self.save('openai',self.value,workspace='/tmp'),'invalid')
        self.assertEqual(self.save('openai',self.value,model=self.value),'invalid')
        cfg = api.active_config(CONFIG)
        with self.assertRaises(api.ProviderError):
            api._credential(dict(cfg,api_base=api.BASE))
        self.assertEqual(api._credential(cfg),self.value)

    def test_encrypted_envelope_required_and_single_use(self):
        fields = profiles.defaults('glm')
        message = dict(op='save',id='glm',fields=fields,key=self.value)
        sealed = self.seal(message)
        self.assertEqual(admin.handle(dict(actor=str(uuid.UUID(int=99)),action='update',
                                          ciphertext=sealed),CONFIG)['status'],'invalid')
        self.assertEqual(self.call('update',ciphertext=sealed)['status'],'saved')
        self.assertEqual(self.call('update',ciphertext=sealed)['status'],'invalid')
        self.assertEqual(self.call('update',ciphertext=json.dumps(message))['status'],'invalid')
        self.assertEqual(self.call('update',ciphertext=self.seal(message)[:-4]+'xxxx')['status'],'invalid')
        self.assertEqual(self.call('list')['active'],'glm')

    def test_reject_stale_views_and_interrupted_writes(self):
        original = self.view
        self.assertEqual(self.save('openai',self.value),'saved')
        with patch.object(admin.os,'replace',side_effect=OSError):
            self.assertEqual(self.change(op='remove',id='openai'),'invalid')
        self.assertEqual(list(self.root.iterdir()),[self.root/'profiles.json'])
        self.assertEqual(api._credential(api.active_config(CONFIG)),self.value)
        data = dict(op='remove',id='openai')
        self.assertEqual(self.call('update',ciphertext=self.seal(data,original))['status'],'invalid')
        with patch.object(admin.time,'monotonic',return_value=10**14):
            self.assertEqual(self.change(**data),'invalid')
        self.assertEqual(api._credential(api.active_config(CONFIG)),self.value)

    @unittest.skipUnless(shutil.which('javac') and shutil.which('java'),'JDK 21 required')
    def test_real_java_client_to_python_gateway(self):
        probe = self.root/'Probe.java'
        probe.write_text("""package com.watermelon0117.aicraft.client;
public class Probe {
  public static void main(String[] args) throws Exception {
    var in = new java.io.BufferedReader(new java.io.InputStreamReader(System.in));
    System.out.print(ProviderEnvelope.seal(in.readLine(),in.readLine(),in.readLine()));
  }
}
""")
        subprocess.run(['javac','-proc:none','-d',str(self.root),str(CLIENT/'ProviderEnvelope.java'),
                        str(probe)],check=True,timeout=45)
        data = dict(op='save',id='openai',fields=profiles.defaults('openai'),key=self.value)
        raw = '\n'.join([self.view['public'],self.view['challenge'],json.dumps(data)])+'\n'
        sealed = subprocess.check_output(['java','-cp',str(self.root),'com.watermelon0117.aicraft.client.Probe'],
                                         input=raw,text=True,timeout=30)
        self.assertNotIn(self.value,sealed)
        self.assertEqual(self.call('update',ciphertext=sealed)['status'],'saved')
        self.assertEqual(api._credential(api.active_config(CONFIG)),self.value)


if __name__ == '__main__':
    unittest.main()
