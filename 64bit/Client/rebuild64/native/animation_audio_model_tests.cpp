#include "animation_audio_model.hpp"
#include <iostream>
#include <limits>
using namespace df64::animation_audio;
int main()try{
    int checks=0;const auto check=[&](bool value,const char* why){++checks;if(!value)throw std::runtime_error(why);};
    check(crosses(.1f,.3f,.2f),"forward threshold crossed");check(!crosses(.2f,.3f,.2f),"old threshold endpoint excluded");
    check(crosses(.1f,.2f,.2f),"current threshold endpoint included");check(!crosses(.1f,.2f,-1),"negative threshold disabled");
    check(crosses(.8f,.1f,.9f)&&crosses(.8f,.1f,.05f),"both wrap segments trigger");check(!crosses(.8f,.1f,.5f),"uncrossed wrap middle");
    check(crosses(.2f,.2f,.9f)&&crosses(.2f,.2f,.2f),"equal phase keeps original wrap/equality behavior");
    int draws=0;uint32_t randomValue=0;Random15 random=[&]{++draws;return randomValue;};
    Rule rule;rule.sets={"walk"};rule.thresholds={.25f,.75f,-1,-1};rule.type=7;
    Phase phase;phase.add(rule);check(phase.sample("walk",.2f,100,true,random)==-1&&draws==0,"new animation set primes history without random draw");
    check(phase.sample("walk",.3f,100,true,random)==7&&draws==1,"original probability draw/contact trigger");
    check(phase.sample("walk",.8f,175,true,random)==-1&&draws==2,"exact75ms suppressed after consuming probability draw");
    check(phase.sample("walk",.1f,176,true,random)==-1,"no crossing produces no trigger");
    check(phase.sample("walk",.3f,176,true,random)==7,"strictly76ms permits next contact");
    check(phase.sample("WALK",.8f,300,true,random)==-1,"set matching remains case sensitive");
    check(phase.sample("walk",.8f,301,true,random)==-1,"returning set requires fresh history");
    check(phase.sample("walk",.3f,302,true,random)==7,"wrapped contact after set return");
    Phase first;Rule disabled=rule;disabled.thresholds={-1,-1,-1,-1};first.add(disabled);first.add(rule);first.sample("walk",0,500,true,random);
    const auto before=draws;check(first.sample("walk",.5f,501,true,random)==-1&&draws==before,"later matching rule cannot replace first disabled rule");
    Phase probability;rule.probability=50;probability.add(rule);probability.sample("walk",0,1000,true,random);randomValue=50;
    check(probability.sample("walk",.3f,1000,true,random)==-1,"probability threshold strict");randomValue=149;
    check(probability.sample("walk",.8f,1001,true,random)==7,"CRT draw reduced modulo100 before probability test");
    Phase negative;rule.type=-2;rule.probability=100;negative.add(rule);negative.sample("walk",0,2000,true,random);
    check(negative.sample("walk",.3f,2000,true,random)==-2,"negative original group type returned without debounce rewrite");
    Phase empty;empty.add(rule);const auto emptyBefore=draws;
    check(empty.sample("walk",.5f,0,false,random)==0&&draws==emptyBefore,"no audio buckets returns original zero without random");
    check(empty.sample("walk",.5f,0,true,random)==-1,"no-bucket path does not update remembered animation");
    Phase wrap;rule.type=8;wrap.add(rule);wrap.sample("walk",0,0xffffff00u,true,random);
    check(wrap.sample("walk",.3f,0xffffff00u,true,random)==-1,"signed clock delta suppresses backwards epoch");
    check(wrap.sample("walk",.8f,100,true,random)==8,"forward signed delta permits contact");
    Choice choice;const auto choiceBefore=draws;check(!choice.next(0,random)&&choice.next(1,random)==0u&&draws==choiceBefore,"zero/single sound buckets consume no RNG");
    randomValue=0;check(choice.next(3,random)==1u&&choice.next(3,random)==2u&&choice.next(3,random)==0u,"original no-repeat selection starts from previous index zero");
    uint32_t last=0;for(uint32_t i=0;i<100;++i){randomValue=i;const auto selected=*choice.next(5,random);check(selected!=last&&selected<5,"multi-sound selection never immediately repeats");last=selected;}
    std::vector<Track> tracks{{"low",1,4,1,0,true,true},{"high",2,4,1,1,true,true}};
    auto selected=playing(.35f,tracks);check(selected&&selected->name=="low"&&selected->phase==.25f,"low blend boundary selects original normalized low track");
    check(!playing(.5,tracks),"ambiguous blend emits no animation contact");selected=playing(.65f,tracks);check(selected&&selected->name=="high"&&selected->phase==.5f,"high blend boundary selects high priority");
    tracks[1].weight=.65f;check(!playing(1,tracks),"exact track weight boundary excluded");tracks[1].weight=1;tracks[1].enabled=false;check(!playing(1,tracks),"disabled track ignored");
    check(!playing(std::numeric_limits<double>::quiet_NaN(),tracks),"unordered blend yields no playing set");
    std::cout<<checks<<" original animation-audio phase/selection checks passed; not yet game-routed\n";return 0;
}catch(const std::exception& e){std::cerr<<e.what()<<'\n';return 1;}
