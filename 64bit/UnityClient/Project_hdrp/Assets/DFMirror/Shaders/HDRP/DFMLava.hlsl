// Lava surface (pass 2, 2026-11-02, MirrorHdLava) - included by DFMHDLitPass.hlsl under DFM_LAVA (GBuffer / DepthOnly).
// Textures: ambientCG Lava001 (dark cooling crust with glowing streaks) and Lava004 (molten), CC0 1.0 (ambientcg.com, see
// Research/Notes/LAVA_PASS_2026-11-02.md). The surface:
//  * a flow field in metres (world xz around the object): rivers run along _Flow.xy with speed varying 0.55..1.45x and a slow
//    meander; lakes ooze along a curl-noise field (slow swirls) plus the drift. Classic two-phase flowmap: two samples of every
//    texture, offset by the flow over a period, cross-faded, so the streaks of the texture visibly stream (and stretch / fold).
//  * texture space turned so the texture's streak axis lies along the mean flow.
//  * crust vs molten: Lava001's height + a big drifting cooling-crust field; crust plates drift, break up and melt; a hot,
//    glowing rim where crust meets melt.
//  * boiling: random cells (2.5 m) that swell (bulged normal, brightening) and pop (an expanding glowing ring that tears the
//    crust); the real 3D bubbles / splashes are particles (MirrorHdLava).
//  * emission screen-referred HDR (DFMFill divides by the exposure): equally hot by day and night; deep red-orange colours from
//    the texture emission maps (no pale ramp).
//  * _Dome = 1: bubble domes (particle meshes): thin molten skin, brighter.

float2 LvHash2(float2 p)
{
    p = float2(dot(p, float2(127.1, 311.7)), dot(p, float2(269.5, 183.3)));
    return frac(sin(p) * 43758.5453);
}
float LvNoise(float2 p)
{
    float2 i = floor(p), f = frac(p); float2 u = f * f * (3 - 2 * f);
    float a = LvHash2(i).x, b = LvHash2(i + float2(1, 0)).x, c = LvHash2(i + float2(0, 1)).x, d = LvHash2(i + 1).x;
    return lerp(lerp(a, b, u.x), lerp(c, d, u.x), u.y);
}
float LvFbm(float2 p)
{
    float s = 0, a = 0.5;
    [unroll] for (int i = 0; i < 3; i++) { s += a * LvNoise(p); p = mul(float2x2(1.6, 1.2, -1.2, 1.6), p); a *= 0.5; }
    return s / 0.875;
}

// flow velocity (m/s) at p
float2 LvFlow(float2 p, float t)
{
    float speed = length(_Flow.xy);
    float2 d = speed > 1e-4 ? _Flow.xy / speed : float2(1, 0);
    // river: speed varies along / across, slow meander
    float k = 0.55 + 0.9 * LvNoise(p * 0.045 + float2(-t * 0.03, 3.1));
    float ang = (LvNoise(p * 0.02 + 7.7) - 0.5) * 0.7;
    float s, c; sincos(ang, s, c);
    float2 river = float2(d.x * c - d.y * s, d.x * s + d.y * c) * speed * k;
    // lake: curl of a slowly changing noise field = swirls that never converge
    float e = 0.6; float2 q = p * 0.04 + float2(t * 0.004, -t * 0.003);
    float nx0 = LvNoise(q + float2(0, e * 0.04)), nx1 = LvNoise(q - float2(0, e * 0.04));
    float ny0 = LvNoise(q + float2(e * 0.04, 0)), ny1 = LvNoise(q - float2(e * 0.04, 0));
    float2 curl = float2(nx0 - nx1, -(ny0 - ny1)) / (2 * e * 0.04);
    float2 lake = curl * 0.004 + _Flow.xy;
    return lerp(river, lake, _Flow.z);
}

// blackbody-like heat colour from a brightness: deep red -> orange -> yellow (no pink: the textures' colour is only a heat map)
float3 LvHeat(float L)
{
    float3 c = lerp(float3(0.55, 0.035, 0.0), float3(1.0, 0.26, 0.012), saturate(L * 2.2));
    c = lerp(c, float3(1.0, 0.52, 0.07), saturate(L * 2.2 - 1.0));
    return lerp(c, float3(1.0, 0.8, 0.35), saturate(L * 3.0 - 2.3));
}

struct LvSample { float3 crustAlb, crustEmi, moltenAlb, moltenEmi; float3 crustN, moltenN; float h; };

LvSample LvSampleAt(float2 uv)
{
    LvSample o;
    o.crustAlb = SAMPLE_TEXTURE2D(_CrustAlb, sampler_CrustAlb, uv).rgb;
    o.crustEmi = SAMPLE_TEXTURE2D(_CrustEmi, sampler_CrustAlb, uv).rgb;
    o.h = SAMPLE_TEXTURE2D(_CrustHgt, sampler_CrustAlb, uv).r;
    o.crustN = UnpackNormalScale(SAMPLE_TEXTURE2D(_CrustNrm, sampler_CrustAlb, uv), 1.4);
    float2 uvm = uv * 0.71 + 0.37;
    o.moltenAlb = SAMPLE_TEXTURE2D(_MoltenAlb, sampler_CrustAlb, uvm).rgb;
    o.moltenEmi = SAMPLE_TEXTURE2D(_MoltenEmi, sampler_CrustAlb, uvm).rgb;
    o.moltenN = UnpackNormalScale(SAMPLE_TEXTURE2D(_MoltenNrm, sampler_CrustAlb, uvm), 0.6);
    return o;
}

void GetSurfaceAndBuiltinData(FragInputs input, float3 V, inout PositionInputs posInput, out SurfaceData surfaceData, out BuiltinData builtinData RAY_TRACING_OPTIONAL_PARAMETERS)
{
    float3 os = TransformWorldToObject(input.positionRWS);
    float2 p = mul((float3x3)GetObjectToWorldMatrix(), os).xz;       // metres, world-oriented, object origin
    if (_Dome > 0.5) p = GetAbsolutePositionWS(input.positionRWS).xz + input.texCoord0.xy * 3.0;
    float t = _TimeParameters.x + _Flow.w;

    float speed = length(_Flow.xy);
    float2 d = speed > 1e-4 ? _Flow.xy / speed : float2(1, 0);
    float2 dp = float2(-d.y, d.x);
    float2 v = LvFlow(p, t);
    // texture frame: u along the mean flow (the textures' streaks run along u)
    float2 base = float2(dot(p, d), dot(p, dp)) / _Tile;
    float2 vr = float2(dot(v, d), dot(v, dp)) / _Tile;

    // two-phase flowmap
    float period = lerp(2.5, 7.0, _Flow.z);
    float ph0 = frac(t / period), ph1 = frac(t / period + 0.5);
    float wB = abs((0.5 - ph0) / 0.5);
    LvSample A = LvSampleAt(base - vr * ph0 * period);
    LvSample B = LvSampleAt(base - vr * ph1 * period + float2(0.43, 0.29));
    float3 crustAlb = lerp(A.crustAlb, B.crustAlb, wB), crustEmi = lerp(A.crustEmi, B.crustEmi, wB);
    float3 moltenAlb = lerp(A.moltenAlb, B.moltenAlb, wB), moltenEmi = lerp(A.moltenEmi, B.moltenEmi, wB);
    float3 crustN = normalize(lerp(A.crustN, B.crustN, wB)), moltenN = normalize(lerp(A.moltenN, B.moltenN, wB));
    float h = lerp(A.h, B.h, wB);

    // drifting cooling-crust field (advected with the mean flow, slowly reforming)
    float2 drift = p - _Flow.xy * t;
    float big = LvFbm(drift * 0.055 + float2(t * 0.01, -t * 0.007));
    float age = _Dome > 0.5 ? input.color.a : 0;
    float crustAmt = _Dome > 0.5 ? lerp(0.75, 0.2, age * age) : _CrustAmount;
    float crust = saturate((h * 0.75 + big * 0.9 - 1.3 + crustAmt * 1.5) * 5.0);

    // upwelling: slow soft swells where hot lava pushes up under the skin (normal bulge + a little more heat, no rings);
    // the bubbles that rise and burst are real meshes / particles (MirrorHdLava)
    float3 bump = 0; float boilE = 0;
    if (_Boil > 0 && _Dome < 0.5)
    {
        float2 bc = drift / 4.0; float2 ci = floor(bc), cf = frac(bc);
        [unroll] for (int j = -1; j <= 1; j++)
        [unroll] for (int i = -1; i <= 1; i++)
        {
            float2 g = float2(i, j); float2 hsh = LvHash2(ci + g);
            if (hsh.x > _Boil * 2) continue;
            float per = 4.0 + 5.0 * hsh.y;
            float s = sin(frac(t / per + hsh.x * 7.1) * 3.14159);          // 0 -> 1 -> 0
            float2 r = g + 0.25 + 0.5 * LvHash2(ci + g + 3.3) - cf;
            float dist = length(r) * 4.0; float R = 0.8 + 1.4 * hsh.y;
            float q = saturate(1 - dist / R); q = q * q * (3 - 2 * q);
            bump.xy += (length(r) > 1e-3 ? -r / length(r) : 0) * q * s * 0.9;
            boilE += q * s * 0.35;
            crust *= 1 - q * s * 0.6;
        }
    }

    // colours
    float rim = saturate(1 - abs(crust * 2 - 1) * 1.6);                   // where crust meets melt
    float pulse = 0.85 + 0.15 * sin(t * 0.8 + big * 9.0) + 0.1 * (LvNoise(p * 0.3 + t * 0.4) - 0.5);
    // deepen the texture colours (pow): dark reds stay red, only the hottest streaks go yellow-white under bloom
    float LM = dot(moltenEmi, float3(0.45, 0.45, 0.1)), LC = dot(crustEmi, float3(0.45, 0.45, 0.1));
    float hm = saturate(LM * 1.3 * pulse + boilE * 0.5), hc = saturate(LC * 1.4);
    float3 molten = LvHeat(hm) * (hm * hm * 4.5 + hm * 0.6);
    float3 crustGlow = LvHeat(hc * 0.8) * (hc * hc * 3.5 + hc * 0.3) * (0.8 + 0.4 * pulse);
    float3 e = lerp(molten, crustGlow, crust) + LvHeat(0.75) * rim * (0.6 + 1.6 * hm);
    if (_Dome > 0.5)
    {   // a skin of lava pushed up from below: dark-red cooled film, glowing seams, a hot ring where it leaves the melt,
        // and the stretched top heating up just before it bursts
        float rimD = 1 - saturate(input.texCoord0.y * 2.5);
        float seam = saturate(1 - abs(h - 0.5) * 6);
        float heatD = saturate(0.15 + rimD * 0.75 + seam * 0.45 * (0.3 + age) + pow(age, 4) * 0.5);
        e = LvHeat(heatD) * (heatD * heatD * 2.6 + 0.06);   // dim skin: the dome's shape reads from its glossy shading
        crust = 0.6 * (1 - age * age);
    }
    e *= _Glow;

    float3 albedo = lerp(moltenAlb * 0.05, crustAlb * 0.4, crust);
    float smooth = lerp(0.3, 0.2, crust);
    if (_Dome > 0.5) { albedo = float3(0.05, 0.02, 0.015); smooth = 0.7; }      // glossy skin: the sky and the glow reflect on it

    float flip = input.isFrontFace ? 1 : -1;
    float3 geomN = normalize(input.tangentToWorld[2]) * flip;
    float3 tn = normalize(lerp(moltenN, crustN, crust));
    // tangent frame: u along the flow on the (mostly horizontal) surface
    float3 T3 = normalize(float3(d.x, 0, d.y) - geomN * dot(float3(d.x, 0, d.y), geomN));
    float3 B3 = cross(geomN, T3);
    float3 n = normalize(T3 * tn.x + B3 * tn.y + geomN * tn.z);
    n = normalize(n + float3(bump.x, 0, bump.y) * 0.5);

    DFMFill(input, V, posInput, albedo, 1, n, geomN, smooth, 0, e, surfaceData, builtinData);
}
