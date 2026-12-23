"""Compile/publish Java 21 plugins for the live engineering-module API. No AI calls."""
from pathlib import Path
import hashlib,json,os,re,subprocess,time,uuid,zipfile,shutil
ROOT=Path(__file__).resolve().parents[1]
PROJECT=ROOT/'aicraft-functional'
JAVA_HOME=Path(os.environ.get('JAVA_HOME') or Path(shutil.which('javac') or '/usr/lib/jvm/java-21-openjdk-amd64/bin/javac').resolve().parent.parent)

def atomic(path,data):
    from engineering_file_limits import limit_for, encode
    if limit_for(path) is not None:
        data=encode(path,json.loads(data)).encode("utf-8")
    path.parent.mkdir(parents=True,exist_ok=True)
    temp=path.with_name(path.name+'.'+uuid.uuid4().hex+'.tmp')
    temp.write_bytes(data);os.replace(temp,path)

def target(request):
    return request.get('target_key') or ('generated:'+request['generated_item_id'] if request.get('generated_item_id') else 'item:'+request['item_registry_id'])

def prepare_classpath():
    if os.name!='nt':
        sdk=PROJECT/'build/dynamic-module-classpath.txt'
        if sdk.exists() and all(Path(p).exists() for p in sdk.read_text().splitlines()):return
        raise RuntimeError('Portable server compile SDK is missing; run the installer or writeDynamicModuleClasspath')
    env=os.environ.copy();env['GRADLE_USER_HOME']=str(ROOT/'.gradle-cache');env['JAVA_HOME']=str(JAVA_HOME)
    log=ROOT/'build/dynamic-classpath-build.log';log.parent.mkdir(exist_ok=True)
    with log.open('wb') as output:
        result=subprocess.run(['cmd.exe','/d','/c',str(PROJECT/'gradlew.bat'),'-p',str(PROJECT),'writeDynamicModuleClasspath','--offline','--console=plain'],cwd=ROOT,env=env,stdout=output,stderr=subprocess.STDOUT,creationflags=subprocess.CREATE_NO_WINDOW)
    if result.returncode:raise RuntimeError('Classpath preparation failed: '+str(log))

def compile_jar(sources,entry,version,prepare=True,resources=None,require_entry=True):
    if not re.fullmatch(r'aicraft\.dynamic\.[A-Za-z_$][A-Za-z0-9_$.]*',entry):raise ValueError('Entry class must be in aicraft.dynamic package')
    expanded=[]
    for source in map(Path,sources):
        if source.is_dir():
            children=sorted(p for p in source.glob('*.java') if p.is_file() and not p.is_symlink())
            if not children:raise ValueError('No Java source files in '+str(source))
            expanded.extend(children)
        else:expanded.append(source)
    sources=list(dict.fromkeys(expanded))
    from report_preflight import prepare_report_sources
    config_path=ROOT/'deploy/cloud_engineering_config.json'
    mode=json.loads(config_path.read_text(encoding='utf-8')).get('publication_acceptance_mode') if config_path.exists() else None
    sources=prepare_report_sources(sources,enforce=mode!='agent')
    from engineering_visual_wiring import prepare as wire_visual
    sources=wire_visual(sources,ROOT)
    if prepare:prepare_classpath()
    paths=(PROJECT/'build/dynamic-module-classpath.txt').read_text(encoding='utf-8').splitlines()
    if not paths or any(not Path(p).exists() for p in paths):raise RuntimeError('Mapped compile classpath is unavailable; run writeDynamicModuleClasspath')
    # Content-addressed cache: repeated checks/publications use identical bytes.
    # SDK/JDK changes and canonical helper changes invalidate the key as well.
    fingerprint=hashlib.sha256()
    def add(label,content):
        fingerprint.update(label.encode()+b'\0'+len(content).to_bytes(8,'big')+content)
    add('compiler-policy',b'java21-tier1-cpu2-v2')
    add('entry',(entry+str(require_entry)).encode())
    compiler=JAVA_HOME/('bin/javac.exe' if os.name=='nt' else 'bin/javac')
    for path in [compiler,*map(Path,paths)]:
        info=path.stat();add(str(path.resolve()),str((info.st_size,info.st_mtime_ns)).encode())
        if path.is_dir():
            for child in sorted(path.rglob('*.class')):
                stat=child.stat();add(str(child),str((stat.st_size,stat.st_mtime_ns)).encode())
    for path in sorted(map(Path,sources),key=str):add(str(path.resolve()),path.read_bytes())
    if resources:
        resource_root=Path(resources).resolve()
        for path in sorted(resource_root.rglob('*')):
            if path.is_file() and not path.is_symlink() and resource_root in path.resolve().parents:
                add('resource/'+path.relative_to(resource_root).as_posix(),path.read_bytes())
    cache=ROOT/'build/dynamic-modules/cache'/fingerprint.hexdigest()/'module.jar'
    checksum=cache.with_suffix('.sha256')
    if cache.is_file() and checksum.is_file() and hashlib.sha256(cache.read_bytes()).hexdigest()==checksum.read_text():return cache
    work=ROOT/'build/dynamic-modules'/uuid.uuid4().hex;classes=work/'classes';classes.mkdir(parents=True)
    empty=work/'empty';empty.mkdir()
    arguments=['--release','21','-encoding','UTF-8','-proc:none','-implicit:none','-sourcepath',str(empty),'-classpath',os.pathsep.join(paths),'-d',str(classes)]
    arguments += [str(Path(p).resolve()) for p in sources]
    if any(any(c in arg for c in '"\n\r\0') for arg in arguments):
        raise ValueError('Unsafe compiler path')
    def quote(value):return '"'+value.replace('\\','/').replace('"','\\"')+'"'
    argfile=work/'javac.args';argfile.write_text('\n'.join(quote(a) for a in arguments),encoding='utf-8')
    log=work/'javac.log'
    if sources:
      with log.open('wb') as output:
        result=subprocess.run([str(JAVA_HOME/('bin/javac.exe' if os.name=='nt' else 'bin/javac')),'-J-XX:TieredStopAtLevel=1','-J-XX:ActiveProcessorCount=2','-J-Xmx256m','@'+str(argfile)],
                              env={k:v for k,v in os.environ.items() if k.upper() in {'PATH','SYSTEMROOT','WINDIR','LANG','LC_ALL','TEMP','TMP','TMPDIR'}},
                              timeout=75,stdin=subprocess.DEVNULL,stdout=output,stderr=subprocess.STDOUT,creationflags=subprocess.CREATE_NO_WINDOW if os.name=='nt' else 0)
    if sources and result.returncode:raise RuntimeError(log.read_text(encoding='utf-8',errors='replace'))
    jar=work/'module.jar'
    with zipfile.ZipFile(jar,'w',zipfile.ZIP_DEFLATED) as archive:
        for path in sorted(classes.rglob('*.class')):archive.write(path,path.relative_to(classes).as_posix())
        if (classes/'aicraft/dynamic/GeneratedVisualEntry.class').exists():
            from engineering_visual_wiring import META,ENTRY
            wired=next(p for p in sources if Path(p).stem=='GeneratedVisualEntry')
            archive.writestr(META,Path(wired).with_name('metadata.json').read_bytes())
        if resources:
            resource_root=Path(resources).resolve()
            for path in sorted(resource_root.rglob('*')):
                if path.is_file() and not path.is_symlink() and resource_root in path.resolve().parents:
                    archive.write(path,path.relative_to(resource_root).as_posix())
    with zipfile.ZipFile(jar) as archive:
        if require_entry and entry.replace('.','/')+'.class' not in archive.namelist():raise ValueError('Missing module entry class: '+entry+'. Implement this class before integration compile_check/publication.')
    if jar.stat().st_size>4194304:raise ValueError('Module with assets exceeds 4 MiB')
    atomic(cache,jar.read_bytes());atomic(checksum,hashlib.sha256(jar.read_bytes()).hexdigest().encode())
    return cache

def check_new_visuals(config,request_id,sha,version):
    """Early feedback before reserving a variant. The controller checks again."""
    from engineering_lighting import check_lighting, LightingError
    sources={}
    remaining=512*1024
    folder=ROOT/'deploy/dynamic'/request_id
    for path in sorted(folder.glob('*.java')):
        if path.is_symlink() or not path.is_file() or len(sources)>=128:
            raise ValueError('Invalid Java snapshot')
        with path.open('rb') as stream:
            contents=stream.read(remaining+1)
        remaining-=len(contents)
        if remaining<0:raise ValueError('Oversized Java snapshot')
        sources[path.name]=contents
    try:
        check_lighting(sources)
    except LightingError as exc:
        if config.get('state_directory'):
            diagnostic=dict(request_id=request_id,jar_sha256=sha,version=version,
                            error=str(exc),status='failed',stage='lighting')
            atomic(Path(config['state_directory'])/'jobs'/request_id/'last-test-diagnostic.json',
                   json.dumps(diagnostic).encode('utf-8'))
        raise



class ReleaseError(RuntimeError):
    """Publication was requested. Do not retry until receipt state is reconciled."""


def same_version(result, manifest):
    return all(result.get(field)==manifest[field] for field in ('request_id','target_key','version','sha256'))


def publish(config, request_path, jar, entry, client_entry, version, approved_hash):
    """Always test the exact candidate, then request signed publication and confirm it."""
    import pool_client
    import engineering_safety as safety
    from engineering_stop import require_running
    from engineering_acceptance import effective_report, validate_coverage
    from engineering_prd import check_criteria
    from engineering_test_contract import require_ready
    from engineering_variant_budget import reserve
    from main_server_test_controller import accepted_production_action
    from engineering_visual_wiring import select
    if not pool_client.enabled(config):
        raise ValueError('Isolated controller required')
    root=Path(config['world'])/'aicraft/engineering'
    path=Path(request_path)
    req=json.loads(safety._read(path,262144))
    ident=req['request_id']
    if (safety.inspect_request(req)['request_sha256'] != approved_hash or
            path.resolve()!=root/'requests'/(ident+'.json') or req['status']!='processing'):
        raise ValueError('Request changed after safety review')
    require_running(root,req)
    job=Path(config['state_directory'])/'jobs'/ident
    require_ready(job,req)
    key=req['target_key']
    client_entry=select(jar,client_entry)
    with zipfile.ZipFile(jar) as archive:
        for name in (entry,client_entry):
            if name and name.replace('.','/')+'.class' not in archive.namelist():
                raise ValueError('Missing entry class '+name)
    sha=hashlib.sha256(safety._read(jar,safety.MAX_JAR)).hexdigest()
    check_new_visuals(config,ident,sha,version)
    reserve(job,jar,version,sources=ROOT/'deploy/dynamic'/ident)
    manifest=dict(api_version=1,request_id=ident,target_key=key,
                  module_id=hashlib.sha256(key.encode()).hexdigest()[:24],version=version,
                  action='load',jar=sha+'.jar',sha256=sha,entry_class=entry)
    if client_entry:
        manifest['client_entry_class']=client_entry
    data=dict(request_id=ident,version=version,jar_path=str(jar),jar_sha256=sha,
              entry=entry,client_entry=client_entry,test_stage='full')
    outcome=pool_client.post(config,'run',data)
    if outcome.get('status')!='passed':
        diagnostic={k:outcome.get(k) for k in ('run_id','pool_failure','pool_node','error','unavailable')}
        atomic(job/'last-test-diagnostic.json',json.dumps({**data,**diagnostic}).encode())
        if outcome.get('unavailable') or outcome.get('pool_failure')=='infrastructure':
            raise RuntimeError('Test infrastructure unavailable')
        raise ValueError('Isolated test rejected: '+str(outcome.get('error','unknown'))[:1600])
    report_path=job/('gameplay-'+version+'.json')
    pid=outcome.get('server_pid')
    if (outcome.get('request_id')!=ident or outcome.get('version')!=version
            or outcome.get('jar_sha256')!=sha or outcome.get('isolation_policy')!='node-pair-v1'
            or outcome.get('production_action_observed') is not True or outcome.get('test_stage')!='full'
            or outcome.get('environment_mode')!='server_virtual_player' or not pid):
        raise RuntimeError('Missing isolated test evidence')
    report=json.loads(safety._read(report_path,2_000_000))
    if (report.get('status')!='passed' or report.get('target_key')!=key or
            not accepted_production_action(report,ident,version,sha,pid)):
        raise RuntimeError('Gameplay result does not match the candidate')
    # Check the measured values again against the worker's own frozen plan.
    # The isolated server cannot verify framebuffer or client input.
    effective=effective_report(req,report,job)
    validate_coverage(req,effective,job,dict(manifest,server_pid=pid),structural_only=True)
    check_criteria(job,req,effective,structural_only=True)
    require_running(root,req)
    if safety.inspect_request(json.loads(safety._read(path,262144)))!=safety.inspect_request(req):
        raise RuntimeError('Request changed during testing')
    if hashlib.sha256(safety._read(jar,safety.MAX_JAR)).hexdigest()!=sha:
        raise RuntimeError('JAR changed during testing')
    name=uuid.uuid4().hex+'.json'
    receipt=root/'responses'/name
    marker=root/'active'/(hashlib.sha256(key.encode()).hexdigest()[:32]+'.json')
    record=dict(receipt_path=str(receipt),gameplay_report=str(report_path),manifest=manifest,
                run_id=outcome['run_id'],gameplay_verified=True,
                source_sha256=safety._digest(safety._sources(ROOT/'deploy/dynamic'/ident)))
    atomic(job/'publication.json',json.dumps(record).encode())
    try:
        # The controller revalidates the submitted sources, digest and successful grant.
        pool_client.publish(config,manifest,name)
        deadline=time.monotonic()+45
        while not receipt.exists() and time.monotonic()<deadline:
            time.sleep(.25)
        loaded=json.loads(safety._read(receipt,262144))
        active=json.loads(safety._read(marker,262144))
        if (loaded.get('status')!='loaded' or not same_version(loaded,manifest)
                or active.get('disabled') or not same_version(active,manifest)):
            raise ReleaseError('No matching loaded and active release')
    except (ValueError,OSError) as exc:
        raise ReleaseError('Unable to verify live publication') from exc
    return record
