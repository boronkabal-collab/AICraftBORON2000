"""Persistent per-request cap on distinct gameplay candidates (not compiler fixes)."""
import hashlib,json,zipfile,re
from pathlib import Path

LIMIT=5

def _read(job):
    path=job/'mechanic-variants.json'
    if path.exists():return json.loads(path.read_text())
    # Include already tested historical versions when introducing the policy.
    versions=[]
    for p in sorted(job.glob('gameplay-*.json'),key=lambda p:p.stat().st_mtime):
        try:
            value=json.loads(p.read_text());v=value.get('version')
            if v and v not in versions:versions.append(v)
        except (ValueError,OSError):pass
    return {'limit':LIMIT,'variants':[{'version':v,'legacy':True} for v in versions]}

def status(job):
    data=_read(Path(job));used=len(data['variants'])
    limit=data.get('limit',LIMIT)
    return {'limit':limit,'used':used,'remaining':max(0,limit-used),
            'instruction':f'At most {limit} total candidates authorized, including explicit player continuations. No implicit budget reset on retry.'}

def implementation_fingerprint(sources,version):
    """Fixture-prefixed code is separate from the production implementation budget."""
    root=Path(sources);parts=[]
    for p in sorted(root.rglob('*')):
        if not p.is_file():continue
        name=p.relative_to(root).as_posix()
        if p.suffix=='.java':
            if re.search(r'(?:Fixture|Test|Probe)(?:Client)?[.]java$',p.name):continue
            text=p.read_text(encoding='utf-8')
            # Mask literals/comments for brace matching, keeping exact positions.
            mask=re.sub(r'"(?:\\.|[^"\\])*"|\'(?:\\.|[^\'\\])*\'|//[^\n]*|/\*[\s\S]*?\*/',lambda m:' '*len(m[0]),text)
            pattern=r'(?m)^[ \t]*(?:(?:public|private|protected|static|final|synchronized)\s+)*[\w.$<>\[\],?]+\s+(?:fixture\w*|test\w*|selfTest)\s*\('
            cuts=[]
            for m in re.finditer(pattern,mask):
                start=mask.find('{',m.end());semi=mask.find(';',m.end())
                if start<0 or 0<=semi<start:continue
                depth=1;end=start+1
                while end<len(mask) and depth:
                    depth+=(mask[end]=='{')-(mask[end]=='}');end+=1
                if depth==0:cuts.append((m.start(),end))
            for a,b in reversed(cuts):text=text[:a]+text[b:]
            text=re.sub(r'"(?:\\.|[^"\\])*"|//[^\n]*|/\*[\s\S]*?\*/',lambda m:'' if m[0].startswith(('//','/*')) else m[0],text)
            text=text.replace('"'+version+'"','"<publication-version>"')
            text=re.sub(r'\s+',' ',text).strip()
            if text:parts.append((name,hashlib.sha256(text.encode()).hexdigest()))
        elif 'resources' in p.parts:
            parts.append((name,hashlib.sha256(p.read_bytes()).hexdigest()))
    return hashlib.sha256(json.dumps(parts,sort_keys=True).encode()).hexdigest() if parts else None


def reserve(job,jar,version,sources=None):
    from engineering_agent import exclusive,atomic_json
    job=Path(job);job.mkdir(parents=True,exist_ok=True)
    # ZIP timestamps do not make unchanged compiled content a new candidate.
    digest=hashlib.sha256()
    try:
        with zipfile.ZipFile(jar) as archive:
            for name in sorted(archive.namelist()):
                content=archive.read(name);digest.update(name.encode());digest.update(b'\0');digest.update(hashlib.sha256(content).digest())
    except zipfile.BadZipFile:
        digest.update(Path(jar).read_bytes()) # The downstream artifact gate still rejects invalid JARs.
    fingerprint=implementation_fingerprint(sources,version) if sources else None
    fingerprint=fingerprint or digest.hexdigest()
    with exclusive(job/'mechanic-variants.lock'):
        data=_read(job);rows=data['variants']
        for row in rows:
            if row.get('fingerprint')==fingerprint:
                return {**status(job),'current':rows.index(row)+1}
            if row.get('legacy') and row['version']==version and not row.get('fingerprint'):
                row['fingerprint']=fingerprint;atomic_json(job/'mechanic-variants.json',data)
                return {**status(job),'current':rows.index(row)+1}
        if len(rows)>=data.get('limit',LIMIT):raise ValueError('[variant_limit] Five mechanic variants exhausted; preserve the last working draft and stop. No sixth implementation is permitted.')
        rows.append({'version':version,'fingerprint':fingerprint})
        atomic_json(job/'mechanic-variants.json',data)
        return {**status(job),'current':len(rows)}
