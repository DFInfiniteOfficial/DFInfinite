r"""The game's real text metrics for the New UI check renders (2026-10-23).

Calibrated against the owner's in-game screenshots (images/42.png Action Bar Settings, images/43.png Paperdoll):
SFUI asks GDI for the dhe font at a POINT size on a 96 dpi screen, so dhe(size) draws size * 4/3 pixels of Segoe UI
(no GUI scale on top: the 880 px window measured ~1:1 in the screenshot). A button's text is clipped to the button
minus about 9 px a side (in the screenshot "Skills" = 45 px fits a 64 px button, "Spells" = 51 px and "Expand all" = 92 px in 108 do not).

Modes:
  shipped - the classes as they were (every New UI text asked dhe for its designed PIXEL size as points);
            calibrate() must reproduce every clip of images/42.png
  fixed   - DfAdminSkin.font(px) = dhe(round(px * 3/4)): the size the layouts were designed for (+-0.7 px)
The check renders (actionbar_settings_check.py, the admin window, ...) measure every text with font()/need() here.
"""
from PIL import ImageFont

FONTS = {400: "C:/Windows/Fonts/segoeui.ttf", 600: "C:/Windows/Fonts/seguisb.ttf", 700: "C:/Windows/Fonts/segoeuib.ttf"}
MODE = "fixed"
TEXT_PCT = 100          # DfAdminSkin.TEXT_PCT
BUTTON_CLIP_PAD = 9     # what the toolkit really clips a button's text to (calibrated: "Skills" 45 px fits 64, "Expand all" 92 px does not fit 108)
BUTTON_SAFE_PAD = 12    # what the checks demand (the skin's own label padding) - stricter than the clip
_cache = {}


def pt(px):
    """DfAdminSkin.pt"""
    return max(6, int(px * 0.75 * TEXT_PCT / 100.0 + 0.5))


def eff(px, theme=False):
    """pixel size the game draws for a designed size px (theme=True: DfUiTheme.font, always points)"""
    if MODE == "shipped" or theme:
        return px * 4.0 / 3.0
    return pt(px) * 4.0 / 3.0


def font(px, weight, theme=False):
    size = int(round(eff(px, theme)))
    k = (size, weight)
    if k not in _cache:
        _cache[k] = ImageFont.truetype(FONTS[weight], size)
    return _cache[k]


def need(text, px, weight, theme=False):
    return font(px, weight, theme).getlength(text)


def line_h(px, theme=False):
    """GDI line height of Segoe UI (ascent + descent = 1.33 em)"""
    a, d = font(px, 400, theme).getmetrics()
    return a + d


def text_h(px, weight=400, theme=False):
    """ink height a single line needs to show without vertical clipping (cap + descenders)"""
    f = font(px, weight, theme)
    b = f.getbbox("Hgjy|")
    return b[3] - b[1]


# what images/42.png shows (box = what the class gives the text; clip = the screenshot shows it cut)
CALIBRATION = [
    # text, px, weight, box (button: width - 2 * BUTTON_CLIP_PAD; label: its width), clipped in the screenshot
    ("? How it works", 14, 700, 136 - 2 * BUTTON_CLIP_PAD, True),
    ("Spells", 14, 700, 64 - 2 * BUTTON_CLIP_PAD, True),
    ("Skills", 14, 700, 64 - 2 * BUTTON_CLIP_PAD, False),
    ("All", 14, 700, 64 - 2 * BUTTON_CLIP_PAD, False),
    ("Expand all", 14, 700, 108 - 2 * BUTTON_CLIP_PAD, True),
    ("Collapse all", 14, 700, 108 - 2 * BUTTON_CLIP_PAD, True),
    ("Reset defaults", 14, 700, 118 - 2 * BUTTON_CLIP_PAD, True),
    ("layout, size, behaviour", 12, 400, 180 - 2 * 8 - 20, True),
    ("which key fires a slot", 12, 400, 180 - 2 * 8 - 20, False),
    ("what each slot does", 12, 400, 180 - 2 * 8 - 20, False),
    ("drag them onto slots", 12, 400, 180 - 2 * 8 - 20, False),
    ("Changes apply at once", 12, 400, 180 - 4 * 8, True),
    ("Click a row to put it into the selected slot (set 1, slot 1). Only what your character knows is listed.", 12, 400, 644, True),
    ("Active set", 13, 600, 108, False),
    ("keys 1..0 fire it", 12, 400, 108, False),
    ("Protections & armour penalties  v", 14, 700, 300 - 4 - 2 * BUTTON_CLIP_PAD, True),     # images/43.png, ~300 px paperdoll
]


def calibrate(verbose=True):
    """shipped mode must reproduce every clip / non-clip of the screenshots; returns the number of mismatches"""
    global MODE
    keep, MODE = MODE, "shipped"
    bad = 0
    for t, px, w, box, clipped in CALIBRATION:
        n = need(t, px, w)
        got = n > box
        ok = got == clipped
        bad += 0 if ok else 1
        if verbose:
            print("  %-4s %-40s needs %5.1f px in %3d -> %-8s screenshot: %s" % ("ok" if ok else "MISS", t[:40], n, box,
                  "clipped" if got else "fits", "clipped" if clipped else "fits"))
    MODE = keep
    return bad


if __name__ == "__main__":
    print("calibration against images/42.png + 43.png (shipped classes, dhe size = points at 96 dpi):")
    b = calibrate()
    print("all %d reproduced" % len(CALIBRATION) if b == 0 else "%d MISMATCHES" % b)
    print("fixed mode: the same texts")
    for t, px, w, box, clipped in CALIBRATION:
        print("  %-40s %5.1f px (designed %d px -> %d pt)" % (t[:40], need(t, px, w), px, pt(px)))
