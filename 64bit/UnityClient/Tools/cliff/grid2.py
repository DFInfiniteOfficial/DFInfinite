# grid2.py <before> <after> <out> tags...: before | after per tag from Screenshots\cliff\round2
import sys, os
from PIL import Image
import sys, pathlib
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi
D = str(dfi.UNITY / "Screenshots" / "cliff" / "round2")
b, a, out = sys.argv[1:4]; tags = sys.argv[4:]
W = Image.new('RGB', (1280, 360 * len(tags)))
for i, t in enumerate(tags):
    for j, p in enumerate((b, a)):
        W.paste(Image.open(os.path.join(D, p + "_" + t + ".png")).resize((640, 360)), (j * 640, i * 360))
W.save(out)
