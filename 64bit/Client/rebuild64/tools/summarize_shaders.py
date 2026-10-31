"""Map copied shader XML to measured effect compilation results. No asset edits."""
import hashlib
import json
import xml.etree.ElementTree as ET
from pathlib import Path
import sys, pathlib
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi
ROOT=dfi.CLIENT64
PORT=ROOT/'rebuild64'
SHADERS=ROOT/'data/dev/dfdata/xml-files/shaders'
def rows(name):
    return {r['file']:r for r in map(json.loads,(PORT/'reports'/name).read_text().splitlines())}
baseline=rows('shader_compile.jsonl')
legacy=rows('shader_compile_legacy.jsonl')
references={}; errors=[];missing=[]
for path in sorted((ROOT/'data/dev/dfdata/xml/shader').glob('*.xml')):
    try:
        doc=ET.parse(path)
        for effect in doc.iter('RenderEffect'):
            for string in effect.iter('SFString'):
                name=(string.get('Value') or string.findtext('Value') or '').strip().lower()
                if name:
                    references.setdefault(name,[]).append(path.name)
                    if name not in baseline:missing.append(dict(xml=path.name,effect=name))
    except Exception as exc:errors.append(dict(xml=path.name,error=str(exc)))
effects=[]
for name,row in baseline.items():
    effects.append(dict(file=name,source_sha256=hashlib.sha256((SHADERS/name).read_bytes()).hexdigest(),
                        xml_references=references.get(name,[]),baseline_passed=row['passed'],
                        legacy_passed=legacy[name]['passed'],baseline_diagnostic=row['diagnostic'],
                        legacy_diagnostic=legacy[name]['diagnostic']))
report=dict(effects=len(effects),baseline_passed=sum(e['baseline_passed'] for e in effects),
            experimental_legacy_passed=sum(e['legacy_passed'] for e in effects),
            effects_referenced=len(references),xml_parse_errors=errors,missing_effects=missing,
            note='Compilation only; no shader edits, production fallback or rendered equivalence established.',
            details=effects)
(PORT/'reports/shader_inventory.json').write_text(json.dumps(report,indent=2),encoding='utf-8')
print(json.dumps({k:v for k,v in report.items() if k!='details'},indent=2))
