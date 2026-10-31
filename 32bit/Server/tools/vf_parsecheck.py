import os,sys,re,shutil
sys.argv=['x']
import pathlib
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi  # noqa: E402
root = dfi.DECOMPILES.as_posix()   # java_*, build, logs (old Source)
TOOLS = dfi.SERVER_TOOLS32.as_posix()
exec(open(TOOLS+'/merge_pass.py').read().split("def compile")[0])
shutil.rmtree(root+'/build/vf_fixed',ignore_errors=True)
game=[l.strip()[len('java_1048debug/'):] for l in open(root+'/build/sources_game.txt')]
lst=[]
for g in game:
    rel=kw_inv.get(g,g) if False else g
    out={'do.java':'do_.java','for.java':'for_.java','if.java':'if_.java','int.java':'int_.java'}.get(g,g)
    d=root+'/build/vf_fixed/'+out
    os.makedirs(os.path.dirname(d),exist_ok=True)
    write(d,vf_text(out)); lst.append('build/vf_fixed/'+out)
open(root+'/build/sources_vf_fixed.txt','w').write('\n'.join(lst)+'\n')
print(len(lst))
