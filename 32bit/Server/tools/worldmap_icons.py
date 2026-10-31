r"""World Map marker art (2026-10-22, Source/notes/ui_overhaul.md 6g), shared by ui_skin.py (writes the DDS files the
client draws: gui/dfui/hud/map_*.dds) and worldmap_mockups.py (the mock-ups draw the same pictures).
POI badges: a dark disc with a coloured ring and a glyph - crown (racial capital, gold), tower (racial city, silver),
keep with a banner (clan city, blue), house (hamlet, teal), arch (dungeon entrance, pink), standing stone (chaos
bindstone, slate). Spawn points: a dot in the monster family's colour with a dark rim. Clusters: a dark disc with a
grey ring (the count is drawn by the client on top). Legend check boxes: on / off.
"""
from PIL import Image, ImageDraw

GOLD, SILVER, BLUE, TEAL, PINK, SLATE = (250, 204, 21), (226, 232, 240), (96, 165, 250), (45, 212, 191), (244, 114, 182), (148, 163, 184)
ACCENT = (59, 130, 246)
# kind -> (file size, ring colour, glyph); the client declares the same sizes (DfUiWorldMapView)
POI = {
    "capital": (28, GOLD, "crown"),
    "racial": (20, SILVER, "tower"),
    "clan": (20, BLUE, "keep"),
    "hamlet": (16, TEAL, "house"),
    "dungeon": (20, PINK, "arch"),
    "chaos": (16, SLATE, "stone"),
}
POI_ORDER = ["capital", "racial", "clan", "hamlet", "dungeon", "chaos"]      # = DfUiMapData CAPITAL..CHAOS
FAMILY = [  # DfUiMapData.FAMILY_NAMES order
    ("Humanoids", (251, 191, 36)),
    ("Undead", (167, 139, 250)),
    ("Giants", (249, 115, 22)),
    ("Beasts", (163, 230, 53)),
    ("Constructs & elementals", (34, 211, 238)),
    ("Sea & shore", (96, 165, 250)),
    ("Plants", (74, 222, 128)),
    ("Horrors & dragons", (248, 113, 113)),
]
DARK = (17, 20, 25)


def poi_icon(kind, size=None):
    fs, col, glyph = POI[kind]
    size = size or fs
    S = 4
    s = size * S
    im = Image.new("RGBA", (s, s), (0, 0, 0, 0))
    d = ImageDraw.Draw(im)
    ring = int(1.7 * S) if size > 16 else int(1.4 * S)
    d.ellipse((S // 2, S // 2, s - S // 2 - 1, s - S // 2 - 1), fill=DARK + (238,), outline=col + (255,), width=ring)
    g = lambda pts: [(s * a, s * b) for a, b in pts]
    c = col + (255,)
    hole = DARK + (255,)
    if glyph == "crown":
        d.polygon(g([(.26, .65), (.26, .37), (.38, .51), (.5, .29), (.62, .51), (.74, .37), (.74, .65)]), fill=c)
        d.rectangle((s * .26, s * .68, s * .74, s * .73), fill=c)
    elif glyph == "tower":
        d.polygon(g([(.33, .74), (.33, .42), (.29, .42), (.29, .29), (.37, .29), (.37, .35), (.46, .35), (.46, .29), (.54, .29),
                     (.54, .35), (.63, .35), (.63, .29), (.71, .29), (.71, .42), (.67, .42), (.67, .74)]), fill=c)
        d.rectangle((s * .45, s * .56, s * .55, s * .74), fill=hole)
    elif glyph == "keep":
        d.rectangle((s * .3, s * .46, s * .7, s * .74), fill=c)
        d.line((s * .42, s * .47, s * .42, s * .22), fill=c, width=int(1.4 * S))
        d.polygon(g([(.42, .22), (.67, .29), (.42, .36)]), fill=c)
        d.rectangle((s * .45, s * .6, s * .55, s * .74), fill=hole)
    elif glyph == "house":
        d.polygon(g([(.22, .5), (.5, .24), (.78, .5)]), fill=c)
        d.rectangle((s * .31, s * .5, s * .69, s * .75), fill=c)
    elif glyph == "arch":
        d.pieslice((s * .28, s * .25, s * .72, s * .69), 180, 360, fill=c)
        d.rectangle((s * .28, s * .47, s * .72, s * .76), fill=c)
        d.pieslice((s * .39, s * .39, s * .61, s * .61), 180, 360, fill=hole)
        d.rectangle((s * .39, s * .5, s * .61, s * .76), fill=hole)
    elif glyph == "stone":
        d.polygon(g([(.37, .75), (.41, .28), (.57, .24), (.64, .75)]), fill=c)
    return im.resize((size, size), Image.LANCZOS)


def spawn_dot(fam, size=12):
    S, s = 4, size * 4
    im = Image.new("RGBA", (s, s), (0, 0, 0, 0))
    d = ImageDraw.Draw(im)
    d.ellipse((S + 2, S + 2, s - S - 3, s - S - 3), fill=FAMILY[fam][1] + (255,), outline=(12, 14, 18, 255), width=int(1.5 * S))
    return im.resize((size, size), Image.LANCZOS)


def cluster(size=24):
    S, s = 4, size * 4
    im = Image.new("RGBA", (s, s), (0, 0, 0, 0))
    d = ImageDraw.Draw(im)
    d.ellipse((S, S, s - S - 1, s - S - 1), fill=DARK + (225,), outline=SLATE + (255,), width=int(1.4 * S))
    return im.resize((size, size), Image.LANCZOS)


def check(on, size=16):
    S, s = 4, size * 4
    im = Image.new("RGBA", (s, s), (0, 0, 0, 0))
    d = ImageDraw.Draw(im)
    if on:
        d.rounded_rectangle((S, S, s - S - 1, s - S - 1), radius=3 * S, fill=ACCENT + (255,))
        d.line((s * .27, s * .52, s * .43, s * .68, s * .74, s * .33), fill=(255, 255, 255, 255), width=int(2 * S))
    else:
        d.rounded_rectangle((S, S, s - S - 1, s - S - 1), radius=3 * S, fill=(36, 40, 47, 255), outline=(90, 98, 112, 255), width=int(1.2 * S))
    return im.resize((size, size), Image.LANCZOS)


def by_name(name, w, h):
    """ui_skin.py: the picture for gui/dfui/hud/<name>.dds, or None"""
    sp = sharing_by_name(name, w, h)
    if sp is not None:
        return sp
    if name.startswith("map_spawn_"):
        return spawn_dot(int(name[10:]), w)
    if name == "map_cluster":
        return cluster(w)
    if name in ("map_check_on", "map_check_off"):
        return check(name.endswith("_on"), w)
    if name.startswith("map_") and name[4:] in POI:
        return poi_icon(name[4:], w)
    return None


# ---- map sharing 2026-10-23 (Source/notes/map_sharing.md, ui_overhaul.md 6h): member dots, the player's own marker,
# house markers, the share toggle glyphs. Member dots have a WHITE ring (spawn dots have a dark rim) and their own shape.
CLAN_GREEN, PARTY_BLUE = (34, 197, 94), (56, 189, 248)
ME_YELLOW = (255, 214, 10)
MINT, AMBER = (134, 239, 172), (245, 158, 11)


def member_dot(kind, size):
    S, s = 4, size * 4
    im = Image.new("RGBA", (s, s), (0, 0, 0, 0))
    d = ImageDraw.Draw(im)
    if kind == "party":                       # a diamond
        m = s / 2.0
        outer = [(m, 0.5 * S), (s - 0.5 * S, m), (m, s - 0.5 * S), (0.5 * S, m)]
        d.polygon(outer, fill=(10, 12, 16, 255))
        r1 = m - 1.6 * S
        d.polygon([(m, m - r1), (m + r1, m), (m, m + r1), (m - r1, m)], fill=(255, 255, 255, 255))
        r2 = r1 - 2.2 * S
        d.polygon([(m, m - r2), (m + r2, m), (m, m + r2), (m - r2, m)], fill=PARTY_BLUE + (255,))
    else:                                     # a disc
        d.ellipse((0.5 * S, 0.5 * S, s - 0.5 * S - 1, s - 0.5 * S - 1), fill=(10, 12, 16, 255))
        d.ellipse((1.5 * S, 1.5 * S, s - 1.5 * S - 1, s - 1.5 * S - 1), fill=(255, 255, 255, 255))
        d.ellipse((3.3 * S, 3.3 * S, s - 3.3 * S - 1, s - 3.3 * S - 1), fill=CLAN_GREEN + (255,))
    return im.resize((size, size), Image.LANCZOS)


def me_arrow(w, h, deg=0.0):
    """the player's own marker: a bright yellow arrow (deg = clockwise from north / up) with a black outline and a white halo,
    on a dark translucent disc with a yellow rim, so it reads on snow, sand, grass, dark ground and water alike. The arrow
    polygon itself is rotated (not the bitmap), so every one of the 16 frames is a clean arrow"""
    import math
    S = 4
    W, H = w * S, h * S
    im = Image.new("RGBA", (W, H), (0, 0, 0, 0))
    d = ImageDraw.Draw(im)
    cx, cy = W / 2.0, H / 2.0
    r = min(W, H) / 2.0
    d.ellipse((cx - r * 0.97, cy - r * 0.97, cx + r * 0.97, cy + r * 0.97), fill=(0, 0, 0, 120), outline=ME_YELLOW + (235,), width=int(1.6 * S))
    a = math.radians(deg)
    ca, sa = math.cos(a), math.sin(a)
    base = [(0.0, -0.86), (0.46, 0.66), (0.0, 0.36), (-0.46, 0.66)]          # tip, right wing, notch, left wing (y down)

    def pts(k):
        return [(cx + r * k * (x * ca - y * sa), cy + r * k * (x * sa + y * ca)) for x, y in base]
    d.polygon(pts(1.0), fill=(255, 255, 255, 240))        # white halo
    d.polygon(pts(0.86), fill=(0, 0, 0, 255))             # black outline
    d.polygon(pts(0.70), fill=ME_YELLOW + (255,))         # yellow body
    return im.resize((w, h), Image.LANCZOS)


def me_arrow_tall(w, h):
    """the minimap's own arrow (replaces gui/minimap_arrow.dds, same 16 x 32 footprint, pointing up; the jar rotates it):
    a yellow arrow filling the footprint, a 1.6 px black outline and a 1 px white halo outside it"""
    S = 8
    W, H = w * S, h * S
    im = Image.new("RGBA", (W, H), (0, 0, 0, 0))
    d = ImageDraw.Draw(im)
    cx = W / 2.0
    m = 1.4 * S                                        # room for the outline + halo
    poly = [(cx, m), (W - m, H * 0.90 - m * 0.5), (cx, H * 0.70), (m, H * 0.90 - m * 0.5)]
    closed = poly + [poly[0]]
    d.line(closed, fill=(255, 255, 255, 230), width=int(2.6 * S), joint="curve")
    d.line(closed, fill=(0, 0, 0, 255), width=int(1.6 * S), joint="curve")
    d.polygon(poly, fill=ME_YELLOW + (255,))
    d.line(closed, fill=(0, 0, 0, 255), width=int(0.9 * S), joint="curve")
    return im.resize((w, h), Image.LANCZOS)


def me_ring(size):
    """the pulse ring: a soft white-gold ring the client grows and fades"""
    S = 4
    s = size * S
    im = Image.new("RGBA", (s, s), (0, 0, 0, 0))
    px = im.load()
    c = s / 2.0
    R, half = s / 2.0 - 4 * S, 3.4 * S
    for y in range(s):
        for x in range(s):
            dd = ((x + 0.5 - c) ** 2 + (y + 0.5 - c) ** 2) ** 0.5
            t = abs(dd - R) / half
            if t < 1.0:
                a = (1.0 - t * t) ** 1.2
                px[x, y] = (255, 232, 96, int(255 * a))
    return im.resize((size, size), Image.LANCZOS)


def house_icon(kind, size):
    S, s = 4, size * 4
    im = Image.new("RGBA", (s, s), (0, 0, 0, 0))
    d = ImageDraw.Draw(im)
    col = {"plot": MINT, "owned": AMBER, "mine": GOLD}[kind]
    ring = int((2.0 if kind == "mine" else 1.5) * S)
    d.ellipse((S // 2, S // 2, s - S // 2 - 1, s - S // 2 - 1), fill=DARK + (238,), outline=col + (255,), width=ring)
    g = lambda pts: [(s * a, s * b) for a, b in pts]
    if kind == "plot":                        # a hollow house outline on a ground line: free to claim
        w = int(1.3 * S)
        d.line(g([(.27, .5), (.5, .28), (.73, .5)]), fill=col + (255,), width=w)
        d.line(g([(.34, .46), (.34, .7), (.66, .7), (.66, .46)]), fill=col + (255,), width=w)
    else:
        d.polygon(g([(.22, .5), (.5, .24), (.78, .5)]), fill=col + (255,))
        d.rectangle((s * .31, s * .5, s * .69, s * .75), fill=col + (255,))
        d.rectangle((s * .45, s * .6, s * .55, s * .75), fill=DARK + (255,))
        if kind == "mine":                    # a small white star on the roof: yours
            cx, cy, R = s * .5, s * .43, s * .085
            import math
            star = []
            for i in range(10):
                rr = R if i % 2 == 0 else R * 0.45
                a = -math.pi / 2 + i * math.pi / 5
                star.append((cx + rr * math.cos(a), cy + rr * math.sin(a)))
            d.polygon(star, fill=(255, 255, 255, 255))
    return im.resize((size, size), Image.LANCZOS)


def share_glyph(on, size):
    """the share toggle's glyph: a person dot with two signal arcs (on: green; off: grey with a red slash)"""
    S, s = 4, size * 4
    im = Image.new("RGBA", (s, s), (0, 0, 0, 0))
    d = ImageDraw.Draw(im)
    col = CLAN_GREEN if on else (148, 163, 184)
    cx, cy = s * .5, s * .62
    d.ellipse((cx - s * .12, cy - s * .12, cx + s * .12, cy + s * .12), fill=col + (255,))
    w = int(1.4 * S)
    for r in (.27, .42):
        d.arc((cx - s * r, cy - s * r, cx + s * r, cy + s * r), 215, 325, fill=col + (255,), width=w)
    if not on:
        d.line((s * .15, s * .85, s * .85, s * .15), fill=(239, 68, 68, 255), width=int(1.8 * S))
    return im.resize((size, size), Image.LANCZOS)


def switch(on, w, h):
    """the share switch: a rounded pill (green with the knob right = on; dark with a grey outline, knob left = off)"""
    S = 8
    W, H = w * S, h * S
    im = Image.new("RGBA", (W, H), (0, 0, 0, 0))
    d = ImageDraw.Draw(im)
    r = H / 2.0
    if on:
        d.rounded_rectangle((0, 0, W - 1, H - 1), radius=r, fill=CLAN_GREEN + (255,))
    else:
        d.rounded_rectangle((0, 0, W - 1, H - 1), radius=r, fill=(26, 29, 34, 255), outline=(74, 82, 96, 255), width=int(1.2 * S))
    k = H - 4 * S
    kx = W - 2 * S - k if on else 2 * S
    d.ellipse((kx, 2 * S, kx + k, 2 * S + k), fill=(241, 245, 249, 255) if on else (120, 128, 140, 255))
    return im.resize((w, h), Image.LANCZOS)


def sharing_by_name(name, w, h):
    if name == "map_member_clan":
        return member_dot("clan", w)
    if name == "map_member_party":
        return member_dot("party", w)
    if name == "map_me_mini":
        return me_arrow_tall(w, h)
    if name.startswith("map_me_") and name[7:].isdigit():   # map_me_00 .. map_me_15: frame k = k * 22.5 degrees clockwise
        return me_arrow(w, h, int(name[7:]) * 22.5)
    if name == "map_me_ring":
        return me_ring(w)
    if name.startswith("map_house_"):
        return house_icon(name[10:], w)
    if name in ("map_share_on", "map_share_off"):
        return share_glyph(name.endswith("_on"), w)
    if name in ("map_switch_on", "map_switch_off"):
        return switch(name.endswith("_on"), w, h)
    return None
