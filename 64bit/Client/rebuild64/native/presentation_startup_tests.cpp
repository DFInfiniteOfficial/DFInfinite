#include "middleware/mw_core.hpp"
#include <iostream>
using namespace df64::mw;
int main(){try{
 int checks=0;auto check=[&](bool value,const char* message){++checks;if(!value)throw std::runtime_error(message);};
 const auto root=portRoot()/L"tmp/presentation_startup";const auto prefs=root/L"userdata";std::filesystem::create_directories(prefs);
 auto write=[](const auto& path,const std::string& text){std::ofstream output(path,std::ios::binary);output<<text;if(!output)throw std::runtime_error("fixture write failed");};
 const auto config=root/L"client.xml";const auto missing=root/L"empty_userdata";std::filesystem::create_directories(missing);
 auto native=[&](const std::filesystem::path& data,const std::string& option){write(config,"<SFConfiguration><UserData Directory='"+data.generic_string()+"'/>"+option+"</SFConfiguration>");};
 native(missing,"");auto c=loadConfig(config);check(!c.waitForVSync&&c.presentationPreference=="original default","absent preferences retain original default false");
 auto persistence=[&](const std::string& value){write(prefs/L"gui_manager_persistence.xml","<GuiManagerPersistence><EngineOptions><VideoOptions><MEMBER_WAIT_FOR_VSYNC><Value Value='"+value+"'/></MEMBER_WAIT_FOR_VSYNC></VideoOptions></EngineOptions></GuiManagerPersistence>");};
 persistence("true");native(prefs,"");c=loadConfig(config);check(c.waitForVSync&&c.presentationPreference=="private persisted VideoOptions","private original persistence enables VSync");
 persistence("false");c=loadConfig(config);check(!c.waitForVSync&&c.presentationPreference=="private persisted VideoOptions","private original persistence disables VSync");
 persistence("true");native(prefs,"<WaitForVSync><SFBool Value='FALSE'/></WaitForVSync>");c=loadConfig(config);check(!c.waitForVSync&&c.presentationPreference=="private native configuration","explicit native false overrides persisted true for controlled A/B");
 persistence("false");native(prefs,"<WaitForVSync><SFBool Value='TRUE'/></WaitForVSync>");check(loadConfig(config).waitForVSync,"explicit native true is honored");
 native(prefs,"");persistence("unknown");c=loadConfig(config);check(!c.waitForVSync&&c.presentationPreference=="original default","invalid persisted boolean uses original safe default");
 write(prefs/L"gui_manager_persistence.xml","<GuiManagerPersistence><unclosed>");c=loadConfig(config);check(!c.waitForVSync,"malformed private persistence does not break startup");
 native(prefs,"<WaitForVSync><SFBool Value='unknown'/></WaitForVSync>");bool rejected=false;try{loadConfig(config);}catch(const std::runtime_error&){rejected=true;}check(rejected,"explicit malformed native boolean rejects configuration");
 native(prefs,"");write(prefs/L"gui_manager_persistence.xml","<GuiManagerPersistence/>");check(!loadConfig(config).waitForVSync,"missing VideoOptions member uses original default");
 native(prefs,"");write(prefs/L"gui_manager_persistence.xml",std::string(2u*1024u*1024u+1u,'x'));check(!loadConfig(config).waitForVSync,"oversized persisted option rejected before reading/parsing");
 std::cout<<"PASS "<<checks<<" original VSync startup/persistence checks; live presentation timing pending\n";
 // dfrender.backend selection (INTEGRATION_SLICE1.md): default d3d9, private config, DF64_RENDER_BACKEND override, strict names.
 const int vsyncChecks=checks;SetEnvironmentVariableW(L"DF64_RENDER_BACKEND",nullptr);
 auto refused=[&]{try{(void)loadConfig(config);}catch(const std::runtime_error&){return true;}return false;};
 native(prefs,"");c=loadConfig(config);check(c.renderBackend==RenderBackendKind::D3D9&&c.renderBackendSource=="default","absent selection defaults to d3d9");
 native(prefs,"<RenderBackend Value='d3d9'/>");c=loadConfig(config);check(c.renderBackend==RenderBackendKind::D3D9&&c.renderBackendSource=="private native configuration","explicit d3d9");
 native(prefs,"<RenderBackend><SFString Value='DX11'/></RenderBackend>");c=loadConfig(config);check(c.renderBackend==RenderBackendKind::DX11,"typed case-insensitive dx11 selection parses (refused later at engine start)");
 native(prefs,"<RenderBackend Value='d3d11'/>");check(refused(),"unknown backend name rejects the configuration");
 native(prefs,"<RenderBackend Value=''/>");check(refused(),"empty backend name rejects the configuration");
 native(prefs,"<RenderBackend Value='d3d9'/>");SetEnvironmentVariableW(L"DF64_RENDER_BACKEND",L"dx11");c=loadConfig(config);check(c.renderBackend==RenderBackendKind::DX11&&c.renderBackendSource=="DF64_RENDER_BACKEND","environment overrides the private config");
 SetEnvironmentVariableW(L"DF64_RENDER_BACKEND",L"vulkan");check(refused(),"invalid environment override rejects the configuration");
 SetEnvironmentVariableW(L"DF64_RENDER_BACKEND",nullptr);c=loadConfig(config);check(c.renderBackend==RenderBackendKind::D3D9,"cleared override restores config selection");
 check(std::string(renderBackendName(RenderBackendKind::D3D9))=="d3d9"&&std::string(renderBackendName(RenderBackendKind::DX11))=="dx11","backend names");
 std::cout<<"PASS "<<checks-vsyncChecks<<" render backend selection checks (dfrender.backend)\n";return 0;
}catch(const std::exception& e){std::cerr<<e.what()<<'\n';return 1;}}
