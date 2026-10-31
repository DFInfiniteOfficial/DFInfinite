"""World-wide structural audit (no Unity). Finds generator problems that affect many tiles:
failed mesh exports still placed, Darkfall vegetation/rock meshes with no mapping rule (fall through to generic),
ground types with no GroundRule, water meshes, and odd per-tile stats. Writes a report to Logs\audit.txt."""
import os, csv, json, collections, re
import sys, pathlib
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi
EXPORT = str(dfi.UNITY_WORLD / "Export")
GEN = str(dfi.UNITY / "Project" / "Assets" / "DFWorld" / "Editor" / "DFWorldGen.cs")   # the game project (README "Game project")

gen = open(GEN, encoding="utf-8").read()


def rule_keys(block):
    m = re.search(block + r"\s*=\s*\{(.+?)\};", gen, re.S)
    return re.findall(r'\("([^"]*)"', m.group(1)) if m else []


tree_keys = rule_keys("TreeRules")
bush_keys = rule_keys("BushRules")
rock_keys = rule_keys("RockRules")
ground_keys = [k for k in rule_keys("GroundRules")]
print("rule keys: tree", len(tree_keys), "bush", len(bush_keys), "rock", len(rock_keys), "ground", len(ground_keys))


def matched(name, keys):
    nl = name.lower()
    for k in keys:
        if k == "" or k in nl:
            return k
    return None


tiles = sorted(t for t in os.listdir(EXPORT) if os.path.exists(os.path.join(EXPORT, t, "meta.json")))
skipped = collections.Counter()           # Darkfall meshes whose OBJ export failed, still placed
generic_veg = collections.Counter()        # tree/bush meshes that only match the catch-all "" rule
generic_rock = collections.Counter()
ground_unmatched = collections.Counter()
water_meshes = collections.Counter()
cat_tot = collections.Counter()
tile_stats = []

for t in tiles:
    d = os.path.join(EXPORT, t)
    cats = collections.Counter()
    for row in csv.DictReader(open(os.path.join(d, "placements.csv"))):
        c = row["category"]; mesh = row["mesh"]; cats[c] += 1; cat_tot[c] += 1
        if c.startswith("skipped_"):
            skipped[mesh] += 1
        elif c == "tree":
            if matched(mesh, tree_keys) in ("", None): generic_veg[mesh] += 1
        elif c == "bush":
            if matched(mesh, bush_keys) in ("", None): generic_veg[mesh] += 1
        elif c == "rock":
            if matched(mesh, rock_keys) in ("", None): generic_rock[mesh] += 1
        elif c == "water":
            water_meshes[mesh] += 1
    meta = json.load(open(os.path.join(d, "meta.json")))
    for l in meta["layers"]:
        if matched(l["name"], ground_keys) is None:
            ground_unmatched[l["name"]] += 1
    tile_stats.append((t, meta["min_height"], meta["max_height"], cats))

out = []
out.append("=== WORLD AUDIT ===  %d tiles" % len(tiles))
out.append("category totals: " + ", ".join("%s=%d" % kv for kv in cat_tot.most_common()))
out.append("")
out.append("FAILED MESH EXPORTS still placed (%d distinct, %d placements):" % (len(skipped), sum(skipped.values())))
for m, n in skipped.most_common(40): out.append("  %5d  %s" % (n, m))
out.append("")
out.append("GROUND TYPES with no GroundRule (fall through to forest floor): %d" % len(ground_unmatched))
for m, n in ground_unmatched.most_common(): out.append("  %5d tiles  %s" % (n, m))
out.append("")
out.append("TREE/BUSH meshes hitting only the catch-all rule (%d distinct, %d placements):" % (len(generic_veg), sum(generic_veg.values())))
for m, n in generic_veg.most_common(40): out.append("  %5d  %s" % (n, m))
out.append("")
out.append("ROCK meshes hitting only the catch-all rule (%d distinct, %d placements):" % (len(generic_rock), sum(generic_rock.values())))
for m, n in generic_rock.most_common(30): out.append("  %5d  %s" % (n, m))
out.append("")
out.append("WATER mesh types (%d distinct):" % len(water_meshes))
for m, n in water_meshes.most_common(30): out.append("  %5d  %s" % (n, m))
rep = "\n".join(out)
os.makedirs(dfi.UNITY_WORLD / "Logs", exist_ok=True); open(dfi.UNITY_WORLD / "Logs" / "audit.txt", "w").write(rep)
print(rep[:4000])
