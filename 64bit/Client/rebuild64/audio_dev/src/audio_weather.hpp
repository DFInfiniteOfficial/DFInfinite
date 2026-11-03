#pragma once
// [2026-11-01 underwater audio] (not original) which audio assets are weather ambience, ducked while the camera is under
// water (AudioSystem::setListenerUnderwater). Pure, header-only: dfaudio_recovery_tests checks it without the middleware.
#include <string>
namespace df64::audio {
// audio/weather/... (df_weather_rain_NN.ogg), or an environmental/ asset whose leaf has the word "rain" or "wind"
// (rand_wind_gust_N, spot_wind_N_loop, spot_wind_rustling_leaves_N_loop, test_amb_rain / _wind / _wind_cold). Not
// spot_windmill_loop (a machine) and never a spell (meteor_rain, mana_drain, acidrain live outside environmental/).
inline bool weatherAmbienceFile(std::string path){
    for(auto& c:path){if(c=='\\')c='/';else if(c>='A'&&c<='Z')c=static_cast<char>(c-'A'+'a');}
    if(path.find("/weather/")!=std::string::npos||path.rfind("weather/",0)==0)return true;
    if(path.find("environmental/")==std::string::npos)return false;
    const auto slash=path.find_last_of('/');const std::string leaf=slash==std::string::npos?path:path.substr(slash+1);
    std::string word;
    for(size_t i=0;i<=leaf.size();++i){const char c=i<leaf.size()?leaf[i]:'_';
        if((c>='a'&&c<='z')||(c>='0'&&c<='9')){word+=c;continue;}
        if(word=="rain"||word=="wind")return true;
        word.clear();if(c=='.')break;}
    return false;
}
}
