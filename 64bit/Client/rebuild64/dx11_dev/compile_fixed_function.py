"""Wrap original SM1/2 float4 pixel entry points for explicit fog/alpha emulation.

Keeps original source/assets and unwrapped audit packs untouched. General MRT,
SM3 fog behavior and other fixed-function modes require separate recovery.
"""
import copy
import hashlib
import json
import re
import shutil
from pathlib import Path
import compile_original_effects as original

HERE = Path(__file__).resolve().parent
# Original sources whose SM5 compile needs an evidence-backed source lowering (see lower_water).
LOWERED = ['water_mud']


def lower_water(name, source, description):
    """Narrow lowering for original S18 water, backed by the actual legacy D3DX31 assembly/stage evidence
    (reports/water_mud_d3d9.vs.asm, water_mud_d3d9.ps.asm, water_legacy_stages.json from
    dfdx11_prop_scene --water-only --legacy-asm). Lighting math is unchanged."""
    if name != 'water_mud':
        return source
    evidence = json.loads((HERE/'reports/water_legacy_stages.json').read_text(encoding='utf-8'))['water_mud.teq']
    vs_asm = (HERE/'reports/water_mud_d3d9.vs.asm').read_text(encoding='utf-8', errors='replace')
    ps_asm = (HERE/'reports/water_mud_d3d9.ps.asm').read_text(encoding='utf-8', errors='replace')
    # 1. CalculateCoastWave(out float NormalizedPosOffset) is passed float3 WorldNorm. SM5 rejects the copy-out; the
    #    legacy vs_1_1 code splats the scalar ratio into all three components (dp3 r0.x/y/z, r0.w, c11..c13).
    if not all(f'dp3 r0.{c}, r0.w, c1{n}' in vs_asm for c, n in zip('xyz', '123')):
        raise ValueError('legacy water_mud scalar-to-float3 splat evidence missing')
    source, count = re.subn(r'CalculateCoastWave\s*\(\s*POffset\s*,\s*WorldNorm\s*,\s*WorldPos\s*,\s*1\.0f\s*\)\s*;',
                            '{ float DF64CoastRatio; CalculateCoastWave(POffset, DF64CoastRatio, WorldPos, 1.0f); WorldNorm = DF64CoastRatio; }', source)
    if count != 1:
        raise ValueError('original water_mud CalculateCoastWave call changed')
    # 2. ps_1_1 tex t0/t1 sample texture stages 0/1. Pass Texture[n]=(X) sets them; the sampler_state has no texture.
    #    SM5 would merge both tex2D(LinearSampler) reads into one resource, so give each stage its own resource,
    #    named after the texture semantic the legacy device actually had on that stage after BeginPass.
    if 'tex t0' not in ps_asm or 'tex t1' not in ps_asm:
        raise ValueError('legacy water_mud two-stage sampling evidence missing')
    stages = {int(n): x for n, x in re.findall(r'Texture\s*\[\s*(\d)\s*\]\s*=\s*\(\s*(\w+)\s*\)\s*;', source)}
    names = []
    for stage, field in [(0, 'Tex'), (1, 'Tex2')]:
        semantic = description['textures'][stages[stage]]
        if semantic not in evidence['stages'][stage]['texture'].split('|'):
            raise ValueError('legacy water_mud stage texture differs from pass assignment')
        names.append(semantic)
    function = re.search(r'\bfloat4\s+PropPS1_1\s*\([^)]*\)\s*:\s*COLOR\s*\{.*?\n\}', source, re.S)
    body = function[0]
    for semantic, field in zip(names, ['Tex', 'Tex2']):
        body, count = re.subn(r'tex2D\s*\(\s*LinearSampler\s*,\s*Input\s*\.\s*' + field + r'\s*\)', f'tex2D(DF64_{semantic}, Input.{field})', body)
        if count != 1:
            raise ValueError('original water_mud pixel sampling changed')
    declarations = ''.join(f'sampler2D DF64_{semantic};\n' for semantic in names)
    source = source[:function.start()] + declarations + body + source[function.end():]
    # 3. The pass's indexed states are preserved by compile_original_effects.py and rejected by
    #    effect_state unless a handler is recorded. Only the states this lowering actually executes
    #    or verifies against the legacy device dump get one; any other indexed state stays rejected.
    techniques = description['techniques']
    if len(techniques) != 1 or len(techniques[0]['passes']) != 1:
        raise ValueError('original water_mud technique layout changed')
    for state in techniques[0]['passes'][0]['indexed_states']:
        key, index, value = state['name'].upper(), state['index'], ''.join(state['value'].split()).upper()
        legacy = evidence['stages'][index] if index < len(evidence['stages']) else None
        if key == 'TEXTURE' and index in (0, 1):
            state['handler'] = f'lower_water: stage{index} resource DF64_{names[index]} (legacy stage{index} texture {legacy["texture"]})'
        elif key == 'TEXTURE' and value == 'NULL' and legacy and legacy['texture'] == '<null>' and f'tex t{index}' not in ps_asm:
            state['handler'] = f'lower_water: stage{index} unbound (legacy stage{index} <null>; ps_1_1 reads only t0/t1)'
        elif key == 'TEXCOORDINDEX' and value == str(index):
            state['handler'] = f'lower_water: identity texcoord {index} (D3D9 default stage index, required with vertex shaders; DF64 reads Input TEXCOORD{index})'
        elif key in ('ADDRESSU', 'ADDRESSV') and value == 'WRAP' and index in (0, 1) and (key != 'ADDRESSU' or legacy['addressU'] == 1):
            state['handler'] = f'lower_water: stage{index} {key} WRAP via DX11 WRAP sampler bound to DF64_{names[index]}' + (' (legacy addressU=1)' if key == 'ADDRESSU' else '')
    description.setdefault('emulation', []).append({'scope': 'water_mud: out float -> float3 WorldNorm splat (legacy vs_1_1 dp3 r0.w); ps_1_1 stage0/1 textures ' + '/'.join(names) + ' as separate resources DF64_<semantic> (legacy GetTexture after BeginPass)'})
    return source


def wrap(name, source_root=None, output_root=None):
    source_dir = (source_root or HERE / 'out/original_effects') / name
    destination = (output_root or HERE / 'out/fixed_function') / name
    destination.mkdir(parents=True, exist_ok=True)
    description = copy.deepcopy(json.loads((source_dir/'effect.json').read_text(encoding='utf-8')))
    source = (source_dir/'original.hlsl').read_text(encoding='utf-8').replace('\x00', '')
    source = lower_water(name, source, description)
    for program in description['programs']:
        index, stage = program['index'], program['stage']
        if program.get('exit') != 0 and name not in LOWERED:
            continue
        if stage == 'vs':
            if name not in ['treepineshader', 'treepineshadervp', 'armoursharp', 'prop_alphametal', 'sfx_nolight_textureanim_16f', 'sfx_nolight_textureanim_64f', 'tentshader', 'water_coast', 'water_mud', 'quadparticle', 'eparticle']:
                shutil.copyfile(source_dir/f'{index}_{stage}.cso', destination/f'{index}_{stage}.cso')
                continue
            signature = re.search(r'\b(\w+)\s+' + re.escape(program['entry']) + r'\s*\(\s*(\w+)\s+(\w+)\s*\)', source)
            if not signature:
                raise ValueError('unsupported original vertex signature')
            output_type, input_type = signature[1], signature[2]
            fields = next(body for struct_name, body in original.blocks(source, 'struct') if struct_name == output_type)
            colors = re.findall(r'\b(\w+)\s*:\s*COLOR\d*\s*;', fields)
            wrapper = '\n' + output_type + ' DF64Vertex(' + input_type + ' input){' + output_type + ' result=' + program['entry'] + '(input);'
            wrapper += ''.join(f'result.{field}=saturate(result.{field});' for field in colors) + 'return result;}\n'
            generated = destination/f'{index}_wrapped_vs.hlsl'
            generated.write_text(source+wrapper, encoding='utf-8')
            status, diagnostics = original.run('compile', generated, destination/f'{index}_vs.cso', 'DF64Vertex', 'vs_5_0')
            if status:
                raise RuntimeError(diagnostics)
            reflection = destination/f'{index}_vs.json'
            status, error = original.run('reflect', destination/f'{index}_vs.cso', reflection)
            if status:
                raise RuntimeError(error)
            program.update(original_entry=program['entry'], original_sha256=program.get('sha256', ''), entry='DF64Vertex', **({'exit': 0, 'diagnostics': diagnostics} if name in LOWERED else {}),
                           sha256=hashlib.sha256((destination/f'{index}_vs.cso').read_bytes()).hexdigest(),
                           generated_source_sha256=hashlib.sha256(generated.read_bytes()).hexdigest(),
                           reflection=json.loads(reflection.read_text(encoding='utf-8')))
            description.setdefault('emulation', []).append({'program': index, 'scope': 'SM1 vertex COLOR saturation before interpolation; independently paired COLOR probe21 cases max0'})
            continue
        if not re.fullmatch(r'ps_[12]_\w+', program['legacy_profile']):
            raise ValueError('SM3/future fog behavior is not recovered by this wrapper')
        signature = re.search(r'\bfloat4\s+' + re.escape(program['entry']) + r'\s*\(\s*(\w+)\s+(\w+)\s*\)\s*:\s*COLOR\d*\b', source)
        if not signature:
            raise ValueError('only original single-output float4 pixel signatures recovered')
        input_type = signature[1]
        fields = next(body for struct_name, body in original.blocks(source, 'struct') if struct_name == input_type)
        fog = re.search(r'\b(\w+)\s*:\s*FOG\s*;', fields)
        if not fog:
            raise ValueError('original vertex fog interpolant missing')
        wrapper = f'''
float4 DF64FixedControl;
float4 DF64FixedFogColor;
float4 DF64FixedPixel({input_type} input) : SV_Target {{
    float4 result = {program['entry']}(input);
    if (DF64FixedControl.x != 0) {{
        // D3D9 alpha test compares the 8-bit quantized output alpha with the 0..255 reference; unquantized SM5 alpha
        // a rounding step under 1.0 passed NOTEQUAL 255 and drew rejected leaf texels (world_scene perspective views).
        float alpha = round(saturate(result.a) * 255.0f);
        float reference = round(DF64FixedControl.z * 255.0f);
        int comparison = (int)DF64FixedControl.y;
        bool accepted = false;
        if (comparison == 1) accepted = alpha < reference;
        else if (comparison == 2) accepted = alpha == reference;
        else if (comparison == 3) accepted = alpha <= reference;
        else if (comparison == 4) accepted = alpha > reference;
        else if (comparison == 5) accepted = alpha != reference;
        else if (comparison == 6) accepted = alpha >= reference;
        else if (comparison == 7) accepted = true;
        clip(accepted ? 1.0f : -1.0f);
    }}
    if (DF64FixedControl.w != 0)
        result.rgb = lerp(DF64FixedFogColor.rgb, result.rgb, saturate(input.{fog[1]}));
    return result;
}}
'''
        generated = destination/f'{index}_wrapped.hlsl'
        pixel_source = source
        if name in ['treepineshader', 'treepineshadervp', 'armoursharp']:
            if program['legacy_profile'] != 'ps_1_1':
                raise ValueError('PS1 constant-range emulation requires verified ps_1_1 source')
            function = re.search(r'\bfloat\s+CalculateSpeneBumpPixelReflect\s*\([^)]*\)\s*\{.*?\n\}', source, re.S)
            if not function:
                raise ValueError('original tree bump function changed')
            body, count = re.subn(r'n\s*=\s*\(\s*Pixel\s*-\s*0\.5f?\s*\)\s*\*\s*2\s*;', 'n = Pixel + float3(-1,0,-1);', function[0])
            body, second = re.subn(r'n\s*\.\s*y\s*=\s*Pixel\s*\.\s*y\s*\*\s*2\s*;', 'n.y=Pixel.y;', body)
            if count != 1 or second != 1:
                raise ValueError('original tree normal decode changed')
            pixel_source = source[:function.start()] + body + source[function.end():]
            description.setdefault('emulation', []).append({'program': index, 'scope': 'original PS1.1 def c0=2 is clamped to1; direct assembly constant probe and paired actual tree dot verification'})
        generated.write_text(pixel_source + '\n' + wrapper, encoding='utf-8')
        status, diagnostics = original.run('compile', generated, destination/f'{index}_ps.cso', 'DF64FixedPixel', 'ps_5_0')
        if status:
            raise RuntimeError(diagnostics)
        reflection = destination/f'{index}_ps.json'
        reflected, error = original.run('reflect', destination/f'{index}_ps.cso', reflection)
        if reflected:
            raise RuntimeError(error)
        program['original_entry'] = program['entry']
        program['original_sha256'] = program.get('sha256', '')
        program.update(entry='DF64FixedPixel', diagnostics=diagnostics, exit=0,
                       sha256=hashlib.sha256((destination/f'{index}_ps.cso').read_bytes()).hexdigest(),
                       generated_source_sha256=hashlib.sha256(generated.read_bytes()).hexdigest(),
                       reflection=json.loads(reflection.read_text(encoding='utf-8')))
        description.setdefault('emulation', []).append({'program': index, 'scope': 'SM1/2 vertex FOG, alpha comparison; fractional-alpha parity pending'})
    (destination/'effect.json').write_text(json.dumps(description, indent=2)+'\n', encoding='utf-8')
    original.write_runtime_data(description, destination)
    print('Compiled original fixed-function wrapper:', name)


if __name__ == '__main__':
    for effect in ['defaultshader', 'defaultshader_a', 'defaultshader_a_cw', 'tentshader', 'treepineshader', 'treepineshadervp', 'armoursharp', 'prop_alphametal', 'sfx_nolight_textureanim_16f', 'sfx_nolight_textureanim_64f', *[f'terrain_new_{n}mat' for n in range(1, 8)]]:
        wrap(effect)
    # Original S18 water (additive; water_mud uses the evidence-backed lower_water). Requires the legacy evidence dump.
    for effect in ['water_coast', 'water_mud']:
        wrap(effect)
