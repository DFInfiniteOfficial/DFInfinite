#include "audio_decode.hpp"
#include "asset_io.hpp"
#include <algorithm>
#include <cmath>
#include <cstdio>
#include <cstring>
#include <limits>
#include <stdexcept>
#define STB_VORBIS_HEADER_ONLY
#include "stb_vorbis.c"
namespace df64::audio {
namespace {
constexpr size_t maxSamples=128u*1024u*1024u; // 512 MiB decoded sample ceiling
uint16_t u16(const Bytes& b,size_t p){if(p>b.size()||b.size()-p<2)throw std::runtime_error("truncated WAV");return static_cast<uint16_t>(b[p]|b[p+1]<<8);}
uint32_t u32(const Bytes& b,size_t p){if(p>b.size()||b.size()-p<4)throw std::runtime_error("truncated WAV");return b[p]|uint32_t(b[p+1])<<8|uint32_t(b[p+2])<<16|uint32_t(b[p+3])<<24;}
bool tag(const Bytes& b,size_t p,const char* t){return p<=b.size()&&b.size()-p>=4&&std::memcmp(b.data()+p,t,4)==0;}
void format(uint32_t rate,uint32_t channels){if(rate<1000||rate>192000||channels<1||channels>2)throw std::runtime_error("unsupported audio sample rate/channel count");}
std::shared_ptr<const Sample> wav(const Bytes& b){
    if(!tag(b,0,"RIFF")||!tag(b,8,"WAVE"))throw std::runtime_error("not a RIFF WAVE file");
    const uint64_t end64=uint64_t(u32(b,4))+8;if(end64>b.size()||end64<12)throw std::runtime_error("invalid RIFF size");
    const auto end=static_cast<size_t>(end64);size_t fmt=0,fmtBytes=0,data=0,dataBytes=0;
    for(size_t p=12;p<end;){
        if(end-p<8)throw std::runtime_error("truncated WAV chunk");
        const auto n=u32(b,p+4);const size_t begin=p+8;if(n>end-begin)throw std::runtime_error("invalid WAV chunk size");
        if(tag(b,p,"fmt ")){fmt=begin;fmtBytes=n;}if(tag(b,p,"data")){data=begin;dataBytes=n;}
        p=begin+n;if(n&1){if(p==end)break;++p;}
    }
    if(!fmt||fmtBytes<16||!data||!dataBytes)throw std::runtime_error("WAV format/data missing");
    auto result=std::make_shared<Sample>();const auto encoding=u16(b,fmt);result->channels=u16(b,fmt+2);result->rate=u32(b,fmt+4);format(result->rate,result->channels);
    const auto bits=u16(b,fmt+14);const auto align=u16(b,fmt+12);
    if(encoding!=1||(bits!=8&&bits!=16&&bits!=24)||align!=result->channels*(bits/8)||dataBytes%align)throw std::runtime_error("WAV must be aligned PCM 8/16/24");
    const size_t count=dataBytes/(bits/8);if(count>maxSamples)throw std::runtime_error("decoded sample budget exceeded");result->pcm.resize(count);
    for(size_t i=0;i<count;++i){const size_t p=data+i*(bits/8);float value=0;
        if(bits==8)value=(static_cast<int>(b[p])-128)/128.0f;
        else if(bits==16){int32_t x=u16(b,p);if(x&0x8000)x-=65536;value=static_cast<float>(x)/32768.0f;}
        else{int32_t x=b[p]|int32_t(b[p+1])<<8|int32_t(b[p+2])<<16;if(x&0x800000)x-=16777216;value=static_cast<float>(x)/8388608.0f;}
        result->pcm[i]=value;
    }
    return result;
}
}
int32_t Sample::lengthMs()const{if(!rate)throw std::runtime_error("invalid sample rate");const auto ms=frames()*1000/rate;if(ms>INT32_MAX)throw std::runtime_error("audio duration overflows Java milliseconds");return static_cast<int32_t>(ms);}
struct VorbisStream::Impl {stb_vorbis* decoder=nullptr;stb_vorbis_info info{};uint32_t total=0;~Impl(){if(decoder)stb_vorbis_close(decoder);}};
VorbisStream::VorbisStream(const std::filesystem::path& path):impl_(std::make_unique<Impl>()){
    const auto safe=isolatedPath(path);if(std::filesystem::file_size(safe)>INT32_MAX)throw std::runtime_error("Vorbis file exceeds 2 GiB seek boundary");
    FILE* file=nullptr;if(_wfopen_s(&file,safe.c_str(),L"rb")||!file)throw std::runtime_error("cannot open Vorbis stream");
    int error=0;impl_->decoder=stb_vorbis_open_file(file,1,&error,nullptr); // close-on-free; open failure closes file too (stb contract)
    if(!impl_->decoder)throw std::runtime_error("Vorbis open failed: "+std::to_string(error));
    impl_->info=stb_vorbis_get_info(impl_->decoder);format(impl_->info.sample_rate,static_cast<uint32_t>(impl_->info.channels));
    impl_->total=stb_vorbis_stream_length_in_samples(impl_->decoder);if(!impl_->total)throw std::runtime_error("Vorbis length unavailable");
}
VorbisStream::~VorbisStream()=default;
uint32_t VorbisStream::rate()const{return impl_->info.sample_rate;}
uint32_t VorbisStream::channels()const{return static_cast<uint32_t>(impl_->info.channels);}
uint32_t VorbisStream::frames()const{return impl_->total;}
void VorbisStream::seek(uint32_t frame){if(!stb_vorbis_seek(impl_->decoder,frame))throw std::runtime_error("Vorbis seek failed");}
size_t VorbisStream::read(float* destination,size_t frameCount){
    if(frameCount>static_cast<size_t>(INT_MAX)/channels())throw std::runtime_error("Vorbis decode request too large");
    const auto got=stb_vorbis_get_samples_float_interleaved(impl_->decoder,static_cast<int>(channels()),destination,static_cast<int>(frameCount*channels()));
    const int error=stb_vorbis_get_error(impl_->decoder);if(error)throw std::runtime_error("Vorbis decode failed: "+std::to_string(error));return static_cast<size_t>(got);
}
std::shared_ptr<const Sample> decodeSample(const std::filesystem::path& path){
    auto extension=path.extension().wstring();std::transform(extension.begin(),extension.end(),extension.begin(),[](wchar_t c){return static_cast<wchar_t>(towlower(c));});
    if(extension==L".wav")return wav(readAsset(path));
    if(extension!=L".ogg")throw std::runtime_error("unsupported audio asset extension");
    VorbisStream stream(path);auto result=std::make_shared<Sample>();result->rate=stream.rate();result->channels=stream.channels();
    const uint64_t count=uint64_t(stream.frames())*stream.channels();if(count>maxSamples)throw std::runtime_error("decoded sample budget exceeded");
    result->pcm.resize(static_cast<size_t>(count));size_t offset=0;
    while(offset<stream.frames()){const size_t got=stream.read(result->pcm.data()+offset*result->channels,static_cast<size_t>(stream.frames())-offset);if(!got)throw std::runtime_error("Vorbis decoded short of advertised duration");offset+=got;}
    return result;
}
}
