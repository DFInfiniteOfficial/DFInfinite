#include "mw_core.hpp"
#include <algorithm>
#include <cctype>
#include <cstring>
#include <chrono>
#include <ctime>
#include <regex>
#include <sstream>
#include <stdexcept>
#include "../df64_paths.hpp"
namespace df64::mw {
const std::filesystem::path& workspaceRoot(){static const std::filesystem::path p=df64path::client();return p;}
const std::filesystem::path& portRoot(){static const std::filesystem::path p=df64path::port();return p;}
const std::filesystem::path& dataRoot(){static const std::filesystem::path p=df64path::data();return p;}
const char* portRootSource(){return df64path::portSource();}
bool loopbackOnly(){
    static const bool on=[]{wchar_t buf[8];const DWORD n=GetEnvironmentVariableW(L"DF64_LOOPBACK_ONLY",buf,8);
        return n>0&&n<8&&(std::wstring(buf,n)==L"1"||_wcsicmp(buf,L"true")==0||_wcsicmp(buf,L"yes")==0);}();
    return on;
}
bool insidePort(const std::filesystem::path& p){
    std::error_code ec;const auto c=std::filesystem::weakly_canonical(p,ec).wstring();
    const auto r=portRoot().wstring()+L"\\";
    return !ec && c.size()>r.size() && _wcsnicmp(c.c_str(),r.c_str(),r.size())==0;
}
std::string narrow(const std::wstring& w){
    if(w.empty())return {};
    const int n=WideCharToMultiByte(CP_UTF8,0,w.data(),static_cast<int>(w.size()),nullptr,0,nullptr,nullptr);
    std::string s(static_cast<size_t>(n),'\0');WideCharToMultiByte(CP_UTF8,0,w.data(),static_cast<int>(w.size()),s.data(),n,nullptr,nullptr);return s;
}
std::wstring widen(const std::string& s){
    if(s.empty())return {};
    const int n=MultiByteToWideChar(CP_UTF8,0,s.data(),static_cast<int>(s.size()),nullptr,0);
    std::wstring w(static_cast<size_t>(n),L'\0');MultiByteToWideChar(CP_UTF8,0,s.data(),static_cast<int>(s.size()),w.data(),n);return w;
}
std::filesystem::path moduleDirectory(){
    HMODULE self=nullptr;
    GetModuleHandleExW(GET_MODULE_HANDLE_EX_FLAG_FROM_ADDRESS|GET_MODULE_HANDLE_EX_FLAG_UNCHANGED_REFCOUNT,reinterpret_cast<LPCWSTR>(&moduleDirectory),&self);
    wchar_t buffer[32768]{};GetModuleFileNameW(self,buffer,32768);
    return std::filesystem::path(buffer).parent_path();
}
// ---------------- Log ----------------
Log& Log::get(){static Log log;return log;}
void Log::open(const std::filesystem::path& p){
    std::lock_guard<std::mutex> lock(mutex_);
    if(!insidePort(p))throw std::runtime_error("log file outside rebuild64 refused");
    std::filesystem::create_directories(p.parent_path());
    file_.close();file_.open(p,std::ios::app);path_=p;
}
void Log::write(int level,const std::string& channel,const std::string& text){
    if(level<required_)return;
    std::lock_guard<std::mutex> lock(mutex_);
    const auto now=std::chrono::system_clock::to_time_t(std::chrono::system_clock::now());
    std::tm tm{};localtime_s(&tm,&now);char stamp[32];std::strftime(stamp,sizeof(stamp),"%Y-%m-%d %H:%M:%S",&tm);
    std::ostringstream line;line<<stamp<<" ["<<level<<"] "<<channel<<": "<<text<<"\n";
    if(file_){file_<<line.str();file_.flush();}
    OutputDebugStringA(line.str().c_str());
}
// ---------------- Unimplemented ----------------
Unimplemented& Unimplemented::get(){static Unimplemented u;return u;}
std::pair<std::string,uint64_t> Unimplemented::latest(const std::string& category,uint32_t id){std::lock_guard<std::mutex> lock(mutex_);const auto f=entries_.find({category,id});
    return f==entries_.end()?std::pair<std::string,uint64_t>{}:std::pair<std::string,uint64_t>{f->second.last,f->second.count};}
void Unimplemented::report(const std::string& category,uint32_t id,const std::string& name,const std::string& reason){
    bool first=false;
    {std::lock_guard<std::mutex> lock(mutex_);auto& e=entries_[{category,id}];first=e.count==0;if(first){e.name=name;e.reason=reason;}e.last=reason;++e.count;}
    if(first)logWarn("Unimplemented",category+" "+std::to_string(id)+" ("+name+"): "+reason);
}
uint64_t Unimplemented::total()const{
    uint64_t t=0;for(const auto& [k,e]:entries_)t+=e.count;return t;
}
void Unimplemented::dump(const std::filesystem::path& file){
    std::lock_guard<std::mutex> lock(mutex_);
    if(!insidePort(file))return;
    std::filesystem::create_directories(file.parent_path());
    std::ofstream o(file,std::ios::trunc);
    const auto esc=[](const std::string& s){std::string r;for(char c:s){if(c=='"'||c=='\\')r+='\\';if(static_cast<unsigned char>(c)<0x20){r+=' ';continue;}r+=c;}return r;};
    o<<"{\"entries\":[";bool comma=false;
    for(const auto& [k,e]:entries_){o<<(comma?",":"")<<"\n {\"category\":\""<<esc(k.first)<<"\",\"id\":"<<k.second<<",\"name\":\""<<esc(e.name)<<"\",\"count\":"<<e.count<<",\"reason\":\""<<esc(e.reason)<<"\"}";comma=true;}
    o<<"\n]}\n";
}
// ---------------- XML ----------------
namespace {
bool iequal(const std::string& a,const std::string& b){
    return a.size()==b.size() && std::equal(a.begin(),a.end(),b.begin(),[](char x,char y){return std::tolower(static_cast<unsigned char>(x))==std::tolower(static_cast<unsigned char>(y));});
}
std::string unescape(std::string s){
    const std::pair<const char*,char> table[]={{"&lt;",'<'},{"&gt;",'>'},{"&quot;",'"'},{"&apos;",'\''},{"&amp;",'&'}};
    for(const auto& [from,to]:table){size_t p=0;while((p=s.find(from,p))!=std::string::npos){s.replace(p,std::strlen(from),1,to);++p;}}
    return s;
}
struct Parser {
    const std::string& t;size_t p=0;
    void ws(){while(p<t.size() && std::isspace(static_cast<unsigned char>(t[p])))++p;}
    bool starts(const char* s)const{return t.compare(p,std::strlen(s),s)==0;}
    void skipMisc(){
        for(;;){ws();
            if(starts("<?")){const auto e=t.find("?>",p);if(e==std::string::npos)throw std::runtime_error("unterminated XML declaration");p=e+2;continue;}
            if(starts("<!--")){const auto e=t.find("-->",p);if(e==std::string::npos)throw std::runtime_error("unterminated XML comment");p=e+3;continue;}
            if(starts("<!")){const auto e=t.find('>',p);if(e==std::string::npos)throw std::runtime_error("unterminated XML directive");p=e+1;continue;}
            return;}
    }
    std::string name(){const size_t s=p;while(p<t.size() && (std::isalnum(static_cast<unsigned char>(t[p]))||t[p]=='_'||t[p]==':'||t[p]=='-'||t[p]=='.'))++p;if(s==p)throw std::runtime_error("XML name expected");return t.substr(s,p-s);}
    std::unique_ptr<XmlNode> element(int depth){
        if(depth>64)throw std::runtime_error("XML nesting too deep");
        if(p>=t.size()||t[p]!='<')throw std::runtime_error("XML element expected");
        ++p;auto n=std::make_unique<XmlNode>();n->name=name();
        for(;;){ws();
            if(starts("/>")){p+=2;return n;}
            if(p<t.size()&&t[p]=='>'){++p;break;}
            auto a=name();ws();if(p>=t.size()||t[p]!='=')throw std::runtime_error("XML '=' expected");++p;ws();
            if(p>=t.size()||(t[p]!='"'&&t[p]!='\''))throw std::runtime_error("XML attribute quote expected");
            const char q=t[p++];const auto e=t.find(q,p);if(e==std::string::npos)throw std::runtime_error("unterminated XML attribute");
            n->attributes.emplace_back(a,unescape(t.substr(p,e-p)));p=e+1;}
        for(;;){
            while(p<t.size() && t[p]!='<')++p;   // text content is not used by this configuration
            if(p>=t.size())throw std::runtime_error("unterminated XML element "+n->name);
            if(starts("<!--")){const auto e=t.find("-->",p);if(e==std::string::npos)throw std::runtime_error("unterminated XML comment");p=e+3;continue;}
            if(starts("<![CDATA[")){const auto e=t.find("]]>",p);if(e==std::string::npos)throw std::runtime_error("unterminated CDATA");p=e+3;continue;}
            if(starts("</")){p+=2;const auto close=name();if(!iequal(close,n->name))throw std::runtime_error("mismatched XML end tag "+close);ws();if(p>=t.size()||t[p]!='>')throw std::runtime_error("XML '>' expected");++p;return n;}
            n->children.push_back(element(depth+1));
        }
    }
};
}
const std::string* XmlNode::attr(const std::string& n)const{for(const auto& [k,v]:attributes)if(iequal(k,n))return &v;return nullptr;}
const XmlNode* XmlNode::child(const std::string& n)const{for(const auto& c:children)if(iequal(c->name,n))return c.get();return nullptr;}
const XmlNode* XmlNode::childWith(const std::string& n,const std::string& a,const std::string& v)const{
    for(const auto& c:children)if(iequal(c->name,n)){const auto* x=c->attr(a);if(x && iequal(*x,v))return c.get();}return nullptr;
}
std::vector<const XmlNode*> XmlNode::all(const std::string& n)const{std::vector<const XmlNode*> out;for(const auto& c:children)if(iequal(c->name,n))out.push_back(c.get());return out;}
std::unique_ptr<XmlNode> parseXml(const std::string& text){Parser p{text};p.skipMisc();auto root=p.element(0);return root;}

// ---------------- Config ----------------
namespace {
std::optional<std::string> value(const XmlNode* n,const char* typed){   // <X><SFInteger Value=".."/></X> or <X Value=".."/>
    if(!n)return std::nullopt;
    if(const auto* v=n->attr("Value"))return *v;
    if(const auto* c=n->child(typed))if(const auto* v=c->attr("Value"))return *v;
    return std::nullopt;
}
bool truthy(const std::string& s){std::string l;for(char c:s)l+=static_cast<char>(std::tolower(static_cast<unsigned char>(c)));return l=="true"||l=="1"||l=="yes";}
void audit(const std::string& text,const std::filesystem::path& file){
    std::string lower;for(char c:text)lower+=static_cast<char>(std::tolower(static_cast<unsigned char>(c)));
    static const std::string main32=[]{std::string s=narrow((workspaceRoot().parent_path().parent_path()/L"32bit").wstring());for(auto& c:s)c=static_cast<char>(std::tolower(static_cast<unsigned char>(c)));return s;}();
    if(lower.find("dfstandalone0.31")!=std::string::npos||lower.find(main32)!=std::string::npos)throw std::runtime_error("configuration refers to the main build: "+narrow(file.wstring()));
    if(!loopbackOnly())return;   // developer opt-in (DF64_LOOPBACK_ONLY=1): no non-loopback address in the configuration
    static const std::regex ip(R"((\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3}))");
    for(std::sregex_iterator it(text.begin(),text.end(),ip),end;it!=end;++it){
        const auto a=(*it)[0].str();
        if(a.rfind("127.",0)!=0)throw std::runtime_error("configuration contains a non-loopback address "+a+": "+narrow(file.wstring()));
    }
}
}
const char* renderBackendName(RenderBackendKind kind){return kind==RenderBackendKind::DX11?"dx11":"d3d9";}
RenderBackendKind parseRenderBackend(const std::string& value){
    std::string l;for(char ch:value)l+=static_cast<char>(std::tolower(static_cast<unsigned char>(ch)));
    if(l=="d3d9")return RenderBackendKind::D3D9;
    if(l=="dx11")return RenderBackendKind::DX11;
    throw std::runtime_error("invalid render backend '"+value+"' (dfrender.backend: d3d9|dx11)");
}
Config loadConfig(const std::filesystem::path& file){
    Config c;c.file=file;
    std::ifstream in(file,std::ios::binary);if(!in)throw std::runtime_error("cannot open configuration "+narrow(file.wstring()));
    std::string text((std::istreambuf_iterator<char>(in)),std::istreambuf_iterator<char>());
    audit(text,file);
    c.root=parseXml(text);
    const auto* r=c.root.get();
    if(auto v=value(r->child("ResolutionWidth"),"SFInteger"))c.width=std::stoi(*v);
    if(auto v=value(r->child("ResolutionHeight"),"SFInteger"))c.height=std::stoi(*v);
    if(auto v=value(r->child("FullScreen"),"SFBool"))c.fullScreen=truthy(*v);
    if(auto v=value(r->child("MaxFPS"),"SFInteger")){
        std::string l=*v;std::transform(l.begin(),l.end(),l.begin(),[](unsigned char x){return static_cast<char>(std::tolower(x));});
        if(l=="refresh"){c.maxFpsRefresh=true;c.maxFps=0;}else c.maxFps=std::stoi(*v);
        c.maxFpsSource="private native configuration";
    }
    if(const auto* pd=r->child("ProxyDebug"))if(const auto* l=pd->attr("Level")){
        if(*l=="none")c.proxyDebug=0;else if(*l=="class")c.proxyDebug=1;else if(*l=="field")c.proxyDebug=2;else throw std::runtime_error("Unknown ProxyDebug Level");}
    if(auto v=value(r->child("ProxyAsserts"),"SFBool"))c.proxyAsserts=truthy(*v);
    if(auto v=value(r->child("Standalone"),"SFBool"))c.standaloneLoopback=truthy(*v);
    if(const auto* app=r->child("Application"))if(const auto* n=app->attr("NodeID"))c.nodeId=static_cast<uint32_t>(std::stoul(*n,nullptr,0));
    if(auto v=value(r->child("WindowTitle"),"SFString"))c.windowTitle=*v;
    // dfrender.backend (INTEGRATION_SLICE1.md): private config <RenderBackend Value='d3d9|dx11'/>, then the process-scoped
    // test override DF64_RENDER_BACKEND. Invalid names reject the configuration; nothing is logged for the default.
    if(auto v=value(r->child("RenderBackend"),"SFString")){c.renderBackend=parseRenderBackend(*v);c.renderBackendSource="private native configuration";}
    {wchar_t buf[64];const DWORD n=GetEnvironmentVariableW(L"DF64_RENDER_BACKEND",buf,64);
     if(n>=64)throw std::runtime_error("invalid DF64_RENDER_BACKEND (dfrender.backend: d3d9|dx11)");
     if(n>0){c.renderBackend=parseRenderBackend(narrow(std::wstring(buf,n)));c.renderBackendSource="DF64_RENDER_BACKEND";}}
    {   // Post-process switches (POST_PROCESS_IMPL.md); strict booleans, nothing logged here.
        const auto strict=[](const std::string& raw,const char* what){std::string n=raw;std::transform(n.begin(),n.end(),n.begin(),[](unsigned char x){return static_cast<char>(std::tolower(x));});
            if(n!="true"&&n!="false"&&n!="0"&&n!="1")throw std::runtime_error(std::string("invalid ")+what+" boolean");return n=="true"||n=="1";};
        const std::pair<const char*,bool*> keys[]={{"PostProcess",&c.postProcess},{"PostProcessMotionBlur",&c.postMotionBlur},{"PostProcessSSAO",&c.postSsao}};
        for(const auto& [key,field]:keys)if(auto v=value(r->child(key),"SFBool"))*field=strict(*v,key);
        const std::pair<const wchar_t*,bool*> env[]={{L"DF64_POST",&c.postProcess},{L"DF64_POST_MOTION_BLUR",&c.postMotionBlur},{L"DF64_POST_SSAO",&c.postSsao}};
        for(const auto& [name,field]:env){wchar_t buf[16];const DWORD n=GetEnvironmentVariableW(name,buf,16);
            if(n>=16)throw std::runtime_error("invalid post-process environment switch");if(n>0)*field=strict(narrow(std::wstring(buf,n)),"DF64_POST*");}
    }
    if(const auto* j=c.module("Java")){
        if(auto v=value(j->child("JavaConfigurationFile"),"SFString"))c.javaConfigurationFile=*v;
        if(const auto* s=j->child("JavaToNativeStub"))if(const auto* n=s->attr("ClassName"))c.javaToNativeStub=*n;
        if(const auto* s=j->child("NativeToJavaStub"))if(const auto* n=s->attr("ClassName"))c.nativeToJavaStub=*n;
        if(auto v=value(j->child("ContinueAfterException"),"SFBool"))c.continueAfterException=truthy(*v);
    }
    c.logFile=portRoot()/L"reports"/L"sfmiddleware64.log";
    if(const auto* log=r->child("Log"))if(const auto* l=log->child("Logger"))if(const auto* f=l->attr("Filename")){
        auto p=std::filesystem::path(widen(*f));if(p.is_relative())p=portRoot()/p;
        if(insidePort(p))c.logFile=p;   // anything else is ignored (outputs stay under rebuild64)
    }
    // Test control (test phase 4, two clients side by side): DF64_TEST_LOG_FILE overrides the log file; only paths under
    // rebuild64 are accepted. Not game configuration.
    {wchar_t buf[1024];const DWORD n=GetEnvironmentVariableW(L"DF64_TEST_LOG_FILE",buf,1024);
     if(n>0 && n<1024){auto p=std::filesystem::path(std::wstring(buf,n));if(p.is_relative())p=portRoot()/p;if(insidePort(p))c.logFile=p;}}
    c.userData=portRoot()/L"userdata";
    if(const auto* u=r->child("UserData"))if(const auto* d=u->attr("Directory")){auto p=std::filesystem::path(widen(*d));if(p.is_relative())p=portRoot()/p;if(insidePort(p))c.userData=p;}
    {   // Display options (lenient: a bad value is noted and ignored, never a refused start)
        const auto lower=[](std::string v){std::transform(v.begin(),v.end(),v.begin(),[](unsigned char x){return static_cast<char>(std::tolower(x));});
            while(!v.empty()&&std::isspace(static_cast<unsigned char>(v.back())))v.pop_back();while(!v.empty()&&std::isspace(static_cast<unsigned char>(v.front())))v.erase(v.begin());return v;};
        const auto mode=[&](const std::string& raw,const std::string& from){const auto v=lower(raw);
            if(v=="windowed"||v=="resizable"||v=="maximized"||v=="borderless"||v=="fullscreen"){c.displayMode=v;c.displaySource=from;return;}
            if(v=="exclusive"){c.displayMode="fullscreen";c.displaySource=from;return;}
            if(!v.empty())c.displayNotes.push_back(from+": unknown display mode '"+raw+"' ignored");};
        const auto size=[&](const std::string& raw,const std::string& from){const auto v=lower(raw);if(v.empty())return;
            if(v=="native"||v=="desktop"){c.resolutionNative=true;c.refreshHz=0;c.displaySource=from;return;}
            int w=0,h=0,hz=0;char x=0,at=0;std::istringstream ss(v);ss>>w>>x>>h;if(ss&&!ss.eof()){ss>>at>>hz;if(at!='@')hz=-1;}
            if(x!='x'||w<320||h<200||w>16384||h>16384||hz<0){c.displayNotes.push_back(from+": bad window size '"+raw+"' ignored (WxH, WxH@Hz or native)");return;}
            if(h>w){c.displayNotes.push_back(from+": portrait size '"+raw+"' not supported (landscape only), ignored");return;}
            c.width=w;c.height=h;c.refreshHz=hz;c.resolutionNative=false;c.displaySource=from;};
        const auto monitor=[&](const std::string& raw,const std::string& from){const auto v=lower(raw);if(v.empty())return;
            if(v=="primary"){c.monitor=0;return;}try{size_t used=0;const int n=std::stoi(v,&used);if(used==v.size()&&n>=0&&n<=64){c.monitor=n;c.displaySource=from;return;}}catch(const std::exception&){}
            c.displayNotes.push_back(from+": bad monitor '"+raw+"' ignored (0 = primary, N = display number)");};
        if(c.fullScreen)c.displayMode="fullscreen",c.displaySource="<FullScreen>";
        if(const auto* n=r->child("DisplayMode"))if(const auto* a=n->attr("Value"))mode(*a,"<DisplayMode>");
        if(const auto* n=r->child("Monitor"))if(const auto* a=n->attr("Value"))monitor(*a,"<Monitor>");
        c.displayFile=c.userData/L"display.properties";
        std::error_code error;
        if(insidePort(c.displayFile)&&std::filesystem::exists(c.displayFile,error)&&std::filesystem::file_size(c.displayFile,error)<65536){
            std::ifstream pf(c.displayFile,std::ios::binary);std::string line;
            while(std::getline(pf,line)){const auto eq=line.find('=');if(line.empty()||line[0]=='#'||eq==std::string::npos)continue;
                const auto key=lower(line.substr(0,eq)),val=line.substr(eq+1);
                if(key=="display_mode")mode(val,"display.properties");else if(key=="window_mode")size(val,"display.properties");else if(key=="monitor")monitor(val,"display.properties");}
        }
        const auto env=[](const wchar_t* name)->std::optional<std::string>{wchar_t buf[64];const DWORD n=GetEnvironmentVariableW(name,buf,64);if(!n||n>=64)return std::nullopt;return narrow(std::wstring(buf,n));};
        if(auto v=env(L"DF64_DISPLAY_MODE"))mode(*v,"DF64_DISPLAY_MODE");
        if(auto v=env(L"DF64_WINDOW_MODE"))size(*v,"DF64_WINDOW_MODE");
        if(auto v=env(L"DF64_MONITOR"))monitor(*v,"DF64_MONITOR");
        c.fullScreen=c.displayMode=="fullscreen";
    }
    // Startup counterpart of the original registry setting. Read ONLY this
    // workspace's private persistence; never HKCU/the owner's main client.
    // An explicit private native config option is useful for reproducible A/B.
    if(auto v=value(r->child("WaitForVSync"),"SFBool")){
        std::string normalized=*v;std::transform(normalized.begin(),normalized.end(),normalized.begin(),[](unsigned char x){return static_cast<char>(std::tolower(x));});
        if(normalized!="true"&&normalized!="false"&&normalized!="0"&&normalized!="1")throw std::runtime_error("invalid WaitForVSync boolean");
        c.waitForVSync=truthy(*v);c.presentationPreference="private native configuration";
    }else{
        const auto preferences=c.userData/L"gui_manager_persistence.xml";
        std::error_code error;
        if(insidePort(preferences)&&std::filesystem::exists(preferences,error)){
            try{
                if(std::filesystem::file_size(preferences)>2u*1024u*1024u)throw std::runtime_error("private video preferences exceed limit");
                std::ifstream input(preferences,std::ios::binary);if(!input)throw std::runtime_error("private video preferences unreadable");
                const std::string preferenceText((std::istreambuf_iterator<char>(input)),std::istreambuf_iterator<char>());const auto document=parseXml(preferenceText);
                const auto* engine=document->child("EngineOptions");const auto* video=engine?engine->child("VideoOptions"):nullptr;
                const auto* member=video?video->child("MEMBER_WAIT_FOR_VSYNC"):nullptr;const auto* boolean=member?member->child("Value"):nullptr;const auto* setting=boolean?boolean->attr("Value"):nullptr;
                if(setting){std::string normalized=*setting;std::transform(normalized.begin(),normalized.end(),normalized.begin(),[](unsigned char x){return static_cast<char>(std::tolower(x));});
                    if(normalized!="true"&&normalized!="false"&&normalized!="0"&&normalized!="1")throw std::runtime_error("invalid persisted VSync boolean");
                    c.waitForVSync=truthy(*setting);c.presentationPreference="private persisted VideoOptions";
                }
            }catch(const std::exception& e){logWarn("VideoOptions",std::string("using original VSync default: ")+e.what());}
        }
    }
    {   // Modern presentation options (INTEGRATION_SLICE2_3.md). Absent = previous behaviour; strict values.
        const auto env=[](const wchar_t* name)->std::optional<std::string>{wchar_t buf[32];const DWORD n=GetEnvironmentVariableW(name,buf,32);
            if(n>=32)throw std::runtime_error("invalid "+narrow(name)+" (too long)");if(!n)return std::nullopt;return narrow(std::wstring(buf,n));};
        const auto integer=[](const std::string& raw,int lo,int hi,const char* what){size_t used=0;int v=0;
            try{v=std::stoi(raw,&used);}catch(const std::exception&){used=0;}
            if(used!=raw.size()||raw.empty()||v<lo||v>hi)throw std::runtime_error(std::string("invalid ")+what+" '"+raw+"'");return v;};
        if(auto v=value(r->child("PresentInterval"),"SFInteger"))c.presentInterval=integer(*v,0,4,"PresentInterval");
        if(auto v=env(L"DF64_PRESENT_INTERVAL"))c.presentInterval=integer(*v,0,4,"DF64_PRESENT_INTERVAL");
        if(auto v=value(r->child("SensorRate"),"SFInteger")){c.sensorHz=integer(*v,0,1000,"SensorRate");c.sensorHzSource="private native configuration";}
        if(auto v=env(L"DF64_SENSOR_HZ")){c.sensorHz=integer(*v,0,1000,"DF64_SENSOR_HZ");c.sensorHzSource="DF64_SENSOR_HZ";}
        if(auto v=env(L"DF64_VSYNC")){const int b=integer(*v,0,1,"DF64_VSYNC");c.waitForVSync=b!=0;c.presentationPreference="DF64_VSYNC";}
        if(auto v=value(r->child("TextureAnisotropy"),"SFInteger")){c.textureAnisotropy=integer(*v,1,16,"TextureAnisotropy");c.textureAnisotropyExplicit=true;}
        if(auto v=env(L"DF64_ANISO")){c.textureAnisotropy=integer(*v,1,16,"DF64_ANISO");c.textureAnisotropyExplicit=true;}
        {   // ENHANCED switches (DX11 only). Master first, then per-feature overrides; XML, then env.
            const auto flag=[](const std::string& raw,const char* what){std::string l=raw;std::transform(l.begin(),l.end(),l.begin(),[](unsigned char x){return static_cast<char>(std::tolower(x));});
                if(l=="1"||l=="true"||l=="on"||l=="enhanced")return true;if(l=="0"||l=="false"||l=="off"||l=="classic")return false;throw std::runtime_error(std::string("invalid ")+what+" '"+raw+"' (0|1|classic|enhanced)");};
            auto& e=c.enhanced;std::string source;
            const auto all=[&](bool on,const std::string& from){e.shadows=e.water=e.image=e.props=e.terrain=e.grass=e.treeModels=e.materials=on;source=from;};   // sky: own switch only (owner: sky stays classic)
            if(auto v=value(r->child("Enhanced"),"SFBool"))all(flag(*v,"Enhanced"),"<Enhanced>");
            if(auto v=env(L"DF64_ENHANCED"))all(flag(*v,"DF64_ENHANCED"),"DF64_ENHANCED");
            const struct {const char* xml;const wchar_t* env;bool EnhancedSettings::*field;} features[]={{"EnhancedShadows",L"DF64_SHADOWS",&EnhancedSettings::shadows},
                {"EnhancedWater",L"DF64_WATER",&EnhancedSettings::water},{"EnhancedSky",L"DF64_ENHANCED_SKY",&EnhancedSettings::sky},{"EnhancedImage",L"DF64_IMAGE",&EnhancedSettings::image},{"EnhancedProps",L"DF64_PROPS",&EnhancedSettings::props},{"EnhancedTerrainTextures",L"DF64_TERRAIN_TEXTURES",&EnhancedSettings::terrain},
                {"EnhancedGrass",L"DF64_GRASS",&EnhancedSettings::grass},{"EnhancedTreeModels",L"DF64_TREE_MODELS",&EnhancedSettings::treeModels},{"EnhancedBuildingTextures",L"DF64_BUILDING_TEXTURES",&EnhancedSettings::buildings},{"EnhancedMaterials",L"DF64_MATERIALS",&EnhancedSettings::materials}};
            for(const auto& f:features){if(auto v=value(r->child(f.xml),"SFBool")){e.*f.field=flag(*v,f.xml);source+=std::string(source.empty()?"":" ")+"<"+f.xml+">";}
                if(auto v=env(f.env)){e.*f.field=flag(*v,narrow(f.env).c_str());source+=std::string(source.empty()?"":" ")+narrow(f.env);}}
            if(!source.empty())e.source=source;
            const auto attrValue=[&](const char* name)->std::optional<std::string>{const auto* n=r->child(name);if(!n)return std::nullopt;if(const auto* a=n->attr("Value"))return *a;return std::nullopt;};
            if(auto v=attrValue("Fog"))e.fog=flag(*v,"Fog");if(auto v=env(L"DF64_FOG"))e.fog=flag(*v,"DF64_FOG");
            if(auto v=attrValue("GaiaSky"))e.gaiaSky=flag(*v,"GaiaSky");if(auto v=env(L"DF64_GAIA_SKY"))e.gaiaSky=flag(*v,"DF64_GAIA_SKY");
            if(auto v=attrValue("GaiaWeather"))e.gaiaWeather=flag(*v,"GaiaWeather");if(auto v=env(L"DF64_GAIA_WEATHER"))e.gaiaWeather=flag(*v,"DF64_GAIA_WEATHER");
            const auto scale=[](const std::string& raw,const char* what){size_t used=0;float s=0;try{s=std::stof(raw,&used);}catch(const std::exception&){used=0;}
                if(used!=raw.size()||!(s>=.25f&&s<=4.f))throw std::runtime_error(std::string("invalid ")+what+" '"+raw+"' (0.25..4)");return s;};
            if(auto v=attrValue("ViewDistance"))e.viewDistance=scale(*v,"ViewDistance");if(auto v=env(L"DF64_VIEW_DISTANCE"))e.viewDistance=scale(*v,"DF64_VIEW_DISTANCE");
        }
        if(auto v=env(L"DF64_MAX_FPS")){std::string l=*v;std::transform(l.begin(),l.end(),l.begin(),[](unsigned char x){return static_cast<char>(std::tolower(x));});
            if(l=="refresh"){c.maxFpsRefresh=true;c.maxFps=0;}else{c.maxFpsRefresh=false;c.maxFps=integer(*v,0,1000,"DF64_MAX_FPS");}c.maxFpsSource="DF64_MAX_FPS";}
        if(auto v=env(L"DF64_FREEZE_FRAME")){size_t used=0;double s=-1;try{s=std::stod(*v,&used);}catch(const std::exception&){used=0;}
            if(used!=v->size()||!(s>=0)||s>3600)throw std::runtime_error("invalid DF64_FREEZE_FRAME '"+*v+"' (seconds 0..3600)");c.freezeFrameSeconds=s;}
    }
    if(const auto* b=r->child("BootCamera")){
        const auto f=[&](const char* n)->float{const auto* v=b->attr(n);return v?std::stof(*v):0.0f;};
        c.bootCameraEye=std::array<float,3>{f("X"),f("Y"),f("Z")};c.bootCameraTarget={f("TargetX"),f("TargetY"),f("TargetZ")};
    }
    return c;
}
}
