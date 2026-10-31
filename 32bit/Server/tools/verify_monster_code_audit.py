"""Offline artifact integrity checks. Does not start or contact any game service."""
from pathlib import Path
import hashlib, json, re

import sys  # noqa: E402
sys.path.insert(0, str(next(p for p in Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi  # noqa: E402
out = dfi.NOTES / 'notes/monster_audit'
manifest = json.loads((out/'manifest.json').read_text(encoding='utf-8'))
profiles = json.loads((out/'profiles.json').read_text(encoding='utf-8'))
spells = json.loads((out/'spell_dependencies.json').read_text(encoding='utf-8'))
policy = json.loads((out/'policy_spell_audit.json').read_text(encoding='utf-8'))
assert len(profiles) == manifest['monsters'] == 277
assert len({p['name'].lower() for p in profiles}) == manifest['unique_resource_names'] == 276
assert len(list((out/'profiles').glob('*.md'))) == len(profiles)
assert len(spells) == manifest['server_spell_dependency_nodes'] == 203
assert all(s['exists'] for s in spells.values())
assert not manifest['parse_errors']
assert len(policy) == 675
assert sum(r['policy_status']=='POLICY BLOCKED' for r in policy) == 1
assert sum(r['policy_status']=='UNREGISTERED RESOURCE' for r in policy) == 14
for relative, expected in manifest['input_sha256'].items():
    assert hashlib.sha256(dfi.legacy(relative).read_bytes()).hexdigest() == expected, relative   # old-layout or workspace-relative
links = 0
for page in out.rglob('*.md'):
    for target in re.findall(r'\]\(([^)]+)\)', page.read_text(encoding='utf-8')):
        if target.startswith(('http:', 'https:', '#')): continue
        target = re.sub(r':\d+$', '', target.split('#')[0])
        path = Path(target) if re.match(r'^[A-Za-z]:[/\\]', target) else page.parent / target
        # Report is written after this check on the first invocation.
        if path.resolve() == (out/'verification.md').resolve(): continue
        assert path.exists(), (str(page), target)
        links += 1
report = f'''# Static verification

Executed offline on 2026-10-29. No game process, live server, combat, network probe, build, restart, or deployment was used.

## Checks passed

- {len(profiles)} resource-file profiles and matching Markdown files, representing 276 distinct declared resource names. The duplicate Ice Golem copy has a separate profile.
- 675 policy-qualified spell assignments: 660 conditional, 14 attached to unregistered resources, 1 policy-blocked (ice dragon Cold Breath).
- {len(spells)} recursively referenced server spell/subskill files exist; zero missing in this closure.
- Resource/spawn parsing reported zero errors in the builder's covered inputs.
- {len(manifest['input_sha256'])} input SHA256 fingerprints match current files.
- {links} local documentation links resolve.

These checks validate extraction and artifact integrity. They do not establish runtime castability, correct deployed bytecode, complete client assets, or combat balance. CONDITIONAL does not prove every specialized grounded branch reaches its spell role.

## Reproduction

From the workspace root, run:

```powershell
python 32bit/Server/tools/audit_monster_skills.py
python 32bit/Server/tools/build_monster_code_audit.py
python 32bit/Server/tools/verify_monster_code_audit.py
```

The documentation builder reads local files and writes under Source/notes/monster_audit. Its skill input is the earlier census, so regenerate that first after changing game data. The verifier intentionally pins this audit's counts; new species or spell assignments require reviewing those expectations.

The manually written systems manual and findings are interpretations tied to the recorded source snapshot. Regenerating tables alone does not update those explanations. No gameplay changes were introduced as part of this audit; earlier authorized casting fixes are recorded separately.

## Remaining evidence limits

Party quest-credit eligibility and distribution were not fully resolved from the inspected event chain. Live deployment, client subskill completeness, visual/network delivery, terrain behavior and observed balance remain unverified. No runtime result is implied by this report.
'''
(out/'verification.md').write_text(report, encoding='utf-8')
print(f'PASS: {len(profiles)} profiles, {len(policy)} spell assignments, {len(spells)} spell files, {links} links, all fingerprints match.')
