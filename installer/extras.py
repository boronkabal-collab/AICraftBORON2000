"""Fresh-install hook. Install loopback item access and the usage collector."""
from pathlib import Path
import os
import pwd
import secrets
import shutil
import subprocess

from set_key import grant_access


ENGINE = Path('/opt/aicraft-engineer')
GAME = Path('/opt/minecraft-survival')
USAGE = 'aicraft-usage'
WORKER = 'aicraft-engineer'
MC = 'minecraft-survival'


def write_new(path, data, owner, group, mode):
    fd = os.open(path, os.O_CREAT | os.O_EXCL | os.O_WRONLY, 0o600)
    with os.fdopen(fd, 'wb') as f:
        f.write(data)
    shutil.chown(path, owner, group)
    path.chmod(mode)


def install(root, credential, game_config):
    if credential is not None:
        grant_access(credential)
    try:
        pwd.getpwnam(USAGE)
    except KeyError:
        subprocess.run(['useradd','--system','--user-group','--no-create-home',
                        '--home-dir','/var/lib/aicraft-usage','--shell','/usr/sbin/nologin',USAGE], check=True)
    else:
        raise RuntimeError('A dedicated, new aicraft-usage user is required')
    # The setgid spool is readable by the importer and writable only by the API worker.
    for name,owner,group,mode in (
            ('/var/lib/aicraft-providers',WORKER,WORKER,0o700),
            ('/var/lib/aicraft-meter',WORKER,USAGE,0o2750),
            ('/var/lib/aicraft-usage',USAGE,USAGE,0o700),
            ('/var/lib/aicraft-usage-public',USAGE,MC,0o2750),
            ('/opt/aicraft-usage','root','root',0o755)):
        path = Path(name)
        path.mkdir(mode=0o700)
        shutil.chown(path,owner,group)
        path.chmod(mode)
    write_new(Path('/opt/aicraft-usage/player_usage.py'),
              (root/'deploy/player_usage.py').read_bytes(), 'root','root',0o644)
    write_new(ENGINE/'build/subscription-image-token.txt',
              secrets.token_hex(32).encode()+b'\n', 'root', MC, 0o640)
    write_new(GAME/'config/aicraft-common.toml', game_config, MC, MC, 0o640)
    return ['aicraft-items.service','aicraft-usage.timer']
