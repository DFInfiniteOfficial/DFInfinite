import json,struct,xml.etree.ElementTree as ET
from pathlib import Path
import sys, pathlib
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi
PORT=dfi.REBUILD64;DATA=PORT.parent/'data/dev/dfdata'
raw=(DATA/'xml/terrain/terrainmaterials.xml').read_bytes()
if b'<!DOCTYPE' in raw.upper() or b'<!ENTITY' in raw.upper():raise ValueError('DTD/entity forbidden')
doc=ET.fromstring(raw);rows=[];ids=set()
for node in doc.findall('SFMaterial'):
    mid=int(node.attrib['ID']);assert mid not in ids;ids.add(mid)
    layers=[]
    for tag in ('Near','NearNormal','Far'):
        layer=node.find(tag);layers.append(dict(name=layer.attrib['Texture'],size=layer.attrib['Size']))
    rows.append(dict(id=mid,layers=layers))
rows.sort(key=lambda r:r['id']);out=bytearray(b'DFTM'+struct.pack('<II',1,len(rows)))
for row in rows:
    out.extend(struct.pack('<I',row['id']))
    for layer in row['layers']:
        for text in (layer['name'],layer['size']):
            b=text.encode();out.extend(struct.pack('<I',len(b)));out.extend(b)
(PORT/'out/assets/terrain_materials.bin').write_bytes(out)
(PORT/'reports/terrain_materials_records.json').write_text(json.dumps(rows,indent=2))
print('Compiled',len(rows),'authored terrain materials, retaining Near/NearNormal/Far names and sizes')
