"""Contact sheet for dfdx11_actor_visual_tests --effects: per case/frame D3D9 | DX11 | |diff| x16 (512px BGRA dumps).
Usage: python actor_effects_sheet.py [hardware|warp] [frame]  -> reports/skin_effects_sheet_<device>_f<frame>.png (read-only on inputs)."""
import json, sys
from pathlib import Path
from PIL import Image, ImageChops, ImageDraw

REPORTS = Path(__file__).resolve().parent / 'reports'
tag = sys.argv[1] if len(sys.argv) > 1 else 'hardware'
cases = json.loads((REPORTS / f'skin_effects_{tag}.json').read_text(encoding='utf-8'))['cases']
tile, size, per_row = 170, 512, 2
frame_filter = int(sys.argv[2]) if len(sys.argv) > 2 else 0
rows = [(c['case'], frame_filter) for c in cases if frame_filter < len(c['frames'])]
lines = (len(rows) + per_row - 1) // per_row
sheet = Image.new('RGB', (tile * 3 * per_row + 8 * (per_row - 1), (tile + 14) * lines), (24, 24, 24))
draw = ImageDraw.Draw(sheet)
for i, (name, frame) in enumerate(rows):
    images = []
    for api in ('d3d9', 'dx11'):
        raw = (REPORTS / f'skin_effects_{name}_f{frame}_{api}_{tag}.bgra').read_bytes()
        images.append(Image.frombytes('RGBA', (size, size), raw, 'raw', 'BGRA').convert('RGB'))
    diff = ImageChops.difference(*images).point(lambda v: min(255, v * 16))
    y, x = (i // per_row) * (tile + 14), (i % per_row) * (tile * 3 + 8)
    for k, image in enumerate(images + [diff]):
        sheet.paste(image.resize((tile, tile), Image.LANCZOS), (x + k * tile, y + 14))
    draw.text((x + 2, y + 1), f'{name} f{frame}  (D3D9 | DX11 | diff x16)', fill=(230, 230, 230))
out = REPORTS / f'skin_effects_sheet_{tag}_f{frame_filter}.png'
sheet.save(out)
print(out)
