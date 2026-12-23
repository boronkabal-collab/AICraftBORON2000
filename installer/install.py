"""Fresh, local-only Ubuntu 24.04 deployment. Do not execute from an untrusted tree."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import secrets
import shutil
import subprocess
import sys
import zipfile


HERE = Path(__file__).resolve().parent
REPO = HERE.parent
# python -I excludes project modules. Load only the packaged validators.
sys.path[:0] = [str(HERE), str(REPO / 'deploy')]
try:
    import set_key
    import engineering_openai as provider
finally:
    del sys.path[:2]

MOD = REPO / 'aicraft-functional'
ENGINE = Path('/opt/aicraft-engineer')
GAME = Path('/opt/minecraft-survival')
POOL = Path('/opt/aicraft-pool')
STATE = Path('/var/lib/aicraft-pool')
PUBLIC = Path('/var/lib/aicraft-approvals')
EVIDENCE = Path('/var/lib/aicraft-test')
NODES = Path('/var/lib/aicraft-nodes')
SYSTEMD = Path('/etc/systemd/system')
JAVA = Path('/usr/lib/jvm/java-21-openjdk-amd64')
API_KEY = set_key.KEY
PROFILES = Path('/var/lib/aicraft-providers')
GAME_USER, ENGINE_USER = 'minecraft-survival', 'aicraft-engineer'
NODE_USERS = ('aicraft-node-a', 'aicraft-node-b')
SERVICES = ('minecraft-survival.service', 'aicraft-engineer.service', 'aicraft-test-controller.service',
            'aicraft-node@.service', 'aicraft-prepare@.service', 'aicraft-items.service',
            'aicraft-usage.service', 'aicraft-usage.timer')
LIVE = GAME / 'world/aicraft/engineering'
ARGS = Path('libraries/net/neoforged/neoforge/21.1.241/unix_args.txt')
CONFIG = 'cloud_engineering_config.json'
EXAMPLE = REPO / 'deploy/cloud_engineering_config.example.json'


def require(value, message):
    if not value:
        raise ValueError(message)


def fresh(path):
    if os.path.lexists(path):
        raise FileExistsError(f'Fresh installation only. Refusing to replace {path}')


def regular(path):
    require(not path.is_symlink() and path.is_file(), f'Expected regular file {path}')
    return path


def setmode(path, user='root', group='root', mode=0o755):
    shutil.chown(path, user=user, group=group)
    path.chmod(mode)


def directory(path, user='root', group='root', mode=0o755):
    path.mkdir(parents=True, mode=mode)
    setmode(path, user, group, mode)


def write(path, data, *, group='root', mode=0o644):
    fd = os.open(path, os.O_CREAT | os.O_EXCL | os.O_WRONLY, 0o600)
    with os.fdopen(fd, 'wb') as f:
        f.write(data if isinstance(data, bytes) else data.encode('utf-8'))
    setmode(path, 'root', group, mode)


def save(path, data):
    write(path, json.dumps(data, ensure_ascii=False, indent=2) + '\n')


def copy(src, dest):
    regular(src)
    if not dest.parent.exists():
        dest.parent.mkdir(parents=True)
    with src.open('rb') as source, dest.open('xb') as output:
        shutil.copyfileobj(source, output)
    setmode(dest, mode=0o644)


def chosen_files(folder, suffix):
    require(not folder.is_symlink() and folder.is_dir(), f'Invalid input folder {folder}')
    result = []
    for path in sorted(folder.rglob('*')):
        require(not path.is_symlink(), f'Symlink in distribution input {path}')
        if path.is_file() and path.suffix == suffix:
            result.append(regular(path))
    require(result, f'No {suffix} in {folder}')
    return result


def credential_path(settings):
    """Keep the official credential separate from named HTTPS provider credentials."""
    key = settings.get('api_key_file')
    if key == '':
        return None  # Deferred registration in game. API calls still require a credential.
    require(isinstance(key, str), 'Expected an API credential path or an explicit empty string')
    expected = API_KEY if provider.is_official(settings) else set_key.provider_path(Path(key).stem)
    require(key == expected.as_posix(), 'Expected a server credential managed by installer/set_key.py')
    return expected


def game_configuration(settings):
    """Only the model crosses into the game. The endpoint and token stay on the local gateway."""
    model = settings.get('model')
    require(isinstance(model, str) and provider.MODEL.fullmatch(model),
            'Invalid model identifier')
    template = regular(HERE / 'aicraft-common.toml').read_text(encoding='utf-8')
    key = '"OpenAI Text Model" = '
    require(template.count(key) == 1 and key + '""' in template.splitlines(),
            'Expected one text model placeholder in the TOML template')
    # This alphabet excludes quotes, backslashes and newlines.
    # Serialize it as a complete basic string instead of interpolating raw text.
    rendered = template.replace(key + '""', key + json.dumps(model, ensure_ascii=False))
    return rendered.encode('utf-8')


def controller_config(settings):
    env = settings['test_environment']
    require(settings['backend'] == 'openai_api' and settings['workspace'] == str(ENGINE)
            and settings['state_directory'] == str(ENGINE / 'build/engineering-agent')
            and env['enabled'] is True and env['mode'] == 'server_virtual_player' and env['isolated_pool'] is True
            and env['url'].rstrip('/') == 'http://127.0.0.1:18086'
            and env['passed_index'] == str(EVIDENCE / 'passed-index.json')
            and env['token_file'] == str(ENGINE / 'build/test-environment-token.txt'),
            'Expected separate review and isolated virtual tests at the packaged paths')
    # Check protocol and HTTPS settings before creating any users or state.
    provider.validate_config(settings)
    credential_path(settings)
    # Never copy a model response, secret or operator-specific working config.
    keys = ('backend', 'workspace', 'api_key_file', 'model', 'safety_model', 'safety_reasoning_effort',
            'api_base', 'api_protocol', 'chat_format', 'chat_thinking', 'chat_token_limit',
            'atlas_mode', 'atlas_model',
            'safety_timeout_seconds', 'publication_acceptance_mode', 'bounded_testing')
    config = {k: settings[k] for k in keys if k in settings}
    config.setdefault('safety_reasoning_effort', 'medium')
    config.setdefault('bounded_testing', {'outcome_wait_seconds': 30})
    config.update(safety_classpath_file=str(POOL / 'classpath.txt'), java_home=str(JAVA))
    return config


def classpath_inputs(project, artifact):
    paths = (project / 'build/dynamic-module-classpath.txt').read_text(encoding='utf-8-sig').splitlines()
    classes = (project / 'build/classes/java/main').resolve()
    libs = []
    has_classes = False
    for line in paths:
        path = Path(line)
        require(path.is_absolute() and not path.is_symlink(), 'Build the mapped SDK locally first')
        if path.resolve() == classes:
            has_classes = True
        else:
            require(path.suffix == '.jar' and zipfile.is_zipfile(regular(path)), 'Unexpected compiler dependency')
            libs.append(path)
    require(has_classes and libs, 'Incomplete SDK. Run gradlew build writeDynamicModuleClasspath')
    prefix = 'com/watermelon0117/aicraft/dynamic/'
    with zipfile.ZipFile(regular(artifact)) as jar:
        require({prefix + name + '.class' for name in ('VirtualInputBridge', 'VirtualTestPlayer',
                'DynamicModules', 'ReleaseSignatures', 'FixtureServerDriver')} <= set(jar.namelist()),
                'Incomplete server mod')
        for path in chosen_files(classes, '.class'):
            require(jar.read(path.relative_to(classes).as_posix()) == path.read_bytes(),
                    'The mod differs from this build. Run a clean build and use its JAR')
    return libs


def runtime_files(folder):
    regular(folder / ARGS)
    require(any(line.strip().lower() == 'eula=true' for line in regular(folder / 'eula.txt')
                .read_text(encoding='utf-8-sig').splitlines()), 'Accept the Minecraft EULA in the clean installation first')
    # Deliberately omit the world, mods, config, logs, accounts and launch scripts.
    return [ARGS] + [path.relative_to(folder) for path in chosen_files(folder / 'libraries', '.jar')]


def accounts():
    for name in (GAME_USER, ENGINE_USER, *NODE_USERS):
        subprocess.run(['/usr/sbin/useradd', '--system', '--user-group', '--no-create-home',
                        '--home-dir', '/nonexistent', '--shell', '/usr/sbin/nologin', name], check=True)


def game(folder, files, artifact):
    directory(GAME, GAME_USER, GAME_USER, 0o750)
    directory(GAME / 'config', GAME_USER, GAME_USER, 0o750)
    for path in (GAME / 'world', GAME / 'world/aicraft'):
        directory(path, GAME_USER, GAME_USER, 0o750)
    directory(LIVE, GAME_USER, GAME_USER, 0o3770)
    for name in ('requests', 'continuation-replies', 'stop-requests', 'inbox', 'cache', 'active',
                 'processed', 'test-active', 'fallback', 'modules', 'responses'):
        directory(LIVE / name, GAME_USER, GAME_USER, 0o2770 if name == 'requests' else 0o2750)
    os.mkfifo(GAME / 'console.fifo', 0o600)
    setmode(GAME / 'console.fifo', GAME_USER, GAME_USER, 0o600)
    settings = GAME / 'server.properties'
    write(settings, 'online-mode=true\nwhite-list=true\nenforce-whitelist=true\nenable-rcon=false\n'
          'enable-query=false\nlevel-name=world\nmax-players=50\nview-distance=8\nsimulation-distance=6\n')
    setmode(settings, GAME_USER, GAME_USER, 0o640)
    # Copy the operator's prior EULA decision only, without host-specific comments.
    for dest in (GAME, POOL / 'runtime'):
        if dest != GAME:
            directory(dest)
        write(dest / 'eula.txt', 'eula=true\n')
        copy(artifact, dest / 'mods/aicraft.jar')
        for item in files:
            copy(folder / item, dest / item)


def signing():
    from cryptography.hazmat.primitives.asymmetric.ed25519 import Ed25519PrivateKey
    from cryptography.hazmat.primitives.serialization import Encoding, PrivateFormat, PublicFormat, NoEncryption
    key = Ed25519PrivateKey.generate()
    write(STATE / 'release.key', key.private_bytes(Encoding.Raw, PrivateFormat.Raw, NoEncryption()), mode=0o600)
    write(PUBLIC / 'public.der', key.public_key().public_bytes(Encoding.DER, PublicFormat.SubjectPublicKeyInfo))


def install_sdk(artifact, libraries):
    # The reviewer and generator each use frozen, root-owned copies.
    for root, output in ((ENGINE, ENGINE / 'aicraft-functional/build/dynamic-module-classpath.txt'),
                         (POOL, POOL / 'classpath.txt')):
        directory(root / 'sdk')
        entries = [root / 'sdk/aicraft.jar']
        copy(artifact, entries[0])
        for i, lib in enumerate(libraries):
            dest = root / 'sdk' / f'dependency-{i:04d}.jar'
            copy(lib, dest)
            entries.append(dest)
        output.parent.mkdir(parents=True, exist_ok=True)
        write(output, ''.join(f'{path}\n' for path in entries))


def install_worker(settings, config):
    directory(ENGINE)
    directory(ENGINE / 'build', 'root', ENGINE_USER, 0o1771)
    directory(ENGINE / 'deploy')
    directory(ENGINE / 'deploy/dynamic', 'root', ENGINE_USER, 0o1770)
    directory(POOL / 'lib')
    # All runtime files are in the curated release list, never an old deployment tree.
    for name in (HERE / 'runtime-files.txt').read_text(encoding='utf-8').splitlines():
        if not name or name.startswith('#'):
            continue
        require(Path(name).name == name and not name.startswith('.'), 'Invalid runtime file list')
        source = REPO / 'deploy' / name
        copy(source, ENGINE / 'deploy' / name)
        if name.endswith('.py'):
            copy(source, POOL / 'lib' / name)
    for source in chosen_files(REPO / 'deploy/dynamic/preview-reference', '.java'):
        copy(source, ENGINE / 'deploy/dynamic/preview-reference' / source.name)
        copy(source, POOL / 'reference' / source.name)
    for source in chosen_files(MOD / 'src/main/java', '.java'):
        copy(source, ENGINE / 'aicraft-functional' / source.relative_to(MOD))
    write(ENGINE / 'build/test-environment-token.txt', secrets.token_urlsafe(48) + '\n', group=ENGINE_USER, mode=0o640)
    save(ENGINE / 'deploy' / CONFIG, settings)
    save(POOL / 'controller.json', config)


def worker(cmd, *args, **kwargs):
    return subprocess.run(['/usr/sbin/runuser', '-u', ENGINE_USER, '--', cmd, *args], cwd='/',
                          env={'PATH': '/usr/bin:/bin', 'LANG': 'C.UTF-8'}, **kwargs)


def pin_sdk():
    # Compile only operator-supplied reference files under the unprivileged user.
    script = """import sys, json
from pathlib import Path
sys.path.insert(0,'/opt/aicraft-pool/lib')
import engineering_safety as safety
import pool_recompile, pool_control
cfg=json.loads(Path('/opt/aicraft-pool/controller.json').read_text())
print(json.dumps(safety.trusted_fixture_pins(cfg, Path('/opt/aicraft-pool/reference'))))
"""
    pins = json.loads(worker('/usr/bin/python3', '-I', '-B', '-c', script,
                             check=True, stdout=subprocess.PIPE, timeout=120).stdout)
    require(pins and all(name.endswith('.class') and len(h) == 64 for name,h in pins.items()),
            'Missing or invalid helper pins')
    save(POOL / 'pins.json', pins)


def check_permissions(credential):
    def access(user, flag, path):
        return subprocess.run(['/usr/sbin/runuser', '-u', user, '--', '/usr/bin/test', flag, str(path)],
                              cwd='/').returncode == 0
    require(access(ENGINE_USER, '-w', PROFILES) and access(ENGINE_USER, '-x', PROFILES),
            'Worker cannot access provider storage')
    if credential is not None:
        require(access(ENGINE_USER, '-r', credential), 'Reviewer cannot read API credential')
    for account in (GAME_USER, 'aicraft-usage', *NODE_USERS):
        require(not access(account, '-x', PROFILES), f'Provider storage accessible by {account}')
        if credential is not None:
            require(not access(account, '-r', credential), f'API credential readable by {account}')
    for account in (GAME_USER, ENGINE_USER, *NODE_USERS):
        require(not access(account, '-r', STATE / 'release.key'), 'Unexpected access to private key')
        require(not access(account, '-w', PUBLIC), 'Approval directory writable by a worker')
    require(access(GAME_USER, '-r', PUBLIC / 'public.der'), 'Game cannot read release key')


def preflight(credential):
    import grp
    import pwd
    import cryptography
    import PIL
    require(os.geteuid() == 0, 'Run the installer as root on a fresh machine')
    require(Path('/run/systemd/system').is_dir(), 'Requires systemd as PID 1')
    for name in (GAME_USER, ENGINE_USER, *NODE_USERS, 'aicraft-usage'):
        for lookup in (pwd.getpwnam, grp.getgrnam):
            try:
                lookup(name)
            except KeyError:
                continue
            raise ValueError(f'Existing user or group {name}. This is a first-install tool only')
    for path in (ENGINE, GAME, STATE, NODES, PUBLIC, EVIDENCE, POOL, PROFILES, Path('/opt/aicraft-usage'),
                 Path('/var/lib/aicraft-usage'), Path('/var/lib/aicraft-usage-public'),
                 Path('/var/lib/aicraft-meter')):
        fresh(path)
    for name in SERVICES:
        regular(HERE / name)
        fresh(SYSTEMD / name)
        fresh(SYSTEMD / (name + '.d'))
    for unit in ('aicraft-node@a.service', 'aicraft-node@b.service'):
        fresh(SYSTEMD / unit)
    for name in ('prepare_node.py', 'start-server.sh', 'runtime-files.txt', 'extras.py', 'set_key.py'):
        regular(HERE / name)
    for name in (HERE / 'runtime-files.txt').read_text(encoding='utf-8').splitlines():
        if name and not name.startswith('#'):
            require(Path(name).name == name and not name.startswith('.'), 'Invalid runtime file list')
            regular(REPO / 'deploy' / name)
    if credential is not None:
        command = 'installer/set_key.py' + ('' if credential == API_KEY else f' --provider {credential.stem}')
        require(credential.is_file() and credential.resolve() == credential,
                f'Configure a private API key with sudo python3 -I -B {command} first')
        set_key.check_credential(credential)
    for path in (JAVA / 'bin/java', JAVA / 'bin/javac', Path('/usr/sbin/runuser'), Path('/usr/sbin/useradd'),
                 Path('/usr/bin/systemctl'), Path('/usr/bin/findmnt'),
                 Path('/etc/java-21-openjdk'), Path('/etc/ssl/certs/java')):
        require(path.exists(), f'Missing dependency {path}')


def install(folder, artifact):
    settings = json.loads(regular(EXAMPLE).read_text(encoding='utf-8'))
    require(not any(k in settings for k in ('api_key', 'token', 'bearer_token', 'authorization')),
            'Inline credentials are unsupported. Use installer/set_key.py')
    config = controller_config(settings)
    credential = credential_path(settings)
    game_config = game_configuration(settings)
    runtime = runtime_files(folder)
    libs = classpath_inputs(MOD, artifact)
    sys.path.insert(0, str(HERE))
    preflight(credential)
    os.umask(0o022)
    accounts()
    directory(POOL)
    directory(PUBLIC)
    directory(STATE, mode=0o700)
    directory(NODES, mode=0o700)
    for node in ('a', 'b'):
        directory(NODES / node, mode=0o700)
    directory(EVIDENCE, 'root', ENGINE_USER, 0o750)
    directory(EVIDENCE / 'runs', 'root', ENGINE_USER, 0o750)
    copy(HERE / 'prepare_node.py', POOL / 'prepare_node.py')
    copy(HERE / 'start-server.sh', POOL / 'start-server.sh')
    game(folder, runtime, artifact)
    install_worker(settings, config)
    install_sdk(artifact, libs)
    pin_sdk()
    signing()
    import extras
    services = extras.install(REPO, credential, game_config)
    check_permissions(credential)
    for name in SERVICES:
        copy(HERE / name, SYSTEMD / name)
    subprocess.run(['/usr/bin/systemctl', 'daemon-reload'], check=True)
    enabled = [*services, 'aicraft-node@a.service', 'aicraft-node@b.service',
               'aicraft-test-controller.service', 'minecraft-survival.service', 'aicraft-engineer.service']
    print('Installed AICraftBORON2000, JAR SHA-256', hashlib.sha256(artifact.read_bytes()).hexdigest())
    print('No services have been started. Review docs/INSTALL-SERVER.md first.')
    print('sudo systemctl enable --now', *enabled)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--neoforge-dir', type=Path, required=True, help='Clean NeoForge 21.1.241 installation')
    parser.add_argument('--jar', type=Path, required=True, help='Mod built with the included Gradle project')
    args = parser.parse_args()
    install(args.neoforge_dir.resolve(strict=True), args.jar.resolve(strict=True))


if __name__ == '__main__':
    main()
