"""Deterministic limits on what a sequence can prove, independent of vision verdicts."""
import json, math

def issues(frames):
    groups={};errors=[]
    for frame in frames:
        groups.setdefault(frame.get('scenario_id','default'),[]).append(frame)
    for scenario, group in groups.items():
        if len(group)<2:continue
        cameras=[]
        for frame in group:
            camera=frame.get('camera')
            if not isinstance(camera,dict) or any(
                not isinstance(camera.get(key),list) or len(camera[key])!=16 or
                any(type(x) not in (int,float) or not math.isfinite(x) for x in camera[key])
                for key in ('view_matrix','projection_matrix')):
                errors.append(f'{scenario}: missing actual finite camera view/projection matrices')
            else:cameras.append(json.dumps(camera,sort_keys=True))
            state=frame.get('effect_state')
            if not isinstance(state,dict) or not state:
                errors.append(f'{scenario}: missing measured effect_state for '+str(frame.get('phase')))
        if len(set(cameras))>1:errors.append(f'{scenario}: camera changed between phases; use one fixed camera for the whole scenario')
        for before,after in zip(group,group[1:]):
            if after.get('elapsed_ticks')==before.get('elapsed_ticks'):continue
            if before.get('screenshot_sha256')==after.get('screenshot_sha256'):
                errors.append(f'{scenario}: identical world screenshots at distinct times cannot demonstrate motion; '+str(before.get('phase'))+' -> '+str(after.get('phase')))
            if before.get('effect_state') and before.get('effect_state')==after.get('effect_state'):
                errors.append(f'{scenario}: unchanged measured effect_state cannot demonstrate progression')
    return list(dict.fromkeys(errors))
