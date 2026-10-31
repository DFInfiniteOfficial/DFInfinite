r"""Before / after of the action bar frame's two control rows (owner note 2026-10-22, crops images 35 / 36): the frame's
transparency / sticky / close row and the strip row < > lock key gear read as one compact group - the same 11 px glyph
in both rows, a 7 px gap between the rows (= the gap between glyphs in a row), the glyph columns of the top row over
lock / key / gear, right edges aligned, the "Set n" label on the top row (bright, bold) - and the frame is 9 px
shorter. Draws the whole window: the captionless frame (insets 8 / 10 / 8 / 10, the real border art) around the bar
content (menubar_l/m/r), the frame controls at their window coordinates. The "after" numbers are a port of
Source/override_ui/src/DfUiHotbarLayout.java.

  python -I 32bit/Server/tools/actionbar_compact_mockups.py
Renders Source/override_ui/actionbar_mockups/frame_compact_before_after.png.
"""
import os, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import actionbar_mockups as M
from PIL import Image, ImageDraw

SLOTS, GAP, MARGIN, BAR_GAP, PAD_X, PAD_BOTTOM, GRIP = 10, 2, 6, 6, 6, 12, 12
MIN_W, BUTTONS = 104, 5
IL, IT, IR, IB = 8, 10, 8, 10                       # frame_captionless insets


def rows(p): return (SLOTS + p - 1) // p
def side(p): return p <= 2
def bar_gap(p): return GAP if p == SLOTS else BAR_GAP
def bar_w(p, s): return MARGIN + p * (s + GAP) - GAP
def bar_h(p, s): return rows(p) * (s + GAP) - GAP
def grid_w(b, p, s): return b * bar_w(p, s) + (b - 1) * bar_gap(p) if side(p) else bar_w(p, s)
def grid_h(b, p, s): return bar_h(p, s) if side(p) else b * bar_h(p, s) + (b - 1) * bar_gap(p)
def slot_x(p, s, b, i): return (b * (bar_w(p, s) + bar_gap(p)) if side(p) else 0) + MARGIN + (i % p) * (s + GAP)
def slot_y(p, s, b, i): return (0 if side(p) else b * (bar_h(p, s) + bar_gap(p))) + (i // p) * (s + GAP)


class Before:
    """the build in the owner's crops (ROW_H 16, frame controls at y 2, label on content row 0)"""
    name = "before"
    ROW_H, FRAME_CTRL = 16, 62
    CTRL = (56, 38, 20)                             # slider, sticky, close: x from the window's right edge

    def strip(self, w):
        r = [0] * (2 + 2 * BUTTONS + 1)
        r[0], r[1] = 8, max(12, w - self.FRAME_CTRL - 4 - 8)
        right, x, row = w - 6, w - 6, 1
        for i in range(BUTTONS - 1, -1, -1):
            bx = x - 16
            if bx < 6:
                row += 1; x = right; bx = x - 16
            r[2 + 2 * i], r[3 + 2 * i] = bx, row * self.ROW_H
            x = bx - (6 if i == 2 else 2)
        r[-1] = (row + 1) * self.ROW_H
        return r

    def label(self, st, W):                         # (x, y, w, h) in window coordinates, colour, font weight
        return (IL + st[0], IT, st[1], self.ROW_H), M.DIM, M.FS


class After(Before):
    """DfUiHotbarLayout after the change: strip row at content y 7, glyph 3 px into each 16 px button, frame controls
    over lock / key / gear, label in the top row"""
    name = "after"
    STRIP_Y, GLYPH, FRAME_CTRL = 7, 3, 61
    CTRL = (63, 45, 27)

    def strip(self, w):
        r = [0] * (2 + 2 * BUTTONS + 1)
        r[0], r[1] = 8, max(12, w - self.FRAME_CTRL - 8)
        right, x, row = w - 6, w - 6, 0
        for i in range(BUTTONS - 1, -1, -1):
            bx = x - 16
            if bx < 6:
                row += 1; x = right; bx = x - 16
            r[2 + 2 * i], r[3 + 2 * i] = bx, self.STRIP_Y + row * 18
            x = bx - (6 if i == 2 else 2)
        r[-1] = self.STRIP_Y + (row + 1) * 18 - 2
        return r

    def label(self, st, W):
        return (IL + st[0], 1, st[1], 13), M.TEXT, M.FB


def content_w(b, p, s): return max(grid_w(b, p, s) + 2 * PAD_X, MIN_W)


def border(W, H):
    im = Image.new("RGBA", (W, H), (0, 0, 0, 0))
    g = lambda n, size: M.load("gui/dfui/border/frame_captionless/%s.dds" % n).resize(size, Image.BILINEAR)
    im.alpha_composite(g("n", (W - 16, IT)), (8, 0)); im.alpha_composite(g("s", (W - 16, IB)), (8, H - IB))
    im.alpha_composite(g("w", (IL, H - 20)), (0, 10)); im.alpha_composite(g("e", (IR, H - 20)), (W - IR, 10))
    im.alpha_composite(g("nnw", (min(32, W // 2 - 8), IT)), (8, 0)); im.alpha_composite(g("nne", (min(32, W // 2 - 8), IT)), (W - 8 - min(32, W // 2 - 8), 0))
    im.alpha_composite(g("ssw", (min(32, W // 2 - 8), IB)), (8, H - IB)); im.alpha_composite(g("sse", (min(32, W // 2 - 8), IB)), (W - 8 - min(32, W // 2 - 8), H - IB))
    for n, x, y in (("nw", 0, 0), ("ne", W - 8, 0), ("sw", 0, H - IB), ("se", W - 8, H - IB)):
        im.alpha_composite(g(n, (8, 10)), (x, y))
    return im


def render(G, bars, p, s):
    cw = content_w(bars, p, s)
    st = G.strip(cw)
    gt = st[-1] + 2
    ch = gt + grid_h(bars, p, s) + PAD_BOTTOM
    W, H = cw + IL + IR, ch + IT + IB
    im = border(W, H)
    bg = Image.new("RGBA", (cw, ch), (0, 0, 0, 0))
    bg.alpha_composite(M.load("gui/dfui/hud/menubar_l.dds").resize((8, ch)), (0, 0))
    bg.alpha_composite(M.load("gui/dfui/hud/menubar_m.dds").resize((cw - 16, ch)), (8, 0))
    bg.alpha_composite(M.load("gui/dfui/hud/menubar_r.dds").resize((8, ch)), (cw - 8, 0))
    im.alpha_composite(bg, (IL, IT))
    d = ImageDraw.Draw(im)
    (lx, ly, lw, lh), col, fnt = G.label(st, W)
    f = M.font(fnt, 10)
    txt = "Set 1" if d.textlength("Set 1", font=f) <= lw else "1"
    d.text((lx, ly + lh / 2.0), txt, font=f, fill=col, anchor="lm")
    ctrl = []
    for name, off in zip(("transparency", "sticky_yes", "close"), G.CTRL):
        im.alpha_composite(M.load("gui/dfui/button/%s.dds" % name, (11, 11)), (W - off, 2))
        ctrl.append((W - off, 2, 11, 11))
    btn = []
    for i, n in enumerate(["hb_prev", "hb_next", "hb_unlock", "hb_bind", "hb_gear"]):
        x, y = IL + st[2 + 2 * i], IT + st[3 + 2 * i]
        ic = glyph(n) if G.name == "after" else Image.open(M.OUT + "/before_icons/%s.png" % n).convert("RGBA")
        im.alpha_composite(ic, (x, y))
        btn.append((x, y, 16, 16))
    gl = IL + (cw - grid_w(bars, p, s)) // 2
    tile = M.load("gui/dfui/hud/slot_%d.dds" % s)
    for b in range(bars):
        for i in range(SLOTS):
            x, y = gl + slot_x(p, s, b, i), IT + gt + slot_y(p, s, b, i)
            im.alpha_composite(tile, (x, y))
            d.text((x + s - 4, y + 3), str((i + 1) % 10), font=M.font(M.FB, 9), fill=M.TEXT, anchor="rt")
    for k in (3, 6, 9):
        d.line((IL + cw - 2 - k, IT + ch - 2, IL + cw - 2, IT + ch - 2 - k), fill=M.DIM)
    # checks: no overlap; after: the top row's glyph columns sit over lock / key / gear, rows 7 px apart
    for bx in btn + ctrl:
        assert bx[1] + bx[3] <= IT + gt, ("over the grid", G.name, p, s)
    assert lx + d.textlength(txt, font=f) <= W - G.CTRL[0] - 2, ("label into the frame controls", G.name, p, s)
    if G.name == "after":
        for (cx, cy, _, _), (bx, by, _, _) in zip(ctrl, btn[2:]):
            assert cx == bx + G.GLYPH, ("column", cx, bx)
            assert (by + G.GLYPH) - (cy + 11) == 7, ("row gap", by, cy)
    return im, H


GLYPHS = {}


def glyph(n):
    """the new strip art (ui_skin.py hb_*): built by Source/tools/ui_skin.py; here read back from the game data once
    it is regenerated, so the mock-up shows the shipped files"""
    if n not in GLYPHS:
        GLYPHS[n] = M.load("gui/dfui/hud/%s_normal.dds" % n)
    return GLYPHS[n]


def main():
    cases = [(1, 10, 44), (1, 1, 32)]
    before = [render(Before(), *c) for c in cases]
    after = [render(After(), *c) for c in cases]
    pad = 30
    W = pad + sum(max(b[0].width, a[0].width, 300) + pad for b, a in zip(before, after))
    H = 40 + max(b[0].height for b in before) + 50 + max(a[0].height for a in after) + pad
    sheet = Image.new("RGBA", (W, H), (78, 70, 58, 255))
    d = ImageDraw.Draw(sheet)
    x = pad
    y2 = 40 + max(b[0].height for b in before) + 50
    for (b, bh), (a, ah), (bars, p, s) in zip(before, after, cases):
        d.text((x, 12), "before  %dx%d @%d  (frame %d px tall)" % (p, rows(p), s, bh), font=M.font(M.FB, 13), fill=M.TEXT)
        sheet.alpha_composite(b, (x, 40))
        d.text((x, y2 - 28), "after  %dx%d @%d  (frame %d px tall)" % (p, rows(p), s, ah), font=M.font(M.FB, 13), fill=M.TEXT)
        sheet.alpha_composite(a, (x, y2))
        x += max(b.width, a.width, 300) + pad
    zoom = []                                       # the right end of each 10x1 frame at 4x: the two control rows
    for (b, _), (a, _) in zip(before[:1], after[:1]):
        zoom = [b.crop((b.width - 120, 0, b.width, 60)).resize((480, 240), Image.NEAREST), a.crop((a.width - 120, 0, a.width, 60)).resize((480, 240), Image.NEAREST)]
    z = Image.new("RGBA", (W * 2, 300), (78, 70, 58, 255))
    dz = ImageDraw.Draw(z)
    for i, (t, im) in enumerate(zip(("before, right end x4", "after, right end x4"), zoom)):
        dz.text((60 + i * 560, 14), t, font=M.font(M.FB, 22), fill=M.TEXT)
        z.alpha_composite(im, (60 + i * 560, 50))
    sheet = sheet.resize((W * 2, H * 2), Image.NEAREST)
    full = Image.new("RGBA", (W * 2, H * 2 + 300), (78, 70, 58, 255))
    full.alpha_composite(sheet, (0, 0)); full.alpha_composite(z, (0, H * 2))
    sheet = full
    out = M.OUT + "/frame_compact_before_after.png"
    sheet.save(out)
    print(out)


if __name__ == "__main__":
    main()
