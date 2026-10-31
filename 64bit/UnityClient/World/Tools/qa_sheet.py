"""Build a labelled contact sheet for a set of tiles.  python qa_sheet.py <sheet_name> <tile1> <tile2> ...
Each row = one tile, four columns = overview | settlement | water | forest. Reads World\\Screenshots\\<TILE>_0N_*.png."""
import sys, os, glob
from PIL import Image, ImageDraw

SHOTS = ["01_overview", "02_village", "03_mill_water", "04_forest"]
import sys, pathlib
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi
SRC = str(dfi.UNITY_WORLD / "Screenshots")
name = sys.argv[1]
tiles = sys.argv[2:]
w, h = 640, 360
sheet = Image.new("RGB", (w * 4, (h + 20) * len(tiles)), "black")
d = ImageDraw.Draw(sheet)
for r, t in enumerate(tiles):
    for c, s in enumerate(SHOTS):
        files = glob.glob(os.path.join(SRC, f"{t}_{s}.png"))
        if not files:
            continue
        im = Image.open(files[0]).convert("RGB").resize((w, h))
        sheet.paste(im, (c * w, r * (h + 20) + 20))
    d.text((6, r * (h + 20) + 4), f"{t}:  overview | settlement | water/river | forest/detail", fill="white")
out = os.path.join(SRC, f"qa_{name}.png")
sheet.save(out)
print(out, sheet.size)
