"""PERF P5 (owner direction 2026-10-25: modernize, batching/instancing allowed): GPU-instanced variants of the world
prop effect packs, generated from the EXISTING packs (classic fixed_function, stream_effects, mod_props, and the
mod_shadow receive/cast packs). Nothing those generators produce is edited; output goes to out_instanced/, mirroring the
source pack path (out_instanced/<path of the source pack under dx11_dev>/effect.dfe).

Per pack: the per-draw uniforms (REPWorldMatrix, REBBoundingBoxMin/Max, REEnvWindDirectionObjectSpace) become writable
statics; a new vertex entry DF64InstancedVertex(<original input>, DF64InstanceData) loads them from a per-instance
vertex stream (7 float4: world rows 0..3, bbox min, bbox max, object-space wind direction) and calls the ORIGINAL vertex
entry unchanged. Pixel programs and every other stage are byte-identical copies.

Safety checks per effect (skipped and reported otherwise):
  - the source pack's vertex program recompiles byte-identically from the assumed source + entry (so the instanced
    variant wraps exactly the shipped code);
  - no pixel program of the pack reads a per-instance uniform (they stay frame/batch constants in the pixel stage);
  - exactly one declaration per per-instance uniform.
The runtime (world_renderer_dx11.cpp) checks out_instanced/.../source.fnv against the FNV-1a of the source effect.dfe it
loads and falls back to the non-instanced pack when they differ (stale generation).
Usage: python -I compile_instanced_effects.py [effect ...]
"""
import copy
import hashlib
import json
import re
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))   # works under python -I as well
import compile_original_effects as original  # noqa: E402

HERE = Path(__file__).resolve().parent
OUT = HERE / 'out_instanced'
ROOTS = [HERE / 'out/fixed_function', HERE / 'out_world/stream_effects/fixed_function', HERE / 'out_mod_props/packs',
         HERE / 'out_mod_shadow/packs/receive', HERE / 'out_mod_shadow/packs/cast']
SKIP_PREFIX = ('terrain_', 'water_', 'stage_')   # terrain is drawn per tile, water keeps its own per-draw layers
# semantic -> instance register mapping (DF64INSTANCE<n>)
INSTANCED = {'REPWorldMatrix': ('matrix', 0), 'REBBoundingBoxMin': ('vector', 4), 'REBBoundingBoxMax': ('vector', 5),
             'REEnvWindDirectionObjectSpace': ('vector', 6)}
SWIZZLE = {'float': '.x', 'float1': '.x', 'float2': '.xy', 'float3': '.xyz', 'float4': ''}


def fnv1a64(data):
    h = 0xcbf29ce484222325
    for b in data:
        h = ((h ^ b) * 0x100000001b3) & 0xffffffffffffffff
    return f'{h:016x}'


def reads(program, variable):
    return any(v['name'] == variable and v.get('used') for b in program.get('reflection', {}).get('constant_buffers', []) for v in b['variables'])


def vertex_source(pack, description, program):
    """(source text, entry) the shipped vertex program was compiled from."""
    if (pack / 'mod_shadow.hlsl').exists():
        return (pack / 'mod_shadow.hlsl').read_text(encoding='utf-8'), program['entry']
    own = pack / f"{program['index']}_wrapped_vs.hlsl"
    if own.exists():
        return own.read_text(encoding='utf-8'), program['entry']
    # compile_fixed_function copies the original VS unchanged for most effects: its source is the recovered original.hlsl
    for candidate in [HERE / 'out/original_effects' / pack.name / 'original.hlsl', pack.parent.parent / 'original' / pack.name / 'original.hlsl']:
        if candidate.exists():
            return candidate.read_text(encoding='utf-8').replace('\x00', ''), program['entry']
    raise ValueError('vertex source not found')


def instance(source, description, entry):
    """Return the instanced source (DF64InstancedVertex) and the list of (variable, semantic) made static."""
    statics, assigns = [], []
    for variable, semantic in description['uniform_semantics'].items():
        if semantic not in INSTANCED:
            continue
        pattern = re.compile(r'((?:\b(?:const|shared|uniform|extern)\s+)*)\b(matrix|float4x4|float[1234]?)\s+' + re.escape(variable) + r'\s*:\s*' + semantic + r'\s*(=[^;]*)?;')
        found = list(pattern.finditer(source))
        if not found:
            continue
        if len(found) != 1:
            raise ValueError(f'{variable}: {len(found)} declarations')
        m = found[0]
        kind, register = INSTANCED[semantic]
        if (kind == 'matrix') != (m[2] in ('matrix', 'float4x4')):
            raise ValueError(f'{variable}: unexpected type {m[2]}')
        source = source[:m.start()] + f'static {m[2]} {variable};' + source[m.end():]
        statics.append((variable, semantic))
        if kind == 'matrix':
            assigns.append(f'    {variable} = float4x4(df64Instance.r0, df64Instance.r1, df64Instance.r2, df64Instance.r3);')
        else:
            assigns.append(f'    {variable} = df64Instance.r{register}{SWIZZLE[m[2]]};')
    if not any(s == 'REPWorldMatrix' for _, s in statics):
        raise ValueError('no REPWorldMatrix uniform')
    signature = list(re.finditer(r'\b(\w+)\s+' + re.escape(entry) + r'\s*\(\s*(\w+)\s+(\w+)\s*\)\s*(:\s*\w+)?\s*\{', source))
    if len(signature) != 1:
        raise ValueError(f'entry {entry}: {len(signature)} definitions')
    output_type, input_type, semantic = signature[0][1], signature[0][2], signature[0][4] or ''
    wrapper = ['', '// ---- DF64 PERF P5: GPU instancing (per-instance stream, original entry unchanged) ----',
               'struct DF64InstanceData {'] + [f'    float4 r{i} : DF64INSTANCE{i};' for i in range(7)] + ['};',
               f'{output_type} DF64InstancedVertex({input_type} input, DF64InstanceData df64Instance) {semantic}', '{'] + assigns + [
               f'    return {entry}(input);', '}', '']
    return source + '\n'.join(wrapper), statics


def generate(pack):
    description = json.loads((pack / 'effect.json').read_text(encoding='utf-8'))
    source_dfe = (pack / 'effect.dfe').read_bytes()
    out = OUT / pack.relative_to(HERE)
    out.mkdir(parents=True, exist_ok=True)
    programs = {p['index']: p for p in description['programs']}
    used = {s for t in description['techniques'] for p in t['passes'] for s in p['stages'].values() if isinstance(s, int)}
    vertex = [programs[i] for i in sorted(used) if programs[i]['stage'] == 'vs' and programs[i].get('exit') == 0]
    pixel = [programs[i] for i in sorted(used) if programs[i]['stage'] == 'ps']
    if not vertex:
        raise ValueError('no compiled vertex program')
    result = copy.deepcopy(description)
    report = {'pack': str(pack.relative_to(HERE)).replace('\\', '/'), 'vertex': []}
    for program in vertex:
        text, entry = vertex_source(pack, description, program)
        check = out / f"verify_{program['index']}_vs.cso"
        source_file = out / f"verify_{program['index']}.hlsl"
        source_file.write_text(text, encoding='utf-8')
        status, diagnostics = original.run('compile', source_file, check, entry, 'vs_5_0')
        if status:
            raise RuntimeError(f'recompile {entry}: {diagnostics}')
        shipped = (pack / f"{program['index']}_vs.cso").read_bytes()
        if check.read_bytes() != shipped:
            raise ValueError(f'vertex program {program["index"]} ({entry}) does not recompile byte-identically from the assumed source')
        check.unlink()
        source_file.unlink()
        instanced, statics = instance(text, description, entry)
        for variable, semantic in statics:
            for ps in pixel:
                if reads(ps, variable):
                    raise ValueError(f'pixel program {ps["index"]} reads per-instance {semantic}')
        hlsl = out / f"{program['index']}_instanced.hlsl"
        hlsl.write_text(instanced, encoding='utf-8')
        cso = out / f"{program['index']}_vs.cso"
        status, diagnostics = original.run('compile', hlsl, cso, 'DF64InstancedVertex', 'vs_5_0')
        if status:
            raise RuntimeError(f'instanced {entry}: {diagnostics}')
        reflection = out / f"{program['index']}_vs.json"
        status, error = original.run('reflect', cso, reflection)
        if status:
            raise RuntimeError(error)
        target = next(p for p in result['programs'] if p['index'] == program['index'])
        target.update(instanced_from=entry, entry='DF64InstancedVertex', sha256=hashlib.sha256(cso.read_bytes()).hexdigest(),
                      diagnostics=diagnostics, reflection=json.loads(reflection.read_text(encoding='utf-8')))
        report['vertex'].append({'index': program['index'], 'entry': entry, 'statics': [s for _, s in statics]})
    for program in description['programs']:
        if program.get('exit') == 0 and program not in vertex:
            (out / f"{program['index']}_{program['stage']}.cso").write_bytes((pack / f"{program['index']}_{program['stage']}.cso").read_bytes())
    result.setdefault('emulation', []).append({'scope': 'PERF P5 instancing: per-draw uniforms from a per-instance stream (DF64INSTANCE0..6), original vertex entry unchanged'})
    (out / 'effect.json').write_text(json.dumps(result, indent=2) + '\n', encoding='utf-8')
    original.write_runtime_data(result, out)
    (out / 'source.fnv').write_text(fnv1a64(source_dfe) + '\n', encoding='ascii')
    return report


def main():
    names = set(sys.argv[1:])
    coverage = []
    for root in ROOTS:
        for pack in sorted(p for p in root.iterdir() if (p / 'effect.json').exists()):
            if pack.name.startswith(SKIP_PREFIX) or (names and pack.name not in names):
                continue
            try:
                coverage.append(dict(generate(pack), ok=True))
                print('instanced:', pack.relative_to(HERE))
            except Exception as e:   # reported, the runtime keeps the non-instanced pack
                coverage.append({'pack': str(pack.relative_to(HERE)).replace('\\', '/'), 'ok': False, 'reason': str(e)})
                print('SKIPPED:', pack.relative_to(HERE), '-', e)
    OUT.mkdir(parents=True, exist_ok=True)
    if not names:
        (OUT / 'coverage.json').write_text(json.dumps(coverage, indent=2) + '\n', encoding='utf-8')
    return 0


if __name__ == '__main__':
    sys.exit(main())
