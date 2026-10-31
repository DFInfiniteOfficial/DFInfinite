// dfnet_tests: chunk E codec checks. Known-answer tests (SHA-1, RC4, Rabbit RFC 4503, QuickLZ hand-traced blocks from
// dfhost SelfTest) plus a deterministic vector file (reports\net_vectors_cpp.txt) that tests\df64\NetVectors.java
// regenerates with the dfhost reference classes; the two files must be byte-identical (tools\test_net_vectors.ps1).
#include "net_codec.hpp"
#include <algorithm>
#include <cstdio>
#include <cstring>
#include <fstream>
#include <iostream>
using namespace df64::net;
namespace {
int failures=0,checks=0;
void check(const char* what,bool ok){++checks;if(!ok){++failures;std::cout<<"FAIL "<<what<<"\n";}}
Bytes hex(const char* s){Bytes b;int hi=-1;for(;*s;++s){int v;char c=*s;if(c>='0'&&c<='9')v=c-'0';else if(c>='a'&&c<='f')v=c-'a'+10;else if(c>='A'&&c<='F')v=c-'A'+10;else continue;if(hi<0)hi=v;else{b.push_back(uint8_t(hi*16+v));hi=-1;}}return b;}
std::string hx(const Bytes& b){return hexLower(b.data(),b.size());}
template<size_t N> std::string hx(const std::array<uint8_t,N>& b){return hexLower(b.data(),N);}
Bytes rev(Bytes b){std::reverse(b.begin(),b.end());return b;}
// xorshift32, identical in NetVectors.java
struct Gen {uint32_t s;uint32_t next(){s^=s<<13;s^=s>>17;s^=s<<5;return s;} uint32_t below(uint32_t n){return next()%n;}};
Bytes block(Gen& g,size_t size,bool text){
    static const char* words="the quick brown fox jumps over the lazy dog SFGUID proxy record batch 0123456789 ";
    const size_t wl=std::strlen(words);Bytes b(size);const size_t p=g.below(97);
    for(size_t k=0;k<size;++k)b[k]=text?(g.below(10)==0?uint8_t(g.below(256)):uint8_t(words[(p+k)%wl])):uint8_t(g.below(256));
    return b;
}
}
int main(int argc,char** argv){
    // ---- known answers
    check("SHA-1 abc",hx(Sha1::of("abc",3))=="a9993e364706816aba3e25717850c26c9cd0d89d");
    check("SECRET of empty password",secretFromPassword("")=="DA39A3EE5E6B4B0D3255BFEF95601890AFD80709");
    {Bytes m(1000000,'a');check("SHA-1 million a",hx(Sha1::of(m.data(),m.size()))=="34aa973cd4c4daa4f61eeb2bdbad27316534016f");}
    const char* rc4[3][3]={{"Key","Plaintext","BBF316E8D940AF0AD3"},{"Wiki","pedia","1021BF0420"},{"Secret","Attack at dawn","45A01F645FC35B383552544B9BF5"}};
    for(auto& t:rc4){Bytes p(t[1],t[1]+std::strlen(t[1]));Rc4 c(reinterpret_cast<const uint8_t*>(t[0]),std::strlen(t[0]));c.process(p.data(),p.size());check("RC4 KAT",p==hex(t[2]));}
    const char* rabbit[3][4]={{"00000000000000000000000000000000","B15754F036A5D6ECF56B45261C4AF702","88E8D815C59C0C397B696C4789C68AA7","F416A1C3700CD451DA68D1881673D696"},
        {"912813292E3D36FE3BFC62F1DC51C3AC","3D2DF3C83EF627A1E97FC38487E2519C","F576CD61F4405B8896BF53AA8554FC19","E5547473FBDB43508AE53B20204D4C5E"},
        {"8395741587E0C733E9E9AB01C09B0043","0CB10DCDA041CDAC32EB5CFD02D0609B","95FC9FCA0F17015A7B7092114CFF3EAD","9649E5DE8BFC7F3F924147AD3A947428"}};
    for(auto& t:rabbit){const Bytes k=rev(hex(t[0]));Rabbit r(k.data(),16,false);bool ok=true;for(int b=0;b<3;++b){Bytes z(16,0);r.process(z.data(),16);ok&=z==rev(hex(t[1+b]));}check("Rabbit RFC 4503 A.1",ok);}
    {Bytes z(16,0),k(20,0);Rabbit r(k.data(),20,true);r.process(z.data(),16);check("Rabbit dll variant zero key",z==hex("2a02a14b351add02dcbf01adb5c2599c"));}
    {qlz::Compressor c;check("QuickLZ KAT literal block",c.compress(reinterpret_cast<const uint8_t*>("abc"),3)==hex("55 0c 03 00 00 00 80 61 62 63 00 00"));}
    {const char* in="abcdefghabcdefghXYZ0123456";qlz::Compressor c;const Bytes e=hex("55 1b 1a 00 01 00 80 61 62 63 64 65 66 67 68 76 45 58 59 5a 30 31 32 33 34 35 36");
        check("QuickLZ KAT match block",c.compress(reinterpret_cast<const uint8_t*>(in),std::strlen(in))==e);
        qlz::Decompressor d;const Bytes o=d.decompress(e.data(),e.size());check("QuickLZ KAT match decodes",o==Bytes(in,in+std::strlen(in)));}
    {qlz::Decompressor d;const Bytes bad=hex("55 0c 00 00 00 00 80 61 62 63 00 00");bool threw=false;try{d.decompress(bad.data(),bad.size());}catch(const CorruptData&){threw=true;}check("QuickLZ size 0 rejected",threw);}
    {NetRecord r;r.type=0x36;r.payload={1,2,3};Bytes o;encodeRecord(r,o);check("small proxy record FF 36 03",o==hex("FF 36 03 01 02 03"));}
    {NetRecord r;r.type=2000;r.payload.resize(20);Bytes o;encodeRecord(r,o);check("Initialize has no length field",o.size()==1+2+20 && o[0]==0xDF);}
    // decoder: split feeding, both GUID forms
    {Bytes s=hex("F5 36 02 11223344 5566 AABBCCDD EEFF 7A 7B");RecordDecoder d;bool(*def)(uint16_t)=[](uint16_t){return true;};
        d.feed(s.data(),5);auto r0=d.next(def);d.feed(s.data()+5,s.size()-5);auto r1=d.next(def);
        check("6-byte GUID form decodes after split feed",!r0 && r1 && r1->src==0x665544332211ull && r1->dst==0xffeeddccbbaaull && r1->payload==Bytes({0x7a,0x7b}));}
    // ---- deterministic vectors for the Java comparison
    std::string out="reports/net_vectors_cpp.txt";
    if(argc>1)out=argv[1];
    std::ofstream f(out,std::ios::binary);
    f<<"sha1 abc "<<hx(Sha1::of("abc",3))<<"\n";
    uint8_t n[16];for(int i=0;i<16;++i)n[i]=uint8_t(i);
    const std::string secret=secretFromPassword("password");const auto d=authDigest(n,secret,"tester");
    uint8_t r16[16];std::memset(r16,0x5a,16);const auto k=deriveKeys(r16,"tester",secret,n,d);
    f<<"secret "<<secret<<"\ndigest "<<hx(d)<<"\nrecvKey "<<hx(k.recv)<<"\nsendKey "<<hx(k.send)<<"\n";
    Gen g{0x12345678u};
    Bytes key20(20);for(auto& b:key20)b=uint8_t(g.below(256));
    {Bytes z(64,0);Rc4 c(key20.data(),20);c.process(z.data(),z.size());f<<"rc4 "<<hx(z)<<"\n";}
    {Bytes z(64,0);Rabbit c(key20.data(),20,true);c.process(z.data(),7);c.process(z.data()+7,57);f<<"rabbit "<<hx(z)<<"\n";}
    {Bytes z(16,0),zk(20,0);Rabbit c(zk.data(),20,true);c.process(z.data(),16);f<<"rabbit0 "<<hx(z)<<"\n";}
    // QuickLZ streaming corpus (crosses the 100000 reset several times, includes one block larger than the buffer).
    qlz::Compressor comp;qlz::Decompressor dec;size_t total=0;bool roundTrip=true;
    for(int i=0;i<260;++i){
        size_t size=i==120?120000:(g.below(4)==0?1+g.below(300):300+g.below(4700));
        const bool text=g.below(5)!=0;
        const Bytes in=block(g,size,text);
        const Bytes c=comp.compress(in.data(),in.size());total+=in.size();
        const Bytes back=dec.decompress(c.data(),c.size());roundTrip&=back==in;
        f<<"qlz "<<i<<" "<<in.size()<<" "<<c.size()<<" "<<hx(Sha1::of(c.data(),c.size()))<<"\n";
    }
    check("QuickLZ streaming round trip",roundTrip);
    f<<"qlz total "<<total<<" roundtrip "<<(roundTrip?"ok":"FAIL")<<"\n";
    // Full send/receive chain with RC4 and Rabbit, records batched, receive fed in odd chunks.
    for(int rabbitMode=0;rabbitMode<2;++rabbitMode){
        std::array<uint8_t,20> kk{};std::copy(key20.begin(),key20.end(),kk.begin());
        SendMangler sm;sm.install(std::make_unique<qlz::Compressor>(),makeCipher(rabbitMode!=0,kk));
        RecvMangler rm;rm.install(std::make_unique<qlz::Decompressor>(),makeCipher(rabbitMode!=0,kk));
        std::vector<NetRecord> recs;
        for(int i=0;i<40;++i){NetRecord r;r.type=uint16_t(2+g.below(0x7fd));if(r.type>=2000&&r.type<=2012)r.type=5;r.src=0;if(g.below(3)){const uint64_t hi=g.next();r.src=hi<<32|g.next();}r.dst=0;if(g.below(3)){const uint64_t hi=g.next();r.dst=hi<<32|g.next();}const uint32_t len=g.below(3)?g.below(200):g.below(3000);r.payload=block(g,len,true);recs.push_back(r);}
        Bytes wire,plainAll;for(const auto& b:encodeBatches(recs)){plainAll.insert(plainAll.end(),b.begin(),b.end());const Bytes m=sm.mangle(b);wire.insert(wire.end(),m.begin(),m.end());}
        f<<(rabbitMode?"chain rabbit ":"chain rc4 ")<<wire.size()<<" "<<hx(Sha1::of(wire.data(),wire.size()))<<"\n";
        Bytes got;size_t off=0;while(off<wire.size()){const size_t n2=std::min<size_t>(wire.size()-off,1+g.below(4096));const Bytes p=rm.mangle(wire.data()+off,n2);got.insert(got.end(),p.begin(),p.end());off+=n2;}
        check("mangler chain round trip",got==plainAll);
        RecordDecoder rd;rd.feed(got.data(),got.size());size_t count=0;bool same=true;
        while(auto r=rd.next([](uint16_t){return true;})){same&=r->type==recs[count].type && r->src==recs[count].src && r->dst==recs[count].dst && r->payload==recs[count].payload;++count;}
        check("records decode after chain",same && count==recs.size());
    }
    f.close();
    std::cout<<"dfnet_tests: "<<checks<<" checks, "<<failures<<" failures; vectors "<<out<<"\n";
    return failures?1:0;
}
