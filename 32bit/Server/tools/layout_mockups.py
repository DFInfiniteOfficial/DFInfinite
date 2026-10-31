r"""Mock-up of the default UI layout (DfUiLayout.plan, same arithmetic) at 1920 x 1080 and 1280 x 720 (and 3840 x 2160
for the 4K check). Window sizes are the New UI's: menu bar 668 x 40, compass 144 x 64, minimap 264 x 276, chat 527 x 170,
action bar 10 x 1 @ 44 px 488 x 98, description 200 x 100.

  python -I 32bit/Server/tools/layout_mockups.py
Renders Source/override_ui/layout_mockups/default_<W>x<H>.png.
"""
import os, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import actionbar_mockups as M
from PIL import Image, ImageDraw

OUT = M.CLIENT_SRC + "/override_ui/layout_mockups"
NAMES = ["Main menu bar", "Compass", "Minimap", "Chat (Public ... System)", "Action bar 10 x 1, set 1", "Description"]
SIZES = [(668, 40), (144, 64), (264, 276), (527, 170), (488, 98), (200, 100)]
M_ = 8


def plan(W, H, sizes):
    r = [[0, 0, w, h] for w, h in sizes]
    MENU, COMPASS, MINIMAP, CHAT, HOTBAR, DESC = range(6)
    r[MENU][0], r[MENU][1] = (W - r[MENU][2]) // 2, 0
    r[COMPASS][0], r[COMPASS][1] = (W - r[COMPASS][2]) // 2, r[MENU][3] + 4
    r[MINIMAP][0], r[MINIMAP][1] = W - r[MINIMAP][2] - M_, M_
    if r[MINIMAP][0] < r[MENU][0] + r[MENU][2] + M_:
        r[MINIMAP][1] = r[MENU][3] + 4
    r[HOTBAR][0], r[HOTBAR][1] = (W - r[HOTBAR][2]) // 2, H - r[HOTBAR][3] - M_
    side = r[HOTBAR][0] - 2 * M_
    r[CHAT][2] = max(240, min(r[CHAT][2], side))
    r[CHAT][0], r[CHAT][1] = M_, H - r[CHAT][3] - M_
    r[DESC][0], r[DESC][1] = W - r[DESC][2] - M_, H - r[DESC][3] - M_
    if r[DESC][0] < r[HOTBAR][0] + r[HOTBAR][2] + M_:
        r[DESC][1] = r[HOTBAR][1] - r[DESC][3] - M_
    if r[CHAT][0] + r[CHAT][2] > r[HOTBAR][0] - M_:
        r[CHAT][1] = r[HOTBAR][1] - r[CHAT][3] - M_
    return r


def overlaps(a, b):
    return a[0] < b[0] + b[2] and b[0] < a[0] + a[2] and a[1] < b[1] + b[3] and b[1] < a[1] + a[3]


def render(W, H, scale):
    r = plan(W, H, SIZES)
    for i in range(6):
        for j in range(i + 1, 6):
            assert not overlaps(r[i], r[j]), (W, H, NAMES[i], NAMES[j])
        assert r[i][0] >= 0 and r[i][1] >= 0 and r[i][0] + r[i][2] <= W and r[i][1] + r[i][3] <= H, (W, H, NAMES[i])
    im = Image.new("RGBA", (W, H), (60, 52, 44, 255))
    d = ImageDraw.Draw(im)
    for y in range(0, H, 8):                                   # a stand-in for the world: sky to ground
        t = y / H
        c = (int(150 - 90 * t), int(105 - 40 * t), int(70 - 20 * t), 255) if t < 0.62 else (int(70 - 15 * t), int(78 - 10 * t), int(60 - 10 * t), 255)
        d.rectangle((0, y, W, y + 8), fill=c)
    f = M.font(M.FB, max(14, int(13 / scale)))
    for i, (x, y, w, h) in enumerate(r):
        d.rounded_rectangle((x, y, x + w, y + h), radius=6, fill=(30, 33, 38, 245), outline=(74, 82, 96, 255), width=max(1, int(1 / scale)))
        d.rectangle((x, y, x + w, y + min(18, h // 3)), fill=(39, 43, 50, 255))
        d.text((x + w / 2, y + h / 2), NAMES[i], font=f, fill=M.TEXT, anchor="mm")
        if i == 4:
            for k in range(10):
                sx = x + 12 + k * 46
                d.rectangle((sx, y + 42, sx + 44, y + 86), outline=(90, 100, 115, 255))
    d.text((W / 2, H / 2), "%d x %d" % (W, H), font=M.font(M.FB, int(28 / scale)), fill=(255, 255, 255, 160), anchor="mm")
    im = im.resize((int(W * scale), int(H * scale)), Image.LANCZOS)
    os.makedirs(OUT, exist_ok=True)
    p = OUT + "/default_%dx%d.png" % (W, H)
    im.save(p)
    return p


if __name__ == "__main__":
    for W, H, s in ((1920, 1080, 0.6), (1280, 720, 0.9), (3840, 2160, 0.3), (1024, 768, 1.0)):
        print(render(W, H, s))
