"""Enhanced water/sky asset import for the Darkfall Infinite DX11 'enhanced' visual mode.

Copies owner-owned Unity Asset Store files (Procedural Worlds Gaia / GeNa, INab) out of the Character Controller22
project (READ-ONLY: files are only opened for reading and copied with shutil.copy2, real copies, never links), then
converts them to DDS (DX10 header) with mip chains and BC1/BC3/BC4/BC5 block compression using the small numpy
encoder below (DirectXTex texconv is not present in rebuild64/toolchain). Writes MANIFEST.json per folder with
source path, package, licence note, format, size and a decode PSNR self-check.

Run:  python -I convert_assets.py      (env OPENCV_IO_ENABLE_OPENEXR=1 is set by the script itself)
"""
import os
os.environ.setdefault("OPENCV_IO_ENABLE_OPENEXR", "1")
import hashlib, json, shutil, struct, sys, time
from pathlib import Path
import numpy as np
import cv2
from PIL import Image

import sys, pathlib
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi
# Unity project holding the Gaia / Procedural Worlds packages (read only): machine setting DFI_GAIA_UNITY_PROJECT.
UNITY = Path(dfi.require("DFI_GAIA_UNITY_PROJECT")) / "Assets"
PW = UNITY / "_World Assets" / "Procedural Worlds"
GAIA_WATER = PW / "Gaia" / "Water" / "Content Resources" / "Textures"
OUT = (dfi.REBUILD64 / 'assets_enhanced')
LICENCE = "Unity Asset Store EULA (Standard Unity Asset Store licence), owner-owned purchase; in-game use only, no redistribution of source files"

# DXGI formats
BC1, BC1_SRGB, BC3, BC3_SRGB, BC4, BC5, RGBA8_SRGB = 71, 72, 77, 78, 80, 83, 29
FMT_NAME = {BC1: "BC1_UNORM", BC1_SRGB: "BC1_UNORM_SRGB", BC3: "BC3_UNORM", BC3_SRGB: "BC3_UNORM_SRGB", BC4: "BC4_UNORM", BC5: "BC5_UNORM", RGBA8_SRGB: "R8G8B8A8_UNORM_SRGB"}

# ---------------------------------------------------------------- loading (always float32 RGBA 0..1, RGB order)

def load(path: Path) -> np.ndarray:
    if path.suffix.lower() == ".psd":
        im = np.asarray(Image.open(path).convert("RGBA"), dtype=np.float32) / 255.0
        return im
    im = cv2.imread(str(path), cv2.IMREAD_UNCHANGED)
    if im is None:
        im = np.asarray(Image.open(path).convert("RGBA"), dtype=np.float32) / 255.0
        return im
    if im.dtype == np.uint8:
        im = im.astype(np.float32) / 255.0
    elif im.dtype == np.uint16:
        im = im.astype(np.float32) / 65535.0
    else:
        im = im.astype(np.float32)
    if im.ndim == 2:
        im = np.dstack([im, im, im, np.ones_like(im)])
    if im.shape[2] == 3:
        im = np.dstack([im[:, :, 2], im[:, :, 1], im[:, :, 0], np.ones(im.shape[:2], np.float32)])
    else:
        im = np.dstack([im[:, :, 2], im[:, :, 1], im[:, :, 0], im[:, :, 3]])
    return im


def resize(im: np.ndarray, w: int, h: int) -> np.ndarray:
    if im.shape[1] == w and im.shape[0] == h:
        return im
    return cv2.resize(im, (w, h), interpolation=cv2.INTER_AREA if w < im.shape[1] else cv2.INTER_CUBIC)


def srgb_to_linear(c):
    return np.where(c <= 0.04045, c / 12.92, ((c + 0.055) / 1.055) ** 2.4)


def linear_to_srgb(c):
    c = np.clip(c, 0, 1)
    return np.where(c <= 0.0031308, c * 12.92, 1.055 * np.power(c, 1 / 2.4) - 0.055)


def mip_chain(im: np.ndarray, kind: str):
    """Box-filtered mips down to 4x4. kind: 'srgb' (filter in linear), 'normal' (renormalize), 'linear'."""
    levels = [im]
    cur = srgb_to_linear(im[..., :3]) if kind == "srgb" else im[..., :3]
    cur = np.dstack([cur, im[..., 3]])
    while min(cur.shape[0], cur.shape[1]) > 4:
        cur = 0.25 * (cur[0::2, 0::2] + cur[1::2, 0::2] + cur[0::2, 1::2] + cur[1::2, 1::2])
        out = cur.copy()
        if kind == "srgb":
            out[..., :3] = linear_to_srgb(out[..., :3])
        elif kind == "normal":
            n = out[..., :3] * 2 - 1
            n /= np.maximum(np.linalg.norm(n, axis=2, keepdims=True), 1e-6)
            out[..., :3] = n * 0.5 + 0.5
        levels.append(out)
    return levels

# ---------------------------------------------------------------- block encoders (vectorized over all 4x4 blocks)

def blocks(ch: np.ndarray) -> np.ndarray:
    """(H,W,C) -> (N,16,C) in row-major 4x4 order."""
    h, w, c = ch.shape
    return ch.reshape(h // 4, 4, w // 4, 4, c).transpose(0, 2, 1, 3, 4).reshape(-1, 16, c)


def unblocks(b: np.ndarray, h: int, w: int) -> np.ndarray:
    c = b.shape[2]
    return b.reshape(h // 4, w // 4, 4, 4, c).transpose(0, 2, 1, 3, 4).reshape(h, w, c)


def encode_bc4(v: np.ndarray):
    """v: (N,16) float 0..1 -> (bytes (N,8), decoded (N,16))."""
    q = np.clip(np.rint(v * 255), 0, 255)
    a0 = q.max(axis=1); a1 = q.min(axis=1)
    pal = np.empty((v.shape[0], 8), np.float32)
    pal[:, 0] = a0; pal[:, 1] = a1
    for i in range(1, 7):
        pal[:, i + 1] = ((7 - i) * a0 + i * a1) / 7.0
    pal_r = np.floor(pal + 0.5)  # hardware-like rounding for the decode check
    idx = np.abs(q[:, :, None] - pal[:, None, :]).argmin(axis=2).astype(np.uint64)
    idx[a0 == a1] = 0
    bits = np.zeros(v.shape[0], np.uint64)
    for i in range(16):
        bits |= idx[:, i] << np.uint64(3 * i)
    out = np.zeros((v.shape[0], 8), np.uint8)
    out[:, 0] = a0.astype(np.uint8); out[:, 1] = a1.astype(np.uint8)
    for k in range(6):
        out[:, 2 + k] = ((bits >> np.uint64(8 * k)) & np.uint64(255)).astype(np.uint8)
    dec = np.take_along_axis(pal_r, idx.astype(np.int64), axis=1) / 255.0
    return out, dec


def to565(c):
    r = np.clip(np.rint(c[:, 0] * 31), 0, 31).astype(np.uint32)
    g = np.clip(np.rint(c[:, 1] * 63), 0, 63).astype(np.uint32)
    b = np.clip(np.rint(c[:, 2] * 31), 0, 31).astype(np.uint32)
    return (r << 11) | (g << 5) | b


def from565(v):
    r = ((v >> 11) & 31).astype(np.float32); g = ((v >> 5) & 63).astype(np.float32); b = (v & 31).astype(np.float32)
    return np.stack([r * 255 / 31, g * 255 / 63, b * 255 / 31], axis=1) / 255.0


def encode_bc1(rgb: np.ndarray):
    """rgb: (N,16,3) 0..1 -> (bytes (N,8), decoded (N,16,3)). 4-colour mode, PCA endpoints."""
    n = rgb.shape[0]
    mean = rgb.mean(axis=1, keepdims=True)
    d = rgb - mean
    cov = np.einsum("nki,nkj->nij", d, d)
    axis = np.tile(np.array([0.577, 0.577, 0.577], np.float32), (n, 1))
    for _ in range(6):
        axis = np.einsum("nij,nj->ni", cov, axis)
        axis /= np.maximum(np.linalg.norm(axis, axis=1, keepdims=True), 1e-12)
    t = np.einsum("nki,ni->nk", d, axis)
    lo = mean[:, 0] + axis * t.min(axis=1, keepdims=True)
    hi = mean[:, 0] + axis * t.max(axis=1, keepdims=True)
    c0 = to565(np.clip(hi, 0, 1)); c1 = to565(np.clip(lo, 0, 1))
    swap = c0 < c1
    c0, c1 = np.where(swap, c1, c0), np.where(swap, c0, c1)
    e0 = from565(c0); e1 = from565(c1)
    pal = np.stack([e0, e1, (2 * e0 + e1) / 3, (e0 + 2 * e1) / 3], axis=1)  # (N,4,3)
    dist = ((rgb[:, :, None, :] - pal[:, None, :, :]) ** 2).sum(axis=3)
    idx = dist.argmin(axis=2).astype(np.uint32)
    equal = c0 == c1
    idx[equal] = 0
    bits = np.zeros(n, np.uint32)
    for i in range(16):
        bits |= idx[:, i] << np.uint32(2 * i)
    out = np.zeros((n, 8), np.uint8)
    out[:, 0] = c0 & 255; out[:, 1] = c0 >> 8; out[:, 2] = c1 & 255; out[:, 3] = c1 >> 8
    for k in range(4):
        out[:, 4 + k] = (bits >> np.uint32(8 * k)) & 255
    dec = np.take_along_axis(pal, idx[:, :, None].astype(np.int64).repeat(3, axis=2), axis=1)
    return out, dec


def encode_level(level: np.ndarray, fmt: int):
    h, w = level.shape[:2]
    if fmt == RGBA8_SRGB:
        q = np.clip(np.rint(level * 255), 0, 255).astype(np.uint8)
        return q.tobytes(), q.astype(np.float32) / 255
    b = blocks(level)
    if fmt in (BC1, BC1_SRGB):
        data, dec = encode_bc1(b[:, :, :3])
        dec = np.concatenate([dec, np.ones(dec.shape[:2] + (1,), np.float32)], axis=2)
        return data.tobytes(), unblocks(dec, h, w)
    if fmt in (BC3, BC3_SRGB):
        a, da = encode_bc4(b[:, :, 3]); c, dc = encode_bc1(b[:, :, :3])
        return np.concatenate([a, c], axis=1).tobytes(), unblocks(np.concatenate([dc, da[:, :, None]], axis=2), h, w)
    if fmt == BC4:
        r, dr = encode_bc4(b[:, :, 0])
        z = np.zeros_like(dr)
        return r.tobytes(), unblocks(np.stack([dr, z, z, np.ones_like(dr)], axis=2), h, w)
    if fmt == BC5:
        r, dr = encode_bc4(b[:, :, 0]); g, dg = encode_bc4(b[:, :, 1])
        z = np.zeros_like(dr)
        return np.concatenate([r, g], axis=1).tobytes(), unblocks(np.stack([dr, dg, z, np.ones_like(dr)], axis=2), h, w)
    raise ValueError(fmt)


def dds_header(w, h, mips, fmt, array_size):
    block = fmt not in (RGBA8_SRGB,)
    bpb = 8 if fmt in (BC1, BC1_SRGB, BC4) else 16
    linear = (max(1, (w + 3) // 4) * max(1, (h + 3) // 4) * bpb) if block else w * h * 4
    flags = 0x1 | 0x2 | 0x4 | 0x1000 | 0x20000 | (0x80000 if block else 0x8)
    hdr = struct.pack("<4sIIIIIII44x", b"DDS ", 124, flags, h, w, linear, 0, mips)
    hdr += struct.pack("<II4s20x", 32, 0x4, b"DX10")
    hdr += struct.pack("<IIII4x", 0x1000 | 0x400000 | 0x8, 0, 0, 0)
    hdr += struct.pack("<IIIII", fmt, 3, 0, array_size, 0)
    assert len(hdr) == 4 + 124 + 20
    return hdr


def psnr(a, b):
    mse = float(np.mean((a - b) ** 2))
    return 99.0 if mse <= 1e-12 else 10 * np.log10(1.0 / mse)


def write_dds(path: Path, slices, fmt: int, kind: str):
    """slices: list of float RGBA images (same size). Returns info dict."""
    mips = None; payload = bytearray(); quality = []
    for im in slices:
        levels = mip_chain(im, kind)
        mips = len(levels)
        for i, lv in enumerate(levels):
            data, dec = encode_level(lv, fmt)
            payload += data
            if i == 0:
                chans = {BC4: 1, BC5: 2}.get(fmt, 4 if fmt in (BC3, BC3_SRGB, RGBA8_SRGB) else 3)
                quality.append(psnr(lv[..., :chans], dec[..., :chans]))
    h, w = slices[0].shape[:2]
    path.write_bytes(dds_header(w, h, mips, fmt, len(slices)) + bytes(payload))
    return {"width": w, "height": h, "mips": mips, "array_size": len(slices), "format": FMT_NAME[fmt],
            "bytes": path.stat().st_size, "psnr_db_mip0": round(min(quality), 2)}

# ---------------------------------------------------------------- the asset list

def pow2(n):
    p = 1
    while p * 2 <= n:
        p *= 2
    return p


def prep(im, size=None, kind="linear", channels=None):
    h, w = im.shape[:2]
    if size:
        w2, h2 = size
    else:
        w2, h2 = pow2(w), pow2(h)
    im = resize(im, w2, h2)
    if kind == "normal":  # renormalize source normals
        n = im[..., :3] * 2 - 1
        n /= np.maximum(np.linalg.norm(n, axis=2, keepdims=True), 1e-6)
        im = np.dstack([n * 0.5 + 0.5, im[..., 3]])
    return np.ascontiguousarray(np.clip(im, 0, 1), dtype=np.float32)


WATER = [
    # name, package, sources, format, kind, size, note
    ("wave_large_01_n", "Gaia (Procedural Worlds)", [GAIA_WATER / "Wave Normal Textures" / "Noise_WaterWave_Large_01_N.jpg"], BC5, "normal", (1024, 1024), "large wave normal (RG, Z rebuilt in shader)"),
    ("wave_large_03_n", "Gaia (Procedural Worlds)", [GAIA_WATER / "Wave Normal Textures" / "Noise_WaterWave_Large_03_N.jpg"], BC5, "normal", (1024, 1024), "large wave normal, second layer"),
    ("wave_med_01_n", "Gaia (Procedural Worlds)", [GAIA_WATER / "Wave Normal Textures" / "Noise_WaterWave_Med_01_N.jpg"], BC5, "normal", (1024, 1024), "medium ripple normal"),
    ("wave_med_05_n", "Gaia (Procedural Worlds)", [GAIA_WATER / "Wave Normal Textures" / "Noise_WaterWave_Med_05_N.jpg"], BC5, "normal", (1024, 1024), "medium ripple normal, second layer"),
    ("shore_foam", "Gaia (Procedural Worlds)", [GAIA_WATER / "Foam Textures" / "PW_ShoreFoamWithMask.psd"], BC3, "linear", (1024, 1024), "shore foam RGB + mask A"),
    ("shore_bubbles", "Gaia (Procedural Worlds)", [GAIA_WATER / "Foam Textures" / "PW_ShoreBubbles.psd"], BC3, "linear", (1024, 1024), "shore bubbles detail"),
    ("foam_ocean", "Gaia (Procedural Worlds)", [GAIA_WATER / "Foam Textures" / "PWS Shader Noise Foam Ocean 001.png"], BC3, "linear", (512, 512), "open-water foam noise"),
    ("caustics", "Gaia (Procedural Worlds)", [GAIA_WATER / "Caustics Textures" / f"CausticsRender_{i:03d}.tif" for i in range(1, 17)], BC4, "linear", (512, 512), "16-frame caustics sequence (TIF), Texture2DArray slices 0-15, luminance"),
    ("ramp_ocean", "Gaia (Procedural Worlds)", [GAIA_WATER / "Color Ramp Textures" / "Clear Blue Ocean Color Depth.png"], RGBA8_SRGB, "srgb", None, "depth colour ramp (u = depth); uncompressed: too small for BC without banding"),
    ("ramp_lake", "Gaia (Procedural Worlds)", [GAIA_WATER / "Color Ramp Textures" / "Standard Lake Color Depth.png"], RGBA8_SRGB, "srgb", None, "depth colour ramp lake/river; uncompressed"),
    ("ramp_murky", "Gaia (Procedural Worlds)", [GAIA_WATER / "Color Ramp Textures" / "Standard Clear Lake Color Depth.png"], RGBA8_SRGB, "srgb", None, "depth colour ramp mud/swamp/moat; uncompressed"),
    ("variation", "Gaia (Procedural Worlds)", [GAIA_WATER / "Data Map Textures" / "VariationMap.exr"], BC4, "linear", (1024, 1024), "large-scale variation (EXR R channel)"),
    ("river_n", "GeNa (Procedural Worlds)", [PW / "GeNa" / "Resources" / "Textures" / "Water" / "GeNa_PW_River_N.png"], BC5, "normal", (1024, 1024), "river surface normal (16-bit PNG)"),
    ("river_foam_d", "GeNa (Procedural Worlds)", [PW / "GeNa" / "Resources" / "Textures" / "Water" / "GeNa_PW_RiverFoam_D.png"], BC3_SRGB, "srgb", (1024, 1024), "river foam albedo + alpha (16-bit PNG)"),
    ("river_foam_m", "GeNa (Procedural Worlds)", [PW / "GeNa" / "Resources" / "Textures" / "Water" / "GeNa_PW_RiverFoam_M.png"], BC3, "linear", (1024, 1024), "river foam mask channels"),
    ("river_foam_n", "GeNa (Procedural Worlds)", [PW / "GeNa" / "Resources" / "Textures" / "Water" / "GeNa_PW_RiverFoam_N.png"], BC5, "normal", (1024, 1024), "river foam normal"),
]
SKY = [
    ("stars", "Gaia (Procedural Worlds) - Gaia Pro Weather", [PW / "Gaia" / "Gaia Pro" / "Weather" / "VFX" / "Textures" / "PW_VFX_Stars.exr"], BC1, "linear", (1024, 1024), "star layers packed in RGB (EXR, clamped 0..1)"),
    ("nebula", "Gaia (Procedural Worlds) - Gaia Pro Weather", [PW / "Gaia" / "Gaia Pro" / "Weather" / "VFX" / "Textures" / "PW_VFX_Nebulas.exr"], BC1, "linear", (512, 512), "nebula masks packed in RGB (EXR)"),
]


def sha(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def run(folder: str, items):
    dst = OUT / folder
    (dst / "source").mkdir(parents=True, exist_ok=True)
    manifest = {"folder": folder, "generated": time.strftime("%Y-%m-%d %H:%M:%S"), "converter": "assets_enhanced/tools/convert_assets.py (numpy BC1/BC3/BC4/BC5, box mips)",
                "licence": LICENCE, "unity_project": str(UNITY.parent), "unity_project_modified": False, "assets": []}
    for name, package, sources, fmt, kind, size, note in items:
        copies = []
        slices = []
        for src in sources:
            if not src.is_file():
                raise SystemExit(f"missing source {src}")
            target = dst / "source" / src.name
            if not target.exists() or target.stat().st_size != src.stat().st_size:
                shutil.copy2(src, target)  # real copy
            assert not target.is_symlink()
            copies.append({"source": str(src), "copy": str(target.relative_to(OUT)), "bytes": target.stat().st_size, "sha256": sha(target)})
            im = load(target)  # convert from the copy, never from the Unity tree
            slices.append(prep(im, size, kind))
        t0 = time.time()
        info = write_dds(dst / f"{name}.dds", slices, fmt, kind)
        info.update({"name": name, "dds": f"{folder}/{name}.dds", "package": package, "licence": LICENCE, "note": note,
                     "sources": copies, "seconds": round(time.time() - t0, 1)})
        manifest["assets"].append(info)
        print(f"{folder}/{name}.dds {info['format']} {info['width']}x{info['height']}x{info['array_size']} mips {info['mips']} psnr {info['psnr_db_mip0']} dB ({info['seconds']} s)")
    manifest["source_files"] = sum(len(a["sources"]) for a in manifest["assets"])
    manifest["source_bytes"] = sum(s["bytes"] for a in manifest["assets"] for s in a["sources"])
    manifest["dds_bytes"] = sum(a["bytes"] for a in manifest["assets"])
    (dst / "MANIFEST.json").write_text(json.dumps(manifest, indent=1))
    return manifest


if __name__ == "__main__":
    only = set(sys.argv[1:])
    totals = []
    for folder, items in (("water", WATER), ("sky", SKY)):
        if only:
            items = [i for i in items if i[0] in only]
            if not items:
                continue
        totals.append(run(folder, items))
    for m in totals:
        print(f"{m['folder']}: {len(m['assets'])} DDS, {m['source_files']} source copies {m['source_bytes']/1e6:.1f} MB, DDS {m['dds_bytes']/1e6:.1f} MB")
