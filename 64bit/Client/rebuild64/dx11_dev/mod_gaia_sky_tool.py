"""Gaia sky + lighting import for the Darkfall Infinite DX11 mod_gaia_sky module.

READ-ONLY on the Unity project (Character Controller22): the Gaia lighting system profile (.asset YAML), the builtin
post-processing profiles and the HDRI panoramas are copied with shutil.copy2 (real copies) into
rebuild64/assets_enhanced/gaia_sky/source, and everything below is converted FROM THE COPIES:

 * Gaia lighting profiles Morning / Day / Evening / Night -> numeric values (sun colour/intensity/pitch, kelvin, skybox
   tint/exposure, sun size/convergence, trilight ambient, fog mode/colour/density/start/end, skybox fog gradient,
   post-process exposure + colour-grading/bloom/vignette values) -> dx11_dev/src/mod_gaia_sky_profiles.inc
 * HDRI panoramas (equirectangular .hdr) -> cubemap DDS (DX10 header, DXGI R9G9B9E5_SHAREDEXP, full mip chain) after
   removing the baked sun/moon CORE (inpainted; the glow stays) so the renderer can draw the sun where Darkfall's sun is.
   Per sky: anchor azimuth/elevation of the baked light (the renderer rotates the sky about Y so the anchor faces
   Darkfall's sun/moon), log-average luminance of the upper hemisphere (exposure key), horizon colour and SH9 radiance
   coefficients (the C++ test recomputes SH9 from the DDS and compares).
 * MANIFEST.json: source path, package, licence, sha256 of every copy, output format/size.

No Unity/Gaia shader code is used; the conversion (equirect -> cube, shared-exponent packing, SH projection) is the
standard public math. Run:  python -I mod_gaia_sky_tool.py
"""
import hashlib, json, math, re, shutil, struct, time
from pathlib import Path
import numpy as np
import cv2

import sys, pathlib
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi
# Unity project holding the Gaia / Procedural Worlds packages (read only): machine setting DFI_GAIA_UNITY_PROJECT.
UNITY = Path(dfi.require("DFI_GAIA_UNITY_PROJECT")) / "Assets"
GAIA = UNITY / "_World Assets" / "Procedural Worlds" / "Gaia"
PROFILE = GAIA / "Lighting" / "Gaia Lighting System Profile.asset"
PP_DIR = GAIA / "Lighting" / "Content Resources" / "Post Processing Profiles" / "Post Processing - Builtin" / "Gaia Default Post Processing Profiles"
SKY_DIR = GAIA / "Lighting" / "Content Resources" / "Skyboxes"
OUT = (dfi.REBUILD64 / 'assets_enhanced/gaia_sky')
INC = (dfi.REBUILD64 / 'dx11_dev/src/mod_gaia_sky_profiles.inc')
LICENCE = "Unity Asset Store EULA (Standard Unity Asset Store licence), owner-owned purchase; in-game use only, no redistribution of source files"
PACKAGE = "Gaia Pro (Procedural Worlds) - Lighting"
R9G9B9E5 = 67

# name, file, face size, (anchor search: "max" = brightest pixel), mask core radius deg (0 = none)
SKIES = [
    ("day", "GaiaSampleDay.hdr", 1024, 4.0),
    ("morning_evening", "GaiaSampleMorningAndEvening.hdr", 1024, 0.0),
    ("evening_clear", "PW_Sky_Evening_Clear.hdr", 1024, 2.5),
    ("night", "GaiaSampleNight.hdr", 512, 2.0),
]
STATES = ["Morning", "Day", "Evening", "Night"]


def sha(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def copy(src: Path, manifest_sources):
    dst = OUT / "source" / src.name
    if not dst.exists() or dst.stat().st_size != src.stat().st_size:
        shutil.copy2(src, dst)  # real copy, never a link
    assert not dst.is_symlink()
    manifest_sources.append({"source": str(src), "copy": str(dst.relative_to(OUT.parent)), "bytes": dst.stat().st_size, "sha256": sha(dst)})
    return dst

# ------------------------------------------------------------------------------------------------ profile parsing

def col(s):
    m = re.search(r"r: ([-\d.e]+), g: ([-\d.e]+), b: ([-\d.e]+)", s)
    return [float(m.group(i)) for i in (1, 2, 3)]


def parse_profiles(text):
    blocks = re.split(r"\n  - m_typeOfLighting: ", text)
    out = {}
    for b in blocks[1:]:
        name = b.split("\n", 1)[0].strip()
        if name not in STATES:
            continue
        def f(key):
            m = re.search(r"\n    " + key + r": ([^\n]+)", b)
            return m.group(1).strip()
        out[name] = {
            "sunColor": col(f("m_sunColor")), "sunIntensity": float(f("m_sunIntensity")), "sunPitch": float(f("m_sunPitch")),
            "sunRotation": float(f("m_sunRotation")), "kelvin": float(f("m_kelvinValue")), "useKelvin": int(f("m_useKelvin")),
            "skyboxTint": col(f("m_skyboxTint")), "skyboxExposure": float(f("m_skyboxExposure")), "sunSize": float(f("m_sunSize")),
            "sunConvergence": float(f("m_sunConvergence")), "atmosphereThickness": float(f("m_atmosphereThickness")),
            "ambientIntensity": float(f("m_ambientIntensity")), "skyAmbient": col(f("m_skyAmbient")), "equatorAmbient": col(f("m_equatorAmbient")),
            "groundAmbient": col(f("m_groundAmbient")), "fogMode": int(f("m_fogMode")), "fogColor": col(f("m_fogColor")),
            "fogDensity": float(f("m_fogDensity")), "fogStart": float(f("m_fogStartDistance")), "fogEnd": float(f("m_fogEndDistance")),
            "skyboxFogGradient": float(f("m_skyboxFogGradient")), "postProcessExposure": float(f("m_postProcessExposure")),
            "skyboxHdriGuid": re.search(r"guid: ([0-9a-f]+)", f("m_skyboxHDRI")).group(1),
            "ppGuid": f("m_postProcessingProfileGUIDBuiltIn"),
        }
    return out


def parse_pp(text):
    """overridden values of ColorGrading / Bloom / Vignette (PostProcessing v2 builtin profile YAML)"""
    vals = {}; name = None; key = None; over = False
    for line in text.splitlines():
        m = re.match(r"^  m_Name: (\w+)", line)
        if m: name = m.group(1); continue
        m = re.match(r"^  (\w+):$", line)
        if m: key = m.group(1); over = False; continue
        if "overrideState: 1" in line: over = True; continue
        m = re.match(r"^    value: (.+)$", line)
        if m and over and name in ("ColorGrading", "Bloom", "Vignette"):
            v = m.group(1).strip()
            if v.startswith("{x:"):
                v = [float(x) for x in re.findall(r"[-\d.e]+", v)]
            else:
                try: v = float(v)
                except ValueError: v = None
            if v is not None: vals[f"{name}.{key}"] = v
            over = False
    return vals

# ------------------------------------------------------------------------------------------------ HDRI processing

def load_hdr(path):
    im = cv2.imread(str(path), cv2.IMREAD_UNCHANGED)
    if im is None: raise SystemExit(f"cannot read {path}")
    return np.ascontiguousarray(im[:, :, ::-1].astype(np.float32))  # RGB


def lum(im):
    return im[..., 0] * 0.2126 + im[..., 1] * 0.7152 + im[..., 2] * 0.0722


def pixel_dir(x, y, w, h):
    """direction convention shared with the shader: az = atan2(d.x, d.z) (0 = +Z, +90 = +X), u = az/2pi, v = 0.5 - el/pi"""
    az = (x + 0.5) / w * 2 * math.pi; el = math.pi / 2 - (y + 0.5) / h * math.pi
    return az, el


def mask_core(im, radius_deg):
    """inpaint the baked sun/moon core (pixels much brighter than the surrounding ring), keep the glow."""
    h, w = im.shape[:2]; L = lum(im)
    y, x = np.unravel_index(np.argmax(L), L.shape)
    az, el = pixel_dir(x, y, w, h)
    info = {"anchor_px": [int(x), int(y)], "anchor_az_deg": round(math.degrees(az), 3), "anchor_el_deg": round(math.degrees(el), 3), "peak": float(L.max())}
    if radius_deg <= 0:
        return im, info
    shift = w // 2 - x
    im = np.roll(im, shift, axis=1)  # centre the core horizontally (wrap safe)
    cx = w // 2; r = int(radius_deg / 180 * h) + 2; R = 3 * r
    y0, y1 = max(0, y - R), min(h, y + R + 1); x0, x1 = cx - R, cx + R + 1
    win = im[y0:y1, x0:x1].copy(); Lw = lum(win)
    yy, xx = np.mgrid[y0:y1, x0:x1]
    d = np.sqrt((yy - y) ** 2 + ((xx - cx) * max(math.cos(el), 0.2)) ** 2)
    ring = Lw[(d > r) & (d < 2 * r)]
    ref = float(np.median(ring)) if ring.size else float(np.median(Lw))
    mask = ((d <= r) & (Lw > 1.25 * ref)) | (d <= r * 0.5)
    mask = cv2.dilate(mask.astype(np.uint8), np.ones((5, 5), np.uint8), iterations=2)
    for c in range(3):
        ch = np.log(np.maximum(win[..., c], 1e-5)).astype(np.float32)
        lo, hi = float(ch.min()), float(ch.max())
        n = ((ch - lo) / max(hi - lo, 1e-6) * 65535).astype(np.uint16)
        n = cv2.inpaint(n, mask, 9, cv2.INPAINT_TELEA)
        win[..., c] = np.exp(n.astype(np.float32) / 65535 * (hi - lo) + lo)
    im[y0:y1, x0:x1] = win
    im = np.roll(im, -shift, axis=1)
    info.update({"masked_pixels": int(mask.sum()), "ring_luminance": ref, "peak_after": float(lum(im).max())})
    return im, info


FACES = ["+X", "-X", "+Y", "-Y", "+Z", "-Z"]


def face_dirs(f, n):
    t = (np.arange(n, dtype=np.float32) + 0.5) / n * 2 - 1
    s, tt = np.meshgrid(t, t)  # s right, t down
    one = np.ones_like(s)
    d = {0: (one, -tt, -s), 1: (-one, -tt, s), 2: (s, one, tt), 3: (s, -one, -tt), 4: (s, -tt, one), 5: (-s, -tt, -one)}[f]
    v = np.stack(d, axis=-1); return v / np.linalg.norm(v, axis=-1, keepdims=True)


def sample_equirect(im, dirs):
    h, w = im.shape[:2]
    az = np.arctan2(dirs[..., 0], dirs[..., 2]) % (2 * np.pi); el = np.arcsin(np.clip(dirs[..., 1], -1, 1))
    mx = (az / (2 * np.pi) * w - 0.5).astype(np.float32); my = ((0.5 - el / np.pi) * h - 0.5).astype(np.float32)
    ext = np.concatenate([im, im[:, :8]], axis=1)  # wrap
    mx = np.where(mx < 0, mx + w, mx)
    return cv2.remap(ext, mx, my, cv2.INTER_LINEAR, borderMode=cv2.BORDER_REPLICATE)


def pack_r9g9b9e5(rgb):
    B, N, MAXV = 15, 9, 65408.0
    c = np.clip(rgb, 0, MAXV).astype(np.float64)
    mx = c.max(axis=-1)
    e = np.maximum(-B - 1, np.floor(np.log2(np.maximum(mx, 1e-30)))) + 1 + B
    denom = np.exp2(e - B - N)
    mm = np.floor(mx / denom + 0.5)
    bump = mm == 512; denom = np.where(bump, denom * 2, denom); e = np.where(bump, e + 1, e)
    m = np.floor(c / denom[..., None] + 0.5).astype(np.uint32)
    return (m[..., 0] | (m[..., 1] << 9) | (m[..., 2] << 18) | (e.astype(np.uint32) << 27)).astype(np.uint32)


def unpack_r9g9b9e5(p):
    e = (p >> 27).astype(np.float64) - 15 - 9
    return np.stack([(p & 511), ((p >> 9) & 511), ((p >> 18) & 511)], -1).astype(np.float64) * np.exp2(e)[..., None]


def write_cube(path, faces):
    n = faces[0].shape[0]; mips = int(math.log2(n)) + 1
    hdr = struct.pack("<4sIIIIIII44x", b"DDS ", 124, 0x1 | 0x2 | 0x4 | 0x1000 | 0x20000 | 0x8, n, n, n * 4, 0, mips)
    hdr += struct.pack("<II4s20x", 32, 0x4, b"DX10")
    hdr += struct.pack("<IIII4x", 0x1000 | 0x400000 | 0x8, 0xFE00, 0, 0)
    hdr += struct.pack("<IIIII", R9G9B9E5, 3, 0x4, 1, 0)  # TEXTURE2D, TEXTURECUBE, one cube
    payload = bytearray(); err = 0.0
    for f in faces:
        lv = f
        for m in range(mips):
            p = pack_r9g9b9e5(lv); payload += p.tobytes()
            if m == 0:
                err = max(err, float(np.max(np.abs(unpack_r9g9b9e5(p) - lv) / np.maximum(lv.max(axis=-1, keepdims=True), 1e-4))))
            if lv.shape[0] > 1:
                lv = lv.reshape(lv.shape[0] // 2, 2, lv.shape[1] // 2, 2, 3).mean(axis=(1, 3))
    path.write_bytes(hdr + bytes(payload))
    return {"face": n, "mips": mips, "format": "R9G9B9E5_SHAREDEXP", "bytes": path.stat().st_size, "max_rel_pack_error": round(err, 5)}


def sh9_basis(d):
    x, y, z = d[..., 0], d[..., 1], d[..., 2]
    return np.stack([0.282095 * np.ones_like(x), 0.488603 * y, 0.488603 * z, 0.488603 * x, 1.092548 * x * y, 1.092548 * y * z,
                     0.315392 * (3 * z * z - 1), 1.092548 * x * z, 0.546274 * (x * x - y * y)], -1)


def project_sh9_faces(faces):
    n = faces[0].shape[0]; t = (np.arange(n) + 0.5) / n * 2 - 1; s, tt = np.meshgrid(t, t)
    dw = (2.0 / n) ** 2 / (1 + s * s + tt * tt) ** 1.5
    coeff = np.zeros((9, 3)); total = 0.0
    for fi, f in enumerate(faces):
        b = sh9_basis(face_dirs(fi, n)) * dw[..., None]
        coeff += np.einsum("hwk,hwc->kc", b, f); total += dw.sum()
    return coeff * (4 * np.pi / total)


def process_sky(name, file, face, radius, sources):
    src = copy(SKY_DIR / file, sources)
    im = load_hdr(src)
    im, info = mask_core(im, radius)
    im = np.minimum(im, 64.0)  # no remaining hot pixels (sun handled analytically)
    h, w = im.shape[:2]; L = lum(im)
    els = (0.5 - (np.arange(h) + 0.5) / h) * np.pi; wgt = np.cos(els)[:, None] * np.ones((1, w))
    up = els[:, None] > np.radians(5)
    info["log_avg_upper"] = float(np.exp((np.log(L + 1e-4) * wgt * up).sum() / (wgt * up).sum()))
    band = ((els[:, None] >= 0) & (els[:, None] < np.radians(4))) & np.ones((1, w), bool)
    info["horizon_rgb"] = [float((im[..., c] * band).sum() / band.sum()) for c in range(3)]
    zen = els[:, None] > np.radians(60)
    info["zenith_rgb"] = [float((im[..., c] * zen * wgt).sum() / (zen * wgt).sum()) for c in range(3)]
    faces = [sample_equirect(im, face_dirs(f, face)).astype(np.float64) for f in range(6)]
    cube = write_cube(OUT / f"sky_{name}.dds", faces)
    small = [f.reshape(32, face // 32, 32, face // 32, 3).mean(axis=(1, 3)) for f in faces]
    info["sh9"] = project_sh9_faces(small).tolist()
    info.update(cube)
    prev = np.concatenate([np.concatenate([faces[1], faces[4], faces[0], faces[5]], axis=1)], axis=0)
    k = 0.18 / info["log_avg_upper"]; t = prev * k; t = t / (1 + t); t = np.power(np.clip(t, 0, 1), 1 / 2.2)
    cv2.imwrite(str(OUT / "preview" / f"sky_{name}_strip.png"), cv2.resize((t[..., ::-1] * 255).astype(np.uint8), (1024, 256), interpolation=cv2.INTER_AREA))
    return info


def cvec(v):
    return "{" + ",".join(f"{x:.6g}f" for x in v) + "}"


def main():
    (OUT / "source").mkdir(parents=True, exist_ok=True); (OUT / "preview").mkdir(exist_ok=True)
    sources = []
    prof_copy = copy(PROFILE, sources)
    profiles = parse_profiles(prof_copy.read_text(encoding="utf-8", errors="replace"))
    assert set(profiles) == set(STATES), profiles.keys()
    pp_by_guid = {}
    for meta in PP_DIR.glob("*.asset.meta"):
        g = re.search(r"^guid: (\w+)", meta.read_text(), re.M).group(1); pp_by_guid[g] = meta.with_suffix("")
    sky_guid = {}
    for meta in SKY_DIR.glob("*.hdr.meta"):
        sky_guid[re.search(r"^guid: (\w+)", meta.read_text(), re.M).group(1)] = meta.with_suffix("").name
    for s, p in profiles.items():
        pp = copy(pp_by_guid[p["ppGuid"]], sources)
        p["pp"] = parse_pp(pp.read_text(encoding="utf-8", errors="replace")); p["ppFile"] = pp.name
        p["skyboxHdri"] = sky_guid[p["skyboxHdriGuid"]]
    skies = {}
    for name, file, face, radius in SKIES:
        t0 = time.time(); skies[name] = process_sky(name, file, face, radius, sources); skies[name]["file"] = file
        skies[name]["seconds"] = round(time.time() - t0, 1); print(name, {k: v for k, v in skies[name].items() if k != "sh9"})
    # ---- generated C++ data
    L = ["// GENERATED by dx11_dev/mod_gaia_sky_tool.py from the Gaia Lighting System Profile + builtin PP profiles + HDRIs",
         "// (copies in assets_enhanced/gaia_sky/source). Do not edit by hand. Order: Morning, Day, Evening, Night.",
         "inline const std::array<GaiaProfile,4>& gaiaProfiles(){static const std::array<GaiaProfile,4> p{{"]
    def pp(p, k, d=0.0):
        v = p["pp"].get(k, d); return v if not isinstance(v, list) else v
    for s in STATES:
        p = profiles[s]
        lift = pp(p, "ColorGrading.lift", [1, 1, 1, 0]); gamma = pp(p, "ColorGrading.gamma", [1, 1, 1, 0]); gain = pp(p, "ColorGrading.gain", [1, 1, 1, 0])
        L.append(f' {{"{s}",{cvec(p["sunColor"])},{p["sunIntensity"]}f,{p["sunPitch"]}f,{p["sunRotation"]}f,{p["kelvin"]}f,{cvec(p["skyboxTint"])},{p["skyboxExposure"]}f,{p["sunSize"]}f,{p["sunConvergence"]}f,{p["atmosphereThickness"]}f,')
        L.append(f'  {p["ambientIntensity"]}f,{cvec(p["skyAmbient"])},{cvec(p["equatorAmbient"])},{cvec(p["groundAmbient"])},{p["fogMode"]},{cvec(p["fogColor"])},{p["fogDensity"]}f,{p["fogStart"]}f,{p["fogEnd"]}f,{p["skyboxFogGradient"]}f,{p["postProcessExposure"]}f,')
        L.append(f'  {{{pp(p,"ColorGrading.temperature")}f,{pp(p,"ColorGrading.tint")}f,{pp(p,"ColorGrading.saturation")}f,{pp(p,"ColorGrading.contrast")}f,{pp(p,"ColorGrading.postExposure")}f,{int(pp(p,"ColorGrading.tonemapper"))},{cvec(lift)},{cvec(gamma)},{cvec(gain)},{pp(p,"Bloom.intensity")}f,{pp(p,"Bloom.threshold")}f,{pp(p,"Vignette.intensity")}f}},"{p["skyboxHdri"]}"}},')
    L.append("}};return p;}")
    L.append("inline const std::array<GaiaSkyImage,%d>& gaiaSkyImages(){static const std::array<GaiaSkyImage,%d> s{{" % (len(SKIES), len(SKIES)))
    for name, file, face, radius in SKIES:
        k = skies[name]
        sh = ",".join(cvec(c) for c in k["sh9"])
        L.append(f' {{"{name}","sky_{name}.dds","{file}",{face},{k["anchor_az_deg"]}f,{k["anchor_el_deg"]}f,{k["log_avg_upper"]:.6g}f,{cvec(k["horizon_rgb"])},{cvec(k["zenith_rgb"])},{{{{{sh}}}}}}},')
    L.append("}};return s;}")
    code = re.sub(r"(?<![\w.\-])(-?\d+)f\b", r"\1.0f", "\n".join(L) + "\n")  # 1f -> 1.0f (valid C++ float literal)
    INC.write_text(code, encoding="ascii")
    manifest = {"folder": "gaia_sky", "generated": time.strftime("%Y-%m-%d %H:%M:%S"), "tool": "dx11_dev/mod_gaia_sky_tool.py (numpy/OpenCV: equirect->cube, R9G9B9E5 pack, SH9; Gaia core masked by inpainting)",
                "package": PACKAGE, "licence": LICENCE, "unity_project": str(UNITY.parent), "unity_project_modified": False,
                "shader_code_used": "none (data only: profile values, HDRI pixels)", "sources": sources,
                "profiles": profiles, "skies": skies, "generated_code": str(INC)}
    (OUT / "MANIFEST.json").write_text(json.dumps(manifest, indent=1), encoding="utf-8")
    print("wrote", INC, "and", OUT / "MANIFEST.json")


if __name__ == "__main__":
    main()
