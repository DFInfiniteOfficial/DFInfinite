#include <windows.h>
#include <mmdeviceapi.h>
#include <audiopolicy.h>
#include <endpointvolume.h>
#include <wrl/client.h>
#include <iostream>
#include <cstdlib>
using Microsoft::WRL::ComPtr;
int main(int argc,char** argv){if(argc!=3)return 2;const DWORD pid=static_cast<DWORD>(std::strtoul(argv[1],nullptr,10));const int seconds=std::atoi(argv[2]);if(seconds<1||seconds>60)return 2;
 const auto status=CoInitializeEx(nullptr,COINIT_MULTITHREADED);if(FAILED(status))return 3;
 ComPtr<IMMDeviceEnumerator> devices;ComPtr<IMMDevice> device;ComPtr<IAudioSessionManager2> manager;
 if(FAILED(CoCreateInstance(__uuidof(MMDeviceEnumerator),nullptr,CLSCTX_ALL,IID_PPV_ARGS(&devices)))||FAILED(devices->GetDefaultAudioEndpoint(eRender,eConsole,&device))||FAILED(device->Activate(__uuidof(IAudioSessionManager2),CLSCTX_ALL,nullptr,reinterpret_cast<void**>(manager.GetAddressOf()))))return 4;
 float peak=0,volume=0;BOOL mute=FALSE;int observations=0;for(int sample=0;sample<seconds*50;++sample){ComPtr<IAudioSessionEnumerator> sessions;if(SUCCEEDED(manager->GetSessionEnumerator(&sessions))){int count=0;sessions->GetCount(&count);for(int i=0;i<count;++i){ComPtr<IAudioSessionControl> control;ComPtr<IAudioSessionControl2> control2;if(FAILED(sessions->GetSession(i,&control))||FAILED(control.As(&control2)))continue;DWORD owner=0;control2->GetProcessId(&owner);if(owner!=pid)continue;ComPtr<IAudioMeterInformation> meter;ComPtr<ISimpleAudioVolume> level;if(SUCCEEDED(control.As(&meter))){float current=0;meter->GetPeakValue(&current);if(current>peak)peak=current;++observations;}if(SUCCEEDED(control.As(&level))){level->GetMasterVolume(&volume);level->GetMute(&mute);}}}Sleep(20);}
 std::cout<<"{\"pid\":"<<pid<<",\"observations\":"<<observations<<",\"peak\":"<<peak<<",\"volume\":"<<volume<<",\"mute\":"<<(mute?"true":"false")<<"}\n";return observations?0:5;}
