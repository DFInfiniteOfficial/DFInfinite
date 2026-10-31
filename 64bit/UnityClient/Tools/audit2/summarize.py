r"""Worst-30 tables (markdown) from the audit2 CSVs -> reports\audit2\worst30.md (+ worst30_*.csv)."""
import os, sys, csv, math, collections
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import world as W
R = W.REPORTS
rd = lambda n: list(csv.DictReader(open(os.path.join(R, n))))
water = rd("water_problems.csv"); ground = rd("ground_problems.csv")
out = ["# audit2 - worst cases (world x, y, z = render target)", ""]


def table(title, rows, cols, fname):
    out.extend(["## " + title, "", "| # | " + " | ".join(c for c, _ in cols) + " |", "|" + "---|" * (len(cols) + 1)])
    for i, r in enumerate(rows[:30], 1):
        out.append("| %d | " % i + " | ".join(str(f(r)) for _, f in cols) + " |")
    out.append("")
    with open(os.path.join(R, fname), "w", newline="") as f:
        if rows:
            w = csv.DictWriter(f, list(rows[0].keys())); w.writeheader(); w.writerows(rows[:30])


xyz = ("x, y, z", lambda r: "%s, %s, %s" % (r["x"], r["y"], r["z"]))
wcols = [("tile", lambda r: r["tile"]), ("mesh", lambda r: r["mesh"]), ("kind", lambda r: r["kind"]), ("status", lambda r: r["status"]),
         ("cause", lambda r: r["cause"]), xyz, ("hidden %", lambda r: round(100 * float(r["hidden_frac"] or 0))),
         ("edge float %", lambda r: round(100 * float(r["edge_float_frac"] or 0))), ("median water-ground m", lambda r: r["median_d_all"]),
         ("area m2", lambda r: r["area_m2"])]
hid = [r for r in water if r["status"].startswith("hidden")]
flo = [r for r in water if "floating" in r["status"]]
flo.sort(key=lambda r: -float(r["edge_float_frac"] or 0) * math.log1p(float(r["area_m2"] or 0)))
table("Water hidden under the visible ground (%d)" % len(hid), hid, wcols, "worst30_water_hidden.csv")
table("Water floating / hanging edges (%d)" % len(flo), flo, wcols, "worst30_water_floating.csv")

gcols = [("tile", lambda r: r["tile"]), ("kind", lambda r: r["kind"]), ("mesh", lambda r: r["mesh"]), ("cause", lambda r: r["cause"]),
         xyz, ("severity m", lambda r: r["severity_m"]), ("height m", lambda r: r["height"]), ("ground m", lambda r: r["ground_med"])]
sev = lambda r: -abs(float(r["severity_m"])) * math.log1p(max(float(r["height"]), float(r["extent"])))
uni = [r for r in ground if r["cause"] != "darkfall_data"]; uni.sort(key=sev)
table("Unity-only object problems (cause is the export / heightmap, not Darkfall) (%d)" % len(uni), uni, gcols, "worst30_ground_unity_only.csv")
for flag, title, filt in (("floating", "Floating buildings / props / rocks", lambda r: r["kind"] not in ("tree", "bush")),
                          ("floating", "Floating trees / bushes (trunk base above ground; Gaia replacements show the gap)", lambda r: r["kind"] in ("tree", "bush")),
                          ("buried", "Buried objects (top below ground), excluding expected-sunk kinds", lambda r: r["expected_sunk"] == "0"),
                          ("sunk_trunk", "Trees with the trunk base > 2 m under ground", lambda r: r["kind"] == "tree"),
                          ("lower_layer", "Objects on Darkfall's lower layer hidden by the heightmap", lambda r: True)):
    rr = [r for r in ground if r["flag"] == flag and filt(r)]; rr.sort(key=sev)
    table("%s (%d)" % (title, len(rr)), rr, gcols, "worst30_ground_%s_%s.csv" % (flag, "veg" if "trees" in title.lower()[:20] else "obj"))
open(os.path.join(R, "worst30.md"), "w").write("\n".join(out) + "\n")
print("worst30.md written")
