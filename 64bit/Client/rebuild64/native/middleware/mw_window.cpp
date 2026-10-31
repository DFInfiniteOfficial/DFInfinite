#include "mw_window.hpp"
#include <algorithm>
#include <stdexcept>
#include <vector>
namespace df64::mw {
namespace {constexpr wchar_t kClass[]=L"DF64GameWindow";}
namespace {
// ---- display options helpers (see mw_window.hpp) ----
struct Monitor {std::wstring device;RECT rect{},work{};int number=0;bool primary=false;};
BOOL CALLBACK collectMonitor(HMONITOR h,HDC,LPRECT,LPARAM p){
    MONITORINFOEXW mi{};mi.cbSize=sizeof mi;if(!GetMonitorInfoW(h,&mi))return TRUE;
    Monitor m;m.device=mi.szDevice;m.rect=mi.rcMonitor;m.work=mi.rcWork;m.primary=(mi.dwFlags&MONITORINFOF_PRIMARY)!=0;
    const auto pos=m.device.find_last_not_of(L"0123456789");if(pos!=std::wstring::npos&&pos+1<m.device.size())m.number=_wtoi(m.device.c_str()+pos+1);
    reinterpret_cast<std::vector<Monitor>*>(p)->push_back(m);return TRUE;}
std::vector<Monitor> monitors(){std::vector<Monitor> all;EnumDisplayMonitors(nullptr,nullptr,collectMonitor,reinterpret_cast<LPARAM>(&all));return all;}
Monitor pickMonitor(int want,std::string* note){
    const auto all=monitors();
    if(want>0){for(const auto& m:all)if(m.number==want)return m;if(note)*note="monitor "+std::to_string(want)+" not found, primary used";}
    for(const auto& m:all)if(m.primary)return m;if(!all.empty())return all.front();
    Monitor m;m.rect={0,0,GetSystemMetrics(SM_CXSCREEN),GetSystemMetrics(SM_CYSCREEN)};m.work=m.rect;m.primary=true;return m;}
Monitor monitorByDevice(const std::wstring& device){for(const auto& m:monitors())if(m.device==device)return m;return pickMonitor(0,nullptr);}
std::string sizeText(LONG w,LONG h){return std::to_string(w)+"x"+std::to_string(h);}
// Only landscape sizes are supported (owner 2026-10-30). On a portrait monitor the full-monitor modes use the widest
// 16:9 landscape area that fits, centred (a popup; the rest of the monitor stays black / the desktop).
bool portrait(const RECT& r){return r.bottom-r.top>r.right-r.left;}
RECT landscapeRect(const RECT& r){const LONG w=r.right-r.left,h=std::min<LONG>(r.bottom-r.top,w*9/16);const LONG y=r.top+((r.bottom-r.top)-h)/2;return {r.left,y,r.left+w,y+h};}
DWORD styleOf(const std::string& mode){
    if(mode=="borderless"||mode=="fullscreen")return WS_POPUP;
    // audit3 L3-05: the default stays the 32-bit fixed-size window (WS_CAPTION|WS_SYSMENU|WS_MINIMIZEBOX, no thick frame).
    DWORD s=WS_OVERLAPPED|WS_CAPTION|WS_SYSMENU|WS_MINIMIZEBOX;if(mode=="resizable")s|=WS_THICKFRAME|WS_MAXIMIZEBOX;return s;}
SIZE frameExtra(DWORD style){RECT r{0,0,100,100};AdjustWindowRect(&r,style,FALSE);return {r.right-r.left-100,r.bottom-r.top-100};}
int monitorNumber(const std::wstring& d){const auto pos=d.find_last_not_of(L"0123456789");return pos!=std::wstring::npos&&pos+1<d.size()?_wtoi(d.c_str()+pos+1):0;}
// Per-monitor DPI awareness (v2) before the first window: window sizes, the swapchain and the Unity child are physical
// pixels on every scaling setting (without it a 150 % desktop shows a bitmap-stretched, blurry window).
void dpiAware(){using Fn=BOOL(WINAPI*)(HANDLE);static bool done=false;if(done)return;done=true;
    if(auto u=GetModuleHandleW(L"user32.dll"))if(auto f=reinterpret_cast<Fn>(reinterpret_cast<void*>(GetProcAddress(u,"SetProcessDpiAwarenessContext"))))f(reinterpret_cast<HANDLE>(static_cast<intptr_t>(-4)));}
}
GameWindow::GameWindow(int width,int height,bool fullScreen,const std::string& title){
    DisplayRequest d;d.mode=fullScreen?"fullscreen":"windowed";d.width=width;d.height=height;create(d,title);}
GameWindow::GameWindow(const DisplayRequest& display,const std::string& title){create(display,title);}
void GameWindow::create(const DisplayRequest& display,const std::string& title){
    dpiAware();
    instance_=GetModuleHandleW(nullptr);
    // SFInputConstants$SFCursorType order (blq.Sr): APPSTARTING..WAIT.
    const LPCWSTR ids[14]={IDC_APPSTARTING,IDC_ARROW,IDC_CROSS,IDC_HAND,IDC_HELP,IDC_IBEAM,IDC_NO,IDC_SIZEALL,IDC_SIZENESW,IDC_SIZENS,IDC_SIZENWSE,IDC_SIZEWE,IDC_UPARROW,IDC_WAIT};
    for(size_t i=0;i<cursors_.size();++i)cursors_[i]=LoadCursorW(nullptr,ids[i]);
    WNDCLASSEXW cls{};cls.cbSize=sizeof(cls);cls.style=CS_DBLCLKS|CS_OWNDC;cls.lpfnWndProc=&GameWindow::proc;cls.hInstance=instance_;
    cls.hCursor=cursors_[1];cls.lpszClassName=kClass;cls.hbrBackground=static_cast<HBRUSH>(GetStockObject(BLACK_BRUSH));
    if(!RegisterClassExW(&cls) && GetLastError()!=ERROR_CLASS_ALREADY_EXISTS)throw std::runtime_error("game window class registration failed");
    // ---- mode, monitor and render size ----
    const bool startMax=display.mode=="maximized";   // [2026-10-30] maximized: the resizable window, started maximized, rendered 1:1 at that size
    mode_=startMax?std::string("resizable"):display.mode;if(mode_!="resizable"&&mode_!="borderless"&&mode_!="fullscreen")mode_="windowed";
    std::string note;const Monitor mon=pickMonitor(display.monitor,&note);device_=mon.device;monitor_=mon.primary?0:mon.number;saveFile_=display.saveFile;
    const LONG monW=mon.rect.right-mon.rect.left,monH=mon.rect.bottom-mon.rect.top;
    const auto add=[&](const std::string& t){note+=(note.empty()?"":"; ")+t;};
    const bool tall=portrait(mon.rect);const RECT land=landscapeRect(mon.rect);
    LONG w=display.native?(tall?land.right-land.left:monW):std::max(display.width,320),h=display.native?(tall?land.bottom-land.top:monH):std::max(display.height,200);refreshHz_=display.refreshHz;
    if(h>w){add("portrait size "+sizeText(w,h)+" not supported, "+sizeText(h,w)+" used");std::swap(w,h);}
    if(tall&&mode_=="fullscreen"){add("exclusive fullscreen on a portrait monitor: landscape borderless area used");mode_="borderless";}
    windowedW_=w;windowedH_=h;
    if(mode_=="borderless"){
        if(tall){w=land.right-land.left;h=land.bottom-land.top;add("portrait monitor: landscape "+sizeText(w,h)+" area");}else{w=monW;h=monH;}
        if(windowedW_>=w||windowedH_>=h){windowedW_=w*3/4;windowedH_=h*3/4;}   // Alt+Enter window size
    }else if(mode_=="fullscreen"){
        DEVMODEW cur{};cur.dmSize=sizeof cur;EnumDisplaySettingsW(device_.c_str(),ENUM_CURRENT_SETTINGS,&cur);
        DEVMODEW dm{};dm.dmSize=sizeof dm;dm.dmPelsWidth=DWORD(w);dm.dmPelsHeight=DWORD(h);dm.dmFields=DM_PELSWIDTH|DM_PELSHEIGHT;
        if(refreshHz_>0){dm.dmDisplayFrequency=DWORD(refreshHz_);dm.dmFields|=DM_DISPLAYFREQUENCY;}
        const bool same=DWORD(w)==cur.dmPelsWidth&&DWORD(h)==cur.dmPelsHeight&&(refreshHz_<=0||DWORD(refreshHz_)==cur.dmDisplayFrequency);
        if(!same&&ChangeDisplaySettingsExW(device_.c_str(),&dm,nullptr,CDS_FULLSCREEN|CDS_TEST,nullptr)!=DISP_CHANGE_SUCCESSFUL){
            add("display mode "+sizeText(w,h)+(refreshHz_>0?"@"+std::to_string(refreshHz_):std::string())+" not supported by "+narrow(device_)+", current "+sizeText(LONG(cur.dmPelsWidth),LONG(cur.dmPelsHeight))+" used");
            w=LONG(cur.dmPelsWidth);h=LONG(cur.dmPelsHeight);refreshHz_=0;}
        if(windowedW_>=monW||windowedH_>=monH){windowedW_=monW*3/4;windowedH_=monH*3/4;}
    }else{   // framed: the client must fit the monitor's work area (the aspect is kept)
        const SIZE extra=frameExtra(styleOf(mode_));const LONG maxW=(mon.work.right-mon.work.left)-extra.cx,maxH=(mon.work.bottom-mon.work.top)-extra.cy;
        if(w>maxW||h>maxH){const double k=std::min(double(maxW)/w,double(maxH)/h);const LONG nw=std::max<LONG>(320,LONG(w*k)),nh=std::max<LONG>(200,LONG(h*k));
            add("window "+sizeText(w,h)+" does not fit the "+sizeText(mon.work.right-mon.work.left,mon.work.bottom-mon.work.top)+" work area of "+narrow(device_)+", "+sizeText(nw,nh)+" used");w=nw;h=nh;}
        windowedW_=w;windowedH_=h;
    }
    renderW_=w;renderH_=h;fsW_=w;fsH_=h;lastWindowedMode_=mode_=="resizable"?"resizable":"windowed";
    fullScreen_=mode_=="fullscreen";
    hwnd_=CreateWindowExW(0,kClass,widen(title).c_str(),styleOf(mode_),mon.rect.left,mon.rect.top,w,h,nullptr,nullptr,instance_,this);
    if(!hwnd_)throw std::runtime_error("game window creation failed");
    applyMode(true);
    ShowWindow(hwnd_,startMax?SW_MAXIMIZE:SW_SHOW);UpdateWindow(hwnd_);
    if(startMax){const SIZE mc=clientSize();if(mc.cx>0&&mc.cy>0){renderW_=mc.cx;renderH_=mc.cy;windowedW_=mc.cx;windowedH_=mc.cy;}maximized_=true;}
    active_=GetForegroundWindow()==hwnd_;
    const SIZE c=clientSize();
    logInfo("GameWindow","display: "+mode_+" "+sizeText(renderW_,renderH_)+(fullScreen_&&refreshHz_>0?"@"+std::to_string(refreshHz_):std::string())+" on "+narrow(device_)+(mon.primary?" (primary)":"")
        +", client "+sizeText(c.cx,c.cy)+(note.empty()?std::string():" - "+note)+" (Alt+Enter: borderless <-> windowed)");
}
bool GameWindow::setDisplayMode(bool on){
    if(!on){if(displayChanged_){ChangeDisplaySettingsExW(device_.c_str(),nullptr,nullptr,0,nullptr);displayChanged_=false;}return true;}
    DEVMODEW cur{};cur.dmSize=sizeof cur;EnumDisplaySettingsW(device_.c_str(),ENUM_CURRENT_SETTINGS,&cur);
    if(cur.dmPelsWidth==DWORD(fsW_)&&cur.dmPelsHeight==DWORD(fsH_)&&(refreshHz_<=0||cur.dmDisplayFrequency==DWORD(refreshHz_)))return true;
    DEVMODEW dm{};dm.dmSize=sizeof dm;dm.dmPelsWidth=DWORD(fsW_);dm.dmPelsHeight=DWORD(fsH_);dm.dmFields=DM_PELSWIDTH|DM_PELSHEIGHT;
    if(refreshHz_>0){dm.dmDisplayFrequency=DWORD(refreshHz_);dm.dmFields|=DM_DISPLAYFREQUENCY;}
    const LONG r=ChangeDisplaySettingsExW(device_.c_str(),&dm,nullptr,CDS_FULLSCREEN,nullptr);
    if(r!=DISP_CHANGE_SUCCESSFUL){logWarn("GameWindow","display mode "+sizeText(fsW_,fsH_)+" refused ("+std::to_string(r)+")");return false;}
    displayChanged_=true;logInfo("GameWindow","exclusive display mode "+sizeText(fsW_,fsH_)+(refreshHz_>0?"@"+std::to_string(refreshHz_):std::string())+" on "+narrow(device_));return true;
}
void GameWindow::applyMode(bool initial){
    if(!hwnd_)return;applying_=true;
    const DWORD style=styleOf(mode_);
    SetWindowLongPtrW(hwnd_,GWL_STYLE,static_cast<LONG_PTR>(style|(IsWindowVisible(hwnd_)?WS_VISIBLE:0)));
    setDisplayMode(mode_=="fullscreen");
    const Monitor mon=monitorByDevice(device_);
    RECT target{};const LONG cw0=initial?renderW_:windowedW_,ch0=initial?renderH_:windowedH_;LONG cw=cw0,ch=ch0;
    if(mode_=="borderless"||mode_=="fullscreen")target=portrait(mon.rect)?landscapeRect(mon.rect):mon.rect;
    else{
        const SIZE extra=frameExtra(style);const LONG maxW=(mon.work.right-mon.work.left)-extra.cx,maxH=(mon.work.bottom-mon.work.top)-extra.cy;
        if(cw>maxW||ch>maxH){const double k=std::min(double(maxW)/cw,double(maxH)/ch);cw=LONG(cw*k);ch=LONG(ch*k);}
        const LONG x=mon.work.left+std::max<LONG>(0,((mon.work.right-mon.work.left)-(cw+extra.cx))/2),y=mon.work.top+std::max<LONG>(0,((mon.work.bottom-mon.work.top)-(ch+extra.cy))/2);
        target={x,y,x+cw+extra.cx,y+ch+extra.cy};
    }
    SetWindowPos(hwnd_,HWND_TOP,target.left,target.top,target.right-target.left,target.bottom-target.top,SWP_FRAMECHANGED|SWP_NOACTIVATE);
    if(mode_=="windowed"||mode_=="resizable"){   // exact client size (AdjustWindowRect can differ from the real frame on other DPIs)
        RECT c{};GetClientRect(hwnd_,&c);const LONG dw=cw-(c.right-c.left),dh=ch-(c.bottom-c.top);
        if(dw||dh)SetWindowPos(hwnd_,nullptr,0,0,target.right-target.left+dw,target.bottom-target.top+dh,SWP_NOMOVE|SWP_NOZORDER|SWP_NOACTIVATE);
    }
    fullScreen_=mode_=="fullscreen";
    if(confined_)confineCursor(true);
    applying_=false;
}
void GameWindow::toggleBorderless(){
    if(!hwnd_)return;
    const std::string from=mode_;
    mode_=(mode_=="borderless"||mode_=="fullscreen")?lastWindowedMode_:"borderless";
    applyMode(false);
    const SIZE c=clientSize();
    logInfo("GameWindow","Alt+Enter: "+from+" -> "+mode_+", client "+sizeText(c.cx,c.cy)+", render "+sizeText(renderW_,renderH_)+((c.cx!=renderW_||c.cy!=renderH_)?" (render follows)":""));
    save();
}
void GameWindow::save()const{
    if(saveFile_.empty())return;
    int mon=monitor_;
    if(hwnd_){MONITORINFOEXW mi{};mi.cbSize=sizeof mi;if(GetMonitorInfoW(MonitorFromWindow(hwnd_,MONITOR_DEFAULTTONEAREST),&mi))mon=(mi.dwFlags&MONITORINFOF_PRIMARY)?0:monitorNumber(mi.szDevice);}
    const LONG w=mode_=="fullscreen"?fsW_:windowedW_,h=mode_=="fullscreen"?fsH_:windowedH_;
    std::string text="# 64-bit client display settings (written by tools\\launch_client64.ps1 and by the client: Alt+Enter, resizable window size)\n"
        "# display_mode = windowed | resizable | maximized | borderless | fullscreen ; window_mode = WxH[@Hz] | native ; monitor = 0 (primary) | Windows display number\n";
    const std::string savedMode=mode_=="resizable"&&maximized_?std::string("maximized"):mode_;
    text+="display_mode="+savedMode+"\nwindow_mode="+sizeText(w,h)+(mode_=="fullscreen"&&refreshHz_>0?"@"+std::to_string(refreshHz_):std::string())+"\nmonitor="+std::to_string(mon)+"\n";
    std::error_code ec;std::filesystem::create_directories(saveFile_.parent_path(),ec);
    std::ofstream out(saveFile_,std::ios::binary|std::ios::trunc);if(out){out<<text;logInfo("GameWindow","display settings saved: "+mode_+" "+sizeText(w,h)+" monitor "+std::to_string(mon));}
    else logWarn("GameWindow","display settings not saved: "+narrow(saveFile_.wstring()));
}
// ---- in-game Options > Video (2026-10-30) ----
namespace {
const int kStandardSizes[][2]={{1280,720},{1280,800},{1366,768},{1440,900},{1600,900},{1680,1050},{1920,1080},{1920,1200},{2560,1080},
    {2560,1440},{2560,1600},{3440,1440},{3840,1600},{3840,2160},{5120,1440},{5120,2160},{7680,4320}};   // = -ListDisplayModes $standard
// The monitor's exclusive modes as -ListDisplayModes: 32 bpp, landscape, >= 1024 wide, the highest refresh of each size.
std::vector<VideoMode> exclusiveModes(const std::wstring& device){
    std::vector<VideoMode> out;
    for(DWORD i=0;;++i){DEVMODEW d{};d.dmSize=sizeof d;if(!EnumDisplaySettingsW(device.c_str(),i,&d))break;
        if(d.dmBitsPerPel!=32||d.dmPelsWidth<=d.dmPelsHeight||d.dmPelsWidth<1024)continue;
        auto it=std::find_if(out.begin(),out.end(),[&](const VideoMode& m){return m.width==int(d.dmPelsWidth)&&m.height==int(d.dmPelsHeight);});
        if(it==out.end())out.push_back({int(d.dmPelsWidth),int(d.dmPelsHeight),int(d.dmDisplayFrequency)});
        else it->refreshHz=std::max(it->refreshHz,int(d.dmDisplayFrequency));}
    return out;}
}
VideoMode GameWindow::currentVideoMode()const{
    DEVMODEW cur{};cur.dmSize=sizeof cur;EnumDisplaySettingsW(device_.c_str(),ENUM_CURRENT_SETTINGS,&cur);
    if(mode_=="fullscreen")return {int(fsW_),int(fsH_),displayChanged_&&refreshHz_>0?refreshHz_:int(cur.dmDisplayFrequency)};
    return {int(renderW_),int(renderH_),int(cur.dmDisplayFrequency)};}
std::vector<VideoMode> GameWindow::videoModes()const{
    const Monitor mon=monitorByDevice(device_);
    DEVMODEW cur{};cur.dmSize=sizeof cur;EnumDisplaySettingsW(device_.c_str(),ENUM_CURRENT_SETTINGS,&cur);
    const int hz=int(cur.dmDisplayFrequency);
    std::vector<VideoMode> out=exclusiveModes(device_);
    const auto add=[&](int w,int h){if(w<=h)return;   // landscape only
        if(std::none_of(out.begin(),out.end(),[&](const VideoMode& m){return m.width==w&&m.height==h;}))out.push_back({w,h,hz});};
    const LONG workW=mon.work.right-mon.work.left,workH=mon.work.bottom-mon.work.top;
    for(const auto& s:kStandardSizes)if(s[0]<workW&&s[1]<workH)add(s[0],s[1]);
    add(int(cur.dmPelsWidth),int(cur.dmPelsHeight));   // native (the desktop mode; not changed while windowed)
    const VideoMode now=currentVideoMode();add(now.width,now.height);
    std::sort(out.begin(),out.end(),[](const VideoMode& a,const VideoMode& b){return a.width*a.height!=b.width*b.height?a.width*a.height<b.width*b.height:a.width<b.width;});
    return out;}
void GameWindow::videoFullscreen(bool on){
    if(!hwnd_||on==(mode_=="fullscreen"))return;
    const std::string from=mode_;
    if(on){
        if(portrait(monitorByDevice(device_).rect)){logWarn("GameWindow","Options > Video: exclusive fullscreen is not offered on a portrait monitor");return;}
        beforeExclusive_=mode_;mode_="fullscreen";
    }else mode_=beforeExclusive_.empty()?lastWindowedMode_:beforeExclusive_;
    maximized_=false;
    applyMode(false);
    if(on&&!displayChanged_){   // the monitor refused fsW_ x fsH_: stay windowed, nothing saved that cannot start
        logWarn("GameWindow","Options > Video: exclusive "+sizeText(fsW_,fsH_)+" not available, back to "+from);mode_=from;applyMode(false);return;}
    const SIZE c=clientSize();
    logInfo("GameWindow","Options > Video: "+from+" -> "+mode_+", client "+sizeText(c.cx,c.cy)+", render "+sizeText(renderW_,renderH_)+((c.cx!=renderW_||c.cy!=renderH_)?" (render follows)":""));
    save();
}
void GameWindow::videoResolution(int w,int h){
    if(!hwnd_)return;
    if(w<320||h<200||w>16384||h>16384||h>w){logWarn("GameWindow","Options > Video: resolution "+sizeText(w,h)+" ignored (landscape only)");return;}
    if(mode_=="fullscreen"){
        if(w==fsW_&&h==fsH_)return;
        const LONG oldW=fsW_,oldH=fsH_;const int oldHz=refreshHz_;
        fsW_=w;fsH_=h;refreshHz_=0;
        for(const auto& m:exclusiveModes(device_))if(m.width==w&&m.height==h)refreshHz_=m.refreshHz;
        applyMode(false);
        if(!displayChanged_){logWarn("GameWindow","Options > Video: exclusive "+sizeText(w,h)+" refused by the monitor, kept "+sizeText(oldW,oldH));
            fsW_=oldW;fsH_=oldH;refreshHz_=oldHz;applyMode(false);return;}
    }else if(mode_=="borderless"){
        // [2026-10-30] owner: a resolution picked while borderless no longer leaves borderless. Borderless always covers
        // the monitor; the size is kept as the window size (used when Windowed is picked in the Display mode dropdown).
        if(w==renderW_&&h==renderH_)return;   // the size borderless already shows (an Apply of other settings)
        if(w==windowedW_&&h==windowedH_)return;
        windowedW_=w;windowedH_=h;restoreMaximized_=false;
        logInfo("GameWindow","Options > Video: resolution "+sizeText(w,h)+" picked while borderless: kept as the window size, still borderless");
        save();return;
    }else{
        if(w==windowedW_&&h==windowedH_&&!maximized_)return;
        windowedW_=w;windowedH_=h;
        if(mode_=="resizable"&&IsZoomed(hwnd_)){applying_=true;ShowWindow(hwnd_,SW_RESTORE);applying_=false;}
        maximized_=false;
        applyMode(false);
    }
    const SIZE c=clientSize();
    logInfo("GameWindow","Options > Video: resolution "+sizeText(w,h)+" ("+mode_+"), client "+sizeText(c.cx,c.cy)+", render "+sizeText(renderW_,renderH_)
        +((c.cx!=renderW_||c.cy!=renderH_)?" - render follows":""));
    save();
}
// [2026-10-30] Options > Video "Display mode" dropdown (Windowed / Fullscreen (exclusive) / Borderless windowed). The mode
// changes only here; the resolution dropdown only changes sizes (videoResolution). Windowed keeps the windowed style used
// before (windowed / resizable, maximized again if it was maximized and no size was picked).
void GameWindow::videoDisplay(int pick,int w,int h,bool sizePicked){
    if(!hwnd_)return;
    if(pick<0||pick>2){logWarn("GameWindow","Options > Video: display mode "+std::to_string(pick)+" ignored");return;}
    const bool valid=w>=320&&h>=200&&w<=16384&&h<=16384&&h<=w;
    if(!valid&&sizePicked){logWarn("GameWindow","Options > Video: resolution "+sizeText(w,h)+" ignored (landscape only)");sizePicked=false;}
    const std::string from=mode_;
    const bool framed=mode_=="windowed"||mode_=="resizable";
    const auto unzoom=[&]{if(mode_=="resizable"&&IsZoomed(hwnd_)){applying_=true;ShowWindow(hwnd_,SW_RESTORE);applying_=false;}};
    if(pick==1){   // exclusive fullscreen at the resolution shown in the dropdown
        if(mode_=="fullscreen"){if(sizePicked)videoResolution(w,h);return;}
        if(portrait(monitorByDevice(device_).rect)){logWarn("GameWindow","Options > Video: exclusive fullscreen is not offered on a portrait monitor");return;}
        const LONG oW=fsW_,oH=fsH_;const int oHz=refreshHz_;
        if(valid&&(w!=fsW_||h!=fsH_)){fsW_=w;fsH_=h;refreshHz_=0;for(const auto& m:exclusiveModes(device_))if(m.width==w&&m.height==h)refreshHz_=m.refreshHz;}
        if(framed)restoreMaximized_=maximized_;
        beforeExclusive_=mode_;
        unzoom();maximized_=false;mode_="fullscreen";applyMode(false);
        if(!displayChanged_){   // the monitor refused it: back to the mode before, nothing saved that cannot start
            logWarn("GameWindow","Options > Video: exclusive "+sizeText(fsW_,fsH_)+" not available, back to "+from);
            fsW_=oW;fsH_=oH;refreshHz_=oHz;mode_=from;applyMode(false);
            if(restoreMaximized_&&mode_=="resizable"){applying_=true;ShowWindow(hwnd_,SW_MAXIMIZE);applying_=false;maximized_=true;}
            return;}
    }else if(pick==2){   // borderless: always the monitor's size; a picked size is kept as the window size
        if(framed)restoreMaximized_=maximized_;
        if(sizePicked){windowedW_=w;windowedH_=h;restoreMaximized_=false;}
        if(mode_=="borderless"){if(!sizePicked)return;
            logInfo("GameWindow","Options > Video: resolution "+sizeText(w,h)+" kept as the window size, still borderless");save();return;}
        unzoom();maximized_=false;mode_="borderless";applyMode(false);
    }else{   // windowed: a window of the chosen size, in the windowed style used before
        const bool sized=valid&&(sizePicked||(mode_=="fullscreen"&&!restoreMaximized_));
        if(framed&&!sized)return;   // already a window
        if(sized){windowedW_=w;windowedH_=h;restoreMaximized_=false;}
        unzoom();
        const bool reMax=!framed&&restoreMaximized_&&lastWindowedMode_=="resizable";
        if(!framed)mode_=lastWindowedMode_=="resizable"?"resizable":"windowed";
        maximized_=false;applyMode(false);
        if(reMax){applying_=true;ShowWindow(hwnd_,SW_MAXIMIZE);applying_=false;const SIZE mc=clientSize();if(mc.cx>0&&mc.cy>0){windowedW_=mc.cx;windowedH_=mc.cy;}maximized_=true;}
        restoreMaximized_=false;
    }
    const SIZE c=clientSize();
    logInfo("GameWindow","Options > Video: display mode "+from+" -> "+mode_+(maximized_?" (maximized)":"")+", client "+sizeText(c.cx,c.cy)+", render "+sizeText(renderW_,renderH_)
        +", window size "+sizeText(windowedW_,windowedH_)+((c.cx!=renderW_||c.cy!=renderH_)?" - render follows":""));
    save();
}
GameWindow::~GameWindow(){
    if(confined_)ClipCursor(nullptr);
    setDisplayMode(false);   // fullscreen: the desktop mode comes back (Windows also restores it when the process ends)
    if(IsWindow(hwnd_))DestroyWindow(hwnd_);
    UnregisterClassW(kClass,instance_);
}
LRESULT CALLBACK GameWindow::proc(HWND h,UINT m,WPARAM w,LPARAM l){
    if(m==WM_NCCREATE){auto* cs=reinterpret_cast<CREATESTRUCTW*>(l);SetWindowLongPtrW(h,GWLP_USERDATA,reinterpret_cast<LONG_PTR>(cs->lpCreateParams));}
    auto* self=reinterpret_cast<GameWindow*>(GetWindowLongPtrW(h,GWLP_USERDATA));
    if(!self)return DefWindowProcW(h,m,w,l);
    if(m==WM_NCCREATE)self->hwnd_=h;
    return self->handle(m,w,l);
}
LRESULT GameWindow::handle(UINT m,WPARAM w,LPARAM l){
    // Alt+Enter: borderless <-> windowed (not passed on: Java would also see an Enter)
    if(m==WM_SYSKEYDOWN && w==VK_RETURN && (l&(1<<29)) && !(l&(1<<30))){toggleBorderless();return 0;}
    if((m==WM_SYSKEYDOWN||m==WM_SYSKEYUP) && w==VK_RETURN && (l&(1<<29)))return 0;
    // Mouse messages carry window client pixels; the game works in render pixels (they differ after a resize / mode switch).
    if(((m>=WM_MOUSEMOVE&&m<=WM_MBUTTONDBLCLK)||(m>=WM_XBUTTONDOWN&&m<=WM_XBUTTONDBLCLK))&&hwnd_){
        const POINT p=toRender({static_cast<short>(LOWORD(l)),static_cast<short>(HIWORD(l))});l=MAKELPARAM(p.x,p.y);
    }
    for(auto& listener:listeners_)listener(m,w,l);
    switch(m){
    case WM_ACTIVATEAPP:active_=w!=FALSE;if(!active_ && confined_)ClipCursor(nullptr);else if(active_ && confined_)confineCursor(true);
        // exclusive fullscreen: the desktop gets its mode back while another application is in front
        if(mode_=="fullscreen"&&!applying_&&hwnd_){
            if(!active_){if(displayChanged_){setDisplayMode(false);ShowWindow(hwnd_,SW_MINIMIZE);}}
            else if(!displayChanged_){if(IsIconic(hwnd_))ShowWindow(hwnd_,SW_RESTORE);applyMode(false);}}
        break;
    case WM_EXITSIZEMOVE:   // resizable: remember the size the player dragged to (the render follows; used at the next start)
        if(mode_=="resizable"&&hwnd_){const SIZE c=clientSize();if(c.cx>0&&c.cy>0&&(c.cx!=windowedW_||c.cy!=windowedH_)){windowedW_=c.cx;windowedH_=c.cy;
            logInfo("GameWindow","resized to "+sizeText(c.cx,c.cy)+" (render "+sizeText(renderW_,renderH_)+", follows)");save();}}
        break;
    case WM_SIZE:
        if(mode_=="resizable"&&hwnd_&&w==SIZE_MAXIMIZED){const SIZE c=clientSize();windowedW_=c.cx;windowedH_=c.cy;maximized_=true;save();}
        else if(mode_=="resizable"&&hwnd_&&w==SIZE_RESTORED&&maximized_&&!applying_){maximized_=false;save();}
        break;
    case WM_SETCURSOR:if(LOWORD(l)==HTCLIENT){SetCursor(cursorVisible_?cursors_[static_cast<size_t>(cursorType_)]:nullptr);return TRUE;}break;
    case WM_CLOSE:closeRequested_=true;return 0;      // the application decides (koh response, shutdown)
    case WM_DESTROY:hwnd_=nullptr;return 0;
    case WM_SYSKEYDOWN:if(w==VK_F4)break;return 0;    // keep Alt from opening the system menu; Alt+F4 closes
    case WM_SYSCHAR:return 0;
    default:break;
    }
    return DefWindowProcW(hwnd_,m,w,l);
}
// [2026-10-30] Action bar keys did nothing with the Unity mirror (owner session 02:47, borderless, mirror-only): DirectInput
// had the keys, but in GUI mode (cursor out) the game reads keys from WINDOW messages, and almost none reached this window
// (9 key messages in 3 minutes; earlier sessions had hundreds). The Unity player is a child window of another process (input
// queues attached) that takes the keyboard focus when it starts / activates; it is disabled (MirrorBootstrap) but keeps or
// regains the focus, so WM_KEY* went to its queue. The game window has no focusable children of its own: whenever it is the
// foreground window and the focus is anywhere else (or nowhere), take it back. Logged the first 20 times with the window class.
void GameWindow::keepKeyboardFocus(){
    if(!hwnd_||GetForegroundWindow()!=hwnd_)return;
    const HWND f=GetFocus();if(f==hwnd_)return;
    if(focusTaken_<20){++focusTaken_;wchar_t cls[96]{};DWORD pid=0;if(f){GetClassNameW(f,cls,96);GetWindowThreadProcessId(f,&pid);}
        logInfo("GameWindow","keyboard focus was on "+(f?narrow(cls)+" (pid "+std::to_string(pid)+(pid==GetCurrentProcessId()?", this process":"")+")":std::string("no window"))+": taken back by the game window");}
    SetFocus(hwnd_);
}
bool GameWindow::pump(){
    MSG msg{};
    keepKeyboardFocus();
    while(PeekMessageW(&msg,nullptr,0,0,PM_REMOVE)){
        if(msg.message==WM_QUIT){closeRequested_=true;return false;}
        // Windows sends WM_SYSKEY* without the Alt context bit when the active window has no keyboard focus (e.g. focus
        // left on a vanished child): TranslateMessage then makes no WM_CHAR and chat cannot be typed. Take the focus back
        // and treat those as plain key messages.
        if((msg.message==WM_SYSKEYDOWN||msg.message==WM_SYSKEYUP) && msg.hwnd==hwnd_ && !(msg.lParam&(1<<29))){
            msg.message=msg.message==WM_SYSKEYDOWN?WM_KEYDOWN:WM_KEYUP;
            if(GetFocus()!=hwnd_ && GetForegroundWindow()==hwnd_)SetFocus(hwnd_);
        }
        TranslateMessage(&msg);DispatchMessageW(&msg);
    }
    return hwnd_ && IsWindow(hwnd_);
}
int GameWindow::state()const{
    if(!hwnd_ || IsIconic(hwnd_))return window_state::minimized;
    return fullScreen_?window_state::fullscreen:window_state::windowed;
}
RECT GameWindow::windowRect()const{RECT r{};if(hwnd_)GetWindowRect(hwnd_,&r);return r;}
RECT GameWindow::clientRect()const{
    RECT r{};if(!hwnd_)return r;GetClientRect(hwnd_,&r);
    POINT a{r.left,r.top},b{r.right,r.bottom};ClientToScreen(hwnd_,&a);ClientToScreen(hwnd_,&b);
    return {a.x,a.y,b.x,b.y};
}
SIZE GameWindow::clientSize()const{RECT r{};if(hwnd_)GetClientRect(hwnd_,&r);return {r.right-r.left,r.bottom-r.top};}
void GameWindow::followRender(SIZE s){if(s.cx>0&&s.cy>0){renderW_=s.cx;renderH_=s.cy;}}
RECT GameWindow::clientRectRender()const{const RECT c=clientRect();return {c.left,c.top,c.left+renderW_,c.top+renderH_};}
POINT GameWindow::toRender(POINT p)const{
    const SIZE c=clientSize();if(c.cx>0&&c.cy>0&&renderW_>0&&renderH_>0&&(c.cx!=renderW_||c.cy!=renderH_)){p.x=MulDiv(p.x,renderW_,c.cx);p.y=MulDiv(p.y,renderH_,c.cy);}
    return p;}
POINT GameWindow::toClient(POINT p)const{
    const SIZE c=clientSize();if(c.cx>0&&c.cy>0&&renderW_>0&&renderH_>0&&(c.cx!=renderW_||c.cy!=renderH_)){p.x=MulDiv(p.x,c.cx,renderW_);p.y=MulDiv(p.y,c.cy,renderH_);}
    return p;}
std::string GameWindow::title()const{
    if(!hwnd_)return {};
    std::wstring t(static_cast<size_t>(GetWindowTextLengthW(hwnd_))+1,L'\0');
    t.resize(static_cast<size_t>(GetWindowTextW(hwnd_,t.data(),static_cast<int>(t.size()))));
    return narrow(t);
}
void GameWindow::title(const std::string& t){if(hwnd_)SetWindowTextW(hwnd_,widen(t).c_str());}
POINT GameWindow::cursorClient()const{POINT p{};GetCursorPos(&p);if(hwnd_)ScreenToClient(hwnd_,&p);return toRender(p);}   // render pixels
void GameWindow::cursorClient(int x,int y){POINT p=toClient({x,y});if(hwnd_)ClientToScreen(hwnd_,&p);SetCursorPos(p.x,p.y);}   // 00a5db60   // 00a5db60
void GameWindow::cursorVisible(bool v){
    // The original loops ShowCursor until the display counter has the requested sign (00a5dc00).
    if(v==cursorVisible_)return;
    cursorVisible_=v;
    if(v){while(ShowCursor(TRUE)<0){}}else{while(ShowCursor(FALSE)>=0){}}
}
void GameWindow::cursorType(int t){
    if(t<0 || t>=static_cast<int>(cursors_.size()))return;
    cursorType_=t;if(cursorVisible_)SetCursor(cursors_[static_cast<size_t>(t)]);
}
void GameWindow::confineCursor(bool on){
    confined_=on;
    if(on && hwnd_ && active_){const auto r=clientRect();ClipCursor(&r);}else ClipCursor(nullptr);
}
}
