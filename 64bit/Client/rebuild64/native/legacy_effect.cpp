#include "legacy_effect.hpp"
#include "asset_io.hpp"
#include <algorithm>
#include <map>
#include "df64_paths.hpp"
namespace df64 {
struct LegacyEffect::Module {
    HMODULE handle=LoadLibraryExW(L"d3dx9_32.dll",nullptr,LOAD_LIBRARY_SEARCH_SYSTEM32);
    Module(){if(!handle)throw std::runtime_error("original D3DX9_32 runtime missing");}
    ~Module(){FreeLibrary(handle);}
};
namespace {
std::vector<std::pair<std::string,std::string>>& macroList(){static std::vector<std::pair<std::string,std::string>> list;return list;}
struct Include final:ID3DXInclude {
    const render::ShaderSources& sources;std::map<const void*,Bytes> opened;
    explicit Include(const render::ShaderSources& s):sources(s){}
    HRESULT STDMETHODCALLTYPE Open(D3DXINCLUDE_TYPE,LPCSTR name,LPCVOID,LPCVOID* data,UINT* size) override {
        if(!name || !data || !size)return E_INVALIDARG;
        try{auto b=sources.file(name);*size=static_cast<UINT>(b.size());*data=b.data();opened.emplace(*data,std::move(b));return S_OK;}
        catch(...){return E_FAIL;}
    }
    HRESULT STDMETHODCALLTYPE Close(LPCVOID data) override{return opened.erase(data)?S_OK:E_INVALIDARG;}
};
uint32_t& anisotropyLevel(){static uint32_t level=1;return level;}
// Forwards every effect state to the device; only MINFILTER=LINEAR is upgraded to ANISOTROPIC (see legacy_effect.hpp).
class AnisotropicStateManager final:public ID3DXEffectStateManager {
    LONG refs_=1;ComPtr<IDirect3DDevice9> device_;DWORD level_=1;
public:
    AnisotropicStateManager(IDirect3DDevice9* device,DWORD level):device_(device),level_(level){}
    STDMETHOD(QueryInterface)(REFIID iid,LPVOID* out)override{
        // {79AAB587-6DBC-4FA7-82DE-37FA1781C5CE} = IID_ID3DXEffectStateManager (d3dx9effect.h), defined locally (no d3dx9.lib).
        static const GUID manager={0x79aab587,0x6dbc,0x4fa7,{0x82,0xde,0x37,0xfa,0x17,0x81,0xc5,0xce}};
        if(!out)return E_POINTER;if(iid==IID_IUnknown||iid==manager){*out=this;AddRef();return S_OK;}*out=nullptr;return E_NOINTERFACE;}
    STDMETHOD_(ULONG,AddRef)()override{return static_cast<ULONG>(InterlockedIncrement(&refs_));}
    STDMETHOD_(ULONG,Release)()override{const LONG n=InterlockedDecrement(&refs_);if(!n)delete this;return static_cast<ULONG>(n);}
    STDMETHOD(SetTransform)(D3DTRANSFORMSTATETYPE s,CONST D3DMATRIX* m)override{return device_->SetTransform(s,m);}
    STDMETHOD(SetMaterial)(CONST D3DMATERIAL9* m)override{return device_->SetMaterial(m);}
    STDMETHOD(SetLight)(DWORD i,CONST D3DLIGHT9* l)override{return device_->SetLight(i,l);}
    STDMETHOD(LightEnable)(DWORD i,BOOL e)override{return device_->LightEnable(i,e);}
    STDMETHOD(SetRenderState)(D3DRENDERSTATETYPE s,DWORD v)override{return device_->SetRenderState(s,v);}
    STDMETHOD(SetTexture)(DWORD s,LPDIRECT3DBASETEXTURE9 t)override{return device_->SetTexture(s,t);}
    STDMETHOD(SetTextureStageState)(DWORD s,D3DTEXTURESTAGESTATETYPE t,DWORD v)override{return device_->SetTextureStageState(s,t,v);}
    STDMETHOD(SetSamplerState)(DWORD s,D3DSAMPLERSTATETYPE t,DWORD v)override{
        if(t==D3DSAMP_MINFILTER&&v==D3DTEXF_LINEAR){const HRESULT a=device_->SetSamplerState(s,D3DSAMP_MAXANISOTROPY,level_);if(FAILED(a))return a;return device_->SetSamplerState(s,t,D3DTEXF_ANISOTROPIC);}
        return device_->SetSamplerState(s,t,v);}
    STDMETHOD(SetNPatchMode)(FLOAT n)override{return device_->SetNPatchMode(n);}
    STDMETHOD(SetFVF)(DWORD f)override{return device_->SetFVF(f);}
    STDMETHOD(SetVertexShader)(LPDIRECT3DVERTEXSHADER9 s)override{return device_->SetVertexShader(s);}
    STDMETHOD(SetVertexShaderConstantF)(UINT r,CONST FLOAT* d,UINT n)override{return device_->SetVertexShaderConstantF(r,d,n);}
    STDMETHOD(SetVertexShaderConstantI)(UINT r,CONST INT* d,UINT n)override{return device_->SetVertexShaderConstantI(r,d,n);}
    STDMETHOD(SetVertexShaderConstantB)(UINT r,CONST BOOL* d,UINT n)override{return device_->SetVertexShaderConstantB(r,d,n);}
    STDMETHOD(SetPixelShader)(LPDIRECT3DPIXELSHADER9 s)override{return device_->SetPixelShader(s);}
    STDMETHOD(SetPixelShaderConstantF)(UINT r,CONST FLOAT* d,UINT n)override{return device_->SetPixelShaderConstantF(r,d,n);}
    STDMETHOD(SetPixelShaderConstantI)(UINT r,CONST INT* d,UINT n)override{return device_->SetPixelShaderConstantI(r,d,n);}
    STDMETHOD(SetPixelShaderConstantB)(UINT r,CONST BOOL* d,UINT n)override{return device_->SetPixelShaderConstantB(r,d,n);}
};
D3DXHANDLE parameter(const LegacyEffect& owner,const char* semantic,D3DXPARAMETER_TYPE type,UINT rows,UINT columns) {
    const auto& info=owner.parameterInfo(semantic);auto handle=info.handle;
    if(!handle)throw std::runtime_error(std::string("missing effect semantic: ")+semantic);
    const auto& desc=info.description;
    if(desc.Type!=type || desc.Rows!=rows || desc.Columns!=columns || desc.Elements>1)
        throw std::runtime_error(std::string("effect semantic type mismatch: ")+semantic);
    return handle;
}
}
LegacyEffect::LegacyEffect(IDirect3DDevice9* device,const render::ShaderSources& sources,const std::string& file,LegacyCompiler compiler):module_(std::make_shared<Module>()) {
    auto address=GetProcAddress(module_->handle,"D3DXCreateEffect");decltype(&D3DXCreateEffect) create=nullptr;
    if(!address)throw std::runtime_error("effect compiler missing");std::memcpy(&create,&address,sizeof(create));
    Include include(sources);ComPtr<ID3DXBuffer> errors;const auto& b=sources.file(file);
    const DWORD flags=compiler==LegacyCompiler::OriginalFlags?0x800:0x10800;
    std::vector<D3DXMACRO> defines;for(const auto& [name,value]:macroList())defines.push_back({name.c_str(),value.c_str()});
    if(!defines.empty())defines.push_back({nullptr,nullptr});
    const auto status=create(device,b.data(),static_cast<UINT>(b.size()),defines.empty()?nullptr:defines.data(),&include,flags,nullptr,&effect_,&errors);
    if(FAILED(status))throw std::runtime_error(errors?std::string(static_cast<const char*>(errors->GetBufferPointer()),errors->GetBufferSize()):"original effect compile failed");
    if(anisotropyLevel()>1&&device){
        D3DCAPS9 caps{};
        if(SUCCEEDED(device->GetDeviceCaps(&caps))&&(caps.TextureFilterCaps&D3DPTFILTERCAPS_MINFANISOTROPIC)&&caps.MaxAnisotropy>1){
            ComPtr<ID3DXEffectStateManager> manager;manager.Attach(new AnisotropicStateManager(device,std::min<DWORD>(anisotropyLevel(),caps.MaxAnisotropy)));
            graphicsCheck(effect_->SetStateManager(manager.Get()),"anisotropic effect state manager");
        }
    }
}
void setLegacyAnisotropy(uint32_t level){anisotropyLevel()=level<1?1:level>16?16:level;}
uint32_t legacyAnisotropy(){return anisotropyLevel();}
void setLegacyEffectMacros(std::vector<std::pair<std::string,std::string>> macros){macroList()=std::move(macros);}
const std::vector<std::pair<std::string,std::string>>& legacyEffectMacros(){return macroList();}
const LegacyEffect::Parameter& LegacyEffect::parameterInfo(const char* semantic)const {
    const auto found=parameterCache_.find(semantic);if(found!=parameterCache_.end())return found->second;
    Parameter p;p.handle=effect_->GetParameterBySemantic(nullptr,semantic);
    if(p.handle)graphicsCheck(effect_->GetParameterDesc(p.handle,&p.description),"Cache effect parameter");
    return parameterCache_.emplace(semantic,p).first->second;
}
bool LegacyEffect::sameFloats(const char* semantic,const float* values,UINT count)const{const auto& p=parameterInfo(semantic);return count<=16 && p.valueCount==count && std::memcmp(p.values.data(),values,count*sizeof(float))==0;}
void LegacyEffect::rememberFloats(const char* semantic,const float* values,UINT count){if(count>16)return;const auto& p=parameterInfo(semantic);std::memcpy(p.values.data(),values,count*sizeof(float));p.valueCount=count;}
void LegacyEffect::texture(const char* semantic,IDirect3DBaseTexture9* textureValue) {
    const auto& info=parameterInfo(semantic);const auto handle=info.handle;const auto& desc=info.description;
    if(!handle)throw std::runtime_error(std::string("missing texture semantic: ")+semantic);
    if(desc.Class!=D3DXPC_OBJECT || desc.Elements>1 ||
       (desc.Type!=D3DXPT_TEXTURE && desc.Type!=D3DXPT_TEXTURE2D && desc.Type!=D3DXPT_TEXTURECUBE))throw std::runtime_error("effect texture type mismatch");
    if(textureValue && ((desc.Type==D3DXPT_TEXTURE2D && textureValue->GetType()!=D3DRTYPE_TEXTURE) ||
       (desc.Type==D3DXPT_TEXTURECUBE && textureValue->GetType()!=D3DRTYPE_CUBETEXTURE)))throw std::runtime_error("effect texture dimension mismatch");
    graphicsCheck(effect_->SetTexture(handle,textureValue),"Bind original texture semantic");
}
void LegacyEffect::matrix(const char* semantic,const std::array<float,16>& value) {
    const auto handle=parameter(*this,semantic,D3DXPT_FLOAT,4,4);D3DXMATRIX m;
    if(sameFloats(semantic,value.data(),16))return;
    for(auto v:value)if(!std::isfinite(v))throw std::runtime_error("non-finite effect matrix");
    std::memcpy(&m,value.data(),sizeof(m));graphicsCheck(effect_->SetMatrix(handle,&m),"Bind original matrix semantic");rememberFloats(semantic,value.data(),16);
}
void LegacyEffect::vector(const char* semantic,const std::array<float,4>& value) {
    const auto handle=parameter(*this,semantic,D3DXPT_FLOAT,1,4);D3DXVECTOR4 v;
    if(sameFloats(semantic,value.data(),4))return;
    for(auto f:value)if(!std::isfinite(f))throw std::runtime_error("non-finite effect vector");
    std::memcpy(&v,value.data(),sizeof(v));graphicsCheck(effect_->SetVector(handle,&v),"Bind original vector semantic");rememberFloats(semantic,value.data(),4);
}
namespace {
// 013a6b70 binds a semantic only when the effect declares it (flag word +0x88) and its object exists.
bool optionalFloats(LegacyEffect& owner,const char* semantic,const float* values,UINT count) {
    auto* effect=owner.get();const auto& info=owner.parameterInfo(semantic);const auto handle=info.handle;
    if(!handle)return false;
    const auto& desc=info.description;
    if(desc.Class==D3DXPC_OBJECT || desc.Type!=D3DXPT_FLOAT || desc.Elements>1)throw std::runtime_error(std::string("environment semantic type mismatch: ")+semantic);
    for(UINT i=0;i<count;++i)if(!std::isfinite(values[i]))throw std::runtime_error(std::string("non-finite environment value: ")+semantic);
    if(desc.Rows==4 && desc.Columns==4 && count==16){D3DXMATRIX m;std::memcpy(&m,values,sizeof(m));graphicsCheck(effect->SetMatrix(handle,&m),"Bind environment matrix semantic");return true;}
    const UINT capacity=desc.Rows*desc.Columns;
    count=count<capacity?count:capacity;if(owner.sameFloats(semantic,values,count))return true;
    graphicsCheck(effect->SetFloatArray(handle,values,count),"Bind optional environment semantic");owner.rememberFloats(semantic,values,count);
    return true;
}
}
void LegacyEffect::environmentLighting(const render::EnvironmentLighting& lighting) {
    // 013a6b70 binds a semantic only when the effect declares it; a declared one keeps the strict type check.
    for(const auto& [semantic,value]:{std::pair<const char*,const std::array<float,4>*>{"REEnvAtmosphereAmbient",&lighting.ambient},{"REEnvPlanetaryLightColor1",&lighting.planetaryColor},
        {"REEnvStandardFogParams",&lighting.fogParams},{"REEnvStandardFogColor",&lighting.fogColor}})if(declares(semantic))vector(semantic,*value);
    namespace present=render::env_present;
    const auto p=lighting.present;
    if(p&present::atmosphere){
        optionalFloats(*this,"REEnvSkyColor",lighting.skyColor.data(),4);
        optionalFloats(*this,"REEnvCloudCover",&lighting.cloudCover,1);
        optionalFloats(*this,"REEnvCloudThickness",&lighting.cloudThickness,1);
    }
    if(p&present::hemisphere)optionalFloats(*this,"REEnvRelativeCloudCover",&lighting.relativeCloudCover,1);
    if(p&present::wind){
        optionalFloats(*this,"REEnvWindParams",lighting.windParams.data(),4);
        optionalFloats(*this,"REEnvWindDirection",lighting.windDirection.data(),3);
        optionalFloats(*this,"REEnvWindRotation",lighting.windRotation.data(),3);
        optionalFloats(*this,"REEnvWindMatrix",lighting.windMatrix.data(),16);
    }
    if((p&present::planets) && lighting.planetCount){
        static const char* const directions[]={"REEnvPlanetaryLightDir1","REEnvPlanetaryLightDir2","REEnvPlanetaryLightDir3","REEnvPlanetaryLightDir4"};
        static const char* const colors[]={"REEnvPlanetaryLightColor1","REEnvPlanetaryLightColor2","REEnvPlanetaryLightColor3","REEnvPlanetaryLightColor4"};
        for(uint32_t i=0;i<4 && i<lighting.planetCount;++i){
            optionalFloats(*this,directions[i],lighting.planetaryLightDir[i].data(),3);
            if(i)optionalFloats(*this,colors[i],lighting.planetaryLightColor[i].data(),4);
        }
        optionalFloats(*this,"REEnvPlanetaryLightColorAveraged",lighting.planetaryLightColorAveraged.data(),4);
    }
}
void LegacyEffect::skinPalette(const std::vector<std::array<float,16>>& matrices) {
    const auto handle=effect_->GetParameterBySemantic(nullptr,"REAnimWorldMatrixArray");D3DXPARAMETER_DESC desc{};
    if(!handle)throw std::runtime_error("skin palette semantic absent");
    graphicsCheck(effect_->GetParameterDesc(handle,&desc),"skin palette description");
    if(desc.Type!=D3DXPT_FLOAT || desc.Rows!=4 || desc.Columns!=3 || desc.Elements!=matrices.size() || matrices.empty())throw std::runtime_error("skin palette layout mismatch");
    std::vector<D3DXMATRIX> values(matrices.size());
    for(size_t i=0;i<matrices.size();++i){for(auto f:matrices[i])if(!std::isfinite(f))throw std::runtime_error("non-finite skin palette");std::memcpy(&values[i],matrices[i].data(),sizeof(D3DXMATRIX));}
    graphicsCheck(effect_->SetMatrixArray(handle,values.data(),static_cast<UINT>(values.size())),"original skin matrix array");
}
void LegacyEffect::technique(uint32_t index) {
    // Technique metadata and device capabilities are immutable for this effect/device.
    // Re-validating every prop draw invokes D3DX's capability checks thousands of times per frame.
    // A lost device destroys/recreates the owning effect, naturally invalidating this cache.
    auto found=techniques_.find(index);
    if(found==techniques_.end()){
        D3DXEFFECT_DESC desc{};graphicsCheck(effect_->GetDesc(&desc),"Inspect original effect");
        if(index>=desc.Techniques)throw std::runtime_error("original technique index out of range");
        const auto handle=effect_->GetTechnique(index);graphicsCheck(effect_->ValidateTechnique(handle),"Validate original technique");
        found=techniques_.emplace(index,handle).first;
    }
    if(selectedTechnique_!=found->second){
        graphicsCheck(effect_->SetTechnique(found->second),"Select original technique");selectedTechnique_=found->second;
    }
}
void LegacyEffect::vector3(const char* semantic,const std::array<float,3>& value) {
    const auto handle=parameter(*this,semantic,D3DXPT_FLOAT,1,3);
    if(sameFloats(semantic,value.data(),3))return;
    for(auto f:value)if(!std::isfinite(f))throw std::runtime_error(std::string("non-finite effect float3: ")+semantic);
    graphicsCheck(effect_->SetFloatArray(handle,value.data(),3),"Bind original float3 semantic");rememberFloats(semantic,value.data(),3);
}
render::ShaderSources loadOriginalShaderSources() {
    const std::filesystem::path root=df64path::data()/L"xml-files\\shaders";
    std::vector<render::ShaderFile> files;
    for(const auto& e:std::filesystem::directory_iterator(root))if(e.is_regular_file() && (e.path().extension()==L".teq" || e.path().extension()==L".frag"))
        files.push_back({e.path().filename().string(),readAsset(e.path())});
    return render::ShaderSources(std::move(files));
}
}
