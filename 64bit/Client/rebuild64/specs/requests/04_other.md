<!-- Assembled 2026-10-24 from read-only research (Claude, coordinator + six research forks). Nothing was built, run or launched. Index and implementation order: rebuild64\REQUEST_SPECS.md. -->

# Group 4: everything else (sensors, containment, camera info, timers/missiles, system, terrain editor)

Parts: **4A** sensors (512), containment (2816), camera info kfx 0x6f, abstract bases lyx/aeq; **4B** timer/missile (2304), system (3840), terrain editor (4096); **4C** physics-owned requests, listed only.

# 4A. sensor requests (family 512), containment queries (family 2816), camera info (kfx 0x6f)

Fork OTHER-A, 2026-10-24. Read-only research of the unpatched `sfmiddleware_backup_pre_borderless.dll` (`mw`, base
0x00A30000), Ghidra `Source\native\sfmiddleware\functions`, decompiled Java `Source\java_1048debug`, and the dfhost
emulation note `Source\notes\sensor_service_impl.md` (sphere/AOI semantics proven against the real server Java).
Not covered here (physics agent): `diu` 0xa0 SFPhysicsStateSensorRequest (-> 0xd5 `hyz`, Java 518) and `ijh` 0x244
physics positional sensor (-> 0x245 `bcq`, Java 527). The physics-dependent sensors 0xa1/0x180/0x20c/0x29f/0x209 are
specified only as far as bookkeeping and their interface to `PhysicsWorld`.

Tags: [D] disassembly (dispatch tables decoded by walking the jump tables of 0130b960 / 0132c880 / 01311f90),
[G] Ghidra pseudocode, [J] Java, [I] inferred.

## A. Common model

### A.1 Native request header (all families) [G, D for +0x22]
`+0x08` RequestingObjectGUID (`ada`), `+0x10` ConditionalReceipt (`jse`), `+0x18` request GUID, `+0x20` Receipt (`awP`),
`+0x22` u16 proxy id. Fields start at +0x28 in class-hierarchy order (each level in proxy-wire order, natural alignment).
The rebuild never needs these offsets (it uses the typed `px::P<id>` structs); they are listed to read the handlers.
- Sensor family: offsets verified against `0130e2a0` (fpk: +0x28 AssignGUID, +0x29 ReportObjectRemove, +0x30 SensorGUID,
  +0x38 Length ... +0x88 StartDirection all match).
- Containment family: the computed offsets are **+4 too low**; the table below already adds 4 (verified in `0132ddc0` dho and
  `0132d100` czo). The 4 bytes at +0x2c of the gcc level are unexplained [G].

### A.2 SFSensorRequestManager (dispatcher `0130b960`, receipt `0130b860`) [D/G]
- One switch per request on +0x22; handler result -> `0130b860(mgr, result, req)`: proxy **0xd0 `fwe`** (Java 512) with
  ada, pt = request GUID, **ckF = mgr+0x28** (the sensor GUID the handler created/touched; reset to -1 per request), cW.
  Sent when Receipt, or ConditionalReceipt and cW != 0. The Java creators read the real sensor GUID from ckF
  (`izh`/`ksm`/`hiv` "ReportSensorGUID", spawnpoints use their own `ab`).
- Sensor GUID: `AssignGUID` true -> GUID service `0120b1c0` vtbl+4 generates one; false -> request `SensorGUID` (`ab`).
- Sensors live in the scene's sensor manager (`.\Scenegraph\Manager\SFSensorManager.cpp`, run `01273c10`:
  "SensorManager_run", "checkSphereSensors", "checkAreaOfInterestSensors"), evaluated once per engine tick [I: every
  frame on the client]. Data responses are created by the evaluation, not by the request handler, and are routed by ada
  (`SFObjectSpaceManager` -> `receiveResponse` of the creator) through `recvResponses` (root 0xc0).
- Proxy-id aliases handled by the same functions: 0x5a9..0x5ac (sphere/AOI), 0x67e/0x680/0x685/0x686/0x687 (AOE/DOI),
  0x398/0x3af (other sensor classes outside root 78) [D].
- Java response ids (fdI) are not always the request id: kef 517 -> `dit` 516, fpk 518 -> `bxg` 517, diu 519 -> `hyz` 518,
  jgd 520 -> `wo` 519, ela 522 -> `im` 521, pd 524 -> `jna` 524 [J: izh/ksm/hiv/lob receiveResponse switches]. The native
  only chooses the proxy class; `toJava` creates it with `<init>()V`, which sets fdI.

### A.3 SFContainmentRequestManager (dispatcher `0132c880`, receipt `0132c780`) [D/G]
- Synchronous queries: the handler runs under the scene lock (`01216e30`/`01216de0`), computes, and posts the typed result
  immediately (next `recvResponses` drain). Results carry ada, pt = request GUID, cW; ckF = 0.
- Afterwards the receipt `0132c780` posts proxy **0xc6 `ili`** (base response, ckF 0) when Receipt, or ConditionalReceipt and
  cW != 0.
- Typed result proxies: 0xc7 `cfi` 4865 (disc), 0xc8 `bpi` 4866 (line), 0xca `gtz` 4867 (sphere), 0xc9 `bwu` 4868
  (ray-object), 0x23b `dap` 4869 (GUID list), 0x30d `cjl` 4870 (multi-line), 0x3bc `emk` 4871 (visibility), 0x57f `anm` 4872
  (sphere sweeps), 0x58a `jjq` 4873 (box grid). gej 0x75 posts none.
- Broadphase: the world sphere tree (scene+0x1b4 -> +0xc; also world+0x150 for the area-load sensor) via 012e9650 (line),
  012e97c0/012ea6a0 (sphere), 012ea330 (sweep), 012ea860 (vertical rays). Narrow phase: the object's default collision
  scheme (obj+0x10 -> +0x38, scheme type 0x27 SFCollisionSchemeObject, vtbl+0x54 line test, vtbl+0x18 is-trimesh) or its
  bounding sphere (ContainmentPlace 1).

### A.4 Dependency on the collision world (interface for the physics agent)
Line sweep (fpk), all containment queries, AOE occlusion rays and the camera water sensor need a world query service the
physics chunk is building anyway. Proposed minimal interface (new, rebuild-side, not original):
```
struct SceneHit { uint64_t engineGuid, ownerGuid; int32_t resourceType, hitLocation, triangle; float distance, surfaceAngle; Vec3 point; };
struct SceneQuery {
  // place 0 = collision schemes (terrain AABB trees, prop schemes, actor sphere collections), 1 = bounding spheres
  virtual void sweepLine(Vec3 origin, Vec3 dirUnit, float length, int place, uint32_t ignorePhysicsTypes,
                         std::span<const uint64_t> exclude, bool front, bool back, bool liquids, bool nearestOnly,
                         std::vector<SceneHit>& out) = 0;
  virtual void overlapSphere(Vec3 c, float r, std::vector<uint64_t>& objects) = 0;           // broadphase only
  virtual bool rayObject(uint64_t object, Vec3 origin, Vec3 dir, SceneHit& hit) = 0;         // one trimesh
  virtual float distanceToLiquid(Vec3 p, float maxDist, int& liquidType) = 0;
};
```
Until it exists, the SensorManager can answer with empty hit lists (Java handles "no hits": `hiv` -> `ilE.DL()`, `bpi`
with empty arrays), which is honest and does not block world entry. Hit `Position` for the line-sweep sensor is the
**object origin**, not the hit point [G 01276000].

### A.5 Implementation shape (rebuild64)
- New `native/middleware/mw_sensors.hpp/.cpp`: `SensorManager` (map GUID -> sensor variant {LineSweep, PositionalReport,
  AreaLoad, Sphere, AOI, AOE, ObjectLife, PhysicsBacked...}), `tick(gameTime)` after physics/camera, posting responses
  through the existing `post` path (root 0xc0); `ObjectLoadListener` (0x179) as a single callback GUID.
- New `native/middleware/mw_containment.cpp`: synchronous queries over `SceneQuery`.
- `mw_engine.cpp`: route 0x9c..0x9f, 0xa1, 0x179, 0x180, 0x1a4, 0x209, 0x20c, 0x290, 0x29f, 0x33a..0x33e, 0x39c, 0x48f,
  0x5a9..0x5ac, 0x5ba, 0x67d..0x687 to `SensorManager`; 0x73..0x77, 0x23a, 0x30a, 0x3bd, 0x57e, 0x588 to containment;
  0x52c/0x52d as explicit no-ops; abstract bases to the logged default.
- `mw_camera.cpp`: replace the kfx report with the `cwr` builder.
- Priority for "enter the world": **0x1a4 `pd` area load (load screen gate)**, **0x179 `ela` object load**, then 0x9f
  positional report, 0x9e line sweep (target info), 0x6f camera info, 0x74 line and 0x76 ray-object containment.

## B. Requests

### 0x53 (83) `lyx` SFEnvironmentRequestBase (lyx) (Java id 1792)
- Status: abstract base, unhandled (correctly). Dispatch: no case in 013183f0 -> "Unknown Environment Request: " log, no receipt [D].
- Response: none.
- Senders / usage [J]: never instantiated as a concrete request.
- Header GUIDs besides ada: lCn (ada = RequestingObjectGUID +0x08, ConditionalReceipt +0x10, request GUID +0x18, Receipt +0x20, type +0x22).

| # | Java | original name | type | wire presence | native x86 off | meaning / units |
|---|---|---|---|---|---|---|
| 0 | V | AssignGUID | Z |  | 0x30 | AssignGUID (bool) |

Handler behaviour:
1. Never sent. If it arrives: log once per id and drop (no receipt), as the original default branch.
- Maps to: mw_engine.cpp default branch (Unimplemented report is fine).
- Confidence: D (dispatch [D] from the 0130b960/0132c880/01311f90 jump-table walk; field names [G] from the proxy reflection functions; native offsets [I] layout rule, checked against handler reads where cited). Difficulty: S (nothing to do).

### 0x6d (109) `aeq` SFCameraRequestBase (aeq) (Java id 2048)
- Status: abstract base, unhandled (correctly). Dispatch: no case in 01311f90 -> "Unknown Camera Request: " (SFCameraRequestManager.cpp:152), no receipt [D].
- Response: none.
- Senders / usage [J]: never instantiated.

| # | Java | original name | type | wire presence | native x86 off | meaning / units |
|---|---|---|---|---|---|---|
| 0 | anu | CameraGUID | SFGUID |  | 0x28 | CameraGUID |

Handler behaviour:
1. Never sent; log + drop.
- Maps to: mw_camera.cpp default.
- Confidence: D (dispatch [D] from the 0130b960/0132c880/01311f90 jump-table walk; field names [G] from the proxy reflection functions; native offsets [I] layout rule, checked against handler reads where cited). Difficulty: S (nothing to do).

### 0x6f (111) `kfx` SFCameraInfoRequest (Java id 2050)
- Status: routed but reported (mw_camera.cpp returns -1). Dispatch: 01311f90 case 0x6f -> 01312350; NO receipt call after it (the dispatcher skips 01311e90 for this id) [D].
- Response: 0xbf `cwr` (Java 2306) always posted by the handler: ada, pt = request GUID, cW 0 or -5 (camera not found, "Could not find the camera for camerainfo!."); with bit 1: Position (camera vtbl+0x10), Rotation = camera+8..+0x14, Active = camera[0x21] byte, ViewMatrix/ProjectionMatrix/InverseViewMatrix/InverseProjectionMatrix (16 floats each, from camera+0x140, +0x180, +0x1c0 and D3DXMatrixInverse(+0x1c0)); with bit 2: ContainsRayInfo = 1, RayOrigin = camera+0x1b0 (inverse-view translation), RayDirection = ndc.x*row0 + ndc.y*row1 + row2 of camera+0x180 (not normalised), ndc = ((2*ScreenX/vpW - 1)/P._11, -(2*ScreenY/vpH - 1)/P._22) with vpW/vpH = camera+0x330/+0x334.
- Senders / usage [J]: gqz SFCamera, hll SFEventSFXManager, bkm (receivers gqz/hll case 2306).

| # | Java | original name | type | wire presence | native x86 off | meaning / units |
|---|---|---|---|---|---|---|
| 0 | anu | CameraGUID | SFGUID |  | 0x28 | CameraGUID |
| 1 | kpM | CameraInfoRequestType | I |  | 0x30 | CameraInfoRequestType bits: 1 matrices/pose, 2 screen ray |
| 5 | erQ | ScreenX | I |  | 0x34 | ScreenX (pixels) |
| 6 | erR | ScreenY | I |  | 0x38 | ScreenY (pixels) |

Handler behaviour:
1. Allocate cwr, copy ada/pt; find camera (-5); fill per bits; post. Return value is ignored (no receipt).
- Maps to: mw_camera.cpp (camera view/projection already computed by GameWorld) -> post cwr through the render-response queue (root 0xc0).
- Confidence: G (dispatch [D] from the 0130b960/0132c880/01311f90 jump-table walk; field names [G] from the proxy reflection functions; native offsets [I] layout rule, checked against handler reads where cited). Difficulty: S (all data exists in the camera manager; only the matrix order (row-major D3D) and copy order need checking).

### 0x72 (114) `gcc` SFContainmentRequestBase (gcc) (Java id 2816)
- Status: abstract base, unhandled (correctly). Dispatch: no case in 0132c880 -> "Unknown Containment Request: " log, no receipt [D].
- Response: none.
- Senders / usage [J]: never instantiated.

| # | Java | original name | type | wire presence | native x86 off | meaning / units |
|---|---|---|---|---|---|---|
| 1 | hdj | ContainmentPlace | I |  | 0x28 | ContainmentPlace: 0 = test against collision schemes (scheme type 0x27 SFCollisionSchemeObject, trimesh/AABB); 1 = test against object bounding spheres only (objects with the +0x34 visible/active flag) [G 0132ddc0] |

Handler behaviour:
1. Never sent; log + drop.
- Maps to: new `ContainmentQueries` (mw_containment.cpp).
- Confidence: D (dispatch [D] from the 0130b960/0132c880/01311f90 jump-table walk; field names [G] from the proxy reflection functions; native offsets [I] layout rule, checked against handler reads where cited). Difficulty: S.

### 0x73 (115) `lou` SFDiscContainmentRequest (Java id 2821)
- Status: unhandled (server jvv / ksp only). Dispatch: 0132c880 case 0x73 -> 0132f570 (scene lock 01216e30 around it) [D]; receipt 0132c780 (receipt 0xc6 `ili`: ada, pt, ckF = 0, cW; Receipt -> always, ConditionalReceipt -> only cW != 0) [G]; the typed result is sent independently of both flags.
- Response: 0xc7 `cfi` (Java 4865: HitLocations, ObjectGUIDs, OwnerObjectGUIDs, Positions, ResourceTypes) [G].
- Senders / usage [J]: jvv, ksp (server).

| # | Java | original name | type | wire presence | native x86 off | meaning / units |
|---|---|---|---|---|---|---|
| 1 | hdj | ContainmentPlace | I |  | 0x28 |  |
| 2 | liF | DiscAngle | F |  | 0x30 | DiscAngle (rad, sector) |
| 3 | lpx | DiscCenter | SFVector3 |  | 0x34 | DiscCenter |
| 4 | lpw | DiscContainmentRequestType | I |  | 0x40 | RequestType bits 1/2/4 (hsy/hsz/lpv) |
| 5 | lpy | DiscDirection | SFVector3 |  | 0x44 | DiscDirection |
| 6 | dvV | DiscNormal | SFVector3 |  | 0x50 | DiscNormal |
| 7 | dpc | DiscRadius | F |  | 0x5c | DiscRadius |
| 9 | eiK | IgnoreObjectGUIDs | [SFGUID |  | 0x60 | IgnoreObjectGUIDs |
| 10 | glW | IgnorePhysicsTypes | I |  | 0x70 | IgnorePhysicsTypes |
| 11 | lpz | NumRayTests | I |  | 0x74 | NumRayTests |

Handler behaviour:
1. Broadphase 012e97c0 over the sphere tree, narrow 012ea6a0; objects inside the disc sector (angle around direction in the plane with normal) and reachable by NumRayTests rays -> cfi.
- Maps to: ContainmentQueries over SceneQuery.
- Confidence: G (dispatch [D] from the 0130b960/0132c880/01311f90 jump-table walk; field names [G] from the proxy reflection functions; native offsets [I] layout rule, checked against handler reads where cited). Difficulty: M (server-only use).

### 0x74 (116) `dho` SFLineContainmentRequest (Java id 2818)
- Status: unhandled (many client users: targeting line, 2D flash, kme ground probes, spell line harvesters, beo). Dispatch: 0132c880 case 0x74 -> 0132ddc0 [D]; receipt 0132c780 (receipt 0xc6 `ili`: ada, pt, ckF = 0, cW; Receipt -> always, ConditionalReceipt -> only cW != 0) [G]; the typed result is sent independently of both flags.
- Response: 0xc8 `bpi` (Java 4866) ALWAYS posted from the handler: ada, pt = request GUID, ckF 0, cW 0; arrays Distances, HitLocations, HitSurfaceAngles, HitTriangles, ObjectGUIDs, OwnerObjectGUIDs, Positions (hit points), ResourceTypes. Empty arrays when the broadphase found nothing.
- Senders / usage [J]: kme (two 10 m probes up/down from body+1 m, hdj 0, erM 2, erN 2), SFSpecialEffectTargetingLine, SFSpecialEffect2DFlash, axc, beo, bkm, bmy, fhk, gun, hbc, hwj, hxe, icm, iko, jbq, jul, lnn, mbv.

| # | Java | original name | type | wire presence | native x86 off | meaning / units |
|---|---|---|---|---|---|---|
| 1 | hdj | ContainmentPlace | I |  | 0x28 | ContainmentPlace (native +0x28): 0 collision schemes, 1 bounding spheres |
| 3 | erT | IgnoreInvisible | Z |  | 0x30 | IgnoreInvisible (+0x30): skip objects whose obj+0x34 flag is clear |
| 4 | erM | LineContainmentRequestType | I |  | 0x34 | LineContainmentRequestType (+0x34): 1 = nearest hit only (start best = FLT_MAX), 2 = all hits; other -> log "Unknown way to check the line", empty result |
| 5 | erN | LineCreationType | I |  | 0x38 | LineCreationType (+0x38): 1 from screen ScreenX/Y through the active camera (scene+0x19c; none -> -1 "No active camera", no result), 2 Origin + Direction, 4 Origin + Rotation (forward of the quaternion, 0125e0b0); else -1 "Unknown way to create line!" |
| 7 | eiL | Visualize | Z |  | 0x3c | Visualize (+0x3c): debug line render object (00fa2e40) |
| 8 | erP | CheckBackside | Z | present if 0x3 | 0x3d | CheckBackside (+0x3d) -> test flag 2 |
| 9 | erO | CheckFrontside | Z | present if 0x3 | 0x3e | CheckFrontside (+0x3e) -> test flag 1 |
| 10 | erS | CheckLiquid | Z | present if 0x3 | 0x3f | CheckLiquid (+0x3f): false -> skip physics objects of type 2/4/8 (liquids) |
| 11 | Direction | Direction | SFVector3 | present if 0x6 | 0x40 | +0x40 (normalised by the handler) |
| 12 | Length | Length | F | present if 0x7 | 0x4c | +0x4c (m) |
| 13 | GS | Origin | SFVector3 | present if 0x6 | 0x50 | Origin +0x50 |
| 14 | Rotation | Rotation | Ljei | present if 0x4 | 0x5c | +0x5c quaternion |
| 15 | erQ | ScreenX | I | present if 0x1 | 0x6c | ScreenX +0x6c (pixels) |
| 16 | erR | ScreenY | I | present if 0x1 | 0x70 | ScreenY +0x70 (pixels) |

Handler behaviour:
1. Build the line: screen mode: ndc = (2x/vpW - 1)/proj._11, -(2y/vpH - 1)/proj._22; dir = ndc.x*invView.row0 + ndc.y*invView.row1 + invView.row2 (camera+0x180..0x1a8), origin = camera position (+0x1b0); normalise.
2. Broadphase: 012e9650(world sphere tree (scene+0x1b4)->+0xc, line, place) fills the candidate list mgr+0x2c..0x30.
3. Place 0: for each candidate with a collision scheme of type 0x27 (default scheme obj+0x10->+0x38; missing -> log "Object doesn't have a default collisionscheme") call scheme vtbl+0x54(obj, line, &hit, &tri/t, flags) (front/back flags); nearest mode keeps the smallest t; HitLocation from 012efac0 (body-part lookup with constants 1.3708/1.7708) and 012efdc0 (triangle/surface angle).
4. Place 1: ray vs bounding sphere (centre = obj position 16.16 + sphere offset, radius obj+0x94 sphere): t = |origin - c| - r (a distance approximation, not a true ray-sphere intersection [G]); accept t <= Length.
5. Append per hit: Position, Distance, ObjectGUID, Owner, ResourceType (obj+0xdc), HitLocation, triangle, surface angle; post bpi. Visualize draws a debug line.
- Maps to: ContainmentQueries::line using SceneQuery (collision.cpp AABB trees for terrain/props, actor sphere collections); camera matrices from mw_camera.cpp.
- Confidence: G (dispatch [D] from the 0130b960/0132c880/01311f90 jump-table walk; field names [G] from the proxy reflection functions; native offsets [I] layout rule, checked against handler reads where cited). Difficulty: L (needs the same collision world as physics; screen un-projection must match the D3D9 camera).

### 0x75 (117) `gej` SFRayContainmentRequest (Java id 2817)
- Status: unhandled (no 1048 sender). Dispatch: 0132c880 case 0x75 -> 0132cc20 [D]; receipt 0132c780 (receipt 0xc6 `ili`: ada, pt, ckF = 0, cW; Receipt -> always, ConditionalReceipt -> only cW != 0) [G]; the typed result is sent independently of both flags.
- Response: no typed response allocated in the handler [G]; it walks the hit objects' sensor lists (+0x68) [I: feeds sensors].
- Senders / usage [J]: none found.

| # | Java | original name | type | wire presence | native x86 off | meaning / units |
|---|---|---|---|---|---|---|
| 1 | hdj | ContainmentPlace | I |  | 0x28 |  |
| 2 | Direction | Direction | SFVector3 |  | 0x30 | ray direction |
| 4 | bT | ObjectGUID | SFGUID |  | 0x3c | ObjectGUID (creation type 4) |
| 5 | GS | Origin | SFVector3 |  | 0x44 | Origin |
| 6 | hgr | RayContainmentRequestType | I |  | 0x50 | RequestType: only bit 1 "Immediate" supported, else log |
| 7 | hgs | RayCreationType | I |  | 0x54 | RayCreationType 1 screen (camera), 2 origin+direction, 4 from object |
| 9 | erQ | ScreenX | I |  | 0x58 | ScreenX |
| 10 | erR | ScreenY | I |  | 0x5c | ScreenY |

Handler behaviour:
1. SFRay from screen/explicit/object; 012e9410 query; per hit object update its attached sensors.
- Maps to: receipt-only stub.
- Confidence: G (dispatch [D] from the 0130b960/0132c880/01311f90 jump-table walk; field names [G] from the proxy reflection functions; native offsets [I] layout rule, checked against handler reads where cited). Difficulty: S (no sender).

### 0x76 (118) `dkg` SFRayObjectContainmentRequest (Java id 2820)
- Status: unhandled (client: izh/bkm/gqn snap objects to a height object, epl, jpx, jxm). Dispatch: 0132c880 case 0x76 -> 0132ed40 [D]; receipt 0132c780 (receipt 0xc6 `ili`: ada, pt, ckF = 0, cW; Receipt -> always, ConditionalReceipt -> only cW != 0) [G]; the typed result is sent independently of both flags.
- Response: 0xc9 `bwu` (Java 4868: ddn IsIntersectings[], ddo HitPoints[], ddq IntersectionAngles[], ddp IntersectionTriNums[]) always posted; cW 0 ok, -5 object not found, -1 no / non-trimesh collision scheme. izh: Position.y = HitPoints[i].y when IsIntersecting.
- Senders / usage [J]: izh SFWorldMeshObject (ett = dkg.ets, WorldCoordinates = [own position], bT = height object from iln.aj()), bkm worldbuilder, gqn.

| # | Java | original name | type | wire presence | native x86 off | meaning / units |
|---|---|---|---|---|---|---|
| 1 | hdj | ContainmentPlace | I |  | 0x28 |  |
| 3 | bT | ObjectGUID | SFGUID |  | 0x34 | ObjectGUID: the object whose trimesh is tested (object map, then retired map) |
| 4 | ett | RayObjectContainmentRequestType | I |  | 0x3c | RequestType (dkg.ets constant) |
| 6 | etu | WorldCoordinates | [SFVector3 |  | 0x40 | WorldCoordinates SFVector3[] query points |

Handler behaviour:
1. Resolve object (-5); scheme must be SFCollisionSchemeObject (type 0x27, else -1) with a trimesh (vtbl+0x18, else -1 "Non-trimesh collision schme").
2. For each point: ray straight down (0,-1,0) from the point (ray origin/length per 0132f1xx [I]) against the trimesh; IsIntersecting, HitPoint, TriNum = triangle index / 3, angle = surface normal angle (0125dc20).
- Maps to: ContainmentQueries::rayObject over collision.cpp AABB trees (terrain = AABB tree, so terrain snapping works without dynamics).
- Confidence: G (dispatch [D] from the 0130b960/0132c880/01311f90 jump-table walk; field names [G] from the proxy reflection functions; native offsets [I] layout rule, checked against handler reads where cited). Difficulty: M (only needs the existing .sfc AABB reader and a ray-triangle test).

### 0x77 (119) `czo` SFSphereContainmentRequest (Java id 2819)
- Status: unhandled (client: bap SFAreaInstantEffectFO, cbb, ccs SFChatManager, enb, kr, mcg). Dispatch: 0132c880 case 0x77 -> 0132d100 [D]; receipt 0132c780 (receipt 0xc6 `ili`: ada, pt, ckF = 0, cW; Receipt -> always, ConditionalReceipt -> only cW != 0) [G]; the typed result is sent independently of both flags.
- Response: 0xca `gtz` (4867: EngineTotalTime, HitLocations, ObjectGUIDs, OwnerObjectGUIDs, Positions, ResourceTypes); bap case 4867.
- Senders / usage [J]: bap, cbb, ccs, enb, kr, mcg.

| # | Java | original name | type | wire presence | native x86 off | meaning / units |
|---|---|---|---|---|---|---|
| 1 | hdj | ContainmentPlace | I |  | 0x28 |  |
| 3 | eiK | IgnoreObjectGUIDs | [SFGUID |  | 0x30 | IgnoreObjectGUIDs (+0x30 vector) |
| 4 | eiI | NumRayObjectTests | I |  | 0x40 | NumRayObjectTests (+0x40; < 1 -> log "must be > 1") |
| 5 | dzf | ReachableFromCenter | Z |  | 0x44 | ReachableFromCenter (+0x44): require line of sight from the centre |
| 7 | eiH | SphereCenter | SFVector3 |  | 0x48 | SphereCenter (+0x48) |
| 8 | SphereRadius | SphereRadius | F |  | 0x54 | +0x54 |
| 9 | eiJ | UseObjectType | Z |  | 0x58 | UseObjectType (+0x58) |
| 10 | eiL | Visualize | Z |  | 0x59 | Visualize (+0x59) |
| 11 | ObjectType | ObjectType | I | cond | 0x5c | +0x5c filter when UseObjectType |

Handler behaviour:
1. Broadphase sphere query 012e97c0/012ea6a0; filter ignore list / type; optional reachability rays (012ebcb0) and hit locations (012efac0/012eff70); post gtz with EngineTotalTime.
- Maps to: ContainmentQueries::sphere (needs only object bounding spheres unless ReachableFromCenter).
- Confidence: G (dispatch [D] from the 0130b960/0132c880/01311f90 jump-table walk; field names [G] from the proxy reflection functions; native offsets [I] layout rule, checked against handler reads where cited). Difficulty: M.

### 0x23a (570) `ibq` SFGUIDContainmentRequest (Java id 2822)
- Status: unhandled (client: hba chat proxy, jhk action handler "list objects" admin/debug). Dispatch: 0132c880 case 0x23a -> 0132ff60 [D]; receipt 0132c780 (receipt 0xc6 `ili`: ada, pt, ckF = 0, cW; Receipt -> always, ConditionalReceipt -> only cW != 0) [G]; the typed result is sent independently of both flags.
- Response: 0x23b `dap` (4869: ObjectGUIDs, OwnerObjectGUIDs, ResourceTypes, XMLFiles).
- Senders / usage [J]: hba, jhk (iIP = 3, iIQ false).

| # | Java | original name | type | wire presence | native x86 off | meaning / units |
|---|---|---|---|---|---|---|
| 1 | hdj | ContainmentPlace | I |  | 0x28 |  |
| 3 | iIP | GUIDContainmentRequestType | I |  | 0x30 | RequestType bits 1/2 (iIN/iIO): which lists to fill [I] |
| 4 | iIQ | OnlyGUIDsFromObjectSpace | Z |  | 0x34 | OnlyGUIDsFromObjectSpace |
| 6 | UG | ObjectSpaceGUID | SFGUID | cond | 0x3c | ObjectSpaceGUID (when iIQ) |

Handler behaviour:
1. Enumerate all scene objects (optionally of one object space); post dap.
- Maps to: ContainmentQueries over ActorObjectRequests/world registry.
- Confidence: G (dispatch [D] from the 0130b960/0132c880/01311f90 jump-table walk; field names [G] from the proxy reflection functions; native offsets [I] layout rule, checked against handler reads where cited). Difficulty: S (enumeration only).

### 0x30a (778) `gmb` SFMultipleLineContainmentRequest (Java id 2823)
- Status: unhandled (server AI: eip SFGuardTowerKOSPolicy, fzn SFAILocalTargetManagerComplex). Dispatch: 0132c880 case 0x30a -> 01330220 [D]; receipt 0132c780 (receipt 0xc6 `ili`: ada, pt, ckF = 0, cW; Receipt -> always, ConditionalReceipt -> only cW != 0) [G]; the typed result is sent independently of both flags.
- Response: 0x30d `cjl` (4870: dGO Hits dum[] per line).
- Senders / usage [J]: eip, fzn (server).

| # | Java | original name | type | wire presence | native x86 off | meaning / units |
|---|---|---|---|---|---|---|
| 1 | hdj | ContainmentPlace | I |  | 0x28 |  |
| 3 | hsD | IgnoreObjects | [SFGUID |  | 0x30 | IgnoreObjects GUID[] |
| 4 | hsC | Lines | [Lhud |  | 0x40 | Lines (array of line records; each must be unit direction: "This line is NOT unit: %d") |
| 5 | hsB | MultipleLineContainmentRequestType | I |  | 0x50 | RequestType bits 1..16 (hsw..hsA) |

Handler behaviour:
1. For each line: world sweep 012ea330, bits 4/8 select nearest/all [I]; post cjl.
- Maps to: ContainmentQueries (server only).
- Confidence: G (dispatch [D] from the 0130b960/0132c880/01311f90 jump-table walk; field names [G] from the proxy reflection functions; native offsets [I] layout rule, checked against handler reads where cited). Difficulty: M.

### 0x3bd (957) `hbv` SFObjectVisibilityContainmentRequest (hbv) (Java id 2824)
- Status: unhandled (no 1048 sender). Dispatch: 0132c880 case 0x3bd -> 01330ab0 [D]; receipt 0132c780 (receipt 0xc6 `ili`: ada, pt, ckF = 0, cW; Receipt -> always, ConditionalReceipt -> only cW != 0) [G]; the typed result is sent independently of both flags.
- Response: 0x3bc `emk` (4871: frZ Hits mah[]).
- Senders / usage [J]: none found.

| # | Java | original name | type | wire presence | native x86 off | meaning / units |
|---|---|---|---|---|---|---|
| 0 | fXt | CheckBackFacing | Z |  | 0x30 | CheckBackFacing |
| 1 | fXs | CheckFrontFacing | Z |  | 0x31 | CheckFrontFacing |
| 3 | hdj | ContainmentPlace | I |  | 0x28 |  |
| 5 | cKp | ObjectGUIDs | [SFGUID |  | 0x34 | ObjectGUIDs to test |
| 6 | Position | Position | SFVector3 |  | 0x44 | eye position |
| 8 | hRH | TestPattern | [SFVector2 |  | 0x50 | TestPattern |

Handler behaviour:
1. For each object: rays from Position to a test pattern of points on the object (012ec280 + 012ea330) -> visible fractions.
- Maps to: stub.
- Confidence: G (dispatch [D] from the 0130b960/0132c880/01311f90 jump-table walk; field names [G] from the proxy reflection functions; native offsets [I] layout rule, checked against handler reads where cited). Difficulty: M (no sender).

### 0x52d (1325) `crg` SFDistributionReportContainmentRequest (crg) (Java id 2825)
- Status: unhandled; original no-op. Dispatch: 0132c880: case 0x52d has no handler and no receipt [D: empty decode].
- Response: none.
- Senders / usage [J]: ajt SFCommandEngineRouter (server).
- Header GUIDs besides ada: ddr (ada = RequestingObjectGUID +0x08, ConditionalReceipt +0x10, request GUID +0x18, Receipt +0x20, type +0x22).

| # | Java | original name | type | wire presence | native x86 off | meaning / units |
|---|---|---|---|---|---|---|
| 1 | hdj | ContainmentPlace | I |  | 0x28 |  |
| 2 | dTN | DistributionReportContainmentRequestType | I |  | 0x3c | RequestType |
| 5 | Position | Position | SFVector3 | present if 0x2 | 0x40 | when dTN&2 |

Handler behaviour:
1. Consume silently.
- Maps to: mw_engine.cpp no-op case.
- Confidence: D (dispatch [D] from the 0130b960/0132c880/01311f90 jump-table walk; field names [G] from the proxy reflection functions; native offsets [I] layout rule, checked against handler reads where cited). Difficulty: S.

### 0x57e (1406) `fdh` SFMultipleSphereSweepContainmentRequest (fdh) (Java id 2826)
- Status: unhandled (no 1048 sender). Dispatch: 0132c880 case 0x57e -> 01331440 [D]; receipt 0132c780 (receipt 0xc6 `ili`: ada, pt, ckF = 0, cW; Receipt -> always, ConditionalReceipt -> only cW != 0) [G]; the typed result is sent independently of both flags.
- Response: 0x57f `anm` (4872: aJW Results lcs[]).
- Senders / usage [J]: none found.

| # | Java | original name | type | wire presence | native x86 off | meaning / units |
|---|---|---|---|---|---|---|
| 0 | fXt | CheckBackFacing | Z |  | 0x30 | CheckBackFacing |
| 1 | fXs | CheckFrontFacing | Z |  | 0x31 | CheckFrontFacing |
| 3 | hdj | ContainmentPlace | I |  | 0x28 |  |
| 5 | fXp | IgnoreObjectTypes | I |  | 0x34 | IgnoreObjectTypes |
| 6 | fXr | Queries | [Lccj |  | 0x38 | Queries (array) |
| 8 | fXq | RestartDistance | F |  | 0x48 | RestartDistance |
| 9 | SphereRadius | SphereRadius | F |  | 0x4c | sweep radius |

Handler behaviour:
1. Sphere sweeps per query (012e9c70); post anm.
- Maps to: stub.
- Confidence: G (dispatch [D] from the 0130b960/0132c880/01311f90 jump-table walk; field names [G] from the proxy reflection functions; native offsets [I] layout rule, checked against handler reads where cited). Difficulty: M (no sender).

### 0x588 (1416) `gtf` SFBoxGridContainmentRequest (gtf) (Java id 2827)
- Status: unhandled (navmesh generator lpa / rr, server/tool). Dispatch: 0132c880 case 0x588 -> 01331810 [D]; receipt 0132c780 (receipt 0xc6 `ili`: ada, pt, ckF = 0, cW; Receipt -> always, ConditionalReceipt -> only cW != 0) [G]; the typed result is sent independently of both flags.
- Response: 0x58a `jjq` (4873: jGM Hits hmg[]).
- Senders / usage [J]: lpa, rr (runtime navmesh generator).

| # | Java | original name | type | wire presence | native x86 off | meaning / units |
|---|---|---|---|---|---|---|
| 0 | hFz | Box | Lfcx |  | 0x30 | Box |
| 2 | hdj | ContainmentPlace | I |  | 0x28 |  |
| 3 | hFA | Divisions | Ln |  | 0x34 | Divisions |
| 5 | fXp | IgnoreObjectTypes | I |  | 0x38 | IgnoreObjectTypes |

Handler behaviour:
1. Vertical rays (012ea860) over a Divisions grid inside Box; post jjq.
- Maps to: not needed on the client.
- Confidence: G (dispatch [D] from the 0130b960/0132c880/01311f90 jump-table walk; field names [G] from the proxy reflection functions; native offsets [I] layout rule, checked against handler reads where cited). Difficulty: M (tool path).

### 0x9b (155) `v` SFSensorRequestBase (v) (Java id 512)
- Status: abstract base, unhandled (correctly). Dispatch: no case in 0130b960 -> "Unknown Sensor Request: " (SFSensorRequestManager.cpp:320), no receipt [D].
- Response: the family receipt 0xd0 `fwe` (Java 512) is the base response of every concrete sensor request.
- Senders / usage [J]: never instantiated.

| # | Java | original name | type | wire presence | native x86 off | meaning / units |
|---|---|---|---|---|---|---|
| 0 | V | AssignGUID | Z |  | 0x28 | AssignGUID: true -> the engine generates the sensor GUID (GUID service 0120b1c0 vtbl+4 from SensorGUID), false -> SensorGUID is used as is |
| 4 | aa | ReportObjectRemove | Z |  | 0x29 | ReportObjectRemove: copied to sensor+0x10; the sensor reports carrier/sensed object removal [I] |
| 5 | ab | SensorGUID | SFGUID |  | 0x30 | SensorGUID (placeholder (1,1,1) / (100,666,666) when the engine assigns; the real one comes back in fwe.ckF) |

Handler behaviour:
1. Never sent; log + drop.
- Maps to: new `SensorManager` (mw_sensors.hpp/.cpp).
- Confidence: D (dispatch [D] from the 0130b960/0132c880/01311f90 jump-table walk; field names [G] from the proxy reflection functions; native offsets [I] layout rule, checked against handler reads where cited). Difficulty: S.

### 0x9c (156) `eqr` SFCollisionSensorRequest (Java id 515)
- Status: unhandled. Dispatch: 0130b960 case 0x9c -> 0130d0c0 [D]; receipt 0130b860 (receipt 0xd0 `fwe`: ada, pt = request GUID, ckF = mgr+0x28 sensor GUID, cW; sent if Receipt, or ConditionalReceipt and cW != 0) [D dispatch, G body].
- Response: typed hit notification 0xd2 `ky` (Java 515: TriggerGUID, SensorObjectHitPoint/Location, OtherObjectHitPoint/Location, WorldHitPoint) from the sensor run (producer 01275910 [G]); `ees` 0xd1 (513: TriggerGUID, OwnerObjectTriggerGUID, TriggerResourceType) from 012757b0 [G] is the trigger/enter variant [I].
- Senders / usage [J]: dqh (client; only Java sender) creates/deletes.

| # | Java | original name | type | wire presence | native x86 off | meaning / units |
|---|---|---|---|---|---|---|
| 0 | V | AssignGUID | Z |  | 0x28 |  |
| 1 | fwz | CollisionSensorRequestType | I |  | 0x38 | RequestType: 1 create, 2 delete (Java ln/lo) |
| 2 | fwA | CollisionSensorType | I |  | 0x3c | CollisionSensorType bits 1/2/4 (Java fww/fwx/fwy); 2|4 make GUIDSet present = filter set of GUIDs [I] |
| 5 | dzd | ObjectToAttachToGUID | SFGUID |  | 0x40 | ObjectToAttachToGUID: engine object whose collision contacts are reported |
| 7 | aa | ReportObjectRemove | Z |  | 0x29 |  |
| 8 | ab | SensorGUID | SFGUID |  | 0x30 |  |
| 9 | fwB | GUIDSet | [SFGUID | present if 0x6 | 0x48 | GUIDSet SFGUID[] (only GUIDs to report / ignore, by type bit) [I] |

Handler behaviour:
1. RequestType 1: look the carrier object up (object maps, -5 log "Could not find object belonging to sensor" when absent [G]); create SFCollisionSensor, register in the sensor map, mgr+0x28 = sensor GUID.
2. RequestType 2: find sensor (-5 "We didn't find the sensor for deletion"), type check ("Trying to remove a sensor that is not a CollisionSensor", -1), remove.
3. Other type -> log "Unknown collisionsensor request! type=%d", -1.
4. Per physics step: every contact of the carrier produces `ky`/`ees` to ada.
- Maps to: SensorManager + PhysicsWorld contact callbacks (chunk C).
- Confidence: G (dispatch [D] from the 0130b960/0132c880/01311f90 jump-table walk; field names [G] from the proxy reflection functions; native offsets [I] layout rule, checked against handler reads where cited). Difficulty: M (registry trivial; hit data needs the contact solver (physics agent)).

### 0x9d (157) `iga` SFHeavyCollisionSensorRequest (Java id 516)
- Status: unhandled. Dispatch: 0130b960 case 0x9d -> 0130d4d0 [D]; receipt 0130b860 (receipt 0xd0 `fwe`: ada, pt = request GUID, ckF = mgr+0x28 sensor GUID, cW; sent if Receipt, or ConditionalReceipt and cW != 0) [D dispatch, G body].
- Response: hit notifications as 0x9c (`ky`) [I]; no Java sender in 1048 (receivers listed in the note are the generic 516 consumers).
- Senders / usage [J]: none found (dead in the client).

| # | Java | original name | type | wire presence | native x86 off | meaning / units |
|---|---|---|---|---|---|---|
| 0 | V | AssignGUID | Z |  | 0x28 |  |
| 3 | iOQ | HeavyCollisionSensorRequestType | I |  | 0x38 | RequestType 1 create / 2 delete |
| 4 | iOR | HeavyCollisionSensorType | I |  | 0x3c | HeavyCollisionSensorType bits (1..512, Java iOJ..iOP); 2|4 -> GUIDs, 0x30 -> HitLocationsSensorObject, 0x180 -> HitLocationsOtherObject |
| 5 | dzd | ObjectToAttachToGUID | SFGUID |  | 0x40 | ObjectToAttachToGUID |
| 7 | aa | ReportObjectRemove | Z |  | 0x29 |  |
| 8 | ab | SensorGUID | SFGUID |  | 0x30 |  |
| 9 | aCu | GUIDs | [SFGUID | present if 0x6 | 0x48 | GUIDs filter |
| 10 | iOT | HitLocationsOtherObject | [I | present if 0x180 | 0x58 | HitLocationsOtherObject int[] (body-part filter) |
| 11 | iOS | HitLocationsSensorObject | [I | present if 0x30 | 0x68 | HitLocationsSensorObject int[] |

Handler behaviour:
1. As 0x9c with hit-location filters; -5 "Could not find Object to attach the heavy collisionsensor", delete type check (-1).
- Maps to: SensorManager (stub: create/delete bookkeeping, no hits until physics).
- Confidence: G (dispatch [D] from the 0130b960/0132c880/01311f90 jump-table walk; field names [G] from the proxy reflection functions; native offsets [I] layout rule, checked against handler reads where cited). Difficulty: S (no sender; bookkeeping only).

### 0x9e (158) `fpk` SFLineSweepSensorRequest (Java id 518)
- Status: unhandled (needed for crosshair target info and third-person aim/shoulder walls). Dispatch: 0130b960 case 0x9e -> 0130e2a0 [D]; receipt 0130b860 (receipt 0xd0 `fwe`: ada, pt = request GUID, ckF = mgr+0x28 sensor GUID, cW; sent if Receipt, or ConditionalReceipt and cW != 0) [D dispatch, G body]. hiv sets Receipt and only logs on cW != 0..
- Response: 0xd3 `bxg` (Java fdI 517, "handleLineSweepSensorResponse") built by the sensor run 01276000 [G]: ada = sensor+0x20 (creator ada), pt = sensor+0x28 (create-request GUID), ckF = sensor GUID, cW 0, SourcePosition = line start, ddH = cyv[] hits (proxy 0x587: GUID engine object (+0x20), eQ owner GUID (+0x28), ResourceType = obj+0xdc, Position = object origin (16.16 /65536, NOT the hit point), lB = hit distance along the line), sorted by distance (01277f80). Sent on every evaluation, also with 0 hits (Java treats empty as "no target", `ilE.DL()`).
- Senders / usage [J]: hiv SFTargetingManager: create glQ 65 (|8 when ExcludeList), glR 0, glT 0, Length = lgv.k (100 m + skills), StartDirection, glS 2 = attached to camera (bT = bvd.cyr) or 1 = attached to the player object with DeltaPos/DeltaRot; 2 delete; 8 add ignore GUIDs; 16 remove ignore GUIDs. override_ui DfAim adds two 1.6 m shoulder sensors (glS 2, local +X/-X).

| # | Java | original name | type | wire presence | native x86 off | meaning / units |
|---|---|---|---|---|---|---|
| 0 | V | AssignGUID | Z |  | 0x28 |  |
| 3 | Length | Length | F |  | 0x38 | line length in metres (sensor+0x68) |
| 4 | glR | LineHitType | I |  | 0x3c | LineHitType: 0 report all hits; 1 report only objects whose obj+0xdc type == ObjectType (any when ObjectType == -1); other values report nothing [G 01276000] |
| 5 | glS | LineSensorAttachmentType | I |  | 0x40 | LineSensorAttachmentType: 1 = engine object bT (object map, then retired map), 2/3 = camera bT (camera map); stored sensor+0x44 |
| 6 | glT | LineSensorPlace | I |  | 0x44 | LineSensorPlace: sensor+0x48, passed to the sweep (0 = collision schemes, 1 = bounding spheres, as ContainmentPlace) [I] |
| 7 | glQ | LineSweepSensorRequestType | I |  | 0x48 | RequestType bits: 1 create, 2 delete (GUID released), 4 set LineHitType, 8 add ExcludeList GUIDs, 0x10 remove ExcludeList GUIDs, 0x20 replace ExcludeList (Java glD..glJ = 1..64; 64 is set by hiv together with 1, no native test seen [I]) |
| 8 | bT | ObjectGUID | SFGUID |  | 0x50 | ObjectGUID of the carrier (object or camera) |
| 10 | aa | ReportObjectRemove | Z |  | 0x29 |  |
| 11 | ab | SensorGUID | SFGUID |  | 0x30 |  |
| 12 | DeltaPos | DeltaPos | SFVector3 | present if 0x1 | 0x58 | local offset of the line start from the carrier (sensor+0x4c) |
| 13 | dee | DeltaRot | SFVector3 | present if 0x1 | 0x64 | DeltaRot Euler (x pitch, y yaw, z roll) -> D3DXQuaternionRotationYawPitchRoll(y, x, z) at sensor+0x58 |
| 14 | glU | ExcludeList | [SFGUID | present if 0x38 | 0x70 | ExcludeList SFGUID[] (engine GUIDs never hit; hiv puts the own body here) |
| 15 | glW | IgnorePhysicsTypes | I | present if 0x1 | 0x80 | IgnorePhysicsTypes bit mask (physics object types skipped by the sweep, 012b10a0 bits) -> sensor+0x7c |
| 16 | ObjectType | ObjectType | I | present if 0x4 | 0x84 | type filter for LineHitType 1 (sensor+0x6c) |
| 17 | StartDirection | StartDirection | SFVector3 | present if 0x1 | 0x88 | line direction in carrier-local space (hiv (0,0,1)) -> sensor+0x70 |

Handler behaviour:
1. Create (glQ&1): carrier lookup (camera map for attachment 2/3, else object/retired maps; -5 "Could not find the camera/object"); sensor GUID = AssignGUID ? new : SensorGUID; new SFLineSweepSensor 0x90 bytes (01275e90/012f4090); copy fields as listed; mgr+0x28 = sensor GUID; insert into the sensor list (01275f10). Return 0.
2. Delete (glQ&2, no create bit): 01275f50(SensorGUID) remove; release GUID; result passed through (<0 logs "Could not delete LineSweepSensor").
3. Modify (other bits): find by SensorGUID (-1 "Could not find the linesweepsensor for modifying!"), apply 4 / 0x20 / 8 / 0x10 in that order.
4. Each sensor-manager run (per frame [I]): start = carrier world transform * DeltaPos/DeltaRot (camera: camera pose), direction = rot * StartDirection; world line sweep 012ea330 (broadphase sphere tree world+0x150 + narrow phase against collision schemes, skip ExcludeList and IgnorePhysicsTypes); sort by distance; post `bxg`.
- Maps to: new SensorManager::LineSweep + a `SceneQuery::sweepLine(origin, dir, len, place, ignoreTypes, exclude)` provided by the physics/collision world; terrain AABB trees and prop collision schemes (collision.cpp) are the narrow phase; actors need their bounding spheres / StaticScheme (reports/actor_collision.json).
- Confidence: G (dispatch [D] from the 0130b960/0132c880/01311f90 jump-table walk; field names [G] from the proxy reflection functions; native offsets [I] layout rule, checked against handler reads where cited). Difficulty: L (needs a world collision query over terrain, props and actors; the sensor itself is simple).

### 0x9f (159) `kef` SFPositionalReportSensorRequest (Java id 517)
- Status: unhandled (camera, own mesh object and particle effects use it). Dispatch: 0130b960 case 0x9f -> 0130da10 [D]; receipt 0130b860 (receipt 0xd0 `fwe`: ada, pt = request GUID, ckF = mgr+0x28 sensor GUID, cW; sent if Receipt, or ConditionalReceipt and cW != 0) [D dispatch, G body].
- Response: 0xd4 `dit` (Java fdI 516; Position (from 16.16), Rotation quaternion, Vs = WindowCounter sensor+0x40) from 012f2480/012f2120 [G] whenever the check fires; the creator stores the sensor GUID from the fwe receipt (izh/ksm "ReportSensorGUID").
- Senders / usage [J]: bds SFPositionalSensor, fir, gqz SFCamera, izh SFWorldMeshObject, ksm SFMeshObjectSensorManager, SFSpecialEffectParticleDustBalls.
- Header GUIDs besides ada: ab (ada = RequestingObjectGUID +0x08, ConditionalReceipt +0x10, request GUID +0x18, Receipt +0x20, type +0x22).

| # | Java | original name | type | wire presence | native x86 off | meaning / units |
|---|---|---|---|---|---|---|
| 0 | V | AssignGUID | Z |  | 0x28 |  |
| 3 | dzd | ObjectToAttachToGUID | SFGUID |  | 0x40 | ObjectToAttachToGUID (attachment 1) |
| 4 | kmS | PositionalReportSensorAttachmentType | I |  | 0x48 | AttachmentType: 1 engine object (sensor list obj+0x68, or of its parent obj+0x5c), 2 camera (camera+0x488), 4 microphone (+0xf8); other -> "Unknown attachmenttype" -1 |
| 5 | kmQ | PositionalReportSensorRequestType | I |  | 0x4c | RequestType bits: 1 create, 2 delete, 0x20 PosLengthDelta, 0x40 RotLengthDelta, 0x80 TimeDelta, 0x100 WindowSize (modify bits also valid with create) |
| 6 | kmR | PositionalReportSensorType | I |  | 0x50 | PositionalReportSensorType |
| 8 | aa | ReportObjectRemove | Z |  | 0x29 |  |
| 9 | hBu | PosLengthDelta | F | present if 0x21 | 0x54 | PosLengthDelta (m): report when moved farther than this |
| 10 | kmT | PositionalReportSensorReportCheckType | I | present if 0x1 | 0x58 | ReportCheckType bits: 1 position delta, 2 rotation delta (012f2480 tests both, either fires) |
| 11 | hBv | RotLengthDelta | F | present if 0x41 | 0x5c | RotLengthDelta (quaternion distance threshold) |
| 12 | kmU | TimeDelta | F | present if 0x81 | 0x60 | TimeDelta (s) periodic report [I: 012f2120] |
| 13 | aJg | WindowSize | I | present if 0x101 | 0x64 | WindowSize (frames/samples averaged; echoed as WindowCounter) [I] |

Handler behaviour:
1. Create: resolve the carrier by kmS (camera/microphone GUIDs read at native +0x38 [G]; object by dzd); -1 when missing (object: -5 path at the modify branch); new SFPositionalReportSensor (01274da0) and attach it to the carrier's sensor list; mgr+0x28 = GUID.
2. Delete/modify: find sensor (-5 0xfffffffb); kmQ&2 detach from carrier (by attachment type) + remove (01272cf0) + release GUID; 0x10/other bits update thresholds.
3. Per frame: vtbl+0x10 "due" check, then position/rotation delta tests vs last reported; on change copy pose and post `dit`.
- Maps to: SensorManager::PositionalReport on ActorObjectRequests placements, CameraManager (mw_camera.cpp) and the audio listener.
- Confidence: G (dispatch [D] from the 0130b960/0132c880/01311f90 jump-table walk; field names [G] from the proxy reflection functions; native offsets [I] layout rule, checked against handler reads where cited). Difficulty: M (pure bookkeeping over poses that already exist (actor placements, camera)).

### 0xa1 (161) `jgd` SFPhysicsMotionStateSensorRequest (Java id 520)
- Status: unhandled (physics-dependent). Dispatch: 0130b960 case 0xa1 -> 0130ea40 [D]; receipt 0130b860 (receipt 0xd0 `fwe`: ada, pt = request GUID, ckF = mgr+0x28 sensor GUID, cW; sent if Receipt, or ConditionalReceipt and cW != 0) [D dispatch, G body].
- Response: 0xd6 `wo` (Java fdI 519: Velocity, WindowCounter) producers 013f63d0 / 01486dd0 [G], consumed by izh/blg as the motion state.
- Senders / usage [J]: blg SFMeshObjectExtensiveSensorManager, izh SFWorldMeshObject (request jsf 520).

| # | Java | original name | type | wire presence | native x86 off | meaning / units |
|---|---|---|---|---|---|---|
| 0 | V | AssignGUID | Z |  | 0x28 |  |
| 3 | jyO | PhysicsMotionStateSensorRequestType | I |  | 0x38 | RequestType 1 create, 2 delete, 4/8/16 modify (Java fTA..fTC) |
| 5 | aa | ReportObjectRemove | Z |  | 0x29 |  |
| 6 | ab | SensorGUID | SFGUID |  | 0x30 |  |
| 7 | foF | Delta | F | present if 0x1 | 0x3c | Delta: velocity change threshold |
| 8 | dzd | ObjectToAttachToGUID | SFGUID | present if 0x1 | 0x40 | object to attach to |
| 9 | jyP | PhysicsMotionStateSensorType | I | present if 0x1 | 0x48 | PhysicsMotionStateSensorType |
| 10 | aJg | WindowSize | I | present if 0x1 | 0x4c | WindowSize |

Handler behaviour:
1. Create on the carrier's physics object, delete with type check ("Trying to remove a sensor that is not a physicsmotionstatesensor"); reports when |v - vLast| > Delta.
- Maps to: PhysicsWorld (chunk C) sensor hook; until then create/delete bookkeeping + receipt only.
- Confidence: G (dispatch [D] from the 0130b960/0132c880/01311f90 jump-table walk; field names [G] from the proxy reflection functions; native offsets [I] layout rule, checked against handler reads where cited). Difficulty: M (needs dynamics velocity).

### 0x151 (337) `mt` SFSphereSensorRequestBase (mt) (Java id 521)
- Status: abstract base, unhandled (correctly). Dispatch: no case in 0130b960 -> "Unknown Sensor Request" [D].
- Response: concrete subclasses fkv/elo -> 0x39a `kqf`.
- Senders / usage [J]: never instantiated.

| # | Java | original name | type | wire presence | native x86 off | meaning / units |
|---|---|---|---|---|---|---|
| 0 | wF | AlsoSenseAutoTimers | Z |  | 0x38 | AlsoSenseAutoTimers |
| 1 | wC | AreaSphereRadius | F |  | 0x3c | AreaSphereRadius (m) |
| 2 | V | AssignGUID | Z |  | 0x28 |  |
| 3 | wH | AttachmentOffset | SFVector3 |  | 0x40 | AttachmentOffset |
| 5 | wI | FinelyCheckCollisionForResourceTypes | [I |  | 0x4c | FinelyCheckCollisionForResourceTypes int[] (resource-type filter) |
| 6 | wB | Frequency | F |  | 0x5c | Frequency = check interval (s) |
| 8 | wE | InitiallyActivated | Z |  | 0x60 | InitiallyActivated |
| 9 | wD | OnlyReportObjectsWithOwnerGUID | Z |  | 0x61 | OnlyReportObjectsWithOwnerGUID |
| 10 | wG | PhysicsTypes | I |  | 0x64 | PhysicsTypes mask |
| 12 | aa | ReportObjectRemove | Z |  | 0x29 |  |
| 13 | ab | SensorGUID | SFGUID |  | 0x30 |  |
| 14 | wA | SphereSensorPlace | I |  | 0x68 | SphereSensorPlace (0/1 as ContainmentPlace) |

Handler behaviour:
1. Never sent.
- Maps to: SensorManager.
- Confidence: D (dispatch [D] from the 0130b960/0132c880/01311f90 jump-table walk; field names [G] from the proxy reflection functions; native offsets [I] layout rule, checked against handler reads where cited). Difficulty: S.

### 0x179 (377) `ela` SFObjectLoadSensorRequest (Java id 522)
- Status: unhandled (needed: lob level loader tracks per-object load state). Dispatch: 0130b960 inline case 0x179 [D]: RequestType&1 -> manager+0x10/+0x14 = SensorCallBackGUID, manager+0x18 = response sink; &2 -> manager+0x18 = 0; then receipt(0) 0130b860 (receipt 0xd0 `fwe`: ada, pt = request GUID, ckF = mgr+0x28 sensor GUID, cW; sent if Receipt, or ConditionalReceipt and cW != 0) [D dispatch, G body].
- Response: 0x17a `im` (Java 521: Loaded, bT ObjectGUID, ObjectType) from 01270110 / 01264b00 [G]: when an object with the "report load" flag (obj+0x68) finishes loading (Loaded true) or unloads (false) and a callback is registered: ada = pt = callback GUID, ckF = engine GUID obj+0x20, bT = obj+0x28, ObjectType = obj+0xdc. lob: Loaded -> mP(guid) else mS(guid).
- Senders / usage [J]: lob SFObject (level loader) on start: type 1 (or 2 to unregister), SensorCallBackGUID = own GUID.

| # | Java | original name | type | wire presence | native x86 off | meaning / units |
|---|---|---|---|---|---|---|
| 0 | V | AssignGUID | Z |  | 0x28 |  |
| 3 | fqL | ObjectLoadSensorRequestType | I |  | 0x38 | RequestType 1 register / 2 unregister |
| 5 | aa | ReportObjectRemove | Z |  | 0x29 |  |
| 6 | fqK | SensorCallBackGUID | SFGUID |  | 0x40 | SensorCallBackGUID (receiver of im) |
| 7 | ab | SensorGUID | SFGUID |  | 0x30 |  |

Handler behaviour:
1. Single global listener (not a sensor object): store/clear callback GUID. Result always 0.
2. Object streaming: on load completion / unload of a flagged object post `im`.
- Maps to: mw_world.cpp / WorldLevelStreamer + ResourceAssembleSpawnService: emit `im` when an assembled object becomes drawable.
- Confidence: G (dispatch [D] from the 0130b960/0132c880/01311f90 jump-table walk; field names [G] from the proxy reflection functions; native offsets [I] layout rule, checked against handler reads where cited). Difficulty: S (one callback + a hook in existing streaming).

### 0x180 (384) `fai` SFPhysicsContactAngleSensorRequest (Java id 523)
- Status: unhandled (physics-dependent; no 1048 sender). Dispatch: 0130b960 case 0x180 -> 0130ef90 [D]; receipt 0130b860 (receipt 0xd0 `fwe`: ada, pt = request GUID, ckF = mgr+0x28 sensor GUID, cW; sent if Receipt, or ConditionalReceipt and cW != 0) [D dispatch, G body].
- Response: 0x17f `ckb` (523: ContactAngle, WindowCounter) from 012e7710 [G]; receiver jis SFPersistentSessionObject.
- Senders / usage [J]: none found.

| # | Java | original name | type | wire presence | native x86 off | meaning / units |
|---|---|---|---|---|---|---|
| 0 | V | AssignGUID | Z |  | 0x28 |  |
| 3 | dzd | ObjectToAttachToGUID | SFGUID |  | 0x38 | object |
| 4 | fTD | PhysicsContactAngleSensorRequestType | I |  | 0x40 | RequestType 1/2 + modify 4/8/16 |
| 6 | aa | ReportObjectRemove | Z |  | 0x29 |  |
| 7 | ab | SensorGUID | SFGUID |  | 0x30 |  |
| 8 | aJg | WindowSize | I | present if 0x1 | 0x44 | WindowSize |
| 9 | elM | YawOrientation | F | present if 0x1 | 0x48 | YawOrientation (bool: angle relative to yaw) |

Handler behaviour:
1. Create/delete with type check ("Wrong kind of sensor"); reports ground contact angle.
- Maps to: PhysicsWorld (chunk C).
- Confidence: G (dispatch [D] from the 0130b960/0132c880/01311f90 jump-table walk; field names [G] from the proxy reflection functions; native offsets [I] layout rule, checked against handler reads where cited). Difficulty: S (bookkeeping; data from physics).

### 0x1a4 (420) `pd` SFAreaLoadSensorRequest (Java id 524)
- Status: unhandled - BLOCKS WORLD ENTRY (lob waits for AllLoaded before ending the load screen). Dispatch: 0130b960 case 0x1a4 -> 0130f4c0 [D]; receipt 0130b860 (receipt 0xd0 `fwe`: ada, pt = request GUID, ckF = mgr+0x28 sensor GUID, cW; sent if Receipt, or ConditionalReceipt and cW != 0) [D dispatch, G body].
- Response: 0x1a5 `jna` (Java 524: jKN AllLoaded, bli LoadCount, dI TotalCount), producer 0126fd20 [G], one per area-load sensor on every sensor run: ada = sensor creator, ckF = sensor GUID, pt = create-request GUID, cW 0.
- Senders / usage [J]: lob SFObject (client level loader): Kt 1 create / 2 delete, Position (0,0,0), Radius 100, Ku UseCameraSphere = true while loading, SensorGUID = DT() (own), aa false, Kv default 15.0 s.

| # | Java | original name | type | wire presence | native x86 off | meaning / units |
|---|---|---|---|---|---|---|
| 0 | Kt | AreaLoadSensorRequestType | I |  | 0x38 | RequestType 1 create, 2 delete |
| 1 | V | AssignGUID | Z |  | 0x28 |  |
| 4 | Kv | MinimumTimeToWaitBeforeSendingResponse | F |  | 0x3c | MinimumTimeToWaitBeforeSendingResponse (s, default 15): AllLoaded only after everything stayed loaded this long |
| 5 | Radius | Radius | F |  | 0x40 | sphere radius (m) |
| 7 | aa | ReportObjectRemove | Z |  | 0x29 |  |
| 8 | ab | SensorGUID | SFGUID |  | 0x30 |  |
| 9 | Ku | UseCameraSphere | Z |  | 0x44 | UseCameraSphere: true -> sphere = active camera load sphere (camera vtbl+0x10 position, camera[0x11f] radius) re-read each run; false -> Position/Radius |
| 10 | Position | Position | SFVector3 | present if 0x1 | 0x48 | centre when !UseCameraSphere |

Handler behaviour:
1. Create: sensor GUID (AssignGUID ? new : SensorGUID); new SFAreaLoadSensor (01274e80); copy ada, pt, centre/radius (camera sphere or request), Kv at +0x40; append to the area-load list.
2. Delete: find (-5 "We didn't find the AreaLoadSensor for deletion"), kind check (-1 "Wrong kind of sensor"), remove.
3. Each run: collect objects in the sphere from the world sphere tree (012ec2f0 world+0x150, 01266770 sphere filter); TotalCount = count, LoadCount = objects whose resource is loaded (obj+8 vtbl+0x94 and obj+0x10 vtbl+0x10). If LoadCount == TotalCount: on the first such run remember time T0 (gametime+8); AllLoaded = (now - T0 > Kv) and (frame dt (gametime+0x10) < Kv). Else reset. Post jna.
4. Java (lob.a(jna)): AllLoaded with both counts 0 is ignored; otherwise the first AllLoaded finishes loading (coy/coz), deletes the sensor and re-arms.
- Maps to: new SensorManager::AreaLoad over WorldLevelStreamer (region pages / prop residency) + terrain placements + actors; camera load sphere from CameraManager (bjn cvZ Load).
- Confidence: G (dispatch [D] from the 0130b960/0132c880/01311f90 jump-table walk; field names [G] from the proxy reflection functions; native offsets [I] layout rule, checked against handler reads where cited). Difficulty: M (counts must come from the real streamer; the timing rule is exact).

### 0x209 (521) `gxv` SFCameraSensorRequest (Java id 525)
- Status: unhandled (water-distance for the camera: underwater effects). Dispatch: 0130b960 case 0x209 -> 0130f750 [D]; receipt 0130b860 (receipt 0xd0 `fwe`: ada, pt = request GUID, ckF = mgr+0x28 sensor GUID, cW; sent if Receipt, or ConditionalReceipt and cW != 0) [D dispatch, G body].
- Response: 0x20a `eiq` (525: fnB DistanceToWater, fnC WaterPlaneResourceType, Vs WindowCounter) from 012f27a0 [G]; receiver jfd.
- Senders / usage [J]: jfd: create with MinReportDistance 10, MaxReportDistance 100, dzd = camera GUID; delete (type 2).

| # | Java | original name | type | wire presence | native x86 off | meaning / units |
|---|---|---|---|---|---|---|
| 0 | V | AssignGUID | Z |  | 0x28 |  |
| 1 | hMR | CameraSensorRequestType | I |  | 0x38 | RequestType 1 create, 2 delete, 4/8/16 modify |
| 5 | aa | ReportObjectRemove | Z |  | 0x29 |  |
| 6 | ab | SensorGUID | SFGUID |  | 0x30 |  |
| 7 | hMT | MaxReportDistance | F | present if 0x1 | 0x3c | MaxReportDistance (m) |
| 8 | hMS | MinReportDistance | F | present if 0x1 | 0x40 | MinReportDistance (m) |
| 9 | dzd | ObjectToAttachToGUID | SFGUID | present if 0x1 | 0x48 | camera GUID ("Could not find camera with guid" -1) |
| 10 | aJg | WindowSize | I | present if 0x1 | 0x50 | WindowSize |

Handler behaviour:
1. Create on the camera; delete ("Could not find the camerasensor" -5).
2. Per run: distance from the camera to the nearest liquid plane (physics types 2/4/8 liquids) within [Min, Max]; post eiq.
- Maps to: SensorManager + liquid volumes (physics agent: s18_lake_01/s18_swamp_01 schemes).
- Confidence: G (dispatch [D] from the 0130b960/0132c880/01311f90 jump-table walk; field names [G] from the proxy reflection functions; native offsets [I] layout rule, checked against handler reads where cited). Difficulty: M (needs liquid surfaces).

### 0x20c (524) `jmi` SFPhysicsAnimatedContactSensorRequest (Java id 526)
- Status: unhandled (physics-dependent; no 1048 sender). Dispatch: 0130b960 case 0x20c -> 0130fa90 [D]; receipt 0130b860 (receipt 0xd0 `fwe`: ada, pt = request GUID, ckF = mgr+0x28 sensor GUID, cW; sent if Receipt, or ConditionalReceipt and cW != 0) [D dispatch, G body].
- Response: 0x20d `ffo` (526: HasAnimatedContact, AnimatedContactObjectGUID, AnimatedContactObjectDeltaRotation, WindowCounter) from 013d9510 [G] (standing on elevators/boats).
- Senders / usage [J]: none found.

| # | Java | original name | type | wire presence | native x86 off | meaning / units |
|---|---|---|---|---|---|---|
| 0 | V | AssignGUID | Z |  | 0x28 |  |
| 3 | jKD | PhysicsAnimatedContactSensorRequestType | I |  | 0x38 | RequestType 1/2 + modify |
| 5 | aa | ReportObjectRemove | Z |  | 0x29 |  |
| 6 | ab | SensorGUID | SFGUID |  | 0x30 |  |
| 7 | dzd | ObjectToAttachToGUID | SFGUID | present if 0x1 | 0x40 | object |
| 8 | aJg | WindowSize | I | present if 0x1 | 0x48 | WindowSize |

Handler behaviour:
1. Create/delete with kind check.
- Maps to: PhysicsWorld (elevators, chunk C).
- Confidence: G (dispatch [D] from the 0130b960/0132c880/01311f90 jump-table walk; field names [G] from the proxy reflection functions; native offsets [I] layout rule, checked against handler reads where cited). Difficulty: S (bookkeeping).

### 0x290 (656) `jbm` SFObjectLifeSensorRequest (Java id 528)
- Status: unhandled (no 1048 sender). Dispatch: 0130b960 case 0x290 -> 013104a0 [D]; receipt 0130b860 (receipt 0xd0 `fwe`: ada, pt = request GUID, ckF = mgr+0x28 sensor GUID, cW; sent if Receipt, or ConditionalReceipt and cW != 0) [D dispatch, G body].
- Response: 0x291 `iby` (ObjectRemoved, ObjectToSensorGUID) from 01275aa0 [G] when the sensed object is removed (0x7e).
- Senders / usage [J]: none found.

| # | Java | original name | type | wire presence | native x86 off | meaning / units |
|---|---|---|---|---|---|---|
| 0 | V | AssignGUID | Z |  | 0x28 |  |
| 3 | jua | ObjectLifeSensorRequestType | I |  | 0x38 | RequestType 1 create (jtY), 2 delete (jtZ) |
| 4 | dzU | ObjectToSensorGUID | SFGUID |  | 0x40 | ObjectToSensorGUID |
| 6 | aa | ReportObjectRemove | Z |  | 0x29 |  |
| 7 | ab | SensorGUID | SFGUID |  | 0x30 |  |

Handler behaviour:
1. Create: attach a life sensor to the object; delete with kind check (-5/-1).
2. On object removal: post iby to ada.
- Maps to: SensorManager + ActorObjectRequests::remove hook.
- Confidence: G (dispatch [D] from the 0130b960/0132c880/01311f90 jump-table walk; field names [G] from the proxy reflection functions; native offsets [I] layout rule, checked against handler reads where cited). Difficulty: S (simple hook).

### 0x29f (671) `cyx` SFCollisionImpactSensorRequest (Java id 529)
- Status: unhandled (physics-dependent; no 1048 sender). Dispatch: 0130b960 case 0x29f -> 01310790 [D]; receipt 0130b860 (receipt 0xd0 `fwe`: ada, pt = request GUID, ckF = mgr+0x28 sensor GUID, cW; sent if Receipt, or ConditionalReceipt and cW != 0) [D dispatch, G body].
- Response: 0x29e `dcx` (529: HitObjectGUIDs, HitJavaObjectTypes, HitImpactFactors) [G: only 010c... proxy code found].
- Senders / usage [J]: none found.

| # | Java | original name | type | wire presence | native x86 off | meaning / units |
|---|---|---|---|---|---|---|
| 0 | V | AssignGUID | Z |  | 0x28 |  |
| 4 | aa | ReportObjectRemove | Z |  | 0x29 |  |
| 5 | ab | SensorGUID | SFGUID |  | 0x30 |  |
| 6 | Type | Type | I |  | 0x38 | 1 create / 2 delete |
| 7 | ehP | CollisionDecelerationThreshold | F | present if 0x1 | 0x3c | CollisionDecelerationThreshold |
| 8 | ehO | MinTimeBetweenCollisions | F | present if 0x1 | 0x40 | MinTimeBetweenCollisions (s) |
| 9 | dzd | ObjectToAttachToGUID | SFGUID | present if 0x1 | 0x48 | object |

Handler behaviour:
1. "processCollisionImpactSensorRequest: Could not find object" -5; delete with kind check.
- Maps to: PhysicsWorld.
- Confidence: G (dispatch [D] from the 0130b960/0132c880/01311f90 jump-table walk; field names [G] from the proxy reflection functions; native offsets [I] layout rule, checked against handler reads where cited). Difficulty: S (bookkeeping).

### 0x325 (805) `gwd` SFAreaOfInterestSensorRequestBase (gwd) (Java id 530)
- Status: abstract base, unhandled (correctly). Dispatch: no case in 0130b960 [D].
- Response: subclasses: outer set 0x326 `fif` (530), inner set 0x35c `joe` (531).
- Senders / usage [J]: never instantiated.

| # | Java | original name | type | wire presence | native x86 off | meaning / units |
|---|---|---|---|---|---|---|
| 0 | V | AssignGUID | Z |  | 0x28 |  |
| 2 | wI | FinelyCheckCollisionForResourceTypes | [I |  | 0x38 | FinelyCheckCollisionForResourceTypes |
| 4 | wE | InitiallyActivated | Z |  | 0x48 | InitiallyActivated |
| 5 | hKE | InnerPhysicsTypes | I |  | 0x4c | InnerPhysicsTypes mask |
| 6 | InnerRadius | InnerRadius | F |  | 0x50 | m |
| 7 | hKF | OuterPhysicsTypes | I |  | 0x54 | OuterPhysicsTypes mask |
| 8 | OuterRadius | OuterRadius | F |  | 0x58 | m |
| 10 | aa | ReportObjectRemove | Z |  | 0x29 |  |
| 11 | ab | SensorGUID | SFGUID |  | 0x30 |  |

Handler behaviour:
1. Never sent.
- Maps to: SensorManager.
- Confidence: D (dispatch [D] from the 0130b960/0132c880/01311f90 jump-table walk; field names [G] from the proxy reflection functions; native offsets [I] layout rule, checked against handler reads where cited). Difficulty: S.

### 0x33a (826) `fkv` SFStaticSphereSensorRequest (Java id 534)
- Status: unhandled (server AI/GL senders; client rarely). Dispatch: 0130b960 case 0x33a (and 0x5ac variant) -> 0130c800 -> 01274cd0 (SFSphereSensor 0x188 bytes) [D]; receipt 0130b860 (receipt 0xd0 `fwe`: ada, pt = request GUID, ckF = mgr+0x28 sensor GUID, cW; sent if Receipt, or ConditionalReceipt and cW != 0) [D dispatch, G body].
- Response: 0x39a `kqf` (532) from the sensor run 01273c10 "checkSphereSensors" / 012f2b80 [G]: kGB new engine GUIDs, kGC new owner GUIDs, egv resource types, kGD positions, kGE lost owner GUIDs; first run reports everything inside, then deltas only (dfhost-proven emulation, sensor_service_impl.md 2.1).
- Senders / usage [J]: eal SFAISpawnpoint, ahv SFAIGuardTower, ibv (static); emw, kcp (attached).

| # | Java | original name | type | wire presence | native x86 off | meaning / units |
|---|---|---|---|---|---|---|
| 0 | wF | AlsoSenseAutoTimers | Z |  | 0x38 |  |
| 1 | wC | AreaSphereRadius | F |  | 0x3c |  |
| 2 | V | AssignGUID | Z |  | 0x28 |  |
| 3 | wH | AttachmentOffset | SFVector3 |  | 0x40 |  |
| 5 | wI | FinelyCheckCollisionForResourceTypes | [I |  | 0x4c |  |
| 6 | wB | Frequency | F |  | 0x5c |  |
| 8 | wE | InitiallyActivated | Z |  | 0x60 |  |
| 9 | wD | OnlyReportObjectsWithOwnerGUID | Z |  | 0x61 |  |
| 10 | wG | PhysicsTypes | I |  | 0x64 |  |
| 12 | aa | ReportObjectRemove | Z |  | 0x29 |  |
| 13 | ab | SensorGUID | SFGUID |  | 0x30 |  |
| 14 | wA | SphereSensorPlace | I |  | 0x68 |  |
| 15 | ggh | StaticPosition | SFVector3 |  | 0x6c | StaticPosition |

Handler behaviour:
1. Create: (attached: carrier lookup, -5) sensor GUID, SFSphereSensor with radius wC, interval wB, first check randomised (now - rand()*3e-5), filters wI/wG; mgr+0x28 = GUID.
2. Run: every wB seconds, objects within wC of the centre (ggh StaticPosition = centre) -> enter/leave sets -> kqf.
- Maps to: SensorManager::Sphere over a spatial index of actors/objects (port of dfhost SensorService).
- Confidence: G (dispatch [D] from the 0130b960/0132c880/01311f90 jump-table walk; field names [G] from the proxy reflection functions; native offsets [I] layout rule, checked against handler reads where cited). Difficulty: M (algorithm proven in dfhost; needs an object index).

### 0x33b (827) `elo` SFObjectAttachedSphereSensorRequest (Java id 533)
- Status: unhandled (server AI/GL senders; client rarely). Dispatch: 0130b960 case 0x33b (and 0x5aa variant) -> 0130c4d0 -> 01274cd0 (SFSphereSensor 0x188 bytes) [D]; receipt 0130b860 (receipt 0xd0 `fwe`: ada, pt = request GUID, ckF = mgr+0x28 sensor GUID, cW; sent if Receipt, or ConditionalReceipt and cW != 0) [D dispatch, G body].
- Response: 0x39a `kqf` (532) from the sensor run 01273c10 "checkSphereSensors" / 012f2b80 [G]: kGB new engine GUIDs, kGC new owner GUIDs, egv resource types, kGD positions, kGE lost owner GUIDs; first run reports everything inside, then deltas only (dfhost-proven emulation, sensor_service_impl.md 2.1).
- Senders / usage [J]: eal SFAISpawnpoint, ahv SFAIGuardTower, ibv (static); emw, kcp (attached).

| # | Java | original name | type | wire presence | native x86 off | meaning / units |
|---|---|---|---|---|---|---|
| 0 | wF | AlsoSenseAutoTimers | Z |  | 0x38 |  |
| 1 | wC | AreaSphereRadius | F |  | 0x3c |  |
| 2 | V | AssignGUID | Z |  | 0x28 |  |
| 3 | wH | AttachmentOffset | SFVector3 |  | 0x40 |  |
| 5 | wI | FinelyCheckCollisionForResourceTypes | [I |  | 0x4c |  |
| 6 | wB | Frequency | F |  | 0x5c |  |
| 8 | wE | InitiallyActivated | Z |  | 0x60 |  |
| 9 | dzd | ObjectToAttachToGUID | SFGUID |  | 0x70 | ObjectToAttachToGUID |
| 10 | wD | OnlyReportObjectsWithOwnerGUID | Z |  | 0x61 |  |
| 11 | wG | PhysicsTypes | I |  | 0x64 |  |
| 13 | aa | ReportObjectRemove | Z |  | 0x29 |  |
| 14 | ab | SensorGUID | SFGUID |  | 0x30 |  |
| 15 | wA | SphereSensorPlace | I |  | 0x68 |  |

Handler behaviour:
1. Create: (attached: carrier lookup, -5) sensor GUID, SFSphereSensor with radius wC, interval wB, first check randomised (now - rand()*3e-5), filters wI/wG; mgr+0x28 = GUID.
2. Run: every wB seconds, objects within wC of the centre (dzd = carrier engine GUID ("Could not find the object to attach the spheresensor to" -> -5)) -> enter/leave sets -> kqf.
- Maps to: SensorManager::Sphere over a spatial index of actors/objects (port of dfhost SensorService).
- Confidence: G (dispatch [D] from the 0130b960/0132c880/01311f90 jump-table walk; field names [G] from the proxy reflection functions; native offsets [I] layout rule, checked against handler reads where cited). Difficulty: M (algorithm proven in dfhost; needs an object index).

### 0x33c (828) `agc` SFDeleteSensorRequest (Java id 535)
- Status: unhandled (used by client area sensors cdd/fob too). Dispatch: 0130b960 case 0x33c -> 01310b30 -> 01310cd0(mgr, aqi) [D]; receipt 0130b860 (receipt 0xd0 `fwe`: ada, pt = request GUID, ckF = mgr+0x28 sensor GUID, cW; sent if Receipt, or ConditionalReceipt and cW != 0) [D dispatch, G body].
- Response: if aqi (ReportAllSensedObjectsAsLost): a final 0x67b `cxy` (535: egx lost owners, egu/egv/egw empty) [G/I], then the receipt with ckF = sensor GUID; unknown sensor -> -5 "Could not find the sensor for deletion".
- Senders / usage [J]: ahv, cdd SFAreaSensorFO, eal, eka, emw, fob +4.
- Header GUIDs besides ada: ab (ada = RequestingObjectGUID +0x08, ConditionalReceipt +0x10, request GUID +0x18, Receipt +0x20, type +0x22).

| # | Java | original name | type | wire presence | native x86 off | meaning / units |
|---|---|---|---|---|---|---|
| 0 | V | AssignGUID | Z |  | 0x28 |  |
| 4 | aqi | ReportAllSensedObjectsAsLost | Z |  | 0x40 | ReportAllSensedObjectsAsLost |
| 5 | aa | ReportObjectRemove | Z |  | 0x29 |  |

Handler behaviour:
1. Find any sensor kind by GUID; optionally report contents as lost; destroy; release GUID.
- Maps to: SensorManager.
- Confidence: G (dispatch [D] from the 0130b960/0132c880/01311f90 jump-table walk; field names [G] from the proxy reflection functions; native offsets [I] layout rule, checked against handler reads where cited). Difficulty: S.

### 0x33d (829) `geb` SFStaticAreaOfInterestSensorRequest (Java id 532)
- Status: unhandled (server: idi SFEngineAOI; not needed for the offline client). Dispatch: 0130b960 case 0x33d (and 0x5ab) -> 0130c380 -> 012754c0 [D]; receipt 0130b860 (receipt 0xd0 `fwe`: ada, pt = request GUID, ckF = mgr+0x28 sensor GUID, cW; sent if Receipt, or ConditionalReceipt and cW != 0) [D dispatch, G body].
- Response: outer set 0x326 `fif` (530: egu new owners, egv types, egx lost owners) from 012f1b50; inner set 0x35c `joe` (531: jMN new, jMO lost) from 012f1d00 [G].
- Senders / usage [J]: idi SFEngineAOI, jvv, eka.

| # | Java | original name | type | wire presence | native x86 off | meaning / units |
|---|---|---|---|---|---|---|
| 0 | V | AssignGUID | Z |  | 0x28 |  |
| 2 | wI | FinelyCheckCollisionForResourceTypes | [I |  | 0x38 |  |
| 4 | wE | InitiallyActivated | Z |  | 0x48 |  |
| 5 | hKE | InnerPhysicsTypes | I |  | 0x4c |  |
| 6 | InnerRadius | InnerRadius | F |  | 0x50 |  |
| 7 | hKF | OuterPhysicsTypes | I |  | 0x54 |  |
| 8 | OuterRadius | OuterRadius | F |  | 0x58 |  |
| 10 | aa | ReportObjectRemove | Z |  | 0x29 |  |
| 11 | ab | SensorGUID | SFGUID |  | 0x30 |  |
| 12 | ggh | StaticPosition | SFVector3 |  | 0x5c | StaticPosition |

Handler behaviour:
1. InnerRadius = min(Inner, Outer); create AOI sensor; evaluated every sensor run ("checkAreaOfInterestSensors").
- Maps to: SensorManager::AOI (dfhost SensorService port).
- Confidence: G (dispatch [D] from the 0130b960/0132c880/01311f90 jump-table walk; field names [G] from the proxy reflection functions; native offsets [I] layout rule, checked against handler reads where cited). Difficulty: M (index needed).

### 0x33e (830) `eij` SFObjectAttachedAreaOfInterestSensorRequest (Java id 531)
- Status: unhandled (server: idi SFEngineAOI; not needed for the offline client). Dispatch: 0130b960 case 0x33e (and 0x5a9) -> 0130c120 [D]; receipt 0130b860 (receipt 0xd0 `fwe`: ada, pt = request GUID, ckF = mgr+0x28 sensor GUID, cW; sent if Receipt, or ConditionalReceipt and cW != 0) [D dispatch, G body].
- Response: outer set 0x326 `fif` (530: egu new owners, egv types, egx lost owners) from 012f1b50; inner set 0x35c `joe` (531: jMN new, jMO lost) from 012f1d00 [G].
- Senders / usage [J]: idi SFEngineAOI, jvv, eka.

| # | Java | original name | type | wire presence | native x86 off | meaning / units |
|---|---|---|---|---|---|---|
| 0 | V | AssignGUID | Z |  | 0x28 |  |
| 2 | wI | FinelyCheckCollisionForResourceTypes | [I |  | 0x38 |  |
| 4 | wE | InitiallyActivated | Z |  | 0x48 |  |
| 5 | hKE | InnerPhysicsTypes | I |  | 0x4c |  |
| 6 | InnerRadius | InnerRadius | F |  | 0x50 |  |
| 7 | dzd | ObjectToAttachToGUID | SFGUID |  | 0x60 | ObjectToAttachToGUID |
| 8 | hKF | OuterPhysicsTypes | I |  | 0x54 |  |
| 9 | OuterRadius | OuterRadius | F |  | 0x58 |  |
| 11 | aa | ReportObjectRemove | Z |  | 0x29 |  |
| 12 | ab | SensorGUID | SFGUID |  | 0x30 |  |

Handler behaviour:
1. InnerRadius = min(Inner, Outer); create AOI sensor; evaluated every sensor run ("checkAreaOfInterestSensors").
- Maps to: SensorManager::AOI (dfhost SensorService port).
- Confidence: G (dispatch [D] from the 0130b960/0132c880/01311f90 jump-table walk; field names [G] from the proxy reflection functions; native offsets [I] layout rule, checked against handler reads where cited). Difficulty: M (index needed).

### 0x39c (924) `jlc` SFMoveStaticPositionSensorRequest (Java id 541)
- Status: unhandled. Dispatch: 0130b960 case 0x39c -> 01310df0 [D]; receipt 0130b860 (receipt 0xd0 `fwe`: ada, pt = request GUID, ckF = mgr+0x28 sensor GUID, cW; sent if Receipt, or ConditionalReceipt and cW != 0) [D dispatch, G body].
- Response: receipt only; "Moving is unsupported for sensor: %s" -> -5 for attached kinds.
- Senders / usage [J]: eal SFAISpawnpoint, hsl SFEngineAOI.
- Header GUIDs besides ada: ab (ada = RequestingObjectGUID +0x08, ConditionalReceipt +0x10, request GUID +0x18, Receipt +0x20, type +0x22).

| # | Java | original name | type | wire presence | native x86 off | meaning / units |
|---|---|---|---|---|---|---|
| 0 | V | AssignGUID | Z |  | 0x28 |  |
| 3 | gmY | NewPosition | SFVector3 |  | 0x40 | NewPosition |
| 4 | gna | NewRotation | Ljei |  | 0x4c | NewRotation |
| 6 | aa | ReportObjectRemove | Z |  | 0x29 |  |

Handler behaviour:
1. Sensor kinds 9, 5, 10, 11 (static sphere/AOI/AOE) get the new centre; others -5.
- Maps to: SensorManager.
- Confidence: G (dispatch [D] from the 0130b960/0132c880/01311f90 jump-table walk; field names [G] from the proxy reflection functions; native offsets [I] layout rule, checked against handler reads where cited). Difficulty: S.

### 0x48f (1167) `fsi` SFLevelSensorRequest (Java id 537)
- Status: unhandled (debug/render report). Dispatch: 0130b960 case 0x48f -> 013115b0 [D]; receipt 0130b860 (receipt 0xd0 `fwe`: ada, pt = request GUID, ckF = mgr+0x28 sensor GUID, cW; sent if Receipt, or ConditionalReceipt and cW != 0) [D dispatch, G body].
- Response: 0x490 `doy` (534: CurrentlyLoadedLevels, LevelsBeingAdded/Removed, object counts, LoadSphereMultiply, amortizer flags) from 01265eb0 [G/I: matched by content]; receiver bxl SFRenderReportManager (debug overlay).
- Senders / usage [J]: kaa (type 1 create, delete type 2).

| # | Java | original name | type | wire presence | native x86 off | meaning / units |
|---|---|---|---|---|---|---|
| 0 | V | AssignGUID | Z |  | 0x28 |  |
| 3 | gQY | LevelSensorRequestType | I |  | 0x38 | RequestType 1 create / 2 delete |
| 5 | aa | ReportObjectRemove | Z |  | 0x29 |  |
| 6 | ab | SensorGUID | SFGUID |  | 0x30 |  |

Handler behaviour:
1. Create/delete ("We didn't find the LevelSenor for deletion" -5, "Wrong kind of sensor" -1); periodic level-streaming statistics.
- Maps to: WorldLevelStreamer statistics.
- Confidence: I (dispatch [D] from the 0130b960/0132c880/01311f90 jump-table walk; field names [G] from the proxy reflection functions; native offsets [I] layout rule, checked against handler reads where cited). Difficulty: S (debug only; can stay receipt-only).

### 0x52c (1324) `fbi` SFCommandEngineRouterSensorRequest (fbi) (Java id 538)
- Status: unhandled; original is a no-op too. Dispatch: 0130b960: case 0x52c falls out of the switch with no handler and NO receipt [G].
- Response: none.
- Senders / usage [J]: ajt SFCommandEngineRouter (server engine-node router).
- Header GUIDs besides ada: ddr (ada = RequestingObjectGUID +0x08, ConditionalReceipt +0x10, request GUID +0x18, Receipt +0x20, type +0x22).

| # | Java | original name | type | wire presence | native x86 off | meaning / units |
|---|---|---|---|---|---|---|
| 0 | V | AssignGUID | Z |  | 0x28 |  |
| 4 | aa | ReportObjectRemove | Z |  | 0x29 |  |
| 5 | ab | SensorGUID | SFGUID |  | 0x30 |  |

Handler behaviour:
1. Consume silently (server routing artefact).
- Maps to: mw_engine.cpp: explicit no-op case.
- Confidence: G (dispatch [D] from the 0130b960/0132c880/01311f90 jump-table walk; field names [G] from the proxy reflection functions; native offsets [I] layout rule, checked against handler reads where cited). Difficulty: S.

### 0x5ba (1466) `hqy` SFModifyRadiusSensorRequest (Java id 540)
- Status: unhandled. Dispatch: 0130b960 case 0x5ba -> 013117d0 [D]; receipt 0130b860 (receipt 0xd0 `fwe`: ada, pt = request GUID, ckF = mgr+0x28 sensor GUID, cW; sent if Receipt, or ConditionalReceipt and cW != 0) [D dispatch, G body].
- Response: receipt only.
- Senders / usage [J]: eal SFAISpawnpoint, idi SFEngineAOI.
- Header GUIDs besides ada: ab (ada = RequestingObjectGUID +0x08, ConditionalReceipt +0x10, request GUID +0x18, Receipt +0x20, type +0x22).

| # | Java | original name | type | wire presence | native x86 off | meaning / units |
|---|---|---|---|---|---|---|
| 0 | V | AssignGUID | Z |  | 0x28 |  |
| 3 | hKE | InnerPhysicsTypes | I |  | 0x40 | InnerPhysicsTypes |
| 4 | InnerRadius | InnerRadius | F |  | 0x44 | m |
| 5 | hKF | OuterPhysicsTypes | I |  | 0x48 | OuterPhysicsTypes |
| 6 | OuterRadius | OuterRadius | F |  | 0x4c | m |
| 8 | aa | ReportObjectRemove | Z |  | 0x29 |  |

Handler behaviour:
1. Clamp inner to outer; write radii/masks for sensor kinds 9 and 5 only; else "Modifying radius is unsupported" -5; unknown -5.
- Maps to: SensorManager.
- Confidence: G (dispatch [D] from the 0130b960/0132c880/01311f90 jump-table walk; field names [G] from the proxy reflection functions; native offsets [I] layout rule, checked against handler reads where cited). Difficulty: S.

### 0x67c (1660) `fii` SFAreaOfEffectSensorRequestBase (fii) (Java id 542)
- Status: abstract base, unhandled (correctly). Dispatch: no case in 0130b960 [D].
- Response: subclasses ick/fzb -> 0x67b `cxy`.
- Senders / usage [J]: never.

| # | Java | original name | type | wire presence | native x86 off | meaning / units |
|---|---|---|---|---|---|---|
| 0 | V | AssignGUID | Z |  | 0x28 |  |
| 3 | wE | InitiallyActivated | Z |  | 0x38 | InitiallyActivated |
| 4 | eiI | NumRayObjectTests | I |  | 0x3c | NumRayObjectTests (occlusion rays per object) |
| 5 | Radius | Radius | F |  | 0x40 | m |
| 7 | aa | ReportObjectRemove | Z |  | 0x29 |  |
| 8 | ab | SensorGUID | SFGUID |  | 0x30 |  |
| 9 | emH | UpdateRate | F |  | 0x44 | UpdateRate (s) |

Handler behaviour:
1. Never sent.
- Maps to: SensorManager.
- Confidence: D (dispatch [D] from the 0130b960/0132c880/01311f90 jump-table walk; field names [G] from the proxy reflection functions; native offsets [I] layout rule, checked against handler reads where cited). Difficulty: S.

### 0x67d (1661) `ick` SFObjectAttachedAreaOfEffectSensorRequest (Java id 543)
- Status: unhandled (client area spells / area effects). Dispatch: 0130b960 case 0x67d (and 0x67e) -> 0130c990 [D]; receipt 0130b860 (receipt 0xd0 `fwe`: ada, pt = request GUID, ckF = mgr+0x28 sensor GUID, cW; sent if Receipt, or ConditionalReceipt and cW != 0) [D dispatch, G body].
- Response: 0x67b `cxy` (Java 535: egu new owners, egv types, egw positions, egx lost owners) from 012f30e0 / 0140bd80 [G]; cdd/fob case 535.
- Senders / usage [J]: cdd SFAreaSensorFO, fob.

| # | Java | original name | type | wire presence | native x86 off | meaning / units |
|---|---|---|---|---|---|---|
| 0 | V | AssignGUID | Z |  | 0x28 |  |
| 3 | wE | InitiallyActivated | Z |  | 0x38 |  |
| 4 | eiI | NumRayObjectTests | I |  | 0x3c |  |
| 5 | dzd | ObjectToAttachToGUID | SFGUID |  | 0x48 | ObjectToAttachToGUID |
| 6 | Radius | Radius | F |  | 0x40 |  |
| 8 | aa | ReportObjectRemove | Z |  | 0x29 |  |
| 9 | ab | SensorGUID | SFGUID |  | 0x30 |  |
| 10 | emH | UpdateRate | F |  | 0x44 |  |

Handler behaviour:
1. Create AOE sensor (dzd carrier ("Could not find the object to attach the AOE to" -5)); every UpdateRate s find objects within Radius that pass NumRayObjectTests line-of-sight rays from the centre (rays need the collision world) and post enter/leave in cxy.
- Maps to: SensorManager::AOE + SceneQuery::sweepLine for the occlusion rays.
- Confidence: G (dispatch [D] from the 0130b960/0132c880/01311f90 jump-table walk; field names [G] from the proxy reflection functions; native offsets [I] layout rule, checked against handler reads where cited). Difficulty: M (occlusion rays need collision).

### 0x67f (1663) `fzb` SFStaticAreaOfEffectSensorRequest (Java id 544)
- Status: unhandled (client area spells / area effects). Dispatch: 0130b960 case 0x67f (and 0x680) -> 0130cbc0 [D]; receipt 0130b860 (receipt 0xd0 `fwe`: ada, pt = request GUID, ckF = mgr+0x28 sensor GUID, cW; sent if Receipt, or ConditionalReceipt and cW != 0) [D dispatch, G body].
- Response: 0x67b `cxy` (Java 535: egu new owners, egv types, egw positions, egx lost owners) from 012f30e0 / 0140bd80 [G]; cdd/fob case 535.
- Senders / usage [J]: cdd SFAreaSensorFO, fob.

| # | Java | original name | type | wire presence | native x86 off | meaning / units |
|---|---|---|---|---|---|---|
| 0 | V | AssignGUID | Z |  | 0x28 |  |
| 3 | wE | InitiallyActivated | Z |  | 0x38 |  |
| 4 | eiI | NumRayObjectTests | I |  | 0x3c |  |
| 5 | Radius | Radius | F |  | 0x40 |  |
| 7 | aa | ReportObjectRemove | Z |  | 0x29 |  |
| 8 | ab | SensorGUID | SFGUID |  | 0x30 |  |
| 9 | ggh | StaticPosition | SFVector3 |  | 0x48 | StaticPosition |
| 10 | emH | UpdateRate | F |  | 0x44 |  |

Handler behaviour:
1. Create AOE sensor (ggh StaticPosition); every UpdateRate s find objects within Radius that pass NumRayObjectTests line-of-sight rays from the centre (rays need the collision world) and post enter/leave in cxy.
- Maps to: SensorManager::AOE + SceneQuery::sweepLine for the occlusion rays.
- Confidence: G (dispatch [D] from the 0130b960/0132c880/01311f90 jump-table walk; field names [G] from the proxy reflection functions; native offsets [I] layout rule, checked against handler reads where cited). Difficulty: M (occlusion rays need collision).

### 0x682 (1666) `hqo` SFDistanceOfInterestSensorRequestBase (hqo) (Java id 545)
- Status: abstract base, unhandled (correctly). Dispatch: no case in 0130b960 [D].
- Response: subclass jnp -> 0x681 `hoy` (536).
- Senders / usage [J]: never.

| # | Java | original name | type | wire presence | native x86 off | meaning / units |
|---|---|---|---|---|---|---|
| 0 | V | AssignGUID | Z |  | 0x28 |  |
| 3 | wE | InitiallyActivated | Z |  | 0x38 | InitiallyActivated |
| 4 | iva | PenetrationDistance | F |  | 0x3c | PenetrationDistance (m) |
| 6 | aa | ReportObjectRemove | Z |  | 0x29 |  |
| 7 | ab | SensorGUID | SFGUID |  | 0x30 |  |
| 8 | emH | UpdateRate | F |  | 0x40 | UpdateRate |

Handler behaviour:
1. Never sent.
- Maps to: SensorManager.
- Confidence: D (dispatch [D] from the 0130b960/0132c880/01311f90 jump-table walk; field names [G] from the proxy reflection functions; native offsets [I] layout rule, checked against handler reads where cited). Difficulty: S.

### 0x684 (1668) `jnp` SFObjectAttachedDistanceOfInterestSensorRequest (Java id 546)
- Status: unhandled (no 1048 sender). Dispatch: 0130b960 case 0x684 (and 0x687) -> 0130cc90 [D]; receipt 0130b860 (receipt 0xd0 `fwe`: ada, pt = request GUID, ckF = mgr+0x28 sensor GUID, cW; sent if Receipt, or ConditionalReceipt and cW != 0) [D dispatch, G body].
- Response: 0x681 `hoy` (536: egu, egv, egx) from 012f3aa0 / 0140c940 [G/I].
- Senders / usage [J]: none found.

| # | Java | original name | type | wire presence | native x86 off | meaning / units |
|---|---|---|---|---|---|---|
| 0 | V | AssignGUID | Z |  | 0x28 |  |
| 3 | wE | InitiallyActivated | Z |  | 0x38 |  |
| 4 | dzd | ObjectToAttachToGUID | SFGUID |  | 0x48 | carrier ("Could not find the object to attach the DOI to" -5; "unsupported collision scheme(%s) for sensor object attached to the DOI" -1) |
| 5 | iva | PenetrationDistance | F |  | 0x3c |  |
| 7 | aa | ReportObjectRemove | Z |  | 0x29 |  |
| 8 | ab | SensorGUID | SFGUID |  | 0x30 |  |
| 9 | emH | UpdateRate | F |  | 0x40 |  |

Handler behaviour:
1. Objects whose collision scheme penetrates the carrier by PenetrationDistance [I].
- Maps to: SensorManager + physics.
- Confidence: G (dispatch [D] from the 0130b960/0132c880/01311f90 jump-table walk; field names [G] from the proxy reflection functions; native offsets [I] layout rule, checked against handler reads where cited). Difficulty: M (needs collision).


## C. To verify later

1. Sensor evaluation cadence on the client: is `01273c10` run once per ClientEngine tick, and does the line-sweep run
   `01276000` process one sensor per call (it reads only the first entry of mgr+0x88) or all (caller loop)?
2. `lob.a(jna)` -> `coy()/coz()`: confirm in Java that AllLoaded is what ends the loading screen / LoadStage (marked [I]
   "blocks world entry"); which objects count in TotalCount/LoadCount (sphere tree world+0x150 membership: terrain pages,
   props, actors?) and what vtbl+0x94 / +0x10 "loaded" mean, so the rebuild counts the same set.
3. `im` (0x17a): which objects carry the report flag obj+0x68 (set by assemble?), Loaded=false on unload.
4. Positional report: camera/microphone GUID read at native +0x38 vs `dzd`; TimeDelta/WindowSize path `012f2120`;
   rotation-delta metric `012f26c0`.
5. Line sweep: glQ bit 0x40 (hiv sends 65 = 1|64), LineSensorPlace values, whether `lB` is measured from the line start
   (DfAim assumes the camera), evaluation per frame.
6. Line containment: hit-location functions `012efac0` (constants 1.37083 / 1.77079) and `012efdc0`; scheme vtbl+0x54
   output (t vs distance); sphere-mode distance `|o - c| - r` (as decompiled, not a real ray-sphere test).
7. Ray-object containment `0132ed40`: ray origin offset and length, meaning of `ett` and WorldCoordinates=false.
8. Containment-family native +4 offset shift (only dho/czo checked); kef header `ab` placement.
9. kfx `cwr`: which camera block (+0x140/+0x180/+0x1c0) lands in which response matrix field (FUN_0125e010 order), and
   that RayDirection is left unnormalised.
10. AOE (ick/fzb -> `cxy`) vs DOI (jnp -> `hoy`) producer pairing (012f30e0/0140bd80, 012f3aa0/0140c940) and the AOE
    occlusion-ray rule.
11. `ky` vs `ees` for collision sensors; `dcx` (0x29e) producer (none found outside proxy code); `doy` <- fsi link (by content).
12. Disassemble the 0x52c sensor branch and 0x52d containment branch to confirm "no handler, no receipt".

---

# 4B. timer/missile family 2304, system family 3840, terrain-editor family 4096

Read-only research (fork OTHER-B, 2026-10-24). Evidence tags: [D] disassembly of the unpatched
`sfmiddleware_backup_pre_borderless.dll` (`disasm.py mw`), [G] Ghidra `Source\native\sfmiddleware\functions`, [J] Java
`Source\java_1048debug`, [N] `Source\notes\shooter_impl.md` (main-build server emulation `dfhost.services.ShooterService`,
which reproduces these handlers and was run headless against the real Java), [I] inferred.

Conventions used below:
- **Native request header** (all three families): +0x08 RequestingObjectGUID (`ada`), +0x10 ConditionalReceipt (`jse`),
  +0x18 request GUID, +0x20 Receipt (`awP`), +0x22 u16 proxy id; payload from +0x28 in class-hierarchy order. All
  "native off" values below were computed by the hierarchy rule and **confirmed against the handler reads** unless marked
  [I].
- Original field names come from the proxy reflection serializers (alphabetical original names) [G].
- Receipt rule (all three receipt functions): Receipt set -> always send; else ConditionalReceipt set and result != 0 ->
  send; else nothing. Payload dwords [0,1] ada, [2,3] engine GUID (manager field, -1/0 when not set), [4,5] request
  GUID, [6] result.

---

## A. Timer family 2304 (`kgr` base) — SFTimerRequestManager

Dispatcher `0131ece0` [D] (manager = scene-request owner +0x48, wrapper `0127c620`), receipt `0131ebe0` -> response
**0xde `om` = SFTimerResponse** (Java 6144; `ckF` = timer GUID from mgr+0x28/+0x2c) [G]. Cases [D]: 0xa8 -> `0131ef30`,
0xaa -> `0131f5d0`, 0x13b -> `0131f840`, 0x534 -> `0131fc80`, **0x52e: no action, no receipt** (silently dropped),
0x48c / 0x48d: engine-internal requests with no Java proxy (`SFCreate*AutoTimerEngineInternalRequest`, distributed-timer
pipe at req+0xb0) — not needed. Anything else: "Unknown Timer Request: ".

Per-frame driver `0126ac60` (SFTimerManager, list world+0x194) [G]: for each timer by type id (vtbl[1]):
0x32 SFInterpolatingTimerObject -> `012ef680` then place the bound object (`012e5520`); 0x3f -> `0126ad80`
(animation auto timer, not this family); **0x41 SFVelocityAutoTimer -> `0126add0`**; **0x43 SFPhysicsVelocityAutoTimer
-> `0126b3c0`**; others vtbl+0x14. Timers live in `world+0x194` (add `0126a950`, remove `0126aad0`, lookup by GUID
`0126a9f0`). Results go through `0127b590` to the response pipe recorded at creation (`01276f70` stores the batch's
pipe param) — "Could NOT locate the responsepipe for the timerresponse" otherwise [G].

**Why the client needs it:** (1) remote-object smoothing — `izh` SFWorldMeshObject in interpolation mode (`fin`,
toggled by `handleObjectInterpolationMessage`) moves itself with 0xa8 instead of 0x7a [J izh.java:738-825];
(2) every visible arrow/spell/siege projectile on the client (`yc` SFMissileObject, `hgr` SFObjectShooter, `god`
SFObjectBouncer, SFSpecialEffectMissileParticleTrajectory) is a 0xaa/0x13b auto timer whose 0xdf/0x13a result drives
the impact effect. The collision query depends on the chunk-C collision world (sphere trees world+0x14c, scene list
+0x20c).

### 0xa9 (169) `kgr` SFTimerRequestBase (Java 2304)
- Status: abstract base, never sent; no dispatcher case. Fields: V AssignGUID (+0x28, bool), kre AutoUpdate (+0x29,
  bool; **not read by any client handler** [G]), dt TimerGUID (+0x30, SFGUID). Typed base response `djr` (0xbe) is never
  produced natively (the native base receipt is `om` 0xde) [G][N: the dfhost bug "Unhandled response djr"].
- Maps to: shared header of the new `TimerRequestManager`. Confidence D (dispatch) / G (layout). Difficulty S.

### 0xa8 (168) `fpt` PositionInterpolatingTimerRequest (Java 2307)
- Status: unhandled. Dispatch 0131ece0 -> **0131ef30** [D]; receipt 0131ebe0 (om 0xde, ckF = timer GUID); typed
  response `jos` 0x253 (KeyPointId) exists in the proxy table but **no native code creates it** [G] -> never sent.
- Sender [J]: `izh` SFWorldMeshObject only: `bMa()` create (mask 1) when interpolation is switched on, `bMb()` remove
  (mask 0x8000) when switched off / cleanUp, and per movement message in interpolation mode the modify
  `2|0x1000|0x2000|0x800|0x400|8|0x10` with StartPosFromObject = true, FromPos = current Position, FromRot = current
  Euler, ToPos/ToRot = new transform (Euler from quaternion `bPb()`), FromTotalTime = time of the previous update
  (`jpG`), ToTotalTime = now. V false, dt = `MessageDelegator.DT()` (new GUID kept in `jpF`), bT = object engine GUID.

| # | Java | original name | type | mask bit | native off | meaning |
|---|---|---|---|---|---|---|
| 0 | V | AssignGUID | bool | - | +0x28 | 1: allocate the timer GUID (GUID service `0120b1c0` vtbl[1] on +0x30) |
| 1 | kre | AutoUpdate | bool | - | +0x29 | unused by the handler [G] |
| 2 | bT | ObjectGUID | SFGUID | - | +0x38 | object moved by the timer (lookup `0126f090`) [D: lea ebx,[edi+0x38]] |
| 3 | gmy | PositionInterpolatingTimerRequestType | int | - | +0x40 | 1 create, 2 modify, 0x8000 delete; modify sub-bits below |
| 4 | gmz | StartPosFromObject | bool | - | +0x44 | take From pos/rot from the object's current placement |
| 5 | dt | TimerGUID | SFGUID | - | +0x30 | timer id |
| 6 | gmE | FromPos | Vec3 | 0x5000 | +0x48 | start position (m) |
| 7 | gmF | FromRot | Vec3 | 0x2000 | +0x54 | start Euler; quaternion = D3DXQuaternionRotationYawPitchRoll(yaw=y, pitch=x, roll=z) [D] |
| 8 | gmB | FromTotalTime | float | 8 | +0x60 | start time (s, game TotalTime) |
| 9 | gmC | ToPos | Vec3 | 0x800 | +0x64 | end position |
| 10 | gmD | ToRot | Vec3 | 0x400 | +0x70 | end Euler (same convention) |
| 11 | gmA | ToTotalTime | float | 0x10 | +0x7c | end time (s) |

- Handler 0131ef30 [G; Euler order D]:
  1. Convert ToRot and FromRot to quaternions (YawPitchRoll with (y, x, z)).
  2. mask & 1 (create): look up ObjectGUID in the scene; missing -> log "Could not find Complex to create Interpolator
     to:" return **-5**. New SFInterpolatingTimerObject (0x70 bytes, type 0x32): GUID = new or TimerGUID (mgr+0x28 =
     GUID for the receipt), requester = ada; From pos/rot = object's 16.16 position × 1/65536 (`016a95fc`) and object
     quaternion when StartPosFromObject, else FromPos/FromRot; To pos/rot; times From/To; current time = From; object
     GUID stored; register in the timer list. Return 0.
  3. mask & 2 (modify): object must exist (-5), timer must exist ("Could NOT find the timer", -5) and be type 0x32
     ("Not correct TimerObject!", -5); then per bit: 0x1000 From pos (object or FromPos), 0x2000 From rot (object or
     FromRot), 0x800 ToPos, 0x400 ToRot, 8 FromTotalTime (also resets current = From), 0x10 ToTotalTime (current =
     From). Return 0.
  4. mask & 0x8000 (only if neither 1 nor 2): delete = the 0x534 handler 0131fc80 (result returned).
- Per-frame `012ef680` [G]: current += frame dt (double at frame+0x28); if current >= ToTotalTime: pos = To, rot = To
  (stays there until modified/deleted, never self-deletes, no response); else t = (current - From)/(To - From),
  pos = lerp, rot = D3DXQuaternionSlerp. Then `012e5520` places the object (same as 0x7a absolute set).
- Note: because From = previous update time and To = now, the object trails the authoritative position by one update
  interval (intended smoothing) [I from J+G].
- Maps to: new `native/middleware/mw_timer.cpp` TimerRequestManager + `ActorObjectRequests::place` (actor_object_requests.hpp)
  for the placement; needs the frame clock already used by `GameWorld`.
- Confidence: dispatch D; field layout G (handler reads match); Euler order D; behaviour G. Difficulty **M** (simple
  math, but needs the scene object registry with 16.16 positions and the ordering vs 0x7a in the same frame).

### 0xaa (170) `jdj` SFCreateVelocityAutoTimerRequest (Java 2308) — straight missile
- Status: unhandled. Dispatch -> **0131f5d0** [D]; receipt om 0xde (ckF = timer GUID; the handler always returns 0 [G]).
  Result (one per timer): **0xdf `anr` = SFVelocityAutoTimerResponse (Java 6145)**, produced by `0126add0` [G].
- Senders [J/N]: `yc` SFMissileObject.createVelocityAutoTimer (straight spells; jwz = missile speed), `jvv` test object,
  `bkm` worldbuilder, SFSpecialEffectMissileParticleTrajectory (client visual). Cancel with 0x534 using `anr.ckF` / dt.

| # | Java | original name | type | native off | timer off | meaning |
|---|---|---|---|---|---|---|
| 0 | eX | AddCollisionSensor | bool | +0x38 | +0x9c | run the collision test each frame |
| 1 | V | AssignGUID | bool | +0x28 | | new GUID vs TimerGUID |
| 2 | kre | AutoUpdate | bool | +0x29 | | unused |
| 3 | eT | GlobalStartTime | float | +0x3c | +0x68 | launch time (game TotalTime, s) |
| 4 | eY | HookToObject | bool | +0x40 | +0x2a | requester object is moved with the missile; at create its scene node "active/collidable" byte (+0x2d) is cleared so the missile cannot hit it |
| 5 | fb | IgnoreGUIDs | SFGUID[] | +0x44 | list | exclusion list (copied `012159d0` only when UseIgnoreGUIDs) |
| 6 | fe | IgnorePhysicsObjectTypes | int | +0x54 | +0xbc | node skipped when (node physics type +0xa4 & mask) != 0 |
| 7 | eS | LineLength | float | +0x58 | +0x6c | look-ahead added to each step's test segment (m) |
| 8 | eR | MaxDistanceTravel | float | +0x5c | +0x64 | max travel (m) |
| 9 | eQ | OwnerGUID | SFGUID | +0x60 | +0x10 | owner (copied, not used in the test) |
| 10 | Position | Position | Vec3 | +0x68 | +0x4c, +0x90 | start position |
| 11 | Rotation | Rotation | quat (x,y,z,w) | +0x74 | | rotates StartDirection |
| 12 | StartDirection | StartDirection | Vec3 | +0x84 | | local direction |
| 13 | fd | StopWhenHittingSomething | bool | +0x90 | +0x29 | delete timer after a hit result |
| 14 | fc | StopWhenReachingMaxDistance | bool | +0x91 | +0x28 | delete after the max-distance result |
| 15 | dt | TimerGUID | SFGUID | +0x30 | +0x08 | |
| 16 | jwz | UnitAdvancePrSecond | float | +0x94 | +0x70 | speed (m/s) |
| 17 | fa | UseIgnoreGUIDs | bool | +0x98 | +0x38 | |
| 18 | bT | ObjectGUID | SFGUID | +0xa0 | +0x30 | present iff AddCollisionSensor (wire condition) |

- Create 0131f5d0 [D for the copies at 0131f700-0131f7d4]: if HookToObject, find the requester's node and clear its
  +0x2d; allocate SFVelocityAutoTimer (200 bytes, type 0x41); GUID as AssignGUID; mgr+0x28 = GUID; copy fields as in the
  table; **direction = normalize(rotate(Rotation, StartDirection))** (`0125e0b0` = q·v·q⁻¹ with conjugate, then
  D3DXVec3Normalize) [D]; store the response pipe; register. Return 0.
- Per frame `0126add0` + step `012ef800` [G]:
  1. If finished (vtbl+0x10, byte +0xc0) skip.
  2. elapsed = frameTotalTime - GlobalStartTime; d = dir × elapsed × speed; if |d| > MaxDistanceTravel then d = dir ×
     MaxDistanceTravel and reached = true. new = start + d, each coordinate clamped to ±32768. Segment = previous
     position -> new position, length |new - prev| + LineLength. Previous := new.
  3. reached -> response 0xdf with HasHit 0, **MaxDistanceTravelled 1**, HitDistance = FLT_MAX (`016243a4`), Position =
     current, ObjectGUID/OwnerGUID 0; then delete if StopWhenReachingMaxDistance. Return.
  4. If AddCollisionSensor: candidates = nodes from the sphere-tree root (world+0x1b4 → +0x14c) and scene list
     (+0x20c) plus spatial query `01266880(segment)`; keep nodes with type 0x27, physics type & IgnorePhysicsObjectTypes
     == 0, active byte +0x2d, not in IgnoreGUIDs (`012efa50`); line test via the node's collision scheme vtbl+0x54(node,
     segment, &hit, &t, 3) accepting result 0 or -3; nearest t wins.
  5. Hit -> point = start + v × max(0, t - 0.01/|v|); HitLocation (`012efbe0`): -1 unless the node is a character (type
     0x26, physics flags & 0xc00c0): angle between shot and target facing >= 1.3707963 rad -> 0 (FRONT) else 1 (BACK)
     [G; Java names via SFSkillConstants$HitLocationTypes N]. Response 0xdf: HasHit 1, HitDistance = |hit - start
     position|, ObjectGUID = node +0x20, OwnerGUID = node +0x28, ResourceType = node +0xdc, Position = hit point,
     SourcePosition = missile position this frame. Delete if StopWhenHittingSomething.
  6. If HookToObject: place the requester object at the missile transform (`012e5520`).
- Response 0xdf `anr` fields (native order): ada, EngineGUID(ckF = timer), RequestGUID(pt), Result(cW 0), HasHit(aKQ),
  HitDistance(aKS), HitLocation(aKP), MaxDistanceTravelled(aKR), ObjectGUID(bT), OwnerGUID(eQ), Position,
  ResourceType, SourcePosition [G reflection 01123860].
- Maps to: new `mw_timer.cpp` VelocityAutoTimer + a `CollisionWorld::segmentNearest(seg, typeMask, ignore)` query that
  chunk C (physics agent, `mw_physics.hpp`) must expose; until then answer with MaxDistanceTravelled only (no hits),
  reported as Unimplemented.
- Confidence: dispatch D, create D/G, update G (+N cross-check by a running emulation). Difficulty **L** (needs the
  collision world and node GUID/owner/ResourceType fields).

### 0x13b (315) `dc` SFCreatePhysicsVelocityAutoTimerRequest (Java 2309) — ballistic missile (arrows, siege)
- Status: unhandled. Dispatch -> **0131f840** [D]; receipt om 0xde; result **0x13a `ecr` =
  SFPhysicsVelocityAutoTimerResponse (Java 6146)** from `0126b3c0` [G].
- Senders [J/N]: `yc` SFMissileObject.ax (missileinfo `SFUsePhysicsVelocityAutoTimer`; arrows mass 1.0, v0 100,
  vmax 500, 300 m), `hgr` SFObjectShooter (eR 9000, eS 0.2, eU 0.2, eV 4, MaxVelocity 300), `god` SFObjectBouncer
  (re-launches on each 6146 with the reflected velocity).

| # | Java | original name | type | native off | timer off | meaning |
|---|---|---|---|---|---|---|
| 0 | eX | AddCollisionSensor | bool | +0x38 | +0x70 | collision test on |
| 1 | V | AssignGUID | bool | +0x28 | | |
| 2 | kre | AutoUpdate | bool | +0x29 | | unused |
| 3 | eT | GlobalStartTime | float | +0x3c | +0x78 | launch time |
| 4 | eY | HookToObject | bool | +0x40 | +0x22 | as 0xaa (if the requester is missing the flag is cleared) |
| 5 | fb | IgnoreGUIDs | SFGUID[] | +0x44 | list | |
| 6 | fe | IgnorePhysicsObjectTypes | int | +0x54 | +0x80 | |
| 7 | eS | LineLength | float | +0x58 | +0x74 | |
| 8 | eU | Mass | float | +0x5c | +0xa0 | gravity factor (see step) |
| 9 | eR | MaxDistanceTravel | float | +0x60 | +0x24 | |
| 10 | MaxVelocity | MaxVelocity | float | +0x64 | +0xa8 | speed cap along gravity |
| 11 | eW | ObjectEmitterVelocity | Vec3 | +0x68 | | added to the launch velocity (shooter's own velocity) |
| 12 | eQ | OwnerGUID | SFGUID | +0x78 | +0x10 | |
| 13 | Position | Position | Vec3 | +0x80 | +0x58, +0x94 | start |
| 14 | eZ | RotateObject | bool | +0x8c | +0xa4 | orient the hooked object along the velocity (else identity) |
| 15 | Rotation | Rotation | quat | +0x90 | | |
| 16 | StartDirection | StartDirection | Vec3 | +0xa0 | | **must be unit** (|len-1| > 0.001 -> log "Startdirection is NOT unit!", replaced by (0,1,0)) [G] |
| 17 | eV | StartVelocity | float | +0xac | | launch speed |
| 18 | fd | StopWhenHittingSomething | bool | +0xb0 | +0x21 | |
| 19 | fc | StopWhenReachingMaxDistance | bool | +0xb1 | +0x20 | |
| 20 | dt | TimerGUID | SFGUID | +0x30 | +0x08 | |
| 21 | fa | UseIgnoreGUIDs | bool | +0xb2 | +0x28 | |
| 22 | bT | ObjectGUID | SFGUID | +0xb8 | +0x48 | iff AddCollisionSensor |

- Create 0131f840 [G]: unit check; hook as 0xaa; SFPhysicsVelocityAutoTimer (0xd8 bytes, type 0x43); **v0 = eW +
  normalize(rotate(Rotation, StartDirection)) × StartVelocity**; copy; register; return 0.
- Per frame `0126b3c0` → step `012f0240` / trajectory `012f0620` [G, decompile partly garbled; N reproduced it]:
  t = max(0, frameTotalTime - GlobalStartTime); p(t) = p0 + v0·t + gravity term g·Mass·t² with the speed along gravity
  capped at MaxVelocity (linear after the cap time); expired when the horizontal (xz) distance from the start exceeds
  MaxDistanceTravel, or the 3D distance exceeds 2000 m; coordinates clamped ±32768; segment = previous -> new, length
  + LineLength. g is the scene gravity vector (environment physics, `world+0x1c0`→+4; request 0x57 `krc` sets it).
  - expired -> 0x13a with HasHit 0, MaxDistanceTravelled 1 (+0x38 byte), HitDistance FLT_MAX, Position = current,
    Velocity; delete if StopWhenReachingMaxDistance.
  - hit (same candidate filter and nearest-t rule as 0xaa; `012f05e0` = ignore list) -> HitNormal from
    D3DXPlaneFromPoints of the hit triangle (scheme vtbl+0x18/+0x20/+0x28), point = start + v(t - 0.01/|v|),
    HitLocation as 0xaa, HitDistance from the start position, ObjectGUID/OwnerGUID/ResourceType from the node,
    SourcePosition, Velocity; delete if StopWhenHittingSomething.
- Response 0x13a `ecr` (native order): EngineGUID, HasHit, HitDistance, HitLocation, HitNormal(feN), MaxDistanceTravelled,
  ObjectGUID, OwnerGUID, Position, RequestGUID, ResourceType, Result, SourcePosition, Velocity(Vt) [G reflection 01121f20].
- Maps to: `mw_timer.cpp` PhysicsVelocityAutoTimer + chunk-C collision query + environment gravity
  (`EnvironmentState` 0x57 physics request already exists).
- Confidence: dispatch D, create G, trajectory G-garbled/N (gravity constant and the exact cap formula must be
  disassembled: `012f0620`). Difficulty **L**.

### 0x534 (1332) `gxa` SFDeleteAutoTimerRequest / ShooterCancel (Java 2310)
- Status: unhandled. Dispatch -> **0131fc80** [D]; receipt om 0xde. Also called by 0xa8 mask 0x8000.
- Fields: header **dt TimerGUID** (native +0x30, base field), V (+0x28), kre (+0x29) unused.
- Handler [G]: look up the timer GUID; missing -> "SFTimerRequestManager::deleteTimer: Could not get the timerobject:"
  **-5**. Type 0x43 or 0x41 with HookToObject -> unregister from the hooked owner (`012fde50`, failure -> "Could not find
  the timer in owner object." returns its code); type 0x32 ok; other types "unsupported timer to delete:" **-1**.
  Remove from the timer list (`0126aad0`, failure "Error removing from timermanager" -> code) and release the GUID
  (GUID service vtbl[2]); return 0. No result response for the cancelled timer.
- Senders [J]: yc.qi (after its result), hgr, god, jvv, SFSpecialEffectMissileParticleTrajectory.
- Maps to: `mw_timer.cpp`. Confidence D/G. Difficulty S.

### 0x52e (1326) `dzt` routed delete-timer (Java 2311, header ddr DestinationGUID)
- Status: unhandled. Client dispatcher: **explicit case with no action and no receipt** [D: 0131ece0 path for 0x52e has
  no call]. Sender `ajt` SFCommandEngineRouter (admin routing to another engine node). Native-side: ignore silently.
- Confidence D. Difficulty S (no-op).

---

## B. System family 3840 (`kex` base) — SFSystemRequestManager (all admin/debug)

Dispatcher `01325090` [D] (wrapper `0127c850`); receipt `01324f80` -> **0x2f1 `hsx`** (base SFResponseBase layout
ada/ckF/pt/cW; ckF left 0) [G]. All senders are ADMIN chat commands or command-engine routing [J oa.java:82-93,
cbh.java:20, fwx, jje, ajt]. None is needed to play; implement as debug no-ops with correct receipts first.

### 0x2f0 (752) `kex` base — abstract, never sent, no case. Difficulty S.

### 0x2f5 (757) `hzi` SystemIProfRequest (Java 3841) and 0x521 (1313) `bww` routed variant (Java 3842, header ddr)
- Dispatch: both -> **013252b0** [D]; receipt 0x2f1 (result 0).
- Senders: `oa` admin commands iprof_enable / iprof_pause / iprof_report_mode / iprof_move_frame_cursor /
  iprof_move_zone_cursor / iprof_select_current_zone / iprof_select_parent_zone (hzi), `ajt` (bww to node ddr).

| # | Java | original | type | mask | native off | effect (013252b0) [G] |
|---|---|---|---|---|---|---|
| 0 | HA | SystemIProfRequestType | int | - | +0x28 | bit mask |
| 1 | iGQ | DisplayData | bool | 0x100 | +0x2c | DAT_019a470c = show profiler overlay |
| 2 | HC | EnableDataRecording | bool | 2 | +0x2d | DAT_0169c210 recording on/off |
| 3 | HB | EnableProfiling | bool | 1 | +0x2e | on: store requester GUID (DAT_016a95e0/e4) and response pipe; profiling + recording on; off: both off |
| 4 | HE | FrameCursorDelta | int | 8 | +0x30 | frame cursor -= delta, clamped 0..127 |
| 5 | iGP | ReportData | bool | 0x80 | +0x34 | DAT_019a0d59 = send profiler data responses |
| 6 | HD | ReportMode | int | 4 | +0x38 | DAT_019427b4 |
| 7 | HF | ZoneCursorDelta | int | 0x10 | +0x3c | zone cursor += delta |
| - | | | | 0x20 / 0x40 | | `01214760` / `012147a0` (select current / parent zone [I from command names]) |

- Data path: the per-frame profiler `01215030` sends **0x522 `avk`** (ProfilerTexts, ZoneSelectedPosX, ZoneTimeHistory)
  to the stored pipe when ReportData [G]; the server-side `jje` forwards such data to the client as 0x52b.
- Maps to: `mw_core` (log) — a profiler is out of scope; accept and receipt only. Confidence D (dispatch) / G.
  Difficulty S (stub) / L (real profiler, not needed).

### 0x384 (900) `fzm` SystemPhysicsDebugInfoRequest (Java 3843)
- Dispatch -> **01325390** [D]; returns -1 when no scene (mgr+0x1c == 0), else 0; receipt 0x2f1.
- Field haS SystemPhysicsDebugInfoRequestType (+0x28): bit 1 iterates the scene's physics objects formatting
  "PrimitiveIds %d %d" into a local buffer, bit 2 walks an object list (`01261cc0`/`01262a10`) — **no output is
  produced** in this build [G]. Sender `fwx` SFChatProxyPhysics cases 3/4 (haS 1/2).
- Maps to: no-op + receipt. Confidence G. Difficulty S.

### 0x388 (904) `gda` SystemDebugInfoRequest (Java 3844) and 0x513 (1299) `czw` routed variant (Java 3845, header ddr)
- Dispatch: both -> **01325540** [D]; receipt 0x2f1; -1 when no scene.
- Fields: hfp PhysicsTypeFilter (+0x28), hfq PrintSensedObjects (+0x2c), HD ReportMode (+0x30), hfo
  SystemDebugInfoRequestType (+0x34).
- Handler [G]: header line "\n\nNodeID = %d:\n" (czw, node = ddr low u16 at +0x3e) or "\n\nLocal Node:\n"; then by
  type: 1 scene objects filtered by PhysicsTypeFilter (`0126d510`), 2 manager world+0x1ac dump (`012796b0`), 3 manager
  world+0x1a8 (`01276630`), 4 "NumTotalThings = %d" (scene +0x14 + mgr(+0x1a8)+0x34 + mgr(+0x1ac)+0x18), 5 `0127ae30`,
  6 `0126c300`, 7 world+0x1a8 with PrintSensedObjects (`01276930`), 8 `0126dbf0`. ReportMode 1 ->
  OutputDebugStringA(text); otherwise the text is split into 29,999-char chunks, each sent as **0x389 `ezs`**
  (EngineGUID, EngineServerNodeID, NumTotalThings, ReportString, RequestGUID, Result) to the batch pipe. Receiver `ajt`
  (routes back to the admin).
- Senders: `oa` admin debug commands (8 call sites), `ajt` (czw with HD = 2).
- Maps to: stub that returns the text "not available" via 0x389 or just the receipt. Confidence G. Difficulty S/M.

### 0x493 (1171) `eqo` SystemLevelManagementRequest (Java 3846)
- Dispatch: **receipt only, result 0, no other effect** [D: case 0x493 jumps straight to 01324f80].
- Fields (all ignored natively): bwC LoadSphereMultiply (+0x28), bwA NumObjectsPerFrame (+0x2c), bwB
  NumObjectsPerSecond (+0x30), fwo SystemLevelManagementRequestType (+0x34), fwp UseAmortizer (+0x38), fwq
  UseObjectsPerFrame (+0x39). Sender `cbh` SFChatProxyLevels (admin `levels_*` settings: amortizer on, 10 objects per
  frame/second, load-sphere multiply 1.1).
- Maps to: receipt only (matches the original). Confidence D. Difficulty S.

### 0x519 (1305) `knh` SystemDebugPrint (Java 3847)
- Dispatch: inline [D]: `OutputDebugStringA(text)` with the std::string at +0x2c (SSO when capacity < 0x10), result 0,
  receipt 0x2f1. Field bD original name **Text** (reflection `010f48a0`; the skeleton's "SystemPhysicsDebugInfoRequestType"
  label is a mis-match). Sender `jje` SFCommandManagerPlayer (text from a server message `dzs.eND`, jse/awP false).
- Maps to: `mw_core` Log (write to the middleware log instead of / in addition to OutputDebugString). Confidence D.
  Difficulty S.

### 0x52b (1323) `hsf` SystemIProfDisplayRequest (Java 3848)
- Dispatch -> **01325920** [D]; result 0; receipt 0x2f1.
- Fields: HA SystemIProfRequestType (+0x28; Java sends 6), ioR Enable (mask 1, +0x2c -> mgr+0x34), ixd Texts
  (`csi[]`, mask 2, +0x30 -> list copy `01215b00`), bkJ ZoneSelectedPosX (mask 4, +0x40 -> mgr+0x78), bkI
  ZoneTimeHistory (Vec2[], mask 4, +0x44 -> vector copy). Native draws the received profiler texts/graph as an
  overlay [I: reader of mgr+0x30/+0x34/+0x78 not traced]. Sender `jje` (forwards server profiler data `kav`).
- Maps to: stub (store, do not draw) or a debug overlay through the 2D layer later. Confidence D/G. Difficulty S.

---

## C. Terrain-editor family 4096 (`aqs` base) — SFTerrainEditorRequestManager (worldbuilder only)

Dispatcher `01325d30` [D, re-disassembled]: an **if-chain** (`mov edx, imm; cmp cx, dx`), not a jump table (why the
generic decoder failed). Whole batch is skipped unless `mgr+0x24 → +0xbc == 0`; when mgr byte +0x3c is set only 0x2cc
is processed. Confirmed ids: 0x2cc, 0x2cd, 0x2ce, 0x2cf, 0x2d0, 0x2d1, 0x34c, 0x34d, 0x34e, 0x3bf, 0x3c1, 0x6e9,
0x6ea, 0x6eb, 0x6ec, **0x6f0** (nb is handled; the Ghidra-regex table missed it), else "Unknown Terrain Editor Request:".
Responses are posted directly (`0120e8d0`) by 0x2cd, 0x34c, 0x6e9, 0x6ec [D].

**Senders in the 1048 JAR [J]:** only `bkm` SFWorldbuilderLogic (0x2cd) and `bqz` worldbuilder level converter
(`spenefett.worldbuilder.managers.SFLevelConverter`: 0x6e9, 0x6eb, 0x6ec); no sender for the rest. **None is sent by
the game client (SFMainClient/SFMainStandalone paths).** Recommendation: log once per id ("worldbuilder-only") and send
no receipt; do not implement for the playable client. Difficulty S (stub) for all; a real editor would be XL.

| id | cls | original (Java id) | fields (native off) | native action [D for calls, G for meaning] |
|---|---|---|---|---|
| 0x2cb | aqs | base (4096) | - | abstract, never sent |
| 0x2cc | izi | SFTerrainEditorSetBrushRequest (4097) | BrushType +0x28, CurveType +0x2c, EditedMeshes GUID[] +0x30, Height +0x40, IsAbsoluteHeight +0x44, Radius +0x48, SelectedChannel +0x4c, SelectedTexture +0x50, ShowLight +0x54, ShowWireframe +0x55, Strength +0x58, TerrainEditorMode +0x5c, UseSurfaceNormal +0x60, Volume +0x64 | copies the brush state into the editor (all fields read [D]) |
| 0x2cd | ekv | mouse/brush input (4098) | InvertDown +0x28, LeftButtonDown +0x29, MouseX +0x2c, MouseY +0x30, RequestSample +0x34 | picks the terrain under the mouse (`13e9cc0`, `12eb600`), applies the brush; RequestSample -> posts a sample response [D calls] |
| 0x2ce | cah | undo/redo (4099) | IsRedo +0x28 | `13eae20` redo / `13eadd0` undo |
| 0x2cf | eix | (4100) | ForceRecreate +0x28, ObjectGUID +0x30 | two object lookups, `1289630` ×2: rebuild terrain mesh of the object [I] |
| 0x2d0 | iai | (4101) | - | `13eb3f0` (save/commit [I]) |
| 0x2d1 | lo | (4102) | ShowWireframe +0x28 | sets wireframe flag |
| 0x34c | vj | (4103) | - | `110ccc0`/`110cd00`/`13ec070`/`1289c30`/`13cfe90` + response (export info [I]) |
| 0x34d | alv | (4104) | Materials int[] +0x28 | `13ec250` (set material list) |
| 0x34e | lhr | road request (4105) | OnlyFindAffectedVertices +0x28, RoadGUID +0x30 | `1269fe0` lookup; "road is not a mesh object !!"; `13ec430` (fit terrain to road) |
| 0x3bf | lge | MeshChannelsRequest (4106) | ChannelId +0x28, MeshChannelsRequestType +0x2c, ObjectGUID +0x30 | `1326b20` |
| 0x3c1 | dgo | (4107) | ChannelIds int[] +0x28, ObjectGUID +0x38 | `1326c40` |
| 0x6e9 | imy | vegetation export (4108) | ObjectGUID +0x28, OutputFile +0x30, TerrainFileName +0x4c, VegetationXmlFile +0x68 | `1326d40`/`1327b90` + response; sender bqz |
| 0x6ea | ise | (4109) | BmpPath +0x28, ConfigFile +0x44, SFTMFileName +0x60 | `13290b0` (bitmap → SFTM conversion [I]) |
| 0x6eb | ikn | (4110) | BaseName +0x28, TerrainFileName +0x44, XmlPath +0x60, XmlTemplateFileName +0x7c | `13eeba0`; sender bqz |
| 0x6ec | jkc | (4111) | ModifiedTerrainMeshes +0x28 | `13ed970` + response; sender bqz |
| 0x6f0 | nb | (4112) | ChannelId +0x28, ClearDissipation +0x2c, Distance +0x30 | `13efd10` (channel dissipation [I]) |

Confidence: dispatch D; field names G; meanings mostly I. Difficulty S (stub).

---

## To verify later

1. `012f0620` ballistic formula and the scene gravity constant/source (disassemble; the Ghidra output is garbled):
   exact role of Mass (+0xa0) and the MaxVelocity cap; the expiry flag at timer +0x7c (horizontal vs 3D distance).
2. The 0xa8 per-frame order vs 0x7a in the same frame, and that `012ef680` uses the frame delta (frame+0x28 double)
   while velocity timers use absolute TotalTime (frame+0x08).
3. HitLocation semantics (`012efbe0`): which facing axis of the target and which angle convention give FRONT (0) vs
   BACK (1); `DAT_016a969c` = -1.0, `DAT_016a9694` = 0.0 are the constants used.
4. Node fields used in results: +0x20 ObjectGUID, +0x28 OwnerGUID, +0xdc ResourceType, +0xa4 physics type, +0x2d active,
   node type 0x27, character 0x26 — must exist in the chunk-C collision/scene model.
5. The collision candidate sets (sphere-tree root world+0x14c, scene list +0x20c, `01266880` spatial query) and the
   collision-scheme line test vtbl+0x54 argument 3 (mode) and its -3 result.
6. `01276f70` / `0127b590` response-pipe binding: which receive queue (root 0xc0 recvResponses) the 0xde/0xdf/0x13a
   responses reach in the x64 middleware.
7. kre AutoUpdate: confirm no reader anywhere (only the timer adapters?); dzt 0x52e being a silent drop.
8. iProf overlay reader of SFSystemRequestManager +0x30/+0x34/+0x78 (hsf) and the 0x522 sender `01215030`.
9. Terrain editor: the batch gate `mgr+0x24 → +0xbc == 0` meaning, and the response ids posted by 0x2cd/0x34c/0x6e9/0x6ec
   (only relevant for a worldbuilder port).

---

## 4C. Physics-owned requests (listed only, NOT specified here)

Owned by the physics agent (chunk C, concurrent work). Dispatch ids/handlers decoded from the SFPhysicsRequestManager dispatcher `013327c0` [D] (receipt `013326c0`), sensors from `0130b960` [D]; see PLAYABLE_DESIGN.md section 4 for the walk-controller details. Status: "routed" = reaches `PhysicsWorld` / `NoPhysics` in `mw_engine.cpp` and is reported.

| id | class | Java id | original name (reflection) | handler [D] | status |
|---|---|---|---|---|---|
| 0x87 | `dmf` | 3330 | PhysicsModifyObjectRelativeRequest | 01333140 | unhandled |
| 0x88 | `igp` | 3329 | PhysicsModifyObjectRequest | 01332c50 | routed |
| 0x8a | `zc` | 3328 | - | - | unhandled |
| 0x8b | `gfn` | 3331 | PhysicsSystemModifyRequest | 01333520 | unhandled |
| 0xa0 | `diu` | 519 | PhysicsStateSensorRequest | 0130e6c0 | unhandled |
| 0x17e | `kzf` | 3333 | PhysicsWalkControllerRequest | 013339b0 | routed |
| 0x1a1 | `dba` | 3334 | PhysicsHorseControllerRequest | 01333e40 | unhandled |
| 0x202 | `kf` | 3335 | PhysicsSwimControllerRequest | 01336810 | routed |
| 0x203 | `eyf` | 3336 | PhysicsHoverControllerRequest | 01336ca0 | unhandled |
| 0x204 | `fea` | 3337 | PhysicsBoatControllerRequest | 013370e0 | unhandled |
| 0x221 | `mad` | 3338 | - | 01335ea0 | unhandled |
| 0x224 | `kel` | 3339 | PhysicsClimbLadderControllerRequest | 013375b0 | routed |
| 0x230 | `eoc` | 3340 | PhysicsForceFieldRequest | 013379f0 | unhandled |
| 0x236 | `afq` | 3341 | - | 01336400 | unhandled |
| 0x23d | `aeb` | 3342 | PhysicsMountSwimControllerRequest | 01338740 | unhandled |
| 0x23e | `ivs` | 3343 | PhysicsObjectInfoRequest | 01338c40 | unhandled |
| 0x244 | `ijh` | 527 | PhysicsMovementSensorRequest | 0130ffc0 | unhandled |
| 0x270 | `hxj` | 3344 | PhysicsTankControllerRequest | 01338ec0 | unhandled |
| 0x294 | `kwh` | 3345 | PhysicsAnimatedInfluenceRequest | 013393d0 | unhandled |
| 0x2f9 | `jki` | 3346 | PhysicsVolumeModifierRequest | 01339a60 | unhandled |
| 0x313 | `kev` | 3347 | - | 0133a570 | unhandled |
| 0x37c | `emh` | 3348 | PhysicsAnimationSimpleStreamControllerRequest | 0133a860 | unhandled |
| 0x382 | `gag` | 3349 | - | 0133af20 | unhandled |
| 0x43e | `byv` | 3350 | PhysicsAnimationDragonControllerRequest | 0133b0a0 | unhandled |
| 0x4d3 | `khc` | 3351 | PhysicsModifyPhysicsObjectTypeRequest | 0133a310 | unhandled |
| 0x565 | `gaw` | 3352 | PhysicsSystemModifyRequest | - | unhandled |
| 0x578 | `hal` | 3353 | - | 01335990 | unhandled |
| 0x59e | `ado` | 3354 | - | 01334390 | unhandled |
