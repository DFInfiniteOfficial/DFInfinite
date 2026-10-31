r"""Top-down pictures of every holding for the City Builder map (Source/notes/ui_overhaul.md 5h, step A).

Source: the game's own world map, finest level gui/map/world/16384/ (32 x 32 tiles of 512 px, DXT1). The world
spans x -16384..16384 and z -16384..16384 metres (north = +z up), so 1 px = 2 m:
    px = (0.5 + x / 32768) * 16384,   py = (0.5 - z / 32768) * 16384
(the mapping of the jar's world map debug view ikq.cr; checked on Mar Shral: the plan's build spots sit on the
pale building pads of the picture). Tile names: column letter(s) a..z, aa.. (kcc.bP), row 01..32.

For each plan file in data/dev/dfdata/xml-files/server/city/*.xml: the square of half-size H around the holding's
centre, H = map_half(extent) metres (the same formula as DfUiCityPlan.mapHalf), cropped, scaled to 256 x 256,
darkened and desaturated for the dark theme (the spot dots stay readable), written as DXT5:
    data/dev/dfdata/texture/dds/gui/dfui/citybuilder/<slug>.dds     slug = lower case name, spaces -> "_"
plus citybuilder/maps.txt (slug, H, metres per source pixel) for the simulator.

  python -I 32bit/Server/tools/citybuilder_maps.py [name ...]
"""
import math, os, re, sys
import xml.etree.ElementTree as ET
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import admin_skin as A
import dds_preview as D
from PIL import Image, ImageEnhance

import sys, pathlib  # noqa: E401
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi  # noqa: E402
ROOT = dfi.GAME32.as_posix()   # game install root (data, jre, Build)
CITY = ROOT + "/data/dev/dfdata/xml-files/server/city"
TILES = ROOT + "/data/dev/dfdata/texture/dds/gui/map/world/16384/"
OUT = ROOT + "/data/dev/dfdata/texture/dds/gui/dfui/citybuilder"
SIZE = 256
WORLD = 32768.0
MAP_PX = 16384
TILE = 512


def map_half(extent):
    """half-size in metres of the square the picture covers: 15 % around the farthest spot, in 16 m steps"""
    return int(math.ceil(max(20.0, extent) * 1.15 / 16.0)) * 16


def is_template(name):
    """the race templates and the test city are not holdings in the world (same rule as DfUiCityPlan.isTemplate)"""
    n = name.strip().lower()
    return "default" in n or n == "city test"


def slug(name):
    return re.sub(r"\s+", "_", name.strip().lower())


def tile_name(col, row):
    return chr(97 + col % 26) * (col // 26 + 1) + "%02d" % (row + 1)


_cache = {}


def tile(col, row):
    key = (col, row)
    if key not in _cache:
        p = TILES + tile_name(col, row) + ".dds"
        if 0 <= col < 32 and 0 <= row < 32 and os.path.isfile(p):
            w, h, px = D.decode_dds(p)
            im = Image.new("RGB", (w, h))
            im.putdata([tuple(int(round(c * 255)) for c in q[:3]) for q in px])
        else:
            im = Image.new("RGB", (TILE, TILE), (24, 28, 33))
        _cache[key] = im
    return _cache[key]


def crop(cx, cz, half):
    """the world square [cx-half, cx+half] x [cz-half, cz+half] from the 16384 map (2 m / px)"""
    x0 = (0.5 + (cx - half) / WORLD) * MAP_PX
    y0 = (0.5 - (cz + half) / WORLD) * MAP_PX
    n = 2 * half * MAP_PX / WORLD
    c0, r0 = int(math.floor(x0 / TILE)), int(math.floor(y0 / TILE))
    c1, r1 = int(math.floor((x0 + n) / TILE)), int(math.floor((y0 + n) / TILE))
    big = Image.new("RGB", ((c1 - c0 + 1) * TILE, (r1 - r0 + 1) * TILE))
    for r in range(r0, r1 + 1):
        for c in range(c0, c1 + 1):
            big.paste(tile(c, r), ((c - c0) * TILE, (r - r0) * TILE))
    ox, oy = x0 - c0 * TILE, y0 - r0 * TILE
    return big.crop((int(round(ox)), int(round(oy)), int(round(ox + n)), int(round(oy + n))))


def themed(im):
    im = im.resize((SIZE, SIZE), Image.LANCZOS)
    im = ImageEnhance.Color(im).enhance(0.7)
    im = ImageEnhance.Brightness(im).enhance(0.62)
    return im


def fl(v):
    """the plan files write some floats Java-style ("0.6f"); Java's parseFloat reads them, so must we"""
    return float(v.strip().rstrip("fFdD"))


def plan(path):
    r = ET.parse(path).getroot()
    c = r.find("SFPosition/SFVector3")
    cx, cz = fl(c.get("X")), fl(c.get("Z"))
    ext = 20.0
    for e in r.iter("ElementInfo"):
        p = e.find("SFPosition/SFVector3")
        ext = max(ext, abs(fl(p.get("X")) - cx), abs(fl(p.get("Z")) - cz))
    return r.get("Name"), cx, cz, ext


def picture(name_or_path):
    """-> (name, PIL image 256x256 themed, half) for one plan file"""
    name, cx, cz, ext = plan(name_or_path)
    half = map_half(ext)
    return name, themed(crop(cx, cz, half)), half


def to_img(im):
    out = A.Img(im.width, im.height, (0.0, 0.0, 0.0, 1.0))
    px = list(im.getdata())
    for i, (r, g, b) in enumerate(px):
        out.px[i] = [r / 255.0, g / 255.0, b / 255.0, 1.0]
    return out


def main(argv):
    os.makedirs(OUT, exist_ok=True)
    files = sorted(f for f in os.listdir(CITY) if f.endswith(".xml"))
    want = [a.lower() for a in argv]
    rows = []
    for f in files:
        name, cx, cz, ext = plan(os.path.join(CITY, f))
        if is_template(name):
            continue                                      # race templates ("ORK DEFAULT CITY") and "City Test": no place
        if want and name.lower() not in want and slug(name) not in want:
            continue
        half = map_half(ext)
        im = themed(crop(cx, cz, half))
        A.write_dds_dxt5(os.path.join(OUT, slug(name) + ".dds"), to_img(im))
        rows.append("%s\t%d\t%.2f" % (slug(name), half, 2.0))
        print("%-28s H=%4d m  %d x %d px, source %.0f px (2 m/px) -> %.2f m/px in the texture" % (name, half, SIZE, SIZE, half, 2.0 * half / SIZE))
    if not want:
        with open(os.path.join(OUT, "maps.txt"), "w", newline="\n") as fh:
            fh.write("# slug\thalf-size m\tmetres per source pixel (generated by Source/tools/citybuilder_maps.py)\n")
            fh.write("\n".join(rows) + "\n")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
