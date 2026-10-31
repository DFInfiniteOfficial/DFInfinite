// [2026-10-28] Browser host of the x64 SFMiddleWare (protocol and deviations: mw_browser.hpp).
#include "mw_browser.hpp"
#ifndef NOMINMAX
#define NOMINMAX
#endif
#include <windows.h>
#include "mw_core.hpp"
#include "ui_integration.hpp"
#include <algorithm>
#include <cstring>
#include <map>
#include <memory>
#include <mutex>
namespace df64::mw::browser {
namespace {
constexpr DWORD kMapSize=0x500454;
constexpr size_t kMsgBase=0x0,kMsgSize=0x1c,kMsgCount=0x118,kDirty=0x11c,kView=0x12c,kDoc=0x13c,kPixels=0x144,kUrl=0x500144,
    kCursor=0x500344,kQuit=0x500348,kWidth=0x50034c,kClientPid=0x500350,kStatus=0x500354;
constexpr int kMaxMessages=10,kUrlChars=256,kStatusChars=128;
constexpr int32_t kMaxW=1280,kMaxH=1024;

struct Browser {
    HANDLE process=nullptr,mapping=nullptr,mutex=nullptr;uint8_t* view=nullptr;
    bool firstDocSize=true,owned=false,viewportSet=false;
    std::wstring url;int32_t vp[4]{};
    ULONGLONG lastStart=0;uint32_t restarts=0;
    int32_t& i32(size_t o){return *reinterpret_cast<int32_t*>(view+o);}
};
std::recursive_mutex gLock;
std::map<int64_t,std::unique_ptr<Browser>> gBrowsers;
int64_t gNext=0;
HANDLE gJob=nullptr;HDESK gDesktop=nullptr;bool gDesktopTried=false;
std::wstring gExe;bool gExeResolved=false,gMissingReported=false;

std::wstring moduleDir(){
    HMODULE self=nullptr;wchar_t path[MAX_PATH]{};
    if(GetModuleHandleExW(GET_MODULE_HANDLE_EX_FLAG_FROM_ADDRESS|GET_MODULE_HANDLE_EX_FLAG_UNCHANGED_REFCOUNT,
                          reinterpret_cast<LPCWSTR>(&moduleDir),&self) && GetModuleFileNameW(self,path,MAX_PATH)){
        std::wstring p(path);const auto s=p.find_last_of(L"\\/");return s==std::wstring::npos?std::wstring():p.substr(0,s);
    }
    return {};
}
bool fileExists(const std::wstring& p){const DWORD a=GetFileAttributesW(p.c_str());return a!=INVALID_FILE_ATTRIBUTES && !(a&FILE_ATTRIBUTE_DIRECTORY);}
std::string narrow(const std::wstring& w){
    if(w.empty())return {};
    const int n=WideCharToMultiByte(CP_UTF8,0,w.c_str(),static_cast<int>(w.size()),nullptr,0,nullptr,nullptr);
    std::string s(static_cast<size_t>(n),'\0');WideCharToMultiByte(CP_UTF8,0,w.c_str(),static_cast<int>(w.size()),s.data(),n,nullptr,nullptr);return s;
}
// DF64_BROWSER_EXE, then SFBrowser.exe next to SFMiddleWare.dll; empty = the original's bare name (CreateProcess search path)
const std::wstring& helperExe(){
    if(gExeResolved)return gExe;
    gExeResolved=true;
    wchar_t env[MAX_PATH]{};
    if(GetEnvironmentVariableW(L"DF64_BROWSER_EXE",env,MAX_PATH)>0 && fileExists(env)){gExe=env;return gExe;}
    const auto dir=moduleDir();
    if(!dir.empty() && fileExists(dir+L"\\SFBrowser.exe"))gExe=dir+L"\\SFBrowser.exe";
    return gExe;
}
void ensureDesktop(){
    if(gDesktopTried)return;
    gDesktopTried=true;
    gDesktop=CreateDesktopW(L"SFBrowser",nullptr,nullptr,0,GENERIC_ALL,nullptr);   // 00eb5610 (0x10000000 = GENERIC_ALL)
    if(!gDesktop)logWarn("Browser::WebBrowserManager","CreateDesktop SFBrowser failed: "+std::to_string(GetLastError()));
}
void ensureJob(){
    if(gJob)return;
    gJob=CreateJobObjectW(nullptr,nullptr);
    if(!gJob)return;
    JOBOBJECT_EXTENDED_LIMIT_INFORMATION li{};li.BasicLimitInformation.LimitFlags=JOB_OBJECT_LIMIT_KILL_ON_JOB_CLOSE;
    SetInformationJobObject(gJob,JobObjectExtendedLimitInformation,&li,sizeof(li));
}
void closeHelper(Browser& b){   // 00eb5e20
    if(b.process){CloseHandle(b.process);b.process=nullptr;}
    if(b.view){*reinterpret_cast<int32_t*>(b.view+kQuit)=1;UnmapViewOfFile(b.view);b.view=nullptr;}
    if(b.mapping){CloseHandle(b.mapping);b.mapping=nullptr;}
    if(b.mutex){if(b.owned)ReleaseMutex(b.mutex);CloseHandle(b.mutex);b.mutex=nullptr;b.owned=false;}
}
void writeViewport(Browser& b){   // 00eb5dc0
    if(!b.view)return;
    b.i32(kView)=b.vp[0];b.i32(kView+4)=b.vp[1];b.i32(kView+8)=b.vp[2];b.i32(kView+12)=b.vp[3];
    b.i32(kDirty)=0;b.i32(kDirty+4)=0;b.i32(kDirty+8)=b.vp[2]-b.vp[0];b.i32(kDirty+12)=b.vp[3]-b.vp[1];
}
void writeUrl(Browser& b){   // 00eb5fe0
    if(!b.view)return;
    auto* dst=reinterpret_cast<wchar_t*>(b.view+kUrl);
    const size_t n=std::min(b.url.size(),static_cast<size_t>(kUrlChars-1));
    std::memcpy(dst,b.url.data(),n*sizeof(wchar_t));dst[n]=0;
}
bool startHelper(Browser& b){   // 00eb6040
    b.lastStart=GetTickCount64();
    ensureDesktop();ensureJob();
    const std::wstring& exe=helperExe();
    std::wstring cmd=exe.empty()?std::wstring(L"SFBrowser.exe "):(L"\""+exe+L"\" ");
    wchar_t tmp[MAX_PATH]{};const DWORD tl=GetTempPathW(MAX_PATH,tmp);
    STARTUPINFOW si{};si.cb=sizeof(si);si.dwFlags=STARTF_USESHOWWINDOW;si.wShowWindow=SW_SHOWNORMAL;
    wchar_t desk[]=L"SFBrowser";if(gDesktop)si.lpDesktop=desk;
    PROCESS_INFORMATION pi{};
    if(!CreateProcessW(nullptr,cmd.data(),nullptr,nullptr,FALSE,CREATE_SUSPENDED,nullptr,tl>0?tmp:nullptr,&si,&pi)){
        const DWORD e=GetLastError();
        logError("Browser::SFWebBrowser","Error creating SFBrowserHost process: "+std::to_string(e)+" ("+(exe.empty()?std::string("SFBrowser.exe on the search path"):narrow(exe))+")");
        if(!gMissingReported){gMissingReported=true;Unimplemented::get().report("native",0,"browserCreate","SFBrowser.exe could not be started (error "+std::to_string(e)+"); put SFBrowser.exe + icudt38.dll next to SFMiddleWare.dll");}
        return false;
    }
    if(gJob)AssignProcessToJobObject(gJob,pi.hProcess);
    b.process=pi.hProcess;
    const std::wstring name=L"SFBrowserBuffer"+std::to_wstring(pi.dwProcessId);
    b.mapping=CreateFileMappingW(INVALID_HANDLE_VALUE,nullptr,PAGE_READWRITE,0,kMapSize,name.c_str());
    if(b.mapping)b.view=static_cast<uint8_t*>(MapViewOfFile(b.mapping,FILE_MAP_READ|FILE_MAP_WRITE,0,0,0));
    b.mutex=CreateMutexW(nullptr,FALSE,(name+L"1").c_str());
    if(!b.mutex)logError("Browser::SFWebBrowser","Failed to create mutex");
    if(b.view){std::memset(b.view,0,kMapSize);b.i32(kClientPid)=static_cast<int32_t>(GetCurrentProcessId());}
    else logError("Browser::SFWebBrowser","SFBrowserBuffer mapping failed: "+std::to_string(GetLastError()));
    if(b.mutex && WaitForSingleObject(b.mutex,100)==WAIT_OBJECT_0)b.owned=true;
    ResumeThread(pi.hThread);CloseHandle(pi.hThread);
    logInfo("Browser::SFWebBrowser","SFBrowser.exe pid "+std::to_string(pi.dwProcessId)+" started"+(exe.empty()?std::string():" ("+narrow(exe)+")"));
    return true;
}
Browser* find(int64_t h){const auto it=gBrowsers.find(h);return it==gBrowsers.end()?nullptr:it->second.get();}

// ui2d surface source (00d13400 + 00eb5c50): copies only when the helper rendered at the current viewport width.
bool surface(uint64_t callId,bool full,ui2d::SurfaceFrame& f){
    std::lock_guard<std::recursive_mutex> l(gLock);
    Browser* b=find(static_cast<int64_t>(callId));
    if(!b || !b->view)return false;
    const int32_t vw=b->i32(kView+8)-b->i32(kView),vh=b->i32(kView+12)-b->i32(kView+4);
    const int32_t w=b->i32(kWidth);
    if(w<=0 || w>kMaxW || vw<=0 || vh<=0 || w!=vw)return false;
    ui2d::RectI r{b->i32(kDirty),b->i32(kDirty+4),b->i32(kDirty+8),b->i32(kDirty+12)};
    const bool dirty=r.right!=r.left && r.top!=r.bottom;
    if(!dirty && !full)return false;
    if(full || !dirty)r=ui2d::RectI{0,0,vw,vh};
    r.left=std::clamp(r.left,0,w);r.right=std::clamp(r.right,r.left,std::min(w,vw));
    r.top=std::clamp(r.top,0,std::min(vh,kMaxH));r.bottom=std::clamp(r.bottom,r.top,std::min(vh,kMaxH));
    b->i32(kDirty)=0;b->i32(kDirty+4)=0;b->i32(kDirty+8)=0;b->i32(kDirty+12)=0;
    if(r.right<=r.left || r.bottom<=r.top)return false;
    f.pixels=b->view+kPixels;f.strideBytes=static_cast<uint32_t>(w)*4u;f.rect=r;
    return true;
}
}

int64_t create(){
    std::lock_guard<std::recursive_mutex> l(gLock);
    auto b=std::make_unique<Browser>();
    startHelper(*b);   // a failed start keeps a blank browser (the original logs and continues the same way)
    const int64_t h=0x7fbd000000000000LL+(++gNext);
    gBrowsers.emplace(h,std::move(b));
    return h;
}
void destroy(int64_t h){
    std::lock_guard<std::recursive_mutex> l(gLock);
    const auto it=gBrowsers.find(h);
    if(it==gBrowsers.end()){logWarn("Browser::WebBrowserManager","Attempt to delete nonexistant browser "+std::to_string(h));return;}
    closeHelper(*it->second);gBrowsers.erase(it);
}
void navigate(int64_t h,const std::wstring& url){
    std::lock_guard<std::recursive_mutex> l(gLock);
    Browser* b=find(h);if(!b)return;
    b->url=url;writeUrl(*b);
    logInfo("Browser::SFWebBrowser","navigate "+narrow(url.substr(0,url.find(L"CharacterKey="))));   // never the session key
}
void setViewport(int64_t h,int32_t x,int32_t y,int32_t w,int32_t hgt){
    std::lock_guard<std::recursive_mutex> l(gLock);
    Browser* b=find(h);if(!b)return;
    b->vp[0]=x;b->vp[1]=y;b->vp[2]=x+w;b->vp[3]=y+hgt;b->viewportSet=true;writeViewport(*b);
}
void message(int64_t h,int32_t msg,int32_t wParam,int32_t lParam){   // 012e2220
    std::lock_guard<std::recursive_mutex> l(gLock);
    Browser* b=find(h);if(!b || !b->view)return;
    int32_t& n=b->i32(kMsgCount);
    if(n<0 || n>=kMaxMessages)return;
    uint8_t* e=b->view+kMsgBase+static_cast<size_t>(n)*kMsgSize;
    *reinterpret_cast<int32_t*>(e+4)=msg;*reinterpret_cast<int32_t*>(e+8)=wParam;*reinterpret_cast<int32_t*>(e+0xc)=lParam;
    ++n;
}
int64_t documentSize(int64_t h){   // 00eb9f20
    std::lock_guard<std::recursive_mutex> l(gLock);
    Browser* b=find(h);if(!b || !b->view)return 0;
    if(b->firstDocSize){b->firstDocSize=false;return (int64_t(500)<<32)|500;}
    return (int64_t(static_cast<uint32_t>(b->i32(kDoc)))<<32)|static_cast<uint32_t>(b->i32(kDoc+4));
}
int32_t cursorType(int64_t h){
    std::lock_guard<std::recursive_mutex> l(gLock);
    Browser* b=find(h);return b && b->view?b->i32(kCursor):0;
}
std::wstring statusText(int64_t h){   // 012e22b0: read and clear
    std::lock_guard<std::recursive_mutex> l(gLock);
    Browser* b=find(h);if(!b || !b->view)return {};
    auto* s=reinterpret_cast<wchar_t*>(b->view+kStatus);
    size_t n=0;while(n<kStatusChars-1 && s[n])++n;
    std::wstring r(s,n);s[0]=0;return r;
}
void pump(){   // 00eb5c00 -> 00eb6480 for every browser
    std::lock_guard<std::recursive_mutex> l(gLock);
    for(auto& [h,bp]:gBrowsers){
        Browser& b=*bp;
        if(b.process && WaitForSingleObject(b.process,0)==WAIT_OBJECT_0){
            if(GetTickCount64()-b.lastStart<5000)continue;   // port: rate limit (a crashing helper is not restarted every frame)
            logWarn("Browser::SFWebBrowser","SFBrowser.exe exited; restarting (restart "+std::to_string(++b.restarts)+")");
            closeHelper(b);
            if(startHelper(b)){b.firstDocSize=true;writeUrl(b);if(b.viewportSet)writeViewport(b);}
        }
        if(b.mutex){
            if(b.owned){ReleaseMutex(b.mutex);b.owned=false;}
            Sleep(1);
            const DWORD w=WaitForSingleObject(b.mutex,100);
            b.owned=(w==WAIT_OBJECT_0 || w==WAIT_ABANDONED);
        }
    }
}
void shutdownAll(){
    std::lock_guard<std::recursive_mutex> l(gLock);
    for(auto& [h,b]:gBrowsers)closeHelper(*b);
    gBrowsers.clear();
    ui2d::setSurfaceSource(nullptr);
}
void attachUi(){ui2d::setSurfaceSource(&surface);}
}
