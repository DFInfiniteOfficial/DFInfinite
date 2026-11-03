# DF64 Unity scene-mirror protocol, v1 (2026-10-26; v1.1 parts, v1.2 UI overlay, v1.3 effects, v1.4 first-person layer)

The x64 client (rebuild64) keeps all game logic, networking, physics, streaming and animation.
When `DF64_UNITY_MIRROR=1`, it also writes the dynamic scene state to shared memory every rendered frame. A Unity player
(64bit\UnityClient\Project, a copy of the DFUnityWorld scenes) reads it and draws the scene.
The static world (terrain, trees, buildings, props) is already in the Unity scenes, so it is never sent.

## Coordinates
Darkfall world == Unity world (from DFUnityWorld export.py): Y up, X/Z ground, metres, left-handed. Positions are sent as
absolute world doubles. Rotations are quaternions in Unity xyzw order, using the same Darkfall row-vector -> quaternion
conversion as `64bit\UnityClient\World\Tools\export.py` (rotation p' = p*M).

## Shared memory
- Name: `Local\DF64UnityMirror_v1`, size 16 MiB (16777216 bytes), created by the client (CreateFileMappingW, pagefile-backed).
  Unity opens it read-only (OpenFileMapping); if it does not exist yet, retry every 0.5 s.
- Little-endian, all structs packed (`#pragma pack(push,1)` / `[StructLayout(LayoutKind.Sequential, Pack=1)]`).
- Seqlock: the writer increments `seq` (to odd) before writing and again (to even) after, with full memory barriers.
  The reader copies the block, accepts it only if `seq` was even and unchanged before and after the copy; otherwise it keeps
  the previous frame.

## Header (offset 0, 512 bytes)
| off | type | field |
|---|---|---|
| 0 | u32 | magic = 0x34364644 ("DF64") |
| 4 | u32 | version = 1 |
| 8 | u32 | headerBytes = 512 |
| 12 | u32 | totalBytes = 16777216 |
| 16 | u64 | seq (seqlock, see above) |
| 24 | u64 | frameIndex (renderer frame counter) |
| 32 | f64 | gameTimeSeconds (client QPC clock) |
| 40 | u64 | hostHwnd (the game window HWND; Unity may be parented to it) |
| 48 | u32 | viewportWidth |
| 52 | u32 | viewportHeight |
| 56 | u32 | flags (bit0 = in world/scene loaded, bit1 = first-person VIEW (v1.4 meaning, see "## v1.4 first-person layer"), bit2 = UI image shared (v1.2), bit3 = client is shutting down, bit4 = mirror-only: the client draws no world (v1.2)) |
| 60 | u32 | reserved0 |
| 64 | f64[3] | cameraPosition (world) |
| 88 | f32[4] | cameraRotation (quaternion xyzw, Unity convention: camera looks along local +Z, +Y up) |
| 104 | f32 | verticalFovDegrees |
| 108 | f32 | nearPlane |
| 112 | f32 | farPlane |
| 116 | f32 | timeOfDayHours (0..24, from the game's environment clock) |
| 120 | f32[3] | sunDirection (world, unit vector pointing FROM the sun towards the world) |
| 132 | f32[3] | sunColor (linear RGB, as the game's environment computed it) |
| 144 | f32[3] | ambientColor (linear RGB) |
| 156 | f32[3] | fogColor (linear RGB) |
| 168 | f32 | fogStart |
| 172 | f32 | fogEnd |
| 176 | f32 | rainIntensity (0..1, from live rain boxes / test weather) |
| 180 | f32 | snowIntensity (0..1) |
| 184 | f32 | stormIntensity (0..1) |
| 188 | f32 | cloudCover (0..1, if known; else -1) |
| 192 | f64[3] | playerPosition (the local character root, world) |
| 216 | u32 | actorCount |
| 220 | u32 | actorTableOffset (bytes from start of block) |
| 224 | u32 | boneDataOffset |
| 228 | u32 | boneDataBytesUsed |
| 232 | u32 | eventCount (v1.3: bytes used by the effects block, 0 = none this frame; see "## v1.3 effects") |
| 236 | u32 | eventTableOffset (v1.3: 12 MiB = 12582912 when an effects block is written, else 0) |
| 240 | u32 | partCount (v1.1, see "## v1.1 parts"; 0 in a v1.0 block) |
| 244 | u32 | partTableOffset (v1.1: 14 MiB = 14680064) |
| 248 | u32 | partBytes (v1.1: 512) |
| 252 | u32 | minorVersion (v1.4: 4; v1.3: 3; v1.2: 2; v1.1: 1; 0 = v1.0 writer) |
| 256 | u32 | uiMode (v1.2: 0 = no UI shared, 1 = shared D3D11 texture, 2 = CPU block; see "## v1.2 UI overlay") |
| 260 | u32 | uiWidth |
| 264 | u32 | uiHeight |
| 268 | u32 | uiFormat (87 = DXGI_FORMAT_B8G8R8A8_UNORM) |
| 272 | u64 | uiFrameIndex (+1 per published UI image; 0 = none yet) |
| 280 | u32 | uiAlphaMode (1 = premultiplied) |
| 284 | u32 | uiFlags (bit0 = mirror-only, bit1 = keyed mutex on the shared texture) |
| 288 | u32 | uiPitch (CPU block row bytes = width*4; 0 in mode 1) |
| 292 | u32 | uiProcessId (client PID) |
| 296 | char[64] | uiName (UTF-8: shared texture name in mode 1, CPU block mapping name in mode 2) |
| 360 | f32 | cameraLayerNear (v1.4: 0.01 when camera-layer actors exist this frame, else 0) |
| 364 | u32 | cameraLayerActors (v1.4: actor entries with reserved bit0) |
| 368 | u32 | viewFlags (v1.4: bit0 first-person controller active, bit1 a visible camera-layer actor within 16 m of the eye) |
| 372..467 | | v1.5 fields (see "## v1.5"), 468..479 round 2 planets, 480..503 v1.6 modern ocean (see "## v1.6 modern ocean"), 504..511 v1.7 material shader table (see "## v1.7 material shaders") |

## Actor table (actorCount entries of 192 bytes, at actorTableOffset, default 4096)
| off | type | field |
|---|---|---|
| 0 | u64 | actorId (stable for the actor's lifetime) |
| 8 | u32 | kind (0 = unknown, 1 = local player, 2 = other player, 3 = NPC/monster, 4 = mount, 5 = ship, 6 = item/projectile) |
| 12 | u32 | flags (bit0 visible, bit1 skinned, bit2 dead) |
| 16 | f64[3] | position (world, interpolated render position) |
| 40 | f32[4] | rotation (xyzw) |
| 56 | f32[3] | scale |
| 68 | u32 | boneCount (0 if not skinned) |
| 72 | u32 | boneOffset (bytes from start of block, inside bone data) |
| 76 | u32 | reserved |
| 80 | char[112] | modelName (UTF-8, zero-terminated: the .sfm/visual name the client draws for this actor's body, e.g. the race body mesh) |

## Bone data (at boneDataOffset, default 1 MiB)
Per skinned actor, boneCount entries of 40 bytes: f32[3] local position, f32[4] local rotation xyzw, f32[3] local scale,
in the client's own bone order for that model (the same order as the .sfm skeleton). Model-space matrices can be derived by
the reader from the skeleton hierarchy it imported.

## Versioning
Readers must check magic + version. New fields only go into reserved space or new tables; v2 adds events and the UI texture
(a shared D3D11 texture handle in reserved header space). Minor versions keep `version = 1` and every v1 offset; they are
announced by `minorVersion` (header 252). v1.1 = the parts table below. A v1.0 reader ignores it (only cost: attached
objects keep appearing as kind-6 items, as before). v1.2 = the UI overlay fields (header 256..359, all zero when no UI
is shared, so a v1.1 reader is unaffected) and header flag bit4. v1.3 = the effects block (12..14 MiB, announced by
eventCount/eventTableOffset; bone data now ends at 12 MiB = max 288,358 bones). Sounds are still not written.

## v1.1 parts (2026-10-26)
What each actor is drawn with this frame: the client's per-actor mesh part list (VisualSystem `VisualObject::parts`, after
paperdoll mesh swaps 0x1c / ModifyMesh, part visibility, texture modifies) plus every UNSKINNED object attached to it
(VisualSystem attachments 0x8f to a bone, 0x14c / 0x3b2 object-to-object: hair, beards, helmets, shoulder pads, girdles,
weapons, shields, ...), folded into its parent.

Table: `partCount` entries of 512 bytes at `partTableOffset` (14 MiB; the last 2 MiB of the block, max 4096 parts). Bone
data now ends at 14 MiB (max 340,787 bones; the old 16 MiB capacity was never reached). Entries are grouped by owner in
actor order. Overflow is dropped.

| off | type | field |
|---|---|---|
| 0 | u64 | actorId (owner; = actor[actorIndex].actorId) |
| 8 | u64 | sourceObjectId (0 = the owner's own mesh part; else the attached object's client GUID, also present in the actor table) |
| 16 | u32 | actorIndex (owner's index in this frame's actor table) |
| 20 | u32 | flags: bit0 visible (part visible and object visible), bit1 skinned (an .sfam drawn on the OWNER's skeleton, same bone order), bit2 attached object, bit3 attached to a bone (attachBone >= 0) |
| 24 | i32 | attachBone: owner bone index (client skeleton order) the part follows; -1 = relative to the owner's root object |
| 28 | u32 | partIndex (index in the object's part list; the slot paperdoll SUBSET swaps target: 0 head, 1 torso, 2 arms, 3 legs for races) |
| 32 | f32[3] | localPosition |
| 44 | f32[4] | localRotation (xyzw) |
| 60 | f32[3] | localScale |
| 72 | u32 | textureCount (0..4) |
| 76 | u32 | materialCount (materials of the mesh) |
| 80 | char[112] | meshName: the mesh resource path the client loaded, e.g. `mesh/sfa/hum_m_torso02.sfam`, `mesh/hum_m_hair_01.sfm` |
| 192 | 4 x {u32 materialIndex; char[60] name} | texture overrides: the EFFECTIVE texture of that mesh material where it differs from the mesh's own first texture name (renderer order: mesh material texture, part override (item xml DefaultTextures / 0xa4 on the visual), actor override (0xa4 ModifyShaderTexture)). Names as authored (`dds\k1_hum_m_arm.dds`, `hum_m_hair_02a.tga`): resolve like the client, texture/dds/<stem>.dds |
| 448 | char[64] | shaderName: effective shader of material 0 (global shader if enabled), e.g. `shaderhair.xml` (alpha-cut hint) |

Local TRS: relative to the transform the reader rebuilds for the owner - `bones[attachBone]` (whose world matrix includes
the actor's 0.0254 container scale) or the owner's root object (actor position/rotation/scale). It is computed as
`partWorld * inverse(reference)` from the renderer's own matrices, so for a metre-authored rigid mesh on a bone the local
scale is about 1/0.0254 = 39.37 and the translation is in inches. Skinned own parts: identity (bind to the owner skeleton).
Unskinned actors (items) send their own rigid parts with identity local (attachBone -1). Attached objects that are
themselves skinned (own skeleton) are NOT folded: they stay ordinary actors with their own bones.
Actor table (v1.1): an attached object folded into its parent keeps its kind-6 actor entry (world transform as in v1.0)
but sets reserved (offset 76) bit1 = "drawn through the parent's parts"; v1.1 readers skip it as an actor.

Reader rules (Unity): when an actor has own skinned parts, those REPLACE the imported prefab's default body parts (the
table is the complete list, incl. armour swaps); with no parts (v1.0 writer) keep the prefab body. A texture without an
override uses the prefab's material of the same body part (race default skin) or the mesh's own texture.

Native: `GameWorld::Impl::mirrorPublish` (mw_world.cpp) after the actor pass: per mirrored actor `VisualSystem::object`
parts, mesh path via `VisualSystem::meshName` (VisualSystem / ActorSpawner mesh caches, cached per mesh pointer),
attachments via `VisualSystem::attachmentLink` (parent + bone, -1 for object-to-object), textures as the DX11 actor
renderer resolves them. `dfunity_mirror_tests --serve` publishes hum_m (actor 0) with banded armour (torso02 swap + k1
textures), hair (hum_m_hair_01.sfm on hum_fHead, AttachPoint_Hair) and a sword (waw_sword001.sfm on hum_fRArmPalm,
AttachPoint_Weapon), header flags = in world only (third person, so the dressed local player is drawn); `mirror_dump` prints the parts.
Overcast lighting (MirrorEnvironment, 2026-10-26): overcast = smoothstep over max(cloud, storm) from 0.3 to 0.85 fades the sun's shadow strength to 0 (Soft shadows, then none), scales sun intensity down to 0.35x and lifts daylight ambient up to 1.3x, so storms no longer cast hard sun shadows on the grass.

Unity: `Runtime\MirrorPartSet` (per actor, cache per part key = sourceObjectId + partIndex, rebuilt only when mesh /
textures / bone change; skinned parts = SkinnedMeshRenderer bound to MirrorSkeletonDriver.bones; rigid parts parented to
the bone with the mirrored local TRS), `Runtime\MirrorPartLibrary` (Resources/DFMirrorParts: mesh key = lower-case file
name incl. extension; texture key = lower-case stem; unknown names are appended to Tools\out\missing_parts.txt).
Item actors (kind 6) whose parts are in the library draw their real mesh instead of the cube.
Conversion (on demand by name): `Tools\convert_actors.py --parts NAME...` (meshes or xml/waw items),
`--parts-standard` (every race paperdoll body/armour .sfam, hair/beard/helmet attachments, xml/waw weapons + shields and
every texture the race paperdolls reference: 1054 parts, 608 textures), `--parts-missing Tools\out\missing_parts.txt`,
`--outfits` (test outfits per race from paperdoll + xml-files/gamelogicinfo/attachpoints.xml -> out\outfits.json);
then Unity batch `-executeMethod DFCharacterImport.ImportParts` (or `PartsAll` = import + `TestParts` captures + the
environment test). .sfm (SFME v1) = rigid: generic vertex declaration (pos/normal/uv by usage), triangles per material
from the material's attribute range (props @56: attribute, firstFace, faceCount, firstVertex, vertexCount), metres.

## Unity notes (reader side, 2026-10-26)
Implementation: `Project\Assets\DFMirror\Runtime` (Assembly-CSharp, no unsafe code).
- `MirrorSharedMemory` opens the mapping with `OpenFileMappingW(FILE_MAP_READ)` + `MapViewOfFile` (P/Invoke, not
  System.IO.MemoryMappedFiles), retries every 0.5 s, and takes a seqlock snapshot: read seq (must be even), copy header +
  `actorCount*192` bytes at `actorTableOffset` + `boneDataBytesUsed` bytes at `boneDataOffset`, barrier, re-read seq. Torn
  frames are retried up to 4 times per Unity frame, otherwise the previous frame is kept. A frame whose `frameIndex` did
  not change is not re-applied. Blocks with a wrong magic/version or offsets outside 16 MiB are rejected.
- Bone lookup: actor bone i is at `boneOffset + i*40` (absolute block offset), so it must lie inside
  `[boneDataOffset, boneDataOffset + boneDataBytesUsed)`.
- Camera: position/rotation/vertical FOV/near/far applied verbatim (`-dfMirrorMinFar` can raise far). Floating origin:
  in World.unity the DFWorldStreamer's worldShift is subtracted; in fixed scenes the scene is shifted in 1024 m steps once
  the camera is > 8192 m from the Unity origin. The native side always sends absolute Darkfall world coordinates.
- Environment: the directional light looks along `sunDirection`; below the horizon it becomes a moon opposite the sun.
  `sunColor` is used for hue (normalised) and its max component (clamped 0..1.5) scales intensity; `ambientColor` tints the
  sky; fog is linear `fogStart..fogEnd` with `fogColor` when `fogEnd > fogStart`, else the scene's exponential fog is kept.
  Colours are Darkfall's raw gamma-space values (see Native notes) and are used directly as Unity (sRGB) colours, clamped.
  Rain/snow/storm are smoothed on the Unity side (2.5 s). cloudCover is remapped so the JAR default 0.62 = clear. Rain (max(rain, storm)) and snow scale the
  emission of Gaia's PW_VFX_Rain / PW_VFX_Snow, which follow the camera. cloudCover (or storm/rain) dims the sun.
  If `sunDirection` is all zero, the reader derives the sun from `timeOfDayHours`.
- Lifetime: the player quits when flags bit3 (shutting down) is set or `hostHwnd` stops being a window (`-dfMirrorStayOpen`
  disables this).
- Actors: pooled per `actorId`; unseen ids are released. Placeholder capsules (1.8 m, feet at `position`, +Z nose) coloured
  by kind; local player hidden when header flag bit1 (first person) is set. `MirrorActors.ModelResolver` /
  `IMirrorActorVisual` / `MirrorSkeletonDriver` are the hooks for real skinned models.

### Stage 2: skinned characters (2026-10-26)
Pipeline (re-runnable, read-only on game data):
1. `Tools\convert_actors.py [model ...]` (Python 3 + numpy + Pillow; no args = 12 player races + common monsters;
   `Tools\out\all_models.txt` = every actor definition, 406/408 convert) reads `dfdata\xml\animations\<model>.xml`
   (RenderInformation/FileName/Normal/Meshes = the .sfam parts), each `mesh\sfa\*.sfam` (SFAM v1, layout as in
   rebuild64 static_mesh.cpp: stride 48, pos f3 @0, blend weight @12 (only [0] used, 2nd = 1-w), palette slots ubyte4 @24,
   normal @28, uv @40; skin subsets map palette slot -> skeleton bone per vertex range; 100-byte reference bones) and writes
   `Tools\out\characters\<model>.json` + PNG textures in `Assets\DFMirror\Characters\_Textures`. All parts of a definition
   must share the same skeleton (checked by name + parent). Coordinates unchanged (Darkfall == Unity), winding kept, uv v->1-v.
   Textures: player races get the default body textures of the paperdoll item whose ResourceName == the definition's
   ResourceType (`xml-files\common\paperdoll`, e.g. `r_Alfar Female`, per mesh file + MaterialID) because their .sfam only
   carries `texture_of_doom_*` placeholders; everything else uses the .sfam's own names (`texture\dds\<base>.dds`).
   Failures: `dire_zombie` (more than 2 influences), `svartdvergis_general` (missing .sfam).
2. Unity batch `-executeMethod DFCharacterImport.ImportAll` (or `ImportAndTest` / `ImportTestWorld`) builds per model
   `Assets\DFMirror\Characters\<model>\<model>.prefab` + part meshes, URP Lit materials in `Characters\_Materials`
   (hair/beard shaders -> alpha clip 0.5, two-sided), and `Resources\DFMirrorCharacters.asset` (MirrorCharacterLibrary).
3. Runtime: `MirrorActors` uses `MirrorCharacterLibrary.Resolve` when `ModelResolver` is not set (actor kind 6 = items
   always keep the cube); lookup by `ModelBaseName` (case-insensitive, `orc_` -> `ork_` alias); unknown -> capsule.
   `MirrorSkeletonDriver` (prefab root) applies the bone TRS each frame.

Prefab / bone conventions ASSUMED (check these first in the live test):
- Prefab root = the actor object. MirrorActors sets its position/rotation from the actor entry and localScale = actor
  scale (must already contain 0.0254 for skinned actors). Everything under the root is in INCHES; no extra import scale.
- bones[i] = skeleton bone i of the first .sfam part (client order). bones[0] is a direct child of the root; others are
  children of their parent bone. Bone i's mirrored local TRS is written verbatim to bones[i].localPosition/Rotation/Scale
  (bone 0 = model-space root pose relative to the actor object; quaternion used as-is, normalised).
- Reference / bind pose = child bones: authored .sfm quaternion verbatim; bone 0: INVERSE of the authored quaternion
  (same as rebuild64 actor_reference_pose.hpp). Verified offline (scratch check, median distance from each joint to the
  nearest vertex mainly skinned to it): authored-verbatim + inverse root = 1.8-2.6 in (goblin_fighter, wolf, hum_m,
  alfar_f; horse 5.5), conjugated child quaternions 3.6-30 in, non-inverted root on goblin/wolf 16-25 in. So the D3DX
  quaternion == Unity quaternion claim holds for bones too and the root really is inverted.
- Facing: with an IDENTITY actor rotation every model (races and monsters) faces -Z (the root's ~180 deg Y rotation for
  races, inverse(-90 deg Y) for goblins). The capsule placeholder uses +Z. The client's own actor matrix is mirrored as-is,
  so no correction is applied; if characters walk backwards live, the actor rotation (not the bones) is the suspect.
- Safety: if the client sends a boneCount different from the prefab's bone count (e.g. `dfunity_mirror_tests --serve`
  sends 3 dummy bones for hum_m), the driver keeps the reference pose and warns once; NaN / zero quaternions are skipped;
  a zero bone scale is treated as 1. Actors without the skinned flag keep the last pose.
- Bounds: SkinnedMeshRenderer localBounds in root-bone space, mesh AABB expanded by 60 % of its largest side
  (updateWhenOffscreen off). Very wide animation could still be culled early.
Not done yet: hair / beards / helmets attached via paperdoll ATTACHED_MESHITEM (waw\*.xml static meshes on attach
points - races are bald), equipment texture/part swaps (client does not send them yet: a v2 field for per-part texture
overrides or the paperdoll item ids would be needed), first-person hands (skipped by design), LODs, normal maps.

Headless verification (`DFCharacterImport.Test`, fake writer `MirrorFakeWriter.characters` = reference pose published
like the client, actor scale 0.0254, optional procedural swing of *Arm1/*Leg1 about local X): screenshots
`Screenshots\mirror_c01..c09_*.png` (race line-up at yaw 0/180/90, swing, monster groups, close-ups) plus geometric checks
of the CPU-skinned mesh per actor (height, feet vs terrain, centre offset). Result 2026-10-26: 0 failures; races 1.56-2.16 m
(dwarf_f 1.56 .. mahirim_m 2.16), feet within 1 cm of the terrain in bind pose (<= 5 cm with the swing), goblins 1.3 m,
ogre 2.6 m, minotaur 3.0 m, horse 2.5 m. Library: 407 models (all 12 races + 395 monsters / NPC bodies).
Import gotcha: re-importing over an existing Mesh asset with EditorUtility.CopySerialized left it EMPTY (invisible
characters); the importer now deletes and recreates mesh assets.

### Horizon fog dome (white tree blotches in fog)
Cause: URP never fogs the skybox, so with dense linear fog (storm: fogEnd 800 m, far 4000 m) the distant trees /
terrain were fully fog-coloured (bright) in front of a dimmed, unfogged sky. Fix: `Shaders\FogDome.shader` +
`Resources\DFMirrorFogDome.mat`; MirrorEnvironment keeps a camera-centred inside-out sphere at 0.92*far (transparent
queue 2600, depth-tested, so only sky pixels are covered) whose colour is the fog colour and whose alpha fades from the
horizon up to sin(elev) = lerp(0.04, 0.5, k^2), k = how far fully-fogged distance is inside the far plane
(0 at >= 1.2*far, 1 at <= 0.2*far). Off with `horizonFog = false`.

### What the native writer should do
1. Create the mapping before the Unity player starts (or at least before the first frame); Unity retries anyway.
2. Write `hostHwnd` = the game window, and set flags bit3 on shutdown before unmapping.
3. Launch the player as a child window:
   `DFMirror.exe -parentHWND <game hwnd decimal> delayed -screen-width <w> -screen-height <h> -window-mode windowed`
   (`delayed` = Unity waits for the host to show it). The Unity window is then sized by the host (MoveWindow on the child).
4. `sunDirection` as unit vector from the light towards the world (as implemented). Header-only frames with flags bit0
   clear (load screen) keep the Unity camera where it was and remove all actors; first-person-layer actors (offset 76
   bit0) are drawn by the layer camera (v1.4; before 2026-10-26 they were skipped and the hands were missing in mirror-only). Actor `modelName` is mapped on its base name (hum_m, alfar_f, ...).
5. Per-frame cost on the Unity side is one copy of 512 + 192*actors + bone bytes; keep `boneDataBytesUsed` tight.

### Stage 3 (UI overlay) design notes (written before the implementation; what was built: "## v1.2 UI overlay")
- The game keeps drawing its UI with its own renderer into an offscreen BGRA8 D3D11 texture created with
  `D3D11_RESOURCE_MISC_SHARED_NTHANDLE | D3D11_RESOURCE_MISC_SHARED_KEYEDMUTEX`; header reserved space gets
  `uiSharedHandle (u64 NT handle, duplicated into the Unity process via DuplicateHandle with the Unity PID, or a named handle
  via IDXGIResource1::CreateSharedHandle with a name like Local\DF64UnityMirrorUI_v1)`, `uiWidth`, `uiHeight`, `uiFrame`.
- Unity side: a tiny native plugin (C++ DLL, IUnityGraphicsD3D11) opens it with `ID3D11Device1::OpenSharedResourceByName`,
  wraps it with `Texture2D.CreateExternalTexture`, acquires/releases the keyed mutex around the copy, and a URP full-screen
  pass (or a screen-space overlay RawImage) composites it premultiplied-alpha over the frame after post-processing.
- Input stays with the game window; the Unity child window must be made click-through (WS_EX_TRANSPARENT is not enough for
  child windows - the host should forward input or the child should be WS_DISABLED). Recommended: create the child
  disabled so all mouse/keyboard input goes to the game.

## Native notes
Writer: `rebuild64/native/middleware/unity_mirror.hpp/.cpp` (struct layout + `static_assert` on every offset above), filled by
`GameWorld::Impl::mirrorPublish` (`mw_world.cpp`) once per world frame on BOTH backends (D3D9 `frame()` and `frameDx11()`),
after the actor + first-person passes and before post/UI, on the render thread (no extra thread). Without
`DF64_UNITY_MIRROR=1` (exactly "1") nothing is created. Test/fake writer: `dfunity_mirror_tests.exe --serve <seconds>`;
reader/inspector: `mirror_dump.exe [actors] [--wait s] [--name mapping]`.

Header:
- `seq`: the writer stamps the header once at open (seq ends even) and every frame. Load screen (no scene camera):
  header-only frame with `flags=0` (actor table of the last world frame is left in place, ignore it when bit0 is clear).
  Client shutdown: header-only frame with `flags=8` (rest of the last header unchanged).
- `gameTimeSeconds` = the render clock `totalTime` passed to `GameWorld::frame` (DF64_FREEZE_FRAME freezes it).
- `viewportWidth/Height` = the configured back-buffer size (the window may be scaled on Present).
- `cameraRotation`: the scene camera quaternion as-is (normalized). D3DX quaternions equal Unity quaternions under the
  export.py convention (mat_to_quat(RotationQuaternion(q)) == q, verified in the unit test). Camera looks along +Z.
- `verticalFovDegrees` = SceneCamera fov (vertical, D3DXMatrixPerspectiveFovLH) in degrees. `farPlane` on DX11 includes the
  DF64_VIEW_DISTANCE multiplier (the far plane actually used).
- `timeOfDayHours`: DERIVED, not the Java environment clock (that clock lives in the JAR; the native side only receives the
  resulting registry objects). Hours = 6 + 12/pi * atan2(-sunDir.y, -sunDir.x) (the sun orbits in the X/Y plane and rises at
  +X): 6 = sunrise at +X, 12 = overhead, 18 = sunset, 0 = nadir. -1 when no planet is registered yet. NOTE (from
  mod_gaia_sky): Darkfall's lighting timeline and its sun orbit are not in step, so use the colours for mood and this only
  for the sun position.
  HDRP pass 6 (2026-10-30): that derivation is WRONG as a clock - it uses the strongest light (the blue moon from 00:00 to 04:48)
  on an assumed symmetric orbit; Darkfall's orbit runs the night half in 00:00..04:48 and the day half in 04:48..24:00
  (environment_driver.hpp celestialTick), so at midnight the moon and the sun sit on the western horizon and it read 18.00.
  The writer now sends the GAME CLOCK: `um::darkfallHourFromSun(sun planet dirToPlanet)` (the inverse of the orbit phase);
  DF64_UNITY_MIRROR_HOUR still wins. Readers take the hour from the sun planet themselves (MirrorLighting.HourFromSunDir), so
  older writers give the same clock.
- `sunDirection` = REEnvPlanetaryLightDir1 (strongest planet slot; normally the sun, at night it can be a moon), unit,
  pointing from the light towards the world; default (0,-1,0).
- `sunColor` = REEnvPlanetaryLightColor1 rgb, `ambientColor` = REEnvAtmosphereAmbient rgb, `fogColor` = REEnvStandardFogColor
  rgb. These are the raw shader constants of the frame's lighting snapshot (with DX11 Gaia sky/weather enabled: the
  patched values the world is lit with). They are Darkfall's authored (gamma-space) values, NOT converted to linear; may
  exceed 1.
- `fogStart/fogEnd` = REEnvStandardFogParams x/y (world metres). With DF64_FOG=0 on DX11 the world draws without fog but
  these still carry the server values.
- `rain/snow/stormIntensity`: from the live 0x233 rain/snow render boxes (server weather and DF64_TEST_WEATHER both create
  them), using mod_gaia_weather's inverse laws: rain amount=(rays-100)/400 (texture sfx_rain_drip_04), snow
  amount=(perLine-2)/18 (sfx_snow_flake_01); a live box gives 0.2+0.8*amount, none gives 0. storm = smoothstep(.6,.85,rain
  amount) (the server has no storm flag). Unsmoothed: the value jumps when a box appears/disappears - smooth on the Unity side.
  Acid-rain spell boxes are ignored.
- `cloudCover` = REEnvCloudCover when an atmosphere object is registered (server areas usually leave it at the JAR default
  0.62), else -1.
- `playerPosition`: drawn position of the local character = target of the active camera's newest active sphere / mount /
  first-person controller (`CameraManager::activeTarget`). When that object is not drawn this frame (or no such controller):
  the camera position. On a mount the controller target is the mount.

Actors (one entry per object the renderer draws this frame: the world list, then the first-person camera-layer list):
- `actorId` = the client object GUID (stable for the object's lifetime; reused GUIDs are new objects).
- `kind`: 1 = the camera target above; skinned definitions named `alfar_* dwarf_* hum_* mahirim_* mirdain_* ork_*/orc_*`
  = 2 (player races; NPC guards that use player race bodies also land here); `horse*` = 4; other skinned = 3; unskinned
  (weapons, shields, items, projectiles, static assembled objects, ships) = 6. 5 (ship) is never written yet.
- `flags`: bit0 = the visual system's visible (includes hidden parents), bit1 = bone data present, bit2 (dead) never set
  yet (death state is Java-side).
- `position/rotation/scale`: decomposed from the renderer's final object matrix (VisualSystem::world: placement, interpolated
  render pose, attachments to bones/objects, object scale), so attached weapons/armour come out in world space.
  For skinned actors `scale` INCLUDES the SFAnimationContainer factor 0.0254 (meshes and bone translations are authored in
  inches): object world = Scale(scale) * R(rotation) * T(position), bones are children of that. Unskinned meshes are metres.
  Position precision is float (the engine uses 16.16 fixed point internally).
- `reserved` (offset 76) NATIVE EXTENSION: bit0 = the actor is drawn in the first-person camera layer (hands / first-person
  body: depth cleared, near 0.01). 0 otherwise.
- `modelName` = the actor definition key the client uses for the object, e.g. `xml/animations/hum_m.xml`,
  `xml/animations/alfar_f.xml`, `xml/animations/goblin_fighter.xml`, `xml/animations/fp_hands.xml` (first-person hands);
  for items the item's definition key. A definition lists several .sfam mesh parts (e.g. alfar_f: mesh/sfa/alfar_f_head,
  _torso, _arms, _legs .sfam) sharing ONE skeleton; equipment swaps change parts, not the skeleton. Map the key's base
  name (without folder and .xml) to the imported prefab.

Bones:
- Order = the skeleton (ReferenceBone) order of the actor's first mesh part (`mesh.bones[i]`, bone id == index, parent
  index in the same table, bone 0 = root). Identical for every part of that actor.
- Each entry = the bone's LOCAL transform relative to its parent: local_i = pose_i * inverse(pose_parent) in row-vector
  form (pose = the animated model-space bone matrices the skinning palette uses, after track mixing and animation
  overrides); bone 0 = its model-space pose (relative to the actor object, before the 0.0254 container scale).
  Rotation via export.py's mat_to_quat. Model space = local_i * ... * local_0, then * actor matrix.
- Note: the engine builds bone 0 with the INVERSE of its authored quaternion (SF3DEngine 10326c90), so bone 0's mirrored
  rotation differs from the .sfm reference quaternion; the matrices are what the client actually skins with. Units: inches.
- Bone data capacity 288,358 bones (v1.3: bone data ends at the effects block, 12 MiB; v1.1: 340,787; v1.0: 393,216); actor table 5,440 entries; overflow is dropped.

Effects: see "## v1.3 effects" (eventCount = effects bytes, eventTableOffset = 12 MiB). The UI image: see "## v1.2 UI overlay".

DF64_UNITY_PLAYER=<exe> (only with DF64_UNITY_MIRROR=1): started once the GameWorld (game window) exists as
`"<exe>" -parentHWND <hwnd> delayed -screen-width W -screen-height H` (W/H = back buffer), working directory = the exe's
folder, SW_SHOWNOACTIVATE, inside a kill-on-close job object; terminated in ~GameWorld after the shutdown frame (and by
the job if the client dies).

## v1.2 UI overlay (2026-10-26)
`DF64_UNITY_MIRROR_ONLY=1` (only together with `DF64_UNITY_MIRROR=1`, and only on `DF64_RENDER_BACKEND=dx11`): the client
keeps all simulation, streaming, animation, attachments, picking/physics and the mirror publish, but submits no world GPU
draws (sky, prepare/shadow pass, terrain, props/water/grass, blood splats, actors, spherical lights, first person, post).
Tracers and particles still run (their simulation lives in the draw loop) into the offscreen UI target, which is then
cleared again before the UI. The UI (ui11, the same 2D layer) is drawn into an offscreen BGRA8 target cleared to (0,0,0,0)
and shared with Unity. Loading-screen frames (overlayFrame) share their UI the same way. The swapchain still presents (the
UI on black, copied from the UI target, so FrameProbe captures still work); the Unity child window covers it.
On D3D9 (the default backend) the switch is ignored with a warning (the D3D9 back buffer has no alpha and the D3D9 UI
blends alpha as SRCALPHA/INVSRCALPHA); the world is drawn as usual. Without the env vars nothing changes (no target, no
texture, the ui11 default blend state, the frame code path identical).

Image: B8G8R8A8_UNORM, rows top-down, PREMULTIPLIED alpha, gamma-space colour (the classic UI's own bytes). The ui11 sprite
blend stays SRC_ALPHA/INV_SRC_ALPHA for colour; only in mirror-only the alpha channel blends ONE/INV_SRC_ALPHA
(`ui11::createDX11Backend(..., premultipliedTarget=true)`), so the target holds rgb = what the classic client shows over
black and a = coverage (1 - prod(1 - a_i)). Opaque pixels are exactly the classic bytes.

Sharing (uiMode, header 256; chosen once, on the first mirror-only frame):
- 1 = shared D3D11 texture (default): `CreateTexture2D(BGRA8, RENDER_TARGET|SHADER_RESOURCE, SHARED_NTHANDLE|SHARED_KEYEDMUTEX)`,
  `IDXGIResource1::CreateSharedHandle(READ|WRITE, name)`, name `Local\DF64UnityMirrorUITex_v1_<client pid>` (in uiName).
  Per UI image the client copies its private UI target into it under the keyed mutex: `AcquireSync(0, 4 ms)` ->
  CopyResource -> `ReleaseSync(0)`; a busy mutex skips that image (uiFrameIndex not advanced). Unity must run on D3D11 on
  the same adapter.
- 2 = CPU block (fallback: `DF64_UNITY_MIRROR_UI=cpu`, or automatically when the shared texture cannot be created):
  staging copy + Map (a GPU sync, roughly 1-3 ms at 1080p) into the mapping `Local\DF64UnityMirrorUI_v1` (in uiName):

  | off | type | field |
  |---|---|---|
  | 0 | u32 | magic 0x49554644 ("DFUI") |
  | 4 | u32 | version 1 |
  | 8 / 12 / 16 / 20 | u32 | width / height / pitch (= width*4) / format 87 |
  | 24 | u32 | slotCount = 2 |
  | 28 | u32 | latestSlot (0xFFFFFFFF = none yet) |
  | 32 | u32 | slotBytes (pitch*height rounded up to 4096) |
  | 36 | u32 | alphaMode 1 |
  | 64 + i*32 | u64 seq, u64 uiFrameIndex | slot i seqlock (odd while being written) |
  | 4096 + i*slotBytes | bytes | slot i pixels |

  The writer fills slot (latest+1)%2 under that slot's seq, then sets latestSlot. The reader copies latestSlot and accepts
  it when the slot's seq was even and unchanged.
After each image the writer publishes a header-only seqlock frame with uiFrameIndex+1 (frameIndex unchanged). The UI fields
and header flags bit2/bit4 are stamped into every following header (world frames, load-screen and shutdown frames).

Native: `MirrorWriter::setUi / openUiBlock / publishUi`, `readUiBlock` (unity_mirror.hpp/.cpp);
`RenderBackend::mirrorUiBegin / mirrorUiClear / mirrorUiEnd / mirrorUiInfo` (world_renderer.hpp; DX11 implementation in
world_renderer_dx11.cpp, D3D9 = the default "unsupported"); `GameWorld::Impl::mirrorUiBegin / mirrorUiFinish` and the
`uiOnly` branches in `frameDx11` / `overlayFrame` (mw_world.cpp). `mirror_dump` prints a `ui (v1.2)` line.
Test writer: `dfunity_mirror_tests --serve <s> --ui shared|cpu [--origin x y z]` publishes a 1280x720 test HUD (opaque bars,
50 % black chat box with GDI text, 60 % grey hotbar, crosshair, title with a counter; the rest transparent) every 0.5 s;
`--origin` orbits the camera (9 m, 3.5 m up) around that world point and puts the actors there.

Unity: `Runtime\MirrorUiOverlay` (added to the rig by MirrorBootstrap; `-dfMirrorNoUi` disables it) reads the header every
frame (`MirrorSharedMemory.TryReadHeader`). Mode 1: native plugin `Assets\Plugins\x86_64\DFMirrorUI.dll` (source
`Tools\plugin\DFMirrorUI.cpp`, build `Tools\plugin\build_plugin.cmd`, VS 2022 x64, Editor + Win64, preloaded) opens the
texture by name with `ID3D11Device1::OpenSharedResourceByName` on Unity's device (IUnityGraphicsD3D11, or the device of a
Unity texture when UnityPluginLoad was not called), keeps a private copy + SRV wrapped by `Texture2D.CreateExternalTexture`,
and copies shared -> private on the render thread (`GL.IssuePluginEvent(DFUI_GetRenderEventFunc(), 1)` whenever
uiFrameIndex changes) under the keyed mutex with a 0 ms wait (busy = keep the previous image). Mode 2: `TryReadUiSlot` +
LoadRawTextureData. Composite: a screen-space-overlay Canvas (sortingOrder 32767, drawn after URP post) with a RawImage
using `Resources\DFMirrorUIOverlay.mat` (`Shaders\UIOverlay.shader`: Blend One OneMinusSrcAlpha, v flipped because rows are
top-down; linear project: colour = GammaToLinear(premultiplied gamma colour), alpha = 1-(1-a)^2.2, which reproduces the
classic gamma-space blend: exact for opaque / transparent pixels and black panels, up to ~5/255 darker in dark areas).
The player is built for D3D11 only (DFMirrorTools.Build sets the Windows graphics API).
Input: with `-parentHWND` the bootstrap disables (EnableWindow false = WS_DISABLED) every Unity-owned child window of the
game window, so the Unity window cannot take focus or keyboard input and WindowFromPoint skips it (the mouse goes to the
game window); `-dfMirrorInput` keeps it enabled for debugging.
Test: Unity batch `-executeMethod DFMirrorUiTest.Run` (or `UiAndBuild` = test + player build) starts the serve process
(hidden console, `--origin` = a point of the S18 scene) for both modes and writes `Screenshots\mirror_ui_<mode>_world.png` /
`mirror_ui_<mode>.png` with pixel checks (bar / crosshair = the client bytes, transparent = unchanged world, chat box =
world * 0.5 in gamma space). 2026-10-26: 0 failures in both modes.

Live test still to do (needs the visible client): `DF64_UNITY_MIRROR=1 DF64_UNITY_MIRROR_ONLY=1 DF64_RENDER_BACKEND=dx11
DF64_UNITY_PLAYER=<workspace>\64bit\UnityClient\Builds\<Build folder>\DFMirror.exe`. Check: the Unity child window shows above the game's
flip-model swapchain (if the game's Present covers it, skip Present in mirror-only); the client UI (chat, bars, windows,
cursor, loading screens) lines up 1:1 with the Unity picture; mouse/keyboard still reach the game; the shared texture opens
(same adapter; else `DF64_UNITY_MIRROR_UI=cpu`); the client log shows "mirror-only: the client draws only the UI".
Not measured yet: the client frame time in mirror-only.

## v1.3 effects (2026-10-26)
What the client's effect passes draw this frame - particles, spherical-light glows and lights, tracer ribbons and blood
splats - so Unity draws them in its 3D scene with depth. Weather render boxes (rain/snow) are NOT effects: they stay header
intensities (rain/snow/storm). In mirror-only (`DF64_UNITY_MIRROR_ONLY=1`, DX11) the client keeps simulating these (emitter
loop, weather boxes, tracer models) but draws none of them; with `DF64_UNITY_MIRROR=1` alone it draws them as before AND
publishes them. Without the env vars nothing is created or computed.

Block: at `eventTableOffset` (12 MiB = 12582912), `eventCount` = bytes used (0 / 0 when the frame has no effect at all).
Region 12..14 MiB (2 MiB); the tables are packed back to back in this order; offsets are ABSOLUTE block offsets.

Effects header (64 bytes):
| off | type | field |
|---|---|---|
| 0 | u32 | magic 0x58464644 ("DFFX") |
| 4 | u32 | version 1 |
| 8 | u32 | bytesUsed (= header eventCount) |
| 12 | u32 | flags (bit0 = the client did not draw these itself: mirror-only) |
| 16 / 20 | u32 | batchCount / batchOffset (128-byte entries, max 1024) |
| 24 / 28 | u32 | particleCount / particleOffset (48-byte entries, max 32768) |
| 32 / 36 | u32 | lightCount / lightOffset (64-byte entries, max 256) |
| 40 / 44 | u32 | tracerCount / tracerOffset (64-byte entries, max 512) |
| 48 / 52 | u32 | tracerVertexCount / tracerVertexOffset (16-byte entries, max 16384) |
| 56 / 60 | u32 | decalCount / decalOffset (128-byte entries, max 512) |
Overflow drops whole batches / tracers (the rest are renumbered), then lights / decals beyond their caps.

Batch (128 bytes; one emitter or glow):
| off | type | field |
|---|---|---|
| 0 | u64 | emitterId (client GUID; the light id for glows) |
| 8 | u32 | kind: 1 quad emitter (quadparticle.teq), 2 explosion sprite (eparticle.teq), 3 spherical-light inner glow (spherelight.teq) |
| 12 | u32 | blend: 0 SRCALPHA/INVSRCALPHA, 1 SRCALPHA/ONE (additive), 2 ONE/INVSRCALPHA (premultiplied). Every original particle, glow and tracer pass is 0 |
| 16 | u32 | firstParticle (index into the particle table) |
| 20 | u32 | particleCount |
| 24 | u32 | flags: bit0 HDR technique (T1), bit1 fogged, bit2 alpha-tested (NOTEQUAL 15/255) |
| 28 | u32 | atlas (NumTextures = side of the frame grid) |
| 32 | f64[3] | origin (world; ParticlePosition / light position) |
| 56 | char[72] | texture as the client names it (e.g. `sfx_ball_32x32_01.dds`); resolve like the client: texture/dds/<stem>.dds, texture/<name> |

Particle (48 bytes): 0 f32[3] position (relative to the batch origin) | 12 f32 size (quad side, m) | 16 f32 rotation (rad) |
20 f32[4] colour RGBA (the saturated vs_1_1 vertex colour, gamma space; pixel = texture * colour) | 36 f32[2] uvOrigin |
44 f32 uvScale. Quad law (the original ViewMatrixTranspose billboard): corner c in {-.5,.5}^2, rotated by SFVectorRotateZ
(x' = x cos r + y sin r, y' = y cos r - x sin r), times size, along the camera right / up axes, plus position. UVs in D3D
convention (v down): uv = uvOrigin + t*uvScale with t = (0,1) at c (-.5,-.5), (0,0) at (-.5,.5), (1,0) at (.5,.5), (1,1) at
(.5,-.5) (Unity: v -> 1-v).

Light (64 bytes; spherical lights): 0 u64 lightId | 8 f64[3] position | 32 f32[4] colour (outer palette colour 0..7 incl. the
slot-3 lerp, as drawSpheres; else the inner colour) | 48 f32 radius (outer) | 52 f32 innerRadius | 56 f32 innerIntensity |
60 u32 flags (bit0 outer light on = the receiver brightening; bit1 inner glow on - the glow is also sent as a kind-3 batch).

Tracer (64 bytes): 0 u64 tracerId (relation id) | 8 u64 anchorId | 16 u32 firstVertex | 20 u32 vertexCount | 24 u32 topology
(0 = triangle strip) | 28 u32 blend | 32 f64[3] origin | 56 u32 flags (bit0 fogged) | 60 reserved.
Tracer vertex (16 bytes): f32[3] position relative to the tracer origin, u8[4] colour RGBA (from the tracer model's D3DCOLOR).
The strip is exactly what the client draws (tracershader.teq: vertex colour, no texture, alpha blend, cull none); it already
faces the client camera (faceCamera relations) or follows the anchor pose.

Decal (128 bytes; projected lights = blood): 0 u64 id | 8 f64[3] position | 32 f32[4] rotation xyzw | 48 f32[3] scale | 60
f32[4] colour (palette 0..2) | 76 f32 radius | 80 u32 flags (bit0 static-only: drawn before the actors in the client) | 84
char[40] volume mesh (e.g. `squirt_ball_05.x`) | 124 reserved. The client colours every visible surface inside the volume mesh
(stencil ZFail count) with the colour, alpha blended.

Native: `GameWorld::Impl::mirrorEffects` (mw_world.cpp, called from mirrorPublish after the tracer and particle passes, on both
backends); the laws live in `native/middleware/unity_mirror_effects.hpp`:
- Quad emitters: the quadparticle.teq vertex shader evaluated on the CPU per particle (life/anim fractions from TimeParams.x
  = totalTime and the launch vector w, scale / rotation / colour ramps with turbulence, offset midpoint * ScaleY, trajectory,
  gravity (0,-1,0) and wind (REEnvWindDirection) with pow(influence, halfLife)*saturate(influence), pull point, atlas frame,
  colour saturated). Launch vectors = particles::launchMesh(16383, LegacyRandom(1).range): the client's own launch mesh is
  built from the same seed and is the only consumer of that RNG, so the table is identical. `count` particles per emitter.
- Explosions: eparticle.teq (life = saturate((t - StartTime)/life), 0.99999 at the end, colour by life^3, atlas by life).
- Glows: spherelight.teq inner pass (D3DXCreatePolygon(1,4) diamond with the port's corner UVs = a quad of side radius
  rotated by pi/4; colour = LightColor * Intensity saturated; not fogged).
- Visibility as the passes: particle host `visible` (placement + not hidden), tracer anchor placement + VisualSystem visible.
- Mirror-only: `WorldRenderer::ParticlePass::skipDraw` (world_renderer.hpp, additive field; DX11 drawQuad / drawExplosion /
  drawBox return before any GPU work; the render-box observation for mod_gaia_weather is kept) and
  `GameWorld::Impl::mirrorTracerUpdate` (the drawTracers loop without the draw). Spheres and blood were already skipped.
- `dfunity_mirror_tests` asserts the block layout, packing, capacity drop / renumbering, bad-block refusal and the particle
  laws; `--serve <s> --effects [--time t] [--origin x y z]` publishes a 48-particle emitter, an ADDITIVE glow, a 4x4-atlas
  explosion, two lights, a tracer arc and a blood splat 3.5 m in front of the origin (`--time` freezes the effect clock and
  the camera orbit). `mirror_dump` prints the effects.

Unity: `Runtime\MirrorEffects` (added by MirrorBootstrap; `-dfMirrorNoEffects` disables it). Particle batches -> one dynamic
mesh per (texture, blend, fog) with 4 vertices per particle (centre, atlas uv, corner/size/rotation, colour), billboarded in
`Shaders\EffectParticle.shader` along the Unity camera (URP transparent, ZWrite off, ZTest LEqual, Cull off, blend from the
batch, gamma vertex colour -> linear, URP fog (additive fogs to black), soft particles over 0.35 m against the depth
texture). Tracers -> triangle lists from the strips (white texture). Lights -> pooled URP point lights, the 8 nearest
(range = radius, intensity 4 * palette alpha). Blood -> pooled cubes (scale 2 * splat scale; ASSUMES the volume mesh is about
one unit in radius) with `Shaders\BloodDecal.shader` (depth reconstruction, sphere test, palette colour, alpha). Textures:
`Resources\DFMirrorFx\<stem>.png` (`Tools\convert_actors.py --effects NAME...`, `--effects-missing Tools\out\missing_effects.txt`,
`--effects-standard` = every sfx_* / particle_* texture, ~800 files); unknown names draw a soft dot and are appended to
`Tools\out\missing_effects.txt`. Materials `Resources\DFMirrorEffect.mat` / `DFMirrorBlood.mat` (DFMirrorEffectsTest.EnsureMaterials).
Test: Unity batch `-executeMethod DFMirrorEffectsTest.Run` (`RunAndBuild` = test + player build).

## v1.4 first-person layer (2026-10-26)
Owner's live test (mirror-only): hands missing in first person; after first person -> third person the local character was
invisible. Causes: (1) the Unity reader skipped camera-layer actors by design, but in mirror-only the client draws nothing.
(2) Header bit1 was "the active camera has an active camera->hands relation" (`firstPersonRoots` non-empty). DfAim
(override_ui yg.java, third-person aim) keeps that P317 relation ACTIVE in third person - it parks the hands DF_AWAY
(0,-500,-500) from the camera and sends them invisible - so after the first switch to first person bit1 stayed set forever
and MirrorActors hid the local body (`hideLocalInFirstPerson`). Client log of that session: `DfAim: first-person hands HIDDEN
(third-person camera): relation moved=true ... FP view active=true`.

Native (minorVersion 4, no offset moves): header flag bit1 = viewFlags != 0, viewFlags (368) bit0 = the newest active
controller of the active camera is the first-person controller (`CameraManager::activeFirstPerson`, passed with
`GameWorld::mirrorFocus(target, firstPerson)`), bit1 = a visible camera-layer actor is within 16 m of the eye.
cameraLayerNear (360) = 0.01 when the camera layer has actors (the projection of `camera_layers.hpp cameraLayerProjection`:
same FOV / aspect / far, near 0.01, depth cleared after the world); cameraLayerActors (364) = count of reserved-bit0 actors
(writer-counted). Parts of camera-layer actors were already written (attachments fold into the hands with the same layer).

Unity: camera-layer actors are drawn on Unity layer 26 (`MirrorActors.FirstPersonUnityLayer`; parts copy the root's
layer); the main camera culls it and `MirrorCamera` adds a URP overlay camera to its stack ("Mirror First-Person Layer
Camera": same pose / FOV / far, near = header 360 or 0.01, clearDepth, no shadows / post), enabled while a camera-layer actor
is shown. The local body is hidden only in the first-person VIEW: v1.4 header bit1; for older writers bit1 counts only while
a visible camera-layer actor is within 16 m of the eye (`MirrorActors.FirstPersonViewOf`). `drawFirstPersonLayer` (new field,
default on) replaces `skipFirstPersonLayer`. Hands prefabs: `Tools\convert_actors.py <race>_hands ... fp_hands` (16 models)
+ `--parts mesh/sfa/<race>_hands.sfam`. Test: Unity batch `-executeMethod DFMirrorFpTest.Run` (`ImportRunBuild` = import +
test + build; `-dfMirrorBuildExe <exe>` sets the player output): third -> first -> third -> first, then the same with a v1.3
writer (bit1 kept in third person) - screenshots `Screenshots\mirror_fp01..fp06_*.png`.

### Whole world (DFMirror_World, Build3, 2026-10-26)
`Assets/DFMirror/Scenes/DFMirror_World.unity` = DFWorld's `World.unity` + the mirror rig; `Runtime\MirrorWorldStreamer` replaces
DFWorldStreamer's loop (that component stays, disabled, as holder of the tile list and `worldShift`, which MirrorOrigin
subtracts for camera / actors / parts / effects / first-person layer). It follows the client camera (in-world frames),
loads tiles nearest-first (max 3 pending; load 1600 m, unload 2600 m), re-centres in 1024 m steps when the camera is
> 2048 m from the Unity origin, and keeps a cover up (the last good frame, rendered once from the old pose; black before the
first frame) until every tile within 450 m is loaded, then fades it out (0.35 s). Cover sorting order 32000, below the UI
overlay. Args: `-dfMirrorLoadRadius`, `-dfMirrorUnloadRadius`, `-dfMirrorReadyRadius`, `-dfMirrorNoCover`.
Editor: `DFMirrorWorld.Setup / Test / Build` (`Editor\DFMirrorWorld.cs`). Test = play mode in batch with
`Runtime\MirrorWorldTestDriver` (`-dfMirrorWorldTest <dir> -dfMirrorName Local\DF64UnityMirror_v1_worldtest`, no -quit);
the same driver runs in the built player with `-batchmode`. All fake writers in the editor tests now use a private mapping
(`DFMirrorTools.TestMapping`); `-dfMirrorFake` honours `-dfMirrorName`.

### Invisible creatures with a missing part (2026-10-26)
Owner: some mobs invisible near S18 (Servant of Malaut). Live dump: malaut_beguiler / malaut_acolyte / servant_of_malaut send
exactly one own skinned part (`mesh/sfa/<model>.sfam`, flags 0x3); Player.log: those .sfam "not in the library". Cause:
`MirrorPartSet.ApplyParts` hid the prefab's base body as soon as an own skinned part EXISTED, whether or not it could be built,
so the actor was drawn by nothing. Fix: the base body is hidden only when every visible own skinned part was built (mesh in the
library and skeleton bound); otherwise it stays (warning once per model + mesh). `MirrorPartLibrary.Usable / FixMaterials`:
null / error-shader / untextured near-black materials become a grey Lit default (parts and instantiated prefabs).
Content: `convert_actors.py --parts-sweep [--force]` converts every actor definition's .sfam, every xml item mesh in
xml/{waw,special,special_effects,item,dropitems,other,prop}, every paperdoll mesh and paperdoll texture (report:
`Tools\out\sweep_report.txt`). Test: Unity batch `-executeMethod DFMirrorMissingPartsTest.Run` (ImportParts + captures
`Screenshots\mirror_x01..x06_*.png`; x01 reproduces the old rule with a deliberately missing part name).

### Spell / special-effect meshes (2026-10-26)
Owner: casting (cobrastaff lightning, fire spells) left big solid chunks with the spell texture hanging around the player.
They are the effect's rigid `sfx_*.sfm` meshes, sent like any attached object (e.g. `mesh/sfx_admin_01.sfm`, flags 0x5,
bone -1, scale 39.37, shader `shadermetalrotate.xml`) or as kind-6 item parts, and were drawn as opaque lit URP geometry
with shadows. The Darkfall sfx shaders (xml-files/shaders/sfx_*.teq) are unlit, SrcAlpha/InvSrcAlpha, no z-write, cull none,
alpha = texture alpha * a vertex-colour channel (g; 1-r for sfx_spell), uv scroll frac(TOTAL_TIME*k), some rotate about Y.
- `convert_actors.py --shader-table` -> `Resources\DFMirrorShaderTable.txt` (522 shaders: blend, zwrite, alpha source, scroll
  u/v, rotY; constants from light_constants.frag; speeds from material ambient are unknown -> 0).
- .sfm vertex colours (D3DCOLOR, usage 10) are now exported (`colors`) and imported as Mesh.colors;
  `--parts-sfx` re-converts every mesh/sfx_*.sfm and xml/special_effects mesh.
- Runtime: a rigid part whose shader (client's, else the mesh's own) is shadersfx_* / shaderspellsfx* or any blended
  no-z-write shader uses `Shaders\MeshSfx.shader` (Resources/DFMirrorSfxMesh.mat): unlit, alpha blend (additive for textures
  without alpha), vertex-colour alpha, uv scroll, Y rotation, no shadow casting/receiving. Any `sfx_*` mesh never casts
  shadows. Lifetime is the client's: parts / item actors missing from a frame are destroyed.

## v1.5 double buffer, extras, two UI textures (2026-10-26, WAVE-A; minorVersion 5)
Still `version = 1`; every v1..v1.4 offset INSIDE a slot is unchanged. A v1.4 reader keeps working on slot-0 frames only
(slot-1 frames fail its bounds check against 16 MiB and are skipped like torn frames), so it sees every other world frame.

### Mapping and slots
- The mapping is now 32 MiB (33554432 bytes) = 2 slots of 16 MiB. `totalBytes` (header 12) stays 16777216 (= slot size;
  readers that check it keep working). If an older, smaller mapping of the same name already exists (a reader still holds a
  v1.4 block open), the writer falls back to ONE slot (slotCount 1, mappingBytes 16 MiB) - readers must handle both.
- Slot k occupies [k*16 MiB, (k+1)*16 MiB). Inside a slot the v1.4 layout applies at the slot base: actors +4096, bones
  +1 MiB, actor extras +9 MiB (new), part extras +10 MiB (new), effects +12 MiB, parts +14 MiB. Bone data therefore ends at
  +9 MiB (max 209715 bones). Slot 0's first page holds the header (0..511) and the control page (512..4095); slot 1's
  first page is unused.
- EVERY offset in the header, in actor entries (`boneOffset`) and in the effects header is ABSOLUTE in the mapping, i.e.
  already includes the slot base. Bounds-check against `mappingBytes` (and the slot range).
- Writer per world frame: picks the slot that is NOT in the current header, `slotSeq[k]` -> odd (InterlockedIncrement64,
  full barrier), writes all tables of slot k, barrier, `slotSeq[k]` -> even (= v); then the main seqlock (`seq` odd), writes
  ONLY the 512-byte header (slotIndex = k, slotSeq = v), `seq` even. The main seqlock now covers the header only.
- Reader (v1.5): (1) seqlock-copy the 512-byte header (seq even and unchanged); (2) if minorVersion >= 5 and slotCount >= 1:
  k = slotIndex, read live `slotSeq[k]` from the control page - must equal header slotSeq, else retry from (1); (3) copy the
  tables at the header's absolute offsets; (4) barrier, re-read live `slotSeq[k]` - must still equal header slotSeq, else
  the slot was rewritten during the copy: retry from (1). A copy now has a whole publish period (>= 1/maxHz) before the
  writer can touch its slot again; only the 512-byte header copy can collide with the writer's odd window.
  (In the 1-slot fallback the same check still detects a torn copy; it just fails more often.)
- Header-only frames (load screen, shutdown, render lost) rewrite only the header and keep slotIndex/slotSeq/counts of the
  last world frame (its tables stay valid; ignore actors when flags bit0 is clear).

### Control page (mapping offsets 512..4095, NOT under the seqlock; u64 values written with InterlockedExchange64 /
InterlockedIncrement64, read with a plain aligned 64-bit load)
| off | type | field |
|---|---|---|
| 1024 | u64 | uiFrameLive: the newest COMPLETE UI image (0 = none). Shared-texture mode: image n is in texture n % uiTextureCount. Written after the image copy is done; never touches `seq`. |
| 1088 | u64 | slotSeq[0] (odd while slot 0 is being written) |
| 1152 | u64 | slotSeq[1] |

### Header fields (372..511, zero in v1.4 blocks)
| off | type | field |
|---|---|---|
| 372 | u32 | slotIndex (slot the tables of this frame live in) |
| 376 | u32 | slotCount (2; 1 = single-slot fallback; 0 = pre-v1.5 writer) |
| 380 | u32 | slotBytes (16777216) |
| 384 | u32 | mappingBytes (33554432, or 16777216 in the fallback) |
| 388 | u32 | actorExtraOffset (absolute; 0 = no actor extras this frame) - actorCount entries, parallel to the actor table |
| 392 | u32 | actorExtraBytes (64) |
| 396 | u32 | partExtraOffset (absolute; 0 = none) - partCount entries, parallel to the part table |
| 400 | u32 | partExtraBytes (512) |
| 404 | u64 | slotSeq (value of slotSeq[slotIndex] when this frame's tables were complete; even) |
| 412 | f32 | waterSurfaceY (world Y of the highest liquid surface on the vertical through the camera eye; valid when waterFlags bit0) |
| 416 | u32 | waterFlags: bit0 surface found (within 200 m above/below the eye), bit1 camera underwater (eye below that surface), bit2 local character swimming (physics waterState >= 2), bit3 local character submerged (waterState 3) |
| 420 | u64 | localCharacterId (the kind-1 actor; 0 = none) |
| 428 | u64 | localMountId (the mount the local character rides; 0 = not mounted) |
| 436 | u32 | windowWidth (current client-area width of hostHwnd, px; the client resizes the Unity child windows to it) |
| 440 | u32 | windowHeight |
| 444 | u32 | uiGeneration (+1 whenever the UI textures / CPU block are recreated with a new size; re-open them then) |
| 448 | u32 | uiTextureCount (shared-texture mode: 2 = two alternating textures, 1 = single texture as in v1.2; 0 otherwise) |
| 452 | u32 | publishHz (the writer's world-publish cap, 0 = uncapped) |
| 456 | u32 | writerProcessId (always set, unlike uiProcessId) |
| 460 | u32 | droppedActors (actors left out by the capacity rule this frame) |
| 464 | u32 | droppedParts |
| 468..479 | | round 2 planets table (see "round 2 additions") |
| 480..503 | | v1.6 modern ocean (see "## v1.6 modern ocean") |
| 504..511 | | v1.7 material shader table (see "## v1.7 material shaders") |

### Header flags (56): new bit, frameIndex rule
- bit5 = client render lost (DXGI device removed): a header-only frame with flags = 32 (bit0 clear). Show a message instead
  of a frozen world. The client publishes no world frames after it.
- `frameIndex` (24) now increases STRICTLY with every published header (world or header-only): header-only frames take
  last+1, world frames take max(renderer frame counter, last+1). "frameIndex unchanged = nothing new" stays valid, and
  load-screen / shutdown / render-lost frames are no longer dropped by such readers.

### Actor table changes
- kind 5 = ship: player-controlled ships (`xml/prop/all/boats_playercontrolled/all_boat_playercontrolled_*` hulls; the
  `_sail(s)` / `_water_*` pieces stay kind 6 or fold into the hull as parts).
- kind 7 (new) = first-person body: a camera-layer actor (reserved bit0) whose model is a race body (`<race>_hands`).
  Previously sent as kind 2 otherPlayer. Older readers must treat unknown kinds like kind 0.
- Mounted: the rider (the local character) is kind 1, the mount is kind 4 (whatever its name), header localMountId = the
  mount, localCharacterId = the rider, playerPosition = the rider. Rider = the animated actor attached to the mount, else
  the last non-mount camera target.
- flags bit2 dead: still NOT set (death is Java-side state the native client never receives); reserved.
- reserved bit1 (partOfParent) is now set only when the object's parts were actually written under the owner AND survived
  the capacity rule; otherwise the object stays a normal (kind-6) actor. Nested attachments (an object attached to an
  object that is itself folded, e.g. an arrow on a bow in the hand, a staff effect on the staff) fold into the first
  non-folded ancestor with the same attachBone as their parent.

### Actor extras (actorExtraBytes = 64 per actor, parallel to the actor table)
| off | type | field |
|---|---|---|
| 0 | u64 | actorId (same as the actor entry) |
| 8 | u32 | spawnSerial: unique per (re)spawn of this id in this client (a reused GUID gets a new serial); pool by (actorId, spawnSerial). 0 = unknown |
| 12 | u32 | flags: bit0 casts shadow (VisualSystem object shadow flag, 0xa5), bit1 in water (waterState >= 1), bit2 swimming (>= 2), bit3 submerged (3), bit4 dead (reserved, never set) |
| 16 | i32 | waterState (physics body: -1 unknown / no body, 0 dry, 1 touching, 2 swimming, 3 submerged) |
| 20 | u32 | reserved |
| 24 | u64 | attachParentId (VisualSystem attachment parent, 0 = none) |
| 32 | u64 | mountId (for the local character: localMountId; else 0) |
| 40..63 | | reserved, zero |

### Part extras (partExtraBytes = 512 per part, parallel to the part table)
| off | type | field |
|---|---|---|
| 0 | u32 | flags: bit0 casts shadow (the drawn object's shadow flag; for folded attachments the attached object's), bit1 material state differs from the default (ambient 0,0,0,0 / diffuse 1,1,1,1 / power 0), bit2 global shader enabled (shaderName applies to every material) |
| 4 | u32 | materialStateCount (min(materials, 8)) |
| 8 | f32[4] | objectAmbient = REPGlobalMaterialAmbient (0xa7 object material) |
| 24 | f32[4] | objectDiffuse = REPGlobalMaterialDiffuse (alpha < 1 = fade / transparency, e.g. invisibility) |
| 40 | f32 | objectPower = REPGlobalMaterialPower |
| 44 | u32 | reserved |
| 48 | 8 x 40 bytes | per material: f32[4] ambient, f32[4] diffuse, f32 power, u32 reserved = REPMaterialAmbient / REPMaterialDiffuse / REPMaterialPower (dye colours) |
| 368 | char[3][48] | shader of materials 1..3 when the global shader is off (empty = same as the part's shaderName, which is material 0's) |
The client's actor shaders receive both constant sets. Unity approximation: colour = texture * materialDiffuse *
objectDiffuse (rgb and alpha), ambient as an additive term.

### Capacity rule
When the frame does not fit (actors 5440, bones 209715, parts 4096) the writer keeps actors by priority: camera-layer
actors, then the local character / mount, then by distance to the camera (nearest first); an actor is kept only with ALL
its bones and ALL its parts (never half a character). Kept actors stay in the client's order; droppedActors / droppedParts
count the rest. When everything fits nothing is reordered or dropped.

### UI (v1.5)
- Shared-texture mode: two textures, `uiName` (texture 0, as v1.2) and `uiName + "_1"` (texture 1), same size/format, each
  with its own keyed mutex (key 0). Image n (control-page uiFrameLive, also header uiFrameIndex) is in texture
  n % uiTextureCount. The client acquires its target texture with a 0 ms timeout and SKIPS the image when Unity holds it
  (never waits); Unity should acquire texture (n % count) with a 0 ms timeout and keep its previous image when busy.
- `publishUi` no longer bumps `seq`: poll the control-page uiFrameLive (or the header's uiFrameIndex, refreshed with every
  header). The CPU block (mode 2) is unchanged (2 seqlocked slots).
- Window resize: the client polls its client rect and moves every child window of hostHwnd owned by another process (the
  Unity player) to (0,0,w,h) with SetWindowPos(SWP_NOACTIVATE|SWP_NOZORDER); header windowWidth/Height carry the size. The
  UI image keeps the back-buffer size (uiWidth/uiHeight): Unity stretches it over its window exactly as the client's
  swapchain stretches its frame, so the mouse mapping matches. uiGeneration bumps if the client ever recreates the UI
  textures with a new size (not done today: the back buffer is never resized).

### Client environment switches (all inert without DF64_UNITY_MIRROR=1)
- `DF64_UNITY_MIRROR_MAX_HZ` = world publish cap (default 240, 0 = uncapped); also caps the shared-UI copy.
- `DF64_UNITY_MIRROR_NAME` = `pid` -> mapping `Local\DF64UnityMirror_v1_<pid>`; any other value starting with `Local\` =
  that name. When the default name is already being written by another live client (its seq moves), the client switches
  to the per-PID name automatically and logs it. A non-default name is passed to the player as `-dfMirrorName <name>`.
- `DF64_UNITY_MIRROR_HOUR`: non-numeric values ("off", "no") mean unset.
- Shutdown: header-only shuttingDown frame, then the player gets up to 1 s to exit on its own before it is terminated.


## v1.5 round 2 additions (2026-10-26 evening, ROUND2 agent "native"; still minorVersion 5, no offset moved)
All fields below live in space that v1.5 already reserved (zero before), so a v1.5 reader that ignores them keeps working.
Client build: `rebuild64\out\native_unity_native\Release`. Test feed: `dfunity_mirror_tests.exe --serve <s> --name Local\<private> --v15 --dead`
(actor 1 dead, actor 2 downed; every other actor lifeState 1).

### Header flags (56): bit6 clientScene (64)
Mirror-only only. The CLIENT draws this frame in full (classic world + UI on its own swapchain); Unity has nothing to show:
- client scene: a streamed level page Unity has no copy of AND the camera eye inside that page's LevelBoundingSphere
  (default pattern `charcreator` = the character creator `zz_charcreator.lvl`, centre -1872 284 1872, radius 729 m). The client
  hides every Unity child window of hostHwnd (SetWindowPos SWP_HIDEWINDOW | SWP_NOACTIVATE, async) while it lasts and shows them
  again (SWP_SHOWWINDOW | SWP_NOACTIVATE) when the page is left. `DF64_UNITY_MIRROR_CLIENT_SCENES` = comma list of case-insensitive
  page-name substrings (`none` = off).
- Unity player down: the player this client launched (DF64_UNITY_PLAYER) is not running or has no child window yet (crashed,
  closed, still starting). The game stays playable on the client renderer. Watchdog (every 500 ms): exit logged with its exit
  code; relaunch with the last arguments at the current client size 3 s after the exit, at most `DF64_UNITY_PLAYER_RESTART` times
  (default 3, 0 = never). Mirror-only resumes as soon as the new player's child window exists.
Header-only/world frames keep being published (actors etc. stay valid). Unity may idle while bit6 is set (it is hidden anyway).
The client UI image is not shared during bit6 frames (uiFrameLive does not advance).

### Actor extras +20: u32 lifeState (was reserved0) + extras flags bit4 dead / bit5 downed + actor flags bit2 dead
lifeState = the owning Java game object's life state keb.bBF() (`drx.iH().LI()`; gfo.bdi() picks the animation controller
from it): 0 unknown (no report), 1 alive, 2 downed (GANKMODE controller, knocked down, can still be released / revived),
3 / 4 dead (DEAD controller). Actor flags bit2 dead and extras flags bit4 are set for 3 / 4, extras flags bit5 (32) for 2.
Source: the Java bridge `rebuild64\java_ui_patches\mirror_life` (patched `fr` = mesh-object base class + `DfMirrorLife`, built by
`rebuild64\tools\build_mirror_life.ps1` into `out\native_unity_native\java_mirror_life`, OverrideFinish-checked against the
jar). fr.doTick reports `<engine guid of the mesh object (bdf.Jr())> <state>` on change only, through the existing
SFJNStub.log native on channel `DF64MirrorLife`; the native n_log consumes that channel (never logged). Off unless
DF64_UNITY_MIRROR=1. Only actors whose mesh object belongs to a client game object (players, monsters, NPCs) get a state;
items / attachments stay 0. WITHOUT the Java bridge on the classpath every lifeState is 0 and no dead bit is ever set
(the v1.5 behaviour). Launch: `test_session_unity.ps1 -Start ... -NativeDir native_unity_native -JavaPatchDir out\native_unity_native\java_mirror_life`.

### Sky planets table (header 468..479, requested by the sky agent)
| off | type | field |
|---|---|---|
| 468 | u32 | planetCount (0..4; 0 = no table this frame) |
| 472 | u32 | planetTableOffset (absolute = slot base + 3072: the unused tail of the slot's first page, written inside the slot window, so covered by slotSeq) |
| 476 | u32 | planetEntryBytes (80) |
Entries, highest Intensity first (misc::planetSlots order), every planet of the environment registry (active or not):
| off | type | field |
|---|---|---|
| 0 | f32[3] | dirToPlanet: normalize(planetPosition(p, eye) - eye) (cloud_params.hpp planetPosition, 013c5820) |
| 12 | f32 | angularRadius (rad) = atan(mesh radius * max(scale) / distance); mesh radius by kind: sun 41.2, blue 40.7, red 20.6, ghost 20.3, other 20 |
| 16 | f32[3] | selfLightDir |
| 28 | f32 | glare |
| 32 | f32[4] | planetColor |
| 48 | f32[4] | lightColor rgb, Intensity |
| 64 | u32 | flags: bit0 visible, bit1 active, bit2 sun |
| 68 | u32 | kind: 0 sun, 1 red_moon, 2 blue_moon, 3 ghost_moon, 4 other (from xmlName) |
| 72 | f32[2] | reserved |
Header-only frames keep the last table (like the other tables). sunDirection / timeOfDay are unchanged (strongest slot).

### Part extras, per material +36: u32 shaderUse (was reserved)
The 0xa7 "ambient" is NEVER an additive colour in the original shaders (all 35 .teq files that bind it were checked):
| bits | meaning |
|---|---|
| bit0 (1) | the material's effective shader binds REPMaterialDiffuse (local diffuse: hair / face / leather / armoursharp dye) |
| bit1 (2) | binds REPMaterialAmbient (local ambient) |
| bit2 (4) | binds REPGlobalMaterialDiffuse (object diffuse: tint / fade / invisibility of the standard actor shaders) |
| bit3 (8) | binds REPGlobalMaterialAmbient (object ambient) |
| bit4 (16) | resolved: the shader definition and its .teq were found (all bits 0 = unknown shader, treat as before) |
| bits 8..15 | ambient role: 0 none (bound but unused, or no ambient), 1 painFactor = local ambient.x is the blood / pain factor (animface*, animorkface*: colour = base * (1 - painTex * x), specular * (1 - x/2)), 2 uvScroll = global ambient xy are UV scroll speeds (uv += frac(time * xy)), shaderlinemesh* also subtracts and adds zw as offsets (sfx_spell*, shaderlinemesh*, sfx_meshtexturescroll*), 3 vOffset = local ambient.x added to v (sm_scroll*), 4 timedExplosion = global ambient.x duration (s), .y U scroll speed (sfx_timed_*explosion*), 5 interpolation = global ambient x start (s), y duration (s), v += lerp(z, w, progress) (sfx_meshexplotion_control*) |
Effective shader of material m = the part's global shader when the global shader is enabled, else materialShaders[m] (the
part's shaderName / the extras' materialShaders[] are the same names). Unity: apply local diffuse only when bit0, object diffuse
only when bit2, NEVER add ambient as a colour; use the ambient role (MeshSfx scroll speeds = role 2 xy instead of 0).
Part extras flags bit1 (materialState) is now set only when a constant that one of the part's shaders READS differs from its
default (local diffuse 1 / ambient 0, object diffuse 1 / ambient 0); for unresolved shaders it keeps the old rule (any value
differs). The mesh-authored local diffuse of a standard-shader part (unused by the client) therefore no longer turns it on.

## Shell fur (2026-10-27, Unity reader only; no protocol change)
Real fur volume on furred races, drawn by the reader from the parts it already gets. mahirim_m only for now.
- Files: `Runtime/Fur/MirrorFur.cs` (per actor), `MirrorFurMesh.cs` (fur geometry + armour coverage), `MirrorFurProfile.cs`
  (config), `Shaders/FurShell.shader`, `Runtime/Fur/Resources/DFMirrorFur/` (`fur_profiles.json`, `FurShell.mat`,
  `<model>/<texture stem>_fur.png`), `Runtime/Fur/Tools~/make_fur_masks.py` (fur maps from the retextured albedo),
  `Tools~/fur_sheets.py` (comparison sheets + luminance check), `Editor/DFMirrorFurTest.cs` (captures, cost, build).
- Hook: `MirrorPartSet.ApplyParts` ends with `MirrorFur.Attach(this)` (once) + `fur.Sync(VisualVersion)`; `VisualVersion`
  bumps on every part build / kill / show-hide, base-body hide, fade swap. Off switch: `-dfMirrorNoFur`.
- What grows fur: only the profile's naked section meshes (`mahirim_m_head/torso/arms/legs`), only on submeshes whose
  effective `_BaseMap` texture matches the profile's `skinTexture` regex (bare race skin, retextured or classic).
  Painted armour (k1_/m1_/robe textures on the same mesh) = no fur; swapped sections (torso02, robe torso/legs, dragon
  torso, full helmets) are not body meshes = no fur; faded / invisible bodies = no fur.
- Armour: every other visible mesh of the actor is an occluder - rigid attached pieces mapped into the body's bind space
  through their attach bone (`inverse(bindpose[bone]) * boneLocal(piece)`), swapped skinned sections as they are. Each fur
  vertex casts a short ray along its normal (from 0.6 in below the skin); fur is cut to the free distance minus a gap, and
  its neighbours are shortened (short tufts at rims). Hair, beards, weapons, shields, sfx are ignored (`occluderIgnore`).
  Coverage meshes are cached per (fur mesh, armour signature). Unreadable meshes fall back to "bald under the attach bone".
- Geometry: per furred submesh a child SkinnedMeshRenderer `part fur <mesh> <submesh>` under the body part (same bones,
  Bone4, no shadow casting). Its mesh = the furred triangles subdivided (Phong midpoints, welded normals across all body
  parts so shells do not crack at seams), uv1 = (length factor, coverage), tangent = comb direction (along the bones,
  down the back, along the limbs), uv2 = fin flag. Submesh 0 = fins (strand cards on the level-1 edges where fur is long,
  shown only near the silhouette, dithered fade), submesh 1 = shells, drawn once per shell material (more materials than
  submeshes -> Unity redraws the last submesh: one skinning pass, N draws, SRP-batcher friendly, no property blocks).
- Shader: shells extrude `L * (n h + comb h^2 + down h^2)`, longer where seen edge-on (`rimBoost`); Voronoi clumps (locks)
  tapering to their tips, solid undercoat, clump LOD keeps locks >= ~1.5 px; Kajiya-Kay highlights, back-light
  transmission, sun shadow received. Alpha tested in the opaque queue (no sorting / halo), DepthOnly + DepthNormals passes.
- LOD: < nearDistance (15 m) subdivision 2 + nearShells (32) + fins; < midDistance (40 m) subdivision 1 + midShells (8);
  beyond: off. Hysteresis 1 m. The view point is the MirrorCamera.
- mahirim_m profile: 4.5 cm base, factors by bone (neck ruff 2.4 = 11 cm, collar 2.0, ribcage 1.8, upper back 1.7,
  forearm 1.6, calf 1.6, thigh 0.8, head 0.3, jaw 0.55, hands 0.12, fingers 0.02, feet 0.08-0.25); fur map R masks
  leather straps, loincloth flap, claws, nose, lips, eyes, teeth, inner mouth.
- Adding a race / monster: an entry in `fur_profiles.json` (model, meshes, skinTexture, mapFolder, lengths) + fur maps
  (`make_fur_masks.py <model>`, add manual rectangles for islands colour cannot tell apart).
- Cost (editor batch, RTX 3090, 1920x1080, S18 test scene whose frame is ~16 ms without fur; wall time of render + GPU
  wait): 1 actor at 3 m +1.1 ms (6 fur renderers, 198 draws, 0.53 M shell triangles); 30 actors 2.5-26 m with distance LOD
  +2.6 ms (102 near / 68 mid renderers, ~4000 draws, 10 M triangles); 30 forced near +3.3 ms. CPU sync ~0.004 ms / actor
  / frame; first build of a fur mesh ~10 ms, armour coverage 2-30 ms per new outfit (cached afterwards).
- Proof: `Project\Screenshots\fur\sheet_*.png` (no fur left, fur right), `luminance.txt` (furred vs furless mean luminance of
  the character pixels; within +-5 % in most daylight shots, sky-silhouette from below -14 %, shoulder close-ups +8-11 %).

## v1.5 writer fixes W3-F + W4-A native half (2026-10-27, audit 3, agent R2-3; still minorVersion 5, NO offset moved)
Client source: `rebuild64_r2\c\native` (diff `rebuild64_r2\c\changes.diff`). Every change below is backwards compatible: a v1.5
reader that ignores it keeps working; the items marked READER are what the Unity side (W4-A / W4-C) should match.

### UI share renewal: uiGeneration (444) + new texture names (L3-07, L5-03 client half)
- The client now RECREATES its two shared UI textures (both keyed mutexes) and bumps `uiGeneration` by 1 when
  (a) it relaunched the Unity player it launched (watchdog), or (b) its own `AcquireSync(0, 0)` on a UI texture returned
  `WAIT_ABANDONED` (0x80: the other holder died between AcquireSync and ReleaseSync; measured: the client's next AcquireSync
  after the holder is terminated returns exactly 0x00000080). It no longer treats WAIT_ABANDONED as busy; until the new
  textures exist no UI image is shared (uiFrameLive does not advance).
- Names: generation 0 keeps the v1.2/v1.5 names `Local\DF64UnityMirrorUITex_v1_<client pid>` and `..._<pid>_1`. Generation g > 0
  is `Local\DF64UnityMirrorUITex_v1_<client pid>_g<g>` (texture 0) and `Local\DF64UnityMirrorUITex_v1_<client pid>_g<g>_1`
  (texture 1). `uiName` (296) always carries the current texture-0 name; texture 1 is still `uiName + "_1"`. uiTextureCount
  (448) may change with a renewal (2 -> 1 if the second texture fails); the share may also fall back to uiMode 2 (CPU).
- uiFrameIndex / uiFrameLive keep counting across a renewal (image n -> texture n % uiTextureCount as before).
- READER: on a change of uiGeneration OR uiName (MirrorUiOverlay already compares both) close both textures and open the new
  `uiName` / `uiName + "_1"`. A reader whose own AcquireSync returns WAIT_ABANDONED must not copy (DXGI contract); it releases
  that texture and waits for the next uiGeneration (the client renews on the relaunch that follows a Unity crash). The v1.5 text
  "uiGeneration bumps if the client ever recreates the UI textures with a new size (not done today)" is superseded by this.

### CPU UI block name carries the pid (L3-18)
- uiMode 2 block: `Local\DF64UnityMirrorUI_v1_<client pid>` (was the fixed `Local\DF64UnityMirrorUI_v1`, so two CPU-mode clients
  shared one block). `uiName` carries it, as before. READER: open the block by `uiName` only, never by the constant.
  (`dfunity_mirror_tests --serve <s> --ui cpu` uses the per-pid name too.)

### Header flags bit6 (clientScene) on load-screen frames; publish cap (L3-17, L3-13)
- Load-screen (header-only, flags bit0 clear) frames now carry bit6 when the client draws that frame itself (Unity player down /
  client scene), exactly like world frames, and they obey the same `DF64_UNITY_MIRROR_MAX_HZ` cap (they used to be published
  every client frame with flags 0). READER: bit6 may now be set while bit0 is clear: idle / hide just the same.
- The cap now really publishes at `publishHz` (452): the schedule advances by one period instead of restarting at the frame
  time (a 240 Hz cap at a 300 fps client used to give ~150 Hz, now 240). After a stall at most one catch-up frame follows.
  Same law for the shared-UI copy. No field changed.

### Default client scenes include the dungeons (W4-A native half, L5-01)
- `DF64_UNITY_MIRROR_CLIENT_SCENES` default is now `charcreator,dungeon` (case-insensitive substrings of the streamed page name).
  The dungeon pages (`a07_dungeon1.lvl`, `f16_dungeon1.lvl`, `k10_dungeon1.lvl`, `n23_dungeon1.lvl`, `u19_dungeon1.lvl`, ...)
  are not in the Unity world; they sit ~2 km under their surface tile. The eye must be inside the page's own
  LevelBoundingSphere (radius at least 100 m; the dungeon spheres are 124-194 m), so walking on the surface above a dungeon
  never matches. While inside: the client draws the dungeon + UI on its own swapchain, the Unity child windows are hidden
  (SetWindowPos SWP_HIDEWINDOW | SWP_NOACTIVATE), every world / header-only frame has bit6, no UI image is shared. The client log
  names the page: `client scene loaded n23_dungeon1.lvl (charcreator,dungeon)`. `none` disables all client scenes as before.
- READER (W4-A Unity half): while bit6 is set: `targetFrameRate = 5`, skip streamer / actors / effects / env-probe updates, keep
  the camera output off; resume when bit6 clears. Actor tables stay valid during bit6 frames (they are still published).

### Unity player launch failure = player down (L3-06)
- A launch or relaunch that FAILS (exe missing, CreateProcess error) is now a player that is down: mirror-only frames are drawn by
  the client (bit6) instead of a black world for the rest of the session. The watchdog retries with back-off: delay = 3 s doubled
  per consecutive failed launch (6, 12, 24 ... s, at most 60 s), counted against `DF64_UNITY_PLAYER_RESTART` (default 3); after
  the budget the client keeps drawing. One warning per failure run (plus one when the budget is used).

### Busy-mapping check (L3-18), local GUIDs and life states (L3-14) - client only, no reader impact
- A client picks the per-pid mapping name when `Local\DF64UnityMirror_v1` belongs to ANOTHER LIVE client: header writerProcessId
  (456) names a running process with the same image name (a minimised client publishes nothing, so the old seq-moved test missed
  it), or the seq still moves. A mapping whose writer died (held open only by a reader) is reused.
- Life states (actor extras +20) of an object the client forgets are dropped, and a local GUID reissued after the 19-bit local
  counter wraps (524,288 allocations) skips ids still in use and starts with no life state (no more "published dead" on reuse).

## Unity reader W4-A..E (2026-10-27, audit 3, game chat agent; reader only, NO offset moved, old writers keep working)
Player: `Build_20261027_1936_r2`. Matches the R2-3 writer section above; also works with the pre-R2-3 writer.

### Dungeon pages are Unity scenes now (W4-A, L5-01)
- `Tools\dungeons\export_dungeons.py` (DFMirror-owned copy of the world exporter's mesh/texture writers) + `DFMirrorDungeons.Build`
  make one scene per `*_dungeon*.lvl` page (66 pages, 34,179 objects; meshes the world chat already has are referenced from
  `Assets/DFWorld/DF/Prefabs`, 269 others under `Assets/DFMirror/Dungeons/Shared`; `mist_*` planes skipped). Registry
  `Assets/DFMirror/Resources/DFMirrorDungeons.txt` = scene + the page's LevelBoundingSphere. `MirrorWorldStreamer` loads a dungeon
  when the eye is within 150 m (3D) of its sphere, unloads beyond 400 m, requires it for "ready" (cover) while the eye is inside;
  camera jumps are measured in 3D. While inside, `MirrorEnvironment` fades the sun, rain and snow out (underground) and uses a
  fixed ambient (`dungeonAmbient`, 2.2; source after the r2 build also reads `-dfMirrorDungeonAmbient <x>`).
  `-dfMirrorNoDungeons` = off.
- With the R2-3 writer default (`charcreator,dungeon`) the client still draws dungeons itself (bit6) and these scenes are not
  shown. To let Unity draw them: `DF64_UNITY_MIRROR_CLIENT_SCENES=charcreator` (owner decision whether to make that the default
  once a live session has been checked).

### Header bit6 honoured (W4-A Unity half, U3)
- While bit6 is set (world or header-only frame): `Application.targetFrameRate = 5`, MirrorWorldStreamer / MirrorActors /
  MirrorEffects / MirrorEnvProbe skip their updates, the world camera draws nothing (culling mask 0, black clear, first-person
  layer camera off). Everything resumes the frame bit6 clears. Player.log: `perf: client scene (header bit6) - Unity idles at 5 fps`.

### Pacing (U1 / L5-06)
- `ClientHz = min(frameIndex delta / gameTime delta, publishHz)` over windows of >= 0.5 s WALL time; a window in which the client
  clock did not move (load screen) keeps the last rate. `publishHz` 0 (uncapped / pre-v1.5) = the measured rate.

### UI copies (W4-C, U6 / L5-03 Unity half)
- DFMirrorUI.dll exports per-texture outcome counters (`DFUI_TexCopies/TexBusy/TexAbandoned(tex)`, `DFUI_LastAcquire`).
  A copy skipped on a busy mutex is queued again (the same image) next frame. `WAIT_ABANDONED` is never copied nor released:
  the reader closes both UI textures and reopens them on the next uiGeneration / uiName (R2-3 renewal), or after 5 s for a
  writer that never renews. An older DFMirrorUI.dll without the counters falls back to fire-and-forget.

### Sun "unknown" (W4-D, L5-02)
- Reader: `sunDirection` all zero / non-finite with timeOfDay outside 0..24, OR the no-planet default `(0,-1,0)` with
  `timeOfDayHours < 0`, is "unknown": the last known sun direction is kept (a mid-afternoon clock sun before the first known one).
  All zero WITH a valid timeOfDay still derives the sun from the clock (as documented above). The writer is unchanged (still sends
  `(0,-1,0)` / -1 when no planet is registered); sending `(0,0,0)` instead would work the same.

### Parts / effects (W4-E)
- Part extras +368 `materialShaders[1..3]` are read: each submesh is styled by ITS material's shader (sfx / ghost / glow submesh on a
  standard mesh, or the reverse); a mixed mesh keeps shadows for its solid submeshes.
- Effects: batch flag bit0 (HDR) draws the batch with colour x2 (`MirrorEffects.hdrScale`); decal flag bit0 (static-only) skips the
  pixels inside the bounds of up to 4 nearby actors (min.y + 6 cm, so the floor under them keeps the splat).
- Player builds hide placeholder capsules / item cubes (`-dfMirrorPlaceholders` shows them; the editor always does).

## v1.6 modern ocean (2026-10-28; minorVersion 6, no offset moved)
Header 480..503, zero from older writers (a v1.5 reader ignores them):
| off | type | field |
|---|---|---|
| 480 | u32 | oceanMode: 0 normal (flat water, today's game), 1 modern (the server runs `dfhost.ocean=modern`) |
| 484 | u32 | oceanSeed: the server's wave seed (DF Ocean Wave Set v1, rebuild64/dx11_dev/src/ocean_wave.hpp) |
| 488 | f32 | oceanScale: the server's amplitude scale (1 = ~1.2 m significant waves) |
| 492 | u32 | oceanFlags: bit0 = the wave set is valid (seed / scale meaningful); bit1 (round 7, 2026-10-28) = the local character is ABOARD a hull (on a deck or attached at the helm): the reader must not push the camera clear of the wave surface nor switch to the underwater look (the client draws the deck on the wave and its eye rides it) |
| 496 | f64 | oceanWaveTime: seconds of the server's UTC day at this frame (the clock the client's physics used: ocean_wave.hpp waveTime) |
The client learns mode / seed / scale / clock after login from the server's `[ocean] ...` machine line (DfUiOcean -> SFJNStub.log
channel "DF64Ocean" -> native/middleware/ocean_state.hpp). In modern mode `waterSurfaceY` (412) is the WAVE surface at the eye and
`cameraUnderwater` follows it. Reader: `MirrorHeader.OceanModern`; `MirrorOcean` (Project_ocean) then switches Crest's FFT sea
components off and drives Crest's animated waves from the same formula (`DFOceanWaves.cs` + `Shaders/DFOceanGerstnerInput.shader`,
phases from oceanWaveTime), and no longer offsets swimmers / ships (their mirrored poses already ride the waves in the physics).

### Round 7 (2026-10-28): sailing frame / wave visual
Ships on a modern server are two things on the writer side: the SAILING FRAME (the engine pose: flat sea level, yaw only, moved by
the ordinary flat-water boat controller or the server stream; Java, sensors, the server and `objectPose` only ever see this) and
the WAVE VISUAL (heave / pitch / roll from the shared formula over the hull footprint, `ocean_state.hpp hullWaveNow`, lightly
smoothed), applied ONLY to the DRAWN pose (`GameWorld::renderPose`) of the hull and of everyone aboard (deck walkers through the
same rigid transform, the attached captain / cannons through the visual attachment chain). The actor table therefore carries the
WOBBLING poses for ships (kind 5) and for the people on them; `MirrorOcean.ModernFrame` draws them as mirrored (no offsets of its
own) and only skips its camera push while oceanFlags bit1 is set. Nothing of the wave is ever streamed to the server.

### Storm swells (2026-10-28, reports/STORM_RAIN_UNDERWATER_2026-10-28.md; no offset moved, no version bump)
The server's sea weather drives the wave scale: its `[ocean]` line carries `ramp=<r0>,<r1>,<q0>,<q1> storm=<i0>,<i1>` (server UTC ms,
scale quanta of 1/256, storm percent; `ocean_wave.hpp rampQuantum` = smoothstep between the quanta). The writer evaluates the ramp at
the frame's server UTC and builds its wave set with scale = q / 256, so `oceanScale` (488) CHANGES DURING A RAMP (up to a few hundred
distinct values over ~45 s); a reader rebuilds its components from (seed, oceanScale) whenever it changes (Unity:
`MirrorOcean.RescaleModern`, no reset). The server's storm intensity also becomes the client weather the player sees (when the GM's
admin weather is off): `rainIntensity` / `stormIntensity` (176 / 184) follow it, so rain, overcast and the big swell arrive together.
oceanFlags bit1 ("aboard") now means the LOCAL character (or his mount) is on a deck / at a helm - it used to be set by anybody on any
nearby deck, which blocked the underwater look for a swimmer next to a crewed ship.

## v1.7 material shaders (2026-10-28; minorVersion 7, no offset moved)
Why: the part table carries one shaderName (material 0's) and the v1.5 part extras only the shaders of materials 1..3, so a reader
gave every material above 3 material 0's shader. Warships (and raft_large_01) have the lantern fire (`shadersfx_textureanim_64f.xml`)
as material 0, so 11 of their 14-15 hull / deck submeshes were drawn as additive, z-write-off, 8x8-atlas sfx (pale, see-through,
flickering hulls); "Warship 02" (r_Warship_02 = medium_warship_01, material 0 = armoursharp) looked right by luck.
v1.7 sends EVERY material's effective shader in a table inside the slot (covered by slotSeq), in the free tail of the actor
extras MiB:

Header 504..511 (zero = no table this frame; a v1.6 reader ignores them):
| off | type | field |
|---|---|---|
| 504 | u32 | materialShaderOffset: absolute offset of the table (slot base + 9.5 MiB = slot base + 9961472), 0 = none |
| 508 | u16 | materialShaderNameCount: names used (0..256) |
| 510 | u16 | materialShaderSlots: u16 entries per row (32) |

Table at materialShaderOffset:
- names: nameCount entries of 64 bytes (char, zero padded; max 63 characters), entry i at offset + i*64;
- rows at offset + 16384 (= 256*64): one row per PART TABLE ENTRY (row k = part k, parallel to the part table after the writer's
  capacity selection), materialShaderSlots u16 each; row[m] = index into the names of material m's effective shader (the part's
  global shader when it is on, else the material's own .xml shader as the client's VisualRenderer binds it), 0xFFFF = no entry
  (material index >= the mesh's material count or >= 32, or the per-frame name list was full): the reader keeps the v1.5 rule.
- capacity: 16384 + 4096 parts * 64 = 278528 bytes, ends at 9.5 MiB + 278528 < 10 MiB (part extras); the actor extras end at
  9 MiB + 5440 * 64 = 9785344 < 9.5 MiB.

Writer: native `mw_world.cpp` fills `Frame::materialShaderNames` / `Frame::partMaterialShaders` (one name list per frame), the
`MirrorWriter` copies names and the rows of the parts it writes (indices past the written names become 0xFFFF). Reader (native
`readSnapshot` / `Snapshot::materialShaderNames`, `partMaterialShaders`; `mirror_dump` prints "v1.7 shaders m0=.. m1=.."):
validated only when minorVersion >= 7, slots == 32, nameCount <= 256 and the rows fit the slot.
Unity: `MirrorSharedMemory` copies the table (double buffered, a malformed table is ignored rather than the frame),
`MirrorReader.PartMaterialShader` answers from the table first (`TableShader`), `MirrorPartState.tableSlot` = part table index + 1.

Reader guard (also for v1.5 / v1.6 writers): a material whose own shader the writer did not send (`MirrorReader.HasOwnMaterialShader`
false: no table entry, no part-extras entry for 1..3, no global shader) never inherits an EFFECT shader (shadersfx* / blended
no-z-write) from material 0; it is drawn by its texture's style (`MirrorPartSet`).

## Boss effects hand-over (2026-10-31; no shared-memory change, no version bump)
The pirate captain's spell effects (Research/Notes/PIRATE_BOSS_ABILITIES.md "Client event contract") reach the Unity player
without the native client: the Java client (override_ui `DfMirrorBossFx`, asked by `em` before the chat shows a line) consumes
every `[pb] ` notification (never shown in chat) and, with `DF64_UNITY_MIRROR=1`, appends each live one to
`%TEMP%\DF64BossFx_<client pid>.log` (truncated at the first line of a client run) as
`DFPB1 <unix ms when received> [pb] <event> ... [caster_actor=0x..] [target_actor=0x..] [boss_actor=0x..] [guid_actor=0x..]`.
The `*_actor` keys are the mesh objects' ENGINE GUIDs (= the actor table's actorId), learned from `DfMirrorLife.tick`
(one hook line: `DfMirrorBossFx.see`). Unity (`Assets/DFMirror/BossFx/Runtime`, HDRP client only): `BossFxChannel` finds the
client pid from `-parentHWND` (the owner of the game window), else the per-PID mirror name, else its parent process
(`-dfBossFxFile <path>` overrides) and polls the file every frame; `BossFxEvent` parses the lines; `MirrorBossFx` plays the
KriptoFX effects at the actors (by actorId, else the nearest NPC / player to the line's positions). `-dfNoBossFx` or
`boss_fx = 0` in DFMirrorVisuals.ini turns it off.


## HDRP character creator (2026-10-31; header bit7 + player scene declaration, no offset moved, no version bump)
Writer `native_unity30`. Old readers ignore bit7; old players have no declaration file, so nothing changes for them.
- Header flags (56) bit7 `creatorScene` (128): the eye is inside a streamed page matching `charcreator` (`zz_charcreator.lvl`,
  centre -1872 284 1872, radius 729; the same >= 100 m sphere test as the client scenes). Set in every mirror mode, also when
  the client still draws the creator itself (bit6). Client log: `creator scene on (header bit7); Unity draws it` / `...; the
  client draws it (client scene)`.
- Player scene declaration: `DFMirrorScenes.txt` next to the Unity player's exe (`DF64_UNITY_PLAYER`), one page-name pattern per
  line, `#` comments. Its patterns leave the DEFAULT client-scene list (`charcreator,dungeon` -> `dungeon`), so the client stops
  drawing those pages and shows Unity. An explicit `DF64_UNITY_MIRROR_CLIENT_SCENES` is used verbatim (operator override).
  The client logs the effective list once: `client scenes (the client draws these pages itself): dungeon`.
  `DFMirrorWorld.Build` writes the file only when the build holds the creator scene (`charcreator`); no file = fallback, the
  client draws the creator as before.
- READER (Project_hdrp): the creator page is its own scene `Assets/DFMirror/Creator/ZZ_CHARCREATOR.unity` (registry
  `Resources/DFMirrorCreator.txt`, the dungeon registry's format; `Tools\dungeons\export_creator.py` + `DFMirrorDungeons.BuildCreator`:
  the page's ~340 props + a Unity Terrain from the page's own terrain `terrain_a01.ter` with the world's TL_DF ground layers).
  `MirrorWorldStreamer` loads it ONLY while bit7 is set (it lies inside the world, under tile O15's ground at ~226 m) and then
  loads / requires no world tile (`CreatorMode`; a switch covers with the last frame like a jump). `MirrorCreatorStage` (on the
  scene root) lights it as a studio while the eye is inside: the one lamp becomes the key (9000 lux, 35 deg left of the camera,
  38 deg up), a rim spot behind the character nearest the view centre (= the selected race / the close-up), a weak on-camera fill,
  fixed exposure, dim low fog. The creator actors are the normal actor table (client-only creator meshes included, hair / parts /
  texture overrides / dye colours as for any character); the camera is the normal header camera (creator flights included).
  `-dfMirrorNoCreator` = no creator scene (then the declaration should not be shipped), `-dfMirrorNoCreatorStage` = scene without
  the studio rig, `-dfMirrorCreatorKeyLux <lux>`, `-dfMirrorCreatorMood <ev>`.
- Pass 2 (2026-10-31, still no protocol change): `DFMirrorCreatorSet` builds a purpose-built set into the creator scene around the
  creator flow's line-up (`DfCharCreate` / `cc_lineup.properties` default frame -1872 / 1872, floor 219.40). It has a stone dais, the six race
  banners, the Chaldean arch with the Eanna statue, colonnades and braziers, and the page props inside it are left out. `MirrorCreatorStage`
  now uses the dusk sun behind the arch as the one main light (rim light, volumetric god rays) plus a camera-relative key, a focus rim, a fill, flickering
  fire lights with embers, ground mist, dust motes, wind on the banners, depth of field from the focus distance, a subtle camera drift, and a lower
  indirect light for contrast. Switches: `-dfMirrorCreatorNoDof`, `-dfMirrorCreatorNoSway`. Set coordinates for the flow:
  `Research/Notes/CHARACTER_CREATION_DESIGN.md` "Stage".


## Graphics settings channel (2026-11-01; Java -> Unity file, no shared-memory change, no version bump)
Options > Graphics (HDRP) (override_ui `DfUiHdrpGraphicsWindow`, model `DfMirrorGraphics`; the Options menu entry exists only with
`DF64_UNITY_MIRROR=1`) sends the Modern client's graphics settings to the Unity player LIVE, the same way as the boss effects:
- File: `%TEMP%\DF64MirrorGraphics_<client pid>.ini`, UTF-8 `key = value` lines, `#` comments (first line
  `# DF64 mirror graphics settings v1 ... rev N`). The Java client writes the WHOLE set to `<file>.tmp` and renames it over the file
  (never a partial file) at GUI start (drd) and after every change (preset, toggle, choice, every slider step, Options > Video
  Apply for the gamma). Files of old runs (> 1 day) are deleted.
- Persisted by Java in the play folder: `dfmirror_graphics.properties` (only the keys the player set; DfPrefsIO.writeFile, `.bak`).
- Reader (Project_hdrp `Assets/DFMirror/Runtime/Hdrp/MirrorGraphics.cs`, `MirrorGraphicsChannel` installed by MirrorBootstrap):
  client pid as BossFxChannel (`-parentHWND` owner, `-dfMirrorName` suffix, parent process); `-dfMirrorGraphicsFile <path>`
  overrides, `-dfNoMirrorGraphics` ignores the channel. Polls the file's write time / size every 0.5 s, re-applies on change.
  Keys that are `DFMirrorVisuals.ini` keys (`volumetric_clouds`, `lod_bias`, `footprints`, ...) are layered over the ini
  (`MirrorVisualSettings.SetOverrides`; `contact_shadows` -> `hdrp_contact_shadows`, `god_rays` -> `light_shafts`); the rest is
  applied by MirrorGraphics. No file = the ini / command line as before.

| key | values (default) | Unity effect |
|---|---|---|
| hdrp_preset | low / medium / high / ultra (high) | `MirrorQuality.Apply` + `MirrorHd.ApplyQuality`; the keys below then apply on top. Java's preset buttons also set every key below |
| render_scale | 50..100 % (100) | HDRP software dynamic resolution (enabled in DF_HDRenderPipelineAsset, 33..100 %); camera `allowDynamicResolution` only below 100. Ignored with DLSS / FSR 2 (their mode sets the scale) |
| upscaler | taau / dlss / fsr2 / fsr1 / bicubic (taau) | taau / fsr1 / bicubic: `DynamicResolutionHandler.SetUpscaleFilter` (TAAU, EdgeAdaptiveScalingUpres = FSR 1, CatmullRom). dlss / fsr2 (2026-11-01): NVIDIA DLSS / AMD FSR 2 through HDRP's advanced upscalers (modules `com.unity.modules.nvidia` / `.amd`, asset list [DLSS, FSR2], DLSS on, mip bias on, DX11): camera `allowDynamicResolution` on, `allowDeepLearningSuperSampling` / `allowFidelityFX2SuperResolution` for the chosen one only, custom quality + custom attributes + optimal settings (FSR 2: BOTH UseCustomQualitySettings and UseCustomAttributes, the HDRP 17.0.3 quirk). Fallback when the GPU cannot run it (`HDDynamicResolutionPlatformCapabilities.DLSSDetected` / `FSR2Detected`): dlss -> fsr2 -> taau at the mode's scale. Leaving DLSS / FSR 2 puts our User scaler slot back. HDRP turns the camera's AA off under them. Log: `[DFMirror] upscaler: requested X, using Y (...; dlss=0/1, fsr2=0/1)`. STP is not selectable (software DRS) |
| upscaler_quality | quality / balanced / performance / ultra_performance (quality) | DLSS: MaximumQuality / Balanced / MaximumPerformance / UltraPerformance; FSR 2: Quality / Balanced / Performance / UltraPerformance (~67 / 58 / 50 / 33 %); the TAAU fallback renders at the same share |
| upscaler_sharpness | 0..100 % (50) | `deepLearningSuperSamplingSharpening` / `fidelityFX2SuperResolutionSharpening` (FSR 2 sharpening on above 0) |
| aa | smaa / taa / fxaa / off (smaa) | `HDAdditionalCameraData.antialiasing` |
| shadow_quality | low / medium / high / ultra (high) | sun / moon shadow resolution tier (`SetShadowResolutionLevel`) + 2 / 3 / 4 / 4 cascades |
| shadow_distance | 100..1500 m (1000) | `HDShadowSettings.maxShadowDistance` (still capped at the far plane) |
| volumetric_fog, volumetric_quality | 0/1 (1), low / medium / high (medium) | Fog `enableVolumetricFog` + `quality`, camera Volumetrics frame setting |
| volumetric_clouds, cloud_quality | 0/1 (1), quality / performance (quality) | ini key (Clouds() per frame), VolumetricClouds frame setting, `cloudSimpleMode` |
| ssr, ssao, contact_shadows | 0/1 (1, 1, 0) | volume components active + the camera's SSR / SSAO / ContactShadows frame settings (contact also on the sun) |
| view_distance | 50..200 % (100) | camera far plane = header farPlane x scale (MirrorCamera) |
| detail_distance, vegetation_density | 25..250 % (100), 0..100 % (100) | `Terrain.detailObjectDistance` (x the tile's own) / `detailObjectDensity`, live and per loaded tile |
| lod_bias | 1.0..6.0 (3.0) | ini key `lod_bias` (MirrorHd.VegetationLod per frame; preset floors as before) |
| effects_intensity | 0..200 % (100) | x `MirrorFx.QualityScale` (new world-effect fields) and the regional / Alfar strengths (MirrorAtmosphere.RefreshStrengths) |
| ground_weather_layer, footprints, god_rays | 0/1 (1) | ini keys (per-frame readers: MirrorHdGroundFx, MirrorHdFootprints, MirrorHdWeather light shafts) |
| motion_blur, depth_of_field | 0/1 (0, 1) | camera MotionBlur / DepthOfField frame settings (a mild runtime MotionBlur volume) |
| vsync, fps_cap | 0/1 (0), 0 = auto (monitor refresh / -dfMirrorFps), 30..240, 1000 = unlimited | `QualitySettings.vSyncCount`, `MirrorPerf.SetUser` (pacing to the client stays) |
| gamma | 0.5..2 (1.0) | the game's Options > Video gamma: LiftGammaGain gamma offset (w = (g - 1) x 0.6) on the runtime volume |
| perf_hud | off / simple / detailed (simple) | the top-right performance readout (Java only); `off` = Unity stops writing the stats file below |

Log line per applied set: `[DFMirror] graphics settings rev N: ...` in Player.log.

**Capabilities file (Unity -> Java, 2026-11-01).** `MirrorGraphicsChannel.WriteCaps` writes
`%TEMP%\DF64MirrorGraphicsCaps_<client pid>.json` (same client pid as the settings file; with `-dfMirrorGraphicsFile <f>`:
`<f>.caps.json`) once HDRP is up (frame 3+) and again only if a value changes, temp file + rename:
`{"version": 1, "dlss": true|false, "fsr2": true|false, "gpu": "<SystemInfo.graphicsDeviceName>", "vendor": "...", "api": "Direct3D11", "unity_pid": n}`.
Java (`DfMirrorGraphics.readCaps`) reads it when the window is built: an upscaler reported unsupported is skipped by the
Upscaler button (a saved one shows "- n/a"; Unity falls back anyway), the GPU / support line is shown under the presets.
Missing file = everything offered. Old caps files (> 1 day) are deleted with the old settings files. With DLSS / FSR 2 the
window greys the render scale and AA rows; without them the mode / sharpness rows.

**First-person layer under DLSS / FSR 2 / TAA (2026-11-01).** `MirrorHdFpLayer` (BeforePostProcess custom pass) clears depth only
(not stencil), draws layer 26 with the layer camera's near-0.01 projection shifted by the main camera's jitter of the frame
(`HDCamera.taaJitter`), marking the hand pixels with stencil UserBit0; `Resources/DFMirrorFpLayerMerge.shader` then restores
the world depth elsewhere (from the depth pyramid), sets the hand pixels to the near plane and writes motion vector 0 there.
The layer camera has AA none and DRS / DLSS / FSR 2 off.

**Credits.** NVIDIA DLSS attribution (NVIDIA RTX SDKs licence) and the AMD FSR 2 MIT notice: `THIRD_PARTY_NOTICES.txt` next to
`DFMirror.exe` (written by `DFMirrorHdrp.BuildPlayer`, which also logs whether `nvngx_dlss.dll`, `NVUnityPlugin.dll` and
`AMDUnityPlugin.dll` are in the build), a credit line at the bottom of Options > Graphics (HDRP), and Credits in the launcher's
Settings drawer. There is no Unity splash (the player is embedded in the client); NVIDIA logos would need NVIDIA's approval.

## Performance stats channel (2026-11-01; Unity -> Java file, no shared-memory change, no version bump)
In the HDRP mirror client the Unity player draws the 3D world and the native renderer only the UI, so the game's own FPS
(`hip.axc`, the chat title's "FPS") and any overlay hooked into the native present measure only the UI. The Unity player reports
the world's real numbers:
- Writer: Project_hdrp `Assets/DFMirror/Runtime/Hdrp/MirrorStats.cs` (`MirrorStats`, installed by MirrorBootstrap; `-dfNoMirrorStats` = off).
- File: `%TEMP%\DF64MirrorStats_<client pid>.json` (client pid as the graphics channel; with `-dfMirrorGraphicsFile <f>`:
  `<f>.stats.json`), rewritten every 0.5 s (temp file + rename), deleted when the player quits. Not written while the graphics
  channel's `perf_hud = off`, or without a client pid.
- Content: `{"version": 1, "seq": n, "fps": 112.4, "frame_ms": 8.90, "cpu_ms": 7.12, "gpu_ms": 6.03, "out_w": 2560, "out_h": 1440,
  "render_w": 1707, "render_h": 960, "scale": 0.667, "upscaler": "dlss", "mode": "quality", "aa": "dlss", "client_scene": false, "unity_pid": n}`
  - `fps`, `frame_ms`: frames / average unscaled frame time over the last 0.5 s.
  - `cpu_ms`, `gpu_ms`: `FrameTimingManager` averages over the same window (main-thread CPU time, else total CPU frame time; GPU
    frame time). `-1` = not measured (driver / GPU without timing queries, or a player built without Player Settings
    "Frame Timing Stats" - `DFMirrorTools` build settings and ProjectSettings switch it on).
  - `out_w/h`: the player's window; `render_w/h` = window x `scale` (`DynamicResolutionHandler.GetCurrentScale()` while dynamic
    resolution runs, also for DLSS / FSR 2, else 1).
  - `upscaler`: `MirrorGraphics.UpscalerUsed` after the fallback (dlss / fsr2 / taau / fsr1 / bicubic / cas) or `native` at 100 %
    without DLSS / FSR 2; `mode`: the DLSS / FSR 2 mode (`upscaler_quality`), else empty; `aa`: the AA setting (or the upscaler).
  - `client_scene`: header bit6 seen (Unity idles at 5 fps while the client draws its own scene).
- Reader: override_ui `DfUiPerfHud` (only with `DF64_UNITY_MIRROR=1`; driven from `DfUiMode.frame`), polls every 0.5 s; a small
  card in the top-right corner (under the minimap when the minimap covers that corner, rechecked every second) on the HUD layer
  `bcs.bAH`. Simple: `112 FPS   8.9 ms`. Detailed adds `GPU 6.0 ms   CPU 7.1 ms`, `DLSS Quality   1707 x 960 (67 %)` and
  `Ping 42 ms` (`hip.ids`). Unmeasured fields are left out; stats older than 3 s hide the card; with `client_scene` it shows the
  client's own frame rate. Options > Graphics (HDRP) "Performance readout" (`perf_hud`). The plain DX11 client is unchanged.
