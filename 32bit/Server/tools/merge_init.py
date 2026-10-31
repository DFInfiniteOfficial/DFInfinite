import os,shutil,sys
import pathlib
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi  # noqa: E402
root = dfi.DECOMPILES.as_posix()   # java_*, build, logs (old Source)
game=[l.strip() for l in open(root+'/build/sources_game.txt') if l.strip()]
broken=set(l.strip() for l in open(root+'/build/syntax_broken_files.txt') if l.strip())
extra=set()
if os.path.exists(root+'/build/extra_vf.txt'):
    extra=set(l.strip() for l in open(root+'/build/extra_vf.txt') if l.strip())
kwcls={'do.java':'do_.java','for.java':'for_.java','if.java':'if_.java','int.java':'int_.java'}
pre='java_1048debug/'
shutil.rmtree(root+'/java_merged',ignore_errors=True)
man=[]
for g in game:
    rel=g[len(pre):]
    outrel=rel; dec='cfr'
    if g in broken or rel in extra or rel in kwcls:
        outrel=kwcls.get(rel,rel)
        src=root+'/java_1048debug_vf/'+outrel; dec='vf'
        if not os.path.exists(src):
            print('missing vf',rel); src=root+'/java_1048debug/'+rel; dec='cfr'; outrel=rel
    else:
        src=root+'/java_1048debug/'+rel
    dst=root+'/java_merged/'+outrel
    os.makedirs(os.path.dirname(dst),exist_ok=True)
    shutil.copyfile(src,dst); man.append((outrel,dec))
print(len(man))
with open(root+'/build/merged_init_manifest.csv','w') as f:
    for r,d in man: f.write(r+','+d+'\n')
with open(root+'/build/sources_merged.txt','w') as f:
    for r,d in man: f.write('java_merged/'+r+'\n')
# post-fix of Vineflower output: type name left unrenamed, diamond operator (Java 7) -> raw
import re
for r,d in man:
    if d!='vf': continue
    p=root+'/java_merged/'+r
    s=open(p,encoding='utf-8',errors='surrogateescape').read()
    t=re.sub(r'\b(do|for|if|int) (\w+) = new \1_\(', r'\1_ \2 = new \1_(', s)
    t=t.replace('<>','')
    if t!=s: open(p,'w',encoding='utf-8',errors='surrogateescape').write(t)
for r,d in man:
    if d!='vf': continue
    p=root+'/java_merged/'+r
    s=open(p,encoding='utf-8',errors='surrogateescape').read()
    t=re.sub(r'\.(do|for|if|int)\(', r'.\1_(', s)
    if t!=s: open(p,'w',encoding='utf-8',errors='surrogateescape').write(t)
