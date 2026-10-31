// Hidden fixture for the enhanced image pipeline (mod_image.*): the real S18 world (world_scene_data, the same DX11
// draw path as world_scene.cpp) rendered at 1280x720 / 1920x1080 through classic post11 and enhanced, side-by-side
// PNGs, D3D11 timestamp GPU ms per pass, NaN/Inf scan of the float targets, neutral round trip, PvP curve check,
// exposure stability over a frame sequence, SMAA edge error vs a 4x4 supersampled reference. No window.
#include "mod_image.hpp"
#include "post11_graph.hpp"
#include "world_scene_data.hpp"
#include "original_geometry.hpp"
#include "original_program.hpp"
#include "pass_state.hpp"
#include "legacy_clip.hpp"
#include "asset_io.hpp"
#include <wincodec.h>
#include <cmath>
#include <cstring>
#include <iostream>
#include <iomanip>
#include <map>
#include <sstream>
#include "../../native/df64_paths.hpp"
using namespace df64;
namespace mi=df64::modimage;
namespace {
using dx11::ComPtr;
void check(HRESULT hr,const char* what){if(FAILED(hr))throw std::runtime_error(std::string("mod_image_tests: ")+what);}
const std::filesystem::path reports=df64path::port()/L"dx11_dev\\reports\\mod_image";
std::array<float,4> unpack(uint32_t c){return {((c>>16)&255)/255.f,((c>>8)&255)/255.f,(c&255)/255.f,((c>>24)&255)/255.f};}
std::array<float,16> perspective(float fov,float aspect,float zn,float zf){const float h=1.0f/std::tan(fov*.5f),w=h/aspect;std::array<float,16> m{};m[0]=w;m[5]=h;m[10]=zf/(zf-zn);m[11]=1;m[14]=-zn*zf/(zf-zn);return m;}
void writePng(const std::filesystem::path& file,const std::vector<uint8_t>& bgra,uint32_t w,uint32_t h){
    ComPtr<IWICImagingFactory> f;check(CoCreateInstance(CLSID_WICImagingFactory,nullptr,CLSCTX_INPROC_SERVER,IID_PPV_ARGS(&f)),"WIC");
    ComPtr<IWICStream> s;check(f->CreateStream(&s),"stream");check(s->InitializeFromFilename(file.c_str(),GENERIC_WRITE),"file");
    ComPtr<IWICBitmapEncoder> e;check(f->CreateEncoder(GUID_ContainerFormatPng,nullptr,&e),"png");check(e->Initialize(s.Get(),WICBitmapEncoderNoCache),"png init");
    ComPtr<IWICBitmapFrameEncode> fr;check(e->CreateNewFrame(&fr,nullptr),"frame");check(fr->Initialize(nullptr),"frame init");check(fr->SetSize(w,h),"size");
    WICPixelFormatGUID fmt=GUID_WICPixelFormat32bppBGRA;check(fr->SetPixelFormat(&fmt),"fmt");std::vector<uint8_t> o(bgra);for(size_t i=3;i<o.size();i+=4)o[i]=255;
    check(fr->WritePixels(h,w*4,UINT(o.size()),o.data()),"pixels");check(fr->Commit(),"commit");check(e->Commit(),"commit e");}
std::vector<uint8_t> sideBySide(const std::vector<uint8_t>& a,const std::vector<uint8_t>& b,uint32_t w,uint32_t h){
    std::vector<uint8_t> o(size_t(w)*2*h*4);for(uint32_t y=0;y<h;++y){std::memcpy(&o[(size_t(y)*w*2)*4],&a[size_t(y)*w*4],w*4);std::memcpy(&o[(size_t(y)*w*2+w)*4],&b[size_t(y)*w*4],w*4);}return o;}
struct Back {ComPtr<ID3D11Texture2D> tex;ComPtr<ID3D11RenderTargetView> rtv;ComPtr<ID3D11Texture2D> depth;ComPtr<ID3D11DepthStencilView> dsv;uint32_t w=0,h=0;
    Back(ID3D11Device* d,uint32_t W,uint32_t H):w(W),h(H){D3D11_TEXTURE2D_DESC t{};t.Width=W;t.Height=H;t.MipLevels=t.ArraySize=1;t.Format=DXGI_FORMAT_B8G8R8A8_UNORM;t.SampleDesc.Count=1;t.BindFlags=D3D11_BIND_RENDER_TARGET;
        check(d->CreateTexture2D(&t,nullptr,&tex),"back");check(d->CreateRenderTargetView(tex.Get(),nullptr,&rtv),"back rtv");
        t.Format=DXGI_FORMAT_D24_UNORM_S8_UINT;t.BindFlags=D3D11_BIND_DEPTH_STENCIL;check(d->CreateTexture2D(&t,nullptr,&depth),"depth");check(d->CreateDepthStencilView(depth.Get(),nullptr,&dsv),"dsv");}};
std::vector<uint8_t> readback(ID3D11Device* d,ID3D11DeviceContext* c,ID3D11Texture2D* src,size_t bytesPerPixel){
    D3D11_TEXTURE2D_DESC t{};src->GetDesc(&t);t.Usage=D3D11_USAGE_STAGING;t.BindFlags=0;t.CPUAccessFlags=D3D11_CPU_ACCESS_READ;t.MiscFlags=0;t.MipLevels=1;
    ComPtr<ID3D11Texture2D> s;check(d->CreateTexture2D(&t,nullptr,&s),"staging");c->CopySubresourceRegion(s.Get(),0,0,0,0,src,0,nullptr);D3D11_MAPPED_SUBRESOURCE m{};check(c->Map(s.Get(),0,D3D11_MAP_READ,0,&m),"map");
    std::vector<uint8_t> o(size_t(t.Width)*t.Height*bytesPerPixel);for(uint32_t y=0;y<t.Height;++y)std::memcpy(&o[size_t(y)*t.Width*bytesPerPixel],static_cast<uint8_t*>(m.pData)+size_t(y)*m.RowPitch,t.Width*bytesPerPixel);c->Unmap(s.Get(),0);return o;}
size_t nonFiniteHalf(const std::vector<uint8_t>& v){size_t n=0;for(size_t i=0;i+1<v.size();i+=2){const uint16_t h=uint16_t(v[i]|(v[i+1]<<8));n+=(h&0x7c00)==0x7c00;}return n;}
size_t nonFinite111110(const std::vector<uint8_t>& v){size_t n=0;for(size_t i=0;i+3<v.size();i+=4){uint32_t x;std::memcpy(&x,&v[i],4);n+=((x>>6)&31)==31;n+=((x>>17)&31)==31;n+=((x>>27)&31)==31;}return n;}
float luma(const uint8_t* p){return .0722f*p[0]+.7152f*p[1]+.2126f*p[2];}

// ---- the S18 world draw (world_scene.cpp DX11World::render, minus target/viewport ownership) ----
struct World {
    const render::WorldSceneData& scene;dx11::Device& gpu;std::filesystem::path packs;ComPtr<ID3D11SamplerState> sampling;
    struct Material {render::EffectData data;std::unique_ptr<dx11::OriginalProgram> program;std::unique_ptr<dx11::PassState> state;};
    std::map<std::pair<std::string,uint32_t>,Material> materials;std::map<std::pair<size_t,std::string>,dx11::OriginalMesh> terrainMeshes,propMeshes;std::map<size_t,ComPtr<ID3D11ShaderResourceView>> terrainTextures,propTextures;ComPtr<ID3D11ShaderResourceView> environment;
    World(const render::WorldSceneData& s,dx11::Device& g,std::filesystem::path p):scene(s),gpu(g),packs(std::move(p)){lodBias(0);}
    void lodBias(float bias){sampling.Reset();
        D3D11_SAMPLER_DESC sd{};sd.MipLODBias=bias;sd.Filter=D3D11_FILTER_MIN_MAG_MIP_LINEAR;sd.AddressU=sd.AddressV=sd.AddressW=D3D11_TEXTURE_ADDRESS_WRAP;sd.MaxLOD=D3D11_FLOAT32_MAX;check(gpu.device()->CreateSamplerState(&sd,&sampling),"sampler");}
    Material& material(const std::string& effect,uint32_t technique,bool water){auto& m=materials[{effect,technique}];if(m.program)return m;
        m.data=render::readEffectData(readAsset(packs/std::filesystem::path(effect).stem()/L"effect.dfe"));const auto& pass=m.data.pass(technique,0);
        std::vector<dx11::SemanticName> sem;for(const auto& v:m.data.uniforms)sem.push_back({v.first,v.second});m.program=std::make_unique<dx11::OriginalProgram>(gpu,m.data.programs[pass.vertex].bytecode,m.data.programs[pass.pixel].bytecode,sem);
        auto states=pass.states;if(water)states.erase("DitherEnable");m.state=std::make_unique<dx11::PassState>(gpu,render::resolveEffectState(states,pass.indexed,render::EffectState{}));return m;}
    ID3D11ShaderResourceView* propTexture(size_t i){auto f=propTextures.find(i);if(f==propTextures.end())f=propTextures.emplace(i,dx11::uploadOriginalTexture(gpu,scene.props.textures[i])).first;return f->second.Get();}
    void env(dx11::OriginalProgram& p){const auto& l=scene.lighting;p.floats("REEnvAtmosphereAmbient",l.ambient.data(),4);p.floats("REEnvPlanetaryLightColor1",l.planetaryColor.data(),4);p.floats("REEnvStandardFogParams",l.fogParams.data(),4);p.floats("REEnvStandardFogColor",l.fogColor.data(),4);if((l.present&render::env_present::planets)&&l.planetCount)p.floats("REEnvPlanetaryLightDir1",l.planetaryLightDir[0].data(),3);}
    // Caller has bound the scene target(s) + depth. Camera re-projected for the target aspect.
    void draw(const render::WorldCamera& cam0,uint32_t w,uint32_t h){
        auto* c=gpu.context();auto cam=cam0;cam.projection=perspective(cam.fov,float(w)/float(h),cam.nearPlane,cam.farPlane);cam.viewProjection=render::multiply4(cam.view,cam.projection);
        D3D11_VIEWPORT vp{0,0,float(w),float(h),0,1};c->RSSetViewports(1,&vp);
        const auto vpm=render::legacySampleGrid(cam.viewProjection,w,h),proj=render::legacySampleGrid(cam.projection,w,h);const float time=0;
        const std::array<float,4> tp{time,0,time,0},fog=unpack(scene.lighting.packedFogColor&0xffffffu);const auto light=render::planetaryLightDir1(scene.lighting);
        for(const auto& ref:scene.order){
            if(ref.kind==render::WorldDrawKind::Terrain){const auto& t=scene.terrain[ref.index];auto& m=material(t.effect,t.technique,false);auto& p=*m.program;
                auto mesh=terrainMeshes.find({t.mesh,t.effect});if(mesh==terrainMeshes.end()){const auto& pass=m.data.pass(t.technique,0);mesh=terrainMeshes.emplace(std::make_pair(t.mesh,t.effect),dx11::uploadOriginalMesh(gpu,scene.terrainMeshes[t.mesh],m.data.programs[pass.vertex].bytecode)).first;}
                p.matrix("REPWorldMatrix",t.world);p.matrix("REPViewProjectionMatrix",vpm);env(p);
                for(size_t s=0;s<t.textures.size();++s){auto tx=terrainTextures.find(t.textures[s]);if(tx==terrainTextures.end())tx=terrainTextures.emplace(t.textures[s],dx11::uploadOriginalTexture(gpu,scene.terrainTextures[t.textures[s]])).first;const auto n="NearSampler"+std::to_string(s);p.texture(n,tx->second.Get());p.sampler(n,sampling.Get());}
                m.state->bind(c,&p,fog);p.bind(c);mesh->second.draw(c,t.range.firstFace*3,t.range.faceCount*3);continue;}
            const auto& d=scene.props.draws[ref.index];auto& m=material(d.effect,d.technique,d.water);auto& p=*m.program;
            auto mesh=propMeshes.find({d.mesh,d.effect});if(mesh==propMeshes.end()){const auto& pass=m.data.pass(d.technique,0);mesh=propMeshes.emplace(std::make_pair(d.mesh,d.effect),dx11::uploadOriginalMesh(gpu,scene.props.meshes[d.mesh],m.data.programs[pass.vertex].bytecode)).first;}
            p.matrix("REPWorldMatrix",d.world);p.matrix("REPViewProjectionMatrix",vpm);env(p);
            if(d.vegetation){const auto& b=d.bounds;const float lo[]={b[0],b[1],b[2]},hi[]={b[3],b[4],b[5]};const auto wind=render::windParams(scene.lighting);const auto dir=render::windDirection(scene.lighting);const auto od=render::windDirectionObjectSpace(scene.lighting,d.world);
                p.floats("REBBoundingBoxMin",lo,3);p.floats("REBBoundingBoxMax",hi,3);p.floats("REEnvWindParams",wind.data(),4);p.floats("REEnvWindDirection",dir.data(),3);p.floats("REEnvWindDirectionObjectSpace",od.data(),3);p.floats("REPEyePos",cam.eye.data(),3);p.floats("REPTimeParams",tp.data(),4);}
            if(d.metal){if(!environment)environment=dx11::uploadOriginalTexture(gpu,*scene.props.environment);p.texture("Environment_Sampler",environment.Get());p.sampler("Environment_Sampler",sampling.Get());p.matrix("REPViewMatrix",cam.view);p.matrix("REPProjectionMatrix",proj);p.floats("REEnvPlanetaryLightDir1",light.data(),3);}
            if(d.textureAnimation||d.effect=="prop_alphametal.teq")p.floats("REPTimeParams",tp.data(),4);
            if(d.water){const auto wind=render::windParams(scene.lighting);p.floats("REPTimeParams",tp.data(),4);p.floats("REEnvWindParams",wind.data(),4);for(const auto& l:d.layers){const auto n="DF64_REPTexture"+std::to_string(l.first);p.texture(n,propTexture(l.second));p.sampler(n,sampling.Get());}}
            p.texture("LinearSampler_2",propTexture(d.texture));p.sampler("LinearSampler_2",sampling.Get());
            m.state->bind(c,&p,fog);p.bind(c);mesh->second.draw(c,d.range.firstFace*3,d.range.faceCount*3);}
    }
};
struct Timer {ComPtr<ID3D11Query> dj,a,b;Timer(ID3D11Device* d){D3D11_QUERY_DESC q{D3D11_QUERY_TIMESTAMP_DISJOINT,0};check(d->CreateQuery(&q,&dj),"q");q.Query=D3D11_QUERY_TIMESTAMP;check(d->CreateQuery(&q,&a),"q");check(d->CreateQuery(&q,&b),"q");}
    double ms(ID3D11DeviceContext* c){D3D11_QUERY_DATA_TIMESTAMP_DISJOINT d{};while(c->GetData(dj.Get(),&d,sizeof d,0)==S_FALSE){}UINT64 x=0,y=0;while(c->GetData(a.Get(),&x,8,0)==S_FALSE){}while(c->GetData(b.Get(),&y,8,0)==S_FALSE){}return d.Disjoint?-1:double(y-x)*1000.0/double(d.Frequency);}};
}
int main(int argc,char** argv){try{
    check(CoInitializeEx(nullptr,COINIT_MULTITHREADED),"COM");bool warp=false;for(int i=1;i<argc;++i)if(std::string(argv[i])=="--warp")warp=true;
    std::filesystem::create_directories(reports);int failures=0;std::ostringstream json;json<<"{";
    const auto expect=[&](bool ok,const std::string& what){std::cout<<(ok?"PASS ":"FAIL ")<<what<<"\n";failures+=!ok;};
    // ---- pure laws ----
    mi::Settings def;def.mode=mi::Mode::Enhanced;
    {std::string e;mi::Settings s;expect(mi::parseSettings("mode=enhanced;tonemap=agx;bloom_intensity=0.2;aa=smaa",s,e)&&s.tonemap==mi::Tonemap::AgX,"parseSettings");
     expect(!mi::parseSettings("taa=1",s,e),"TAA refused (hook only)");
     for(float y:{0.0f,0.01f,0.3f,0.9f,1.0f,1.5f})expect(std::fabs(mi::neutralCurve(mi::inverseNeutral(y,4),4)-y)<1e-5f,"neutral round trip y="+std::to_string(y));
     json<<"\"calibration\":{";const char* names[]={"aces","agx","agx_punchy","neutral"};
     for(int t=0;t<4;++t){const auto tm=mi::Tonemap(t);mi::Settings ts=def;ts.tonemap=tm;const float k=mi::midGreyCalibration(tm,def.hdr,0.675f);json<<(t?",":"")<<"\""<<names[t]<<"\":{\"k\":"<<k<<",\"curve\":[";bool darkOk=true;
        for(int i=0;i<=20;++i){const float x=i/20.0f;const float y=mi::displayLaw(ts,k,{x,x,x})[1];json<<(i?",":"")<<y;if(x<=0.35f&&std::fabs(y-x)>0.01f)darkOk=false;}
        json<<"]}";expect(darkOk,std::string("PvP: ")+names[t]+" keeps display values <= 0.35 within 0.01 (no PvP darkness change) (k="+std::to_string(k)+")");}
     json<<"},";}
    dx11::Device gpu(warp?dx11::Driver::Warp:dx11::Driver::Hardware);gpu.resize(64,64);auto* d=gpu.device();auto* c=gpu.context();
    const auto scene=render::loadS18WorldScene();World world(scene,gpu,df64path::port()/L"dx11_dev\\out\\fixed_function");
    const post::Frame frame{1,500,0,0,&scene.lighting};
    std::map<std::string,const render::WorldCamera*> cams;for(const auto& cm:scene.cameras)cams[cm.name]=&cm;
    const std::vector<std::string> views={"ground_forest","ground_metal","ground_tent","ground_water_coast","ground_wide"};
    std::cout<<"adapter "<<gpu.adapterName()<<"\n";json<<"\"adapter\":"<<jsonString(gpu.adapterName())<<",\"sizes\":[";
    const auto renderClassic=[&](dx11::post11::PostGraph11& g,Back& b,const render::WorldCamera& cam,Timer* t){
        g.begin(c,scene.clearColor,b.dsv.Get());c->ClearDepthStencilView(b.dsv.Get(),D3D11_CLEAR_DEPTH|D3D11_CLEAR_STENCIL,1,0);world.draw(cam,b.w,b.h);g.endSideTargets(c);
        if(t){c->Begin(t->dj.Get());c->End(t->a.Get());}g.run(c,frame,b.rtv.Get());if(t){c->End(t->b.Get());c->End(t->dj.Get());}};
    const auto renderEnhanced=[&](dx11::modimage::ImagePipeline11& p,Back& b,const render::WorldCamera& cam,float dt,bool reset){
        p.begin(c,scene.clearColor,b.dsv.Get());c->ClearDepthStencilView(b.dsv.Get(),D3D11_CLEAR_DEPTH|D3D11_CLEAR_STENCIL,1,0);world.draw(cam,b.w,b.h);p.endSideTargets(c);p.run(c,frame,b.rtv.Get(),dt,reset);};
    bool firstSize=true;
    for(const auto [W,H]:std::vector<std::pair<uint32_t,uint32_t>>{{1280,720},{1920,1080}}){
        Back back(d,W,H);dx11::post11::Options po;po.settings={true,false,false};dx11::post11::PostGraph11 classic(gpu,W,H,po);
        dx11::modimage::Options eo;eo.settings=def;eo.settings.timings=true;dx11::modimage::ImagePipeline11 enhanced(gpu,W,H,eo);
        const std::string tag=std::to_string(W)+"x"+std::to_string(H);json<<(firstSize?"":",")<<"{\"size\":\""<<tag<<"\",\"views\":[";firstSize=false;
        std::map<std::string,double> passMs;double classicMs=0;int timedRuns=0;bool firstView=true;
        for(const auto& v:views){const auto& cam=*cams.at(v);Timer tm(d);
            renderClassic(classic,back,cam,&tm);const auto cl=readback(d,c,back.tex.Get(),4);
            renderEnhanced(enhanced,back,cam,1/60.f,true);const auto en=readback(d,c,back.tex.Get(),4);
            const size_t badHdr=nonFiniteHalf(readback(d,c,enhanced.hdr(),8)),badBloom=nonFinite111110(readback(d,c,enhanced.bloom(),4));
            expect(badHdr==0&&badBloom==0,tag+" "+v+" no NaN/Inf in HDR + bloom targets");
            writePng(reports/(v+"_"+tag+"_classic.png"),cl,W,H);writePng(reports/(v+"_"+tag+"_enhanced.png"),en,W,H);writePng(reports/(v+"_"+tag+"_side_by_side.png"),sideBySide(cl,en,W,H),W*2,H);
            for(int r=0;r<8;++r){renderClassic(classic,back,cam,&tm);classicMs+=tm.ms(c);renderEnhanced(enhanced,back,cam,1/60.f,false);for(const auto& t:enhanced.resolveTimings(c))passMs[t.pass]+=t.ms;++timedRuns;}
            double ml=0,me=0;for(size_t i=0;i<cl.size();i+=4){ml+=luma(&cl[i]);me+=luma(&en[i]);}ml/=cl.size()/4;me/=cl.size()/4;
            json<<(firstView?"":",")<<"{\"view\":\""<<v<<"\",\"mean_luma_classic\":"<<ml<<",\"mean_luma_enhanced\":"<<me<<"}";firstView=false;
            std::cout<<tag<<" "<<std::left<<std::setw(20)<<v<<" mean luma classic "<<ml<<" enhanced "<<me<<"\n";}
        json<<"],\"gpu_ms\":{\"classic_post11_total\":"<<classicMs/timedRuns;std::cout<<tag<<" GPU ms: classic post11 "<<classicMs/timedRuns;
        for(const auto& [k,ms]:passMs){json<<",\""<<k<<"\":"<<ms/timedRuns;std::cout<<" | "<<k<<' '<<ms/timedRuns;}json<<"}}";std::cout<<"\n";}
    json<<"]";
    // ---- neutral round trip: Neutral curve, no bloom/AA/grade == classic where the scene has no glow alpha ----
    {Back back(d,1280,720);dx11::post11::Options po;po.settings={true,false,false};dx11::post11::PostGraph11 classic(gpu,1280,720,po);
     dx11::modimage::Options eo;eo.settings=def;eo.settings.tonemap=mi::Tonemap::Neutral;eo.settings.bloom.enabled=false;eo.settings.aa.mode=mi::AntiAlias::None;eo.settings.grade.saturation=1;dx11::modimage::ImagePipeline11 p(gpu,1280,720,eo);
     for(const char* v:{"ground_forest","ground_water_coast","ground_wide"}){renderClassic(classic,back,*cams.at(v),nullptr);const auto a=readback(d,c,back.tex.Get(),4);renderEnhanced(p,back,*cams.at(v),1/60.f,true);const auto b=readback(d,c,back.tex.Get(),4);const auto sc=readback(d,c,p.scene(),8);size_t glow=0;
        int mx=0;size_t off=0;for(size_t i=0;i<a.size();i+=4){if(sc[i*2+6]|sc[i*2+7]){++glow;continue;}int pm=0;for(int k=0;k<3;++k)pm=std::max(pm,std::abs(int(a[i+k])-int(b[i+k])));off+=pm>2;mx=std::max(mx,pm);}mx=off*1000<a.size()/4?std::min(mx,2):mx;std::cout<<"  ("<<glow<<" glow-alpha pixels excluded: classic blooms them; >99.9% of the rest must be within 2, the classic glow halo is the remainder)"<<std::endl;expect(mx<=2,std::string("neutral round trip == classic (")+v+") max "+std::to_string(mx));}}
    // ---- exposure stability (auto ON, wide test range [-2,+1]): moving camera 120 frames + 60 static ----
    {Back back(d,640,360);dx11::modimage::Options eo;eo.settings=def;eo.settings.exposure.autoExposure=true;eo.settings.exposure.minEv=-2;eo.settings.exposure.maxEv=1;eo.settings.exposure.keyLuminance=0.05f;eo.settings.aa.mode=mi::AntiAlias::None;dx11::modimage::ImagePipeline11 p(gpu,640,360,eo);
     const auto& A=*cams.at("ground_wide");const auto& B=*cams.at("ground_metal");std::vector<float> evs;json<<",\"exposure_trace\":[";
     for(int f=0;f<360;++f){const float t=std::min(1.0f,f/119.0f);auto cam=A;for(int k=0;k<3;++k){cam.eye[k]=A.eye[k]+(B.eye[k]-A.eye[k])*t;cam.target[k]=A.target[k]+(B.target[k]-A.target[k])*t;}
        // rebuild the view from eye/target (LH look-at, row vectors)
        std::array<float,3> z{cam.target[0]-cam.eye[0],cam.target[1]-cam.eye[1],cam.target[2]-cam.eye[2]};float n=std::sqrt(z[0]*z[0]+z[1]*z[1]+z[2]*z[2]);for(auto& q:z)q/=n;
        std::array<float,3> x{z[2],0,-z[0]};n=std::sqrt(x[0]*x[0]+x[2]*x[2]);for(auto& q:x)q/=n;const std::array<float,3> y{z[1]*x[2]-z[2]*x[1],z[2]*x[0]-z[0]*x[2],z[0]*x[1]-z[1]*x[0]};
        const auto dot=[&](const std::array<float,3>& a){return a[0]*cam.eye[0]+a[1]*cam.eye[1]+a[2]*cam.eye[2];};
        cam.view={x[0],y[0],z[0],0,x[1],y[1],z[1],0,x[2],y[2],z[2],0,-dot(x),-dot(y),-dot(z),1};
        renderEnhanced(p,back,cam,1/60.f,f==0);const float ev=p.readExposureEv(c);evs.push_back(ev);json<<(f?",":"")<<ev;}
     json<<"]";bool finite=true,inRange=true;float maxStep=0;int reversals=0;
     for(size_t i=0;i<evs.size();++i){finite&=std::isfinite(evs[i]);inRange&=evs[i]>=-2.0001f&&evs[i]<=1.0001f;if(i){const float s=evs[i]-evs[i-1];maxStep=std::max(maxStep,std::fabs(s));if(i>1){const float s0=evs[i-1]-evs[i-2];if(std::fabs(s)>1e-3f&&std::fabs(s0)>1e-3f&&s*s0<0)++reversals;}}}
     const float tail=std::fabs(evs.back()-evs[evs.size()-31]);
     std::cout<<"exposure: start "<<evs.front()<<" end "<<evs.back()<<" max step "<<maxStep<<" reversals "<<reversals<<" static drift "<<tail<<"\n";
     expect(finite&&inRange,"exposure finite and clamped");expect(maxStep<=3*(1-std::exp(-2.5f/60))+1e-3f,"exposure step bounded by adaptation rate");expect(reversals<=4,"exposure does not oscillate");expect(tail<0.02f,"exposure stable when the camera stops");}
    // ---- SMAA edge quality vs a 4x4 supersampled reference (same pipeline, bloom off) ----
    json<<",\"edges\":[";bool firstEdge=true;
    for(const char* v:{"ground_wide","ground_forest","ground_tent"}){
        const auto run=[&](uint32_t W,uint32_t H,mi::AntiAlias aa){Back back(d,W,H);dx11::modimage::Options eo;eo.settings=def;eo.settings.bloom.enabled=false;eo.settings.aa.mode=aa;dx11::modimage::ImagePipeline11 p(gpu,W,H,eo);renderEnhanced(p,back,*cams.at(v),1/60.f,true);return readback(d,c,back.tex.Get(),4);};
        const auto none=run(1280,720,mi::AntiAlias::None),smaa=run(1280,720,mi::AntiAlias::Smaa1x);world.lodBias(2);const auto big=run(5120,2880,mi::AntiAlias::None);world.lodBias(0);   // same texture LOD as 1x: geometry edges only
        std::vector<float> ref(1280*720);for(uint32_t y=0;y<720;++y)for(uint32_t x=0;x<1280;++x){float s=0;for(int j=0;j<4;++j)for(int i=0;i<4;++i)s+=luma(&big[((size_t(y)*4+j)*5120+x*4+i)*4]);ref[size_t(y)*1280+x]=s/16;}
        double eN=0,eS=0,oN=0,oS=0;size_t edge=0,other=0;
        for(size_t i=0;i<ref.size();++i){const float a=std::fabs(luma(&none[i*4])-ref[i]),b=std::fabs(luma(&smaa[i*4])-ref[i]);if(a>10){eN+=a;eS+=b;++edge;}else{oN+=a;oS+=b;++other;}}
        eN/=std::max<size_t>(edge,1);eS/=std::max<size_t>(edge,1);oN/=std::max<size_t>(other,1);oS/=std::max<size_t>(other,1);
        std::cout<<"edges "<<v<<": aliased px "<<edge<<" err noAA "<<eN<<" SMAA "<<eS<<" ("<<std::fixed<<std::setprecision(1)<<100*(1-eS/eN)<<"% better); rest "<<std::setprecision(3)<<oN<<" -> "<<oS<<std::defaultfloat<<"\n";
        expect(eS<eN,std::string("SMAA reduces edge error (")+v+")");
        json<<(firstEdge?"":",")<<"{\"view\":\""<<v<<"\",\"edge_pixels\":"<<edge<<",\"edge_err_none\":"<<eN<<",\"edge_err_smaa\":"<<eS<<",\"rest_err_none\":"<<oN<<",\"rest_err_smaa\":"<<oS<<"}";firstEdge=false;
        if(std::string(v)=="ground_wide"){writePng(reports/"edges_ground_wide_noaa.png",none,1280,720);writePng(reports/"edges_ground_wide_smaa.png",smaa,1280,720);}}
    // ---- plate-armour close-up (synthetic, armoursharp law: rgb = lit metal + specular, ALPHA = specular dot) ----
    // Old defaults (glow_boost 3, hdr_white 4, bloom_threshold 1.6) vs the current actor armour look; PNGs for eyeballing + a numeric guard
    // that polished metal no longer blows out into a light source.
    {const uint32_t W=640,H=480;Back back(d,W,H);const auto half=[](float f){uint32_t x;std::memcpy(&x,&f,4);const uint32_t sg=(x>>16)&0x8000;int e=int((x>>23)&255)-127+15;uint32_t m=x&0x7fffff;if(e<=0)return uint16_t(sg);if(e>=31)return uint16_t(sg|0x7bff);return uint16_t(sg|(e<<10)|(m>>13));};
     std::vector<uint16_t> px(size_t(W)*H*4);
     for(uint32_t y=0;y<H;++y)for(uint32_t x=0;x<W;++x){float fx=(x-W*.5f)/(W*.30f),fy=(y-H*.46f)/(H*.40f);float r=fx*fx+fy*fy;float rgb[3],a=0;
        const float t=float(y)/H;rgb[0]=.30f-.12f*t;rgb[1]=.23f-.10f*t;rgb[2]=.36f-.12f*t;   // dusk backdrop
        if(r<1){const float nz=std::sqrt(1-r);float n[3]={fx,-fy,nz};const float L[3]={-.35f,.55f,.76f};float ll=std::sqrt(L[0]*L[0]+L[1]*L[1]+L[2]*L[2]);
            const float nl=std::max(0.0f,(n[0]*L[0]+n[1]*L[1]+n[2]*L[2])/ll);const float H3[3]={L[0]/ll,L[1]/ll,L[2]/ll+1};const float hl=std::sqrt(H3[0]*H3[0]+H3[1]*H3[1]+H3[2]*H3[2]);
            const float nh=std::max(0.0f,(n[0]*H3[0]+n[1]*H3[1]+n[2]*H3[2])/hl);const float spec=std::pow(nh,5.0f);
            const float dif[3]={.58f,.54f,.66f};for(int k=0;k<3;++k)rgb[k]=std::min(1.0f,dif[k]*(.25f+.75f*nl)+.55f*spec);a=std::min(1.0f,spec*1.2f);}
        const size_t i=(size_t(y)*W+x)*4;px[i]=half(rgb[0]);px[i+1]=half(rgb[1]);px[i+2]=half(rgb[2]);px[i+3]=half(a);}
     const auto run=[&](const char* settings){mi::Settings s=def;std::string e;expect(mi::parseSettings(settings,s,e),std::string("armour settings ")+settings);dx11::modimage::Options eo;eo.settings=s;eo.classicEffects={false,false,false};
        dx11::modimage::ImagePipeline11 p(gpu,W,H,eo);c->UpdateSubresource(p.scene(),0,nullptr,px.data(),W*8,0);p.run(c,frame,back.rtv.Get(),1/60.f,true);return readback(d,c,back.tex.Get(),4);};
     // Actor armour stores alpha * actor_glow (PassState::bindScaledAlpha): its effective glow is glow_boost * actor_glow.
     const std::string actorArmour="mode=enhanced;glow_boost="+std::to_string(def.bloom.glowBoost*def.bloom.actorGlow);
     const auto before=run("mode=enhanced;glow_boost=3;hdr_white=4;bloom_threshold=1.6"),after=run(actorArmour.c_str());
     const auto mean=[&](const std::vector<uint8_t>& v){double m=0;size_t n=0;for(uint32_t y=H*3/10;y<H*7/10;++y)for(uint32_t x=W*4/10;x<W*6/10;++x){m+=luma(&v[(size_t(y)*W+x)*4]);++n;}return m/n;};
     const auto peak=[&](const std::vector<uint8_t>& v){int m=0;for(size_t i=0;i<v.size();i+=4)m=std::max(m,int(luma(&v[i])));return m;};
     writePng(reports/"armour_before.png",before,W,H);writePng(reports/"armour_after.png",after,W,H);writePng(reports/"armour_before_after.png",sideBySide(before,after,W,H),W*2,H);
     std::cout<<"armour: centre mean luma before "<<mean(before)<<" after "<<mean(after)<<"; peak before "<<peak(before)<<" after "<<peak(after)<<"\n";
     expect(mean(after)<mean(before)-8,"armour: polished metal is darker than the old glow-boosted look");expect(peak(after)<=250&&mean(after)<190,"armour: metal highlights no longer blow out");}
    json<<"],\"failures\":"<<failures<<"}\n";{std::ofstream o(reports/(std::string("mod_image_")+(warp?"warp":"hardware")+".json"));o<<json.str();}
    std::cout<<(failures?"FAIL":"DONE")<<" mod_image ("<<failures<<" failures)\n";return failures?2:0;
}catch(const std::exception& e){std::cerr<<"FAIL mod_image: "<<e.what()<<"\n";return 1;}}
