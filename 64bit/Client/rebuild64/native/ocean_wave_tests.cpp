// DF Ocean Wave Set v1 (dx11_dev/src/ocean_wave.hpp): determinism, the daily loop, amplitude bounds, the fixed-point height,
// the server-line parser (middleware/ocean_state.hpp) and a reference vector table (printed) that the Java port
// (Source/server_host/src/dfhost/OceanWaves.java, `java OceanWavesVectors`) and the C# port print identically.
#include "ocean_wave.hpp"
#include "middleware/ocean_state.hpp"
#include <cmath>
#include <cstdio>
#include <iostream>
#include <stdexcept>
using namespace df64::ocean;
int run(){
    int checks=0;auto check=[&](bool v,const char* m){++checks;if(!v)throw std::runtime_error(m);};
    const auto a=makeWaveSet(12345,1.0f),b=makeWaveSet(12345,1.0f),c=makeWaveSet(12346,1.0f);
    check(a.valid&&std::memcmp(&a.c,&b.c,sizeof a.c)==0,"same seed = same wave set");
    check(std::memcmp(&a.c,&c.c,sizeof a.c)!=0,"another seed = another wave set");
    float ampSum=a.amplitudeSum();check(ampSum>1.0f&&ampSum<4.0f,"amplitude sum in the designed band (scale 1)");
    for(const auto& w:a.c){check(w.amp>0&&w.k>0&&w.omega>0&&std::fabs(w.dx*w.dx+w.dz*w.dz-1)<1e-5f,"component sane");
        const double n=w.omegaD*kDaySeconds/kTwoPi;check(std::fabs(n-std::floor(n+0.5))<1e-6&&std::fabs(w.omegaD-w.omega)<1e-5,"omega is a multiple of 2pi/day");}
    float steep=0;for(const auto& w:a.c)steep+=w.k*w.chop;check(steep<1.0f,"no looping crests (sum k*chop < 1)");
    // daily loop: the same height at t and t + 86400 (phases reduced in double)
    for(int i=0;i<20;++i){const float x=1000.f+37.f*i,z=-200.f+91.f*i;const double t=1234.5+i*777.0;
        const float h0=heightAt(a,t,x,z),h1=heightAt(a,t+kDaySeconds,x,z);check(std::fabs(h0-h1)<1e-4f,"height loops once per day");
        check(std::fabs(h0)<=ampSum+1e-3f,"height within the amplitude sum");}
    // fixed point: the displaced point found maps back onto the column (error < 1 cm)
    {const auto ph=phasesAt(a,4321.0);const float x=5000.f,z=7000.f;float px=x,pz=z;Sample d;for(int it=0;it<3;++it){d=displace(a,ph,px,pz);px=x-d.x;pz=z-d.z;}
        d=displace(a,ph,px,pz);check(std::fabs(px+d.x-x)<0.01f&&std::fabs(pz+d.z-z)<0.01f,"3 fixed-point iterations converge to the column");}
    // scale: heights scale linearly
    {const auto s2=makeWaveSet(12345,2.0f);const auto ph=phasesAt(a,100.0),ph2=phasesAt(s2,100.0);check(std::fabs(displace(s2,ph2,10,20).y-2*displace(a,ph,10,20).y)<1e-3f,"scale 2 = twice the amplitude (the fixed-point column moves with the chop)");}
    // wave time
    check(std::fabs(waveTime(86400000LL*3+1500)-1.5)<1e-9,"wave time = seconds of the UTC day");
    check(std::fabs(waveTime(-500)-86399.5)<1e-9,"negative millis wrap");
    // state + server line
    const auto line=applyServerLine("[ocean] mode=modern seed=777 scale=1.25 utc="+std::to_string(utcNowMs()+5000));
    check(modern()&&waves()&&waves()->seed==777&&std::fabs(waves()->scale-1.25f)<1e-6f,"server line sets modern + wave set: "+line==""?"":"server line parsed");
    check(std::llabs(state().clockOffsetMs.load()-5000)<1500,"server clock offset taken from the line");
    float h=0;check(heightNow(100,100,h)&&std::isfinite(h),"heightNow works when modern");
    check(surfaceFor(kSeaLevel,100,100)!=kSeaLevel||h==0,"sea surface gets the wave");
    check(surfaceFor(300.f,100,100)==300.f,"a lake keeps its flat level");
    // [storm swells] sea-state ramp: smoothstep between 1/256 quanta, ends exact, the line's set follows it, storm percent
    check(rampQuantum(256,768,1000,46000,0)==256&&rampQuantum(256,768,1000,46000,1000)==256&&rampQuantum(256,768,1000,46000,46000)==768&&rampQuantum(256,768,1000,46000,99999)==768,"ramp ends exact");
    check(rampQuantum(256,768,1000,46000,23500)==512&&rampQuantum(768,256,1000,46000,23500)==512,"ramp midpoint (smoothstep 0.5)");
    {int prev=256;bool mono=true;for(long long t=0;t<=47000;t+=250){const int q=rampQuantum(256,768,1000,46000,t);if(q<prev)mono=false;prev=q;}check(mono,"ramp monotonic");}
    check(rampQuantum(384,384,0,0,5)==384&&rampQuantum(100,200,50,50,10)==200,"no ramp / empty ramp = q1");
    {const long long u=utcNowMs();const std::string ln="[ocean] mode=modern seed=777 scale=1.500 utc="+std::to_string(u)+" ramp="+std::to_string(u-600000)+","+std::to_string(u-1000)+",384,768 storm=0,100";
        applyServerLine(ln);check(modern()&&waves()&&waves()->scale==3.0f&&std::fabs(stormNow()-1.f)<1e-6f,"a finished ramp: scale 768/256 = 3, storm 1");
        const auto s3=makeWaveSet(777,3.0f);check(std::memcmp(&waves()->c,&s3.c,sizeof s3.c)==0,"ramped set = makeWaveSet(seed, q/256)");
        applyServerLine("[ocean] mode=modern seed=777 scale=1.500 utc="+std::to_string(u)+" ramp="+std::to_string(u+3600000)+","+std::to_string(u+3700000)+",384,768 storm=0,100");
        check(waves()->scale==1.5f&&stormNow()==0.f,"a future ramp: still q0 / i0");
        applyServerLine("[ocean] mode=modern seed=777 scale=1.250 utc="+std::to_string(u));check(waves()->scale==1.25f&&stormNow()==0.f,"a line without ramp: constant scale, no storm (old servers)");}
    std::printf("REF ramp %d %d %d %d\n",rampQuantum(256,768,1761650000000LL,1761650045000LL,1761650011111LL),rampQuantum(256,768,1761650000000LL,1761650045000LL,1761650022500LL),rampQuantum(768,300,1761650000000LL,1761650045000LL,1761650033333LL),rampQuantum(0,100,1761650000000LL,1761650045000LL,1761650001000LL));
    applyServerLine("mode=normal");check(!modern()&&!heightNow(1,1,h),"normal line switches back");
    // reference vectors (compare with the Java / C# ports)
    std::printf("REF seed=12345 scale=1\n");
    const int64_t refUtc[3]={1761609600000LL,1761650000123LL,1761695999999LL};const float pts[5][2]={{0,0},{1000,-500},{-2500.5f,12000.25f},{123.4f,567.8f},{9999,9999}};
    for(const auto u:refUtc){const auto ph=phasesAt(a,waveTime(u));for(const auto& p:pts){std::printf("REF %lld %.3f %.3f %.5f\n",static_cast<long long>(u),p[0],p[1],heightAt(a,ph,p[0],p[1]));}}
    std::printf("REF comp0 k=%.7f omega=%.7f amp=%.6f phase=%.6f dx=%.6f dz=%.6f\n",a.c[0].k,a.c[0].omega,a.c[0].amp,a.c[0].phase,a.c[0].dx,a.c[0].dz);
    std::cout<<checks<<" ocean wave checks passed\n";return 0;
}
int main(){try{return run();}catch(const std::exception& e){std::cerr<<"FAIL ocean wave: "<<e.what()<<std::endl;return 1;}}
