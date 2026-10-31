r"""Renders of the New UI crosshair (2026-10-23, Source/notes/crosshair.md) from what the Java computes.

  bash  32bit/Server/tools/crosshair_sim.sh          (checks + Source/tools/crosshair_sim/crosshair_sim.json)
  python -I 32bit/Server/tools/crosshair_render.py

Every crosshair piece (rectangles, the atlas rings / discs decoded from the real DDS pages) and every control of the
settings window comes from the JSON the Java classes produced (DfCrosshairGeom / DfCrosshairLayout), so the pictures
show the Java's own numbers. Text is measured with Source/tools/newui_metrics.py (the game's real text metrics) against
the box the Java gives it; a text that does not fit is outlined red, listed, and the script exits 1.
Not the game's renderer: control skins are drawn flat in the theme's colours; the GUI's own filtering is not modelled.

Writes Source/override_ui/crosshair_mockups/:
  styles.png        every style, 1:1 on the dark and bright scene, moving (spread) and 4x zoom
  window_*.png      the Crosshair window: Shape / Colour / Outline tabs, Each weapon (bow; melee = None), Classic, Dot, Triad
  resolutions.png   the crosshair at the screen centre for 1366x768, 1920x1080, 2560x1440, 3440x1440 (21:9), 1000x1000,
                    with "Grow with screen resolution" off / on
"""
import json
import os
import struct
import sys

import numpy as np
from PIL import Image, ImageDraw

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import newui_metrics as NM  # noqa: E402

import sys, pathlib  # noqa: E401
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi  # noqa: E402
ROOT = dfi.GAME32.as_posix()   # game install root (data, jre, Build)
CLIENT_SRC = dfi.CLIENT32_SRC.as_posix()   # override_ui, override (old Source\override*)
TOOLS = dfi.SERVER_TOOLS32.as_posix()      # this folder (old Source\tools)
JSON = TOOLS + "/crosshair_sim/crosshair_sim.json"
TEX = ROOT + "/data/dev/dfdata/texture/dds/"
OUT = CLIENT_SRC + "/override_ui/crosshair_mockups"
PAGES = ["gui/dfcrosshair/atlas_0.dds", "gui/dfcrosshair/atlas_1.dds"]


def c255(f):
    return tuple(int(round(v * 255)) for v in f)


WINDOW_BG = c255((0.1176, 0.1294, 0.1490))
BAR_BG = c255((0.1529, 0.1686, 0.1961))
CARD_BG = c255((0.1647, 0.1843, 0.2157))
CARD_BORDER = c255((0.2275, 0.2549, 0.2941))
INPUT_BG = c255((0.0824, 0.0941, 0.1098))
INPUT_BORDER = c255((0.2627, 0.2941, 0.3412))
ACCENT = c255((0.2314, 0.5098, 0.9647))
TEXT = c255((0.9098, 0.9255, 0.9451))
TEXT_DIM = c255((0.6039, 0.6431, 0.6941))
TEXT_MUTED = c255((0.4196, 0.4549, 0.5137))
DANGER = c255((0.9373, 0.2667, 0.2667))
WARN = c255((0.9608, 0.6196, 0.0431))
OK = c255((0.1333, 0.7725, 0.3686))
SECONDARY = c255((0.2275, 0.2549, 0.2941))
SECONDARY_BORDER = c255((0.2941, 0.3333, 0.3882))
WINDOW_BORDER = c255((0.2902, 0.3216, 0.3765))

# text styles of DfCrosshairLayout: (designed px, weight, colour, centred, wrap)
STYLES = {
    0: (18, 700, TEXT, False, False), 1: (16, 700, TEXT, False, False), 2: (14, 400, TEXT, False, False),
    3: (14, 700, TEXT, False, False), 4: (12, 400, TEXT_DIM, False, False), 5: (13, 600, TEXT_DIM, False, False),
    6: (13, 600, ACCENT, False, False), 7: (13, 600, OK, False, False), 8: (13, 600, WARN, False, False),
    9: (13, 400, TEXT_MUTED, False, False), 10: (12, 400, TEXT_DIM, True, False), 11: (12, 400, TEXT_DIM, False, True),
    12: (14, 700, TEXT, False, False), 13: (13, 600, TEXT_MUTED, False, False), 14: (12, 700, ACCENT, True, False), 15: (13, 600, OK, False, True), 16: (13, 600, WARN, False, True),
}
problems = []


# ---- DDS ----------------------------------------------------------------------------------------------------------------
def dxt5_alpha(path):
    b = open(path, "rb").read()
    h, w = struct.unpack_from("<II", b, 12)
    data = np.frombuffer(b, np.uint8, offset=128).reshape(h // 4, w // 4, 16)
    a0 = data[:, :, 0].astype(np.int32)
    a1 = data[:, :, 1].astype(np.int32)
    bits = np.zeros(a0.shape, np.uint64)
    for i in range(6):
        bits |= data[:, :, 2 + i].astype(np.uint64) << np.uint64(8 * i)
    lv8 = np.stack([a0, a1] + [((7 - i) * a0 + i * a1) // 7 for i in range(1, 7)], axis=2)
    lv6 = np.stack([a0, a1] + [((5 - i) * a0 + i * a1) // 5 for i in range(1, 5)] + [np.zeros_like(a0), np.full_like(a0, 255)], axis=2)
    lv = np.where((a0 > a1)[..., None], lv8, lv6)
    out = np.zeros((h // 4, w // 4, 16), np.float32)
    for i in range(16):
        idx = ((bits >> np.uint64(3 * i)) & np.uint64(7)).astype(np.int64)
        out[:, :, i] = np.take_along_axis(lv, idx[..., None], axis=2)[..., 0] / 255.0
    return out.reshape(h // 4, w // 4, 4, 4).transpose(0, 2, 1, 3).reshape(h, w)


def dds_rgb(path):
    sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
    import dds_preview as DP
    w, h, px = DP.decode_dds(path)
    a = np.array(px, np.float32).reshape(h, w, 4)
    return (a[:, :, :3] * 255).astype(np.uint8)


ATLAS = [dxt5_alpha(TEX + p) for p in PAGES]
SCENES = {"dark": dds_rgb(TEX + "gui/dfcrosshair/scene_dark.dds"), "light": dds_rgb(TEX + "gui/dfcrosshair/scene_light.dds")}
CLASSIC = None


def classic_rgba():
    global CLASSIC
    if CLASSIC is None:
        import dds_preview as DP
        w, h, px = DP.decode_dds(TEX + "gui/crosshair/02.dds")
        CLASSIC = np.array(px, np.float32).reshape(h, w, 4)
    return CLASSIC


def scene_img(kind, w, h):
    return np.array(Image.fromarray(SCENES[kind]).resize((w, h), Image.BILINEAR)).astype(np.float32)


# ---- crosshair compositing ------------------------------------------------------------------------------------------------
def blend(img, x0, y0, alpha, rgb, a):
    """img float HxWx3; alpha HxW coverage at (x0, y0); rgb 0..255 tuple; a opacity 0..1"""
    h, w = alpha.shape
    H, W = img.shape[:2]
    xa, ya, xb, yb = max(0, x0), max(0, y0), min(W, x0 + w), min(H, y0 + h)
    if xa >= xb or ya >= yb:
        return
    al = alpha[ya - y0:yb - y0, xa - x0:xb - x0][..., None] * a
    img[ya:yb, xa:xb] = img[ya:yb, xa:xb] * (1 - al) + np.array(rgb, np.float32) * al


def draw_prims(img, cx, cy, prims, col):
    """col: (rgb, opacity, outlineRgb, outlineOpacity); prims as dumped: [type, layer, x, y, w, h, d, t, (page, ax, ay)]"""
    rgb = ((col[0] >> 16) & 255, (col[0] >> 8) & 255, col[0] & 255)
    org = ((col[2] >> 16) & 255, (col[2] >> 8) & 255, col[2] & 255)
    for q in prims:
        t, layer, x, y, w, h = q[:6]
        c, a = (rgb, col[1] / 100.0) if layer == 0 else (org, col[3] / 100.0)
        if t == 0:
            blend(img, cx + x, cy + y, np.ones((h, w), np.float32), c, a)
        elif t in (1, 2):
            page, ax, ay = q[8], q[9], q[10]
            blend(img, cx + x, cy + y, ATLAS[page][ay:ay + h, ax:ax + w], c, a)
        elif t == 3:
            src = classic_rgba()
            im = Image.fromarray((src * 255).astype(np.uint8), "RGBA").resize((w, h), Image.BILINEAR)
            s = np.array(im).astype(np.float32) / 255.0
            tint = np.array(rgb, np.float32) / 255.0
            H, W = img.shape[:2]
            for yy in range(h):
                for xx in range(w):
                    X, Y = cx + x + xx, cy + y + yy
                    if 0 <= X < W and 0 <= Y < H:
                        al = s[yy, xx, 3] * a
                        img[Y, X] = img[Y, X] * (1 - al) + s[yy, xx, :3] * tint * 255 * al


def colours(d):
    return (d["rgb"], d["opacity"], d["outlineRgb"], d["outlineOpacity"])


# ---- text -----------------------------------------------------------------------------------------------------------------
def text(draw, x, y, w, h, s, px, weight, colour, centred=False, wrap=False, what=""):
    f = NM.font(px, weight)
    if wrap:
        words, lines, cur = s.split(" "), [], ""
        for wd in words:
            t = (cur + " " + wd).strip()
            if f.getlength(t) <= w or not cur:
                cur = t
            else:
                lines.append(cur)
                cur = wd
        if cur:
            lines.append(cur)
        lh = NM.line_h(px)
        for i, ln in enumerate(lines):
            draw.text((x, y + i * lh), ln, font=f, fill=colour)
        if len(lines) * lh > h + 2:
            problems.append("%s: wrapped text needs %d lines (%d px) in %d px: %r" % (what, len(lines), len(lines) * lh, h, s[:60]))
            draw.rectangle((x, y, x + w, y + h), outline=(255, 0, 0))
        return
    tw = f.getlength(s)
    asc, desc = f.getmetrics()
    ty = y + (h - (asc + desc)) // 2
    tx = x + (w - tw) / 2 if centred else x
    draw.text((tx, ty), s, font=f, fill=colour)
    if tw > w + 0.5:
        problems.append("%s: %r needs %.0f px in %d" % (what, s, tw, w))
        draw.rectangle((x, y, x + w, y + h), outline=(255, 0, 0))


def rrect(draw, box, r, fill, outline=None):
    draw.rounded_rectangle(box, r, fill=fill, outline=outline)


# ---- window ---------------------------------------------------------------------------------------------------------------
def window(d):
    e, bar = 12, 48
    cw, ch = d["cw"], d["ch"]
    W, H = cw + 2 * e, ch + bar + e
    im = Image.new("RGB", (W, H), WINDOW_BG)
    dr = ImageDraw.Draw(im)
    dr.rectangle((0, 0, W - 1, bar - 1), fill=BAR_BG)
    dr.rectangle((0, 0, W - 1, H - 1), outline=WINDOW_BORDER)
    text(dr, e + 8, 0, 200, bar, "Crosshair", 18, 700, TEXT, what="title")
    text(dr, e + 120, 0, 300, bar, "changes apply at once and are saved", 12, 400, TEXT_DIM, what="title note")
    bx = W - e - 8 - 24 - 10 - 160
    rrect(dr, (bx, (bar - 30) // 2, bx + 160, (bar - 30) // 2 + 30), 5, SECONDARY, SECONDARY_BORDER)
    text(dr, bx, (bar - 30) // 2, 160, 30, "Reset to default", 14, 700, TEXT, centred=True, what="reset")
    if NM.font(14, 700).getlength("Reset to default") > 160 - 2 * NM.BUTTON_SAFE_PAD:
        problems.append("reset button text")
    xx = W - e - 8 - 24
    dr.line((xx + 6, bar // 2 - 6, xx + 18, bar // 2 + 6), fill=TEXT_DIM, width=2)
    dr.line((xx + 6, bar // 2 + 6, xx + 18, bar // 2 - 6), fill=TEXT_DIM, width=2)
    ox, oy = e, bar
    img = None
    pending = []          # crosshair views drawn after the panels / images below them
    for op in d["ops"]:
        k = op["op"]
        x, y, w, h = op["x"] + ox, op["y"] + oy, op["w"], op["h"]
        if k == "panel":
            if op["style"] == 1:
                rrect(dr, (x, y, x + w - 1, y + h - 1), 6, None, ACCENT)
                rrect(dr, (x + 1, y + 1, x + w - 2, y + h - 2), 5, None, ACCENT)
            else:
                rrect(dr, (x, y, x + w - 1, y + h - 1), 6, INPUT_BG if op["style"] == 2 else CARD_BG, CARD_BORDER)
        elif k == "image":
            sc = scene_img("dark" if "dark" in op["tex"] else "light", w, h).astype(np.uint8)
            im.paste(Image.fromarray(sc), (x, y))
        elif k == "text":
            px, wt, col, cen, wrap = STYLES[op["style"]]
            text(dr, x, y, w, h, op["s"], px, wt, col, cen, wrap, what="text")
        elif k == "button":
            fill, border = (ACCENT, ACCENT) if op["style"] == 0 else (DANGER, DANGER) if op["style"] == 2 else (SECONDARY, SECONDARY_BORDER)
            rrect(dr, (x, y, x + w - 1, y + h - 1), 5, fill, border)
            if op["s"]:
                text(dr, x + NM.BUTTON_SAFE_PAD, y, w - 2 * NM.BUTTON_SAFE_PAD, h, op["s"], 14, 700, TEXT, True, what="button")
        elif k == "toggle":
            on = op["on"]
            rrect(dr, (x, y + 4, x + 40, y + 24), 10, ACCENT if on else SECONDARY, None)
            kx = x + 22 if on else x + 2
            dr.ellipse((kx, y + 6, kx + 16, y + 22), fill=TEXT)
            tw = NM.font(14, 400).getlength(op["s"])
            text(dr, x + 48, y, int(tw) + 8, 28, op["s"], 14, 400, TEXT, what="toggle")
        elif k == "slider":
            t = (op["value"] - op["min"]) / max(1, op["max"] - op["min"])
            cy = y + h // 2
            rrect(dr, (x, cy - 3, x + w, cy + 3), 3, INPUT_BG, INPUT_BORDER)
            rrect(dr, (x, cy - 3, x + int(w * t), cy + 3), 3, ACCENT, None)
            hx = x + int((w - 12) * t)
            rrect(dr, (hx, y, hx + 12, y + h), 3, TEXT, None)
        elif k == "swatch":
            rgb = ((op["rgb"] >> 16) & 255, (op["rgb"] >> 8) & 255, op["rgb"] & 255)
            if op["sel"]:
                rrect(dr, (x - 3, y - 3, x + w + 2, y + h + 2), 6, None, ACCENT)
            rrect(dr, (x, y, x + w - 1, y + h - 1), 5, SECONDARY, SECONDARY_BORDER)
            dr.rectangle((x + 4, y + 4, x + w - 5, y + h - 5), fill=rgb)
        elif k == "edit":
            rrect(dr, (x, y, x + w - 1, y + h - 1), 5, INPUT_BG, INPUT_BORDER)
            text(dr, x + 8, y, w - 16, h, op["s"], 14, 400, TEXT, what="edit")
        elif k == "crosshair":
            pending.append(op)
    arr = np.array(im).astype(np.float32)
    for op in pending:
        x, y, w, h = op["x"] + ox, op["y"] + oy, op["w"], op["h"]
        prims = d["preview"] if op["id"] < 10 else d["tiles"][str(op["id"])]
        draw_prims(arr, x + w // 2, y + h // 2, prims, colours(d))
    return Image.fromarray(np.clip(arr, 0, 255).astype(np.uint8))


# ---- sheets ---------------------------------------------------------------------------------------------------------------
def styles_sheet(styles):
    cell, zoom = 96, 4
    zc = 40
    lab = 22
    cols = [("dark, still", "dark", "still"), ("bright, still", "light", "still"), ("dark, moving", "dark", "moving"),
            ("4x zoom", "dark", "still")]
    W = 150 + 3 * (cell + 10) + zc * zoom + 10
    H = 30 + len(styles) * (max(cell, zc * zoom) + 10)
    im = Image.new("RGB", (W, H), WINDOW_BG)
    dr = ImageDraw.Draw(im)
    for i, (t, _, _) in enumerate(cols):
        text(dr, 150 + i * (cell + 10), 4, cell + 60, lab, t, 12, 600, TEXT_DIM, what="sheet")
    arr = np.array(im).astype(np.float32)
    rows = []
    for r, s in enumerate(styles):
        y = 30 + r * (zc * zoom + 10)
        rows.append((y, s))
        for c in range(3):
            kind, which = cols[c][1], cols[c][2]
            x = 150 + c * (cell + 10)
            arr[y:y + cell, x:x + cell] = scene_img(kind, cell, cell)
            draw_prims(arr, x + cell // 2, y + cell // 2, s[which], colours(s))
        # zoom: a zc x zc crop, nearest
        crop = scene_img("dark", cell, cell)
        draw_prims(crop, cell // 2, cell // 2, s["still"], colours(s))
        cc = crop[cell // 2 - zc // 2:cell // 2 + zc // 2, cell // 2 - zc // 2:cell // 2 + zc // 2]
        z = np.kron(cc, np.ones((zoom, zoom, 1), np.float32))
        x = 150 + 3 * (cell + 10)
        arr[y:y + zc * zoom, x:x + zc * zoom] = z
    im = Image.fromarray(np.clip(arr, 0, 255).astype(np.uint8))
    dr = ImageDraw.Draw(im)
    for y, s in rows:
        text(dr, 10, y + 4, 136, 22, s["name"], 14, 700, TEXT, what="sheet")
        text(dr, 10, y + 28, 136, 18, "%d pieces" % len(s["still"]), 12, 400, TEXT_DIM, what="sheet")
        x = 150 + 3 * (cell + 10)
        # centre marker on the zoom: the screen centre lies between the middle pixels (zoom grid line)
        dr.line((x + zc * zoom // 2, y + zc * zoom + 2, x + zc * zoom // 2, y + zc * zoom + 7), fill=WARN)
    return im


def resolutions(d):
    """crop around the screen centre for several screens; the screen centre (W/2, H/2) is marked by the yellow ticks"""
    sizes = [(1366, 768), (1920, 1080), (2560, 1440), (3440, 1440), (1000, 1000)]
    s = [x for x in d["styles"] if x["name"] == "Gap cross"][0]
    crop, top = 120, 34
    im = Image.new("RGB", (30 + len(sizes) * (crop + 24), 2 * (crop + top + 22) + 10), WINDOW_BG)
    arr = np.array(im).astype(np.float32)
    marks = []
    for row, scaled in enumerate((False, True)):
        for i, (W, H) in enumerate(sizes):
            sc = 1.0 if not scaled else min(3.0, max(1.0, H / 1080.0))
            prims = s["still"] if sc == 1.0 else s["x2"] if sc >= 2.0 else s["x133"]
            x0, y0 = 30 + i * (crop + 24), top + row * (crop + top + 22)
            # the HUD puts the crosshair's pixel (0, 0) on screen pixel (W // 2, H // 2); the crop's centre pixel is it
            arr[y0:y0 + crop, x0:x0 + crop] = scene_img("light", crop, crop)
            draw_prims(arr, x0 + crop // 2, y0 + crop // 2, prims, colours(s))
            marks.append((x0, y0, W, H, row, sc))
    im = Image.fromarray(np.clip(arr, 0, 255).astype(np.uint8))
    dr = ImageDraw.Draw(im)
    text(dr, 30, 6, 700, 22, "Grow with screen resolution OFF: exact pixels on every screen", 13, 600, TEXT, what="res")
    text(dr, 30, crop + top + 22 + 6, 700, 22, "Grow with screen resolution ON: sizes are for 1080p, taller screens scale up", 13, 600, TEXT, what="res")
    for x0, y0, W, H, row, sc in marks:
        text(dr, x0, y0 + crop + 2, crop + 24, 16, "%dx%d%s" % (W, H, "" if row == 0 else "  x%.2f" % sc), 11, 400, TEXT_DIM, what="res")
        c = x0 + crop // 2
        dr.line((c, y0 - 6, c, y0 - 2), fill=WARN)
        dr.line((x0 - 6, y0 + crop // 2, x0 - 2, y0 + crop // 2), fill=WARN)
    return im


def main():
    d = json.load(open(JSON, encoding="utf-8"))
    os.makedirs(OUT, exist_ok=True)
    styles_sheet(d["styles"]).save(OUT + "/styles.png")
    for w in d["windows"]:
        window(w).save(OUT + "/window_%s.png" % w["name"])
    resolutions(d).save(OUT + "/resolutions.png")
    print("renders -> " + OUT)
    if problems:
        print("TEXT PROBLEMS:")
        for p in sorted(set(problems)):
            print("  " + p)
        return 1
    print("no clipped text")
    return 0


if __name__ == "__main__":
    sys.exit(main())
