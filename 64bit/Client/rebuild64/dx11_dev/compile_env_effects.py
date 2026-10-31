"""Original sky/cloud effect packs for the DX11 environment path (src/env_sky.cpp).

Uses ONLY already-proven compatibility laws, through the existing generators (not edited):
  * fog/alpha wrapper with 8-bit quantized alpha test: compile_fixed_function.wrap() for the effects whose
    original pixel input carries the FOG interpolant (stardome, moonshader);
  * SM1 vertex COLOR saturation before interpolation (law 1, same wrapper text as compile_fixed_function),
    applied to every original vs_1_x program of the four sky effects (struct or parameter-list signature);
  * planetsunshader / skyshaderwind pixel programs are used unwrapped: their passes have FogEnable FALSE and no
    alpha test (checked below), so no fixed-function emulation executes for them.
ps_1_1 constant range: the only uploaded pixel constants are FogColor/DiffMaterial (stardome, in [0,1]) and
REEnvCloudParams (skyshaderwind, CloudThickness .9 from the Java atmosphere); none exceeds +/-1, so no lowering is
applied. Sources: out/original_effects/<name> (unchanged). Output: out_env/env_effects/<name>.
"""
import copy
import hashlib
import json
import re
import shutil
from pathlib import Path
import compile_original_effects as original
import compile_fixed_function as fixed

HERE = Path(__file__).resolve().parent
SOURCE = HERE / 'out/original_effects'
OUT = HERE / 'out_env/env_effects'
FOG_WRAPPED = ['stardome', 'moonshader']
PLAIN = ['planetsunshader', 'skyshaderwind']


EVIDENCE = HERE / 'reports/env'   # legacy D3DX31 disassembly written by dfdx11_env_tests (Ref9::dumpAsm)
POW_LOWERED = ['planetsunshader', 'skyshaderwind']


def lower_integer_pow(name, source):
    """Integer-exponent pow in the legacy vertex code is repeated squaring (sign-free for even powers, finite for any
    base): skyshaderwind_p0_vs.asm mul chains for 8/16/32, planetsunshader_p1_vs.asm preshader 4 squarings for
    ScalePow 16. fxc SM5 emits log/exp for 16 and 32, which is NaN for a negative base (whole SkyLight / sun scale
    lost). Measured by the paired env fixture (before/after). Only literal or static-const integer powers of two."""
    if name not in POW_LOWERED:
        return source
    asm = ''.join(f.read_text(encoding='utf-8', errors='replace') for f in sorted(EVIDENCE.glob(name + '_p*_vs.asm')))
    if not asm or re.search(r'^\s+logp?\s', asm, re.M) or not re.search(r'mul r\d\.w, r(\d)\.w, r\1\.w', asm):
        raise ValueError(f'{name}: legacy repeated-squaring evidence missing (run dfdx11_env_tests first)')
    constants = {k: int(v) for k, v in re.findall(r'static\s+const\s+int\s+(\w+)\s*=\s*(\d+)\s*;', source)}
    out, position, used = [], 0, set()
    for match in re.finditer(r'\bpow\s*\(', source):
        if match.start() < position:
            continue
        depth, at, comma = 1, match.end(), None
        while depth:
            c = source[at]
            depth += (c == '(') - (c == ')')
            if c == ',' and depth == 1:
                comma = at
            at += 1
        base, exponent = source[match.end():comma], source[comma + 1:at - 1].strip()
        n = int(exponent) if exponent.isdigit() else constants.get(exponent)
        if n is None or n < 2 or n & (n - 1):
            continue
        used.add(n)
        out.append(source[position:match.start()] + f'DF64LegacyPow{n}({base})')
        position = at
    out.append(source[position:])
    helpers = ''
    for n in sorted(used):
        body, k = 'float r=x*x;', 2
        while k < n:
            body += 'r=r*r;'
            k *= 2
        helpers += f'float DF64LegacyPow{n}(float x){{{body}return r;}}\n'
    return helpers + ''.join(out)


# ps_1_1 reads a non-sampled TEXCOORD interpolant with `texcoord tN`, which clamps it to [0,1] (stardome_p0_ps.asm:
# `texcoord t1` for Glow = pow(sin,3), negative half the time). SM5 keeps the raw value. Lowering: saturate on read.
TEXCOORD_CLAMPED = {'stardome': ('PS', ['Glow'], 'texcoord t1')}


def clamp_texcoord_reads(name, source):
    entry, fields, instruction = TEXCOORD_CLAMPED[name]
    asm = (EVIDENCE / f'{name}_p0_ps.asm').read_text(encoding='utf-8', errors='replace') if (EVIDENCE / f'{name}_p0_ps.asm').exists() else ''
    if instruction not in asm or 'ps_1_1' not in asm:
        raise ValueError(f'{name}: legacy ps_1_1 texcoord evidence missing (run dfdx11_env_tests first)')
    match = re.search(r'\bfloat4\s+' + entry + r'\s*\(\s*\w+\s+(\w+)\s*\)\s*:\s*COLOR\s*\{', source)
    if not match:
        raise ValueError(f'{name}: pixel entry changed')
    clamp = ''.join(f' {match[1]}.{field} = saturate({match[1]}.{field});' for field in fields)
    return source[:match.end()] + clamp + source[match.end():]


def clamp_vertex_programs(name, destination, description, source):
    for program in description['programs']:
        if program['stage'] != 'vs':
            continue
        if program.get('exit') != 0:
            raise ValueError(f'{name}: original vertex program {program["index"]} does not compile')
        if not re.fullmatch(r'vs_1_\w+', program['legacy_profile']):
            raise ValueError(f'{name}: COLOR saturation law is verified for vs_1_x only')
        entry = program['entry']
        signature = re.search(r'\b(\w+)\s+' + re.escape(entry) + r'\s*\(([^)]*)\)', source)
        if not signature:
            raise ValueError(f'{name}: original vertex signature not found')
        output_type, parameters = signature[1], [p.strip() for p in signature[2].split(',') if p.strip()]
        fields = next(body for struct_name, body in original.blocks(source, 'struct') if struct_name == output_type)
        colors = re.findall(r'\b(\w+)\s*:\s*COLOR\d*\s*;', fields)
        names = []
        for parameter in parameters:
            match = re.match(r'(?:in\s+|uniform\s+)?\w+\s+(\w+)', parameter)
            if not match:
                raise ValueError(f'{name}: unsupported vertex parameter {parameter}')
            names.append(match[1])
        wrapper = ('\n' + output_type + ' DF64Vertex(' + ', '.join(parameters) + '){' + output_type + ' result=' + entry + '(' + ', '.join(names) + ');'
                   + ''.join(f'result.{field}=saturate(result.{field});' for field in colors) + 'return result;}\n')
        index = program['index']
        generated = destination / f'{index}_wrapped_vs.hlsl'
        lowered = lower_integer_pow(name, source)
        if lowered != source:
            description.setdefault('emulation', []).append({'program': index, 'scope': 'legacy integer pow = repeated squaring (D3DX31 asm), not SM5 log/exp; measured by env fixture'})
        generated.write_text(lowered + wrapper, encoding='utf-8')
        status, diagnostics = original.run('compile', generated, destination / f'{index}_vs.cso', 'DF64Vertex', 'vs_5_0')
        if status:
            raise RuntimeError(diagnostics)
        reflection = destination / f'{index}_vs.json'
        status, error = original.run('reflect', destination / f'{index}_vs.cso', reflection)
        if status:
            raise RuntimeError(error)
        program.update(original_entry=entry, original_sha256=program.get('sha256', ''), entry='DF64Vertex',
                       sha256=hashlib.sha256((destination / f'{index}_vs.cso').read_bytes()).hexdigest(),
                       generated_source_sha256=hashlib.sha256(generated.read_bytes()).hexdigest(),
                       reflection=json.loads(reflection.read_text(encoding='utf-8')))
        description.setdefault('emulation', []).append({'program': index, 'scope': 'SM1 vertex COLOR saturation before interpolation (' + ', '.join(colors) + '); law 1, COLOR probe 21 cases max0'})


def build(name):
    destination = OUT / name
    if destination.exists():
        shutil.rmtree(destination)
    if name in FOG_WRAPPED:
        root = SOURCE
        if name in TEXCOORD_CLAMPED:
            root = HERE / 'out_env/env_sources'
            if (root / name).exists():
                shutil.rmtree(root / name)
            shutil.copytree(SOURCE / name, root / name)
            text = (SOURCE / name / 'original.hlsl').read_text(encoding='utf-8').replace('\x00', '')
            (root / name / 'original.hlsl').write_text(clamp_texcoord_reads(name, text), encoding='utf-8')
        fixed.wrap(name, source_root=root, output_root=OUT)   # proven pixel fog/alpha wrapper; vertex cso copied unchanged
        if name in TEXCOORD_CLAMPED:
            description = json.loads((destination / 'effect.json').read_text(encoding='utf-8'))
            description.setdefault('emulation', []).append({'scope': 'ps_1_1 texcoord read of ' + '/'.join(TEXCOORD_CLAMPED[name][1]) + ' saturates to [0,1] (legacy asm texcoord t1); measured by env fixture'})
            (destination / 'effect.json').write_text(json.dumps(description, indent=2) + '\n', encoding='utf-8')
    else:
        shutil.copytree(SOURCE / name, destination)
    description = json.loads((destination / 'effect.json').read_text(encoding='utf-8'))
    if name in PLAIN:
        for technique in description['techniques']:
            for effect_pass in technique['passes']:
                states = {k.lower(): ''.join(v.split()).upper() for k, v in effect_pass['states'].items()}
                if states.get('fogenable', 'FALSE') != 'FALSE' or states.get('alphatestenable', 'FALSE') != 'FALSE':
                    raise ValueError(f'{name}: unwrapped pixel program but pass needs fog/alpha emulation')
    source = (SOURCE / name / 'original.hlsl').read_text(encoding='utf-8').replace('\x00', '')
    clamp_vertex_programs(name, destination, description, source)
    (destination / 'effect.json').write_text(json.dumps(description, indent=2) + '\n', encoding='utf-8')
    original.write_runtime_data(description, destination)
    print('Compiled environment effect pack:', name)


if __name__ == '__main__':
    OUT.mkdir(parents=True, exist_ok=True)
    for effect in FOG_WRAPPED + PLAIN:
        build(effect)
