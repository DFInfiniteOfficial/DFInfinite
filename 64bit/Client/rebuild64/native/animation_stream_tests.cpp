#include "animation_stream.hpp"
#include "animation_stream_render.hpp"
#include <iostream>
#include <stdexcept>
#include <fstream>
using namespace df64::phys;
int main(int argc,char** argv){int checks=0;const auto check=[&](bool ok,const char* name){++checks;if(!ok)throw std::runtime_error(name);};
 AnimationStream s;s.insert({100,fixOf({0,0,0}),{0,0,0,1},false,false});s.insert({101,fixOf({1,0,0}),{0,0,0,1},false,false});
 check(s.at(102).position==fixOf({2,0,0}),"linear missing frame");check(s.render(102,0.5f).position==fixOf({1.5f,0,0}),"render previous/current midpoint");
 s.insert({103,fixOf({4.5f,0,0}),{0,0,0,1},false,false});check(s.at(102).position==fixOf({2.75f,0,0}),"late sample repairs gap");check(s.at(104).position==fixOf({5.5f,0,0}),"one metre prediction cap");
 s.insert({105,fixOf({6,0,0}),{0,0,0,1},true,false});check(s.at(108).position==fixOf({6,0,0}),"stopped samples hold");
 AnimationStream q;q.seed(10,fixOf({-3,0,0}),{0,0,0,1});q.insert({11,fixOf({-1,0,0}),qyaw(3.14159265f),false,false});check(q.render(11,0.5f).position==fixOf({-2,0,0}),"signed fixed interpolation");const auto rotation=q.render(11,0.5f).rotation;check(std::fabs(rotation[1]*rotation[1]-0.5f)<0.0001f,"quaternion spherical interpolation");
 const auto before=q.at(20000);check(before.position==q.at(30000).position,"large counter jump is bounded");q.insert({1,fixOf({99,0,0}),{0,0,0,1},false,false});check(q.at(30000).position==before.position,"old sample ignored");
 q.clear();check(q.empty(),"deletion clears keys");
 check(!q.renderReady(0),"empty buffer cannot render");
 q.seed(100,fixOf({2,0,0}),{0,0,0,1});check(!q.renderReady(99),"future-only buffer must not clamp render to front");
 check(q.renderReady(100),"front step may render");check(q.renderReady(102),"render gate extends prediction");
 check(q.at(102).predicted,"gate produces predicted key through original lookup path");
 q.maxFrames=3;q.insert({110,fixOf({5,0,0}),{0,0,0,1},false,false});check(!q.renderReady(100),"trimmed buffer keeps old render pose until timeline catches up");
 check(q.renderReady(110),"caught-up timeline resumes render");
 StreamAcceleration law{10,20,10,0};
 check(law.raw(1,-1,0)==20,"reverse brake toward positive target");
 check(law.raw(1,0,2)==10,"accelerate toward faster positive target");
 check(law.raw(10,3,2)==10,"positive stopping-distance accelerate branch");
 check(law.raw(0,3,2)==-10,"positive stopping-distance brake branch");
 check(law.raw(1,1,-2)==-20,"reverse brake toward negative target");
 check(law.raw(1,-3,-2)==10,"negative target slower than velocity");
 check(law.raw(0,-1,-2)==-10,"negative target stopping-distance accelerate branch");
 check(law.raw(10,-1,-2)==10,"negative target stopping-distance brake branch");
 check(law.raw(-1,1,0)==-20,"negative error mirrors signs");
 check(law.solve(.1f,.01f,1,0)==-10,"positive overshoot guard");
 check(law.solve(.1f,-.01f,-1,0)==10,"negative overshoot guard");
 check(law.solve(.1f,1,0,0)==law.raw(1,0,0),"non-overshoot retains acceleration");
 StreamAcceleration gainLaw;check(gainLaw.raw(1,0,0)==60,"original longitudinal gain");
 StreamRender state;state.seed({});state.target=fixOf({1,0,0});const auto first=state.accelerate(.1f);
 check(first==fixOf({.3f,0,0})&&std::fabs(state.velocity[0]-6)<.00001f,"stationary target integrates position and velocity");
 state.seed({});state.targetVelocity={1,2,3};state.accelerate(.1f);check(state.displayed==fixOf({.1f,.2f,.3f}),"zero position error adopts target velocity and advances");
 state.seed({});state.target=fixOf({1,0,0});state.velocity={-2,4,0};state.accelerate(.1f);check(state.velocity[1]==0&&state.velocity[0]>0,"stopped target projects velocity to nonnegative error axis");
 StreamRender low,clamped;low.seed({});clamped.seed({});low.target=clamped.target=fixOf({1,0,0});check(low.accelerate(.00001f)==clamped.accelerate(.001f),"minimum dt clamp");
 low.seed({});clamped.seed({});low.target=clamped.target=fixOf({1,0,0});check(low.accelerate(2)==clamped.accelerate(1),"maximum dt clamp");
 for(const auto& v:std::vector<V3>{{1,0,0},{0,1,0},{0,0,1},{1,2,3},{0,1,2},{1,0,2}}){const auto perpendicular=streamPerpendicular(v);check(std::fabs(dot(v,perpendicular))<1e-6f&&length(perpendicular)>0,"original perpendicular branch");}
 for(const auto& v:std::vector<V3>{{2,0,0},{0,2,0},{.001f,2,0},{0,0,2}}){state.seed({});state.target=fixOf({.1f,.2f,.3f});state.targetVelocity=v;state.accelerate(.02f);check(std::isfinite(length(state.velocity))&&fixLength(state.displayed)>0,"moving target and vertical fallback remain finite");}
 AnimationStream real;real.seed(0,{},Q4{0,0,0,1});real.insert({1,fixOf({1,0,0}),{0,0,0,1},false,false});state.seed({});
 check(state.sample(real,1,.5f,.01f,.04f,4).position==fixOf({.5f,0,0}),"two real samples bypass acceleration");
 check(state.velocity==V3{},"real sample preserves velocity state");
 const auto predicted=state.sample(real,2,.5f,.01f,.04f,4);check(predicted.position[0]<fixOf({1.5f,0,0})[0]&&predicted.position[0]>fixOf({.5f,0,0})[0],"prediction uses original acceleration rather than immediate interpolation");
 check(state.targetVelocity==V3{25,0,0},"predicted target velocity uses adjacent samples and step length");
 state.seed({});state.velocity={1,2,3};state.targetVelocity={4,5,6};real.insert({2,fixOf({10,0,0}),{0,0,0,1},false,false});
 check(state.sample(real,2,1,.01f,.04f,4).position==fixOf({10,0,0}),"teleport snaps displayed and target positions");
 check(state.target==state.displayed&&state.velocity==V3{1,2,3}&&state.targetVelocity==V3{4,5,6},"teleport leaves velocities unchanged");
 state.seed({});real.clear();real.seed(0,fixOf({1,0,0}),{0,0,0,1});real.insert({1,fixOf({2,0,0}),{0,0,0,1},false,false});
 check(state.sample(real,2,1,0,.04f,4).position==fixOf({3,0,0}),"nonpositive frame dt bypasses prediction integration");
 std::cout<<checks<<" stream buffer checks passed\n";
 if(argc>1){std::ifstream vectors(argv[1],std::ios::binary);if(!vectors)throw std::runtime_error("missing original scalar vectors");int count=0;float maxError=0;
  while(vectors.peek()!=std::char_traits<char>::eof()){
   float inputs[8]{},expected=0;uint32_t guarded=0;vectors.read(reinterpret_cast<char*>(inputs),sizeof inputs);vectors.read(reinterpret_cast<char*>(&guarded),sizeof guarded);vectors.read(reinterpret_cast<char*>(&expected),sizeof expected);
   if(!vectors||guarded>1)throw std::runtime_error("invalid original scalar vector");
   const StreamAcceleration parameters{inputs[0],inputs[1],inputs[2],inputs[3]};const float actual=guarded?parameters.solve(inputs[4],inputs[5],inputs[6],inputs[7]):parameters.raw(inputs[5],inputs[6],inputs[7]);const float error=std::fabs(actual-expected);maxError=std::max(maxError,error);
   check(std::isfinite(actual)&&error<=std::max(1e-5f,std::fabs(expected)*2e-6f),"x64 scalar matches actual original x86 execution");++count;
  }
  check(count==10290,"complete original scalar branch grid");std::cout<<count<<" x64/original x86 scalar comparisons passed; max absolute error "<<maxError<<"\n";
 }
 return 0;}
