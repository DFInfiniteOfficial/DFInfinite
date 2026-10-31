r"""Mock-ups of the World Map points of interest and spawn markers (owner, 2026-10-22: "Make POIs more identifiable - icons
for clan cities & hamlets, another for racial cities and another for racial capitals ... markers for all of the spawn
points where a player can mouse over and see what mob spawns there"). Design before build.

Everything comes from the client's own data folder (each server's data reaches its players through the patch):
  clan cities / hamlets   xml-files/zones/cities.xml -> xml-files/server/city/<file>: SFCity Type 1 = clan city, 2 = hamlet
  racial capitals         the race's greater bindstone at the capital (Source/notes/recalls.md section 3)
  racial cities           the other greater bindstones (dynamic_objects_bindstones.xml "r_bindstone greater <race>"),
                          named by the map's own region name (tileinfomap.xml, the name the minimap shows there)
  dungeon entrances       dynamic_objects_portals.xml, surface portals (y > 0), named by their DisplayName
  chaos bindstones        dynamic_objects_bindstones.xml "r_bindstone chaos" + SFName (off by default)
  spawn points            dynamic_objects_spawnpoints.xml (position + description file) -> object/spawnpoint/<file>:
                          monsters + chance, how many (min..max), respawn delay; surface only (y > -500); colour by
                          the monster family of the resource tree (the child of r_Grounded Monsters etc.)

  python -I 32bit/Server/tools/worldmap_mockups.py
Renders Source/override_ui/worldmap_mockups/worldmap_full.png, worldmap_zoomed.png.
"""
import collections, math, os, re, sys
import xml.etree.ElementTree as ET
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import actionbar_mockups as M
import dds_preview as D
from PIL import Image, ImageDraw, ImageEnhance, ImageFont

ROOT = M.ROOT
CLIENT_SRC = M.CLIENT_SRC
X = ROOT + "/data/dev/dfdata/xml-files/"
MAPS = ROOT + "/data/dev/dfdata/texture/dds/gui/map/world/"
OUT = CLIENT_SRC + "/override_ui/worldmap_mockups"
WORLD = 32768.0
TEXT, DIM, ACCENT = M.TEXT, M.DIM, M.ACCENT
FONTS = {400: "C:/Windows/Fonts/segoeui.ttf", 600: "C:/Windows/Fonts/seguisb.ttf", 700: "C:/Windows/Fonts/segoeuib.ttf"}


def font(size, weight=400):
    return ImageFont.truetype(FONTS[weight], size)


# ---- data (the same rules the client will use: DfUiMapData) ----------------------------------------------------------------
CAPITALS = {"human": ("Sanguine", 4776.5, -2635.5), "dwarf": ("Ymir's Tear", -515.6, 7325.8),
            "alfar": ("Shoal", -2546.9, -6982.0), "mahirim": ("Red Moon", -6393.5, 4902.7),
            "mirdain": ("Charybdis", -8473.9, -1476.4), "ork": ("Flaming Skull", 5950.9, 3636.0)}
RACE_NAMES = {"human": "Human", "dwarf": "Dwarf", "alfar": "Alfar", "mahirim": "Mahirim", "mirdain": "Mirdain", "ork": "Ork"}
FAMILY = [  # (name, colour, resource-tree groups)
    ("Humanoids", (251, 191, 36), ("r_humanoids",)),
    ("Undead", (167, 139, 250), ("r_undead",)),
    ("Giants", (249, 115, 22), ("r_giants",)),
    ("Beasts", (163, 230, 53), ("r_vermins", "r_animals", "r_magical beasts")),
    ("Constructs & elementals", (34, 211, 238), ("r_constructs", "r_elementals")),
    ("Sea & shore", (96, 165, 250), ("r_water dwellers", "r_aquatic monsters")),
    ("Plants", (74, 222, 128), ("r_plant monsters",)),
    ("Horrors & dragons", (248, 113, 113), ("r_outerplanars", "r_aberrations", "r_flying monsters", "r_dragons")),
]


def fl(v):
    return float(v.strip().rstrip("fFdD"))


def region_names():
    r = ET.parse(X + "gamelogicinfo/tileinfomap.xml").getroot()
    return {t.get("Filename"): t.get("DisplayName") for t in r.iter("TileInfo")}


REGIONS = region_names()


def region(x, z):
    col = int((x + 16384) // 1024)
    row = int((16384 - z) // 1024) + 1
    name = chr(97 + col % 26) * (col // 26 + 1) + "%02d" % row
    return REGIONS.get(name, "")


def pois():
    out = []
    city_files = [c.get("Filename") for c in ET.parse(X + "zones/cities.xml").getroot().iter("City")]
    for fn in city_files:
        p = X + "server/city/" + fn
        if not os.path.isfile(p):
            continue
        r = ET.parse(p).getroot()
        n = r.get("Name") or ""
        if "default" in n.lower() or n.lower() == "city test":
            continue
        v = r.find("SFPosition/SFVector3")
        kind = "clan" if r.get("Type") == "1" else "hamlet"
        out.append(dict(kind=kind, name=n, x=fl(v.get("X")), z=fl(v.get("Z"))))
    b = ET.parse(X + "zones/dynamic_objects_bindstones.xml").getroot()
    for o in b.iter("SFLevelObjectBindstone"):
        v = o.find("Position/SFVector3")
        res = o.find("SFResourceName/SFString").get("Value").lower()
        nm = o.find("SFName/SFString")
        x, z = fl(v.get("X")), fl(v.get("Z"))
        if res.startswith("r_bindstone greater "):
            race = res.split()[-1]
            cap = CAPITALS.get(race)
            if cap and abs(cap[1] - x) < 5 and abs(cap[2] - z) < 5:
                out.append(dict(kind="capital", name=cap[0], race=race, x=x, z=z))
            else:
                out.append(dict(kind="racial", name=region(x, z) or "Racial city", race=race, x=x, z=z))
        elif res == "r_bindstone chaos":
            out.append(dict(kind="chaos", name=(nm.get("Value") if nm is not None else "") or "Chaos bindstone", x=x, z=z))
    pr = ET.parse(X + "zones/dynamic_objects_portals.xml").getroot()
    seen = set()
    for o in pr.iter("SFLevelObjectPortal"):
        v = o.find("Position/SFVector3")
        x, y, z = fl(v.get("X")), fl(v.get("Y")), fl(v.get("Z"))
        if y < 0 or (abs(x) < 300 and abs(z) < 300):            # underground side / the test portals at the origin
            continue
        n = o.find("DisplayName/SFString")
        nm = n.get("Value") if n is not None else "Dungeon"
        key = (nm, round(x / 50), round(z / 50))
        if key in seen:
            continue
        seen.add(key)
        out.append(dict(kind="dungeon", name=nm, x=x, z=z))
    return out


def tree_paths():
    r = ET.parse(X + "gamelogicinfo/resourcetree.xml").getroot()
    path, disp = {}, {}

    def walk(el, stack):
        for ch in el:
            if ch.tag == "SFListItem":
                n = ch.find("SFName/SFString")
                nm = n.get("Value") if n is not None else "?"
                path[nm.lower()] = [s.lower() for s in stack + [nm]]
                disp[nm.lower()] = nm[2:] if nm.lower().startswith("r_") else nm
                walk(ch, stack + [nm])
            else:
                walk(ch, stack)
    walk(r, [])
    return path, disp


def family(path):
    for i, (name, col, groups) in enumerate(FAMILY):
        if any(g in path for g in groups):
            return i
    return 0


def spawns():
    path, disp = tree_paths()
    r = ET.parse(X + "zones/dynamic_objects_spawnpoints.xml").getroot()
    desc = {}
    out = []
    for o in r.iter("SFLevelObjectSpawnPoint"):
        v = o.find("Position/SFVector3")
        x, y, z = fl(v.get("X")), fl(v.get("Y")), fl(v.get("Z"))
        if y < -500:                                            # dungeon floors: not on the surface map
            continue
        fn = o.find("DescriptionFilename/SFString").get("Value")
        if fn not in desc:
            p = X + "object/spawnpoint/" + fn
            if not os.path.isfile(p):
                desc[fn] = None
            else:
                d = ET.parse(p).getroot()
                mobs = []
                for rs in d.iter("ResourceSpawn"):
                    nm = rs.find("SFResourceName/SFString").get("Value").lower()
                    ch = rs.find("SpawnPointResourceSpawnProbability/SFInteger")
                    mobs.append((nm, int(ch.get("Value")) if ch is not None else 100))
                g = lambda tag: d.find(".//" + tag + "/*")
                mn, mx = g("SpawnPointMOBSNumberMin"), g("SpawnPointMOBSNumberMax")
                rmin, rmax = g("SpawnPointRespawnIndividualDelayMin"), g("SpawnPointRespawnIndividualDelayMax")
                fam = collections.Counter()
                for nm, ch in mobs:
                    fam[family(path.get(nm, []))] += ch
                desc[fn] = dict(mobs=[(disp.get(nm, nm), ch) for nm, ch in mobs],
                                n=(int(mn.get("Value")) if mn is not None else 1, int(mx.get("Value")) if mx is not None else 1),
                                respawn=(fl(rmin.get("Value")) if rmin is not None else 0, fl(rmax.get("Value")) if rmax is not None else 0),
                                fam=fam.most_common(1)[0][0] if fam else 0)
        if desc[fn] is None:
            continue
        out.append(dict(x=x, z=z, file=fn, **desc[fn]))
    return out


# ---- the world map pictures --------------------------------------------------------------------------------------------
_tiles = {}


def level_image(level, x0, z0, x1, z1):
    """the world rectangle [x0..x1] x [z0..z1] from level <level> (px = (0.5 + x / 32768) * level)"""
    n = level // 512 if level >= 512 else 1
    px0, py0 = (0.5 + x0 / WORLD) * level, (0.5 - z1 / WORLD) * level
    px1, py1 = (0.5 + x1 / WORLD) * level, (0.5 - z0 / WORLD) * level
    c0, r0, c1, r1 = int(px0 // 512), int(py0 // 512), int(px1 // 512), int(py1 // 512)
    big = Image.new("RGB", ((c1 - c0 + 1) * 512, (r1 - r0 + 1) * 512), (24, 28, 33))
    for r in range(r0, r1 + 1):
        for c in range(c0, c1 + 1):
            if not (0 <= c < n and 0 <= r < n):
                continue
            key = (level, c, r)
            if key not in _tiles:
                p = MAPS + "%d/%s%02d.dds" % (level, chr(97 + c % 26) * (c // 26 + 1), r + 1)
                if os.path.isfile(p):
                    w, h, px = D.decode_dds(p)
                    im = Image.new("RGB", (w, h))
                    im.putdata([tuple(int(round(q * 255)) for q in v[:3]) for v in px])
                    _tiles[key] = im.resize((512, 512)) if (w, h) != (512, 512) else im
                else:
                    _tiles[key] = Image.new("RGB", (512, 512), (24, 28, 33))
            big.paste(_tiles[key], ((c - c0) * 512, (r - r0) * 512))
    return big.crop((int(px0 - c0 * 512), int(py0 - r0 * 512), int(px1 - c0 * 512), int(py1 - r0 * 512)))


# ---- drawing: the client's own art (gui/dfui/hud/map_*.dds, painted by ui_skin.py from worldmap_icons.py) and the
# client's rules (DfUiWorldMapView / DfUiMapLegend / DfUiMapData: grid, singles, labelled, free) -------------------------
import worldmap_icons as WI
KINDS = WI.POI_ORDER
LAYER_NAMES = {"capital": "Racial capitals", "racial": "Racial cities", "clan": "Clan cities", "hamlet": "Hamlets", "dungeon": "Dungeon entrances",
               "chaos": "Chaos bindstones", "spawns": "Monster spawns"}
GOLD = WI.GOLD
GROUND = (24, 28, 33, 255)


def art(name):
    return M.load("gui/dfui/hud/%s.dds" % name)


def grid(ppm):
    return 72 if ppm < 0.05 else 40


def singles(ppm):
    return ppm >= 0.2


def labelled(kind, ppm):
    if kind == "capital":
        return True
    if kind == "chaos":
        return False
    if kind in ("racial", "clan"):
        return ppm >= 0.05
    return ppm >= 0.2


def view(cx, cz, metres, size, level, layers):
    """a size x size map showing [cx +- metres/2] around (cx, cz) at map level <level>; markers built like
    DfUiWorldMapView.rebuild"""
    h = metres / 2.0
    pic = level_image(level, cx - h, cz - h, cx + h, cz + h).resize((size, size), Image.LANCZOS).convert("RGBA")
    d = ImageDraw.Draw(pic)
    ppm = size / metres
    to = lambda x, z: (size / 2 + (x - cx) * ppm, size / 2 - (z - cz) * ppm)
    drawn = []
    if "spawns" in layers:
        pts = [(to(sp["x"], sp["z"]), sp) for sp in SPAWNS]
        pts = [((px, py), sp) for (px, py), sp in pts if -size < px < 2 * size and -size < py < 2 * size]
        cells = collections.OrderedDict()
        for (px, py), sp in pts:
            key = (id(sp),) if singles(ppm) else (math.floor(px / grid(ppm)), math.floor(py / grid(ppm)))
            cells.setdefault(key, []).append((px, py, sp))
        for items in cells.values():
            if len(items) < 4:                                  # DfUiMapData.MIN_CLUSTER
                for px, py, sp in items:
                    pic.alpha_composite(art("map_spawn_%d" % sp["fam"]), (int(px) - 6, int(py) - 6))
                    drawn.append(("spawn", px, py, sp))
            else:
                mx = int(sum(i[0] for i in items) / len(items))
                my = int(sum(i[1] for i in items) / len(items))
                pic.alpha_composite(art("map_cluster"), (mx - 12, my - 12))
                d.text((mx, my), str(len(items)), font=font(9 if len(items) >= 100 else 10, 700), fill=TEXT, anchor="mm")
                drawn.append(("cluster", mx, my, items))
    order = ["chaos", "dungeon", "hamlet", "clan", "racial", "capital"]
    labels = []
    for kind in order:
        if kind not in layers:
            continue
        ic = art("map_" + kind)
        for p in POIS:
            if p["kind"] != kind:
                continue
            px, py = to(p["x"], p["z"])
            if not (-50 < px < size + 50 and -50 < py < size + 50):
                continue
            pic.alpha_composite(ic, (int(px) - ic.width // 2, int(py) - ic.height // 2))
            drawn.append(("poi", px, py, p))
            if labelled(kind, ppm):
                labels.append((kind, int(px), int(py), p, ic.height))
    kept = []
    for kind in reversed(order):
        for k, px, py, p, ih in labels:
            if k != kind:
                continue
            cap = kind == "capital"
            f = font(13 if cap else 11, 700)
            tw, th = int(f.getlength(p["name"])) + 10, 18 if cap else 16
            lx, ly = px - tw // 2, py + ih // 2 + 1
            if any(lx < b[0] + b[2] and b[0] < lx + tw and ly < b[1] + b[3] and b[1] < ly + th for b in kept):
                continue
            kept.append((lx, ly, tw, th))
            d.rectangle((lx, ly, lx + tw - 1, ly + th - 1), fill=GROUND)
            d.text((lx + tw / 2, ly + th / 2), p["name"], font=f, fill=GOLD if cap else TEXT, anchor="mm")
    return pic, drawn, to, ppm


def tooltip(im, x, y, lines):
    """the game's tooltip: region / coordinates / distance first (the jar), then ours after a blank line"""
    d = ImageDraw.Draw(im)
    fs = [(t, font(13 if bold else 12, 700 if bold else 400), c) for t, bold, c in lines]
    w = int(max(f.getlength(t) for t, f, _ in fs)) + 24
    hgt = 14 + 18 * len(lines)
    x = min(x, im.width - w - 6)
    y = min(y, im.height - hgt - 6)
    d.rounded_rectangle((x, y, x + w, y + hgt), radius=4, fill=(21, 24, 28, 245), outline=(74, 82, 96, 255))
    for i, (t, f, c) in enumerate(fs):
        d.text((x + 12, y + 8 + 18 * i), t, font=f, fill=c)


def jar_lines(x, z):
    return [(region(x, z) or "Agon", True, TEXT), ("(the game's coordinates)", False, DIM), ("Distance: ...", False, DIM), ("", False, DIM)]


def spawn_lines(sp):
    fam = WI.FAMILY[sp["fam"]]
    mobs = sp["mobs"]
    names = ", ".join(n + ((" (%d%%)" % c) if 0 < c < 100 else "") for n, c in mobs[:4]) + (" +%d more" % (len(mobs) - 4) if len(mobs) > 4 else "")
    lo, hi = sp["n"]
    r0, r1 = int(round(sp["respawn"][0])), int(round(sp["respawn"][1]))
    rs = ("%d min" % r0) if r0 == r1 else ("%d-%d min" % (r0, r1))
    return [(names, True, TEXT), ("%s - %s at a time" % (fam[0], ("%d" % lo) if lo == hi else "%d-%d" % (lo, hi)), False, TEXT),
            ("Respawn %s after a kill" % rs, False, TEXT)]


def legend(im, x, y, layers, counts, open_=True):
    """DfUiMapLegend: W 224, header 34, rows 24, colour key 24 + 8 x 17"""
    W, HEAD, ROW = 224, 34, 24
    rows = KINDS + ["spawns"]
    h = HEAD if not open_ else HEAD + ROW * len(rows) + 6 + ((24 + 8 * 17 + 6) if "spawns" in layers else 0)
    d = ImageDraw.Draw(im)
    d.rounded_rectangle((x, y, x + W - 1, y + h - 1), radius=8, fill=(42, 47, 55, 255), outline=(58, 65, 75, 255))
    d.text((x + 12, y + HEAD / 2), "Show on the map", font=font(13, 700), fill=TEXT, anchor="lm")
    d.rectangle((x + W - 26, y + HEAD // 2 - 1, x + W - 15, y + HEAD // 2), fill=(74, 82, 96, 255))
    if not open_:
        d.rectangle((x + W - 21, y + HEAD // 2 - 6, x + W - 20, y + HEAD // 2 + 5), fill=(74, 82, 96, 255))
        return h
    yy = y + HEAD
    for k in rows:
        on = k in layers
        im.alpha_composite(art("map_check_on" if on else "map_check_off"), (x + 12, yy + 4))
        if k == "spawns":
            im.alpha_composite(art("map_spawn_0"), (x + 36, yy + 6))
            im.alpha_composite(art("map_spawn_1"), (x + 44, yy + 6))
        else:
            ic = art("map_" + k)
            s = min(22, ic.width)
            ic = ic.resize((s, s), Image.LANCZOS) if s != ic.width else ic
            im.alpha_composite(ic, (x + 46 - s // 2, yy + 12 - s // 2))
        d.text((x + 64, yy + ROW / 2), LAYER_NAMES[k], font=font(12), fill=TEXT if on else DIM, anchor="lm")
        d.text((x + W - 12, yy + ROW / 2), str(counts.get(k, 0)), font=font(11), fill=DIM, anchor="rm")
        yy += ROW
    if "spawns" in layers:
        yy += 6
        d.rectangle((x + 12, yy, x + W - 13, yy), fill=(74, 82, 96, 255))
        d.text((x + 12, yy + 13), "Spawn colours (monster family)", font=font(11, 700), fill=DIM, anchor="lm")
        yy += 24
        for i, (n, c) in enumerate(WI.FAMILY):
            im.alpha_composite(art("map_spawn_%d" % i), (x + 14, yy + 2))
            d.text((x + 34, yy + 8), n, font=font(11), fill=TEXT, anchor="lm")
            yy += 17
    return h


def window(pic, title, layers, counts, tip=None, open_=True):
    W, H = pic.width + 16, pic.height + 30 + 8
    im = Image.new("RGBA", (W, H), (30, 33, 38, 255))
    d = ImageDraw.Draw(im)
    d.rounded_rectangle((0, 0, W - 1, H - 1), radius=8, fill=(30, 33, 38, 255), outline=(75, 85, 99, 255))
    d.text((12, 15), title, font=font(12, 700), fill=TEXT, anchor="lm")
    for i, n in enumerate(("transparency", "options", "sticky_no", "close")):
        im.alpha_composite(M.load("gui/dfui/button/%s.dds" % n, (11, 11)), (W - 76 + i * 17, 10))
    im.alpha_composite(pic, (8, 30))
    for i in range(5):                                        # the jar's own controls column (centre, follow, zoom)
        d.rounded_rectangle((18, 40 + i * 26, 40, 62 + i * 26), radius=4, fill=(36, 40, 47, 230), outline=(74, 82, 96, 255))
    legend(im, 8 + pic.width - 224 - 10, 40, layers, counts, open_)
    if tip:
        tx, ty, lines = tip
        tooltip(im, tx + 8 + 16, ty + 30 + 12, lines)
    return im


def main():
    global POIS, SPAWNS
    os.makedirs(OUT, exist_ok=True)
    POIS = pois()
    SPAWNS = spawns()
    counts = collections.Counter(p["kind"] for p in POIS)
    counts["spawns"] = len(SPAWNS)
    print(dict(counts))
    on = {"capital", "racial", "clan", "hamlet", "dungeon", "spawns"}
    size = 820
    # A: the whole world (the widest zoom)
    pic, drawn, to, ppm = view(0, 0, WORLD, size, 1024, on)
    cl = max((dr for dr in drawn if dr[0] == "cluster" and dr[1] < size * 0.3 and size * 0.3 < dr[2] < size * 0.7), key=lambda dr: len(dr[3]))
    items = cl[3]
    fams = collections.Counter(i[2]["fam"] for i in items)
    mobs = collections.Counter()
    for i in items:
        for n, _ in i[2]["mobs"]:
            mobs[n] += 1
    lines = jar_lines(items[0][2]["x"], items[0][2]["z"]) + [("%d spawn points here" % len(items), True, TEXT),
             (", ".join(n for n, _ in mobs.most_common(4)) + (" +%d more" % (len(mobs) - 4) if len(mobs) > 4 else ""), False, TEXT),
             (" / ".join("%s %d" % (WI.FAMILY[f][0], c) for f, c in fams.most_common(3)), False, TEXT),
             ("Zoom in (mouse wheel) to see each one", False, TEXT)]
    a = window(pic, "World Map", on, counts, (int(cl[1]) + 14, int(cl[2]) - 10, lines))
    a.save(OUT + "/worldmap_full.png")
    print(OUT + "/worldmap_full.png", "%.3f px/m" % ppm)
    # B: zoomed in around Monkfield (human racial city): 3.2 km across from the 8192 level (4 m / px)
    mon = next(p for p in POIS if p["kind"] == "racial" and p["name"] == "Monkfield")
    pic, drawn, to, ppm = view(mon["x"] + 300, mon["z"] - 250, 3200, size, 8192, on)
    sp = [dr for dr in drawn if dr[0] == "spawn"]
    best = min(sp, key=lambda dr: (dr[1] - size * 0.3) ** 2 + (dr[2] - size * 0.62) ** 2)
    b = window(pic, "World Map", on, counts, (int(best[1]) + 14, int(best[2]) - 8, jar_lines(best[3]["x"], best[3]["z"]) + spawn_lines(best[3])))
    b.save(OUT + "/worldmap_zoomed.png")
    print(OUT + "/worldmap_zoomed.png", "%.3f px/m" % ppm)
    # C: the legend collapsed, mid zoom (racial / clan city names appear from 0.05 px / m)
    pic, drawn, to, ppm = view(1500, -1500, 12000, size, 4096, on)
    c = window(pic, "World Map", on, counts, None, open_=False)
    c.save(OUT + "/worldmap_mid_collapsed.png")
    print(OUT + "/worldmap_mid_collapsed.png", "%.3f px/m" % ppm)


if __name__ == "__main__":
    main()
