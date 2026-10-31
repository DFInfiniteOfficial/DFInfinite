r"""Darkfall Infinite loading screen: art + tips -> game textures, and mock-ups.  Source/notes/loading_screen.md

  python -I 32bit\Server\tools\make_loading_art.py              convert art + tips, write all textures
  python -I 32bit\Server\tools\make_loading_art.py --mockups    ... and render the mock-up PNGs
  python -I 32bit\Server\tools\make_loading_art.py --placeholders   (re)paint the placeholder pictures

Inputs
  Source\override_ui\loading_art\*.png   the loading pictures (1536x1024 landscape, 3:2; 1024x1024 works too). Every
                                         top-level PNG whose name does not start with "_" is one picture; subfolders
                                         (_rejected\, _placeholder\) are ignored. With no such PNG the generated
                                         placeholders in loading_art\_placeholder\ are used instead.
  Source\override_ui\loading_tips.txt    one tip per line (# = comment), at most two lines on screen each.
  Source\override_ui\loading_anchors.txt optional crop anchor per picture ("<png> ax ay"; unlisted = centred).
  Source\override_ui\loading_music\*.ogg loading music (OGG Vorbis 44.1 kHz stereo, made to loop); top-level files not
                                         starting with "_"; the .mp3 sources beside them are ignored. Copied as
                                         data\dev\dfdata\audio\dfui\loading\music_NN.ogg (+ music.txt); erm counts them too.

Outputs (data\dev\dfdata\texture\dds\gui\dfui\loading\, DXT5 with full mipmaps, power-of-two sizes, like the game's own
ls_*.dds loading textures):
  art_NN.dds    2048x1024: the picture cover-cropped to 3:2 (never stretched), stored 4/3 wider (erm draws it 3/4 as
                wide again, so it shows undistorted); stale art_NN beyond the count are deleted
  tip_NN.dds    1024x128: "TIP" + the text, bottom-aligned, with a soft shadow
  stage_0..3    512x32: the step labels over the bar
  brand.dds     1024x256: DARKFALL / INFINITE wordmark + tagline (drawn at 1.5x)
  shade.dds     512x512: vignette + darkened bottom third and top-left (stretched over the screen)
  anchors.txt   "NN ax ay" per picture that has an anchor (erm reads it once at start-up)
  glow.dds      256x16: the light that runs along the bar;  white.dds 8x8: base fill / bar (tinted in erm)
  manifest.txt
The game counts art_NN / tip_NN when it starts (erm, through the game's file system), so new pictures or tips need
this script and a client restart - no Java rebuild. Players get them through the patch (data\dev\dfdata is patch
content): rebuild the patch manifest (Source\tools\build_player_package.py or Source\patcher\build_manifest.py).

Mock-ups (--mockups) -> Source\override_ui\loading_mockups\: the layer positions come from the installed
DfUiLoadingLayout class itself (run on the bundled JRE), so they are exactly what erm computes; the textures are
decoded back from the DDS files just written.
"""
import math
import os
import random
import re
import struct
import subprocess
import sys

import numpy as np
from PIL import Image, ImageDraw, ImageFilter, ImageFont

import sys, pathlib  # noqa: E401
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi  # noqa: E402
ROOT = dfi.GAME32.as_posix()   # game install root (data, jre, Build)
CLIENT_SRC = dfi.CLIENT32_SRC.as_posix()   # override_ui, override (old Source\override*)
ART_SRC = CLIENT_SRC + "/override_ui/loading_art"
PLACEHOLDER_DIR = ART_SRC + "/_placeholder"
TIPS = CLIENT_SRC + "/override_ui/loading_tips.txt"
ANCHORS = CLIENT_SRC + "/override_ui/loading_anchors.txt"
MUSIC_SRC = CLIENT_SRC + "/override_ui/loading_music"
MUSIC_OUT = ROOT + "/data/dev/dfdata/audio/dfui/loading"
TEX_ROOT = ROOT + "/data/dev/dfdata/texture/dds/"
OUT = TEX_ROOT + "gui/dfui/loading"
MOCK = CLIENT_SRC + "/override_ui/loading_mockups"
OVERRIDE_UI = CLIENT_SRC + "/override_ui"
JAVA = ROOT + "/jre/bin/java.exe"

F_BOLD = "C:/Windows/Fonts/segoeuib.ttf"
F_SEMI = "C:/Windows/Fonts/seguisb.ttf"
F_REG = "C:/Windows/Fonts/segoeui.ttf"
F_LIGHT = "C:/Windows/Fonts/segoeuil.ttf"

TEXT = (232, 236, 241)
TEXT_DIM = (184, 192, 204)
ACCENT = (59, 130, 246)
ACCENT_TEXT = (156, 195, 255)
# runtime tints in erm (mirrored here for the mock-ups only)
BASE_RGB = (0.043, 0.055, 0.075)
ACCENT_RGB = (0.231, 0.510, 0.965)
GLOW_RGB = (0.576, 0.773, 0.992)

ART_W, ART_H, ART_TW, ART_TH = 1536, 1024, 2048, 1024
TIP_TW, TIP_TH, TIP_PAD, TIP_BOTTOM = 1024, 128, 4, 124
STAGE_TW, STAGE_TH, STAGE_RIGHT = 512, 32, 504
BRAND_TW, BRAND_TH, BRAND_PAD = 1024, 256, 16
STAGES = ["LOADING", "LOADING THE ZONE", "PREPARING THE WORLD", "ENTERING THE WORLD"]
MAX_FILES = 64


# ---- DXT5 (BC3) encoder with mipmaps, numpy ------------------------------------------------------------------------
def _blocks(rgba):
    h, w = rgba.shape[:2]
    bh, bw = max(1, (h + 3) // 4), max(1, (w + 3) // 4)
    if h % 4 or w % 4 or h < 4 or w < 4:   # small mips: pad by edge replication to whole blocks
        rgba = np.pad(rgba, ((0, bh * 4 - h), (0, bw * 4 - w), (0, 0)), mode="edge")
    return rgba.reshape(bh, 4, bw, 4, 4).transpose(0, 2, 1, 3, 4).reshape(-1, 16, 4).astype(np.float32)


def _to565(c):
    c = np.clip(np.rint(c), 0, 255)
    return ((np.rint(c[..., 0] * 31 / 255).astype(np.uint32) << 11) | (np.rint(c[..., 1] * 63 / 255).astype(np.uint32) << 5)
            | np.rint(c[..., 2] * 31 / 255).astype(np.uint32))


def _from565(v):
    r = ((v >> 11) & 31).astype(np.float32) * 255 / 31
    g = ((v >> 5) & 63).astype(np.float32) * 255 / 63
    b = (v & 31).astype(np.float32) * 255 / 31
    return np.stack([r, g, b], -1)


def bc3(rgba):
    """rgba uint8 HxWx4 -> BC3 bytes of one mip level"""
    B = _blocks(rgba)
    n = B.shape[0]
    # alpha: 8-level mode between the block's max and min
    al = B[:, :, 3]
    a0 = np.rint(al.max(1)).astype(np.int32)
    a1 = np.rint(al.min(1)).astype(np.int32)
    lv = [a0, a1] + [((8 - i) * a0 + (i - 1) * a1) // 7 for i in range(2, 8)]
    lv = np.stack(lv, 1).astype(np.float32)                               # n x 8
    aidx = np.abs(al[:, :, None] - lv[:, None, :]).argmin(2).astype(np.uint64)   # n x 16
    aidx[a0 == a1] = 0
    abits = np.zeros(n, np.uint64)
    for i in range(16):
        abits |= aidx[:, i] << np.uint64(3 * i)
    # colour: range fit along the block's luminance-correlated bounding box, ignoring transparent pixels
    rgb = B[:, :, :3]
    mask = (al > 8)[:, :, None]
    anyop = mask.any(1)[:, 0]
    mask[~anyop] = True
    big = np.float32(1e9)
    mn = np.where(mask, rgb, big).min(1)
    mx = np.where(mask, rgb, -big).max(1)
    lum = rgb @ np.array([0.299, 0.587, 0.114], np.float32)
    m = mask[:, :, 0].astype(np.float32)
    cnt = m.sum(1, keepdims=True)
    lmean = (lum * m).sum(1, keepdims=True) / cnt
    cmean = (rgb * m[:, :, None]).sum(1) / cnt
    cov = (((rgb - cmean[:, None, :]) * (lum - lmean)[:, :, None]) * m[:, :, None]).sum(1)
    neg = cov < 0
    hi = np.where(neg, mn, mx)
    lo = np.where(neg, mx, mn)
    inset = (hi - lo) / 16.0
    hi, lo = hi - inset, lo + inset
    c0, c1 = _to565(hi), _to565(lo)
    swap = c0 < c1
    c0, c1 = np.where(swap, c1, c0), np.where(swap, c0, c1)
    e0, e1 = _from565(c0), _from565(c1)
    pal = np.stack([e0, e1, (2 * e0 + e1) / 3, (e0 + 2 * e1) / 3], 1)  # n x 4 x 3
    d = ((rgb[:, :, None, :] - pal[:, None, :, :]) ** 2).sum(3)        # n x 16 x 4
    cidx = d.argmin(2).astype(np.uint32)
    cidx[c0 == c1] = 0
    cbits = np.zeros(n, np.uint32)
    for i in range(16):
        cbits |= cidx[:, i] << np.uint32(2 * i)
    out = np.zeros((n, 16), np.uint8)
    out[:, 0] = a0
    out[:, 1] = a1
    for k in range(6):
        out[:, 2 + k] = ((abits >> np.uint64(8 * k)) & np.uint64(255)).astype(np.uint8)
    out[:, 8] = c0 & 255
    out[:, 9] = c0 >> 8
    out[:, 10] = c1 & 255
    out[:, 11] = c1 >> 8
    for k in range(4):
        out[:, 12 + k] = (cbits >> np.uint32(8 * k)) & 255
    return out.tobytes()


def mip_chain(img):
    """RGBA PIL image -> list of uint8 arrays, level 0 .. 1x1 (box filter on premultiplied alpha)"""
    a = np.asarray(img.convert("RGBA")).astype(np.float32)
    levels = [a]
    while a.shape[0] > 1 or a.shape[1] > 1:
        h, w = a.shape[:2]
        nh, nw = max(1, h // 2), max(1, w // 2)
        p = a.copy()
        p[:, :, :3] *= p[:, :, 3:4] / 255.0
        p = p[:nh * (h // nh), :nw * (w // nw)].reshape(nh, h // nh, nw, w // nw, 4).mean((1, 3))
        al = p[:, :, 3:4]
        p[:, :, :3] = np.where(al > 0.5, p[:, :, :3] * 255.0 / np.maximum(al, 1e-6), 0)
        a = p
        levels.append(a)
    return [np.clip(np.rint(l), 0, 255).astype(np.uint8) for l in levels]


def write_dds(path, img):
    w, h = img.size
    assert w & (w - 1) == 0 and h & (h - 1) == 0, (path, w, h)
    levels = mip_chain(img)
    data = [bc3(l) for l in levels]
    pf = struct.pack("<II4sIIIII", 32, 0x4, b"DXT5", 0, 0, 0, 0, 0)
    head = b"DDS " + struct.pack("<7I", 124, 0xA1007, h, w, len(data[0]), 0, len(levels)) + b"\0" * 44 + pf + \
        struct.pack("<5I", 0x401008, 0, 0, 0, 0)
    assert len(head) == 128
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "wb") as f:
        f.write(head + b"".join(data))


# ---- text helpers ----------------------------------------------------------------------------------------------------
def spaced_width(d, txt, font, sp):
    return sum(d.textlength(ch, font=font) for ch in txt) + sp * (len(txt) - 1)


def draw_spaced(d, xy, txt, font, sp, fill):
    x, y = xy
    for ch in txt:
        d.text((x, y), ch, font=font, fill=fill)
        x += d.textlength(ch, font=font) + sp


def with_shadow(content, blur, alpha, spread=0):
    """content RGBA -> content over a soft black shadow of its alpha (colour 0 where transparent: no fringes)"""
    a = content.getchannel("A")
    if spread:
        a = a.filter(ImageFilter.MaxFilter(spread * 2 + 1))
    sh = a.filter(ImageFilter.GaussianBlur(blur)).point(lambda v: int(v * alpha))
    base = Image.merge("RGBA", (Image.new("L", content.size, 4), Image.new("L", content.size, 6),
                                Image.new("L", content.size, 10), sh))
    return Image.alpha_composite(base, content)


# ---- fixed overlay textures ------------------------------------------------------------------------------------------
def make_brand():
    W, H = BRAND_TW, BRAND_TH
    big = ImageFont.truetype(F_BOLD, 10)
    probe = ImageDraw.Draw(Image.new("RGBA", (8, 8)))
    target = 780.0
    size = 10
    while True:   # DARKFALL ~780 px wide in the texture (520 px design at k = 1.5)
        f = ImageFont.truetype(F_BOLD, size + 1)
        if spaced_width(probe, "DARKFALL", f, (size + 1) * 0.06) > target:
            break
        size += 1
    big = ImageFont.truetype(F_BOLD, size)
    sp1 = size * 0.06
    w1 = spaced_width(probe, "DARKFALL", big, sp1)
    x0 = BRAND_PAD
    top = BRAND_PAD + 4
    bb = probe.textbbox((0, 0), "D", font=big)            # cap box
    cap_top, cap_bot = bb[1], bb[3]
    # DARKFALL with a light vertical gradient (white -> cool silver), like the launcher
    mask = Image.new("L", (W, H), 0)
    draw_spaced(ImageDraw.Draw(mask), (x0, top - cap_top), "DARKFALL", big, sp1, 255)
    grad = Image.new("RGBA", (W, H))
    gy0, gy1 = top, top + (cap_bot - cap_top)
    g = np.zeros((H, W, 4), np.uint8)
    for y in range(H):
        t = min(1.0, max(0.0, (y - gy0) / max(1.0, gy1 - gy0)))
        c0, c1 = (248, 250, 252), (182, 192, 207)
        g[y, :, :3] = [int(c0[k] + (c1[k] - c0[k]) * t) for k in range(3)]
    g[:, :, 3] = 255
    grad = Image.fromarray(g)
    content = Image.new("RGBA", (W, H), (0, 0, 0, 0))
    content.paste(grad, (0, 0), mask)
    d = ImageDraw.Draw(content)
    # -- INFINITE -- centred under DARKFALL, with rules either side
    small = ImageFont.truetype(F_SEMI, int(size * 0.235))
    sp2 = small.size * 0.62
    w2 = spaced_width(d, "INFINITE", small, sp2)
    sbb = d.textbbox((0, 0), "I", font=small)
    y2 = top + (cap_bot - cap_top) + int(size * 0.13)
    cx = x0 + w1 / 2.0
    draw_spaced(d, (cx - w2 / 2.0, y2 - sbb[1]), "INFINITE", small, sp2, ACCENT_TEXT + (255,))
    ry = y2 + (sbb[3] - sbb[1]) / 2.0
    gapx = small.size * 0.9
    for xa, xb in ((x0 + 6, cx - w2 / 2.0 - gapx), (cx + w2 / 2.0 + gapx, x0 + w1 - 6)):
        # rule fading towards the outer end
        steps = 40
        for i in range(steps):
            fa = i / float(steps)
            xs, xe = xa + (xb - xa) * fa, xa + (xb - xa) * (i + 1) / float(steps)
            fade = fa if xa < cx - w2 / 2.0 and xb <= cx else 1.0 - fa
            if xa > cx:
                fade = 1.0 - fa
            d.line([(xs, ry), (xe, ry)], fill=ACCENT + (int(40 + 170 * fade),), width=2)
    # tagline, left-aligned with the wordmark
    tag = ImageFont.truetype(F_REG, int(size * 0.205))
    tbb = d.textbbox((0, 0), "The", font=tag)
    y3 = y2 + (sbb[3] - sbb[1]) + int(size * 0.17)
    d.text((x0 + 2, y3 - tbb[1]), "Darkfall is Now Forever", font=tag, fill=TEXT_DIM + (255,))
    bottom = y3 + (tbb[3] - tbb[1]) + 10
    assert bottom < H - 8, ("brand overflows", bottom)
    return with_shadow(content, 9, 0.55, spread=2)


def make_stage(label):
    W, H = STAGE_TW, STAGE_TH
    f = ImageFont.truetype(F_SEMI, 21)
    content = Image.new("RGBA", (W, H), (0, 0, 0, 0))
    d = ImageDraw.Draw(content)
    sp = f.size * 0.16
    tw = spaced_width(d, label, f, sp)
    bb = d.textbbox((0, 0), "A", font=f)
    y = (H - (bb[3] - bb[1])) / 2.0 - bb[1]
    draw_spaced(d, (STAGE_RIGHT - tw, y), label, f, sp, (205, 213, 224, 255))
    return with_shadow(content, 3, 0.75, spread=1)


def wrap(d, text, font, maxw):
    words, lines, cur = text.split(), [], ""
    for wd in words:
        t = (cur + " " + wd).strip()
        if d.textlength(t, font=font) <= maxw or not cur:
            cur = t
        else:
            lines.append(cur)
            cur = wd
    if cur:
        lines.append(cur)
    return lines


def make_tip(text):
    W, H = TIP_TW, TIP_TH
    content = Image.new("RGBA", (W, H), (0, 0, 0, 0))
    d = ImageDraw.Draw(content)
    f = ImageFont.truetype(F_REG, 21)
    lab = ImageFont.truetype(F_BOLD, 13)
    lines = wrap(d, text, f, W - 2 * TIP_PAD - 24)
    if len(lines) == 2:   # balance the two lines: the break that makes the longer line shortest
        words = text.split()
        best = None
        for k in range(1, len(words)):
            a, b = " ".join(words[:k]), " ".join(words[k:])
            wa, wb = d.textlength(a, font=f), d.textlength(b, font=f)
            if max(wa, wb) <= W - 2 * TIP_PAD - 24 and (best is None or max(wa, wb) < best[0]):
                best = (max(wa, wb), [a, b])
        if best:
            lines = best[1]
    if len(lines) > 2:
        raise SystemExit("tip too long for two lines (%d): %s" % (len(lines), text))
    asc, desc = f.getmetrics()
    lh = 29
    xb = d.textbbox((0, 0), "x", font=f)
    # bottom-aligned: the last line's descender box ends at TIP_BOTTOM
    y_last = TIP_BOTTOM - (asc + desc)
    ys = [y_last - lh * (len(lines) - 1 - i) for i in range(len(lines))]
    for y, ln in zip(ys, lines):
        d.text((TIP_PAD, y), ln, font=f, fill=TEXT + (255,))
    # "TIP" label above the first line: accent, letter-spaced
    first_top = ys[0] + d.textbbox((0, 0), "T", font=f)[1]
    lbb = d.textbbox((0, 0), "TIP", font=lab)
    ly = first_top - 9 - (lbb[3] - lbb[1]) - lbb[1]
    draw_spaced(d, (TIP_PAD + 1, ly), "TIP", lab, 2.6, ACCENT_TEXT + (255,))
    # short accent rule after the label
    lw = spaced_width(d, "TIP", lab, 2.6)
    ry = ly + lbb[1] + (lbb[3] - lbb[1]) / 2.0
    d.line([(TIP_PAD + lw + 10, ry), (TIP_PAD + lw + 34, ry)], fill=ACCENT + (200,), width=2)
    return with_shadow(content, 5, 0.8, spread=1), len(lines)


def make_shade():
    n = 512
    y, x = np.mgrid[0:n, 0:n].astype(np.float32) / (n - 1)

    def ss(v):
        v = np.clip(v, 0, 1)
        return v * v * (3 - 2 * v)
    bottom = ss((y - 0.50) / 0.50) ** 1.15 * 0.88                     # lower half darkens to 88 % at the edge
    tl = (1 - ss(np.sqrt(((x - 0.10) / 0.70) ** 2 + ((y - 0.06) / 0.46) ** 2))) * 0.58   # behind the wordmark
    r = np.sqrt(((x - 0.5) / 0.5) ** 2 + ((y - 0.45) / 0.55) ** 2) / math.sqrt(2)
    vig = ss((r - 0.42) / 0.45) * 0.55
    a = 1 - (1 - bottom) * (1 - tl) * (1 - vig)
    img = np.zeros((n, n, 4), np.uint8)
    img[:, :, 0], img[:, :, 1], img[:, :, 2] = 5, 7, 11
    img[:, :, 3] = np.clip(np.rint(a * 255), 0, 255).astype(np.uint8)
    return Image.fromarray(img)


def make_glow():
    W, H = 256, 16
    x = (np.arange(W, dtype=np.float32) - (W - 1) / 2.0) / (W / 2.0)
    ax = np.exp(-(x ** 2) * 3.2) * np.clip((1 - np.abs(x)) * 6, 0, 1)
    rows = {6: 1.0, 7: 1.0, 8: 1.0, 9: 1.0, 5: 0.42, 10: 0.42, 4: 0.2, 11: 0.2, 3: 0.09, 12: 0.09, 2: 0.035, 13: 0.035}
    img = np.zeros((H, W, 4), np.uint8)
    img[:, :, :3] = 255
    for yy, v in rows.items():
        img[yy, :, 3] = np.clip(np.rint(ax * v * 255), 0, 255).astype(np.uint8)
    return Image.fromarray(img)


# ---- art ---------------------------------------------------------------------------------------------------------------
def cover_crop(img, w, h):
    """scale to cover w x h and centre-crop: never stretched"""
    iw, ih = img.size
    s = max(w / float(iw), h / float(ih))
    nw, nh = max(w, int(math.ceil(iw * s))), max(h, int(math.ceil(ih * s)))
    img = img.resize((nw, nh), Image.LANCZOS)
    x0, y0 = (nw - w) // 2, (nh - h) // 2
    return img.crop((x0, y0, x0 + w, y0 + h))


def art_texture(path):
    im = Image.open(path).convert("RGB")
    pic = cover_crop(im, ART_W, ART_H)
    return pic, pic.resize((ART_TW, ART_TH), Image.LANCZOS).convert("RGBA")   # stored 4/3 wider; erm draws it 3/4


def find_art():
    real = sorted(os.path.join(ART_SRC, f) for f in os.listdir(ART_SRC)
                  if f.lower().endswith(".png") and not f.startswith("_") and os.path.isfile(os.path.join(ART_SRC, f))) \
        if os.path.isdir(ART_SRC) else []
    if real:
        return real, False
    if not os.path.isdir(PLACEHOLDER_DIR) or not [f for f in os.listdir(PLACEHOLDER_DIR) if f.endswith(".png")]:
        paint_placeholders()
    return sorted(os.path.join(PLACEHOLDER_DIR, f) for f in os.listdir(PLACEHOLDER_DIR) if f.lower().endswith(".png")), True


# ---- placeholder pictures (procedural, in the launcher's style; replaced by the real art) ----------------------------
def ridge(width, base, amp, seed, rough=0.55):
    rnd = random.Random(seed)
    n = 256
    hs = [0.0] * (n + 1)
    hs[0], hs[n] = rnd.uniform(-0.3, 0.6), rnd.uniform(-0.3, 0.6)
    step, scale = n, 1.0
    while step > 1:
        half = step // 2
        for i in range(half, n, step):
            hs[i] = (hs[i - half] + hs[i + half]) / 2.0 + rnd.uniform(-scale, scale)
        step, scale = half, scale * rough
    lo, hi = min(hs), max(hs)
    pts = []
    for x in range(0, width + 1, 4):
        f = x / float(width) * n
        i = min(n - 1, int(f))
        v = hs[i] + (hs[i + 1] - hs[i]) * (f - i)
        pts.append((x, base - amp * (v - lo) / (hi - lo + 1e-9)))
    return pts


def keep_on(img, pts, x_lo, x_hi, col, light, scale=1.0):
    w, h = img.size
    d = ImageDraw.Draw(img)
    kx, ky = min(((x, y) for x, y in pts if w * x_lo < x < w * x_hi), key=lambda p: p[1])
    kx, kb = int(kx), int(ky) + int(14 * scale)
    c = col + (255,)
    S = lambda v: int(v * scale)
    d.rectangle([kx - S(26), kb - S(56), kx + S(26), kb], fill=c)
    d.rectangle([kx - S(10), kb - S(100), kx + S(12), kb - S(50)], fill=c)
    d.rectangle([kx + S(26), kb - S(40), kx + S(48), kb], fill=c)
    for bx in range(-26, 27, 10):
        d.rectangle([kx + S(bx), kb - S(64), kx + S(bx + 5), kb - S(56)], fill=c)
    for bx in range(-10, 13, 7):
        d.rectangle([kx + S(bx), kb - S(108), kx + S(bx + 4), kb - S(100)], fill=c)
    d.polygon([(kx - S(12), kb - S(108)), (kx + 1, kb - S(140)), (kx + S(14), kb - S(108))], fill=c)
    glow = Image.new("RGBA", img.size, (0, 0, 0, 0))
    gd = ImageDraw.Draw(glow)
    for (wx, wy) in ((kx - S(2), kb - S(84)), (kx - S(14), kb - S(36)), (kx + S(8), kb - S(36)), (kx + S(34), kb - S(26))):
        gd.ellipse([wx - S(14), wy - S(14), wx + S(18), wy + S(20)], fill=light + (60,))
    img.alpha_composite(glow.filter(ImageFilter.GaussianBlur(S(10))))
    d = ImageDraw.Draw(img)
    for (wx, wy) in ((kx - S(2), kb - S(84)), (kx - S(14), kb - S(36)), (kx + S(8), kb - S(36)), (kx + S(34), kb - S(26))):
        d.rectangle([wx, wy, wx + S(4), wy + S(7)], fill=light + (240,))


SCENES = {
    "night": dict(sky=((6, 9, 16), (15, 22, 36), (30, 38, 56)), glow=(90, 140, 230), moon=True, seed=1048,
                  ridges=((0.60, 300, 7, (28, 38, 56)), (0.74, 230, 11, (19, 26, 39)), (0.90, 150, 23, (10, 13, 20))),
                  rim=(110, 150, 220), light=(250, 190, 110), fog=(120, 140, 175)),
    "dusk": dict(sky=((10, 10, 22), (52, 34, 52), (150, 84, 58)), glow=(255, 150, 80), moon=False, seed=77,
                 ridges=((0.62, 260, 31, (46, 32, 46)), (0.76, 210, 5, (28, 20, 30)), (0.91, 140, 19, (12, 10, 15))),
                 rim=(255, 160, 100), light=(255, 196, 120), fog=(190, 120, 110)),
    "frost": dict(sky=((8, 14, 22), (26, 44, 60), (70, 96, 114)), glow=(150, 210, 240), moon=True, seed=4242,
                  ridges=((0.58, 330, 3, (52, 68, 84)), (0.73, 250, 13, (30, 42, 54)), (0.90, 160, 29, (12, 17, 23))),
                  rim=(200, 230, 255), light=(255, 210, 150), fog=(170, 196, 214)),
}


def paint_scene(name, w=ART_W, h=ART_H):
    P = SCENES[name]
    rnd = random.Random(P["seed"])
    top, mid, bot = P["sky"]
    t = np.linspace(0, 1, h)[:, None]
    sky = np.zeros((h, w, 3), np.float32)
    for k in range(3):
        lo = top[k] + (mid[k] - top[k]) * np.clip(t / 0.5, 0, 1)
        hi = mid[k] + (bot[k] - mid[k]) * np.clip((t - 0.5) / 0.3, 0, 1)
        sky[:, :, k] = np.where(t < 0.5, lo, hi)
    img = Image.fromarray(np.clip(sky, 0, 255).astype(np.uint8)).convert("RGBA")
    st = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    sd = ImageDraw.Draw(st)
    for _ in range(520 if name != "dusk" else 200):
        x, y = rnd.randrange(w), int(rnd.random() ** 1.7 * h * 0.55)
        s = 1 if rnd.random() < 0.88 else 2
        sd.ellipse([x, y, x + s, y + s], fill=(205, 218, 255, rnd.randint(40, 200)))
    img.alpha_composite(st)
    mx, my = int(w * 0.72), int(h * 0.20)       # light source upper right: the upper left stays calm for the logo
    glow = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    gd = ImageDraw.Draw(glow)
    for r, a in ((420, 22), (280, 32), (170, 46), (100, 60)):
        gd.ellipse([mx - r, my - r, mx + r, my + r], fill=P["glow"] + (a,))
    img.alpha_composite(glow.filter(ImageFilter.GaussianBlur(70)))
    if P["moon"]:
        moon = Image.new("RGBA", (w, h), (0, 0, 0, 0))
        md = ImageDraw.Draw(moon)
        md.ellipse([mx - 54, my - 54, mx + 54, my + 54], fill=(218, 228, 242, 240))
        md.ellipse([mx - 34, my - 62, mx + 74, my + 46], fill=(0, 0, 0, 0))
        img.alpha_composite(moon.filter(ImageFilter.GaussianBlur(1.3)))
    else:   # low sun behind the far ridge
        sun = Image.new("RGBA", (w, h), (0, 0, 0, 0))
        ImageDraw.Draw(sun).ellipse([mx - 60, int(h * 0.50) - 60, mx + 60, int(h * 0.50) + 60], fill=(255, 210, 150, 230))
        img.alpha_composite(sun.filter(ImageFilter.GaussianBlur(6)))
    for i, (base, amp, seed, col) in enumerate(P["ridges"]):
        lay = Image.new("RGBA", (w, h), (0, 0, 0, 0))
        pts = ridge(w, h * base, amp, seed)
        ImageDraw.Draw(lay).polygon(pts + [(w, h), (0, h)], fill=col + (255,))
        rim = Image.new("RGBA", (w, h), (0, 0, 0, 0))
        ImageDraw.Draw(rim).line(pts, fill=P["rim"] + (80 - i * 22,), width=2)
        lay.alpha_composite(rim.filter(ImageFilter.GaussianBlur(1)))
        img.alpha_composite(lay)
        if i == 1:
            keep_on(img, pts, 0.52, 0.78, col, P["light"], 1.2)
        fog = Image.new("RGBA", (w, h), (0, 0, 0, 0))
        fd = ImageDraw.Draw(fog)
        fy = int(h * base + 12)
        for k in range(16):
            x0 = rnd.randrange(-240, w)
            fd.ellipse([x0, fy - 30 + rnd.randrange(-20, 20), x0 + rnd.randrange(300, 700), fy + 36 + rnd.randrange(-10, 24)],
                       fill=P["fog"] + (24 - i * 5,))
        img.alpha_composite(fog.filter(ImageFilter.GaussianBlur(32)))
    noise = Image.effect_noise((w, h), 12).convert("L")
    img = Image.blend(img, Image.merge("RGBA", (noise, noise, noise, Image.new("L", (w, h), 255))), 0.022)
    return img.convert("RGB")


def paint_placeholders():
    os.makedirs(PLACEHOLDER_DIR, exist_ok=True)
    for i, name in enumerate(SCENES):
        p = os.path.join(PLACEHOLDER_DIR, "_placeholder_%02d_%s.png" % (i + 1, name))
        paint_scene(name).save(p)
        print("placeholder", p)


# ---- tips --------------------------------------------------------------------------------------------------------------
def read_anchors():
    out = {}
    if os.path.isfile(ANCHORS):
        with open(ANCHORS, encoding="utf-8") as f:
            for ln in f:
                ln = ln.split("#", 1)[0].strip()
                if ln:
                    name, ax, ay = ln.split()[:3]
                    out[name.lower()] = (min(1.0, max(0.0, float(ax))), min(1.0, max(0.0, float(ay))))
    return out


def copy_music():
    """loading_music/*.ogg -> audio/dfui/loading/music_NN.ogg (sorted by name), stale ones removed"""
    import shutil
    src = sorted(f for f in os.listdir(MUSIC_SRC) if f.lower().endswith(".ogg") and not f.startswith("_")
                 and os.path.isfile(os.path.join(MUSIC_SRC, f))) if os.path.isdir(MUSIC_SRC) else []
    if len(src) > MAX_FILES:
        raise SystemExit("at most %d music tracks" % MAX_FILES)
    os.makedirs(MUSIC_OUT, exist_ok=True)
    rows = []
    for i, f in enumerate(src):
        a = os.path.join(MUSIC_SRC, f)
        with open(a, "rb") as fh:
            head = fh.read(64)
        if head[:4] != b"OggS" or b"vorbis" not in head:
            raise SystemExit("not an OGG Vorbis file: " + a)
        b = os.path.join(MUSIC_OUT, "music_%02d.ogg" % i)
        if not (os.path.isfile(b) and os.path.getsize(b) == os.path.getsize(a) and open(b, "rb").read() == open(a, "rb").read()):
            shutil.copyfile(a, b)
        rows.append(("music_%02d.ogg" % i, os.path.getsize(a), f))
    gone = 0
    for f in os.listdir(MUSIC_OUT):
        m = re.match(r"music_(\d\d)\.ogg$", f)
        if m and int(m.group(1)) >= len(src):
            os.remove(os.path.join(MUSIC_OUT, f))
            gone += 1
    with open(os.path.join(MUSIC_OUT, "music.txt"), "w", encoding="utf-8", newline="\n") as fh:
        fh.write("# loading music, copied by Source/tools/make_loading_art.py from Source/override_ui/loading_music/\n")
        for r in rows:
            fh.write("%s\t%d\t%s\n" % r)
    print("%d music tracks -> %s (%d stale removed)" % (len(src), MUSIC_OUT, gone))
    return len(src)


def read_tips():
    out = []
    with open(TIPS, encoding="utf-8") as f:
        for ln in f:
            ln = ln.strip()
            if ln and not ln.startswith("#"):
                out.append(ln)
    if len(out) > MAX_FILES:
        raise SystemExit("at most %d tips (the game counts tip_00..tip_%02d)" % (MAX_FILES, MAX_FILES - 1))
    return out


def prune(prefix, count):
    n = 0
    for f in os.listdir(OUT):
        m = re.match(re.escape(prefix) + r"(\d\d)\.dds$", f)
        if m and int(m.group(1)) >= count:
            os.remove(os.path.join(OUT, f))
            n += 1
    return n


# ---- mock-ups ----------------------------------------------------------------------------------------------------------
def layout(W, H, t, stage, anchor=(0.5, 0.5)):
    cls = os.path.join(OVERRIDE_UI, "DfUiLoadingLayout.class")
    if not os.path.isfile(cls):
        raise SystemExit("DfUiLoadingLayout.class is not installed: run bash Source/tools/build_ui.sh first")
    r = subprocess.run([JAVA, "-cp", OVERRIDE_UI, "DfUiLoadingLayout", str(W), str(H), str(t), str(stage), str(anchor[0]), str(anchor[1])],
                       stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True)
    if r.returncode != 0:
        raise SystemExit("layout dump failed: " + r.stdout)
    L = {}
    for ln in r.stdout.splitlines():
        p = ln.split()
        if p[0] == "scale":
            L["scale"] = float(p[1])
        else:
            L[p[0]] = (p[1], float(p[2]), float(p[3]), float(p[4]), float(p[5]), float(p[6]))
    return L


_cache = {}


def tex(path):
    if path not in _cache:
        _cache[path] = Image.open(TEX_ROOT + path).convert("RGBA")
    return _cache[path]


def put(canvas, im, x, y, sx, sy, tint=(1, 1, 1), alpha=1.0):
    w, h = max(1, int(round(im.width * sx))), max(1, int(round(im.height * sy)))
    # crop to what is on screen first (big art), then resample like the GPU (mipmapped: area filter when shrinking)
    im = im.resize((w, h), Image.LANCZOS if (sx < 1 or sy < 1) else Image.BILINEAR)
    a = np.asarray(im).astype(np.float32)
    a[:, :, 0] *= tint[0]
    a[:, :, 1] *= tint[1]
    a[:, :, 2] *= tint[2]
    a[:, :, 3] *= alpha
    lay = Image.new("RGBA", canvas.size, (0, 0, 0, 0))
    lay.paste(Image.fromarray(np.clip(a, 0, 255).astype(np.uint8)), (int(math.floor(x + 0.5)), int(math.floor(y + 0.5))))
    canvas.alpha_composite(lay)


ART_ANCHORS = {}


def mockup(W, H, t, stage, art_i, tip_i, out):
    L = layout(W, H, t, stage, ART_ANCHORS.get(art_i, (0.5, 0.5)))
    c = Image.new("RGBA", (W, H), (0, 0, 0, 255))
    _, x, y, sx, sy, _ = L["base"]
    put(c, tex("gui/dfui/loading/white.dds"), x, y, sx, sy, BASE_RGB)
    _, x, y, sx, sy, _ = L["art"]
    put(c, tex("gui/dfui/loading/art_%02d.dds" % art_i), x, y, sx, sy)
    for n in ("shade", "brand"):
        p, x, y, sx, sy, _ = L[n]
        put(c, tex(p), x, y, sx, sy)
    p, x, y, sx, sy, _ = L["tip"]
    put(c, tex("gui/dfui/loading/tip_%02d.dds" % tip_i), x, y, sx, sy)
    done = 0 if stage <= 0 else stage - 1
    for i in range(3):
        p, x, y, sx, sy, _ = L["seg%d" % i]
        if i < done:
            put(c, tex(p), x, y, sx, sy, ACCENT_RGB, 0.95)
        else:
            put(c, tex(p), x, y, sx, sy, (1, 1, 1), 0.16)
    p, x, y, sx, sy, al = L["glow"]
    put(c, tex(p), x, y, sx, sy, GLOW_RGB, al)
    p, x, y, sx, sy, _ = L["stage"]
    put(c, tex("gui/dfui/loading/stage_%d.dds" % max(0, min(3, stage))), x, y, sx, sy)
    os.makedirs(MOCK, exist_ok=True)
    c.convert("RGB").save(out)
    print("mock-up %dx%d t=%.2f stage %d art %d tip %d -> %s (ui scale %.3f)" % (W, H, t, stage, art_i, tip_i, out, L["scale"]))


def main():
    if "--placeholders" in sys.argv:
        paint_placeholders()
    os.makedirs(OUT, exist_ok=True)
    arts, placeholder = find_art()
    if not arts:
        raise SystemExit("no art found in " + ART_SRC)
    if len(arts) > MAX_FILES:
        raise SystemExit("at most %d pictures" % MAX_FILES)
    manifest = []
    anchors = read_anchors()
    used = set()
    for i, p in enumerate(arts):
        a = anchors.get(os.path.basename(p).lower())
        if a:
            ART_ANCHORS[i] = a
            used.add(os.path.basename(p).lower())
        pic, texim = art_texture(p)
        name = "art_%02d.dds" % i
        write_dds(os.path.join(OUT, name), texim)
        manifest.append((name, ART_TW, ART_TH, os.path.relpath(p, ROOT).replace("\\", "/")))
        print("%s <- %s%s" % (name, p, " (placeholder)" if placeholder else ""))
    copy_music()
    tips = read_tips()
    two = 0
    for i, t in enumerate(tips):
        im, nl = make_tip(t)
        two += nl == 2
        name = "tip_%02d.dds" % i
        write_dds(os.path.join(OUT, name), im)
        manifest.append((name, TIP_TW, TIP_TH, t))
    print("%d tips (%d on two lines)" % (len(tips), two))
    for i, lab in enumerate(STAGES):
        write_dds(os.path.join(OUT, "stage_%d.dds" % i), make_stage(lab))
        manifest.append(("stage_%d.dds" % i, STAGE_TW, STAGE_TH, lab))
    fixed = {"brand.dds": make_brand(), "shade.dds": make_shade(), "glow.dds": make_glow(),
             "white.dds": Image.new("RGBA", (8, 8), (255, 255, 255, 255))}
    for name, im in fixed.items():
        write_dds(os.path.join(OUT, name), im)
        manifest.append((name, im.width, im.height, ""))
    for name in sorted(set(anchors) - used):
        print("warning: anchor for a picture that is not used: " + name)
    with open(os.path.join(OUT, "anchors.txt"), "w", encoding="ascii", newline="\n") as f:
        f.write("# art_NN crop anchor ax ay (0..1), generated by make_loading_art.py from Source/override_ui/loading_anchors.txt\n")
        for i in sorted(ART_ANCHORS):
            f.write("%02d %.3f %.3f\n" % (i, ART_ANCHORS[i][0], ART_ANCHORS[i][1]))
    manifest.append(("anchors.txt", 0, 0, "%d anchored" % len(ART_ANCHORS)))
    gone = prune("art_", len(arts)) + prune("tip_", len(tips))
    with open(os.path.join(OUT, "manifest.txt"), "w", encoding="utf-8") as f:
        f.write("# Darkfall Infinite loading screen, generated by Source/tools/make_loading_art.py (DXT5 + mipmaps).\n")
        f.write("# file<TAB>w<TAB>h<TAB>source / text\n")
        for row in manifest:
            f.write("%s\t%d\t%d\t%s\n" % row)
    print("wrote %d files into %s (%d stale removed)%s" % (len(manifest), OUT, gone,
          "  -- PLACEHOLDER art: drop the real PNGs into " + ART_SRC if placeholder else ""))
    if "--mockups" in sys.argv:
        n_art = len(arts)
        long_tip = max(range(len(tips)), key=lambda i: len(tips[i]))
        mockup(1920, 1080, 1.10, 2, 0 % n_art, long_tip, os.path.join(MOCK, "loading_1920x1080.png"))
        mockup(1680, 1050, 1.70, 0, 1 % n_art, 0, os.path.join(MOCK, "loading_1680x1050.png"))
        mockup(1280, 1024, 0.80, 3, 2 % n_art, 3, os.path.join(MOCK, "loading_1280x1024.png"))
        mockup(2560, 1080, 1.30, 1, 0 % n_art, 5, os.path.join(MOCK, "check_2560x1080_ultrawide.png"))
        mockup(1024, 768, 1.30, 1, 1 % n_art, long_tip, os.path.join(MOCK, "check_1024x768.png"))
        # every picture at the three main sizes: one sheet per size (half size, 4 per row), for checking the crops
        import tempfile
        tmp = tempfile.mkdtemp(prefix="loading_sheet_")
        for (W, H) in ((1920, 1080), (1680, 1050), (1280, 1024)):
            tiles = []
            for i in range(n_art):
                f = os.path.join(tmp, "a%02d_%dx%d.png" % (i, W, H))
                mockup(W, H, 0.0, 2, i, (i * 3) % len(tips), f)
                tiles.append(Image.open(f).resize((W // 2, H // 2), Image.LANCZOS))
            cols = min(4, n_art)
            rows = (n_art + cols - 1) // cols
            sheet = Image.new("RGB", (cols * (W // 2 + 8) - 8, rows * (H // 2 + 8) - 8), (60, 64, 72))
            for i, im in enumerate(tiles):
                sheet.paste(im, ((i % cols) * (W // 2 + 8), (i // cols) * (H // 2 + 8)))
            out = os.path.join(MOCK, "all_pictures_%dx%d.jpg" % (W, H))
            sheet.save(out, quality=90)
            print("sheet", out)
        import shutil
        shutil.rmtree(tmp, ignore_errors=True)
    return 0


if __name__ == "__main__":
    sys.exit(main())
