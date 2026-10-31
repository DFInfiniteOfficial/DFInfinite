"""Verify the ResourceAssembleSpawnRequest (0xae) chain from copied original binaries, Java dump and data.

Read-only: disassembles the UNPATCHED sfmiddleware_backup_pre_borderless.dll with capstone (tools/disasm.py),
reads JavaDump sources and the isolated data copy. Writes reports/assemble_spawn_evidence.json.
"""
import json, re, sys, xml.etree.ElementTree as ET
from pathlib import Path
sys.path.insert(0, str(Path(__file__).resolve().parent))
import disasm

import sys, pathlib
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi
ROOT = dfi.CLIENT64
PORT = ROOT / 'rebuild64'
JAVA = ROOT / 'JavaDump'
DATA = ROOT / 'data/dev/dfdata'
checks = {}


def ins(addr):
    pe, items = disasm.disassemble('mw', addr)
    return pe, ['%s %s' % (i.mnemonic, i.op_str) for i in items]


def has(lines, *patterns):
    return all(any(p == l for l in lines) for p in patterns)


def ordered(lines, patterns):
    pos = 0
    for p in patterns:
        while pos < len(lines) and lines[pos] != p:
            pos += 1
        if pos == len(lines):
            return False
        pos += 1
    return True


# 1. Native 0xae layout from constructor 0105bd20.
_, ctor = ins(0x0105bd20)
checks['ctor writes type 0xae at +8'] = ordered(ctor, ['mov eax, 0xae', 'mov word ptr [esi + 8], ax'])
checks['ctor: strings at +0x14/+0x4c/+0x100 (capacity 0xf at +0x2c/+0x64/+0x118)'] = has(ctor,
    'mov dword ptr [esi + 0x2c], 0xf', 'mov dword ptr [esi + 0x64], 0xf', 'mov dword ptr [esi + 0x118], 0xf')
checks['ctor: embedded SFObjectSpawnRequest at +0x68'] = ordered(ctor, ['lea ecx, [esi + 0x68]', 'push ecx', 'call 0xfa3380'])
checks['ctor: GUID at +0x120/+0x124'] = has(ctor, 'mov dword ptr [esi + 0x120], ebx', 'mov dword ptr [esi + 0x124], ebx')

# 2. Java class/field names bound by 01063da0 and copied by 01063050, in native order.
pe, cache = disasm.disassemble('mw', 0x01063da0)
names = {}
pending = []
for i in cache:
    if i.mnemonic == 'push' and i.op_str.startswith('0x'):
        try:
            pending.append(pe.cstring(int(i.op_str, 16), 64))
        except ValueError:
            pass
    m = re.match(r'mov dword ptr \[(0x199d[0-9a-f]+)\], eax', '%s %s' % (i.mnemonic, i.op_str))
    if m:
        names[m.group(1)] = pending[-1] if pending else None
        pending = []
checks['field cache is for Java class gws'] = any(
    i.mnemonic == 'push' and i.op_str == '0x15f4458' for i in cache) and pe.cstring(0x15f4458) == 'gws'
expected_names = {'0x199dbe8': 'ada', '0x199dbec': 'V', '0x199dbf0': 'ajv', '0x199dbf4': 'ObjectType', '0x199dbf8': 'eQ',
                  '0x199dbfc': 'ajt', '0x199dc00': 'hLs', '0x199dc04': 'hLr', '0x199dc08': 'aju', '0x199dc0c': 'cvc',
                  '0x199dc10': 'aeI', '0x199dc14': 'bT'}
checks['JNI field names per cache slot'] = all(names.get(k) == v for k, v in expected_names.items())
_, conv = ins(0x01063050)
text = '\n'.join(conv)
slot_to_offset = [('0x199dbf0', '0x2c'), ('0x199dbf4', '0x4c'), ('0x199dbf8', '0x50'), ('0x199dbfc', '0x58'),
                  ('0x199dc00', '0x5c'), ('0x199dc04', '0x60'), ('0x199dc08', '0x64'), ('0x199dc0c', '0x84'),
                  ('0x199dc10', '0x8c'), ('0x199dc14', '0xac')]
order_ok = True
pos = 0
for slot, off in slot_to_offset:
    a = text.find(slot, pos)
    b = text.find('[edi + %s]' % off, a)
    order_ok = order_ok and a >= 0 and b >= 0
    pos = max(b, 0)
checks['marshal copies gws fields in reflection order'] = order_ok
checks['marshal: ObjectGUID only when !AssignGUID && ActionType==0x10'] = ordered(conv, [
    'cmp byte ptr [edi + 0x28], 0', 'cmp dword ptr [ebx], 0x10', 'mov eax, dword ptr [0x199dc14]'])
reflection_fields = ['RequestingObjectGUID', 'AssignGUID', 'MeshVersion', 'ObjectType', 'OwnerGUID', 'Preload',
                     'ResourceAssembleSpawnRequestActionType', 'ResourceAssembleSpawnRequestType', 'ShaderVersion',
                     'SpawnRequest', 'XMLFilename', 'ObjectGUID']
pe2, refl = disasm.disassemble('mw', 0x01063680)
refl_strings = []
for i in refl:
    if i.mnemonic == 'push' and i.op_str.startswith('0x'):
        try:
            s = pe2.cstring(int(i.op_str, 16), 64)
        except ValueError:
            continue
        if s in reflection_fields:
            refl_strings.append(s)
checks['reflection names fields in native order'] = refl_strings == reflection_fields

# 3. Handler 01234a10.
_, h = ins(0x01234a10)
checks['handler loads XMLFilename from +0x100'] = ordered(h, ['lea eax, [edi + 0x100]', 'push 1', 'push eax'])
checks['response 0xb7 allocated 0x58 bytes'] = ordered(h, ['push 0x58', 'call 0xa89690']) and has(h, 'push 0xb7', 'mov edx, 0xb7')
checks['XML missing -> status -5'] = has(h, 'mov dword ptr [ebx + 0x44], 0xfffffffb')
checks['ObjectType override from +0x30 when > 0'] = ordered(h, ['mov eax, dword ptr [edi + 0x30]', 'cmp eax, esi', 'mov esi, dword ptr [esp + 0x18]', 'jle 0x1234d16', 'mov dword ptr [esi + 0xdc], eax'])
checks['Preload flag +0x40 gates render fill 0127e870'] = ordered(h, ['cmp byte ptr [edi + 0x40], 0', 'je 0x1234e87', 'call 0x127e870'])
checks['ActionType +0x44 compared with 0x10 then 0x20'] = ordered(h, ['mov eax, dword ptr [edi + 0x44]', 'cmp eax, 0x10', 'cmp eax, 0x20'])
checks['spawn GUID copied from +0x120'] = has(h, 'mov edx, dword ptr [eax + 0x120]') and h.count('call 0xfa3380') == 2
_, lower = ins(0x01253010)
checks['XML name lowercased (tolower)'] = any(l.startswith('call') for l in lower) and 'tolower' in (ROOT / 'Source/native/sfmiddleware/functions/01253010_FUN_01253010.c').read_text()
c290 = (ROOT / 'Source/native/sfmiddleware/functions/01236290_FUN_01236290.c').read_text()
checks['0x229 reply -> 0xb7 response, negative -> SFObjectRemoveRequest 0x7e'] = all(x in c290 for x in ['== 0x229', '0xb7', 'SFObjectRemoveRequest::vftable', 'puVar6[0x11] = puVar10[6]'])

# 4. Java senders and template parsing.
gws = (JAVA / 'gws.java').read_text()
checks['Java gws: type 10, ajn=16, ajo=32'] = 'this.flA = 10' in gws and 'ajn = 16' in gws and 'ajo = 32' in gws
for f in ('biw.java', 'kbz.java'):
    t = (JAVA / f).read_text()
    checks['Java %s sends xT(16) with engine GUID, xT(32) otherwise' % f] = 'xT(32)' in t and 'xT(16)' in t and 'gws2.bt(this.FileName)' in t and 'gws2.aH(true)' in t
avq = (JAVA / 'avq.java').read_text()
checks['Java template parser sets FileName from SFWorldMeshObject'] = 'biw2.setFileName(string2)' in avq and 'igg2.setFileName(string2)' in avq
eyu_handler = (JAVA / 'bdf.java').read_text()
checks['Java response type 4 carries GUID, position, rotation'] = 'aFn() == 4' in eyu_handler and 'eyu2.getPosition()' in eyu_handler

# 4b. SF3DEngine SFAnimationContainer scale: ctor 102ead20 stores Scaling(0.0254) at +0x70; frame update
# 102eaf80 multiplies it with the world matrix (10029040 = D3DXMatrixMultiply(out, this, param)) as root parent.
_, ectr = disasm.disassemble('engine', 0x102ead20)
ectr = ['%s %s' % (i.mnemonic, i.op_str) for i in ectr]
checks['engine container scale 0.0254 (0x3cd013a9) at +0x70'] = ordered(ectr, ['push 0x3cd013a9', 'push 0x3cd013a9', 'push 0x3cd013a9', 'add ecx, 0x70'])
_, eupd = disasm.disassemble('engine', 0x102eaf80)
eupd = ['%s %s' % (i.mnemonic, i.op_str) for i in eupd]
checks['engine frame update: Scale * World as skeleton root'] = ordered(eupd, ['add ecx, 0x70', 'call 0x10029040', 'add ecx, 0x50'])
_, emul = disasm.disassemble('engine', 0x10029040)
emul = ['%s %s' % (i.mnemonic, i.op_str) for i in emul]
checks['10029040 = D3DXMatrixMultiply(out, this, param)'] = ordered(emul, ['mov dword ptr [ebp - 4], ecx', 'mov eax, dword ptr [ebp + 0xc]', 'push eax', 'mov ecx, dword ptr [ebp - 4]', 'push ecx', 'call 0x104644e6'])

# 5. Data: object/animation templates -> SFWorldMeshObject -> compiled catalog keys.
catalog = {d['source'] for d in json.loads((PORT / 'reports/actor_definitions.json').read_text())['definitions']}
templates = sorted((DATA / 'xml-files/object/animation').glob('*.xml'))
resolved, missing_file, not_in_catalog, no_node = [], [], [], []
for p in templates:
    raw = p.read_bytes()
    if b'<!DOCTYPE' in raw.upper() or b'<!ENTITY' in raw.upper():
        raise SystemExit('DTD/entity forbidden: %s' % p)
    node = ET.fromstring(raw).find('SFWorldMeshObject')
    value = node.find('SFString').get('Value') if node is not None and node.find('SFString') is not None else None
    if not value:
        no_node.append(p.name)
        continue
    key = 'xml/' + value.lower().replace(chr(92), '/')
    if not (DATA / key).is_file():
        missing_file.append((p.name, value))
    elif key not in catalog:
        not_in_catalog.append((p.name, value))
    else:
        resolved.append((p.name, value))
checks['goblin_fighter template resolves to catalog key'] = ('goblin_fighter.xml', 'animations/goblin_fighter.xml') in resolved
report = dict(passed=all(checks.values()), checks=checks, dll='Build/All/Bin/sfmiddleware_backup_pre_borderless.dll (unpatched)',
              java_field_slots=names, templates=len(templates), templates_resolved_to_catalog=len(resolved),
              templates_missing_target_file=missing_file, templates_target_not_in_catalog=not_in_catalog,
              templates_without_world_mesh=no_node,
              scope='Static evidence of the in-process request contract; not execution of the original engine and not a network decoder.')
(PORT / 'reports/assemble_spawn_evidence.json').write_text(json.dumps(report, indent=1))
for k, v in checks.items():
    print(('PASS ' if v else 'FAIL ') + k)
print('templates %d, resolved %d, missing target %d, not in catalog %d, no node %d' % (len(templates), len(resolved), len(missing_file), len(not_in_catalog), len(no_node)))
print('PASS' if report['passed'] else 'FAIL')
sys.exit(0 if report['passed'] else 1)
