// Executes ONLY original scalar math functions in an anonymous copy of the PE.
// No DLL entry point, imports, game, server, or network code is invoked.
#include "../../native/animation_stream_render.hpp"
#include <windows.h>
#include <fstream>
#include <iostream>
#include <iterator>
#include <cstring>
#include <stdexcept>
#include "../../native/df64_paths.hpp"
__declspec(noinline) static float original(const df64::phys::StreamAcceleration& parameters,float dt,float d,float v,float vt,bool guard){
    const void* params=&parameters;const uintptr_t address=guard?0x013d7c70u:0x013d7d40u;float result;
    if(guard){__asm{
        mov ecx,params
        push vt
        push v
        push d
        push dt
        call address
        movss result,xmm0
    }}else{__asm{
        mov ecx,params
        push vt
        push v
        push d
        push dt
        call address
        fstp result
    }}
    return result;
}
int main(){try{
    static_assert(sizeof(void*)==4,"original code requires x86");
    // Reserve only the scalar functions and their constants, before file buffers.
    // No imports, entry point or other executable sections are mapped.
    std::vector<void*> pages;
    for(uintptr_t address:{0x013d0000u,0x015c0000u,0x01620000u}){
        void* page=VirtualAlloc(reinterpret_cast<void*>(address),0x10000,MEM_RESERVE|MEM_COMMIT,PAGE_EXECUTE_READWRITE);
        if(!page)throw std::runtime_error("original scalar page unavailable");pages.push_back(page);
    }
    std::ifstream file(df64path::client()/L"Build\\All\\Bin\\sfmiddleware_backup_pre_borderless.dll",std::ios::binary);
    std::vector<char> bytes{std::istreambuf_iterator<char>(file),std::istreambuf_iterator<char>()};
    if(bytes.size()<sizeof(IMAGE_DOS_HEADER))throw std::runtime_error("missing original PE");
    const auto* dos=reinterpret_cast<const IMAGE_DOS_HEADER*>(bytes.data());
    const auto* nt=reinterpret_cast<const IMAGE_NT_HEADERS32*>(bytes.data()+dos->e_lfanew);
    if(nt->Signature!=IMAGE_NT_SIGNATURE||nt->OptionalHeader.ImageBase!=0x00a30000u)throw std::runtime_error("unexpected original PE");
    const auto* section=IMAGE_FIRST_SECTION(nt);
    for(void* page:pages){
        const uintptr_t start=reinterpret_cast<uintptr_t>(page),end=start+0x10000;
        for(unsigned i=0;i<nt->FileHeader.NumberOfSections;++i){
            const uintptr_t sectionStart=nt->OptionalHeader.ImageBase+section[i].VirtualAddress;
            const uintptr_t first=std::max(start,sectionStart),last=std::min<uintptr_t>(end,sectionStart+section[i].SizeOfRawData);
            if(first<last)std::memcpy(reinterpret_cast<void*>(first),bytes.data()+section[i].PointerToRawData+first-sectionStart,last-first);
        }
        FlushInstructionCache(GetCurrentProcess(),page,0x10000);
    }
    int checks=0;float maxError=0;
    std::ofstream vectors(df64path::port()/L"reports\\core_blockers\\stream\\original_scalar_vectors.bin",std::ios::binary);
    if(!vectors)throw std::runtime_error("cannot write isolated scalar vectors");
    for(const auto law:std::vector<df64::phys::StreamAcceleration>{{10,20,10,5},{10,20,10,3},{3,7,11,0}})
    for(float dt:{.001f,.01f,.04f,.1f,1.f})for(float d:{-10.f,-1.f,-.01f,0.f,.01f,1.f,10.f})
    for(float v:{-20.f,-2.f,-.1f,0.f,.1f,2.f,20.f})for(float vt:{-20.f,-2.f,-.1f,0.f,.1f,2.f,20.f})for(bool guard:{false,true}){
        const float expected=original(law,dt,d,v,vt,guard);const float actual=guard?law.solve(dt,d,v,vt):law.raw(d,v,vt);
        const float inputs[]{law.accel,law.reverse,law.decel,law.gain,dt,d,v,vt};const uint32_t guarded=guard?1u:0u;
        vectors.write(reinterpret_cast<const char*>(inputs),sizeof inputs);vectors.write(reinterpret_cast<const char*>(&guarded),sizeof guarded);vectors.write(reinterpret_cast<const char*>(&expected),sizeof expected);
        const float error=std::fabs(expected-actual);maxError=std::max(maxError,error);++checks;
        if(!std::isfinite(actual)||error>std::max(1e-5f,std::fabs(expected)*2e-6f)){
            std::cerr<<"FAIL d="<<d<<" v="<<v<<" vt="<<vt<<" dt="<<dt<<" guard="<<guard<<" expected="<<expected<<" actual="<<actual<<"\n";return 1;
        }
    }
    for(void* page:pages)VirtualFree(page,0,MEM_RELEASE);
    vectors.close();if(!vectors)throw std::runtime_error("scalar vector output failed");
    std::cout<<checks<<" original x86 scalar math comparisons passed; max absolute error "<<maxError<<"\n";return 0;
}catch(const std::exception& e){std::cerr<<e.what()<<"\n";return 1;}}
