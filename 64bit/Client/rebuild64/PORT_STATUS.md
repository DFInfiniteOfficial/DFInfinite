# Native x64 rebuild — first implementation milestone

**Historical first milestone.** See [MILESTONE_02.md](MILESTONE_02.md) for the subsequent asset-pipeline and resource-boundary implementation and verification. Earlier limitations below describe the initial state.

## Isolation contract

Development root: **C:\DFInfinite64**. Original project **C:\DFStandalone0.31** is read-only.
The copy materializes all source junctions as actual directories. The completed isolation scan found zero hardlinks, symlinks/junctions, or Git alternates. The copied repository also passed git fsck --connectivity-only --no-dangling. `reports/copy_audit.json` is the final coverage/link/critical-hash check; `copy.log` is the copy command's result. Initial robocopy completed with zero failures (exit 3). Concurrent source activity created or changed Git objects, classes, documentation and live logs; copy_refresh.log records a second successful copy pass: 1,117,996 files considered, 496 refreshed, zero failures, approximately 118.23 GiB total. The initial drift report is retained as reports/copy_audit_initial.json. A live source may change during copying, so this is not a transactional database backup.

The copied legacy configuration and scripts are preserved verbatim. They contain original installation paths and live network endpoints. **Do not run them.** Only `rebuild64/build.ps1`, `test-fonts.ps1`, the new tools, and the new self-test executables have been scoped for this workspace. Build outputs and temporary files stay under rebuild64. No original servers or clients are started or stopped.

## Final copy verification

Final full audit: 1,117,996 source files checked, zero missing files, zero links/reparse points, zero Git alternates, all 11 critical-file SHA-256 comparisons match. Ten actively growing log/history files changed size during the scan, so the strict live-equality flag in copy_audit.json is false; this is not concealed as a clean snapshot pass. All ten were subsequently captured and their copied bytes hash-verified in reports/live_drift_capture.json. No further source synchronization is automatic. The new workspace is independent; the active original will naturally continue to diverge.

## Implemented, with evidence

- CMake/MSVC x64 build, warnings as errors, CFG/ASLR/NX flags, statically linked C++ runtime.
- `out/native/Release/dfclient64.exe`: real PE x64 bootstrap, dynamically loads the private copied x64 JVM; self-test only. Normal game startup is explicitly refused.
- `out/native/Release/SFJNIUtils.dll`: all 12 original Java native entry points exported with the x64 JNI ABI. Nine functions operational: base path, sleep, tick count, two text measurements, four mutex operations. Registry and clipboard entry points explicitly throw UnsupportedOperationException rather than falsely claiming success or sharing the original installation's settings/desktop clipboard.
- Mutex API retains Java `int` signatures but uses monotonically allocated opaque tokens backed by pointer-sized Windows handles. No pointer-to-int cast. Named mutexes have a private rebuild namespace. Invalid/stale tokens fail. WAIT_FAILED is correctly rejected (legacy DLL wrongly treated every non-timeout result as success).
- Integration uses **the original SFJNIUtils and SFSize classes from the copied test1048.jar**, not replacement Java implementations. `reports/native_boundary_test.log`: 1,024 passing assertions, clock/sleep, original-class origin, cross-thread mutex exclusion, stale tokens, 500 open/close cycles, GDI measurements, disabled external integration.
- `test-fonts.ps1`: 135 measurements match the copied original x86 DLL exactly on this machine: Arial/Times New Roman/Tahoma, three point sizes, regular/bold/italic, wrapped/multiline, Unicode, ampersand, empty string. This is evidence for those cases, not proof of every font/DPI combination.
- Native `dfassets` library / `dfassets64.exe`: bounded little-endian SFTE v1 terrain reader, preserving positions, normals, blend weights/indices and triangle indices. Opaque material header retained, not yet interpreted. No renderer. Rejects malformed sizes, version, out-of-range indices and non-finite floats.
- Real s18 terrain read: 42,326 vertices, 61,486 triangles, 13 material chunks. Further independent metadata checks in `reports/terrain_asset_parity.json`.
- `reports/pe_inventory.json`: copied engine dependency/export inventory plus actual machine type of new binaries. `reports/jni_contracts.txt`: original JAR's method descriptors from javap.

## Known differences and limitations

- NOT a playable x64 game. No renderer, animation graph, client physics engine, resource manager, middleware event loop, game networking, audio or browser replacement exists yet in this port.
- The original 32-bit libraries remain copied as reference binaries. They are not x64-converted and must not be loaded into the x64 process.
- A private JDK 8 was copied from the installed development kit. This establishes binary compatibility for the initial port; runtime modernization/security qualification remains a separate task.
- With `-Xcheck:jni`, this JDK reports a local-reference-capacity warning in `System.initProperties` during VM startup, before game utility loading. The test passes, but do not describe the output as warning-free. Further runtime qualification should investigate it.
- Font rendering uses Win32 GDI. New code creates/deletes font objects per call; caching is a later optimization requiring bounds and concurrency tests.
- Clipboard and legacy shared-registry behavior remain deliberately unimplemented. Base path is restricted to this new root. Named locks are isolated rather than shared with legacy clients. These development restrictions are documented compatibility differences.
- Geometry loader implements SFTE only. Material interpretation, static/skinned meshes, skeletons, animation clips, collision schemes, textures, and level assembly remain to implement.
- Source contains recovered Ghidra pseudocode, not a complete compilable native engine. Remaining modules require reconstruction and behavioral comparison, not merely toggling compiler architecture.

## Next implementation sequence

1. Complete the engine-boundary matrix from SFJNStub/JNI registrations: request/response ownership, clock, queues, resource lifetime, native handles and callbacks. Give unsupported paths explicit errors.
2. Port original asset readers: SFME/SFC, textures and materials, then skeleton/animation formats. Compare decoded data against original files and recovered loaders. Keep wire/file integer widths fixed even though pointers are x64.
3. Build headless level assembly with resource IDs and transforms; validate against known world tiles. No live server connection.
4. Reconstruct the renderer against original shaders/material semantics and reference captures. Architecture change does not require a new visual style or engine.
5. Recover animation/controller/physics semantics and timing; compare trajectories, contacts and animation playback against the original before integration.
6. Reproduce client middleware and network contracts; integrate only with a separate isolated server/database, never the owner's live stack.
7. Add audio/UI/browser compatibility; then authorize and perform visual/playable validation. No gameplay changes, simplifications of combat rules, or substituted physics constants presented as parity.

## Reproduce

```powershell
& C:\DFInfinite64\rebuild64\build.ps1 -Test
& C:\DFInfinite64\rebuild64\test-fonts.ps1
python -I C:\DFInfinite64\rebuild64\tools\test_terrain_assets.py
python -I C:\DFInfinite64\rebuild64\tools\pe_inventory.py
```

No commit or deployment was performed.
