# Side-by-side URP | HDRP per spot with frame times -> Screenshots\hdrp_pilot\<spot>_urp_vs_hdrp.png
import json, os, sys, pathlib
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi
from PIL import Image, ImageDraw, ImageFont
R = str(dfi.UNITY / "Screenshots" / "hdrp_pilot")
raw = os.path.join(R, "raw")
FONTS = os.path.join(os.environ.get("WINDIR", r"C:\Windows"), "Fonts")
font = ImageFont.truetype(os.path.join(FONTS, "arialbd.ttf"), 34); small = ImageFont.truetype(os.path.join(FONTS, "arial.ttf"), 26)
rows = []
for spot in ["forest", "coast", "cave", "city", "night", "closeup", "island"]:
    pu, ph = os.path.join(raw, f"{spot}_urp.png"), os.path.join(raw, f"{spot}_hdrp.png")
    if not (os.path.exists(pu) and os.path.exists(ph)): print("missing", spot); continue
    ju = json.load(open(pu[:-4] + ".json")); jh = json.load(open(ph[:-4] + ".json"))
    a, b = Image.open(pu).convert("RGB"), Image.open(ph).convert("RGB")
    band = 110
    out = Image.new("RGB", (a.width + b.width + 8, a.height + band), (18, 18, 18))
    out.paste(a, (0, band)); out.paste(b, (a.width + 8, band))
    d = ImageDraw.Draw(out)
    for x, name, j in [(0, "URP 17", ju), (a.width + 8, "HDRP 17", jh)]:
        d.text((x + 20, 10), f"{spot.upper()} - {name}", font=font, fill=(240, 240, 240))
        d.text((x + 20, 58), f"frame (render + GPU wait) {j['frame_avg']:.2f} ms avg / {j['frame_med']:.2f} med   |   CPU render call {j['cpu_avg']:.2f} ms   |   {j['w']}x{j['h']}, {j['frames']} frames, {j['gpu']}", font=small, fill=(200, 200, 200))
    out.save(os.path.join(R, f"{spot}_urp_vs_hdrp.png"))
    rows.append((spot, ju, jh))
with open(os.path.join(R, "frame_times.txt"), "w") as f:
    f.write("spot      URP frame ms (avg/med)  URP cpu ms   HDRP frame ms (avg/med)  HDRP cpu ms   ratio\n")
    for s, u, h in rows:
        f.write(f"{s:9} {u['frame_avg']:7.2f} / {u['frame_med']:6.2f}      {u['cpu_avg']:6.2f}      {h['frame_avg']:7.2f} / {h['frame_med']:6.2f}       {h['cpu_avg']:6.2f}     x{h['frame_avg']/max(u['frame_avg'],0.01):.2f}\n")
print(open(os.path.join(R, "frame_times.txt")).read())
