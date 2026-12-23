"""Write or rotate the server OpenAI credential. Never pass it on the command line."""
import getpass
import grp
import os
from pathlib import Path
import re
import stat
import sys
import tempfile


KEY = Path('/etc/aicraft/openai.key')


def check_directory(path):
    info = path.lstat()
    if not stat.S_ISDIR(info.st_mode) or info.st_uid != 0 or info.st_mode & 0o027:
        raise SystemExit('Expected an administrator-owned private /etc/aicraft directory')


def grant_access(path=KEY):
    check_directory(path.parent)
    info = path.lstat()
    if (not stat.S_ISREG(info.st_mode) or info.st_uid or info.st_nlink != 1
            or info.st_mode & 0o027 or not 16 <= info.st_size <= 1024
            or not re.fullmatch(rb'[A-Za-z0-9._-]{16,512}', path.read_bytes().strip())):
        raise SystemExit('Invalid key file or permissions')
    gid = grp.getgrnam('aicraft-engineer').gr_gid
    os.chown(path.parent, 0, gid)
    path.parent.chmod(0o750)
    os.chown(path, 0, gid)
    path.chmod(0o640)


def main():
    if os.geteuid() != 0 or len(sys.argv) != 1 or not sys.stdin.isatty():
        raise SystemExit('Run sudo python3 -I -B installer/set_key.py in a terminal')
    os.umask(0o077)
    KEY.parent.mkdir(mode=0o700, exist_ok=True)
    check_directory(KEY.parent)
    if KEY.is_symlink() or (KEY.exists() and not KEY.is_file()):
        raise SystemExit('Unexpected credential file')
    value = getpass.getpass('OpenAI API key (hidden): ').strip()
    if not re.fullmatch(r'[A-Za-z0-9._-]{16,512}', value):
        raise SystemExit('Invalid format. Existing credential unchanged.')
    with tempfile.NamedTemporaryFile(dir=KEY.parent, delete=False) as out:
        temporary = Path(out.name)
        out.write(value.encode('ascii') + b'\n')
        out.flush()
        os.fsync(out.fileno())
    try:
        if (Path('/opt/aicraft-pool')/'controller.json').is_file():
            grant_access(temporary)
        os.replace(temporary, KEY)
    finally:
        temporary.unlink(missing_ok=True)
    print('Server credential saved outside the project.')


if __name__ == '__main__':
    main()
