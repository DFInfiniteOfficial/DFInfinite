#pragma once
#include "animation_templates.hpp"
#include "actor_track_mixer.hpp"
#include <algorithm>
#include <optional>
#include <variant>
namespace df64 {
// Port of the original client's animation-state logic (Java igg = SFAnimatedMeshObjectClient, JavaDump/igg.java,
// with czc = SFAnimationQueue, jth = SFAnimationStateManipulator, cmy = SFAnimationTrackContainer, fyc = track,
// ijv/hsb = transition list/transition, hb = AnimationState). Server state IDs arrive as property update 6
// (aad[]: UL state, abQ duration, abR stop) -> messages 7425 (start, jgp) / 7426 (stop, glv); the new client's
// override_ui yg.java sends the same 7425/7426 messages for first-person hands. Output: SFAnimationTrackRequest
// (3076, fn) and TrackEventRequest (3078, emv, type 0x80 global priority blend), buffered per tick as igg.bDP().
// NOT ported: special effects/audio events, random idles (iPI false by default), the AAC/dmi helpers, the
// player-only lists (iQc/iQg/iQh/iQi), r_Kraken's 0.2 transition, the 3081 set-override request, distance timers.
class JavaRandom {  // java.util.Random
    uint64_t seed_;
public:
    explicit JavaRandom(uint64_t seed):seed_((seed^0x5DEECE66DULL)&((1ULL<<48)-1)){}
    int32_t next(int bits){seed_=(seed_*0x5DEECE66DULL+0xBULL)&((1ULL<<48)-1);return static_cast<int32_t>(static_cast<int64_t>(seed_>>(48-bits)));}
    float nextFloat(){return static_cast<float>(next(24))/static_cast<float>(1<<24);}
};
// hsb.buv(): one static default transition shared by every object. getAnimationTransition (igg.d(jth)) stores the
// computed duration into it, so the queue delay (czc.a) sees the last computed duration (initially 0.35). The
// transition lists from transitionfile_default.xml are empty, and ijv.clone() discards the transition map anyway.
struct JavaDefaultTransition {static double& duration(){static double d=0.35;return d;}static constexpr int32_t type=1;};
class ActorAnimationStateMachine {
public:
    enum class Kind {Primary,Partial,NewPrimaryDiscardPartial,CopyPrimaryDiscardPartial};
    struct State {int32_t id=0;std::string set;bool loop=true,partial=false,removePartial=false,stopAt=false,fallback=false;float duration=0,speed=1,stopNormalized=0;int32_t playback=0;std::vector<std::string> alternatives;std::vector<int32_t> chained;};
    struct Controller {Kind kind=Kind::Primary;float multiplier=1;int32_t id=0;double start=0;bool loop=false;float speed=0;bool stopController=false,stopAt=false;float stopTime=0;int32_t playback=0;std::string set;float length=0;};
    struct StartMessage {int32_t state=0;float duration=0;};
    struct StopMessage {int32_t state=0;};
    struct AnimationData {int32_t state=0;float duration=0;bool stop=false;};
    struct TickOutput {std::optional<ActorPriorityBlendEvent> blend;std::vector<ActorTrackRequest> tracks;std::optional<double> controlSetupTime;};
private:
    struct JTrack {int32_t priority=0;float multiplier=1;int32_t relative=0,playback=0;std::string set;bool enabled=true;uint32_t number=0;double position=0;float speed=0,weight=0;};
    class Queue {  // czc: TreeSet ordered by descending start time; equal start times are duplicates
        bool partial_;std::vector<Controller> items_;
    public:
        explicit Queue(bool partial):partial_(partial){}
        bool add(const Controller& c){for(const auto& i:items_)if(i.start==c.start)return false;items_.push_back(c);std::stable_sort(items_.begin(),items_.end(),[](const Controller& a,const Controller& b){return a.start>b.start;});return true;}
        std::optional<Controller> pop(double now){for(auto it=items_.begin();it!=items_.end();++it)if(it->start<=now+0.005){auto c=*it;items_.erase(it);return c;}return std::nullopt;}
        void clear(){items_.clear();}
        size_t size()const{return items_.size();}
        const std::vector<Controller>& items()const{return items_;}
        void markDiscard(Controller& c)const{  // czc.b
            if(partial_ || items_.empty() || c.kind!=Kind::Primary)return;
            for(const auto& i:items_)if(i.kind==Kind::CopyPrimaryDiscardPartial || i.kind==Kind::NewPrimaryDiscardPartial){c.kind=Kind::NewPrimaryDiscardPartial;break;}
        }
    };
    const AnimationTemplates& templates_;std::string stateTemplate_;JavaRandom random_;
    bool initialized_=false,setup_=false;int countdown_=3;int32_t pending_=3,fallback_=65539;
    std::vector<AnimationData> early_;std::vector<std::optional<std::variant<StartMessage,StopMessage>>> messages_;
    std::optional<State> primary_,partialState_;double primaryStart_=0,partialStart_=0;float stateMultiplier_=1;
    std::array<JTrack,4> tracks_{};std::vector<uint32_t> highList_,lowList_;bool highActive_=true;float globalWeight_=0;
    Queue primaryQueue_{false},partialQueue_{true};
    std::array<std::optional<ActorTrackRequest>,4> pendingTracks_{};std::array<uint64_t,4> trackSequence_{};uint64_t sequence_=0;
    std::optional<ActorPriorityBlendEvent> pendingBlend_;std::optional<double> pendingSetup_;bool setupSent_=false;
    double now_=0;std::vector<std::string> log_;
    // jny.FF: 396 is the synthetic DISABLE_PARTIAL_STATE (looping, set "DISABLE_PARTIAL_STATE").
    std::optional<State> find(int32_t id)const{
        if(id==396){State s;s.id=396;s.set="DISABLE_PARTIAL_STATE";s.loop=true;return s;}
        if(id>65535)id&=0xFFFF;
        const auto* s=templates_.state(stateTemplate_,id);if(!s)return std::nullopt;
        State out;out.id=s->id;out.set=s->set;out.loop=s->loop;out.partial=s->partial;out.removePartial=s->removePartial;out.stopAt=s->stopAt;out.fallback=s->fallback;
        out.duration=s->duration;out.speed=s->speed;out.stopNormalized=s->stopNormalized;out.playback=s->playback;out.alternatives=s->alternatives;out.chained=s->chained;return out;
    }
    std::vector<uint32_t>& active(){return highActive_?highList_:lowList_;}
    std::vector<uint32_t>& inactive(){return highActive_?lowList_:highList_;}
    void send(const JTrack& t,uint32_t mask){  // igg.b(fyc,int): the last request per track in a tick wins
        ActorTrackRequest r;r.mask=mask;r.priority=t.priority;r.playback=t.playback;r.multiplier=t.multiplier;r.setName=ActorClipLibrary::lower(t.set);
        r.enabled=t.enabled;r.track=t.number;r.relativeTrack=static_cast<uint32_t>(t.relative);r.position=t.position;r.speed=t.speed;r.weight=t.weight;
        if(t.number>=4)throw std::runtime_error("animation track number out of range");
        pendingTracks_[t.number]=r;trackSequence_[t.number]=sequence_++;
    }
    std::string chooseSet(const State& s){  // igg.d(hb), iPF true
        if(s.alternatives.empty())return s.set;
        const int n=static_cast<int>(random_.nextFloat()*static_cast<float>(s.alternatives.size()+1));
        return n<static_cast<int>(s.alternatives.size())?s.alternatives[static_cast<size_t>(n)]:s.set;
    }
    std::optional<Controller> controller(int32_t id,float f,std::optional<State> state=std::nullopt){  // igg.a(int,float,hb)
        const int32_t masked=id&0xFFFF;
        if(!state)state=find(masked);
        if(!state){log_.push_back("createAnimationStateController: state "+std::to_string(masked)+" absent");return std::nullopt;}
        Controller c;c.kind=state->partial?Kind::Partial:state->removePartial?Kind::NewPrimaryDiscardPartial:Kind::Primary;
        c.loop=state->loop;c.speed=f*state->speed;c.id=masked;c.set=chooseSet(*state);c.playback=state->playback;
        c.stopTime=state->duration*state->stopNormalized;c.stopAt=state->stopAt;c.length=c.speed==0?0.0f:state->duration/c.speed;c.multiplier=f;
        return c;
    }
    double transition(const Controller& c){  // igg.d(jth)
        float f2=0.025f;
        if(c.kind==Kind::Primary && primary_ && !primary_->partial)f2=0.05f;
        float f4=c.length*f2;
        if(f4>1.0f)f4=c.length/5.0f;
        if(f4<0.05f)f4=0.05f;
        JavaDefaultTransition::duration()=f4;return f4;
    }
    std::optional<Controller> queue(Queue& q,Controller c){  // czc.a: nullopt = queued or dropped, value = play now
        double d2=now_;std::optional<State> state;
        if(q.size()){size_t index=0;for(const auto& i:q.items()){if(i.start>now_+0.005 && index==0){d2=i.start;state=find(i.id);break;}++index;}}
        else state=find(c.id);
        if(!state){log_.push_back("queueAnimation: state invalid");return std::nullopt;}
        const auto& current=state->partial?partialState_:primary_;double d3=state->partial?partialStart_:primaryStart_;
        if(!current)return c;
        if(d2!=now_)d3=d2;
        double d4=0;
        if(current->speed!=0 && c.speed!=0)d4=static_cast<double>(current->duration/(current->speed*stateMultiplier_))-JavaDefaultTransition::duration()*2.0;
        if(d4<0)d4=0;
        if(d3+d4<now_)return c;
        c.start=d3+d4;q.add(c);return std::nullopt;
    }
    void setupTracks(){  // igg.bDV
        State s;if(auto found=find(pending_))s=*found;else{s.id=3;s.set=AnimationTemplates::defaultSet;}
        primary_=s;primaryStart_=now_;highList_.clear();lowList_.clear();highActive_=true;globalWeight_=0;
        JTrack t0;t0.set=s.set;t0.priority=2;t0.enabled=true;t0.number=0;t0.position=0;t0.speed=1;t0.weight=1;tracks_[0]=t0;highList_.push_back(0);send(t0,1559);
        JTrack t2;t2.priority=1;t2.enabled=true;t2.number=2;t2.position=0;t2.speed=1;t2.weight=1;t2.set=AnimationTemplates::defaultSet;tracks_[2]=t2;lowList_.push_back(2);send(t2,23);
        for(const bool first:{true,false}){  // igg.lV
            JTrack t;t.enabled=false;t.position=0;t.speed=1;t.weight=1;t.set=AnimationTemplates::defaultSet;
            const int32_t n=first?1:2;
            if(tracks_[inactive().at(0)].priority==n){t.priority=2;t.number=1;tracks_[1]=t;highList_.push_back(1);}
            else{t.priority=1;t.number=3;tracks_[3]=t;lowList_.push_back(3);}
            send(t,16);send(t,3);
        }
    }
    void blendTo(double transitionDuration,double delayTo){  // igg.a(hsb,double) + sendTrackBlendRequest
        if(highActive_){globalWeight_=0;highActive_=false;}else{globalWeight_=1;highActive_=true;}
        double d3=0;if(delayTo!=0 && (d3=delayTo-now_-transitionDuration)<0)d3=0;
        ActorPriorityBlendEvent e;e.startTime=now_+0.0+d3;e.duration=transitionDuration;e.transition=JavaDefaultTransition::type;e.weight=globalWeight_;
        pendingBlend_=e;
    }
    void changeActive(double transitionDuration,const Controller& c){  // igg.a(hsb,jth)
        auto& act=active();auto& inact=inactive();
        if(act.size()!=2 || inact.size()!=2)throw std::runtime_error("animation track container is not 2+2");
        JTrack& t2=tracks_[inact[0]];JTrack& t3=tracks_[inact[1]];const JTrack& t4=tracks_[act[0]];JTrack& t5=tracks_[act[1]];
        const float f=c.stopAt?c.stopTime:0.0f;
        uint32_t n=1554;
        switch(c.kind){
        case Kind::Partial:case Kind::CopyPrimaryDiscardPartial:
            t2.set=primary_->set;t2.speed=t4.speed;t2.playback=t4.playback;t2.relative=static_cast<int32_t>(t4.number);n|=0x100;send(t2,n);break;  // iPX true
        case Kind::Primary:case Kind::NewPrimaryDiscardPartial:
            t2.position=f;t2.set=c.set;t2.speed=c.speed;
            if(t2.set==primary_->set && !c.stopAt && c.loop)n|=0x100;else n|=8;
            send(t2,n);primary_=find(c.id);primaryStart_=now_;stateMultiplier_=c.multiplier;
            if(!primary_)throw std::runtime_error("changeActiveAnimation: state vanished");
            break;
        }
        n=1558;
        switch(c.kind){
        case Kind::CopyPrimaryDiscardPartial:case Kind::NewPrimaryDiscardPartial:
            t3.enabled=false;send(t3,16);blendTo(transitionDuration,c.start);return;
        case Kind::Primary:
            if(!t5.enabled){t3.enabled=false;send(t3,16);blendTo(transitionDuration,c.start);return;}
            t3.relative=static_cast<int32_t>(t5.number);t3.set=t5.set;t3.playback=t5.playback;t3.speed=t5.speed;t3.enabled=true;n|=0x100;send(t3,n);break;
        case Kind::Partial:
            n|=8;t3.position=0;t3.set=c.set;t3.speed=c.speed;t3.playback=c.playback;t3.enabled=true;send(t3,n);
            partialState_=find(c.id);partialStart_=now_;stateMultiplier_=c.multiplier;break;
        }
        t5.enabled=false;blendTo(transitionDuration,c.start);
    }
    void stopNonLooping(Controller& c,double f){  // igg.a(jth,float)
        std::optional<Controller> stop;bool clearStopAt=true;double d=0;
        if(c.speed!=0)d=c.length-f*2.0;
        if(d<0)d=0;
        if(c.stopAt){
            stop=controller(c.id,1.0f);if(!stop)return;
            stop->kind=c.kind==Kind::Partial?Kind::Partial:Kind::Primary;stop->speed=0;d=c.stopTime/c.multiplier;stop->id=c.id;stop->stopController=true;clearStopAt=false;c.stopAt=false;
        }else if(c.kind==Kind::Primary || c.kind==Kind::NewPrimaryDiscardPartial){
            clearStopAt=false;stop=controller(fallback_,1.0f);if(stop)stop->kind=Kind::Primary;
        }else if(c.kind==Kind::Partial){
            stop=controller(primary_->id,1.0f);if(stop){stop->kind=Kind::CopyPrimaryDiscardPartial;stop->id=fallback_;}
        }
        if(!stop){int32_t n=primary_->id;if(!primary_->loop)n=fallback_;stop=controller(n,1.0f);if(!stop)return;stop->kind=Kind::Primary;}
        stop->start=now_+d;stop->loop=true;if(clearStopAt)stop->stopAt=false;
        if(c.kind==Kind::Partial){partialQueue_.clear();partialQueue_.add(*stop);}else primaryQueue_.add(*stop);
    }
    void start(Controller c){  // igg.c(jth) = startAnimation
        if(!setup_){pending_=c.id;return;}
        const auto state=find(c.id);if(!state){log_.push_back("startAnimation: state absent");return;}
        if(state->fallback && c.kind!=Kind::CopyPrimaryDiscardPartial)fallback_=c.id;
        if(c.kind==Kind::Partial)partialQueue_.clear();
        const double t=transition(c);
        if(!(c.stopController || (c.loop && !c.stopAt)))stopNonLooping(c,t);
        changeActive(t,c);
    }
    void handleStart(const StartMessage& m){  // igg.b(jgp)
        const int32_t n=m.state&0xFFFF;
        auto state=find(n);if(!state){log_.push_back("handleAnimationStartMessage: state "+std::to_string(n)+" absent");return;}
        float f=1.0f;if(m.duration>0)f=state->duration/m.duration;
        auto c=controller(n,f,state);if(!c)return;
        if(!state->chained.empty()){
            std::optional<Controller> end;
            if(!state->loop){end=controller(primary_->id,1.0f,primary_);if(end)end->loop=true;}
            primaryQueue_.markDiscard(*c);start(*c);primaryQueue_.clear();
            for(const auto id:state->chained){auto chained=controller(id,f);if(!chained)continue;chained->loop=true;
                if(chained->kind==Kind::Partial)(void)queue(partialQueue_,*chained);else (void)queue(primaryQueue_,*chained);}
            if(end)(void)queue(primaryQueue_,*end);
            return;
        }
        if(c->kind!=Kind::Partial){primaryQueue_.markDiscard(*c);primaryQueue_.clear();}
        if(!(!primary_ || primary_->loop || state->partial || primaryQueue_.size()>=4 || primary_->stopAt)){
            if(auto now=queue(primaryQueue_,*c))start(*now);
        }else start(*c);
    }
    void handleStop(const StopMessage& m){  // igg.Cg
        const int32_t n=m.state&0xFFFF;
        if(partialState_ && (partialState_->id&0xFFFF)==n){
            if(auto due=primaryQueue_.pop(now_)){due->kind=Kind::NewPrimaryDiscardPartial;due->start=now_;primaryQueue_.add(*due);return;}
            partialQueue_.clear();auto c=controller(primary_->id,1.0f);if(!c)return;c->start=now_;c->kind=Kind::CopyPrimaryDiscardPartial;primaryQueue_.add(*c);
        }else if(primary_ && (primary_->id&0xFFFF)==n){
            auto c=controller(fallback_,1.0f);if(!c)return;c->start=now_;c->kind=Kind::Primary;
            primaryQueue_.markDiscard(*c);primaryQueue_.clear();partialQueue_.clear();primaryQueue_.add(*c);
        }else log_.push_back("stopSecondaryAnimation: "+std::to_string(n)+" is neither primary nor partial");
    }
    void simplify(){  // igg.bDQ
        if(messages_.empty())return;
        const size_t count=messages_.size();
        for(size_t i=0;i<count;++i){
            if(!messages_[i] || !std::holds_alternative<StartMessage>(*messages_[i]))continue;
            const int32_t n7=std::get<StartMessage>(*messages_[i]).state&0xFFFF;
            if(!find(n7)){messages_[i].reset();continue;}
            for(size_t k=0;k<count;++k){
                if(!messages_[k] || !std::holds_alternative<StopMessage>(*messages_[k]))continue;
                if((std::get<StopMessage>(*messages_[k]).state&0xFFFF)!=n7)continue;
                messages_[i].reset();messages_[k].reset();
            }
        }
        bool primarySeen=false,partialSeen=false,stopSeen=false;
        for(size_t i=count;i-->0;){
            if(!messages_[i])continue;
            if(std::holds_alternative<StartMessage>(*messages_[i])){
                const auto state=find(std::get<StartMessage>(*messages_[i]).state);
                if(!state){messages_[i].reset();continue;}
                if(state->partial){if(partialSeen)messages_[i].reset();else partialSeen=true;continue;}
                if(primarySeen){if((state->id&0xFFFF)!=299)messages_[i].reset();continue;}  // jump_end is kept
                if((state->id&0xFFFF)!=299)primarySeen=true;
                continue;
            }
            if(stopSeen)messages_[i].reset();else stopSeen=true;
        }
        auto pending=std::move(messages_);messages_.clear();
        for(auto& m:pending){if(!m)continue;if(std::holds_alternative<StartMessage>(*m))handleStart(std::get<StartMessage>(*m));else handleStop(std::get<StopMessage>(*m));}
    }
public:
    ActorAnimationStateMachine(const AnimationTemplates& templates,const std::string& templateName,uint64_t randomSeed=0):templates_(templates),random_(randomSeed){
        const auto* t=templates.find(templateName);if(!t)throw std::runtime_error("animation template absent");
        if(!templates.hasStates(t->states))throw std::runtime_error("animation state template absent or not decoded");
        stateTemplate_=t->states;
    }
    // 7425 / 7426 (igg.receiveMessage): queued and handled on the next tick after setup.
    void receive(const StartMessage& m){messages_.emplace_back(m);}
    void receive(const StopMessage& m){messages_.emplace_back(m);}
    // Property update 6 (igg.a(aad[])): before initialize() the data is kept and resolved by bDN.
    void receive(const AnimationData& d){
        if(!initialized_){early_.push_back(d);return;}
        if(d.stop)receive(StopMessage{d.state});else receive(StartMessage{d.state,d.duration});
    }
    void initialize(){  // igg.initialize -> bDN
        if(initialized_)return;initialized_=true;
        for(const auto& d:early_){
            const auto state=find(d.state);if(!state)continue;
            if(d.stop){receive(StopMessage{d.state});continue;}
            if(!state->chained.empty()){receive(StartMessage{state->chained.back(),0.0f});if(!state->partial)pending_=state->chained.back();continue;}
            receive(StartMessage{d.state,d.duration});if(!state->partial)pending_=d.state;
        }
        early_.clear();
    }
    // igg.doTick. `assembled` is jE (the render object exists). Returns the requests bDP sends this tick.
    TickOutput tick(double now,bool assembled){
        if(!std::isfinite(now) || now<now_)throw std::runtime_error("invalid animation state time");
        now_=now;TickOutput out;
        if(setup_)simplify();
        if(!setup_){if(countdown_>0)--countdown_;else{setupTracks();setup_=true;}}
        else if(assembled && !setupSent_){pendingSetup_=now_;setupSent_=true;}  // bEe/bEd timer + control setup with TotalTime
        if(!assembled)return out;
        if(auto c=primaryQueue_.pop(now_))start(*c);
        if(auto c=partialQueue_.pop(now_))start(*c);
        out.controlSetupTime=pendingSetup_;pendingSetup_.reset();
        if(pendingBlend_){if(pendingBlend_->startTime<now_)pendingBlend_->startTime=now_+0.01;out.blend=pendingBlend_;pendingBlend_.reset();}
        std::array<size_t,4> order{0,1,2,3};std::stable_sort(order.begin(),order.end(),[&](size_t a,size_t b){return trackSequence_[a]<trackSequence_[b];});
        for(const auto i:order)if(pendingTracks_[i]){out.tracks.push_back(*pendingTracks_[i]);pendingTracks_[i].reset();}
        return out;
    }
    bool isSetup()const{return setup_;}
    int32_t primaryState()const{return primary_?primary_->id:-1;}
    int32_t partialState()const{return partialState_?partialState_->id:-1;}
    int32_t fallbackState()const{return fallback_;}
    const std::vector<std::string>& log()const{return log_;}
    // Applies one tick's output to the engine-side mixer in send order (blend event first, as bDP).
    static void apply(const TickOutput& out,ActorTrackMixer& mixer){
        if(out.controlSetupTime)mixer.setTime(std::max(mixer.time(),*out.controlSetupTime));
        if(out.blend)mixer.apply(*out.blend);
        for(const auto& r:out.tracks)if(mixer.apply(r)!=0)throw std::runtime_error("track request rejected");
    }
};
}
