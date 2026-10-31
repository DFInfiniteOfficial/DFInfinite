r"""Check renders of the map sharing pass (2026-10-23, Source/notes/ui_overhaul.md 6h, Source/notes/map_sharing.md):
the bigger World Map (nearly full screen), clan / party member dots, the player's own marker (bright arrow + pulse ring) on
light and dark ground, the "Share my position" switch, the Clan & party / Player houses legend rows, the minimap with dots
(one on the map, one clamped to the edge) and its pulse. Same art (gui/dfui/hud/*.dds painted by ui_skin.py) and the same
numbers as the client (DfUiWorldMapView, DfUiShareToggle, DfUiMapLegend, DfUiMinimapBody); text measured with the game's
real metrics (newui_metrics: sizes are points). Exit 1 when a text does not fit its box.

  python -I 32bit/Server/tools/mapsharing_mockups.py
Writes Source/override_ui/worldmap_mockups/mapsharing_*.png.
"""
import math, os, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import worldmap_mockups as WM
import newui_metrics as NM
from PIL import Image, ImageDraw

OUT = WM.OUT
TEXT, DIM = WM.TEXT, WM.DIM
fails = []


def fit(what, text, px, weight, room):
    w = NM.need(text, px, weight)
    if w > room:
        fails.append("%s: '%s' needs %.0f px, has %d" % (what, text, w, room))
    return w


def me_frame(dx, dy):
    a = math.atan2(dx, -dy)
    return int(round(a / (math.pi / 8))) % 16


def draw_me(pic, x, y, facing_deg, ph, rmin=30, rmax=76, alpha=0.8, arrow=True):
    s = (rmin + int((rmax - rmin) * ph)) & ~1
    ring = WM.art("map_me_ring").resize((s, s), Image.LANCZOS)
    a = alpha * (1 - ph)
    r, g, b, al = ring.split()
    ring.putalpha(al.point(lambda v: int(v * a)))
    pic.alpha_composite(ring, (int(x) - s // 2, int(y) - s // 2))
    if arrow:
        k = me_frame(math.sin(math.radians(facing_deg)), -math.cos(math.radians(facing_deg)))
        pic.alpha_composite(WM.art("map_me_%02d" % k), (int(x) - 16, int(y) - 16))


def dot(pic, x, y, kind, alpha=1.0):
    im = WM.art("map_member_party" if kind == "p" else "map_member_clan")
    if alpha < 1:
        r, g, b, al = im.split()
        im.putalpha(al.point(lambda v: int(v * alpha)))
    pic.alpha_composite(im, (int(x) - im.width // 2, int(y) - im.height // 2))


def toggle(im, x, y, on):
    """DfUiShareToggle: 172 x 30 card, glyph at 9, text from 31, switch 28 x 14 at the right (9 in)"""
    W, H, SW, SH = 172, 30, 28, 14
    d = ImageDraw.Draw(im)
    d.rounded_rectangle((x, y, x + W - 1, y + H - 1), radius=8, fill=(42, 47, 55, 255), outline=(58, 65, 75, 255))
    im.alpha_composite(WM.art("map_share_on" if on else "map_share_off"), (x + 9, y + (H - 16) // 2))
    label = "Sharing position" if on else "Not sharing"
    room = W - 31 - SW - 14
    fit("share switch label", label, 12, 700, room)
    d.text((x + 31, y + H / 2), label, font=NM.font(12, 700), fill=TEXT if on else DIM, anchor="lm")
    sx, sy = x + W - SW - 9, y + (H - SH) // 2
    im.alpha_composite(WM.art("map_switch_on" if on else "map_switch_off"), (sx, sy))


ROWS = [("members", "Clan & party"), ("houses", "Player houses"), ("capital", "Racial capitals"), ("racial", "Racial cities"),
        ("clan", "Clan cities"), ("hamlet", "Hamlets"), ("dungeon", "Dungeon entrances"), ("chaos", "Chaos bindstones"), ("spawns", "Monster spawns")]


def legend(im, x, y, layers, counts):
    """DfUiMapLegend after 6h: W 224, header 34, 9 rows of 24, spawn key 24 + 8 x 17 (house key only once there are houses)"""
    W, HEAD, ROW = 224, 34, 24
    h = HEAD + ROW * len(ROWS) + 6 + ((24 + 8 * 17 + 6) if "spawns" in layers else 0)
    d = ImageDraw.Draw(im)
    d.rounded_rectangle((x, y, x + W - 1, y + h - 1), radius=8, fill=(42, 47, 55, 255), outline=(58, 65, 75, 255))
    fit("legend title", "Show on the map", 13, 700, W - 50 - 12)
    d.text((x + 12, y + HEAD / 2), "Show on the map", font=NM.font(13, 700), fill=TEXT, anchor="lm")
    d.rectangle((x + W - 26, y + HEAD // 2 - 1, x + W - 15, y + HEAD // 2), fill=(74, 82, 96, 255))
    yy = y + HEAD
    for k, name in ROWS:
        on = k in layers
        im.alpha_composite(WM.art("map_check_on" if on else "map_check_off"), (x + 12, yy + 4))
        if k == "spawns":
            im.alpha_composite(WM.art("map_spawn_0"), (x + 36, yy + 6))
            im.alpha_composite(WM.art("map_spawn_1"), (x + 44, yy + 6))
        elif k == "members":
            im.alpha_composite(WM.art("map_member_clan"), (x + 33, yy + 4))
            im.alpha_composite(WM.art("map_member_party"), (x + 43, yy + 3))
        elif k == "houses":
            im.alpha_composite(WM.art("map_house_plot"), (x + 33, yy + 3))
            im.alpha_composite(WM.art("map_house_owned"), (x + 43, yy + 3))
        else:
            ic = WM.art("map_" + k)
            s = min(22, ic.width)
            ic = ic.resize((s, s), Image.LANCZOS) if s != ic.width else ic
            im.alpha_composite(ic, (x + 46 - s // 2, yy + 12 - s // 2))
        fit("legend row", name, 12, 400, W - 64 - 48)
        d.text((x + 64, yy + ROW / 2), name, font=NM.font(12, 400), fill=TEXT if on else DIM, anchor="lm")
        d.text((x + W - 12, yy + ROW / 2), str(counts.get(k, 0)), font=NM.font(11, 400), fill=DIM, anchor="rm")
        yy += ROW
    if "spawns" in layers:
        yy += 6
        d.rectangle((x + 12, yy, x + W - 13, yy), fill=(74, 82, 96, 255))
        fit("spawn key", "Spawn colours (monster family)", 11, 700, W - 24)
        d.text((x + 12, yy + 13), "Spawn colours (monster family)", font=NM.font(11, 700), fill=DIM, anchor="lm")
        yy += 24
        for i, (n, c) in enumerate(WM.WI.FAMILY):
            im.alpha_composite(WM.art("map_spawn_%d" % i), (x + 14, yy + 2))
            d.text((x + 34, yy + 8), n, font=NM.font(11, 400), fill=TEXT, anchor="lm")
            yy += 17
    return h


def tooltip(im, x, y, lines):
    d = ImageDraw.Draw(im)
    fs = [(t, NM.font(13 if b else 12, 700 if b else 400), c) for t, b, c in lines]
    w = int(max(f.getlength(t) for t, f, _ in fs)) + 24
    hgt = 14 + 20 * len(lines)
    d.rounded_rectangle((x, y, x + w, y + hgt), radius=4, fill=(21, 24, 28, 245), outline=(74, 82, 96, 255))
    for i, (t, f, c) in enumerate(fs):
        d.text((x + 12, y + 8 + 20 * i), t, font=f, fill=c)


def big_map():
    """1920 x 1080 screen, the World Map dragged to 1840 x 1000 (was at most 512 x 512 x GUI scale)"""
    SW, SH = 1920, 1080
    screen = Image.new("RGBA", (SW, SH), (70, 84, 70, 255))
    d = ImageDraw.Draw(screen)
    d.text((SW / 2, SH / 2), "(game view)", font=NM.font(20, 400), fill=(120, 130, 120, 255), anchor="mm")
    old = (40, 40, 40 + 512 + 16, 40 + 512 + 38)
    pw, ph = 1840 - 16, 1000 - 38
    mon = next(p for p in WM.POIS if p["kind"] == "racial" and p["name"] == "Monkfield")
    cx, cz = mon["x"] + 600, mon["z"] - 200
    metres = 9000.0
    level = 4096
    h = metres / 2.0
    hz = h * ph / pw
    pic = WM.level_image(level, cx - h, cz - hz, cx + h, cz + hz).resize((pw, ph), Image.LANCZOS).convert("RGBA")
    ppm = pw / metres
    to = lambda x, z: (pw / 2 + (x - cx) * ppm, ph / 2 - (z - cz) * ppm)
    pd = ImageDraw.Draw(pic)
    for p in WM.POIS:
        if p["kind"] == "chaos":
            continue
        x, y = to(p["x"], p["z"])
        if 0 < x < pw and 0 < y < ph:
            ic = WM.art("map_" + p["kind"])
            pic.alpha_composite(ic, (int(x) - ic.width // 2, int(y) - ic.height // 2))
            if WM.labelled(p["kind"], ppm):
                cap = p["kind"] == "capital"
                f = NM.font(13 if cap else 11, 700)
                tw = int(f.getlength(p["name"])) + 10
                th = 18 if cap else 16
                pd.rectangle((x - tw // 2, y + ic.height // 2 + 1, x + tw // 2, y + ic.height // 2 + th), fill=WM.GROUND)
                pd.text((x, y + ic.height // 2 + 1 + th / 2), p["name"], font=f, fill=WM.GOLD if cap else TEXT, anchor="mm")
    me = (mon["x"] + 150, mon["z"] - 80)
    mates = [("c", "Lea Leader", mon["x"] + 900, mon["z"] + 300), ("c", "Olaf Officer", mon["x"] - 1200, mon["z"] - 900),
             ("p", "Rex Recruit", mon["x"] + 420, mon["z"] - 260), ("c", "Mira Scout", 4777.3, -2654.5)]
    for k, n, x, z in mates:
        if k == "c":
            dot(pic, *to(x, z), k)
    for k, n, x, z in mates:
        if k == "p":
            dot(pic, *to(x, z), k)
    mx, my = to(*me)
    draw_me(pic, mx, my, 60, 0.35)
    win = Image.new("RGBA", (pw + 16, ph + 38), (30, 33, 38, 255))
    wd = ImageDraw.Draw(win)
    wd.rounded_rectangle((0, 0, win.width - 1, win.height - 1), radius=8, fill=(30, 33, 38, 255), outline=(75, 85, 99, 255))
    wd.text((12, 15), "World Map", font=NM.font(12, 700), fill=TEXT, anchor="lm")
    win.alpha_composite(pic, (8, 30))
    for i in range(5):
        wd.rounded_rectangle((18, 40 + i * 26, 40, 62 + i * 26), radius=4, fill=(36, 40, 47, 230), outline=(74, 82, 96, 255))
    counts = {k: sum(1 for p in WM.POIS if p["kind"] == k) for k in WM.KINDS}
    counts["spawns"] = len(WM.SPAWNS)
    counts["members"] = len(mates)
    counts["houses"] = 0
    legend(win, 8 + pw - 224 - 10, 40, {"members", "houses", "capital", "racial", "clan", "hamlet", "dungeon"}, counts)
    toggle(win, 8 + 10, 30 + ph - 30 - 10, True)
    lx, ly = to(mates[2][2], mates[2][3])
    dist = math.hypot(mates[2][2] - me[0], mates[2][3] - me[1])
    tooltip(win, int(lx) + 8 + 16, int(ly) + 30 + 10, [("Rex Recruit", True, TEXT), ("Party member - %d m away" % int(dist), False, DIM)])
    screen.alpha_composite(win, (40, 40))
    d.rectangle(old, outline=(250, 204, 21, 255), width=2)
    d.rectangle((old[0], old[3] + 2, old[0] + 230, old[3] + 24), fill=(20, 22, 26, 255))
    d.text((old[0] + 8, old[3] + 13), "the old largest size (512 x 512)", font=NM.font(12, 700), fill=(250, 204, 21, 255), anchor="lm")
    out = OUT + "/mapsharing_big_map.png"
    screen.convert("RGB").save(out)
    print(out)


def marker_terrain():
    """the own marker over bright and dark ground, three moments of the pulse, plus a clan and a party dot"""
    spots = [("brightest ground", -12310.0, -10741.0), ("sand", -12310.0, -12278.0), ("grass (Monkfield)", 3696.5, -2687.6),
             ("darkest ground", -7700.0, -6131.0), ("water", -3858.0, 9236.0)]
    cell = 200
    im = Image.new("RGBA", (cell * 4 + 10, (cell + 26) * len(spots) + 10), (30, 33, 38, 255))
    d = ImageDraw.Draw(im)
    for r, (name, x, z) in enumerate(spots):
        pic = WM.level_image(8192, x - 400, z - 400, x + 400, z + 400).resize((cell, cell), Image.LANCZOS).convert("RGBA")
        for c in range(4):
            p = pic.copy()
            if c < 3:
                draw_me(p, cell / 2, cell / 2, 30 + 40 * c, [0.05, 0.35, 0.7][c])
                d.text((5 + c * cell + 4, 5 + r * (cell + 26) + cell + 4), "%s, pulse %.0f%%" % (name, [5, 35, 70][c]), font=NM.font(11, 400), fill=TEXT)
            else:
                dot(p, cell / 2 - 30, cell / 2, "c")
                dot(p, cell / 2 + 30, cell / 2, "p")
                pp = p.copy()
                draw_me(pp, cell / 2, cell / 2 + 50, 0, 0.5)
                p = pp
                d.text((5 + c * cell + 4, 5 + r * (cell + 26) + cell + 4), "clan / party dots", font=NM.font(11, 400), fill=TEXT)
            im.alpha_composite(p, (5 + c * cell, 5 + r * (cell + 26)))
    out = OUT + "/mapsharing_marker_terrain.png"
    im.convert("RGB").save(out)
    print(out)


def minimap():
    """DfUiMinimapBody at the default 256 x 308: map 256 x 256, a clan mate on the map, a party mate far away on the edge
    (dimmed), the pulse ring at the centre, the brighter arrow (gui/dfui/hud/map_me_mini.dds 16 x 32)"""
    W, MH = 256, 256
    x0, z0 = 3696.5, -2687.6
    metres = 600.0
    pic = WM.level_image(8192, x0 - metres / 2, z0 - metres / 2, x0 + metres / 2, z0 + metres / 2).resize((W, MH), Image.LANCZOS).convert("RGBA")
    ppm = W / metres
    to = lambda x, z: (W / 2 + (x - x0) * ppm, MH / 2 - (z - z0) * ppm)

    def clamp(x, y, cx, cy, e0, e1, e2, e3):
        if e0 <= x <= e2 and e1 <= y <= e3:
            return x, y, 0
        dx, dy, t = x - cx, y - cy, 1.0
        if dx > 0: t = min(t, (e2 - cx) / dx)
        if dx < 0: t = min(t, (e0 - cx) / dx)
        if dy > 0: t = min(t, (e3 - cy) / dy)
        if dy < 0: t = min(t, (e1 - cy) / dy)
        return cx + dx * t, cy + dy * t, 1

    out = Image.new("RGBA", (W * 3 + 40, MH + 52 + 40), (30, 33, 38, 255))
    d = ImageDraw.Draw(out)
    for i, ph in enumerate((0.1, 0.4, 0.75)):
        p = pic.copy()
        for k, x, z in (("c", x0 + 80, z0 + 60), ("p", 4777.3, -2654.5)):
            px, py = to(x, z)
            cx_, cy_, cl = clamp(px, py, W / 2, MH / 2, 9, 9, W - 9, MH - 9)
            dot(p, cx_, cy_, k, 0.6 if cl else 1.0)
        arrow = WM.art("map_me_mini").rotate(-35, resample=Image.BICUBIC, expand=True)
        p.alpha_composite(arrow, (W // 2 - arrow.width // 2, MH // 2 - arrow.height // 2))
        draw_me(p, W / 2, MH / 2, 0, ph, 20, 48, 0.7, arrow=False)
        x = 10 + i * (W + 10)
        out.alpha_composite(p, (x, 10))
        d.rectangle((x, 10 + MH, x + W - 1, 10 + MH + 51), fill=(30, 33, 38, 255))
        d.text((x + W / 2, 10 + MH + 26), "(recall strip)", font=NM.font(11, 400), fill=DIM, anchor="mm")
        d.text((x + 4, 10 + MH + 56), "pulse %.0f%%; party mate 1.1 km E on the edge" % (ph * 100), font=NM.font(10, 400), fill=TEXT)
    o = OUT + "/mapsharing_minimap.png"
    out.convert("RGB").save(o)
    print(o)


def toggles():
    im = Image.new("RGBA", (420, 60), (24, 28, 33, 255))
    toggle(im, 10, 15, True)
    toggle(im, 230, 15, False)
    o = OUT + "/mapsharing_toggle.png"
    im.convert("RGB").save(o)
    print(o)


def main():
    os.makedirs(OUT, exist_ok=True)
    WM.POIS = WM.pois()
    WM.SPAWNS = WM.spawns()
    toggles()
    big_map()
    marker_terrain()
    minimap()
    if fails:
        print("TEXT DOES NOT FIT:")
        for f in fails:
            print("  " + f)
        sys.exit(1)
    print("all texts fit (game metrics, points)")


if __name__ == "__main__":
    main()
