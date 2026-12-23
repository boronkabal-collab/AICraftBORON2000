"""Cheap source checks for known report-format errors, before starting Minecraft.
This is not gameplay verification and never creates evidence or passes requirements.
"""
import re
from pathlib import Path


def prepare_report_sources(sources,enforce=True):
    sources = [Path(p) for p in sources]
    text = "\n".join(p.read_text(encoding="utf-8-sig") for p in sources)
    from engineering_fixture_integrity import validate_fixture_source
    for source in sources:
        if source.name.endswith('Fixture.java'):
            validate_fixture_source(source.read_text(encoding='utf-8-sig'))
    errors = []
    # A separately posed helmet hid a real feet-level attachment bug. Enforce the
    # canonical equipped renderer path independently of optional report formatting.
    for source in sources:
        body = source.read_text(encoding='utf-8-sig')
        if (source.name not in ('EquipmentPreview.java','TimelinePreview.java')
            and re.search(r'EquipmentSlot\.(HEAD|CHEST|LEGS|FEET)', body)
            and re.search(r'RenderPlayerEvent|RenderLayer\s*[<(]', body)
            and not re.search(r'EquipmentPreview\s*\.\s*install\s*\(', text)):
            raise ValueError('[visual preflight] Equipment renderer requires canonical EquipmentPreview.install with the actual equipped target stack; a separately positioned preview cannot verify attachment.')
    # Only reject definite literal legacy notes; computed values remain runtime-validated.
    for p in sources:
        body = p.read_text(encoding="utf-8-sig")
        if re.search(r'\.addProperty\(\s*"limitations"\s*,\s*"[^"\s][^"]*"\s*\)', body):
            errors.append(str(p) + ': nonempty string limitations; use ReportBuilder.optionalNote or missingMandatory')
        if re.search(r'FixtureSupport\.report\([^;]*,\s*"[^"\s][^"]*"\s*\)', body):
            errors.append(str(p) + ': legacy report with untyped note; migrate to beginReport/report and typed notes')
    if re.search(r'new\s+SharedRuntimeUpload\s*\(', text):
        if '"assertion_results"' not in text and 'ReportBuilder.runtime(' not in text:
            errors.append('runtime upload has no assertion_results construction; use ReportBuilder.runtime and measure')
    if errors and enforce:
        raise ValueError('[report preflight] ' + '; '.join(errors))
    # Shared helpers are canonical transitive dependencies, not files each agent
    # must discover/copy. Existing same-named helper copies are replaced as well.
    helper_names=('TimelinePreview','EquipmentPreview','QuickFixture','QuickGameplayProbe','QuickInputClient','MechanicParts','FixtureSupport','SharedTestSession',
                  'SharedClientTestSession','SharedRuntimeEvidence','SharedRuntimeUpload',
                  'SharedModelRenderer','SharedModelData','SharedVisualResources','DisplayParts')
    included=set()
    while True:
        found={name for name in helper_names if re.search(r'\b'+name+r'\b',text)}-included
        if not found:break
        for name in sorted(found):
            canonical=Path(__file__).parent/'dynamic/preview-reference'/(name+'.java')
            if canonical.exists():
                existing=next((p for p in sources if p.name==canonical.name),None)
                if existing is None or name in ('TimelinePreview','EquipmentPreview','QuickFixture','QuickGameplayProbe','QuickInputClient','MechanicParts'):
                    if existing is not None and existing.resolve()!=canonical.resolve() and existing.read_text(encoding='utf-8-sig').replace('\r','')!=canonical.read_text(encoding='utf-8-sig').replace('\r',''):
                        import warnings
                        warnings.warn('[canonical helper] '+name+' edits are NOT compiled: using '+str(canonical)+'. Change your scene/renderer arguments, not this helper copy. For a helper defect report infrastructure diagnostics.',RuntimeWarning)
                    sources=[p for p in sources if p.name!=canonical.name]+[canonical]
                    text+='\n'+canonical.read_text(encoding='utf-8-sig')
        included.update(found)
    if re.search(r'\bReportBuilder\s*\.', text):
        canonical = Path(__file__).parent / 'dynamic/preview-reference/ReportBuilder.java'
        # One canonical implementation, including when an agent copied an older helper.
        sources = [p for p in sources if p.name != 'ReportBuilder.java'] + [canonical]
    helper_text=text+'\n'+'\n'.join(p.read_text(encoding='utf-8-sig') for p in sources if p.name in ('FixtureSupport.java','SharedTestSession.java','SharedClientTestSession.java','PreviewBox.java'))
    if re.search(r'\bFixtureContext\s*\.', helper_text):
        canonical=Path(__file__).parent/'dynamic/preview-reference/FixtureContext.java'
        sources=[p for p in sources if p.name!='FixtureContext.java']+[canonical]
    return sources
