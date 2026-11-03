#pragma once
// Unity scene mirror, protocol v1 + minor 1 "parts" + minor 2 "UI overlay" + minor 3 "effects" (64bit\UnityClient\MIRROR_PROTOCOL.md is the contract; offsets below are
// asserted against it). DF64_UNITY_MIRROR=1: GameWorld writes the dynamic scene state (camera, environment, actors,
// skinned bone poses) into the pagefile-backed mapping Local\DF64UnityMirror_v1 once per rendered world frame, on the
// render thread (no extra thread). Optional DF64_UNITY_PLAYER=<exe>: the Unity player is started as a child of the game
// window (-parentHWND <hwnd> delayed) and killed at shutdown. Without DF64_UNITY_MIRROR nothing here is created.
// API-neutral: no D3D types. The reader half (MirrorReader) is used by the unit test and mirror_dump.exe.
#include <algorithm>
#include <array>
#include <cctype>
#include <chrono>
#include <functional>
#include <unordered_map>
#include <cmath>
#include <cstddef>
#include <cstdint>
#include <cstring>
#include <string>
#include <vector>
namespace df64::unity_mirror {
constexpr uint32_t kMagic=0x34364644u;   // "DF64"
constexpr uint32_t kVersion=1;
constexpr uint32_t kHeaderBytes=512;
constexpr uint32_t kTotalBytes=16u*1024u*1024u;
constexpr uint32_t kActorTableOffset=4096;
constexpr uint32_t kActorBytes=192;
constexpr uint32_t kBoneDataOffset=1024u*1024u;
constexpr uint32_t kBoneBytes=40;
constexpr uint32_t kMaxActors=(kBoneDataOffset-kActorTableOffset)/kActorBytes;
// v1.1 parts table (MIRROR_PROTOCOL.md "## v1.1 parts"): the last 2 MiB of the block. Bone data ends where it starts.
constexpr uint32_t kMinorVersion=7;   // v1.7 (2026-10-28): material shader table (every material's effective shader; header 504..511, slot + 9.5 MiB); v1.6 (2026-10-28): modern ocean fields in header 480..503 (oceanMode/seed/scale/flags, f64 wave time); v1.5: 2 slots (32 MiB), absolute offsets, control page, actor/part extras, two UI textures (MIRROR_PROTOCOL.md "## v1.5 ..."); v1.4: v1.4: first-person camera layer fields in header 360..371, header flag bit1 = first-person view; v1.3: effects block at 12 MiB (MIRROR_PROTOCOL.md "## v1.3 effects"); v1.2: UI overlay fields in header 256..359
constexpr uint32_t kPartTableOffset=14u*1024u*1024u;
constexpr uint32_t kPartBytes=512;
constexpr uint32_t kMaxPartTextures=4;
constexpr uint32_t kMaxParts=(kTotalBytes-kPartTableOffset)/kPartBytes;
// v1.3 effects block (MIRROR_PROTOCOL.md "## v1.3 effects"): 12..14 MiB, announced by header eventCount (= bytes used) /
// eventTableOffset (= kEffectsOffset). Bone data now ends at 12 MiB.
constexpr uint32_t kEffectsOffset=12u*1024u*1024u;
constexpr uint32_t kEffectsBytes=kPartTableOffset-kEffectsOffset;
// v1.5 extras (inside each slot): actor extras at 9 MiB, part extras at 10 MiB; bone data now ends at 9 MiB.
constexpr uint32_t kActorExtraOffset=9u*1024u*1024u,kActorExtraBytes=64,kPartExtraOffset=10u*1024u*1024u,kPartExtraBytes=512;
constexpr uint32_t kMaxBones=(kActorExtraOffset-kBoneDataOffset)/kBoneBytes;
// v1.5 slots: the mapping holds kSlots blocks of kTotalBytes (= slot size, header totalBytes stays 16 MiB). Offsets in the
// header / actor boneOffset / effects header are absolute in the mapping. Control page (not under the seqlock) in slot 0's
// first page: uiFrameLive (u64) and one slotSeq (u64) per slot.
constexpr uint32_t kSlots=2,kSlotBytes=kTotalBytes,kMappingBytes=kSlots*kSlotBytes;
constexpr uint32_t kUiFrameLiveOffset=1024,kSlotSeqOffset=1088,kSlotSeqStride=64;
constexpr uint32_t kMaxPartMaterialStates=8,kMaxPartMaterialShaders=3;
// v1.7 material shader table (MIRROR_PROTOCOL.md "## v1.7 material shaders"): at slot base + 9.5 MiB (the free tail of the actor
// extras MiB). nameCount names of kMaterialShaderNameBytes (char, zero padded), then at +kMaterialShaderRowsOffset one row per part
// (parallel to the part table) of kMaterialShaderSlots u16: row[m] = index of material m's effective shader (the global shader
// when it is on, else the material's own; kMaterialShaderNone = no entry: the reader keeps the v1.5 rule).
constexpr uint32_t kMaterialShaderOffset=9u*1024u*1024u+512u*1024u,kMaterialShaderNameBytes=64,kMaxMaterialShaderNames=256,kMaterialShaderSlots=32;
constexpr uint32_t kMaterialShaderRowsOffset=kMaxMaterialShaderNames*kMaterialShaderNameBytes,kMaterialShaderRowBytes=kMaterialShaderSlots*2;
constexpr uint16_t kMaterialShaderNone=0xffff;
constexpr uint32_t kEffectsMagic=0x58464644u;   // "DFFX"
constexpr uint32_t kEffectsVersion=1;
constexpr uint32_t kEffectsHeaderBytes=64,kEffectBatchBytes=128,kEffectParticleBytes=48,kEffectLightBytes=64,kEffectTracerBytes=64,kEffectTracerVertexBytes=16,kEffectDecalBytes=128;
constexpr uint32_t kMaxEffectBatches=1024,kMaxEffectParticles=32768,kMaxEffectLights=256,kMaxEffectTracers=512,kMaxEffectTracerVertices=16384,kMaxEffectDecals=512;
static_assert(uint64_t(kEffectsHeaderBytes)+uint64_t(kMaxEffectBatches)*kEffectBatchBytes+uint64_t(kMaxEffectParticles)*kEffectParticleBytes+uint64_t(kMaxEffectLights)*kEffectLightBytes
    +uint64_t(kMaxEffectTracers)*kEffectTracerBytes+uint64_t(kMaxEffectTracerVertices)*kEffectTracerVertexBytes+uint64_t(kMaxEffectDecals)*kEffectDecalBytes<=kEffectsBytes,"effects capacity");
// batch kind: 1 = quad emitter (quadparticle.teq), 2 = explosion sprite (eparticle.teq), 3 = spherical light inner glow (spherelight.teq)
namespace effect_kind {constexpr uint32_t quad=1,explosion=2,glow=3;}
// blend: 0 = SRCALPHA/INVSRCALPHA (every original particle/tracer/glow pass), 1 = SRCALPHA/ONE (additive), 2 = premultiplied ONE/INVSRCALPHA
namespace effect_blend {constexpr uint32_t alpha=0,additive=1,premultiplied=2;}
namespace effect_batch_flags {constexpr uint32_t hdr=1,fog=2,alphaTest=4;}
namespace effects_flags {constexpr uint32_t clientDoesNotDraw=1;}   // mirror-only: the client simulated these but drew none of them
namespace effect_light_flags {constexpr uint32_t outer=1,inner=2;}
namespace effect_decal_flags {constexpr uint32_t staticOnly=1;}
constexpr const wchar_t* kMappingName=L"Local\\DF64UnityMirror_v1";
namespace header_flags {constexpr uint32_t inWorld=1,firstPerson=2,uiTexture=4,shuttingDown=8,mirrorOnly=16,renderLost=32,clientScene=64,creatorScene=128;}   // v1.5: bit5 render lost, bit6 client draws the frame (Unity hidden), bit7 (2026-10-31) the eye is in the character creator page
namespace water_flags {constexpr uint32_t surfaceFound=1,cameraUnderwater=2,localSwimming=4,localSubmerged=8;}   // v1.5 header 416
namespace actor_extra_flags {constexpr uint32_t castsShadow=1,inWater=2,swimming=4,submerged=8,dead=16,downed=32;}   // v1.5 actor extras +12
// v1.5 actor extras +20 lifeState (round 2): the owning game object's Java life state (keb.bBF, gfo.bdi): 0 unknown (no report),
// 1 alive, 2 downed (GANKMODE), 3 / 4 dead (DEAD controller). Reported by the mirror_life Java bridge (DfMirrorLife).
namespace life_state {constexpr uint32_t unknown=0,alive=1,downed=2,dead=3,deadFinal=4;}
inline bool lifeDead(uint32_t s){return s==life_state::dead||s==life_state::deadFinal;}
// The Java bridge's SFJNStub.log channel; n_log hands "<engine guid> <state>" to reportLifeText and writes nothing.
constexpr const char* kLifeChannel="DF64MirrorLife";
namespace part_extra_flags {constexpr uint32_t castsShadow=1,materialState=2,globalShader=4;}   // v1.5 part extras +0
// v1.5 part extras, per material +36 shaderUse (round 2): which 0xa7 constants the material's effective shader (.teq) reads,
// and what its AmbMaterial means. The original shaders never use ambient as a colour: face shaders read REPMaterialAmbient.x as
// the blood / pain factor, sfx / line-mesh shaders read REPGlobalMaterialAmbient as UV scroll speeds (+offsets), sm_scroll as a
// V offset, the timed explosions as duration + U scroll. bit4 resolved = the shader source was found (else all bits 0).
namespace shader_use {constexpr uint32_t localDiffuse=1,localAmbient=2,globalDiffuse=4,globalAmbient=8,resolved=16,ambientRoleShift=8,ambientRoleMask=0xff00;}
namespace ambient_role {constexpr uint32_t none=0,painFactor=1,uvScroll=2,vOffset=3,timedExplosion=4,interpolation=5;}
// v1.4 header viewFlags (360..371): bit0 the active camera controller is the first-person controller, bit1 a visible camera-layer
// actor is near the eye (the hands are in view). header_flags::firstPerson = bit0 | bit1.
namespace view_flags {constexpr uint32_t firstPersonController=1,cameraLayerInView=2;}
constexpr float kCameraLayerNear=.01f;   // camera_layers.hpp cameraLayerProjection: same FOV / aspect / far, near 0.01, depth cleared
constexpr float kCameraLayerInViewMetres=16.f;   // DfAim parks the hands 500 m below / behind the camera in third person
// v1.2 UI overlay (header 256..359). uiMode: how the UI image is shared; uiFlags bit0 = mirror-only (the client draws no
// world), bit1 = the shared texture has a keyed mutex (key 0 on both sides).
namespace ui_mode {constexpr uint32_t none=0,sharedTexture=1,cpu=2;}
namespace ui_flags {constexpr uint32_t mirrorOnly=1,keyedMutex=2;}
constexpr uint32_t kUiFormatBgra8=87;   // DXGI_FORMAT_B8G8R8A8_UNORM, rows top-down, alpha PREMULTIPLIED, gamma-space colour
constexpr uint32_t kUiAlphaPremultiplied=1;
// v1.2 CPU fallback block (uiMode 2): its own pagefile mapping, 2 seqlocked slots of tight BGRA rows.
constexpr const wchar_t* kUiBlockName=L"Local\\DF64UnityMirrorUI_v1";   // W3-F (L3-18): the client's block is this + "_<client pid>" (mirrorUiBlockName)
constexpr uint32_t kUiBlockMagic=0x49554644u;   // "DFUI"
constexpr uint32_t kUiBlockHeader=4096,kUiSlots=2,kUiSlotHeader=64,kUiSlotHeaderBytes=32;
// Shared-texture name prefix (uiMode 1): Local\DF64UnityMirrorUITex_v1_<client pid> (IDXGIResource1::CreateSharedHandle).
// W3-F (L3-07): textures recreated with uiGeneration g > 0 are named <prefix><client pid>_g<g> (mirrorUiTextureName); texture 1 = + "_1".
constexpr const wchar_t* kUiTexturePrefix=L"Local\\DF64UnityMirrorUITex_v1_";
namespace actor_flags {constexpr uint32_t visible=1,skinned=2,dead=4;}
namespace actor_kind {constexpr uint32_t unknown=0,localPlayer=1,otherPlayer=2,npc=3,mount=4,ship=5,item=6,firstPersonBody=7;}   // v1.5: 7
// Native extension inside the actor's reserved u32 (offset 76), see "## Native notes" in MIRROR_PROTOCOL.md.
// bit1 (v1.1): the object is an unskinned attachment drawn through its parent's parts (part.sourceObjectId == actorId);
// a v1.1 reader skips it as an actor, a v1.0 reader still sees it as a separate kind-6 item.
namespace actor_reserved {constexpr uint32_t firstPersonLayer=1,partOfParent=2;}
// v1.1 part flags.
namespace part_flags {constexpr uint32_t visible=1,skinned=2,attachedObject=4,boneAttached=8;}

#pragma pack(push,1)
struct Header {
    uint32_t magic,version,headerBytes,totalBytes;
    uint64_t seq,frameIndex;
    double gameTimeSeconds;
    uint64_t hostHwnd;
    uint32_t viewportWidth,viewportHeight,flags,reserved0;
    double cameraPosition[3];
    float cameraRotation[4];
    float verticalFovDegrees,nearPlane,farPlane,timeOfDayHours;
    float sunDirection[3],sunColor[3],ambientColor[3],fogColor[3];
    float fogStart,fogEnd,rainIntensity,snowIntensity,stormIntensity,cloudCover;
    double playerPosition[3];
    uint32_t actorCount,actorTableOffset,boneDataOffset,boneDataBytesUsed,eventCount,eventTableOffset;
    uint32_t partCount,partTableOffset,partBytes,minorVersion;   // v1.1 (zero in a v1.0 block)
    uint32_t uiMode,uiWidth,uiHeight,uiFormat;   // v1.2 UI overlay (all zero when no UI is shared)
    uint64_t uiFrameIndex;                        // v1.2: +1 per published UI image
    uint32_t uiAlphaMode,uiFlags,uiPitch,uiProcessId;
    char uiName[64];                              // v1.2: shared texture name (mode 1) or CPU block mapping name (mode 2), UTF-8
    float cameraLayerNear;                        // v1.4: near plane of the first-person camera layer (0.01; 0 = no layer actors this frame)
    uint32_t cameraLayerActors;                   // v1.4: actor entries with reserved bit0 (drawn in the camera layer) this frame
    uint32_t viewFlags;                           // v1.4: view_flags
    // v1.5 (372..467)
    uint32_t slotIndex,slotCount,slotBytes,mappingBytes,actorExtraOffset,actorExtraBytes,partExtraOffset,partExtraBytes;
    uint64_t slotSeq;
    float waterSurfaceY;uint32_t waterFlags;
    uint64_t localCharacterId,localMountId;
    uint32_t windowWidth,windowHeight,uiGeneration,uiTextureCount,publishHz,writerProcessId,droppedActors,droppedParts;
    uint32_t planetCount,planetTableOffset,planetEntryBytes;   // round 2 (468..479): sky planets table (0 = none)
    // v1.6 (480..503) modern ocean: mode 0 normal / 1 modern, the server's wave seed + amplitude scale (ocean_wave.hpp makeWaveSet),
    // flags (bit0 = the wave set is valid), wave time = seconds of the server's UTC day at this frame (ocean_wave.hpp waveTime).
    uint32_t oceanMode,oceanSeed;float oceanScale;uint32_t oceanFlags;double oceanWaveTime;
    // v1.7 (504..511) material shader table: absolute offset (0 = none this frame), names used, u16 slots per part row.
    uint32_t materialShaderOffset;uint16_t materialShaderNameCount,materialShaderSlots;
};
// v1.2 CPU UI block header (offset 0) and slot headers (offset kUiSlotHeader + i*kUiSlotHeaderBytes).
struct UiBlockHeader {uint32_t magic,version,width,height,pitch,format,slotCount,latestSlot,slotBytes,alphaMode;uint8_t reserved[24];};
struct UiSlotHeader {uint64_t seq,uiFrameIndex;uint8_t reserved[16];};
struct Actor {
    uint64_t actorId;
    uint32_t kind,flags;
    double position[3];
    float rotation[4];
    float scale[3];
    uint32_t boneCount,boneOffset,reserved;
    char modelName[112];
};
struct Bone {float position[3],rotation[4],scale[3];};
// Round 2 sky planets (sun + moons), highest Intensity first (misc::planetSlots order), at slot base + kPlanetTableOffset.
// dirToPlanet = normalize(planetPosition(p, eye) - eye) (cloud_params.hpp 013c5820); angularRadius = atan(mesh radius * max(scale)
// / distance) with the planets/*.xml mesh radii (sun 41.2, blue 40.7, red 20.6, ghost 20.3, else 20); lightColor rgb + Intensity.
namespace planet_flags {constexpr uint32_t visible=1,active=2,sun=4;}
namespace planet_kind {constexpr uint32_t sun=0,redMoon=1,blueMoon=2,ghostMoon=3,other=4;}
constexpr uint32_t kPlanetTableOffset=3072,kPlanetBytes=80,kMaxPlanets=4;
struct Planet {float dirToPlanet[3],angularRadius,selfLightDir[3],glare,planetColor[4],lightColor[4];uint32_t flags,kind;float reserved[2];};
inline uint32_t planetKindOf(const std::string& xmlName){std::string n=xmlName;for(auto& c:n)c=static_cast<char>(std::tolower(static_cast<unsigned char>(c)));
    const auto slash=n.find_last_of("/\\");if(slash!=std::string::npos)n=n.substr(slash+1);
    if(n.find("ghost")!=std::string::npos)return planet_kind::ghostMoon;if(n.find("red")!=std::string::npos)return planet_kind::redMoon;
    if(n.find("blue")!=std::string::npos)return planet_kind::blueMoon;if(n.find("sun")!=std::string::npos)return planet_kind::sun;return planet_kind::other;}
inline float planetMeshRadius(uint32_t kind){switch(kind){case planet_kind::sun:return 41.2f;case planet_kind::blueMoon:return 40.7f;case planet_kind::redMoon:return 20.6f;case planet_kind::ghostMoon:return 20.3f;default:return 20.f;}}
// HDRP pass 6: Darkfall's game hour from the sun planet's dirToPlanet - the inverse of environment_driver.hpp celestialTick's orbit
// phase (night half 00:00..04:48 at 2.5x, day half 04:48..24:00 at 0.625x; orbit angle 0 = rising at +X, pi = setting at -X).
inline float darkfallHourFromSun(const float dirToSun[3]){const double th=std::atan2(double(dirToSun[1]),double(dirToSun[0]));double ph=0.5+th/(2.0*3.14159265358979323846);ph-=std::floor(ph);
    const double d=ph<0.5?ph/2.5:0.2+(ph-0.5)/0.625;const double h=d*24.0;return static_cast<float>(h>=24.0?h-24.0:h);}
// v1.5 extras, parallel to the actor / part tables.
struct ActorExtra {uint64_t actorId;uint32_t spawnSerial,flags;int32_t waterState;uint32_t lifeState;uint64_t attachParentId,mountId;uint8_t reserved[24];};   // lifeState: round 2 (was reserved0)
struct PartMaterialState {float ambient[4],diffuse[4],power;uint32_t shaderUse;};   // shaderUse: round 2 (was reserved)
struct PartExtra {uint32_t flags,materialStateCount;float objectAmbient[4],objectDiffuse[4],objectPower;uint32_t reserved0;
    PartMaterialState materials[kMaxPartMaterialStates];char materialShaders[kMaxPartMaterialShaders][48];};
// ---- v1.3 effects block (at eventTableOffset; all offsets in it are absolute block offsets) ----
struct EffectsHeader {uint32_t magic,version,bytesUsed,flags,batchCount,batchOffset,particleCount,particleOffset,lightCount,lightOffset,tracerCount,tracerOffset,tracerVertexCount,tracerVertexOffset,decalCount,decalOffset;};
// One emitter's particles this frame. Particle positions are relative to origin (world, double).
struct EffectBatch {uint64_t emitterId;uint32_t kind,blend,firstParticle,particleCount,flags,atlas;double origin[3];char texture[72];};
// A camera-facing quad: corner c in {-.5,.5}^2 -> rotated by SFVectorRotateZ(rotation) (x' = x cos + y sin, y' = y cos - x sin),
// times size, along the camera right/up axes, plus position. uv: D3D convention (v down): uvOrigin + cornerUv*uvScale with
// cornerUv (0,1) at c=(-.5,-.5), (0,0) at (-.5,.5), (1,0) at (.5,.5), (1,1) at (.5,-.5). colour = vertex colour (saturated), times the texture.
struct EffectParticle {float position[3],size,rotation,color[4],uvOrigin[2],uvScale;};
// Dynamic point light (spherical light): colour = resolved outer palette colour (rgba), radius = outer radius.
struct EffectLight {uint64_t lightId;double position[3];float color[4],radius,innerRadius,intensity;uint32_t flags;};
// Tracer ribbon: vertexCount vertices from firstVertex, a triangle strip (topology 0) already facing the client camera.
struct EffectTracer {uint64_t tracerId,anchorId;uint32_t firstVertex,vertexCount,topology,blend;double origin[3];uint32_t flags,reserved;};
struct EffectTracerVertex {float position[3];uint8_t color[4];};   // position relative to the tracer origin; colour RGBA bytes
// Projected light (blood splat): volume mesh at position/rotation/scale; every surface inside gets colour (alpha blend).
struct EffectDecal {uint64_t decalId;double position[3];float rotation[4],scale[3],color[4],radius;uint32_t flags;char mesh[40];uint8_t reserved[4];};
struct PartTexture {uint32_t materialIndex;char name[60];};
// v1.1: one mesh the client draws for an actor this frame (its own .sfam/.sfm parts after mesh swaps, plus unskinned
// objects attached to it). Local TRS is relative to the owner's bone attachBone (Unity: bones[attachBone] transform, which
// carries the 0.0254 container scale) or to the owner's root object when attachBone == -1.
struct Part {
    uint64_t actorId,sourceObjectId;
    uint32_t actorIndex,flags;
    int32_t attachBone;
    uint32_t partIndex;
    float localPosition[3],localRotation[4],localScale[3];
    uint32_t textureCount,materialCount;
    char meshName[112];
    PartTexture textures[kMaxPartTextures];
    char shaderName[64];
};
#pragma pack(pop)
static_assert(sizeof(Header)==kHeaderBytes && sizeof(Actor)==kActorBytes && sizeof(Bone)==kBoneBytes && sizeof(Part)==kPartBytes && sizeof(PartTexture)==64);
static_assert(offsetof(Header,uiMode)==256 && offsetof(Header,uiWidth)==260 && offsetof(Header,uiHeight)==264 && offsetof(Header,uiFormat)==268 && offsetof(Header,uiFrameIndex)==272);
static_assert(offsetof(Header,uiAlphaMode)==280 && offsetof(Header,uiFlags)==284 && offsetof(Header,uiPitch)==288 && offsetof(Header,uiProcessId)==292 && offsetof(Header,uiName)==296 && offsetof(Header,cameraLayerNear)==360);
static_assert(offsetof(Header,cameraLayerActors)==364 && offsetof(Header,viewFlags)==368 && offsetof(Header,slotIndex)==372);
static_assert(offsetof(Header,slotCount)==376 && offsetof(Header,slotBytes)==380 && offsetof(Header,mappingBytes)==384 && offsetof(Header,actorExtraOffset)==388 && offsetof(Header,actorExtraBytes)==392);
static_assert(offsetof(Header,partExtraOffset)==396 && offsetof(Header,partExtraBytes)==400 && offsetof(Header,slotSeq)==404 && offsetof(Header,waterSurfaceY)==412 && offsetof(Header,waterFlags)==416);
static_assert(offsetof(Header,localCharacterId)==420 && offsetof(Header,localMountId)==428 && offsetof(Header,windowWidth)==436 && offsetof(Header,windowHeight)==440 && offsetof(Header,uiGeneration)==444);
static_assert(offsetof(Header,uiTextureCount)==448 && offsetof(Header,publishHz)==452 && offsetof(Header,writerProcessId)==456 && offsetof(Header,droppedActors)==460 && offsetof(Header,droppedParts)==464 && offsetof(Header,planetCount)==468 && offsetof(Header,oceanMode)==480);
static_assert(offsetof(Header,oceanSeed)==484 && offsetof(Header,oceanScale)==488 && offsetof(Header,oceanFlags)==492 && offsetof(Header,oceanWaveTime)==496 && offsetof(Header,materialShaderOffset)==504 && offsetof(Header,materialShaderNameCount)==508 && offsetof(Header,materialShaderSlots)==510);
static_assert(sizeof(ActorExtra)==kActorExtraBytes && offsetof(ActorExtra,spawnSerial)==8 && offsetof(ActorExtra,flags)==12 && offsetof(ActorExtra,waterState)==16 && offsetof(ActorExtra,lifeState)==20 && offsetof(ActorExtra,attachParentId)==24 && offsetof(ActorExtra,mountId)==32);
static_assert(sizeof(Planet)==kPlanetBytes&&offsetof(Planet,angularRadius)==12&&offsetof(Planet,glare)==28&&offsetof(Planet,planetColor)==32&&offsetof(Planet,lightColor)==48&&offsetof(Planet,flags)==64&&offsetof(Planet,kind)==68);
static_assert(offsetof(Header,planetCount)==468&&offsetof(Header,planetTableOffset)==472&&offsetof(Header,planetEntryBytes)==476&&kPlanetTableOffset+kMaxPlanets*kPlanetBytes<=4096&&kPlanetTableOffset>=kSlotSeqOffset+kSlots*kSlotSeqStride);
static_assert(sizeof(PartMaterialState)==40 && offsetof(PartMaterialState,shaderUse)==36 && sizeof(PartExtra)==kPartExtraBytes && offsetof(PartExtra,objectAmbient)==8 && offsetof(PartExtra,objectDiffuse)==24 && offsetof(PartExtra,objectPower)==40);
static_assert(offsetof(PartExtra,materials)==48 && offsetof(PartExtra,materialShaders)==368);
static_assert(uint64_t(kActorExtraOffset)+uint64_t(kMaxActors)*kActorExtraBytes<=kPartExtraOffset && uint64_t(kPartExtraOffset)+uint64_t(kMaxParts)*kPartExtraBytes<=kEffectsOffset,"v1.5 extras fit");
static_assert(uint64_t(kActorExtraOffset)+uint64_t(kMaxActors)*kActorExtraBytes<=kMaterialShaderOffset && uint64_t(kMaterialShaderOffset)+kMaterialShaderRowsOffset+uint64_t(kMaxParts)*kMaterialShaderRowBytes<=kPartExtraOffset,"v1.7 material shader table fits between the actor and part extras");
static_assert(sizeof(UiBlockHeader)==64 && sizeof(UiSlotHeader)==kUiSlotHeaderBytes && offsetof(UiBlockHeader,latestSlot)==28 && offsetof(UiBlockHeader,slotBytes)==32);
static_assert(offsetof(Header,partCount)==240 && offsetof(Header,partTableOffset)==244 && offsetof(Header,partBytes)==248 && offsetof(Header,minorVersion)==252);
static_assert(offsetof(Part,sourceObjectId)==8 && offsetof(Part,actorIndex)==16 && offsetof(Part,flags)==20 && offsetof(Part,attachBone)==24 && offsetof(Part,partIndex)==28);
static_assert(offsetof(Part,localPosition)==32 && offsetof(Part,localRotation)==44 && offsetof(Part,localScale)==60 && offsetof(Part,textureCount)==72 && offsetof(Part,materialCount)==76);
static_assert(offsetof(Part,meshName)==80 && offsetof(Part,textures)==192 && offsetof(Part,shaderName)==448 && kPartTableOffset%16==0);
static_assert(offsetof(Header,seq)==16 && offsetof(Header,frameIndex)==24 && offsetof(Header,gameTimeSeconds)==32 && offsetof(Header,hostHwnd)==40);
static_assert(offsetof(Header,viewportWidth)==48 && offsetof(Header,viewportHeight)==52 && offsetof(Header,flags)==56 && offsetof(Header,reserved0)==60);
static_assert(offsetof(Header,cameraPosition)==64 && offsetof(Header,cameraRotation)==88 && offsetof(Header,verticalFovDegrees)==104);
static_assert(offsetof(Header,nearPlane)==108 && offsetof(Header,farPlane)==112 && offsetof(Header,timeOfDayHours)==116);
static_assert(offsetof(Header,sunDirection)==120 && offsetof(Header,sunColor)==132 && offsetof(Header,ambientColor)==144 && offsetof(Header,fogColor)==156);
static_assert(offsetof(Header,fogStart)==168 && offsetof(Header,fogEnd)==172 && offsetof(Header,rainIntensity)==176 && offsetof(Header,snowIntensity)==180);
static_assert(offsetof(Header,stormIntensity)==184 && offsetof(Header,cloudCover)==188 && offsetof(Header,playerPosition)==192);
static_assert(offsetof(Header,actorCount)==216 && offsetof(Header,actorTableOffset)==220 && offsetof(Header,boneDataOffset)==224);
static_assert(offsetof(Header,boneDataBytesUsed)==228 && offsetof(Header,eventCount)==232 && offsetof(Header,eventTableOffset)==236);
static_assert(offsetof(Actor,kind)==8 && offsetof(Actor,flags)==12 && offsetof(Actor,position)==16 && offsetof(Actor,rotation)==40);
static_assert(offsetof(Actor,scale)==56 && offsetof(Actor,boneCount)==68 && offsetof(Actor,boneOffset)==72 && offsetof(Actor,reserved)==76 && offsetof(Actor,modelName)==80);
static_assert(offsetof(Bone,rotation)==12 && offsetof(Bone,scale)==28);
static_assert(sizeof(EffectsHeader)==kEffectsHeaderBytes && sizeof(EffectBatch)==kEffectBatchBytes && sizeof(EffectParticle)==kEffectParticleBytes && sizeof(EffectLight)==kEffectLightBytes);
static_assert(sizeof(EffectTracer)==kEffectTracerBytes && sizeof(EffectTracerVertex)==kEffectTracerVertexBytes && sizeof(EffectDecal)==kEffectDecalBytes && kEffectsOffset%16==0);
static_assert(offsetof(EffectBatch,kind)==8 && offsetof(EffectBatch,firstParticle)==16 && offsetof(EffectBatch,atlas)==28 && offsetof(EffectBatch,origin)==32 && offsetof(EffectBatch,texture)==56);
static_assert(offsetof(EffectParticle,size)==12 && offsetof(EffectParticle,rotation)==16 && offsetof(EffectParticle,color)==20 && offsetof(EffectParticle,uvOrigin)==36 && offsetof(EffectParticle,uvScale)==44);
static_assert(offsetof(EffectLight,position)==8 && offsetof(EffectLight,color)==32 && offsetof(EffectLight,radius)==48 && offsetof(EffectLight,flags)==60);
static_assert(offsetof(EffectTracer,firstVertex)==16 && offsetof(EffectTracer,topology)==24 && offsetof(EffectTracer,origin)==32 && offsetof(EffectTracer,flags)==56 && offsetof(EffectTracerVertex,color)==12);
static_assert(offsetof(EffectDecal,rotation)==32 && offsetof(EffectDecal,scale)==48 && offsetof(EffectDecal,color)==60 && offsetof(EffectDecal,radius)==76 && offsetof(EffectDecal,mesh)==84);
static_assert(offsetof(EffectsHeader,batchCount)==16 && offsetof(EffectsHeader,particleOffset)==28 && offsetof(EffectsHeader,tracerVertexOffset)==52 && offsetof(EffectsHeader,decalOffset)==60);

// ---- math (row-vector convention, p' = p*M, as the renderer and 64bit\UnityClient\World\Tools\export.py mat_to_quat) ----
using Mat4=std::array<float,16>;
// export.py mat_to_quat: R = M^T (column form), Shepperd branches, returns x,y,z,w. M = upper 3x3 of a row matrix
// whose rows are unit (scale removed). For a D3DX RotationQuaternion(q) matrix it returns +-q.
inline std::array<float,4> matToQuat(const Mat4& m){
    // R[i][j] = M[j][i]; M[r][c] = m[r*4+c]
    const auto R=[&m](int i,int j){return static_cast<double>(m[j*4+i]);};
    double x,y,z,w;const double t=R(0,0)+R(1,1)+R(2,2);
    if(t>0){const double s=std::sqrt(t+1)*2;w=s/4;x=(R(2,1)-R(1,2))/s;y=(R(0,2)-R(2,0))/s;z=(R(1,0)-R(0,1))/s;}
    else if(R(0,0)>R(1,1)&&R(0,0)>R(2,2)){const double s=std::sqrt(1+R(0,0)-R(1,1)-R(2,2))*2;w=(R(2,1)-R(1,2))/s;x=s/4;y=(R(0,1)+R(1,0))/s;z=(R(0,2)+R(2,0))/s;}
    else if(R(1,1)>R(2,2)){const double s=std::sqrt(1+R(1,1)-R(0,0)-R(2,2))*2;w=(R(0,2)-R(2,0))/s;x=(R(0,1)+R(1,0))/s;y=s/4;z=(R(1,2)+R(2,1))/s;}
    else{const double s=std::sqrt(1+R(2,2)-R(0,0)-R(1,1))*2;w=(R(1,0)-R(0,1))/s;x=(R(0,2)+R(2,0))/s;y=(R(1,2)+R(2,1))/s;z=s/4;}
    const double n=std::sqrt(x*x+y*y+z*z+w*w);if(!(n>0)||!std::isfinite(n))return {0,0,0,1};
    return {static_cast<float>(x/n),static_cast<float>(y/n),static_cast<float>(z/n),static_cast<float>(w/n)};
}
inline std::array<float,4> normalizedQuat(const std::array<float,4>& q){
    const float n=std::sqrt(q[0]*q[0]+q[1]*q[1]+q[2]*q[2]+q[3]*q[3]);if(!(n>0)||!std::isfinite(n))return {0,0,0,1};return {q[0]/n,q[1]/n,q[2]/n,q[3]/n};
}
// D3DXMatrixRotationQuaternion (row-vector), same law as actorPlacementMatrix / quaternionMatrix in the renderer.
inline Mat4 quatToMat(const std::array<float,4>& q){
    const float x=q[0],y=q[1],z=q[2],w=q[3];
    return {1-2*(y*y+z*z),2*(x*y+z*w),2*(x*z-y*w),0, 2*(x*y-z*w),1-2*(x*x+z*z),2*(y*z+x*w),0, 2*(x*z+y*w),2*(y*z-x*w),1-2*(x*x+y*y),0, 0,0,0,1};
}
// M = Scale * Rotation * Translation (row-vector): rows 0..2 are the scaled axes, row 3 the translation.
struct Trs {std::array<float,3> position{},scale{1,1,1};std::array<float,4> rotation{0,0,0,1};};
inline Trs decompose(const Mat4& m){
    Trs out;Mat4 r=m;
    for(int row=0;row<3;++row){const float l=std::sqrt(m[row*4]*m[row*4]+m[row*4+1]*m[row*4+1]+m[row*4+2]*m[row*4+2]);out.scale[row]=l;
        if(l>1e-12f)for(int c=0;c<3;++c)r[row*4+c]=m[row*4+c]/l;}
    // A mirrored basis (negative determinant) is folded into a negative X scale so the rotation stays proper.
    const float det=r[0]*(r[5]*r[10]-r[6]*r[9])-r[1]*(r[4]*r[10]-r[6]*r[8])+r[2]*(r[4]*r[9]-r[5]*r[8]);
    if(det<0){out.scale[0]=-out.scale[0];for(int c=0;c<3;++c)r[c]=-r[c];}
    out.rotation=matToQuat(r);out.position={m[12],m[13],m[14]};return out;
}

// Row-vector product a*b (same law as actorMultiply: double accumulation).
inline Mat4 multiply(const Mat4& a,const Mat4& b){Mat4 r{};for(int i=0;i<4;++i)for(int j=0;j<4;++j){double v=0;for(int k=0;k<4;++k)v+=double(a[i*4+k])*b[k*4+j];r[i*4+j]=static_cast<float>(v);}return r;}

// ---- v1.5 client-side rules (pure, unit-tested; GameWorld::mirrorPublish uses them) ----
// Attachment folding: node i (an actor the client draws) hangs on node parent (-1 = none / not drawn) at bone (-1 = the root).
// An unanimated attached node folds into the FIRST NON-FOLDED ancestor: owner, bone and reference = that ancestor's bone (or
// root) world matrix; the node's part local = node root * inverse(reference). Nested chains (arrow on a bow in the hand, effect
// mesh on a staff) therefore all land on the hand bone. A bone >= pose size stops the fold (the object stays its own actor).
struct FoldNode {int32_t parent=-1,bone=-1;bool animated=false;const Mat4* root=nullptr;const std::vector<Mat4>* pose=nullptr;};
struct FoldResult {bool folded=false;uint32_t owner=0;int32_t bone=-1;Mat4 reference{};};
inline std::vector<FoldResult> foldAttachments(const std::vector<FoldNode>& nodes){
    std::vector<FoldResult> out(nodes.size());std::vector<uint8_t> done(nodes.size(),0);
    const auto resolve=[&](auto&& self,size_t i,int depth)->void{
        if(done[i])return;done[i]=1;const auto& n=nodes[i];
        if(n.animated||depth>32||n.parent<0||static_cast<size_t>(n.parent)>=nodes.size()||static_cast<size_t>(n.parent)==i)return;
        const size_t p=static_cast<size_t>(n.parent);self(self,p,depth+1);
        if(out[p].folded){if(out[p].owner!=i)out[i]=out[p];return;}   // (a cycle back to i: stays its own actor)
        const auto& owner=nodes[p];if(!owner.root)return;Mat4 reference=*owner.root;
        if(n.bone>=0){if(!owner.pose||static_cast<size_t>(n.bone)>=owner.pose->size())return;reference=multiply((*owner.pose)[static_cast<size_t>(n.bone)],*owner.root);}
        out[i]={true,static_cast<uint32_t>(p),n.bone>=0&&owner.animated?n.bone:-1,reference};};
    for(size_t i=0;i<nodes.size();++i)resolve(resolve,i,0);
    return out;
}
// Actor kind. baseName = lower-case file name without extension, definition = the lower-cased definition path.
inline bool raceBody(const std::string& baseName){for(const char* p:{"alfar_","dwarf_","hum_","mahirim_","mirdain_","ork_","orc_"})if(baseName.rfind(p,0)==0)return true;return false;}
inline uint32_t actorKindOf(const std::string& baseName,const std::string& definition,bool animated,bool cameraLayer,uint64_t id,uint64_t localCharacter,uint64_t localMount){
    if(localCharacter&&id==localCharacter)return actor_kind::localPlayer;
    if(localMount&&id==localMount)return actor_kind::mount;
    const bool race=raceBody(baseName);
    if(cameraLayer&&race)return actor_kind::firstPersonBody;
    if(definition.find("boat_playercontrolled")!=std::string::npos&&definition.find("_sail")==std::string::npos&&definition.find("_water_")==std::string::npos)return actor_kind::ship;
    if(!animated)return actor_kind::item;
    if(baseName.rfind("horse",0)==0)return actor_kind::mount;
    return race?actor_kind::otherPlayer:actor_kind::npc;
}
// Mounted rider: a rider-eligible object attached to the mount, else the mount's own attachment parent when eligible, else the
// last non-mount camera target when it still exists. links = (child, parent) pairs.
template<class Eligible,class Exists> uint64_t mountedRider(uint64_t mount,const std::vector<std::pair<uint64_t,uint64_t>>& links,Eligible eligible,uint64_t lastCharacter,Exists exists){
    for(const auto& [child,parent]:links)if(parent==mount&&child!=mount&&eligible(child))return child;
    for(const auto& [child,parent]:links)if(child==mount&&parent!=mount&&eligible(parent))return parent;
    return lastCharacter&&lastCharacter!=mount&&exists(lastCharacter)?lastCharacter:0;
}

// ---- round 2 pure helpers (unit-tested) ----
// shaderUse of an effect: effectFile = the shader definition's effect file (any case / path), source = its text.
inline uint32_t shaderUseOf(const std::string& effectFile,const std::string& source){
    std::string base=effectFile;const auto slash=base.find_last_of("/\\");if(slash!=std::string::npos)base=base.substr(slash+1);
    for(auto& c:base)c=static_cast<char>(std::tolower(static_cast<unsigned char>(c)));
    // A semantic counts when it is bound (": REPx" on a line that is not commented out), not when it only appears in a comment.
    const auto bound=[&](const char* semantic){const std::string key=semantic;size_t at=0;
        while((at=source.find(key,at))!=std::string::npos){
            const size_t nl=source.rfind('\n',at);const size_t lineStart=nl==std::string::npos?0:nl+1;const std::string line=source.substr(lineStart,at-lineStart);
            const bool colon=line.rfind(':')!=std::string::npos,commented=line.find("//")!=std::string::npos||line.find("/*")!=std::string::npos;
            const size_t end=at+key.size();const bool whole=end>=source.size()||!(std::isalnum(static_cast<unsigned char>(source[end]))||source[end]=='_');
            if(colon&&!commented&&whole)return true;at=end;}
        return false;};
    uint32_t use=shader_use::resolved;
    if(bound("REPMaterialDiffuse"))use|=shader_use::localDiffuse;
    if(bound("REPMaterialAmbient"))use|=shader_use::localAmbient;
    if(bound("REPGlobalMaterialDiffuse"))use|=shader_use::globalDiffuse;
    if(bound("REPGlobalMaterialAmbient"))use|=shader_use::globalAmbient;
    uint32_t role=ambient_role::none;const auto starts=[&](const char* p){return base.rfind(p,0)==0;};
    if(use&(shader_use::localAmbient|shader_use::globalAmbient)){
        if(starts("animface")||starts("animorkface"))role=ambient_role::painFactor;
        else if(starts("sfx_spell")||starts("shaderlinemesh")||starts("sfx_meshtexturescroll"))role=ambient_role::uvScroll;
        else if(starts("sm_scroll"))role=ambient_role::vOffset;
        else if(starts("sfx_timed_"))role=ambient_role::timedExplosion;
        else if(starts("sfx_meshexplotion_control"))role=ambient_role::interpolation;}
    return use|(role<<shader_use::ambientRoleShift);
}
// Life-state reports from the Java bridge (n_log channel kLifeChannel, any thread) -> mirrorPublish. Thread-safe.
bool parseLifeText(const std::string& text,uint64_t& id,uint32_t& state);   // "<engine guid> <state>", false = malformed
void reportLifeText(const std::string& text);
void reportLifeState(uint64_t id,uint32_t state);
// Copies the current reports into out (cleared first); when there are more than pruneAbove (> 0) of them, drops the ids for
// which keep(id) is false.
void lifeStates(std::unordered_map<uint64_t,uint32_t>& out,size_t pruneAbove=0,const std::function<bool(uint64_t)>& keep={});
void clearLifeStates();
// W3-F (L3-14): drops the report of one id (the client forgot that object / reissues its local GUID).
void forgetLifeState(uint64_t id);
// Unity player watchdog (pure): the client restarts a player it launched when it exited, at most `budget` times, `delayMs`
// after the exit was first seen.
// W3-F (L3-06): a launch that FAILED is a player that is down (the caller keeps drawing the world itself); the caller reports
// every launch with launchResult, and each consecutive failure doubles the delay (back-off, at most maxDelayMs).
struct PlayerWatch {
    uint32_t budget=3,delayMs=3000,restarts=0,failedLaunches=0,maxDelayMs=60000;uint64_t exitSeenAt=0;bool down=false;
    uint32_t currentDelayMs()const{const uint64_t d=uint64_t(delayMs)<<std::min<uint32_t>(failedLaunches,6u);return static_cast<uint32_t>(std::min<uint64_t>(d,std::max(delayMs,maxDelayMs)));}
    void launchResult(bool ok){failedLaunches=ok?0u:failedLaunches+1u;}
    // running = the launched player process is alive. Returns true when the caller should launch it again now.
    bool tick(bool running,uint64_t nowMs){
        if(running){down=false;exitSeenAt=0;return false;}
        if(!down){down=true;exitSeenAt=nowMs;}
        if(restarts>=budget||nowMs-exitSeenAt<currentDelayMs())return false;
        ++restarts;down=false;exitSeenAt=0;return true;}
};
// v1.5 publish cap (DF64_UNITY_MIRROR_MAX_HZ), world frames and the shared UI. W3-F (L3-13): the schedule advances by one period
// (last = now rounded every interval up to whole client frames: 150 Hz instead of 240 at 300 fps), with at most one period of
// credit after a stall (one catch-up frame, no burst). last 0 = first call (due). Returns true when this frame is due.
inline bool capDue(std::chrono::steady_clock::time_point& last,std::chrono::steady_clock::time_point now,std::chrono::steady_clock::duration period){
    if(!last.time_since_epoch().count()){last=now;return true;}
    if(now-last<period)return false;
    last+=period;if(last<now-period)last=now-period;return true;}
// Client-drawn scenes (round 2): level pages Unity has no copy of (the character creator zz_charcreator.lvl; W4-A: the dungeon
// pages a07_dungeon1.lvl, n23_dungeon1.lvl, ..., about 2 km under their surface tile, spheres r 124-194 m). True when the
// page name contains one of the comma-separated, case-insensitive patterns ("none" / "0" / empty entries never match).
inline bool clientScenePage(const std::string& pageName,const std::string& patterns){
    std::string n=pageName;for(auto& c:n)c=static_cast<char>(std::tolower(static_cast<unsigned char>(c)));
    size_t start=0;
    for(;;){const auto comma=patterns.find(',',start);std::string p=patterns.substr(start,comma==std::string::npos?std::string::npos:comma-start);
        while(!p.empty()&&p.front()==' ')p.erase(p.begin());while(!p.empty()&&p.back()==' ')p.pop_back();
        for(auto& c:p)c=static_cast<char>(std::tolower(static_cast<unsigned char>(c)));
        if(!p.empty()&&p!="none"&&p!="0"&&n.find(p)!=std::string::npos)return true;
        if(comma==std::string::npos)return false;start=comma+1;}
}
constexpr const char* kDefaultClientScenes="charcreator,dungeon";   // W4-A (L5-01): dungeon pages are client scenes too
std::string clientScenePatternsFromProcess();   // DF64_UNITY_MIRROR_CLIENT_SCENES (read once), default kDefaultClientScenes minus playerScenesFromFile(DF64_UNITY_PLAYER)
// 2026-10-31 HDRP creator: header bit7 (creatorScene) = the eye is inside a streamed page matching kCreatorPattern (any mirror mode).
// A Unity player that draws a page itself says so in kPlayerScenesFile next to its exe (written by its build, one page pattern
// per line, '#' comments); those patterns leave the DEFAULT client-scene list (an explicit DF64_UNITY_MIRROR_CLIENT_SCENES is
// used verbatim). No file / an older player: the client keeps drawing the creator itself (bit6), as before.
constexpr const char* kCreatorPattern="charcreator";
constexpr const wchar_t* kPlayerScenesFile=L"DFMirrorScenes.txt";
std::string playerScenesFromFile(const std::wstring& playerExe);   // lower-case comma list, "" = no file / nothing declared
std::string clientScenesWithout(const std::string& patterns,const std::string& drawn);   // "none" when nothing is left
uint32_t playerRestartBudgetFromProcess();      // DF64_UNITY_PLAYER_RESTART (read once): restarts allowed, default 3, 0 = never

// ---- one frame, as GameWorld fills it (writer copies it into the mapping) ----
struct Frame {
    uint64_t frameIndex=0;double gameTimeSeconds=0;uint64_t hostHwnd=0;uint32_t viewportWidth=0,viewportHeight=0,flags=0;
    std::array<double,3> cameraPosition{};std::array<float,4> cameraRotation{0,0,0,1};
    float verticalFovDegrees=45,nearPlane=1,farPlane=500,timeOfDayHours=-1;
    std::array<float,3> sunDirection{0,-1,0},sunColor{1,1,1},ambientColor{1,1,1},fogColor{0,0,0};
    float fogStart=0,fogEnd=1,rainIntensity=0,snowIntensity=0,stormIntensity=0,cloudCover=-1;
    std::array<double,3> playerPosition{};
    float cameraLayerNear=0;uint32_t viewFlags=0;   // v1.4 (cameraLayerActors is counted by the writer)
    float waterSurfaceY=0;uint32_t waterFlags=0;uint64_t localCharacterId=0,localMountId=0;   // v1.5
    uint32_t oceanMode=0,oceanSeed=0;float oceanScale=1;uint32_t oceanFlags=0;double oceanWaveTime=0;   // v1.6 modern ocean
    std::vector<Actor> actors;   // boneOffset is filled by the writer from boneFirst
    std::vector<uint32_t> boneFirst;   // per actor: first index into bones (ignored when boneCount==0)
    std::vector<Bone> bones;
    std::vector<Part> parts;   // v1.1; actorIndex = index into actors (parts of dropped actors are dropped)
    // v1.5: parallel to actors / parts; a size mismatch (e.g. empty) = no extras table this frame.
    std::vector<ActorExtra> actorExtras;std::vector<PartExtra> partExtras;
    // v1.7: shader names + kMaterialShaderSlots u16 per part (parallel to parts; a size mismatch = no table this frame).
    std::vector<std::string> materialShaderNames;std::vector<uint16_t> partMaterialShaders;
    std::vector<Planet> planets;   // round 2 sky planets (at most kMaxPlanets written)
    // v1.3 effects (empty = no effects block: eventCount/eventTableOffset 0). batch.firstParticle / tracer.firstVertex index
    // these vectors; the writer drops whatever exceeds the block capacity (whole batches / tracers) and renumbers.
    struct Effects {uint32_t flags=0;std::vector<EffectBatch> batches;std::vector<EffectParticle> particles;std::vector<EffectLight> lights;
        std::vector<EffectTracer> tracers;std::vector<EffectTracerVertex> tracerVertices;std::vector<EffectDecal> decals;
        bool empty()const{return batches.empty()&&lights.empty()&&tracers.empty()&&decals.empty();}};
    Effects effects;
    // Clears for reuse (keeps the vectors' capacity: the client fills one persistent Frame per publish).
    void reset(){auto a=std::move(actors);auto bf=std::move(boneFirst);auto b=std::move(bones);auto p=std::move(parts);auto ax=std::move(actorExtras);auto px=std::move(partExtras);
        auto mn=std::move(materialShaderNames);auto ms=std::move(partMaterialShaders);
        auto e=std::move(effects);*this=Frame{};a.clear();bf.clear();b.clear();p.clear();ax.clear();px.clear();mn.clear();ms.clear();
        e.flags=0;e.batches.clear();e.particles.clear();e.lights.clear();e.tracers.clear();e.tracerVertices.clear();e.decals.clear();
        actors=std::move(a);boneFirst=std::move(bf);bones=std::move(b);parts=std::move(p);actorExtras=std::move(ax);partExtras=std::move(px);materialShaderNames=std::move(mn);partMaterialShaders=std::move(ms);effects=std::move(e);}
};
template<size_t N> inline void setFixedString(char (&out)[N],const std::string& name){
    std::memset(out,0,N);std::memcpy(out,name.data(),std::min(name.size(),N-1));
}
inline void setModelName(Actor& a,const std::string& name){setFixedString(a.modelName,name);}
// Mapping / shared-handle names are ASCII: wide -> UTF-8 bytes for uiName.
inline std::string asciiName(const std::wstring& w){std::string s;s.reserve(w.size());for(const wchar_t c:w)s.push_back(static_cast<char>(c<128?c:L'?'));return s;}
// Adds a texture override (ignored beyond kMaxPartTextures).
inline bool addPartTexture(Part& p,uint32_t material,const std::string& name){
    if(p.textureCount>=kMaxPartTextures)return false;auto& t=p.textures[p.textureCount++];t.materialIndex=material;setFixedString(t.name,name);return true;
}
inline void setPartLocal(Part& p,const Trs& t){for(int i=0;i<3;++i){p.localPosition[i]=t.position[i];p.localScale[i]=t.scale[i];}for(int i=0;i<4;++i)p.localRotation[i]=t.rotation[i];}

class MirrorWriter {
public:
    MirrorWriter()=default;~MirrorWriter();
    MirrorWriter(const MirrorWriter&)=delete;MirrorWriter& operator=(const MirrorWriter&)=delete;
    // Creates (or opens, if it already exists) the mapping and stamps magic/version/sizes. Returns "" or an error / note.
    // v1.5: 32 MiB (2 slots); an existing smaller mapping is reused with one slot (slotCount() == 1).
    std::string open(const wchar_t* name=kMappingName);
    uint32_t slotCount()const{return slots_;}
    // v1.5: true when a mapping of that name exists and another client is writing it: its seq moves (sampled over ~60 ms) or
    // (W3-F, L3-18: the writer heartbeat) the header's writerProcessId names another LIVE process with this process's image
    // name - a minimised client publishes nothing, so its seq stands still, but it is alive. A crashed / exited writer's
    // mapping (still held open by a reader) is free.
    static bool mappingBusy(const wchar_t* name);
    bool isOpen()const{return base_!=nullptr;}
    // Seqlock publish: seq -> odd, header + tables, seq -> even. Actors / bones beyond capacity are dropped.
    void publish(const Frame& frame);
    // Header-only update of the flags (e.g. shuttingDown) as its own seqlock frame; v1.5: frameIndex = last + 1.
    void publishFlags(uint32_t flags);
    // v1.5 header fields the client sets once / when they change (stamped into every following header).
    void setPublishHz(uint32_t hz){publishHz_=hz;}
    // v1.5: polls the client rect of hwnd (every call) and, at most every 250 ms or on a change, moves every child window of
    // hwnd owned by another process (the Unity player) to the client rect (SWP_NOACTIVATE | SWP_NOZORDER | async).
    void syncChildWindows(uint64_t hwnd);
    uint32_t windowWidth()const{return windowW_;}
    uint32_t windowHeight()const{return windowH_;}
    // v1.5: live slot sequence (control page).
    uint64_t slotSeqValue(uint32_t slot)const;
    void close();
    uint8_t* data()const{return base_;}
    uint64_t seq()const;
    // ---- v1.2 UI overlay ----
    // UI description copied into every following header (uiMode none = cleared). Sets header flag uiTexture (and mirrorOnly
    // when ui.flags has ui_flags::mirrorOnly) on every publish / publishFlags.
    struct UiInfo {uint32_t mode=ui_mode::none,width=0,height=0,format=kUiFormatBgra8,alphaMode=kUiAlphaPremultiplied,flags=0,pitch=0,textureCount=1,generation=0;std::string name;};
    void setUi(const UiInfo& ui);
    const UiInfo& ui()const{return ui_;}
    // uiMode 2: creates the CPU block (2 slots of width*height*4 bytes). Returns "" or an error.
    std::string openUiBlock(uint32_t width,uint32_t height,const wchar_t* name=kUiBlockName);
    // One UI image is ready: CPU mode copies bgra (tight top-down rows, width*height*4) into the next slot; shared-texture mode
    // passes nullptr (the image is already in texture nextUiTexture()). Then uiFrameIndex+1, published in the control page
    // (v1.5: no header / seq write; the header's uiFrameIndex follows with the next header).
    void publishUi(const uint8_t* bgra);
    uint64_t uiFrameIndex()const{return uiFrame_;}
    // v1.5 shared-texture mode: the texture the next image must go to (image n lives in texture n % textureCount).
    uint32_t nextUiTexture()const{return ui_.mode==ui_mode::sharedTexture&&ui_.textureCount>1?static_cast<uint32_t>((uiFrame_+1)%ui_.textureCount):0u;}
    // DF64_UNITY_PLAYER: start "<exe>" -parentHWND <hwnd> delayed -screen-width W -screen-height H in a kill-on-close
    // job (no focus change: SW_SHOWNOACTIVATE). Returns "" or an error. stopPlayer() terminates it.
    // extraArgs (v1.5): appended to the command line (e.g. -dfMirrorName <name>); empty = the v1.2 command line.
    std::string launchPlayer(const std::wstring& exe,uint64_t hwnd,uint32_t width,uint32_t height,const std::wstring& extraArgs=std::wstring());
    // Waits up to waitMs for the player to exit on its own, then terminates it.
    void stopPlayer(uint32_t waitMs=0);
    bool playerRunning()const;
    // Round 2: the launched player's process id (0 = none), whether one was launched, its exit code (STILL_ACTIVE = running).
    uint32_t playerProcessId()const;
    bool playerLaunched()const{return process_!=nullptr;}
    // W3-F (L3-06): launchPlayer was called (even when that launch failed): the client wants a player, so a missing one is "down".
    bool playerWanted()const{return !playerExe_.empty();}
    uint32_t playerExitCode()const;
    // Relaunches with the last launchPlayer arguments at size (width, height) (0 = the previous size). "" or an error.
    std::string relaunchPlayer(uint32_t width=0,uint32_t height=0);
    // Round 2: shows (SW_SHOWNA, no activation) or hides every child window of hwnd owned by another process; returns how
    // many it touched. hasForeignChild: such a child window exists (the Unity player created its window).
    static uint32_t setForeignChildrenVisible(uint64_t hwnd,bool visible);
    static bool hasForeignChild(uint64_t hwnd);
private:
    std::wstring playerExe_,playerArgs_;uint64_t playerHwnd_=0;uint32_t playerW_=0,playerH_=0;
    void* mapping_=nullptr;uint8_t* base_=nullptr;void* job_=nullptr;void* process_=nullptr;uint32_t lastFlags_=0;Header last_{};
    UiInfo ui_;uint64_t uiFrame_=0;void* uiMapping_=nullptr;uint8_t* uiBase_=nullptr;
    uint32_t slots_=1,publishHz_=0,windowW_=0,windowH_=0;uint64_t childSyncAt_=0;
    std::vector<uint32_t> remap_,partsOf_,order_,owner_;std::vector<uint8_t> keep_,unskinned_;   // capacity selection scratch (reused)
    std::vector<uint8_t> keepBatch_,keepTracer_;std::vector<uint64_t> carried_;   // W3-F: effects / partOfParent scratch, sized before the slot goes odd (L3-16)
    void stampUi(Header& h)const;
    void stampCommon(Header& h)const;
};

// Reader (tests / mirror_dump): seqlock copy of the whole used block.
struct Snapshot {Header header{};std::vector<Actor> actors;std::vector<Bone> bones;std::vector<Part> parts;
    EffectsHeader effects{};Frame::Effects effectRecords;   // v1.3 (effects.magic 0 = no block this frame)
    std::vector<ActorExtra> actorExtras;std::vector<PartExtra> partExtras;   // v1.5 (empty = no extras table)
    std::vector<std::string> materialShaderNames;std::vector<uint16_t> partMaterialShaders;   // v1.7 (empty = no table; rows of header.materialShaderSlots)
    std::vector<Planet> planets;};   // round 2
// Copies from a mapped block. Returns false when seq was odd or changed during the copy (the caller keeps its previous
// frame) or the block is not a v1 mirror.
// blockBytes = the mapped size (v1.5 blocks are 32 MiB). midCopy (tests only) runs after the header and the actor table
// were copied, before the rest: a concurrent-writer stand-in.
bool readSnapshot(const uint8_t* block,Snapshot& out,size_t blockBytes=kTotalBytes,void (*midCopy)(void*)=nullptr,void* midCopyArg=nullptr);
// Read-only OpenFileMappingW + MapViewOfFile helper. close() unmaps.
class MirrorReader {
public:
    ~MirrorReader();
    bool open(const wchar_t* name=kMappingName);
    const uint8_t* data()const{return base_;}
    bool read(Snapshot& out)const{return base_&&readSnapshot(base_,out,size_);}
    size_t size()const{return size_;}
    void close();
private:
    void* mapping_=nullptr;const uint8_t* base_=nullptr;size_t size_=0;
};
// v1.2 CPU UI block reader (tests / mirror_dump): copies the latest complete slot. False = none yet / torn / not a UI block.
bool readUiBlock(const uint8_t* block,UiBlockHeader& header,std::vector<uint8_t>& bgra,uint64_t& uiFrameIndex);
// DF64_UNITY_MIRROR=1 (read once).
bool mirrorEnabledFromProcess();
// v1.2: DF64_UNITY_MIRROR=1 and DF64_UNITY_MIRROR_ONLY=1 (read once): the client draws only the UI (offscreen, shared with Unity).
bool mirrorOnlyFromProcess();
// v1.2: DF64_UNITY_MIRROR_UI = "cpu" forces the CPU block; anything else / unset = shared D3D11 texture (CPU if that fails).
bool mirrorUiCpuFromProcess();
// v1.5: DF64_UNITY_MIRROR_MAX_HZ (default 240, 0 = uncapped; read once).
uint32_t mirrorMaxHzFromProcess();
// v1.5: DF64_UNITY_MIRROR_NAME: "pid" -> Local\DF64UnityMirror_v1_<pid>, "Local\..." -> that name, else the default name.
std::wstring mirrorNameFromProcess();
std::wstring mirrorPerProcessName();
// W3-F (L3-18): this client's CPU UI block: Local\DF64UnityMirrorUI_v1_<pid> (two clients never share one; uiName carries it).
std::wstring mirrorUiBlockName();
// W3-F (L3-07): shared UI texture 0 of generation g: Local\DF64UnityMirrorUITex_v1_<pid> (g 0, as v1.2) or ..._<pid>_g<g>.
std::wstring mirrorUiTextureName(uint32_t generation);
// v1.5 DF64_UNITY_MIRROR_HOUR parse: a number (wrapped into 0..24) or -1 for unset / non-numeric ("off", "no").
float parseMirrorHour(const char* value);
}
