import re,sys,collections
lines=open(sys.argv[1],encoding='utf-8',errors='replace').read().split('\n')
rx=re.compile(r'^(.+?\.java):(\d+): error: cannot find symbol')
c=collections.Counter(); ex={}
for i,l in enumerate(lines):
    m=rx.match(l)
    if not m: continue
    code=lines[i+1].strip() if i+1<len(lines) else ''
    sym=''; loc=''
    for j in range(i+2,min(i+6,len(lines))):
        s=lines[j].strip()
        if s.startswith('symbol:'): sym=s
        if s.startswith('location:'): loc=s
    key=sym+' | '+loc
    c[sym]+=1
    ex.setdefault(sym,(m.group(1),m.group(2),code,loc))
for k,v in c.most_common(int(sys.argv[2])): print(v,k,'||',ex[k])
