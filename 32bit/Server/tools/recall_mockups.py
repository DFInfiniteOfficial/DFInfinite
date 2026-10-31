r"""Mock-up: three recall buttons along the minimap's bottom edge (Bindstone, House, Capital), placeholder icons in the
New UI theme. States: ready, cooling (radial sweep + time left), unavailable (no house), channelling (progress).
The command / API is not wired yet (the holdings agent defines it in Source/notes/recalls.md).

  python -I 32bit/Server/tools/recall_mockups.py
Renders Source/override_ui/recall_mockups/recall_buttons.png.
"""
import math, os, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import actionbar_mockups as M
import citybuilder_maps as CM
from PIL import Image, ImageDraw, ImageEnhance

OUT = M.CLIENT_SRC + "/override_ui/recall_mockups"
TEXT, DIM, ACCENT = M.TEXT, M.DIM, M.ACCENT
WIN, BAR, BORDER, CARD = (30, 33, 38, 255), (39, 43, 50, 255), (74, 82, 96, 255), (42, 47, 55, 255)
MUTED = (107, 116, 131, 255)
OK = (34, 197, 94, 255)
BTN = 44                      # button side
MAP = 256


def glyph(kind, size, col):
    """placeholder icons: a bindstone (standing stone with a rune), a house, a capital (keep with a banner)"""
    im = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    d = ImageDraw.Draw(im)
    s = size / 32.0
    if kind == "bind":
        d.polygon([(11 * s, 27 * s), (13 * s, 6 * s), (19 * s, 4 * s), (22 * s, 27 * s)], fill=col)
        d.line([(16 * s, 10 * s), (16 * s, 21 * s)], fill=(30, 33, 38, 255), width=max(1, int(2 * s)))
        d.line([(13 * s, 14 * s), (19 * s, 17 * s)], fill=(30, 33, 38, 255), width=max(1, int(2 * s)))
        d.rectangle((8 * s, 26 * s, 25 * s, 28 * s), fill=col)
    elif kind == "house":
        d.polygon([(5 * s, 15 * s), (16 * s, 5 * s), (27 * s, 15 * s)], fill=col)
        d.rectangle((8 * s, 15 * s, 24 * s, 27 * s), fill=col)
        d.rectangle((14 * s, 19 * s, 18 * s, 27 * s), fill=(30, 33, 38, 255))
    else:
        d.rectangle((6 * s, 13 * s, 26 * s, 27 * s), fill=col)
        for x in (6, 11, 16, 21):
            d.rectangle((x * s, 10 * s, (x + 3) * s, 13 * s), fill=col)
        d.line([(16 * s, 3 * s), (16 * s, 12 * s)], fill=col, width=max(1, int(1.5 * s)))
        d.polygon([(16 * s, 3 * s), (23 * s, 5 * s), (16 * s, 7 * s)], fill=ACCENT)
        d.rectangle((14 * s, 20 * s, 18 * s, 27 * s), fill=(30, 33, 38, 255))
    return im


def button(im, x, y, kind, state, frac=0.0, label=""):
    d = ImageDraw.Draw(im)
    fill = (36, 40, 47, 255)
    edge = ACCENT if state == "channel" else (58, 65, 75, 255)
    d.rounded_rectangle((x, y, x + BTN, y + BTN), radius=6, fill=fill, outline=edge, width=2 if state == "channel" else 1)
    col = (232, 236, 241, 255) if state in ("ready", "channel") else (120, 128, 140, 255)
    g = glyph(kind, BTN - 12, col)
    im.alpha_composite(g, (x + 6, y + 6))
    if state == "cool":                                        # the action bar's radial sweep: dark pie over the rest
        layer = Image.new("RGBA", im.size, (0, 0, 0, 0))
        ld = ImageDraw.Draw(layer)
        ld.pieslice((x - 10, y - 10, x + BTN + 10, y + BTN + 10), -90, -90 + 360 * frac, fill=(0, 0, 0, 150))
        mask = Image.new("L", im.size, 0)
        ImageDraw.Draw(mask).rounded_rectangle((x + 1, y + 1, x + BTN - 1, y + BTN - 1), radius=6, fill=255)
        im.paste(Image.alpha_composite(im.crop((0, 0) + im.size), layer), (0, 0), mask)
        d = ImageDraw.Draw(im)
        f = M.font(M.FB, 11)                                     # time left on the action bar's dark count badge
        bw = int(d.textlength(label, font=f)) + 8
        M.badge(im, d, label, int(x + (BTN - bw) / 2), y + BTN - 18, bw, 15, f, TEXT)
    if state == "off":
        d.line((x + 8, y + BTN - 8, x + BTN - 8, y + 8), fill=(239, 68, 68, 200), width=2)


def minimap(im, x, y, states, channel=None, tip=None):
    d = ImageDraw.Draw(im)
    W, H = MAP + 8, 18 + MAP + 8 + BTN + 10
    d.rounded_rectangle((x, y, x + W, y + H), radius=6, fill=WIN, outline=BORDER)
    d.rectangle((x + 1, y + 1, x + W - 1, y + 17), fill=BAR)
    d.text((x + 8, y + 9), "Minimap [300%]", font=M.font(M.FS, 11), fill=DIM, anchor="lm")
    for i, n in enumerate(("transparency", "sticky_no", "close")):
        im.alpha_composite(M.load("gui/dfui/button/%s.dds" % n, (11, 11)), (x + W - 52 + i * 17, y + 4))
    _, pic, _ = CM.picture(CM.CITY + "/mar shral.xml")
    pic = ImageEnhance.Brightness(pic.resize((MAP, MAP))).enhance(1.4).convert("RGBA")
    im.alpha_composite(pic, (x + 4, y + 18))
    d.ellipse((x + 4 + MAP / 2 - 4, y + 18 + MAP / 2 - 4, x + 4 + MAP / 2 + 4, y + 18 + MAP / 2 + 4), fill=ACCENT)
    by = y + 18 + MAP + 6
    xs = [x + 4, x + 4 + (MAP - BTN) // 2, x + 4 + MAP - BTN]       # left / centre / right
    for (kind, st, frac, lab), bx in zip(states, xs):
        button(im, bx, by, kind, st, frac, lab)
    if channel:                                                # a band over the bottom of the map: never over a button
        kind, secs, left = channel
        band_y = y + 18 + MAP - 34
        layer = Image.new("RGBA", im.size, (0, 0, 0, 0))
        ImageDraw.Draw(layer).rectangle((x + 4, band_y, x + 4 + MAP, y + 18 + MAP), fill=(15, 17, 20, 215))
        im.alpha_composite(layer)
        d = ImageDraw.Draw(im)
        d.text((x + 12, band_y + 10), "Recalling to the bindstone...", font=M.font(M.FB, 11), fill=TEXT, anchor="lm")
        d.text((x + MAP - 4, band_y + 10), "%d s" % left, font=M.font(M.FB, 11), fill=ACCENT, anchor="rm")
        d.rounded_rectangle((x + 12, band_y + 21, x + MAP - 4, band_y + 28), radius=3, fill=(52, 58, 68, 255))
        d.rounded_rectangle((x + 12, band_y + 21, x + 12 + (MAP - 16) * (1 - left / secs), band_y + 28), radius=3, fill=ACCENT)
    if tip:
        tx, ty, lines = tip
        h = 12 + 18 * len(lines)
        d.rounded_rectangle((tx, ty, tx + 300, ty + h), radius=6, fill=(21, 24, 28, 250), outline=ACCENT)
        for i, (t, c) in enumerate(lines):
            d.text((tx + 10, ty + 7 + 18 * i), t, font=M.font(M.FS, 12), fill=c)
    return W, H


def main():
    W, H = 1260, 520
    im = Image.new("RGBA", (W, H), (19, 22, 26, 255))
    d = ImageDraw.Draw(im)
    heads = ["All three ready (hover: what it does)", "Capital cooling, no house, House...", "Channelling a bindstone recall"]
    d.text((30, 16), heads[0], font=M.font(M.FB, 13), fill=TEXT)
    minimap(im, 30, 44, [("bind", "ready", 0, ""), ("house", "ready", 0, ""), ("capital", "ready", 0, "")],
            tip=(40, 380, [("Bindstone Recall", TEXT), ("Back to your bindstone: Mar Shral bindstone.", DIM),
                            ("Channel 10 s, standing still. Cooldown 10 min.", DIM), ("Ready.", (34, 197, 94, 255))]))
    d.text((450, 16), "Cooling, unavailable", font=M.font(M.FB, 13), fill=TEXT)
    minimap(im, 450, 44, [("bind", "cool", 0.35, "3:30"), ("house", "off", 0, ""), ("capital", "cool", 0.7, "42:10")],
            tip=(560, 400, [("House Recall - unavailable", TEXT), ("You do not own a house yet.", DIM), ("Buy or build one to recall to it.", DIM)]))
    d.text((870, 16), heads[2], font=M.font(M.FB, 13), fill=TEXT)
    minimap(im, 870, 44, [("bind", "channel", 0, ""), ("house", "ready", 0, ""), ("capital", "cool", 0.7, "42:10")],
            channel=("bind", 10, 6))
    os.makedirs(OUT, exist_ok=True)
    im = im.resize((W * 2, H * 2), Image.NEAREST)
    p = OUT + "/recall_buttons.png"
    im.save(p)
    print(p)


if __name__ == "__main__":
    main()
