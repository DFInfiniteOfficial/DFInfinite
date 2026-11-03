r"""Premium lobby / character-creator button art (2026-10-31): forged dark-iron frames with an engraved groove, a crisp
top highlight, gold rivets, a recessed field with a soft gradient; a gold-framed emerald primary ("Choose", "Next");
a gold selection ring; clean race-row tabs with a gold underline; and the creator panel.

    python -I 64bit/Client/rebuild64/tools/premium_button_art.py --preview OUT.png   render to a staging folder + preview
    python -I 64bit/Client/rebuild64/tools/premium_button_art.py --install           write into the client data (backup first)
    python -I 64bit/Client/rebuild64/tools/premium_button_art.py --restore DIR        put a backup folder back

Rendering: every texture is painted at 4x4 supersampling with numpy (signed-distance shapes, a height profile for the
bevel and engraved groove, a light from the top left, a specular rim) and box-filtered down, so edges are crisp at the
real size. Surface grain comes from the material photos in 64bit/Art/ui_premium/materials/{iron,gold,stone}.png
(gpt-image-1.5, generated once; binaries are not in git) high-passed into a faint detail layer; without them a seeded
procedural grain is used. Colour is bled into fully transparent pixels (no dark fringes when the game filters the
texture) and 9-slice pieces are cut with uniform tiling strips (no seams when the game tiles or stretches them).

Outputs (DXT5, no mipmaps, like the rest of the dfui art):
  A. drop-in replacements, same file names and sizes as today (no Java change; the game stretches each whole texture):
     gui/dfui/lobby/button_go_{normal,pressed}.dds        256x48  primary (gold frame, emerald field)
     gui/dfui/lobby/cc_button_{normal,pressed}.dds        256x48  secondary (iron frame, dark field)
     gui/dfui/lobby/cc_button_ring.dds                    256x48  selection: gold frame + glow, clear centre
     gui/dfui/lobby/cc_tab_{normal,pressed}.dds           256x48  race / gender tabs
     gui/dfui/lobby/cc_tab_underline.dds                  256x16  selected tab: gold bar, glow, centre diamond
     gui/dfui/lobby/cc_panel.dds                          512x256 creator panel (soft edges only: it is stretched a lot)
     gui/dfui/lobby/button_{left,right}_{normal,pressed}.dds  100x32  lobby Back / Next
     gui/dfui/lobby/arrow_{left,right}_{normal,pressed}.dds   64x64   lobby big arrows (iron medallion, gold chevron)
     gui/dfui/lobby/select_{left,right}_{normal,pressed}.dds  32x32   lobby small arrows
  B. new, for the 9-slice switch (crisp at every button size; the Java side builds a 3x3 koc like DfAdminSkin.button):
     gui/dfui/lobby/cc_tab_selected.dds                   256x48  optional lit tab (instead of the underline)
     gui/dfui/lobby/cc9/<style>_<state>_<piece>.dds       16x16 each, piece in tl t tr l m r bl b br
        style iron / go (states normal, pressed), ring (normal = pressed), panel (normal = pressed, 24x24 corners)
"""
import argparse
import datetime
import math
import os
import shutil
import struct
import sys

import numpy as np
from PIL import Image, ImageDraw, ImageFont

HERE = os.path.dirname(os.path.abspath(__file__))
WS = os.path.abspath(os.path.join(HERE, "..", "..", "..", ".."))                 # workspace root
DATA = os.path.join(WS, "64bit", "Client", "data", "dev", "dfdata", "texture", "dds")
MATS = os.path.join(WS, "64bit", "Art", "ui_premium", "materials")
BACKUPS = os.path.join(WS, "64bit", "Art", "ui_premium", "backups")
SS = 4                                                                            # supersampling factor

# ---- palette (sRGB 0..1) -------------------------------------------------------------------------------------------
IRON = np.array([0.300, 0.315, 0.345])
IRON_DARK = np.array([0.045, 0.050, 0.060])
GOLD = np.array([0.80, 0.60, 0.27])
GOLD_HI = np.array([1.00, 0.88, 0.56])
BRONZE = np.array([0.55, 0.40, 0.20])
FIELD_TOP = np.array([0.135, 0.148, 0.172])
FIELD_BOT = np.array([0.040, 0.044, 0.054])
GREEN_TOP = np.array([0.095, 0.430, 0.215])
GREEN_BOT = np.array([0.030, 0.185, 0.090])
GREEN_GLOW = np.array([0.30, 0.62, 0.30])
LIGHT = np.array([-0.45, -0.75, 0.60])
LIGHT = LIGHT / np.linalg.norm(LIGHT)


# ---- material grain --------------------------------------------------------------------------------------------------
_grain_cache = {}


def grain(name):
    """high-passed, normalised luminance detail of a material (1024x1024 float, mean 0, std 1)"""
    if name in _grain_cache:
        return _grain_cache[name]
    path = os.path.join(MATS, name + ".png")
    if os.path.exists(path):
        im = Image.open(path).convert("L").resize((1024, 1024), Image.LANCZOS)
        a = np.asarray(im, np.float32)
    else:
        print("note: %s missing, procedural grain" % path)
        rng = np.random.default_rng({"iron": 1, "gold": 2, "stone": 3}.get(name, 9))
        a = np.zeros((1024, 1024), np.float32)
        for k, amp in ((4, 1.0), (16, 0.6), (64, 0.35), (256, 0.2)):
            n = rng.standard_normal((k, k)).astype(np.float32)
            a += amp * np.asarray(Image.fromarray(n).resize((1024, 1024), Image.BICUBIC), np.float32)
    blur = np.asarray(Image.fromarray(a).resize((32, 32), Image.BOX).resize((1024, 1024), Image.BICUBIC), np.float32)
    d = a - blur
    d /= max(1e-6, d.std())
    _grain_cache[name] = np.clip(d, -3, 3)
    return _grain_cache[name]


def sample(name, xs, ys, scale=4.0, ox=0, oy=0):
    g = grain(name)
    ix = (np.floor(xs * scale).astype(np.int64) + ox) % 1024
    iy = (np.floor(ys * scale).astype(np.int64) + oy) % 1024
    return g[iy, ix]


# ---- geometry --------------------------------------------------------------------------------------------------------
def coords(w, h):
    ys, xs = np.mgrid[0:h * SS, 0:w * SS].astype(np.float32)
    return (xs + 0.5) / SS, (ys + 0.5) / SS


def sd_chamfer(xs, ys, x0, y0, x1, y1, ch):
    """signed distance (px, <0 inside) to a rectangle with 45-degree chamfered corners"""
    cx, cy = (x0 + x1) / 2.0, (y0 + y1) / 2.0
    hx, hy = (x1 - x0) / 2.0, (y1 - y0) / 2.0
    px, py = np.abs(xs - cx), np.abs(ys - cy)
    qx, qy = px - hx, py - hy
    box = np.hypot(np.maximum(qx, 0), np.maximum(qy, 0)) + np.minimum(np.maximum(qx, qy), 0)
    cut = (px + py - (hx + hy - ch)) / math.sqrt(2.0)
    return np.maximum(box, cut)


def sd_round(xs, ys, x0, y0, x1, y1, r):
    cx, cy = (x0 + x1) / 2.0, (y0 + y1) / 2.0
    qx, qy = np.abs(xs - cx) - ((x1 - x0) / 2.0 - r), np.abs(ys - cy) - ((y1 - y0) / 2.0 - r)
    return np.hypot(np.maximum(qx, 0), np.maximum(qy, 0)) + np.minimum(np.maximum(qx, qy), 0) - r


def cover(d, soft=0.5):
    """antialiased coverage of d < 0 at the supersampled grid (one sample ~ 1/SS px)"""
    return np.clip(0.5 - d * SS * soft / 1.0, 0.0, 1.0)


def smooth(e0, e1, x):
    t = np.clip((x - e0) / (e1 - e0), 0.0, 1.0)
    return t * t * (3 - 2 * t)


def normal_from_height(h, k):
    gy, gx = np.gradient(h * k)
    n = np.stack([-gx * SS, -gy * SS, np.ones_like(h)], -1)
    return n / np.linalg.norm(n, axis=-1, keepdims=True)


def lit(n, light):
    """lambert relative to a flat surface (flat = 1), plus a tight specular"""
    flat = light[2]
    dif = np.clip((n @ light) / flat, 0.0, 2.2)
    r = 2 * n[..., 2:3] * n - np.array([0, 0, 1.0])                     # reflected view ray
    spec = np.clip(r @ light, 0.0, 1.0) ** 24
    return dif, spec


def downsample(rgba):
    h, w = rgba.shape[0] // SS, rgba.shape[1] // SS
    a = rgba[..., 3:4]
    pm = np.concatenate([rgba[..., :3] * a, a], -1)
    pm = pm.reshape(h, SS, w, SS, 4).mean((1, 3))
    al = pm[..., 3:4]
    rgb = np.where(al > 1e-5, pm[..., :3] / np.maximum(al, 1e-5), 0.0)
    return np.concatenate([rgb, al], -1)


def over(dst, rgb, a):
    """composite colour rgb (..x3) with coverage a (..) over dst (premultiplied-free RGBA float)"""
    a = np.clip(a, 0, 1)[..., None]
    da = dst[..., 3:4]
    oa = a + da * (1 - a)
    orgb = np.where(oa > 1e-6, (rgb * a + dst[..., :3] * da * (1 - a)) / np.maximum(oa, 1e-6), dst[..., :3])
    dst[..., :3] = orgb
    dst[..., 3:4] = oa


# ---- painters --------------------------------------------------------------------------------------------------------
def framed(w, h, style, state, margin=3, fw=None, ch=None, nine=False, rivets=True, text_area_glow=True):
    """a bevelled frame button. style: iron (secondary), go (primary), ring (selection overlay)"""
    xs, ys = coords(w, h)
    fw = fw if fw is not None else max(3.0, round((h - 2 * margin) * 0.12))
    ch = ch if ch is not None else max(3.0, round((h - 2 * margin) * 0.17))
    x0, y0, x1, y1 = margin, margin, w - margin, h - margin
    d = sd_chamfer(xs, ys, x0, y0, x1, y1, ch)
    pressed = state == "pressed"
    out = np.zeros(xs.shape + (4,), np.float32)

    # drop shadow (outside) / glow for the ring
    if style == "ring":
        g = np.exp(-np.maximum(d, 0) / 1.6) * (d > -0.5)
        over(out, GOLD_HI, 0.55 * g)
    else:
        ds = sd_chamfer(xs, ys - (0.6 if pressed else 1.4), x0, y0, x1, y1, ch)
        over(out, np.zeros(3), 0.62 * np.exp(-np.maximum(ds, 0) / 1.3) * (ds > -2))

    # field
    t_in = -d                                                       # depth from the outer edge (px)
    inner = d < -fw + 0.5
    if style != "ring":
        fy = np.clip((ys - (y0 + fw)) / max(1.0, (y1 - y0 - 2 * fw)), 0, 1)[..., None]
        if style == "go":
            top, bot = (GREEN_TOP * 0.78, GREEN_BOT * 0.80) if pressed else (GREEN_TOP, GREEN_BOT)
        else:
            top, bot = (FIELD_TOP * 0.80, FIELD_BOT * 1.05) if pressed else (FIELD_TOP, FIELD_BOT)
        if pressed:                                                 # pressed: light falls off downward less
            fy = 1 - (1 - fy) * 0.7
        field = top * (1 - fy) + bot * fy
        if style == "go" and not nine and text_area_glow:
            cx, cy = (x0 + x1) / 2, (y0 + y1) / 2
            rr = ((xs - cx) / ((x1 - x0) * 0.42)) ** 2 + ((ys - cy) / ((y1 - y0) * 0.55)) ** 2
            field = field + (GREEN_GLOW - field) * (0.28 if not pressed else 0.16) * np.exp(-rr * 1.6)[..., None]
        if style == "iron" and not nine:
            cx = (x0 + x1) / 2
            rr = ((xs - cx) / ((x1 - x0) * 0.5)) ** 2
            field = field * (1 + 0.10 * np.exp(-rr * 2.0))[..., None]
        if not nine:
            gr = sample("stone" if style == "iron" else "gold", xs, ys, 4.0, 300, 500)
            field = field * (1 + 0.045 * gr)[..., None]
        # inner shadow: recessed field, deeper under the top edge
        di = sd_chamfer(xs, ys - (2.2 if pressed else 1.2), x0, y0, x1, y1, ch)
        shade = 1 - (0.62 if pressed else 0.45) * np.exp(np.minimum(di + fw, 0) / 2.2)
        field = field * shade[..., None]
        falpha = 0.97 if style == "go" else 0.93
        over(out, field, falpha * cover(d + fw - 0.5))

    # frame band: height profile with outer bevel, flat top, engraved groove, inner bevel down to the field
    t = np.clip(t_in / fw, 0, 1)
    hgt = smooth(0.0, 0.32, t) * (1 - smooth(0.72, 1.0, t))
    if fw >= 4:
        hgt = hgt - 0.55 * np.exp(-((t - 0.52) / 0.085) ** 2)                # engraved groove
    hgt = hgt * (d < 0.5)
    n = normal_from_height(hgt, 1.15 * fw / 5.0)
    light = LIGHT if not pressed else np.array([LIGHT[0] * 0.4, -LIGHT[1] * 0.55, LIGHT[2]]) / np.linalg.norm(
        [LIGHT[0] * 0.4, -LIGHT[1] * 0.55, LIGHT[2]])
    dif, spec = lit(n, light)
    gold_frame = style in ("go", "ring")
    base = GOLD if gold_frame else IRON
    gname = "gold" if gold_frame else "iron"
    if nine:
        col = np.broadcast_to(base * 0.86, xs.shape + (3,))
    else:
        col = base * (0.86 + (0.035 if gold_frame else 0.07) * sample(gname, xs, ys, 4.0))[..., None]
    col = col * (0.30 + 0.62 * dif)[..., None] + (GOLD_HI if gold_frame else np.array([0.80, 0.82, 0.86]))[None, None, :] * (
        (0.55 if gold_frame else 0.35) * spec)[..., None]
    # crisp 1 px highlight along the outer top edge, dark keyline along the outer edge
    up = np.clip(-np.gradient(d, axis=0) * SS, 0, 1)
    edge_hi = np.exp(-((t_in - 1.0) / 0.45) ** 2) * up * (0.9 if not pressed else 0.25)
    col = col + (GOLD_HI if gold_frame else np.array([0.78, 0.80, 0.85]))[None, None, :] * ((0.55 if gold_frame else 0.75) * edge_hi)[..., None]
    key = np.exp(-((t_in - 0.25) / 0.35) ** 2)
    col = col * (1 - 0.55 * key)[..., None]
    if pressed:
        col = col * 0.82
    band = cover(d) * (1 - cover(d + fw - 0.1))
    over(out, np.clip(col, 0, 1), band)

    # thin gold / bronze hairline just inside the frame (double-frame look)
    if style in ("go", "iron"):
        hl = np.exp(-((t_in - (fw + 1.6)) / 0.42) ** 2) * (t_in > fw)
        if not nine:
            # fade the hairline out behind the text, it frames the ends only for iron
            pass
        over(out, GOLD_HI * 0.95 if style == "go" else BRONZE, (0.45 if style == "go" else 0.38) * hl * (0.7 if pressed else 1.0))

    # ring: inner glow onto the field
    if style == "ring":
        ig = np.exp(np.minimum(d + fw, 0) / 2.4) * (d < -fw)
        over(out, GOLD_HI, 0.22 * ig)

    # rivets in the four corners (on the chamfer)
    if rivets and not nine and fw >= 4:
        r = max(1.7, fw * 0.40)
        off = ch * 0.5 + fw * 0.5 * math.sqrt(2) * 0.72
        for (cx, sx) in ((x0, 1), (x1, -1)):
            for (cy, sy) in ((y0, 1), (y1, -1)):
                px, py = cx + sx * off, cy + sy * off
                rd = np.hypot(xs - px, ys - py)
                dome = np.sqrt(np.clip(1 - (rd / r) ** 2, 0, 1))
                rn = normal_from_height(dome, r * 0.9)
                rdif, rspec = lit(rn, light)
                rc = (GOLD if not gold_frame else GOLD_HI * 0.92) * (0.35 + 0.6 * rdif)[..., None] + GOLD_HI * (0.9 * rspec)[..., None]
                over(out, np.clip(rc * (0.85 if pressed else 1), 0, 1), cover(rd - r))
                over(out, np.zeros(3), 0.5 * np.exp(-((rd - r - 0.3) / 0.35) ** 2))   # seat shadow
    return downsample(out)


def nine_source(style, state, k=16, mid=16, margin=3):
    w = h = 2 * k + mid
    return framed(w, h, style, state, margin=margin, fw=5, ch=7, nine=True, rivets=False)


def tab(w, h, state):
    """race / gender tab: a dark lacquered plate that fades upward, bronze base line; pressed = warm lift"""
    xs, ys = coords(w, h)
    out = np.zeros(xs.shape + (4,), np.float32)
    x0, y0, x1, y1 = 2, 4, w - 2, h - 4
    d = sd_round(xs, ys, x0, y0, x1, y1, 3)
    fy = np.clip((ys - y0) / (y1 - y0), 0, 1)
    side = smooth(0, 18, np.minimum(xs - x0, x1 - xs))                     # fade the ends
    if state == "pressed":
        col = np.array([0.30, 0.22, 0.12]) * (0.6 + 0.4 * fy)[..., None]
        over(out, col, (0.10 + 0.30 * fy) * cover(d) * side)
    else:
        over(out, np.array([0.02, 0.025, 0.03]), (0.06 + 0.22 * fy) * cover(d) * side)
    # base line: bronze hairline with a tapered fade, and a dark line under it
    ln = np.exp(-((ys - (y1 - 1.5)) / 0.45) ** 2) * side
    over(out, BRONZE * (1.3 if state == "pressed" else 1.0), 0.55 * ln)
    over(out, np.zeros(3), 0.45 * np.exp(-((ys - (y1 - 0.5)) / 0.35) ** 2) * side)
    # faint dividers at both ends (half each, so neighbouring tabs share one divider)
    for ex in (x0 + 0.5, x1 - 0.5):
        dv = np.exp(-((xs - ex) / 0.4) ** 2) * smooth(y0 + 8, y1 - 4, ys) * (1 - smooth(y1 - 4, y1, ys))
        over(out, BRONZE, 0.30 * dv)
    return downsample(out)


def tab_selected(w, h):
    xs, ys = coords(w, h)
    out = np.zeros(xs.shape + (4,), np.float32)
    x0, y0, x1, y1 = 2, 4, w - 2, h - 4
    d = sd_round(xs, ys, x0, y0, x1, y1, 3)
    fy = np.clip((ys - y0) / (y1 - y0), 0, 1)
    side = smooth(0, 22, np.minimum(xs - x0, x1 - xs))
    over(out, np.array([0.05, 0.045, 0.04]), 0.35 * cover(d))
    over(out, GOLD, (0.04 + 0.30 * fy ** 2.2) * cover(d) * side)                     # warm light from the line
    ln = np.exp(-((ys - (y1 - 2.0)) / 0.6) ** 2) * side
    over(out, GOLD_HI, 0.95 * ln)
    over(out, np.zeros(3), 0.5 * np.exp(-((ys - (y1 - 0.6)) / 0.35) ** 2) * side)
    for ex in (x0 + 0.5, x1 - 0.5):
        dv = np.exp(-((xs - ex) / 0.45) ** 2) * smooth(y0 + 6, y1, ys)
        over(out, GOLD, 0.45 * dv)
    return downsample(out)


def underline(w, h):
    xs, ys = coords(w, h)
    out = np.zeros(xs.shape + (4,), np.float32)
    cx, cy = w / 2.0, h / 2.0 + 1
    taper = np.clip(1 - np.abs(xs - cx) / (w / 2.0 - 2), 0, 1) ** 0.55
    over(out, GOLD, 0.45 * np.exp(-((ys - cy) / 2.6) ** 2) * taper)                  # glow
    core = np.exp(-((ys - cy) / (0.55 + 0.35 * taper)) ** 2) * taper
    over(out, GOLD_HI, core)
    over(out, np.array([1.0, 0.97, 0.85]), 0.55 * np.exp(-((ys - cy + 0.2) / 0.3) ** 2) * taper ** 3)
    # centre diamond
    dd = (np.abs(xs - cx) + np.abs(ys - cy) * 1.0) - 4.2
    over(out, GOLD, cover(dd))
    over(out, GOLD_HI, cover(dd + 1.4))
    over(out, np.zeros(3), 0.55 * np.exp(-((dd - 0.2) / 0.35) ** 2))
    return downsample(out)


def panel(w, h, nine=False):
    """creator panel: deep slate glass; the stretched whole texture keeps soft edges only, the 9-slice one gets the
    crisp bronze inner line and the corner brackets"""
    xs, ys = coords(w, h)
    out = np.zeros(xs.shape + (4,), np.float32)
    d = sd_round(xs, ys, 0, 0, w, h, 10 if not nine else 8)
    fy = np.clip(ys / h, 0, 1)[..., None]
    col = np.array([0.050, 0.058, 0.075]) * (1 - fy) + np.array([0.022, 0.026, 0.034]) * fy
    if not nine:
        col = col * (1 + 0.05 * sample("stone", xs, ys, 2.0))[..., None]
        over(out, col, 0.70 * cover(d, 0.12))                                     # soft edge (stretch-proof)
        rim = np.exp(-((-d - 2.0) / 3.0) ** 2) * (1 - fy[..., 0] * 0.5)
        over(out, np.array([0.45, 0.47, 0.52]), 0.08 * rim)
        return downsample(out)
    over(out, col, 0.74 * cover(d))
    over(out, np.zeros(3), 0.8 * np.exp(-((-d - 0.5) / 0.45) ** 2))                  # dark keyline
    over(out, np.array([0.55, 0.57, 0.62]), 0.20 * np.exp(-((-d - 1.4) / 0.4) ** 2))     # faint steel rim
    over(out, BRONZE, 0.60 * np.exp(-((-d - 7.0) / 0.42) ** 2))                         # bronze inner line
    # corner brackets: short gold L with a diamond
    for (cx, sx) in ((0, 1), (w, -1)):
        for (cy, sy) in ((0, 1), (h, -1)):
            lx, ly = (xs - cx) * sx, (ys - cy) * sy
            arm = ((np.abs(ly - 3.5) < 0.85) & (lx > 2.6) & (lx < 21)) | ((np.abs(lx - 3.5) < 0.85) & (ly > 2.6) & (ly < 21))
            fade = np.clip(1 - (np.maximum(lx, ly) - 12) / 9, 0, 1)
            over(out, GOLD, arm * fade)
            dm = np.abs(lx - 7.5) + np.abs(ly - 7.5) - 2.8
            over(out, np.zeros(3), 0.6 * np.exp(-((dm - 0.3) / 0.4) ** 2))
            over(out, GOLD_HI, cover(dm))
    return downsample(out)


def medallion(w, h, state, direction, small=False):
    """round (big arrow) or square (small arrow) iron button with a gold chevron"""
    xs, ys = coords(w, h)
    pressed = state == "pressed"
    out = np.zeros(xs.shape + (4,), np.float32)
    c = w / 2.0
    if small:
        d = sd_chamfer(xs, ys, 2, 2, w - 2, h - 2, 5)
        fw = 3.0
    else:
        d = np.hypot(xs - c, ys - c) - (c - 7)
        fw = 5.0
    ds = d if small else np.hypot(xs - c, ys - c - (0.6 if pressed else 1.5)) - (c - 7)
    over(out, np.zeros(3), 0.6 * np.exp(-np.maximum(ds, 0) / 1.4) * (ds > -2))
    fy = np.clip(ys / h, 0, 1)[..., None]
    field = FIELD_TOP * (1 - fy) + FIELD_BOT * fy
    if pressed:
        field = field * 0.8
    di = d if small else np.hypot(xs - c, ys - c - (2 if pressed else 1)) - (c - 7)
    field = field * (1 - 0.5 * np.exp(np.minimum(di + fw, 0) / 2.0))[..., None]
    over(out, field, 0.95 * cover(d + fw - 0.5))
    t_in = -d
    t = np.clip(t_in / fw, 0, 1)
    hgt = smooth(0, 0.35, t) * (1 - smooth(0.7, 1.0, t))
    if fw >= 5:
        hgt = hgt - 0.5 * np.exp(-((t - 0.52) / 0.09) ** 2)
    hgt = hgt * (d < 0.5)
    n = normal_from_height(hgt, 1.1)
    light = LIGHT if not pressed else np.array([-0.2, 0.4, 0.89])
    dif, spec = lit(n, light)
    col = IRON * (0.86 + 0.07 * sample("iron", xs, ys))[..., None]
    col = col * (0.30 + 0.62 * dif)[..., None] + np.array([0.8, 0.82, 0.86]) * (0.35 * spec)[..., None]
    up = np.clip(-np.gradient(d, axis=0) * SS, 0, 1)
    col = col + np.array([0.72, 0.74, 0.78]) * (0.5 * np.exp(-((t_in - 1.0) / 0.45) ** 2) * up * (0.9 if not pressed else 0.25))[..., None]
    col = col * (1 - 0.55 * np.exp(-((t_in - 0.25) / 0.35) ** 2))[..., None]
    over(out, np.clip(col * (0.82 if pressed else 1), 0, 1), cover(d) * (1 - cover(d + fw - 0.1)))
    # chevron (gold, bevelled by a light top edge)
    s = (w - 2 * (fw + 8)) * (0.30 if not small else 0.36)
    sx = -1 if direction == "left" else 1
    px, py = (xs - c) * sx + s * 0.25, ys - c
    width = 2.6 if not small else 1.8
    seg = np.minimum(_sd_seg(px, py, -s * 0.5, -s, s * 0.5, 0), _sd_seg(px, py, s * 0.5, 0, -s * 0.5, s)) - width / 2
    over(out, np.zeros(3), 0.6 * np.exp(-np.maximum(_sd_seg_shift(seg), 0) / 1.0))
    gc = (GOLD_HI if not pressed else GOLD * 1.1)
    over(out, gc, cover(seg))
    return downsample(out)


def _sd_seg(px, py, ax, ay, bx, by):
    pax, pay, bax, bay = px - ax, py - ay, bx - ax, by - ay
    hh = np.clip((pax * bax + pay * bay) / (bax * bax + bay * bay), 0, 1)
    return np.hypot(pax - bax * hh, pay - bay * hh)


def _sd_seg_shift(seg):
    return seg - 0.3


def lobby_button(w, h, state):
    return framed(w, h, "iron", state, margin=2, fw=4, ch=5)


# ---- texture set -----------------------------------------------------------------------------------------------------
def build():
    """{relative dds path: float RGBA HxWx4}"""
    L = "gui/dfui/lobby/"
    t = {}
    for st in ("normal", "pressed"):
        t[L + "button_go_%s.dds" % st] = framed(256, 48, "go", st)
        t[L + "cc_button_%s.dds" % st] = framed(256, 48, "iron", st)
        t[L + "cc_tab_%s.dds" % st] = tab(256, 48, st)
        t[L + "button_left_%s.dds" % st] = lobby_button(100, 32, st)
        t[L + "button_right_%s.dds" % st] = lobby_button(100, 32, st)
        for dirn in ("left", "right"):
            t[L + "arrow_%s_%s.dds" % (dirn, st)] = medallion(64, 64, st, dirn)
            t[L + "select_%s_%s.dds" % (dirn, st)] = medallion(32, 32, st, dirn, small=True)
    t[L + "cc_button_ring.dds"] = framed(256, 48, "ring", "normal")
    t[L + "cc_tab_underline.dds"] = underline(256, 16)
    t[L + "cc_tab_selected.dds"] = tab_selected(256, 48)
    t[L + "cc_panel.dds"] = panel(512, 256)
    # 9-slice pieces
    for style, states in (("iron", ("normal", "pressed")), ("go", ("normal", "pressed")), ("ring", ("normal",))):
        for st in states:
            src = nine_source(style, st)
            for name, piece in cut9(src, 16).items():
                t[L + "cc9/%s_%s_%s.dds" % (style, st, name)] = piece
                if style == "ring":
                    t[L + "cc9/%s_pressed_%s.dds" % (style, name)] = piece
    psrc = panel(64, 64, nine=True)
    for name, piece in cut9(psrc, 24).items():
        for st in ("normal", "pressed"):
            t[L + "cc9/panel_%s_%s.dds" % (st, name)] = piece
    return t


def cut9(src, k):
    """corners k x k; edges and middle cut as k-px (16 for the middle) strips, made uniform along the axis the game
    tiles / stretches them, so no seams or smeared grain"""
    h, w = src.shape[:2]
    m0, m1 = k, w - k
    n0, n1 = k, h - k
    mw = 16 if (m1 - m0) >= 16 else (m1 - m0)
    mx0 = (w - mw) // 2
    my0 = (h - mw) // 2

    def along_x(a):     # uniform across x (tiles / stretches horizontally)
        return np.repeat(_mean_pm(a, 1), a.shape[1], 1)

    def along_y(a):
        return np.repeat(_mean_pm(a, 0), a.shape[0], 0)
    p = {
        "tl": src[:k, :k], "tr": src[:k, w - k:], "bl": src[h - k:, :k], "br": src[h - k:, w - k:],
        "t": along_x(src[:k, mx0:mx0 + mw]), "b": along_x(src[h - k:, mx0:mx0 + mw]),
        "l": along_y(src[my0:my0 + mw, :k]), "r": along_y(src[my0:my0 + mw, w - k:]),
    }
    p["m"] = np.repeat(np.repeat(_mean_pm(_mean_pm(src[my0:my0 + mw, mx0:mx0 + mw], 1), 0), mw, 0), mw, 1)
    return {kk: np.ascontiguousarray(v) for kk, v in p.items()}


def _mean_pm(a, axis):
    al = a[..., 3:4]
    s = (a[..., :3] * al).sum(axis, keepdims=True)
    sa = al.sum(axis, keepdims=True)
    rgb = np.where(sa > 1e-6, s / np.maximum(sa, 1e-6), 0)
    return np.concatenate([rgb, al.mean(axis, keepdims=True)], -1)


# ---- encoding ----------------------------------------------------------------------------------------------------------
def bleed(rgba):
    """give fully transparent pixels the colour of their nearest visible neighbours (no dark fringe when filtered)"""
    a = rgba[..., 3]
    rgb = rgba[..., :3].copy()
    known = a > 0.004
    if known.all() or not known.any():
        return rgba
    acc, wsum = rgb * known[..., None], known.astype(np.float32)
    for _ in range(24):
        if (wsum > 0).all():
            break
        p = np.pad(acc, ((1, 1), (1, 1), (0, 0)), mode="edge")
        q = np.pad(wsum, 1, mode="edge")
        s = sum(p[1 + dy:p.shape[0] - 1 + dy, 1 + dx:p.shape[1] - 1 + dx] for dy in (-1, 0, 1) for dx in (-1, 0, 1))
        c = sum(q[1 + dy:q.shape[0] - 1 + dy, 1 + dx:q.shape[1] - 1 + dx] for dy in (-1, 0, 1) for dx in (-1, 0, 1))
        new = (wsum == 0) & (c > 0)
        acc = np.where(new[..., None], s / np.maximum(c, 1e-6)[..., None], acc)
        wsum = np.where(new, 1.0, wsum)
    out = rgba.copy()
    out[..., :3] = np.where(known[..., None], rgb, acc)
    return out


def to_u8(rgba):
    return np.clip(np.rint(bleed(rgba) * 255), 0, 255).astype(np.uint8)


def _blocks(u8):
    h, w = u8.shape[:2]
    return u8.reshape(h // 4, 4, w // 4, 4, 4).transpose(0, 2, 1, 3, 4).reshape(-1, 16, 4).astype(np.float32)


def _to565(c):
    c = np.clip(c, 0, 255)
    return ((np.rint(c[..., 0] * 31 / 255).astype(np.uint32) << 11) | (np.rint(c[..., 1] * 63 / 255).astype(np.uint32) << 5)
            | np.rint(c[..., 2] * 31 / 255).astype(np.uint32))


def _from565(v):
    return np.stack([((v >> 11) & 31) * 255.0 / 31, ((v >> 5) & 63) * 255.0 / 63, (v & 31) * 255.0 / 31], -1).astype(np.float32)


def bc3(u8):
    """BC3: alpha in 8-level mode; colour endpoints along the principal axis of the visible pixels, refined by a
    least-squares pass (keeps thin gold lines and gradients clean)"""
    B = _blocks(u8)
    n = B.shape[0]
    al = B[:, :, 3]
    a0 = np.rint(al.max(1)).astype(np.int32)
    a1 = np.rint(al.min(1)).astype(np.int32)
    lv = np.stack([a0, a1] + [((8 - i) * a0 + (i - 1) * a1) // 7 for i in range(2, 8)], 1).astype(np.float32)
    aidx = np.abs(al[:, :, None] - lv[:, None, :]).argmin(2).astype(np.uint64)
    aidx[a0 == a1] = 0
    abits = np.zeros(n, np.uint64)
    for i in range(16):
        abits |= aidx[:, i] << np.uint64(3 * i)
    rgb = B[:, :, :3]
    wgt = np.clip(al / 255.0, 0.02, 1.0)[:, :, None]
    mean = (rgb * wgt).sum(1, keepdims=True) / wgt.sum(1, keepdims=True)
    cen = rgb - mean
    cov = np.einsum("nki,nkj->nij", cen * wgt, cen)
    axis = np.ones((n, 3), np.float32)
    for _ in range(8):
        axis = np.einsum("nij,nj->ni", cov, axis)
        axis /= np.maximum(np.linalg.norm(axis, axis=1, keepdims=True), 1e-6)
    proj = np.einsum("nki,ni->nk", cen, axis)
    vis = al > 8
    pmin = np.where(vis, proj, 1e9).min(1)
    pmax = np.where(vis, proj, -1e9).max(1)
    none = ~vis.any(1)
    pmin[none], pmax[none] = proj[none].min(1), proj[none].max(1)
    e0 = mean[:, 0] + axis * pmax[:, None]
    e1 = mean[:, 0] + axis * pmin[:, None]
    for _ in range(2):                                     # least-squares refinement of the endpoints
        c0, c1 = _to565(e0), _to565(e1)
        f0, f1 = _from565(c0), _from565(c1)
        pal = np.stack([f0, f1, (2 * f0 + f1) / 3, (f0 + 2 * f1) / 3], 1)
        idx = (((rgb[:, :, None, :] - pal[:, None, :, :]) ** 2).sum(3)).argmin(2)
        wts = np.array([1.0, 0.0, 2 / 3, 1 / 3], np.float32)[idx]          # weight of e0
        ww = wgt[:, :, 0]
        A00 = (ww * wts * wts).sum(1); A01 = (ww * wts * (1 - wts)).sum(1); A11 = (ww * (1 - wts) ** 2).sum(1)
        b0 = (ww[:, :, None] * wts[:, :, None] * rgb).sum(1); b1 = (ww[:, :, None] * (1 - wts)[:, :, None] * rgb).sum(1)
        det = A00 * A11 - A01 * A01
        ok = np.abs(det) > 1e-3
        ne0 = (A11[:, None] * b0 - A01[:, None] * b1) / np.where(ok, det, 1)[:, None]
        ne1 = (A00[:, None] * b1 - A01[:, None] * b0) / np.where(ok, det, 1)[:, None]
        e0 = np.where(ok[:, None], np.clip(ne0, 0, 255), e0)
        e1 = np.where(ok[:, None], np.clip(ne1, 0, 255), e1)
    c0, c1 = _to565(e0), _to565(e1)
    swap = c0 < c1
    c0, c1 = np.where(swap, c1, c0), np.where(swap, c0, c1)
    f0, f1 = _from565(c0), _from565(c1)
    pal = np.stack([f0, f1, (2 * f0 + f1) / 3, (f0 + 2 * f1) / 3], 1)
    cidx = (((rgb[:, :, None, :] - pal[:, None, :, :]) ** 2).sum(3)).argmin(2).astype(np.uint32)
    cidx[c0 == c1] = 0
    cbits = np.zeros(n, np.uint32)
    for i in range(16):
        cbits |= cidx[:, i] << np.uint32(2 * i)
    out = np.zeros((n, 16), np.uint8)
    out[:, 0], out[:, 1] = a0, a1
    for k in range(6):
        out[:, 2 + k] = ((abits >> np.uint64(8 * k)) & np.uint64(255)).astype(np.uint8)
    out[:, 8], out[:, 9], out[:, 10], out[:, 11] = c0 & 255, c0 >> 8, c1 & 255, c1 >> 8
    for k in range(4):
        out[:, 12 + k] = (cbits >> np.uint32(8 * k)) & 255
    return out.tobytes()


def write_dds(path, u8):
    h, w = u8.shape[:2]
    assert w % 4 == 0 and h % 4 == 0, (path, w, h)
    data = bc3(u8)
    pf = struct.pack("<II4sIIIII", 32, 0x4, b"DXT5", 0, 0, 0, 0, 0)
    head = b"DDS " + struct.pack("<7I", 124, 0x81007, h, w, len(data), 0, 0) + b"\0" * 44 + pf + struct.pack("<5I", 0x1000, 0, 0, 0, 0)
    assert len(head) == 128
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "wb") as f:
        f.write(head + data)


def read_dds(path):
    """decode a DXT5 file written above -> uint8 HxWx4"""
    b = open(path, "rb").read()
    h, w = struct.unpack("<II", b[12:20])
    d = np.frombuffer(b[128:], np.uint8).reshape(-1, 16)
    a0, a1 = d[:, 0].astype(np.int32), d[:, 1].astype(np.int32)
    lv = np.stack([a0, a1] + [((8 - i) * a0 + (i - 1) * a1) // 7 for i in range(2, 8)], 1)
    small = a0 <= a1
    lv6 = np.stack([a0, a1] + [((6 - i) * a0 + i * a1) // 5 for i in range(1, 5)] + [np.zeros_like(a0), np.full_like(a0, 255)], 1)
    lv = np.where(small[:, None], lv6, lv)
    ab = np.zeros(len(d), np.uint64)
    for k in range(6):
        ab |= d[:, 2 + k].astype(np.uint64) << np.uint64(8 * k)
    ai = np.stack([((ab >> np.uint64(3 * i)) & np.uint64(7)).astype(np.int64) for i in range(16)], 1)
    alpha = np.take_along_axis(lv, ai, 1)
    c0 = d[:, 8].astype(np.uint32) | (d[:, 9].astype(np.uint32) << 8)
    c1 = d[:, 10].astype(np.uint32) | (d[:, 11].astype(np.uint32) << 8)
    f0, f1 = _from565(c0), _from565(c1)
    pal = np.stack([f0, f1, (2 * f0 + f1) / 3, (f0 + 2 * f1) / 3], 1)
    cb = d[:, 12].astype(np.uint32) | (d[:, 13].astype(np.uint32) << 8) | (d[:, 14].astype(np.uint32) << 16) | (d[:, 15].astype(np.uint32) << 24)
    ci = np.stack([(cb >> np.uint32(2 * i)) & 3 for i in range(16)], 1).astype(np.int64)
    col = np.take_along_axis(pal, ci[:, :, None].repeat(3, 2), 1)
    px = np.concatenate([col, alpha[:, :, None]], 2)
    return np.clip(np.rint(px), 0, 255).astype(np.uint8).reshape(h // 4, w // 4, 4, 4, 4).transpose(0, 2, 1, 3, 4).reshape(h, w, 4)


# ---- preview -------------------------------------------------------------------------------------------------------------
def font(size, weight="semibold"):
    f = {"bold": "C:/Windows/Fonts/segoeuib.ttf", "semibold": "C:/Windows/Fonts/seguisb.ttf", "regular": "C:/Windows/Fonts/segoeui.ttf"}[weight]
    try:
        return ImageFont.truetype(f, size)
    except OSError:
        return ImageFont.load_default()


def stage_bg(w, h):
    """dusk stone hall stand-in: blue-grey dusk at the top, warm brazier light low left / right, dark floor"""
    ys, xs = np.mgrid[0:h, 0:w].astype(np.float32)
    fy = ys / h
    col = np.array([0.10, 0.11, 0.15]) * (1 - fy)[..., None] + np.array([0.035, 0.03, 0.03]) * fy[..., None]
    for bx in (0.12 * w, 0.88 * w):
        r = ((xs - bx) / (0.35 * w)) ** 2 + ((ys - 0.7 * h) / (0.5 * h)) ** 2
        col = col + np.array([0.20, 0.10, 0.03]) * np.exp(-r * 2.2)[..., None]
    rng = np.random.default_rng(5)
    col = col * (1 + 0.04 * rng.standard_normal((h, w)))[..., None]
    return Image.fromarray(np.clip(np.rint(col * 255), 0, 255).astype(np.uint8)).convert("RGBA")


def as_img(u8):
    return Image.fromarray(u8)


def assemble9(pieces, w, h, k):
    """what a 3x3 koc draws: corners 1:1, edges and middle stretched"""
    im = Image.new("RGBA", (w, h), (0, 0, 0, 0))

    def put(name, x0, y0, x1, y1):
        if x1 > x0 and y1 > y0:
            im.alpha_composite(as_img(pieces[name]).resize((x1 - x0, y1 - y0), Image.BILINEAR), (x0, y0))
    put("tl", 0, 0, k, k); put("t", k, 0, w - k, k); put("tr", w - k, 0, w, k)
    put("l", 0, k, k, h - k); put("m", k, k, w - k, h - k); put("r", w - k, k, w, h - k)
    put("bl", 0, h - k, k, h); put("b", k, h - k, w - k, h); put("br", w - k, h - k, w, h)
    return im


def label(img, text, f, fill=(255, 255, 255, 255), dy=0):
    d = ImageDraw.Draw(img)
    bb = d.textbbox((0, 0), text, font=f)
    x = (img.width - (bb[2] - bb[0])) / 2 - bb[0]
    y = (img.height - (bb[3] - bb[1])) / 2 - bb[1] + dy
    d.text((x + 0, y + 1), text, font=f, fill=(0, 0, 0, 170))
    d.text((x, y), text, font=f, fill=fill)
    return img


def preview(dds_root, out_png):
    def get(rel):
        return read_dds(os.path.join(dds_root, rel.replace("/", os.sep)))
    L = "gui/dfui/lobby/"
    W, H = 1500, 1260
    sheet = stage_bg(W, H)
    dr = ImageDraw.Draw(sheet)
    head, small, txt = font(20, "bold"), font(13, "regular"), (225, 215, 190, 255)
    f17, f16, f14, f18 = font(17, "bold"), font(16), font(14), font(18)
    y = 16
    dr.text((24, y), "Darkfall Infinite - premium lobby / creator buttons (decoded from the DXT5 files, real size)", font=head, fill=txt)
    y += 40

    def section(title):
        nonlocal y
        dr.text((24, y), title, font=small, fill=(170, 160, 140, 255))
        y += 22

    def stretch(rel, w, h):
        return as_img(get(rel)).resize((w, h), Image.BILINEAR)

    # 1: raw textures 1:1
    section("1. the textures 1:1 (256x48): primary normal / pressed, secondary normal / pressed, selection ring, ring over secondary")
    x = 24
    for rel in ("button_go_normal", "button_go_pressed", "cc_button_normal", "cc_button_pressed", "cc_button_ring"):
        sheet.alpha_composite(as_img(get(L + rel + ".dds")), (x, y)); x += 272
    y += 60
    x = 24
    for base, txtc in (("button_go", "Choose"), ("cc_button", "Back")):
        for st in ("normal", "pressed"):
            b = label(as_img(get(L + "%s_%s.dds" % (base, st))), txtc, f17 if base == "button_go" else f16,
                      (255, 255, 255, 255) if base == "button_go" else (226, 228, 232, 255))
            sheet.alpha_composite(b, (x, y)); x += 272
    b = as_img(get(L + "cc_button_normal.dds")); b.alpha_composite(as_img(get(L + "cc_button_ring.dds")))
    sheet.alpha_composite(label(b, "Human", f16), (x, y))
    y += 70

    # 2: as the screens use them today (whole texture stretched), next to the 9-slice version
    section("2. at the sizes the creator uses: top = today's code (one texture stretched), bottom = 9-slice pieces (cc9/*)")
    sizes = [("go", "Choose", 264, 56), ("go", "Choose selected gender", 320, 56), ("go", "Next", 220, 56),
             ("iron", "Back", 160, 52), ("iron", "Back", 150, 56), ("iron", "Random", 136, 44)]
    nine = {}
    for style in ("go", "iron", "ring"):
        for st in ("normal", "pressed"):
            nine[(style, st)] = {p: get(L + "cc9/%s_%s_%s.dds" % (style, st, p)) for p in ("tl", "t", "tr", "l", "m", "r", "bl", "b", "br")}
    for row in ("stretch", "nine"):
        x = 24
        for style, text, w, h in sizes:
            if row == "stretch":
                b = stretch(L + ("button_go_normal.dds" if style == "go" else "cc_button_normal.dds"), w, h)
            else:
                b = assemble9(nine[(style, "normal")], w, h, 16)
            fnt = f17 if style == "go" else (f14 if h <= 44 else f16)
            sheet.alpha_composite(label(b, text, fnt), (x, y)); x += w + 14
        y += 68
    # pressed + selected, 9-slice
    x = 24
    for style, st, text, w, h, ring in (("go", "pressed", "Choose (pressed)", 264, 56, False), ("iron", "pressed", "Back (pressed)", 180, 52, False),
                                        ("iron", "normal", "Male", 200, 52, True), ("iron", "normal", "Female", 200, 52, False)):
        b = assemble9(nine[(style, st)], w, h, 16)
        if ring:
            b.alpha_composite(assemble9(nine[("ring", "normal")], w, h, 16))
        sheet.alpha_composite(label(b, text, f17 if style == "go" else f16), (x, y)); x += w + 14
    y += 78

    # 3: race tab row on the panel
    section("3. race row: tabs on the creator panel (selected = underline today, or the optional lit tab cc_tab_selected)")
    races = ["Human", "Mirdain", "Dwarf", "Alfar", "Mahirim", "Orc"]
    for variant in ("underline", "lit"):
        tw, th = 150, 48
        px0 = 24
        pw, ph = tw * 6 + 48, th + 30
        sheet.alpha_composite(as_img(get(L + "cc_panel.dds")).resize((pw, ph), Image.BILINEAR), (px0, y))
        for i, r in enumerate(races):
            sel = i == 1
            pressed = i == 3
            if sel and variant == "lit":
                t = as_img(get(L + "cc_tab_selected.dds")).resize((tw, th), Image.BILINEAR)
            else:
                t = as_img(get(L + "cc_tab_%s.dds" % ("pressed" if pressed else "normal"))).resize((tw, th), Image.BILINEAR)
            label(t, r, f18, (255, 255, 255, 255) if sel else (168, 170, 176, 255), dy=-2)
            tx = px0 + 24 + i * tw
            sheet.alpha_composite(t, (tx, y + 15))
            if sel and variant == "underline":
                sheet.alpha_composite(as_img(get(L + "cc_tab_underline.dds")).resize((tw - 28, 12), Image.BILINEAR), (tx + 14, y + 15 + th - 14))
        dr.text((px0 + pw + 16, y + 30), "selected: Mirdain (%s); pressed: Alfar" % variant, font=small, fill=(170, 160, 140, 255))
        y += ph + 14
    y += 6

    # 4: panels
    section("4. panel: today's stretched cc_panel (soft edges) at 470x150, and the 9-slice panel (cc9/panel_*, 24 px corners) at 470x150")
    sheet.alpha_composite(as_img(get(L + "cc_panel.dds")).resize((470, 150), Image.BILINEAR), (24, y))
    pp = {p: get(L + "cc9/panel_normal_%s.dds" % p) for p in ("tl", "t", "tr", "l", "m", "r", "bl", "b", "br")}
    pan = assemble9(pp, 470, 150, 24)
    d2 = ImageDraw.Draw(pan)
    d2.text((28, 22), "Mirdain", font=font(22, "bold"), fill=(242, 214, 140, 255))
    d2.text((28, 58), "Elegant elves of the forests, masters of the bow.", font=f14, fill=(205, 205, 210, 255))
    sheet.alpha_composite(pan, (520, y))
    b = assemble9(nine[("go", "normal")], 200, 52, 16)
    sheet.alpha_composite(label(b, "Choose", f17), (520 + 470 - 200 - 20, y + 150 - 52 - 16))
    y += 166

    # 5: lobby pieces
    section("5. lobby: Back / Next 100x32 (normal, pressed), big arrows 64x64, small arrows 32x32 (normal, pressed)")
    x = 24
    for st in ("normal", "pressed"):
        for rel, tx in (("button_left", "Back"), ("button_right", "Next")):
            sheet.alpha_composite(label(as_img(get(L + "%s_%s.dds" % (rel, st))), tx, f14), (x, y + 16)); x += 112
    for st in ("normal", "pressed"):
        for dn in ("left", "right"):
            sheet.alpha_composite(as_img(get(L + "arrow_%s_%s.dds" % (dn, st))), (x, y)); x += 72
    for st in ("normal", "pressed"):
        for dn in ("left", "right"):
            sheet.alpha_composite(as_img(get(L + "select_%s_%s.dds" % (dn, st))), (x, y + 16)); x += 40
    y += 84

    # 6: 3x zoom for detail
    section("6. detail at 3x (nearest): primary, secondary, ring, underline")
    x = 24
    for rel in ("button_go_normal", "cc_button_normal", "cc_button_ring"):
        z = as_img(get(L + rel + ".dds")).crop((0, 0, 96, 48)).resize((288, 144), Image.NEAREST)
        sheet.alpha_composite(z, (x, y)); x += 304
    z = as_img(get(L + "cc_tab_underline.dds")).crop((80, 0, 176, 16)).resize((288, 48), Image.NEAREST)
    sheet.alpha_composite(z, (x, y + 48))
    y += 156
    sheet = sheet.crop((0, 0, W, min(H, y + 10)))
    sheet.convert("RGB").save(out_png)
    print("preview", out_png, sheet.size)


# ---- main --------------------------------------------------------------------------------------------------------------
def write_all(tex, root):
    for rel, f in sorted(tex.items()):
        write_dds(os.path.join(root, rel.replace("/", os.sep)), to_u8(f))
    print("wrote %d textures under %s" % (len(tex), root))


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--preview", help="render into a staging folder beside this PNG and write the preview sheet")
    ap.add_argument("--install", action="store_true", help="back up the current files, then write into the client data")
    ap.add_argument("--restore", help="copy a backup folder back into the client data")
    a = ap.parse_args()
    if a.restore:
        n = 0
        for r, _, fs in os.walk(a.restore):
            for f in fs:
                if f.endswith(".dds"):
                    rel = os.path.relpath(os.path.join(r, f), a.restore)
                    shutil.copy2(os.path.join(r, f), os.path.join(DATA, rel)); n += 1
        print("restored %d files from %s" % (n, a.restore))
        return
    tex = build()
    if a.install:
        stamp = datetime.datetime.now().strftime("%Y%m%d_%H%M%S")
        bdir = os.path.join(BACKUPS, stamp)
        saved = 0
        for rel in tex:
            src = os.path.join(DATA, rel.replace("/", os.sep))
            if os.path.exists(src):
                dst = os.path.join(bdir, rel.replace("/", os.sep))
                os.makedirs(os.path.dirname(dst), exist_ok=True)
                shutil.copy2(src, dst); saved += 1
        print("backed up %d existing files to %s" % (saved, bdir))
        write_all(tex, DATA)
        print("undo: python -I %s --restore %s   (new cc9/* and cc_tab_selected files stay; harmless)" % (__file__, bdir))
        return
    out_png = a.preview or os.path.join(os.getcwd(), "premium_buttons_preview.png")
    stage = os.path.join(os.path.dirname(os.path.abspath(out_png)), "premium_buttons_staging")
    write_all(tex, stage)
    preview(stage, out_png)


if __name__ == "__main__":
    main()
