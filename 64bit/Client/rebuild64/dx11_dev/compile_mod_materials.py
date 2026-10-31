"""Effect packs for the last rejected actor/equipment materials (mod_materials.*): hairshader and lavashadersoft.

Imports the existing generators (compile_original_effects, compile_skin_effects); edits neither. compile_skin_effects.build
is reused verbatim by pointing its module-level SOURCE/OUTPUT at this module's directories (its laws: vs_1_x COLOR
saturate + the ps_1_x/2_x fog/alpha wrapper template of compile_fixed_function.py).
Output: out_mod_materials/audit/<effect>   unmodified original (SM5 audit pack, never loaded by the game)
        out_mod_materials/src/<pack>.fx    generated source per pack
        out_mod_materials/packs/<pack>     runtime packs (effect.dfe)
Evidence read first (written by out_mod_materials/Release/dfdx11_mod_materials_tests.exe --probe):
        out_mod_materials/asm/<effect>.asm                 D3DX31 assembly of the original pass
        out_mod_materials/probe/hair_ps11_probe.json       measured ps_1_1 output of the original hair pixel shader
Packs:
 hairshader          EXACT: ps_1_1 literal-range law, applied only if the probe measured it (def c2.w=5 and c3.w=1.25 act as
                     1.0: alpha = tex.a, lerp = saturate(tex.a-0.8)) and the asm still shows those defs.
 hairshader_mod      MODERN (game pack): authored intent restored (alpha = a/0.8, untinted highlight band a in [0.8,1]),
                     Kajiya-Kay strand lighting with two shifted lobes, strand flow taken from the texture's own fibres,
                     view-facing normals on the two-sided cards, fringe below DF64_HAIR_CLIP alpha discarded (no depth
                     written for invisible fringe). Original vertex motion (lerp lag + wind) kept bit-for-bit.
 lavashadersoft      EXACT: original VS + PS1_1 (technique T0), compatibility laws only.
 lavashadersoft_mod  MODERN (game pack): the authored-but-unused LavaPS intent (4-octave nrand.bmp fbm, f *= 4.7) drives a
                     flowing, emissive lava; crust lit by the original Diff, molten ridges (lava alpha) self-lit; the
                     original per-vertex |sin|^3 heat pulse kept but softened (never black). Alpha output = PS1_1's
                     (BaseTex.a*Diff.a/2) so anything reading destination alpha sees the same mask.
"""
import json
import re
import sys
from pathlib import Path
HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))
import compile_original_effects as original  # noqa: E402
import compile_skin_effects as skin  # noqa: E402

OUT = HERE / 'out_mod_materials'
ASM = OUT / 'asm'
PROBE = OUT / 'probe/hair_ps11_probe.json'
HAIR_CLIP = 0.4

HAIR_MODERN = r'''
// ---- DF64 modern hair (hairshader_mod) ------------------------------------------------------------------------
struct DF64HairOut
{
    float4 Pos : POSITION;
    float4 Diff : COLOR0;
    float2 Tex : TEXCOORD0;
    float3 WPos : TEXCOORD1;
    float3 WNorm : TEXCOORD2;
    float3 Eye : TEXCOORD3;
    float Fog : FOG;
};
// Camera position from the view-projection alone (the hair effect binds no eye position): the eye is the point whose
// clip x, y and w are all zero, i.e. the solution of three linear equations in the VP columns 0, 1, 3.
float3 DF64EyeFromViewProj(float4x4 M)
{
    float3 r0 = float3(M[0][0], M[1][0], M[2][0]), r1 = float3(M[0][1], M[1][1], M[2][1]), r2 = float3(M[0][3], M[1][3], M[2][3]);
    float3 b = float3(M[3][0], M[3][1], M[3][3]);
    float3 c12 = cross(r1, r2), c20 = cross(r2, r0), c01 = cross(r0, r1);
    float det = dot(r0, c12);
    return -(b.x * c12 + b.y * c20 + b.z * c01) / det;
}
DF64HairOut DF64HairVS(VS_INPUT Input)
{
    // Original motion, statement for statement (VS above): lerp lag along LerpPosDirection + wind sway.
    VS_OUTPUT o = VS(Input);
    DF64HairOut Out = (DF64HairOut)0;
    float3 ObjectSize = getBBScale();
    int4 IndexVector = D3DCOLORtoUBYTE4(Input.Diff);
    float MPly = saturate(1.0f - (float)IndexVector[1] / 255.0f);
    float3 WorldPos = mul(Input.Pos, WorldMatrix);
    float3 WorldNorm = normalize(mul(Input.Norm, (float3x3)WorldMatrix));
    float Move = saturate(dot(normalize(LerpPosDirection), -WorldNorm));
    float Move2 = saturate(dot(WindDir, -WorldNorm));
    float FracWorld = saturate(0.7f + frac(WorldPos.x));
    float WindFactor = SFGetPeriodicSinTimeValue(0.0f, MPly, WindParams.w * 10.0f * (MPly * FracWorld * 0.5f), 0.0f);
    WindFactor *= WindFactor;
    float Len = length(LerpPosDirection);
    float LenMul = 1.0f;
    if (Len > (ObjectSize.x * 0.5f)) LenMul = ObjectSize.x * 0.5f / Len;
    float3 DirOffset = 2 * LerpPosDirection * MPly * Move * LenMul;
    DirOffset += WindDir * MPly * (ObjectSize.x + ObjectSize.z) * 0.125f * 0.15f * Move2 * WindFactor;
    WorldPos -= DirOffset;
    Out.Pos = o.Pos;
    Out.Diff = o.Diff;
    Out.Tex = o.Tex;
    Out.Fog = o.Fog;
    Out.WPos = WorldPos;
    Out.WNorm = WorldNorm;
    Out.Eye = DF64EyeFromViewProj(ViewProjMatrix);
    return Out;
}
float DF64StrandSpec(float3 T, float3 H, float exponent)
{
    float d = dot(T, H);
    float s = sqrt(saturate(1.0f - d * d));
    return smoothstep(-1.0f, 0.0f, d) * pow(s, exponent);
}
float4 DF64HairPS(DF64HairOut In) : COLOR
{
    float4 tex = tex2D(LinearSampler_2, In.Tex);
    // Authored intent (comments in the original PS): alpha [0,0.8] -> [0,1]; a in [0.8,1] blends toward the untinted texture.
    float alpha = saturate(tex.a * (1.0f / 0.8f));
    clip(alpha - DF64_HAIR_CLIP);
    float lerpVal = saturate((tex.a - 0.8f) * (1.0f / 0.2f));
    float3 albedo = lerp(tex.rgb * DiffMaterial.rgb, tex.rgb, lerpVal);
    float3 P = In.WPos;
    float3 V = normalize(In.Eye - P);
    float3 N = normalize(In.WNorm);
    N = dot(N, V) < 0.0f ? -N : N;                       // two-sided cards (CullMode NONE): light the visible side
    // Strand flow from the texture's own fibres: perpendicular to the coarse (mip 5) luminance gradient.
    const float o = 1.0f / 16.0f;
    float lu = dot(tex2Dlod(LinearSampler_2, float4(In.Tex + float2(o, 0), 0, 5)).rgb - tex2Dlod(LinearSampler_2, float4(In.Tex - float2(o, 0), 0, 5)).rgb, 1.0f / 3.0f);
    float lv = dot(tex2Dlod(LinearSampler_2, float4(In.Tex + float2(0, o), 0, 5)).rgb - tex2Dlod(LinearSampler_2, float4(In.Tex - float2(0, o), 0, 5)).rgb, 1.0f / 3.0f);
    float2 strand = float2(-lv, lu);
    // Cotangent frame (screen-space derivatives): world directions of +u and +v on this card.
    float3 dp1 = ddx(P), dp2 = ddy(P);
    float2 duv1 = ddx(In.Tex), duv2 = ddy(In.Tex);
    float3 dp2perp = cross(dp2, N), dp1perp = cross(N, dp1);
    float3 Tu = dp2perp * duv1.x + dp1perp * duv2.x;
    float3 Tv = dp2perp * duv1.y + dp1perp * duv2.y;
    float scale = rsqrt(max(max(dot(Tu, Tu), dot(Tv, Tv)), 1e-20f));
    Tu *= scale; Tv *= scale;
    float3 T = dot(strand, strand) > 1e-6f ? Tu * strand.x + Tv * strand.y : Tv;
    T -= N * dot(N, T);
    float tl = length(T);
    T = tl > 1e-6f ? T / tl : normalize(cross(N, float3(0.0f, 0.0f, 1.0f)) + float3(1e-4f, 0.0f, 0.0f));
    float3 L = -PlanetLightDir1;
    float3 H = normalize(L + V);
    float NL = dot(N, L);
    float TL = dot(T, L);
    float kk = sqrt(saturate(1.0f - TL * TL));                       // Kajiya-Kay diffuse
    float wrapNL = saturate((NL + 0.5f) / 1.5f);
    float diffuse = saturate(lerp(saturate(NL), kk * wrapNL, 0.5f));
    // Two shifted lobes (Scheuermann): white primary, albedo-tinted secondary; per-strand shift from the texture.
    float shift = (dot(tex.rgb, 1.0f / 3.0f) - 0.5f) * 0.1f;
    float s1 = DF64StrandSpec(normalize(T + N * (0.10f + shift)), H, 90.0f);
    float s2 = DF64StrandSpec(normalize(T + N * (-0.08f + shift)), H, 18.0f);
    float selfShadow = smoothstep(-0.15f, 0.35f, NL);
    float3 spec = (s1 * 0.045f + s2 * 0.06f * albedo) * selfShadow * PlanetLightColor1.rgb;
    float3 color = albedo * (ATMOSPHERE_AMBIENT.rgb + PlanetLightColor1.rgb * diffuse) + spec;
    return float4(color, alpha);
}
'''

LAVA_MODERN = r'''
// ---- DF64 modern lava (lavashadersoft_mod) --------------------------------------------------------------------
float4 DF64LavaPS(VS_OUTPUT Input) : COLOR
{
    float T = TimeParams.x;
    float4 base = tex2D(LinearSampler_2, Input.Tex);                 // original scrolling layer (Tex = uv + t*0.1)
    // Authored LavaPS intent: 4 octaves of nrand.bmp, frequency *= 4.7 per octave, slowly drifting.
    float2 uvN = Input.Tex * 1.5f;
    float rnd = 0.0f, f = 1.0f, norm = 0.0f;
    [unroll] for (int i = 0; i < 4; i++)
    {
        float3 n = tex2D(NormalSampler, uvN * f + T * 0.01f * float2(1.0f, -0.7f)).rgb;
        rnd += dot(n, 1.0f / 3.0f) / f;
        norm += 1.0f / f;
        f *= 4.7f;
    }
    rnd /= norm;
    // Flow: the lava texture advected by the noise (molten ridges = lava alpha).
    float2 flowUV = Input.Tex - T * 0.08f + (rnd - 0.5f) * 0.12f;
    float4 flow = tex2D(LinearSampler_2, flowUV);
    float pulse = 0.6f + 0.4f * Input.Diff.a;                         // original per-vertex |sin|^3 heat pulse, softened
    float heat = saturate((flow.a * 0.75f + base.a * 0.35f + rnd * 0.5f - 0.30f) * 1.9f) * pulse;
    float3 crust = flow.rgb * 0.32f * Input.Diff.rgb;                 // cooled crust: lit like the original (Diff)
    float3 molten = flow.rgb * (0.55f + 1.25f * heat) + LAVA_COLOR.rgb * heat * heat * 0.6f;   // self-lit
    float3 color = lerp(crust, molten, saturate(heat * 1.6f));
    return float4(color, base.a * Input.Diff.a / 2);                  // PS1_1 alpha (destination-alpha consumers)
}
'''


def require_asm(effect, patterns):
    path = ASM / f'{effect}.asm'
    if not path.exists():
        raise SystemExit(f'run out_mod_materials/Release/dfdx11_mod_materials_tests.exe --probe first ({path.name} absent)')
    text = path.read_bytes().replace(b'\x00', b'').decode('utf-8', 'replace')
    ps = text[text.find('ps_1_1'):]
    for p in patterns:
        if not re.search(p, ps):
            raise ValueError(f'{effect}: legacy ps asm lacks {p!r}')
    return ps


def technique(source, vs, ps, vs_label='vs_1_1', ps_label='ps_1_1'):
    t = re.search(r'\btechnique\s+T0\b', source)
    head, tail = source[:t.start()], source[t.start():]
    tail, a = re.subn(r'VertexShader\s*=\s*compile\s+vs_1_1\s+VS\s*\(\s*\)\s*;', f'VertexShader = compile {vs_label} {vs}();', tail)
    tail, b = re.subn(r'PixelShader\s*=\s*compile\s+ps_1_1\s+\w+\s*\(\s*\)\s*;', f'PixelShader = compile {ps_label} {ps}();', tail)
    if a != 1 or b != 1:
        raise ValueError('technique T0 changed')
    return head, tail


def write(name, text):
    path = OUT / 'src' / f'{name}.fx'
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(text, encoding='utf-8')
    return path


def hair_exact(flat):
    evidence = json.loads(PROBE.read_text(encoding='utf-8'))
    if evidence.get('verdict') != 'ps11_literals_clamped_to_1':
        raise SystemExit(f'hair probe verdict {evidence.get("verdict")!r}: exact law not proven, pack not written')
    require_asm('hairshader', [r'def c2, 0, 0, 0, 5\b', r'def c3, 0, 0, 0, 1\.25\b', r'mul r0\.w, r0\.w, c2\.w', r'mul t1\.w, t0\.w, c3\.w'])
    text, a = re.subn(r'BaseTex\s*\.\s*a\s*\*\s*\(\s*1\.0\s*/\s*0\.8\s*\)', 'BaseTex . a * 1.0 /* ps_1_1: def c3.w=1.25 acts as 1 (probe) */', flat)
    text, b = re.subn(r'LerpVal\s*\*\s*\(\s*1\.0\s*/\s*0\.2\s*\)', 'LerpVal * 1.0 /* ps_1_1: def c2.w=5 acts as 1 (probe) */', text)
    if a != 1 or b != 1:
        raise ValueError('hair pixel shader changed')
    return write('hairshader', text)


def hair_modern(flat):
    head, tail = technique(flat, 'DF64HairVS', 'DF64HairPS', ps_label='ps_2_a')
    return write('hairshader_mod', head + f'#define DF64_HAIR_CLIP {HAIR_CLIP}f\n' + HAIR_MODERN + '\n' + tail)


def lava_exact(flat):
    return write('lavashadersoft', flat)


def lava_modern(flat):
    if 'LAVA_COLOR' not in flat or 'NormalSampler' not in flat:
        raise ValueError('lava source lost LAVA_COLOR / NormalSampler')
    head, tail = technique(flat, 'VS', 'DF64LavaPS', ps_label='ps_2_a')
    return write('lavashadersoft_mod', head + LAVA_MODERN + '\n' + tail)


if __name__ == '__main__':
    flats = {}
    for effect in ['hairshader', 'lavashadersoft']:
        r = original.compile_effect(original.ASSETS / f'{effect}.teq', OUT / 'audit')
        print('audit', effect, r['preprocess_exit'], [(p['stage'], p.get('exit')) for p in r['programs']])
        flats[effect] = (OUT / 'audit' / effect / 'original.hlsl').read_text(encoding='utf-8')
    lava_ps = require_asm('lavashadersoft', [r'ps_1_1|tex t0'])
    out_of_range = re.findall(r'def c\d+,[^\n]*', lava_ps)
    print('lavashadersoft ps_1_1 defs:', out_of_range)
    sources = [hair_exact(flats['hairshader']), hair_modern(flats['hairshader']),
               lava_exact(flats['lavashadersoft']), lava_modern(flats['lavashadersoft'])]
    skin.SOURCE, skin.OUTPUT = OUT / 'original', OUT / 'packs'
    for path in sources:
        r = original.compile_effect(path, OUT / 'original')
        bad = [(p['stage'], p['entry'], p.get('diagnostics', '')[:600]) for p in r['programs'] if p.get('exit') != 0]
        if bad:
            raise SystemExit(f'{path.stem}: {bad}')
        skin.build(path.stem)
