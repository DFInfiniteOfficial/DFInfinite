"""Decode both copied SFAI tables: 189-byte records and the persistent-ID reverse map.
Native evidence: FUN_00a9fef0 returns record+0xa0; FUN_00a926f0 uses the reverse table.
"""
import bz2
import hashlib
import json
import struct
from pathlib import Path
import sys, pathlib
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi
ROOT=dfi.CLIENT64
PORT=ROOT/'rebuild64'
def main():
    source=ROOT/'data/dfdata.sfai'; b=source.read_bytes()
    magic,version,id_count,id_offset,id_packed_size,count,offset,packed_size=struct.unpack_from('<4s7I',b)
    assert magic==b'SFAI' and version==20 and b[offset:offset+4]==b'SFZM' and count<=1_000_000
    decoder=bz2.BZ2Decompressor()
    raw=decoder.decompress(b'BZh9'+b[offset+4:offset+packed_size],max_length=count*189+1)
    assert decoder.eof and not decoder.unused_data and len(raw)==count*189
    assert id_count<=1_000_000 and id_offset>=offset+packed_size and b[id_offset:id_offset+4]==b'SFZM'
    assert not any(b[offset+packed_size:id_offset]) and id_offset+id_packed_size==len(b)
    reverse_decoder=bz2.BZ2Decompressor()
    reverse=reverse_decoder.decompress(b'BZh9'+b[id_offset+4:id_offset+id_packed_size],max_length=id_count*4+1)
    assert reverse_decoder.eof and not reverse_decoder.unused_data and len(reverse)==id_count*4
    mapped=0
    for file_id,(record_number,) in enumerate(struct.iter_unpack('<I',reverse)):
        if record_number==0xffffffff:continue
        assert record_number<count and struct.unpack_from('<I',raw,record_number*189+160)[0]==file_id
        mapped+=1
    assert mapped==count
    output=PORT/'out/assets/archive_index.raw'; output.parent.mkdir(parents=True,exist_ok=True); output.write_bytes(raw)
    report=dict(source=str(source),output=str(output),records=count,source_sha256=hashlib.sha256(b).hexdigest(),
                raw_sha256=hashlib.sha256(raw).hexdigest(),reverse_sha256=hashlib.sha256(reverse).hexdigest(),
                persistent_id_slots=id_count,reverse_mappings_verified=mapped,uninterpreted_bytes=0,
                header_packed_size=packed_size,decoded_size=len(raw))
    (PORT/'reports/archive_index.json').write_text(json.dumps(report,indent=2))
    (output.parent/'archive_idmap.raw').write_bytes(reverse)
    print('Prepared',count,'persistent file-ID records; verified all reverse mappings across',id_count,'ID slots')
    return 0
if __name__=='__main__':raise SystemExit(main())
