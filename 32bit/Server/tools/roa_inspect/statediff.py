import re, sys, os, collections
import pathlib
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi  # noqa: E402
A='dec3/xml-files/object/animation/states/'; B=(dfi.GAME32 / "data" / "dev" / "dfdata").as_posix()+'/xml-files/object/animation/states/'
races=['hum_m','hum_f','dwarf_m','dwarf_f','ork_m','ork_f','alfar_m','alfar_f','mirdain_m','mirdain_f','mahirim_m','mahirim_f']
def states(p):
    t=open(p,encoding='latin1').read()
    d={}
    for m in re.finditer(r'<AnimationState ([^>]*?)/?>', t):
        at=dict(re.findall(r'(\w+)="([^"]*)"', m.group(1)))
        d[at.get('SetName')]=at
    other=collections.Counter(re.findall(r'<(\w+)[ >/]', t))
    return d, other
added=collections.defaultdict(set); changed=collections.defaultdict(list); removed=collections.defaultdict(set)
for r in races:
    a,ao=states(A+r+'_states.xml'); b,bo=states(B+r+'_states.xml')
    for k in a.keys()-b.keys(): added[k].add(r)
    for k in b.keys()-a.keys(): removed[k].add(r)
    for k in a.keys()&b.keys():
        dif={f:(b[k].get(f),a[k].get(f)) for f in set(a[k])|set(b[k]) if a[k].get(f)!=b[k].get(f) and f!='ID'}
        if dif: changed[k].append((r,dif))
    tags=set(ao)|set(bo)
    td={t:(bo[t],ao[t]) for t in tags if ao[t]!=bo[t]}
    if r=='hum_m': print('tag count changes hum_m:', td)
print('ADDED states:'); [print('  ',k, sorted(v) if len(v)<12 else 'all') for k,v in sorted(added.items())]
print('REMOVED:', dict(removed))
print('CHANGED states (first race shown):')
for k,v in sorted(changed.items()): print('  ',k, len(v),'races', v[0][1])
