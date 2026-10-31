# Integration — actor equipment and visuals

No integration was applied. Default/check mode prepares copies only under `visual_dev/out/icheck`.

## Compile-only workflow

From `C:\DFInfinite64`:

```powershell
& rebuild64\visual_dev\tools\compile.ps1
```

The script sets TEMP/TMP to `rebuild64\tmp`, calls integration **check mode**, configures this folder's own x64 CMake under `visual_dev\out`, and compiles Release with `/W4 /WX`. It never runs a generated executable, tests, the main build or a client. Outputs are `dfvisual.lib`, the never-executed `dfvisual_linkcheck.exe`, and compiled patched middleware objects. The link check references request dispatch, controller advance, frame tick and rendering entry points.

For only the patch preparation:

```powershell
& rebuild64\visual_dev\tools\integrate.ps1
```

`tools/integrate.py` contains the exact text edits. Each source anchor must occur exactly once; unknown formats fail before any write. Current source hashes are checked before copies are written and recorded in `out/icheck/manifest.json`. The current middleware has expanded actor-summary reporting; both the original compact draw anchor and the new expanded form are supported, preserving the summary code. A concurrent change triggered an anchor failure during this continuation; the refreshed check subsequently passed.

`-Apply` is provided solely for a future coordinator. It requires a preceding check with matching source hashes. It has **not been run** and must not be run during this isolated task. Apply is not a transactional filesystem operation; the coordinator should use its normal source backup/review procedure.

## Exact proposed edits (source files remain untouched)

| File | Edits prepared on copies |
| --- | --- |
| `rebuild64/CMakeLists.txt` | After SFMiddleWare64 actor sources, disable isolated link check for the parent project, `add_subdirectory(visual_dev)`, link `dfvisual`. |
| `native/middleware/mw_world.hpp` | Include visual interface and expose `visuals()` accessor. |
| `native/middleware/mw_world.cpp` | Own VisualSystem and VisualRenderer beside existing actor services; register/forget visual state; include static equipment in actor draw list; call visual advance for animated actors, then tick after all poses; forward view/projection; retain current actor-summary logic. |
| `native/middleware/mw_engine.cpp` | Bind host callbacks for Java posting, engine pose/visibility, physics attachment bridge and placement publication; dispatch owned visual IDs before existing switch. Existing animation/event/light/camera/physics families retain their routes unless explicitly listed in VisualSystem::handles. |
| `native/middleware/mw_physics.cpp` | Include attachment bridge, mix AttachmentPhysics into NativePhysics, own AttachmentPhysicsState, forward attach/follow hooks, erase saved state on actual unlink. No public shared physics header is changed. |
| `native/middleware/mw_engine.hpp` | Unchanged copy to preserve header identity in copied engine compilation. |

The `dfvisual_icheck` OBJECT target compiles engine, world **and physics** copies. It does not build shared binaries or configure the copied main CMake project. Native source files, generated proxy headers, middleware headers, UI includes and D3DX headers are read-only inputs.

## Interfaces and sequencing

- `VisualSystem::dispatch` parses generated proxy records and posts correct response families.
- `advanceActor(guid, now, delta, automatic)` combines clock-driven tracks with distance timer ownership. Distance-owned tracks are temporarily excluded from ordinary wall-clock advancement, then seeked with their original playback/direction and the averaged movement increment. Pose publication is refreshed afterward.
- `tick(now)` advances eyes, writes relation/object eye rotations, resolves attachment chains after animation and publishes follower engine/physics transforms. Rendering consumes those same transforms. This is no longer a render-only illusion while the simulated body stays behind.
- `Host::attachmentPhysics(follower, attach, allowCollision)` cross-casts the existing PhysicsWorld to the optional AttachmentPhysics interface. The proposed NativePhysics copy implements it. Without that bridge, dynamics attachments still fail explicitly; non-dynamics equipment may attach.
- The bridge saves the actual controller pointer/record identities and original collision flag. It detaches the controller and optionally suppresses collision. Removal restores the current surviving original controller, preserving parameters; deletion while detached does not resurrect a controller. Actual object unlink discards the snapshot.
- `Host::attachmentPlacement` updates simulated fixed position/quaternion and uses existing engine move mode setAbsolute (no teleport reset) to publish the same pose. It does not recreate engine objects or overwrite object registry state.
- Generic 0x14c relations follow their original path without detaching controllers. Collider 0x3b2 and bone 0x8f relations use bridge suspension.
- All callbacks/state mutations run on the existing engine/render thread. No new worker thread or gameplay/AI policy is introduced.

## Read before applying

The coverage table in IMPL.md includes every request and declared field, including missing neighbouring systems. Some transport replies deliberately return -1 because the operation solver remains missing. Do not mistake them for implemented parking/ground/road/bounds/occlusion.

Retired object lookup, physics broad-phase/frame ordering, late controller attach edits during an active relation and non-uniform collision scale remain parity work. Uniform visual scale/part visibility exist, but collision scale/spatial reinsertion is incomplete. Whole-mesh controller rebuild, strict pre-priority aim override placement, root multi-part shader-info layout, shared shadows/device reset and animation-audio controllers also remain incomplete.

No tests, client or runtime comparison was run. Later authorised verification must cover equipped ork idle/walk/aim, eye modes/trigger, metre scale and matching visual/physics follower positions, collision flags, controller restoration/deletion, material fades/tints/damage overlay and typed error replies. No runtime parity or playable-client claim is made by this compile-only package.
