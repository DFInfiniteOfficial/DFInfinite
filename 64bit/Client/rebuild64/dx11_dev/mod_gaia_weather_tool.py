"""Gaia weather import for the Darkfall Infinite DX11 mod_gaia_weather module.

READ-ONLY on the Unity project (Character Controller22): the Gaia Lighting System Profile (.asset YAML) and the Gaia
weather textures are copied with shutil.copy2 (real copies, never links) into rebuild64/assets_enhanced/gaia_weather/
source, and everything below is converted FROM THE COPIES:

 * Procedural Worlds Sky profile: clear time-of-day curves (TODSunColor/TODSunIntensity/TODAmbient*/TODFogColor/
   TODSkyboxExposure/TODCloud*/CloudDomeBrightness) and the m_pwSkyWeatherData rain + snow WeatherSettings (same
   quantities as weather curves) averaged over Gaia time windows around 0.3 / 0.5 / 0.7 / 0.0 (Morning / Day / Evening / Night)
   -> per-weather multipliers (weather / clear) for sun, ambient, fog, skybox exposure, fog chroma, cloud values,
   plus m_weatherFadeDuration and the thunder settings -> dx11_dev/src/mod_gaia_weather_presets.inc
 * Textures (uncompressed DDS, DX10 header, full mip chain):
     rain_streak.dds   R8G8B8A8  32x256  one column of Gaia Rain.png (0x233 rain main texture override)
     snow_flake.dds    R8G8B8A8  64x64   one flake of Gaia SnowFlakes_A.png (0x233 snow main texture override)
     lightning.dds     R8        1024    Gaia LightningAtlas.png (4 bolts side by side)
     storm_clouds.dds  R8G8B8A8  1024    Gaia PW_VFX_CloudMask.hdr (3 tiling cloud-noise layers in RGB)
     rain_map.dds      R8G8B8A8  512     Gaia TOD_RainMapRGBA.png (wet-surface ripple/streak map for world shaders)
 * MANIFEST.json: source path, package, licence, sha256 of every copy and every output.

No Unity/Gaia shader code or script code is used: only numbers from the profile and pixels from the textures.
Run:  python -I mod_gaia_weather_tool.py
"""
import hashlib, json, os, re, shutil, struct, time
from pathlib import Path
os.environ["OPENCV_IO_ENABLE_OPENEXR"] = "1"
import numpy as np
import cv2
import yaml

import sys, pathlib
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi
# Unity project holding the Gaia / Procedural Worlds packages (read only): machine setting DFI_GAIA_UNITY_PROJECT.
UNITY = Path(dfi.require("DFI_GAIA_UNITY_PROJECT")) / "Assets"
GAIA = UNITY / "_World Assets" / "Procedural Worlds" / "Gaia"
PROFILE = GAIA / "Lighting" / "Gaia Lighting System Profile.asset"
WVFX = GAIA / "Gaia Pro" / "Weather" / "VFX" / "Textures"
STORM = GAIA / "Gaia Pro" / "HDRP Time Of Day" / "Content Resources" / "Weather"
SRC = {
    "rain": WVFX / "Rain.png",
    "snow": STORM / "Snow Storm" / "Textures" / "SnowFlakes_A.png",
    "lightning": STORM / "Rain Storm" / "Textures" / "LightningAtlas.png",
    "clouds": WVFX / "PW_VFX_CloudMask.hdr",
    "rainmap": STORM / "Rain Storm" / "Textures" / "TOD_RainMapRGBA.png",
}
OUT = (dfi.REBUILD64 / 'assets_enhanced/gaia_weather')
INC = (dfi.REBUILD64 / 'dx11_dev/src/mod_gaia_weather_presets.inc')
LICENCE = "Unity Asset Store EULA (Standard Unity Asset Store licence), owner-owned purchase; in-game use only, no redistribution of source files"
PACKAGE = "Gaia Pro (Procedural Worlds) - Lighting / Weather (PW Sky weather, HDRP Time Of Day weather textures)"
STATES = [("Morning", 0.25), ("Day", 0.5), ("Evening", 0.75), ("Night", 0.0)]
DXGI_R8G8B8A8 = 28
DXGI_R8 = 61


def sha(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def copy(src, sources):
    dst = OUT / "source" / src.name
    if not dst.exists() or dst.stat().st_size != src.stat().st_size:
        shutil.copy2(src, dst)
    assert not dst.is_symlink()
    sources.append({"source": str(src), "copy": str(dst.relative_to(OUT.parent)), "bytes": dst.stat().st_size, "sha256": sha(dst)})
    return dst

# ------------------------------------------------------------------------------------------------ profile

def load_profile(path):
    text = path.read_text(encoding="utf-8")
    text = re.sub(r"^%TAG.*$", "", text, flags=re.M)
    text = re.sub(r"^--- !u!.*$", "---", text, flags=re.M)
    docs = [d for d in yaml.safe_load_all(text) if d]
    mono = docs[0]["MonoBehaviour"]
    for key, value in mono.items():
        if isinstance(value, list) and value and isinstance(value[0], dict) and "m_typeOfLighting" in value[0]:
            return {p["m_typeOfLighting"]: p for p in value}
    raise RuntimeError("no lighting profiles in " + str(path))


def curve(c, t):
    """Unity AnimationCurve (Hermite between keys with in/out slopes; clamp outside)."""
    keys = c["m_Curve"]
    if not keys:
        return 0.0
    if t <= keys[0]["time"]:
        return float(keys[0]["value"])
    if t >= keys[-1]["time"]:
        return float(keys[-1]["value"])
    for a, b in zip(keys, keys[1:]):
        if a["time"] <= t <= b["time"]:
            dt = b["time"] - a["time"]
            if dt <= 0:
                return float(b["value"])
            s = (t - a["time"]) / dt
            m0 = float(a.get("outSlope", 0)) * dt
            m1 = float(b.get("inSlope", 0)) * dt
            if not np.isfinite(m0) or not np.isfinite(m1):
                return float(a["value"])  # constant (stepped) tangent
            h00 = 2 * s**3 - 3 * s**2 + 1; h10 = s**3 - 2 * s**2 + s; h01 = -2 * s**3 + 3 * s**2; h11 = s**3 - s**2
            return float(h00 * a["value"] + h10 * m0 + h01 * b["value"] + h11 * m1)
    return float(keys[-1]["value"])


def gradient(g, t):
    n = int(g["m_NumColorKeys"])
    keys = [(g["ctime%d" % i] / 65535.0, [g["key%d" % i][c] for c in "rgb"]) for i in range(n)]
    if t <= keys[0][0]:
        return keys[0][1]
    if t >= keys[-1][0]:
        return keys[-1][1]
    for (ta, ca), (tb, cb) in zip(keys, keys[1:]):
        if ta <= t <= tb:
            if int(g.get("m_Mode", 0)) == 1:  # fixed
                return cb
            s = 0 if tb == ta else (t - ta) / (tb - ta)
            return [ca[i] + (cb[i] - ca[i]) * s for i in range(3)]
    return keys[-1][1]


def lum(c):
    return 0.2126 * c[0] + 0.7152 * c[1] + 0.0722 * c[2]


def presets(profile):
    """Each state is averaged over a window of Gaia time (the exact sunrise/sunset instants have ~0 clear sun, which
    would make ratios meaningless): Morning 0.27-0.33, Day 0.45-0.55, Evening 0.67-0.73, Night 0.95-1.05 (wrapped).
    Multipliers = weather / clear luminance of the window means, clamped to [0.05, 2] (dome brightness to [0.05, 4])."""
    pw = profile["Procedural Worlds Sky"]
    sky = pw["m_pwSkyAtmosphereData"]
    wd = pw["m_pwSkyWeatherData"]
    weathers = {"rain": wd["m_rainSettings"]["m_rainWeatherSettings"], "snow": wd["m_snowSettings"]["m_snowWeatherSettings"]}
    windows = {"Morning": (0.27, 0.33), "Day": (0.45, 0.55), "Evening": (0.67, 0.73), "Night": (0.95, 1.05)}
    out = {"fadeSeconds": float(wd.get("m_weatherFadeDuration", 30)), "windows": windows, "weathers": {}}
    tri = lambda src, pre, t: [(0.6 * a + 0.35 * b + 0.05 * c) for a, b, c in zip(gradient(src[pre + "SkyColor"], t), gradient(src[pre + "EquatorColor"], t), gradient(src[pre + "GroundColor"], t))]
    for name, w in weathers.items():
        rows = []
        for state, _ in STATES:
            lo, hi = windows[state]
            ts = [(lo + (hi - lo) * k / 12.0) % 1.0 for k in range(13)]
            mean = lambda f: np.mean([f(t) for t in ts], axis=0).tolist()
            clear_sun = mean(lambda t: [x * curve(sky["TODSunIntensity"], t) for x in gradient(sky["TODSunColor"], t)])
            wet_sun = mean(lambda t: [x * curve(w["m_sunIntensity"], t) for x in gradient(w["m_sunColor"], t)])
            clear_amb = mean(lambda t: [x * curve(sky["TODAmbientIntensity"], t) for x in tri(sky, "TODAmbient", t)])
            wet_amb = mean(lambda t: [x * curve(w["m_ambientIntensity"], t) for x in tri(w, "m_ambient", t)])
            clear_fog = mean(lambda t: gradient(sky["TODFogColor"], t)); wet_fog = mean(lambda t: gradient(w["m_fogColor"], t))
            sc = lambda key, src=w: float(mean(lambda t: [curve(src[key], t)])[0])
            ratio = lambda a, b, top=2.0: float(np.clip(lum(a) / max(lum(b), 1e-5), 0.05, top))
            rows.append({
                "state": state, "window": [lo, hi],
                "sunMul": ratio(wet_sun, clear_sun), "ambientMul": ratio(wet_amb, clear_amb), "fogMul": ratio(wet_fog, clear_fog),
                "exposureMul": float(np.clip(sc("m_skyboxExposure") / max(sc("TODSkyboxExposure", sky), 1e-5), 0.05, 2.0)),
                "sunColor": wet_sun, "ambientColor": wet_amb, "fogColor": wet_fog,
                "cloudDensity": sc("m_cloudDensity"), "cloudThickness": sc("m_cloudThickness"),
                "cloudDomeBrightness": sc("m_cloudDomeBrightness"), "clearDomeBrightness": sc("CloudDomeBrightness", sky),
                "domeMul": float(np.clip(sc("m_cloudDomeBrightness") / max(sc("CloudDomeBrightness", sky), 1e-5), 0.05, 4.0)),
                "particleAlpha": sc("m_weatherParticleAlpha"), "bloom": sc("m_fXBloomIntensity"),
                "clear": {"sun": clear_sun, "ambient": clear_amb, "fog": clear_fog},
            })
        out["weathers"][name] = rows
    th = wd["m_thunderSettings"]
    out["thunder"] = {"waitSeconds": float(th["ThunderWaitDuration"]), "chance": float(th["m_thunderChance"]),
                      "color": [th["ThunderLightColor"][c] for c in "rgb"], "intensity": float(th["ThunderLightIntensity"])}
    return out


# ------------------------------------------------------------------------------------------------ textures

def mips(img):
    chain = [img]
    while chain[-1].shape[0] > 1 or chain[-1].shape[1] > 1:
        h, w = chain[-1].shape[:2]
        chain.append(cv2.resize(chain[-1], (max(1, w // 2), max(1, h // 2)), interpolation=cv2.INTER_AREA))
    return chain


def write_dds(path, img, fmt):
    """img: uint8 HxWx4 (RGBA) or HxW (R8). DX10 header, full mip chain."""
    chain = mips(img)
    h, w = img.shape[:2]
    bpp = 4 if fmt == DXGI_R8G8B8A8 else 1
    header = bytearray(148)
    header[0:4] = b"DDS "
    struct.pack_into("<IIIIIII", header, 4, 124, 0x1 | 0x2 | 0x4 | 0x1000 | 0x20000 | 0x8, h, w, w * bpp, 0, len(chain))
    struct.pack_into("<II4s", header, 76, 32, 0x4, b"DX10")
    struct.pack_into("<I", header, 108, 0x1000 | 0x400000 | 0x8)
    struct.pack_into("<IIIII", header, 128, fmt, 3, 0, 1, 0)
    with open(path, "wb") as f:
        f.write(header)
        for m in chain:
            f.write(np.ascontiguousarray(m).tobytes())


def read(path):
    im = cv2.imread(str(path), cv2.IMREAD_UNCHANGED)
    if im is None:
        raise RuntimeError("cannot read " + str(path))
    return im


def to8(im):
    if im.dtype == np.uint16:
        return (im.astype(np.float32) / 257.0 + 0.5).astype(np.uint8)
    if im.dtype != np.uint8:
        return np.clip(im * 255.0 + 0.5, 0, 255).astype(np.uint8)
    return im


def rgba(im):  # OpenCV BGR(A) -> RGBA
    if im.ndim == 2:
        return np.dstack([im, im, im, np.full_like(im, 255)])
    if im.shape[2] == 3:
        return np.dstack([im[..., 2], im[..., 1], im[..., 0], np.full(im.shape[:2], 255, im.dtype)])
    return np.dstack([im[..., 2], im[..., 1], im[..., 0], im[..., 3]])


def make_rain(src):
    im = rgba(to8(read(src)))
    a = im[..., 3].astype(np.float32)
    # the column (64 px wide) with the most drop coverage; one streak strip like the original 32x256 drip texture
    cols = a.sum(axis=0)
    best, bx = -1, 0
    for x in range(0, im.shape[1] - 64, 4):
        s = cols[x:x + 64].sum()
        if s > best:
            best, bx = s, x
    strip = im[:, bx:bx + 64].copy()
    strip[..., :3] = 255  # Gaia's drops are white-on-alpha; colour comes from the authored MainColor
    out = cv2.resize(strip, (32, 256), interpolation=cv2.INTER_AREA)
    # Gaia's alpha peaks at ~0.58; normalise the peak to 1 (the renderer scales intensity through MainColor alpha)
    al = out[..., 3].astype(np.float32)
    out[..., 3] = np.clip(al * (255.0 / max(al.max(), 1)), 0, 255).astype(np.uint8)
    return out, {"column_x": bx, "column_w": 64}


def make_snow(src):
    im = to8(read(src))
    h, w = im.shape[:2]
    q = im[: h // 2, : w // 2]
    if q.ndim == 3:
        q = q[..., 0]
    q = cv2.resize(q, (64, 64), interpolation=cv2.INTER_AREA)
    return np.dstack([np.full_like(q, 255)] * 3 + [q]), {"quadrant": "top-left"}


def make_lightning(src):
    im = to8(read(src))
    if im.ndim == 3:
        im = im[..., 0]
    return im, {"bolts": 4, "layout": "4 columns, full height"}


def make_clouds(src):
    im = read(src).astype(np.float32)  # BGR float [0,1]
    im = cv2.resize(im, (1024, 1024), interpolation=cv2.INTER_AREA)
    return rgba(to8(np.clip(im, 0, 1))), {"channels": "RGB = three tiling cloud-noise layers"}


def make_rainmap(src):
    im = rgba(to8(read(src)))
    return cv2.resize(im, (512, 512), interpolation=cv2.INTER_AREA), {"channels": "Gaia TOD rain map RGBA (ripple / droplet / streak layers)"}


def cvec(v):
    return "{%.6ff,%.6ff,%.6ff}" % tuple(v)


def main():
    (OUT / "source").mkdir(parents=True, exist_ok=True)
    (OUT / "preview").mkdir(parents=True, exist_ok=True)
    sources = []
    prof_copy = copy(PROFILE, sources)
    copies = {k: copy(v, sources) for k, v in SRC.items()}
    p = presets(load_profile(prof_copy))
    outputs = []
    jobs = [("rain_streak.dds", make_rain, "rain", DXGI_R8G8B8A8), ("snow_flake.dds", make_snow, "snow", DXGI_R8G8B8A8),
            ("lightning.dds", make_lightning, "lightning", DXGI_R8), ("storm_clouds.dds", make_clouds, "clouds", DXGI_R8G8B8A8),
            ("rain_map.dds", make_rainmap, "rainmap", DXGI_R8G8B8A8)]
    for name, fn, key, fmt in jobs:
        img, info = fn(copies[key])
        write_dds(OUT / name, img, fmt)
        prev = img if img.ndim == 2 else cv2.cvtColor(img, cv2.COLOR_RGBA2BGRA)
        cv2.imwrite(str(OUT / "preview" / name.replace(".dds", ".png")), prev)
        outputs.append({"file": name, "from": copies[key].name, "format": "R8G8B8A8_UNORM" if fmt == DXGI_R8G8B8A8 else "R8_UNORM",
                        "size": [int(img.shape[1]), int(img.shape[0])], "bytes": (OUT / name).stat().st_size, "sha256": sha(OUT / name), **info})
    # ---- presets .inc
    L = ["// GENERATED by dx11_dev/mod_gaia_weather_tool.py from the Gaia Lighting System Profile (Procedural Worlds Sky:",
         "// m_pwSkyAtmosphereData TOD curves = clear, m_pwSkyWeatherData rain/snow WeatherSettings). Do not edit; rerun the tool.",
         "// Rows: Morning (Gaia t 0.27-0.33), Day (0.45-0.55), Evening (0.67-0.73), Night (0.95-1.05) window means. Multipliers = weather / clear luminance.",
         "inline const std::array<GaiaWeatherPreset,2>& gaiaWeatherPresets(){static const std::array<GaiaWeatherPreset,2> p{{"]
    for name in ("rain", "snow"):
        rows = p["weathers"][name]
        L.append(" {\"%s\",{{" % name)
        for r in rows:
            L.append("  {%.6ff,%.6ff,%.6ff,%.6ff,%s,%s,%s,%.6ff,%.6ff,%.6ff,%.6ff,%.6ff}," % (
                r["sunMul"], r["ambientMul"], r["fogMul"], r["exposureMul"], cvec(r["sunColor"]), cvec(r["ambientColor"]), cvec(r["fogColor"]),
                r["cloudDensity"], r["cloudThickness"], r["domeMul"], r["particleAlpha"], r["bloom"]))
        L.append(" }}},")
    L.append("}};return p;}")
    th = p["thunder"]
    L.append("inline constexpr GaiaThunderPreset gaiaThunderPreset{%.6ff,%.6ff,%s,%.6ff};" % (th["waitSeconds"], th["chance"], cvec(th["color"]), th["intensity"]))
    L.append("inline constexpr float gaiaWeatherFadeSeconds=%.6ff;" % p["fadeSeconds"])
    INC.write_text("\n".join(L) + "\n", encoding="utf-8")
    manifest = {
        "folder": "gaia_weather", "generated": time.strftime("%Y-%m-%d %H:%M:%S"),
        "tool": "dx11_dev/mod_gaia_weather_tool.py (PyYAML profile parse, OpenCV/numpy texture conversion)",
        "package": PACKAGE, "licence": LICENCE,
        "unity_project": str(UNITY.parent), "unity_project_modified": False,
        "shader_code_used": "none (data only: profile numbers, texture pixels)",
        "ship": [o["file"] for o in outputs], "do_not_ship": ["source/ (EULA: no redistribution of source files)", "preview/"],
        "sources": sources, "outputs": outputs, "presets": p,
    }
    (OUT / "MANIFEST.json").write_text(json.dumps(manifest, indent=1), encoding="utf-8")
    for name in ("rain", "snow"):
        for r in p["weathers"][name]:
            print(name, r["state"], "sun x%.3f amb x%.3f fog x%.3f exp x%.3f cloud %.2f/%.2f dome x%.2f alpha %.2f" % (
                r["sunMul"], r["ambientMul"], r["fogMul"], r["exposureMul"], r["cloudDensity"], r["cloudThickness"],
                r["domeMul"], r["particleAlpha"]))
    print("thunder", th, "fade", p["fadeSeconds"])
    print("wrote", INC, "and", OUT / "MANIFEST.json")


if __name__ == "__main__":
    main()
