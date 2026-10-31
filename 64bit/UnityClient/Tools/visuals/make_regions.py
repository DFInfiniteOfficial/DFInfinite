"""Builds Assets/DFMirror/Resources/DFMirrorRegions.txt for the mirror's region visuals (MirrorRegions.cs).

One line per exported world tile: biome shares from the tile's terrain layers (World/Export/<tile>/meta.json), tree
density (placements.csv), a coast flag and the Niflheim weight (the snow island in the north-west: the snow-dominant
tile cluster A..L / 02..09). Paths come from dfi_paths.py (workspace root), never machine paths.
    python -I Tools/visuals/make_regions.py
"""
import csv, glob, json, os, re, sys

HERE = os.path.dirname(os.path.abspath(__file__))
root = HERE
while not os.path.exists(os.path.join(root, 'dfi_layout.tsv')):
    up = os.path.dirname(root)
    if up == root: sys.exit('workspace root (dfi_layout.tsv) not found')
    root = up
UC = os.path.join(root, '64bit', 'UnityClient')
EXPORT = os.path.join(UC, 'World', 'Export')
OUT = os.path.join(UC, 'Project', 'Assets', 'DFMirror', 'Resources', 'DFMirrorRegions.txt')
ZONES = os.path.join(root, '64bit', 'Client', 'data', 'dev', 'dfdata', 'xml-files', 'zones')
WEATHER = os.path.join(root, '64bit', 'Client', 'data', 'dev', 'dfdata', 'xml-files', 'objectspace', 'environment', 'weather')

def areas(xml_path):
    # Area Name -> (tiles, {Sunrise/Midday/Sunset/Midnight: [files]}) from an env_*_settings.xml
    txt = open(xml_path, encoding='utf-8', errors='replace').read()
    out = {}
    for m in re.finditer(r'<Area Name="([^"]*)"[^>]*Tiles="([^"]*)"\s*>(.*?)</Area>', txt, re.S):
        files = {}
        for part in ('Sunrise', 'Midday', 'Sunset', 'Midnight'):
            pm = re.search('<%s>(.*?)</%s>' % (part, part), m.group(3), re.S)
            files[part] = re.findall(r'File="([^"]*)"', pm.group(1)) if pm else []
        out[m.group(1)] = ([t.strip() for t in m.group(2).split(',') if t.strip()], files)
    return out

def col(block_name, txt):
    m = re.search(r'<%s>\s*<SFColor A="[^"]*" B="([^"]*)" G="([^"]*)" R="([^"]*)"' % block_name, txt)
    return (float(m.group(3)), float(m.group(2)), float(m.group(1))) if m else (0.7, 0.75, 0.8)

def flt(block_name, txt, d):
    m = re.search(r'<%s>\s*<SFFloat Value="([^"]*)"' % block_name, txt)
    return float(m.group(1)) if m else d

weather_of = {}   # tile -> (day fog rgb, day cloud rgb, cloud cover, day sun rgb, night fog rgb)
for name, (tiles, files) in areas(os.path.join(ZONES, 'env_weather_settings.xml')).items():
    def load(f):
        pth = os.path.join(WEATHER, f)
        return open(pth, encoding='utf-8', errors='replace').read() if os.path.exists(pth) else ''
    day = load(files['Midday'][0]) if files['Midday'] else ''
    night = load(files['Midnight'][0]) if files['Midnight'] else ''
    rec = (col('FogColor', day), col('CloudColor', day), flt('CloudCover', day, 0.5), col('LightColor', day), col('FogColor', night), name)
    for t in tiles: weather_of[t] = rec

RACES = ['human', 'dwarf', 'alfar', 'mahirim', 'mirdain', 'ork']
REGIONS = {'Ice continent': 'ice', 'Desert Continent': 'desertc', 'Jugnle Continent': 'junglec', 'Wasteland Continent': 'wastec',
           'Central Area': 'central', 'Island Area': 'island', 'Sea Area': 'sea'}
race_of, region_of = {}, {}
for name, (tiles, _) in areas(os.path.join(ZONES, 'env_music_settings.xml')).items():
    low = name.lower()
    for i, r in enumerate(RACES):
        if low.startswith(r[:5]) or (r == 'dwarf' and low.startswith('dwarven')):
            for t in tiles: race_of[t] = i + 1
    if name in REGIONS:
        for t in tiles: region_of[t] = REGIONS[name]

CATS = [  # (name, layer-name regex)
    ('snow', r'snow|glacier'),
    ('desert', r'sand_01'),
    ('volcanic', r'lava|burned|sand_volcanic|rock_red|central_area|central_01'),
    ('wasteland', r'wasteland'),
    ('jungle', r'jungle'),
    ('swamp', r'swamp'),
    ('autumn', r'autumn|grass_yellow'),
    ('temperate', r'grass_normal|grass_highlands|forestfloor|cropfield'),
    ('alfar', r'rock_alfar'),
]

def col_index(name):
    m = re.match(r'([A-Z]+)(\d+)$', name)
    letters = m.group(1); n = 0
    for ch in letters: n = n * 26 + (ord(ch) - 64)
    return n, int(m.group(2))

lines = ['# tile corner_x corner_z ' + ' '.join(c for c, _ in CATS) + ' trees coast niflheim min_h max_h race(0 none,1 human,2 dwarf,3 alfar,4 mahirim,5 mirdain,6 ork) region fogR fogG fogB cloudR cloudG cloudB cover sunR sunG sunB nfogR nfogG nfogB weather_area']
for meta_path in sorted(glob.glob(os.path.join(EXPORT, '*', 'meta.json'))):
    m = json.load(open(meta_path))
    tile = m['tile']
    share = {c: 0.0 for c, _ in CATS}
    for l in m.get('layers', []):
        for c, rx in CATS:
            if re.search(rx, l['name']): share[c] += l['share']; break
    trees = 0
    pp = os.path.join(os.path.dirname(meta_path), 'placements.csv')
    if os.path.exists(pp):
        with open(pp, newline='') as f:
            for r in csv.DictReader(f):
                if r['category'] == 'tree': trees += 1
    coast = 1 if m.get('sea_level', -1e5) > -1e4 or m['min_height'] < 140 else 0
    # Niflheim = the "Ice continent" music area (A05..H08, D07 centre); snowy tiles of that area count fully
    nifl = 1.0 if region_of.get(tile) == 'ice' else 0.0
    vals = ' '.join('%.3f' % share[c] for c, _ in CATS)
    w = weather_of.get(tile, ((0.7, 0.75, 0.8), (1, 1, 1), 0.5, (1, 0.95, 0.9), (0.05, 0.06, 0.1), 'none'))
    extra = '%d %s %s %s %.3f %s %s %s' % (race_of.get(tile, 0), region_of.get(tile, '-'), ' '.join('%.3f' % v for v in w[0]), ' '.join('%.3f' % v for v in w[1]), w[2],
                                        ' '.join('%.3f' % v for v in w[3]), ' '.join('%.3f' % v for v in w[4]), w[5])
    lines.append('%s %.1f %.1f %s %d %d %.3f %.1f %.1f %s' % (tile, m['corner_x'], m['corner_z'], vals, trees, coast, nifl, m['min_height'], m['max_height'], extra))
os.makedirs(os.path.dirname(OUT), exist_ok=True)
open(OUT, 'w', newline='\n').write('\n'.join(lines) + '\n')
print('wrote', OUT, len(lines) - 1, 'tiles')
