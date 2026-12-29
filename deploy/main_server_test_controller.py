"""Input validation and controller-owned evidence, without main-world test entrypoints."""
import hashlib
import json
import os
import pathlib
import shutil
import tempfile
import threading

def save(path,data,*,file_mode=None,owner=None):
    from engineering_file_limits import encode
    encoded=encode(path,data)
    path.parent.mkdir(parents=True,exist_ok=True)
    with tempfile.NamedTemporaryFile(mode='w',encoding='utf-8',dir=path.parent,prefix=path.name+'.',delete=False) as output:
        temp=pathlib.Path(output.name);output.write(encoded)
    try:
        if path.exists():
            info=path.stat(follow_symlinks=False);os.chmod(temp,info.st_mode&0o777)
            if os.name!='nt':os.chown(temp,info.st_uid,info.st_gid)
        if file_mode is not None:os.chmod(temp,file_mode)
        if owner is not None:os.chown(temp,*owner)
        os.replace(temp,path)
    finally:
        if temp.exists():temp.unlink()


def read(path):
    try:return json.loads(path.read_text())
    except (OSError,ValueError):return {}

def quick_inputs(recipe):
    if not isinstance(recipe,list) or not 1<=len(recipe)<=12:raise ValueError('Expected 1..12 bounded input steps')
    for step in recipe:
        if (not isinstance(step,dict) or type(step.get('tick')) is not int or not 1<=step['tick']<=1000
            or type(step.get('hold_ticks')) is not int or not 1<=step['hold_ticks']<=100
            or not isinstance(step.get('keys'),list) or not step['keys']
            or any(k not in ('use','attack','jump','sneak','forward','mine') for k in step['keys'])):
            raise ValueError('Invalid bounded quick input step')
    return recipe


def accepted_production_action(report,ident,version,digest,pid):
    if any(report.get(k)!=v for k,v in {'request_id':ident,'version':version,'server_pid':pid}.items()):return False
    return any(isinstance(a,dict) and a.get('level')=='SERVER_HANDLER' and a.get('handler_acted') is True
               and a.get('jar_sha256')==digest for a in report.get('action_results',[]))


_archive_lock=threading.Lock()

def archive(folder,result):
    with _archive_lock:return _archive_locked(folder,result)

def _archive_locked(folder,result):
    import pwd
    save(folder/'result.json',result)
    if result.get('status')!='passed':return result
    if any(p.is_symlink() for p in folder.rglob('*')):raise ValueError('Symlink in test evidence')
    destination=pathlib.Path('/var/lib/aicraft-test/runs')/result['run_id']
    shutil.copytree(folder,destination)
    result.update(evidence_root=str(destination),evidence_hashes={str(p.relative_to(destination)):hashlib.sha256(p.read_bytes()).hexdigest() for p in destination.rglob('*') if p.is_file()})
    result['gameplay_report']=str(destination/'job'/('gameplay-'+result['version']+'.json'))
    index_path=pathlib.Path('/var/lib/aicraft-test/passed-index.json');index=read(index_path)
    if result.get('test_stage')=='critical':index[result['jar_sha256']+'@critical']=result
    elif result.get('environment_mode')=='server_virtual_player':index[result['jar_sha256']]=result
    else:
        index[result['jar_sha256']+'@'+result.get('graphics_mode','fabulous')]=result
        if result.get('graphics_mode','fabulous')=='fabulous':index[result['jar_sha256']]=result
    group=pwd.getpwnam('aicraft-engineer').pw_gid
    # Set reader permissions BEFORE atomic publication, including first creation.
    save(index_path,index,file_mode=0o640,owner=(0,group))
    for p in [destination]+list(destination.rglob('*')):
        os.chown(p,0,group);os.chmod(p,0o750 if p.is_dir() else 0o640)
    return result
