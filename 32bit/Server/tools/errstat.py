import re,sys,json,collections
log=sys.argv[1]
per=collections.Counter(); kinds=collections.Counter()
lines=open(log,encoding='utf-8',errors='replace').read().split('\n')
cur=None
rx=re.compile(r'^(.+?\.java):(\d+): error: (.*)$')
for i,l in enumerate(lines):
    m=rx.match(l)
    if m:
        f=m.group(1).replace(chr(92),'/'); f=f.split('/',1)[1] if '/' in f else f
        per[f]+=1
        msg=m.group(3)
        if msg=='cannot find symbol':
            k='cannot find symbol'
            for j in range(i+1,min(i+5,len(lines))):
                s=lines[j].strip()
                if s.startswith('symbol:'):
                    k+=' ('+s.split()[1]+')'; break
            msg=k
        kinds[msg]+=1
json.dump(per,open(log+'.perfile.json','w'))
print('total',sum(per.values()),'files',len(per))
if len(sys.argv)>2:
    for k,v in kinds.most_common(int(sys.argv[2])): print(v,k)
