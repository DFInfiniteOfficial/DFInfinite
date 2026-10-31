"""Retain the original global environment-map selection, without replacing environment simulation."""
import json,struct,xml.etree.ElementTree as ET
from pathlib import Path
import sys, pathlib
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi
PORT=dfi.REBUILD64;source=PORT.parent/'data/dev/dfdata/xml-files/server/environment/environment.xml'
raw=source.read_bytes()
if b'<!DOCTYPE' in raw.upper() or b'<!ENTITY' in raw.upper():raise ValueError('DTD/entity forbidden')
settings=ET.fromstring(raw).find('Settings');name=settings.attrib['EnvironmentMap_Texture'];data=name.encode('utf-8')
(PORT/'out/assets/scene_environment.bin').write_bytes(b'DFEN'+struct.pack('<II',1,len(data))+data)
(PORT/'reports/scene_environment.json').write_text(json.dumps(dict(source=str(source),environment_map=name,scope='Original map selection only; scene lighting/time/wind remain diagnostic'),indent=2))
print('Authored global environment map:',name)
