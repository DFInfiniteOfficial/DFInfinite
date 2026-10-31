# usage: add_bridges.py <tree-dir>
# Re-creates compiler-generated bridge methods that neither CFR nor Vineflower print.
# Bridge info is read from the original jar (ACC_BRIDGE methods); each bridge is emitted as
#   <access> <ret> name(Object p0) { return this.name((T)p0); }
# and inserted before the last closing brace of the file that holds the class.
import zipfile,struct,sys,os,re,collections
import pathlib
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi  # noqa: E402
tree=sys.argv[1]; root=dfi.DECOMPILES.as_posix()   # the java_* trees (old Source)
z=zipfile.ZipFile(dfi.GAME32.as_posix()+'/Build/All/1048debug.jar')
PR={'B':'byte','C':'char','D':'double','F':'float','I':'int','J':'long','S':'short','Z':'boolean','V':'void'}
def parse_desc(d):
    i=1; ps=[]
    def one(i):
        dim=0
        while d[i]=='[': dim+=1; i+=1
        if d[i]=='L':
            j=d.index(';',i); n=d[i+1:j].replace('/','.'); i=j+1
        else: n=PR[d[i]]; i+=1
        return n+'[]'*dim,i
    while d[i]!=')':
        t,i=one(i); ps.append(t)
    r,_=one(i+1)
    return ps,r
def parse(data):
    p=8; n=struct.unpack('>H',data[p:p+2])[0]; p+=2
    cp=[None]*n; i=1
    while i<n:
        t=data[p]
        if t==1:
            l=struct.unpack('>H',data[p+1:p+3])[0]; cp[i]=('u',data[p+3:p+3+l].decode('utf-8','replace')); p+=3+l
        elif t in (3,4): cp[i]=('n',); p+=5
        elif t in (5,6): cp[i]=('n',); p+=9; i+=1
        elif t in (7,8,16,19,20): cp[i]=('c',struct.unpack('>H',data[p+1:p+3])[0]); p+=3
        elif t in (9,10,11,12): cp[i]=('r',)+struct.unpack('>HH',data[p+1:p+5]); p+=5
        elif t==15: p+=4
        elif t in (17,18): p+=5
        else: raise Exception('tag %d'%t)
        i+=1
    acc,this,sup=struct.unpack('>HHH',data[p:p+6]); p+=6
    ni=struct.unpack('>H',data[p:p+2])[0]; p+=2+2*ni
    def attrs(p):
        na=struct.unpack('>H',data[p:p+2])[0]; p+=2; out=[]
        for _ in range(na):
            nm,ln=struct.unpack('>HI',data[p:p+6]); out.append((cp[nm][1],data[p+6:p+6+ln])); p+=6+ln
        return out,p
    nf=struct.unpack('>H',data[p:p+2])[0]; p+=2
    for _ in range(nf):
        p+=6; _a,p=attrs(p)
    nm_=struct.unpack('>H',data[p:p+2])[0]; p+=2
    ms=[]
    for _ in range(nm_):
        a,nm,ds=struct.unpack('>HHH',data[p:p+6]); p+=6
        at,p=attrs(p)
        ms.append((a,cp[nm][1],cp[ds][1],at))
    return cp,acc,this,ms
def cname(cp,idx): return cp[cp[idx][1]][1]
def fixn(t):
    if t.startswith(('java.','javax.','org.w3c.','org.xml.','sun.')): return t.replace('$','.')
    return t
res=collections.defaultdict(list)
for name in z.namelist():
    if not name.endswith('.class'): continue
    cn=name[:-6]
    cp,acc,this,ms=parse(z.read(name))
    for a,nm,ds,at in ms:
        if not (a&0x40) or a&0x8 or a&0x400: continue
        code=dict(at).get('Code')
        if code is None: continue
        cl=struct.unpack('>I',code[4:8])[0]; bc=code[8:8+cl]
        ps,r=parse_desc(ds); ps=[fixn(x) for x in ps]; r=fixn(r); casts=[]; k=0; tgt=None
        while k<len(bc):
            op=bc[k]
            if op==0xc0: casts.append(cname(cp,struct.unpack('>H',bc[k+1:k+3])[0])); k+=3
            elif op in (0xb6,0xb7,0xb9):
                mr=cp[struct.unpack('>H',bc[k+1:k+3])[0]]
                owner=cname(cp,mr[1]); nt=cp[mr[2]]; tgt=(op,owner,cp[nt[1]][1],cp[nt[2]][1]); break
            elif 0x15<=op<=0x19: k+=2
            elif 0x1a<=op<=0x2d: k+=1
            else: break
        if not tgt or tgt[0]!=0xb6 or tgt[1]!=cn: continue
        tps,tr=parse_desc(tgt[3]); tps=[fixn(x) for x in tps]
        if len(tps)!=len(ps): continue
        ex=[]
        for an,ab in at:
            if an=='Exceptions':
                c=struct.unpack('>H',ab[:2])[0]
                ex=[cname(cp,struct.unpack('>H',ab[2+2*q:4+2*q])[0]).replace('/','.') for q in range(c)]
        res[cn].append((a&7,ps,r,nm,tps,tr,ex,ds))

total=0; skipped=0; added=0
for cn,lst in res.items():
    rel=cn+'.java'
    if cn in ('do','for','if','int'): rel=cn+'_.java'
    path=os.path.join(root,tree,rel)
    if not os.path.exists(path): skipped+=len(lst); continue
    s=open(path,encoding='utf-8',errors='surrogateescape').read()
    cls=cn.split('/')[-1]
    out=[]
    for acc,ps,r,nm,tps,tr,ex,ds in lst:
        total+=1
        # skip if a method with same name and same param count and identical simple param types already printed
        pat=r'\b'+re.escape(nm)+r'\s*\(\s*'+r',\s*'.join(r'[\w.$\[\]<>?, ]*?\b'+re.escape(p.split('.')[-1]) for p in ps)+r'\s+\w+'+r'\s*\)' if ps else None
        if pat and re.search(r'(public|protected|private|\w)\s+[\w.$\[\]<>]+\s+'+pat,s): continue
        mods={1:'public ',4:'protected ',0:'',2:'private '}[acc]
        ar=', '.join('%s p%d'%(p,i) for i,p in enumerate(ps))
        call=[]
        for i,(p,tp) in enumerate(zip(ps,tps)):
            call.append('p%d'%i if p==tp else '(%s)p%d'%(tp,i))
        body='this.%s(%s);'%(nm,', '.join(call))
        if r!='void': body='return '+body
        th=' throws '+', '.join(ex) if ex else ''
        out.append('   %s%s %s(%s)%s {\n      %s\n   }\n'%(mods,r,nm,ar,th,body))
    if not out: continue
    j=s.rstrip().rfind('}')
    s=s[:j]+'\n   // bridge methods re-created from bytecode\n'+'\n'.join(out)+s[j:]
    open(path,'w',encoding='utf-8',errors='surrogateescape').write(s); added+=len(out)
print('bridges in jar (own-class, non-abstract)',total,'added',added,'skipped(no file)',skipped)
