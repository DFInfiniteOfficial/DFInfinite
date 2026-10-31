#pragma once
// Original standard CPU emitter (013fee30), separate from requests and drawing.
// Not routed into the game until the remaining legacy draw/lifecycle path is verified.
#include <algorithm>
#include <array>
#include <cmath>
#include <cstdint>
#include <functional>
#include <stdexcept>
#include <vector>
namespace df64::legacy_particles {
using Vec3=std::array<float,3>;
using Color=std::array<float,4>;
struct StandardParams {
    // Original Java bjs constructor values. Native pooled defaults differ but a
    // create request overwrites them; do not use pool defaults as authored values.
    Vec3 gravity{0,-9,0},startVelocity{2,8,2};
    Color emitColor{1,1,1,1},fadeColor{.1f,.1f,.1f,.1f};
    float fadeTime=2,pointSize=500,minSize=1.2f,maxSize=500;
    std::array<float,3> scale{0,0,1};
    float angle1=3.1415927f,angle2=6.2831855f;
    int32_t emitPerFrame=5,maxInAction=100;
    bool constantSize=true,alphaOnlyBlend=false;
};
inline void validate(const StandardParams& p){
    const auto finite=[](float v){if(!std::isfinite(v))throw std::invalid_argument("nonfinite standard particle parameter");};
    for(const auto& a:{p.gravity,p.startVelocity,p.scale})for(float v:a)finite(v);
    for(const auto& a:{p.emitColor,p.fadeColor})for(float v:a)finite(v);
    for(float v:{p.fadeTime,p.pointSize,p.minSize,p.maxSize,p.angle1,p.angle2})finite(v);
    if(!(p.fadeTime>0) || p.emitPerFrame<0 || p.maxInAction<0)throw std::invalid_argument("invalid standard particle lifetime/count");
}
struct StandardParticle {
    Vec3 position{},velocity{},birthPosition{},birthVelocity{};
    Color emitColor{},fadeColor{};
    float born=0,remaining=1;
};
class StandardEmitter {
public:
    using Random15=std::function<uint32_t()>;
    static constexpr uint32_t capacity=0x800; // 013fec60 +0x18; distinct from MaxNumberOfParticlesInAction.
private:
    struct Node {StandardParticle value;int next=-1;};
    StandardParams params_;
    std::vector<Node> nodes_;
    int active_=-1,free_=0;
    uint32_t count_=0;
    Random15 random_;
public:
    StandardEmitter(StandardParams p,Random15 random):params_(std::move(p)),nodes_(capacity+1),random_(std::move(random)){
        validate(params_);if(!random_)throw std::invalid_argument("original standard particle RNG callback missing");
        // 013fed60 allocates one head plus capacity following nodes. Keep that
        // free-list order without per-frame heap allocation.
        for(uint32_t i=0;i<capacity;++i)nodes_[i].next=static_cast<int>(i+1);
    }
    const StandardParams& parameters()const{return params_;}
    void configure(StandardParams p){validate(p);params_=std::move(p);}
    uint32_t size()const{return count_;}
    std::vector<StandardParticle> particles()const{
        std::vector<StandardParticle> out;out.reserve(count_);
        for(int i=active_;i>=0;i=nodes_[static_cast<size_t>(i)].next)out.push_back(nodes_[static_cast<size_t>(i)].value);
        return out;
    }
    void clear(){
        while(active_>=0){auto& n=nodes_[static_cast<size_t>(active_)];const int old=active_;active_=n.next;n.next=free_;free_=old;}
        count_=0;
    }
    // Clock total/delta are doubles at native frame+8/+0x10. Birth times are
    // stored as floats. Emission is PER CALL/FRAME, not elapsed-seconds scaled.
    void step(double total,double delta){
        if(!std::isfinite(total)||!std::isfinite(delta)||total<0||delta<0)throw std::invalid_argument("invalid standard particle clock");
        int* link=&active_;
        while(*link>=0){
            const int index=*link;auto& n=nodes_[static_cast<size_t>(index)];auto& p=n.value;
            const float age=static_cast<float>(total-static_cast<double>(p.born));
            p.remaining=static_cast<float>(static_cast<double>(p.remaining)-(1.0/static_cast<double>(params_.fadeTime))*delta);
            const float age2=age*age;
            for(size_t a=0;a<3;++a){
                const float linear=p.birthPosition[a]+age*p.birthVelocity[a];
                p.position[a]=(params_.gravity[a]*.5f)*age2+linear;
                p.velocity[a]=params_.gravity[a]*age+p.birthVelocity[a];
            }
            if(p.remaining>0)link=&n.next;
            else{*link=n.next;n.next=free_;free_=index;--count_;}
        }
        const uint32_t before=count_;
        const uint32_t desired=std::min({capacity,static_cast<uint32_t>(params_.maxInAction),before+static_cast<uint32_t>(params_.emitPerFrame)});
        constexpr float reciprocal=1.0f/32767.0f; // original float at01624444, not a two-draw range helper.
        while(count_<desired){
            if(free_<0)throw std::runtime_error("standard particle free list exhausted");
            const int index=free_;auto& n=nodes_[static_cast<size_t>(index)];free_=n.next;n.next=active_;active_=index;++count_;
            auto& p=n.value;p=StandardParticle{};
            // First angle is rounded to float before x87 trig; the second stays
            // extended in the original. Portable double trig differs at most by
            // normal transcendental rounding; exact x87/RNG global seed parity is pending.
            const float angle1=static_cast<float>(static_cast<double>(random_()&32767u)*reciprocal*params_.angle1);
            const double angle2=static_cast<double>(random_()&32767u)*reciprocal*params_.angle2;
            const double s=std::sin(angle2);
            p.birthVelocity={static_cast<float>(std::cos(static_cast<double>(angle1))*params_.startVelocity[0]*s),
                static_cast<float>(std::cos(angle2)*params_.startVelocity[1]),
                static_cast<float>(std::sin(static_cast<double>(angle1))*params_.startVelocity[2]*s)};
            p.velocity=p.birthVelocity;p.emitColor=params_.emitColor;p.fadeColor=params_.fadeColor;p.born=static_cast<float>(total);
        }
    }
};
}
