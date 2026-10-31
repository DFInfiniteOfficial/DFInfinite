# World level streaming (HANDOFF item 3): evidence and implementation

Written 2026-10-24 (Claude). **Build only** (owner rule: build first, test later). `.\rebuild64\build.ps1` rc 0;
`out\native\Release\dfclient64.exe` SHA-256 `a72e5ebf1d0f874f8fef500b5f8cdd1aebb0cc8012dcc11b51a9c4f34b648d8f`.
Nothing was run: no unit, graphics, capture or parity test. The new `dfgeometry_tests` cases compile but have not run.
Evidence tags: [D] disassembly (`tools\disasm.py`), [G] Ghidra decompile, [J] Java (`JavaDump`), [I] inference.
`mw` = unpatched `sfmiddleware_backup_pre_borderless.dll` (the release engine the client actually runs);
`engine` = `SF3DEngine.dll`, a debug build of an older version of the same engine (names, asserts, log strings).
Where the two differ, the release `mw` code is what is implemented.

## 1. Original behaviour

### 1.1 Shape of the system

- Levels (`.lvl`) are not streamed from disk around the camera. The resource pipe registers whole levels
  ("Adding Level: %d %s from pipe", engine `100fee40` [G]). Each level is held with its object table in memory.
  The registration is engine `101095e0` [G]: a level with flag +0x15 (release +0x1d) has its objects inserted at once;
  every other level goes into a sphere tree ("LevelSphere", "MaxLevelRadius" {500000, 10000, 2000}: engine `10109070`,
  mw `01264580`).
- Streaming means inserting a level's objects into the scene graph and removing them again. This is driven by the
  camera's LoadSphere and amortized over frames ("SFLevelDatabase.cpp", mw `012649d0` run, profiler names
  `LevelDatabase_run_checkLevels` / `_checkAmortizedLevels`).
- Object insertion, mw `01264380` [G], assembles the object (`01264f60`, "Could not assemble this object") and places it
  (`01269700`). Removal is mw `012641b0` ("Could not find the dynamic object for removal"). Mesh and texture resources
  are created by object assembly. There is no separate byte budget in this layer.

### 1.2 Camera spheres (SFCamera, SFResourceMonitor)

- The SFCamera constructor, mw `0122bbb0` [G], sets:
  - SOI radius +0x46c = 1000
  - LoadSphere radius +0x47c = 2000
  - recalibration +0x480 = 1500
  - LoadSphere centre +0x470 = FLT_MAX
- The camera create handler, mw `013126d0` [G], works as follows (request layout alphabetical: +0x38 FarPlane,
  +0x3c FOV, +0x40 InterestPercentFOV, +0x44 LoadPercentFOV, +0x48 NearPlane, +0x4c RecalibrationPercentLoad):
  - SOI = Interest·Far
  - Load = LoadPct·Far
  - recalibration = Load·clamp(pct) (pct > 1 becomes 1, pct ≤ 0 becomes 0.01). If SOI ≤ recalibration, it becomes SOI/2;
    if that is still above Load, it becomes Load.
  - Modify, `01313440`, is the same.
  - The older debug engine (`101808f0`, `103c2f10`) instead used percent·Far for recalibration, with
    "Recalibrationdistance < SOI.Radius" errors.
- The Java camera create (`gqz.biu`, request 2051) [J] sends near 1, far 500, FOV π/4, interest 1.3, load 1.15 and
  recalibration 0.025. This gives SOI 650 m, LoadSphere 575 m and recalibration 14.375 m.
  - The `cbh` ChatProxyLevels values (1.5 / 2.0 / 0.1 / multiply 1.1) are admin chat-command defaults. Java sends them only
    when an admin changes them (`cbh.b`, requests 3846/2054).
- Recalibration, mw `0126fa80` [G] (debug `10151850`, "Length: %f Recalib: %f"): when `recal <= sqrt(|eye − centre|²)`,
  the LoadSphere centre becomes the camera position (vtable +0x10). The FLT_MAX start forces this on the first run.

### 1.3 Level database update, mw `01265200` [G] (debug `1010a110`)

1. The update runs only when the LoadSphere centre differs (float `!=`) from the stored one (+0x6c, initially FLT_MAX).
2. Query radius = camera LoadSphere radius × LoadSphereMultiply (+0x64).
3. **Removal test** for each current level (set +0x78): the level is kept if
   `(Lx−cx)²+(Lz−cz)²+(Ly−cy)² ≤ (Lr+R)²` (float), or if it is flagged +0x1d. Otherwise it goes on the removed list.
   The level sphere is the level's centre +0x20 and radius +0x2c.
4. **Add query**: mw `01267570` → `01268600` → `01264150` [D].
   - The query centre is converted to 16.16 (`(int)(v*65536)`). It is rejected ("INVALID WP …") outside ±32768.
   - The test is on child nodes: `dx²+dy²+dz² ≤ ((rA+rB)·65536)²` on integer centres (x87).
   - A leaf level not already current is appended to the new list. The root itself is not tested.
5. **Removed levels**: if +0x56 is clear, `01264d70` removes them immediately. A level that is not loaded gets
   "This level is NOT loaded". A level still being added has only `[0,cursor)` removed. If +0x56 is set, `01265560`
   queues the level for amortized removal. Either way the loaded flag +0x1c is then cleared.
6. **New levels** (those without +0x1d): the level is inserted into the current set. If +0x55 is clear, `01264ee0`
   inserts all objects; otherwise `012654f0` queues it on the adder set. The loaded flag is then set.

### 1.4 Amortizer, mw `01265a80` + budget `01265dc0` [D]

- **Per level per run:** n = budget(level), and objects `[cursor, min(cursor+n, end))` are inserted (adders) or removed
  (removers).
  - If n ≠ 0, `lastTime = float(TotalTime)`.
  - If `cursor+n < end`, then cursor += n.
  - Otherwise end = count, the flag is cleared and the level leaves the queue.
- **Budget** (`01265dc0`):
  - **UseObjectsPerFrame** (+0x57) set: `NumObjectsPerFrame / pendingLevels`.
  - Otherwise, the per-second formula:
    1. dt = `TotalTime − double(lastTime)`, clamped to ≥ 0.
    2. `trunc(NumObjectsPerSecond·dt) / pendingLevels`, using x87 chop and the low dword.
    3. The result is capped at +0x60.
  - `DAT_0198dda4` set multiplies the result by 10.
  - `pendingLevels` is the queue size, re-read for each level. There is **no minimum of 1** (the old debug engine
    `1010b4b0` had one).
- **Queue add** (`012655d0` / `012654f0`):
  - If the level is being removed, the removal is interrupted. Objects `[end, count)` are removed with "Still objects
    left from the previous one!", and the add range becomes `[0, removalCursor)`.
  - `lastTime` is initialised to `float(timer.delta − timer.previousDelta)` (≥ 0, else 0).
  - Queue remove (`01265720`) is the mirror image.
- **Release defaults** (mw `01264580`):

  | Field | Default |
  | --- | --- |
  | LoadSphereMultiply | 1.1 |
  | UseAmortizer (+0x55) | 1 |
  | amortized removal (+0x56) | 0 |
  | UseObjectsPerFrame (+0x57) | 0 |
  | NumObjectsPerFrame | 10 |
  | NumObjectsPerSecond | 250 |
  | per-level cap (+0x60) | 16 |

  The debug engine instead had 1.2 and 10/s.
- **Timer:** the timer passed to the run is middleware SFGameTime. +8 is TotalTime, +0x10 the frame delta and +0x20 the
  previous delta (`0120b080`, `00a50910` [G]). Run order (`012649d0`): update, amortize, info response.

## 2. What was implemented

| File | Content |
| --- | --- |
| `native/world_level_database.hpp` | `CameraLoadSpheres` (create/recalibration as above, Java defaults), `LevelDatabaseSettings` (release defaults), `WorldLevelDatabase`: registration, `update` (float removal test, 16.16 fixed-point add test, invalid-centre rejection), immediate/queued add/remove including the interrupt and leftover paths, the exact budget function, `run` = update + amortize. Objects go through a `Sink` (insert/remove/ready/failed). |
| `native/world_level_streamer.hpp` | `readLevelPageHeader` (28-byte SFLV header only: LevelBoundingSphere + count), `AsyncLevelPageLoader` (one worker thread, request/collect/wait, failure capture, measured CPU bytes per page, LRU eviction of unpinned pages under a byte budget, shared owners), `WorldLevelStreamer` (registers all `level/*.lvl`, per-level presence masks, tick = collect → recalibrate → prefetch → update → amortize → evict, `settle`, `frame`). Event log: `reports/world_levels_stream.jsonl` (unregistered files, page failures, header-count mismatches, placement origins outside the stored sphere). |
| `native/region_objects.cpp/.hpp` | `RegionRendererOptions` (gap log path, tolerant mode, GPU byte budget; defaults = previous behaviour), `RegionPageView` (level + presence mask + name), `drawStreamed`. Measured GPU bytes (vertex/index buffer `GetDesc`, every texture mip/cube face). Opt-in LRU budget eviction of resources not used this frame. Tolerant mode logs and skips animated/unreadable meshes, material-contract mismatches, missing water layers, missing vegetation bounds and unreadable textures. Gap records carry the level name. |
| `native/world_terrain_scene.cpp` | `DF64_WORLD_LEVEL_STREAMING` on `--world-stream-smoke` (described below). |
| `native/geometry_tests.cpp` | Compile-only cases: camera spheres, recalibration, selection, budget, immediate removal, page deferral. |

**Diagnostic** (`dfclient64 --world-stream-smoke` with `DF64_WORLD_LEVEL_STREAMING`):
- **Value 1:** original rate. Each captured frame is 24 runs at 1/64 s, and pages load asynchronously.
- **Value 2:** settled. The diagnostic runs until no level is pending, waiting for pages.
- **Camera:** walks east from the S18 centre by 0, 0.5, 1, 1.5, 2 and 3 tiles, then returns. This crosses the real
  S18→T18→U18 boundaries and then returns to test reload.
- **Observer eye:** the view centre at the S18 terrain mid height.
- **Outputs:** `reports/world_levels_stream_frameN_x64.{bgra,json}` (with a `level_stream` block) and
  `world_levels_unsupported.jsonl`.
- **Options:** `DF64_WORLD_PAGE_BUDGET_MB` (default 64), `DF64_WORLD_GPU_BUDGET_MB` (default 512) and
  `DF64_LEVEL_SPHERES=c` (conservative spheres).
- **Unchanged:** existing outputs and paths (`world_terrain_stream_*`, `region_s18_*`) are untouched when the variable
  is unset.

## 3. Assumptions and deliberate deviations

- **[I] Level sphere source:** the level sphere (+0x20/+0x2c) is taken to be the SFLV header centre/radius
  (middleware field `LevelBoundingSphere`). The SFLV reader inside the middleware was not located (the debug
  `SFLevelResourceManager` `10390d90` reads an older headerless format).
- **Stored bounds:**
  - Stored level AABB leaf nodes are never used. Per-object culling uses actual mesh bounds, as before.
  - Header spheres are used for selection, as in the original.
  - Placement origins outside a header sphere are reported per level; 9 of 1237 levels, e.g. `o17_dungeon1`
    (404 vs 609 m) and the four end-of-world corners.
  - `DF64_LEVEL_SPHERES=c` enlarges spheres to enclose the origins. This is a diagnostic, not original behaviour.
- **[I] Tree query:** a brute-force leaf test equals the tree query only if parent spheres enclose their children,
  which the debug build asserts. x87 extended precision is replaced by `long double` (= double on MSVC).
- **[I] Ordering:**
  - Current/adder/remover sets are ordered by registration index (sorted file names). The originals are pointer-ordered
    `std::set`s.
  - `01266b30` is assumed to drop the level from the adder set on immediate removal.
  - Flag +0x1d (always loaded) is unrecovered and false for every level.
- **[I] Duplicate GUIDs:** five (guid, space) keys occur in two levels each. They are inserted per level; no GUID
  de-duplication.
- **Port additions (not original):**
  - **Asynchronous page I/O.** The original has all levels resident.
    - A level selected before its page arrives stays queued, so `deferredForPage` is counted. Its `lastTime` is not
      advanced, so its first budget after arrival is still capped at 16.
    - A failed page is dropped from the queue and logged.
    - An immediate add without a page waits in the adder queue.
  - **Prefetch** of pages within LoadSphere·1.1·1.5.
  - **CPU page byte budget** with LRU eviction. Pages with inserted objects, or current/pending pages, are pinned.
  - **GPU byte budget** in the renderer (streamed path only).
  - **Tolerant asset-gap handling** (streamed path only).
- **Original flaw kept:** the interrupted-add path (`01265720`) re-inserts `[end,count)` when `end != count`. The presence
  mask counts these as `duplicate_inserts`, and such objects can stay inserted after removal (`leftover_warnings`).
- **Terrain is not yet routed through the level database.** The existing all-world terrain catalogue with
  culling/eviction is still drawn. Level `.ter` placements are skipped by the prop renderer as before.
- **CPU mesh metadata** (`meshInfo`) and the spatial index metadata still stay resident for every mesh seen.

## 4. To verify later

- Run the new `dfgeometry_tests` cases, and the full suite (default S18/region/world-stream references must be
  unchanged: gap-log key now carries an empty level prefix, byte measurement adds `GetDesc` calls only). Rebuild the x86
  oracle (`tests/shader_x86/CMakeLists.txt` compiles `region_objects.cpp`; the new headers use `<thread>`).
- Run `DF64_WORLD_LEVEL_STREAMING=2`. Check:
  - the selected level set per frame against the sphere math
  - no props missing at the S18/T18 and T18/U18 boundaries
  - the return to S18 reloads to the frame 0 image
  - the residency counters
- Run mode 1. Check the insertion rate (≈250 objects/s overall, ≤16 per level per run), asynchronous arrival,
  deferral counts and page/GPU byte budgets under pressure (small `DF64_WORLD_*_BUDGET_MB`).
- Inspect `world_levels_unsupported.jsonl` for neighbouring levels: unsupported shaders, animated meshes, space ≠ 0
  objects (35,000 objects world-wide), flags 1 (1,650).
- Confirm the SFLV header sphere is the engine LevelSphere. Find the SFLV reader and the +0x1d flag source.
- Confirm that SFGameTime TotalTime/delta feed the timer as assumed.
- Confirm that the client never sends 3846 at startup, i.e. that the release defaults apply.
- Confirm that the camera eye (vtable +0x10) is the render camera position.
- Confirm `01266b30` semantics and pointer ordering effects.
- Thread-safety review of `AsyncLevelPageLoader` (`readAsset` → `filesystem::canonical` off-thread). Shutdown join while
  a read is in progress.
