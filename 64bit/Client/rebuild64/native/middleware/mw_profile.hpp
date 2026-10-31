#pragma once
#include "mw_core.hpp"
#include <chrono>
#include <algorithm>
#include <cstdlib>
namespace df64::mw {
// Opt-in timing only; no output in default regression runs.
class PhaseProfile {
 using Clock=std::chrono::steady_clock;
 bool on_=false;std::string name_;Clock::time_point last_{};std::map<std::string,double> stages_;
public:
 static bool enabled(){static const bool yes=[](){char* p=nullptr;size_t n=0;_dupenv_s(&p,&n,"DF64_PROFILE");const bool value=p&&*p=='1';free(p);return value;}();return yes;}
 explicit PhaseProfile(const char* name):name_(name){on_=enabled();if(on_)last_=Clock::now();}
 void add(const std::string& name,double ms){if(on_)stages_[name]+=ms;}
 void mark(const std::string& name){if(!on_)return;const auto now=Clock::now();stages_[name]+=std::chrono::duration<double,std::milli>(now-last_).count();last_=now;}
 ~PhaseProfile(){if(!on_)return;mark("tail");struct Window{size_t frames=0;std::map<std::string,std::vector<double>> samples;Clock::time_point start=Clock::now();};static std::map<std::string,Window> windows;auto& w=windows[name_];++w.frames;for(const auto& s:stages_)w.samples[s.first].push_back(s.second);if(Clock::now()-w.start<std::chrono::seconds(5))return;std::string line=name_+" frames="+std::to_string(w.frames);for(auto& s:w.samples){auto& v=s.second;std::sort(v.begin(),v.end());double total=0;for(double d:v)total+=d;line+=" "+s.first+"_mean_ms="+std::to_string(total/static_cast<double>(v.size()))+" p95="+std::to_string(v[(v.size()-1)*95/100]);}logInfo("Profile",line);w=Window{};}
};
}
