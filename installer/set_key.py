"""Write or rotate one server credential. Never pass the value on the command line."""
import getpass
import os
from pathlib import Path
import re
import stat
import sys
import tempfile
import warnings


KEY = Path('/etc/aicraft/openai.key')
INSTALLED = Path('/opt/aicraft-pool/controller.json')
TOKEN = re.compile(rb'[A-Za-z0-9._~+/-]{16,512}={0,2}')


def provider_path(name):
    if not isinstance(name, str) or not re.fullmatch(r'[a-z][a-z0-9_-]{0,31}', name) or name == 'openai':
        raise ValueError('Expected a lowercase provider name other than openai')
    return KEY.with_name(name + '.key')


def check_directory(path):
    info = path.lstat()
    if not stat.S_ISDIR(info.st_mode) or info.st_uid != 0 or info.st_mode & 0o027:
        raise SystemExit('Expected an administrator-owned private /etc/aicraft directory')


def check_credential(path):
    check_directory(path.parent)
    info = path.lstat()
    if (not stat.S_ISREG(info.st_mode) or info.st_uid or info.st_nlink != 1
            or stat.S_IMODE(info.st_mode) not in (0o600, 0o640)
            or not 16 <= info.st_size <= 1024 or not TOKEN.fullmatch(path.read_bytes().strip())):
        raise SystemExit('Invalid key file or permissions')


def grant_access(path):
    import grp
    check_credential(path)
    gid = grp.getgrnam('aicraft-engineer').gr_gid
    os.chown(path.parent, 0, gid)
    path.parent.chmod(0o750)
    os.chown(path, 0, gid)
    path.chmod(0o640)


def store(path, value):
    if not value.isascii() or not TOKEN.fullmatch(value.encode('ascii')):
        raise SystemExit('Invalid format. Existing credential unchanged.')
    temporary = None
    try:
        with tempfile.NamedTemporaryFile(dir=path.parent, delete=False) as out:
            temporary = Path(out.name)
            out.write(value.encode('ascii') + b'\n')
            out.flush()
            os.fsync(out.fileno())
        if INSTALLED.is_file():
            grant_access(temporary)
        os.replace(temporary, path)
    finally:
        if temporary is not None:
            temporary.unlink(missing_ok=True)


def main():
    args = sys.argv[1:]
    if (os.geteuid() != 0 or not sys.stdin.isatty() or len(args) > 2
            or (args and args[0] != '--provider')):
        raise SystemExit('Run sudo python3 -I -B installer/set_key.py [--provider [name]] in a terminal')
    try:
        path = provider_path(args[1] if len(args) == 2 else 'provider') if args else KEY
    except ValueError as exc:
        raise SystemExit(str(exc)) from None
    os.umask(0o077)
    path.parent.mkdir(mode=0o700, exist_ok=True)
    check_directory(path.parent)
    if path.is_symlink() or (path.exists() and not path.is_file()):
        raise SystemExit('Unexpected credential file')
    label = 'Alternative provider' if args else 'OpenAI'
    with warnings.catch_warnings():
        # getpass normally falls back to echoing input if terminal control fails.
        warnings.simplefilter('error', getpass.GetPassWarning)
        try:
            value = getpass.getpass(f'{label} API key (hidden): ').strip()
        except (getpass.GetPassWarning, EOFError):
            raise SystemExit('A terminal with hidden input is required.') from None
    store(path, value)
    print('Server credential saved outside the project.')


if __name__ == '__main__':
    main()
