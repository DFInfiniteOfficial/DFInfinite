"""Record a successful compile-only build. Called only after CMake exits successfully."""
from pathlib import Path
import json,hashlib,datetime
own=Path(__file__).resolve().parents[1];base=own.parent
manifest=json.loads((own/'out/icheck/manifest.json').read_text());source=manifest['source_sha256']
for name,expected in source.items():
 if hashlib.sha256((base/name).read_bytes()).hexdigest()!=expected:raise SystemExit('Source changed since integration check; rerun compile: '+name)
outputs=['out/Release/dfvisual.lib','out/Release/dfvisual_linkcheck.exe','out/dfvisual_icheck.dir/Release/dfvisual_icheck.lib']
hashes={n:hashlib.sha256((own/n).read_bytes()).hexdigest() for n in outputs}
inputs=list((own/'src').glob('*'))+[own/'CMakeLists.txt']+list((own/'tools').glob('*'))
record={'utc':datetime.datetime.now(datetime.timezone.utc).isoformat(),'configuration':'Release','platform':'x64','compiler':'MSVC Visual Studio 2022 BuildTools','warnings':'/W4 /WX','result':'compile/link succeeded','executables_run':False,'tests_run':False,'integration_applied':False,'original_integration_files_unchanged_since_check':True,'outputs_sha256':hashes,'sources_sha256':{str(f.relative_to(own)):hashlib.sha256(f.read_bytes()).hexdigest() for f in inputs if f.is_file()},'shared_headers_sha256':{str(f.relative_to(base)):hashlib.sha256(f.read_bytes()).hexdigest() for f in [base/'out/generated/proxy_structs.gen.hpp',base/'native/actor_track_mixer.hpp',base/'native/physics_sim.hpp']}}
(own/'out/build_manifest.json').write_text(json.dumps(record,indent=2))
(own/'BUILD_STATUS.md').write_text('# Compile-only build status\n\n'+record['utc']+'\n\n- x64 Release MSVC, /W4 /WX: **PASS**.\n- `dfvisual.lib`: compiled.\n- `dfvisual_linkcheck.exe`: linked, **never executed**. Dispatch, controller, tick and draw entry points referenced.\n- `dfvisual_icheck`: current patched engine, world and physics copies compiled.\n- Integration check: PASS; all six input files still match source hashes after build.\n- Coverage: **71 requests / 867 declared fields**, including missing and out-of-scope entries.\n- No -Apply, tests, game/server launches, shared build, deployment or commits. All task writes inside visual_dev.\n- Runtime fidelity and playability are **unverified**. Explicit typed failure replies are not implemented solvers.\n\nReproduce using `tools/compile.ps1`. Evidence: configure.log, build.log, out/build_manifest.json, out/icheck/manifest.json. Remaining work is in IMPL.md and HANDOFF.md.\n\n| Output | SHA-256 |\n| --- | --- |\n'+'\n'.join(f'| `{n}` | `{h}` |' for n,h in hashes.items())+'\n')
print('Compile-only build manifest recorded; integration inputs unchanged.')
