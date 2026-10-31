#include "shader_validation.hpp"
#include "asset_io.hpp"
#include "resource_catalog.hpp"
#include "shader_sources.hpp"
#include <map>
#include <iostream>
#include <algorithm>
#include "df64_paths.hpp"
namespace df64 {
namespace {
// Minimal documented D3DX9 ABI surface; no modern effects replacement.
// https://learn.microsoft.com/en-us/windows/win32/direct3d9/d3dxcreateeffectfromfile
struct LegacyBuffer : IUnknown {
    virtual void* STDMETHODCALLTYPE GetBufferPointer()=0;
    virtual DWORD STDMETHODCALLTYPE GetBufferSize()=0;
};
struct LegacyInclude {
    virtual HRESULT STDMETHODCALLTYPE Open(UINT type,LPCSTR name,LPCVOID parent,LPCVOID* data,UINT* bytes)=0;
    virtual HRESULT STDMETHODCALLTYPE Close(LPCVOID data)=0;
};
struct Includes final : LegacyInclude {
    const render::ShaderSources& sources;
    std::map<const void*,Bytes> buffers;
    explicit Includes(const render::ShaderSources& source):sources(source){}
    HRESULT STDMETHODCALLTYPE Open(UINT,LPCSTR name,LPCVOID,LPCVOID* data,UINT* bytes) override {
        if(!name || !data || !bytes) return E_INVALIDARG;
        try {
            const auto normalized=ResourceCatalog::normalizeName(name);
            auto b=sources.file(normalized);
            if(b.empty() || b.size()>UINT_MAX) return E_FAIL;
            *bytes=static_cast<UINT>(b.size());*data=b.data();buffers.emplace(*data,std::move(b));
            return S_OK;
        }catch(...){return E_FAIL;}
    }
    HRESULT STDMETHODCALLTYPE Close(LPCVOID data) override {return buffers.erase(data)?S_OK:E_INVALIDARG;}
};
struct Module {
    HMODULE handle;
    Module():handle(LoadLibraryExW(L"d3dx9_32.dll",nullptr,LOAD_LIBRARY_SEARCH_SYSTEM32)) {
        if(!handle) throw std::runtime_error("x64 system d3dx9_32.dll unavailable");
    }
    ~Module(){FreeLibrary(handle);}
};
}
void validateOriginalShaders(IDirect3DDevice9* device,bool legacyCompiler) {
    Module library;
    using Create=HRESULT(WINAPI*)(IDirect3DDevice9*,LPCVOID,UINT,const void*,LegacyInclude*,DWORD,IUnknown*,IUnknown**,LegacyBuffer**);
    auto address=GetProcAddress(library.handle,"D3DXCreateEffect");
    if(!address) throw std::runtime_error("D3DX effect entry point missing");
    Create create=nullptr;static_assert(sizeof(create)==sizeof(address));std::memcpy(&create,&address,sizeof(create));
    const std::filesystem::path root=df64path::data()/L"xml-files\\shaders";
    std::vector<std::filesystem::path> paths;
    std::vector<render::ShaderFile> sourceFiles;
    for(const auto& entry:std::filesystem::directory_iterator(root)) {
        if(!entry.is_regular_file())continue;
        const auto extension=entry.path().extension();
        if(extension==L".teq") paths.push_back(entry.path());
        if(extension==L".teq" || extension==L".frag") sourceFiles.push_back({entry.path().filename().string(),readAsset(entry.path())});
    }
    const render::ShaderSources sources(std::move(sourceFiles));
    std::sort(paths.begin(),paths.end());
    const std::string reportName=std::string("shader_compile")+(legacyCompiler?"_legacy":"")+
                                 (sizeof(void*)==4?"_x86":"")+".jsonl";
    std::ofstream report(std::filesystem::path(df64path::port()/L"reports")/reportName,std::ios::binary);
    if(!report || paths.empty()) throw std::runtime_error("shader inventory/report unavailable");
    size_t failures=0;
    for(const auto& path:paths) {
        Includes includes(sources);ComPtr<IUnknown> effect;ComPtr<LegacyBuffer> errors;
        // Original resource manager 1027b500 passes 0x800 (partial precision).
        const auto& source=sources.file(path.filename().string());
        const DWORD flags=legacyCompiler?0x10800:0x800;
        const auto hr=create(device,source.data(),static_cast<UINT>(source.size()),nullptr,&includes,flags,nullptr,&effect,&errors);
        std::string diagnostic;
        if(errors) {
            diagnostic.assign(static_cast<const char*>(errors->GetBufferPointer()),errors->GetBufferSize());
            while(!diagnostic.empty() && diagnostic.back()==0) diagnostic.pop_back();
        }
        const bool passed=SUCCEEDED(hr) && effect;
        if(!passed) ++failures;
        report<<"{\"file\":"<<jsonString(path.filename().string())<<",\"passed\":"<<(passed?"true":"false")
              <<",\"hresult\":"<<static_cast<uint32_t>(hr)<<",\"diagnostic\":"<<jsonString(diagnostic)<<"}\n";
    }
    std::cout<<"Original shader compile: "<<paths.size()-failures<<"/"<<paths.size()<<"; "<<sizeof(void*)*8<<"-bit D3DX9_32, "
             <<(legacyCompiler?"experimental legacy compiler flags 0x10800":"original flags 0x800")<<"\n";
    if(failures) throw std::runtime_error("shader failures recorded in "+reportName);
}
}
