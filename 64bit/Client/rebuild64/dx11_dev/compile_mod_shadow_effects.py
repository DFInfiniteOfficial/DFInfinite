"""Enhanced-visuals sun shadows (mod_shadow): receiver + caster packs generated from the ORIGINAL programs.

Owner direction 2026-10-25: modernize visuals behind a switch (enhanced on / classic off). Classic packs
(out/fixed_function, out_actor/skin_effects) are never touched; this script re-runs their generators into its own
staging directory (imported, not edited) and derives two new packs per effect:

  out_mod_shadow/packs/receive/<effect>  the original material with a cascaded-shadow lookup injected.
  out_mod_shadow/packs/cast/<effect>     depth-only caster programs built from the original vertex shader
                                         (technique 0 opaque: position only, null pixel shader at runtime;
                                          technique 1 cutout: original VS + original PS through the same
                                          DF64FixedPixel alpha test, colour discarded).

Lighting split (receivers). Every recovered receiver computes the sun ("planet 1") term as
saturate(NdotL * PlanetLightColor1 [* material] + ambient) in the VERTEX shader. The generator turns the
REEnvPlanetaryLightColor1 uniform into a static copy and evaluates the original vertex entry twice: once
with the authored sun colour (lit) and once with the sun colour zeroed (unlit = original ambient-only path).
Both output sets are interpolated; the pixel wrapper rebuilds the original interpolant struct as
lit*s + unlit*(1-s) (s = shadow visibility) and calls the original pixel entry via DF64FixedPixel, so fog and
alpha test stay exactly where they were. s==1 reproduces the classic interpolants exactly (x*1 + y*0).
If a pixel entry itself read the sun colour it is evaluated twice as well (none of the recovered ones do).
"""
import copy
import hashlib
import json
import re
import sys
from pathlib import Path

import compile_original_effects as original
import compile_fixed_function as fixed
import compile_skin_effects as skin

HERE = Path(__file__).resolve().parent
OUT = HERE / 'out_mod_shadow/packs'
STAGE_FIXED, STAGE_SKIN = OUT / 'stage_fixed', OUT / 'stage_skin'
RECEIVE, CAST = OUT / 'receive', OUT / 'cast'
SUN = 'REEnvPlanetaryLightColor1'

# World materials (classic generator: compile_fixed_function.wrap) and actor materials (compile_skin_effects.build).
WORLD = ['defaultshader', 'defaultshader_a', 'defaultshader_a_cw', 'tentshader', 'treepineshader', 'treepineshadervp',
         'armoursharp', 'prop_alphametal', *[f'terrain_new_{n}mat' for n in range(1, 8)]]
ACTORS = ['animationalphametal', 'standardanimation', 'standardanimationckey', 'animationelemental', 'animface', 'animorkface']
# Deliberately classic (documented): blended / no depth write, or water with its own reflection model.
NOT_SHADOWED = {'sfx_nolight_textureanim_16f': 'alpha-blended, ZWriteEnable false, no sun term: neither caster nor receiver',
                'water_coast': 'water keeps classic shading (reflection/refraction work is parked); not a caster',
                'water_mud': 'water keeps classic shading (reflection/refraction work is parked); not a caster'}

SHADOW_LIBRARY = r'''
// ---------------- DF64 mod_shadow: cascaded sun shadow lookup (enhanced visuals only) ----------------
Texture2DArray<float> DF64ShadowMap;
SamplerComparisonState DF64ShadowCompare;
float4x4 DF64ShadowMatrix[4];            // world -> cascade light clip (row vectors, orthographic)
float4x4 DF64ShadowInverseViewProjection; // bound camera clip -> world (inverse of the matrix the VS used)
float4 DF64ShadowSplits;                 // far camera-forward depth of cascade 0..3
float4 DF64ShadowTexelWorld;             // world metres per shadow texel, cascade 0..3
float4 DF64ShadowDepthScale;             // 1 / light depth range, cascade 0..3
float4 DF64ShadowControl;                // x enabled, y cascade count, z PCF radius (texels), w strength (0..1)
float4 DF64ShadowBias;                   // x normal offset (texels), y depth bias (texels), z cascade blend band, w resolution
float4 DF64ShadowEye;                    // xyz camera eye, w debug view (0 off, 1 visibility, 2 cascades)
float4 DF64ShadowForward;                // xyz camera forward, w unused
float4 DF64ShadowLight;                  // xyz direction the sun light travels (REEnvPlanetaryLightDir1)

float3 DF64ShadowWorld(float4 clip) { float4 w = mul(clip, DF64ShadowInverseViewProjection); return w.xyz / w.w; }

float DF64ShadowCascade(float3 world, float3 normal, int c)
{
    float texel = DF64ShadowTexelWorld[c];
    // Normal offset grows as the surface turns away from the sun (grazing angles need the most).
    float ndl = saturate(dot(normal, -DF64ShadowLight.xyz));
    float3 p = world + normal * (DF64ShadowBias.x * texel * (1.25f - ndl));
    float4 l = mul(float4(p, 1), DF64ShadowMatrix[c]);
    float2 uv = float2(l.x * 0.5f + 0.5f, -l.y * 0.5f + 0.5f);
    float depth = saturate(l.z - DF64ShadowBias.y * texel * DF64ShadowDepthScale[c]);
    float stepUv = 1.0f / DF64ShadowBias.w;
    int r = (int)DF64ShadowControl.z;
    float sum = 0, count = 0;
    [loop] for (int y = -r; y <= r; ++y)
        [loop] for (int x = -r; x <= r; ++x)
        {
            sum += DF64ShadowMap.SampleCmpLevelZero(DF64ShadowCompare, float3(uv + float2(x, y) * stepUv, c), depth);
            count += 1;
        }
    return sum / count;
}

// 1 = fully sunlit, 0 = sun fully blocked. Beyond the last cascade the shadow fades to 1.
float DF64ShadowVisibility(float3 world, float3 normal, out int cascade)
{
    cascade = -1;
    if (DF64ShadowControl.x == 0) return 1.0f;
    int count = (int)DF64ShadowControl.y;
    float d = dot(world - DF64ShadowEye.xyz, DF64ShadowForward.xyz);
    if (d >= DF64ShadowSplits[count - 1]) return 1.0f;
    int c = 0;
    [unroll] for (int i = 0; i < 3; ++i) if (i < count - 1 && d >= DF64ShadowSplits[i]) c = i + 1;
    cascade = c;
    float v = DF64ShadowCascade(world, normal, c);
    float start = c > 0 ? DF64ShadowSplits[c - 1] : 0.0f;
    float band = (DF64ShadowSplits[c] - start) * DF64ShadowBias.z;
    float t = (DF64ShadowSplits[c] - d) / max(band, 1e-4f);
    if (t < 1.0f)
    {
        float next = c + 1 < count ? DF64ShadowCascade(world, normal, c + 1) : 1.0f;
        v = lerp(next, v, saturate(t));
    }
    return lerp(1.0f, v, DF64ShadowControl.w);
}

float3 DF64ShadowNormal(float3 world)
{
    // Geometric (flat) normal from screen derivatives, oriented toward the camera. Generic: works for every
    // original vertex shader (incl. skinned) without knowing its normal math.
    float3 n = cross(ddx(world), ddy(world));
    float len = length(n);
    n = len > 1e-12f ? n / len : float3(0, 1, 0);
    return dot(n, DF64ShadowEye.xyz - world) < 0 ? -n : n;
}

float4 DF64ShadowDebug(float4 color, float v, int c)
{
    if (DF64ShadowEye.w == 1) return float4(v, v, v, color.a);
    if (DF64ShadowEye.w == 2)
    {
        float3 tint = c == 0 ? float3(1, .35, .35) : c == 1 ? float3(.35, 1, .35) : c == 2 ? float3(.35, .5, 1) : c == 3 ? float3(1, 1, .3) : float3(1, 1, 1);
        return float4(tint * (0.35f + 0.65f * v), color.a);
    }
    return color;
}
'''


def struct_fields(source, name):
    body = next((b for n, b in original.blocks(source, 'struct') if n == name), None)
    if body is None:
        raise ValueError(f'struct {name} not found')
    fields = re.findall(r'\b(\w+)\s+(\w+)\s*:\s*(\w+)\s*;', body)
    if len(fields) != body.count(';'):
        raise ValueError(f'struct {name}: unsupported member form')
    return fields


def sun_static(source, description):
    """Make the sun colour uniform a writable static. Returns (source, variable, type, uniform)."""
    names = [v for v, s in description['uniform_semantics'].items() if s == SUN]
    if len(names) != 1:
        raise ValueError('expected exactly one REEnvPlanetaryLightColor1 uniform')
    variable = names[0]
    pattern = re.compile(r'((?:\b(?:const|shared|uniform|extern)\s+)*)\b(float[34]?)\s+' + variable + r'\s*:\s*' + SUN + r'\s*(=[^;]*)?;')
    matches = list(pattern.finditer(source))
    if len(matches) != 1:
        raise ValueError(f'sun uniform declaration for {variable} not unique ({len(matches)})')
    m = matches[0]
    uniform = 'DF64Sun_' + variable
    replacement = f'{m[1]}{m[2]} {uniform} : {SUN}{(" " + m[3]) if m[3] else ""};\nstatic {m[2]} {variable};'
    return source[:m.start()] + replacement + source[m.end():], variable, m[2], uniform


def reads(program_json, variable):
    """True when an original program's reflection marks the variable USED (D3D_SVF_USED)."""
    return any(v['name'] == variable and v.get('used') for b in program_json.get('reflection', {}).get('constant_buffers', []) for v in b['variables'])


def generate(name, staged, actor):
    description = json.loads((staged / 'effect.json').read_text(encoding='utf-8'))
    if len(description['techniques']) < 1 or len(description['techniques'][0]['passes']) != 1:
        raise ValueError(f'{name}: only single-pass technique 0 is routed')
    effect_pass = description['techniques'][0]['passes'][0]
    vs_index, ps_index = effect_pass['stages']['vs'], effect_pass['stages']['ps']
    programs = {p['index']: p for p in description['programs']}
    vs, ps = programs[vs_index], programs[ps_index]
    base = (staged / f'{ps_index}_wrapped.hlsl').read_text(encoding='utf-8')
    if 'DF64FixedPixel' not in base:
        raise ValueError(f'{name}: classic fixed pixel wrapper missing')
    saturate_colors = (staged / f'{vs_index}_wrapped_vs.hlsl').exists()
    entry_vs, entry_ps = vs.get('original_entry', vs['entry']), ps.get('original_entry', ps['entry'])
    signature = re.search(r'\b(\w+)\s+' + re.escape(entry_vs) + r'\s*\(\s*(\w+)\s+(\w+)\s*\)', base)
    output_type, input_type = signature[1], signature[2]
    ps_signature = re.search(r'\b\w+\s+' + re.escape(entry_ps) + r'\s*\(\s*(\w+)\s+\w+\s*\)', base)
    if not ps_signature or ps_signature[1] != output_type:
        raise ValueError(f'{name}: pixel input type differs from vertex output type')
    fields = struct_fields(base, output_type)
    position = [f for f in fields if f[2].upper() in ('POSITION', 'POSITION0', 'SV_POSITION')]
    if len(position) != 1:
        raise ValueError(f'{name}: one POSITION output required')
    pos = position[0][1]
    source, sun, sun_type, sun_uniform = sun_static(base, description)
    pixel_reads_sun = reads(programs[ps_index], sun_uniform) or reads(programs[ps_index], sun)
    varying = [f for f in fields if f[1] != pos]
    colors = [f[1] for f in fields if re.fullmatch(r'COLOR\d*', f[2].upper())]
    lines = [SHADOW_LIBRARY, f'struct DF64ShadowVaryings {{']
    lines += [f'    {t} {n} : {s};' for t, n, s in fields]
    lines += [f'    {t} DF64U_{n} : DF64UNLIT{i};' for i, (t, n, s) in enumerate(varying)]
    lines += ['    float3 DF64World : DF64WORLD;', '};']
    sat = lambda v: ''.join(f'{v}.{c}=saturate({v}.{c});' for c in colors) if saturate_colors else ''
    lines.append(f'''DF64ShadowVaryings DF64ShadowVertex({input_type} input)
{{
    DF64ShadowVaryings r;
    {sun} = {sun_uniform};
    {output_type} lit = {entry_vs}(input); {sat('lit')}
    {sun} = ({sun_type})0;
    {output_type} unlit = {entry_vs}(input); {sat('unlit')}
''' + ''.join(f'    r.{n} = lit.{n};\n' for _, n, _ in fields) + ''.join(f'    r.DF64U_{n} = unlit.{n};\n' for _, n, _ in varying) + f'''    r.DF64World = DF64ShadowWorld(lit.{pos});
    return r;
}}
float4 DF64ShadowPixel(DF64ShadowVaryings input) : SV_Target
{{
    float3 normal = DF64ShadowNormal(input.DF64World);
    int cascade;
    float s = DF64ShadowVisibility(input.DF64World, normal, cascade);
    {output_type} lit, unlit;
    lit.{pos} = input.{pos}; unlit.{pos} = input.{pos};
''' + ''.join(f'    lit.{n} = input.{n}; unlit.{n} = input.DF64U_{n};\n' for _, n, _ in varying) + f'''    {output_type} o;
    o.{pos} = input.{pos};
''' + ''.join(f'    o.{n} = lit.{n} * s + unlit.{n} * (1.0f - s);\n' for _, n, _ in varying) + (
        f'''    {sun} = {sun_uniform};
    float4 a = DF64FixedPixel(o);
    {sun} = ({sun_type})0;
    float4 b = DF64FixedPixel(unlit);
    float4 color = a * s + b * (1.0f - s);
''' if pixel_reads_sun else f'''    {sun} = {sun_uniform};
    float4 color = DF64FixedPixel(o);
''') + f'''    return DF64ShadowDebug(color, s, cascade);
}}
// ---- casters: the original vertex entry with the light's view-projection bound to the same semantics ----
float4 DF64CasterVertex({input_type} input) : SV_Position
{{
    {sun} = {sun_uniform};
    return {entry_vs}(input).{pos};
}}
{output_type} DF64CasterVertexAlpha({input_type} input)
{{
    {sun} = {sun_uniform};
    {output_type} r = {entry_vs}(input); {sat('r')}
    return r;
}}
void DF64CasterPixel({output_type} input)
{{
    {sun} = {sun_uniform};
    // Same alpha comparison as the material (DF64FixedControl from its pass state, fog off); colour discarded.
    float4 unused = DF64FixedPixel(input);
}}
float4 DF64CasterNull() : SV_Target {{ return 0; }}
''')
    generated = source + '\n'.join(lines)
    receive, cast = RECEIVE / name, CAST / name
    receive.mkdir(parents=True, exist_ok=True)
    cast.mkdir(parents=True, exist_ok=True)
    hlsl = receive / 'mod_shadow.hlsl'
    hlsl.write_text(generated, encoding='utf-8')
    (cast / 'mod_shadow.hlsl').write_text(generated, encoding='utf-8')

    def build(path, entry, stage, folder, index):
        cso = folder / f'{index}_{stage}.cso'
        status, diagnostics = original.run('compile', path, cso, entry, stage + '_5_0')
        if status:
            raise RuntimeError(f'{name} {entry}: {diagnostics}')
        reflection = folder / f'{index}_{stage}.json'
        status, error = original.run('reflect', cso, reflection)
        if status:
            raise RuntimeError(error)
        return {'stage': stage, 'entry': entry, 'profile': stage + '_5_0', 'exit': 0, 'index': index,
                'sha256': hashlib.sha256(cso.read_bytes()).hexdigest(), 'diagnostics': diagnostics,
                'reflection': json.loads(reflection.read_text(encoding='utf-8'))}

    # Receiver pack: same description, the routed pass's two stages replaced.
    receiver = copy.deepcopy(description)
    receiver['uniform_semantics'] = {(sun_uniform if k == sun else k): v for k, v in receiver['uniform_semantics'].items()}
    if sun in receiver.get('uniform_defaults', {}):
        receiver['uniform_defaults'][sun_uniform] = receiver['uniform_defaults'].pop(sun)
    for program in receiver['programs']:
        built = None
        if program['index'] == vs_index:
            built = build(hlsl, 'DF64ShadowVertex', 'vs', receive, vs_index)
        elif program['index'] == ps_index:
            built = build(hlsl, 'DF64ShadowPixel', 'ps', receive, ps_index)
        if built:
            program.update(classic_entry=program['entry'], classic_sha256=program.get('sha256', ''), **{k: built[k] for k in ['entry', 'sha256', 'exit', 'diagnostics', 'reflection']})
        elif program.get('exit') == 0:
            (receive / f"{program['index']}_{program['stage']}.cso").write_bytes((staged / f"{program['index']}_{program['stage']}.cso").read_bytes())
    alpha = effect_pass['states'].get('AlphaTestEnable', '').upper() == 'TRUE'
    split = 'pixel evaluated lit and unlit' if pixel_reads_sun else 'vertex lit/unlit interpolant split'
    receiver.setdefault('emulation', []).append({'scope': f'mod_shadow receiver: {sun} -> static, original {entry_vs} evaluated with sun colour and with it zeroed; {split}; s from cascaded PCF'})
    (receive / 'effect.json').write_text(json.dumps(receiver, indent=2) + '\n', encoding='utf-8')
    original.write_runtime_data(receiver, receive)
    # Caster pack: technique 0 opaque (position only), technique 1 cutout (original alpha test).
    caster = {k: copy.deepcopy(receiver[k]) for k in ['effect', 'uniform_semantics', 'uniform_defaults', 'textures', 'samplers']}
    caster['programs'] = [build(cast / 'mod_shadow.hlsl', e, s, cast, i) for i, (e, s) in enumerate(
        [('DF64CasterVertex', 'vs'), ('DF64CasterNull', 'ps'), ('DF64CasterVertexAlpha', 'vs'), ('DF64CasterPixel', 'ps')])]
    for p in caster['programs']:
        p['legacy_profile'] = (vs if p['stage'] == 'vs' else ps)['legacy_profile']
    caster['techniques'] = [{'name': 'DF64CastOpaque', 'annotations': [], 'passes': [dict(copy.deepcopy(effect_pass), name='P0', stages={'vs': 0, 'ps': 1})]},
                            {'name': 'DF64CastCutout', 'annotations': [], 'passes': [dict(copy.deepcopy(effect_pass), name='P0', stages={'vs': 2, 'ps': 3})]}]
    (cast / 'effect.json').write_text(json.dumps(caster, indent=2) + '\n', encoding='utf-8')
    original.write_runtime_data(caster, cast)
    return {'effect': name, 'actor': actor, 'receiver': True, 'caster': 'cutout (original alpha test)' if alpha else 'opaque (depth only)',
            'sun_uniform': sun, 'split': split, 'saturated_vertex_colors': saturate_colors,
            'interpolants': len(fields) + len(varying) + 1, 'vs_entry': entry_vs, 'ps_entry': entry_ps}


def main():
    names = sys.argv[1:]
    coverage = []
    skin.OUTPUT = STAGE_SKIN   # imported generator, redirected; its own output directory is untouched
    for name in WORLD:
        if names and name not in names:
            continue
        fixed.wrap(name, output_root=STAGE_FIXED)
        coverage.append(generate(name, STAGE_FIXED / name, False))
        print('mod_shadow packs:', name)
    for name in ACTORS:
        if names and name not in names:
            continue
        skin.build(name)
        coverage.append(generate(name, STAGE_SKIN / name, True))
        print('mod_shadow packs (actor):', name)
    if not names:
        for name, why in NOT_SHADOWED.items():
            coverage.append({'effect': name, 'receiver': False, 'caster': False, 'reason': why})
        (OUT / 'coverage.json').write_text(json.dumps(coverage, indent=2) + '\n', encoding='utf-8')


if __name__ == '__main__':
    main()
