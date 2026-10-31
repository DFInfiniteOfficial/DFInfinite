import re,sys,collections
L=open(sys.argv[1],encoding='utf-8',errors='replace').read().split('\n')
fam=collections.Counter(); ex={}
for i,l in enumerate(L):
    m=re.match(r'^(.+?\.java):(\d+): error: (.*)$',l)
    if not m: continue
    msg=m.group(3)
    if msg=='cannot find symbol':
        sym=''
        for j in range(i+2,i+6):
            if L[j].strip().startswith('symbol:'): sym=L[j].strip()
        k='cannot find symbol: '+' '.join(sym.split()[1:2])
        if 'class' in sym: k+=' '+sym.split()[-1]
    else:
        k=re.sub(r'\b[a-z]{2,4}\d?\b','id',msg)
        k=re.sub(r'\(.*\)','(..)',k)
        k=re.sub(r'(converted to) \S+',r'\1 X',k)
        k=k[:80]
    fam[k]+=1
    ex.setdefault(k,(m.group(1).replace(chr(92),'/'),m.group(2),L[i+1].strip()[:140]))
for k,v in fam.most_common(int(sys.argv[2])):
    print(v,k,'||',ex[k])
