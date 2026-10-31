r"""Check render of the minimap window with the recall strip after the 2026-10-22 fix (owner crop images/34.png: buttons cut
off, the strip transparent, the window not grown, the coordinates doubled). A port of the client's numbers:
  DfUiMinimapWindow.b()        the jar's 160..400 limits apply to the window minus the strip (BAR_H 52)
  DfUiMinimapWindow.sizeOnce() once per character: grow until the map is about square (map height >= map width - 24)
  DfUiMinimapBody.layout()     map = client minus the strip; opaque strip = the bottom 52 px; band = the map's bottom 34 px
  DfUiRecallBar.place()        44 px buttons at x 4 / centre / w - 48, y 4
  khq.layout()                 region name at y 4, coordinates under it, both centred on 400 px boxes
  DfUiMinimapWindow.fitTitle()  the title shortens ("Map 300%", "Map", nothing) when it would run under the controls
Window chrome = the minimap frame's insets (8 / 20 / 8 / 14). Asserts: the strip and all three buttons lie inside the
client area, the strip is opaque, the map keeps >= 108 px, labels inside the map, nothing overlaps.

  python -I 32bit/Server/tools/minimap_strip_check.py
Renders Source/override_ui/recall_mockups/minimap_strip_sizes.png.
"""
import os, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import actionbar_mockups as M
import citybuilder_maps as CM
from PIL import Image, ImageDraw, ImageEnhance, ImageFont

OUT = M.CLIENT_SRC + "/override_ui/recall_mockups"
BAR_H, BTN, BAND_H = 52, 44, 34
IL, IT, IR, IB = 8, 20, 8, 14
MIN, MAX = 160, 400
FLAT = (30, 33, 38, 255)                      # DfAdminSkin flatWindow


def constrain(W, H):
    """DfUiMinimapWindow.b: super.b(W, H - 52) + 52 (the jar clamps the window to 160..400)"""
    return max(MIN, min(MAX, W)), max(MIN, min(MAX, H - BAR_H)) + BAR_H


def grow_once(W, H):
    cw, ch = W - IL - IR, H - IT - IB
    mapW, mapH = cw, ch - BAR_H
    if mapH < mapW - 24:
        H += mapW - mapH
    return constrain(W, H)


def render(W, H, title, channel=False):
    cw, ch = W - IL - IR, H - IT - IB
    mapH = max(40, ch - BAR_H)
    im = Image.new("RGBA", (W, H), (0, 0, 0, 0))
    d = ImageDraw.Draw(im)
    d.rounded_rectangle((0, 0, W - 1, H - 1), radius=6, fill=(33, 32, 41, 255), outline=(74, 82, 96, 255))
    # frame controls as in the owner's crop (4 controls, 20 px pitch, the leftmost at W - 92); the title starts at the
    # frame's caption inset 42 and is fitted like DfUiMinimapWindow.fitTitle: full, "Map 300%", "Map", nothing
    left = W - 92
    tf = ImageFont.truetype("C:/Windows/Fonts/tahomabd.ttf", 11)
    room = left - 42 - 6
    title = next((t for t in ("Minimap (300%)", "Map 300%", "Map", "") if d.textlength(t, font=tf) <= room), "")
    d.text((42, 10), title, font=tf, fill=M.TEXT, anchor="lm")
    assert 42 + d.textlength(title, font=tf) <= left - 4, ("title under the controls", W)
    for i, n in enumerate(("transparency", "options", "sticky_yes", "close")):
        im.alpha_composite(M.load("gui/dfui/button/%s.dds" % n, (11, 11)), (left + 4 + i * 20, 5))
    _, pic, _ = CM.picture(CM.CITY + "/mar shral.xml")
    side = max(cw, mapH)
    pic = ImageEnhance.Brightness(pic.resize((side, side))).enhance(1.3).convert("RGBA")
    pic = pic.crop(((side - cw) // 2, (side - mapH) // 2, (side - cw) // 2 + cw, (side - mapH) // 2 + mapH))
    im.alpha_composite(pic, (IL, IT))
    # khq labels: centred on 400 px boxes at (cw - 400) / 2, y 4 and under it (the map clips them)
    cx = IL + cw // 2
    layer = Image.new("RGBA", (cw, mapH), (0, 0, 0, 0))
    ld = ImageDraw.Draw(layer)
    ld.text((cw // 2, 4 + 9), "Mar Shral", font=M.font(M.FB, 15), fill=M.TEXT, anchor="mm", stroke_width=2, stroke_fill=(0, 0, 0, 255))
    ld.text((cw // 2, 4 + 26), "0\u00b0 43' 1'' E  24' 16'' S", font=M.font(M.FB, 11), fill=M.TEXT, anchor="mm", stroke_width=2, stroke_fill=(0, 0, 0, 255))
    im.alpha_composite(layer, (IL, IT))
    d.polygon([(cx, IT + mapH // 2 - 7), (cx - 5, IT + mapH // 2 + 5), (cx + 5, IT + mapH // 2 + 5)], fill=M.ACCENT)
    if channel:
        by = IT + mapH - BAND_H
        d.rectangle((IL, by, IL + cw - 1, IT + mapH - 1), fill=FLAT)
        d.text((IL + 8, by + 3), "Recalling to the bindstone...", font=M.font(M.FB, 11), fill=M.TEXT)
        d.text((IL + cw - 48, by + 3), "7 s", font=M.font(M.FB, 11), fill=M.ACCENT)
        d.rectangle((IL + 8, by + 22, IL + cw - 9, by + 28), fill=(52, 58, 68, 255))
        d.rectangle((IL + 8, by + 22, IL + 8 + int((cw - 16) * 0.3), by + 28), fill=M.ACCENT)
    sy = IT + mapH
    d.rectangle((IL, sy, IL + cw - 1, sy + BAR_H - 1), fill=FLAT)       # opaque strip
    xs = [4, (cw - BTN) // 2, cw - BTN - 4]
    boxes = []
    for kind, x in zip(("bind", "house", "capital"), xs):
        bx, by = IL + x, sy + (BAR_H - BTN) // 2
        d.rounded_rectangle((bx, by, bx + BTN - 1, by + BTN - 1), radius=6, fill=(36, 40, 47, 255),
                            outline=M.ACCENT if (channel and kind == "bind") else (58, 65, 75, 255), width=2 if (channel and kind == "bind") else 1)
        im.alpha_composite(M.load("gui/dfui/hud/rc_%s_normal.dds" % kind).resize((32, 32)), (bx + 6, by + 6))
        boxes.append((bx, by, bx + BTN, by + BTN))
    # checks
    assert sy + BAR_H == IT + ch, ("strip not at the client bottom", W, H)
    for (x0, y0, x1, y1) in boxes:
        assert IL <= x0 and x1 <= IL + cw and sy <= y0 and y1 <= IT + ch, ("button outside the strip", W, H, x0, y0)
    for a, b in zip(boxes, boxes[1:]):
        assert a[2] <= b[0], ("buttons overlap", W, H)
    assert mapH >= MIN - IT - IB, ("map too small", W, H, mapH)
    assert 4 + 26 + 8 < mapH - (BAND_H if channel else 0), ("labels run into the band", W, H)
    return im


def main():
    cases = []
    for label, (w, h), ch in (("default 256x308", (256, 308), False),
                               ("owner's saved 290x310", (290, 310), False),
                               ("smallest (drag to the limit)", (100, 100), False),
                               ("largest (drag to the limit)", (900, 900), False),
                               ("default, channelling", (256, 308), True)):
        W, H = constrain(w, h)
        G = grow_once(W, H)
        cases.append(("%s -> %dx%d" % (label, G[0], G[1]), render(G[0], G[1], label, ch)))
    pad = 30
    Wt = pad + sum(max(im.width, 230) + pad for _, im in cases)
    Ht = 50 + max(im.height for _, im in cases) + pad
    sheet = Image.new("RGBA", (Wt, Ht), (78, 70, 58, 255))
    d = ImageDraw.Draw(sheet)
    x = pad
    for t, im in cases:
        d.text((x, 16), t, font=M.font(M.FB, 12), fill=M.TEXT)
        sheet.alpha_composite(im, (x, 44))
        x += max(im.width, 230) + pad
    out = OUT + "/minimap_strip_sizes.png"
    sheet.save(out)
    print(out)


if __name__ == "__main__":
    main()
