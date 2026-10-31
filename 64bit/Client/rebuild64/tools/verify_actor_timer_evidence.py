"""Verify the timer thunk/table from the copied original PE, without loading it."""
import struct,json,hashlib
from pathlib import Path
import sys, pathlib
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi
ROOT=dfi.CLIENT64;b=(ROOT/'Build/All/bin/SF3DEngine.dll').read_bytes()
pe=struct.unpack_from('<I',b,60)[0];assert b[pe:pe+4]==b'PE\0\0'
n=struct.unpack_from('<H',b,pe+6)[0];opt=pe+24;size=struct.unpack_from('<H',b,pe+20)[0]
assert struct.unpack_from('<H',b,opt)[0]==0x10b
base=struct.unpack_from('<I',b,opt+28)[0]
def offset(address):
    for i in range(n):
        s=opt+size+40*i;vsz,va,rsz,raw=struct.unpack_from('<IIII',b,s+8)
        if va<=address-base<va+rsz:return raw+address-base-va
    raise AssertionError('address not backed by file')
thunk=offset(0x1046b0a0);assert b[thunk]==0xba and b[thunk+5]==0xe9
address=struct.unpack_from('<I',b,thunk+1)[0];assert address==0x105f88d0
table=offset(address);assert b[table+1:table+6]==b'fmod\0'
target=0x1046b0a0+10+struct.unpack_from('<i',b,thunk+6)[0];assert target==0x10479ecb
# fstp qword remainder; fld dword speed; fmul qword remainder; fstp qword result.
assert b[offset(0x102f933f):offset(0x102f933f)+3]==bytes.fromhex('dd 5d 0c')
assert b[offset(0x102f934e):offset(0x102f934e)+9]==bytes.fromhex('d9 41 04 dc 4d 0c dd 5d e4')
report=dict(passed=True,original_dll_sha256=hashlib.sha256(b).hexdigest(),thunk='1046b0a0',dispatcher='10479ecb __ctrandisp2',table='105f88d0',operation='fmod',scope='Read-only binary evidence plus binary-verified double remainder multiplied by float speed; not execution of the original controller.')
(ROOT/'rebuild64/reports/actor_timer_evidence.json').write_text(json.dumps(report,indent=2));print(json.dumps(report,indent=2))
