"""Wire detached visual producers without modifying canonical input helpers.

Only the two documented producer forms are inferred. Unsupported forms fail at
compile time instead of silently waiting for screenshots that cannot arrive.
This registers scenes; it never creates visual evidence or approves a picture.
"""
import hashlib
import json
import re
import zipfile
import os
import uuid
from pathlib import Path

ENTRY = 'aicraft.dynamic.GeneratedVisualEntry'
META = 'META-INF/aicraft-visual-entry.json'
HELPERS = {'TimelinePreview', 'EquipmentPreview', 'OwnerVisualCapture', 'QuickInputClient'}


def atomic_text(path, text):
    if path.exists() and path.read_text(encoding='utf-8') == text:
        return
    temp = path.with_name(path.name+'.'+uuid.uuid4().hex+'.tmp')
    temp.write_text(text, encoding='utf-8')
    try:
        os.replace(temp, path)
    except PermissionError:
        # Windows may prevent replacement while another compiler reads the
        # immutable, already identical content-addressed file.
        if not path.exists() or path.read_text(encoding='utf-8') != text:
            raise
    finally:
        temp.unlink(missing_ok=True)


def prepare(sources, root):
    providers = []
    for path in map(Path, sources):
        if path.stem == 'GeneratedVisualEntry':
            raise ValueError('[visual wiring] GeneratedVisualEntry is reserved for the compiler')
        if path.stem in HELPERS:
            continue
        body = path.read_text(encoding='utf-8-sig')
        body = re.sub(r'/\*.*?\*/|//[^\n]*', '', body, flags=re.S)
        if not re.search(r'\b(?:TimelinePreview|EquipmentPreview|OwnerVisualCapture)\s*\.\s*install\s*\(', body):
            continue
        name = path.stem
        if not re.search(r'\bpackage\s+aicraft\.dynamic\s*;', body):
            raise ValueError('[visual wiring] Scene producer must be in aicraft.dynamic: '+name)
        if re.search(r'\bclass\s+'+re.escape(name)+r'\b[^\{]*\bimplements\s+[^\{]*\bDynamicClientMechanic\b', body):
            call = 'new '+name+'().onLoad(scope);'
        elif re.search(r'\bstatic\s+void\s+install\s*\(\s*(?:final\s+)?ClientModuleScope\s+\w+\s*\)', body):
            call = name+'.install(scope);'
        else:
            raise ValueError('[visual wiring] '+name+' must implement DynamicClientMechanic.onLoad or expose static void install(ClientModuleScope). Do not put scene installation in QuickInputClient.')
        providers.append((name, call))
    if not providers:
        return list(sources)
    providers = sorted(set(providers))
    # Multiple arbitrary producers can double-register the same capture. Require
    # a single scene entry to compose several views deliberately.
    if len(providers) != 1:
        raise ValueError('[visual wiring] Use one scene entry to register all views; found '+', '.join(p[0] for p in providers))
    input_call = 'new QuickInputClient().onLoad(scope);' if any(Path(p).stem == 'QuickInputClient' for p in sources) else ''
    name, call = providers[0]
    lifecycle = ''
    field = ''
    if call.startswith('new '):
        field = 'private final '+name+' delegate = new '+name+'();\n'
        call = 'delegate.onLoad(scope);'
        lifecycle = ('public void onUnload() throws Exception {delegate.onUnload();}\n'
                     'public void onServerMessage(String channel,com.google.gson.JsonObject data) throws Exception {delegate.onServerMessage(channel,data);}\n')
    code = ('package aicraft.dynamic;\nimport com.watermelon0117.aicraft.dynamic.client.*;\n'
            'public final class GeneratedVisualEntry implements DynamicClientMechanic {\n'
            +field+' public void onLoad(ClientModuleScope scope) throws Exception {\n'+input_call+'\n'+call+'\n }\n'+lifecycle+'}\n')
    folder = Path(root)/'build/visual-wiring'/hashlib.sha256(code.encode()).hexdigest()
    folder.mkdir(parents=True, exist_ok=True)
    path = folder/'GeneratedVisualEntry.java'
    atomic_text(path, code)
    atomic_text(folder/'metadata.json',json.dumps({'entry':ENTRY,'provider':'aicraft.dynamic.'+name}))
    return list(sources)+[path]


def select(jar, requested):
    with zipfile.ZipFile(jar) as archive:
        if META not in archive.namelist():
            return requested
        metadata = json.loads(archive.read(META))
        if requested in (None, '', 'aicraft.dynamic.QuickInputClient', metadata.get('provider')):
            return metadata['entry']
        # A supplied production client stays authoritative: replacing it could
        # disable real rendering or input. It must register its own scene.
        return requested
