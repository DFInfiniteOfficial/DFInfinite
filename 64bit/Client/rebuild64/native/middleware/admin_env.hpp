#pragma once
// DF64 admin tools (owner's private test client; NOT original behaviour). The Java admin menu writes
// %LOCALAPPDATA%\DFInfinite64\admin_env.txt (key=value lines, atomic rewrite, seq=<n> bumps per write):
//   seq=12  hour=13.5|off  weather=clear|cloud|rain|storm|off  intensity=0..1  fly=0|1  speed=1..10
// The engine tick polls the file's write time every 250 ms (no per-frame IO); a missing file means everything off.
// Consumers: GameWorld (time of day + weather, local render only, nothing is sent), the physics (GM fly / speed on the
// local controlled body; the position updates Java sends stay ordinary movement updates).
// DF64_ADMIN_ENV_FILE=<path> replaces the default path (tests).
#include <windows.h>
#include <algorithm>
#include <cctype>
#include <cmath>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <filesystem>
#include <fstream>
#include <iterator>
#include <string>
#include <string_view>
namespace df64::mw::admin {
namespace weather_kind {constexpr int off=-1,clear=0,cloud=1,rain=2,storm=3;}
struct Settings {
    bool present=false;uint64_t seq=0;
    float hour=-1;                     // 0..24 (wrapped), -1 = off (game time)
    int weather=weather_kind::off;     // -1 = off (server weather)
    float intensity=1;                 // 0..1
    bool fly=false;float speed=1;      // speed 1..10
    bool timeOn()const{return hour>=0;}
    bool weatherOn()const{return weather!=weather_kind::off;}
    bool moveOn()const{return fly||speed!=1.0f;}
    bool operator==(const Settings& o)const{return present==o.present&&seq==o.seq&&hour==o.hour&&weather==o.weather&&intensity==o.intensity&&fly==o.fly&&speed==o.speed;}
    bool operator!=(const Settings& o)const{return !(*this==o);}
};
namespace detail {
inline std::string trim(std::string_view s){size_t a=0,b=s.size();while(a<b&&std::isspace(static_cast<unsigned char>(s[a])))++a;while(b>a&&std::isspace(static_cast<unsigned char>(s[b-1])))--b;return std::string(s.substr(a,b-a));}
inline std::string lower(std::string s){for(auto& c:s)c=static_cast<char>(std::tolower(static_cast<unsigned char>(c)));return s;}
inline bool number(const std::string& v,float& out){if(v.empty())return false;char* end=nullptr;const float f=std::strtof(v.c_str(),&end);if(!end||*end!=0||!std::isfinite(f))return false;out=f;return true;}
inline bool truthy(const std::string& v){return v=="1"||v=="on"||v=="true"||v=="yes";}
}
inline const char* weatherName(int w){switch(w){case weather_kind::clear:return "clear";case weather_kind::cloud:return "cloud";case weather_kind::rain:return "rain";case weather_kind::storm:return "storm";default:return "off";}}
// Unknown keys and malformed lines are ignored; a bad value leaves that setting at its "off" default.
inline Settings parse(std::string_view text){
    Settings s;s.present=true;size_t at=0;
    while(at<=text.size()){
        size_t nl=text.find('\n',at);if(nl==std::string_view::npos)nl=text.size();
        std::string_view line=text.substr(at,nl-at);at=nl+1;
        if(const auto hash=line.find('#');hash!=std::string_view::npos)line=line.substr(0,hash);
        const auto eq=line.find('=');if(eq==std::string_view::npos)continue;
        const auto key=detail::lower(detail::trim(line.substr(0,eq))),value=detail::lower(detail::trim(line.substr(eq+1)));
        float f=0;
        if(key=="seq"){char* end=nullptr;const auto n=std::strtoull(value.c_str(),&end,10);if(end&&*end==0&&!value.empty()&&std::isdigit(static_cast<unsigned char>(value[0])))s.seq=n;}
        else if(key=="hour"){if(detail::number(value,f)){double h=std::fmod(double(f),24.0);if(h<0)h+=24;if(h>=24)h=0;s.hour=static_cast<float>(h);}else s.hour=-1;}
        else if(key=="weather"){s.weather=value=="clear"?weather_kind::clear:(value=="cloud"||value=="cloudy"||value=="clouds")?weather_kind::cloud:value=="rain"?weather_kind::rain:value=="storm"?weather_kind::storm:weather_kind::off;}
        else if(key=="intensity"){if(detail::number(value,f))s.intensity=std::clamp(f,0.f,1.f);}
        else if(key=="fly"){s.fly=detail::truthy(value);}
        else if(key=="speed"){if(detail::number(value,f))s.speed=std::clamp(f,1.f,10.f);}
    }
    return s;
}
inline std::string describe(const Settings& s){
    char b[200];
    if(!s.present)return "file absent: hour=off weather=off fly=0 speed=1";
    char hour[16];if(s.hour>=0)std::snprintf(hour,sizeof hour,"%.2f",s.hour);else std::snprintf(hour,sizeof hour,"off");
    std::snprintf(b,sizeof b,"hour=%s weather=%s intensity=%.2f fly=%d speed=%.2f (seq %llu)",hour,weatherName(s.weather),s.intensity,s.fly?1:0,s.speed,static_cast<unsigned long long>(s.seq));
    return b;
}
// Live state shared by the engine tick (writer), GameWorld and the physics (readers); all on the main loop thread.
inline Settings& current(){static Settings s;return s;}
// Fly keys from the DirectInput keyboard stream (HidManager::poll): only while Java holds the game keyboard, so chat
// typing (window-message input) and an unfocused window do not move the character.
struct Keys {bool space=false,leftCtrl=false,rightCtrl=false;bool up()const{return space;}bool down()const{return leftCtrl||rightCtrl;}};
inline Keys& keys(){static Keys k;return k;}
class Watcher {
    std::filesystem::path path_;double next_=-1;bool had_=false;FILETIME stamp_{};uint64_t size_=0;
public:
    static std::filesystem::path defaultPath(){
        wchar_t* v=nullptr;size_t n=0;
        if(_wdupenv_s(&v,&n,L"DF64_ADMIN_ENV_FILE")==0&&v){std::filesystem::path p(v);free(v);if(!p.empty())return p;}else if(v)free(v);
        v=nullptr;if(_wdupenv_s(&v,&n,L"LOCALAPPDATA")==0&&v){std::filesystem::path p(v);free(v);return p/L"DFInfinite64"/L"admin_env.txt";}
        if(v)free(v);return {};
    }
    explicit Watcher(std::filesystem::path path=defaultPath()):path_(std::move(path)){}
    const std::filesystem::path& path()const{return path_;}
    // At most every 250 ms (now in seconds); returns true when the settings in `out` changed.
    bool poll(double now,Settings& out){
        if(next_>=0&&now<next_&&now>=next_-1.0)return false;   // (a clock jump backwards re-arms the poll)
        next_=now+0.25;
        if(path_.empty())return false;
        WIN32_FILE_ATTRIBUTE_DATA d{};
        if(!GetFileAttributesExW(path_.c_str(),GetFileExInfoStandard,&d)){
            if(!had_&&!out.present)return false;
            had_=false;const Settings off{};const bool changed=out!=off;out=off;return changed;}
        const uint64_t size=(uint64_t(d.nFileSizeHigh)<<32)|d.nFileSizeLow;
        if(had_&&CompareFileTime(&d.ftLastWriteTime,&stamp_)==0&&size==size_)return false;
        if(size>64*1024)return false;   // not a control file
        std::ifstream in(path_,std::ios::binary);if(!in)return false;   // sharing violation mid-replace: retried next poll
        const std::string text((std::istreambuf_iterator<char>(in)),std::istreambuf_iterator<char>());
        if(in.bad())return false;
        had_=true;stamp_=d.ftLastWriteTime;size_=size;
        const auto next=parse(text);if(next==out)return false;
        out=next;return true;
    }
};
}
