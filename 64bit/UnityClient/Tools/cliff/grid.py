# grid.py <before> <after> <out> [tags...]: before | after side by side per tag, from Screenshots\cliff
import sys
from PIL import Image
import sys, pathlib
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi
D = str(dfi.UNITY / "Screenshots" / "cliff")
b, a, out = sys.argv[1:4]
tags = sys.argv[4:] or ['s18a','s18a_low','s18b','s18b_low','o18a','o18a_low','o18b','o18b_low','f06a','f06a_low','f06b','f06b_low']
W = Image.new('RGB', (1280, 360 * len(tags)))
for i, t in enumerate(tags):
    for j, p in enumerate((b, a)):
        W.paste(Image.open(f"{D}\{p}_{t}.png").resize((640, 360)), (j * 640, i * 360))
W.save(out)
