"""Effect packs for the non-water prop materials world_stream11 still skips (mod_props.*).

Imports the existing generators (compile_original_effects / compile_fixed_function); edits neither.
Output: out_mod_props/original/<name> (unwrapped SM5 audit packs) and out_mod_props/packs/<name> (runtime packs).

Laws applied (the same proven SM1 compatibility laws as compile_fixed_function.wrap, applied by evidence, not by name list):
 - vs_1_1 COLOR outputs saturate before interpolation (paired COLOR probe, 21 cases max 0).
 - ps_1_x fog + alpha-test wrapper (73,746 paired checks).
 - ps_1_1 'def c0=2' normal decode clamped to 1: ONLY where the legacy assembly (out_mod_props/asm, from
   dfdx11_mod_props_tests --legacy-asm) contains it. armoursharp_cw's ps asm is byte-identical to armoursharp's.
   alphaglowmetal uses a real mul_x4 modifier, sailshader uses _bx2, tarshader has no out-of-range constant: unlowered.
Modern replacement (owner direction: modernize where it helps; gameplay unchanged):
 - sailshader_mod: original sail pixel shader and lighting; vertex motion replaced by a wind-driven cloth billow.
   Reason: the original wave sin(TOTAL_TIME*(x+y+z)*0.2) multiplies time into the spatial frequency, so neighbouring
   vertices drift out of phase as uptime grows (sails crumple into noise after hours) and it ignores wind entirely.
"""
import hashlib
import json
import re
import sys
from pathlib import Path
HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))
import compile_original_effects as original  # noqa: E402

OUT = HERE / 'out_mod_props'
ASM = OUT / 'asm'
TARGETS = ['alphaglowmetal', 'sailshader', 'armoursharp_cw', 'tarshader']

SAIL_VS = r'''
// ---- DF64 modern sail motion (sailshader_mod) ----------------------------------------------------------------
// Authored freedom mask kept: RealThing = saturate(1 - vertex colour green) (pinned edges stay still).
// Wind: REEnvWindParams {Strength, Turbidity, GustSpeed, Speed}, REEnvWindDirectionObjectSpace (the feed banners use).
// Billow = steady push down-wind that grows with Strength, plus a slow gust swell and a travelling flutter wave whose
// phase is (space*k + time*w) - stable at any uptime. Calm air (Speed=Strength=0) keeps a gentle idle breathing.
VS_OUTPUT DF64ModSailVS(VS_INPUT Input)
{
    VS_OUTPUT Out = (VS_OUTPUT)0;
    float3 P = Input.Pos.xyz;
    float Free = saturate(1.0f - Input.Diff.y);
    float Phase = Input.Pos.x * 0.9f + Input.Pos.y * 0.6f + Input.Pos.z * 0.75f;
    float Strength = saturate(WindParams.x);
    float Speed = max(WindParams.w, 0.0f);
    float Gust = max(WindParams.z, 0.0f);
    float T = TimeParams.x;
    float3 W = WindDirObjectSpace;
    float HasWind = saturate(dot(W, W) * 4.0f);
    float Swell = 0.65f + 0.35f * sin(T * (0.45f + Gust) + Phase * 0.15f);
    float Flutter = sin(Phase * 1.7f - T * (2.2f + Speed * 4.0f)) * (0.25f + Turbulence(WindParams.y));
    float Idle = sin(Phase * 0.8f - T * 1.1f) * 0.06f;
    float Push = (0.30f + 1.10f * Strength) * Swell * HasWind;
    float3 N = normalize(Input.Norm);
    // Cloth facing the wind bellies along its normal; everything drifts down-wind.
    float Facing = dot(N, W) >= 0.0f ? 1.0f : -1.0f;
    float Amount = Free * (Push + Flutter * (0.10f + 0.25f * Strength) * HasWind + Idle);
    P += W * (Free * Push * 0.6f) + N * (Facing * Amount);

    float4x4 WVP = mul(WorldMatrix, ViewProjMatrix);
    float3 L = -PlanetLightDir1;
    Out.Pos = mul(float4(P, 1.0f), WVP);
    float3 WorldNorm = normalize(mul(Input.Norm, (float3x3)WorldMatrix));
    // Shading ripple follows the same travelling wave (original perturbed the normal with its wave too).
    float3 FracOffset = normalize(frac(Input.Pos.xyz) + 0.001f);
    WorldNorm = normalize(WorldNorm + Free * (Flutter * (0.10f + 0.25f * Strength) + Idle * 2.0f) * FracOffset);
    float Diff = abs(dot(WorldNorm, L)) + 0.3f;
    Out.Diff = saturate((Diff * PlanetLightColor1) + ATMOSPHERE_AMBIENT);
    Out.Light.xyz = normalize(CalculateSpeneBumpLightQuat(WorldNorm, L));
    Out.Tex = Input.Tex;
    Out.Fog = CalculateFog(Out.Pos.z);
    return Out;
}
float Turbulence(float t) { return saturate(t) * 0.5f; }
'''


def modern_sail():
    """Flattened original sail source + modern vertex entry; technique points at it. Pixel shader untouched."""
    flat = (OUT / 'original/sailshader/original.hlsl').read_text(encoding='utf-8')
    if 'WindParams' not in flat or 'WindDirObjectSpace' not in flat:
        raise ValueError('sail source lost its wind declarations')
    body = SAIL_VS.replace('float Turbulence(float t) { return saturate(t) * 0.5f; }\n', '')
    body = 'float Turbulence(float t) { return saturate(t) * 0.5f; }\n' + body
    technique = re.search(r'\btechnique\s+T0\b', flat)
    source = flat[:technique.start()] + body + '\n' + flat[technique.start():]
    source, n = re.subn(r'VertexShader\s*=\s*compile\s+vs_1_1\s+VS\s*\(\s*\)\s*;', 'VertexShader = compile vs_1_1 DF64ModSailVS();', source)
    if n != 1:
        raise ValueError('sail technique changed')
    path = OUT / 'modern/sailshader_mod.fx'
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(source, encoding='utf-8')
    return path


def ps1_def_c0_2(name):
    asm = (ASM / f'{name}_d3d9.ps.asm').read_bytes().replace(b'\x00', b'').decode('utf-8', 'replace')
    return re.search(r'def c0, 2, 2, 2,', asm) is not None and 'mad r1.xyz, t0, c0, c1' in asm


def wrap(name, evidence_name=None):
    """compile_fixed_function.wrap's laws, selected by evidence. Writes out_mod_props/packs/<name>."""
    src, dst = OUT / 'original' / name, OUT / 'packs' / name
    dst.mkdir(parents=True, exist_ok=True)
    description = json.loads((src / 'effect.json').read_text(encoding='utf-8'))
    source = (src / 'original.hlsl').read_text(encoding='utf-8').replace('\x00', '')
    emulation = description.setdefault('emulation', [])
    for program in description['programs']:
        index, stage = program['index'], program['stage']
        if program.get('exit') != 0:
            raise RuntimeError(f'{name}: original stage {index} did not compile: {program.get("diagnostics")}')
        if stage == 'vs':
            output_type, input_type = re.search(r'\b(\w+)\s+' + re.escape(program['entry']) + r'\s*\(\s*(\w+)\s+(\w+)\s*\)', source).group(1, 2)
            fields = next(b for n, b in original.blocks(source, 'struct') if n == output_type)
            colors = re.findall(r'\b(\w+)\s*:\s*COLOR\d*\s*;', fields)
            wrapper = ('\n' + output_type + ' DF64Vertex(' + input_type + ' input){' + output_type + ' result=' + program['entry'] + '(input);'
                       + ''.join(f'result.{c}=saturate(result.{c});' for c in colors) + 'return result;}\n')
            generated = dst / f'{index}_wrapped_vs.hlsl'
            generated.write_text(source + wrapper, encoding='utf-8')
            status, diagnostics = original.run('compile', generated, dst / f'{index}_vs.cso', 'DF64Vertex', 'vs_5_0')
            if status:
                raise RuntimeError(diagnostics)
            reflection = dst / f'{index}_vs.json'
            if original.run('reflect', dst / f'{index}_vs.cso', reflection)[0]:
                raise RuntimeError('reflect vs')
            program.update(original_entry=program['entry'], entry='DF64Vertex', sha256=hashlib.sha256((dst / f'{index}_vs.cso').read_bytes()).hexdigest(),
                           reflection=json.loads(reflection.read_text(encoding='utf-8')))
            emulation.append({'program': index, 'scope': 'SM1 vertex COLOR saturation before interpolation (' + ','.join(colors) + ')'})
            continue
        if not re.fullmatch(r'ps_[12]_\w+', program['legacy_profile']):
            raise ValueError('only SM1/2 pixel wrapper recovered')
        input_type = re.search(r'\bfloat4\s+' + re.escape(program['entry']) + r'\s*\(\s*(\w+)\s+(\w+)\s*\)\s*:\s*COLOR\d*\b', source).group(1)
        fields = next(b for n, b in original.blocks(source, 'struct') if n == input_type)
        fog = re.search(r'\b(\w+)\s*:\s*FOG\s*;', fields).group(1)
        wrapper = f'''
float4 DF64FixedControl;
float4 DF64FixedFogColor;
float4 DF64FixedPixel({input_type} input) : SV_Target {{
    float4 result = {program['entry']}(input);
    if (DF64FixedControl.x != 0) {{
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
        result.rgb = lerp(DF64FixedFogColor.rgb, result.rgb, saturate(input.{fog}));
    return result;
}}
'''
        pixel_source = source
        if ps1_def_c0_2(evidence_name or name):
            function = re.search(r'\bfloat\s+CalculateSpeneBumpPixelReflect\s*\([^)]*\)\s*\{.*?\n\}', source, re.S)
            body, a = re.subn(r'n\s*=\s*\(\s*Pixel\s*-\s*0\.5f?\s*\)\s*\*\s*2\s*;', 'n = Pixel + float3(-1,0,-1);', function[0])
            body, b = re.subn(r'n\s*\.\s*y\s*=\s*Pixel\s*\.\s*y\s*\*\s*2\s*;', 'n.y=Pixel.y;', body)
            if a != 1 or b != 1:
                raise ValueError('bump decode changed')
            pixel_source = source[:function.start()] + body + source[function.end():]
            emulation.append({'program': index, 'scope': 'PS1.1 def c0=2 clamped to 1 (legacy asm out_mod_props/asm/' + (evidence_name or name) + '_d3d9.ps.asm)'})
        generated = dst / f'{index}_wrapped.hlsl'
        generated.write_text(pixel_source + '\n' + wrapper, encoding='utf-8')
        status, diagnostics = original.run('compile', generated, dst / f'{index}_ps.cso', 'DF64FixedPixel', 'ps_5_0')
        if status:
            raise RuntimeError(diagnostics)
        reflection = dst / f'{index}_ps.json'
        if original.run('reflect', dst / f'{index}_ps.cso', reflection)[0]:
            raise RuntimeError('reflect ps')
        program.update(original_entry=program['entry'], entry='DF64FixedPixel', exit=0, sha256=hashlib.sha256((dst / f'{index}_ps.cso').read_bytes()).hexdigest(),
                       reflection=json.loads(reflection.read_text(encoding='utf-8')))
        emulation.append({'program': index, 'scope': 'SM1/2 vertex FOG + alpha comparison wrapper'})
    (dst / 'effect.json').write_text(json.dumps(description, indent=2) + '\n', encoding='utf-8')
    original.write_runtime_data(description, dst)
    print('pack', name, [e['scope'] for e in emulation])


if __name__ == '__main__':
    if not (ASM / 'armoursharp_cw_d3d9.ps.asm').exists():
        raise SystemExit('run out_mod_props/Release/dfdx11_mod_props_tests.exe --legacy-asm first (legacy assembly evidence)')
    for name in TARGETS:
        r = original.compile_effect(original.ASSETS / f'{name}.teq', OUT / 'original')
        print(name, 'preprocess', r['preprocess_exit'], [(p['stage'], p.get('exit')) for p in r['programs']])
        wrap(name)
    r = original.compile_effect(modern_sail(), OUT / 'original')
    print('sailshader_mod', [(p['stage'], p['entry'], p.get('exit'), p.get('diagnostics', '')[:300]) for p in r['programs']])
    wrap('sailshader_mod', evidence_name='sailshader')
