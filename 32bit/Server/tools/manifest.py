import json,sys,csv,os
import pathlib
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi  # noqa: E402
root = dfi.DECOMPILES.as_posix()   # java_*, build, logs (old Source)
tree=sys.argv[1]; state=json.load(open(root+'/build/'+sys.argv[2]))
finalper=json.load(open(root+'/logs/'+sys.argv[3]+'.perfile.json'))
firstper=state['first']
with open(root+'/'+tree+'/MERGE_MANIFEST.csv','w',newline='') as f:
    w=csv.writer(f); w.writerow(['relative_path','source_decompiler','errors_before','errors_after'])
    for r in sorted(state['state']):
        w.writerow([r,state['state'][r],firstper.get(r,0),finalper.get(r,0)])
import collections
c=collections.Counter(state['state'].values()); print(c)
