r"""Check render of Options > Video with the Field of View row (DfUiVideoPanel), 2026-10-23.

A port of the panel's build code with the SAME numbers: the game's video panel (gjk: 464 px wide, insets kEz = 16 px,
100 x 22 controls, rows every 30 px, label gap 10 px, labels kDF = Tahoma 8 heavy -> Segoe UI 9 pt bold) and
DfUiVideoPanel's block on top (slider + label in the same column / style, a dim note under the label in
DfAdminSkin.font(12) = 9 pt Segoe UI, the game's rows moved down by BLOCK). Every text is measured with the game's real
metrics (Source/tools/newui_metrics.py: dhe sizes are points at 96 dpi) against the box the Java gives it, for every
slider value (58..131 incl. ultrawide originals) and every screen shape's note; any overflow is listed, drawn as a red box, and the script exits 1.

  python -I 32bit/Server/tools/fov_options_check.py
Writes Source/override_ui/screenshots/fov_options/{before,after_original,after_100}.png (2x, nearest).
Not the game's renderer: GDI hinting may differ by a pixel; the layout arithmetic is exact.
"""
import math
import os
import re
import sys

from PIL import Image, ImageDraw

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import newui_metrics as NM  # noqa: E402

import sys, pathlib  # noqa: E401
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi  # noqa: E402
ROOT = dfi.GAME32.as_posix()   # game install root (data, jre, Build)
CLIENT_SRC = dfi.CLIENT32_SRC.as_posix()   # override_ui, override (old Source\override*)
SRC = CLIENT_SRC + "/override_ui/src/DfUiVideoPanel.java"
MATH = CLIENT_SRC + "/override_ui/src/DfFovMath.java"
OUT = CLIENT_SRC + "/override_ui/screenshots/fov_options"
WIN, BAR, INPUT, BORDER = (30, 33, 38), (39, 43, 50), (21, 24, 28), (74, 82, 96)
ACCENT, TEXT, DIM = (59, 130, 246), (232, 236, 241), (154, 164, 177)

PANEL_W, RC, RD, CONTROL_W, ROW, STEP = 464, 16, 10, 100, 22, 30   # na: gjk(464); kns.kEz; gjk dEy / hpK / +30
SHOW_ROWS = 6
GAME_ROWS = [("s", "Maximum Number of Dynamic Lights: 1000"), ("s", "Maximum Number of Bloodstains: 1000"),
             ("s", "Maximum Number of Particle Effects: 1000"), ("c", "Enable Auto Optimization."),
             ("s", "If FPS drop below 30 Auto Optimization will kick in."), ("c", "Enable Object Clipping")]   # eab.eSV..eTa
BOX, BOX_GAP = 16, 10   # gkd check box, inz


def java_consts():
    s = open(SRC, encoding="utf-8").read()
    return {k: int(re.search(r"static final int %s = (\d+);" % k, s).group(1))
            for k in ("CONTROL_W", "ROW_H", "NOTE_GAP", "NOTE_H", "NOTE_PX", "BLOCK")}


# DfFovMath, ported (the Java is the source of truth; FovTest checks the Java, this mirrors it for the texts)
ORIG_V = 0.7853982


def orig_h(aspect):
    return math.degrees(2 * math.atan(math.tan(ORIG_V / 2) * aspect))


def orig_slider(aspect):
    return int(math.floor(orig_h(aspect) + 0.5))


def slider_range(aspect):
    o = orig_slider(aspect)
    return min(60, o), max(100, o)


def label(stored, aspect):
    lo, hi = slider_range(aspect)
    s = orig_slider(aspect) if stored == 0 else min(max(stored, lo), hi)
    return "Field of View: %d degrees%s" % (s, " (original)" if stored == 0 else "")


def note(aspect, name):
    return "Horizontal, for your %s screen. Original: %d." % (name, orig_slider(aspect))


def java_note_format():
    s = open(MATH, encoding="utf-8").read()
    assert '"Horizontal, for your " + aspectName(aspect) + " screen. Original: " + originalSlider(aspect) + "."' in s, \
        "DfFovMath.note changed - update this port"
    assert '"Field of View: " + s + " degrees" + (stored == 0 ? " (original)" : "")' in s, "DfFovMath.label changed"


class Canvas:
    def __init__(self, h):
        self.im = Image.new("RGB", (PANEL_W + 40, h + 50), WIN)
        self.d = ImageDraw.Draw(self.im)
        self.over = []
        self.ox, self.oy = 20, 28
        self.d.rectangle((0, 0, self.im.width - 1, 19), fill=BAR)
        self.d.text((8, 2), "Video Options", font=NM.font(9, 700, True), fill=TEXT)

    def txt(self, x, y, w, h, t, f, colour, measure_only=False):
        need = f.getlength(t)
        asc, desc = f.getmetrics()
        X, Y = self.ox + x, self.oy + y
        if not measure_only:
            self.d.text((X, Y + (h - (asc + desc)) / 2), t, font=f, fill=colour)
        b = f.getbbox("Hgjy|")
        if need > w or (b[3] - b[1]) > h:
            self.over.append((t, w, round(need, 1), h, b[3] - b[1]))
            if not measure_only:
                self.d.rectangle((X, Y, X + w - 1, Y + h - 1), outline=(239, 68, 68))

    def box(self, x, y, on):
        X, Y = self.ox + x, self.oy + y + (ROW - BOX) // 2
        self.d.rounded_rectangle((X, Y, X + BOX - 1, Y + BOX - 1), radius=3, fill=ACCENT if on else INPUT, outline=BORDER)
        if on:
            self.d.line((X + 4, Y + 8, X + 7, Y + 11, X + 12, Y + 4), fill=TEXT, width=2)

    def slider(self, x, y, w, h, frac):
        X, Y = self.ox + x, self.oy + y
        self.d.rounded_rectangle((X, Y + h // 2 - 3, X + w - 1, Y + h // 2 + 3), radius=3, fill=INPUT, outline=BORDER)
        kx = X + int((w - 8) * frac)
        self.d.rounded_rectangle((kx, Y + 2, kx + 8, Y + h - 3), radius=2, fill=ACCENT)


LABEL_F = NM.font(9, 700, True)     # kDF: DfUiTheme.font("Tahoma", 8, 800) = Segoe UI 9 pt bold


def render(name, k, stored=None, aspect=16 / 9, aname="16:9"):
    block = k["BLOCK"] if stored is not None else 0
    lw = PANEL_W - (RC * 2 + k["CONTROL_W"] + RD)
    lx = RC + k["CONTROL_W"] + RD
    h = RC + block + (SHOW_ROWS - 1) * STEP + ROW + 12
    c = Canvas(h)
    if stored is not None:
        lo, hi = slider_range(aspect)
        s = orig_slider(aspect) if stored == 0 else stored
        c.slider(RC, RC, k["CONTROL_W"], k["ROW_H"], (s - lo) / float(hi - lo))
        c.txt(lx, RC, lw, k["ROW_H"], label(stored, aspect), LABEL_F, TEXT)
        c.txt(lx, RC + k["ROW_H"] + k["NOTE_GAP"], lw, k["NOTE_H"], note(aspect, aname), NM.font(k["NOTE_PX"], 400), DIM)
    for i, (kind, t) in enumerate(GAME_ROWS[:SHOW_ROWS]):
        y = RC + block + i * STEP
        if kind == "s":
            c.slider(RC, y, k["CONTROL_W"], ROW, 0.6)
            c.txt(lx, y, lw, ROW, t, LABEL_F, TEXT)
        else:   # gjk's bfc: the box ends at the control column's right edge, its text after the box
            bx = RC + k["CONTROL_W"] - BOX
            c.box(bx, y, True)
            c.txt(bx + BOX + BOX_GAP, y, lw, ROW, t, LABEL_F, TEXT)
    os.makedirs(OUT, exist_ok=True)
    c.im.resize((c.im.width * 2, c.im.height * 2), Image.NEAREST).save(OUT + "/" + name + ".png")
    return c.over


def main():
    java_note_format()
    k = java_consts()
    over = []
    over += render("before", k)
    over += render("after_original", k, 0)
    over += render("after_100", k, 100)
    # every label and note the panel can show
    lw = PANEL_W - (RC * 2 + k["CONTROL_W"] + RD)
    probe = Canvas(10)
    shapes = [(4 / 3, "4:3"), (5 / 4, "5:4"), (16 / 10, "16:10"), (16 / 9, "16:9"), (64 / 27, "21:9"), (32 / 9, "32:9"),
              (48 / 9, "48:9"), (1.43, "1.43:1")]
    n = 0
    for a, nm in shapes:
        lo, hi = slider_range(a)
        for v in [0] + list(range(lo, hi + 1)):
            probe.txt(0, 0, lw, k["ROW_H"], label(v, a), LABEL_F, TEXT, True)
            n += 1
        probe.txt(0, 0, lw, k["NOTE_H"], note(a, nm), NM.font(k["NOTE_PX"], 400), DIM, True)
        n += 1
    over += probe.over
    widest_label = max(LABEL_F.getlength(label(0, a)) for a, _ in shapes)
    widest_note = max(NM.font(k["NOTE_PX"], 400).getlength(note(a, nm)) for a, nm in shapes)
    print("label box %d px: widest label %.1f px; note box %d x %d px: widest note %.1f px; %d texts measured"
          % (lw, widest_label, lw, k["NOTE_H"], widest_note, n))
    print("game rows move down by %d px (row step 30): first game row at y=%d" % (k["BLOCK"], RC + k["BLOCK"]))
    assert k["ROW_H"] + k["NOTE_GAP"] + k["NOTE_H"] <= k["BLOCK"] - 8, "note runs into the first game row"
    if over:
        for o in over:
            print("CLIPPED: %r box %d px, needs %s px (height box %d, ink %d)" % o)
        sys.exit(1)
    print("no clipped text; renders in " + OUT)


if __name__ == "__main__":
    main()
