# Compile-only build status

2026-10-25T06:05:52.659474+00:00

- x64 Release MSVC, /W4 /WX: **PASS**.
- `dfvisual.lib`: compiled.
- `dfvisual_linkcheck.exe`: linked, **never executed**. Dispatch, controller, tick and draw entry points referenced.
- `dfvisual_icheck`: current patched engine, world and physics copies compiled.
- Integration check: PASS; all six input files still match source hashes after build.
- Coverage: **71 requests / 867 declared fields**, including missing and out-of-scope entries.
- No -Apply, tests, game/server launches, shared build, deployment or commits. All task writes inside visual_dev.
- Runtime fidelity and playability are **unverified**. Explicit typed failure replies are not implemented solvers.

Reproduce using `tools/compile.ps1`. Evidence: configure.log, build.log, out/build_manifest.json, out/icheck/manifest.json. Remaining work is in IMPL.md and HANDOFF.md.

| Output | SHA-256 |
| --- | --- |
| `out/Release/dfvisual.lib` | `f1c5972cd06b0cca14543c90473dd41e6ec71b86d64e9e48cd0c3738115d39cd` |
| `out/Release/dfvisual_linkcheck.exe` | `d44b58ce4d6c86f47266f9d65cbf63fd6738425e27ce413eee1b645ce06b5934` |
| `out/dfvisual_icheck.dir/Release/dfvisual_icheck.lib` | `619612870778fe3c959854a2d61a51040b68945eb9f3d57dece04abd5875a63c` |
