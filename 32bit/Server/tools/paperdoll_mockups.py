r"""Mock-up: the Paperdoll window with an Expand bar at its bottom; expanded it lists the game's own protection and
armour penalty values of the character (the same values as the player stats window: kwk.kOi Arrow .. Infliction,
Melee / Archery / Magic / Encumbrance), with the change since the last swap in green / red.
The paperdoll part is the owner's own screenshot (images/32.png, passed on the command line), cropped above his sketch.

  python -I 32bit/Server/tools/paperdoll_mockups.py <screenshot.png>
Renders Source/override_ui/paperdoll_mockups/paperdoll_expand.png.
"""
import os, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import actionbar_mockups as M
from PIL import Image, ImageDraw

SHOT = sys.argv[1] if len(sys.argv) > 1 else None   # the owner's paperdoll screenshot (was a chat session image, 32.png)
OUT = M.CLIENT_SRC + "/override_ui/paperdoll_mockups"
TEXT, DIM, ACCENT = M.TEXT, M.DIM, M.ACCENT
GOOD, BAD = (134, 239, 172, 255), (252, 165, 165, 255)
PROT = [("Physical", None), ("Slashing", (14.2, +3.1)), ("Piercing", (11.8, +2.4)), ("Bludgeoning", (9.6, -1.2)), ("Arrow", (12.5, +2.9)),
        ("Impact", (4.0, 0)), ("Magic", None), ("Fire", (6.3, 0)), ("Cold", (6.3, 0)), ("Lightning", (5.1, 0)), ("Acid", (5.0, 0)),
        ("Arcane", (3.2, 0)), ("Holy", (2.0, 0)), ("Unholy", (2.0, 0))]
PEN = [("Armour penalties", None), ("Melee", (2.0, +1.0)), ("Archery", (8.5, +3.5)), ("Magic", (22.0, +6.0)), ("Encumbrance", (31.4, +4.2)),
       ("Other protections", None), ("Malediction", (1.5, 0)), ("Mental", (1.5, 0)), ("Infliction", (1.5, 0))]


def panel(w, expanded=True, tip=True):
    rows = len(PROT)
    h = 26 + (14 * rows + 40 if expanded else 0)
    im = Image.new("RGBA", (w, h), (30, 33, 38, 255))
    d = ImageDraw.Draw(im)
    d.rectangle((0, 0, w - 1, 25), fill=(39, 43, 50, 255))
    d.line((0, 0, w, 0), fill=(58, 65, 75, 255))
    lab = ("Protections & armour penalties  " + ("^" if expanded else "v"))
    d.text((w / 2, 13), lab, font=M.font(M.FB, 12), fill=TEXT, anchor="mm")
    if not expanded:
        return im
    y0 = 34
    cw = w // 2
    for col, (title, items) in enumerate((("Protections", PROT), ("Armor penalties", PEN))):
        if col == 1:
            items = PEN[1:5] + PEN[5:]
        x = 10 + col * cw
        d.text((x, y0), title, font=M.font(M.FB, 13), fill=TEXT, anchor="lm")
        y = y0 + 16
        for name, val in items:
            if val is None:
                d.text((x, y + 7), name, font=M.font(M.FB, 10), fill=(156, 195, 255, 255), anchor="lm")
                y += 13
                continue
            v, delta = val
            d.text((x + 6, y + 7), name, font=M.font(M.FS, 11), fill=DIM, anchor="lm")
            d.text((x + cw - 44, y + 7), "%.2f" % v, font=M.font(M.FB, 11), fill=TEXT, anchor="rm")
            if delta:
                worse = delta < 0 if col == 0 else delta > 0          # a higher penalty is worse
                d.text((x + cw - 12, y + 7), "%+.1f" % delta, font=M.font(M.FB, 10), fill=BAD if worse else GOOD, anchor="rm")
            y += 13
        if col == 1:
            y += 8
            for t in ("Changes since your last", "armour swap: green better,", "red worse."):
                d.text((x, y + 7), t, font=M.font(M.FS, 10), fill=(107, 116, 131, 255), anchor="lm")
                y += 14
    if tip:
        tx, ty = cw - 10, y0 + 150
        lines = [("Slashing protection", TEXT), ("Less damage from slashing hits", DIM), ("(swords, axes). The game's own", DIM),
                 ("value - the same as Character stats.", DIM)]
        th = 12 + 18 * len(lines)
        d.rounded_rectangle((tx, ty, tx + 250, ty + th), radius=6, fill=(21, 24, 28, 250), outline=ACCENT)
        for i, (t, c) in enumerate(lines):
            d.text((tx + 10, ty + 7 + 18 * i), t, font=M.font(M.FS, 11), fill=c)
    return im


def main():
    if not SHOT:
        sys.exit("usage: paperdoll_mockups.py <paperdoll screenshot.png>")
    shot = Image.open(SHOT).convert("RGBA")
    doll = shot.crop((6, 6, shot.width - 10, 545))
    w = doll.width
    a = panel(w, expanded=False)
    b = panel(w, expanded=True, tip=False)
    left = Image.new("RGBA", (w, doll.height + a.height), (19, 22, 26, 255)); left.alpha_composite(doll, (0, 0)); left.alpha_composite(a, (0, doll.height))
    right = Image.new("RGBA", (w, doll.height + b.height), (19, 22, 26, 255)); right.alpha_composite(doll, (0, 0)); right.alpha_composite(b, (0, doll.height))
    W = 2 * w + 90
    H = right.height + 60
    sheet = Image.new("RGBA", (W, H), (19, 22, 26, 255))
    d = ImageDraw.Draw(sheet)
    d.text((30, 18), "Collapsed", font=M.font(M.FB, 14), fill=TEXT)
    d.text((60 + w, 18), "Expanded (live values)", font=M.font(M.FB, 14), fill=TEXT)
    sheet.alpha_composite(left, (30, 44))
    sheet.alpha_composite(right, (60 + w, 44))
    os.makedirs(OUT, exist_ok=True)
    sheet = sheet.resize((W * 2, H * 2), Image.LANCZOS)
    p = OUT + "/paperdoll_expand.png"
    sheet.save(p)
    print(p)


if __name__ == "__main__":
    main()
