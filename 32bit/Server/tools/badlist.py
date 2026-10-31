import re,sys
out=set()
for l in open(sys.argv[1],encoding='utf-8',errors='replace'):
    m=re.match(r'^(.+?\.java):\d+: error:',l)
    if m: out.add(m.group(1).replace(chr(92),'/').replace('build/vf_fixed/',''))
open(sys.argv[2],'w').write('\n'.join(sorted(out))+'\n'); print(len(out))
