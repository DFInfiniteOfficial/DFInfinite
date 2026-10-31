r"""UI overhaul skin generator (Source/notes/ui_overhaul.md): draws every texture the override_ui classes reference under
gui/dfui/ as flat dark DXT5 DDS files, and writes the shared theme class Source/override_ui/src/DfUiTheme.java
(palette, font, game name, texture table).  Reuses the rasteriser + DXT5 encoder of admin_skin.py.

How it knows what to draw: it SCANS the Java sources in Source/override_ui/src for texture references
("gui/dfui/...") together with the size each reference declares (new lzk(w, h, ..), new eig(w, h, ..),
a(SELECTOR, [x, y,] w, h, "path", ..) border sections) and paints each file at the largest declared extent (rounded up
to a multiple of 4; the game samples the declared sub-rectangle at the top-left).  A texture's look is chosen from its
path (frames, buttons, tabs, scrollbars, sliders, icons, flats).  So: edit a Java theme class to point at a new
gui/dfui path, rerun, and the file exists with the right size - the simulator (ui_sim/UiSim) checks exactly that.

Usage:  python -I 32bit/Server/tools/ui_skin.py [--check] [--preview out.png]
Re-theme: edit PALETTE / FONT / GAME_NAME below, rerun, then bash Source/tools/build_ui.sh.
Only data/dev/dfdata/texture/dds/gui/dfui/ and DfUiTheme.java are written; no original file is touched.
"""
import math, os, re, sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import admin_skin as A   # Img, write_dds_dxt5, read_dds_size, rounded_box, chevron, cross, check_mark, decode, png

import sys, pathlib  # noqa: E401
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi  # noqa: E402
ROOT = dfi.GAME32.as_posix()   # game install root (data, jre, Build)
CLIENT_SRC = dfi.CLIENT32_SRC.as_posix()   # override_ui, override (old Source\override*)
SRC_DIR = CLIENT_SRC + "/override_ui/src"
TEX_ROOT = ROOT + "/data/dev/dfdata/texture/dds/"
OUT_DIR = TEX_ROOT + "gui/dfui"
JAVA_OUT = SRC_DIR + "/DfUiTheme.java"

GAME_NAME = "Darkfall Infinite"
FONT = "Segoe UI"

rgb = A.rgb
PALETTE = {
    "window_bg":      rgb("1e2126"),   # window / panel body
    "bar_bg":         rgb("272b32"),   # title strips
    "rail_bg":        rgb("1a1d22"),   # inactive tabs, tracks
    "card_bg":        rgb("2a2f37"),   # raised surfaces (active tab, tooltips)
    "card_border":    rgb("3a414b"),   # 1 px panel borders / separators
    "window_border":  rgb("4a5260"),
    "input_bg":       rgb("15181c"),
    "input_border":   rgb("434b57"),
    "accent":         rgb("3b82f6"),
    "accent_pressed": rgb("2563eb"),
    "accent_dim":     rgb("1f3a66"),
    "secondary":      rgb("3a414b"),   # neutral buttons
    "secondary_pressed": rgb("2f3540"),
    "secondary_border": rgb("4b5563"),
    "text":           rgb("e8ecf1"),
    "text_dim":       rgb("9aa4b1"),
    "text_muted":     rgb("6b7483"),
    "text_accent":    rgb("9cc3ff"),
    "text_warm":      rgb("d9c7a8"),
    "danger":         rgb("ef4444"),
    "warn":           rgb("f59e0b"),
    "ok":             rgb("22c55e"),
    "scroll_track":   rgb("23272e"),
    "scroll_thumb":   rgb("4b5563"),
    "scroll_thumb_pressed": rgb("64708a"),
    "transparent":    (0.0, 0.0, 0.0, 0.0),
    "white":          (1.0, 1.0, 1.0, 1.0),
}
P = PALETTE
RADIUS_WINDOW = 6
RADIUS_BUTTON = 4
Img = A.Img


# ---- 1. scan the Java sources for gui/dfui references -------------------------------------------------------------------
SEL_ROLE = {"CORNER_TOP_LEFT": "tl", "SHOULDER_TOP_LEFT": "stl", "EDGE_TOP": "t", "SHOULDER_TOP_RIGHT": "str",
            "CORNER_TOP_RIGHT": "tr", "EDGE_RIGHT": "r", "CORNER_BOTTOM_RIGHT": "br", "SHOULDER_BOTTOM_RIGHT": "sbr",
            "EDGE_BOTTOM": "b", "SHOULDER_BOTTOM_LEFT": "sbl", "CORNER_BOTTOM_LEFT": "bl", "EDGE_LEFT": "l"}


def scan_sources():
    """-> {path (gui/dfui/..., with .dds): {"w": needed width, "h": needed height, "roles": set, "decl": [(x,y,w,h)]}}"""
    refs = {}

    def add(path, x, y, w, h, role=None):
        if path.endswith('_') or path.endswith('/'):
            return                      # a prefix the Java code completes at run time (see DYNAMIC)
        if not path.endswith(".dds"):
            path += ".dds"
        r = refs.setdefault(path, {"w": 0, "h": 0, "roles": set(), "decl": []})
        r["w"] = max(r["w"], x + w); r["h"] = max(r["h"], y + h)
        r["decl"].append((x, y, w, h))
        if role:
            r["roles"].add(role)

    for fn in sorted(os.listdir(SRC_DIR)):
        if not fn.endswith(".java"):
            continue
        s = open(os.path.join(SRC_DIR, fn), encoding="utf-8", errors="replace").read()
        for m in re.finditer(r'new lzk\(\s*(\d+),\s*(\d+),\s*(?:(\d+),\s*(\d+),\s*)?"(gui/dfui/[^"]+)"', s):
            a, b, c, d, path = m.groups()
            if c:
                add(path, int(a), int(b), int(c), int(d))
            else:
                add(path, 0, 0, int(a), int(b))
        for m in re.finditer(r'new eig\(\s*(\d+),\s*(\d+),\s*"(gui/dfui/[^"]+)",\s*"(gui/dfui/[^"]+)"', s):
            w, h, p1, p2 = m.groups()
            add(p1, 0, 0, int(w), int(h)); add(p2, 0, 0, int(w), int(h))
        for m in re.finditer(r'a\(\s*SFComponentBorder\$SelectorOfSection\.(\w+),\s*(\d+),\s*(\d+),\s*(?:(\d+),\s*(\d+),\s*)?"(gui/dfui/[^"]+)"', s):
            sel, a, b, c, d, path = m.groups()
            if c:
                add(path, int(a), int(b), int(c), int(d), SEL_ROLE[sel])
            else:
                add(path, 0, 0, int(a), int(b), SEL_ROLE[sel])
    for path, (w, h) in DYNAMIC.items():
        r = refs.setdefault(path, {"w": 0, "h": 0, "roles": set(), "decl": []})
        r["w"] = max(r["w"], w); r["h"] = max(r["h"], h); r["decl"].append((0, 0, w, h))
    return refs


# textures whose names the Java code builds at run time (lto.sweep(): "gui/dfui/hud/sweep_" + NN): declared here
SWEEP_FRAMES = 24
DYNAMIC = dict(("gui/dfui/hud/sweep_%02d.dds" % i, (64, 64)) for i in range(SWEEP_FRAMES))


# ---- 2. painters ------------------------------------------------------------------------------------------------------
def up4(v):
    return (v + 3) // 4 * 4


def canvas(w, h, fill=None):
    return Img(up4(w), up4(h), fill or P["transparent"])


def paste(dst, src, x, y):
    for yy in range(src.h):
        for xx in range(src.w):
            if 0 <= x + xx < dst.w and 0 <= y + yy < dst.h:
                dst.px[(y + yy) * dst.w + x + xx] = list(src.px[yy * src.w + xx])


def fill(im, c, x0=0, y0=0, x1=None, y1=None):
    x1 = im.w if x1 is None else x1
    y1 = im.h if y1 is None else y1
    for y in range(max(0, y0), min(im.h, y1)):
        for x in range(max(0, x0), min(im.w, x1)):
            im.px[y * im.w + x] = list(c)


def frame_set(group, refs):
    """Paint one border set (12 or 8 sections, keyed by role) as pieces of a single flat rounded panel.
    Returns {path: Img}.  Shoulders/edges are cut from straight parts, corners carry the rounding."""
    by_role = {}
    for path, r in group:
        for role in r["roles"]:
            by_role.setdefault(role, []).append((path, r))
    def dim(role, default=(0, 0)):
        if role not in by_role:
            return default
        r = by_role[role][0][1]
        return r["w"], r["h"]
    tlw, tlh = dim("tl"); trw, trh = dim("tr"); blw, blh = dim("bl"); brw, brh = dim("br")
    stlw = dim("stl")[0]; strw = dim("str")[0]; sblw = dim("sbl")[0]; sbrw = dim("sbr")[0]
    tw = max(dim("t")[0], 4); lh = max(dim("l")[1], dim("r")[1], 4)
    mid_w = max(tw, dim("b")[0], 8)
    W = tlw + stlw + mid_w + strw + trw
    H = tlh + lh + blh
    name = group[0][0].split("/")[-2]
    titled = tlh >= 14 and name not in ("control", "highlight", "captionless", "frame_captionless")
    outside = P["transparent"]
    if name == "control":
        body, border = P["input_bg"], P["input_border"]
    elif name == "highlight":
        body, border = P["transparent"], P["accent"]
    elif name == "item_counter":
        body, border = P["card_bg"], P["card_border"]
    else:
        body, border = P["window_bg"], P["window_border"]
    r_top = min(RADIUS_WINDOW, tlw, tlh) if name not in ("control", "highlight") else 0
    r_bot = min(RADIUS_WINDOW, blw, blh) if name not in ("control", "highlight") else 0
    im = Img(W, H, outside)
    # rounded body with possibly different top/bottom radii: draw two overlapping rects
    im.rounded_rect(0, 0, W, H, r_top, body, border, 1.0, (True, True, False, False))
    if r_bot != r_top:
        lower = Img(W, H, outside)
        lower.rounded_rect(0, 0, W, H, r_bot, body, border, 1.0, (False, False, True, True))
        half = H // 2
        for y in range(half, H):
            for x in range(W):
                im.px[y * W + x] = lower.px[y * W + x]
    if titled:
        strip = Img(W, H, outside)
        strip.rounded_rect(0, 0, W, H, r_top, P["bar_bg"], border, 1.0, (True, True, False, False))
        for y in range(0, tlh - 1):
            for x in range(W):
                if im.px[y * W + x][3] > 0 and (x > 0 and x < W - 1):
                    px = strip.px[y * W + x]
                    if px[3] > 0.99 and px[:3] == list(P["bar_bg"][:3]):
                        im.px[y * W + x] = list(px)
        fill(im, P["card_border"], 1, tlh - 1, W - 1, tlh)
    # positions of the 12 roles on the canvas
    pos = {
        "tl": (0, 0), "stl": (tlw, 0), "t": (tlw + stlw, 0), "str": (W - trw - strw, 0), "tr": (W - trw, 0),
        "l": (0, tlh), "r": (W - dim("r", (trw, 4))[0], tlh),
        "bl": (0, H - blh), "sbl": (blw, H - blh), "b": (blw + sblw, H - blh), "sbr": (W - brw - sbrw, H - blh), "br": (W - brw, H - blh),
    }
    out = {}
    for role, lst in by_role.items():
        for path, r in lst:
            if path in out:
                continue
            x, y = pos[role]
            piece = canvas(r["w"], r["h"])
            paste(piece, im.crop(x, y, min(r["w"], W - x), min(r["h"], H - y)), 0, 0)
            out[path] = piece
    return out


def button_matrix(refs):
    """gui/dfui/button/matrix/<piece>_<normal|pressed>.dds: 3x3 flat rounded button, corners 5x5, middle 64x32."""
    out = {}
    for state, f, b in (("normal", P["secondary"], P["secondary_border"]), ("pressed", P["secondary_pressed"], P["secondary_border"])):
        el = A.rounded_box(5 + 64 + 5, 5 + 32 + 5, RADIUS_BUTTON, f, b, P["transparent"])
        pieces = {"corner_top_left": (0, 0), "edge_top": (37, 0), "corner_top_right": (69, 0), "edge_left": (0, 21),
                  "middle": (5, 5), "edge_right": (69, 21), "corner_bottom_left": (0, 37), "edge_bottom": (37, 37), "corner_bottom_right": (69, 37)}
        for piece, (x, y) in pieces.items():
            path = "gui/dfui/button/matrix/%s_%s.dds" % (piece, state)
            if path in refs:
                r = refs[path]
                im = canvas(r["w"], r["h"])
                paste(im, el.crop(x, y, r["w"], r["h"]), 0, 0)
                out[path] = im
    return out


def tab_pieces(refs):
    out = {}
    for narrow in (False, True):
        h = 16 if narrow else 32
        pre = "gui/dfui/tabpanel/tab_narrow_" if narrow else "gui/dfui/tabpanel/tab_"
        # panel border below the strip: left/right/bottom 1 px lines on window fill; top row = strip background + line
        W, Hc = 64, 8 + 16 + 8
        panel = Img(W, Hc + h, P["transparent"])
        panel.rounded_rect(0, h - 1, W, Hc + h, RADIUS_WINDOW, P["window_bg"], P["card_border"], 1.0, (False, False, True, True))
        fill(panel, P["window_bg"], 0, 0, W, h - 1)          # strip background
        fill(panel, P["card_border"], 0, h - 1, W, h)        # the line under the tabs
        want = {"border_top": (30, 0), "border_top_left": (0, 0), "border_top_right": (W - 8, 0), "border_left": (0, h + 10),
                "border_right": (W - 8, h + 10), "border_bottom": (30, Hc + h - 8), "border_bottom_left": (0, Hc + h - 8), "border_bottom_right": (W - 8, Hc + h - 8)}
        for piece, (x, y) in want.items():
            path = pre + piece + ".dds"
            if path in refs:
                r = refs[path]
                im = canvas(r["w"], r["h"]); paste(im, panel.crop(x, y, r["w"], r["h"]), 0, 0); out[path] = im
        # tab buttons: lo = inactive, hi = selected
        for state in ("lo", "hi"):
            tab = Img(96, h, P["transparent"])
            if state == "hi":
                tab.rounded_rect(0, 0, 96, h + 8, min(RADIUS_WINDOW, h // 3), P["window_bg"], P["card_border"], 1.0, (True, True, False, False))
                fill(tab, P["window_bg"], 1, h - 1, 95, h)            # open to the panel: no line at the bottom
                fill(tab, P["accent"], 1, 1, 95, 3 if not narrow else 2)
            else:
                tab.rounded_rect(0, 1, 96, h + 8, min(RADIUS_WINDOW, h // 3), P["rail_bg"], P["card_border"], 1.0, (True, True, False, False))
                fill(tab, P["card_border"], 0, h - 1, 96, h)
            for piece, x in (("edge_fore", 0), ("shaft", 16), ("edge_aft", 80)):
                path = pre + "button_" + piece + "_" + state + ".dds"
                if path in refs:
                    r = refs[path]
                    im = canvas(r["w"], r["h"]); paste(im, tab.crop(x, 0, r["w"], r["h"]), 0, 0); out[path] = im
        for d in ("left", "right"):
            for state, c in (("normal", P["text_dim"]), ("pressed", P["text"])):
                path = "gui/dfui/tabpanel/tabpanel_%sscroll_%s_%s.dds" % ("narrow_" if narrow else "", d, state)
                if path in refs:
                    im = Img(16, 16, P["transparent"]); A.chevron(im, c, d, 1.6); out[path] = im
    return out


def glyph_icon(kind, state, w, h):
    """11x11 window-frame buttons (drawn into a 12x12 file): close, sticky, options, transparency, minimize, restore."""
    im = canvas(w, h)
    c = P["text_dim"] if state == "normal" else P["accent"]
    if kind == "close":
        c = P["text_dim"] if state == "normal" else P["danger"]
        A.cross(im, c, 2.0, 1.6)
    elif kind == "sticky_no":
        im.rounded_rect(1, 1, w - 1, h - 1, (w - 2) / 2.0, P["transparent"], c, 1.4)
    elif kind == "sticky_yes":
        im.rounded_rect(1, 1, w - 1, h - 1, (w - 2) / 2.0, c, c, 1.0)
    elif kind == "options":
        for i in range(3):
            im.line(2, 2.5 + i * 3, w - 2, 2.5 + i * 3, c, 1.4)
    elif kind == "transparency":
        im.rounded_rect(1, 1, w - 1, h - 1, 2, P["transparent"], c, 1.3)
        im.line(w - 2, 2, 2, h - 2, c, 1.2)
    elif kind == "minimize":
        im.line(2, h - 2.5, w - 2, h - 2.5, c, 1.8)
    elif kind == "restore":
        im.rounded_rect(1, 1, w - 1, h - 1, 2, P["transparent"], c, 1.3)
        im.line(1.5, 3.5, w - 1.5, 3.5, c, 1.6)
    return im


def scrollbar(path, w, h, refs):
    name = path.split("/")[-1][:-4]
    state = "pressed" if name.endswith("_pressed") else "normal"
    im = canvas(w, h, P["scroll_track"])
    if "arrow" in name:
        d = {"east": "right", "west": "left", "south": "down", "north": "up"}[name.split("_")[2]]
        A.chevron(im, P["text_dim"] if state == "normal" else P["text"], d, 1.6)
    elif "thumb" in name:
        tc = P["scroll_thumb"] if state == "normal" else P["scroll_thumb_pressed"]
        if "horizontal" in name:
            pill = A.rounded_box(8 + 4 + 8, 16, 5, tc, tc, P["scroll_track"])
            for y in range(16):
                for x in range(20):
                    if y < 2 or y >= 14:
                        pill.px[y * 20 + x] = list(P["scroll_track"])
            x = {"left": 0, "middle": 8, "right": 12}[name.split("_")[2]]
            paste(im, pill.crop(x, 0, w, h), 0, 0)
        else:
            pill = A.rounded_box(16, 8 + 4 + 8, 5, tc, tc, P["scroll_track"])
            for y in range(20):
                for x in range(16):
                    if x < 2 or x >= 14:
                        pill.px[y * 16 + x] = list(P["scroll_track"])
            y = {"top": 0, "middle": 8, "bottom": 12}[name.split("_")[2]]
            paste(im, pill.crop(0, y, w, h), 0, 0)
    return im


def slider(path, w, h):
    name = path.split("/")[-1][:-4]
    im = canvas(w, h)
    if name == "slider_handle":
        im.rounded_rect(0, 1, w, h - 1, 3, P["secondary"], P["secondary_border"], 1.0)
        im.line(w / 2.0, 5, w / 2.0, h - 5, P["text_dim"], 1.2)
    elif name == "handle":            # transparency slider handle 15x10, horizontal pill
        im.rounded_rect(0, 0, w, h, 3, P["secondary"], P["secondary_border"], 1.0)
        im.line(4, h / 2.0, w - 4, h / 2.0, P["text_dim"], 1.2)
    elif name == "shaft" and h > w:   # vertical transparency shaft 10x64: 4 px track, rounded ends
        im.rounded_rect(3, 2, 7, h - 2, 2, P["scroll_track"], P["card_border"], 1.0)
    else:                              # slider_cap_left / shaft / cap_right 8x16: 4 px horizontal track
        x0 = 2 if name == "slider_cap_left" else 0
        x1 = w - 2 if name == "slider_cap_right" else w
        corners = (name == "slider_cap_left", name == "slider_cap_right", name == "slider_cap_right", name == "slider_cap_left")
        im.rounded_rect(x0, 6, x1, 10, 2, P["scroll_track"], P["card_border"], 1.0, corners)
    return im


def paint(path, r, refs):
    w, h = r["w"], r["h"]
    name = path.split("/")[-1][:-4]
    if path.startswith("gui/dfui/scrollbar/"):
        return scrollbar(path, w, h, refs)
    if path.startswith("gui/dfui/slider") :
        return slider(path, w, h)
    if path.startswith("gui/dfui/button/checkbox/"):
        if name == "unchecked":
            return A.rounded_box(up4(w), up4(h), 3, P["input_bg"], P["input_border"], P["transparent"])
        im = A.rounded_box(up4(w), up4(h), 3, P["accent"], P["accent"], P["transparent"]); A.check_mark(im, P["white"]); return im
    m = re.match(r"gui/dfui/button/(close|sticky_no|sticky_yes|options|transparency|minimize|restore)(_pressed)?$", path[:-4])
    if m:
        return glyph_icon(m.group(1), "pressed" if m.group(2) else "normal", w, h)
    if path.startswith("gui/dfui/button/tree_") or path.startswith("gui/dfui/button/dropdown"):
        state = "pressed" if ("pressed" in name or "pushed" in name) else "normal"
        c = P["text_dim"] if state == "normal" else P["text"]
        im = canvas(w, h)
        if name.startswith("dropdown"):
            im.rounded_rect(0, 0, w, h, 3, P["secondary"], P["secondary_border"], 1.0)
        A.chevron(im, c, "right" if "expand" in name else "down", 1.6)
        return im
    if name == "text_edit_caret_block":
        return canvas(w, h, P["accent"])
    if name == "selection":
        return canvas(w, h, (P["accent"][0], P["accent"][1], P["accent"][2], 0.45))
    if name == "overlay_bright":
        return canvas(w, h, (1.0, 1.0, 1.0, 0.35))
    if name in ("viewport_no_mans_land", "transition"):
        return canvas(w, h, P["window_bg"])
    if path.startswith("gui/dfui/hud/") or path.startswith("gui/dfui/progressbar/"):
        return hud(path, w, h)
    if path.startswith("gui/dfui/lobby/") or path.startswith("gui/dfui/rows/") or name == "playerstats":
        return windows(path, w, h)
    raise KeyError("no painter for " + path)


def windows(path, w, h):
    """stage 4: lobby / character creation pieces, list rows, window panels"""
    name = path.split("/")[-1][:-4]
    glass = (P["window_bg"][0], P["window_bg"][1], P["window_bg"][2], 0.90)
    state = "pressed" if name.endswith("_pressed") else "normal"
    base = name[:-len("_" + state)] if name.endswith("_" + state) else name
    if name in ("panel_tall", "panel_small", "playerstats"):
        im = canvas(w, h)
        im.rounded_rect(0, 0, w, h, RADIUS_WINDOW, glass, P["window_border"], 1.0)
        return im
    if base in ("button_left", "button_right"):            # 100x32 Back / Next
        f, b = (P["secondary"], P["secondary_border"]) if state == "normal" else (P["secondary_pressed"], P["secondary_border"])
        im = canvas(w, h)
        im.rounded_rect(0, 2, w, h - 2, RADIUS_BUTTON, f, b, 1.0)     # the game draws the text (Back / Next / Start)
        return im
    if base in ("arrow_left", "arrow_right"):              # 64x64 big arrows
        c = P["text_dim"] if state == "normal" else P["text"]
        im = canvas(w, h)
        im.rounded_rect(8, 8, w - 8, h - 8, (w - 16) / 2.0, (P["bar_bg"][0], P["bar_bg"][1], P["bar_bg"][2], 0.9), P["window_border"], 1.0)
        d = "left" if base == "arrow_left" else "right"
        inner = Img(32, 32, P["transparent"]); A.chevron(inner, c, d, 2.4); paste_blend(im, inner, 16, 16)
        return im
    if base in ("select_left", "select_right"):            # 32x32 small arrows
        c = P["text_dim"] if state == "normal" else P["text"]
        im = canvas(w, h)
        im.rounded_rect(2, 2, w - 2, h - 2, RADIUS_BUTTON, P["secondary"] if state == "normal" else P["secondary_pressed"], P["secondary_border"], 1.0)
        A.chevron(im, c, "left" if base == "select_left" else "right", 1.8)
        return im
    if name in ("button3p_middle", "select_middle"):       # stretched middles of 3-piece buttons
        im = canvas(w, h)
        fill(im, P["secondary"], 0, 2, w, h - 2); fill(im, P["secondary_border"], 0, 2, w, 3); fill(im, P["secondary_border"], 0, h - 3, w, h - 2)
        return im
    if name.startswith("textfield_"):                       # 51x45 caps + 256x45 middle of the name field
        box = Img(51 + 64 + 51, 45, P["transparent"])
        box.rounded_rect(8, 10, box.w - 8, 35, 4, P["input_bg"], P["input_border"], 1.0)
        x = {"textfield_left": 0, "textfield_middle": 60, "textfield_right": box.w - 51}[name]
        im = canvas(w, h); paste(im, box.crop(x, 0, min(w, box.w - x), h), 0, 0)
        if name == "textfield_middle":
            for xx in range(4, w):
                for yy in range(h):
                    im.px[yy * im.w + xx] = list(im.px[yy * im.w + 3])
        return im
    if name.startswith("rotate_"):                          # 76/292/73 x 41 track + 17x41 handle
        if name == "rotate_handle":
            im = canvas(w, h); im.rounded_rect(2, 6, w - 2, h - 6, 4, P["secondary"], P["secondary_border"], 1.0); im.line(w / 2.0, 14, w / 2.0, h - 14, P["text_dim"], 1.2); return im
        track = Img(76 + 64 + 73, 41, P["transparent"])
        track.rounded_rect(12, 17, track.w - 12, 24, 3, P["scroll_track"], P["card_border"], 1.0)
        x = {"rotate_left": 0, "rotate_middle": 80, "rotate_right": track.w - 73}[name]
        im = canvas(w, h); paste(im, track.crop(x, 0, min(w, track.w - x), h), 0, 0)
        if name == "rotate_middle":
            for xx in range(4, w):
                for yy in range(h):
                    im.px[yy * im.w + xx] = list(im.px[yy * im.w + 3])
        return im
    if path.startswith("gui/dfui/rows/"):                   # list rows: row_<w>, row_<w>_hi, top_<w>, top_<w>_hi
        im = canvas(w, h)
        if name.startswith("top_"):
            f, b = (P["bar_bg"], P["card_border"]) if not name.endswith("_hi") else (P["accent_dim"], P["accent"])
            im.rounded_rect(0, 0, w, h, 4, f, b, 1.0)
        else:
            f, b = (P["card_bg"], P["card_border"]) if not name.endswith("_hi") else (P["accent_dim"], P["accent"])
            im.rounded_rect(0, 1, w, h - 1, 4, f, b, 1.0)
        return im
    raise KeyError("no window painter for " + path)


def paste_blend(dst, src, x, y):
    for yy in range(src.h):
        for xx in range(src.w):
            dst.blend(x + xx, y + yy, tuple(src.px[yy * src.w + xx]))


def hud(path, w, h):
    """HUD panels and bars (stage 2). Panels are slightly translucent flat rounded cards; bars = track + flat fill."""
    name = path.split("/")[-1][:-4]
    glass = (P["window_bg"][0], P["window_bg"][1], P["window_bg"][2], 0.88)
    if name in ("vitalstats", "partymember", "compass_bg"):
        im = canvas(w, h)
        im.rounded_rect(0, 0, w, h, min(RADIUS_WINDOW, h // 3), glass, P["window_border"], 1.0)
        return im
    if name.startswith("slot_bind_"):                  # bind mode: accent outline of the slot under the pointer
        im = canvas(w, h)
        im.rounded_rect(0, 0, w, h, 4, (P["accent"][0], P["accent"][1], P["accent"][2], 0.18), P["accent"], 2.0)
        return im
    if name == "flash":                                # slot fired: soft accent glow, tinted down to nothing in ~0.2 s
        im = canvas(w, h)
        for y in range(h):
            for x in range(w):
                d = min(x + 0.5, y + 0.5, w - x - 0.5, h - y - 0.5)       # distance to the edge
                a = max(0.0, 1.0 - d / 10.0) * 0.85 + 0.12                # bright rim, light wash inside
                im.px[y * w + x] = [P["accent"][0] * 0.6 + 0.4, P["accent"][1] * 0.6 + 0.4, P["accent"][2] * 0.4 + 0.6, min(1.0, a)]
        mask = canvas(w, h); mask.rounded_rect(0, 0, w, h, 8, P["white"], None)   # rounded like the tile (radius scales)
        for i in range(w * h):
            im.px[i][3] *= mask.px[i][3]
        return im
    if name.startswith("sweep_"):                      # cooldown: dark wedge over the part still cooling
        k = int(name[6:])
        frac = (k + 1) / float(SWEEP_FRAMES)                      # remaining fraction this frame shows
        start = 360.0 * (1.0 - frac)                              # the clear part grows clockwise from 12 o'clock
        im = canvas(w, h)
        cx, cy = w / 2.0, h / 2.0
        ss = 3                                                    # 3x3 supersampling for a smooth edge
        for y in range(h):
            for x in range(w):
                cov = 0
                for sy in range(ss):
                    for sx in range(ss):
                        px, py = x + (sx + 0.5) / ss, y + (sy + 0.5) / ss
                        ang = (math.degrees(math.atan2(px - cx, -(py - cy))) + 360.0) % 360.0
                        if ang >= start:
                            cov += 1
                a = 0.62 * cov / float(ss * ss)
                im.px[y * w + x] = [0.0, 0.0, 0.0, a]
        if frac < 1.0:                                            # accent hand on the leading edge
            rad = math.radians(start)
            im.line(cx, cy, cx + math.sin(rad) * w, cy - math.cos(rad) * h, P["accent"], 2.0)
        mask = canvas(w, h); mask.rounded_rect(0, 0, w, h, 8, P["white"], None)
        for i in range(w * h):
            im.px[i][3] *= mask.px[i][3]
        return im
    if name.startswith("keybadge_"):                   # 3-piece key badge: left cap, stretching middle, right cap
        badge = Img(12, h, P["transparent"])
        badge.rounded_rect(0, 0, 12, h, 4, (0.04, 0.05, 0.06, 0.78), (P["card_border"][0], P["card_border"][1], P["card_border"][2], 0.9), 1.0)
        x = {"keybadge_l": 0, "keybadge_m": 4, "keybadge_r": 8}[name]
        im = canvas(w, h); paste(im, badge.crop(x, 0, w, h), 0, 0); return im
    if name.startswith("slot_"):                       # action bar slot tile
        im = canvas(w, h)
        im.rounded_rect(0, 0, w, h, 4, (P["input_bg"][0], P["input_bg"][1], P["input_bg"][2], 0.85), P["card_border"], 1.0)
        return im
    if name == "keybadge":
        im = canvas(w, h)
        im.rounded_rect(0, 0, w, h, 3, (0.0, 0.0, 0.0, 0.7), None)
        return im
    if name == "active_marker":
        im = canvas(w, h)
        im.rounded_rect(0, 0, w, h, 2, P["accent"], None)
        return im
    if name == "cooldown":                             # skill restart overlay (slides down the icon as it cools)
        im = canvas(w, h, (0.0, 0.0, 0.0, 0.55))
        fill(im, P["accent"], 0, 0, w, 2)
        return im
    if name == "grip":                                 # action bar resize grip: three diagonal ridges, bottom-right
        im = canvas(w, h)
        for k, c in ((2.5, P["text"]), (6.0, P["text_dim"]), (9.5, P["text_muted"])):
            im.line(w - 1.5 - k, h - 1.5, w - 1.5, h - 1.5 - k, c, 1.0)
        return im
    if name.startswith("rc_"):                         # recall buttons under the minimap (32x32 glyphs, 44x44 cross)
        kind, state = (name[3:].rsplit("_", 1) + ["normal"])[:2] if name.count("_") >= 2 else (name[3:], "normal")
        c = P["text"] if state == "pressed" else (0.85, 0.87, 0.90, 1.0)
        dark = (0.12, 0.13, 0.15, 1.0)
        im = canvas(w, h)
        if kind == "bind":                             # a standing stone with a rune
            im.rounded_rect(11, 4, 21, 27, 3, c, None)
            im.fill_rect(8, 26, 25, 29, c)
            im.line(16, 9, 16, 21, dark, 1.6); im.line(13, 13, 19, 17, dark, 1.6)
        elif kind == "house":                          # roof + body + door
            for y in range(5, 17):                     # a filled triangle roof, 1 px rows
                k = (y - 5) * 11.0 / 11.0
                im.fill_rect(int(16 - k), y, int(16 + k) + 1, y + 1, c)
            im.fill_rect(8, 16, 24, 28, c)
            im.fill_rect(14, 20, 18, 28, dark)
        elif kind == "capital":                        # a keep with battlements and a banner
            im.fill_rect(6, 13, 26, 28, c)
            for x in (6, 11, 16, 21):
                im.fill_rect(x, 9, x + 3, 13, c)
            im.line(16, 2, 16, 10, c, 1.4)
            im.fill_rect(16, 2, 23, 6, P["accent"])
            im.fill_rect(14, 20, 18, 28, dark)
        elif kind == "off":                            # unavailable: a red slash over the button
            im.line(8, h - 8, w - 8, 8, P["danger"], 2.4)
        return im
    if name.startswith("map_"):                        # World Map (2026-10-22): POI badges, spawn dots, clusters, checks
        import worldmap_icons as WI
        pim = WI.by_name(name, w, h)
        if pim is not None:
            im = canvas(w, h)
            paste(im, pil_to_img(pim), 0, 0)
            return im
    if name.startswith("city_"):                       # City Builder (2026-10-22): map markers, flat fills, check / cross
        kind = name[5:]
        im = canvas(w, h)
        r = min(w, h) / 2.0
        if kind == "dot_built":
            im.rounded_rect(1, 1, w - 1, h - 1, r - 1, P["ok"], (0.06, 0.31, 0.16, 1.0), 1.2)
        elif kind == "dot_ready":
            im.rounded_rect(1, 1, w - 1, h - 1, r - 1, P["accent_dim"], P["accent"], 2.0)
        elif kind == "dot_building":                   # amber ring, half filled (rising): never mistaken for "Can build"
            im.rounded_rect(1, 1, w - 1, h - 1, r - 1, (0.09, 0.11, 0.13, 1.0), P["warn"], 2.0)
            cx, cy = w / 2.0, h / 2.0
            for yy in range(h):
                for xx in range(w):
                    dd = ((xx + 0.5 - cx) ** 2 + (yy + 0.5 - cy) ** 2) ** 0.5
                    if xx + 0.5 <= cx and dd <= r - 3.0:
                        im.blend(xx, yy, (P["warn"][0], P["warn"][1], P["warn"][2], P["warn"][3] * min(1.0, r - 3.0 - dd + 0.5)))
        elif kind == "dot_locked":
            im.rounded_rect(w // 2 - 4, h // 2 - 4, w // 2 + 4, h // 2 + 4, 4, (0.22, 0.24, 0.28, 1.0), (0.62, 0.66, 0.72, 1.0), 1.2)
        elif kind == "dot_dim":
            im.rounded_rect(w // 2 - 2, h // 2 - 2, w // 2 + 2, h // 2 + 2, 2, (0.20, 0.23, 0.26, 1.0), None)
        elif kind == "sel":
            im.rounded_rect(1, 1, w - 1, h - 1, r - 1, P["transparent"], P["white"], 2.0)
        elif kind == "ring":
            im.rounded_rect(0, 0, w, h, r, P["transparent"], (0.25, 0.28, 0.33, 1.0), 1.5)
        elif kind == "ok":
            im.line(3, 8.5, 6.5, 12, P["ok"], 2.0); im.line(6.5, 12, 13, 4, P["ok"], 2.0)
        elif kind == "no":
            im.line(4, 4, 12, 12, P["danger"], 2.0); im.line(12, 4, 4, 12, P["danger"], 2.0)
        else:                                          # flat_<colour>: stretched solid fills (bars, pips, panels)
            col = {"flat_track": (0.20, 0.23, 0.27, 1.0), "flat_accent": P["accent"], "flat_ok": P["ok"],
                   "flat_ground": (0.094, 0.11, 0.13, 1.0), "flat_warnbg": (0.235, 0.17, 0.063, 1.0), "flat_warn": P["warn"],
                   "flat_border": P["card_border"]}[kind]
            return canvas(w, h, col)
        return im
    if name.startswith("tgl_"):                        # On / Off switch of Action Bar Settings (40x20): track + knob
        kind, state = name[4:].rsplit("_", 1)
        on = kind == "on"
        im = canvas(w, h)
        track = (P["accent_pressed"] if state == "pressed" else P["accent"]) if on else (P["secondary_pressed"] if state == "pressed" else P["secondary"])
        im.rounded_rect(0, 0, w, h, h / 2.0, track, P["accent"] if on else P["secondary_border"], 1.0)
        kx = w - h + 2 if on else 2
        im.rounded_rect(kx, 2, kx + h - 4, h - 2, (h - 4) / 2.0, P["white"] if on else P["text_dim"], None)
        return im
    if name.startswith("hb_"):                         # 16x16 strip buttons of the action bar: an 11 px glyph at (3, 3)
        # 2026-10-22 (owner, images 35 / 36): the same glyph size and stroke as the frame's 11 px controls above them
        # (glyph_icon), so the two rows read as one group; the glyph column lines up with the frame control over it
        kind, state = name[3:].rsplit("_", 1)
        c = P["text_dim"] if state == "normal" else P["text"]
        g = Img(11, 11, P["transparent"])
        if kind == "prev":
            g.line(7, 1.5, 3.5, 5.5, c, 1.6); g.line(3.5, 5.5, 7, 9.5, c, 1.6)
        elif kind == "next":
            g.line(4, 1.5, 7.5, 5.5, c, 1.6); g.line(7.5, 5.5, 4, 9.5, c, 1.6)
        elif kind in ("lock", "unlock"):
            g.rounded_rect(1, 5, 10, 10.5, 1.5, c if kind == "lock" else P["transparent"], c, 1.3)
            g.rounded_rect(3, 0.5, 8, 7, 2.5, P["transparent"], c, 1.3)
            if kind == "unlock":
                fill(g, P["transparent"], 6, 3, 9, 5)
        elif kind == "bars":
            for i in range(3):
                g.line(1, 2 + i * 3.5, 10, 2 + i * 3.5, c, 1.4)
        elif kind == "size":
            g.rounded_rect(0.5, 0.5, 10.5, 10.5, 2, P["transparent"], c, 1.2)
            g.line(3, 8, 8, 3, c, 1.3); g.line(5, 3, 8, 3, c, 1.3); g.line(8, 3, 8, 6, c, 1.3)
        elif kind in ("bind", "bindon"):                # a key cap; filled accent while bind mode is on
            on = kind == "bindon"
            g.rounded_rect(0.5, 1.5, 10.5, 9.5, 2, P["accent"] if on else P["transparent"], P["accent"] if on else c, 1.3)
            k = P["white"] if on else c
            g.line(3, 4.5, 8, 4.5, k, 1.2); g.line(3, 6.8, 8, 6.8, k, 1.2)
        elif kind == "gear":                             # settings cog: filled ring with 8 square teeth and a hole
            import math as _m
            for i in range(8):
                ang = i * _m.pi / 4.0
                g.line(5.5 + _m.cos(ang) * 3.0, 5.5 + _m.sin(ang) * 3.0, 5.5 + _m.cos(ang) * 4.6, 5.5 + _m.sin(ang) * 4.6, c, 2.0)
            g.rounded_rect(2, 2, 9, 9, 3.5, c, None)
            for yy in range(11):
                for xx in range(11):
                    if (xx + 0.5 - 5.5) ** 2 + (yy + 0.5 - 5.5) ** 2 < 2.3:
                        g.px[yy * 11 + xx] = [0.0, 0.0, 0.0, 0.0]
        elif kind in ("soundon", "soundoff"):           # speaker, with waves (on) or a cross (off)
            g.fill_rect(0, 4, 2, 7, c)
            g.line(2, 4, 5, 1.5, c, 1.3); g.line(5, 1.5, 5, 9.5, c, 1.3); g.line(5, 9.5, 2, 7, c, 1.3)
            if kind == "soundon":
                g.line(7, 3.5, 8, 5.5, c, 1.1); g.line(8, 5.5, 7, 7.5, c, 1.1)
                g.line(8.5, 2, 10, 5.5, c, 1.1); g.line(10, 5.5, 8.5, 9, c, 1.1)
            else:
                g.line(7, 3.5, 10.5, 7.5, P["danger"], 1.3); g.line(10.5, 3.5, 7, 7.5, P["danger"], 1.3)
        im = canvas(w, h)
        paste(im, g, 3, 3)
        return im
    if name.startswith("menubar"):
        bar = Img(8 + 4 + 8, h, P["transparent"])
        bar.rounded_rect(0, 0, bar.w, h, RADIUS_WINDOW, (P["bar_bg"][0], P["bar_bg"][1], P["bar_bg"][2], 0.92), P["window_border"], 1.0)
        x = {"menubar_l": 0, "menubar_m": 8, "menubar_r": 12}[name]
        im = canvas(w, h); paste(im, bar.crop(x, 0, w, h), 0, 0); return im
    if name == "compass_face":
        im = canvas(w, h)
        cy = h // 2
        for x in range(0, w, 16):           # ticks: long every 64 px (the cardinal points), short in between
            major = x % 64 == 32
            tall = 10 if major else 4
            im.line(x + 0.5, cy - tall, x + 0.5, cy + tall, P["text_muted"] if not major else P["text_dim"], 1.2)
        try:
            from PIL import Image, ImageDraw, ImageFont
            pim = Image.new("RGBA", (w, h), (0, 0, 0, 0))
            d = ImageDraw.Draw(pim)
            f = ImageFont.truetype(FONT_FILES["bold"], int(h * 0.46))
            for i, ch in enumerate("NESW"):
                tw = d.textlength(ch, font=f)
                col = tuple(int(round(v * 255)) for v in (P["accent"] if ch == "N" else P["text"]))
                d.text((32 + i * 64 - tw / 2.0, h * 0.02), ch, font=f, fill=col)
            letters = pil_to_img(pim)
            for i in range(w * h):
                if letters.px[i][3] > 0:
                    im.blend(i % w, i // w, tuple(letters.px[i]))
        except ImportError:
            pass
        return im
    if name == "compass_lid":
        im = canvas(w, h)
        fade = 28
        for y in range(h):
            for x in range(w):
                d = min(x, w - 1 - x)
                if d < fade:
                    a = (1.0 - d / float(fade)) * 0.9
                    im.px[y * w + x] = [glass[0], glass[1], glass[2], a]
        im.line(w / 2.0, 2, w / 2.0, 9, P["accent"], 2.0)
        im.line(w / 2.0, h - 9, w / 2.0, h - 2, P["accent"], 2.0)
        return im
    if path.startswith("gui/dfui/progressbar/small/"):
        if name == "track":
            im = canvas(w, h)
            im.rounded_rect(0, 0, w, h, 3, (0.42, 0.42, 0.42, 1.0), (0.18, 0.18, 0.18, 1.0), 1.0)   # tinted by the bar colour at 50 %
            return im
        im = canvas(w, h)                         # fill: white, tinted by the bar colour
        im.rounded_rect(0, 0, w, h, 1, P["white"], None)
        return im
    if path.startswith("gui/dfui/progressbar/large/"):
        track = Img(8 + 64 + 8, 16, P["transparent"])
        track.rounded_rect(0, 0, track.w, 16, 5, (P["input_bg"][0], P["input_bg"][1], P["input_bg"][2], 0.9), P["window_border"], 1.0)
        if name == "foreground":
            im = canvas(w, h)
            fill(im, P["white"], 0, 3, w, h - 3)
            return im
        x = {"background_left": 0, "background_middle": 8, "background_right": 72}[name]
        im = canvas(w, h); paste(im, track.crop(x, 0, w, h), 0, 0); return im
    raise KeyError("no HUD painter for " + path)


def build(refs):
    out = {}
    # border sets first (grouped by directory)
    groups = {}
    for path, r in refs.items():
        if r["roles"]:
            groups.setdefault(path.rsplit("/", 1)[0], []).append((path, r))
    for gname, group in groups.items():
        out.update(frame_set(group, refs))
    out.update(button_matrix(refs))
    out.update(tab_pieces(refs))
    for path, r in refs.items():
        if path not in out:
            out[path] = paint(path, r, refs)
    for path, r in refs.items():
        im = out[path]
        assert im.w >= r["w"] and im.h >= r["h"] and im.w % 4 == 0 and im.h % 4 == 0, (path, im.w, im.h, r)
        clamp_padding(im, r["w"], r["h"])
    return out


def clamp_padding(im, w, h):
    """Fill the up4 padding outside the declared w x h rect with the last declared column / row (edge clamp).
    The game tiles 9-slice edges (button matrix 5x5 in an 8x8 file, frame / tab pieces) from the declared sub-rect;
    with transparent padding every tile seam blended into alpha 0 (bilinear at the sub-rect edge, scaled UI, DXT
    blocks), which drew a dashed / perforated line along every button and frame border. The 1.0 originals are
    DXT1 files filled edge to edge; clamping gives the same seamless tiling without changing the declared art."""
    if w <= 0 or h <= 0 or (w >= im.w and h >= im.h):
        return
    for y in range(h):
        src = im.px[y * im.w + w - 1]
        for x in range(w, im.w):
            im.px[y * im.w + x] = list(src)
    for y in range(h, im.h):
        for x in range(im.w):
            im.px[y * im.w + x] = list(im.px[(h - 1) * im.w + x])


# ---- brand: "Darkfall Infinite" wordmark / mark / tagline (PIL + the Windows Segoe UI fonts; skipped without PIL) ------
BRAND = {   # path -> (w, h, kind)
    "gui/dfui/brand/wordmark_512.dds": (512, 128, "wordmark"),
    "gui/dfui/brand/wordmark_256.dds": (256, 64, "wordmark"),
    "gui/dfui/brand/mark_64.dds": (64, 64, "mark"),
    "gui/dfui/brand/mark_32.dds": (32, 32, "mark"),
    "gui/dfui/brand/tagline_512.dds": (512, 32, "tagline"),
}
TAGLINE = "Darkfall is Now Forever"
FONT_FILES = {"bold": "C:/Windows/Fonts/segoeuib.ttf", "semibold": "C:/Windows/Fonts/seguisb.ttf",
              "light": "C:/Windows/Fonts/segoeuil.ttf", "regular": "C:/Windows/Fonts/segoeui.ttf"}


def pil_to_img(pim):
    im = Img(pim.width, pim.height)
    for i, (r, g, b, a) in enumerate(pim.convert("RGBA").getdata()):
        im.px[i] = [r / 255.0, g / 255.0, b / 255.0, a / 255.0]
    return im


def brand_textures():
    try:
        from PIL import Image, ImageDraw, ImageFont
    except ImportError:
        print("PIL not available: brand textures skipped")
        return {}

    def c255(c):
        return tuple(int(round(v * 255)) for v in c)
    out = {}
    for path, (w, h, kind) in BRAND.items():
        pim = Image.new("RGBA", (w, h), (0, 0, 0, 0))
        d = ImageDraw.Draw(pim)
        if kind == "wordmark":
            big = ImageFont.truetype(FONT_FILES["bold"], int(h * 0.56))
            small = ImageFont.truetype(FONT_FILES["semibold"], int(h * 0.25))
            t1, t2 = "DARKFALL", "INFINITE"
            sp1, sp2 = h * 0.03, h * 0.11

            def width(txt, font, sp):
                return sum(d.textlength(ch, font=font) for ch in txt) + sp * (len(txt) - 1)
            w1, w2 = width(t1, big, sp1), width(t2, small, sp2)
            x = (w - w1) / 2.0; y1 = int(h * 0.0)
            for ch in t1:
                d.text((x, y1), ch, font=big, fill=c255(P["text"])); x += d.textlength(ch, font=big) + sp1
            x = (w - w2) / 2.0; y2 = int(h * 0.64)
            for ch in t2:
                d.text((x, y2), ch, font=small, fill=c255(P["accent"])); x += d.textlength(ch, font=small) + sp2
            ry = y2 + int(h * 0.17)
            lw = max(1, h // 64)
            d.line([(w * 0.14, ry), ((w - w2) / 2.0 - h * 0.12, ry)], fill=c255(P["card_border"]), width=lw)
            d.line([((w + w2) / 2.0 + h * 0.12, ry), (w * 0.86, ry)], fill=c255(P["card_border"]), width=lw)
        elif kind == "mark":
            d.rounded_rectangle([0, 0, w - 1, h - 1], radius=max(3, w // 8), fill=c255(P["bar_bg"]), outline=c255(P["window_border"]))
            f = ImageFont.truetype(FONT_FILES["bold"], int(h * 0.64))
            tw = d.textlength("D", font=f)
            d.text(((w - tw) / 2.0 - w * 0.08, h * 0.06), "D", font=f, fill=c255(P["text"]))
            fi = ImageFont.truetype(FONT_FILES["bold"], int(h * 0.44))
            d.text((w * 0.44, h * 0.38), u"\u221e", font=fi, fill=c255(P["accent"]))
        else:
            f = ImageFont.truetype(FONT_FILES["regular"], int(h * 0.56))
            tw = d.textlength(TAGLINE, font=f)
            d.text(((w - tw) / 2.0, h * 0.12), TAGLINE, font=f, fill=c255(P["text_dim"]))
        out[path] = pil_to_img(pim)
    return out


# ---- 3. outputs ---------------------------------------------------------------------------------------------------------
def write_java(refs):
    names = sorted(refs)
    L = ["// GENERATED by Source/tools/ui_skin.py - palette, font and texture table of the UI overhaul (Source/notes/ui_overhaul.md).",
         "// Art: data/dev/dfdata/texture/dds/gui/dfui/ (DXT5). Re-theme: edit the script, rerun it, then build_ui.sh.",
         "import spenefett.util.SFColorRGBA;",
         "",
         "public final class DfUiTheme {",
         "    private DfUiTheme() {}",
         "    public static final String GAME_NAME = %s;" % A.java_str(GAME_NAME),
         "    public static final String GAME_NAME_UPPER = %s;" % A.java_str(GAME_NAME.upper()),
         "    public static final String FONT = %s;" % A.java_str(FONT),
         "    public static final String PREFIX = \"gui/dfui/\";",
         "    /** the game's font request (family, size, weight) mapped onto the theme font; sizes grow a step so the UI is readable. */",
         "    public static dhe font(String family, int size, int weight) {",
         "        int s = size <= 7 ? 8 : size <= 9 ? size + 1 : size <= 11 ? 12 : size <= 14 ? 15 : 20;",
         "        int w = weight >= 800 ? 700 : weight;",
         "        return new dhe(FONT, s, w, false);",
         "    }",
         "    public static dhe font(int size, int weight) { return new dhe(FONT, size, weight, false); }",
         "    /** colour shift for text shadows (aht): multiplied onto the text colour. */",
         "    public static final SFColorRGBA TEXT_SHADOW_SHIFT = new SFColorRGBA(0.15f, 0.15f, 0.15f, 1.0f);",
         "    public static final SFColorRGBA TINT_DISABLED = new SFColorRGBA(0.62f, 0.62f, 0.62f, 0.75f);",
         "    public static final SFColorRGBA SELECTION = new SFColorRGBA(1.0f, 1.0f, 1.0f, 0.30f);",
         ]
    for k in sorted(PALETTE):
        c = PALETTE[k]
        L.append("    public static final SFColorRGBA %s = new SFColorRGBA(%.4ff, %.4ff, %.4ff, %.4ff);" % (k.upper(), c[0], c[1], c[2], c[3]))
    L.append("    /** brand art (rendered by ui_skin.py from the Windows Segoe UI fonts), referenced by later stages */")
    for path, (w, h, kind) in sorted(BRAND.items()):
        n = path.split("/")[-1][:-4].upper()
        L.append("    public static final String BRAND_%s = %s; public static final int BRAND_%s_W = %d, BRAND_%s_H = %d;" % (n, A.java_str(path), n, w, n, h))
    L.append("    public static final String TAGLINE = %s;" % A.java_str(TAGLINE))
    L.append("    /** every gui/dfui texture the override_ui sources reference, with the extent they declare (file is rounded up to x4). */")
    L.append("    public static final String[] TEXTURES = {")
    L.append("        " + ", ".join(A.java_str(n) for n in names))
    L.append("    };")
    L.append("    public static final int[] DECLARED_W = {" + ", ".join(str(refs[n]["w"]) for n in names) + "};")
    L.append("    public static final int[] DECLARED_H = {" + ", ".join(str(refs[n]["h"]) for n in names) + "};")
    L.append("}")
    with open(JAVA_OUT, "w", encoding="utf-8", newline="\n") as f:
        f.write("\n".join(L) + "\n")


def check(refs):
    bad = 0
    for path, r in sorted(refs.items()):
        p = TEX_ROOT + path
        info = A.read_dds_size(p) if os.path.exists(p) else None
        if info is None or info[0] < r["w"] or info[1] < r["h"] or info[2] != b"DXT5" or info[0] % 4 or info[1] % 4:
            print("FAIL:", path, "needs >= %dx%d, file:" % (r["w"], r["h"]), info); bad += 1
    print("check: %d referenced dfui textures, %d bad" % (len(refs), bad))
    return bad


def main():
    global TEX_ROOT, OUT_DIR
    if "--tex-root" in sys.argv:   # write the art into another client's data (e.g. 64bit/Client/data/dev/dfdata/texture/dds/)
        TEX_ROOT = sys.argv[sys.argv.index("--tex-root") + 1].replace("\\", "/").rstrip("/") + "/"
        OUT_DIR = TEX_ROOT + "gui/dfui"
    refs = scan_sources()
    if "--check" in sys.argv:
        return 1 if check(refs) else 0
    tex = build(refs)
    tex.update(brand_textures())
    os.makedirs(OUT_DIR, exist_ok=True)
    for path, im in tex.items():
        full = TEX_ROOT + path
        os.makedirs(os.path.dirname(full), exist_ok=True)
        A.write_dds_dxt5(full, im)
    with open(OUT_DIR + "/manifest.txt", "w", encoding="utf-8") as f:
        f.write("# UI overhaul skin, generated by Source/tools/ui_skin.py. path<TAB>file w<TAB>file h<TAB>declared w<TAB>declared h\n")
        for path in sorted(tex):
            r = refs.get(path, {"w": tex[path].w, "h": tex[path].h})
            f.write("%s\t%d\t%d\t%d\t%d\n" % (path, tex[path].w, tex[path].h, r["w"], r["h"]))
    if "--no-java" not in sys.argv:
        write_java(refs)
    print("wrote %d textures under %s and %s" % (len(tex), OUT_DIR, JAVA_OUT))
    if "--preview" in sys.argv:
        preview(sys.argv[sys.argv.index("--preview") + 1], tex)
    return 1 if check(refs) else 0


def preview(out_png, tex):
    """contact sheet: frame_fixed assembled, a button, tabs, scrollbar, slider, check boxes, icons."""
    refs = scan_sources()
    def get(p):
        path = "gui/dfui/" + p + ".dds"
        im = tex.get(path)
        if im is None:
            return None
        r = refs[path]
        return im.crop(0, 0, r["w"], r["h"])
    sheet = Img(520, 300, (0.07, 0.07, 0.08, 1.0))
    def put(im, x, y):
        if im is not None:
            for yy in range(im.h):
                for xx in range(im.w):
                    sheet.blend(x + xx, y + yy, tuple(im.get(xx, yy)))
    def nine(prefix, names, w, h):
        tl, stl, t, str_, tr, l, r, bl, sbl, b, sbr, br = [get(prefix + n) for n in names]
        out = Img(w, h)
        def tile(piece, x0, y0, x1, y1):
            for y in range(y0, y1):
                for x in range(x0, x1):
                    if 0 <= x < w and 0 <= y < h:
                        out.px[y * w + x] = list(piece.get((x - x0) % piece.w, (y - y0) % piece.h))
        tile(tl, 0, 0, tl.w, tl.h); tile(stl, tl.w, 0, tl.w + stl.w, tl.h); tile(t, tl.w + stl.w, 0, w - tr.w - str_.w, tl.h)
        tile(str_, w - tr.w - str_.w, 0, w - tr.w, tl.h); tile(tr, w - tr.w, 0, w, tl.h)
        tile(l, 0, tl.h, l.w, h - bl.h); tile(r, w - r.w, tl.h, w, h - br.h)
        tile(bl, 0, h - bl.h, bl.w, h); tile(sbl, bl.w, h - bl.h, bl.w + sbl.w, h); tile(b, bl.w + sbl.w, h - bl.h, w - br.w - sbr.w, h)
        tile(sbr, w - br.w - sbr.w, h - bl.h, w - br.w, h); tile(br, w - br.w, h - br.h, w, h)
        for y in range(tl.h, h - bl.h):
            for x in range(l.w, w - r.w):
                out.px[y * w + x] = list(P["window_bg"])
        return out
    std = ["nw", "nnw", "n", "nne", "ne", "w", "e", "sw", "ssw", "s", "sse", "se"]   # tl stl t str tr l r bl sbl b sbr br
    put(nine("border/frame_fixed/", std, 300, 180), 10, 10)
    put(nine("border/frame_captionless/", std, 150, 60), 330, 10)
    put(get("button/close"), 288, 14); put(get("button/sticky_no"), 273, 14); put(get("button/options"), 258, 14); put(get("button/transparency"), 243, 14)
    # button
    def btn(state, w, h):
        g = lambda p: get("button/matrix/%s_%s" % (p, state))
        out = Img(w, h)
        def tile(piece, x0, y0, x1, y1):
            for y in range(y0, y1):
                for x in range(x0, x1):
                    out.px[y * w + x] = list(piece.get((x - x0) % piece.w, (y - y0) % piece.h))
        tile(g("corner_top_left"), 0, 0, 5, 5); tile(g("edge_top"), 5, 0, w - 5, 5); tile(g("corner_top_right"), w - 5, 0, w, 5)
        tile(g("edge_left"), 0, 5, 5, h - 5); tile(g("middle"), 5, 5, w - 5, h - 5); tile(g("edge_right"), w - 5, 5, w, h - 5)
        tile(g("corner_bottom_left"), 0, h - 5, 5, h); tile(g("edge_bottom"), 5, h - 5, w - 5, h); tile(g("corner_bottom_right"), w - 5, h - 5, w, h)
        return out
    put(btn("normal", 80, 24), 24, 40); put(btn("pressed", 80, 24), 112, 40)
    put(get("button/checkbox/unchecked"), 204, 44); put(get("button/checkbox/checked"), 226, 44)
    # tabs
    def tab(state, w):
        f, s, a = get("tabpanel/tab_button_edge_fore_" + state), get("tabpanel/tab_button_shaft_" + state), get("tabpanel/tab_button_edge_aft_" + state)
        out = Img(w, 32)
        for y in range(32):
            for x in range(w):
                src = f if x < 16 else a if x >= w - 16 else s
                xx = x if x < 16 else x - (w - 16) if x >= w - 16 else (x - 16) % s.w
                out.px[y * w + x] = list(src.get(xx, y))
        return out
    put(tab("hi", 70), 24, 76); put(tab("lo", 70), 96, 76); put(tab("lo", 70), 168, 76)
    strip = get("tabpanel/tab_border_top")
    for x in range(240, 290, 4):
        put(strip, x, 76)
    body = Img(266, 60, P["window_bg"]); put(body, 24, 108)
    put(get("tabpanel/tab_border_left"), 24, 110); put(get("tabpanel/tab_border_bottom_left"), 24, 160)
    # scrollbar + slider
    for i, p in enumerate(["vertical_arrow_north_normal", "vertical_shaft_normal", "vertical_thumb_top_normal", "vertical_thumb_middle_normal", "vertical_thumb_bottom_normal", "vertical_arrow_south_normal"]):
        pass
    put(get("scrollbar/vertical_arrow_north_normal"), 296, 108); put(get("scrollbar/vertical_shaft_normal"), 296, 124)
    put(get("scrollbar/vertical_thumb_top_normal"), 296, 130); put(get("scrollbar/vertical_thumb_middle_normal"), 296, 138); put(get("scrollbar/vertical_thumb_bottom_normal"), 296, 142)
    put(get("scrollbar/vertical_arrow_south_normal"), 296, 188)
    put(get("slider_cap_left"), 330, 110)
    for x in range(338, 420, 8):
        put(get("slider_shaft_normal"), x, 110)
    put(get("slider_cap_right"), 420, 110); put(get("slider_handle"), 370, 110)
    put(get("slider/transparency/shaft"), 440, 100); put(get("slider/transparency/handle"), 438, 120)
    put(get("button/dropdown_normal"), 340, 140); put(get("button/tree_expand_normal"), 360, 140); put(get("button/tree_collapse_bormal"), 380, 140)
    # item counter + hotbar frame corner + narrow frame
    put(nine("border/frame_narrow/", ["nw", "nww", "n", "nee", "ne", "w", "e", "sw", "s", "s", "s", "se"], 160, 60), 24, 200)
    put(nine("border/backpack/", ["corner_top_left", "edge_top", "edge_top", "edge_top", "corner_top_right", "edge_left", "edge_right", "corner_bottom_left", "edge_bottom", "edge_bottom", "edge_bottom", "corner_bottom_right"], 200, 80), 200, 200)
    put(get("button/sticky_yes"), 420, 200); put(get("button/minimize"), 440, 200); put(get("button/restore"), 460, 200); put(get("button/close_pressed"), 480, 200)
    wm = tex.get("gui/dfui/brand/wordmark_256.dds")
    if wm is not None:
        put(wm, 250, 232)
    mk = tex.get("gui/dfui/brand/mark_32.dds")
    if mk is not None:
        put(mk, 210, 248)
    A.write_png(out_png, sheet, (0.07, 0.07, 0.08))
    print("preview:", out_png)


if __name__ == "__main__":
    sys.exit(main())
