"""Reproduce the candidate's Java 21 classes in the unprivileged safety worker.

The caller supplies immutable compiler/SDK, preflight scripts and reference sources.
This only attests the code and compiler-generated wiring. Binary media have no
Java-source equivalent and must also pass the normal asset and approval checks.
Never put the submitted JAR or a generator-controlled directory on the classpath.
"""
import io
import os
from pathlib import Path
import re
import shutil
import stat
import subprocess
import tempfile
import types
import zipfile
import zlib

import engineering_safety as safety
import engineering_visual_wiring as wiring
import report_preflight


_NAME = re.compile(r'[A-Za-z_$][A-Za-z0-9_$]{0,120}\.java')
_REFERENCE = frozenset((*safety.HELPERS, 'TimelinePreview', 'EquipmentPreview', 'MechanicParts',
                        'SharedModelRenderer', 'SharedModelData', 'SharedVisualResources', 'DisplayParts'))


def _snapshot(source_dir, reference_dir, work):
    """Copy bounded regular files only and never compile in the incoming directory."""
    for folder in (source_dir, reference_dir):
        if not stat.S_ISDIR(folder.lstat().st_mode):
            raise ValueError('Missing trusted reference or source directory')
    src = work/'src'
    src.mkdir()
    seen = set()
    remaining = safety.MAX_SOURCE
    for path in source_dir.glob('*.java'):
        if not _NAME.fullmatch(path.name) or path.name.casefold() in seen or len(seen) >= 128:
            raise ValueError('Unexpected Java source name or count')
        seen.add(path.name.casefold())
        data = safety._read(path, remaining)
        remaining -= len(data)
        (src/path.name).write_bytes(data)
    if not seen:
        raise ValueError('No Java sources to verify')
    refs = work/'dynamic/preview-reference'
    refs.mkdir(parents=True)
    for name in sorted(_REFERENCE):
        path = reference_dir/(name+'.java')
        if path.exists():
            (refs/path.name).write_bytes(safety._read(path, safety.MAX_SOURCE))
    return sorted(src.glob('*.java'))


def _prepare(config, sources, work):
    # The production helper resolver uses Path(__file__).parent/dynamic/preview-reference.
    # Bind its globals privately to our frozen reference bundle, without executing any
    # submitted Python, patching the production module or changing process paths.
    original = report_preflight.prepare_report_sources
    scope = dict(original.__globals__, __file__=str(work/'report_preflight.py'))
    prepare = types.FunctionType(original.__code__, scope, original.__name__, original.__defaults__,
                                 original.__closure__)
    sources = prepare(sources, enforce=config.get('publication_acceptance_mode') != 'agent')
    sources = wiring.prepare(sources, work)
    if any(not p.resolve().is_relative_to(work) for p in sources):
        raise ValueError('Compiler preflight referenced an untrusted source tree')
    return sources


def _compiler(config):
    home = config.get('java_home') or os.environ.get('JAVA_HOME')
    javac = Path(home)/'bin'/('javac.exe' if os.name == 'nt' else 'javac') if home else shutil.which('javac')
    if not javac or not Path(javac).is_absolute() or not Path(javac).is_file():
        raise ValueError('Java 21 compiler unavailable')
    return str(javac)


def _classpath(config, source_dir):
    sdk = config.get('safety_classpath_file')
    path = Path(sdk) if sdk else Path(config['workspace'])/'aicraft-functional/build/dynamic-module-classpath.txt'
    paths = safety._read(path, 1024*1024).decode('utf-8-sig').splitlines()
    if not paths:
        raise ValueError('Empty trusted Java classpath')
    for raw in paths:
        p = Path(raw)
        if (not p.is_absolute() or not p.exists() or os.pathsep in raw or '*' in raw or
                p.resolve().is_relative_to(source_dir.resolve()) or
                (p.is_dir() and source_dir.resolve().is_relative_to(p.resolve()))):
            raise ValueError('Unsafe or missing Java classpath entry')
    return os.pathsep.join(paths)


def _compile(config, source_dir, sources, work):
    classes = work/'classes'
    classes.mkdir()
    empty = work/'empty'
    empty.mkdir()
    arguments = ['--release','21','-encoding','UTF-8','-proc:none','-implicit:none',
                 '-sourcepath',str(empty),'-classpath',_classpath(config, source_dir),
                 '-d',str(classes),*[str(p) for p in sources]]
    if any(any(c in arg for c in '"\n\r\0') for arg in arguments):
        raise ValueError('Invalid compiler path')
    argfile = work/'javac.args'
    argfile.write_text('\n'.join('"'+arg.replace('\\','/')+'"' for arg in arguments), encoding='utf-8')
    # Do not let javac inherit Java agents, plugins, credentials, proxy settings,
    # model login directories, CLASSPATH or user-provided JVM arguments.
    env = {k:v for k,v in os.environ.items()
           if k.upper() in ('SYSTEMROOT','WINDIR','LANG','LC_ALL','PATH')}
    env.update(HOME=str(work), USERPROFILE=str(work), TMPDIR=str(work), TEMP=str(work), TMP=str(work))
    run = subprocess.run([_compiler(config),'-J-XX:TieredStopAtLevel=1','-J-XX:ActiveProcessorCount=2',
                          '-J-Xmx256m','-J-XX:-UsePerfData','-J-Duser.home='+str(work),
                          '-J-Djava.io.tmpdir='+str(work),'@'+str(argfile)],
                         cwd=work, env=env, stdin=subprocess.DEVNULL, stdout=subprocess.DEVNULL,
                         stderr=subprocess.DEVNULL, timeout=60, shell=False)
    if run.returncode:
        raise ValueError('Independent compilation failed with the trusted Java 21 SDK')
    output = {p.relative_to(classes).as_posix():p for p in classes.rglob('*.class')}
    if not output:
        raise ValueError('No Java classes were generated')
    wired = next((p for p in sources if p.stem == 'GeneratedVisualEntry'), None)
    if wired is not None:
        output[wiring.META] = wired.with_name('metadata.json')
    return output


def _compare(jar, expected):
    seen = set()
    total = 0
    missing = set(expected)
    with zipfile.ZipFile(io.BytesIO(jar)) as archive:
        if len(archive.infolist()) > 1024:
            raise ValueError('Too many entries in candidate JAR')
        for info in archive.infolist():
            name = info.filename
            total += info.file_size
            if (total > safety.MAX_UNPACKED or info.file_size > safety.MAX_JAR or info.flag_bits & 1
                or info.compress_type not in (zipfile.ZIP_STORED,zipfile.ZIP_DEFLATED)
                or name != info.orig_filename or stat.S_ISLNK(info.external_attr >> 16)
                or len(name)>240 or not re.fullmatch(r'[A-Za-z0-9_$.+-]+(?:/[A-Za-z0-9_$.+-]+)*',name)
                or any(part in ('.','..') for part in name.split('/')) or name.casefold() in seen):
                raise ValueError('Malformed or duplicate candidate JAR entry')
            seen.add(name.casefold())
            data = archive.read(info)
            if name in expected:
                if data != safety._read(expected[name], safety.MAX_JAR):
                    raise ValueError('Independent compilation differs from the submitted JAR')
                missing.remove(name)
            elif name.endswith('.class') or name == wiring.META:
                raise ValueError('Unexpected Java class or generated visual metadata')
            else:
                safety._resource(name,data)
    if missing:
        raise ValueError('Candidate JAR is missing compiled classes or generated visual metadata')


def verify_compilation(config, jar: bytes, source_dir: Path, reference_dir: Path):
    """Return True only for byte-identical class files and generated visual metadata.

    Invoke with the same immutable snapshot later submitted to check_candidate().
    No compiled code is ever loaded. A failure is an unconditional publication veto.
    """
    try:
        if (not isinstance(jar,bytes) or len(jar)>safety.MAX_JAR or not jar.startswith(b'PK\x03\x04')
                or jar[-22:-18] != b'PK\x05\x06' or int.from_bytes(jar[-12:-10],'little') > 1024):
            raise ValueError('Invalid candidate JAR')
        source_dir, reference_dir = Path(source_dir), Path(reference_dir)
        with tempfile.TemporaryDirectory(prefix='aicraft-recompile-') as tmp:
            work = Path(tmp).resolve()
            sources = _snapshot(source_dir,reference_dir,work)
            sources = _prepare(config,sources,work)
            expected = _compile(config,source_dir,sources,work)
            _compare(jar,expected)
        return True
    except ValueError:
        raise
    except (OSError,KeyError,TypeError,AttributeError,RuntimeError,zipfile.BadZipFile,
            EOFError,subprocess.SubprocessError,zlib.error) as exc:
        raise ValueError('Could not verify independent Java compilation') from exc
