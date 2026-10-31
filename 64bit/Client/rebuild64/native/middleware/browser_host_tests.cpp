// [2026-10-28] Integration test of the browser host (mw_browser.cpp) against the ORIGINAL helper SFBrowser.exe: create a browser,
// set a viewport, navigate to a local file, pump frames like BrowserModule::tick and read the pixels through the 2D UI surface
// source (the path the SF2DSpriteDC draw uses). Then a synthesized click on a link must navigate to a second page, and a wheel
// scroll through the viewport must move the picture. No window, no network: file:// pages in %TEMP%. Skips (exit 0) when
// SFBrowser.exe is not next to the test (DF64_BROWSER_EXE overrides).
#include "mw_browser.hpp"
#include "ui_integration.hpp"
#include <windows.h>
#include <chrono>
#include <cstdio>
#include <fstream>
#include <string>
#include <thread>
namespace df64::ui2d {
static SurfaceSource gSource=nullptr;
void setSurfaceSource(SurfaceSource s){gSource=s;}
}
using namespace df64;
static int fails=0;
static void check(bool ok,const char* what){std::printf("%s %s\n",ok?"PASS":"FAIL",what);if(!ok)++fails;}
static uint32_t pixel(const ui2d::SurfaceFrame& f,int x,int y){return *reinterpret_cast<const uint32_t*>(f.pixels+static_cast<size_t>(y)*f.strideBytes+static_cast<size_t>(x)*4)&0x00ffffffu;}
// pumps until the surface source delivers a frame (or the timeout); returns the last full frame
static bool frame(int64_t h,ui2d::SurfaceFrame& f,int ms,bool full=true){
    const auto end=std::chrono::steady_clock::now()+std::chrono::milliseconds(ms);
    while(std::chrono::steady_clock::now()<end){
        mw::browser::pump();
        ui2d::SurfaceFrame g;
        if(ui2d::gSource && ui2d::gSource(static_cast<uint64_t>(h),full,g)){f=g;return true;}
        std::this_thread::sleep_for(std::chrono::milliseconds(15));
    }
    return false;
}
static bool waitColor(int64_t h,int x,int y,uint32_t want,int ms,uint32_t& got){
    const auto end=std::chrono::steady_clock::now()+std::chrono::milliseconds(ms);
    while(std::chrono::steady_clock::now()<end){
        ui2d::SurfaceFrame f;
        if(frame(h,f,200) && (got=pixel(f,x,y))==want)return true;
    }
    return false;
}
int main(){
    wchar_t self[MAX_PATH]{};GetModuleFileNameW(nullptr,self,MAX_PATH);
    std::wstring dir(self);dir=dir.substr(0,dir.find_last_of(L"\\/"));
    wchar_t env[MAX_PATH]{};
    if(GetEnvironmentVariableW(L"DF64_BROWSER_EXE",env,MAX_PATH)==0 && GetFileAttributesW((dir+L"\\SFBrowser.exe").c_str())==INVALID_FILE_ATTRIBUTES){
        std::printf("SKIP no SFBrowser.exe next to the test\n");return 0;
    }
    if(!env[0])SetEnvironmentVariableW(L"DF64_BROWSER_EXE",(dir+L"\\SFBrowser.exe").c_str());   // the test exe is not SFMiddleWare.dll
    wchar_t tmp[MAX_PATH]{};GetTempPathW(MAX_PATH,tmp);
    const std::wstring base=std::wstring(tmp)+L"df64_browser_test_"+std::to_wstring(GetCurrentProcessId());
    {std::ofstream a(base+L"_a.html");a<<"<html><body style='margin:0;background:#ff0000'><a href='"<<"df64_browser_test_"<<GetCurrentProcessId()<<"_b.html' style='display:block;width:200px;height:100px;background:#00ff00'>link</a><div style='height:3000px'></div></body></html>";}
    {std::ofstream b(base+L"_b.html");b<<"<html><body style='margin:0;background:#0000ff'>two</body></html>";}
    mw::browser::attachUi();
    check(ui2d::gSource!=nullptr,"surface source registered");
    const int64_t h=mw::browser::create();
    mw::browser::setViewport(h,0,0,640,480);
    mw::browser::navigate(h,L"file:///"+base+L"_a.html");
    check(mw::browser::documentSize(h)==((int64_t(500)<<32)|500),"documentSize 500x500 right after creation (00eb9f20)");
    uint32_t got=0;
    check(waitColor(h,300,300,0xff0000,30000,got),"page A rendered: red background at (300,300)");
    check(waitColor(h,20,20,0x00ff00,5000,got),"page A rendered: green link at (20,20)");
    ui2d::SurfaceFrame f;
    check(frame(h,f,2000) && f.strideBytes==640*4 && f.rect.right==640 && f.rect.bottom==480,"full frame 640x480, stride = rendered width");
    const int64_t ds=mw::browser::documentSize(h);
    std::printf("     document %lld x %lld\n",static_cast<long long>(ds>>32),static_cast<long long>(ds&0xffffffff));
    check((ds&0xffffffff)>=3000,"document height from the helper (>= 3000)");
    // scroll by moving the viewport (bux.hF): rows 0..99 of the page are the green link; at top=150 row 0 is red
    mw::browser::setViewport(h,0,150,640,480);
    check(waitColor(h,20,20,0xff0000,5000,got),"viewport top 150: the link scrolled out (red at (20,20))");
    mw::browser::setViewport(h,0,0,640,480);
    check(waitColor(h,20,20,0x00ff00,5000,got),"viewport back at 0: link visible again");
    // click (cnq.k / i / j: WM_MOUSEMOVE, WM_LBUTTONDOWN, WM_LBUTTONUP with lParam = x | y << 16)
    const int32_t lp=50|(50<<16);
    mw::browser::message(h,512,0,lp);mw::browser::message(h,513,1,lp);mw::browser::message(h,514,0,lp);
    check(waitColor(h,300,300,0x0000ff,15000,got),"click on the link navigated to page B (blue)");
    mw::browser::destroy(h);
    mw::browser::shutdownAll();
    DeleteFileW((base+L"_a.html").c_str());DeleteFileW((base+L"_b.html").c_str());
    std::printf("browser host: %s\n",fails==0?"ALL PASS":"FAILURES");
    return fails==0?0:1;
}
