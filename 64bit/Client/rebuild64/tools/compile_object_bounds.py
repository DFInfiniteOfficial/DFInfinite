"""Retain authored local object bounds for original shader semantics."""
import json,math,struct,xml.etree.ElementTree as ET
from pathlib import Path
import sys, pathlib
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi
PORT=dfi.REBUILD64
records=json.loads((PORT/'reports/world_bindings_records.json').read_text(encoding='utf-8'));rows=[];missing=[]
for r in records:
    doc=ET.fromstring(r['render_xml']);box=doc.find('./VisibilityInformation/BoundingInformation/BoundingBox')
    if box is None:missing.append(r['id']);continue
    values=[]
    for side in ('Min','Max'):
        v=box.find(side+'/SFVector3')
        if v is None:v=box.find(side)
        values.extend(float(v.attrib[a]) for a in ('X','Y','Z'))
    if not all(math.isfinite(v) for v in values) or any(values[a]>values[a+3] for a in range(3)):raise ValueError(r['source'])
    rows.append(dict(id=r['id'],bounds=values))
out=bytearray(b'DFBB'+struct.pack('<II',1,len(rows)))
for row in rows:out.extend(struct.pack('<I6f',row['id'],*row['bounds']))
(PORT/'out/assets/object_bounds.bin').write_bytes(out)
(PORT/'reports/object_bounds_records.json').write_text(json.dumps(dict(records=rows,missing=missing),indent=2))
print('Compiled authored bounds:',len(rows),'missing:',len(missing))
