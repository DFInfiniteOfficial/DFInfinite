#pragma once
// Game window of the x64 client (chunk B). The original ClientEngine creates the window and the D3D9 device; its
// size comes from <ResolutionWidth>/<ResolutionHeight> and HKCU\Software\Aventurine\Darkfall (not read here: the
// private configuration replaces the owner's live registry key). Window natives (setCursorPos 00a5db60 ClientToScreen
// + SetCursorPos, isCursorVisible/setCursorVisible ShowCursor loop, setCursorType SetCursor over 14 HCURSORs at
// window+0x44, isMouseCaptured GetCapture, getSystemInfo GetDoubleClickTime/GetSystemMetrics) read this object.
#include "mw_core.hpp"
#include <array>
#include <functional>
namespace df64::mw {
// Window state as Java SFApplicationWindow$WindowState / hjl.State: 0 minimized, 1 windowed, 2 fullscreen.
namespace window_state {constexpr int minimized=0,windowed=1,fullscreen=2;}
// Display options (2026-10-30, owner: "full set of display options"). Modes:
//   windowed    framed, fixed size (the 32-bit style, the default)        resizable  framed, thick frame + maximize box
//   borderless  popup covering the whole monitor (windowed fullscreen)   fullscreen exclusive display mode (the monitor is
//               switched to width x height[@refresh] with ChangeDisplaySettingsEx, restored on Alt+Tab and at exit)
// The render size (the UI / swapchain / Unity mirror UI size) starts as the window's client size, so the UI is drawn 1:1 (sharp).
// [2026-10-30] A later resize or Alt+Enter / Options > Video mode switch: ClientEngine resizes the renderer to the new client
// size (GameWorld::resize) and then calls followRender, so the UI is re-laid and drawn 1:1 again. Until then (and for good on a
// backend that cannot resize: D3D9, CPU-copy mirror UI) the picture is scaled and the mouse mapped (window client pixels ->
// render pixels). The new size / mode is saved and used at the next start.
struct DisplayRequest {
    std::string mode="windowed";        // windowed | resizable | borderless | fullscreen
    int width=1280,height=720,refreshHz=0;bool native=false;   // native = the monitor's current size
    int monitor=0;                      // 0 = primary, N = Windows display number (DISPLAY<N>)
    std::filesystem::path saveFile;     // userdata\display.properties (empty = never saved)
};
// One entry of the game's Options > Video resolution list (Java ivd: hFm width, bE height, jiB refresh).
struct VideoMode {int width=0,height=0,refreshHz=0;};
class GameWindow {
public:
    using MessageListener=std::function<void(UINT msg,WPARAM wp,LPARAM lp)>;
    GameWindow(const DisplayRequest& display,const std::string& title);
    GameWindow(int width,int height,bool fullScreen,const std::string& title);   // tests / old callers: windowed|fullscreen
    ~GameWindow();
    HWND handle()const{return hwnd_;}
    // Pumps all pending messages; returns false once the window is gone.
    bool pump();
    void listen(MessageListener l){listeners_.push_back(std::move(l));}
    void clearListeners(){listeners_.clear();}
    int state()const;
    RECT windowRect()const;
    RECT clientRect()const;            // client area in screen coordinates (window pixels)
    SIZE clientSize()const;            // client size in window pixels
    SIZE renderSize()const{return {renderW_,renderH_};}   // the size the game draws at
    void followRender(SIZE s);         // [2026-10-30] the renderer now draws at s (ClientEngine, after GameWorld::resize)
    RECT clientRectRender()const;      // client origin in screen coordinates + render size (what Java sees)
    POINT toRender(POINT p)const;      // window client pixels -> render pixels (identity when not scaled)
    POINT toClient(POINT p)const;      // render pixels -> window client pixels
    const std::string& displayMode()const{return mode_;}
    void toggleBorderless();           // Alt+Enter: windowed/resizable <-> borderless (fullscreen -> windowed)
    // In-game Options > Video (2026-10-30). The list follows tools\launch_client64.ps1 -ListDisplayModes for the window's
    // monitor: the standard landscape sizes that fit its work area, its native size, its exclusive fullscreen modes (32 bpp,
    // landscape, >= 1024 wide, highest refresh each) and the current render size; sorted by area.
    std::vector<VideoMode> videoModes()const;
    VideoMode currentVideoMode()const; // what Options > Video shows as the current resolution
    bool exclusive()const{return mode_=="fullscreen";}
    void videoFullscreen(bool on);     // fullscreen = exclusive; off = the windowed style used before (windowed/resizable/borderless)
    void videoResolution(int w,int h); // live where possible (picture scaled until the next start), always saved; borderless: kept as the window size
    // [2026-10-30] Options > Video "Display mode" dropdown (override_ui DfDisplayMode, dur mask 32 with eHf = 0x44460000|pick):
    // pick 0 windowed (the windowed / resizable / maximized style used before), 1 exclusive fullscreen, 2 borderless.
    // w x h = the resolution shown in the dropdown; sizePicked = the player changed it in this Apply.
    void videoDisplay(int pick,int w,int h,bool sizePicked);
    bool active()const{return active_;}
    bool closeRequested()const{return closeRequested_;}
    void clearCloseRequest(){closeRequested_=false;}
    std::string title()const;
    void title(const std::string& t);
    POINT cursorClient()const;
    void cursorClient(int x,int y);
    bool cursorVisible()const{return cursorVisible_;}
    void cursorVisible(bool v);
    int cursorType()const{return cursorType_;}
    void cursorType(int t);
    bool mouseCaptured()const{return GetCapture()==hwnd_;}
    void confineCursor(bool on);       // crr.dXS [I]
    bool cursorConfined()const{return confined_;}
private:
    static LRESULT CALLBACK proc(HWND,UINT,WPARAM,LPARAM);
    LRESULT handle(UINT,WPARAM,LPARAM);
    void create(const DisplayRequest& display,const std::string& title);
    void applyMode(bool initial);      // style + placement of mode_ (and the display mode for fullscreen)
    bool setDisplayMode(bool on);      // fullscreen: switch / restore the monitor's mode
    void save()const;                  // userdata\display.properties
    HWND hwnd_=nullptr;HINSTANCE instance_=nullptr;bool fullScreen_=false,active_=false,closeRequested_=false;
    std::string mode_="windowed",lastWindowedMode_="windowed",beforeExclusive_;LONG fsW_=0,fsH_=0,renderW_=0,renderH_=0,windowedW_=0,windowedH_=0;int refreshHz_=0,monitor_=0;
    std::wstring device_;bool displayChanged_=false,applying_=false,maximized_=false,restoreMaximized_=false;std::filesystem::path saveFile_;
    int focusTaken_=0;void keepKeyboardFocus();   // pump(): the foreground game window keeps the keyboard focus (see mw_window.cpp)
    bool cursorVisible_=true,confined_=false;int cursorType_=1;
    std::array<HCURSOR,14> cursors_{};
    std::vector<MessageListener> listeners_;
};
}
