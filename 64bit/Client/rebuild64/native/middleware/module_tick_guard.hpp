#pragma once
// audit3 L3-01: per-module tick guard used by Application::tick (mw_app.cpp). A module whose tick throws is reported once,
// the remaining modules still tick and the caller's state driver still runs. Consecutive failed ticks escalate: at
// maxFailed the caller requests shutdown (normal state path), at 2*maxFailed it forces asShutdown.
// Header-only and free of JNI/Win32 so the unit test (module_tick_guard_tests.cpp) drives it with fake modules.
#include <cstdint>
#include <exception>
#include <string>
#include <vector>
namespace df64::mw {
class ModuleTickGuard {
public:
    enum class Verdict {ok,failed,requestShutdown,forceShutdown};
    explicit ModuleTickGuard(uint32_t maxFailed):maxFailed_(maxFailed){}
    // Modules: a range of (smart) pointers to objects with tick(clock) and name(). first(name,what) is called on the first
    // failure of each module; mark(name) after every module (profiling), failed or not.
    template<class Modules,class Clock,class First,class Mark>
    Verdict tick(Modules& modules,const Clock& clock,First first,Mark mark){
        if(failures_.size()<modules.size())failures_.resize(modules.size());
        bool failed=false;size_t i=0;
        for(auto& m:modules){
            std::string what;
            try{m->tick(clock);}
            catch(const std::exception& ex){failed=true;what=ex.what();if(what.empty())what="exception";}
            catch(...){failed=true;what="unknown exception";}
            if(!what.empty() && ++failures_[i]==1)first(m->name(),what);
            mark(m->name());++i;
        }
        if(!failed){consecutive_=0;return Verdict::ok;}
        ++consecutive_;
        if(consecutive_==maxFailed_)return Verdict::requestShutdown;
        if(consecutive_==2*maxFailed_)return Verdict::forceShutdown;
        return Verdict::failed;
    }
    uint32_t consecutive()const{return consecutive_;}
    uint64_t failures(size_t module)const{return module<failures_.size()?failures_[module]:0;}
private:
    uint32_t maxFailed_;uint32_t consecutive_=0;std::vector<uint64_t> failures_;
};
}
