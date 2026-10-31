"""Read-only census of local monster skills against btw/heq AI selection rules."""
from pathlib import Path
import xml.etree.ElementTree as ET
import json
from collections import Counter

import sys  # noqa: E402
sys.path.insert(0, str(next(p for p in Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi  # noqa: E402
BASE = dfi.GAME32   # game install root (data)
DATA = BASE / 'data/dev/dfdata/xml-files'
OUT = dfi.NOTES / 'notes'   # old Source/notes

def value(node, path, default=''):
    child = node.find(path)
    return child.get('Value', default) if child is not None else default

def tree(filename):
    result = {}
    def visit(node, ancestors):
        name = value(node, 'SFName/SFString')
        if name:
            result[name.lower()] = dict(name=name, ancestors=ancestors,
                mode=value(node, 'SFModeName/SFString'),
                category=value(node, 'SFCategoryName/SFString'),
                has_file=value(node, 'SFHasResourceFile/SFBool'))
            ancestors = ancestors + [name.lower()]
        for child in node.findall('SFListItem'):
            visit(child, ancestors)
    visit(ET.parse(DATA / 'gamelogicinfo' / filename).getroot(), [])
    return result

skills = tree('skilltree.xml')
resources = tree('resourcetree.xml')
front = {'front_singlehit', 'front_multihit'}
missile = {'missile_singlehit', 'missile_area_of_effect'}
self_cats = {'self', 'area_of_effect_itself'}

def classify(name):
    info = skills.get(name.lower())
    if not info:
        return 'INVALID REFERENCE', 'Missing skill-tree entry: bhk cannot resolve/load this skill; keo rejects the monster skill entry', None
    if 's_spells' not in info['ancestors']:
        return 'SKILL', 'Supporting/basic/physical skill; outside spell selector', info
    mode = info['mode'].lower().removeprefix('mode_')
    cat = info['category'].lower().removeprefix('category_')
    roles = []
    if 's_shield skills' not in info['ancestors']:
        if mode == 'offensive':
            if 'antitank' in name.lower():
                if cat in front | missile | {'area_of_effect'}:
                    roles = ['antitank']
            elif cat in missile:
                roles = ['long-range offense']
            elif cat in front | {'area_of_effect'}:
                roles = ['short-range offense']
            elif cat == 'area_of_effect_itself':
                roles = ['self-centered offense']
        elif mode == 'debuff' and cat in front | missile | {'area_of_effect'}:
            roles = ['enemy debuff']
        elif mode in {'buff', 'healing'}:
            if cat in self_cats:
                roles = ['self ' + mode]
            elif cat in front:
                roles = ['ally ' + mode]
    return ('ELIGIBLE', ', '.join(roles), info) if roles else (
        'AI EXCLUDED', f'No ordinary AI selector for {info["mode"]} / {info["category"]}', info)

mobs, errors = [], []
seen = set()
for path in sorted((DATA / 'server/resource').glob('*.xml')):
    try:
        root = ET.parse(path).getroot()
    except ET.ParseError as exc:
        errors.append(f'{path.name}: {exc}')
        continue
    name = value(root, 'SFResourceName/SFString')
    info = resources.get(name.lower(), {})
    if root.find('MonsterInfo') is None and 'r_monsters' not in info.get('ancestors', []):
        continue
    seen.add(name.lower())
    inv = DATA / 'server/resourcecontainers/monster inventory' / ('inv_' + name[2:].lower() + '.xml')
    weapons = []
    if inv.exists():
        invroot = ET.parse(inv).getroot()
        loot = invroot.find('SFLootInventory')
        if loot is not None:
            for item in loot.iter('SFItem'):
                itemname = item.get('ResourceName', '')
                ancestors = resources.get(itemname.lower(), {}).get('ancestors', [])
                if any(x in ancestors for x in ['r_magic staffs', 'r_natural magic staffs']):
                    weapons.append(dict(name=itemname, probability=item.get('Probability', ''), quantity=item.get('Quantity', '')))
    entries = []
    for skill in root.findall('SFSkill'):
        sk = value(skill, 'SFSkillName/SFString')
        status, reason, meta = classify(sk)
        if status == 'ELIGIBLE' and not weapons:
            status = 'EQUIPMENT REVIEW'
            reason += '; no casting staff found in this species loot inventory (fallback/runtime inventory not resolved)'
        entries.append(dict(name=sk, level=value(skill, 'SFSkillLevel/SFFloat'), status=status,
                            reason=reason, mode=(meta or {}).get('mode', ''), category=(meta or {}).get('category', '')))
    mobs.append(dict(name=name, object_type=value(root, 'SFObjectName/SFString'),
        source=str(path), inventory=str(inv) if inv.exists() else None, casting_weapons=weapons, skills=entries))

missing = [v['name'] for k, v in resources.items() if 'r_monsters' in v['ancestors']
           and v['has_file'].lower() == 'true' and k not in seen]
counts = Counter(s['status'] for m in mobs for s in m['skills'])
flagged = [(m['name'], s) for m in mobs for s in m['skills'] if s['status'] in {'AI EXCLUDED', 'EQUIPMENT REVIEW', 'INVALID REFERENCE'}]
lines = ['# Complete local monster skill and spell census', '',
    'Generated 2026-10-29 from `data/dev/dfdata/xml-files` by `Source/tools/audit_monster_skills.py`.', '',
    '**Scope:** all parsed monster resource definitions (MonsterInfo or resource-tree descendants of r_Monsters), including unused/test definitions. This is the local content baseline, not a claim about live VPS overrides or which mobs currently spawn.', '',
    f'**Totals:** {len(mobs)} monster definitions; {sum(counts.values())} skill assignments. Status counts: ' + ', '.join(f'{k}: {v}' for k,v in sorted(counts.items())) + '.', '',
    '## Flag meaning', '',
    '- **AI EXCLUDED:** spell metadata has no match in the ordinary `btw`/`heq` selector. It may still function through an explicitly scripted/manual cast; no such alternative was established here.',
    '- **ELIGIBLE:** recognized spell role, with a casting weapon present as an inventory candidate. Not proof of successful casts: equipment rolls, tactics, resources, blocking, targeting and spell execution still apply.',
    '- **EQUIPMENT REVIEW:** metadata matches, but no staff candidate was found in the species inventory. Runtime/fallback inventory needs investigation before declaring it unusable.',
    '- **SKILL:** basic, physical, school or supporting skill, outside the spell selector. This is not a failure flag.',
    '- **INVALID REFERENCE:** no skill-tree entry. `bhk.d/j` cannot resolve/load it and `keo.e` rejects the entry; this can prevent the monster definition from loading, rather than merely suppressing a cast.', '',
    'Rules: `Source/java_1048debug/btw.java` classification; `heq.java` role filtering and equipment checks; `lft.java` staff resource categories. No blanket claim is made about reagent exemptions. Inventory probabilities are raw XML values, not calculated final equip odds.', '',
    '## Flagged assignments', '', '| Monster | Skill | Level | Flag | Reason |', '|---|---|---:|---|---|']
for mob, s in flagged:
    lines.append(f'| {mob} | {s["name"]} | {s["level"]} | {s["status"]} | {s["reason"]} |')
if not flagged:
    lines.append('| — | — | — | None | No exclusions found by these rules |')
lines += ['', '## Every monster', '']
for mob in mobs:
    lines += ['### ' + mob['name'], '', f'Type: `{mob["object_type"]}`. Resource: `{Path(mob["source"]).name}`.', '',
        'Casting weapon candidates: ' + (', '.join(f'{w["name"]} (raw probability {w["probability"]})' for w in mob['casting_weapons']) or 'none found in species inventory') + '.', '',
        '| Skill / spell | Level | Status | AI role or reason |', '|---|---:|---|---|']
    for s in mob['skills']:
        lines.append(f'| {s["name"]} | {s["level"]} | {s["status"]} | {s["reason"]} |')
    if not mob['skills']:
        lines.append('| — | — | NO EXPLICIT SKILLS | No direct SFSkill entries |')
    lines.append('')
lines += ['## Coverage checks', '', f'Resource XML parse failures: {len(errors)}.',
          f'Monster tree entries marked as having a resource file but not found in census: {len(missing)}.', '']
lines += ['- ' + x for x in errors + missing]
lines += ['', 'The missing list includes category placeholders and wildlife as well as named monsters. These tree-only entries have no parsed monster resource here, so their loadouts are unavailable, not assumed empty.', '',
          '## Interpretation', '',
          'Flags above reflect the current files. The earlier dragon-reference and Wildtribe Shaka equipment repairs are documented in monster_casting_fix_2026-10-29.md. Eligibility does not certify spell execution or guarantee that any particular tactic is reached.']
(OUT / 'monster_skill_census.md').write_text('\n'.join(lines) + '\n', encoding='utf-8')
(OUT / 'monster_skill_census.json').write_text(json.dumps(dict(mobs=mobs, counts=dict(counts), parse_errors=errors, missing_monsters=missing), indent=2), encoding='utf-8')
print(json.dumps(dict(monsters=len(mobs), counts=dict(counts), flagged=len(flagged), parse_errors=errors, missing_monsters=missing), indent=2))
