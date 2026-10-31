r"""Check render of Options > Input with the third-person aiming block (DfUiAimPanel), 2026-10-22.

A port of the panel's build code with the SAME numbers: the game's mouse panel (bwl: 140 px slider column, rows of
20 px with 10 px gaps, insets kEz = 16 px, label gap 10 px, checkbox 16 px + 10 px gap) and DfUiAimPanel's block
(title, two checkboxes in the checkbox column, a one-line note). Every text is measured with Segoe UI at the size the
Java asks for (labels kDF = Tahoma 8 bold -> Segoe UI 9 bold; title Segoe UI 10 bold; note Segoe UI 10) against the
box the Java gives it; any overflow is listed, drawn as a red box, and the script exits 1.

  python -I 32bit/Server/tools/aim_options_check.py
Writes Source/override_ui/screenshots/aim_options/{before,after,after_checked}.png (2x, nearest).
Not the game's renderer: SFUI's metrics may differ by a pixel or two; the layout arithmetic is exact.
"""
import os
import re
import sys

from PIL import Image, ImageDraw, ImageFont

import sys, pathlib  # noqa: E401
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi  # noqa: E402
ROOT = dfi.GAME32.as_posix()   # game install root (data, jre, Build)
CLIENT_SRC = dfi.CLIENT32_SRC.as_posix()   # override_ui, override (old Source\override*)
SRC = CLIENT_SRC + "/override_ui/src/DfUiAimPanel.java"
OUT = CLIENT_SRC + "/override_ui/screenshots/aim_options"
FONTS = {400: "C:/Windows/Fonts/segoeui.ttf", 700: "C:/Windows/Fonts/segoeuib.ttf"}
WIN, BAR, INPUT, BORDER = (30, 33, 38), (39, 43, 50), (21, 24, 28), (74, 82, 96)
ACCENT, TEXT, DIM, ACC_T = (59, 130, 246), (232, 236, 241), (154, 164, 177), (156, 195, 255)

# the Java's numbers (bwl + kns.kEz + agd), and DfUiAimPanel's constants read from its source
PANEL_W, RC, RD, ROW, GAP, COL, BOX, BOX_GAP = 396, 16, 10, 20, 10, 140, 16, 10
WIN_W, WIN_H, TITLE_H = 460, 590, 20     # kcc.kgV (590 since the Combat / hold-to-attack row, 2026-10-24), the frame's title strip

_f = {}


import sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import newui_metrics as NM  # noqa: E402  (the game's real text metrics: dhe sizes are points, calibrated 2026-10-23)


def font(size, weight):
    return NM.font(size, weight, True)


def java_consts():
    s = open(SRC, encoding="utf-8").read()
    c = {}
    for k in ("SECTION_GAP", "NOTE_H", "TITLE_PX", "NOTE_PX"):
        c[k] = int(re.search(r"static final int %s = (\d+);" % k, s).group(1))
    for k in ("TITLE", "BOW", "MAGIC", "NOTE", "COMBAT", "HOLD"):
        c[k] = re.search(r'static final String %s = "([^"]*)";' % k, s).group(1)
    return c


class Canvas:
    def __init__(self, h):
        self.im = Image.new("RGB", (WIN_W, max(WIN_H, h + TITLE_H + 50)), WIN)
        self.d = ImageDraw.Draw(self.im)
        self.over = []
        self.ox, self.oy = (WIN_W - PANEL_W) // 2 - 8, TITLE_H + 8
        self.d.rectangle((0, 0, WIN_W - 1, TITLE_H - 1), fill=BAR)
        self.d.text((8, 3), "Input Options", font=font(12, 700), fill=TEXT)
        self.d.rectangle((0, 0, self.im.width - 1, self.im.height - 1), outline=BORDER)
        # the visible area of the default window (kgV), so a crop shows what fits without scrolling
        self.d.line((0, WIN_H - 1, WIN_W, WIN_H - 1), fill=(90, 60, 60))

    def txt(self, x, y, w, h, t, size, weight, colour, px=False):
        f = NM.font(size, weight, False) if px else font(size, weight)
        need = f.getlength(t)
        X, Y = self.ox + x, self.oy + y
        asc, desc = f.getmetrics()
        self.d.text((X, Y + (h - (asc + desc)) / 2), t, font=f, fill=colour)
        if need > w or asc + desc > h + 2:
            self.over.append((t, w, need))
            self.d.rectangle((X, Y, X + w - 1, Y + h - 1), outline=(239, 68, 68))

    def slider(self, x, y, w, h, frac):
        X, Y = self.ox + x, self.oy + y
        self.d.rounded_rectangle((X, Y + h // 2 - 3, X + w - 1, Y + h // 2 + 3), radius=3, fill=INPUT, outline=BORDER)
        kx = X + int((w - 8) * frac)
        self.d.rounded_rectangle((kx, Y + 2, kx + 8, Y + h - 3), radius=2, fill=ACCENT)

    def box(self, x, y, on):
        X, Y = self.ox + x, self.oy + y + (ROW - BOX) // 2
        self.d.rounded_rectangle((X, Y, X + BOX - 1, Y + BOX - 1), radius=3, fill=ACCENT if on else INPUT, outline=BORDER)
        if on:
            self.d.line((X + 4, Y + 8, X + 7, Y + 11, X + 12, Y + 4), fill=TEXT, width=2)


def mouse_panel(c):
    """bwl's constructor, row by row; returns its height (aJ)"""
    n6 = PANEL_W - (RC * 2 + COL + RD)
    y = RC
    rows = [("s", "Mouse X Sensitivity", .5), ("s", "Mouse Y Sensitivity", .5), ("c", "Mouse Smoothing Enabled", False),
            ("s", "Mouse Smoothing Amount", .3), ("c", "Invert Mouse Y Axis in Game Mode", False),
            ("s", "Joystick X Sensitivity", .5), ("s", "Joystick Y Sensitivity", .5), ("s", "Joystick Z Sensitivity", .5)]
    first = True
    for kind, label, v in rows:
        if not first:
            y += ROW + GAP
        first = False
        if kind == "s":
            c.slider(RC, y, COL, ROW, v)
            c.txt(RC + COL + RD, y, n6, ROW, label, 9, 700, TEXT)
        else:
            bx = RC + COL - BOX
            c.box(bx, y, v)
            c.txt(bx + BOX + BOX_GAP, y, n6, ROW, label, 9, 700, TEXT)
    return y + ROW + RC


def aim_block(c, h0, k, bow_on=False, magic_on=False, left=False):
    """DfUiAimPanel's constructor after super(); returns the new height"""
    inner = PANEL_W - RC * 2
    n6 = PANEL_W - (RC * 2 + COL + RD)
    y = h0 - RC + k["SECTION_GAP"]
    c.txt(RC, y, inner, ROW, k["TITLE"], k["TITLE_PX"], 700, ACC_T, px=True)
    y += ROW + GAP
    bx = RC + COL - BOX
    c.box(bx, y, bow_on)
    c.txt(bx + BOX + BOX_GAP, y, n6, ROW, k["BOW"], 9, 700, TEXT)
    y += ROW + GAP
    c.box(bx, y, magic_on)
    c.txt(bx + BOX + BOX_GAP, y, n6, ROW, k["MAGIC"], 9, 700, TEXT)
    y += ROW + GAP
    # Shoulder (2-step slider) and Shoulder offset (4-step), labels in the mouse sliders' style; every value measured
    for label_values, frac in ((["Shoulder: Right", "Shoulder: Left"], 0.0 if not left else 1.0),
                               (["Shoulder offset: " + n for n in ("Off", "Small", "Medium", "Large")], 2 / 3.0)):
        c.slider(RC, y, COL, ROW, frac)
        shown = label_values[1] if (left and label_values[0].startswith("Shoulder:")) else (label_values[2] if len(label_values) > 2 else label_values[0])
        c.txt(RC + COL + RD, y, n6, ROW, shown, 9, 700, TEXT)
        for lab in label_values:     # every possible value must fit the label box, not just the one drawn
            need = font(9, 700).getlength(lab)
            if need > n6:
                c.over.append((lab, n6, need))
        y += ROW + GAP
    y -= 2
    c.txt(RC, y, inner, k["NOTE_H"], k["NOTE"], k["NOTE_PX"], 400, DIM, px=True)
    y += k["NOTE_H"]
    # Combat block (2026-10-24): title + "Hold to keep attacking" (DfHoldAttack, default on)
    y += k["SECTION_GAP"]
    c.txt(RC, y, inner, ROW, k["COMBAT"], k["TITLE_PX"], 700, ACC_T, px=True)
    y += ROW + GAP
    c.box(bx, y, True)
    c.txt(bx + BOX + BOX_GAP, y, n6, ROW, k["HOLD"], 9, 700, TEXT)
    y += ROW
    return y + RC


def render(name, block, **kw):
    k = java_consts()
    probe = Canvas(600)
    h = mouse_panel(probe)
    if block:
        h = aim_block(probe, h, k, **kw)
    c = Canvas(h)
    h0 = mouse_panel(c)
    h = aim_block(c, h0, k, **kw) if block else h0
    c.d.rectangle((c.ox, c.oy, c.ox + PANEL_W - 1, c.oy + h - 1), outline=(58, 65, 75))
    os.makedirs(OUT, exist_ok=True)
    big = c.im.resize((c.im.width * 2, c.im.height * 2), Image.NEAREST)
    big.save(OUT + "/" + name + ".png")
    visible = WIN_H - TITLE_H - 8 - 40   # title strip, top padding, the OK/Apply/Default/Cancel row (approx.)
    print("%-14s panel %dx%d  (fits the default %dx%d window without scrolling: %s)" % (name, PANEL_W, h, WIN_W, WIN_H, "yes" if h <= visible else "NO"))
    return c.over


def main():
    over = []
    over += render("before", False)
    over += render("after", True)
    over += render("after_checked", True, bow_on=True, magic_on=True)
    over += render("after_left", True, bow_on=True, magic_on=True, left=True)
    for t, w, need in over:
        print("CLIPPED: %r needs %.0f px, box %d px" % (t, need, w))
    if over:
        sys.exit(1)
    print("no clipped text")


if __name__ == "__main__":
    main()
