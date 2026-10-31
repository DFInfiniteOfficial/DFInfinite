"""Preserve authored shader selection and requirements; never choose fallback effects."""
import collections,json,struct,xml.etree.ElementTree as ET
from pathlib import Path
import sys, pathlib
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi
ROOT=dfi.CLIENT64;PORT=ROOT/'rebuild64';DATA=ROOT/'data/dev/dfdata'
def value(node,path,kind='SFString'):
    leaf=node.find(path+'/'+kind)
    if leaf is None:return ''
    return (leaf.get('Value') or leaf.findtext('Value') or '').strip()
def string(out,text):
    raw=text.encode('utf-8');out.extend(struct.pack('<I',len(raw)));out.extend(raw)
def main():
    rows=[];failures=[];meta=[]
    for path in sorted((DATA/'xml/shader').glob('*.xml')):
        try:
            raw=path.read_bytes()
            if b'<!DOCTYPE' in raw.upper() or b'<!ENTITY' in raw.upper():raise ValueError('DTD/entity forbidden')
            root=ET.fromstring(raw);shader=root.find('Shader')
            if root.tag=='SFMetaShader':
                meta.append(dict(name=path.name,passes=[n.get('XMLName') for n in root.findall('SFShader')],xml=raw.decode('utf-8-sig')))
                continue
            if shader is None:raise ValueError('missing Shader')
            # Preserve exact scalar text, including missing/negative values, for explicit interpretation.
            fields=[path.name.lower(),value(shader,'RenderEffect'),
                value(shader,'TechniqueMapping/MinTechnique','SFInteger'),
                value(shader,'TechniqueMapping/MaxTechnique','SFInteger'),
                value(shader,'TechniqueMapping/DefaultTechnique','SFInteger'),
                value(shader,'Restrictions/AllowSoftware','SFBool'),
                value(shader,'Restrictions/AllowDynamicQuality','SFBool'),
                value(shader,'Requirements/ReqTexture','SFBool'),
                value(shader,'Requirements/ReqMesh','SFBool'),
                value(shader,'ShaderPool'),value(shader,'ShaderPool','SFInteger'),
                value(shader,'TextureReqs/NumberOfTextures','SFInteger')]
            textures=[]
            req=shader.find('TextureReqs')
            if req is not None:
                for node in req:
                    if node.tag.startswith('Texture') and node.tag[7:].isdigit():
                        textures.append([int(node.tag[7:]),value(req,node.tag),value(req,node.tag+'/TextureType'),ET.tostring(node,encoding='unicode')])
            rows.append(dict(fields=fields,textures=textures,xml=raw.decode('utf-8-sig')))
        except Exception as exc:failures.append(dict(file=path.name,error=str(exc)))
    out=bytearray(b'DFSD'+struct.pack('<II',1,len(rows)))
    for row in rows:
        for field in row['fields']:string(out,field)
        out.extend(struct.pack('<I',len(row['textures'])))
        for slot,name,kind,xml in row['textures']:
            out.extend(struct.pack('<I',slot))
            for field in (name,kind,xml):string(out,field)
        string(out,row['xml'])
    (PORT/'out/assets/shader_definitions.bin').write_bytes(out)
    (PORT/'reports/shader_definitions_records.json').write_text(json.dumps(rows,indent=2),encoding='utf-8')
    summary=dict(definitions=len(rows),meta_shaders=meta,failures=failures,texture_types=dict(collections.Counter(t[2] for r in rows for t in r['textures'])))
    (PORT/'reports/shader_definitions.json').write_text(json.dumps(summary,indent=2))
    print(json.dumps({k:v for k,v in summary.items() if k!='meta_shaders'},indent=2));print('Retained meta-shaders:',len(meta));return bool(failures)
if __name__=='__main__':raise SystemExit(main())
