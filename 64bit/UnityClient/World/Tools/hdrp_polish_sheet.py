# Contact sheet: hdrp_polish_sheet.py <out.png> <width_per_image> <dirA> [<dirB> ...] [--only a,b,c]
# One row per shot name (mirror_<name>.png, *_hold skipped), one column per directory, labels on top.
import sys, os
from PIL import Image, ImageDraw

args = sys.argv[1:]
only = None
if '--only' in args:
    i = args.index('--only'); only = args[i + 1].split(','); del args[i:i + 2]
out, w, dirs = args[0], int(args[1]), args[2:]
names = []
for d in dirs:
    for f in sorted(os.listdir(d)):
        if f.endswith('.png') and '_hold' not in f and f.startswith('mirror_'):
            n = f[7:-4]
            if n not in names and (only is None or n in only):
                names.append(n)
if only: names = [n for n in only if n in names]
h = w * 9 // 16
lab = 18
sheet = Image.new('RGB', (w * len(dirs), (h + lab) * len(names)), (20, 20, 20))
dr = ImageDraw.Draw(sheet)
for r, n in enumerate(names):
    for c, d in enumerate(dirs):
        p = os.path.join(d, 'mirror_' + n + '.png')
        y = r * (h + lab)
        dr.text((c * w + 4, y + 3), n + '  [' + os.path.basename(os.path.normpath(d)) + ']', fill=(230, 230, 230))
        if os.path.exists(p):
            im = Image.open(p).convert('RGB').resize((w, h), Image.LANCZOS)
            sheet.paste(im, (c * w, y + lab))
sheet.save(out)
print(out, sheet.size, len(names), 'rows')
