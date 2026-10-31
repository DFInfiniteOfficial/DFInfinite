r"""Check render of the centre-screen portal channel bar (DfUiPortalBar, Source/notes/dungeon_portals.md section 4).

A port of the client's numbers (DfUiPortalBar: W 460, H 84, PAD 16, 180 px under the screen centre; title 20 px bold,
seconds 76 px box right, track at y 44 / 12 px, hint 12 px at y 60) measured with the game's real text metrics
(newui_metrics: DfAdminSkin.font(px) = dhe(points)). Asserts, for every dungeon portal name of
zones/dynamic_objects_portals.xml: "Entering <name>" / "Leaving <name>" fits the title box, every interrupt line fits,
the hint fits, every text box is tall enough, and the bar stays above a bottom action bar on 1280x720 .. 2560x1440.
Renders Source/override_ui/screenshots/portal_bar/*.png (1920x1080 mock screen: start, half way, leaving, interrupted).

  python -I 32bit/Server/tools/portal_bar_check.py
"""
import os, re, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import newui_metrics as NM
from PIL import Image, ImageDraw

import sys, pathlib  # noqa: E401
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi  # noqa: E402
ROOT = dfi.GAME32.as_posix()   # game install root (data, jre, Build)
CLIENT_SRC = dfi.CLIENT32_SRC.as_posix()   # override_ui, override (old Source\override*)
OUT = CLIENT_SRC + "/override_ui/screenshots/portal_bar"
W, H, PAD, DROP = 460, 84, 16, 180
TITLE_Y, TITLE_H, TITLE_PX, SECS_W = 10, 28, 20, 76
TRACK_Y, TRACK_H = 44, 12
HINT_Y, HINT_H, HINT_PX = 60, 18, 12
HINT_RUN = "Stand still - moving, a hit or a drawn weapon interrupts."
HINT_AGAIN = "Press F on the portal to try again."
REASONS = ["you were hit", "you moved", "you drew a weapon", "you used a skill", "you are down", "dismount first",
           "not while swimming", "you left the world", "the channel stopped"]
TEST_LEVELS = {"KukPortal", "North East Watcher Wastes", "Southwestern Caldcote"}
TEXT, DIM, ACCENT, DANGER = (232, 236, 241), (154, 164, 177), (59, 130, 246), (239, 68, 68)
GROUND, TRACK, BORDER = (24, 28, 33, 255), (49, 56, 66, 255), (57, 65, 74, 255)   # city_flat_ground / track / border.dds

bad = []


def check(label, text, px, weight, box_w, box_h):
    w = NM.need(text, px, weight)
    h = NM.text_h(px, weight)
    if w > box_w or h > box_h:
        bad.append("%s: '%s' needs %.0f x %d px, box %d x %d" % (label, text, w, h, box_w, box_h))
    return w


def names():
    s = open(ROOT + "/data/dev/dfdata/xml-files/zones/dynamic_objects_portals.xml", encoding="utf-8").read()
    n = set(re.findall(r'<DisplayName>\s*<SFString Value="([^"]*)"', s))
    return sorted(x for x in n if x not in TEST_LEVELS)


def draw_bar(img, title, secs, frac, hint, interrupted=None):
    d = ImageDraw.Draw(img, "RGBA")
    sw, sh = img.size
    x0, y0 = (sw - W) // 2, (sh - H) // 2 + DROP
    d.rectangle([x0 - 1, y0 - 1, x0 + W, y0 + H], fill=BORDER)
    d.rectangle([x0, y0, x0 + W - 1, y0 + H - 1], fill=GROUND)
    ft = NM.font(TITLE_PX, 700)
    fh = NM.font(HINT_PX, 400)
    tw = W - 2 * PAD
    d.rectangle([x0 + PAD, y0 + TRACK_Y, x0 + PAD + tw - 1, y0 + TRACK_Y + TRACK_H - 1], fill=TRACK)
    if interrupted is None:
        fw = max(2, int(round(tw * frac)))
        d.rectangle([x0 + PAD, y0 + TRACK_Y, x0 + PAD + fw - 1, y0 + TRACK_Y + TRACK_H - 1], fill=ACCENT)
        d.text((x0 + PAD, y0 + TITLE_Y + TITLE_H / 2), title, font=ft, fill=TEXT, anchor="lm")
        d.text((x0 + W - PAD, y0 + TITLE_Y + TITLE_H / 2), secs, font=ft, fill=ACCENT, anchor="rm")
    else:
        d.text((x0 + PAD, y0 + TITLE_Y + TITLE_H / 2), "Interrupted: " + interrupted, font=ft, fill=DANGER, anchor="lm")
    d.text((x0 + PAD, y0 + HINT_Y + HINT_H / 2), hint, font=fh, fill=DIM, anchor="lm")
    return x0, y0


def screen(sw=1920, sh=1080):
    img = Image.new("RGBA", (sw, sh), (58, 66, 60, 255))
    d = ImageDraw.Draw(img, "RGBA")
    for y in range(sh):                                   # a dim cave-ish backdrop so the panel contrast is honest
        c = int(40 + 30 * y / sh)
        d.line([(0, y), (sw, y)], fill=(c, c + 4, c + 2, 255))
    bw, bh = 10 * 52 + 16, 60                             # a 10-slot action bar at the bottom centre
    d.rectangle([(sw - bw) // 2, sh - bh - 24, (sw + bw) // 2, sh - 24], fill=(30, 33, 38, 255), outline=(70, 78, 90, 255))
    for i in range(10):
        x = (sw - bw) // 2 + 8 + i * 52
        d.rectangle([x, sh - bh - 16, x + 44, sh - 32], outline=(90, 98, 110, 255))
    return img


def main():
    os.makedirs(OUT, exist_ok=True)
    ns = names()
    longest = ""
    for n in ns:
        for t in ("Entering " + n, "Leaving " + n):
            check("title", t, TITLE_PX, 700, W - 2 * PAD - SECS_W, TITLE_H)
            if NM.need(t, TITLE_PX, 700) > NM.need(longest, TITLE_PX, 700):
                longest = t
    for r in REASONS:
        check("interrupt", "Interrupted: " + r, TITLE_PX, 700, W - 2 * PAD, TITLE_H)
    for s in ("20 s", "120 s", "0 s"):
        check("seconds", s, TITLE_PX, 700, SECS_W, TITLE_H)
    for h in (HINT_RUN, HINT_AGAIN):
        check("hint", h, HINT_PX, 400, W - 2 * PAD, HINT_H)
    for sw, sh in ((1280, 720), (1600, 900), (1920, 1080), (2560, 1440)):
        top_of_bar = sh - 60 - 24
        bottom = (sh - H) // 2 + DROP + H
        if bottom > top_of_bar - 8:
            bad.append("screen %dx%d: the portal bar ends at y %d, the action bar starts at %d" % (sw, sh, bottom, top_of_bar))
    shots = [
        ("1_start", "Entering Ubelenfau", "20 s", 0.0, HINT_RUN, None),
        ("2_half", "Entering Ahu Ishtra", "9 s", 0.55, HINT_RUN, None),
        ("3_leaving_longest", longest.replace("Entering", "Leaving") if longest.startswith("Entering") else longest, "3 s", 0.85, HINT_RUN, None),
        ("4_interrupted_hit", None, None, 0, HINT_AGAIN, "you were hit"),
        ("5_interrupted_moved", None, None, 0, HINT_AGAIN, "you moved"),
    ]
    for name, title, secs, frac, hint, intr in shots:
        img = screen()
        x0, y0 = draw_bar(img, title, secs, frac, hint, intr)
        img.convert("RGB").save(OUT + "/" + name + ".png")
        crop = img.crop((x0 - 120, y0 - 60, x0 + W + 120, y0 + H + 60)).resize(((W + 240) * 2, (H + 120) * 2), Image.NEAREST)
        crop.convert("RGB").save(OUT + "/" + name + "_zoom.png")
    print("portal names: %d, longest title '%s' = %.0f px of %d" % (len(ns), longest, NM.need(longest, TITLE_PX, 700), W - 2 * PAD - SECS_W))
    print("title text height %d px (box %d), hint %d px (box %d)" % (NM.text_h(TITLE_PX, 700), TITLE_H, NM.text_h(HINT_PX), HINT_H))
    for b in bad:
        print("FAIL " + b)
    print("renders: " + OUT)
    print("ALL OK" if not bad else "%d FAILURE(S)" % len(bad))
    return 1 if bad else 0


if __name__ == "__main__":
    sys.exit(main())
