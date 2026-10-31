"""Read-only inventory of the effects actually selected by actor templates (xml/animations) and
equipment (xml/waw: armour/hair .sfam swapped onto actors, weapons/shields .sfm attached to bones).

Selection rule mirrors VisualRenderer: GlobalShader TRUE -> the global shader for every material,
otherwise the per-subset SubsetShaders entries. Shader XML -> RenderEffect from xml/shader/*.xml.
Writes reports/actor_effect_inventory.json; prints a table. Original data is never modified.
"""
import json, re, sys
from collections import defaultdict
from pathlib import Path

import sys, pathlib
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi
ROOT = (dfi.CLIENT64 / 'data/dev/dfdata/xml')
OUT = Path(__file__).resolve().parent / 'reports/actor_effect_inventory.json'


def text(path):
    return path.read_bytes().decode('latin-1').replace('\x00', '')


def shader_effects():
    table = {}
    for path in (ROOT / 'shader').glob('*.xml'):
        m = re.search(r'<RenderEffect>\s*<SFString\s+Value="([^"]+)"', text(path), re.I)
        if m:
            table[path.name.lower()] = m[1].lower()
    return table


def selection(source):
    normal = re.search(r'<Shaders>.*?<Normal>(.*?)</Normal>', source, re.S | re.I)
    if not normal:
        return None
    body = normal[1]
    g = re.search(r'<GlobalShader>\s*<SFBool\s+Value="(\w+)"\s*/>\s*<SFString\s+Value="([^"]*)"', body, re.I)
    subsets = re.findall(r'<Shader\d+>\s*<SFString\s+Value="([^"]*)"', body, re.I)
    mesh = re.search(r'<Normal>\s*<SFBool[^>]*>\s*<SFString\s+Value="([^"]*)"', source, re.I)
    return {'global_enabled': bool(g) and g[1].lower() == 'true', 'global': g[2] if g else '', 'subsets': subsets,
            'mesh': mesh[1] if mesh else ''}


def main():
    effects = shader_effects()
    rows = defaultdict(lambda: {'templates': 0, 'equipment': 0, 'equipment_sfam': 0, 'equipment_sfm': 0, 'via': set(), 'examples': []})
    unresolved = defaultdict(int)
    for group, folder in (('templates', 'animations'), ('equipment', 'waw')):
        for path in sorted((ROOT / folder).rglob('*.xml')):
            sel = selection(text(path))
            if not sel:
                continue
            if group == 'templates':
                if not sel['global_enabled']:
                    continue  # matches the 626 enabled-template scope of equipment_shader_evidence.json
                names = [(sel['global'], 'global')]
            else:
                names = [(sel['global'], 'global')] if sel['global_enabled'] else [(n, 'subset') for n in sel['subsets']]
            seen = set()
            for name, via in names:
                effect = effects.get(Path(name.replace('\\', '/')).name.lower())
                if not effect:
                    unresolved[name] += 1
                    continue
                if effect in seen:
                    continue
                seen.add(effect)
                row = rows[effect]
                row[group] += 1
                row['via'].add(via)
                if group == 'equipment':
                    row['equipment_' + ('sfam' if sel['mesh'].lower().endswith('.sfam') else 'sfm')] += 1
                if len(row['examples']) < 4:
                    row['examples'].append(f'{folder}/{path.relative_to(ROOT / folder).as_posix()}')
    result = {k: {**v, 'via': sorted(v['via'])} for k, v in sorted(rows.items(), key=lambda kv: -(kv[1]['templates'] + kv[1]['equipment']))}
    OUT.write_text(json.dumps({'effects': result, 'unresolved_shader_names': dict(unresolved)}, indent=1) + '\n', encoding='utf-8')
    for k, v in result.items():
        print(f"{k:42s} templates {v['templates']:4d} equipment {v['equipment']:4d} (sfam {v['equipment_sfam']}, sfm {v['equipment_sfm']}) via {','.join(v['via'])} e.g. {v['examples'][0]}")
    print('unresolved', dict(unresolved))


if __name__ == '__main__':
    main()
