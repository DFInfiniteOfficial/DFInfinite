#include "actor_spawn.hpp"
#include "resource_assemble_spawn.hpp"
#include "actor_object_requests.hpp"
#include "spawn_placement.hpp"
#include "actor_animation_state.hpp"
#include "world_transform.hpp"
#include <sstream>
#include "world_prop_pages.hpp"
#include "actor_definitions.hpp"
#include "prop_spatial_index.hpp"
#include "actor_dispatch.hpp"
#include "actor_track.hpp"
#include "static_mesh.hpp"
#include "collision.hpp"
#include "asset_io.hpp"
#include "animation.hpp"
#include "level.hpp"
#include "resource_catalog.hpp"
#include "texture.hpp"
#include "world_bindings.hpp"
#include "material_resolution.hpp"
#include "shader_definitions.hpp"
#include "terrain_materials.hpp"
#include "object_bounds.hpp"
#include "bitmap.hpp"
#include "scene_visibility.hpp"
#include "actor_reference_pose.hpp"
#include "actor_animation.hpp"
#include "scene_environment.hpp"
#include "environment_driver.hpp"
#include "world_level_database.hpp"
#include "physics_sim.hpp"
#include "../visual_dev/src/mesh_swap_rule.hpp"
#include <iostream>
#include <functional>
#include "df64_paths.hpp"

static size_t checks=0;
static void requireAt(int line,bool b) { ++checks; if(!b) throw std::runtime_error("geometry assertion failed at check "+std::to_string(checks)+" (geometry_tests.cpp line "+std::to_string(line)+")"); }
#define require(...) requireAt(__LINE__,static_cast<bool>(__VA_ARGS__))
static void rejects(const std::function<void()>& f) {
    ++checks; try { f(); } catch(const std::runtime_error&) { return; }
    throw std::runtime_error("malformed asset accepted");
}
static void put(df64::Bytes& b,size_t p,uint32_t v) { for(unsigned i=0;i<4;++i) b.at(p+i)=static_cast<uint8_t>(v>>(8*i)); }
// Chunk C physics (PLAYABLE_C_PHYSICS.md). Compile-only under the build-first rule: these cases have NOT been run.
struct NoEngine final : df64::phys::EngineLink {
    bool pose(uint64_t,df64::phys::Fix3&,df64::phys::Q4&)const override{return false;}
    void setPosition(uint64_t,const df64::phys::Fix3&)override{}
};
static void physicsChecks(){
    using namespace df64::phys;
    // 0136a120: free fall from rest for one 0.04 s step.
    Body b;b.force={0.0f,-9.80665f,0.0f};Simulation::integrate(b,0.04f);
    require(b.next[1]==truncF((0.04f*0.04f*0.5f*-9.80665f)*kFix) && std::fabs(b.nextVel[1]+9.80665f*0.04f)<1e-5f);
    // 0136a120: a force opposing the velocity stops it inside the step.
    Body s;s.vel={1.0f,0.0f,0.0f};s.force={-100.0f,0.0f,0.0f};Simulation::integrate(s,0.04f);require(isZero(s.nextVel) && s.next[0]>0);
    // 013d3f10: sliding along flat ground keeps the direction (lifted by eps) and reports success.
    V3 out{};require(constrainDirection({V3{0,1,0}},V3{1,0,0},false,0.005f,out) && out[0]>0.99f && out[1]>0.0f);
    require(!constrainDirection({V3{0,1,0}},V3{0,-1,0},false,0.005f,out));
    // 01401340: sphere r=1 falling 2 m onto a large triangle at y=0 touches at t=0.5 with the up normal.
    const std::array<V3,3> tri{V3{-100,0,-100},V3{0,0,100},V3{100,0,-100}};V3 n{};float d=0;require(planeOf(tri,n,d));
    if(n[1]<0){n=neg(n);d=-d;}
    TriResult r;sweepTriangle(V3{0,2,0},V3{0,-2,0},1.0f,1.0f,tri,n,d,r);require(r.type==2 && std::fabs(r.t-0.5f)<1e-5f && r.normal[1]>0.99f);
    // 0125ebf0: one upward contact grounds the body; a wall alone does not.
    Body g;g.contacts.push_back(Contact{});require(Simulation::grounded(g));g.contacts[0].normal={1,0,0};require(!Simulation::grounded(g));
    // 012e4330: halfway lerp of 16.16 positions.
    require(fixLerp(Fix3{0,0,0},Fix3{65536,0,-65536},0.5f)==(Fix3{32768,0,-32768}));
    // 0133bb20: trunc(1.0 / 0.04) steps, no catch-up jump for a fresh simulation within 25 steps.
    StaticScene scene;NoEngine engine;Simulation sim(scene,engine);require(sim.run(0.5)==12 && sim.stepNumber()==12);
}
int main() {
    try {
        using namespace df64;
        require(ddsTextureRequest("Human_Castle_Wall02.BMP")=="texture/dds/human_castle_wall02.dds");
        require(ddsTextureRequest("folder\\map.tga")=="texture/dds/folder/map.dds");
        require(ddsTextureRequest("map.dds")=="texture/dds/map.dds");
        require(ddsTextureRequest("no_extension")=="texture/dds/no_extension");
        rejects([&]{ddsTextureRequest("../map.bmp");});rejects([&]{ddsTextureRequest("C:/map.bmp");});
        rejects([&]{ddsTextureRequest("");});rejects([&]{ddsTextureRequest("folder/");});
        StaticMesh ranged;ranged.vertexCount=4;ranged.indexCount=3;ranged.indices={1,2,3};
        MeshMaterial material;material.properties.resize(76);put(material.properties,56,7);put(material.properties,64,1);put(material.properties,68,1);put(material.properties,72,3);
        ranged.materials.push_back(material);auto range=meshSubsetRange(ranged,0);
        require(range.attribute==7 && range.faceCount==1 && range.firstVertex==1);
        rejects([&]{meshSubsetRange(ranged,1);});ranged.indices[0]=0;rejects([&]{meshSubsetRange(ranged,0);});
        ranged.indices[0]=1;put(ranged.materials[0].properties,60,0xffffffff);rejects([&]{meshSubsetRange(ranged,0);});
        require(sha256({})=="e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855");
        StaticMesh m; m.vertexCount=3; m.indexCount=3; m.stride=16; m.indexBits=16;
        // Position is deliberately not first: decoder must honor the vertex declaration.
        m.declaration={{0,4,2,0,0,0},{255,0,17,0,0,0}};
        m.vertexBytes.resize(48); put(m.vertexBytes,4,0x3f800000); put(m.vertexBytes,20,0x80000000);
        m.indices={0,1,2}; auto b=encodeStaticMesh(m); auto mesh=readStaticMesh(b);
        require(mesh.positions[0][0]==1.0f && std::signbit(mesh.positions[1][0]));
        require(mesh.indices==m.indices && encodeStaticMesh(mesh)==b);
        for(size_t n=0;n<b.size();++n) { auto prefix=Bytes(b.begin(),b.begin()+n); rejects([&]{readStaticMesh(prefix);}); }
        for(auto offset:{8u,12u,16u,24u,28u,36u}) {auto bad=b; put(bad,offset,0xffffffff); rejects([&]{readStaticMesh(bad);});}
        auto bad=b; bad.push_back(0); rejects([&]{readStaticMesh(bad);});
        bad=b; put(bad,56+4,0x7fc00000); rejects([&]{readStaticMesh(bad);});
        m.indexBits=32; b=encodeStaticMesh(m); require(readStaticMesh(b).indices==m.indices);
        m.indices[1]=3; b=encodeStaticMesh(m); rejects([&]{readStaticMesh(b);});
        CollisionMesh c; c.flags=0x2c; c.ownsGeometry=true;
        c.nodes={{{0,0,0,1,1,1},0,1}}; c.items={0}; c.indices={0,1,2};
        c.vertices={{{0,0,0}},{{1,0,0}},{{0,0,1}}}; c.adjacency={0xffffffff,0xffffffff,0xffffffff};
        b=encodeCollision(c); auto collision=readCollision(b);
        require(collision.vertices==c.vertices && collision.indices==c.indices && collision.items==c.items && encodeCollision(collision)==b);
        for(size_t n=0;n<b.size();++n) { auto prefix=Bytes(b.begin(),b.begin()+n); rejects([&]{readCollision(prefix);}); }
        for(auto offset:{3u,31u,35u,39u,43u,47u}) {bad=b; put(bad,offset,0xffffffff); rejects([&]{readCollision(bad);});}
        bad=b; put(bad,7,0x7fc00000); rejects([&]{readCollision(bad);});
        bad=b; put(bad,31,0); put(bad,35,0); rejects([&]{readCollision(bad);}); // root points to itself
        bad=b; bad.push_back(0); rejects([&]{readCollision(bad);});
        c.navigation=true; c.flags=0x0c; b=encodeCollision(c); require(encodeCollision(readCollision(b,true))==b);
        c.navigation=false; c.ownsGeometry=false; b=encodeCollision(c); require(!readCollision(b).ownsGeometry);
        m.indices={0,1,2}; m.animated=true; m.kind=1; m.skinInfo[5]=2;
        ReferenceBone root; root.nameBytes.resize(64); root.rotation[3]=1;
        ReferenceBone child=root; child.id=1; child.position[1]=2;
        m.bones={root,child}; b=encodeStaticMesh(m);
        require(readStaticMesh(b).bones[1].position[1]==2 && encodeStaticMesh(readStaticMesh(b))==b);
        for(size_t n=0;n<b.size();++n) {auto prefix=Bytes(b.begin(),b.begin()+n); rejects([&]{readStaticMesh(prefix);});}
        m.bones[1].parent=2; b=encodeStaticMesh(m); rejects([&]{readStaticMesh(b);});
        m.bones[1].parent=0;
        ReferenceBone third=child; third.id=2; third.parent=1; m.bones.push_back(third); m.bones[1].parent=2; m.skinInfo[5]=3;
        b=encodeStaticMesh(m); rejects([&]{readStaticMesh(b);});
        AnimationSet a; a.version=2; AnimationClip clip; clip.header.resize(152); put(clip.header,128,1);
        BoneTrack track; track.header.resize(148); track.keyCount=3; put(track.header,140,3);
        for(unsigned channel=0;channel<7;++channel) {
            auto& ch=track.channels[channel];
            if(channel==0 || channel==6) ch.values={-0.0f};
            else if(channel==1) {ch.mode=1; ch.values={1,2,3};}
            else {ch.mode=2; ch.order=static_cast<uint8_t>(channel-2); AnimationSegment s; s.span=3; s.coefficients.resize(ch.order+1,0.25f); ch.segments.push_back(s);}
            track.format|=uint32_t(ch.mode|(ch.order<<2))<<(4*channel);
        }
        put(track.header,144,track.format); clip.tracks.push_back(track); a.clips.push_back(clip); b=encodeAnimation(a);
        auto decoded=readAnimation(b); require(encodeAnimation(decoded)==b);
        require(decoded.clips[0].tracks[0].channels[5].segments[0].coefficients.size()==4);
        require(std::signbit(decoded.clips[0].tracks[0].channels[0].values[0]));
        for(size_t n=0;n<b.size();++n) {auto prefix=Bytes(b.begin(),b.begin()+n); rejects([&]{readAnimation(prefix);});}
        for(auto offset:{4u,8u,140u,304u}) {bad=b; put(bad,offset,0xffffffff); rejects([&]{readAnimation(bad);});}
        bad=b; put(bad,308,3); rejects([&]{readAnimation(bad);});
        bad=b; put(bad,312,0x7fc00000); rejects([&]{readAnimation(bad);});
        bad=b; bad.push_back(0); rejects([&]{readAnimation(bad);});
        a.version=1; auto& raw=a.clips[0].tracks[0]; raw.header.assign(152,0); put(raw.header,144,1);
        raw.uncompressedKeys={{{0,0,0,0,0,0,1}}}; b=encodeAnimation(a);
        require(encodeAnimation(readAnimation(b))==b);
        AnimationChannel channel; channel.values={7};
        require(sampleAnimationChannel(channel,3,2,10,0.5f)==7);
        channel.mode=1; channel.values={2,6,10};
        require(sampleAnimationChannel(channel,3,0,10,0.25f)==3);
        require(sampleAnimationChannel(channel,3,2,10,0.5f)==6);
        rejects([&]{sampleAnimationChannel(channel,0,0,0,0);});
        rejects([&]{sampleAnimationChannel(channel,3,3,0,0);});
        rejects([&]{sampleAnimationChannel(channel,3,0,0,-1);});
        channel.mode=2; channel.order=3;
        channel.segments={{2,{1,2,3,4}},{1,{5,6,7,8}}};
        require(sampleAnimationChannel(channel,8,1,2,0)==49);
        require(sampleAnimationChannel(channel,8,2,2,0)==109);
        require(sampleAnimationChannel(channel,8,7,2,0)==109);
        channel.segments[0].span=0;
        require(sampleAnimationChannel(channel,8,0,2,0)==109);
        channel.segments.clear(); rejects([&]{sampleAnimationChannel(channel,8,0,2,0);});
        Level level; level.radius=1; LevelObject object; object.guid=9; object.typeId=123;
        object.position={1,2,3}; object.rotation={0.1f,0.2f,0.3f}; level.objects.push_back(object);
        level.slots={{{9,0,0}}}; level.nodes={{{0,0,0,1,1,1},0,1}}; level.items={0};
        b=encodeLevel(level); require(encodeLevel(readLevel(b))==b && readLevel(b).objects[0].typeId==123);
        for(size_t n=0;n<b.size();++n) {auto prefix=Bytes(b.begin(),b.begin()+n); rejects([&]{readLevel(prefix);});}
        bad=b; put(bad,24,0xffffffff); rejects([&]{readLevel(bad);});
        Bytes catalogBytes(189); const std::string name="xml/building/a.xml";
        std::copy(name.begin(),name.end(),catalogBytes.begin()); put(catalogBytes,160,123);
        ResourceCatalog catalog(catalogBytes);
        require(catalog.byId(123)->name==name && catalog.byId(0)==nullptr);
        require(catalog.byName("XML\\BUILDING//A.XML")->id==123);
        rejects([&]{catalog.byName("../a");}); rejects([&]{catalog.byName("C:/a");});
        rejects([&]{catalog.byName("/a");}); rejects([&]{catalog.byName("xml/./a");});
        bad=catalogBytes; bad.insert(bad.end(),catalogBytes.begin(),catalogBytes.end()); rejects([&]{ResourceCatalog duplicate(bad);});
        bad=catalogBytes; bad.pop_back(); rejects([&]{ResourceCatalog truncated(bad);});
        bad=catalogBytes; std::fill(bad.begin(),bad.begin()+160,'a'); rejects([&]{ResourceCatalog unterminated(bad);});
        b.assign(128+40,0);put(b,0,0x20534444);put(b,4,124);put(b,12,4);put(b,16,8);put(b,28,4);
        put(b,76,32);put(b,80,4);put(b,84,0x31545844);
        auto texture=readTexture(b); require(texture.surfaces.size()==4 && texture.surfaces[0].data.size()==16 && texture.surfaces[3].data.size()==8 && encodeTexture(texture)==b);
        for(size_t n=0;n<b.size();++n) {auto prefix=Bytes(b.begin(),b.begin()+n); rejects([&]{readTexture(prefix);});}
        for(auto offset:{4u,12u,16u,28u,76u,84u}) {bad=b;put(bad,offset,0xffffffff);rejects([&]{readTexture(bad);});}
        bad=b;bad.push_back(0);rejects([&]{readTexture(bad);});
        b.resize(128+6*32);put(b,16,4);put(b,28,3);put(b,84,0x33545844);put(b,112,0xfe00);
        // 4x4, 2x2, 1x1 all occupy a full DXT3 block: 6 faces * 3 * 16.
        b.resize(128+6*3*16);texture=readTexture(b);require(texture.cube && texture.surfaces.size()==18 && encodeTexture(texture)==b);
        Bytes binding;append32(binding,0x42574644);append32(binding,1);append32(binding,1);append32(binding,123);
        auto str=[&](const std::string& s){append32(binding,static_cast<uint32_t>(s.size()));binding.insert(binding.end(),s.begin(),s.end());};
        for(const auto* s:{"xml/prop.xml","MESHOBJECT","Normal","prop.sfm","Normal"})str(s);
        append32(binding,1);str("shader.xml");append32(binding,1);append32(binding,2);str("subset.xml");str("7");
        append32(binding,1);append32(binding,2);append32(binding,0);str("authored.bmp");str("<RenderInformation/>");
        WorldBindings wb(binding);require(wb.size()==1 && wb.find(999)==nullptr && wb.find(123)->subsets[0].authoredSelector=="7" && wb.find(123)->textures[0].authoredName=="authored.bmp");
        for(size_t n=0;n<binding.size();++n){Bytes prefix(binding.begin(),binding.begin()+n);rejects([&]{WorldBindings broken(prefix);});}
        auto trailing=binding;trailing.push_back(0);rejects([&]{WorldBindings broken(trailing);});
        auto duplicate=binding;duplicate.insert(duplicate.end(),binding.begin()+12,binding.end());put(duplicate,8,2);rejects([&]{WorldBindings broken(duplicate);});
        binding.clear();append32(binding,0x44534644);append32(binding,1);append32(binding,1);
        for(const auto* s:{"test.xml","unchanged.teq","2","0","1","FALSE","TRUE","TRUE","FALSE","pool","1","1"})str(s);
        append32(binding,1);append32(binding,0);str("SF_DEFAULT");str("SF2DTEXTURE");str("<Texture0/>");str("<SFShader/>");
        ShaderDefinitions sd(binding);require(sd.find("TEST.XML")->defaultTechnique()==1 && sd.find("absent.xml")==nullptr);
        ObjectRenderBinding selection;selection.globalEnabled=true;selection.globalShader="TEST.XML";selection.subsets={{7,"absent.xml","1"}};
        require(authoredSubsetShader(selection,7,sd)==sd.find("test.xml"));
        selection.globalEnabled=false;selection.subsets={{7,"TEST.XML","1"}};
        require(authoredSubsetShader(selection,7,sd)==sd.find("test.xml") && authoredSubsetShader(selection,1,sd)==nullptr);
        selection.subsets.push_back(selection.subsets.front());rejects([&]{authoredSubsetShader(selection,7,sd);});
        selection.subsets.resize(1);selection.subsets[0].authoredSelector="7";rejects([&]{authoredSubsetShader(selection,7,sd);});
        selection.textures={{7,0,""},{7,1,"second.bmp"}};require(authoredTextureOverride(selection,7,0)->authoredName.empty() && authoredTextureOverride(selection,7,2)==nullptr);
        selection.textures.push_back(selection.textures.front());rejects([&]{authoredTextureOverride(selection,7,0);});
        for(size_t n=0;n<binding.size();++n){Bytes prefix(binding.begin(),binding.begin()+n);rejects([&]{ShaderDefinitions broken(prefix);});}
        auto def=*sd.find("test.xml");def.fields[4]="-1";rejects([&]{def.defaultTechnique();});
        def.fields[4]="3";rejects([&]{def.defaultTechnique();});def.fields[4]="1x";rejects([&]{def.defaultTechnique();});
        duplicate=binding;duplicate.insert(duplicate.end(),binding.begin()+12,binding.end());put(duplicate,8,2);rejects([&]{ShaderDefinitions broken(duplicate);});
        binding.clear();append32(binding,0x4d544644);append32(binding,1);append32(binding,1);append32(binding,7);
        for(const auto* s:{"near","1.25","normal","2","far","64"})str(s);
        TerrainMaterials tm(binding);require(tm.find(7)->layers[0].name=="near" && tm.find(7)->layers[2].size=="64" && tm.find(8)==nullptr);
        for(size_t n=0;n<binding.size();++n){Bytes prefix(binding.begin(),binding.begin()+n);rejects([&]{TerrainMaterials broken(prefix);});}
        trailing=binding;trailing.push_back(0);rejects([&]{TerrainMaterials broken(trailing);});
        duplicate=binding;duplicate.insert(duplicate.end(),binding.begin()+12,binding.end());put(duplicate,8,2);rejects([&]{TerrainMaterials broken(duplicate);});
        bad=binding;put(bad,16,0xffffffff);rejects([&]{TerrainMaterials broken(bad);});
        b.assign(70,0);b[0]='B';b[1]='M';put(b,2,70);put(b,10,54);put(b,14,40);put(b,18,2);put(b,22,2);b[26]=1;b[28]=24;
        b[54]=10;b[57]=20;b[62]=30;b[65]=40;
        auto bitmap=readBmp24(b);require(bitmap.width==2 && bitmap.height==2 && bitmap.surfaces[0].data[0]==30 && bitmap.surfaces[0].data[8]==10 && bitmap.surfaces[0].data[3]==255);
        require(sha256(readBmp24(readAsset(df64path::data()/L"texture\\watergradient2.bmp")).surfaces[0].data)=="484befe597e61802fdf600a4c217a24bb9a74b2bcaf75e70de5af5d88ccc2ed7");
        bad=b;put(bad,22,0xfffffffe);const auto topDown=readBmp24(bad);if(topDown.surfaces[0].data[0]!=10)throw std::runtime_error("top-down bitmap first byte: "+std::to_string(topDown.surfaces[0].data[0]));require(topDown.surfaces[0].data[0]==10);
        for(size_t n=0;n<b.size();++n){Bytes prefix(b.begin(),b.begin()+n);rejects([&]{readBmp24(prefix);});}
        for(auto offset:{2u,10u,14u,18u,22u,30u}){bad=b;put(bad,offset,0x80000000);rejects([&]{readBmp24(bad);});}
        b.clear();append32(b,0x42424644);append32(b,1);append32(b,1);append32(b,9);for(auto f:{-1.f,-2.f,-3.f,4.f,5.f,6.f})appendFloat(b,f);
        ObjectBounds ob(b);require(ob.find(9)->at(4)==5 && ob.find(10)==nullptr);
        for(size_t n=0;n<b.size();++n){Bytes prefix(b.begin(),b.begin()+n);rejects([&]{ObjectBounds broken(prefix);});}
        bad=b;put(bad,16,0x7fc00000);rejects([&]{ObjectBounds broken(bad);});bad=b;put(bad,28,0xc0000000);rejects([&]{ObjectBounds broken(bad);});
        duplicate=b;duplicate.insert(duplicate.end(),b.begin()+12,b.end());put(duplicate,8,2);rejects([&]{ObjectBounds broken(duplicate);});
        require(render::resolveLinearFog(.25f,.75f,.5f,true,10,110)==std::array<float,4>{35,85,.5f,50});
        require(render::resolveLinearFog(-.5f,1.5f,.9f,true,0,100)==std::array<float,4>{-50,150,.9f,200});
        require(render::resolveLinearFog(100,20,.5f,false)==std::array<float,4>{100,20,.5f,-80});
        require(render::EnvironmentLighting{}.fogParams==std::array<float,4>{0,1,0,1});
        rejects([&]{render::resolveLinearFog(0,0,1,false);});rejects([&]{render::resolveLinearFog(0,1,1,true,10,10);});
        rejects([&]{render::resolveLinearFog(0,1,std::numeric_limits<float>::infinity(),false);});
        const std::array<float,4> fogState{10,100,.25f,90};
        render::LinearFogUpdate fogUpdate;fogUpdate.fields=0x40;fogUpdate.density=.75f;
        fogUpdate.start=std::numeric_limits<float>::quiet_NaN();fogUpdate.useCamera=true;fogUpdate.cameraFar=0;
        require(render::updateLinearFog(fogState,fogUpdate)==std::array<float,4>{10,100,.75f,90});
        fogUpdate={};fogUpdate.fields=0x08;fogUpdate.start=.5f;fogUpdate.useCamera=true;fogUpdate.cameraNear=10;fogUpdate.cameraFar=110;
        require(render::updateLinearFog(fogState,fogUpdate)==std::array<float,4>{60,100,.25f,40});
        fogUpdate.fields=0x10;fogUpdate.end=.75f;
        require(render::updateLinearFog(fogState,fogUpdate)==std::array<float,4>{10,85,.25f,75});
        fogUpdate.fields=0x18;
        require(render::updateLinearFog(fogState,fogUpdate)==std::array<float,4>{60,85,.25f,25});
        fogUpdate.fields=0;require(render::updateLinearFog(fogState,fogUpdate)==fogState);
        fogUpdate.fields=1;rejects([&]{render::updateLinearFog(fogState,fogUpdate);});
        fogUpdate.fields=0x08;fogUpdate.start=.9f;rejects([&]{render::updateLinearFog(fogState,fogUpdate);});
        require(fogState==std::array<float,4>{10,100,.25f,90});
        require(advanceActorTrack({.75,true},.25,1,ActorPlayback::Forward).position==0);
        require(advanceActorTrack({.75,true},.5,1,ActorPlayback::Forward).position==.25);
        require(advanceActorTrack({.25,true},.25,1,ActorPlayback::Backward).position==0);
        require(advanceActorTrack({.25,true},.5,1,ActorPlayback::Backward).position==1-1e-5);
        const auto reverse=advanceActorTrack({.75,true},.25,1,ActorPlayback::PingPong);
        require(reverse.position==1-1e-5 && !reverse.forward);
        const auto overshoot=advanceActorTrack({.75,true},.5,1,ActorPlayback::PingPong);
        require(overshoot.position==.75 && !overshoot.forward);
        const auto bounce=advanceActorTrack({.25,false},.5,1,ActorPlayback::PingPong);
        require(bounce.position==.25 && bounce.forward);
        const auto exactZero=advanceActorTrack({.25,false},.25,1,ActorPlayback::PingPong);
        require(exactZero.position==0 && !exactZero.forward);
        require(advanceActorTrack({.5,true},0,1,ActorPlayback::Forward).position==.5);
        // Original performs one correction; do not replace it with repeated modulo.
        require(advanceActorTrack({.75,true},2.5,1,ActorPlayback::Forward).position==2.25);
        rejects([&]{advanceActorTrack({},0,0,ActorPlayback::Forward);});
        rejects([&]{advanceActorTrack({},0,1,static_cast<ActorPlayback>(3));});
        rejects([&]{advanceActorTrack({},std::numeric_limits<double>::infinity(),1,ActorPlayback::Forward);});
        BoneTrack compressed;compressed.keyCount=2;compressed.keyInterval=.5;
        for(auto& component:compressed.channels){component.mode=0;component.values={0};}
        compressed.channels[0].mode=1;compressed.channels[0].values={0,2};compressed.channels[6].values={2};
        require(sampleCompressedBone(compressed,1,.25)[0]==1 && sampleCompressedBone(compressed,1,.25)[6]==1);
        require(sampleCompressedBone(compressed,1,1)[0]==0 && sampleCompressedBone(compressed,1,100)[0]==0);
        require(sampleCompressedBone(compressed,1,.75)[0]==1);
        rejects([&]{sampleCompressedBone(compressed,1,-1);});rejects([&]{sampleCompressedBone(compressed,0,0);});
        rejects([&]{sampleCompressedBone(compressed,2,1.5);});
        auto badTrack=compressed;badTrack.keyInterval=0;rejects([&]{sampleCompressedBone(badTrack,1,0);});
        badTrack=compressed;badTrack.channels[6].values={0};rejects([&]{sampleCompressedBone(badTrack,1,0);});
        // Clip-end rounding: a time 1 ulp below duration == keyCount*keyInterval clamps to the end instead of throwing.
        for(double interval:{0.1,1.0/30.0,0.04,1.0/15.0}){BoneTrack edge=compressed;edge.keyCount=41;edge.keyInterval=interval;
            edge.channels[0].values.assign(41,1);const double duration=41*interval;const double t=std::nextafter(duration,0.0);
            require(sampleCompressedBone(edge,duration,t)[0]==1);}
        {// 0x28f mesh swap rule: hum_m armour (41 bones, hum_fLArmIKTarg at 35) is accepted onto the 40-bone body, mappings in range.
            const auto body=readStaticMesh(readAsset(df64path::data()/L"mesh/sfa/hum_m_head.sfam"));
            const auto torso=readStaticMesh(readAsset(df64path::data()/L"mesh/sfa/hum_m_torso02.sfam"));
            require(body.bones.size()==40 && torso.bones.size()==41 && meshSwapCompatible(torso,body));
            for(const auto& sm:torso.skinMaterials)for(const auto& map:sm.boneMapping)require(map[1]<body.bones.size());
            StaticMesh rigid=torso;rigid.animated=false;require(!meshSwapCompatible(rigid,body));
            StaticMesh wide=torso;wide.skinMaterials.front().boneMapping.front()[1]=static_cast<uint32_t>(body.bones.size());require(!meshSwapCompatible(wide,body));}
        {
            const ActorDefinitions actorCatalog(readAsset(df64path::port()/L"out/assets/actor_definitions.bin"));
            require(actorCatalog.size()==668);
            const auto* actor=actorCatalog.find("xml/animations/goblin_scout.xml");
            require(actor && actor->meshes.size()==1 && actor->animations.size()==1 && actor->globalEnabled);
            require(actor->meshes[0].resolved=="mesh/sfa/goblin_scout.sfam" && actor->animations[0].resolved=="mesh/sfa/goblins.sfas");
            require(actor->globalShader=="shaderanimalphametal.xml");
            require(!actorCatalog.find("missing"));
            const auto fixture=[](const std::string& resolved){Bytes bytes;append32(bytes,0x43414644);append32(bytes,1);append32(bytes,1);
                const auto text=[&](const std::string& value){append32(bytes,static_cast<uint32_t>(value.size()));bytes.insert(bytes.end(),value.begin(),value.end());};
                text("xml/actor.xml");text("Normal");text("Normal");text("shader.xml");append32(bytes,1);
                append32(bytes,1);text("actor.sfam");text(resolved);append32(bytes,0);return bytes;};
            const auto valid=fixture("mesh/sfa/actor.sfam");require(ActorDefinitions(valid).size()==1);
            for(size_t n=0;n<valid.size();++n){Bytes shortFile(valid.begin(),valid.begin()+n);rejects([&]{ActorDefinitions broken(shortFile);});}
            for(const std::string badActorPath:{"../actor.sfam","C:/actor.sfam","mesh//actor.sfam","/actor.sfam"})rejects([&]{ActorDefinitions broken(fixture(badActorPath));});
            require(ActorDefinitions(fixture("")).find("xml/actor.xml")->meshes[0].resolved.empty());
            auto actorTrailing=valid;actorTrailing.push_back(0);rejects([&]{ActorDefinitions broken(actorTrailing);});
        }
        {
            size_t pageReads=0;
            WorldPropPages pageCache(2,[&](const std::string& file){++pageReads;if(file=="bad.lvl")return Bytes{};return readAsset(std::filesystem::path(df64path::data()/L"level")/file);});
            const auto firstPages=pageCache.request({"s18.lvl"});require(firstPages.loads==1 && firstPages.pages[0]->objects.size()==2180);
            const auto bothPages=pageCache.request({"s18.lvl","t18.lvl"});require(bothPages.loads==1 && bothPages.pages[0]==firstPages.pages[0] && bothPages.pages[1]->objects.size()==2085);
            const auto beforeReads=pageReads;
            rejects([&]{pageCache.request({"../s18.lvl"});});rejects([&]{pageCache.request({"s18.lvl","s18.lvl"});});
            rejects([&]{pageCache.request({"s18.lvl","t18.lvl","r18.lvl"});});require(pageReads==beforeReads);
            rejects([&]{pageCache.request({"bad.lvl"});});require(pageCache.resident()==2);
            require(pageCache.request({"s18.lvl","t18.lvl"}).loads==0);
            const auto otherPages=pageCache.request({"t18.lvl"});require(otherPages.evictions==1 && otherPages.loads==0);
            require(firstPages.pages[0]->objects.size()==2180);
            const auto reloadedPages=pageCache.request({"s18.lvl"});require(reloadedPages.loads==1 && reloadedPages.evictions==1);
            require(encodeLevel(*reloadedPages.pages[0])==encodeLevel(*firstPages.pages[0]));
            require(pageCache.request({}).evictions==1 && pageCache.resident()==0);
        }
        {
            ActorDefinitions spawnDefinitions(readAsset(df64path::port()/L"out/assets/actor_definitions.bin"));
            ActorDispatch spawned;ActorSpawner spawner(spawned,spawnDefinitions,df64path::data());
            ActorSpawnSelection request{1,"xml/animations/goblin_scout.xml","neutral_run_forward",0,0};
            spawner.spawn(request);require(spawned.size()==1);
            request.handle=2;spawner.spawn(request);require(spawned.mesh(1)==spawned.mesh(2) && spawned.clip(1)==spawned.clip(2));
            const auto unchangedSpawn=spawned.pose(1);spawned.advanceTime(2,.125,1);require(spawned.pose(1)==unchangedSpawn);
            rejects([&]{spawner.spawn(request);});request.handle=3;request.clip="not_authored";rejects([&]{spawner.spawn(request);});require(!spawned.contains(3));
            request.clip="magic_charge";rejects([&]{spawner.spawn(request);});require(!spawned.contains(3));
            request.clip="neutral_run_forward";request.meshSet=999;rejects([&]{spawner.spawn(request);});require(spawned.size()==2);
            spawned.remove(1);require(spawned.pose(2).size()==47);
            spawned.remove(2);request.meshSet=0;spawner.spawn(request);require(spawned.pose(3)==unchangedSpawn);
        }
        {
            // Recovered ResourceAssembleSpawnRequest 0xae -> SFObjectSpawnRequest 0x1d6 -> reply 0x229 -> response 0xb7.
            ActorDefinitions assembleDefinitions(readAsset(df64path::port()/L"out/assets/actor_definitions.bin"));
            ActorDispatch assembled;ActorSpawner assembleSpawner(assembled,assembleDefinitions,df64path::data());
            ResourceAssembleSpawnService service(assembleSpawner,assembled,assembleDefinitions,df64path::data(),[](uint64_t seed){return seed+0x100000000ull;});
            require(ResourceAssembleSpawnService::catalogKey("Animations/Goblin_Scout.XML")=="xml/animations/goblin_scout.xml");
            require(ResourceAssembleSpawnService::catalogKey("animations\\Goblin_Scout.xml")=="xml/animations/goblin_scout.xml");
            require(ResourceAssembleSpawnService::normalizeXmlName("A\\B.XML")=="a\\b.xml");
            const ActorSpawnSelection pick{0,"ignored-definition","neutral_run_forward",0,0};
            ResourceAssembleSpawnRequest assemble;assemble.requestingObjectGuid=77;assemble.objectGuid=0x1234;assemble.xmlFilename="Animations/Goblin_Scout.xml";
            assemble.preload=true;assemble.actionType=assemble_ids::spawnWithObjectGuid;assemble.type=1;assemble.spawn.position={10,20,30};
            auto first=service.process(assemble,pick);
            require(!first.immediate && first.renderObjectCreated && first.spawn && first.spawn->objectGuid==0x1234 && first.spawn->requestingObjectGuid==77 && first.spawn->spawn.position[1]==20);
            require(assembled.contains(0x1234) && service.pending()==1 && assembled.pose(0x1234).size()==47);
            rejects([&]{service.process(assemble,pick);});require(service.pending()==1);
            ObjectSpawnReply reply{77,0x1234,0,{1,2,3},{0,0,0,1}};
            rejects([&]{ObjectSpawnReply wrong=reply;wrong.requestingObjectGuid=78;service.complete(wrong);});
            const auto placed=service.complete(reply);
            require(placed.status==0 && placed.objectType==-1 && placed.objectGuid==0x1234 && placed.requestingObjectGuid==77 && placed.position[2]==3 && service.pending()==0);
            require(service.placement(0x1234) && service.placement(0x1234)->position[0]==1);
            rejects([&]{service.complete(reply);});
            assemble.actionType=assemble_ids::spawnWithGeneratedGuid;assemble.objectGuid=0x99;
            auto generated=service.process(assemble,pick);require(generated.spawn && generated.spawn->objectGuid==0x100000099ull && assembled.contains(0x100000099ull));
            const auto refused=service.complete({77,0x100000099ull,-5,{},{0,0,0,1}});
            require(refused.status==-5 && !assembled.contains(0x100000099ull) && !service.placement(0x100000099ull));
            assemble.actionType=assemble_ids::spawnWithObjectGuid;assemble.objectGuid=0x55;assemble.xmlFilename="animations/not_an_original_file.xml";
            auto missing=service.process(assemble,pick);
            require(missing.immediate && missing.immediate->status==assemble_ids::statusXmlMissing && missing.immediate->objectType==-1 && missing.immediate->error=="Could not find the XMLFile :animations/not_an_original_file.xml" && !missing.spawn && !assembled.contains(0x55));
            assemble.xmlFilename="../animations/goblin_scout.xml";require(service.process(assemble,pick).immediate->status==assemble_ids::statusXmlMissing);
            assemble.xmlFilename="animations/goblin_fighter_dynhit_config.xml";
            auto unsupportedXml=service.process(assemble,pick);require(unsupportedXml.immediate && unsupportedXml.immediate->rebuildUnsupported && unsupportedXml.immediate->status==-1 && !assembled.contains(0x55));
            assemble.xmlFilename="animations/goblin_scout.xml";ActorSpawnSelection badClip=pick;badClip.clip="not_authored";
            auto unfilled=service.process(assemble,badClip);
            require(unfilled.immediate && unfilled.immediate->status==-1 && unfilled.immediate->error=="Could not fill Renderobject: animations/goblin_scout.xml" && !unfilled.spawn && service.pending()==0 && !assembled.contains(0x55));
            assemble.actionType=0;auto assembleOnly=service.process(assemble,pick);
            require(!assembleOnly.immediate && !assembleOnly.spawn && assembleOnly.renderObjectCreated && assembled.contains(0x55) && service.pending()==0);
            assemble.preload=false;assemble.actionType=assemble_ids::spawnWithObjectGuid;assemble.objectGuid=0x56;
            auto noRender=service.process(assemble,pick);require(!noRender.renderObjectCreated && noRender.spawn && !assembled.contains(0x56) && service.pending()==1);
            ResourceAssembleSpawnService noGuidService(assembleSpawner,assembled,assembleDefinitions,df64path::data(),{});
            assemble.actionType=assemble_ids::spawnWithGeneratedGuid;rejects([&]{noGuidService.process(assemble,pick);});

            // Original first animation (Java igg.bDV) from the compiled animation/state templates.
            AnimationTemplates animationTemplates(readAsset(df64path::port()/L"out/assets/animation_templates.bin"));
            require(animationTemplates.size()==573);
            const auto* goblinTemplate=animationTemplates.find("goblin_fighter.xml");
            require(goblinTemplate && goblinTemplate->worldMesh=="animations/goblin_fighter.xml" && goblinTemplate->states=="goblins_states.xml");
            const auto goblinStart=animationTemplates.initial("goblin_fighter.xml");
            require(goblinStart.stateId==3 && goblinStart.clip=="normal_idle" && !goblinStart.defaulted && goblinStart.loop && !goblinStart.partial);
            require(animationTemplates.state("goblins_states.xml",65536+14)->set=="neutral_run_forward");
            require(animationTemplates.state("goblins_states.xml",301)->alternatives==std::vector<std::string>{"gank_death_02"});
            require(animationTemplates.state("goblins_states.xml",301)->stopNormalized==0.95f);
            require(animationTemplates.initial("goblin_fighter.xml",14).clip=="neutral_run_forward");
            const auto unknownState=animationTemplates.initial("goblin_fighter.xml",9999);require(unknownState.defaulted && unknownState.stateId==3 && unknownState.clip=="normal_idle");
            rejects([&]{animationTemplates.state("goblins_states.xml",396);});
            rejects([&]{animationTemplates.initial("golem_ice.xml");});  // referenced state template absent from data
            rejects([&]{animationTemplates.initial("no_such_template.xml");});
            ResourceAssembleSpawnRequest fromTemplate;fromTemplate.requestingObjectGuid=5;fromTemplate.objectGuid=0x7001;fromTemplate.xmlFilename="animations/goblin_fighter.xml";
            fromTemplate.preload=true;fromTemplate.actionType=assemble_ids::spawnWithObjectGuid;fromTemplate.type=1;
            InitialAnimation chosenStart;
            auto templated=service.process(fromTemplate,animationTemplates,"goblin_fighter.xml",AnimationTemplates::defaultStateId,&chosenStart);
            require(!templated.immediate && templated.renderObjectCreated && templated.spawn && chosenStart.clip=="normal_idle");
            require(animationName(assembled.clip(0x7001)->header)=="normal_idle" && assembled.position(0x7001)==0);
            rejects([&]{ResourceAssembleSpawnRequest other=fromTemplate;other.objectGuid=0x7002;service.process(other,animationTemplates,"goblin_king.xml");});
            ResourceAssembleSpawnRequest multiPart=fromTemplate;multiPart.objectGuid=0x7003;multiPart.xmlFilename="animations/alfar_f.xml";
            auto parts=service.process(multiPart,animationTemplates,"alfar_f.xml");
            // Multi-part actors (SFAnimationContainer: every mesh set on one skeleton) now assemble; a remaining gap must stay a rebuild gap.
            if(parts.immediate)require(parts.immediate->rebuildUnsupported && !assembled.contains(0x7003) && !parts.spawn);else require(parts.renderObjectCreated && parts.spawn && assembled.parts(0x7003).size()==4);
            ResourceAssembleSpawnRequest golem=fromTemplate;golem.objectGuid=0x7004;golem.xmlFilename="animations\\golem_ice.xml";
            auto golemOut=service.process(golem,animationTemplates,"golem_ice.xml");
            require(golemOut.immediate && (golemOut.immediate->rebuildUnsupported || golemOut.immediate->status==assemble_ids::statusXmlMissing) && !assembled.contains(0x7004));

            // SFObjectMovementRequest 0x7a / SFObjectRemoveRequest 0x7e on a placed assembled actor.
            ActorObjectRequests objects(assembled);
            rejects([&]{objects.place(0x9999,{});});
            objects.place(0x7001,{{1,2,3},{0,0,0,1}});
            ObjectMovementRequest moveRequest;moveRequest.objectGuid=0x7001;moveRequest.mode=move_modes::absolute;moveRequest.position={10,20,30};moveRequest.rotation={0,0.70710678f,0,0.70710678f};
            require(objects.move(moveRequest)==0 && objects.placement(0x7001)->position[2]==30 && objects.placement(0x7001)->rotation==objectNormalize({0,0.70710678f,0,0.70710678f}));
            moveRequest.position={40000,0,0};require(objects.move(moveRequest)==object_request_status::failed && objects.placement(0x7001)->position[0]==10);
            moveRequest.position={32768,0,-32768};require(objects.move(moveRequest)==0);
            moveRequest.objectGuid=0x1;require(objects.move(moveRequest)==object_request_status::notFound);
            // 0125e170: a non-unit quaternion fails every mode with -1.
            moveRequest.objectGuid=0x7001;moveRequest.rotation={0,0,0,2};require(objects.move(moveRequest)==object_request_status::failed);
            moveRequest.mode=move_modes::absoluteAlt;moveRequest.position={10,20,30};moveRequest.rotation={0,0,0,1};require(objects.move(moveRequest)==0);
            // Mode 2: 16.16 integer add, rotation composed with the (identity) request quaternion.
            moveRequest.mode=move_modes::translate;moveRequest.position={1,-2,0.5f};require(objects.move(moveRequest)==0 && objects.placement(0x7001)->position==std::array<float,3>{11,18,30.5f});
            require((*objects.fixedPosition(0x7001))[0]==11*65536 && (*objects.fixedPosition(0x7001))[2]==int32_t(30.5*65536));
            moveRequest.position={40000,0,0};require(objects.move(moveRequest)==object_request_status::failed && objects.placement(0x7001)->position[0]==11);
            const std::array<float,4> yaw90{0,0.70710678f,0,0.70710678f},pitch90{0.70710678f,0,0,0.70710678f};
            moveRequest.rotation=yaw90;moveRequest.mode=move_modes::absolute;moveRequest.position={0,0,0};require(objects.move(moveRequest)==0);
            moveRequest.mode=move_modes::rotateAfter;moveRequest.rotation=pitch90;require(objects.move(moveRequest)==0);
            const auto after=objects.placement(0x7001)->rotation;const auto expectedAfter=objectNormalize(d3dxQuaternionMultiply(objectNormalize(yaw90),pitch90));
            require(after==expectedAfter);
            moveRequest.mode=move_modes::absolute;moveRequest.rotation=yaw90;require(objects.move(moveRequest)==0);
            moveRequest.mode=move_modes::rotateBefore;moveRequest.rotation=pitch90;require(objects.move(moveRequest)==0 && objects.placement(0x7001)->rotation==objectNormalize(d3dxQuaternionMultiply(pitch90,objectNormalize(yaw90))) && objects.placement(0x7001)->rotation!=expectedAfter);
            // D3DX order: q1 then q2 == Hamilton q2*q1. Yaw 90 then pitch 90 maps +Z (0,0,1) to (1,0,0) then stays on X axis.
            {const auto rotated=actorPlacementMatrix({{0,0,0},expectedAfter});const auto v=transformPosition(rotated,{0,0,1});require(std::abs(v[0]-1)<1e-5f && std::abs(v[1])<1e-5f && std::abs(v[2])<1e-5f);}
            moveRequest.mode=0x200;require(objects.move(moveRequest)==object_request_status::unknownMove);
            // Modes 4 (= 2), 8 (absolute + physics reset), 0x10 (absolute) and 0x20 (rotation only): no collision checks.
            moveRequest.rotation={0,0,0,1};moveRequest.mode=move_modes::setAbsolute;moveRequest.position={5,6,7};require(objects.move(moveRequest)==0 && objects.placement(0x7001)->position==std::array<float,3>{5,6,7});
            moveRequest.mode=move_modes::translateAlt;moveRequest.position={1,1,1};require(objects.move(moveRequest)==0 && objects.placement(0x7001)->position==std::array<float,3>{6,7,8});
            moveRequest.mode=move_modes::teleport;moveRequest.position={1,2,3};require(objects.move(moveRequest)==0 && objects.placement(0x7001)->position==std::array<float,3>{1,2,3} && objects.stats().physicsResetsWithoutPhysics==1);
            moveRequest.mode=move_modes::setRotation;moveRequest.rotation=yaw90;moveRequest.position={100,100,100};require(objects.move(moveRequest)==0 && objects.placement(0x7001)->position==std::array<float,3>{1,2,3} && objects.placement(0x7001)->rotation==objectNormalize(yaw90));
            ObjectRemoveRequest removeRequest;removeRequest.objectGuid=0x7001;removeRequest.mode=0;require(objects.remove(removeRequest)==0 && assembled.contains(0x7001));
            // Retire (bit 0): not drawn/moved, GUID kept; mode 1 reactivates it.
            removeRequest.mode=1;require(objects.remove(removeRequest)==0 && objects.retired(0x7001) && !objects.placement(0x7001) && assembled.contains(0x7001));
            moveRequest.mode=move_modes::translate;moveRequest.rotation={0,0,0,1};require(objects.move(moveRequest)==object_request_status::notFound);
            moveRequest.mode=move_modes::absolute;moveRequest.position={1,2,3};require(objects.move(moveRequest)==0 && !objects.retired(0x7001) && objects.placement(0x7001));
            removeRequest.mode=2;require(objects.remove(removeRequest)==0 && !assembled.contains(0x7001) && !objects.placement(0x7001));
            require(objects.remove(removeRequest)==object_request_status::notFound);
            removeRequest.mode=1;require(objects.remove(removeRequest)==object_request_status::notFound);

            // Coverage of every original animation template through the original-derived selection.
            size_t multiResolved=0,okCount=0,missingXml=0,notCatalog=0,multi=0,noStates=0,clipAbsent=0,ambiguous=0,uncompressed=0,unresolvedAsset=0,other=0;std::ostringstream gaps;
            for(const auto& [tplName,tplInfo]:animationTemplates.all()){
                const auto key=ResourceAssembleSpawnService::catalogKey(tplInfo.worldMesh);
                if(!std::filesystem::is_regular_file(std::filesystem::path(df64path::data())/key)){++missingXml;continue;}
                const auto* definition=assembleDefinitions.find(key);if(!definition){++notCatalog;continue;}
                InitialAnimation start;
                try{start=animationTemplates.initial(tplName);}catch(const std::exception&){++noStates;gaps<<"{\"template\":"<<jsonString(tplName)<<",\"reason\":\"state template absent or undecoded\"},";continue;}
                if(definition->meshes.size()!=1){++multi;try{assembleSpawner.locateClip(1,key,start.clip);++multiResolved;}catch(const std::exception& e){gaps<<"{\"template\":"<<jsonString(tplName)<<",\"clip\":"<<jsonString(start.clip)<<",\"reason\":"<<jsonString(std::string("multi-part: ")+e.what())<<"},";}continue;}
                try{assembleSpawner.locateClip(1,key,start.clip);++okCount;}
                catch(const std::exception& e){const std::string why=e.what();if(why=="clip name present in several animation sets")++ambiguous;else if(why=="authored actor clip absent")++clipAbsent;else if(why=="uncompressed actor playback not integrated")++uncompressed;else if(why=="unresolved or unsupported actor resource")++unresolvedAsset;else ++other;
                    gaps<<"{\"template\":"<<jsonString(tplName)<<",\"clip\":"<<jsonString(start.clip)<<",\"reason\":"<<jsonString(why)<<"},";}
            }
            std::string gapText=gaps.str();if(!gapText.empty())gapText.pop_back();
            std::ofstream(df64path::port()/L"reports/actor_initial_animation_coverage.json")<<"{\"templates\":"<<animationTemplates.size()<<",\"resolved_single_mesh\":"<<okCount<<",\"xml_missing\":"<<missingXml<<",\"not_in_catalog\":"<<notCatalog<<",\"multi_part\":"<<multi<<",\"multi_part_clip_located\":"<<multiResolved<<",\"state_template_absent_or_undecoded\":"<<noStates<<",\"clip_absent\":"<<clipAbsent<<",\"clip_ambiguous\":"<<ambiguous<<",\"uncompressed_sfas_v1\":"<<uncompressed<<",\"unresolved_animation_asset\":"<<unresolvedAsset<<",\"other\":"<<other<<",\"gaps\":["<<gapText<<"]}\n";
            require(okCount+missingXml+notCatalog+multi+noStates+clipAbsent+ambiguous+uncompressed+unresolvedAsset+other==animationTemplates.size());
            require(okCount==541 && missingXml==10 && notCatalog==0 && multi==12 && noStates==2 && clipAbsent==5 && ambiguous==0 && uncompressed==2 && unresolvedAsset==1 && other==0);
        }
        const auto goblinMesh=readStaticMesh(readAsset(df64path::data()/L"mesh\\sfa\\goblin_scout.sfam"));
        const auto goblinAnimation=readAnimation(readAsset(df64path::data()/L"mesh\\sfa\\goblins.sfas"));
        const auto& fullClip=goblinAnimation.clips.front();
        require(sampleFullActorPose(goblinMesh,fullClip,0).size()==47);
        require(sampleFullActorPose(goblinMesh,fullClip,0)==sampleFullActorPose(goblinMesh,fullClip,fullClip.duration));
        ActorDispatch dispatch;
        auto ownedMesh=std::make_shared<const StaticMesh>(goblinMesh);
        auto ownedClip=std::make_shared<const AnimationClip>(fullClip);
        dispatch.create(1,ownedMesh,ownedClip);dispatch.create(2,ownedMesh,ownedClip);
        require(dispatch.size()==2 && dispatch.pose(1)==dispatch.pose(2));
        const auto originalPose=dispatch.pose(1);
        dispatch.advance(1,.125);require(dispatch.position(1)==.125 && dispatch.position(2)==0);
        require(dispatch.pose(1)==sampleFullActorPose(goblinMesh,fullClip,.125));
        rejects([&]{dispatch.create(1,ownedMesh,ownedClip);});
        rejects([&]{dispatch.create(0,ownedMesh,ownedClip);});
        const auto beforeFailure=dispatch.pose(1);
        rejects([&]{dispatch.advance(1,std::numeric_limits<double>::infinity());});
        require(dispatch.pose(1)==beforeFailure && dispatch.position(1)==.125);
        auto partial=std::make_shared<AnimationClip>(fullClip);partial->tracks.pop_back();
        rejects([&]{dispatch.select(1,partial);});require(dispatch.pose(1)==beforeFailure);
        dispatch.seek(1,fullClip.duration);require(dispatch.position(1)==fullClip.duration && dispatch.pose(1)==originalPose);
        dispatch.seek(1,fullClip.duration+1);require(dispatch.position(1)==0);
        dispatch.playback(1,ActorPlayback::Backward);dispatch.advance(1,.125);
        require(dispatch.position(1)==fullClip.duration-1e-5);
        dispatch.playback(1,ActorPlayback::Forward);dispatch.seek(1,0);
        dispatch.advanceTime(1,fullClip.duration+0.125,2);
        require(dispatch.position(1)==.25);
        require(dispatch.pose(1)==sampleFullActorPose(goblinMesh,fullClip,.25));
        require(actorScaledDisplacement(2.25,1,2)==.5);
        require(actorScaledDisplacement(2,1,1)==0);
        require(actorScaledDisplacement(.175,1,1)==.175);
        rejects([&]{actorScaledDisplacement(1,0,1);});
        rejects([&]{dispatch.advanceTime(1,std::numeric_limits<double>::infinity(),1);});
        require(dispatch.position(1)==.25);
        dispatch.remove(1);rejects([&]{dispatch.pose(1);});rejects([&]{dispatch.remove(1);});
        require(dispatch.size()==1 && dispatch.pose(2)==originalPose);
        ownedMesh.reset();ownedClip.reset();require(dispatch.pose(2)==originalPose);
        auto badClip=fullClip;badClip.tracks.pop_back();rejects([&]{sampleFullActorPose(goblinMesh,badClip,0);});
        badClip=fullClip;badClip.tracks[0].boneId=999;rejects([&]{sampleFullActorPose(goblinMesh,badClip,0);});
        badClip=fullClip;badClip.tracks[0].header[0]='!';rejects([&]{sampleFullActorPose(goblinMesh,badClip,0);});
        ReferenceBone rootBone;rootBone.rotation={0,0,0,1};
        ReferenceBone childBone=rootBone;childBone.id=1;childBone.position={1,2,3};
        const auto referencePose=buildActorReferencePose({rootBone,childBone});require(referencePose.world[1][12]==1 && referencePose.inverse[1][13]==-2);
        rejects([&]{buildActorReferencePose({});});
        auto brokenBone=childBone;brokenBone.parent=1;rejects([&]{buildActorReferencePose({rootBone,brokenBone});});
        brokenBone.parent=9;rejects([&]{buildActorReferencePose({rootBone,brokenBone});});
        auto cycleA=childBone,cycleB=childBone;cycleA.parent=2;cycleB.id=2;cycleB.parent=1;rejects([&]{buildActorReferencePose({rootBone,cycleA,cycleB});});
        auto zeroBone=rootBone;zeroBone.rotation={0,0,0,0};rejects([&]{buildActorReferencePose({zeroBone});});
        const std::array<float,16> identity{1,0,0,0,0,1,0,0,0,0,1,0,0,0,0,1};
        const std::array<float,6> visibleBox{-.5f,-.5f,.1f,.5f,.5f,.9f};
        require(boxVisible(visibleBox,identity,identity));
        std::vector<PropSpatialIndex::Entry> entries;
        for(size_t i=0;i<128;++i){auto transform=identity;transform[12]=float(i)*4;entries.push_back(PropSpatialIndex::placed(visibleBox,transform));}
        entries.push_back({});PropSpatialIndex spatial(entries);const auto selected=spatial.visible(identity);
        require(selected.size()==129 && selected[0] && selected.back());
        require(std::count(selected.begin(),selected.end(),false)>100);
        for(size_t i=0;i<128;++i){auto transform=identity;transform[12]=float(i)*4;if(boxVisible(visibleBox,transform,identity))require(selected[i]);}
        auto invalidView=identity;invalidView[0]=std::numeric_limits<float>::quiet_NaN();const auto failOpen=spatial.visible(invalidView);
        require(std::all_of(failOpen.begin(),failOpen.end(),[](bool v){return v;}));
        require(PropSpatialIndex({}).visible(identity).empty());
        render::EnvironmentState environmentState;const auto initialEnvironment=environmentState.snapshot();
        environmentState.fogColor({.25f,.5f,.75f});require(environmentState.snapshot().packedFogColor==0x004080bf);
        require(environmentState.snapshot().fogColor==std::array<float,4>{.25f,.5f,.75f,0});
        environmentState.fogColor({-1,2,.5f});require(environmentState.snapshot().packedFogColor==0x0000ff80);
        require(environmentState.snapshot().fogColor==std::array<float,4>{-1,2,.5f,0});
        rejects([&]{environmentState.fogColor({0,0,std::numeric_limits<float>::quiet_NaN()});});
        require(environmentState.snapshot().packedFogColor==0x0000ff80);

        render::LinearFogUpdate densityUpdate;densityUpdate.fields=0x40;densityUpdate.density=.5f;environmentState.fog(densityUpdate);
        require(environmentState.snapshot().fogParams==std::array<float,4>{0,1,.5f,1});
        require(environmentState.snapshot().ambient==initialEnvironment.ambient);
        densityUpdate.fields=0x08;densityUpdate.start=1;rejects([&]{environmentState.fog(densityUpdate);});
        require(environmentState.snapshot().fogParams==std::array<float,4>{0,1,.5f,1});

        for(size_t axis=0;axis<3;++axis)for(float sign:{-1.f,1.f}){auto moved=identity;moved[12+axis]=sign*3;require(!boxVisible(visibleBox,moved,identity));}
        require(boxVisible({-2,-2,-2,2,2,2},identity,identity));
        require(boxVisible({1,-.5f,.1f,2,.5f,.9f},identity,identity));
        auto perspective=identity;perspective[11]=1;perspective[14]=-1;perspective[15]=0;
        require(boxVisible({-.5f,-.5f,2,.5f,.5f,3},identity,perspective));
        require(!boxVisible({-.5f,-.5f,-2,.5f,.5f,-1},identity,perspective));
        require(boxVisible({-.5f,-.5f,.5f,.5f,.5f,1.5f},identity,perspective));
        require(!boxVisible({10,-.5f,2,11,.5f,3},identity,perspective));
        auto invalid=identity;invalid[0]=std::numeric_limits<float>::quiet_NaN();require(boxVisible(visibleBox,invalid,identity));
        auto turn=identity;turn[0]=0;turn[1]=1;turn[4]=-1;turn[5]=0;require(boxVisible(visibleBox,turn,identity));
        {
            // SFObjectSpawnRequest 0x1d6 placement (013de9d0), terrain-only collision world. Compile-checked;
            // not yet executed (owner's build-first rule) - see ACTOR_INTEGRATION_2.md "To verify later".
            require(spawnFixed(1.5f)==98304 && spawnUnfixed(98304)==1.5f && spawnFixed(-0.00001f)==0 && spawnFixed(40000.f)==std::numeric_limits<int32_t>::min());
            {MsvcRand r;require(r.next()==41 && r.next()==18467 && r.next()==6334);}
            ObjectSpawnTemplate badSpawn;require(SpawnPlacementService::validate(badSpawn)==spawn_status::invalid);
            ObjectSpawnTemplate exact=javaSpawnExact();exact.position={1.00001f,2,3};require(SpawnPlacementService::validate(exact)==spawn_status::ok);
            Terrain flat;flat.materialChunks=0;
            for(const auto& p:std::vector<std::array<float,3>>{{-50,10,-50},{50,10,-50},{50,10,50},{-50,10,50}})flat.vertices.push_back({p,{0,1,0},0,0});
            flat.indices={0,2,1,0,3,2};
            CollisionMesh tree;tree.flags=0x0c;tree.nodes.push_back({{-50,10,-50,50,10,50},0,2});tree.items={0,3};
            TerrainSpawnCollision world;world.addPage({0,0,0},tree,flat);
            MsvcRand spawnRand;SpawnPlacementService placement(world,spawnRand);
            SpawnShape goblin;goblin.boundingRadius=1.65505f;goblin.spheres={{{0,0.45f,0},0.45f},{{0,0.89f,0},0.45f}};
            ObjectSpawnRequest request;request.requestingObjectGuid=1;request.objectGuid=2;request.spawn=javaSpawnDefaults();
            request.spawn.type=spawn_flags::createObject|spawn_flags::contactSweep|spawn_flags::exactCandidate;request.spawn.position={3,11.5f,4};request.spawn.rotation={0,0,0,2};
            auto placed=placement.place(request,goblin,true);
            require(placed.reply.result==0 && !placed.forcedInsert && std::abs(placed.reply.position[1]-10)<1e-3f && placed.reply.position[0]==3 && placed.reply.position[2]==4);
            require(placed.reply.rotation==std::array<float,4>{0,0,0,1});
            request.spawn.position={3,9,4};placed=placement.place(request,goblin,true);  // below ground: raise segment blocked, ForceSpawn inserts
            require(placed.reply.result==0 && placed.forcedInsert && placed.reply.position[1]==9 && placed.reply.rotation==std::array<float,4>{0,0,0,2});
            request.spawn.forceSpawn=false;placed=placement.place(request,goblin,true);require(placed.reply.result==spawn_status::notPlaced && placed.removeObject);
            request.spawn=exact;placed=placement.place(request,goblin,true);require(placed.reply.result==0 && placed.forcedInsert && placed.reply.position[0]==spawnUnfixed(spawnFixed(1.00001f)));
            require(placement.place(request,goblin,false).reply.result==spawn_status::notPlaced);
            ActorCollisionShapes shapes(readAsset(df64path::port()/L"out/assets/actor_collision.bin"));
            const auto* fighter=shapes.find("xml/animations/goblin_fighter.xml");require(fighter && fighter->spheres.size()==2 && fighter->boundingRadius==1.65505f);
            // Engine placement matrix normalizes the quaternion (103c8c00) and reads 16.16 positions (10021170).
            require(actorPlacementMatrix({{0.5f,0,0},{0,0,0,2}})==actorPlacementMatrix({{0.5f,0,0},{0,0,0,1}}));
        }
        {
            // Track mixer (SFAnimationController 10177330 / 102fa950) and the Java igg state machine.
            const auto fighterMesh=std::make_shared<const StaticMesh>(readStaticMesh(readAsset(df64path::data()/L"mesh/sfa/goblin_fighter.sfam")));
            const auto goblinSet=std::make_shared<const AnimationSet>(readAnimation(readAsset(df64path::data()/L"mesh/sfa/goblins.sfas")));
            ActorClipLibrary library;for(const auto& entry:goblinSet->clips)library.add(std::shared_ptr<const AnimationClip>(goblinSet,&entry));
            const auto idle=library.find("NORMAL_IDLE");require(idle && animationName(idle->header)=="normal_idle");
            ActorTrackMixer mixer(fighterMesh,library);
            ActorTrackRequest setup;setup.mask=1559;setup.priority=2;setup.setName="normal_idle";setup.enabled=true;setup.track=0;setup.speed=1;setup.weight=1;
            require(mixer.apply(setup)==0 && mixer.track(0).priority==ActorTrackMixer::high && mixer.priorityBlend()==1.0);
            require(mixer.pose()==sampleFullActorPose(*fighterMesh,*idle,0));
            setup.track=7;require(mixer.apply(setup)==-1);
            mixer.apply(ActorPriorityBlendEvent{1.0,0.5,0.0f,1});mixer.advanceTo(1.25);require(std::abs(mixer.priorityBlend()-0.5)<1e-9);
            mixer.advanceTo(2.0);require(mixer.priorityBlend()==0.0);
            require(std::abs(actorTransition(0,1,0,1,0.25,1)-0.15625)<1e-12 && actorTransition(0,1,0,1,0.25,0)==0.25);
            {JavaRandom r(42);require(r.nextFloat()>=0 && r.nextFloat()<1);}
            AnimationTemplates templates(readAsset(df64path::port()/L"out/assets/animation_templates.bin"));
            ActorAnimationStateMachine machine(templates,"goblin_fighter.xml");machine.initialize();
            ActorTrackMixer driven(fighterMesh,library);
            for(int tick=0;tick<3;++tick){const auto out=machine.tick(tick*0.1,true);require(out.tracks.empty() && !machine.isSetup());}
            auto out=machine.tick(0.3,true);require(machine.isSetup() && machine.primaryState()==3 && out.tracks.size()==4);
            ActorAnimationStateMachine::apply(out,driven);require(driven.track(0).clip==idle);
            machine.receive(ActorAnimationStateMachine::StartMessage{14,0});
            out=machine.tick(0.4,true);require(machine.primaryState()==14 && out.blend && out.blend->weight==0.0f);
            ActorAnimationStateMachine::apply(out,driven);driven.advanceTo(0.6);require(driven.track(2).clip!=nullptr && driven.track(2).enabled);
        }
        {
            // Environment request manager 013183f0, registry, receipts 013182f0, render feed and the Java driver port.
            using namespace render;
            EnvironmentState env;
            require(env.beginFrame(0).present==0 && env.snapshot().ambient==std::array<float,4>{1,1,1,1} && !env.registryActive());
            const EnvGuid cameraGuid=makeEnvGuid(0,50,54),fogGuid=makeEnvGuid(0,13,210),windGuid=makeEnvGuid(0,13,207),atmosphereGuid=makeEnvGuid(0,13,209);
            require(makeEnvGuid(1,13,210)==((((uint64_t(1)<<28)|13)<<20)|210));
            EnvRequest fogCreate;fogCreate.header=envHeader(fogGuid,1,true);
            LinearFogRequest fq;fq.camera=cameraGuid;fq.useCamera=true;fq.start=.25f;fq.end=.75f;fq.density=.5f;fq.color={.25f,.5f,.75f,1};fq.fogOn=true;fq.method=5;fq.rangeBased=true;fq.vertexFog=true;fogCreate.body=fq;
            require(fogCreate.type()==env_request::linearFog);
            auto result=env.dispatch({fogCreate});   // camera missing: rejected, receipt -1 and no object GUID
            require(result.receipts.size()==1 && result.receipts[0].result==-1 && result.receipts[0].object==kInvalidEnvGuid && env.requests().registry().empty());
            env.requests().camera(cameraGuid,10,110);
            result=env.dispatch({fogCreate});
            require(result.receipts.size()==1 && result.receipts[0].result==0 && result.receipts[0].object==fogGuid && result.receipts[0].type==0xc1 && result.receipts[0].requesting==fogGuid);
            auto frame=env.beginFrame(1);
            require((frame.present&env_present::fog) && frame.fogParams==std::array<float,4>{35,85,.5f,50} && frame.packedFogColor==0x004080bf && frame.fogColor==std::array<float,4>{.25f,.5f,.75f,0});
            require(frame.fogRender.mode==3 && frame.fogRender.method==1 && frame.fogRender.enable && frame.fogRender.dirty==0x7f && frame.ambient==std::array<float,4>{1,1,1,1});
            require(env.beginFrame(2).fogRender.dirty==0);
            EnvRequest envFogUpdate;envFogUpdate.header=envHeader(fogGuid,0x40,false);envFogUpdate.header.conditionalReceipt=true;LinearFogRequest du;du.density=.75f;envFogUpdate.body=du;
            result=env.dispatch({envFogUpdate});require(result.receipts.empty() && env.beginFrame(3).fogParams[2]==.75f && env.snapshot().fogRender.dirty==8);
            envFogUpdate.header.environmentGuid=makeEnvGuid(0,13,999);result=env.dispatch({envFogUpdate});require(result.receipts.size()==1 && result.receipts[0].result==-5);
            EnvRequest unknown;unknown.header.receipt=true;unknown.body=UnknownEnvRequest{0x4e};
            result=env.dispatch({unknown});require(result.receipts.empty() && env.requests().stats().unknownRequests==1 && unknown.type()==0x4e);
            EnvRequest windCreate;windCreate.header=envHeader(windGuid,1,true);WindRequest wq;wq.direction={.2f,0,-.2f};wq.strength=.26f;wq.turbidity=.33f;wq.gustSpeed=.2f;wq.speed=.15f;windCreate.body=wq;
            require(env.dispatch({windCreate}).receipts.at(0).result==0);
            frame=env.beginFrame(10.0);
            require((frame.present&env_present::wind) && frame.windParams==std::array<float,4>{.26f,.33f,.2f,.15f} && frame.windDirection==std::array<float,3>{.2f,0,-.2f});
            {const double product=10.0*double(.15f);const float x=static_cast<float>(product);
             const float angle=static_cast<float>((double(x)-std::floor(product))*double(6.2831854820251465f));
             const float s=static_cast<float>(std::sin(double(angle))),cosine=static_cast<float>(std::cos(double(angle)));
             float roll=cosine*cosine;roll*=.26f;roll*=s;roll*=1.5707963705062866f;require(frame.windSway==roll && frame.windMatrix[10]==1);}
            const auto local=windDirectionObjectSpace(frame,{1,0,0,0,0,1,0,0,0,0,1,0,5,6,7,1});
            require(std::abs(local[0]-std::sqrt(.5f))<1e-6f && std::abs(local[2]+std::sqrt(.5f))<1e-6f);
            EnvRequest atmosphereUpdate;atmosphereUpdate.header=envHeader(windGuid,8,true);atmosphereUpdate.body=AtmosphereRequest{};
            require(env.dispatch({atmosphereUpdate}).receipts.at(0).result==-1);   // "Not a GlobalAtmosphere object!"
            EnvRequest atmosphereCreate;atmosphereCreate.header=envHeader(atmosphereGuid,1,true);AtmosphereRequest aq;aq.atmosphericLight={.1f,.2f,.3f,1};aq.cloudColor={.5f,.6f,.7f,1};aq.cloudCover=.62f;aq.cloudThickness=.9f;atmosphereCreate.body=aq;
            require(env.dispatch({atmosphereCreate}).receipts.at(0).result==0);
            frame=env.beginFrame(11);
            require(frame.ambient==std::array<float,4>{.1f,.2f,.3f,1} && frame.skyColor==std::array<float,4>{.5f,.6f,.7f,1} && frame.cloudCover==.62f);
            // Planets: descending Intensity slots (ties reverse creation order), ascending averaged color; q*(0,-1,0)*q'.
            auto planetRequest=[&](uint32_t id,float intensity,const EnvQuat& rotation,bool active){
                EnvRequest r;r.header=envHeader(makeEnvGuid(0,13,id),1,false);PlanetRequest p;p.intensity=intensity;p.planetRotation=rotation;p.active=active;p.lightColor={1,0,0,1};p.xmlName="planets/test.xml";r.body=p;return r;};
            const float h=std::sqrt(.5f);
            env.dispatch({planetRequest(300,.25f,{0,0,h,h},true),planetRequest(301,.19f,{0,0,0,1},true),planetRequest(302,.19f,{0,0,0,1},false)});
            frame=env.beginFrame(12);
            require(frame.planetCount==3 && std::abs(frame.planetaryLightDir[0][0]-1)<1e-6f && frame.planetaryLightDir[1]==EnvVec3{} && frame.planetaryLightDir[2]==EnvVec3{0,-1,0});
            require(frame.planetaryLightColor[0]==std::array<float,4>{1,0,0,.25f} && frame.planetaryColor==frame.planetaryLightColor[0] && std::abs(frame.planetaryLightColorAveraged[3]-.44f)<1e-6f);
            require(planetaryLightDir1(frame)==frame.planetaryLightDir[0] && planetaryLightDir1(EnvironmentLighting{})==std::array<float,3>{0,-1,0});
            EnvRequest deactivate;deactivate.header=envHeader(makeEnvGuid(0,13,300),0x200,false);PlanetRequest inactive;inactive.active=false;deactivate.body=inactive;
            require(env.dispatch({deactivate}).receipts.empty());frame=env.beginFrame(12.25);
            require(frame.planetaryLightColor[0]==EnvVec4{} && frame.planetaryLightDir[0]==EnvVec3{} && frame.planetaryLightColor[2][3]==.19f);
            inactive.active=true;deactivate.body=inactive;env.dispatch({deactivate});frame=env.beginFrame(12.5);
            require(frame.planetaryLightColor[0][3]==.25f && frame.planetaryLightColor[1]==EnvVec4{});
            EnvRequest planetDelete;planetDelete.header=envHeader(makeEnvGuid(0,13,302),2,true);planetDelete.body=PlanetRequest{};
            require(env.dispatch({planetDelete}).receipts.at(0).result==0 && env.beginFrame(13).planetCount==2);
            frame=env.beginFrame(13.5);require(frame.planetaryLightDir[1]==EnvVec3{0,-1,0} && frame.planetaryLightDir[2]==EnvVec3{} && frame.planetaryLightColor[2]==EnvVec4{});
            int32_t layer0=-1,layer1=-1;float relative=0;
            require(selectHemisphereLayers(8,.62f,layer0,layer1,relative) && layer0==4 && layer1==5 && std::abs(relative-.66f)<1e-5f);
            require(selectHemisphereLayers(8,.5f,layer0,layer1,relative) && layer0==4 && layer1==3);
            require(!selectHemisphereLayers(1,.5f,layer0,layer1,relative) && !selectHemisphereLayers(8,-1,layer0,layer1,relative));
            // Duplicate create keeps the older object in creation order and points the map at the new one.
            env.dispatch({windCreate});require(env.requests().registry().duplicateCreates()==1);
            // The numeric baseline API keeps working with the registry active; the fog object still wins.
            render::LinearFogUpdate baselineFog;baselineFog.fields=0x40;baselineFog.density=.25f;env.fog(baselineFog);
            require(env.baseline().fogParams[2]==.25f && env.snapshot().fogParams[2]==.75f);
            // Lights: LightManagerSetup palette recovered; the other ids are reported, not applied.
            LightRequestManager lights;LightRequest setup;setup.type=light_request::managerSetup;setup.header.mask=0x21;setup.setup.color0={.1f,.3f,.1f,.7f};setup.setup.lerpFrequency=5;
            LightRequest spherical;spherical.type=light_request::spherical;spherical.header.receipt=true;
            const auto lightResult=lights.dispatch({setup,spherical});
            require(lights.palette().color0[3]==.7f && lights.palette().lerpFrequency==5 && lightResult.receipts.size()==1 && lightResult.receipts[0].unrecovered && lights.unrecovered().at(0x5e)==1);
            // Java helpers and the driver over the compiled original data.
            require(jei::fromEuler(0,0,0)==EnvQuat{0,0,0,1});
            {const auto q=jei::fromEuler(.3f,.2f,.1f);const auto e=jei::toEuler(q);require(std::abs(e[0]-.3f)<1e-5f && std::abs(e[1]-.2f)<1e-5f && std::abs(e[2]-.1f)<1e-5f);}
            JavaIntHashMap<int> order;order.put(18,1);order.put(1,2);order.put(0x50002,3);require(order.ordered()[0].first==1 && order.ordered()[2].first==0x50002);
            const auto environmentData=readEnvironmentData(readAsset(df64path::port()/L"out/assets/environment_data.bin"));
            require(environmentData.areas.size()==1025 && environmentData.areas.count(1) && !environmentData.defaultRecords.empty());
            EnvironmentClientDriver driver(environmentData);
            require(driver.timeOfDay(0)==50400 && driver.timeOfDay(86400.0/8)==50400);
            EnvironmentState driven;driven.requests().camera(driver.cameraGuid(),0,1);driver.cameraReady(true);
            for(int tick=0;tick<4;++tick)for(const auto& receipt:driven.dispatch(driver.tick(tick*0.1)).receipts)require(receipt.result==0);
            const auto& drivenFrame=driven.beginFrame(0.4);
            constexpr uint32_t expected=env_present::fog|env_present::atmosphere|env_present::wind|env_present::planets|env_present::environmentMap|env_present::hemisphere;
            // 14:00 game time is day: Java aqk.l hides the stardome (ayd.bT(false)), so its sky object is created and removed again.
            require((drivenFrame.present&expected)==expected && !(drivenFrame.present&env_present::sky) && drivenFrame.planetCount==4 && drivenFrame.windParams[3]==.15f && drivenFrame.environmentMap=="env_map.dds");
            EnvironmentAreaServer server(environmentData,0);
            AreaMembership enter;enter.mode=0;enter.areaId=100;enter.client=makeEnvGuid(0,1,1);
            const auto update=server.membership(enter);require(update && update->areaId==100 && !update->records.empty() && update->periodEnd==3600);
            driver.receive(*update);driver.clientArea(100);
            for(int tick=4;tick<8;++tick)driven.dispatch(driver.tick(tick*0.1));
            require(driver.crossFading());
            WeatherSet weather;weather.areaIds={100};weather.configs.resize(1);weather.configs[0].fogMultiplier=.5f;
            require(server.weatherSet(weather).size()==1);
        }
        {   // Original level streaming (compile-only so far): camera spheres, selection and amortizer.
            auto camera=CameraLoadSpheres::javaDefaults();
            require(camera.soiRadius==650.f && camera.loadRadius==575.f && std::fabs(camera.recalibration-14.375f)<1e-3f);
            require(camera.monitor({0,0,0}) && !camera.monitor({10,0,0}) && camera.monitor({20,0,0}) && camera.loadCenter[0]==20.f);
            CameraLoadSpheres clamp;clamp.create(100,0.1f,1,2);require(clamp.recalibration==5.f);   // SOI 10 <= 100 -> SOI/2
            std::vector<std::vector<uint8_t>> present(3);std::vector<bool> pageReady{true,true,false};
            WorldLevelDatabase db({},{[&](size_t l,size_t i){require(!present[l][i]);present[l][i]=1;},[&](size_t l,size_t i){present[l][i]=0;},
                [&](size_t l){return bool(pageReady[l]);},[&](size_t){return false;}});
            const uint32_t counts[3]{40,40,40};
            for(size_t l=0;l<3;++l){present[l].assign(counts[l],0);db.registerLevel("p"+std::to_string(l)+".lvl",{{l*1500.f,0,0},400},counts[l]);}
            CameraLoadSpheres viewer;viewer.create(500,1.3f,1.15f,.025f);viewer.monitor({0,0,0});
            LevelFrameClock clock;clock.totalTime=0;db.update(viewer,clock);
            require(db.current().size()==1 && db.adding()==1 && db.loadRadius()==575.f*1.1f);
            clock.totalTime=0.02;db.amortize(clock);   // 250/s * 0.02 s = 5 objects for the single pending level
            require(std::count(present[0].begin(),present[0].end(),1)==5);
            for(int run=0;run<200 && db.busy();++run){clock.totalTime+=1.0/64;db.amortize(clock);}
            require(!db.busy() && std::count(present[0].begin(),present[0].end(),1)==40);
            viewer.monitor({1000,0,0});clock.totalTime+=1.0/64;db.update(viewer,clock);
            require(db.current().size()==2 && std::count(present[0].begin(),present[0].end(),1)==40);   // p0: 1000 <= 400+632.5 keeps it
            viewer.monitor({2200,0,0});clock.totalTime+=1.0/64;db.update(viewer,clock);
            require(std::count(present[0].begin(),present[0].end(),1)==0 && db.current().count(2)==1);   // immediate removal of p0
            for(int run=0;run<50;++run){clock.totalTime+=1.0/64;db.amortize(clock);}
            require(std::count(present[2].begin(),present[2].end(),1)==0 && db.stats().deferredForPage>0);   // waits for its page
            pageReady[2]=true;for(int run=0;run<200 && db.busy();++run){clock.totalTime+=1.0/64;db.amortize(clock);}
            require(std::count(present[2].begin(),present[2].end(),1)==40);
        }
        physicsChecks();
        std::cout<<"PASS "<<checks<<" geometry and world-binding assertions: exact fields, round-trip, truncations and malformed inputs\n";
        return 0;
    } catch(const std::exception& e) { std::cerr<<e.what()<<"\n"; return 1; }
}

