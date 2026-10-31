r"""Renders of the New UI game-mode windows (2026-10-24, Source/notes/game_mode_protocol.md, client section) from what the Java
computes.

  bash  32bit/Server/tools/mode_sim.sh [captured_lines.txt]   (checks + Source/tools/mode_sim/mode_sim.json)
  python -I 32bit/Server/tools/mode_render.py

Every control comes from the JSON DfUiModeLayout produced (through ModeSim's recording Sink), so the pictures show the Java's
own numbers. Text is measured with Source/tools/newui_metrics.py (the game's real text metrics) against the box the Java gives
it; a text that does not fit is outlined red, listed, and the script exits 1. Not the game's renderer: control skins are drawn
flat in the theme's colours (as crosshair_render.py does).

Writes Source/override_ui/arena_mockups/<scenario>.png (one per window state) and hud_<scenario>.png (the match strip).
"""
import json
import os
import sys

from PIL import Image, ImageDraw

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import newui_metrics as NM  # noqa: E402

sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), "mode_sim"))
import restree  # noqa: E402
import dds_preview as D  # noqa: E402

_icons = {}


def item_icon(res, size):
    """the game's own item icon (resource tree icon file, DXT decoded) scaled to size, or None"""
    if not res:
        return None
    k = (res, size)
    if k not in _icons:
        im = None
        it = restree.items().get(res)
        if it and it.get("icon"):
            path = TEX + it["icon"]
            if os.path.exists(path):
                w, h, px = D.decode_dds(path)
                im = Image.new("RGBA", (w, h))
                im.putdata([tuple(int(round(c * 255)) for c in q) for q in px])
                im = im.resize((size, size), Image.LANCZOS)
        _icons[k] = im
    return _icons[k]


CAT_COL = {"set": 0x64748B, "armour": 0x64748B, "weapon": 0xB45309, "shield": 0x475569, "bow": 0x15803D, "staff": 0x7C3AED, "jewel": 0xCA8A04,
           "potion": 0xBE123C, "food": 0xA16207}
CAT_NAME = {"set": "SET", "armour": "A", "weapon": "W", "shield": "S", "bow": "B", "staff": "S", "jewel": "J", "potion": "P", "food": "F"}

import sys, pathlib  # noqa: E401
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi  # noqa: E402
ROOT = dfi.GAME32.as_posix()   # game install root (data, jre, Build)
CLIENT_SRC = dfi.CLIENT32_SRC.as_posix()   # override_ui, override (old Source\override*)
TOOLS = dfi.SERVER_TOOLS32.as_posix()      # this folder (old Source\tools)
JSON = TOOLS + "/mode_sim/mode_sim.json"
OUT = CLIENT_SRC + "/override_ui/arena_mockups"
TEX = ROOT_TEX = ROOT + "/data/dev/dfdata/texture/dds/"


def c255(f):
    return tuple(int(round(v * 255)) for v in f)


WINDOW_BG = c255((0.1176, 0.1294, 0.1490))
BAR_BG = c255((0.1529, 0.1686, 0.1961))
CARD_BG = c255((0.1647, 0.1843, 0.2157))
CARD_BORDER = c255((0.2275, 0.2549, 0.2941))
INPUT_BG = c255((0.0824, 0.0941, 0.1098))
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

# DfUiModeLayout text styles -> (designed px, weight, colour, centred, wrap)   (DfUiModeWindow.style)
STYLES = {
    0: (18, 700, TEXT, False, False), 1: (16, 700, TEXT, False, False), 2: (14, 400, TEXT, False, False),
    3: (14, 700, TEXT, False, False), 4: (12, 400, TEXT_DIM, False, False), 5: (13, 600, TEXT_DIM, False, False),
    6: (13, 600, OK, False, False), 7: (13, 600, WARN, False, False), 8: (13, 400, TEXT_MUTED, False, False),
    9: (16, 700, TEXT, False, False), 10: (11, 700, TEXT, True, False), 11: (12, 400, TEXT_DIM, False, True),
    12: (12, 400, TEXT_DIM, True, False),
}
# with an explicit colour (DfUiModeWindow.style(t, rgb >= 0))
RGB_STYLES = {9: (16, 700, False), 10: (11, 700, True), 5: (13, 600, False)}
problems = []


def rgb3(v):
    return ((v >> 16) & 255, (v >> 8) & 255, v & 255)


def text(draw, x, y, w, h, s, px, weight, colour, centred=False, wrap=False, what=""):
    if not s:
        return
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
    if asc + desc > h + 6:
        problems.append("%s: %r is %d px high in a %d px box" % (what, s, asc + desc, h))
    ty = y + (h - (asc + desc)) // 2
    tx = x + (w - tw) / 2 if centred else x
    draw.text((tx, ty), s, font=f, fill=colour)
    if tw > w + 0.5:
        problems.append("%s: %r needs %.0f px in %d" % (what, s, tw, w))
        draw.rectangle((x, y, x + w, y + h), outline=(255, 0, 0))


def rrect(draw, box, r, fill, outline=None):
    draw.rounded_rectangle(box, r, fill=fill, outline=outline)


def window(d):
    e, bar = 12, 48
    cw, ch = d["cw"], d["ch"]
    W, H = cw + 2 * e, ch + bar + e
    im = Image.new("RGB", (W, H), WINDOW_BG)
    dr = ImageDraw.Draw(im)
    dr.rectangle((0, 0, W - 1, bar - 1), fill=BAR_BG)
    dr.rectangle((0, 0, W - 1, H - 1), outline=WINDOW_BORDER)
    name = d["name"]
    tw = int(NM.font(18, 700).getlength(d["title"])) + 16
    text(dr, e + 8, 0, tw, bar, d["title"], 18, 700, TEXT, what=name + " title")
    text(dr, e + 8 + tw + 4, 0, max(40, W - 2 * e - tw - 60), bar, d["subtitle"], 12, 400, TEXT_DIM, what=name + " subtitle")
    xx = W - e - 8 - 24
    dr.line((xx + 6, bar // 2 - 6, xx + 18, bar // 2 + 6), fill=TEXT_DIM, width=2)
    dr.line((xx + 6, bar // 2 + 6, xx + 18, bar // 2 - 6), fill=TEXT_DIM, width=2)
    ox, oy = e, bar
    for op in d["ops"]:
        k = op["op"]
        x, y, w, h = op["x"] + ox, op["y"] + oy, op["w"], op["h"]
        if k == "panel":
            if op["style"] == 2:
                rrect(dr, (x, y, x + w - 1, y + h - 1), 6, None, ACCENT)
                rrect(dr, (x + 1, y + 1, x + w - 2, y + h - 2), 5, None, ACCENT)
            elif op["style"] == 1:
                dr.rectangle((x, y, x + w - 1, y + h - 1), fill=INPUT_BG)
            else:
                rrect(dr, (x, y, x + w - 1, y + h - 1), 6, CARD_BG, CARD_BORDER)
        elif k == "fill":
            dr.rectangle((x, y, x + w - 1, y + h - 1), fill=rgb3(op["rgb"]))
        elif k == "text":
            st, rgb = op["style"], op["rgb"]
            if rgb >= 0:
                px, wt, cen = RGB_STYLES.get(st, (14, 400, False))
                text(dr, x, y, w, h, op["s"], px, wt, rgb3(rgb), cen, False, what=name + " text")
            else:
                px, wt, col, cen, wrap = STYLES[st]
                text(dr, x, y, w, h, op["s"], px, wt, col, cen, wrap, what=name + " text")
        elif k == "icon":
            ic = item_icon(op["res"], w)
            if ic is not None:
                im.paste(ic, (x, y), ic)
            else:
                dr.rounded_rectangle((x, y, x + w - 1, y + h - 1), 4, fill=rgb3(CAT_COL.get(op["cat"], 0x3A4150)))
                text(dr, x, y, w, h, CAT_NAME.get(op["cat"], "?"), 11, 700, TEXT, True, what=name + " icon tile")
        elif k == "edit":
            rrect(dr, (x, y, x + w - 1, y + h - 1), 5, INPUT_BG, SECONDARY_BORDER)
            if op["s"]:
                text(dr, x + 10, y, w - 20, h, op["s"], 14, 400, TEXT, what=name + " edit")
            else:
                ph = {1: "Name", 2: "Search items...", 3: "Loadout name"}.get(op["id"], "")
                text(dr, x + 10, y, w - 20, h, ph, 14, 400, TEXT_MUTED, what=name + " edit")
        elif k == "button" and op["style"] < 0:
            dr.rounded_rectangle((x, y, x + w - 1, y + h - 1), 5, fill=(0x22, 0x30, 0x3F) if op["style"] == -2 else (0x1B, 0x1F, 0x25),
                                 outline=SECONDARY_BORDER if op["style"] == -2 else CARD_BORDER)
        elif k == "button":
            fill, border = (ACCENT, ACCENT) if op["style"] == 0 else (DANGER, DANGER) if op["style"] == 2 else (SECONDARY, SECONDARY_BORDER)
            rrect(dr, (x, y, x + w - 1, y + h - 1), 5, fill, border)
            if NM.font(14, 700).getlength(op["s"]) > w - 2 * NM.BUTTON_SAFE_PAD:
                problems.append("%s button %r needs %.0f px in %d - 2 x %d" % (name, op["s"], NM.font(14, 700).getlength(op["s"]), w, NM.BUTTON_SAFE_PAD))
            text(dr, x + NM.BUTTON_SAFE_PAD, y, w - 2 * NM.BUTTON_SAFE_PAD, h, op["s"], 14, 700, TEXT, True, what=name + " button")
    return im


def hud(d):
    """DfUiModeHud: the match strip (440 x 56, + a progress bar) and the area-spell warning line under it, over a scene strip"""
    W, PAD, BAR_H, WARN_H = 440, 12, 6, 26
    strip = bool(d["hud"])
    bar = strip and d.get("hudp", -1) >= 0
    Hs = (56 + (BAR_H + 6 if bar else 0)) if strip else 0
    warn = d.get("warn", "")
    Ht = Hs + ((8 if strip else 0) + WARN_H if warn else 0) + (38 if d.get("spec") else 0)
    im = Image.new("RGB", (W + 80, Ht + 40), (58, 70, 62))
    dr = ImageDraw.Draw(im)
    x0, y0 = 40, 20
    if strip:
        dr.rectangle((x0 - 1, y0 - 1, x0 + W, y0 + Hs), outline=CARD_BORDER)
        dr.rectangle((x0, y0, x0 + W - 1, y0 + Hs - 1), fill=CARD_BG)
        text(dr, x0 + PAD, y0 + 6, W - 2 * PAD, 24, d["hud"], 17, 700, TEXT, True, what="hud line 1")
        text(dr, x0 + PAD, y0 + 30, W - 2 * PAD, 20, d["hud2"], 12, 600, TEXT_DIM, True, what="hud line 2")
        if bar:
            dr.rectangle((x0 + PAD, y0 + 54, x0 + W - PAD, y0 + 54 + BAR_H - 1), fill=INPUT_BG)
            col = DANGER if "champion -" in d["hud"] else ACCENT
            dr.rectangle((x0 + PAD, y0 + 54, x0 + PAD + max(2, (W - 2 * PAD) * d["hudp"] // 100), y0 + 54 + BAR_H - 1), fill=col)
    if warn:
        wy = y0 + (Hs + 8 if strip else 0)
        dr.rectangle((x0, wy, x0 + W - 1, wy + WARN_H - 1), fill=(0x7F, 0x1D, 0x1D) if d.get("warnIn") == 1 else (0x3B, 0x2A, 0x08))
        text(dr, x0 + PAD, wy, W - 2 * PAD, WARN_H, warn, 14, 700, TEXT, True, what="hud warning")
    if d.get("spec"):
        sy = y0 + (Hs + 8 if strip else 0) + (WARN_H + 8 if warn else 0)
        sx = x0 + (W - 360) // 2
        dr.rectangle((sx, sy, sx + 359, sy + 29), fill=CARD_BG, outline=CARD_BORDER)
        text(dr, sx, sy, 360, 30, d["spec"], 13, 700, (0x9C, 0xC3, 0xFF), True, what="spectate pill")
    return im


def screen_shot(sc, sample):
    """a screen at its real size with the default layout's windows as boxes and the match strip at its default place,
    saved at half size"""
    W, H = sc["w"], sc["h"]
    im = Image.new("RGB", (W, H), (52, 64, 58))
    dr = ImageDraw.Draw(im)
    for name, x, y, w, h in sc["boxes"]:
        dr.rectangle((x, y, x + w - 1, y + h - 1), fill=(30, 33, 38), outline=(90, 98, 110))
        text(dr, x + 8, y, w - 16, min(h, 30), name, 14, 600, TEXT_DIM, what="screen box")
    strip = hud(sample)
    crop = strip.crop((40, 20, strip.width - 40, strip.height - 20))
    im.paste(crop, tuple(sc["strip"]))
    return im.resize((W // 2, H // 2), Image.LANCZOS)


def main():
    d = json.load(open(JSON, encoding="utf-8"))
    os.makedirs(OUT, exist_ok=True)
    sample = next((w for w in d["windows"] if w["name"] == "v11_hud_warn_near"), None)
    for sc in d.get("screens", []):
        if sample:
            screen_shot(sc, sample).save(OUT + "/hud_position_%dx%d.png" % (sc["w"], sc["h"]))
            print("  hud_position_%dx%d.png      default strip at %s" % (sc["w"], sc["h"], sc["strip"]))
    for w in d["windows"]:
        window(w).save(OUT + "/%s.png" % w["name"])
        print("  %-28s %s" % (w["name"] + ".png", w["what"]))
        if w["hud"] or w.get("warn") or w.get("spec"):
            hud(w).save(OUT + "/hud_%s.png" % w["name"])
            print("  %-28s HUD: %s / %s / %s" % ("hud_" + w["name"] + ".png", w["hud"], w["hud2"], w.get("warn", "")))
    for p in problems:
        print("  PROBLEM " + p)
    print("mode render: %d windows, %d problems -> %s" % (len(d["windows"]), len(problems), OUT))
    return 1 if problems else 0


if __name__ == "__main__":
    sys.exit(main())
