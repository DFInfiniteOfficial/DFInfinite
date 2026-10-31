r"""Mock-ups of the action bar frame after the owner's 2026-10-22 note: the close X joins the frame's corner buttons at the
right end of the first row (transparency, sticky, close), the strip buttons < > lock key gear sit right-aligned directly
under them, all anchored to the right edge for every shape / slot size / number of bars. The geometry is a port of
Source/override_ui/src/DfUiHotbarLayout.java (strip, contentW/H, gridLeft/Top, slotX/Y) - same numbers as the client.

  python -I 32bit/Server/tools/actionbar_frame_mockups.py
Renders Source/override_ui/actionbar_mockups/frame_*.png. Superseded 2026-10-22 by actionbar_compact_mockups.py (the compact
frame: strip row at content y 7, frame controls over lock / key / gear); the numbers here are the earlier layout.
"""
import os, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import actionbar_mockups as M
from PIL import Image, ImageDraw

SLOTS, GAP, MARGIN, BAR_GAP, PAD_X, PAD_BOTTOM, ROW_H, GRIP = 10, 2, 6, 6, 6, 12, 16, 12
FRAME_CTRL, MIN_W, BUTTONS = 62, 104, 5
CLOSE, STICKY, SLIDER = 20, 38, 56


def rows(p): return (SLOTS + p - 1) // p
def side(p): return p <= 2
def bar_gap(p): return GAP if p == SLOTS else BAR_GAP
def bar_w(p, s): return MARGIN + p * (s + GAP) - GAP
def bar_h(p, s): return rows(p) * (s + GAP) - GAP
def grid_w(b, p, s): return b * bar_w(p, s) + (b - 1) * bar_gap(p) if side(p) else bar_w(p, s)
def grid_h(b, p, s): return bar_h(p, s) if side(p) else b * bar_h(p, s) + (b - 1) * bar_gap(p)
def bar_x(p, s, b): return b * (bar_w(p, s) + bar_gap(p)) if side(p) else 0
def bar_y(p, s, b): return 0 if side(p) else b * (bar_h(p, s) + bar_gap(p))
def slot_x(p, s, b, i): return bar_x(p, s, b) + MARGIN + (i % p) * (s + GAP)
def slot_y(p, s, b, i): return bar_y(p, s, b) + (i // p) * (s + GAP)


def strip(w):
    r = [0] * (2 + 2 * BUTTONS + 1)
    r[0] = 8
    r[1] = max(12, w - FRAME_CTRL - 4 - r[0])
    right, x, row = w - 6, w - 6, 1
    for i in range(BUTTONS - 1, -1, -1):
        bx = x - 16
        if bx < 6:
            row += 1
            x = right
            bx = x - 16
        r[2 + 2 * i], r[3 + 2 * i] = bx, row * ROW_H
        x = bx - (6 if i == 2 else 2)
    r[-1] = (row + 1) * ROW_H
    return r


def content_w(b, p, s): return max(grid_w(b, p, s) + 2 * PAD_X, MIN_W)
def content_h(b, p, s): return strip(content_w(b, p, s))[-1] + 2 + grid_h(b, p, s) + PAD_BOTTOM


ICONS = ["hb_prev", "hb_next", "hb_unlock", "hb_bind", "hb_gear"]


def render(bars, perrow, s):
    w, h = content_w(bars, perrow, s), content_h(bars, perrow, s)
    im = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    d = ImageDraw.Draw(im)
    d.rounded_rectangle((0, 0, w - 1, h - 1), radius=6, fill=(39, 43, 50, 235), outline=(74, 82, 96, 255))
    st = strip(w)
    label = "Set 1" if st[1] >= 44 else "1"
    d.text((st[0], 8), label, font=M.font(M.FS, 10), fill=M.DIM, anchor="lm")
    for name, off in (("gui/dfui/button/transparency.dds", SLIDER), ("gui/dfui/button/sticky_no.dds", STICKY), ("gui/dfui/button/close.dds", CLOSE)):
        im.alpha_composite(M.load(name, (11, 11)), (w - off, 2))
    for i, n in enumerate(ICONS):
        im.alpha_composite(M.load("gui/dfui/hud/%s_normal.dds" % n), (st[2 + 2 * i], st[3 + 2 * i]))
    gl, gt = (w - grid_w(bars, perrow, s)) // 2, st[-1] + 2
    tile = M.load("gui/dfui/hud/slot_%d.dds" % s) if os.path.exists(M.T + "gui/dfui/hud/slot_%d.dds" % s) else None
    for b in range(bars):
        for i in range(SLOTS):
            x, y = gl + slot_x(perrow, s, b, i), gt + slot_y(perrow, s, b, i)
            if tile:
                im.alpha_composite(tile, (x, y))
            else:
                d.rectangle((x, y, x + s - 1, y + s - 1), fill=(30, 33, 38, 255), outline=(58, 65, 75, 255))
            d.text((x + s - 4, y + 3), str((i + 1) % 10), font=M.font(M.FB, 9), fill=M.TEXT, anchor="rt")
    for k in (3, 6, 9):
        d.line((w - 2 - k, h - 2, w - 2, h - 2 - k), fill=M.DIM)
    # checks: nothing over the slots or the label
    boxes = [(st[2 + 2 * i], st[3 + 2 * i], 16, 16) for i in range(BUTTONS)] + [(w - o, 2, 11, 11) for o in (SLIDER, STICKY, CLOSE)]
    for (bx, by, bw, bh) in boxes:
        assert by + bh <= gt, ("button over the grid", bars, perrow, s)
        assert not (by < 16 and bx < st[0] + st[1]), ("button over the label", bars, perrow, s)
    return im


def main():
    cases = [("frame_10x1_40.png", 1, 10, 40), ("frame_5x2_40_2bars.png", 2, 5, 40), ("frame_1x10_32.png", 1, 1, 32), ("frame_2x5_48_3bars.png", 3, 2, 48)]
    pics = [(n, render(b, p, s)) for n, b, p, s in cases]
    W = sum(p.width for _, p in pics) + 40 * (len(pics) + 1)
    H = max(p.height for _, p in pics) + 80
    sheet = Image.new("RGBA", (W, H), (19, 22, 26, 255))
    d = ImageDraw.Draw(sheet)
    x = 40
    for (n, p), (_, b, pr, s) in zip(pics, cases):
        sheet.alpha_composite(p, (x, 50))
        d.text((x, 24), "%d bar%s %dx%d @%d" % (b, "s" if b > 1 else "", pr, rows(pr), s), font=M.font(M.FB, 13), fill=M.TEXT)
        x += p.width + 40
    sheet = sheet.resize((W * 2, H * 2), Image.NEAREST)
    out = M.OUT + "/frame_right_anchored.png"
    sheet.save(out)
    print(out)


if __name__ == "__main__":
    main()
