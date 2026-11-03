// Unity scene mirror (unity_mirror.hpp / MIRROR_PROTOCOL.md v1): layout against the spec offsets, writer -> separate
// reader round trip through a real named mapping, seqlock under a concurrent writer, quaternion convention (export.py).
#include "unity_mirror.hpp"
#include "unity_mirror_effects.hpp"
#include "admin_env.hpp"
#include "../df64_paths.hpp"
#include <windows.h>
#include <d3d11.h>
#include <d3d11_1.h>
#include <chrono>
#include <dxgi1_2.h>
#include <wrl/client.h>
#include <atomic>
#include <cstdio>
#include <random>
#include <stdexcept>
#include <thread>
#include <map>
#include <set>
#include <fstream>
#include <sstream>
using namespace df64::unity_mirror;
namespace {
int failures=0;
void check(bool ok,const char* what){if(!ok){++failures;std::printf("FAIL %s\n",what);}}
template<class T> T at(const uint8_t* b,size_t off){T v;std::memcpy(&v,b+off,sizeof v);return v;}
bool approx(float a,float b,float e=1e-5f){return std::fabs(a-b)<=e;}
bool sameQuat(const std::array<float,4>& a,const std::array<float,4>& b,float e=1e-5f){
    const float d=a[0]*b[0]+a[1]*b[1]+a[2]*b[2]+a[3]*b[3];return std::fabs(std::fabs(d)-1)<e;}
Mat4 mul(const Mat4& a,const Mat4& b){Mat4 r{};for(int i=0;i<4;++i)for(int j=0;j<4;++j){double s=0;for(int k=0;k<4;++k)s+=double(a[i*4+k])*b[k*4+j];r[i*4+j]=float(s);}return r;}
std::wstring testName(){return L"Local\\DF64UnityMirror_test_"+std::to_wstring(GetCurrentProcessId());}

void layout(){
    check(sizeof(Header)==512&&sizeof(Actor)==192&&sizeof(Bone)==40,"struct sizes");
    check(kActorTableOffset==4096&&kBoneDataOffset==1048576&&kTotalBytes==16777216&&kMagic==0x34364644u,"constants");
    check(std::wstring(kMappingName)==L"Local\\DF64UnityMirror_v1","mapping name");
    // v1.1 parts: header 240..255, table in the last 2 MiB, bones end where it starts, no v1 offset moved.
    check(sizeof(Part)==512&&kPartBytes==512&&kPartTableOffset==14u*1048576u&&kMaxParts==4096&&kMinorVersion==7&&kVersion==1,"v1.1 part constants (minor now 7)");
    check(offsetof(Header,partCount)==240&&offsetof(Header,partTableOffset)==244&&offsetof(Header,partBytes)==248&&offsetof(Header,minorVersion)==252,"v1.1 header fields @240..252");
    check(uint64_t(kBoneDataOffset)+uint64_t(kMaxBones)*kBoneBytes<=kActorExtraOffset&&kEffectsOffset+kEffectsBytes==kPartTableOffset&&kEffectsOffset==12582912u&&kMaxBones==209715u&&uint64_t(kActorTableOffset)+uint64_t(kMaxActors)*kActorBytes<=kBoneDataOffset,"bone capacity ends before the v1.5 actor extras");
    // v1.5: slots, control page, extras, header 372..467.
    check(kSlots==2&&kSlotBytes==16777216u&&kMappingBytes==33554432u&&kUiFrameLiveOffset==1024&&kSlotSeqOffset==1088&&kSlotSeqStride==64,"v1.5 slot / control page constants");
    check(kActorExtraOffset==9u*1048576u&&kPartExtraOffset==10u*1048576u&&sizeof(ActorExtra)==64&&sizeof(PartExtra)==512&&uint64_t(kPartExtraOffset)+uint64_t(kMaxParts)*kPartExtraBytes<=kEffectsOffset,"v1.5 extras tables");
    check(offsetof(Header,slotIndex)==372&&offsetof(Header,slotSeq)==404&&offsetof(Header,waterFlags)==416&&offsetof(Header,localMountId)==428&&offsetof(Header,uiTextureCount)==448&&offsetof(Header,droppedParts)==464&&offsetof(Header,planetCount)==468&&offsetof(Header,planetEntryBytes)==476&&offsetof(Header,oceanMode)==480&&offsetof(Header,oceanWaveTime)==496&&offsetof(Header,materialShaderOffset)==504&&offsetof(Header,materialShaderNameCount)==508&&offsetof(Header,materialShaderSlots)==510,"v1.5 header @372..479 (round 2 planets 468..479, v1.6 ocean 480..503, v1.7 material shaders 504..511)");
    check(kMaterialShaderOffset==9961472u&&kMaterialShaderNameBytes==64&&kMaxMaterialShaderNames==256&&kMaterialShaderSlots==32&&kMaterialShaderRowsOffset==16384&&kMaterialShaderNone==0xffff&&uint64_t(kActorExtraOffset)+uint64_t(kMaxActors)*kActorExtraBytes<=kMaterialShaderOffset&&uint64_t(kMaterialShaderOffset)+kMaterialShaderRowsOffset+uint64_t(kMaxParts)*kMaterialShaderRowBytes<=kPartExtraOffset,"v1.7 material shader table constants / fits between the extras");
    check(offsetof(PartExtra,materials)==48&&offsetof(PartExtra,materialShaders)==368&&offsetof(ActorExtra,mountId)==32&&actor_kind::firstPersonBody==7&&header_flags::renderLost==32,"v1.5 extras layout / kind 7 / flag bit5");
    check(offsetof(Part,meshName)==80&&offsetof(Part,textures)==192&&offsetof(Part,shaderName)==448&&sizeof(PartTexture)==64,"part layout");
    char m[4];std::memcpy(m,&kMagic,4);check(m[0]=='D'&&m[1]=='F'&&m[2]=='6'&&m[3]=='4',"magic bytes DF64");
}
void math(){
    std::mt19937 rng(7);std::uniform_real_distribution<float> u(-1,1);
    for(int i=0;i<2000;++i){auto q=normalizedQuat({u(rng),u(rng),u(rng),u(rng)});check(sameQuat(matToQuat(quatToMat(q)),q),"matToQuat(quatToMat(q)) == +-q");}
    // export.py on a 90 degree yaw about +Y, row-vector M: x axis -> -z. mat_to_quat gives (0, sin45, 0, cos45).
    const float s=std::sqrt(.5f);const auto q=matToQuat(quatToMat({0,s,0,s}));check(approx(q[1],s)&&approx(q[3],s)&&approx(q[0],0)&&approx(q[2],0),"yaw 90 = (0,.707,0,.707)");
    const Mat4 yaw=quatToMat({0,s,0,s});check(approx(yaw[0],0,1e-6f)&&approx(yaw[2],-1,1e-6f),"row-vector: +X maps to -Z under +90 yaw (Unity LH)");
    // decompose(Scale*R*T)
    const Mat4 S{2,0,0,0,0,3,0,0,0,0,4,0,0,0,0,1};auto M=mul(S,quatToMat(normalizedQuat({.1f,.2f,.3f,.9f})));M[12]=5;M[13]=-6;M[14]=7;
    const auto t=decompose(M);check(approx(t.scale[0],2,1e-4f)&&approx(t.scale[1],3,1e-4f)&&approx(t.scale[2],4,1e-4f),"decompose scale");
    check(sameQuat(t.rotation,normalizedQuat({.1f,.2f,.3f,.9f}),1e-4f)&&t.position==std::array<float,3>{5,-6,7},"decompose rotation/translation");
    // Bone local law used by GameWorld: local = world_i * inverse(world_parent) => local * world_parent == world_i.
    const Mat4 parent=mul(quatToMat(normalizedQuat({.3f,.1f,0,.9f})),Mat4{1,0,0,0,0,1,0,0,0,0,1,0,1,2,3,1});
    const Mat4 local=mul(quatToMat(normalizedQuat({0,.4f,.1f,.8f})),Mat4{1,0,0,0,0,1,0,0,0,0,1,0,0,10,0,1});
    const auto lt=decompose(local);Mat4 rebuilt=quatToMat(lt.rotation);rebuilt[12]=lt.position[0];rebuilt[13]=lt.position[1];rebuilt[14]=lt.position[2];
    const auto w=mul(rebuilt,parent),w0=mul(local,parent);bool same=true;for(int i=0;i<16;++i)same=same&&approx(w[i],w0[i],1e-4f);check(same,"bone local TRS rebuilds the model-space matrix");
}
Frame sampleFrame(){
    Frame f;f.frameIndex=42;f.gameTimeSeconds=1234.5;f.hostHwnd=0x1234567890ull;f.viewportWidth=1920;f.viewportHeight=1080;f.flags=header_flags::inWorld|header_flags::firstPerson;
    f.cameraPosition={100.25,50.5,-2000.125};f.cameraRotation={0,.7071068f,0,.7071068f};f.verticalFovDegrees=45;f.nearPlane=.5f;f.farPlane=1500;f.timeOfDayHours=13.5f;
    f.sunDirection={0,-1,0};f.sunColor={1,.9f,.8f};f.ambientColor={.2f,.3f,.4f};f.fogColor={.5f,.6f,.7f};f.fogStart=10;f.fogEnd=900;
    f.rainIntensity=.6f;f.snowIntensity=0;f.stormIntensity=.25f;f.cloudCover=-1;f.playerPosition={101,49,-1990};
    for(uint32_t i=0;i<3;++i){Actor a{};a.actorId=1000+i;a.kind=i==0?actor_kind::localPlayer:actor_kind::npc;a.flags=actor_flags::visible;a.position[0]=i;a.position[1]=i*2.;a.position[2]=i*3.;
        a.rotation[3]=1;a.scale[0]=a.scale[1]=a.scale[2]=.0254f;setModelName(a,"xml/animations/hum_m.xml");f.boneFirst.push_back(static_cast<uint32_t>(f.bones.size()));
        if(i!=1){a.boneCount=3;a.flags|=actor_flags::skinned;for(uint32_t b=0;b<3;++b){Bone o{};o.position[0]=float(i*10+b);o.rotation[3]=1;o.scale[0]=o.scale[1]=o.scale[2]=1;f.bones.push_back(o);}}
        f.actors.push_back(a);}
    // v1.1 parts: actor 0 = skinned body part + a texture override; actor 2 = a rigid weapon on bone 2.
    {Part p{};p.actorIndex=0;p.flags=part_flags::visible|part_flags::skinned;p.attachBone=-1;p.partIndex=0;p.localRotation[3]=1;p.localScale[0]=p.localScale[1]=p.localScale[2]=1;
        p.materialCount=1;setFixedString(p.meshName,"mesh/sfa/hum_m_torso02.sfam");addPartTexture(p,0,"dds/k1_hum_m_torso.dds");setFixedString(p.shaderName,"shaderanimalphametal.xml");f.parts.push_back(p);}
    {Part p{};p.actorIndex=2;p.sourceObjectId=2001;p.flags=part_flags::visible|part_flags::attachedObject|part_flags::boneAttached;p.attachBone=2;p.partIndex=0;
        Trs t;t.position={1,2,3};t.rotation=normalizedQuat({.1f,.2f,.3f,.9f});t.scale={39.37f,39.37f,39.37f};setPartLocal(p,t);p.materialCount=2;setFixedString(p.meshName,"mesh/waw_sword001.sfm");
        for(uint32_t k=0;k<6;++k)addPartTexture(p,k,"sword_1h_01a.psd");f.parts.push_back(p);}
    {Part p{};p.actorIndex=99;setFixedString(p.meshName,"dropped: owner index out of range");f.parts.push_back(p);}
    return f;
}
void roundTrip(){
    MirrorWriter w;const auto name=testName();const auto err=w.open(name.c_str());check(w.isOpen()&&err.empty(),"writer open");
    w.publish(sampleFrame());
    MirrorReader r;check(r.open(name.c_str()),"reader open (separate read-only view)");
    const uint8_t* b=r.data();
    check(r.size()>=kMappingBytes&&at<uint32_t>(b,376)==2&&at<uint32_t>(b,380)==kSlotBytes&&at<uint32_t>(b,384)==kMappingBytes,"v1.5 32 MiB mapping, 2 slots @376..384");
    const uint32_t sb=at<uint32_t>(b,372)*kSlotBytes;   // v1.5: the slot this frame lives in (offsets below are slot-relative + sb)
    check(at<uint32_t>(b,372)==1&&at<uint64_t>(b,404)%2==0&&at<uint64_t>(b,404)==at<uint64_t>(b,kSlotSeqOffset+64),"first publish after open goes to slot 1, header slotSeq = live slotSeq[1] (even)");
    // Raw offsets straight from the spec table.
    check(at<uint32_t>(b,0)==0x34364644u&&at<uint32_t>(b,4)==1&&at<uint32_t>(b,8)==512&&at<uint32_t>(b,12)==16777216,"header magic/version/sizes @0..12");
    check(at<uint64_t>(b,16)%2==0&&at<uint64_t>(b,16)>=4,"seq even after publish @16");
    check(at<uint64_t>(b,24)==42&&at<double>(b,32)==1234.5&&at<uint64_t>(b,40)==0x1234567890ull,"frameIndex/gameTime/hwnd @24/32/40");
    check(at<uint32_t>(b,48)==1920&&at<uint32_t>(b,52)==1080&&at<uint32_t>(b,56)==3,"viewport/flags @48/52/56");
    check(at<double>(b,64)==100.25&&at<double>(b,72)==50.5&&at<double>(b,80)==-2000.125,"cameraPosition f64 @64");
    check(approx(at<float>(b,92),.7071068f)&&approx(at<float>(b,100),.7071068f),"cameraRotation xyzw @88");
    check(at<float>(b,104)==45&&at<float>(b,108)==.5f&&at<float>(b,112)==1500&&at<float>(b,116)==13.5f,"fov/near/far/tod @104..116");
    check(at<float>(b,124)==-1&&at<float>(b,132)==1&&at<float>(b,144)==.2f&&at<float>(b,156)==.5f,"sun/ambient/fog colours @120..156");
    check(at<float>(b,168)==10&&at<float>(b,172)==900&&at<float>(b,176)==.6f&&at<float>(b,184)==.25f&&at<float>(b,188)==-1,"fog/rain/storm/cloud @168..188");
    check(at<double>(b,192)==101&&at<double>(b,208)==-1990,"playerPosition @192");
    check(at<uint32_t>(b,216)==3&&at<uint32_t>(b,220)==sb+4096&&at<uint32_t>(b,224)==sb+1048576&&at<uint32_t>(b,228)==6*40&&at<uint32_t>(b,232)==0,"actorCount/table/bones/used/events @216..232 (absolute)");
    check(at<uint32_t>(b,240)==2&&at<uint32_t>(b,244)==sb+kPartTableOffset&&at<uint32_t>(b,248)==512&&at<uint32_t>(b,252)==kMinorVersion,"v1.1 partCount/partTableOffset/partBytes/minorVersion @240..252");
    bool zero=true;for(size_t i=256;i<372;++i)zero=zero&&b[i]==0;check(zero,"256..371 zero without UI / camera layer");
    check(at<uint32_t>(b,388)==0&&at<uint32_t>(b,396)==0&&at<uint32_t>(b,456)==GetCurrentProcessId(),"no extras given = no extras tables; writer pid @456");
    zero=true;for(size_t i=468;i<488;++i)zero=zero&&b[i]==0;for(size_t i=492;i<512;++i)zero=zero&&b[i]==0;check(zero&&at<float>(b,488)==1.f,"reserved 468..511 zero (v1.6 oceanScale 1, mode 0)");
    const uint8_t* p0=b+sb+kPartTableOffset;const uint8_t* p1=p0+512;
    check(at<uint64_t>(p0,0)==1000&&at<uint64_t>(p0,8)==0&&at<uint32_t>(p0,16)==0&&at<uint32_t>(p0,20)==3&&at<int32_t>(p0,24)==-1,"part[0] owner id filled by the writer / flags / skinned bone -1");
    check(std::string(reinterpret_cast<const char*>(p0+80))=="mesh/sfa/hum_m_torso02.sfam"&&at<uint32_t>(p0,72)==1&&at<uint32_t>(p0,192)==0&&std::string(reinterpret_cast<const char*>(p0+196))=="dds/k1_hum_m_torso.dds","part[0] mesh @80, texture override @192");
    check(std::string(reinterpret_cast<const char*>(p0+448))=="shaderanimalphametal.xml"&&at<float>(p0,56)==1&&at<float>(p0,60)==1,"part[0] shader @448, identity local");
    check(at<uint64_t>(p1,0)==1002&&at<uint64_t>(p1,8)==2001&&at<int32_t>(p1,24)==2&&at<uint32_t>(p1,20)==(part_flags::visible|part_flags::attachedObject|part_flags::boneAttached),"part[1] weapon on bone 2 of actor 2");
    check(at<float>(p1,32)==1&&at<float>(p1,36)==2&&at<float>(p1,40)==3&&approx(at<float>(p1,60),39.37f)&&at<uint32_t>(p1,72)==kMaxPartTextures&&at<uint32_t>(p1,76)==2,"part[1] local TRS @32..60, textures clamped to 4");
    const uint8_t* a1=b+sb+4096+192;   // second actor
    check(at<uint64_t>(a1,0)==1001&&at<uint32_t>(a1,8)==actor_kind::npc&&at<uint32_t>(a1,12)==actor_flags::visible&&at<double>(a1,16)==1&&at<double>(a1,32)==3,"actor[1] id/kind/flags/position");
    check(at<uint32_t>(a1,68)==0&&at<uint32_t>(a1,72)==0&&std::string(reinterpret_cast<const char*>(a1+80))=="xml/animations/hum_m.xml","actor[1] unskinned + modelName @80");
    const uint8_t* a2=b+sb+4096+2*192;
    check(at<uint32_t>(a2,68)==3&&at<uint32_t>(a2,72)==sb+1048576+3*40&&at<float>(b+at<uint32_t>(a2,72),0)==20,"actor[2] boneOffset (absolute) points at its own bones");
    check(at<float>(b+sb+1048576,28)==1&&approx(at<float>(b+sb+1048576,24),1),"bone layout pos/rot/scale @0/12/28");
    Snapshot s;check(r.read(s),"seqlock read accepted");
    check(s.actors.size()==3&&s.bones.size()==6&&s.header.frameIndex==42,"snapshot contents");
    check(s.parts.size()==2&&s.parts[1].attachBone==2&&s.header.minorVersion==kMinorVersion,"snapshot parts (out-of-range owner dropped)");
    check(s.header.eventCount==0&&s.header.eventTableOffset==0&&s.effects.magic==0&&s.effectRecords.batches.empty(),"no effects = no effects block (eventCount/eventTableOffset 0)");
    // An odd seq (writer mid-frame) must be refused.
    auto* seq=reinterpret_cast<volatile LONG64*>(w.data()+16);InterlockedIncrement64(seq);check(!r.read(s),"odd seq refused");InterlockedIncrement64(seq);check(r.read(s),"even again accepted");
    // Shutdown flag frame keeps the rest of the header; v1.5: it gets its own (next) frameIndex so readers apply it.
    w.publishFlags(header_flags::shuttingDown);check(r.read(s)&&s.header.flags==header_flags::shuttingDown&&s.header.actorCount==3&&s.header.frameIndex==43,"publishFlags (frameIndex 42 -> 43)");
    // Capacity: actors beyond the table are dropped, never written over the bone data; an actor is kept only with all its
    // parts (v1.5): actor 1 owns more parts than the table holds, so it is dropped as a whole.
    Frame big;big.actors.resize(kMaxActors+50);big.boneFirst.resize(big.actors.size());for(size_t i=0;i<big.actors.size();++i)big.actors[i].actorId=i;
    big.parts.resize(kMaxParts+10);for(auto& p:big.parts)p.actorIndex=1;
    w.publish(big);check(r.read(s)&&s.header.actorCount==kMaxActors&&s.header.boneDataBytesUsed==0,"actor capacity clamp");
    bool noOne=true;for(const auto& a:s.actors)noOne=noOne&&a.actorId!=1;
    check(s.header.partCount==0&&s.parts.empty()&&noOne&&s.header.droppedActors==50&&s.header.droppedParts==kMaxParts+10,"never half an actor: the over-capacity actor goes with all its parts");
    // A v1.0 writer's block (partCount 0, fields zero) still reads.
    {Frame old=sampleFrame();old.parts.clear();w.publish(old);check(r.read(s)&&s.parts.empty()&&s.header.partCount==0,"no parts = v1.0-compatible frame");}
    // Corrupt part table bounds are refused.
    {auto* h=reinterpret_cast<Header*>(w.data());const auto keep=*h;InterlockedIncrement64(seq);h->partCount=kMaxParts+1;h->partTableOffset=h->slotIndex*kSlotBytes+kPartTableOffset;InterlockedIncrement64(seq);
        check(!r.read(s),"part table past the block refused");InterlockedIncrement64(seq);h->partCount=keep.partCount;InterlockedIncrement64(seq);}
    // A wrong-magic block is refused.
    std::vector<uint8_t> junk(kTotalBytes,0);Snapshot j;check(!readSnapshot(junk.data(),j),"non-mirror block refused");
}
// v1.3 effects: block layout, writer packing / capacity / renumbering, reader validation, the particle shader laws.
struct TestQuad {float life=2,startScale=1,endScale=3,startRotation=0,endRotation=1,animation=1,offset=0,acceleration=0,speed=0,pullAcceleration=0,gravity=0,wind=0,scaleTurbulence=0,rotationTurbulence=0,colorTurbulence=0,scaleY=1;
    std::array<float,4> startColor{1,.5f,0,1},endColor{0,.5f,1,0};int atlas=1;std::array<float,3> position{},direction{},pull{};};
struct TestExplosion {float life=2,startScale=1,endScale=5,startRotation=0,endRotation=2,startTime=10;std::array<float,4> startColor{1,1,1,1},endColor{1,0,0,0};int atlas=4;std::array<float,3> position{};};
Frame::Effects sampleEffects(const std::array<double,3>& o,float t){
    Frame::Effects e;e.flags=effects_flags::clientDoesNotDraw;
    // 1) a fire-like quad emitter: 48 particles rising (speed + negative gravity is not allowed by the law, so start direction + acceleration).
    TestQuad q;q.life=1.6f;q.animation=1.6f;q.startScale=.6f;q.endScale=1.4f;q.startRotation=0;q.endRotation=2;q.speed=.35f;q.direction={0,1,0};q.acceleration=1.4f;q.scaleTurbulence=.3f;q.atlas=1;
    q.startColor={1,.75f,.25f,.9f};q.endColor={.9f,.15f,.02f,0};q.position={float(o[0]),float(o[1]),float(o[2])};q.pull=q.position;
    {EffectBatch b{};b.emitterId=7001;b.kind=effect_kind::quad;b.blend=effect_blend::alpha;b.flags=effect_batch_flags::fog|effect_batch_flags::alphaTest;b.atlas=1;for(int k=0;k<3;++k)b.origin[k]=o[k];
        setFixedString(b.texture,"sfx_ball_32x32_01.dds");b.firstParticle=static_cast<uint32_t>(e.particles.size());b.particleCount=48;
        for(uint32_t i=0;i<48;++i){const float a=float(i)*2.39996f;const std::array<float,4> v{.8f*std::cos(a)*float(i%5)/5,std::fmod(i*.37f,1.f)*2-1,.8f*std::sin(a)*float(i%5)/5,float(i)/48};
            e.particles.push_back(effects::quadParticle(q,v,t,{0,0,0}));}
        e.batches.push_back(b);}
    // 2) an additive glow (spherical light inner) 2 m to the side, 1.5 m up.
    {EffectBatch b{};b.emitterId=7002;b.kind=effect_kind::glow;b.blend=effect_blend::additive;b.atlas=1;b.origin[0]=o[0]+2.5;b.origin[1]=o[1]+1.5;b.origin[2]=o[2];setFixedString(b.texture,"sfx_baseglow_01.dds");
        b.firstParticle=static_cast<uint32_t>(e.particles.size());b.particleCount=1;e.particles.push_back(effects::glowParticle({.3f,.6f,1,1},2.2f,1));e.batches.push_back(b);}
    // 3) an explosion sprite (4x4 atlas) looping every 2 s on the other side.
    {TestExplosion x;x.startTime=std::floor(t/2)*2;x.position={float(o[0]-2.5),float(o[1]+1.2),float(o[2])};
        EffectBatch b{};b.emitterId=7003;b.kind=effect_kind::explosion;b.blend=effect_blend::alpha;b.flags=effect_batch_flags::fog;b.atlas=4;b.origin[0]=o[0]-2.5;b.origin[1]=o[1]+1.2;b.origin[2]=o[2];
        setFixedString(b.texture,"particle_explosion_01_f16.dds");b.firstParticle=static_cast<uint32_t>(e.particles.size());b.particleCount=1;e.particles.push_back(effects::explosionParticle(x,t));e.batches.push_back(b);}
    // a light (orange, 8 m) at the fire and a blue one at the glow
    {EffectLight l{};l.lightId=7101;l.position[0]=o[0];l.position[1]=o[1]+1;l.position[2]=o[2];l.color[0]=1;l.color[1]=.55f;l.color[2]=.15f;l.color[3]=1;l.radius=8;l.flags=effect_light_flags::outer;e.lights.push_back(l);}
    {EffectLight l{};l.lightId=7102;l.position[0]=o[0]+2.5;l.position[1]=o[1]+1.5;l.position[2]=o[2];l.color[0]=.3f;l.color[1]=.6f;l.color[2]=1;l.color[3]=1;l.radius=6;l.innerRadius=2.2f;l.intensity=1;l.flags=effect_light_flags::outer|effect_light_flags::inner;e.lights.push_back(l);}
    // a tracer: a swept arc (sword swing) of 12 pairs, white fading out, in front of the fire
    {EffectTracer tr{};tr.tracerId=7201;tr.anchorId=3002;tr.topology=0;tr.blend=effect_blend::alpha;tr.flags=1;tr.origin[0]=o[0];tr.origin[1]=o[1]+1;tr.origin[2]=o[2]+1.5;tr.firstVertex=static_cast<uint32_t>(e.tracerVertices.size());
        for(int i=0;i<12;++i){const float a=-1.2f+2.4f*float(i)/11+.6f*std::sin(t),fade=float(i)/11;
            for(int up=0;up<2;++up){EffectTracerVertex v{};const float r=up?1.6f:.9f;v.position[0]=r*std::sin(a);v.position[1]=.4f*r*std::cos(a);v.position[2]=0;v.color[0]=255;v.color[1]=240;v.color[2]=200;v.color[3]=static_cast<uint8_t>(230*fade*(up?1.f:.5f));e.tracerVertices.push_back(v);}}
        tr.vertexCount=24;e.tracers.push_back(tr);}
    // a blood splat on the ground
    {EffectDecal d{};d.decalId=7301;d.position[0]=o[0]+1;d.position[1]=o[1];d.position[2]=o[2]+2;d.rotation[3]=1;d.scale[0]=d.scale[1]=d.scale[2]=.8f;d.color[0]=.6f;d.color[1]=.05f;d.color[2]=.05f;d.color[3]=.6f;d.radius=1;setFixedString(d.mesh,"squirt_ball_05.x");e.decals.push_back(d);}
    return e;
}
void effectsBlock(){
    // particle laws (quadparticle.teq / eparticle.teq / spherelight.teq)
    {TestQuad q;q.life=2;q.animation=1;q.atlas=2;q.position={10,20,30};
        auto p=effects::quadParticle(q,{0,0,0,0},1,{0,0,0});check(approx(p.size,2)&&approx(p.rotation,.5f)&&approx(p.color[0],.5f)&&approx(p.color[2],.5f)&&approx(p.color[3],.5f),"quad law: half life ramps");
        check(p.position[0]==0&&p.position[1]==0&&p.position[2]==0,"quad law: position relative to the emitter");
        p=effects::quadParticle(q,{0,0,0,.25f},.5f,{0,0,0});check(approx(p.uvScale,.5f)&&approx(p.uvOrigin[0],.5f)&&approx(p.uvOrigin[1],.5f),"quad law: atlas frame floor(4*0.75)=3 -> (1,1)/2");
        q.speed=2;q.gravity=2;q.wind=.5f;p=effects::quadParticle(q,{1,0,0,0},1,{0,0,1});   // age 1, half .5: x = speed*1, y = -pow(2,.5), z = pow(.5,.5)*.5
        check(approx(p.position[0],2)&&approx(p.position[1],-std::sqrt(2.f))&&approx(p.position[2],std::sqrt(.5f)*.5f),"quad law: trajectory / gravity / wind");
        q.startColor={3,-1,.5f,2};p=effects::quadParticle(q,{0,0,0,0},0,{0,0,0});check(p.color[0]==1&&p.color[1]==0&&p.color[3]==1,"quad law: vs_1_1 colour saturation");}
    {TestExplosion x;auto p=effects::explosionParticle(x,11);check(approx(p.size,3)&&approx(p.rotation,1)&&approx(p.color[1],1-.125f)&&approx(p.uvOrigin[0],.0f)&&approx(p.uvOrigin[1],.5f),"explosion law: half life, colour by l^3, atlas 8 of 16");
        p=effects::explosionParticle(x,99);check(approx(p.size,5,1e-3f)&&p.uvOrigin[0]>.7f&&p.uvOrigin[1]>.7f,"explosion law: clamped to 0.99999 after the end");}
    {auto g=effects::glowParticle({.5f,1,2,1},3,.8f);check(g.size==3&&approx(g.rotation,.7853982f)&&approx(g.color[0],.4f)&&g.color[2]==1&&g.uvScale==1,"glow law: radius, pi/4, colour*intensity saturated");}
    {EffectTracerVertex v{};effects::tracerColor(v,0x80112233u);check(v.color[0]==0x11&&v.color[1]==0x22&&v.color[2]==0x33&&v.color[3]==0x80,"tracer colour ARGB -> RGBA");}
    // block round trip
    MirrorWriter w;const auto name=testName()+L"_fx";w.open(name.c_str());MirrorReader r;r.open(name.c_str());
    Frame f=sampleFrame();f.effects=sampleEffects({100,50,-2000},1.25);w.publish(f);
    const uint8_t* b=r.data();const auto bytes=at<uint32_t>(b,232);const uint32_t fo=at<uint32_t>(b,372)*kSlotBytes+kEffectsOffset;   // v1.5 absolute
    check(at<uint32_t>(b,236)==fo&&bytes==64+3*128+50*48+2*64+64+24*16+128&&at<uint32_t>(b,252)>=3,"header eventCount = effects bytes, eventTableOffset = slot + 12 MiB, minor >= 3");
    const uint8_t* e=b+fo;
    check(at<uint32_t>(e,0)==0x58464644u&&at<uint32_t>(e,4)==1&&at<uint32_t>(e,8)==bytes&&at<uint32_t>(e,12)==effects_flags::clientDoesNotDraw,"effects header magic DFFX / version / bytesUsed / flags");
    check(at<uint32_t>(e,16)==3&&at<uint32_t>(e,20)==fo+64&&at<uint32_t>(e,24)==50&&at<uint32_t>(e,28)==fo+64+3*128,"batch / particle tables back to back");
    check(at<uint32_t>(e,32)==2&&at<uint32_t>(e,40)==1&&at<uint32_t>(e,48)==24&&at<uint32_t>(e,56)==1&&at<uint32_t>(e,60)==fo+bytes-128,"light / tracer / vertex / decal counts and offsets");
    const uint8_t* b0=b+at<uint32_t>(e,20);
    check(at<uint64_t>(b0,0)==7001&&at<uint32_t>(b0,8)==effect_kind::quad&&at<uint32_t>(b0,16)==0&&at<uint32_t>(b0,20)==48&&at<double>(b0,32)==100&&std::string(reinterpret_cast<const char*>(b0+56))=="sfx_ball_32x32_01.dds","batch[0] id/kind/first/count/origin @32/texture @56");
    const uint8_t* b1=b0+128;check(at<uint32_t>(b1,12)==effect_blend::additive&&at<uint32_t>(b1,16)==48&&at<uint32_t>(b1,20)==1,"batch[1] glow blend additive, firstParticle renumbered");
    const uint8_t* l0=b+at<uint32_t>(e,36);check(at<uint64_t>(l0,0)==7101&&at<double>(l0,16)==51&&at<float>(l0,32)==1&&at<float>(l0,48)==8&&at<uint32_t>(l0,60)==effect_light_flags::outer,"light[0] position @8 colour @32 radius @48 flags @60");
    const uint8_t* t0=b+at<uint32_t>(e,44);check(at<uint64_t>(t0,0)==7201&&at<uint64_t>(t0,8)==3002&&at<uint32_t>(t0,16)==0&&at<uint32_t>(t0,20)==24&&at<double>(t0,48)==-1998.5,"tracer[0] ids / vertices / origin");
    const uint8_t* d0=b+at<uint32_t>(e,60);check(at<uint64_t>(d0,0)==7301&&approx(at<float>(d0,60),.6f)&&std::string(reinterpret_cast<const char*>(d0+84))=="squirt_ball_05.x","decal[0] colour @60 mesh @84");
    Snapshot sn;check(r.read(sn)&&sn.effects.magic==kEffectsMagic&&sn.effectRecords.batches.size()==3&&sn.effectRecords.particles.size()==50&&sn.effectRecords.lights.size()==2&&sn.effectRecords.tracers.size()==1&&sn.effectRecords.tracerVertices.size()==24&&sn.effectRecords.decals.size()==1,"snapshot effects");
    check(std::memcmp(sn.effectRecords.particles.data(),f.effects.particles.data(),sizeof(EffectParticle)*50)==0,"snapshot particles byte-identical");
    // capacity: whole batches beyond the particle table are dropped and the rest renumbered
    {Frame g;g.effects.particles.resize(kMaxEffectParticles+10);EffectBatch big{};big.particleCount=kMaxEffectParticles-5;big.emitterId=1;EffectBatch over{};over.firstParticle=kMaxEffectParticles-5;over.particleCount=12;over.emitterId=2;
        EffectBatch fits{};fits.firstParticle=kMaxEffectParticles;fits.particleCount=5;fits.emitterId=3;EffectBatch bad{};bad.firstParticle=kMaxEffectParticles+8;bad.particleCount=5;bad.emitterId=4;
        g.effects.particles[kMaxEffectParticles].size=42;g.effects.batches={big,over,fits,bad};w.publish(g);
        check(r.read(sn)&&sn.effectRecords.batches.size()==2&&sn.effectRecords.batches[1].emitterId==3&&sn.effectRecords.batches[1].firstParticle==kMaxEffectParticles-5&&sn.effectRecords.particles.size()==kMaxEffectParticles&&sn.effectRecords.particles[kMaxEffectParticles-5].size==42,"effects capacity: overflow batches dropped, rest renumbered");
        check(sn.header.eventCount<=kEffectsBytes,"effects block stays inside 12..14 MiB");}
    // corrupt effects header refused
    {w.publish(f);auto* seq=reinterpret_cast<volatile LONG64*>(w.data()+16);auto* eh=reinterpret_cast<EffectsHeader*>(w.data()+at<uint32_t>(w.data(),236));
        InterlockedIncrement64(seq);eh->particleCount=1000000;InterlockedIncrement64(seq);check(!r.read(sn),"effects table past the block refused");
        InterlockedIncrement64(seq);eh->particleCount=50;eh->magic=0;InterlockedIncrement64(seq);check(!r.read(sn),"effects with a bad magic refused");}
}
void seqlock(){
    MirrorWriter w;const auto name=testName()+L"_seq";w.open(name.c_str());MirrorReader r;r.open(name.c_str());
    std::atomic<bool> done{false};const int frames=20000;
    std::thread writer([&]{for(int i=1;i<=frames;++i){Frame f;f.frameIndex=static_cast<uint64_t>(i);f.gameTimeSeconds=i;f.cameraPosition={double(i),double(i),double(i)};
            const uint32_t n=1+i%7;for(uint32_t k=0;k<n;++k){Actor a{};a.actorId=static_cast<uint64_t>(i);a.position[0]=i;a.boneCount=4;f.boneFirst.push_back(static_cast<uint32_t>(f.bones.size()));for(int b=0;b<4;++b){Bone o{};o.position[0]=float(i);f.bones.push_back(o);}f.actors.push_back(a);}
            w.publish(f);}done=true;});
    uint64_t accepted=0,refused=0,torn=0,last=0,backwards=0;
    while(!done||accepted==0){Snapshot s;if(!r.read(s)){++refused;continue;}++accepted;const auto i=s.header.frameIndex;if(i<last)++backwards;last=i;
        if(i==0)continue;bool ok=s.header.gameTimeSeconds==double(i)&&s.header.cameraPosition[2]==double(i)&&s.actors.size()==1+i%7&&s.bones.size()==4*s.actors.size();
        for(const auto& a:s.actors)ok=ok&&a.actorId==i&&a.position[0]==double(i);for(const auto& b:s.bones)ok=ok&&b.position[0]==float(i);if(!ok)++torn;}
    writer.join();
    std::printf("seqlock: %d frames written, %llu snapshots accepted, %llu refused (writer busy), %llu torn, %llu backwards\n",frames,accepted,refused,torn,backwards);
    check(accepted>0&&torn==0&&backwards==0,"seqlock: no torn or reordered snapshot");
    Snapshot s;check(r.read(s)&&s.header.frameIndex==uint64_t(frames),"seqlock: final frame visible");
}
// v1.2 UI overlay: header 256..359, flags, CPU block slots + seqlock, clearing.
void uiOverlay(){
    check(offsetof(Header,uiMode)==256&&offsetof(Header,uiFrameIndex)==272&&offsetof(Header,uiFlags)==284&&offsetof(Header,uiName)==296&&offsetof(Header,cameraLayerNear)==360,"v1.2 header UI fields @256..359");
    check(std::wstring(kUiBlockName)==L"Local\\DF64UnityMirrorUI_v1"&&std::wstring(kUiTexturePrefix)==L"Local\\DF64UnityMirrorUITex_v1_"&&header_flags::mirrorOnly==16,"v1.2 names / flag");
    MirrorWriter w;const auto name=testName()+L"_ui";w.open(name.c_str());MirrorReader r;r.open(name.c_str());
    const uint32_t W=64,H=32;const auto block=testName()+L"_uiblock";check(w.openUiBlock(W,H,block.c_str()).empty(),"UI block created");
    MirrorWriter::UiInfo ui;ui.mode=ui_mode::cpu;ui.width=W;ui.height=H;ui.pitch=W*4;ui.flags=ui_flags::mirrorOnly;ui.name=asciiName(block);w.setUi(ui);
    w.publish(sampleFrame());
    const uint8_t* b=r.data();
    check(at<uint32_t>(b,256)==ui_mode::cpu&&at<uint32_t>(b,260)==W&&at<uint32_t>(b,264)==H&&at<uint32_t>(b,268)==87&&at<uint64_t>(b,272)==0,"UI mode/size/format/frame @256..272");
    check(at<uint32_t>(b,280)==1&&at<uint32_t>(b,284)==ui_flags::mirrorOnly&&at<uint32_t>(b,288)==W*4&&at<uint32_t>(b,292)==GetCurrentProcessId(),"UI alpha/flags/pitch/pid @280..292");
    check(std::string(reinterpret_cast<const char*>(b+296))==ui.name&&at<uint32_t>(b,56)==(header_flags::inWorld|header_flags::firstPerson|header_flags::uiTexture|header_flags::mirrorOnly),"UI name @296, header flags bit2+bit4");
    bool zero=true;for(size_t i=360;i<372;++i)zero=zero&&b[i]==0;check(zero,"360..371 zero (no camera layer)");
    check(at<uint32_t>(b,448)==0,"CPU mode: uiTextureCount 0");
    HANDLE m=OpenFileMappingW(FILE_MAP_READ,FALSE,block.c_str());const uint8_t* ub=m?static_cast<const uint8_t*>(MapViewOfFile(m,FILE_MAP_READ,0,0,0)):nullptr;check(ub!=nullptr,"UI block opens read-only");
    UiBlockHeader bh{};std::vector<uint8_t> px;uint64_t frame=0;check(ub&&!readUiBlock(ub,bh,px,frame),"no UI image before the first publishUi");
    std::vector<uint8_t> img(size_t(W)*H*4);for(size_t i=0;i<img.size();++i)img[i]=static_cast<uint8_t>(i*7);
    const uint64_t seqBefore=w.seq();w.publishUi(img.data());
    check(ub&&readUiBlock(ub,bh,px,frame)&&px==img&&frame==1&&bh.latestSlot==0&&bh.width==W&&bh.pitch==W*4&&bh.slotBytes%4096==0,"UI slot 0 round trip");
    Snapshot sn;check(w.seq()==seqBefore&&at<uint64_t>(b,kUiFrameLiveOffset)==1&&r.read(sn)&&sn.header.uiFrameIndex==0&&sn.header.frameIndex==42,"v1.5: publishUi leaves seq / header alone, control-page uiFrameLive = 1");
    for(auto& v:img)v^=0xff;
    w.publishUi(img.data());check(ub&&readUiBlock(ub,bh,px,frame)&&px==img&&frame==2&&bh.latestSlot==1,"UI slot 1 (double buffer)");
    w.publishFlags(header_flags::shuttingDown);check(r.read(sn)&&sn.header.flags==(header_flags::shuttingDown|header_flags::uiTexture|header_flags::mirrorOnly)&&sn.header.uiMode==ui_mode::cpu&&sn.header.uiFrameIndex==2,"publishFlags keeps the UI fields and carries uiFrameIndex 2");
    w.setUi({});w.publish(sampleFrame());zero=true;for(size_t i=256;i<372;++i)zero=zero&&b[i]==0;
    check(zero&&at<uint32_t>(b,448)==0&&at<uint32_t>(b,56)==(header_flags::inWorld|header_flags::firstPerson),"setUi(none) clears 256..359, uiTextureCount and the UI flags");
    // v1.5 shared mode: two textures, image n in texture n % 2.
    {MirrorWriter::UiInfo s2;s2.mode=ui_mode::sharedTexture;s2.width=8;s2.height=8;s2.name="Local\\x";s2.textureCount=2;w.setUi(s2);
        const uint64_t base=w.uiFrameIndex();const uint32_t t0=w.nextUiTexture();w.publishUi(nullptr);const uint32_t t1=w.nextUiTexture();w.publishUi(nullptr);
        w.publish(sampleFrame());check(t0==(base+1)%2&&t1==(base+2)%2&&t0!=t1&&at<uint32_t>(b,448)==2&&at<uint64_t>(b,272)==base+2&&at<uint64_t>(b,kUiFrameLiveOffset)==base+2,"shared mode: textures alternate, header uiTextureCount 2 / uiFrameIndex");
        w.setUi({});}
    if(ub)UnmapViewOfFile(ub);
    if(m)CloseHandle(m);
}
// v1.4 first-person camera layer: header 360 near, 364 layer actor count (writer-counted), 368 viewFlags; setUi(none) keeps them.
void cameraLayer(){
    check(offsetof(Header,cameraLayerNear)==360&&offsetof(Header,cameraLayerActors)==364&&offsetof(Header,viewFlags)==368&&offsetof(Header,slotIndex)==372,"v1.4 header @360..371");
    MirrorWriter w;const auto name=testName()+L"_fp";w.open(name.c_str());MirrorReader r;r.open(name.c_str());
    auto f=sampleFrame();f.actors[2].reserved=actor_reserved::firstPersonLayer;f.cameraLayerNear=kCameraLayerNear;f.viewFlags=view_flags::cameraLayerInView;w.publish(f);
    const uint8_t* b=r.data();
    check(at<float>(b,360)==.01f&&at<uint32_t>(b,364)==1&&at<uint32_t>(b,368)==view_flags::cameraLayerInView&&at<uint32_t>(b,252)==kMinorVersion,"v1.4 near / layer actors / viewFlags / minor");
    Snapshot sn;check(r.read(sn)&&sn.header.cameraLayerActors==1&&sn.actors[2].reserved==actor_reserved::firstPersonLayer,"v1.4 reader snapshot");
    MirrorWriter::UiInfo ui;ui.mode=ui_mode::sharedTexture;ui.width=8;ui.height=8;ui.name="x";w.setUi(ui);w.publish(f);w.setUi({});w.publish(f);
    check(at<float>(b,360)==.01f&&at<uint32_t>(b,364)==1,"setUi(none) leaves the v1.4 fields");
    f=sampleFrame();w.publish(f);bool zero=true;for(size_t i=360;i<372;++i)zero=zero&&b[i]==0;check(zero,"no camera layer: 360..371 zero");
}
// ---- v1.5 ----
// Header-only frames (load screen, shutdown, render lost) advance frameIndex: a reader that drops "same frameIndex" frames
// (MirrorReader.cs) now applies them. World frames keep the renderer counter when it is ahead, never go backwards.
void headerOnlyFrames(){
    MirrorWriter w;const auto name=testName()+L"_hdr";w.open(name.c_str());MirrorReader r;r.open(name.c_str());Snapshot s;
    auto f=sampleFrame();w.publish(f);check(r.read(s)&&s.header.frameIndex==42,"world frame keeps the renderer counter");
    w.publishFlags(0);check(r.read(s)&&s.header.frameIndex==43&&s.header.flags==0&&s.header.actorCount==3&&s.actors.size()==3,"load-screen header-only frame: frameIndex+1, last tables still readable");
    w.publishFlags(header_flags::shuttingDown);check(r.read(s)&&s.header.frameIndex==44&&s.header.flags==header_flags::shuttingDown,"shutdown header-only frame: frameIndex+1");
    f.frameIndex=43;w.publish(f);check(r.read(s)&&s.header.frameIndex==45,"world frame after header-only frames stays strictly increasing");
    f.frameIndex=100;w.publish(f);check(r.read(s)&&s.header.frameIndex==100,"renderer counter ahead: used as is");
    w.publishFlags(header_flags::renderLost);check(r.read(s)&&s.header.frameIndex==101&&s.header.flags==header_flags::renderLost,"render lost: header-only frame, flag bit5");
}
Mat4 translation(float x,float y,float z){return Mat4{1,0,0,0,0,1,0,0,0,0,1,0,x,y,z,1};}
bool sameMat(const Mat4& a,const Mat4& b){for(int i=0;i<16;++i)if(!approx(a[i],b[i],1e-4f))return false;return true;}
// Nested attachments fold into the first non-folded ancestor (the audit's M2: staff effects, nocked arrows).
void nestedFolding(){
    const Mat4 R0=mul(quatToMat(normalizedQuat({0,.3f,0,.95f})),translation(10,0,5));
    const std::vector<Mat4> pose{translation(0,0,0),translation(0,40,0),translation(10,50,2)};   // 3 bones
    const Mat4 W1=translation(10.3f,1.3f,5.1f),W2=translation(10.4f,1.35f,5.2f),W3=translation(10.5f,1.4f,5.3f),R5=translation(30,0,0),W6=translation(30,1,0),W7=translation(50,0,0),W8=translation(51,0,0);
    std::vector<FoldNode> n(9);
    n[0].animated=true;n[0].root=&R0;n[0].pose=&pose;            // character
    n[1].parent=0;n[1].bone=2;n[1].root=&W1;                       // bow in the hand (bone 2)
    n[2].parent=1;n[2].bone=-1;n[2].root=&W2;                      // arrow nocked on the bow (object-to-object)
    n[3].parent=2;n[3].bone=-1;n[3].root=&W3;                      // an effect mesh on the arrow
    const Mat4 R4=translation(0,0,0);n[4].root=&R4;                // a free item
    n[5].parent=0;n[5].bone=7;n[5].root=&R5;                       // bone out of range: stays its own actor
    n[6].parent=5;n[6].root=&W6;                                   // hangs on n5 (not folded) -> folds into n5's root
    n[7].parent=8;n[7].root=&W7;n[8].parent=7;n[8].root=&W8;       // a cycle must terminate
    const auto f=foldAttachments(n);
    const Mat4 hand=multiply(pose[2],R0);
    check(f[1].folded&&f[1].owner==0&&f[1].bone==2&&sameMat(f[1].reference,hand),"direct child folds on the hand bone");
    check(f[2].folded&&f[2].owner==0&&f[2].bone==2&&sameMat(f[2].reference,hand),"nested: the arrow on the folded bow folds into the character's hand bone");
    check(f[3].folded&&f[3].owner==0&&f[3].bone==2&&sameMat(f[3].reference,hand),"nested twice: the effect on the arrow too");
    check(!f[0].folded&&!f[4].folded&&!f[5].folded,"animated / free / bad-bone objects are not folded");
    check(f[6].folded&&f[6].owner==5&&f[6].bone==-1&&sameMat(f[6].reference,R5),"child of an unfolded object folds into its root");
    check(f[7].folded!=f[8].folded||(!f[7].folded&&!f[8].folded),"a cycle terminates without folding both into each other");
    // The local law the client writes: local = W * inverse(reference) and local * reference == W (rebuild on Unity's side).
    const auto lt=decompose(mul(W3,translation(-hand[12],-hand[13],-hand[14])));(void)lt;
}
// Capacity: whole actors by priority (camera layer, local character, nearest), never half a character (M3).
void capacityByDistance(){
    MirrorWriter w;const auto name=testName()+L"_cap";w.open(name.c_str());MirrorReader r;r.open(name.c_str());
    Frame f;f.cameraPosition={0,0,0};const uint32_t N=600,P=8;
    for(uint32_t i=0;i<N+3;++i){Actor a{};a.actorId=10000+i;a.kind=actor_kind::npc;a.flags=actor_flags::visible|actor_flags::skinned;a.rotation[3]=1;a.position[0]=1000.0-i;   // higher index = nearer
        f.boneFirst.push_back(static_cast<uint32_t>(f.bones.size()));
        if(i<N){a.boneCount=4;for(int b=0;b<4;++b){Bone o{};o.position[0]=float(i);f.bones.push_back(o);}}
        else{a.kind=actor_kind::item;a.flags=actor_flags::visible;a.reserved=actor_reserved::partOfParent;a.position[0]=1;}
        f.actors.push_back(a);}
    f.actors[0].reserved=actor_reserved::firstPersonLayer;f.actors[1].kind=actor_kind::localPlayer;   // far, but first
    for(uint32_t i=0;i<N;++i)for(uint32_t k=0;k<P;++k){Part p{};p.actorIndex=i;p.partIndex=k;p.flags=part_flags::visible|part_flags::skinned;f.parts.push_back(p);}
    {Part p{};p.actorIndex=2;p.sourceObjectId=10000+N;p.flags=part_flags::attachedObject;f.parts.push_back(p);}       // folded into far actor 2 (dropped)
    {Part p{};p.actorIndex=N-1;p.sourceObjectId=10000+N+1;p.flags=part_flags::attachedObject;f.parts.push_back(p);}   // folded into the nearest (kept)
    // actor N+2 claims partOfParent but no part carries it
    w.publish(f);Snapshot s;check(r.read(s),"capacity frame readable");
    std::map<uint64_t,uint32_t> partsPer;for(const auto& p:s.parts)++partsPer[p.actorId];
    std::set<uint64_t> kept;bool order=true;uint64_t last=0;for(const auto& a:s.actors){kept.insert(a.actorId);order=order&&a.actorId>last;last=a.actorId;}
    // budget: 8 (fp) + 8 (local) + 9 (nearest, with its folded child) + 508 * 8 = 4089 -> actors 599..91 kept, 90 and 2..89 dropped.
    check(kept.count(10000)&&kept.count(10001)&&kept.count(10599)&&kept.count(10091)&&!kept.count(10090)&&!kept.count(10002),"camera layer + local character first, then nearest; far ones dropped");
    bool whole=true;for(const auto id:kept)if(id<10000+N)whole=whole&&partsPer[id]==(id==10599?9u:P);
    check(whole&&s.header.partCount<=kMaxParts,"every kept actor has ALL its parts (never half a character)");
    check(!kept.count(10000+N)&&kept.count(10000+N+1)&&kept.count(10000+N+2),"folded child of a dropped owner is dropped with it; others kept");
    bool bits=true;for(const auto& a:s.actors){if(a.actorId==10000+N+1)bits=bits&&(a.reserved&actor_reserved::partOfParent);if(a.actorId==10000+N+2)bits=bits&&!(a.reserved&actor_reserved::partOfParent);}
    check(bits,"partOfParent kept only when a written part carries the object");
    check(order&&s.header.droppedActors==uint32_t(N+3-kept.size())&&s.header.droppedParts>0&&s.bones.size()==4*(kept.size()-2),"client order kept, dropped counters, bones of kept actors only");
    bool partsOk=true;for(const auto& p:s.parts)partsOk=partsOk&&p.actorIndex<s.actors.size()&&s.actors[p.actorIndex].actorId==p.actorId;check(partsOk,"part actorIndex remapped to the kept table");
    // Fits: nothing reordered or dropped.
    Frame fits=sampleFrame();w.publish(fits);check(r.read(s)&&s.actors.size()==3&&s.header.droppedActors==0&&s.header.droppedParts==0,"a frame that fits is untouched");
    // Bad bone range: the actor is sent unskinned and its parts lose the skinned flag (no binding to an unposed skeleton).
    Frame bad;Actor a{};a.actorId=7;a.boneCount=5;a.flags=actor_flags::skinned;a.rotation[3]=1;bad.actors.push_back(a);bad.boneFirst.push_back(0);
    Part p{};p.actorIndex=0;p.flags=part_flags::visible|part_flags::skinned;bad.parts.push_back(p);w.publish(bad);
    check(r.read(s)&&s.actors.size()==1&&!(s.actors[0].flags&actor_flags::skinned)&&s.actors[0].boneCount==0&&s.parts.size()==1&&s.parts[0].flags==part_flags::visible,"bones not written -> parts not skinned");
}
// Double buffer: a copy survives one publish during it (the other slot is written); two publishes reuse its slot -> refused.
struct MidCopy {MirrorWriter* w;Frame* f;int publishes;};
void midCopyPublish(void* p){auto* c=static_cast<MidCopy*>(p);for(int i=0;i<c->publishes;++i){++c->f->frameIndex;for(auto& a:c->f->actors)a.position[0]+=100;for(auto& b:c->f->bones)b.position[0]+=100;c->w->publish(*c->f);}}
void doubleBuffer(){
    MirrorWriter w;const auto name=testName()+L"_db";w.open(name.c_str());MirrorReader r;r.open(name.c_str());
    check(w.slotCount()==2&&r.size()>=kMappingBytes,"two slots");
    Frame a=sampleFrame();a.frameIndex=1;w.publish(a);
    Frame b=sampleFrame();b.frameIndex=1;MidCopy ctx{&w,&b,1};Snapshot s;
    bool ok=readSnapshot(r.data(),s,r.size(),midCopyPublish,&ctx);
    check(ok&&s.header.frameIndex==1&&s.actors.size()==3&&s.actors[1].position[0]==1&&s.bones.size()==6&&s.bones[0].position[0]==0,"one publish during a copy: the previous slot stays valid (consistent old frame)");
    ctx.publishes=2;ok=readSnapshot(r.data(),s,r.size(),midCopyPublish,&ctx);
    check(!ok,"two publishes during a copy: the slot was rewritten, the copy is refused");
    check(r.read(s)&&s.header.frameIndex==4&&s.actors[1].position[0]==301,"the next read gets the newest frame");
    // Header-only seqlock window: seq moves by 2 per publish, the slot sequences alternate.
    const uint64_t s0=w.slotSeqValue(0),s1=w.slotSeqValue(1),q=w.seq();w.publish(a);
    check(w.seq()==q+2&&((w.slotSeqValue(0)==s0+2&&w.slotSeqValue(1)==s1)||(w.slotSeqValue(1)==s1+2&&w.slotSeqValue(0)==s0)),"one publish = one slot written (+2) and one header window (+2)");
    // A v1.4-style reader (whole block = 16 MiB) only accepts slot-0 frames and never reads past 16 MiB.
    int accepted=0,refused=0;for(int i=0;i<4;++i){w.publish(a);Snapshot o;if(readSnapshot(r.data(),o,kTotalBytes)){++accepted;}else ++refused;}
    check(accepted==2&&refused==2,"a 16 MiB view accepts slot-0 frames only (old readers degrade to every other frame)");
}
// Stress: big frames (3000 actors x 40 bones = 4.8 MB) written back to back while a reader copies them; never torn.
void doubleBufferStress(){
    MirrorWriter w;const auto name=testName()+L"_dbs";w.open(name.c_str());MirrorReader r;r.open(name.c_str());
    std::atomic<bool> done{false};const int frames=300;
    std::thread writer([&]{Frame f;for(int i=1;i<=frames;++i){f.reset();f.frameIndex=static_cast<uint64_t>(i);f.cameraPosition={double(i),0,0};
            for(uint32_t k=0;k<3000;++k){Actor a{};a.actorId=k+1;a.position[0]=i;a.boneCount=40;f.boneFirst.push_back(static_cast<uint32_t>(f.bones.size()));for(int b=0;b<40;++b){Bone o{};o.position[0]=float(i);f.bones.push_back(o);}f.actors.push_back(a);}
            w.publish(f);}done=true;});
    uint64_t accepted=0,refused=0,torn=0;
    while(!done){Snapshot s;if(!r.read(s)){++refused;continue;}++accepted;const auto i=s.header.frameIndex;if(i==0)continue;
        bool ok=s.actors.size()==3000&&s.bones.size()==120000;for(const auto& a:s.actors)ok=ok&&a.position[0]==double(i);for(size_t k=0;k<s.bones.size();k+=97)ok=ok&&s.bones[k].position[0]==float(i);if(!ok)++torn;}
    writer.join();
    std::printf("double buffer: %d big frames written, %llu snapshots accepted, %llu refused, %llu torn\n",frames,accepted,refused,torn);
    check(accepted>0&&torn==0,"double buffer under concurrent reads: no torn snapshot");
}
// Extras: actor / part extras round trip, parallel to the tables after capacity remapping; header water / local ids.
void extrasRoundTrip(){
    MirrorWriter w;const auto name=testName()+L"_x";w.open(name.c_str());MirrorReader r;r.open(name.c_str());
    auto f=sampleFrame();f.localCharacterId=1000;f.localMountId=1002;f.waterSurfaceY=12.5f;f.waterFlags=water_flags::surfaceFound|water_flags::cameraUnderwater;
    for(const auto& a:f.actors){ActorExtra x{};x.actorId=0;x.spawnSerial=static_cast<uint32_t>(a.actorId-990);x.flags=actor_extra_flags::castsShadow|actor_extra_flags::swimming;x.waterState=2;x.attachParentId=5;x.mountId=a.actorId==1000?1002:0;f.actorExtras.push_back(x);}
    for(size_t k=0;k<f.parts.size();++k){PartExtra x{};x.flags=part_extra_flags::castsShadow|part_extra_flags::materialState;x.objectDiffuse[3]=.25f+k;x.materialStateCount=12;x.materials[1].diffuse[0]=.5f;
        setFixedString(x.materialShaders[0],"shaderhair.xml");f.partExtras.push_back(x);}
    w.publish(f);Snapshot s;const uint8_t* b=r.data();
    check(r.read(s)&&s.actorExtras.size()==3&&s.partExtras.size()==2,"extras tables read (dropped part's extra dropped too)");
    const uint32_t sb=at<uint32_t>(b,372)*kSlotBytes;
    check(at<uint32_t>(b,388)==sb+kActorExtraOffset&&at<uint32_t>(b,392)==64&&at<uint32_t>(b,396)==sb+kPartExtraOffset&&at<uint32_t>(b,400)==512,"header extras offsets / sizes @388..400");
    check(at<float>(b,412)==12.5f&&at<uint32_t>(b,416)==3&&at<uint64_t>(b,420)==1000&&at<uint64_t>(b,428)==1002,"header water / local character / mount @412..428");
    check(s.actorExtras[0].actorId==1000&&s.actorExtras[2].actorId==1002&&s.actorExtras[0].spawnSerial==10&&s.actorExtras[0].waterState==2&&s.actorExtras[0].mountId==1002,"actor extras: id stamped by the writer, serial / water / mount");
    const uint8_t* x0=b+sb+kPartExtraOffset;
    check(at<uint32_t>(x0,0)==3&&at<uint32_t>(x0,4)==kMaxPartMaterialStates&&at<float>(x0,36)==.25f&&at<float>(x0,48+40+16)==.5f&&std::string(reinterpret_cast<const char*>(x0+368))=="shaderhair.xml","part extras raw layout (flags, clamped state count, object alpha @36, material[1] diffuse @104, shader @368)");
    check(s.partExtras[1].objectDiffuse[3]==1.25f,"part extras stay parallel to the part table");
}
// v1.7 material shader table: every material's shader (beyond the 3 of the part extras), rows parallel to the written parts,
// indices past the written names become "none", header 504..511, absent table = zero fields.
void materialShaderTable(){
    MirrorWriter w;const auto name=testName()+L"_ms";w.open(name.c_str());MirrorReader r;r.open(name.c_str());
    auto f=sampleFrame();
    f.materialShaderNames={"shadersfx_textureanim_64f.xml","shaderdefault.xml","shaderprop_alphametal.xml"};
    f.partMaterialShaders.assign(f.parts.size()*kMaterialShaderSlots,kMaterialShaderNone);
    for(uint32_t m=0;m<14;++m)f.partMaterialShaders[kMaterialShaderSlots+m]=m==0?0:m%2?1:2;   // part 1 = a 14-material hull
    f.partMaterialShaders[0]=1;f.partMaterialShaders[1]=7;   // part 0: material 1 -> an index past the names = none
    f.partMaterialShaders[2*kMaterialShaderSlots]=2;   // part 2 is dropped (owner out of range): its row goes with it
    w.publish(f);Snapshot s;const uint8_t* b=r.data();
    check(r.read(s)&&s.parts.size()==2,"v1.7 frame read");
    const uint32_t sb=at<uint32_t>(b,372)*kSlotBytes;
    check(at<uint32_t>(b,504)==sb+kMaterialShaderOffset&&at<uint16_t>(b,508)==3&&at<uint16_t>(b,510)==kMaterialShaderSlots,"header material shader offset / names / slots @504..510");
    check(std::string(reinterpret_cast<const char*>(b+sb+kMaterialShaderOffset+64))=="shaderdefault.xml","names are 64-byte zero padded entries");
    check(s.materialShaderNames.size()==3&&s.materialShaderNames[0]=="shadersfx_textureanim_64f.xml"&&s.partMaterialShaders.size()==2*kMaterialShaderSlots,"snapshot names / rows");
    check(s.partMaterialShaders[0]==1&&s.partMaterialShaders[1]==kMaterialShaderNone&&s.partMaterialShaders[2]==kMaterialShaderNone,"part 0 row: index past the names = none");
    bool hull=true;for(uint32_t m=0;m<14;++m)hull=hull&&s.partMaterialShaders[kMaterialShaderSlots+m]==(m==0?0:m%2?1:2);
    check(hull&&s.partMaterialShaders[kMaterialShaderSlots+13]==1&&s.partMaterialShaders[kMaterialShaderSlots+14]==kMaterialShaderNone,"part 1 row: all 14 materials (material 13 = shaderdefault)");
    f.partMaterialShaders.clear();w.publish(f);
    check(r.read(s)&&at<uint32_t>(b,504)==0&&at<uint32_t>(b,508)==0&&s.materialShaderNames.empty()&&s.partMaterialShaders.empty(),"no rows = no table (504..511 zero)");
    f.partMaterialShaders.assign(5,0);w.publish(f);check(r.read(s)&&at<uint32_t>(b,504)==0,"rows not parallel to the parts = no table");
}
// Kinds (ship 5, first-person body 7, mounted rider 1 / mount 4) and the rider rule.
void kindsAndRider(){
    check(actorKindOf("hum_m","xml/animations/hum_m.xml",true,false,5,5,0)==actor_kind::localPlayer,"local character");
    check(actorKindOf("horse_01","xml/animations/horse_01.xml",true,false,9,7,9)==actor_kind::mount&&actorKindOf("hum_m","xml/animations/hum_m.xml",true,false,7,7,9)==actor_kind::localPlayer,"mounted: the mount is kind 4, the rider kind 1");
    check(actorKindOf("ork_m","xml/animations/ork_m.xml",true,false,8,7,9)==actor_kind::otherPlayer&&actorKindOf("horse_02","xml/animations/horse_02.xml",true,false,3,7,9)==actor_kind::mount,"other riders / horses");
    check(actorKindOf("mahirim_m_hands","xml/animations/mahirim_m_hands.xml",true,true,11,7,0)==actor_kind::firstPersonBody,"camera-layer race body = kind 7 (not a player)");
    check(actorKindOf("all_boat_playercontrolled_01","xml/prop/all/boats_playercontrolled/all_boat_playercontrolled_01.xml",false,false,12,7,0)==actor_kind::ship,"ship hull = kind 5");
    check(actorKindOf("all_boat_playercontrolled_01_sails","xml/prop/all/boats_playercontrolled/all_boat_playercontrolled_01_sails.xml",false,false,13,7,0)==actor_kind::item
        &&actorKindOf("all_boat_playercontrolled_01_water_sides","xml/prop/all/boats_playercontrolled/all_boat_playercontrolled_01_water_sides.xml",false,false,14,7,0)==actor_kind::item,"sails / water pieces stay items");
    check(actorKindOf("npc_alfar_guard","xml/animations/npc_alfar_guard.xml",true,false,15,7,0)==actor_kind::npc&&actorKindOf("guard_tower_alfar_01","xml/building/guard_tower_alfar_01.xml",false,false,16,7,0)==actor_kind::item,"npc / item");
    const auto race=[](uint64_t g){return g==7||g==8;};const auto exists=[](uint64_t g){return g!=99;};
    check(mountedRider(9,{{7,9}},race,0,exists)==7,"rider attached to the mount");
    check(mountedRider(9,{{9,8}},race,0,exists)==8,"mount attached to the rider");
    check(mountedRider(9,{{4,9}},race,5,exists)==5&&mountedRider(9,{},race,9,exists)==0&&mountedRider(9,{},race,99,exists)==0,"fallback: last non-mount target if it still exists");
}
void adminEnvParsing(){   // DF64 admin tools: %LOCALAPPDATA%\DFInfinite64\admin_env.txt (admin_env.hpp)
    namespace ad=df64::mw::admin;
    const auto a=ad::parse("seq=12\r\nhour=13.5          # 0..24 or off\nweather=storm\nintensity=1.0\nfly=1\nspeed=4\n");
    check(a.present&&a.seq==12&&a.hour==13.5f&&a.weather==ad::weather_kind::storm&&a.intensity==1&&a.fly&&a.speed==4,"admin_env: the documented example");
    check(a.timeOn()&&a.weatherOn()&&a.moveOn(),"admin_env: everything on");
    const auto off=ad::parse("seq=3\nhour=off\nweather=off\nintensity=0.5\nfly=0\nspeed=1\n");
    check(!off.timeOn()&&!off.weatherOn()&&!off.moveOn()&&off.intensity==.5f&&off.seq==3,"admin_env: off values");
    const auto clamp=ad::parse("hour=25\nweather=CLOUD\nintensity=7\nspeed=40\nfly=yes\n");
    check(clamp.hour==1&&clamp.weather==ad::weather_kind::cloud&&clamp.intensity==1&&clamp.speed==10&&clamp.fly,"admin_env: wrap / clamp / case");
    const auto low=ad::parse("hour=-6\nhour2=3\nspeed=0\nintensity=-1\nweather=rain\n");
    check(low.hour==18&&low.speed==1&&low.intensity==0&&low.weather==ad::weather_kind::rain,"admin_env: negative hour wraps, low clamps, unknown keys ignored");
    const auto bad=ad::parse("hour=12x\nweather=hail\nspeed=fast\nfly=2\nseq=-1\ngarbage line\n=\n");
    check(!bad.timeOn()&&!bad.weatherOn()&&bad.speed==1&&!bad.fly&&bad.seq==0,"admin_env: malformed values = off");
    check(ad::parse("hour=24").hour==0&&ad::parse("hour=0").hour==0&&ad::parse("hour = 6.25 ").hour==6.25f,"admin_env: 24 = 0, spaces");
    check(ad::parse("").present&&!ad::parse("").moveOn()&&ad::Settings{}!=ad::parse(""),"admin_env: an empty file is present, all off");
    check(ad::describe(a)=="hour=13.50 weather=storm intensity=1.00 fly=1 speed=4.00 (seq 12)","admin_env: log line");
    check(ad::describe(ad::Settings{})=="file absent: hour=off weather=off fly=0 speed=1","admin_env: absent log line");
    // Watcher: missing file = off, a write is seen within the 250 ms poll, an unchanged file is not re-read, deletion = off.
    wchar_t tmp[MAX_PATH]{};GetTempPathW(MAX_PATH,tmp);const std::filesystem::path file=std::filesystem::path(tmp)/(L"df64_admin_env_test_"+std::to_wstring(GetCurrentProcessId())+L".txt");
    std::filesystem::remove(file);ad::Watcher w(file);ad::Settings s;
    check(!w.poll(0,s)&&!s.present,"admin_env watcher: missing file = off, no change");
    {std::ofstream o(file,std::ios::binary);o<<"seq=1\nhour=6\nfly=1\n";}
    check(!w.poll(.1,s)&&!s.present,"admin_env watcher: no IO inside the 250 ms poll interval");
    check(w.poll(.3,s)&&s.present&&s.seq==1&&s.hour==6&&s.fly,"admin_env watcher: file read");
    check(!w.poll(.6,s),"admin_env watcher: unchanged file = no change");
    {std::ofstream o(file,std::ios::binary);o<<"seq=2\nhour=off\nweather=rain\nintensity=0.25\nspeed=3\n";}
    check(w.poll(.9,s)&&s.seq==2&&!s.timeOn()&&s.weather==ad::weather_kind::rain&&s.intensity==.25f&&s.speed==3&&!s.fly,"admin_env watcher: rewrite seen");
    std::filesystem::remove(file);
    check(w.poll(1.2,s)&&!s.present&&!s.moveOn()&&!s.weatherOn(),"admin_env watcher: deleted file = everything off");
    check(!w.poll(1.5,s),"admin_env watcher: still absent = no change");
}
void envParsing(){
    adminEnvParsing();
    check(parseMirrorHour(nullptr)==-1&&parseMirrorHour("")==-1&&parseMirrorHour("off")==-1&&parseMirrorHour("no")==-1&&parseMirrorHour("12x")==-1,"DF64_UNITY_MIRROR_HOUR non-numeric = unset");
    check(parseMirrorHour("13.5")==13.5f&&parseMirrorHour("0")==0&&parseMirrorHour("25")==1&&parseMirrorHour("-6")==6,"DF64_UNITY_MIRROR_HOUR numbers wrap into 0..24");
    check(mirrorPerProcessName()==std::wstring(kMappingName)+L"_"+std::to_wstring(GetCurrentProcessId()),"per-PID mapping name");
    // A live writer on a name is detected (another client), an idle one is not.
    MirrorWriter w;const auto name=testName()+L"_busy";w.open(name.c_str());check(!MirrorWriter::mappingBusy(name.c_str()),"own idle mapping not busy (W3-F: another live process is, see w3fRules)");
    std::atomic<bool> stop{false};std::thread t([&]{Frame f=sampleFrame();while(!stop){w.publish(f);Sleep(5);}});
    const bool busy=MirrorWriter::mappingBusy(name.c_str());stop=true;t.join();check(busy,"a moving seq = another live client");
    check(!MirrorWriter::mappingBusy((testName()+L"_none").c_str()),"absent mapping not busy");
}
void enabledFlag(){
    char* v=nullptr;size_t n=0;const bool set=_dupenv_s(&v,&n,"DF64_UNITY_MIRROR")==0&&v&&v[0]=='1'&&v[1]==0;free(v);
    check(mirrorEnabledFromProcess()==set,"mirrorEnabledFromProcess follows DF64_UNITY_MIRROR");
    char* o=nullptr;const bool only=_dupenv_s(&o,&n,"DF64_UNITY_MIRROR_ONLY")==0&&o&&o[0]=='1'&&o[1]==0;free(o);
    check(mirrorOnlyFromProcess()==(set&&only),"mirrorOnlyFromProcess needs DF64_UNITY_MIRROR=1 and DF64_UNITY_MIRROR_ONLY=1");
}

// ---- round 2 (native agent) ----
std::wstring selfExe(){wchar_t b[MAX_PATH]{};GetModuleFileNameW(nullptr,b,MAX_PATH);return b;}
// lifeState (actor extras +20), dead / downed bits, shaderUse (part extras material +36): raw offsets through a real mapping.
void round2Extras(){
    MirrorWriter w;const auto name=testName()+L"_r2";w.open(name.c_str());MirrorReader r;r.open(name.c_str());
    auto f=sampleFrame();f.flags=header_flags::inWorld|header_flags::clientScene;
    for(size_t i=0;i<f.actors.size();++i){ActorExtra x{};x.lifeState=static_cast<uint32_t>(i+2);   // 2 downed, 3 dead, 4 dead
        if(lifeDead(x.lifeState)){x.flags|=actor_extra_flags::dead;f.actors[i].flags|=actor_flags::dead;}else if(x.lifeState==life_state::downed)x.flags|=actor_extra_flags::downed;
        f.actorExtras.push_back(x);}
    for(size_t k=0;k<f.parts.size();++k){PartExtra x{};x.materialStateCount=2;x.materials[0].ambient[0]=.75f;
        x.materials[0].shaderUse=shader_use::resolved|shader_use::localAmbient|(ambient_role::painFactor<<shader_use::ambientRoleShift);x.materials[1].shaderUse=0x1234;f.partExtras.push_back(x);}
    w.publish(f);Snapshot sn;const uint8_t* b=r.data();
    check(r.read(sn)&&(sn.header.flags&header_flags::clientScene)&&at<uint32_t>(b,56)==(header_flags::inWorld|header_flags::clientScene),"header bit6 clientScene @56");
    const uint32_t sb=at<uint32_t>(b,372)*kSlotBytes;const uint8_t* ax=b+sb+kActorExtraOffset;const uint8_t* px=b+sb+kPartExtraOffset;
    check(at<uint32_t>(ax,20)==2&&at<uint32_t>(ax,12)==actor_extra_flags::downed&&at<uint32_t>(ax+64,20)==3&&at<uint32_t>(ax+64,12)==actor_extra_flags::dead&&at<uint32_t>(ax+128,20)==4,"actor extras lifeState @20 + dead / downed flags @12");
    check(!(sn.actors[0].flags&actor_flags::dead)&&(sn.actors[1].flags&actor_flags::dead)&&(sn.actors[2].flags&actor_flags::dead),"actor flags bit2 dead");
    check(at<float>(px,48)==.75f&&at<uint32_t>(px,48+36)==(16u|2u|(1u<<8))&&at<uint32_t>(px,48+40+36)==0x1234,"part extras material shaderUse @48+40m+36");
    check(lifeDead(3)&&lifeDead(4)&&!lifeDead(2)&&!lifeDead(1)&&!lifeDead(0),"lifeDead");
    // Sky planets table (header 468..479, slot base + 3072, 80 B each, at most 4).
    auto g=sampleFrame();for(uint32_t i=0;i<6;++i){Planet p{};p.dirToPlanet[1]=1;p.angularRadius=.01f*float(i+1);p.lightColor[3]=float(6-i);p.flags=planet_flags::visible|(i==0?planet_flags::sun:0u);p.kind=i;g.planets.push_back(p);}
    w.publish(g);w.publish(g);Snapshot s2;
    check(r.read(s2)&&s2.header.planetCount==kMaxPlanets&&s2.header.planetEntryBytes==80&&s2.header.planetTableOffset==s2.header.slotIndex*kSlotBytes+kPlanetTableOffset&&s2.planets.size()==4,"planets table header @468..476 (capped at 4)");
    const uint8_t* pt=b+s2.header.planetTableOffset;
    check(at<float>(pt,4)==1&&at<float>(pt,12)==.01f&&at<float>(pt,48+12)==6&&at<uint32_t>(pt,64)==(planet_flags::visible|planet_flags::sun)&&at<uint32_t>(pt+3*80,68)==3,"planet entry raw layout (dir @0, angular radius @12, intensity @60, flags @64, kind @68)");
    w.publishFlags(0);Snapshot s3;check(r.read(s3)&&s3.planets.size()==4,"header-only frame keeps the last planets table");
    g.planets.clear();w.publish(g);Snapshot s4;check(r.read(s4)&&s4.header.planetCount==0&&s4.planets.empty(),"no planets = count 0");
    check(planetKindOf("planets/sun.xml")==planet_kind::sun&&planetKindOf("xml\\planets\\Red_Moon.xml")==planet_kind::redMoon&&planetKindOf("blue_moon.xml")==planet_kind::blueMoon&&planetKindOf("ghost_moon.xml")==planet_kind::ghostMoon&&planetKindOf("x.xml")==planet_kind::other,"planet kinds by xml name");
    {const float noon[3]{0.f,1.f,0.f},midnight[3]{-1.f,0.f,.1f},seven[3]{-.68f,.73f,.07f},one[3]{-.79f,-.61f,.08f};   // live planets table rows
        const auto approx=[](float a,float b){return std::fabs(a-b)<.05f;};const float m=darkfallHourFromSun(midnight);
        check(approx(darkfallHourFromSun(noon),14.4f)&&(m<.05f||m>23.95f),"darkfall hour: noon = 14:24, midnight = 0");
        check(approx(darkfallHourFromSun(seven),18.97f)&&approx(darkfallHourFromSun(one),1.f),"darkfall hour: the live 19:00 / 01:00 sun rows");}
}
std::string readText(const char* path){std::ifstream in(path,std::ios::binary);if(!in)return {};std::stringstream ss;ss<<in.rdbuf();return ss.str();}
void shaderUseRules(){
    const auto role=[](uint32_t u){return (u&shader_use::ambientRoleMask)>>shader_use::ambientRoleShift;};
    const std::string face="float4 AmbMaterial : REPMaterialAmbient = { 0.0f, 0.0f, 0.0f, 0.0f };\nfloat4 Dif : REPMaterialDiffuse;\nOut = BaseTex*(1-PainTex*AmbMaterial.x);";
    auto u=shaderUseOf("xml-files/shaders/AnimFace.teq",face);
    check((u&shader_use::resolved)&&(u&shader_use::localAmbient)&&(u&shader_use::localDiffuse)&&!(u&shader_use::globalAmbient)&&role(u)==ambient_role::painFactor,"face shader: local ambient = pain factor");
    u=shaderUseOf("SFX_SPELL2.TEQ","float4 AmbMaterial  : REPGlobalMaterialAmbient = { 1.0f, 1.0f, 1.0f, 1.0f };\nfloat4 d : REPGlobalMaterialDiffuse;");
    check((u&shader_use::globalAmbient)&&(u&shader_use::globalDiffuse)&&role(u)==ambient_role::uvScroll,"sfx_spell: global ambient = uv scroll");
    u=shaderUseOf("defaultshader.teq","float4 a /*: REPMaterialAmbient*/ = {0,0,0,0};\n// float4 b : REPMaterialDiffuse;\nfloat4 c : REPGlobalMaterialDiffuseX;\nfloat4 d : REPGlobalMaterialDiffuse;");
    check(u==(shader_use::resolved|shader_use::globalDiffuse),"commented-out / longer semantic names are not bound");
    check(role(shaderUseOf("sm_scroll3.teq","float4 A : REPMaterialAmbient;"))==ambient_role::vOffset&&role(shaderUseOf("sfx_timed_explosion.teq","float4 A : REPGlobalMaterialAmbient;"))==ambient_role::timedExplosion
        &&role(shaderUseOf("sfx_meshexplotion_control2.teq","float4 A : REPGlobalMaterialAmbient;"))==ambient_role::interpolation&&role(shaderUseOf("animarmoursharp.teq","float4 A : REPMaterialAmbient;"))==ambient_role::none,"ambient roles by shader family");
    check(role(shaderUseOf("sfx_spell.teq","float4 d : REPGlobalMaterialDiffuse;"))==ambient_role::none,"no ambient semantic, no role");
    // The original shader sources, when this machine has them (64bit\Client\data): the families above.
    const std::string dirPath=(df64path::data()/L"xml-files"/L"shaders").string()+"\\";const char* dir=dirPath.c_str();
    const auto real=[&](const char* file){const auto t=readText((std::string(dir)+file).c_str());return t.empty()?~0u:shaderUseOf(file,t);};
    const uint32_t af=real("animface.teq"),sp=real("sfx_spell.teq"),lm=real("shaderlinemesh.teq"),db=real("sfx_depthblurmotion.teq"),hs=real("hairshader.teq");
    if(af!=~0u){check((af&shader_use::localAmbient)&&role(af)==ambient_role::painFactor,"animface.teq: REPMaterialAmbient.x = pain");
        check((sp&shader_use::globalAmbient)&&role(sp)==ambient_role::uvScroll&&(lm&shader_use::globalAmbient)&&role(lm)==ambient_role::uvScroll,"sfx_spell / shaderlinemesh.teq: global ambient = uv scroll");
        check((db&shader_use::globalAmbient)&&role(db)==ambient_role::none,"sfx_depthblurmotion.teq: bound but unused (commented) = role none");
        check((hs&shader_use::localDiffuse)&&!(hs&shader_use::localAmbient),"hairshader.teq: local diffuse (dye), no ambient");
        std::printf("shaderUse of the original sources: animface %#x sfx_spell %#x shaderlinemesh %#x depthblur %#x hairshader %#x\n",af,sp,lm,db,hs);}
    else std::printf("note: original shader sources absent, real-file shaderUse checks skipped\n");
}
void lifeReports(){
    uint64_t id=0;uint32_t st=0;
    check(parseLifeText("288230428580521768 3",id,st)&&id==288230428580521768ull&&st==3,"life text: guid + state");
    check(parseLifeText("-9223372036854775807 1",id,st)&&id==0x8000000000000001ull&&st==1,"life text: negative Java long");
    check(!parseLifeText("",id,st)&&!parseLifeText("12",id,st)&&!parseLifeText("12 x",id,st)&&!parseLifeText("x 1",id,st)&&!parseLifeText("12 3 4",id,st)&&!parseLifeText("0 3",id,st)&&!parseLifeText("12 999",id,st),"malformed life texts rejected");
    clearLifeStates();reportLifeText("100 3");reportLifeText("101 1");reportLifeText("100 4");reportLifeText("garbage");
    std::unordered_map<uint64_t,uint32_t> m;lifeStates(m);check(m.size()==2&&m[100]==4&&m[101]==1,"latest report per id");
    for(uint64_t i=0;i<50;++i)reportLifeState(1000+i,1);
    lifeStates(m,10,[](uint64_t g){return g==100||g==1001;});check(m.size()==2&&m.count(100)&&m.count(1001),"prune keeps live ids only above the limit");
    std::thread t([]{for(int i=0;i<2000;++i)reportLifeState(5000+i%7,i%5);});for(int i=0;i<200;++i)lifeStates(m);t.join();
    lifeStates(m);check(m.count(5000)==1,"concurrent reports");clearLifeStates();
}
void playerWatchRules(){
    PlayerWatch w;w.budget=2;w.delayMs=1000;
    check(!w.tick(true,0)&&!w.down,"running: nothing to do");
    check(!w.tick(false,100)&&w.down&&!w.tick(false,1000),"exit seen: wait for the delay");
    check(w.tick(false,1100)&&w.restarts==1,"restart after the delay");
    check(!w.tick(false,1200)&&!w.tick(false,2100)&&w.tick(false,2200)&&w.restarts==2,"second exit: second restart");
    check(!w.tick(false,5000)&&!w.tick(false,90000)&&w.down,"budget used: stays down");
    PlayerWatch never;never.budget=0;check(!never.tick(false,0)&&!never.tick(false,100000),"budget 0 = never restart");
}
void clientScenes(){
    check(clientScenePage("zz_charcreator.lvl","charcreator")&&clientScenePage("Level\\ZZ_CharCreator.lvl","charcreator"),"creator page (any case / path)");
    check(!clientScenePage("x04.lvl","charcreator")&&!clientScenePage("zz_charcreator.lvl","none")&&!clientScenePage("zz_charcreator.lvl","")&&!clientScenePage("zz_charcreator.lvl","0"),"other pages / disabled");
    check(clientScenePage("arena_ring.lvl","charcreator, ARENA_")&&!clientScenePage("a.lvl",",, ,"),"pattern lists");
    // 2026-10-31 HDRP creator: patterns a Unity player draws itself leave the default list; the creator header bit
    check(clientScenesWithout("charcreator,dungeon","charcreator")=="dungeon"&&clientScenesWithout("charcreator, dungeon"," CharCreator ,foo")=="dungeon","player-drawn scenes removed (any case / spaces)");
    check(clientScenesWithout("charcreator","charcreator")=="none"&&!clientScenePage("zz_charcreator.lvl",clientScenesWithout("charcreator","charcreator")),"nothing left = none");
    check(clientScenesWithout("charcreator,dungeon","")=="charcreator,dungeon"&&clientScenesWithout("charcreator,dungeon","charcreat")=="charcreator,dungeon","no / partial declaration keeps the list");
    check(clientScenePage("zz_charcreator.lvl",kCreatorPattern)&&!clientScenePage("n23_dungeon1.lvl",kCreatorPattern)&&header_flags::creatorScene==128,"creator pattern + header bit7");
    {wchar_t tmp[MAX_PATH]{};GetTempPathW(MAX_PATH,tmp);const std::wstring dir=std::wstring(tmp)+L"df64_scenes_"+std::to_wstring(GetCurrentProcessId());CreateDirectoryW(dir.c_str(),nullptr);
        const std::wstring exe=dir+L"\\DFMirror.exe",file=dir+L"\\"+kPlayerScenesFile;
        check(playerScenesFromFile(exe).empty(),"no DFMirrorScenes.txt: nothing declared");
        {std::ofstream o(file,std::ios::binary);o<<"# DFMirror scenes\r\nCharCreator \r\n\r\n  dungeon\r\nnone\r\na,b\r\n";}
        check(playerScenesFromFile(exe)=="charcreator,dungeon","DFMirrorScenes.txt read (comments, blanks, CRLF, case)");
        DeleteFileW(file.c_str());RemoveDirectoryW(dir.c_str());}
}
// ---- W3-F (audit 3) mirror writer fixes ----
std::wstring w3fSelfExe(){wchar_t b[MAX_PATH]{};GetModuleFileNameW(nullptr,b,MAX_PATH);return b;}
// Starts this exe with args (no window, no focus change); returns the process (caller closes) or nullptr.
HANDLE w3fStart(const std::wstring& args,uint32_t* pid=nullptr){
    std::wstring cmd=L"\""+w3fSelfExe()+L"\" "+args;std::vector<wchar_t> line(cmd.begin(),cmd.end());line.push_back(0);
    STARTUPINFOW si{};si.cb=sizeof si;PROCESS_INFORMATION pi{};
    if(!CreateProcessW(nullptr,line.data(),nullptr,nullptr,FALSE,CREATE_NO_WINDOW,nullptr,nullptr,&si,&pi))return nullptr;
    CloseHandle(pi.hThread);if(pid)*pid=pi.dwProcessId;return pi.hProcess;}
// --idle-writer <mapping>: opens the mapping, publishes ONE frame and then nothing (= a minimised client), exits after 60 s.
int idleWriter(const char* name){
    const std::string n=name;const std::wstring wn(n.begin(),n.end());MirrorWriter w;w.open(wn.c_str());if(!w.isOpen())return 2;
    Frame f=sampleFrame();w.publish(f);Sleep(60000);return 0;}
// --abandon <texture name>: opens the shared UI texture by name, acquires its keyed mutex and dies holding it (TerminateProcess
// on itself, i.e. Unity killed inside its CopyResource window).
int abandonHolder(const char* name){
    const std::string n=name;const std::wstring wn(n.begin(),n.end());
    Microsoft::WRL::ComPtr<ID3D11Device> device;Microsoft::WRL::ComPtr<ID3D11DeviceContext> context;
    if(FAILED(D3D11CreateDevice(nullptr,D3D_DRIVER_TYPE_HARDWARE,nullptr,0,nullptr,0,D3D11_SDK_VERSION,&device,nullptr,&context)))return 2;
    Microsoft::WRL::ComPtr<ID3D11Device1> d1;if(FAILED(device.As(&d1)))return 3;
    Microsoft::WRL::ComPtr<ID3D11Texture2D> t;if(FAILED(d1->OpenSharedResourceByName(wn.c_str(),DXGI_SHARED_RESOURCE_READ|DXGI_SHARED_RESOURCE_WRITE,IID_PPV_ARGS(&t))))return 4;
    Microsoft::WRL::ComPtr<IDXGIKeyedMutex> m;if(FAILED(t.As(&m)))return 5;
    if(m->AcquireSync(0,5000)!=S_OK)return 6;
    TerminateProcess(GetCurrentProcess(),9);return 9;}
void w3fRules(){
    // L3-13: publish cap advances by one period (240 Hz cap at a 300 fps client = 240 publishes, not 150).
    {using clk=std::chrono::steady_clock;const auto period=std::chrono::duration_cast<clk::duration>(std::chrono::microseconds(1000000/240));
        const auto frame=std::chrono::duration_cast<clk::duration>(std::chrono::microseconds(1000000/300));
        clk::time_point last{},now=clk::time_point{}+std::chrono::seconds(100);int due=0;
        for(int i=0;i<3000;++i,now+=frame)due+=capDue(last,now,period)?1:0;   // 10 s
        check(due>=2390&&due<=2410,"cap: 240 Hz at 300 fps (last += period)");
        last={};now=clk::time_point{}+std::chrono::seconds(100);due=0;const auto slow=std::chrono::duration_cast<clk::duration>(std::chrono::microseconds(1000000/100));
        for(int i=0;i<1000;++i,now+=slow)due+=capDue(last,now,period)?1:0;check(due==1000,"cap: a 100 fps client publishes every frame");
        last={};now=clk::time_point{}+std::chrono::seconds(100);capDue(last,now,period);now+=std::chrono::seconds(1);   // a 1 s stall
        check(capDue(last,now,period)&&capDue(last,now+frame/4,period)&&!capDue(last,now+frame/2,period),"cap: after a stall at most one period of credit (one catch-up frame, no burst)");}
    // L3-06: back-off on failed launches; a failed launch is "down" (playerWanted).
    {PlayerWatch w;w.budget=5;w.delayMs=1000;w.launchResult(false);check(w.currentDelayMs()==2000,"back-off: 1 failure = 2x");
        check(!w.tick(false,0)&&!w.tick(false,1999)&&w.tick(false,2000),"back-off delay honoured");
        w.launchResult(false);w.launchResult(false);check(w.currentDelayMs()==8000,"back-off doubles");
        for(int i=0;i<20;++i)w.launchResult(false);check(w.currentDelayMs()==60000,"back-off capped at maxDelayMs");
        w.launchResult(true);check(w.currentDelayMs()==1000,"a good launch resets the back-off");}
    {MirrorWriter w;const auto e=w.launchPlayer(L"C:\\nonexistent_df64\\DFMirror.exe",0,64,64);
        check(!e.empty()&&!w.playerLaunched()&&w.playerWanted()&&!w.playerRunning(),"relaunch_fail: failed launch = wanted, not running");
        check(!w.relaunchPlayer().empty()&&w.playerWanted(),"relaunch_fail: relaunch retries the same request (and fails again)");
        MirrorWriter none;check(!none.playerWanted(),"no DF64_UNITY_PLAYER: nothing wanted");}
    // L3-14: forgetLifeState.
    clearLifeStates();reportLifeState(77,3);reportLifeState(78,1);forgetLifeState(77);
    {std::unordered_map<uint64_t,uint32_t> m;lifeStates(m);check(m.size()==1&&m.count(78)&&!m.count(77),"forgetLifeState drops one id");}clearLifeStates();
    // W4-A: dungeon pages are client scenes by default.
    check(clientScenePage("n23_dungeon1.lvl",kDefaultClientScenes)&&clientScenePage("Level\\A07_Dungeon1.lvl",kDefaultClientScenes)&&clientScenePage("zz_charcreator.lvl",kDefaultClientScenes),"default client scenes: creator + dungeons");
    check(!clientScenePage("n23.lvl",kDefaultClientScenes)&&!clientScenePage("a07.lvl",kDefaultClientScenes),"surface tiles are not client scenes");
    // L3-18 / L3-07 names.
    const std::wstring pid=std::to_wstring(GetCurrentProcessId());
    check(mirrorUiBlockName()==std::wstring(kUiBlockName)+L"_"+pid,"CPU UI block name carries the pid");
    check(mirrorUiTextureName(0)==std::wstring(kUiTexturePrefix)+pid&&mirrorUiTextureName(3)==std::wstring(kUiTexturePrefix)+pid+L"_g3","shared UI texture names per generation (gen 0 = v1.2 name)");
    check(asciiName(mirrorUiTextureName(4000000000u)+L"_1").size()<64,"generation names fit uiName");
    // L3-07: a new uiGeneration reaches the header.
    {MirrorWriter w;const auto name=testName()+L"_gen";w.open(name.c_str());MirrorWriter::UiInfo ui;ui.mode=ui_mode::sharedTexture;ui.width=8;ui.height=8;ui.name="a";ui.textureCount=2;w.setUi(ui);
        Frame f=sampleFrame();w.publish(f);MirrorReader r;r.open(name.c_str());Snapshot s;check(r.read(s)&&s.header.uiGeneration==0,"uiGeneration 0");
        ui.generation=1;ui.name="b";w.setUi(ui);w.publishFlags(header_flags::inWorld);check(r.read(s)&&s.header.uiGeneration==1&&std::string(s.header.uiName)=="b","renewed UI: generation 1 + new name in the next header");}
    // L3-16: a slot left odd (interrupted publish) is repaired on its next use, the parity stays right.
    {MirrorWriter w;const auto name=testName()+L"_parity";w.open(name.c_str());MirrorReader r;r.open(name.c_str());Snapshot s;Frame f=sampleFrame();
        InterlockedIncrement64(reinterpret_cast<volatile LONG64*>(w.data()+kSlotSeqOffset+kSlotSeqStride));   // slot 1 odd
        InterlockedIncrement64(reinterpret_cast<volatile LONG64*>(w.data()+kSlotSeqOffset));                  // slot 0 odd
        bool all=true;for(int i=0;i<6;++i){f.frameIndex=100+i;w.publish(f);all=all&&r.read(s)&&s.header.frameIndex==uint64_t(100+i)&&!(s.header.slotSeq&1);}
        check(all,"odd slots repaired: every frame readable");}
    // L3-09: folded attachment keeps partOfParent only when one of its parts was written (sorted lookup).
    {MirrorWriter w;const auto name=testName()+L"_fold";w.open(name.c_str());MirrorReader r;r.open(name.c_str());Snapshot s;Frame f=sampleFrame();
        f.parts.clear();f.actorExtras.clear();f.partExtras.clear();
        while(f.actors.size()<4)f.actors.push_back(f.actors[0]);
        f.actors[0].actorId=500;f.actors[1].actorId=501;f.actors[2].actorId=502;f.actors[3].actorId=503;
        for(auto& a:f.actors){a.boneCount=0;a.reserved=0;}f.boneFirst.assign(f.actors.size(),0);
        f.actors[1].reserved=actor_reserved::partOfParent;f.actors[2].reserved=actor_reserved::partOfParent;
        Part p{};p.actorIndex=0;p.sourceObjectId=502;f.parts.push_back(p);p.sourceObjectId=0;f.parts.push_back(p);
        w.publish(f);check(r.read(s)&&s.actors.size()==4&&!(s.actors[1].reserved&actor_reserved::partOfParent)&&(s.actors[2].reserved&actor_reserved::partOfParent),"partOfParent kept only when carried");}
    // L3-18: an idle (minimised) client in another process is busy; once it is gone (mapping still held by a reader) it is free.
    {const auto name=testName()+L"_idle";uint32_t child=0;HANDLE h=w3fStart(L"--idle-writer "+name,&child);check(h!=nullptr,"start idle writer");
        if(h){MirrorReader r;bool up=false;Snapshot s;for(int i=0;i<1000&&!up;++i){if(r.open(name.c_str())&&r.read(s)&&s.header.writerProcessId==child)up=true;else Sleep(10);}
            check(up,"idle writer published once");
            check(MirrorWriter::mappingBusy(name.c_str()),"a live client whose seq stands still (minimised) is busy");
            TerminateProcess(h,0);WaitForSingleObject(h,10000);CloseHandle(h);
            check(!MirrorWriter::mappingBusy(name.c_str()),"its mapping (held by a reader) is free once the writer died");}}
}
// T7 / keyed_abandon: the holder of a shared UI texture's keyed mutex dies inside its copy -> the client's next AcquireSync
// returns WAIT_ABANDONED (the client now recreates instead of reading it as busy forever); a renewed texture works.
void keyedAbandon(){
    Microsoft::WRL::ComPtr<ID3D11Device> device;Microsoft::WRL::ComPtr<ID3D11DeviceContext> context;
    if(FAILED(D3D11CreateDevice(nullptr,D3D_DRIVER_TYPE_HARDWARE,nullptr,0,nullptr,0,D3D11_SDK_VERSION,&device,nullptr,&context))){std::printf("note: no D3D11 hardware device, keyed-mutex abandon test skipped\n");return;}
    const auto make=[&](const std::wstring& name,Microsoft::WRL::ComPtr<ID3D11Texture2D>& t,Microsoft::WRL::ComPtr<IDXGIKeyedMutex>& m,HANDLE& handle){
        D3D11_TEXTURE2D_DESC d{};d.Width=16;d.Height=16;d.MipLevels=1;d.ArraySize=1;d.Format=DXGI_FORMAT_B8G8R8A8_UNORM;d.SampleDesc.Count=1;d.Usage=D3D11_USAGE_DEFAULT;
        d.BindFlags=D3D11_BIND_RENDER_TARGET|D3D11_BIND_SHADER_RESOURCE;d.MiscFlags=D3D11_RESOURCE_MISC_SHARED_NTHANDLE|D3D11_RESOURCE_MISC_SHARED_KEYEDMUTEX;
        Microsoft::WRL::ComPtr<IDXGIResource1> r;
        return SUCCEEDED(device->CreateTexture2D(&d,nullptr,&t))&&SUCCEEDED(t.As(&r))&&SUCCEEDED(r->CreateSharedHandle(nullptr,DXGI_SHARED_RESOURCE_READ|DXGI_SHARED_RESOURCE_WRITE,name.c_str(),&handle))&&SUCCEEDED(t.As(&m));};
    const std::wstring name=L"Local\\DF64UnityMirrorUITex_test_"+std::to_wstring(GetCurrentProcessId());
    Microsoft::WRL::ComPtr<ID3D11Texture2D> t;Microsoft::WRL::ComPtr<IDXGIKeyedMutex> m;HANDLE handle=nullptr;
    if(!make(name,t,m,handle)){check(false,"abandon: shared texture");return;}
    HANDLE h=w3fStart(L"--abandon "+name);check(h!=nullptr,"abandon: start holder");
    if(h){WaitForSingleObject(h,30000);DWORD code=0;GetExitCodeProcess(h,&code);CloseHandle(h);check(code==9,"abandon: holder acquired and died holding the mutex");
        const HRESULT hr=m->AcquireSync(0,0);std::printf("keyed_abandon: client AcquireSync after the holder died = 0x%08lx\n",static_cast<unsigned long>(hr));
        check(hr==static_cast<HRESULT>(WAIT_ABANDONED),"abandon: the client's AcquireSync returns WAIT_ABANDONED (not busy)");
        if(hr==S_OK)m->ReleaseSync(0);}
    // Recreate under the next generation name: a fresh mutex is acquirable at once.
    m.Reset();t.Reset();if(handle)CloseHandle(handle);handle=nullptr;
    if(make(name+L"_g1",t,m,handle)){const HRESULT hr=m->AcquireSync(0,0);check(hr==S_OK,"abandon: renewed texture acquires S_OK");if(hr==S_OK)m->ReleaseSync(0);}else check(false,"abandon: renewed texture");
    if(handle)CloseHandle(handle);
}
// Fake Unity player (this exe started by launchPlayer: "-parentHWND <hwnd> delayed -screen-width W -screen-height H"):
// an INVISIBLE child window of <hwnd> (when non-zero), a message loop, exits after 30 s (or when its parent is gone).
int fakePlayer(int argc,char** argv){
    HWND parent=nullptr;for(int i=1;i+1<argc;++i)if(std::string(argv[i])=="-parentHWND")parent=reinterpret_cast<HWND>(static_cast<uintptr_t>(std::strtoull(argv[i+1],nullptr,10)));
    HWND child=nullptr;if(parent)child=CreateWindowExW(0,L"STATIC",L"fake unity",WS_CHILD,0,0,10,10,parent,nullptr,GetModuleHandleW(nullptr),nullptr);   // no WS_VISIBLE
    const ULONGLONG until=GetTickCount64()+30000;
    while(GetTickCount64()<until){MSG msg;while(PeekMessageW(&msg,nullptr,0,0,PM_REMOVE)){TranslateMessage(&msg);DispatchMessageW(&msg);}
        if(parent&&!IsWindow(parent))break;Sleep(10);}
    if(child)DestroyWindow(child);return 0;
}
// --crash-host <pidfile>: launches a fake player under the writer's kill-on-close job, writes its pid, then dies without
// any cleanup (TerminateProcess on itself = a crashed client).
int crashHost(const char* pidFile){
    MirrorWriter w;const auto e=w.launchPlayer(selfExe(),0,64,64);if(!e.empty()){std::printf("crash host: launch failed: %s\n",e.c_str());return 2;}
    {std::ofstream out(pidFile);out<<w.playerProcessId();}
    TerminateProcess(GetCurrentProcess(),3);return 3;
}
bool processGone(uint32_t pid,DWORD waitMs){HANDLE h=OpenProcess(SYNCHRONIZE,FALSE,pid);if(!h)return true;const bool gone=WaitForSingleObject(h,waitMs)==WAIT_OBJECT_0;CloseHandle(h);return gone;}
void playerProcess(){
    // A hidden host window (never shown) stands in for the game window.
    HWND host=CreateWindowExW(0,L"STATIC",L"host",WS_POPUP,0,0,320,200,nullptr,nullptr,GetModuleHandleW(nullptr),nullptr);
    check(host&&!IsWindowVisible(host),"hidden host window");const uint64_t hh=reinterpret_cast<uint64_t>(host);
    check(!MirrorWriter::hasForeignChild(hh)&&MirrorWriter::setForeignChildrenVisible(hh,false)==0,"no foreign child yet");
    MirrorWriter w;check(!w.playerLaunched()&&!w.playerRunning()&&w.playerProcessId()==0&&!w.relaunchPlayer().empty(),"nothing launched");
    check(w.launchPlayer(selfExe(),hh,320,200).empty()&&w.playerRunning()&&w.playerProcessId()!=0&&w.playerExitCode()==STILL_ACTIVE,"fake player launched");
    bool child=false;for(int i=0;i<200&&!child;++i){Sleep(10);child=MirrorWriter::hasForeignChild(hh);}
    check(child,"fake player's child window found (other process)");
    HWND c=FindWindowExW(host,nullptr,L"STATIC",nullptr);
    check(MirrorWriter::setForeignChildrenVisible(hh,true)==1,"show: one foreign child");
    bool vis=false;for(int i=0;i<200&&!vis;++i){Sleep(10);vis=c&&(GetWindowLongW(c,GWL_STYLE)&WS_VISIBLE)!=0;}check(vis,"child WS_VISIBLE set (async)");
    check(MirrorWriter::setForeignChildrenVisible(hh,false)==1,"hide: one foreign child");
    bool hid=false;for(int i=0;i<200&&!hid;++i){Sleep(10);hid=c&&(GetWindowLongW(c,GWL_STYLE)&WS_VISIBLE)==0;}check(hid,"child hidden again (async)");
    MirrorWriter::setForeignChildrenVisible(hh,true);vis=false;for(int i=0;i<200&&!vis;++i){Sleep(10);vis=(GetWindowLongW(c,GWL_STYLE)&WS_VISIBLE)!=0;}check(vis,"shown again after a hide");
    MirrorWriter::setForeignChildrenVisible(hh,false);hid=false;for(int i=0;i<200&&!hid;++i){Sleep(10);hid=(GetWindowLongW(c,GWL_STYLE)&WS_VISIBLE)==0;}check(hid,"hidden again");
    w.syncChildWindows(hh);bool sized=false;for(int i=0;i<200&&!sized;++i){Sleep(10);RECT r{};sized=c&&GetWindowRect(c,&r)&&r.right-r.left==320&&r.bottom-r.top==200;}
    check(sized,"syncChildWindows sizes the foreign child to the client rect");
    // The player crashes: the watchdog sees it, relaunches it with the last arguments.
    const uint32_t pid=w.playerProcessId();HANDLE ph=OpenProcess(PROCESS_TERMINATE|SYNCHRONIZE,FALSE,pid);check(ph!=nullptr,"open fake player");
    if(ph){TerminateProcess(ph,7);WaitForSingleObject(ph,5000);CloseHandle(ph);}
    check(!w.playerRunning()&&w.playerExitCode()==7&&w.playerLaunched(),"player exit seen (code 7)");
    PlayerWatch watch;watch.delayMs=0;bool again=false;for(int i=0;i<3&&!again;++i)again=watch.tick(w.playerRunning(),GetTickCount64());
    check(again&&w.relaunchPlayer().empty()&&w.playerRunning()&&w.playerProcessId()!=pid,"relaunched with a new process");
    const uint32_t pid2=w.playerProcessId();w.stopPlayer();check(!w.playerRunning()&&processGone(pid2,3000),"stopPlayer ends it");
    // A crashed client: its kill-on-close job ends the player.
    char tmp[MAX_PATH]{};GetTempPathA(MAX_PATH,tmp);const std::string pidFile=std::string(tmp)+"df64_mirror_crash_"+std::to_string(GetCurrentProcessId())+".txt";
    std::wstring cmd=L"\""+selfExe()+L"\" --crash-host \""+std::wstring(pidFile.begin(),pidFile.end())+L"\"";std::vector<wchar_t> line(cmd.begin(),cmd.end());line.push_back(0);
    STARTUPINFOW si{};si.cb=sizeof si;PROCESS_INFORMATION pi{};
    if(CreateProcessW(nullptr,line.data(),nullptr,nullptr,FALSE,0,nullptr,nullptr,&si,&pi)){WaitForSingleObject(pi.hProcess,60000);   // generous: a fresh binary may be held by an AV scan on its first start
        DWORD code=0;GetExitCodeProcess(pi.hProcess,&code);CloseHandle(pi.hThread);CloseHandle(pi.hProcess);
        uint32_t crashed=0;{std::ifstream in(pidFile);in>>crashed;}DeleteFileA(pidFile.c_str());
        if(code!=3||!crashed)std::printf("crash host: exit code %lu, player pid %u\n",code,crashed);check(code==3&&crashed!=0,"crash host launched a player and died");check(crashed&&processGone(crashed,15000),"the crashed client's player exited with it (kill-on-close job)");}
    else check(false,"start crash host");
    DestroyWindow(host);
}
}
// --serve <seconds>: fake client for reader smoke tests - publishes the sample frame + the v1.1 serve parts (camera orbiting, actor 0 walking,
// frameIndex counting) to the real Local\DF64UnityMirror_v1 at ~60 Hz, then a shuttingDown frame.
// v1.1 serve parts: actor 0 (hum_m) wears hair (xml/waw/hum_m_hair_01.xml on hum_fHead, AttachPoint_Hair), banded armour
// (hum_m_torso02.sfam swap + k1_hum_m_* textures, r_Armor Banded *) and a one-handed sword in the right palm (AttachPoint_Weapon),
// exactly as the client folds attached objects into their parent: local = YawPitchRoll(attach rotation) at
// translation/0.0254, scale 1/0.0254 (relative to the bone transform, which carries the 0.0254 container scale).
// Bone indices = the hum_m skeleton (hum_fHead 37, hum_fRArmPalm 28).
std::array<float,4> yawPitchRoll(float rx,float ry,float rz){   // VisualSystem attach offset law (D3DXQuaternionRotationYawPitchRoll)
    const float x=rx*.5f,y=ry*.5f,z=rz*.5f;const float sx=std::sin(x),cx=std::cos(x),sy=std::sin(y),cy=std::cos(y),sz=std::sin(z),cz=std::cos(z);
    return normalizedQuat({cy*sx*cz+sy*cx*sz,sy*cx*cz-cy*sx*sz,cy*cx*sz-sy*sx*cz,cy*cx*cz+sy*sx*sz});
}
void serveParts(Frame& f){
    f.parts.clear();const float in=1/.0254f;
    const auto body=[&](const char* mesh,uint32_t index,const char* texture){Part p{};p.actorIndex=0;p.flags=part_flags::visible|part_flags::skinned;p.attachBone=-1;p.partIndex=index;
        p.localRotation[3]=1;p.localScale[0]=p.localScale[1]=p.localScale[2]=1;p.materialCount=1;setFixedString(p.meshName,mesh);if(texture)addPartTexture(p,0,texture);setFixedString(p.shaderName,"shaderanim.xml");f.parts.push_back(p);};
    body("mesh/sfa/hum_m_head.sfam",0,"dds\\a1_hum_m_head.dds");body("mesh/sfa/hum_m_torso02.sfam",1,"dds/k1_hum_m_torso.dds");
    body("mesh/sfa/hum_m_arms.sfam",2,"dds\\k1_hum_m_arm.dds");body("mesh/sfa/hum_m_legs.sfam",3,"dds\\k1_hum_m_leg.dds");
    const auto attached=[&](uint64_t source,int32_t bone,std::array<float,3> t,std::array<float,3> r,const char* mesh,const char* texture,const char* shader){
        Part p{};p.actorIndex=0;p.sourceObjectId=source;p.flags=part_flags::visible|part_flags::attachedObject|part_flags::boneAttached;p.attachBone=bone;
        Trs l;l.position={t[0]*in,t[1]*in,t[2]*in};l.rotation=yawPitchRoll(r[0],r[1],r[2]);l.scale={in,in,in};setPartLocal(p,l);p.materialCount=1;
        setFixedString(p.meshName,mesh);addPartTexture(p,0,texture);setFixedString(p.shaderName,shader);f.parts.push_back(p);};
    attached(3001,37,{0,0,0},{-.0123242f,3.14158f,.00306207f},"mesh/hum_m_hair_01.sfm","dds\\hum_m_hair_02.dds","shaderhair.xml");
    attached(3002,28,{.00155014f,.0564845f,-.0304525f},{.0676625f,1.66724f,-1.70996f},"mesh/waw_sword001.sfm","sword_1h_01a.psd","shaderdefault.xml");
    // The attached objects stay in the actor table (kind 6, reserved bit1 = drawn through the parent's parts).
    for(const auto& [id,def]:{std::pair<uint64_t,const char*>{3001,"xml/waw/hum_m_hair_01.xml"},{3002,"xml/waw/waw_sword001.xml"}}){
        Actor a{};a.actorId=id;a.kind=actor_kind::item;a.flags=actor_flags::visible;a.rotation[3]=1;a.scale[0]=a.scale[1]=a.scale[2]=1;a.reserved=actor_reserved::partOfParent;setModelName(a,def);
        f.boneFirst.push_back(static_cast<uint32_t>(f.bones.size()));f.actors.push_back(a);}
}
// v1.5 serve fields: actor extras (spawn serials, shadow flags, water state), part extras (a 50 % faded hair = invisibility
// fade, a red-dyed torso material, the sword's shadow off), local character id; --v15: a ship hull (kind 5) and a horse (kind 4)
// the local player rides (localMountId, mountId), 6 m beside actor 0.
bool gServeDead=false;   // round 2 --dead: actor 1 is dead (lifeState 3), actor 2 downed
void serveV15(Frame& f,bool v15){
    if(v15){Actor ship{};ship.actorId=4001;ship.kind=actor_kind::ship;ship.flags=actor_flags::visible;ship.rotation[3]=1;ship.scale[0]=ship.scale[1]=ship.scale[2]=1;
        for(int k=0;k<3;++k)ship.position[k]=f.actors[0].position[k];ship.position[2]+=12;setModelName(ship,"xml/prop/all/boats_playercontrolled/all_boat_playercontrolled_01.xml");
        f.boneFirst.push_back(static_cast<uint32_t>(f.bones.size()));f.actors.push_back(ship);
        Actor horse{};horse.actorId=4002;horse.kind=actor_kind::mount;horse.flags=actor_flags::visible;horse.rotation[3]=1;horse.scale[0]=horse.scale[1]=horse.scale[2]=.0254f;
        for(int k=0;k<3;++k)horse.position[k]=f.actors[0].position[k];horse.position[0]+=6;setModelName(horse,"xml/animations/horse_01.xml");
        f.boneFirst.push_back(static_cast<uint32_t>(f.bones.size()));f.actors.push_back(horse);f.localMountId=4002;}
    f.localCharacterId=f.actors[0].actorId;
    f.actorExtras.assign(f.actors.size(),ActorExtra{});
    for(size_t i=0;i<f.actors.size();++i){auto& x=f.actorExtras[i];x.actorId=f.actors[i].actorId;x.spawnSerial=static_cast<uint32_t>(i+1);x.flags=actor_extra_flags::castsShadow;x.waterState=-1;
        if(f.actors[i].reserved&actor_reserved::partOfParent)x.attachParentId=f.actors[0].actorId;}
    if(v15)f.actorExtras[0].mountId=4002;
    for(auto& x:f.actorExtras)x.lifeState=life_state::alive;
    if(gServeDead&&f.actors.size()>2){f.actorExtras[1].lifeState=life_state::dead;f.actorExtras[1].flags|=actor_extra_flags::dead;f.actors[1].flags|=actor_flags::dead;
        f.actorExtras[2].lifeState=life_state::downed;f.actorExtras[2].flags|=actor_extra_flags::downed;}
    f.partExtras.assign(f.parts.size(),PartExtra{});
    for(size_t k=0;k<f.parts.size();++k){auto& x=f.partExtras[k];x.flags=part_extra_flags::castsShadow;x.objectDiffuse[0]=x.objectDiffuse[1]=x.objectDiffuse[2]=x.objectDiffuse[3]=1;
        x.materialStateCount=1;for(int c=0;c<4;++c)x.materials[0].diffuse[c]=1;
        const std::string mesh=f.parts[k].meshName;
        if(mesh.find("hair")!=std::string::npos){x.objectDiffuse[3]=.5f;x.flags|=part_extra_flags::materialState;}   // fade / invisibility
        if(mesh.find("torso")!=std::string::npos){x.materials[0].diffuse[1]=x.materials[0].diffuse[2]=.3f;x.flags|=part_extra_flags::materialState;}   // dye
        if(mesh.find("sword")!=std::string::npos)x.flags&=~part_extra_flags::castsShadow;}
}
// v1.2 serve UI (--ui shared|cpu): a test HUD drawn on the CPU, premultiplied BGRA top-down like the client's UI target:
// opaque health/mana/stamina bars top-left, a 50 % black chat box with GDI text bottom-left, a hotbar of 60 % grey slots
// bottom-right, a white crosshair, a yellow title top-right with a counter; everything else fully transparent.
struct UiCanvas {
    uint32_t w,h;std::vector<uint8_t> px;
    UiCanvas(uint32_t width,uint32_t height):w(width),h(height),px(size_t(width)*height*4,0){}
    // premultiplied "over"; bgr = 0x00RRGGBB, gamma-space colour
    void over(int x,int y,uint32_t rgb,float a){
        if(x<0||y<0||x>=int(w)||y>=int(h)||a<=0)return;uint8_t* p=&px[(size_t(y)*w+x)*4];
        const float c[3]={float(rgb&255),float((rgb>>8)&255),float((rgb>>16)&255)};   // B,G,R bytes
        for(int k=0;k<3;++k)p[k]=static_cast<uint8_t>(std::lround(c[k]*a+p[k]*(1-a)));
        p[3]=static_cast<uint8_t>(std::lround(255*a+p[3]*(1-a)));}
    void rect(int x,int y,int rw,int rh,uint32_t rgb,float a){for(int j=0;j<rh;++j)for(int i=0;i<rw;++i)over(x+i,y+j,rgb,a);}
    void frame(int x,int y,int rw,int rh,uint32_t rgb,float a){rect(x,y,rw,2,rgb,a);rect(x,y+rh-2,rw,2,rgb,a);rect(x,y+2,2,rh-4,rgb,a);rect(x+rw-2,y+2,2,rh-4,rgb,a);}
    // GDI text: rendered white on black into a DIB, its green channel = coverage.
    void text(int x,int y,int height,const wchar_t* s,uint32_t rgb,bool bold=false){
        HDC dc=CreateCompatibleDC(nullptr);BITMAPINFO bi{};bi.bmiHeader.biSize=sizeof bi.bmiHeader;bi.bmiHeader.biWidth=int(w);bi.bmiHeader.biHeight=-int(h);bi.bmiHeader.biPlanes=1;bi.bmiHeader.biBitCount=32;
        void* bits=nullptr;HBITMAP bmp=CreateDIBSection(dc,&bi,DIB_RGB_COLORS,&bits,nullptr,0);auto* old=SelectObject(dc,bmp);
        HFONT font=CreateFontW(-height,0,0,0,bold?FW_BOLD:FW_NORMAL,0,0,0,DEFAULT_CHARSET,0,0,ANTIALIASED_QUALITY,0,L"Segoe UI");auto* oldFont=SelectObject(dc,font);
        SetBkMode(dc,TRANSPARENT);SetTextColor(dc,RGB(255,255,255));TextOutW(dc,x,y,s,int(wcslen(s)));GdiFlush();
        const auto* g=static_cast<const uint8_t*>(bits);
        for(uint32_t j=0;j<h;++j)for(uint32_t i=0;i<w;++i){const uint8_t c=g[(size_t(j)*w+i)*4+1];if(c)over(int(i),int(j),rgb,c/255.f);}
        SelectObject(dc,oldFont);DeleteObject(font);SelectObject(dc,old);DeleteObject(bmp);DeleteDC(dc);}
};
std::vector<uint8_t> testUi(uint32_t w,uint32_t h,uint64_t counter){
    UiCanvas c(w,h);
    const uint32_t red=0xd02020,blue=0x2060d0,green=0x40b030,white=0xffffff,yellow=0xffe030,grey=0x505050;   // 0xRRGGBB
    const uint32_t colours[3]={red,blue,green};const float fill[3]={.82f,.55f,.95f};
    for(int i=0;i<3;++i){const int y=20+i*26;c.rect(20,y,304,20,0x000000,.6f);c.rect(22,y+2,int(300*fill[i]),16,colours[i],1);c.frame(20,y,304,20,0xa0a0a0,1);}
    c.text(332,18,16,L"Health 820 / 1000",white);c.text(332,44,16,L"Mana 550 / 1000",white);c.text(332,70,16,L"Stamina 950 / 1000",white);
    const int chatY=int(h)-190;c.rect(20,chatY,440,170,0x000000,.5f);c.frame(20,chatY,440,170,0x808080,.8f);
    const wchar_t* lines[]={L"[Clan] the owner: UI overlay test - mirror-only mode",L"[Area] Guard: the world behind this box is Unity",L"[System] premultiplied alpha, 50 % black box",
        L"[Clan] the owner: bars, crosshair, slot frames opaque",L"[Help] everything else is fully transparent"};
    for(int i=0;i<5;++i)c.text(30,chatY+10+i*30,18,lines[i],i==2?yellow:white);
    const int slots=8,size=52,gap=6,hx=int(w)-20-slots*(size+gap),hy=int(h)-20-size;
    for(int i=0;i<slots;++i){const int x=hx+i*(size+gap);c.rect(x,hy,size,size,grey,.6f);c.frame(x,hy,size,size,0xc0c0c0,1);wchar_t n[4];swprintf_s(n,L"%d",i+1);c.text(x+5,hy+2,16,n,white,true);}
    const int cx=int(w)/2,cy=int(h)/2;c.rect(cx-12,cy-1,24,2,white,1);c.rect(cx-1,cy-12,2,24,white,1);
    wchar_t title[96];swprintf_s(title,L"DFMirror UI overlay test  #%llu",static_cast<unsigned long long>(counter));c.text(int(w)-470,16,28,title,yellow,true);
    return c.px;
}
// Shared-texture writer for --serve --ui shared: the client's own law (BGRA8, SHARED_NTHANDLE + KEYEDMUTEX, named handle,
// AcquireSync(0) / CopyResource / ReleaseSync(0)).
struct SharedUi {
    Microsoft::WRL::ComPtr<ID3D11Device> device;Microsoft::WRL::ComPtr<ID3D11DeviceContext> context;Microsoft::WRL::ComPtr<ID3D11Texture2D> local,shared;
    Microsoft::WRL::ComPtr<IDXGIKeyedMutex> mutex,mutex1;Microsoft::WRL::ComPtr<ID3D11Texture2D> shared1;HANDLE handle=nullptr,handle1=nullptr;std::string name;uint32_t w=0,h=0,textures=1;
    ~SharedUi(){if(handle)CloseHandle(handle);if(handle1)CloseHandle(handle1);}
    std::string create(uint32_t width,uint32_t height){
        w=width;h=height;
        if(FAILED(D3D11CreateDevice(nullptr,D3D_DRIVER_TYPE_HARDWARE,nullptr,D3D11_CREATE_DEVICE_BGRA_SUPPORT,nullptr,0,D3D11_SDK_VERSION,&device,nullptr,&context)))return "D3D11CreateDevice failed";
        D3D11_TEXTURE2D_DESC d{};d.Width=w;d.Height=h;d.MipLevels=1;d.ArraySize=1;d.Format=DXGI_FORMAT_B8G8R8A8_UNORM;d.SampleDesc.Count=1;d.Usage=D3D11_USAGE_DEFAULT;
        d.BindFlags=D3D11_BIND_RENDER_TARGET|D3D11_BIND_SHADER_RESOURCE;if(FAILED(device->CreateTexture2D(&d,nullptr,&local)))return "local texture failed";
        d.MiscFlags=D3D11_RESOURCE_MISC_SHARED_NTHANDLE|D3D11_RESOURCE_MISC_SHARED_KEYEDMUTEX;if(FAILED(device->CreateTexture2D(&d,nullptr,&shared)))return "shared texture failed";
        Microsoft::WRL::ComPtr<IDXGIResource1> resource;if(FAILED(shared.As(&resource))||FAILED(shared.As(&mutex)))return "IDXGIResource1 / IDXGIKeyedMutex missing";
        const std::wstring n=std::wstring(kUiTexturePrefix)+std::to_wstring(GetCurrentProcessId());
        if(FAILED(resource->CreateSharedHandle(nullptr,DXGI_SHARED_RESOURCE_READ|DXGI_SHARED_RESOURCE_WRITE,n.c_str(),&handle)))return "CreateSharedHandle failed";
        name=asciiName(n);
        // v1.5: the second texture "<name>_1" (image n -> texture n % 2), as the client.
        if(SUCCEEDED(device->CreateTexture2D(&d,nullptr,&shared1))){Microsoft::WRL::ComPtr<IDXGIResource1> r1;
            if(SUCCEEDED(shared1.As(&r1))&&SUCCEEDED(shared1.As(&mutex1))&&SUCCEEDED(r1->CreateSharedHandle(nullptr,DXGI_SHARED_RESOURCE_READ|DXGI_SHARED_RESOURCE_WRITE,(n+L"_1").c_str(),&handle1)))textures=2;}
        return "";}
    // The client's v1.5 law: 0 ms acquire on the target texture, a busy texture skips the image.
    bool upload(const std::vector<uint8_t>& px,uint32_t texture){
        context->UpdateSubresource(local.Get(),0,nullptr,px.data(),w*4,0);
        auto* m=texture==1&&textures>1?mutex1.Get():mutex.Get();auto* t=texture==1&&textures>1?shared1.Get():shared.Get();
        if(m->AcquireSync(0,0)!=S_OK)return false;
        context->CopyResource(t,local.Get());m->ReleaseSync(0);context->Flush();return true;}
};
// --serve <seconds> [--ui shared|cpu] [--origin x y z] [--effects] [--time t] [--name mapping|pid] [--v15]: --name writes a
// private mapping (pid = Local\DF64UnityMirror_v1_<pid>; tests must never fake the live name); --v15 adds a ship, a mount with
// the local player riding it and an oscillating water surface. v1.5 actor / part extras are always written.
// --effects (v1.3) publishes sampleEffects 3.5 m in
// front of the origin (a 48-particle fire emitter, an additive glow, an explosion sprite, two point lights, a tracer arc, a
// blood decal); --time freezes the effect clock and the camera orbit at t (deterministic captures). origin moves the camera orbit (radius 9 m, 3.5 m above, looking at the
// origin) and the actors there (the Unity UI test passes a point of the S18 scene). Without --origin: the v1.1 behaviour.
int serve(double seconds,const std::string& uiMode,const std::array<double,3>* origin,bool withEffects,double fixedTime,const std::wstring& mapping,bool v15){
    MirrorWriter w;const auto err=w.open(mapping.c_str());if(!w.isOpen()){std::printf("open failed: %s\n",err.c_str());return 1;}
    std::printf("serving %ls (%u slot(s))\n",mapping.c_str(),w.slotCount());w.setPublishHz(60);
    auto f=sampleFrame();serveParts(f);f.flags=header_flags::inWorld;   // third person: the dressed local player is drawn
    serveV15(f,v15);   // v1.5 extras / header fields (always); --v15: + a ship (kind 5) and a mount
    if(origin){for(auto& a:f.actors)for(int k=0;k<3;++k)a.position[k]=(*origin)[k];f.actors[1].position[0]+=2;f.actors[2].position[0]-=2;}
    const uint32_t W=1280,H=720;
    SharedUi shared;MirrorWriter::UiInfo ui;ui.width=W;ui.height=H;ui.pitch=W*4;ui.flags=ui_flags::mirrorOnly;
    if(uiMode=="shared"){const auto e=shared.create(W,H);if(!e.empty()){std::printf("shared UI: %s\n",e.c_str());return 1;}ui.mode=ui_mode::sharedTexture;ui.flags|=ui_flags::keyedMutex;ui.name=shared.name;ui.textureCount=shared.textures;}
    else if(uiMode=="cpu"){const auto e=w.openUiBlock(W,H,mirrorUiBlockName().c_str());if(!e.empty()){std::printf("UI block: %s\n",e.c_str());return 1;}ui.mode=ui_mode::cpu;const std::wstring n=mirrorUiBlockName();ui.name=asciiName(n);}
    if(ui.mode){w.setUi(ui);f.viewportWidth=W;f.viewportHeight=H;std::printf("serving UI mode %u (%s) %ux%u\n",ui.mode,ui.name.c_str(),W,H);}
    const auto start=GetTickCount64();uint64_t n=0,uiCounter=0,uiPublished=0;double nextUi=0;
    for(;;){const double t=(GetTickCount64()-start)/1000.0;if(t>=seconds)break;
        f.frameIndex=++n;f.gameTimeSeconds=t;f.playerPosition={t,0,0};
        if(origin){const auto& o=*origin;const double a=fixedTime>=0?.05*fixedTime:.05*t,dx=9*std::cos(a),dz=9*std::sin(a),dy=3.5;f.cameraPosition={o[0]+dx,o[1]+1+dy,o[2]+dz};f.playerPosition={o[0],o[1],o[2]};
            const float yaw=static_cast<float>(std::atan2(-dx,-dz)),pitch=static_cast<float>(std::atan2(dy,std::sqrt(dx*dx+dz*dz)));   // Unity Euler(pitch, yaw, 0)
            const float sy=std::sin(yaw/2),cy=std::cos(yaw/2),sp=std::sin(pitch/2),cp=std::cos(pitch/2);f.cameraRotation={cy*sp,sy*cp,-sy*sp,cy*cp};
            f.verticalFovDegrees=60;f.nearPlane=.5f;f.farPlane=3000;f.sunDirection={-.4f,-.8f,.45f};f.timeOfDayHours=11;f.rainIntensity=0;f.stormIntensity=0;f.cloudCover=-1;
            f.fogStart=200;f.fogEnd=2500;f.fogColor={.62f,.7f,.8f};f.sunColor={1,.95f,.85f};f.ambientColor={.45f,.5f,.6f};}
        else{f.cameraPosition={100+10*std::cos(t),60,-2000+10*std::sin(t)};f.actors[0].position[0]=t;}
        if(withEffects){const std::array<double,3> at=origin?*origin:std::array<double,3>{100,50,-2000};f.effects=sampleEffects({at[0]+.5,at[1],at[2]+3.5},static_cast<float>(fixedTime>=0?fixedTime:t));}   // v1.3
        if(v15){f.waterSurfaceY=static_cast<float>(f.cameraPosition[1]+std::sin(t)*4);f.waterFlags=water_flags::surfaceFound|(f.cameraPosition[1]<f.waterSurfaceY?water_flags::cameraUnderwater:0u);}
        w.syncChildWindows(0);w.publish(f);
        if(ui.mode&&t>=nextUi){nextUi=t+.5;const auto px=testUi(W,H,++uiCounter);
            const bool ok=ui.mode==ui_mode::sharedTexture?shared.upload(px,w.nextUiTexture()):true;
            if(ok){w.publishUi(ui.mode==ui_mode::cpu?px.data():nullptr);++uiPublished;}}
        Sleep(16);}
    w.publishFlags(header_flags::shuttingDown);std::printf("served %llu frames, %llu UI images\n",n,uiPublished);return 0;
}
int main(int argc,char** argv){
    for(int i=1;i<argc;++i)if(std::string(argv[i])=="-parentHWND")return fakePlayer(argc,argv);   // round 2: launched as a fake Unity player
    if(argc>=3&&std::string(argv[1])=="--crash-host")return crashHost(argv[2]);
    if(argc>=3&&std::string(argv[1])=="--idle-writer")return idleWriter(argv[2]);   // W3-F
    if(argc>=3&&std::string(argv[1])=="--abandon")return abandonHolder(argv[2]);
    if(argc>=3&&std::string(argv[1])=="--serve"){std::string ui="none";std::array<double,3> origin{};bool hasOrigin=false,effects=false,v15=false;double fixed=-1;std::wstring mapping=kMappingName;
        for(int i=3;i<argc;++i){const std::string a=argv[i];if(a=="--ui"&&i+1<argc)ui=argv[++i];else if(a=="--origin"&&i+3<argc){for(int k=0;k<3;++k)origin[k]=std::atof(argv[++i]);hasOrigin=true;}
            else if(a=="--effects")effects=true;else if(a=="--time"&&i+1<argc)fixed=std::atof(argv[++i]);else if(a=="--v15")v15=true;else if(a=="--dead")gServeDead=true;
            else if(a=="--name"&&i+1<argc){const std::string n=argv[++i];mapping=n=="pid"?mirrorPerProcessName():std::wstring(n.begin(),n.end());}}
        return serve(std::atof(argv[2]),ui,hasOrigin?&origin:nullptr,effects,fixed,mapping,v15);}
    try{layout();math();roundTrip();effectsBlock();seqlock();uiOverlay();cameraLayer();headerOnlyFrames();nestedFolding();capacityByDistance();doubleBuffer();doubleBufferStress();extrasRoundTrip();materialShaderTable();kindsAndRider();envParsing();enabledFlag();
        round2Extras();shaderUseRules();lifeReports();playerWatchRules();clientScenes();playerProcess();w3fRules();keyedAbandon();}catch(const std::exception& e){std::printf("FAIL exception %s\n",e.what());++failures;}
    if(failures)std::printf("unity_mirror_tests: %d FAILED\n",failures);else std::printf("unity_mirror_tests: all passed\n");
    return failures?1:0;
}
