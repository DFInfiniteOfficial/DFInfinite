#include "net_codec.hpp"
#include <algorithm>
#include <cstring>
namespace df64::net {
// ======================================================================= SHA-1
namespace {inline uint32_t rol(uint32_t v,int n){return (v<<n)|(v>>(32-n));}}
void Sha1::reset(){h_={0x67452301u,0xEFCDAB89u,0x98BADCFEu,0x10325476u,0xC3D2E1F0u};used_=0;total_=0;}
void Sha1::compress(const uint8_t* b){
    uint32_t w[80];
    for(int i=0;i<16;++i)w[i]=uint32_t(b[4*i])<<24|uint32_t(b[4*i+1])<<16|uint32_t(b[4*i+2])<<8|uint32_t(b[4*i+3]);
    for(int i=16;i<80;++i)w[i]=rol(w[i-3]^w[i-8]^w[i-14]^w[i-16],1);
    uint32_t a=h_[0],bb=h_[1],c=h_[2],d=h_[3],e=h_[4];
    for(int i=0;i<80;++i){
        uint32_t f,k;
        if(i<20){f=(bb&c)|(~bb&d);k=0x5A827999u;}else if(i<40){f=bb^c^d;k=0x6ED9EBA1u;}
        else if(i<60){f=(bb&c)|(bb&d)|(c&d);k=0x8F1BBCDCu;}else{f=bb^c^d;k=0xCA62C1D6u;}
        const uint32_t t=rol(a,5)+f+e+k+w[i];e=d;d=c;c=rol(bb,30);bb=a;a=t;
    }
    h_[0]+=a;h_[1]+=bb;h_[2]+=c;h_[3]+=d;h_[4]+=e;
}
void Sha1::update(const void* data,size_t n){
    const auto* p=static_cast<const uint8_t*>(data);total_+=n;
    while(n){const size_t k=std::min(n,size_t(64)-used_);std::memcpy(block_.data()+used_,p,k);used_+=k;p+=k;n-=k;if(used_==64){compress(block_.data());used_=0;}}
}
std::array<uint8_t,20> Sha1::final(){
    Sha1 c=*this;const uint64_t bits=c.total_*8;const uint8_t pad=0x80,zero=0;
    c.update(&pad,1);while(c.used_!=56)c.update(&zero,1);
    uint8_t len[8];for(int i=0;i<8;++i)len[i]=uint8_t(bits>>(56-8*i));c.update(len,8);
    std::array<uint8_t,20> out{};for(int i=0;i<5;++i)for(int j=0;j<4;++j)out[4*i+j]=uint8_t(c.h_[i]>>(24-8*j));
    return out;
}
std::string hexUpper(const uint8_t* p,size_t n){static const char* d="0123456789ABCDEF";std::string s;for(size_t i=0;i<n;++i){s+=d[p[i]>>4];s+=d[p[i]&15];}return s;}
std::string hexLower(const uint8_t* p,size_t n){static const char* d="0123456789abcdef";std::string s;for(size_t i=0;i<n;++i){s+=d[p[i]>>4];s+=d[p[i]&15];}return s;}
std::string secretFromPassword(const std::string& password){const auto h=Sha1::of(password.data(),password.size());return hexUpper(h.data(),h.size());}
std::array<uint8_t,20> authDigest(const uint8_t nonce[16],const std::string& secret,const std::string& name){
    Sha1 s;s.update(nonce,16);s.update(secret);s.update(nonce,16);s.update(name);s.update(nonce,16);return s.final();
}
SessionKeys deriveKeys(const uint8_t r16[16],const std::string& name,const std::string& secret,const uint8_t nonce[16],const std::array<uint8_t,20>& digest){
    SessionKeys k;
    {Sha1 s;s.update(r16,16);s.update(name);s.update(nonce,16);s.update(secret);s.update(digest.data(),20);k.recv=s.final();}
    {Sha1 s;s.update(r16,16);s.update(secret);s.update(nonce,16);s.update(name);s.update(digest.data(),20);k.send=s.final();}
    return k;
}
// ======================================================================= RC4
Rc4::Rc4(const uint8_t* key,size_t n){
    if(!n)throw std::invalid_argument("RC4 key must not be empty");
    for(int k=0;k<256;++k)s_[k]=uint8_t(k);
    uint8_t j=0;
    for(int k=0;k<256;++k){j=uint8_t(j+s_[k]+key[k%n]);std::swap(s_[k],s_[j]);}
}
void Rc4::process(uint8_t* p,size_t n){
    for(size_t k=0;k<n;++k){i_=uint8_t(i_+1);j_=uint8_t(j_+s_[i_]);std::swap(s_[i_],s_[j_]);p[k]^=s_[uint8_t(s_[i_]+s_[j_])];}
}
// ======================================================================= Rabbit
namespace {
constexpr uint32_t rabbitA[8]={0x4D34D34Du,0xD34D34D3u,0x34D34D34u,0x4D34D34Du,0xD34D34D3u,0x34D34D34u,0x4D34D34Du,0xD34D34D3u};
inline uint32_t rabbitG(uint32_t u){const uint64_t sq=uint64_t(u)*uint64_t(u);return uint32_t(sq^(sq>>32));}
}
Rabbit::Rabbit(const uint8_t* key,size_t n,bool dll):extractFirst_(dll){
    uint8_t k[16]{};
    if(dll){if(!n)throw std::invalid_argument("Rabbit key must not be empty");const size_t m=std::max<size_t>(16,n);for(size_t i=0;i<m;++i)k[i&15]^=key[i%n];}
    else{if(n!=16)throw std::invalid_argument("Rabbit key must be 16 bytes");std::memcpy(k,key,16);}
    const uint32_t k0=get32(k),k1=get32(k+4),k2=get32(k+8),k3=get32(k+12);
    x_[0]=k0;x_[2]=k1;x_[4]=k2;x_[6]=k3;
    x_[1]=(k3<<16)|(k2>>16);x_[3]=(k0<<16)|(k3>>16);x_[5]=(k1<<16)|(k0>>16);x_[7]=(k2<<16)|(k1>>16);
    c_[0]=rol(k2,16);c_[2]=rol(k3,16);c_[4]=rol(k0,16);c_[6]=rol(k1,16);
    c_[1]=(k0&0xFFFF0000u)|(k1&0xFFFFu);c_[3]=(k1&0xFFFF0000u)|(k2&0xFFFFu);c_[5]=(k2&0xFFFF0000u)|(k3&0xFFFFu);c_[7]=(k3&0xFFFF0000u)|(k0&0xFFFFu);
    carry_=0;
    for(int i=0;i<4;++i)nextState();
    if(dll){for(int i=0;i<4;++i)c_[i+4]^=c_[i];for(int i=0;i<4;++i)c_[i]^=c_[i+4];}
    else for(int i=0;i<8;++i)c_[i]^=x_[(i+4)&7];
}
void Rabbit::nextState(){
    for(int i=0;i<8;++i){const uint32_t old=c_[i];c_[i]=c_[i]+rabbitA[i]+carry_;carry_=c_[i]<old?1u:0u;}
    uint32_t g[8];for(int i=0;i<8;++i)g[i]=rabbitG(x_[i]+c_[i]);
    x_[0]=g[0]+rol(g[7],16)+rol(g[6],16);x_[1]=g[1]+rol(g[0],8)+g[7];
    x_[2]=g[2]+rol(g[1],16)+rol(g[0],16);x_[3]=g[3]+rol(g[2],8)+g[1];
    x_[4]=g[4]+rol(g[3],16)+rol(g[2],16);x_[5]=g[5]+rol(g[4],8)+g[3];
    x_[6]=g[6]+rol(g[5],16)+rol(g[4],16);x_[7]=g[7]+rol(g[6],8)+g[5];
}
void Rabbit::extract(){
    put32(ks_,x_[0]^(x_[5]>>16)^(x_[3]<<16));put32(ks_+4,x_[2]^(x_[7]>>16)^(x_[5]<<16));
    put32(ks_+8,x_[4]^(x_[1]>>16)^(x_[7]<<16));put32(ks_+12,x_[6]^(x_[3]>>16)^(x_[1]<<16));
}
void Rabbit::process(uint8_t* p,size_t n){
    for(size_t k=0;k<n;++k){
        if(used_==16){if(extractFirst_){extract();nextState();}else{nextState();extract();}used_=0;}
        p[k]^=ks_[used_++];
    }
}
std::unique_ptr<Cipher> makeCipher(bool rabbit,const std::array<uint8_t,20>& key){
    if(rabbit)return std::make_unique<Rabbit>(key.data(),key.size(),true);
    return std::make_unique<Rc4>(key.data(),key.size());
}
// ======================================================================= QuickLZ
namespace qlz {
namespace {
constexpr int bitlut[16]={4,0,1,0,2,0,1,0,3,0,1,0,2,0,1,0};
inline uint32_t le32b(const uint8_t* b,size_t len,int64_t o){uint32_t v=0;for(int i=0;i<4;++i){const int64_t p=o+i;if(p>=0 && size_t(p)<len)v|=uint32_t(b[p])<<(8*i);}return v;}
inline void putLe(uint8_t* b,int64_t o,uint32_t v,int n){for(int i=0;i<n;++i)b[o+i]=uint8_t(v>>(8*i));}
inline uint32_t qhash(uint32_t f){return ((f>>12)^f)&(hashValues-1);}
}
size_t headerSize(uint8_t flags){return (flags&2)?9:3;}
uint64_t sizeCompressed(const uint8_t* b){return (b[0]&2)?get32(b+1):b[1];}
uint64_t sizeDecompressed(const uint8_t* b){return (b[0]&2)?get32(b+5):b[2];}
size_t Compressor::core(const uint8_t* in,size_t inLen,size_t s0u,size_t size,uint8_t* out,size_t d0u){
    const int64_t s0=int64_t(s0u),d0=int64_t(d0u),last=s0+int64_t(size)-1;
    int64_t cwordPtr=d0,dst=d0+4,src=s0;uint32_t cword=0x80000000u;
    if(src<=last-10){
        uint32_t fetch=le32b(in,inLen,src);
        do{
            if(cword&1){
                const int64_t done=src-s0;
                if(src>s0+int64_t(size>>2)*3 && done-(done>>5)<dst-d0)return 0;
                putLe(out,cwordPtr,(cword>>1)|0x80000000u,4);
                fetch=le32b(in,inLen,src);cwordPtr=dst;dst+=4;cword=0x80000000u;
            }
            const uint32_t h=qhash(fetch);
            const uint32_t cache=cache_[h];cache_[h]=fetch;
            const int64_t o=int64_t(offset_[h]);offset_[h]=uint32_t(src);
            if(((cache^fetch)&0xffffffu)==0 && src-o>2 && counter_[h]!=0){
                cword=(cword>>1)|0x80000000u;
                if(in[o+3]==in[src+3]){
                    int64_t p=src+4;
                    if(in[o+4]==in[p]){
                        p=src+5;
                        if(in[o+5]==in[p]){
                            const int64_t q=last-src-3,remaining=q>255?255:q;
                            p=src+6;
                            while(in[o+(p-src)]==in[p] && p-src<remaining)++p;
                        }
                    }
                    const int64_t matchlen=p-src;
                    if(matchlen<18){putLe(out,dst,uint32_t(matchlen-2)|(h<<4),2);dst+=2;}
                    else{putLe(out,dst,(uint32_t(matchlen)<<16)|(h<<4),3);dst+=3;}
                    src=p;
                }else{putLe(out,dst,(h<<4)|1u,2);dst+=2;src+=3;}
            }else{
                counter_[h]=1;out[dst++]=in[src++];cword>>=1;
            }
            fetch=le32b(in,inLen,src);
        }while(src<=last-10);
    }
    for(;src<=last;++src){
        if(cword&1){putLe(out,cwordPtr,(cword>>1)|0x80000000u,4);cwordPtr=dst;dst+=4;cword=0x80000000u;}
        if(src<=last-3){const uint32_t f=le32b(in,inLen,src);const uint32_t h=qhash(f);cache_[h]=f;offset_[h]=uint32_t(src);counter_[h]=1;}
        out[dst++]=in[src];cword>>=1;
    }
    while((cword&1)==0)cword>>=1;
    putLe(out,cwordPtr,(cword>>1)|0x80000000u,4);
    return size_t(std::max<int64_t>(9,dst-d0));
}
Bytes Compressor::compress(const uint8_t* src,size_t size){
    if(!size)throw std::invalid_argument("QuickLZ cannot compress an empty buffer");
    const size_t base=size<216?3:9;
    Bytes dst(size*2+1024);   // the original's bound is size+400+9; extra room does not change the output
    size_t r;bool compressed;
    const size_t ss=stream_.size();
    if(ss>0 && streamCounter_+size-1<ss){
        std::memcpy(stream_.data()+streamCounter_,src,size);
        const size_t c=core(stream_.data(),ss,streamCounter_,size,dst.data(),base);
        if(!c){std::memcpy(dst.data()+base,stream_.data()+streamCounter_,size);r=size+base;compressed=false;counter_.fill(0);}
        else{r=c+base;compressed=true;}
        streamCounter_+=size;
    }else{
        counter_.fill(0);
        const Bytes in(src,src+size);
        const size_t c=core(in.data(),in.size(),0,size,dst.data(),base);
        counter_.fill(0);
        if(!c){std::memcpy(dst.data()+base,in.data(),size);r=size+base;compressed=false;}
        else{r=c+base;compressed=true;}
        streamCounter_=0;
    }
    const uint8_t code=ss==0?0:ss==100000?1:ss==1000000?2:3;
    const uint8_t flags=uint8_t((compressed?1:0)|0x40|(1<<2)|(code<<4));
    if(base==3){dst[0]=flags;dst[1]=uint8_t(r);dst[2]=uint8_t(size);}
    else{dst[0]=uint8_t(flags|2);put32(dst.data()+1,uint32_t(r));put32(dst.data()+5,uint32_t(size));}
    dst.resize(r);return dst;
}
size_t Decompressor::updateHashUpto(const uint8_t* out,size_t outLen,long long lastHashed,long long max){
    while(lastHashed<max){
        ++lastHashed;
        if(size_t(lastHashed)+2>=outLen)throw CorruptData("QuickLZ: hash update beyond output");
        const uint32_t v=uint32_t(out[lastHashed])|uint32_t(out[lastHashed+1])<<8|uint32_t(out[lastHashed+2])<<16;
        hash_[qhash(v)]=int32_t(lastHashed);
    }
    return size_t(lastHashed);
}
void Decompressor::core(const uint8_t* blk,size_t csize,size_t hdr,uint8_t* out,size_t d0u,size_t size){
    // out is the stream buffer (or the result buffer in the non-streaming branch); outLen bounds the hash reads.
    const size_t outLen=out==stream_.data()?stream_.size():d0u+size;
    int64_t src=int64_t(hdr);const int64_t lastSrc=int64_t(csize)-1;
    int64_t dst=int64_t(d0u);const int64_t lastDst=int64_t(d0u)+int64_t(size)-1;
    uint32_t cword=1;long long lastHashed=int64_t(d0u)-1;
    for(;;){
        if(cword==1){
            if(src+3>lastSrc)throw CorruptData("QuickLZ: control word beyond end of block");
            cword=le32b(blk,csize,src);src+=4;
        }
        if(src+3>lastSrc)throw CorruptData("QuickLZ: fetch beyond end of block");
        const uint32_t fetch=le32b(blk,csize,src);
        if(cword&1){
            cword>>=1;
            const int64_t offset2=hash_[(fetch>>4)&0xfff];
            int64_t matchlen;
            if(fetch&0xf){matchlen=(fetch&0xf)+2;src+=2;}else{matchlen=blk[src+2];src+=3;}
            if(matchlen<3)throw CorruptData("QuickLZ: match length "+std::to_string(matchlen));
            if(offset2<0 || offset2>dst-3)throw CorruptData("QuickLZ: match source outside history");
            if(matchlen>lastDst-dst-3)throw CorruptData("QuickLZ: match runs past the end");
            for(int64_t k=0;k<matchlen;++k)out[dst+k]=out[offset2+k];
            dst+=matchlen;
            lastHashed=(long long)updateHashUpto(out,outLen,lastHashed,dst-matchlen);
            lastHashed=dst-1;
        }else{
            if(dst<lastDst-10){
                const int n=bitlut[cword&0xf];
                std::memcpy(out+dst,blk+src,size_t(n));
                cword>>=n;dst+=n;src+=n;
                lastHashed=(long long)updateHashUpto(out,outLen,lastHashed,dst-3);
            }else{
                while(dst<=lastDst){
                    if(cword==1){src+=4;cword=0x80000000u;}
                    if(src>lastSrc)throw CorruptData("QuickLZ: literal beyond end of block");
                    out[dst++]=blk[src++];cword>>=1;
                }
                updateHashUpto(out,outLen,lastHashed,lastDst-3);
                return;
            }
        }
    }
}
Bytes Decompressor::decompress(const uint8_t* blk,size_t avail){
    if(avail<3)throw CorruptData("QuickLZ: truncated header");
    const uint8_t flags=blk[0];const size_t hdr=headerSize(flags);
    if(avail<hdr)throw CorruptData("QuickLZ: truncated header");
    const uint64_t csize=sizeCompressed(blk),dsizeL=sizeDecompressed(blk);
    if(csize<hdr || csize>avail)throw CorruptData("QuickLZ: bad compressed size "+std::to_string(csize));
    if(dsizeL==0)throw CorruptData("QuickLZ: decompressed size 0");
    if(dsizeL>maxBlock)throw CorruptData("QuickLZ: decompressed size too large");
    const size_t dsize=size_t(dsizeL);
    const bool compressed=flags&1;const int lvl=(flags>>2)&3;
    if(compressed && lvl!=1)throw CorruptData("QuickLZ: unsupported level "+std::to_string(lvl));   // the client only ever gets level 1
    if(!compressed && csize!=hdr+dsize)throw CorruptData("QuickLZ: stored block size mismatch");
    const size_t ss=stream_.size();
    Bytes result;
    if(ss==0 || streamCounter_+dsize-1>=ss){
        result.resize(dsize);
        if(!compressed)std::memcpy(result.data(),blk+hdr,dsize);
        else{hash_.fill(-1);core(blk,size_t(csize),hdr,result.data(),0,dsize);}
        streamCounter_=0;hash_.fill(-1);
    }else{
        if(!compressed){std::memcpy(stream_.data()+streamCounter_,blk+hdr,dsize);hash_.fill(-1);}
        else core(blk,size_t(csize),hdr,stream_.data(),streamCounter_,dsize);
        result.assign(stream_.begin()+ptrdiff_t(streamCounter_),stream_.begin()+ptrdiff_t(streamCounter_+dsize));
        streamCounter_+=dsize;
    }
    return result;
}
}
// ======================================================================= manglers
Bytes SendMangler::mangle(const Bytes& batch){
    Bytes out=qlz_?qlz_->compress(batch.data(),batch.size()):batch;
    if(cipher_)cipher_->process(out.data(),out.size());
    return out;
}
Bytes RecvMangler::mangle(const uint8_t* p,size_t n){
    Bytes data(p,p+n);
    if(cipher_)cipher_->process(data.data(),data.size());
    if(!qlz_)return data;
    pending_.insert(pending_.end(),data.begin(),data.end());
    Bytes out;size_t pos=0;
    while(pending_.size()-pos>=9){   // 0x00a6b080: header read only with >= 9 bytes buffered
        const uint8_t* h=pending_.data()+pos;
        const uint64_t dsize=qlz::sizeDecompressed(h),csize=qlz::sizeCompressed(h);
        if(dsize==0)throw CorruptData("QuickLZ block announces 0 decompressed bytes");
        if(csize==0)throw CorruptData("QuickLZ block announces 0 compressed bytes");
        if(csize>qlz::maxBlock+409 || dsize>qlz::maxBlock)throw CorruptData("QuickLZ block header too large");
        if(pending_.size()-pos<csize)break;
        const Bytes plain=qlz_->decompress(h,size_t(csize));
        out.insert(out.end(),plain.begin(),plain.end());
        pos+=size_t(csize);
    }
    if(pos)pending_.erase(pending_.begin(),pending_.begin()+ptrdiff_t(pos));
    return out;
}
// ======================================================================= records
size_t fixedSize(uint16_t type){
    static constexpr size_t sizes[13]={20,128,17,16,5,12,4,108,60,16,20,68,0};
    return type>=2000 && type<=2012?sizes[type-2000]:0;
}
const char* transportName(uint16_t type){
    static const char* names[13]={"Initialize","FatalError","PingPong","TimeSync","StateChangeQuery","StateChange","StateUpdate",
        "ConnectionSetupRequest","ConnectionSetupResponse","AuthenticationRequest","AuthenticationResponse","FileKey","DeliveryError"};
    if(type==1)return "PosData";
    return type>=2000 && type<=2012?names[type-2000]:nullptr;
}
void encodeRecord(const NetRecord& r,Bytes& out){
    const size_t fixed=fixedSize(r.type);
    if(fixed && r.payload.size()!=fixed)throw std::invalid_argument(std::string("fixed-size packet ")+transportName(r.type)+" with wrong payload size");
    if(r.payload.size()>0xffffff)throw std::invalid_argument("packet payload exceeds 24-bit length");
    if(r.type>0x7ff)throw std::invalid_argument("packet type out of range");
    const size_t len=fixed?fixed:r.payload.size();
    uint8_t f=0x80|0x40;
    if(len<0x100)f|=0x10;
    if(r.type<0x100)f|=0x20;
    if(!r.src)f|=0x0c;
    if(!r.dst)f|=0x03;
    out.push_back(f);
    if(r.type<0x100)out.push_back(uint8_t(r.type));else{out.push_back(uint8_t(r.type));out.push_back(uint8_t(r.type>>8));}
    if(!fixed){
        if(len<0x100)out.push_back(uint8_t(len));
        else{out.push_back(uint8_t(len>>16));out.push_back(uint8_t(len>>8));out.push_back(uint8_t(len));}
    }
    uint8_t g[8];
    if(r.src){put64(g,r.src);out.insert(out.end(),g,g+8);}
    if(r.dst){put64(g,r.dst);out.insert(out.end(),g,g+8);}
    out.insert(out.end(),r.payload.begin(),r.payload.end());
}
std::vector<Bytes> encodeBatches(const std::vector<NetRecord>& records){
    std::vector<Bytes> batches;Bytes cur;
    for(const auto& r:records){
        if(!cur.empty() && cur.size()+r.payload.size()+batchReserve>=batchLimit+1){batches.push_back(std::move(cur));cur.clear();}
        encodeRecord(r,cur);
    }
    if(!cur.empty())batches.push_back(std::move(cur));
    return batches;
}
void RecordDecoder::feed(const uint8_t* p,size_t n){
    if(start_>0 && start_==buf_.size()){buf_.clear();start_=0;}
    else if(start_>65536){buf_.erase(buf_.begin(),buf_.begin()+ptrdiff_t(start_));start_=0;}
    buf_.insert(buf_.end(),p,p+n);
}
Bytes RecordDecoder::takeRest(){Bytes rest(buf_.begin()+ptrdiff_t(start_),buf_.end());buf_.clear();start_=0;return rest;}
std::optional<NetRecord> RecordDecoder::next(bool(*isDefined)(uint16_t)){
    if(failed_)throw CorruptData("record decoder already failed");
    const size_t avail=buf_.size()-start_;
    if(avail<2)return std::nullopt;
    const uint8_t* b=buf_.data();size_t p=start_;
    const uint8_t flags=b[p++];
    uint16_t type;
    if(flags&0x20)type=b[p++];
    else{if(avail<3)return std::nullopt;type=uint16_t(b[p]|(b[p+1]<<8));p+=2;}
    const size_t end=buf_.size();
    const auto fail=[&](const std::string& m){failed_=true;throw CorruptData("Corrupted data stream: "+m+" (type "+std::to_string(type)+", flags 0x"+hexLower(&flags,1)+")");};
    const size_t fixed=fixedSize(type);
    if(type>0x7ff || (!fixed && !isDefined(type)))fail("Undefined type");
    size_t len;
    if(fixed)len=fixed;
    else if(flags&0x10){if(end-p<1)return std::nullopt;len=b[p++];}
    else{if(end-p<3)return std::nullopt;len=size_t(b[p])<<16|size_t(b[p+1])<<8|size_t(b[p+2]);p+=3;}
    const int sb=(flags>>2)&3,db=flags&3;
    if(sb==2)fail("invalid source GUID form");
    if(db==2)fail("invalid destination GUID form");
    const auto gsize=[](int bits)->size_t{return bits==0?8:bits==1?6:0;};
    const size_t need=(p-start_)+gsize(sb)+gsize(db)+len;
    if(avail<need)return std::nullopt;
    const auto guid=[&](int bits)->uint64_t{uint64_t g=0;const size_t n=gsize(bits);for(size_t i=0;i<n;++i)g|=uint64_t(b[p+i])<<(8*i);p+=n;return g;};   // 6-byte form: 48 LE bits as dfhost RecordCodec
    NetRecord r;r.type=type;r.flags=flags;r.src=guid(sb);r.dst=guid(db);
    r.payload.assign(b+p,b+p+len);p+=len;
    start_=p;
    return r;
}
std::string cstr(const uint8_t* p,size_t max){size_t n=0;while(n<max && p[n])++n;return std::string(reinterpret_cast<const char*>(p),n);}
}
