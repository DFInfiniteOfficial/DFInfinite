# usage: apply_generic_fixes.py <javac-log>
# Mechanical fixes for errors caused by raw types (generic signatures were stripped from the bytecode)
# and by decompiler typing slips. Edits the files named in the log in place.
import re,sys,collections
log=sys.argv[1]
B=chr(92)
rx=re.compile(r'^(.+?\.java):(\d+): error: (.*)$')
fe=re.compile(r'^(\s*(?:\w+:\s*)?for \()(\S+) ([\w$]+) : (.*)(\) \{)\s*$')
ta=re.compile(r'\.toArray\(')
decl=re.compile(r'^(\s*)((?:final )?[\w.$<>\[\]]+ [\w$]+ = )(.+);\s*$')
ret=re.compile(r'^(\s*return )(.+);\s*$')
ent=re.compile(r'(\w+)\.next\(\)\.(getKey|getValue|setValue)\(')
box={'int':'Integer','long':'Long','float':'Float','double':'Double','boolean':'Boolean','byte':'Byte','short':'Short','char':'Character'}
lines=open(log,encoding='utf-8',errors='replace').read().split('\n')
files=collections.defaultdict(list)  # path -> [(lineno, kind, data)]
for i,l in enumerate(lines):
    m=rx.match(l.rstrip())
    if not m: continue
    f=m.group(1).replace(B,'/'); n=int(m.group(2)); msg=m.group(3)
    mm=re.match(r'incompatible types: Object(\[\])? cannot be converted to (\S+)$',msg)
    if mm: files[f].append((n,'conv',(bool(mm.group(1)),mm.group(2)))); continue
    if msg=='cannot find symbol':
        sym=lines[i+3].strip() if i+3<len(lines) else ''
        loc=lines[i+4].strip() if i+4<len(lines) else ''
        if re.match(r'symbol:\s+method (hasNext|next)\(',sym):
            v=re.search(r'variable (\w+) of type Object',loc)
            pass  # iterator-typed Object variables are reused for several purposes by CFR: no safe mechanical fix
        if re.match(r'symbol:\s+method (getKey|getValue)\(',sym): files[f].append((n,'entry',None))
cnt=collections.Counter()
def cast_receiver(s,pos,t):
    i=pos; depth=0
    while i>0:
        ch=s[i-1]
        if ch==')': depth+=1
        elif ch=='(':
            if depth==0: break
            depth-=1
        elif depth==0 and not (ch.isalnum() or ch in '_.$'): break
        i-=1
    return s[:i]+'('+t+')'+s[i:]
for f,items in files.items():
    L=open(f,encoding='utf-8',errors='surrogateescape').read().split('\n')
    for n,kind,data in sorted(set((a,b,c if not isinstance(c,list) else tuple(c)) for a,b,c in items)):
        s=L[n-1]
        if kind=='conv':
            arr,t=data
            if arr:
                m=ta.search(s)
                if m and '('+t+')' not in s: L[n-1]=cast_receiver(s,m.start(),t+'[]' if not t.endswith('[]') else t); cnt['toArray']+=1
                continue
            m=fe.match(s)
            if m and '(Iterable<' not in s:
                tt=m.group(2); L[n-1]=m.group(1)+tt+' '+m.group(3)+' : (Iterable<'+box.get(tt,tt)+'>)('+m.group(4)+')'+m.group(5); cnt['foreach']+=1; continue
            if t in box: continue
            if t=='Entry': t='java.util.Map.Entry'
            m=decl.match(s)
            if m and m.group(3).lstrip()[:1]!='(' or (m and not m.group(3).startswith('('+t+')')):
                L[n-1]=m.group(1)+m.group(2)+'('+t+')('+m.group(3)+');'; cnt['decl-cast']+=1; continue
            m=ret.match(s)
            if m:
                L[n-1]=m.group(1)+'('+t+')('+m.group(2)+');'; cnt['return-cast']+=1
        elif kind=='iter':
            for k in range(n-1,-1,-1):
                if re.search(r'\bObject '+data+r'\b\s*(=|;)',L[k]) or re.search(r'\(Object '+data+r' :',L[k]):
                    if ' : ' in L[k]: break
                    L[k]=re.sub(r'\bObject '+data+r'\b','java.util.Iterator '+data,L[k],count=1); cnt['iterator-var']+=1; break
        elif kind=='entry':
            if ent.search(s): L[n-1]=ent.sub(lambda m:'((java.util.Map.Entry)'+m.group(1)+'.next()).'+m.group(2)+'(',s); cnt['entry-next']+=1
    open(f,'w',encoding='utf-8',errors='surrogateescape').write('\n'.join(L))
print(dict(cnt),sum(cnt.values()))
