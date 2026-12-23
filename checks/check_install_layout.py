"""Non-root integration test of the fresh installer file layout on Linux."""
from pathlib import Path
import tempfile
import json
import sys
import os
import shutil
import stat
from unittest.mock import patch
import subprocess
import tomllib

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / 'installer'))
import install as setup
import extras


def main():
    if os.geteuid() == 0:
        raise SystemExit('Run the staging test as an unprivileged user')
    settings = json.loads(setup.EXAMPLE.read_bytes())
    policy = setup.controller_config(settings)
    credential = setup.credential_path(settings)
    game_config = setup.game_configuration(settings)
    jar = setup.MOD / 'build/libs/aicraft-1.8.0-public.2.jar'
    libs = setup.classpath_inputs(setup.MOD,jar)
    with tempfile.TemporaryDirectory() as name:
        base=Path(name)
        def local(path):
            path=Path(path)
            if path.is_absolute():
                return base/path.relative_to('/')
            return path
        paths={k:local(getattr(setup,k)) for k in ('ENGINE','GAME','POOL','STATE','NODES','PUBLIC','EVIDENCE')}
        paths['LIVE']=paths['GAME']/'world/aicraft/engineering'
        stage=base/'neoforge'
        (stage/setup.ARGS).parent.mkdir(parents=True)
        (stage/setup.ARGS).touch()
        # Synthetic input, never a real game installation.
        (stage/'eula.txt').write_text('eula=false\n')
        try:
            setup.runtime_files(stage)
        except ValueError:
            pass
        else:
            raise AssertionError('EULA guard failed')
        (stage/'eula.txt').write_text('eula=true\n')
        (stage/'private.log').touch()
        (stage/'world').mkdir()
        (stage/'world'/'level.dat').touch()
        (stage/'libraries'/'fixture.jar').touch()
        files=setup.runtime_files(stage)
        assert len(files)==2
        (base/'opt').mkdir()
        (base/'var/lib').mkdir(parents=True)
        with patch.multiple(setup,**paths), patch.object(shutil,'chown'), \
             patch.multiple(extras,GAME=paths['GAME'],ENGINE=paths['ENGINE'],Path=local), \
             patch.object(extras,'grant_access') as grant, patch.object(extras.pwd,'getpwnam',side_effect=KeyError), \
             patch.object(extras.subprocess,'run') as mocked:
            for path in (setup.POOL,setup.PUBLIC,setup.STATE):
                setup.directory(path)
            setup.game(stage,files,jar)
            setup.install_worker(settings,policy)
            setup.install_sdk(jar,libs)
            setup.signing()
            enabled = extras.install(ROOT, credential, game_config)
            if credential is None:
                grant.assert_not_called()
            else:
                grant.assert_called_once_with(credential)
            profiles = local(setup.PROFILES)
            assert stat.S_IMODE(profiles.stat().st_mode)==0o700 and not list(profiles.iterdir())
            shutil.chown.assert_any_call(profiles, setup.ENGINE_USER, setup.ENGINE_USER)
            assert all(i in setup.SERVICES for i in enabled)
            assert mocked.call_count == 1 and mocked.call_args.args[0][0]=='useradd'
            assert stat.S_IMODE((setup.STATE/'release.key').stat().st_mode)==0o600
            assert not (setup.GAME/'world/level.dat').exists()
            assert not (setup.GAME/'private.log').exists()
            assert not (setup.POOL/'runtime/private.log').exists()
            config = tomllib.loads((setup.GAME/'config/aicraft-common.toml').read_text())['Configs for AICraftingTable']
            for key in ('OpenAI Key File','OpenAI Image Key File'):
                token=local(config[key])
                assert len(token.read_bytes().strip())==64
                assert token != local(setup.API_KEY) and (credential is None or token != local(credential))
                assert stat.S_IMODE(token.stat().st_mode)==0o640
            assert config['OpenAI Text Model']==settings['model']
            assert config['OpenAI API Base']==config['OpenAI Image API Base']=='http://127.0.0.1:18085/v1'
            assert config['OpenAI Image Model']=='aicraft-sprite'
            assert not local(setup.API_KEY).exists() and (credential is None or not local(credential).exists())
            saved = json.loads((setup.POOL/'controller.json').read_bytes())
            deployed = json.loads((setup.ENGINE/'deploy'/setup.CONFIG).read_bytes())
            for field in ('api_protocol', 'api_base', 'api_key_file', 'model', 'safety_model',
                          'chat_format', 'chat_thinking', 'chat_token_limit', 'atlas_mode', 'atlas_model'):
                assert saved.get(field) == deployed.get(field) == settings.get(field)
        # Independent import in the staged directories only. No local source tree on sys.path.
        python = sys.executable
        for where,names in ((paths['ENGINE']/'deploy','engineering_agent,engineering_api,item_gateway,player_meter,provider_profiles,provider_admin'),
                            (paths['POOL']/'lib','pool_control,pool_recompile,pool_security_worker,engineering_safety,provider_profiles')):
            script = 'import sys; sys.path.insert(0,sys.argv[1]); import '+names
            if 'engineering_api' in names:
                script += '; from pathlib import Path; assert engineering_api.sdk(Path(sys.argv[1]).parent)'
            subprocess.run([python,'-B','-c',script,str(where)],cwd=base,check=True)
        sys.path.insert(0,str(paths['POOL']/'lib'))
        import engineering_safety as safety
        cfg={**policy,'workspace':str(paths['ENGINE']),'java_home':os.environ.get('JAVA_HOME') or str(Path(shutil.which('javac')).resolve().parent.parent)}
        pins=safety.trusted_fixture_pins(cfg,paths['POOL']/'reference')
        assert len(pins)>=len(safety.HELPERS)
        print('Staging verified. SDK dependencies:',len(libs),'helper classes:',len(pins),
              'operator facts available:', bool(safety._fixture_context(pins)))


if __name__=='__main__':
    main()
