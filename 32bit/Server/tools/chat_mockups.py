r"""Mock-up: one chat window with System as a tab and FPS / Ping in its title bar; the main menu bar always opaque.
Before / after in one picture. Renders Source/override_ui/chat_mockups/chat_1_merged.png.

  python -I 32bit/Server/tools/chat_mockups.py
"""
import os, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import actionbar_mockups as M
from PIL import Image, ImageDraw

OUT = M.CLIENT_SRC + "/override_ui/chat_mockups"
FB, FS = M.FB, M.FS
TEXT, DIM, ACCENT = M.TEXT, M.DIM, M.ACCENT
BAR, WIN, BORDER = (39, 43, 50, 255), (30, 33, 38, 255), (74, 82, 96, 255)


def world(w, h):
    im = Image.new("RGBA", (w, h), (52, 70, 58, 255))
    d = ImageDraw.Draw(im)
    for i in range(0, h, 6):                                       # a stand-in for the 3D world: a soft gradient
        c = (52 + i // 12, 70 + i // 20, 58 + i // 16, 255)
        d.rectangle((0, i, w, i + 6), fill=c)
    return im


def chat(im, x, y, w, h, title, tabs, active, lines, alpha=235):
    layer = Image.new("RGBA", im.size, (0, 0, 0, 0))
    d = ImageDraw.Draw(layer)
    d.rounded_rectangle((x, y, x + w, y + h), radius=6, fill=WIN[:3] + (alpha,), outline=BORDER)
    d.rounded_rectangle((x, y, x + w, y + 24), radius=6, fill=BAR)
    d.text((x + 10, y + 12), title, font=M.font(FB, 12), fill=TEXT, anchor="lm")
    d.text((x + w - 14, y + 12), "x", font=M.font(FB, 12), fill=DIM, anchor="mm")
    tx = x + 6
    for i, t in enumerate(tabs):
        tw = d.textlength(t, font=M.font(FB, 11)) + 18
        on = i == active
        d.rounded_rectangle((tx, y + 28, tx + tw, y + 48), radius=4, fill=(31, 58, 102, 255) if on else (44, 49, 57, 255),
                            outline=ACCENT if on else BORDER)
        d.text((tx + tw / 2, y + 38), t, font=M.font(FB, 11), fill=TEXT if on else DIM, anchor="mm")
        tx += tw + 4
    for i, (who, t, c) in enumerate(lines):
        d.text((x + 10, y + 60 + i * 17), who, font=M.font(FB, 11), fill=c, anchor="lm")
        d.text((x + 10 + d.textlength(who, font=M.font(FB, 11)) + 6, y + 60 + i * 17), t, font=M.font(FS, 11), fill=TEXT, anchor="lm")
    d.rounded_rectangle((x + 6, y + h - 26, x + w - 6, y + h - 6), radius=4, fill=(21, 24, 28, 255), outline=BORDER)
    im.alpha_composite(layer)


def menubar(im, x, y, w, alpha):
    layer = Image.new("RGBA", im.size, (0, 0, 0, 0))
    d = ImageDraw.Draw(layer)
    d.rounded_rectangle((x, y, x + w, y + 34), radius=6, fill=BAR[:3] + (alpha,), outline=BORDER[:3] + (alpha,))
    d.text((x + 14, y + 17), "D", font=M.font(FB, 16), fill=ACCENT[:3] + (alpha,), anchor="mm")
    for i in range(15):
        cx = x + 40 + i * 30
        d.rounded_rectangle((cx, y + 7, cx + 20, y + 27), radius=4, fill=(90, 100, 115, alpha))
    im.alpha_composite(layer)


def main():
    W, H = 1180, 520
    im = Image.new("RGBA", (W, H), (19, 22, 26, 255))
    d = ImageDraw.Draw(im)
    for k, (label, x0) in enumerate((("Today: two windows, a see-through menu bar", 20), ("New: one Chat window, System is a tab, FPS / Ping in its title; menu bar always opaque", 600))):
        d.text((x0, 18), label, font=M.font(FB, 14), fill=TEXT)
        im.alpha_composite(world(560, 450), (x0, 50))
    menubar(im, 40, 64, 500, 120)
    chat(im, 40, 300, 320, 200, "Chat", ["Public", "Clan", "Local"], 0,
         [("[Aldric]", "anyone up for Mar Shral?", (156, 195, 255, 255)), ("[Kara]", "on my way", (156, 195, 255, 255))])
    chat(im, 370, 300, 220, 200, "System - Ping:  23", ["System"], 0,
         [("", "Welcome to Darkfall", TEXT), ("", "You gained 0.1 in Fire Magic", DIM)])
    menubar(im, 620, 64, 500, 255)
    chat(im, 620, 300, 400, 200, "Chat - FPS:  60 - Ping:  23", ["Public", "Clan", "Local", "System"], 0,
         [("[Aldric]", "anyone up for Mar Shral?", (156, 195, 255, 255)), ("[Kara]", "on my way", (156, 195, 255, 255)),
          ("", "(System tab: welcome, skill gains, notices)", DIM)])
    d.text((620, 115), "menu bar: 100 % opacity, no transparency slider", font=M.font(FS, 12), fill=TEXT)
    d.text((620, 510 - 6), "FPS: Options > Display FPS (on by default, can be switched off)", font=M.font(FS, 11), fill=DIM, anchor="lm")
    os.makedirs(OUT, exist_ok=True)
    im = im.resize((W * 2, H * 2), Image.NEAREST)
    im.save(OUT + "/chat_1_merged.png")
    print(OUT + "/chat_1_merged.png")


if __name__ == "__main__":
    main()
