// audit3 L3-12 offline test: the XAudio2 backend re-creates engine + mastering + submixes + voices after the device-lost
// callback (OnCriticalError, raised through simulateDeviceLoss exactly as XAudio2 raises it), backs off when the
// re-creation fails, and recovers once it succeeds. One looping silent voice (gain 0): nothing is audible.
#include "audio_backend.hpp"
#include <chrono>
#include <iostream>
#include <thread>
using namespace df64::audio;
int main(){
    std::unique_ptr<Backend> backend;
    try{backend=makeXAudio2();}catch(const std::exception& e){std::cout<<"SKIP no audio device: "<<e.what()<<"\n";return 0;}
    int failures=0;auto check=[&](bool ok,const char* what){std::cout<<(ok?"PASS ":"FAIL ")<<what<<"\n";if(!ok)++failures;};
    auto sample=std::make_shared<Sample>();sample->rate=48000;sample->channels=1;sample->pcm.assign(48000,0.0f);
    VoiceFrame f;f.id=1;f.revision=1;f.group=Group::Sample2D;f.sample=sample;f.loop=true;f.gain=0;
    const std::vector<VoiceFrame> frames{f};
    auto has=[](const std::vector<std::string>& errors,const char* text){for(const auto& e:errors)if(e.find(text)!=std::string::npos)return true;return false;};
    backend->update(frames,1,1);
    check(backend->voices()==1&&backend->recoveries()==0,"voice playing before the loss");
    backend->simulateDeviceLoss();
    backend->update(frames,1,1);
    check(backend->recoveries()==1,"engine re-created on the next update after OnCriticalError");
    check(backend->voices()==1,"the voice is re-created from the current frame");
    check(has(backend->errors(),"re-created"),"recovery is reported");
    backend->simulateDeviceLoss(2);   // the next two re-creations fail (device still gone)
    backend->update(frames,1,1);
    check(backend->voices()==0&&backend->recoveries()==1,"re-creation failed: no voices, no throw");
    check(has(backend->errors(),"retrying"),"the failure is reported once with retrying");
    backend->update(frames,1,1);backend->update(frames,1,1);
    check(backend->voices()==0,"within the back-off nothing is retried");
    std::this_thread::sleep_for(std::chrono::milliseconds(600));backend->update(frames,1,1);   // first back-off 0.5 s: 2nd failure
    check(backend->voices()==0&&backend->recoveries()==1&&backend->errors().empty(),"second failure: still down, not re-reported");
    std::this_thread::sleep_for(std::chrono::milliseconds(1100));backend->update(frames,1,1);   // back-off doubled to 1 s
    check(backend->recoveries()==2&&backend->voices()==1,"recovers after the back-off once the device is back");
    backend.reset();
    std::cout<<(failures?"FAILED ":"OK ")<<failures<<"\n";return failures?1:0;
}
