"""Placed world effects for the Unity client (visuals2, 2026-10-30 night).

Reads the original level effects (xml-files/zones/dynamic_objects_effects.xml, 23,406 SFLevelObjectSpecialEffect entries) and
writes Project/Assets/DFMirror/Resources/DFMirrorPlacedFx.txt: one line per kept spot "kind x y z" (Darkfall world metres,
TargetPosition = where the effect sits). Kinds kept (the rest are insects / birds / fish the ambient particles already cover):
  S chimney / building smoke   se_env_smoke0x, se_smoke0x, se_quest_mesh_smoke
  V volcano / lava smoke       se_env_vulcano_smoke_*, se_env_lava_smoke*
  T steam vents / falls steam  se_env_steam_*, se_env_waterfall_steam_*
  F torch                      se_torch01
  B fire (hearth, forge, camp) se_fire*
Spots below y 0 are dungeon pages (y ~ -2000) and are skipped.
Usage: python make_placed_fx.py [xml] [out]
"""
import os, re, sys
HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.normpath(os.path.join(HERE, '..', '..', '..'))   # 64bit
XML = os.path.join(ROOT, 'Client', 'data', 'dev', 'dfdata', 'xml-files', 'zones', 'dynamic_objects_effects.xml')
OUT = os.path.join(ROOT, 'UnityClient', 'Project', 'Assets', 'DFMirror', 'Resources', 'DFMirrorPlacedFx.txt')

def kind(n):
    n = n.lower()
    if 'vulcano_smoke' in n or 'lava_smoke' in n: return 'V'
    if 'steam' in n: return 'T'
    if 'smoke' in n: return 'S'
    if n.startswith('se_torch'): return 'F'
    if n.startswith('se_fire'): return 'B'
    return None

def main():
    xml = sys.argv[1] if len(sys.argv) > 1 else XML
    out = sys.argv[2] if len(sys.argv) > 2 else OUT
    text = open(xml, encoding='utf-8', errors='replace').read()
    rx = re.compile(r'<SFLevelObjectSpecialEffect>.*?<SFEffectType>\s*<SFString Value="([^"]+)"/>.*?<TargetPosition>\s*<SFVector3 X="([-\d.eE]+)" Y="([-\d.eE]+)" Z="([-\d.eE]+)"/>', re.S)
    rows, counts, total = [], {}, 0
    for m in rx.finditer(text):
        total += 1
        k = kind(m.group(1))
        if not k: continue
        x, y, z = float(m.group(2)), float(m.group(3)), float(m.group(4))
        if y < 0: continue
        rows.append(f'{k} {x:.2f} {y:.2f} {z:.2f}')
        counts[k] = counts.get(k, 0) + 1
    with open(out, 'w', encoding='ascii', newline='\n') as f:
        f.write('# kind x y z (Tools/visuals/make_placed_fx.py from zones/dynamic_objects_effects.xml) S smoke V volcano T steam F torch B fire\n')
        f.write('\n'.join(rows) + '\n')
    print(f'{total} effects read, {len(rows)} kept {counts} -> {out}')

if __name__ == '__main__':
    main()
