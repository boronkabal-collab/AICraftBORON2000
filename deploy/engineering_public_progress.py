"""Public milestone estimate. Never infer completion from elapsed time or model text."""
import json
from pathlib import Path

def read(path):
 try:
  value=json.loads(path.read_text(encoding='utf-8'))
  return value if isinstance(value,dict) else {}
 except (ValueError,OSError):return {}

def progress(job,phase,sources=None):
 if phase in ('pending','retry_pending'):return 0
 if phase=='claimed':return 5
 if phase not in ('running','processing','awaiting_game'):return None
 job=Path(job);value=10
 if (job/'quick-spec.json').is_file():value=20
 if read(job/'prd.json'):value=25
 if read(job/'concept-result.json') and read(job/'concept-result.json').get('status') not in ('failed','error'):value=max(value,35)
 if sources and any(Path(sources).glob('*.java')):value=max(value,45)
 build=read(job/'prd-build.json')
 if build.get('jar_sha256') and build.get('status') not in ('failed','error'):value=max(value,60)
 if read(job/'mechanic-variants.json').get('variants'):value=max(value,65)
 if any(read(p).get('status')=='passed' for p in job.glob('gameplay-*.json')):value=max(value,70)
 publication=read(job/'provisional-publication.json')
 if publication.get('gameplay_verified') is True:value=max(value,80)
 reports=[read(p) for p in job.glob('adapter-report-*.json')]
 digest=(publication.get('manifest') or {}).get('sha256') or build.get('jar_sha256')
 reports=[r for r in reports if digest and r.get('jar_sha256')==digest]
 if any(r.get('input_status')=='passed' for r in reports):value=max(value,85)
 if any(r.get('input_status')=='passed' and r.get('visual_status')=='passed' and r.get('status')=='passed' for r in reports):value=max(value,90)
 if publication.get('stage')=='accepted' and publication.get('gameplay_verified') is True:value=95
 return value
