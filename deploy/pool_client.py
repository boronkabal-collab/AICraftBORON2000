"""Loopback-only bridge. The generator cannot sign an artifact or deploy it directly."""
import json
from pathlib import Path
import urllib.request
import urllib.error


class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self,*args,**kwargs):
        return None


class Rejected(ValueError):
    pass


def enabled(config):
    return bool(config.get('test_environment',{}).get('isolated_pool'))


def post(config,action,payload):
    settings=config['test_environment']
    if action not in ('check','publish','run') or settings['url'].rstrip('/')!='http://127.0.0.1:18086':
        raise Rejected('Invalid test controller configuration')
    token=Path(settings['token_file']).read_text().strip()
    request=urllib.request.Request('http://127.0.0.1:18086/'+action,data=json.dumps(payload).encode(),
        headers={'Authorization':'Bearer '+token,'Content-Type':'application/json'})
    try:
        with urllib.request.build_opener(urllib.request.ProxyHandler({}),NoRedirect()).open(
                request,timeout=settings.get('timeout_seconds',1800)) as response:
            result=json.loads(response.read(2_000_000))
    except (OSError,ValueError) as error:
        raise RuntimeError('[fixture] Isolated controller unavailable') from error
    if result.get('status')=='failed' and action!='run':
        if result.get('unavailable'):
            raise RuntimeError('[fixture] Safety check unavailable. Publication withheld.')
        raise Rejected(str(result.get('error','Safety review failed'))[:750])
    if result.get('status')!={'check':'approved','publish':'queued','run':result.get('status')}[action]:
        raise Rejected('Missing controller approval')
    return result


def publish(config,manifest,name):
    return post(config,'publish',{'manifest':manifest,'name':name})
