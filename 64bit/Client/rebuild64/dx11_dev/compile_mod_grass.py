"""mod_grass asset build: Gaia grass/flower cards -> assets_enhanced/grass/grass_cards.dds (+ MANIFEST.json).

Sources: owner-owned Procedural Worlds Gaia "Terrain Details" cards in the Character Controller22 Unity project (READ-ONLY:
opened for reading and copied with shutil.copy2 - real copies, never links - into assets_enhanced/grass/source; the
conversion reads the copies only). Licence: Unity Asset Store EULA, owner-owned purchase, in-game use only.

Per card: crop to the alpha bounding box (root = bottom edge), resize to 512x512 (the card aspect is recorded and the
shader restores it), bleed colour into transparent texels (no dark fringes), then a mip chain whose colour is
alpha-weighted and whose alpha is COVERAGE-PRESERVING (each mip's alpha is scaled so the fraction of texels passing the
0.5 test equals mip 0's, so distant grass keeps its mass instead of thinning out). Encoded BC3_UNORM (gamma-space values,
sampled raw like the original terrain textures - the legacy pipeline lights in gamma space). Texture2DArray, one slice
per layer; the slice order is the layer table in src/mod_grass.cpp (kLayers) and the test checks the count.

Run:  python -I compile_mod_grass.py
"""
import hashlib, importlib.util, json, shutil, sys, time
from pathlib import Path
import numpy as np
import cv2
from PIL import Image

import sys, pathlib
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi
# Unity project holding the Gaia / Procedural Worlds packages (read only): machine setting DFI_GAIA_UNITY_PROJECT.
UNITY = Path(dfi.require("DFI_GAIA_UNITY_PROJECT")) / "Assets"
DETAILS = UNITY / "_World Assets" / "Procedural Worlds" / "Gaia" / "Gaia Pro" / "Assets" / "Content Resources" / "Terrain Details"
OUT = (dfi.REBUILD64 / 'assets_enhanced/grass')
TOOLS = (dfi.REBUILD64 / 'assets_enhanced/tools/convert_assets.py')
LICENCE = "Unity Asset Store EULA (Standard Unity Asset Store licence), owner-owned purchase; in-game use only, no redistribution of source files"
PACKAGE = "Gaia (Procedural Worlds) - Gaia Pro Terrain Details"
SIZE = 512

# Slice order == kLayers in src/mod_grass.cpp. kind: grass | flower.
LAYERS = [
    ("PW_Grass_Patch_01.png", "grass", "dry-tipped meadow clump"),
    ("PW_Grass_Patch_02.png", "grass", "mixed meadow clump"),
    ("PW_Grass_Terrain_02_D.png", "grass", "lush broad-blade clump"),
    ("PW_Grass_Terrain_01_D.png", "grass", "dry grass with seed heads"),
    ("PW_Grass_Dactylis_Glomerata.png", "grass", "orchard grass (thin, tall card; scaled to the height cap)"),
    ("PW_Grass_White_Flower_04.png", "flower", "white wildflower"),
    ("PW_Grass_Yellow_Flower_01.png", "flower", "yellow wildflower"),
    ("PW_Grass_Blue_Flower.png", "flower", "blue wildflower"),
]


def load_tools():
    spec = importlib.util.spec_from_file_location("convert_assets_ro", TOOLS)  # read-only reuse of the BC encoders
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    return mod


def sha(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def bleed(rgb, a):
    """Fill colour under transparent texels with an alpha-weighted blur of the visible colour (several radii)."""
    out = rgb.copy()
    w = (a > 0.02).astype(np.float32)
    acc = rgb * w[..., None]
    filled = w > 0
    for k in (3, 9, 27, 81, 243):
        num = cv2.blur(acc, (k, k)); den = cv2.blur(w, (k, k))
        ok = (den > 1e-4) & ~filled
        out[ok] = num[ok] / den[ok][:, None]
        filled |= ok
    out[~filled] = (acc.sum((0, 1)) / max(w.sum(), 1))
    return out


def coverage(a, t=0.5):
    return float((a >= t).mean())


def scale_alpha(a, target):
    lo, hi = 0.05, 16.0
    for _ in range(28):
        mid = 0.5 * (lo + hi)
        if coverage(np.clip(a * mid, 0, 1)) < target:
            lo = mid
        else:
            hi = mid
    return np.clip(a * hi, 0, 1), hi


def card(path):
    im = np.asarray(Image.open(path).convert("RGBA"), dtype=np.float32) / 255.0
    a = im[..., 3]
    ys, xs = np.nonzero(a > 0.1)
    y0, y1, x0, x1 = ys.min(), ys.max() + 1, xs.min(), xs.max() + 1
    pad = int(0.02 * (x1 - x0))
    x0 = max(0, x0 - pad); x1 = min(im.shape[1], x1 + pad); y0 = max(0, y0 - pad)  # bottom stays tight: root at v=1
    crop = im[y0:y1, x0:x1]
    aspect = (x1 - x0) / (y1 - y0)
    rgb = bleed(crop[..., :3], crop[..., 3])
    crop = np.dstack([rgb, crop[..., 3]])
    res = cv2.resize(crop, (SIZE, SIZE), interpolation=cv2.INTER_AREA)
    res[..., 3] = np.clip(res[..., 3], 0, 1)
    vis = res[..., 3] >= 0.5
    mean = res[..., :3][vis].mean(0) if vis.any() else res[..., :3].mean((0, 1))
    return np.ascontiguousarray(np.clip(res, 0, 1), dtype=np.float32), aspect, mean


def mips(im):
    levels = [im]
    c0 = coverage(im[..., 3])
    cur = im
    info = [{"mip": 0, "coverage": round(c0, 4), "alpha_scale": 1.0}]
    while cur.shape[0] > 4:
        a = cur[..., 3:4]
        pre = cur[..., :3] * a
        box = lambda x: 0.25 * (x[0::2, 0::2] + x[1::2, 0::2] + x[0::2, 1::2] + x[1::2, 1::2])
        ab = box(a); cb = box(pre); plain = box(cur[..., :3])
        rgb = np.where(ab > 1e-4, cb / np.maximum(ab, 1e-4), plain)
        raw = ab[..., 0]
        scaled, s = scale_alpha(raw, c0)
        # cur keeps the UNSCALED alpha so the next level filters real coverage, the stored level gets the scaled one
        cur = np.dstack([rgb, raw]).astype(np.float32)
        levels.append(np.dstack([rgb, scaled]).astype(np.float32))
        info.append({"mip": len(levels) - 1, "coverage_raw": round(coverage(raw), 4), "coverage": round(coverage(scaled), 4), "alpha_scale": round(s, 3)})
    return levels, info


def main():
    t = load_tools()
    (OUT / "source").mkdir(parents=True, exist_ok=True)
    payload = bytearray(); layers = []; nmips = None
    for i, (name, kind, note) in enumerate(LAYERS):
        src = DETAILS / name
        if not src.is_file():
            raise SystemExit(f"missing source {src}")
        dst = OUT / "source" / name
        if not dst.exists() or dst.stat().st_size != src.stat().st_size:
            shutil.copy2(src, dst)  # real copy, never a link
        assert not dst.is_symlink()
        im, aspect, mean = card(dst)
        levels, info = mips(im)
        nmips = len(levels)
        worst = 99.0
        for k, lv in enumerate(levels):
            data, dec = t.encode_level(lv, t.BC3)
            payload += data
            if k == 0:
                worst = t.psnr(lv, dec)
        layers.append({"slice": i, "name": Path(name).stem, "kind": kind, "note": note, "aspect_w_over_h": round(float(aspect), 4),
                       "mean_rgb_visible": [round(float(x), 4) for x in mean], "psnr_db_mip0": round(float(worst), 2), "mips": info,
                       "source": str(src), "copy": str(dst.relative_to(OUT.parent)), "bytes": dst.stat().st_size, "sha256": sha(dst),
                       "package": PACKAGE, "licence": LICENCE})
        print(f"slice {i} {name}: aspect {aspect:.3f} mean {np.round(mean, 3)} psnr {worst:.1f} cov {[m['coverage'] for m in info]}")
    out = OUT / "grass_cards.dds"
    out.write_bytes(t.dds_header(SIZE, SIZE, nmips, t.BC3, len(LAYERS)) + bytes(payload))
    manifest = {"folder": "grass", "generated": time.strftime("%Y-%m-%d %H:%M:%S"),
                "converter": "dx11_dev/compile_mod_grass.py (alpha-bbox crop, colour bleed, alpha-weighted colour mips, coverage-preserving alpha mips; BC3 via assets_enhanced/tools/convert_assets.py encoders)",
                "licence": LICENCE, "unity_project": str(UNITY.parent), "unity_project_modified": False,
                "assets": [{"name": "grass_cards", "dds": "grass/grass_cards.dds", "format": "BC3_UNORM", "width": SIZE, "height": SIZE, "mips": nmips,
                            "array_size": len(LAYERS), "bytes": out.stat().st_size, "sha256": sha(out), "layers": layers}]}
    (OUT / "MANIFEST.json").write_text(json.dumps(manifest, indent=1))
    print(f"wrote {out} {out.stat().st_size/1e6:.2f} MB, {len(LAYERS)} slices x {nmips} mips")


if __name__ == "__main__":
    main()
