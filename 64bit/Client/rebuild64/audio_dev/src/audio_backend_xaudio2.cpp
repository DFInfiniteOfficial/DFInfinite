#include "audio_backend.hpp"
#include <windows.h>
#include <xaudio2.h>
#include <mmdeviceapi.h>
#include <wrl/client.h>
#include <algorithm>
#include <atomic>
#include <chrono>
#include <cmath>
#include <condition_variable>
#include <deque>
#include <map>
#include <mutex>
#include <set>
#include <stdexcept>
#include <thread>
namespace df64::audio {
namespace {
// The failing HRESULT travels with the error so a device loss (XAUDIO2_E_DEVICE_INVALIDATED) can be told apart.
struct HResultError:std::runtime_error {HRESULT hr;HResultError(const std::string& what,HRESULT code):std::runtime_error(what),hr(code){}};
void check(HRESULT hr,const char* operation){if(FAILED(hr))throw HResultError(std::string(operation)+" HRESULT="+std::to_string(static_cast<uint32_t>(hr)),hr);}
// audit3 L3-12: XAudio2 reports a lost device (unplug, Bluetooth drop, driver reset) only through OnCriticalError; the
// engine is dead afterwards. Called on the XAudio2 thread: only flags it for the next update().
struct EngineCallback final:IXAudio2EngineCallback {
    std::atomic<bool> critical{false};std::atomic<long> error{0};
    STDMETHOD_(void,OnProcessingPassStart)()override{}
    STDMETHOD_(void,OnProcessingPassEnd)()override{}
    STDMETHOD_(void,OnCriticalError)(HRESULT hr)override{error=hr;critical=true;}
};
// A default render device switch is not an XAudio2 error (the mastering voice keeps playing on the old device), so the
// MMDevice notifications flag it too. Called on a system thread; owned by the backend, unregistered before it dies.
struct DeviceNotifications final:IMMNotificationClient {
    std::atomic<bool> defaultChanged{false};
    STDMETHOD(QueryInterface)(REFIID riid,void** out)override{
        if(!out)return E_POINTER;
        if(riid==__uuidof(IUnknown)||riid==__uuidof(IMMNotificationClient)){*out=static_cast<IMMNotificationClient*>(this);return S_OK;}
        *out=nullptr;return E_NOINTERFACE;}
    STDMETHOD_(ULONG,AddRef)()override{return 1;}
    STDMETHOD_(ULONG,Release)()override{return 1;}
    STDMETHOD(OnDeviceStateChanged)(LPCWSTR,DWORD)override{return S_OK;}
    STDMETHOD(OnDeviceAdded)(LPCWSTR)override{return S_OK;}
    STDMETHOD(OnDeviceRemoved)(LPCWSTR)override{return S_OK;}
    STDMETHOD(OnDefaultDeviceChanged)(EDataFlow flow,ERole role,LPCWSTR)override{if(flow==eRender&&role==eConsole)defaultChanged=true;return S_OK;}
    STDMETHOD(OnPropertyValueChanged)(LPCWSTR,const PROPERTYKEY)override{return S_OK;}
};
struct Voice {
    IXAudio2SourceVoice* voice=nullptr;
    uint64_t revision=0;uint32_t channels=0;Group group=Group::Sample2D;
    std::shared_ptr<const Sample> sample;
    std::unique_ptr<VorbisStream> decoder;
    std::deque<std::vector<float>> buffers; // pointers remain valid until XAudio consumes each buffer
    ~Voice(){if(voice)voice->DestroyVoice();} // synchronizes callbacks/reads before PCM is freed
};
class XAudioBackend final:public Backend {
    Microsoft::WRL::ComPtr<IXAudio2> engine_;
    IXAudio2MasteringVoice* master_=nullptr;IXAudio2SubmixVoice* group2D_=nullptr;IXAudio2SubmixVoice* group3D_=nullptr;
    std::mutex mutex_;std::condition_variable wake_;bool stop_=false;std::thread worker_;
    std::map<uint64_t,std::unique_ptr<Voice>> voices_;
    std::map<uint64_t,uint64_t> failed_;
    std::vector<std::string> errors_;
    bool comOwned_=false;
    // audit3 L3-12 recovery: engine + mastering + submixes are re-created on a critical error, a default-device change or
    // a device-invalidated failure; voices are re-created from the next frames (streams from their source and offset).
    // A failed re-creation backs off 0.5 s, 1 s, 2 s ... 30 s.
    using Clock=std::chrono::steady_clock;
    EngineCallback callback_;DeviceNotifications notifications_;Microsoft::WRL::ComPtr<IMMDeviceEnumerator> enumerator_;
    bool rebuildPending_=false,retryReported_=false;std::string rebuildReason_;Clock::time_point nextAttempt_{};
    std::chrono::milliseconds backoff_{500};uint64_t recoveries_=0;unsigned failReopens_=0;
    static constexpr std::chrono::milliseconds kFirstBackoff{500},kMaxBackoff{30000};
    void openEngine(){
        if(failReopens_){--failReopens_;throw std::runtime_error("simulated audio device unavailable");}   // simulateDeviceLoss only
        check(XAudio2Create(engine_.GetAddressOf(),0,XAUDIO2_DEFAULT_PROCESSOR),"XAudio2Create");
        check(engine_->RegisterForCallbacks(&callback_),"engine callbacks");
        check(engine_->CreateMasteringVoice(&master_,2,48000),"master voice");
        check(engine_->CreateSubmixVoice(&group2D_,2,48000),"2D LYDER");check(engine_->CreateSubmixVoice(&group3D_,2,48000),"3D LYDER");
    }
    void closeEngine(){
        voices_.clear();if(group3D_){group3D_->DestroyVoice();group3D_=nullptr;}if(group2D_){group2D_->DestroyVoice();group2D_=nullptr;}if(master_){master_->DestroyVoice();master_=nullptr;}
        if(engine_){engine_->UnregisterForCallbacks(&callback_);engine_->StopEngine();engine_.Reset();}
    }
    void lose(const std::string& why){if(!rebuildPending_){rebuildPending_=true;rebuildReason_=why;nextAttempt_=Clock::now();}}
    // Caller holds mutex_. Returns true when the engine is usable for this update.
    bool recover(){
        if(callback_.critical.exchange(false))lose("XAudio2 critical error HRESULT="+std::to_string(static_cast<uint32_t>(callback_.error.load())));
        if(notifications_.defaultChanged.exchange(false))lose("default audio device changed");
        if(!rebuildPending_)return engine_!=nullptr;
        const auto now=Clock::now();if(now<nextAttempt_)return false;
        closeEngine();failed_.clear();
        try{openEngine();}
        catch(const std::exception& e){closeEngine();
            if(!retryReported_){retryReported_=true;errors_.push_back("audio device unavailable ("+rebuildReason_+"), retrying: "+e.what());}
            nextAttempt_=now+backoff_;backoff_=std::min(backoff_*2,kMaxBackoff);return false;}
        rebuildPending_=false;retryReported_=false;backoff_=kFirstBackoff;++recoveries_;
        errors_.push_back("audio output re-created ("+rebuildReason_+")");return true;
    }
    IXAudio2Voice* destination(Group g){return g==Group::Sample2D?static_cast<IXAudio2Voice*>(group2D_):g==Group::Sample3D?static_cast<IXAudio2Voice*>(group3D_):static_cast<IXAudio2Voice*>(master_);}
    static void refill(Voice& v){
        XAUDIO2_VOICE_STATE state{};v.voice->GetState(&state,XAUDIO2_VOICE_NOSAMPLESPLAYED);
        while(v.buffers.size()>state.BuffersQueued)v.buffers.pop_front();
        // Three 4096-frame buffers, not whole-track decode. Poll worker runs every 10ms.
        while(v.buffers.size()<3){
            std::vector<float> pcm(size_t(4096)*v.channels);size_t count=0;
            while(count<4096){size_t got=v.decoder->read(pcm.data()+count*v.channels,4096-count);
                if(!got){v.decoder->seek(0);got=v.decoder->read(pcm.data()+count*v.channels,4096-count);if(!got)throw std::runtime_error("empty Vorbis stream");}
                count+=got;
            }
            v.buffers.push_back(std::move(pcm));const auto& data=v.buffers.back();XAUDIO2_BUFFER buffer{};
            buffer.AudioBytes=static_cast<UINT32>(data.size()*sizeof(float));buffer.pAudioData=reinterpret_cast<const BYTE*>(data.data());
            check(v.voice->SubmitSourceBuffer(&buffer),"stream submit");
        }
    }
    std::unique_ptr<Voice> create(const VoiceFrame& frame){
        auto value=std::make_unique<Voice>();value->revision=frame.revision;value->group=frame.group;value->sample=frame.sample;
        uint32_t rate=0;
        if(frame.group==Group::Stream){value->decoder=std::make_unique<VorbisStream>(frame.stream);value->channels=value->decoder->channels();rate=value->decoder->rate();
            const auto offset=static_cast<uint32_t>(std::fmod(frame.offsetSeconds*rate,value->decoder->frames()));value->decoder->seek(offset);
        }else{if(!frame.sample||!frame.sample->frames())throw std::runtime_error("voice has no sample");value->channels=frame.sample->channels;rate=frame.sample->rate;}
        WAVEFORMATEX format{};format.wFormatTag=WAVE_FORMAT_IEEE_FLOAT;format.nChannels=static_cast<WORD>(value->channels);format.nSamplesPerSec=rate;
        format.wBitsPerSample=32;format.nBlockAlign=static_cast<WORD>(value->channels*sizeof(float));format.nAvgBytesPerSec=rate*format.nBlockAlign;
        XAUDIO2_SEND_DESCRIPTOR send{0,destination(frame.group)};XAUDIO2_VOICE_SENDS sends{1,&send};
        check(engine_->CreateSourceVoice(&value->voice,&format,0,1.0f,nullptr,&sends),"create source voice");
        if(value->decoder)refill(*value);
        else{
            const auto& s=*frame.sample;const uint64_t offset=static_cast<uint64_t>(std::max(0.0,frame.offsetSeconds)*rate);
            const uint64_t at=frame.loop?offset%s.frames():std::min(offset,s.frames());
            if(at>=s.frames())return nullptr;
            XAUDIO2_BUFFER buffer{};buffer.AudioBytes=static_cast<UINT32>(s.pcm.size()*sizeof(float));buffer.pAudioData=reinterpret_cast<const BYTE*>(s.pcm.data());
            buffer.PlayBegin=static_cast<UINT32>(at);buffer.PlayLength=static_cast<UINT32>(s.frames()-at);buffer.Flags=XAUDIO2_END_OF_STREAM;
            if(frame.loop){buffer.LoopBegin=0;buffer.LoopLength=static_cast<UINT32>(s.frames());buffer.LoopCount=XAUDIO2_LOOP_INFINITE;buffer.PlayLength=0;}
            check(value->voice->SubmitSourceBuffer(&buffer),"sample submit");
        }
        return value;
    }
    void levels(Voice& value,const VoiceFrame& frame){
        check(value.voice->SetVolume(frame.gain),"voice gain");
        float matrix[4]{};
        if(frame.group==Group::Sample3D){
            constexpr double pi=3.14159265358979323846;const double a=(std::clamp(frame.pan,-1.0f,1.0f)+1.0)*pi/4.0;
            const float scale=1.0f/static_cast<float>(value.channels);
            for(uint32_t c=0;c<value.channels;++c){matrix[c]=static_cast<float>(std::cos(a))*scale;matrix[value.channels+c]=static_cast<float>(std::sin(a))*scale;}
        }else if(value.channels==1){matrix[0]=1;matrix[1]=1;}
        else{matrix[0]=1;matrix[3]=1;}
        check(value.voice->SetOutputMatrix(destination(frame.group),value.channels,2,matrix),"stereo matrix");
    }
    void worker(){
        std::unique_lock<std::mutex> lock(mutex_);
        while(!stop_){
            for(auto i=voices_.begin();i!=voices_.end();){
                try{if(i->second->decoder)refill(*i->second);++i;}
                catch(const std::exception& e){errors_.push_back("stream "+std::to_string(i->first)+": "+e.what());failed_[i->first]=i->second->revision;i=voices_.erase(i);}
            }
            wake_.wait_for(lock,std::chrono::milliseconds(10),[this]{return stop_;});
        }
    }
    void release(){
        if(enumerator_){enumerator_->UnregisterEndpointNotificationCallback(&notifications_);enumerator_.Reset();}
        closeEngine();if(comOwned_){CoUninitialize();comOwned_=false;}}
public:
    XAudioBackend(){
        try{const HRESULT com=CoInitializeEx(nullptr,COINIT_MULTITHREADED);comOwned_=SUCCEEDED(com);if(com!=RPC_E_CHANGED_MODE)check(com,"CoInitializeEx");
            openEngine();
            // Default-device notifications are best effort: without them a critical error still triggers recovery.
            if(SUCCEEDED(CoCreateInstance(__uuidof(MMDeviceEnumerator),nullptr,CLSCTX_ALL,IID_PPV_ARGS(enumerator_.GetAddressOf())))){
                if(FAILED(enumerator_->RegisterEndpointNotificationCallback(&notifications_)))enumerator_.Reset();}
            worker_=std::thread([this]{worker();});
        }catch(...){release();throw;}
    }
    ~XAudioBackend()override{{std::lock_guard<std::mutex> lock(mutex_);stop_=true;}wake_.notify_all();if(worker_.joinable())worker_.join();release();}
    void update(const std::vector<VoiceFrame>& frames,float volume2D,float volume3D)override{
        std::lock_guard<std::mutex> lock(mutex_);
        if(!recover())return;   // audit3 L3-12: engine lost and not (yet) re-created: frames wait, nothing throws
        try{check(group2D_->SetVolume(volume2D),"2D group volume");check(group3D_->SetVolume(volume3D),"3D group volume");}
        catch(const std::exception& e){lose(std::string("engine call failed: ")+e.what());return;}
        std::set<uint64_t> present;for(const auto& frame:frames)present.insert(frame.id);
        for(auto i=voices_.begin();i!=voices_.end();)if(!present.count(i->first))i=voices_.erase(i);else ++i;
        for(auto i=failed_.begin();i!=failed_.end();)if(!present.count(i->first))i=failed_.erase(i);else ++i;
        for(const auto& frame:frames){
            const auto failed=failed_.find(frame.id);if(failed!=failed_.end()&&failed->second==frame.revision)continue;
            try{
            auto found=voices_.find(frame.id);if(found!=voices_.end()&&found->second->revision!=frame.revision){voices_.erase(found);found=voices_.end();}
            bool fresh=false;
            if(found==voices_.end()){auto value=create(frame);if(!value)continue;found=voices_.emplace(frame.id,std::move(value)).first;fresh=true;}
            levels(*found->second,frame);if(fresh)check(found->second->voice->Start(),"voice start");
            }catch(const HResultError& e){
                // A dead device fails every voice: re-create the engine instead of marking the sounds failed.
                if(e.hr==XAUDIO2_E_DEVICE_INVALIDATED){lose(std::string("device invalidated: ")+e.what());return;}
                failed_[frame.id]=frame.revision;voices_.erase(frame.id);errors_.push_back("voice "+std::to_string(frame.id)+": "+e.what());
            }catch(const std::exception& e){failed_[frame.id]=frame.revision;voices_.erase(frame.id);errors_.push_back("voice "+std::to_string(frame.id)+": "+e.what());}
        }
    }
    std::vector<std::string> errors()override{std::lock_guard<std::mutex> lock(mutex_);auto values=std::move(errors_);errors_.clear();return values;}
    void simulateDeviceLoss(unsigned failingReopens)override{
        {std::lock_guard<std::mutex> lock(mutex_);failReopens_=failingReopens;}
        callback_.OnCriticalError(XAUDIO2_E_DEVICE_INVALIDATED);}   // exactly what XAudio2 does on a lost device
    uint64_t recoveries()override{std::lock_guard<std::mutex> lock(mutex_);return recoveries_;}
    size_t voices()override{std::lock_guard<std::mutex> lock(mutex_);return voices_.size();}
};
}
std::unique_ptr<Backend> makeXAudio2(){return std::make_unique<XAudioBackend>();}
}
