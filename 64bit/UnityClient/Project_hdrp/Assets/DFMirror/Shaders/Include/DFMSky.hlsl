// DFMirror/Sky shared colour code (URP pass + HDRP sky renderer pass), split out of Sky.shader 2026-10-28 (HDRP port).
#ifndef DFM_SKY_INCLUDED
#define DFM_SKY_INCLUDED
#ifdef UNITY_COLORSPACE_GAMMA
    #define DFM_COLORSPACE_DOUBLE 2.0
#else
    #define DFM_COLORSPACE_DOUBLE 4.59479380 // = Skybox/Cubemap's unity_ColorSpaceDouble in linear space
#endif
TEXTURECUBE(_Tex); SAMPLER(sampler_Tex);
TEXTURE2D(_NoiseTex); SAMPLER(sampler_NoiseTex);
TEXTURE2D(_MoonTexA); TEXTURE2D(_MoonTexB); TEXTURE2D(_MoonTexC); SAMPLER(sampler_MoonTexA);
CBUFFER_START(UnityPerMaterial)
    float4 _Tex_HDR;
    half4 _Tint;
    half _Exposure;
    float _Rotation;
CBUFFER_END
// set per frame by MirrorSky (global-free: material vectors, linear colours)
float4 _BakedSun;        // xyz = baked sun direction in cubemap space, w = cos of the paint-out radius (2 = off)
float4 _SunDirV;         // xyz = direction TO the sun, w = angular radius (rad)
float4 _SunCol;          // rgb = disc colour (linear, HDR), a = glare strength
// GOD RAYS HOOK: _SunDirV / _SunCol are the one sun (= RenderSettings.sun direction by day); a light-shaft pass can
// take the sun's screen position from _SunDirV and its visibility from MirrorEnvironment.SunVisibility.
float4 _MoonDirA, _MoonColA, _MoonDirB, _MoonColB, _MoonDirC, _MoonColC; // dir xyz + angular radius w; colour rgb + visibility a
float4 _StarParams;      // x = visibility, y = time (s), z = star rotation angle (rad, about Z), w = density threshold
float4 _NightCol;        // rgb = night zenith colour (linear), a = night blend (0 day .. 1 night)
float4 _CloudParams;     // x = coverage 0..1, y = darkness 0..1, z = opacity, w = lightning flash
float4 _CloudOffset;     // xy = layer offset (uv), zw = detail offset
float4 _CloudLit, _CloudShade; // linear colours of the lit tops / shaded bases; a = overcast blend of the base sky
float4 _Overcast;        // rgb = overcast sky colour (linear), a = amount

float3 RotY(float3 d, float deg)
{
    float a = deg * PI / 180.0, s = sin(a), c = cos(a);
    return float3(c * d.x - s * d.z, d.y, s * d.x + c * d.z);
}
half3 Cube(float3 d) { return DecodeHDREnvironment(SAMPLE_TEXTURECUBE_LOD(_Tex, sampler_Tex, d, 0), _Tex_HDR); }
float Hash13(float3 p) { p = frac(p * 0.1031); p += dot(p, p.zyx + 31.32); return frac((p.x + p.y) * p.z); }
float3 Hash33(float3 p)
{
    p = float3(dot(p, float3(127.1, 311.7, 74.7)), dot(p, float3(269.5, 183.3, 246.1)), dot(p, float3(113.5, 271.9, 124.6)));
    return frac(sin(p) * 43758.5453);
}

// one moon: disc lit from the sun (phase), a soft halo; returns rgb, alpha in a (disc coverage)
half4 Moon(float3 d, float4 dirR, float4 col, float3 toSun, TEXTURE2D_PARAM(tex, smp))
{
    float3 md = dirR.xyz; float rad = dirR.w;
    float c = dot(d, md);
    float haloW = 0.006 + rad * 0.35;           // halo e-fold (rad): ~0.35 deg + a third of the radius
    if (c < cos(rad + haloW * 5)) return 0;
    float3 t = d - md * c;                       // tangent offset, length = sin(angle)
    float r = length(t) / sin(rad);              // 0 centre .. 1 rim
    float3 right = normalize(cross(abs(md.y) > 0.99 ? float3(1, 0, 0) : float3(0, 1, 0), md));
    float3 up = cross(md, right);
    float2 uv = float2(dot(t, right), dot(t, up)) / sin(rad);
    float aa = max(fwidth(r), 1e-3);
    float disc = 1 - smoothstep(1 - aa, 1 + aa, r);
    half3 o = 0;
    if (disc > 0)
    {
        float rr = saturate(r);
        float3 n = normalize(t / sin(rad) - md * sqrt(1 - rr * rr)); // sphere normal facing the viewer
        float lit = smoothstep(-0.04, 0.12, dot(n, toSun));
        // the game's own moon texture wrapped on the visible hemisphere (lat-long)
        float nz = sqrt(saturate(1 - dot(uv, uv)));
        float2 tuv = float2(atan2(uv.x, nz) / (2 * PI) + 0.5, asin(clamp(uv.y, -1, 1)) / PI + 0.5);
        half4 tx = SAMPLE_TEXTURE2D_LOD(tex, smp, tuv, 0);
        half bright = max(col.r, max(col.g, col.b));
        half3 albedo = lerp(col.rgb * 0.3, tx.rgb * 1.6 * bright, tx.a);
        float limb = lerp(0.7, 1, nz);
        o = albedo * limb * (lit + 0.04);  // + a little light on the dark side
    }
    // halo, scaled by the lit fraction (dot of view-to-moon and to-sun: full moon ~ opposite the sun)
    float litFrac = saturate(0.5 - 0.5 * dot(md, toSun));
    float ang = acos(clamp(c, -1, 1));
    float halo = exp(-max(ang - rad, 0) / haloW) * 0.025 * litFrac; // subtle (was 0.12 over rad * 8: read as a glare)
    o += col.rgb * halo * (1 - disc);
    return half4(o, disc * col.a);          // rgb carries the visibility, a = how much it hides the sky behind
}

half4 DFMSkyColor(float3 d)
{
    float3 cd = RotY(d, -_Rotation);             // cubemap space (Skybox/Cubemap rotates the direction the same way)
    half3 base = Cube(cd);
    // paint out the sun baked into the HDR (SUN FIX 2026-10-26): inside the paint-out radius the sky is replaced by a smooth
    // Shepard interpolation of 8 slightly blurred samples on a ring just outside it (the old version took the darker of
    // two samples 9 deg of Y rotation away - at 71 deg elevation only ~3 deg of arc, still inside the glow - and was aimed
    // at +X while the HDR's sun is at +Z, so the baked sun stayed fully visible: a second sun)
    float bc = dot(cd, _BakedSun.xyz);
    if (bc > _BakedSun.w)
    {
        float3 bs = _BakedSun.xyz;
        float3 t1 = normalize(cross(bs, abs(bs.y) > 0.99 ? float3(1, 0, 0) : float3(0, 1, 0))), t2 = cross(bs, t1);
        float R = acos(_BakedSun.w), Rr = R * 1.12, cr = cos(Rr), sr = sin(Rr);
        float2 pp = float2(dot(cd, t1), dot(cd, t2));
        half3 acc = 0, lo = 1e4; float wsum = 0;
        [unroll] for (int k = 0; k < 8; k++)
        {
            float th = k * (PI / 4);
            float2 q = float2(cos(th), sin(th)) * sr;
            half3 smp = DecodeHDREnvironment(SAMPLE_TEXTURECUBE_LOD(_Tex, sampler_Tex, bs * cr + t1 * q.x + t2 * q.y, 2), _Tex_HDR);
            float2 dq = pp - q; float wk = 1 / (dot(dq, dq) + 1e-4);
            acc += smp * wk; wsum += wk; if (dot(smp, 1) < dot(lo, 1)) lo = smp;
        }
        half3 rep = lerp(lo, acc / wsum, 0.3);  // mostly the clear sky of the ring (the photo has clouds around its sun)
        float ang = acos(clamp(bc, -1, 1));
        float m = 1 - smoothstep(R * 0.6, R, ang);
        base = lerp(base, min(base, rep), m);
    }
    half3 col = base * _Tint.rgb * DFM_COLORSPACE_DOUBLE * _Exposure;

    float up = d.y;
    float horizon = saturate(up * 5 + 0.15);     // 0 at / below the horizon
    // overcast: the pictured clouds disappear under a grey sky, darker overhead under storm
    col = lerp(col, _Overcast.rgb * lerp(1.08, 0.85, saturate(up)), _Overcast.a);
    // night gradient (adds a little blue so the night sky is not pure black)
    // night: a dark blue gradient replaces the pictured day sky (its clouds stay as faint shapes)
    half3 nightSky = _NightCol.rgb * lerp(1.6, 0.7, saturate(up)) + col * 0.2;
    col = lerp(col, nightSky, _NightCol.a);

    float3 toSun = _SunDirV.xyz;

    // stars, turning with the sun's orbit (about Z: the game's sun rises at +X in the X/Y plane)
    if (_StarParams.x > 0.001 && up > -0.05)
    {
        float s = sin(_StarParams.z), c = cos(_StarParams.z);
        float3 sd = float3(c * d.x + s * d.y, -s * d.x + c * d.y, d.z);
        float3 p = sd * 190;
        float3 cell = floor(p);
        float h = Hash13(cell);
        if (h > _StarParams.w)
        {
            float3 jit = (Hash33(cell) - 0.5) * 0.5;
            float3 f = frac(p) - 0.5 - jit;
            f -= sd * dot(f, sd);                // distance on the sphere, not through it
            float px = max(length(fwidth(p)), 1e-4);
            float rad = max(0.07, px * 0.75);
            float b = pow((h - _StarParams.w) / (1 - _StarParams.w), 2.2) * 2.2 + 0.12;
            float star = exp(-dot(f, f) / (rad * rad)) * b * saturate(0.07 / rad) * saturate(0.07 / rad) * 1.6;
            float tw = 0.75 + 0.25 * sin(_StarParams.y * (2.5 + h * 6) + h * 91);
            half3 tint = lerp(half3(0.75, 0.85, 1.15), half3(1.15, 0.95, 0.75), frac(h * 37.1));
            col += tint * star * tw * _StarParams.x * saturate(up * 6);
        }
    }

    // moons (behind the clouds)
    half4 mC = Moon(d, _MoonDirC, _MoonColC, toSun, TEXTURE2D_ARGS(_MoonTexC, sampler_MoonTexA));
    half4 mA = Moon(d, _MoonDirA, _MoonColA, toSun, TEXTURE2D_ARGS(_MoonTexA, sampler_MoonTexA));
    half4 mB = Moon(d, _MoonDirB, _MoonColB, toSun, TEXTURE2D_ARGS(_MoonTexB, sampler_MoonTexA));
    col = col * (1 - mC.a) + mC.rgb;
    col = col * (1 - mA.a) + mA.rgb;
    col = col * (1 - mB.a) + mB.rgb;

    // sun disc + glare where the directional light is
    float sc = dot(d, toSun);
    float sunAng = acos(clamp(sc, -1, 1));
    float aaS = max(fwidth(sunAng), 1e-4);
    float disc = 1 - smoothstep(_SunDirV.w - aaS, _SunDirV.w + aaS, sunAng);
    float glare = pow(saturate(sc), 900) * 1.2 + pow(saturate(sc), 60) * 0.18;
    float sunHoriz = saturate(up * 12 + 0.5);

    // cloud layer: a plane above the camera, uv = d.xz / d.y
    float cover = _CloudParams.x, dark = _CloudParams.y;
    half cloudA = 0; half3 cloudC = 0;
    if (up > 0.005 && _CloudParams.z > 0.001)
    {
        float2 uv = d.xz / (up + 0.06);
        float n1 = SAMPLE_TEXTURE2D(_NoiseTex, sampler_NoiseTex, uv * 0.2 + _CloudOffset.xy).r;
        float n2 = SAMPLE_TEXTURE2D(_NoiseTex, sampler_NoiseTex, uv * 0.7 + _CloudOffset.zw).g;
        float dens = n1 * 0.72 + n2 * 0.28;
        float thr = lerp(0.8, 0.16, cover);
        float a = saturate((dens - thr) / lerp(0.16, 0.32, cover));
        a = a * (2 - a);                          // fuller cores
        float fade = saturate(up * 4.5);           // dissolve into the horizon haze / fog dome
        cloudA = a * fade * _CloudParams.z;
        // thicker = darker underside; light scattered towards the sun at the thin edges
        float thick = saturate((dens - thr) * 2.5);
        half3 c = lerp(_CloudLit.rgb, _CloudShade.rgb, saturate(thick * (0.55 + 0.45 * dark)));
        float fwd = pow(saturate(sc), 6) * (1 - thick) * (1 - dark);
        c += _SunCol.rgb * 0.035 * fwd * sunHoriz;
        c += half3(0.7, 0.75, 0.95) * _CloudParams.w * (0.35 + 0.9 * n2) ; // lightning lights the cloud bases
        cloudC = c;
    }
    // the overcast sky itself flashes too
    col += half3(0.55, 0.6, 0.8) * _CloudParams.w * 0.5 * _Overcast.a;

    half sunVis = (1 - cloudA * 0.97) * (1 - _Overcast.a * 0.9) * sunHoriz;
    col += _SunCol.rgb * disc * sunVis;
    col += _SunCol.rgb * glare * _SunCol.a * (1 - _Overcast.a * 0.85) * sunHoriz * (1 - cloudA * 0.6) * 0.06;
    col = lerp(col, cloudC, cloudA);
    return half4(max(col, 0), 1);
}
#endif
