// Audit 3 wave 3 packages W3-C (L3-22 sensor cadence, L3-11 terrain residency) and W3-E (L3-08 animation audio
// controllers). Real data under 64bit\Client\data\dev\dfdata and rebuild64\out\assets is read only.
#include "middleware/sensor_cadence.hpp"
#include "terrain_residency.hpp"
#include "animation_audio_controller.hpp"
#include <chrono>
#include <cstdio>
#include <iostream>
#include "df64_paths.hpp"
using namespace df64;
namespace {
int checks=0;
void check(bool value,const std::string& why){++checks;if(!value)throw std::runtime_error("FAILED: "+why);}
using Mat=std::array<float,16>;
Mat multiply(const Mat& a,const Mat& b){Mat r{};for(size_t i=0;i<4;++i)for(size_t j=0;j<4;++j){float s=0;for(size_t k=0;k<4;++k)s+=a[i*4+k]*b[k*4+j];r[i*4+j]=s;}return r;}
// world_stream11.cpp perspectiveCamera (row-vector LH view * D3DXMatrixPerspectiveFovLH).
Mat camera(std::array<float,3> eye,std::array<float,3> target,float zn=1,float zf=500){
    const auto norm=[](std::array<float,3> v){const float l=std::sqrt(v[0]*v[0]+v[1]*v[1]+v[2]*v[2]);return std::array<float,3>{v[0]/l,v[1]/l,v[2]/l};};
    const auto cross=[](std::array<float,3> a,std::array<float,3> b){return std::array<float,3>{a[1]*b[2]-a[2]*b[1],a[2]*b[0]-a[0]*b[2],a[0]*b[1]-a[1]*b[0]};};
    const auto dot=[](std::array<float,3> a,std::array<float,3> b){return a[0]*b[0]+a[1]*b[1]+a[2]*b[2];};
    const auto z=norm({target[0]-eye[0],target[1]-eye[1],target[2]-eye[2]}),x=norm(cross({0,1,0},z)),y=cross(z,x);
    Mat view={x[0],y[0],z[0],0,x[1],y[1],z[1],0,x[2],y[2],z[2],0,-dot(x,eye),-dot(y,eye),-dot(z,eye),1};
    const float h=1.0f/std::tan(.785398f*.5f),w=h/1.6f;Mat p{};p[0]=w;p[5]=h;p[10]=zf/(zf-zn);p[11]=1;p[14]=-zn*zf/(zf-zn);return multiply(view,p);}
void sensorCadence(){
    std::cout<<"L3-22 sensor evaluations per second (10 s simulated, one combat tick per frame):\n  fps      before(per frame)  after(60 Hz cadence)\n";
    for(double fps:{30.0,60.0,144.0,300.0,408.0,706.0,870.0,2234.0}){
        mw::SensorCadence before(0),after(60);uint64_t b=0,a=0;const int frames=static_cast<int>(fps*10);
        for(int f=0;f<frames;++f){const double now=100.0+f/fps;if(before.due(now))++b;if(after.due(now))++a;}
        char line[128];std::snprintf(line,sizeof line,"  %6.0f   %8.1f           %8.1f\n",fps,b/10.0,a/10.0);std::cout<<line;
        check(b==static_cast<uint64_t>(frames),"rate 0 evaluates every frame");
        const double expected=std::min(fps,60.0);check(std::fabs(a/10.0-expected)<=1.0,"cadence rate at "+std::to_string(fps)+" fps");
    }
    // Jittered frame times (1-5 ms) keep the 60 Hz average; a 200 ms stall does not burst.
    mw::SensorCadence c(60);uint64_t n=0;double t=0;uint32_t r=12345;for(int i=0;i<5000;++i){r=r*1103515245u+12345u;t+=.001+(r>>16)%4000/1e6;if(c.due(t))++n;}
    check(std::fabs(n/t-60)<1.5,"jittered frames average 60 Hz");
    mw::SensorCadence s(60);s.due(0);check(!s.due(.005),"inside the period");check(s.due(.2),"after a stall");check(!s.due(.201),"no burst after a stall");
    mw::SensorCadence back(60);back.due(50);check(back.due(10),"clock reset resynchronises");
}
void eyeExtraction(){
    for(auto e:{std::array<float,3>{3720.3f,229.2f,-2002.3f},std::array<float,3>{0,0,0},std::array<float,3>{-8000,40,12000}}){
        const auto eye=eyeFromViewProjection(camera(e,{e[0]+10,e[1]-2,e[2]+3}));check(eye.has_value(),"eye extracted");
        for(int i=0;i<3;++i)check(std::fabs((*eye)[i]-e[i])<.05f+std::fabs(e[i])*2e-5f,"eye component "+std::to_string(i));}
}
const std::filesystem::path data=df64path::data();
void terrainResidency(){
    std::vector<std::string> tiles;for(const auto& f:std::filesystem::directory_iterator(data/L"mesh"))if(f.path().extension()==L".ter"){tiles.push_back(f.path().filename().string());if(tiles.size()==6)break;}
    check(tiles.size()==6,"six real terrain tiles");
    const auto vp=camera({0,0,0},{0,0,1});
    // One tile load = what the render thread paid for every returning tile before (read + parse + prepare).
    double worst=0,total=0;for(const auto& t:tiles){const auto s=std::chrono::steady_clock::now();auto l=loadTerrainTile(data/L"mesh",t);check(l->error.empty(),"tile loads: "+t);
        const double ms=std::chrono::duration<double,std::milli>(std::chrono::steady_clock::now()-s).count();worst=std::max(worst,ms);total+=ms;}
    std::cout<<"L3-11 terrain tile read+parse+prepare on this PC: mean "<<total/tiles.size()<<" ms, worst "<<worst<<" ms per tile\n";
    // Fast camera turn at 400 fps: the tile set is visible 10 frames, behind the camera 40 frames (100 ms), visible again.
    const auto spin=[&](TerrainResidencyOptions o){TerrainResidency r(data/L"mesh",o);double t=0;uint64_t frame=1;
        for(int cycle=0;cycle<5;++cycle)for(int f=0;f<50;++f,++frame,t+=1/400.0){r.beginFrameAt(vp,frame,t);
            if(f<10)for(const auto& name:tiles)(void)r.visible(name,{-1e6f,0,-1e6f,1e6f,0,1e6f});(void)r.endFrame();}
        return r.stats();};
    TerrainResidencyOptions legacy;const auto a=spin(legacy);
    TerrainResidencyOptions timed;timed.timeBased=true;const auto b=spin(timed);
    std::cout<<"  fast spin (5 turns, 6 tiles): legacy reads "<<a.syncLoads<<", evictions "<<a.evictions<<"; time law reads "<<b.syncLoads<<", evictions "<<b.evictions<<"\n";
    check(a.syncLoads==30&&a.evictions>=24,"legacy law re-reads every returning tile");
    check(b.syncLoads==6&&b.evictions==0,"time law keeps tiles across a 100 ms turn");
    // Time law still evicts after the unseen time; the frame rule is still required.
    {TerrainResidency r(data/L"mesh",timed);r.beginFrameAt(vp,1,0);(void)r.visible(tiles[0],{0,0,0,1,1,1});(void)r.endFrame();
     r.beginFrameAt(vp,2,1.0);check(r.endFrame().empty(),"kept at 1 s");r.beginFrameAt(vp,3,2.5);check(r.endFrame().empty(),"frame rule still applies (2 frames)");
     r.beginFrameAt(vp,9,2.6);const auto e=r.endFrame();check(e.size()==1&&e[0]==tiles[0],"evicted after 2 s and 4 frames");}
    // Byte budget: longest unseen first, never the current visible set.
    {TerrainResidencyOptions o=timed;o.budgetBytes=1;TerrainResidency r(data/L"mesh",o);
     r.beginFrameAt(vp,1,0);(void)r.visible(tiles[0],{0,0,0,1,1,1});(void)r.endFrame();
     r.beginFrameAt(vp,2,.1);(void)r.visible(tiles[1],{0,0,0,1,1,1});const auto e=r.endFrame();check(e.size()==1&&e[0]==tiles[0],"budget evicts the unseen tile only");
     check(r.resident(tiles[1]),"visible tile kept over budget");}
    // Worker: a far visible tile is requested, not waited for; it is adopted once ready. Near tiles are synchronous.
    {TerrainResidencyOptions o=timed;o.asyncLoad=true;o.prefetchRadius=100;TerrainResidency r(data/L"mesh",o);
     const std::array<float,6> far{5000,0,5000,5100,10,5100},near{-10,0,-10,10,10,10};
     r.beginFrameAt(vp,1,0);const auto v=r.visible(tiles[0],far);check(!v.draw&&!v.adopt,"far tile deferred");
     const auto n=r.visible(tiles[1],near);check(n.draw&&n.adopt&&n.adopt->error.empty(),"near tile synchronous");(void)r.endFrame();
     bool adopted=false;for(uint64_t f=2;f<2000&&!adopted;++f){r.beginFrameAt(vp,f,f*.001);const auto w=r.visible(tiles[0],far);adopted=w.draw&&w.adopt;(void)r.endFrame();
         if(!adopted)std::this_thread::sleep_for(std::chrono::milliseconds(2));}
     check(adopted,"far tile adopted from the worker");check(r.stats().deferredDraws>=1&&r.stats().asyncLoads==1,"async counters");
     // Prefetch ring: tiles inside the radius load on the worker without being visible.
     std::vector<TerrainTileRef> ring;for(size_t i=2;i<5;++i)ring.push_back({&tiles[i],{-10.f*i,0,-10,10.f*i,10,10}});
     size_t got=0;for(uint64_t f=2000;f<6000&&got<3;++f){r.beginFrameAt(vp,f,2+f*.001);got+=r.prefetch(ring).size();(void)r.endFrame();if(got<3)std::this_thread::sleep_for(std::chrono::milliseconds(1));}
     check(got==3,"prefetch adopts the ring");for(size_t i=2;i<5;++i)check(r.resident(tiles[i]),"ring tile resident");
     r.beginFrameAt(vp,9000,600);(void)r.prefetch(ring);const auto e=r.endFrame();
     for(size_t i=2;i<5;++i)check(r.resident(tiles[i]),"ring tiles are kept while near the eye");(void)e;check(!r.resident(tiles[0])&&!r.resident(tiles[1]),"unseen tiles outside the ring expire");}
}
void animationAudio(){
    using namespace animation_audio;
    check(normalizeTextureName("Dir\\Sub/Tex_Grass01.DDS")=="tex_grass01","012cf5d0 normalization");
    const auto xml=readAsset(data/L"xml/texgroups/tg_config.xml");const auto tg=std::make_shared<const Texgroups>(Texgroups::parse(std::string(xml.begin(),xml.end())));
    std::cout<<"L3-08 texgroups: "<<tg->groups()<<" groups, "<<tg->textures()<<" textures\n";
    check(tg->groups()==12&&tg->textures()>100,"tg_config.xml parsed");check(tg->group("tex_prop_metal_mahirim001_25")=="metal","texture -> texgroup");check(tg->group("no_such_texture").empty(),"unknown texture -> no group");
    // Real terrain: dominant texture of every 997th face of one tile resolves through the terrain material table.
    {const TerrainMaterials materials(readAsset(df64path::port()/L"out\\assets\\terrain_materials.bin"));
     const auto t=readTerrain(readAsset(data/L"mesh/terrain_a05.ter"));std::map<std::string,size_t> groups;size_t named=0,faces=0;
     for(uint32_t face=0;face*3+2<t.indices.size();face+=997){++faces;std::string w;const auto name=terrainFootstepTexture(t,face,materials,w);if(!name.empty())++named;
         const auto g=tg->group(normalizeTextureName(name));++groups[g.empty()?"(default)":g];}
     std::cout<<"  terrain_a05.ter: "<<named<<"/"<<faces<<" sampled faces named;";for(const auto& [g,n]:groups)std::cout<<" "<<g<<"="<<n;std::cout<<"\n";
     check(named==faces,"every sampled terrain face resolves to a texture");}
    // Controller law with a walking actor: track phase advances 1.0 per second (duration 1 s), Left .0 / Right .5.
    struct Sound {uint64_t id;std::array<float,3> at;double t;};std::vector<Sound> played;std::vector<uint64_t> stopped;
    double phase=0,now=0;uint32_t ms=0;std::array<float,3> pos{10,5,10};std::string surface="tex_prop_metal_mahirim001_25.dds";int probes=0;
    MsvcRand rng;
    ControllerHost h;
    h.animation=[&](uint64_t o,double& blend,std::vector<Track>& tracks){if(o!=77)return false;blend=0;Track t;t.name="normal_walk_forward";t.present=t.enabled=true;t.priority=0;t.weight=1;t.duration=1;t.position=phase;tracks={t};return true;};
    h.position=[&](uint64_t o,std::array<float,3>& p){if(o!=77)return false;p=pos;return true;};
    h.probe=[&](const std::array<float,3>& origin,float length)->std::optional<std::string>{++probes;check(std::fabs(origin[1]-(pos[1]+1.8f))<1e-4f&&std::fabs(length-2.3f)<1e-5f,"probe ray from y+Height, length Height+.5");return surface;};
    h.play=[&](uint64_t s,const std::array<float,3>& p,double t){played.push_back({s,p,t});return s<1000;};
    h.stop=[&](uint64_t s){stopped.push_back(s);};h.milliseconds=[&]{return ms;};h.random=[&]{return rng();};
    Controllers aac(h);
    check(aac.sets(5,Rule{})==-1&&aac.materialSounds(5,"default",{1},0)==-1,"missing controller -1");
    check(aac.create(5,77,1.8f,tg)==0,"create");
    Rule rule;rule.sets={"normal_walk_forward"};rule.thresholds={0.0f,.5f,-1,-1};rule.probability=100;rule.type=0;check(aac.sets(5,rule)==0,"sets");
    check(aac.materialSounds(5,"default",{11,12,13,14},0)==0&&aac.materialSounds(5,"metal",{21,22,23,24},0)==0&&aac.materialSounds(5,"wood",{31,32},0)==0,"buckets");
    check(stopped.size()==10,"012cef40: bucket sounds leave the scenegraph at registration");stopped.clear();
    for(int f=0;f<=600;++f){now=f/60.0;ms=static_cast<uint32_t>(f*1000/60);phase=std::fmod(now,1.0);aac.tick(now);}   // 10 s walking at 60 fps
    std::cout<<"  10 s walk (1 s cycle, Left 0 / Right .5, probability 100): "<<played.size()<<" footsteps, "<<probes<<" probes\n";
    check(played.size()>=18&&played.size()<=20,"two footsteps per walk cycle");
    check(probes==1,"one probe: the actor did not move after the first probe (012cffc0)");
    // Before the first probe (1.5-3 s) the cached material is empty -> "default" bucket; after it, the metal texgroup.
    bool seenMetal=false;for(const auto& s:played){const bool metal=s.id>=21&&s.id<=24,dflt=s.id>=11&&s.id<=14;check(metal||dflt,"metal or default bucket");
        if(metal)seenMetal=true;else check(!seenMetal,"default only before the probe");check(s.at==pos,"sound placed at the actor");}
    check(seenMetal&&played.front().id<=14,"default first, metal after the probe");
    for(size_t i=1;i<played.size();++i)if((played[i].id>=21)==(played[i-1].id>=21))check(played[i].id!=played[i-1].id,"012cee50 no immediate repeat");
    check(stopped.size()==4&&stopped[0]==11,"default bucket stopped when the metal bucket takes over");stopped.clear();
    // The actor moves onto an unmapped surface: the next probe switches to the default bucket and stops the metal one.
    played.clear();pos={11,5,10};surface="tex_unknown_ground.dds";
    for(int f=601;f<=900;++f){now=f/60.0;ms=static_cast<uint32_t>(f*1000/60);phase=std::fmod(now,1.0);aac.tick(now);}
    check(probes>=1,"moved actor probed at the probe time");check(!played.empty()&&played.back().id>=11&&played.back().id<=14,"default bucket after the surface change");
    check(stopped.size()==4&&stopped[0]==21,"previous bucket stopped when the bucket changes");
    // A rule-less set / idle phase plays nothing; remove() is 0 and idempotent.
    check(aac.remove(5)==0&&aac.remove(5)==0&&aac.size()==0,"remove");
    // Live order (sfmiddleware64_client.log 2026-10-31): 0x576 for an object arrives BEFORE the object's 0xad assemble, then
    // 0x56e / 0x571 for the controller. The controller must exist (so the rules and buckets register) and start playing
    // once the actor is assembled. Before the fix the engine refused the 0x576 and every later request failed (-1).
    {bool assembled=false;double ph=0;std::vector<uint64_t> heard;
     ControllerHost live;
     live.animation=[&](uint64_t o,double& blend,std::vector<Track>& tracks){if(o!=88||!assembled)return false;blend=0;Track t;t.name="neutral_walk_forward";t.present=t.enabled=true;t.priority=0;t.weight=1;t.duration=1;t.position=ph;tracks={t};return true;};
     live.position=[&](uint64_t o,std::array<float,3>& p){if(o!=88||!assembled)return false;p={3,1,3};return true;};
     live.probe=[&](const std::array<float,3>&,float)->std::optional<std::string>{return std::string("tex_prop_metal_mahirim001_25.dds");};
     live.play=[&](uint64_t s,const std::array<float,3>&,double){heard.push_back(s);return true;};live.stop=[](uint64_t){};
     uint32_t t=0;live.milliseconds=[&]{return t;};MsvcRand r2;live.random=[&]{return r2();};
     Controllers order(live);
     check(order.create(6,88,1.8f,tg)==0&&order.size()==1,"0x576 before the object exists creates the controller");
     Rule walk;walk.sets={"neutral_walk_forward"};walk.thresholds={0.0f,.5f,-1,-1};walk.probability=100;walk.type=0;
     check(order.sets(6,walk)==0&&order.materialSounds(6,"default",{41,42,43,44},0)==0&&order.materialSounds(6,"metal",{51,52,53,54},0)==0,"0x56e / 0x571 find the waiting controller");
     for(int f=0;f<=120;++f){ph=std::fmod(f/60.0,1.0);t=static_cast<uint32_t>(f*1000/60);order.tick(f/60.0);}
     check(heard.empty()&&order.stats().evaluations==0&&order.stats().objectMissing>0,"no evaluation while the object is not assembled");
     assembled=true;
     for(int f=121;f<=721;++f){ph=std::fmod(f/60.0,1.0);t=static_cast<uint32_t>(f*1000/60);order.tick(f/60.0);}
     const auto& st=order.stats();bool metal=false;for(auto s:heard)if(s>=51&&s<=54)metal=true;
     std::cout<<"  live order (0x576 before 0xad): controllers "<<order.size()<<", evaluations "<<st.evaluations<<", phase triggers "<<st.triggers<<", sounds started "<<st.plays<<", material probes "<<st.probes<<"\n";
     check(st.evaluations>0&&st.triggers>0&&st.plays>=18&&metal,"footsteps play once the actor is assembled (metal texgroup after the probe)");}
}
}
int main()try{
    sensorCadence();eyeExtraction();terrainResidency();animationAudio();
    std::cout<<"w3 audit tests: "<<checks<<" checks passed\n";return 0;
}catch(const std::exception& e){std::cerr<<e.what()<<"\n";return 1;}
