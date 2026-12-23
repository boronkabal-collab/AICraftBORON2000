"""Stateless, unprivileged safety reviewer. No generation tools, server or signing key."""
import base64
import json
import os
from pathlib import Path
import sys
import tempfile


def main():
    if os.getuid() == 0:
        raise SystemExit('Reviewer must not run as root')
    sys.path.insert(0,str(Path(__file__).resolve().parent))
    import engineering_safety as safety
    data=json.load(sys.stdin)
    config=data['config']
    try:
        if 'jar' in data:
            with tempfile.TemporaryDirectory(prefix='safety-input-') as name:
                root=Path(name)
                for filename,blob in data['sources'].items():
                    if Path(filename).name != filename or not filename.endswith('.java'):
                        raise safety.SafetyError('Invalid source filename')
                    (root/filename).write_bytes(base64.b64decode(blob,validate=True))
                jar=base64.b64decode(data['jar'],validate=True)
                from pool_recompile import verify_compilation
                try:
                    if not verify_compilation(config,jar,root,Path('/opt/aicraft-pool/reference')):
                        raise ValueError('Missing reproducible compilation')
                except ValueError as exc:
                    raise safety.SafetyError('Rebuild mismatch: '+str(exc)[:112]) from exc
                result=safety.check_candidate(config,data['request'],jar,root)
        else:
            result=safety.check_request(config,data['request'])
        print(json.dumps(result))
    except safety.SafetyError as e:
        print(json.dumps(dict(approved=False,unavailable=isinstance(e,safety.SafetyUnavailable),error=str(e)[:160])))


if __name__=='__main__':
    main()
