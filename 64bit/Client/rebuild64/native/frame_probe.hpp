#pragma once
// Opt-in renderer diagnostic. Reads this game's swap-chain pixels, not a
// desktop/window screenshot. No input injection, render-state or gameplay edits.
// Requests: DF64_FRAME_PROBE=1 + the fixed file rebuild64/tmp/world_frame_probe.request (one tag per file), or arm(tag)
// (DF64_FREEZE_FRAME capture, INTEGRATION_SLICE2_3.md). poll() is the D3D9 path; a backend without a D3D9 device calls
// takeRequest() and store() with its own read-back (same files, same JSON).
#include "graphics.hpp"
#include <filesystem>
#include <fstream>
#include <optional>
#include <cstdlib>
#include <algorithm>
#include <string>
#include <vector>
#include "df64_paths.hpp"
namespace df64 {
class FrameProbe {
    bool enabled_=false;uint32_t captures_=0;std::string armed_;
    const std::filesystem::path root_=df64path::port();
    static bool validTag(const std::string& tag){return !tag.empty()&&tag.size()<=64&&std::all_of(tag.begin(),tag.end(),[](unsigned char c){return (c>='a'&&c<='z')||(c>='A'&&c<='Z')||(c>='0'&&c<='9')||c=='_'||c=='-';});}
public:
    struct Report {std::string tag;uint32_t width=0,height=0;uint64_t nonblack=0;bool targetIsBackBuffer=false;};
    FrameProbe(){char* value=nullptr;size_t n=0;if(_dupenv_s(&value,&n,"DF64_FRAME_PROBE")==0&&value){enabled_=std::string(value)=="1";std::free(value);}}
    // One automatic capture on the next poll (works without DF64_FRAME_PROBE; still bounded by the 32-capture limit).
    void arm(const std::string& tag){if(!validTag(tag))throw std::runtime_error("invalid frame probe tag");armed_=tag;}
    std::optional<std::string> takeRequest(){
        if(captures_>=32)return {};
        if(!armed_.empty()){std::string tag;tag.swap(armed_);return tag;}
        if(!enabled_)return {};
        const auto request=root_/L"tmp/world_frame_probe.request";
        std::error_code ec;if(!std::filesystem::exists(request,ec))return {};
        std::ifstream input(request,std::ios::binary);char buffer[67]{};input.getline(buffer,sizeof(buffer));const bool truncated=input.fail()&&!input.eof();std::string tag(buffer);input.close();
        // The only consumed file is the fixed request beneath rebuild64/tmp.
        std::filesystem::remove(request,ec);
        if(!tag.empty()&&tag.back()=='\r')tag.pop_back();
        if(truncated||!validTag(tag))throw std::runtime_error("invalid frame probe tag");
        return tag;
    }
    // pixels: width*height*4 bytes, B,G,R,A rows top-down. format: the D3DFORMAT number (D3D9) or DXGI format + 0x10000.
    Report store(const std::string& tag,uint32_t width,uint32_t height,uint32_t format,const std::vector<uint8_t>& pixels,bool targetIsBackBuffer){
        Report result{tag,width,height,0,targetIsBackBuffer};
        for(size_t i=0;i+3<pixels.size();i+=4)if(pixels[i]||pixels[i+1]||pixels[i+2])++result.nonblack;
        const auto directory=root_/L"reports/overnight/live_render";std::filesystem::create_directories(directory);
        std::ofstream image(directory/(tag+".bgra"),std::ios::binary);image.write(reinterpret_cast<const char*>(pixels.data()),static_cast<std::streamsize>(pixels.size()));if(!image)throw std::runtime_error("frame probe pixel write failed");
        std::ofstream metadata(directory/(tag+".json"));metadata<<"{\n  \"tag\": \""<<tag<<"\",\n  \"width\": "<<width<<",\n  \"height\": "<<height<<",\n  \"format\": "<<format<<",\n  \"rgb_nonblack_pixels\": "<<result.nonblack<<",\n  \"target_is_swapchain\": "<<(result.targetIsBackBuffer?"true":"false")<<"\n}\n";if(!metadata)throw std::runtime_error("frame probe metadata write failed");
        ++captures_;return result;
    }
    std::optional<Report> poll(IDirect3DDevice9* device){
        const auto tag=takeRequest();if(!tag)return {};
        ComPtr<IDirect3DSurface9> back,current,readback;
        graphicsCheck(device->GetBackBuffer(0,0,D3DBACKBUFFER_TYPE_MONO,&back),"frame probe swap-chain buffer");
        graphicsCheck(device->GetRenderTarget(0,&current),"frame probe current render target");
        D3DSURFACE_DESC desc{};graphicsCheck(back->GetDesc(&desc),"frame probe back buffer description");
        if((desc.Format!=D3DFMT_A8R8G8B8&&desc.Format!=D3DFMT_X8R8G8B8)||desc.MultiSampleType!=D3DMULTISAMPLE_NONE||desc.Width>8192||desc.Height>8192||!desc.Width||!desc.Height)throw std::runtime_error("unsupported diagnostic swap-chain format");
        graphicsCheck(device->CreateOffscreenPlainSurface(desc.Width,desc.Height,desc.Format,D3DPOOL_SYSTEMMEM,&readback,nullptr),"frame probe staging buffer");
        graphicsCheck(device->GetRenderTargetData(back.Get(),readback.Get()),"frame probe read actual presented pixels");
        D3DLOCKED_RECT lock{};graphicsCheck(readback->LockRect(&lock,nullptr,D3DLOCK_READONLY),"frame probe staging lock");
        const size_t row=static_cast<size_t>(desc.Width)*4;std::vector<uint8_t> pixels(row*desc.Height);
        for(size_t y=0;y<desc.Height;++y){const auto* source=static_cast<const uint8_t*>(lock.pBits)+y*static_cast<size_t>(lock.Pitch);std::copy_n(source,row,pixels.data()+y*row);}
        graphicsCheck(readback->UnlockRect(),"frame probe unlock");
        return store(*tag,desc.Width,desc.Height,static_cast<uint32_t>(desc.Format),pixels,current.Get()==back.Get());
    }
};
}
