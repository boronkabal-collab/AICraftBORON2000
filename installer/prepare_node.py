"""Root-owned systemd pre-start helper. Discard only an offline node's private tmpfs."""
import json
import os
from pathlib import Path
import pwd
import shutil
import subprocess
import sys

BASE = Path('/var/lib/aicraft-nodes')
GAME = Path('opt/minecraft-survival')
JOBS = Path('opt/aicraft-engineer/build/engineering-agent/jobs')


def prepare(node):
    if node not in ('a', 'b'):
        raise ValueError('Unknown test instance')
    user = pwd.getpwnam('aicraft-node-' + node)
    home = BASE / node
    if home.resolve() != home or home.stat().st_uid or BASE.stat().st_uid:
        raise RuntimeError('Invalid node directory')
    if not os.path.ismount(home):
        subprocess.run(['/usr/bin/mount', '-t', 'tmpfs', '-o', 'size=256M,nr_inodes=16384,mode=0700,nosuid,nodev',
                        'aicraft-' + node, str(home)], check=True)
    if subprocess.check_output(['/usr/bin/findmnt', '-n', '-o', 'SOURCE', '--target', str(home)],
                               text=True).strip() != 'aicraft-' + node:
        raise RuntimeError('Not a disposable node filesystem')
    root = home / 'root'
    if root.exists():
        if root.resolve() != root or root.stat().st_uid or not shutil.rmtree.avoids_symlink_attacks:
            raise RuntimeError('Unsafe node root')
        shutil.rmtree(root)
    root.mkdir(mode=0o755)
    for path in ['usr','etc','proc','sys','dev','tmp','run','var/tmp','etc/ssl/certs/java',
                 'etc/java-21-openjdk',GAME/'mods',GAME/'libraries',JOBS]:
        (root/path).mkdir(exist_ok=True,parents=True)
    for name in ['bin','sbin','lib','lib64']:
        (root/name).symlink_to('usr/'+name)
    (root/'etc/passwd').write_text(f'{user.pw_name}:x:{user.pw_uid}:{user.pw_gid}::/opt/minecraft-survival:/bin/false\n')
    (root/'etc/group').write_text(f'{user.pw_name}:x:{user.pw_gid}:\n')
    (root/'etc/hosts').write_text('127.0.0.1 localhost\n::1 localhost\n')
    (root/'etc/nsswitch.conf').write_text('passwd: files\ngroup: files\nhosts: files\n')
    (root/'etc/resolv.conf').touch()
    game=root/GAME
    for folder in ('config','fixture-plans','world/aicraft/engineering/requests',
                   'world/aicraft/engineering/modules','world/aicraft/engineering/inbox',
                   'world/aicraft/engineering/responses','world/aicraft/engineering/test-active'):
        (game/folder).mkdir(exist_ok=True,parents=True)
    # Reuse only the existing installation's EULA decision. Never copy production settings or saves.
    eula=Path('/opt/aicraft-pool/runtime/eula.txt').read_text()
    if 'eula=true' not in eula.lower().splitlines():
        raise RuntimeError('Missing accepted Minecraft EULA')
    (game/'eula.txt').write_text('eula=true\n')
    flat = dict(biome='minecraft:plains', layers=[dict(block='minecraft:bedrock',height=1),
                dict(block='minecraft:dirt',height=2),dict(block='minecraft:grass_block',height=1)])
    props = {'level-name':'world','level-type':'minecraft:flat','generator-settings':json.dumps(flat),
             'level-seed':'452471','server-ip':'127.0.0.1','online-mode':'false','white-list':'true',
             'view-distance':'2','simulation-distance':'3','spawn-protection':'0','generate-structures':'false',
             'max-players':'1','max-tick-time':'45000','enable-rcon':'false','enable-query':'false',
             'sync-chunk-writes':'false','max-chained-neighbor-updates':'10000','allow-flight':'true'}
    (game/'server.properties').write_text(''.join(f'{k}={v}\n' for k,v in props.items()))
    for p in [game,root/JOBS,*game.rglob('*')]:
        os.chown(p,user.pw_uid,user.pw_gid)


if __name__ == '__main__':
    prepare(sys.argv[1])
