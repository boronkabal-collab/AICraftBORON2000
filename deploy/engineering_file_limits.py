"""Writer-side limits matching bounded Java readers. Sizes are UTF-8 bytes."""
import json
from pathlib import Path

def limit_for(path):
    path=Path(path)
    if path.name == 'fixture-plan.json' or path.parent.name == 'fixture-plans':return 1048576
    if path.parent.name in ('requests','inbox','active','test-active','responses','continuation-replies') and 'engineering' in path.parts:return 262144
    if path.name.startswith(('gameplay-','client-runtime-')) and path.suffix=='.json':return 2000000
    return None

def encode(path,value):
    text=json.dumps(value,ensure_ascii=False,indent=2)
    limit=limit_for(path)
    if limit and len(text.encode('utf-8'))>limit:
        text=json.dumps(value,ensure_ascii=False,separators=(',',':'))
        size=len(text.encode('utf-8'))
        if size>limit:
            raise ValueError(f'File size limit: {Path(path).name}: {size} UTF-8 bytes > {limit}; reduce payload or move bulky assets out of JSON')
    return text
