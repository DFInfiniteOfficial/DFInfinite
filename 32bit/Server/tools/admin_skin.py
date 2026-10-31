r"""Generate the /admin window's own skin: flat dark DXT5 textures for the game's GUI toolkit + the Java data class
that references them.  Pure standard library (own rasteriser + DXT5/BC3 encoder).

Output
  data/dev/dfdata/texture/dds/gui/dfadmin/*.dds      the art (new folder; no original file is touched)
  data/dev/dfdata/texture/dds/gui/dfadmin/manifest.txt   name, width, height, role - one line per texture
  Source/override/src/DfAdminSkinData.java           generated constants: texture names, sizes, palette

How the toolkit uses art (spenefett.gui.framework, see admin_menu.md section 10):
  lzk(w, h, "gui/dfadmin/x.dds")      a sprite: sub-rectangle of a DDS under data/dev/dfdata/texture/dds/
  eig(w, h, normal, pressed)          a two-state sprite (buttons, check boxes, scrollbar parts)
  iri(shoulders..., jjs[])            a 9-slice border: corner sprites set the insets, edge sprites tile
  koc(bjl, fvv[], eig[][], stretch)   a button skin: 3x3 grid of eig; hover/disabled are colour tints (aes)
  bsp(lzk, tint)                      a panel background: sprite x colour; with the white "flat" sprite any colour
Textures are DXT5 (what every GUI texture in the data tree is: DDS, no mipmaps, flags 0x81007), sizes are
multiples of 4.  Rounded corners: the toolkit has no vector shapes, so every corner is an anti-aliased bitmap whose
outside is either transparent (the window frame floats over the 3D scene) or the parent's flat colour (cards on the
window, buttons on cards...).  Change PALETTE below and rerun to re-theme; sizes are in SPEC.

Usage: python -I 32bit/Server/tools/admin_skin.py [--check]   (--check: verify files vs. manifest only)
"""
import math, os, struct, sys

import sys, pathlib  # noqa: E401
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi  # noqa: E402
ROOT = dfi.GAME32.as_posix()   # game install root (data, jre, Build)
CLIENT_SRC = dfi.CLIENT32_SRC.as_posix()   # override_ui, override (old Source\override*)
OUT_DIR = ROOT + "/data/dev/dfdata/texture/dds/gui/dfadmin"
SPRITE_PREFIX = "gui/dfadmin/"
JAVA_OUT = CLIENT_SRC + "/override/src/DfAdminSkinData.java"


def rgb(hexstr, a=1.0):
    h = hexstr.lstrip("#")
    return (int(h[0:2], 16) / 255.0, int(h[2:4], 16) / 255.0, int(h[4:6], 16) / 255.0, a)


# ---- palette (edit here to re-theme) ---------------------------------------------------------------------------------
PALETTE = {
    "window_bg":      rgb("1e2126"),   # window body
    "bar_bg":         rgb("272b32"),   # title bar / drawer header
    "rail_bg":        rgb("1a1d22"),   # left tab rail
    "card_bg":        rgb("2a2f37"),
    "card_border":    rgb("3a414b"),
    "window_border":  rgb("4a5260"),
    "input_bg":       rgb("15181c"),
    "input_border":   rgb("434b57"),
    "accent":         rgb("3b82f6"),   # primary buttons, active tab, focus
    "accent_pressed": rgb("2563eb"),
    "accent_dim":     rgb("1f3a66"),   # active tab pill fill
    "secondary":      rgb("3a414b"),   # neutral buttons
    "secondary_pressed": rgb("2f3540"),
    "secondary_border": rgb("4b5563"),
    "text":           rgb("e8ecf1"),
    "text_dim":       rgb("9aa4b1"),
    "text_muted":     rgb("6b7483"),
    "danger":         rgb("ef4444"),
    "warn":           rgb("f59e0b"),
    "ok":             rgb("22c55e"),
    "scroll_track":   rgb("23272e"),
    "scroll_thumb":   rgb("4b5563"),
    "scroll_thumb_pressed": rgb("64708a"),
    "transparent":    (0.0, 0.0, 0.0, 0.0),
}

CORNER_RADIUS_WINDOW = 10
CORNER_RADIUS_CARD = 8
CORNER_RADIUS_BUTTON = 6
CORNER_RADIUS_INPUT = 5
TITLE_BAR_H = 48
WINDOW_EDGE = 12


# ---- tiny rasteriser --------------------------------------------------------------------------------------------------
class Img:
    def __init__(self, w, h, fill=(0.0, 0.0, 0.0, 0.0)):
        self.w, self.h = w, h
        self.px = [list(fill) for _ in range(w * h)]

    def get(self, x, y):
        return self.px[y * self.w + x]

    def blend(self, x, y, c):
        """source-over composite c onto pixel (x, y)."""
        if not (0 <= x < self.w and 0 <= y < self.h):
            return
        d = self.px[y * self.w + x]
        sa = c[3]
        if sa <= 0:
            return
        da = d[3]
        oa = sa + da * (1 - sa)
        if oa <= 0:
            self.px[y * self.w + x] = [0.0, 0.0, 0.0, 0.0]
            return
        r = (c[0] * sa + d[0] * da * (1 - sa)) / oa
        g = (c[1] * sa + d[1] * da * (1 - sa)) / oa
        b = (c[2] * sa + d[2] * da * (1 - sa)) / oa
        self.px[y * self.w + x] = [r, g, b, oa]

    def fill_rect(self, x0, y0, x1, y1, c):
        for y in range(max(0, y0), min(self.h, y1)):
            for x in range(max(0, x0), min(self.w, x1)):
                self.blend(x, y, c)

    def rounded_rect(self, x0, y0, x1, y1, radius, fill, border=None, border_w=1.0, corners=(True, True, True, True)):
        """anti-aliased rounded rectangle [x0,x1)x[y0,y1) with optional inner border. corners = (tl, tr, br, bl)."""
        cx0, cy0, cx1, cy1 = x0, y0, x1, y1
        for y in range(max(0, int(y0) - 1), min(self.h, int(-(-y1 // 1)) + 1)):          # fractional edges allowed
            for x in range(max(0, int(x0) - 1), min(self.w, int(-(-x1 // 1)) + 1)):
                px, py = x + 0.5, y + 0.5
                d = _sd_round_rect(px, py, cx0, cy0, cx1, cy1, radius, corners)
                cov = _clamp(0.5 - d)
                if cov <= 0:
                    continue
                if border is not None:
                    inner = _clamp(0.5 - (d + border_w))
                    if inner < 1.0:
                        # border part: cov - inner over fill
                        if inner > 0:
                            self.blend(x, y, (fill[0], fill[1], fill[2], fill[3] * inner))
                        self.blend(x, y, (border[0], border[1], border[2], border[3] * (cov - inner)))
                        continue
                self.blend(x, y, (fill[0], fill[1], fill[2], fill[3] * cov))

    def line(self, x0, y0, x1, y1, c, width=1.5):
        """anti-aliased segment."""
        minx, maxx = int(min(x0, x1) - width - 1), int(max(x0, x1) + width + 2)
        miny, maxy = int(min(y0, y1) - width - 1), int(max(y0, y1) + width + 2)
        for y in range(max(0, miny), min(self.h, maxy)):
            for x in range(max(0, minx), min(self.w, maxx)):
                d = _sd_segment(x + 0.5, y + 0.5, x0, y0, x1, y1) - width / 2.0
                cov = _clamp(0.5 - d)
                if cov > 0:
                    self.blend(x, y, (c[0], c[1], c[2], c[3] * cov))

    def crop(self, x, y, w, h):
        o = Img(w, h)
        for yy in range(h):
            for xx in range(w):
                o.px[yy * w + xx] = list(self.px[(y + yy) * self.w + (x + xx)])
        return o


def _clamp(v):
    return 0.0 if v < 0 else 1.0 if v > 1 else v


def _sd_round_rect(px, py, x0, y0, x1, y1, r, corners):
    # signed distance to a rounded rectangle; corners that are not rounded use the sharp box distance
    cx, cy = (x0 + x1) / 2.0, (y0 + y1) / 2.0
    hw, hh = (x1 - x0) / 2.0, (y1 - y0) / 2.0
    qx, qy = px - cx, py - cy
    left, top = qx < 0, qy < 0
    idx = 0 if (left and top) else 1 if (not left and top) else 2 if (not left and not top) else 3
    rr = r if corners[idx] else 0.0
    ax, ay = abs(qx) - hw + rr, abs(qy) - hh + rr
    outside = math.hypot(max(ax, 0.0), max(ay, 0.0))
    inside = min(max(ax, ay), 0.0)
    return outside + inside - rr


def _sd_segment(px, py, ax, ay, bx, by):
    vx, vy = bx - ax, by - ay
    wx, wy = px - ax, py - ay
    l2 = vx * vx + vy * vy
    t = 0.0 if l2 == 0 else _clamp((wx * vx + wy * vy) / l2)
    return math.hypot(wx - t * vx, wy - t * vy)


# ---- DXT5 (BC3) encoder -------------------------------------------------------------------------------------------------
def _to565(r, g, b):
    return (int(round(r * 31)) << 11) | (int(round(g * 63)) << 5) | int(round(b * 31))


def _from565(c):
    return (((c >> 11) & 31) / 31.0, ((c >> 5) & 63) / 63.0, (c & 31) / 31.0)


def _encode_block(pixels):
    """pixels: 16 (r,g,b,a) floats, row-major. Returns 16 bytes of BC3."""
    alphas = [p[3] for p in pixels]
    a_max, a_min = max(alphas), min(alphas)
    a0, a1 = int(round(a_max * 255)), int(round(a_min * 255))
    if a0 == a1:
        aidx = [0] * 16
    else:
        # 8-level mode: a0 > a1; levels: a0, a1, then 6 interpolations
        levels = [a0, a1] + [((7 - i) * a0 + i * a1) // 7 for i in range(1, 7)]
        aidx = []
        for a in alphas:
            av = int(round(a * 255))
            best = min(range(8), key=lambda k: abs(levels[k] - av))
            aidx.append(best)
    abits = 0
    for i, v in enumerate(aidx):
        abits |= (v & 7) << (3 * i)
    alpha_block = struct.pack("<BB", a0, a1) + abits.to_bytes(6, "little")

    # colour: ignore fully transparent pixels when choosing endpoints
    opaque = [p for p in pixels if p[3] > 0.02] or pixels
    lum = lambda p: 0.299 * p[0] + 0.587 * p[1] + 0.114 * p[2]
    cmax = max(opaque, key=lum)
    cmin = min(opaque, key=lum)
    c0, c1 = _to565(*cmax[:3]), _to565(*cmin[:3])
    if c0 < c1:
        c0, c1 = c1, c0
    e0, e1 = _from565(c0), _from565(c1)
    if c0 == c1:
        pal = [e0, e0, e0, e0]
    else:
        pal = [e0, e1, tuple((2 * e0[k] + e1[k]) / 3 for k in range(3)), tuple((e0[k] + 2 * e1[k]) / 3 for k in range(3))]
    cbits = 0
    for i, p in enumerate(pixels):
        best = min(range(4), key=lambda k: sum((pal[k][j] - p[j]) ** 2 for j in range(3)))
        cbits |= best << (2 * i)
    return alpha_block + struct.pack("<HHI", c0, c1, cbits)


def write_dds_dxt5(path, img):
    assert img.w % 4 == 0 and img.h % 4 == 0, (path, img.w, img.h)
    blocks = []
    for by in range(0, img.h, 4):
        for bx in range(0, img.w, 4):
            pix = [tuple(img.get(bx + x, by + y)) for y in range(4) for x in range(4)]
            blocks.append(_encode_block(pix))
    data = b"".join(blocks)
    # header like the game's own GUI textures: DDSD_CAPS|HEIGHT|WIDTH|PIXELFORMAT|LINEARSIZE, no mipmaps, DXT5
    header = b"DDS " + struct.pack("<7I", 124, 0x81007, img.h, img.w, len(data), 0, 0) + b"\0" * 44
    header += struct.pack("<4I", 32, 0x4, 0, 0) + b"DXT5"[0:0] + struct.pack("<4I", 0, 0, 0, 0)
    # fix: fourcc goes at offset 84; rebuild the pixel format explicitly
    pf = struct.pack("<II4sIIIII", 32, 0x4, b"DXT5", 0, 0, 0, 0, 0)
    header = b"DDS " + struct.pack("<7I", 124, 0x81007, img.h, img.w, len(data), 0, 0) + b"\0" * 44 + pf + struct.pack("<5I", 0x1000, 0, 0, 0, 0)
    assert len(header) == 128
    with open(path, "wb") as f:
        f.write(header + data)


def read_dds_size(path):
    with open(path, "rb") as f:
        b = f.read(128)
    if b[:4] != b"DDS ":
        return None
    size, flags, h, w = struct.unpack("<4I", b[4:20])
    return w, h, b[84:88]


# ---- element painters ---------------------------------------------------------------------------------------------------
def rounded_box(w, h, radius, fill, border, outside, border_w=1.0, corners=(True, True, True, True)):
    im = Img(w, h, outside)
    im.rounded_rect(0, 0, w, h, radius, fill, border, border_w, corners)
    return im


def nine_slice(im, corner, edge):
    """cut a (corner+edge*k+corner)-sized element into 9 pieces: dict piece -> Img"""
    w, h = im.w, im.h
    mx, my = (w - edge) // 2, (h - edge) // 2
    return {
        "tl": im.crop(0, 0, corner, corner), "t": im.crop(mx, 0, edge, corner), "tr": im.crop(w - corner, 0, corner, corner),
        "l": im.crop(0, my, corner, edge), "m": im.crop(mx, my, edge, edge), "r": im.crop(w - corner, my, corner, edge),
        "bl": im.crop(0, h - corner, corner, corner), "b": im.crop(mx, h - corner, edge, corner), "br": im.crop(w - corner, h - corner, corner, corner),
    }


def check_mark(im, c):
    w, h = im.w, im.h
    im.line(w * 0.25, h * 0.52, w * 0.43, h * 0.70, c, 2.2)
    im.line(w * 0.43, h * 0.70, w * 0.76, h * 0.32, c, 2.2)


def cross(im, c, inset=5.0, width=1.8):
    w, h = im.w, im.h
    im.line(inset, inset, w - inset, h - inset, c, width)
    im.line(w - inset, inset, inset, h - inset, c, width)


def chevron(im, c, direction, width=1.8):
    w, h = im.w, im.h
    if direction == "up":
        im.line(w * 0.25, h * 0.62, w * 0.5, h * 0.38, c, width); im.line(w * 0.5, h * 0.38, w * 0.75, h * 0.62, c, width)
    elif direction == "down":
        im.line(w * 0.25, h * 0.38, w * 0.5, h * 0.62, c, width); im.line(w * 0.5, h * 0.62, w * 0.75, h * 0.38, c, width)
    elif direction == "left":
        im.line(w * 0.62, h * 0.25, w * 0.38, h * 0.5, c, width); im.line(w * 0.38, h * 0.5, w * 0.62, h * 0.75, c, width)
    else:
        im.line(w * 0.38, h * 0.25, w * 0.62, h * 0.5, c, width); im.line(w * 0.62, h * 0.5, w * 0.38, h * 0.75, c, width)


def magnifier(im, c):
    w, h = im.w, im.h
    # circle as a rounded rect with radius = half size, border only
    im.rounded_rect(int(w * 0.18), int(h * 0.18), int(w * 0.66), int(h * 0.66), w * 0.24, (0, 0, 0, 0), c, 1.8)
    im.line(w * 0.62, h * 0.62, w * 0.84, h * 0.84, c, 2.0)


# ---- the skin spec: every texture, built from the palette ---------------------------------------------------------------
def build_textures():
    P = PALETTE
    tex = {}   # name -> (Img, role)

    def add(name, img, role):
        assert img.w % 4 == 0 and img.h % 4 == 0, (name, img.w, img.h)
        tex[name] = (img, role)

    # flat white sprite: any colour via bsp tint
    add("flat", Img(4, 4, (1.0, 1.0, 1.0, 1.0)), "white sprite, tinted by bsp(colour) for every flat fill")
    add("overlay", Img(4, 4, (1.0, 1.0, 1.0, 0.08)), "edit-box focus overlay (8 % white)")
    add("caret", Img(4, 16, P["accent"]), "edit-box caret")
    add("selection", Img(4, 4, (P["accent"][0], P["accent"][1], P["accent"][2], 0.45)), "edit-box selection")

    # window frame: 9-slice with a 48 px title bar in the top sections, 12 px edges, transparent outside
    E, T, R = WINDOW_EDGE, TITLE_BAR_H, CORNER_RADIUS_WINDOW
    W, H = 96, 160
    fr = Img(W, H, P["transparent"])
    fr.rounded_rect(0, 0, W, H, R, P["window_bg"], P["window_border"], 1.0)
    # title bar fill (top R..T) + separator line at the bar's bottom
    fr.rounded_rect(1, 1, W - 1, T, R - 1, P["bar_bg"], None, corners=(True, True, False, False))
    fr.fill_rect(1, T - 1, W - 1, T, P["card_border"])
    add("win_tl", fr.crop(0, 0, E, T), "window frame corner top-left (12x48: title bar is part of the frame, drag = move)")
    add("win_t", fr.crop(W // 2 - 2, 0, 4, T), "window frame top edge / title bar fill")
    add("win_tr", fr.crop(W - E, 0, E, T), "window frame corner top-right")
    add("win_l", fr.crop(0, H // 2 - 2, E, 4), "window frame left edge")
    add("win_r", fr.crop(W - E, H // 2 - 2, E, 4), "window frame right edge")
    add("win_bl", fr.crop(0, H - E, E, E), "window frame corner bottom-left")
    add("win_b", fr.crop(W // 2 - 2, H - E, 4, E), "window frame bottom edge")
    add("win_br", fr.crop(W - E, H - E, E, E), "window frame corner bottom-right")

    # buttons: 3x3 koc skins; each style is drawn on the colour of the surface it sits on
    styles = {
        "primary_card":   (P["accent"], P["accent"], P["accent_pressed"], P["accent_pressed"], P["card_bg"]),
        "primary_win":    (P["accent"], P["accent"], P["accent_pressed"], P["accent_pressed"], P["window_bg"]),
        "secondary_card": (P["secondary"], P["secondary_border"], P["secondary_pressed"], P["secondary_border"], P["card_bg"]),
        "secondary_win":  (P["secondary"], P["secondary_border"], P["secondary_pressed"], P["secondary_border"], P["window_bg"]),
        "secondary_bar":  (P["secondary"], P["secondary_border"], P["secondary_pressed"], P["secondary_border"], P["bar_bg"]),
        "nav_rail":       (P["rail_bg"], P["rail_bg"], P["card_bg"], P["card_border"], P["rail_bg"]),
        "navactive_rail": (P["accent_dim"], P["accent"], P["accent_dim"], P["accent"], P["rail_bg"]),
        "danger_card":    (P["danger"], P["danger"], rgb("b91c1c"), rgb("b91c1c"), P["card_bg"]),
    }
    for sname, (fill, border, pfill, pborder, outside) in styles.items():
        for state, f, b in (("normal", fill, border), ("pressed", pfill, pborder)):
            el = rounded_box(32, 32, CORNER_RADIUS_BUTTON, f, b, outside)
            for piece, im in nine_slice(el, 8, 8).items():
                add("btn_%s_%s_%s" % (sname, state, piece), im, "button %s %s piece %s" % (sname, state, piece))

    # check box 20x20 on card
    for state, fill, border in (("normal", P["input_bg"], P["input_border"]), ("pressed", P["accent_dim"], P["accent"])):
        add("chk_off_" + state, rounded_box(20, 20, 4, fill, border, P["card_bg"]), "check box unchecked " + state)
        on = rounded_box(20, 20, 4, P["accent"] if state == "normal" else P["accent_pressed"], P["accent"], P["card_bg"])
        check_mark(on, P["text"])
        add("chk_on_" + state, on, "check box checked " + state)

    # edit box borders (1 px, rounded 5) on card and on title bar; 8x8 corners, 4 px edges
    for ctx, outside in (("card", P["card_bg"]), ("bar", P["bar_bg"]), ("win", P["window_bg"])):
        el = rounded_box(32, 32, CORNER_RADIUS_INPUT, P["input_bg"], P["input_border"], outside)
        for piece, im in nine_slice(el, 8, 8).items():
            if piece == "m":
                continue
            add("edit_%s_%s" % (ctx, piece), im, "edit box border on %s, piece %s" % (ctx, piece))

    # card border (1 px, rounded 8) on the window background; the card fill is a tinted flat sprite
    el = rounded_box(40, 40, CORNER_RADIUS_CARD, P["card_bg"], P["card_border"], P["window_bg"])
    for piece, im in nine_slice(el, 8, 8).items():
        if piece == "m":
            continue
        add("card_" + piece, im, "command card border piece " + piece)
    # highlighted card (quick actions) uses the accent border
    el = rounded_box(40, 40, CORNER_RADIUS_CARD, P["card_bg"], P["accent_dim"], P["window_bg"])
    for piece, im in nine_slice(el, 8, 8).items():
        if piece == "m":
            continue
        add("cardhi_" + piece, im, "quick-action card border piece " + piece)

    # viewport border on window background (content list, log drawer)
    el = rounded_box(32, 32, CORNER_RADIUS_INPUT, P["window_bg"], P["card_border"], P["window_bg"])
    for piece, im in nine_slice(el, 8, 8).items():
        if piece == "m":
            continue
        add("vp_" + piece, im, "viewport border piece " + piece)

    # scrollbar (vertical and horizontal), 16 px wide
    for state, tc in (("normal", P["scroll_thumb"]), ("pressed", P["scroll_thumb_pressed"])):
        for d in ("up", "down", "left", "right"):
            im = Img(16, 16, P["scroll_track"])
            chevron(im, P["text_dim"] if state == "normal" else P["text"], d, 1.6)
            add("sb_arrow_%s_%s" % (d, state), im, "scrollbar arrow %s %s" % (d, state))
        add("sb_vshaft_" + state, Img(16, 32, P["scroll_track"]), "vertical scrollbar track " + state)
        add("sb_hshaft_" + state, Img(32, 16, P["scroll_track"]), "horizontal scrollbar track " + state)
        th = rounded_box(16, 48, 6, tc, tc, P["scroll_track"])
        add("sb_vthumb_top_" + state, th.crop(0, 0, 16, 8), "vertical thumb top " + state)
        add("sb_vthumb_mid_" + state, th.crop(0, 22, 16, 4), "vertical thumb middle " + state)
        add("sb_vthumb_bottom_" + state, th.crop(0, 40, 16, 8), "vertical thumb bottom " + state)
        th = rounded_box(48, 16, 6, tc, tc, P["scroll_track"])
        add("sb_hthumb_left_" + state, th.crop(0, 0, 8, 16), "horizontal thumb left " + state)
        add("sb_hthumb_mid_" + state, th.crop(22, 0, 4, 16), "horizontal thumb middle " + state)
        add("sb_hthumb_right_" + state, th.crop(40, 0, 8, 16), "horizontal thumb right " + state)
    add("sb_corner", Img(16, 16, P["scroll_track"]), "scrollbar intersection")

    # icons 24x24 (two states) on the title bar / window
    for state, c in (("normal", P["text_dim"]), ("pressed", P["text"])):
        im = rounded_box(24, 24, 6, P["bar_bg"] if state == "normal" else P["danger"], P["bar_bg"] if state == "normal" else P["danger"], P["bar_bg"])
        cross(im, c if state == "normal" else P["text"], 7.0, 1.8)
        add("icon_close_" + state, im, "title bar close button " + state)
        for d in ("up", "down"):
            im = rounded_box(24, 24, 6, P["secondary"], P["secondary_border"], P["window_bg"])
            chevron(im, c, d, 1.8)
            add("icon_%s_%s" % (d, state), im, "drawer %s button %s" % (d, state))
        im = Img(24, 24, P["bar_bg"])
        magnifier(im, c)
        add("icon_search_" + state, im, "search icon " + state)
    return tex


def write_java(tex):
    names = sorted(tex)
    lines = ["// GENERATED by Source/tools/admin_skin.py - texture names, sizes and palette of the /admin window skin.",
             "// Art: data/dev/dfdata/texture/dds/gui/dfadmin/*.dds (DXT5). Edit the palette in the script, rerun, rebuild.",
             "public final class DfAdminSkinData {",
             "    private DfAdminSkinData() {}",
             "    public static final String PREFIX = %s;" % java_str(SPRITE_PREFIX),
             "    public static final int TITLE_BAR_H = %d;" % TITLE_BAR_H,
             "    public static final int WINDOW_EDGE = %d;" % WINDOW_EDGE,
             "    /** name, width, height for every texture (name + \".dds\" under PREFIX). */",
             "    public static final String[] NAMES = {"]
    lines.append("        " + ", ".join(java_str(n) for n in names))
    lines.append("    };")
    lines.append("    public static final int[] WIDTHS = {" + ", ".join(str(tex[n][0].w) for n in names) + "};")
    lines.append("    public static final int[] HEIGHTS = {" + ", ".join(str(tex[n][0].h) for n in names) + "};")
    lines.append("    /** palette as r, g, b, a floats */")
    for k in sorted(PALETTE):
        c = PALETTE[k]
        lines.append("    public static final float[] %s = {%.4ff, %.4ff, %.4ff, %.4ff};" % (k.upper(), c[0], c[1], c[2], c[3]))
    lines.append("")
    lines.append("    public static int width(String name) { return WIDTHS[index(name)]; }")
    lines.append("    public static int height(String name) { return HEIGHTS[index(name)]; }")
    lines.append("    public static String file(String name) { index(name); return PREFIX + name + \".dds\"; }")
    lines.append("    public static int index(String name) {")
    lines.append("        for (int i = 0; i < NAMES.length; i++) if (NAMES[i].equals(name)) return i;")
    lines.append("        throw new IllegalArgumentException(\"unknown skin texture \" + name);")
    lines.append("    }")
    lines.append("}")
    with open(JAVA_OUT, "w", encoding="utf-8") as f:
        f.write("\n".join(lines) + "\n")


def java_str(s):
    return '"' + s.replace("\\", "\\\\").replace('"', '\\"') + '"'


def check():
    man = OUT_DIR + "/manifest.txt"
    if not os.path.exists(man):
        print("FAIL: no manifest"); return 1
    bad = 0
    n = 0
    for line in open(man, encoding="utf-8"):
        if not line.strip() or line.startswith("#"):
            continue
        name, w, h = line.split("\t")[:3]
        path = OUT_DIR + "/" + name + ".dds"
        info = read_dds_size(path) if os.path.exists(path) else None
        n += 1
        if info is None or info[0] != int(w) or info[1] != int(h) or info[2] != b"DXT5":
            print("FAIL:", name, info); bad += 1
    print("manifest: %d textures checked, %d bad" % (n, bad))
    return 1 if bad else 0


def main():
    if "--check" in sys.argv:
        return check()
    os.makedirs(OUT_DIR, exist_ok=True)
    tex = build_textures()
    for name, (img, role) in tex.items():
        write_dds_dxt5(OUT_DIR + "/" + name + ".dds", img)
    with open(OUT_DIR + "/manifest.txt", "w", encoding="utf-8") as f:
        f.write("# /admin window skin, generated by Source/tools/admin_skin.py. name<TAB>width<TAB>height<TAB>role\n")
        for name in sorted(tex):
            img, role = tex[name]
            f.write("%s\t%d\t%d\t%s\n" % (name, img.w, img.h, role))
    write_java(tex)
    print("wrote %d textures to %s, manifest, and %s" % (len(tex), OUT_DIR, JAVA_OUT))
    return check()


if __name__ == "__main__" and "--preview" not in sys.argv:
    sys.exit(main())


# ---- verification: decode the written DDS files and compose a PNG preview sheet --------------------------------------
def decode_dds_dxt5(path):
    with open(path, "rb") as f:
        b = f.read()
    h, w = struct.unpack("<II", b[12:20])
    img = Img(w, h)
    off = 128
    for by in range(0, h, 4):
        for bx in range(0, w, 4):
            blk = b[off:off + 16]; off += 16
            a0, a1 = blk[0], blk[1]
            abits = int.from_bytes(blk[2:8], "little")
            if a0 > a1:
                lv = [a0, a1] + [((7 - i) * a0 + i * a1) // 7 for i in range(1, 7)]
            else:
                lv = [a0, a1] + [((5 - i) * a0 + i * a1) // 5 for i in range(1, 5)] + [0, 255]
            c0, c1, cbits = struct.unpack("<HHI", blk[8:16])
            e0, e1 = _from565(c0), _from565(c1)
            pal = [e0, e1, tuple((2 * e0[k] + e1[k]) / 3 for k in range(3)), tuple((e0[k] + 2 * e1[k]) / 3 for k in range(3))] if c0 > c1 else [e0, e1, tuple((e0[k] + e1[k]) / 2 for k in range(3)), (0, 0, 0)]
            for i in range(16):
                x, y = bx + i % 4, by + i // 4
                if x < w and y < h:
                    c = pal[(cbits >> (2 * i)) & 3]
                    img.px[y * w + x] = [c[0], c[1], c[2], lv[(abits >> (3 * i)) & 7] / 255.0]
    return img


def write_png(path, img, bg=(0.35, 0.1, 0.4)):
    import zlib
    raw = bytearray()
    for y in range(img.h):
        raw.append(0)
        for x in range(img.w):
            r, g, b, a = img.get(x, y)
            # composite on a magenta-ish checker so transparency is visible in the preview
            k = 0.08 if ((x // 8 + y // 8) % 2) else 0.0
            raw += bytes(int(round(255 * (c * a + (bgc + k) * (1 - a)))) for c, bgc in zip((r, g, b), bg))
    def chunk(t, d):
        return struct.pack(">I", len(d)) + t + d + struct.pack(">I", zlib.crc32(t + d) & 0xffffffff)
    png = b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", img.w, img.h, 8, 2, 0, 0, 0)) + chunk(b"IDAT", zlib.compress(bytes(raw), 9)) + chunk(b"IEND", b"")
    with open(path, "wb") as f:
        f.write(png)


def assemble_nine(get, prefix, w, h, scale=1):
    """compose a 9-slice element of size w x h from pieces prefix_tl.. (edges tiled), like the toolkit does."""
    tl, t, tr, l, m, r, bl, b, br = [get(prefix + p) for p in ("tl", "t", "tr", "l", "m", "r", "bl", "b", "br")]
    out = Img(w, h)
    def put(piece, x0, y0, x1, y1):
        if piece is None:
            return
        for y in range(y0, y1):
            for x in range(x0, x1):
                if 0 <= x < w and 0 <= y < h:
                    out.px[y * w + x] = list(piece.get((x - x0) % piece.w, (y - y0) % piece.h))
    cw, ch = tl.w, tl.h
    bw, bh = br.w, br.h
    put(tl, 0, 0, cw, ch); put(t, cw, 0, w - bw, ch); put(tr, w - bw, 0, w, ch)
    put(l, 0, ch, cw, h - bh); put(m, cw, ch, w - bw, h - bh); put(r, w - bw, ch, w, h - bh)
    put(bl, 0, h - bh, cw, h); put(b, cw, h - bh, w - bw, h); put(br, w - bw, h - bh, w, h)
    return out


def preview(out_png):
    cache = {}
    def get(name):
        p = OUT_DIR + "/" + name + ".dds"
        if not os.path.exists(p):
            return None
        if name not in cache:
            cache[name] = decode_dds_dxt5(p)
        return cache[name]
    sheet = Img(420, 300, (0.0, 0.0, 0.0, 0.0))
    def paste(im, x, y):
        for yy in range(im.h):
            for xx in range(im.w):
                sheet.blend(x + xx, y + yy, tuple(im.get(xx, yy)))
    win = assemble_nine(get, "win_", 260, 170)
    # fill the window body (the toolkit paints it with the tinted flat sprite)
    body = Img(260 - 2 * WINDOW_EDGE, 170 - TITLE_BAR_H - WINDOW_EDGE, PALETTE["window_bg"])
    win_full = win
    for yy in range(body.h):
        for xx in range(body.w):
            win_full.px[(TITLE_BAR_H + yy) * win.w + WINDOW_EDGE + xx] = list(body.px[yy * body.w + xx])
    paste(win_full, 10, 10)
    paste(assemble_nine(get, "card_", 200, 60).__class__ and _fill_center(assemble_nine(get, "card_", 200, 60), PALETTE["card_bg"], 8), 40, 70)
    paste(assemble_nine(get, "btn_primary_card_normal_", 80, 28), 50, 86)
    paste(assemble_nine(get, "btn_secondary_card_normal_", 80, 28), 140, 86)
    paste(_fill_center(assemble_nine(get, "edit_card_", 90, 26), PALETTE["input_bg"], 8), 50, 100)
    paste(get("chk_off_normal"), 150, 102); paste(get("chk_on_normal"), 175, 102)
    paste(get("icon_close_normal"), 236, 22); paste(get("icon_search_normal"), 24, 22)
    paste(assemble_nine(get, "btn_navactive_rail_normal_", 110, 30), 290, 20)
    paste(assemble_nine(get, "btn_nav_rail_normal_", 110, 30), 290, 56)
    paste(assemble_nine(get, "btn_primary_card_pressed_", 110, 30), 290, 92)
    paste(assemble_nine(get, "btn_danger_card_normal_", 110, 30), 290, 128)
    paste(get("sb_arrow_up_normal"), 290, 170); paste(get("sb_vshaft_normal"), 290, 186)
    paste(get("sb_vthumb_top_normal"), 310, 186); paste(get("sb_vthumb_mid_normal"), 310, 194); paste(get("sb_vthumb_bottom_normal"), 310, 198)
    paste(get("icon_up_normal"), 340, 170); paste(get("icon_down_normal"), 370, 170)
    write_png(out_png, sheet)
    return out_png


def _fill_center(im, colour, inset):
    for y in range(inset, im.h - inset):
        for x in range(inset, im.w - inset):
            im.px[y * im.w + x] = list(colour)
    return im


def roundtrip_check():
    """encode -> decode error of every texture against the source raster (max channel error)."""
    tex = build_textures()
    worst = 0.0
    for name, (img, role) in tex.items():
        dec = decode_dds_dxt5(OUT_DIR + "/" + name + ".dds")
        for i in range(img.w * img.h):
            a, b = img.px[i], dec.px[i]
            if a[3] < 0.02 and b[3] < 0.02:
                continue
            err = max(abs(a[k] - b[k]) for k in range(4))
            worst = max(worst, err)
    print("DXT5 round trip: worst channel error %.3f (of 1.0)" % worst)
    return worst


if __name__ == "__main__" and "--preview" in sys.argv:
    out = sys.argv[sys.argv.index("--preview") + 1]
    roundtrip_check()
    print("preview:", preview(out))
