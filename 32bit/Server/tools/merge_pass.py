import os,re,json,subprocess,sys,csv,collections
import pathlib
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi  # noqa: E402
root = dfi.DECOMPILES.as_posix()   # java_*, build, logs (old Source)
TOOLS = dfi.SERVER_TOOLS32.as_posix()
os.chdir(root)
kw={'do_.java':'do.java','for_.java':'for.java','if_.java':'if.java','int_.java':'int.java'}
T=os.environ.get('MTREE','java_merged'); SFX='' if T=='java_merged' else '_'+T[len('java_merged_'):]
VFD=os.environ.get('VFD','java_1048debug_vf2')
PKG=T.endswith('_pkg')
def read(p): return open(p,encoding='utf-8',errors='surrogateescape').read()
def write(p,s):
    os.makedirs(os.path.dirname(p),exist_ok=True); open(p,'w',encoding='utf-8',errors='surrogateescape').write(s)
def vf_text(rel):
    s=read(root+'/'+VFD+'/'+rel)
    s=re.sub(r'\b(do|for|if|int) (\w+) = new \1_\(', r'\1_ \2 = new \1_(', s)
    s=s.replace('<>','')
    s=re.sub(r'\.(do|for|if|int)\(', r'.\1_(', s)
    s=re.sub(r'(?<![\w.])(do|for|if)\.class', r'\1_.class', s)
    return s
def cfr_text(rel): return read(root+'/java_1048debug/'+rel)
def pkgx(s):
    if not PKG: return s
    m=re.search(r'^package [^;]*;',s,re.M)
    NL=chr(10)
    if m: return s[:m.end()]+NL+'import df.*;'+s[m.end():]
    return 'package df;'+NL+s
def put(rel,dec):
    write(root+'/'+T+'/'+rel, pkgx(vf_text(rel) if dec=='vf' else cfr_text(rel)))
def compile(tag):
    subprocess.run(['bash',TOOLS+'/jc.sh','build/classes_'+tag+SFX,'logs/javac_'+tag+SFX+'.log','build/sources_'+T+'.txt'],check=True,stdout=subprocess.DEVNULL)
    out=subprocess.run(['python','-I',TOOLS+'/errstat.py','logs/javac_'+tag+SFX+'.log'],capture_output=True,text=True).stdout
    per=json.load(open(root+'/logs/javac_'+tag+SFX+'.log.perfile.json'))
    return per
def total(per): return sum(per.values())
state={}
for r,d in csv.reader(open(root+'/build/merged_init_manifest.csv')): state[r]=d
if os.environ.get('INIT'):
    import shutil; shutil.rmtree(root+'/'+T,ignore_errors=True)
    for r,d in state.items(): put(r,d)
    open(root+'/build/sources_'+T+'.txt','w').write(''.join(T+'/'+r+chr(10) for r in state))
    print('init done',len(state)); sys.exit(0)
statefile=root+'/build/merge_state'+SFX+'.json'
if os.path.exists(statefile):
    js=json.load(open(statefile)); state=js['state']; first=js['first']; cur=js['cur']
else:
    first=compile('merged1'); cur=first
    # fix perfile names: errstat keeps path after first '/' ; javac log uses backslash -> check
vfbad=set(l.strip().replace(chr(92),'/') for l in open(root+'/build/vf_parse_bad.txt'))
passes=int(sys.argv[1]) if len(sys.argv)>1 else 1
pn=js['pass'] if os.path.exists(statefile) else 0

CH=int(os.environ.get('CHUNK','0'))
def save(): json.dump({'state':state,'first':first,'cur':cur,'pass':pn},open(statefile,'w'))
broken=set(l.strip()[len('java_1048debug/'):] for l in open(root+'/build/syntax_broken_files.txt'))
keep_vf_forced=broken|set(kw)|set(l.strip() for l in open(root+'/build/extra_vf.txt'))
def flip(f): return 'vf' if state[f]=='cfr' else 'cfr'
def try_chunk(cands,label):
    global cur
    old_total=total(cur)
    for f in cands: put(f,flip(f))
    trial=compile('trial')
    swapped=[f for f in cands if trial.get(f,0)<cur.get(f,0)]
    for f in cands:
        if f not in swapped: put(f,state[f])
    print(label,'cands',len(cands),'improved files',len(swapped),'trial total',total(trial),flush=True)
    if not swapped: return 0
    new=compile('merged_p%d'%pn)
    print(' after revert total',total(new),'old',old_total,flush=True)
    if total(new)<old_total:
        for f in swapped: state[f]=flip(f)
        cur=new; return 1
    swapped.sort(key=lambda f: cur[f]-trial.get(f,0), reverse=True)
    k=len(swapped)
    while k>0:
        k//=2
        for f in swapped[k:]: put(f,state[f])
        for f in swapped[:k]: put(f,flip(f))
        new=compile('merged_p%d'%pn)
        print('  bisect keep',k,'total',total(new),flush=True)
        if total(new)<old_total:
            for f in swapped[:k]: state[f]=flip(f)
            cur=new; return 1
    for f in swapped: put(f,state[f])
    return 0
for _ in range(passes):
    pn+=1
    cands=[f for f,n in sorted(cur.items()) if n>0 and f in state and not (state[f]=='cfr' and f in kw)]
    cands=[f for f in cands if not (state[f]=='vf' and f in keep_vf_forced)]
    cands=[f for f in cands if not (state[f]=='cfr' and f in vfbad)]
    if not cands: print('no candidates'); break
    start=total(cur)
    if CH:
        import random; random.Random(pn).shuffle(cands)
        chunks=[cands[i:i+CH] for i in range(0,len(cands),CH)]
    else: chunks=[cands]
    gained=0
    for ci,ch in enumerate(chunks):
        gained+=try_chunk(ch,'pass %d chunk %d/%d'%(pn,ci+1,len(chunks)))
        save()
    print('pass',pn,'total',start,'->',total(cur),'files',len([1 for v in cur.values() if v>0]),flush=True)
    if total(cur)>=start: print('no improvement'); break
