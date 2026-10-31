// D3D9 adapter of the cloud layer: SFGlobalHemisphere fill (0129c460) and draw (013c5ec0), with the shader
// constants of 013a6b70 that the main feed does not upload (REEnvCloudParams, REEnvPlanetPosition1-4) and the planet
// slots in the original order (cloud_params.hpp). The request/registry state stays in the API-free headers.
#include "misc_integration.hpp"
#include "cloud_params.hpp"
#include "d3dx_runtime.hpp"
#include "mw_core.hpp"
#include "../legacy_effect.hpp"
#include "../shader_definitions.hpp"
#include "../material_resolution.hpp"
#include "../resource_catalog.hpp"
#include "../asset_io.hpp"
#include "../bitmap.hpp"
#include "../texture.hpp"
#include <cmath>
namespace df64::misc {
namespace {
constexpr const char* kShaderXml="ShaderSkyWind.XML";   // 0129c460: FUN_00a345c0("ShaderSkyWind.XML") [D]
constexpr const char* kDomeMesh="skydome4.x";           // 0129c460: FUN_00a345c0("skydome4.x") [D]
void report(const std::string& what,const std::string& why){mw::Unimplemented::get().report("cloud layer",0x50,what,why);}
// Sets a float semantic only when the effect declares it with a matching float shape (013a6b70 rule).
void setFloats(LegacyEffect& e,const char* semantic,const float* values,UINT count){
    auto* effect=e.get();const auto handle=effect->GetParameterBySemantic(nullptr,semantic);if(!handle)return;
    D3DXPARAMETER_DESC d{};graphicsCheck(effect->GetParameterDesc(handle,&d),"cloud semantic description");
    if(d.Class==D3DXPC_OBJECT || d.Type!=D3DXPT_FLOAT || d.Elements>1)throw std::runtime_error(std::string("cloud semantic type mismatch: ")+semantic);
    for(UINT i=0;i<count;++i)if(!std::isfinite(values[i]))throw std::runtime_error(std::string("non-finite cloud value: ")+semantic);
    const UINT capacity=d.Rows*d.Columns;graphicsCheck(effect->SetFloatArray(handle,values,count<capacity?count:capacity),"cloud semantic");
}
}
struct CloudLayer::Impl {
    CloudAssets assets;Stats stats;
    bool loaded=false,failed=false;std::string why;
    const ShaderDefinition* shader=nullptr;std::unique_ptr<LegacyEffect> effect;
    ComPtr<ID3DXMesh> mesh;DWORD subsets=0;
    // +0x64 texture names -> +0x78 loaded textures (a name that does not load is skipped, 0129c460 [G]).
    std::vector<std::string> names;std::vector<GpuTexture> textures;render::EnvGuid textureOwner=0;bool texturesLoaded=false;
    HemisphereLayers layers;CloudParamsState params;float previousRelative=0;render::EnvGuid layerOwner=0;

    void load(){   // shader + dome once (the fill assembles them per hemisphere; only one hemisphere is ever drawn)
        loaded=true;
        try{
            shader=assets.shaders->find(kShaderXml);if(!shader)throw std::runtime_error(std::string("shader definition absent: ")+kShaderXml);
            effect=std::make_unique<LegacyEffect>(assets.device,*assets.sources,shader->effect(),LegacyCompiler::ExperimentalD3DX31);   // same compiler as the sky objects
            effect->technique(shader->defaultTechnique());
            const auto bytes=readAsset(assets.root/L"mesh"/kDomeMesh);
            // 0127fd40 [D]: D3DXLoadMeshFromXInMemory(data, size, 0x220 = D3DXMESH_MANAGED, device, 0, 0, 0, 0, &mesh).
            ID3DXBuffer* materials=nullptr;DWORD materialCount=0;ID3DXMesh* raw=nullptr;
            graphicsCheck(D3DXRuntime::get().loadMeshFromXInMemory(bytes.data(),static_cast<DWORD>(bytes.size()),D3DXMESH_MANAGED,assets.device,nullptr,&materials,nullptr,&materialCount,&raw),"load skydome4.x");
            if(materials)materials->Release();
            mesh.Attach(raw);
            DWORD attributes=0;graphicsCheck(mesh->GetAttributeTable(nullptr,&attributes),"skydome attribute table");
            subsets=materialCount>attributes?materialCount:attributes;   // [I] mesh object +0x20; DrawSubset of an empty id is a no-op
            if(!subsets)subsets=1;
            mw::logInfo("Clouds","cloud dome "+std::string(kDomeMesh)+": "+std::to_string(mesh->GetNumFaces())+" faces, "+std::to_string(subsets)+" subsets, FVF 0x"+
                [](DWORD v){char b[16];snprintf(b,sizeof b,"%lx",static_cast<unsigned long>(v));return std::string(b);}(mesh->GetFVF())+", shader "+shader->effect());
        }catch(const std::exception& e){failed=true;why=e.what();++stats.assetFailures;report("hemisphere fill",std::string("cloud dome/shader not loaded: ")+e.what());effect.reset();mesh.Reset();}
    }
    GpuTexture loadTexture(const std::string& name){
        const auto* r=resolveDdsTexture(*assets.catalog,name);if(!r)r=assets.catalog->byName("texture/"+ResourceCatalog::normalizeName(name));
        if(!r)throw std::runtime_error("texture not resolved: "+name);
        const auto bytes=readAsset(assets.root/r->name);const auto ext=ResourceCatalog::normalizeName(std::filesystem::path(r->name).extension().string());
        return uploadTexture(assets.device,bytes.size()>=2&&bytes[0]=='B'&&bytes[1]=='M'?readBmp24(bytes):ext==".tga"?readTga(bytes):readTexture(bytes));
    }
    void fillTextures(const render::HemisphereObject& h){
        if(texturesLoaded && textureOwner==h.guid && names==h.textures)return;
        texturesLoaded=true;textureOwner=h.guid;names=h.textures;textures.clear();layers=HemisphereLayers{};
        for(const auto& n:names){
            try{textures.push_back(loadTexture(n));}
            catch(const std::exception& e){++stats.assetFailures;report("hemisphere texture",std::string("Could not get this texture: ")+n+" ("+e.what()+")");}   // 0129c460 logs and skips
        }
    }
};
CloudLayer::CloudLayer(const CloudAssets& assets):impl_(std::make_unique<Impl>()){impl_->assets=assets;}
CloudLayer::~CloudLayer()=default;
const CloudLayer::Stats& CloudLayer::stats()const{return impl_->stats;}
size_t CloudLayer::draw(const render::EnvironmentRegistry& registry,const render::EnvironmentLighting& lighting,const std::array<float,3>& eye,
    const Mat& view,const Mat& projection,double totalTime,double frameTime){
    auto& m=*impl_;++m.stats.frames;
    // 013a4f50 runs before the collection with the pointers of the previous one.
    m.stats.cloudParams=m.params.beginFrame(registry,m.previousRelative);
    // 013c5550: the last atmosphere / hemisphere in creation order.
    const render::AtmosphereObject* atmosphere=nullptr;const render::HemisphereObject* hemisphere=nullptr;
    for(const auto& o:registry.order()){
        if(o->type==render::EnvObjectType::Atmosphere)atmosphere=static_cast<const render::AtmosphereObject*>(o.get());
        else if(o->type==render::EnvObjectType::Hemisphere)hemisphere=static_cast<const render::HemisphereObject*>(o.get());
    }
    m.params.collected(atmosphere,hemisphere);
    if(!hemisphere)return 0;                       // 013c5ec0: ctx+0x47c == 0 -> nothing
    if(!m.loaded)m.load();
    if(m.failed)return 0;
    m.fillTextures(*hemisphere);
    if(m.layerOwner!=hemisphere->guid){m.layerOwner=hemisphere->guid;m.layers=HemisphereLayers{};}
    // 0136d1d0 with xmm2 = atmosphere CloudCover, only when both objects exist (013c5550 / 013c5520).
    if(atmosphere && m.layers.select(m.textures.size(),atmosphere->cloudCover))++m.stats.selections;
    m.previousRelative=m.layers.relative;          // what 013a4f50 reads next frame
    try{
        auto& e=*m.effect;
        const auto world=hemisphereWorld(*hemisphere,eye);
        // 013a58d0 -> object / camera / time / texture / environment uploads.
        e.environmentLighting(lighting);
        if(e.declares("REPWorldMatrix"))e.matrix("REPWorldMatrix",world);
        if(e.declares("REPViewMatrix"))e.matrix("REPViewMatrix",view);
        if(e.declares("REPProjectionMatrix"))e.matrix("REPProjectionMatrix",projection);
        if(e.declares("REPViewProjectionMatrix"))e.matrix("REPViewProjectionMatrix",multiply(view,projection));
        if(e.declares("REPEyePos"))e.vector3("REPEyePos",eye);
        if(e.declares("REPWorldEyePos"))e.vector3("REPWorldEyePos",eye);
        if(e.declares("REPObjectWorldPosition"))e.vector3("REPObjectWorldPosition",{world[12],world[13],world[14]});
        // [I] same TimeParams layout as the main sky-object path (mw_world.cpp drawSkyMesh).
        if(e.declares("REPTimeParams"))e.vector("REPTimeParams",{static_cast<float>(totalTime),static_cast<float>(frameTime),static_cast<float>(totalTime),std::sin(static_cast<float>(totalTime))});
        // 013a6230 slots 0/1 from the hemisphere shader's texture map (0136d1d0), slot 8 = hemisphere +0x60.
        const auto texture=[&](int32_t i)->IDirect3DBaseTexture9*{return i>=0 && size_t(i)<m.textures.size()?m.textures[size_t(i)].base():nullptr;};
        if(e.declares("REPTexture0"))e.texture("REPTexture0",texture(m.layers.slot0));
        if(e.declares("REPTexture1"))e.texture("REPTexture1",texture(m.layers.slot1));
        if(e.declares("REPCurrentCloudTexture"))e.texture("REPCurrentCloudTexture",texture(m.layers.current));
        // 013a6b70 values the main feed leaves out or orders differently (MISC_IMPL.md "planet slot order").
        setFloats(e,"REEnvCloudParams",m.params.params().data(),4);
        setFloats(e,"REEnvRelativeCloudCover",&m.layers.relative,1);   // slot 5 = hemisphere +0x88 (this frame's selection)
        const auto slots=planetSlots(registry,eye);
        if(slots.count){
            static const char* const dirs[]={"REEnvPlanetaryLightDir1","REEnvPlanetaryLightDir2","REEnvPlanetaryLightDir3","REEnvPlanetaryLightDir4"};
            static const char* const colours[]={"REEnvPlanetaryLightColor1","REEnvPlanetaryLightColor2","REEnvPlanetaryLightColor3","REEnvPlanetaryLightColor4"};
            static const char* const positions[]={"REEnvPlanetPosition1","REEnvPlanetPosition2","REEnvPlanetPosition3","REEnvPlanetPosition4"};
            for(uint32_t i=0;i<4 && i<slots.count;++i){
                setFloats(e,dirs[i],slots.lightDir[i].data(),3);setFloats(e,colours[i],slots.lightColor[i].data(),4);setFloats(e,positions[i],slots.position[i].data(),3);
            }
            setFloats(e,"REEnvPlanetaryLightColorAveraged",slots.averaged.data(),4);
        }
        // 01256790: SetTechnique + Begin(&passes, 1 = D3DXFX_DONOTSAVESTATE). Deviation: flags 0 (state saved and
        // restored) because the rebuild's later passes do not re-set every render state the original sets itself.
        auto* fx=e.get();UINT passes=0;graphicsCheck(fx->Begin(&passes,0),"cloud effect begin");
        for(UINT p=0;p<passes;++p){
            graphicsCheck(fx->BeginPass(p),"cloud pass");
            for(DWORD s=0;s<m.subsets;++s)graphicsCheck(m.mesh->DrawSubset(s),"Drawprim failed in Clouds");   // 013c60f1: mesh+0x48 vtbl+0xc
            graphicsCheck(fx->EndPass(),"cloud end pass");
        }
        graphicsCheck(fx->End(),"cloud effect end");
        if(e.declares("REPTexture0"))e.texture("REPTexture0",nullptr);
        if(e.declares("REPTexture1"))e.texture("REPTexture1",nullptr);
        if(e.declares("REPCurrentCloudTexture"))e.texture("REPCurrentCloudTexture",nullptr);
        ++m.stats.draws;return 1;
    }catch(const std::exception& ex){++m.stats.drawFailures;report("hemisphere draw",std::string("cloud draw failed: ")+ex.what());return 0;}
}
}
