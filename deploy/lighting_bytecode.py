"""Find direct lighting arguments in a safety-screened JAR, without loading classes.

The caller decides whether a finding belongs to gameplay, a preview, or an effect.
Only adjacent producers in one basic block count. In particular neither arm of a
conditional such as glow ? FULL_BRIGHT : packedLight proves unconditional glow.
"""
import bisect
import io
import struct
import zipfile

from engineering_safety import _ClassReader, SafetyError


_FULL = 0xF000F0
_DYNAMIC = object()

# JVM instruction sizes including opcode. Switches and wide are variable length.
_SIZE = [1] * 202
for _op in (16, 18, *range(21, 26), *range(54, 59), 169, 188):
    _SIZE[_op] = 2
for _op in (17, 19, 20, 132, *range(153, 169), *range(178, 185), 187, 189, 192, 193, 198, 199):
    _SIZE[_op] = 3
_SIZE[197] = 4
_SIZE[185] = _SIZE[186] = _SIZE[200] = _SIZE[201] = 5


def _instructions(code):
    offsets, targets = [], set()
    pc = 0
    while pc < len(code):
        offsets.append(pc)
        op = code[pc]
        size = _SIZE[op]
        if 153 <= op <= 168 or 198 <= op <= 201:
            targets.add(pc + int.from_bytes(code[pc+1:pc+size], 'big', signed=True))
        elif op == 196:  # wide, including wide iinc
            size = 6 if code[pc+1] == 132 else 4
        elif op in (170, 171):  # tableswitch / lookupswitch
            start = (pc + 4) & ~3
            default, n = struct.unpack_from('>ii', code, start)
            targets.add(pc + default)
            if op == 170:
                n = struct.unpack_from('>i', code, start + 8)[0] - n + 1
            end = start + (12 + 4*n if op == 170 else 8 + 8*n)
            if n < 0 or end > len(code):
                raise SafetyError('Invalid Java switch table')
            for pos in range(start + 12, end, 4 if op == 170 else 8):
                targets.add(pc + struct.unpack_from('>i', code, pos)[0])
            size = end - pc
        pc += size
    if pc != len(code):
        raise SafetyError('Truncated Java instruction')
    return offsets, targets


def _calls(reader):
    for index, (tag, ref) in reader.pool.items():
        if tag not in (10, 11):
            continue
        name, desc = map(reader.text, reader.ref(ref[1], 12))
        if ((name == 'setLight' and desc.startswith('(I)')) or
                (name == 'setUv2' and desc.startswith('(II)')) or
                (name == 'renderSingleBlock' and desc.endswith('II)V'))):
            yield index, name
        elif name == 'pack' and desc == '(II)I' and reader.text(reader.ref(ref[0], 7)).endswith('/LightTexture'):
            yield index, name
        elif name in ('debugQuads', 'debugFilledBox', 'debugSectionQuads') and desc.startswith('()'):
            if reader.text(reader.ref(ref[0], 7)).rsplit('/', 1)[-1].rsplit('$', 1)[-1] == 'RenderType':
                yield index, 'unlit'


def _attributes(reader):
    for _ in range(reader.number()):
        yield reader.text(reader.number()), reader.take(reader.number(4))


def _find(body, pool, calls):
    r = _ClassReader(body)
    r.pool = pool
    r.take(4)  # max_stack, max_locals
    code = r.take(r.number(4))
    if not 0 < len(code) <= 65535:
        raise SafetyError('Invalid Java code size')
    offsets, targets = _instructions(code)
    for _ in range(r.number()):
        targets.add(struct.unpack('>HHHH', r.take(8))[2])
    lines = []
    for name, data in _attributes(r):
        if name == 'LineNumberTable':
            lines.extend(struct.iter_unpack('>HH', data[2:]))
    lines.sort()
    previous = last = None
    for pc in offsets:
        if pc in targets:
            previous = last = None
        op = code[pc]
        value = None
        if 2 <= op <= 8:
            value = op - 3
        elif op in (16, 17):
            value = int.from_bytes(code[pc+1:pc+_SIZE[op]], 'big', signed=True)
        elif op in (18, 19):  # ldc, ldc_w (including javac-folded expressions)
            tag, raw = pool[int.from_bytes(code[pc+1:pc+_SIZE[op]], 'big')]
            if tag == 3:
                value = int.from_bytes(raw, 'big', signed=True)
        elif op in (21, 26, 27, 28, 29, 178):  # iload[_n] or getstatic overlay
            value = _DYNAMIC
        elif 182 <= op <= 185:
            call = calls.get(int.from_bytes(code[pc+1:pc+3], 'big'))
            if call == 'pack' and previous == last == 15:
                value = _FULL
            elif (call == 'unlit' or (call == 'setLight' and last == _FULL)
                  or (call == 'renderSingleBlock' and previous == _FULL and last is not None)
                  or (call == 'setUv2' and previous == last == 240)):
                index = bisect.bisect_right(lines, (pc, 65535)) - 1
                yield lines[index][1] if index >= 0 else 0, 'unlit' if call == 'unlit' else 'full'
        previous, last = last, value


def _inspect(data, path):
    r = _ClassReader(data)
    r.take(8)  # magic and class version were checked by inspect_candidate
    r.read_pool()
    calls = dict(_calls(r))
    if not calls:
        return
    r.take(6)  # access, this, super
    r.take(2*r.number())
    for _ in range(r.number()):
        r.take(6)
        r.attributes()
    hits = []
    for _ in range(r.number()):
        r.take(2)
        method = r.text(r.number())
        r.take(2)
        for name, attr in _attributes(r):
            if name == 'Code':
                hits.extend((method, line, kind) for line, kind in _find(attr, r.pool, calls))
    source = r.attributes() or path.rsplit('/', 1)[-1].split('$', 1)[0].split('.')[0] + '.java'
    for method, line, kind in hits:
        yield source.replace('\\', '/').rsplit('/', 1)[-1], method, line, kind


def inspect_lights(jar: bytes):
    """Yield (source basename, method, call line or 0, 'full' or 'unlit').

    Only call after engineering_safety.inspect_candidate on these exact bytes.
    """
    try:
        with zipfile.ZipFile(io.BytesIO(jar)) as archive:
            for entry in archive.infolist():
                if entry.filename.endswith('.class'):
                    yield from _inspect(archive.read(entry), entry.filename)
    except (IndexError, KeyError, struct.error, zipfile.BadZipFile) as exc:
        raise SafetyError('Invalid Java lighting instructions') from exc
