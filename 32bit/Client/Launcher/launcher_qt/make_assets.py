r"""Build the launcher's art into Launcher\launcher_qt\assets\ (run once; the PNGs/ICO are checked in next to it).

  python -I 32bit\Client\Launcher\launcher_qt\make_assets.py [--root GAME_FOLDER]   (default 32bit\Client\Game)

  brand_*.png      the game's own brand textures (data\dev\dfdata\texture\dds\gui\dfui\brand\*.dds, made by
                   Server\tools\ui_skin.py) decoded with Server\tools\dds_preview.py, alpha kept
  mark_256.png     the brand mark (rounded tile, "D" + accent infinity) re-rendered at 256 px like ui_skin.py does
  app.ico          16..256 px icon from that mark (PyInstaller --icon and the window icon)
  hero.png         1400x820 background art: night sky, moon glow, three mountain ridges, fog bands, vignette
Needs Pillow (pip install pillow). Fonts: the Windows Segoe UI files, like ui_skin.py.
"""
import argparse
import math
import os
import pathlib
import random
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
OUT = os.path.join(HERE, "assets")
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi  # noqa: E402
sys.path.insert(0, str(dfi.SERVER_TOOLS32))

ACCENT = (59, 130, 246)
TEXT = (232, 236, 241)
BAR_BG = (39, 43, 50)
WINDOW_BORDER = (74, 82, 96)
FONT_BOLD = "C:/Windows/Fonts/segoeuib.ttf"


def convert_brand(root):
    from PIL import Image
    import dds_preview
    src = os.path.join(root, "data", "dev", "dfdata", "texture", "dds", "gui", "dfui", "brand")
    n = 0
    for f in sorted(os.listdir(src)) if os.path.isdir(src) else []:
        if not f.lower().endswith(".dds"):
            continue
        w, h, px = dds_preview.decode_dds(os.path.join(src, f))
        im = Image.new("RGBA", (w, h))
        im.putdata([tuple(int(round(c * 255)) for c in p) for p in px])
        im.save(os.path.join(OUT, "brand_" + f[:-4] + ".png"))
        n += 1
    print("brand textures converted: %d (from %s)" % (n, src))


def render_mark(size):
    from PIL import Image, ImageDraw, ImageFont
    ss = 4
    S = size * ss
    im = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    d = ImageDraw.Draw(im)
    r = max(3, S // 6)
    d.rounded_rectangle([0, 0, S - 1, S - 1], radius=r, fill=BAR_BG + (255,), outline=WINDOW_BORDER + (255,), width=max(1, S // 40))
    f = ImageFont.truetype(FONT_BOLD, int(S * 0.64))
    tw = d.textlength("D", font=f)
    d.text(((S - tw) / 2.0 - S * 0.08, S * 0.06), "D", font=f, fill=TEXT + (255,))
    fi = ImageFont.truetype(FONT_BOLD, int(S * 0.44))
    d.text((S * 0.44, S * 0.38), u"\u221e", font=fi, fill=ACCENT + (255,))
    return im.resize((size, size), Image.LANCZOS)


def ridge(width, base, amp, seed, rough=0.55):
    """Craggy mountain line by midpoint displacement (deterministic per seed). -> [(x, y)] every 4 px."""
    rnd = random.Random(seed)
    n = 256
    hs = [0.0] * (n + 1)
    hs[0], hs[n] = rnd.uniform(-0.3, 0.6), rnd.uniform(-0.3, 0.6)
    step, scale = n, 1.0
    while step > 1:
        half = step // 2
        for i in range(half, n, step):
            hs[i] = (hs[i - half] + hs[i + half]) / 2.0 + rnd.uniform(-scale, scale)
        step, scale = half, scale * rough
    lo, hi = min(hs), max(hs)
    pts = []
    for x in range(0, width + 1, 4):
        f = x / float(width) * n
        i = min(n - 1, int(f))
        v = hs[i] + (hs[i + 1] - hs[i]) * (f - i)
        pts.append((x, base - amp * (v - lo) / (hi - lo + 1e-9)))
    return pts


def draw_keep(w, h, pts, col):
    """A lone keep on the highest peak of the left half of a ridge, one lit window."""
    from PIL import Image, ImageDraw
    keep = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    kd = ImageDraw.Draw(keep)
    kx, ky = min(((x, y) for x, y in pts if w * 0.28 < x < w * 0.46), key=lambda p: p[1])
    kx, kb = int(kx), int(ky) + 12
    c = col + (255,)
    kd.rectangle([kx - 18, kb - 40, kx + 18, kb], fill=c)
    kd.rectangle([kx - 7, kb - 70, kx + 9, kb - 36], fill=c)
    for bx in range(-18, 19, 8):
        kd.rectangle([kx + bx, kb - 46, kx + bx + 4, kb - 40], fill=c)
    for bx in range(-7, 10, 6):
        kd.rectangle([kx + bx, kb - 76, kx + bx + 3, kb - 70], fill=c)
    kd.rectangle([kx - 1, kb - 60, kx + 3, kb - 54], fill=(250, 190, 110, 235))
    return keep


def render_hero(w=1400, h=820):
    from PIL import Image, ImageDraw, ImageFilter, ImageChops
    rnd = random.Random(1048)
    # sky gradient
    sky = Image.new("RGB", (w, h))
    top, mid, bot = (8, 11, 18), (17, 24, 38), (28, 36, 52)
    px = sky.load()
    for y in range(h):
        t = y / (h - 1.0)
        c = [int(top[i] + (mid[i] - top[i]) * min(1, t / 0.55)) if t < 0.55 else
             int(mid[i] + (bot[i] - mid[i]) * (t - 0.55) / 0.45) for i in range(3)]
        for x in range(w):
            px[x, y] = tuple(c)
    img = sky.convert("RGBA")
    # stars
    st = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    sd = ImageDraw.Draw(st)
    for _ in range(420):
        x, y = rnd.randrange(w), int(rnd.random() ** 1.6 * h * 0.62)
        a = rnd.randint(40, 190)
        s = 1 if rnd.random() < 0.9 else 2
        sd.ellipse([x, y, x + s, y + s], fill=(200, 215, 255, a))
    img = Image.alpha_composite(img, st)
    # moon glow (accent tinted) + moon disc
    glow = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    gd = ImageDraw.Draw(glow)
    mx, my = int(w * 0.50), int(h * 0.20)
    for r, a in ((330, 26), (220, 34), (140, 46), (90, 60)):
        gd.ellipse([mx - r, my - r, mx + r, my + r], fill=(90, 140, 230, a))
    glow = glow.filter(ImageFilter.GaussianBlur(60))
    img = Image.alpha_composite(img, glow)
    moon = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    md = ImageDraw.Draw(moon)
    md.ellipse([mx - 46, my - 46, mx + 46, my + 46], fill=(214, 224, 240, 235))
    md.ellipse([mx - 30, my - 52, mx + 62, my + 40], fill=(0, 0, 0, 0))      # crescent cut
    moon = moon.filter(ImageFilter.GaussianBlur(1.2))
    img = Image.alpha_composite(img, moon)
    # ridges back to front, each followed by a fog band
    layers = [(h * 0.66, 260, 7, (30, 40, 58)), (h * 0.78, 190, 11, (21, 28, 41)), (h * 0.93, 120, 23, (12, 16, 24))]
    for i, (base, amp, seed, col) in enumerate(layers):
        lay = Image.new("RGBA", (w, h), (0, 0, 0, 0))
        ld = ImageDraw.Draw(lay)
        pts = ridge(w, base, amp, seed)
        ld.polygon(pts + [(w, h), (0, h)], fill=col + (255,))
        # rim light on the side facing the moon
        rim = Image.new("RGBA", (w, h), (0, 0, 0, 0))
        ImageDraw.Draw(rim).line(pts, fill=(110, 150, 220, 70 - i * 18), width=2)
        lay = Image.alpha_composite(lay, rim.filter(ImageFilter.GaussianBlur(1)))
        img = Image.alpha_composite(img, lay)
        if i == 1:
            img = Image.alpha_composite(img, draw_keep(w, h, pts, col))
        fog = Image.new("RGBA", (w, h), (0, 0, 0, 0))
        fd = ImageDraw.Draw(fog)
        fy = int(base + 10)
        for k in range(14):
            x0 = rnd.randrange(-200, w)
            fd.ellipse([x0, fy - 26 + rnd.randrange(-18, 18), x0 + rnd.randrange(260, 620), fy + 30 + rnd.randrange(-10, 20)],
                       fill=(120, 140, 175, 22 - i * 4))
        img = Image.alpha_composite(img, fog.filter(ImageFilter.GaussianBlur(28)))
    # vignette
    vig = Image.new("L", (w, h), 0)
    vd = ImageDraw.Draw(vig)
    vd.ellipse([-w * 0.25, -h * 0.35, w * 1.25, h * 1.35], fill=255)
    vig = vig.filter(ImageFilter.GaussianBlur(120))
    dark = Image.new("RGBA", (w, h), (4, 6, 10, 255))
    img = Image.composite(img, dark, vig)
    # fine grain
    noise = Image.effect_noise((w, h), 10).convert("L")
    img = Image.blend(img, Image.merge("RGBA", (noise, noise, noise, Image.new("L", (w, h), 255))), 0.025)
    return img.convert("RGB")


def render_chevron(size=12):
    """The combo box arrow (QSS needs an image file)."""
    from PIL import Image, ImageDraw
    S = size * 4
    im = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    ImageDraw.Draw(im).line([(S * 0.18, S * 0.36), (S * 0.5, S * 0.68), (S * 0.82, S * 0.36)], fill=(154, 164, 177, 255),
                            width=int(S * 0.13), joint="curve")
    return im.resize((size, size), Image.LANCZOS)


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--root", default=str(dfi.GAME32))
    a = ap.parse_args()
    os.makedirs(OUT, exist_ok=True)
    convert_brand(a.root)
    mark = render_mark(256)
    mark.save(os.path.join(OUT, "mark_256.png"))
    mark.save(os.path.join(OUT, "app.ico"), sizes=[(16, 16), (24, 24), (32, 32), (48, 48), (64, 64), (128, 128), (256, 256)])
    render_hero().save(os.path.join(OUT, "hero.png"), optimize=True)
    render_chevron().save(os.path.join(OUT, "chevron_down.png"))
    for f in sorted(os.listdir(OUT)):
        print("  %-24s %8d bytes" % (f, os.path.getsize(os.path.join(OUT, f))))


if __name__ == "__main__":
    main()
