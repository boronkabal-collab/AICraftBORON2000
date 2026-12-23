"""Acceptance of requested media is separate from source compilation and self-declared passed."""
import re

def expected_media(request):
    text=request.get('user_mechanic_description','')
    explicit=request.get('media_acceptance',{})
    labels=explicit.get('visible_texts',re.findall(r'\b[A-Z]{3,20}\b',text) if re.search(r'таблич|надпис|label|caption',text,re.I) else [])
    return {'visible_texts':labels,'audio':explicit.get('audio',bool(re.search(r'звук|музык|sound|audio|music',text,re.I))),
            'sequence':explicit.get('sequence',[])}

def validate_runtime_media(request,data,server_report):
    spec=expected_media(request)
    def fail(message):raise ValueError('[test] Media acceptance: '+message)
    if spec['audio']:
        audio=data.get('audio_evidence',{})
        if audio.get('loader')!='SharedModuleAudio/v1':fail('use SharedModuleAudio and attach its measured audio_evidence')
        if audio.get('error') or audio.get('stream_requests',0)<1 or audio.get('decoded_bytes',0)<=0 or audio.get('nonzero_samples',0)<=0:
            fail('audio did not decode non-silent PCM through the actual SoundManager stream')
        if audio.get('active_observed') is not True:fail('sound playback was never observed active; invoking play() is not proof')
        if not re.fullmatch('[0-9a-f]{64}',str(audio.get('asset_sha256',''))):fail('audio asset identity missing')
    if spec['sequence']:
        events=data.get('interaction_events',[]);run=data.get('run_id')
        if not run or server_report.get('interaction_run_id')!=run:fail('client/server interaction run mismatch')
        observed={e.get('event'):e for e in events if isinstance(e,dict)}
        ticks=[]
        for name in spec['sequence']:
            e=observed.get(name,{})
            if e.get('run_id')!=run or not isinstance(e.get('tick'),(int,float)):fail('missing production-path event '+name)
            ticks.append(e['tick'])
        if ticks!=sorted(ticks):fail('interaction events occurred out of order')
        if data.get('render_contract',{}).get('trigger')!='production_use_handler':fail('test must start with the real use handler on an isolated target')

def validate_text_verdict(request,verdict,frames):
    labels=expected_media(request)['visible_texts']
    if not labels:return verdict
    hashes={f['screenshot_sha256'] for f in frames or []
            if f.get('render_contract',{}).get('capture_purpose')=='production_readability'
            and f.get('render_contract',{}).get('world_scale')==[1,1,1]
            and f.get('render_contract',{}).get('trigger')=='production_use_handler'
            and f.get('render_contract',{}).get('renderer')} 
    observations=verdict.get('text_evidence',[])
    for label in labels:
        if not any(isinstance(e,dict) and e.get('text')==label and e.get('readable') is True and e.get('frame_sha256') in hashes for e in observations):
            verdict['accepted']=False
            verdict.setdefault('issues',[]).append('На игровом кадре не подтверждена читаемая надпись '+label)
            verdict.setdefault('repair_instructions',[]).append('Отрисовать точный текст '+label+' и снять читаемый кадр реального эффекта; изображение-референс не является доказательством.')
    return verdict
