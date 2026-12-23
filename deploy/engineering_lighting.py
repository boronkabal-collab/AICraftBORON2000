"""Lighting lint for newly submitted Java visuals. No class loading or game access.

Follow calls from live render events into model helpers, keeping independent
preview, HUD and emissive passes separate. This is a quality check on a bounded
snapshot, not a Java verifier or a substitute for observing the rendered client.
"""
from collections import defaultdict, deque
from dataclasses import dataclass, field
import re


class LightingError(ValueError):
    pass


_TOKEN = re.compile(
    r'//[^\r\n]*|/\*.*?(?:\*/|\Z)|""".*?(?:"""|\Z)|"(?:[^"\\]|\\.)*"|'
    r"'(?:[^'\\]|\\.)*'|[\w$]+|::|->|\S", re.S)
_LIVE = {'RenderHandEvent', 'RenderArmEvent', 'RenderPlayerEvent', 'RenderLivingEvent',
         'RenderLevelStageEvent', 'RenderItemInFrameEvent', 'RenderBlockScreenEffectEvent'}
_LAYERS = {'renderArmWithItem', 'renderByItem', 'renderHand', 'renderFirstPerson',
           'renderThirdPerson', 'renderItemInHand', 'renderBody', 'renderWorld'}
_PREVIEW = {'TimelinePreview', 'EquipmentPreview', 'OwnerVisualCapture'}
_CONTROL = {'for', 'if', 'while', 'switch', 'synchronized', 'catch', 'try'}
_PASS = re.compile(r'^(?:draw|render)?(?:preview|gui|hud|glow|emissive|aura|beam|trail|spark|accent|'
                   r'lightning|particle|halo|vfx|fx|effect|rune|ray|flash|flame|laser|outline)', re.I)
_SOLID = re.compile(r'body|model|armor|hand|box|blade|handle|shell|casing|housing|frame|base', re.I)
_LIT = {'entityCutout', 'entityCutoutNoCull', 'entitySolid', 'entityTranslucent',
        'entityTranslucentCull', 'armorCutoutNoCull', 'itemEntityTranslucentCull'}
_UNLIT = {'debugQuads', 'debugTriangleFan', 'entityTranslucentEmissive',
          'entityTranslucentEmissiveNoOutline', 'getPositionColorShader', 'eyes'}
_HINTS = {
    'full': 'Fixed FULL_BRIGHT on a model. Forward event.getPackedLight(), layer light or LevelRenderer.getLightColor at the object. Keep glow separate.',
    'unlit': 'Unlit model pass. Use a lightmapped RenderType, UVs, overlay, setLight and face normals. Separate glow and preview passes.',
    'normal': 'Textured model vertices need setNormal with the transformed face normal.',
    'light': 'Textured model vertices need setLight with Minecraft packed light.',
}


@dataclass(eq=False)
class _Method:
    file: str
    name: str
    start: int
    end: int
    live: bool = False
    separate: bool = False
    calls: set = field(default_factory=set)
    findings: list = field(default_factory=list)
    words: set = field(default_factory=set)
    aliases: set = field(default_factory=set)
    params: tuple = ()
    arity: int = -1
    vertex: int = 0
    stage: bool = False


def _lex(text):
    text = re.sub(r'\\u+([0-9a-fA-F]{4})', lambda m: chr(int(m[1], 16)), text)
    words, lines, pairs, opens = [''], [1], {}, []
    line, last = 1, 0
    for token in _TOKEN.finditer(text):
        s = token.group()
        line += text.count('\n', last, token.start())
        last = token.end()
        if not s.startswith(('//', '/*')):
            i = len(words)
            if s in ('{', '(', '['):
                opens.append(i)
            elif s in ('}', ')', ']') and opens:
                j = opens.pop()
                pairs[i] = j
                pairs[j] = i
            words.append('literal' if s.startswith(('"', "'")) else s)
            lines.append(line)
        line += s.count('\n')
    words.extend(['', '', ''])
    lines.extend([line] * 3)
    return words, lines, pairs


def _args(words, pairs, index):
    """Split at top-level commas only. Limit examination of unusually large calls."""
    end = pairs.get(index, index)
    i = start = index + 1
    args = []
    while i < end and len(args) < 64:
        if words[i] == ',':
            args.append(words[start:min(i, start + 80)])
            start = i + 1
        i = max(i, pairs.get(i, i)) + 1
    if start < end:
        args.append(words[start:min(end, start + 80)])
    return args


def _full(tokens, aliases):
    if not tokens or '?' in tokens:
        return False
    value = ''.join(tokens).replace('_', '')
    while value.startswith('(') and value.endswith(')'):
        value = value[1:-1]
    return (value.lower().rstrip('l') in ('15728880', '0xf000f0', '0x00f000f0')
            or value.split('.')[-1] == 'FULLBRIGHT' or
            value.endswith('LightTexture.pack(15,15)') or
            (len(tokens) == 1 and tokens[0] in aliases))


def _source(file, text):
    words, lines, pairs = _lex(text)
    methods = [_Method(file, '<init>', 1, lines[-1])]
    scopes = [(len(words), methods[0])]
    for i in range(1, len(words) - 3):
        while scopes[-1][0] <= i:
            scopes.pop()
        m = scopes[-1][1]
        w = words[i]
        prev = words[i-1]
        if w == '(' and i in pairs and prev not in _CONTROL:
            end = pairs[i]
            body = end + 1
            if words[body] == 'throws':
                while body < end + 80 and words[body] and words[body] != '{':
                    body += 1
            preview = prev == 'install' and i > 3 and words[i-3] in _PREVIEW
            callback = prev == 'listen' or preview
            declaration = words[body] == '{' and body in pairs and i > 2 and words[i-2] != 'new'
            if callback or declaration:
                stop = end if callback else pairs[body]
                signature = set(words[i:min(end, i+100)])
                mode = bool(_LIVE & signature) or prev in _LAYERS or (
                    prev == 'render' and 'PoseStack' in signature and 'MultiBufferSource' in signature)
                separate = (preview or (m.separate and not callback) or
                            (prev == 'listen' and not mode) or
                            bool(_PASS.match(prev) and not _SOLID.search(prev)))
                args = [] if callback else _args(words, pairs, i)
                lights = tuple(j for j, a in enumerate(args)
                    if a and a[-1].lower() in ('light', 'packedlight', 'uv2', 'lightmap'))
                new = _Method(file, prev, lines[i], lines[stop], mode, separate, params=lights,
                              arity=len(args), stage='RenderLevelStageEvent' in signature)
                if not callback and not mode and not separate and prev.startswith(('render', 'draw')):
                    new.live = bool({'PoseStack', 'MultiBufferSource'} <= signature and
                                    _SOLID.search(prev))
                methods.append(new)
                scopes.append((stop, new))
                continue
        if w == '{' and i in pairs and any(
                words[j] in _PREVIEW and words[j+1:j+3] == ['.', 'Scene']
                for j in range(max(1, i-10), i)):
            scene = _Method(file, '<scene>', lines[i], lines[pairs[i]], separate=True)
            methods.append(scene)
            scopes.append((pairs[i], scene))
            continue
        m.words.add(w)
        if w == '=' and words[i+1] != '=' and prev.isidentifier():
            end = i + 1
            while end < i + 24 and words[end] and words[end] not in (';', ',', '}'):
                end = max(end, pairs.get(end, end)) + 1
            if end < i + 24 and _full(words[i+1:end], m.aliases):
                m.aliases.add(prev)
        if prev == '::':
            m.calls.add((w, -1, (), lines[i]))
        if words[i+1] != '(' or i+1 not in pairs or w in _CONTROL or w in ('listen', 'install'):
            continue
        if words[pairs[i+1]+1] in ('{', 'throws') and prev != 'new':
            continue
        args = _args(words, pairs, i+1)
        fixed = tuple(j for j, a in enumerate(args) if _full(a, m.aliases))
        m.calls.add((w, len(args), fixed, lines[i]))
        if w == 'addVertex':
            m.vertex = lines[i]
        if w in _UNLIT and '?' not in words[max(0,i-8):i]:
            m.findings.append((lines[i], 'unlit'))
        if ((w == 'setLight' and 0 in fixed) or
            (w == 'setUv2' and args == [['240'], ['240']]) or
            (w == 'renderSingleBlock' and 3 in fixed) or
            (w == 'renderStatic' and fixed and not any('GUI' in a for a in args)) or
            (w in ('renderToBuffer', 'renderInModelSpace') and 2 in fixed)):
            m.findings.append((lines[i], 'full'))
    return methods


def _fail(m, line, issue):
    raise LightingError(f'[lighting] {m.file}:{line or m.start} {_HINTS[issue]}')


def check_lighting(sources, jar=None):
    """Run on job sources, optionally with the exact safety-inspected JAR."""
    methods = []
    files = defaultdict(list)
    names = defaultdict(list)
    for file, raw in sources.items():
        text = raw.decode('utf-8-sig') if isinstance(raw, bytes) else raw
        if not re.search(r'Render|render|[Ll]ight|Vertex|PoseStack|[Bb]uffer|\.setUv2', text):
            continue
        for m in _source(file, text):
            methods.append(m)
            files[file].append(m)
            names[m.name].append(m)
    pending = deque((m, m.stage) for m in methods if m.live and not m.separate)
    reached = set()
    visited = set()
    targets = {}
    while pending:
        m, world_effect = pending.popleft()
        if (m, world_effect) in visited or m.separate:
            continue
        visited.add((m, world_effect))
        # A world-space trajectory pass can obtain a colour-only buffer and
        # delegate all geometry to glow/beam methods. A held model cannot.
        effect_only = (world_effect and not m.vertex and not _SOLID.search(m.name)
                and any(_PASS.match(c[0]) for c in m.calls)
                and not any(_SOLID.search(c[0]) or c[0] in ('renderSingleBlock', 'renderStatic')
                            for c in m.calls))
        if not effect_only:
            reached.add(m)
        for line, issue in m.findings:
            if not (effect_only and issue == 'unlit'):
                _fail(m, line, issue)
        if m.vertex and m.words & _LIT and 'setUv' in m.words:
            if not m.words.intersection(('setLight', 'setUv2')):
                _fail(m, m.vertex, 'light')
            if 'setNormal' not in m.words:
                _fail(m, m.vertex, 'normal')
        for name, arity, fixed, line in sorted(m.calls):
            key = (name, arity, world_effect)
            if key not in targets:
                options = [dst for dst in names.get(name, ()) if not dst.separate and
                           (arity < 0 or arity == dst.arity)]
                targets[key] = {n for dst in options for n in dst.params}
                pending.extend((dst, world_effect) for dst in options)
            if targets[key].intersection(fixed):
                _fail(m, line, 'full')
    if jar is not None:
        from lighting_bytecode import inspect_lights
        for file, name, line, issue in inspect_lights(jar):
            matches = [m for m in files.get(file, ()) if m.start <= line <= m.end]
            # A lambda and its parent can share a source line. Prefer the
            # innermost matching callback, or use the declared method name.
            if name.startswith('lambda$') and matches:
                matches = matches[-1:]
            else:
                matches = [m for m in (matches or files.get(file, ())) if m.name == name]
            for m in matches:
                if m in reached:
                    _fail(m, line, issue)
