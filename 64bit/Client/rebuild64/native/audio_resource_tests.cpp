#include "audio_resource_name.hpp"
#include "audio_integration.hpp"
#include "proxy_structs.gen.hpp"
#include <iostream>
#include "df64_paths.hpp"
using namespace df64;
int main(){try{
 int checks=0;auto check=[&](bool ok,const char* why){++checks;if(!ok)throw std::runtime_error(why);};
 check(audio::audioResourceName("/weapons/general/df_weapon_swing_sword_01.wav")=="weapons/general/df_weapon_swing_sword_01.wav","original virtual audio root");
 check(audio::audioResourceName("Audio\\Test.WAV")=="test.wav","resource prefix and slash normalization");
 for(const auto& bad:std::vector<std::string>{"", "//server/share.wav","C:/secret.wav","/../escape.wav","a/./b.wav","a/.. /b.wav","a/file.wav:stream","audio/","a//b.wav","a/","a/*.wav",std::string("a\0b",3)}){
  bool rejected=false;try{(void)audio::audioResourceName(bad);}catch(const std::runtime_error&){rejected=true;}check(rejected,"unsafe or ambiguous audio resource rejected");
 }
 std::vector<mw::Record> posts;audio::AudioSystem::Host host;host.post=[&](const mw::Record& r){posts.push_back(r);};
 audio::AudioSystem system(std::move(host),df64path::data());
 mw::px::P312_byn q;q.ada=100;q.bT=101;q.dpv=1;q.dpw=2;q.ajt=true;q.aeI="audio/3dweaponswing.xml";q.MaxDistance=50;q.MinDistance=1;q.OutsideConeAngle=360;q.ConeOutsideVolume=100;
 system.dispatch(*q.to(),0);check(posts.size()==1&&posts.back().id==0x139,"one duration resource reply");auto response=mw::px::P313_ll::from(posts.back());
 if(response.cW)std::cerr<<response.rX.value_or("unknown audio failure")<<'\n';
 check(response.cW==0&&response.ada==100&&response.bT==101,"original slash-rooted descriptor assembles");
 check(response.rY>0&&response.rY<10000,"Java duration waiter receives decoded sound length");std::cout<<"original weapon swing length_ms="<<response.rY<<'\n';
 q.bT=102;q.aeI="../outside.xml";system.dispatch(*q.to(),0);response=mw::px::P313_ll::from(posts.back());check(response.cW==-5&&response.rY==0,"XML traversal still rejected with typed failure reply");
 system.shutdown();std::cout<<checks<<" audio resource checks passed\n";return 0;
}catch(const std::exception& e){std::cerr<<e.what()<<'\n';return 1;}}
