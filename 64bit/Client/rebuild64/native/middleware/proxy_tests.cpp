// Compile-only (owner rule: build first, test later) round-trip check of the generated proxy codec:
// for every generated class a default record is built (non-nullable objects filled with default nested records of the
// declared class), written with writeStream, read back, written again and compared; the packet record form too.
// Run later: out\native\Release\dfproxy_tests.exe (returns 0 when every class round-trips).
#include "proxy_runtime.hpp"
#include "proxy_structs.gen.hpp"
#include <cstring>
#include <iostream>
#include <string>
using namespace df64::mw;
namespace {
const ProxyClassDesc* byJavaClass(const std::string& jni){
    size_t n=0;const auto* list=proxyClassList(n);
    for(size_t i=0;i<n;++i)if(jni==list[i].javaClass)return &list[i];
    return nullptr;
}
RecordPtr filled(uint16_t id,int depth){
    auto r=makeRecord(id);
    for(uint8_t h=0;h<r->desc->headerCount;++h)r->header[h]=0x0001000000000001ull+h;
    for(size_t i=0;i<r->desc->fieldCount;++i){
        const auto& f=r->desc->fields[i];
        switch(f.sig){
        case Sig::Bool:case Sig::Byte:case Sig::Short:case Sig::Char:case Sig::Int:case Sig::Long:r->fields[i]=int64_t(1);break;
        case Sig::Float:case Sig::Double:r->fields[i]=0.5;break;
        case Sig::String:r->fields[i]=std::string("x");break;
        case Sig::Object:{
            if(f.nullable==1 || depth>4)break;
            std::string cls(f.jniSig+1);cls.pop_back();
            const auto* d=byJavaClass(cls);if(d)r->fields[i]=filled(d->id,depth+1);
            break;}
        case Sig::ArrString:r->fields[i]=std::vector<std::string>{"a","b"};break;
        case Sig::ArrObject:r->fields[i]=std::vector<RecordPtr>{};break;
        case Sig::ArrFloat:case Sig::ArrDouble:r->fields[i]=std::vector<double>{0.25,0.75};break;
        default:r->fields[i]=std::vector<int64_t>{1,0,1};break;
        }
    }
    return r;
}
}
int main(){
    size_t n=0;const auto* list=proxyClassList(n);size_t ok=0,failed=0;
    for(size_t k=0;k<n;++k){
        try{
            const auto r=filled(list[k].id,0);
            std::vector<uint8_t> a,b;writeStream(*r,a,false);
            const uint8_t* p=a.data();const auto back=readStream(r->id,p,a.data()+a.size(),false);
            if(p!=a.data()+a.size())throw ProxyError("payload not consumed");
            writeStream(*back,b,false);
            if(a!=b)throw ProxyError("payload differs after round trip");
            const auto packet=encodePacketRecord(*r);const uint8_t* q=packet.data();const auto decoded=decodePacketRecord(q,packet.data()+packet.size());
            if(decoded->id!=r->id)throw ProxyError("packet type differs");
            ++ok;
        }catch(const std::exception& e){++failed;std::cerr<<"proxy "<<list[k].id<<" "<<list[k].shortName<<": "<<e.what()<<"\n";}
    }
    // Typed view smoke: 0x7a.
    px::P122_bog m;m.bT=7;m.ada=9;m.cIB=2;m.cIF=1;m.cIC=1;m.cID=2;m.cIE=3;
    const auto rec=m.to();const auto back=px::P122_bog::from(*rec);
    if(back.cIB!=2 || back.cIE!=3 || back.bT!=7){std::cerr<<"typed view mismatch\n";++failed;}
    std::cout<<"proxy round trips: "<<ok<<" ok, "<<failed<<" failed of "<<n<<"\n";
    return failed?1:0;
}
