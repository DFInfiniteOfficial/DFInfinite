#include <winsock2.h>
#include <ws2tcpip.h>
#include "mw_net.hpp"
#include <algorithm>
#include <chrono>
#include <cstring>
namespace df64::mw {
using namespace df64::net;
namespace {
constexpr uint32_t protocolVersion=3,appVersion=0x25;
constexpr uint64_t guidOf(uint32_t node,uint32_t os,uint32_t obj){return uint64_t(node&0xffff)<<48|uint64_t(os&0x0fffffff)<<20|uint64_t(obj&0xfffff);}
std::string guidText(uint64_t g){
    if(!g)return "(0)";
    if(g==~uint64_t(0))return "(RESERVED)";
    return "("+std::to_string(g>>48)+","+std::to_string((g>>20)&0x0fffffff)+","+std::to_string(g&0xfffff)+")";
}
bool definedType(uint16_t t){return t==types::posData || (t>=2000 && t<=2012) || (t>=2 && t<0x800 && proxyClass(t)!=nullptr);}
const char* recordName(uint16_t t){if(const char* n=transportName(t))return n;if(const auto* d=proxyClass(t))return d->shortName;return "?";}
SOCKET sock(uintptr_t s){return static_cast<SOCKET>(s);}
// The lobby block carries the Frontend as IPv4 (the launcher resolves DNS names before it writes the block). Any unicast
// address is accepted (public servers); 0.x, multicast and broadcast are not connectable. DF64_LOOPBACK_ONLY=1 (developer
// opt-in, mw_core.hpp) restores the old loopback-only isolation.
const char* frontendRefusal(const uint8_t ip[4]){
    if(ip[0]==0)return "0.x.x.x is not a host address";
    if(ip[0]>=224)return "multicast / reserved / broadcast address";
    if(loopbackOnly() && ip[0]!=127)return "not loopback (DF64_LOOPBACK_ONLY=1)";
    return nullptr;
}
std::string ipText(const uint8_t ip[4]){return std::to_string(ip[0])+"."+std::to_string(ip[1])+"."+std::to_string(ip[2])+"."+std::to_string(ip[3]);}
}
// ======================================================================= NetConnection (I/O thread)
NetConnection::NetConnection(const LobbyInfo& lobby):lobby_(lobby),epoch_(std::chrono::steady_clock::now()){}
NetConnection::~NetConnection(){stop();}
int64_t NetConnection::nowMs()const{return std::chrono::duration_cast<std::chrono::milliseconds>(std::chrono::steady_clock::now()-epoch_).count();}
int64_t NetConnection::gameTimeMs()const{return synced_.load()?nowMs()+offset_.load():0;}
double NetConnection::gameTimeSeconds()const{return synced_.load()?gameSeconds(std::chrono::steady_clock::now()-epoch_,offset_.load()):0;}
void NetConnection::start(){if(thread_.joinable())return;thread_=std::thread([this]{run();});}
void NetConnection::stop(){stop_=true;if(thread_.joinable())thread_.join();}
std::string NetConnection::closeReason(){std::lock_guard<std::mutex> l(mutex_);return closeReason_;}
void NetConnection::send(NetRecord r){std::lock_guard<std::mutex> l(mutex_);outbound_.push_back(std::move(r));}
std::vector<NetRecord> NetConnection::takeInbound(){std::lock_guard<std::mutex> l(mutex_);std::vector<NetRecord> v;v.swap(inbound_);return v;}
std::optional<NetConnection::Setup> NetConnection::takeSetup(){std::lock_guard<std::mutex> l(mutex_);auto s=setup_;setup_.reset();return s;}
void NetConnection::fail(const std::string& why){
    {std::lock_guard<std::mutex> l(mutex_);if(closeReason_.empty())closeReason_=why;}
    if(!closed_)logError("Net::Connection",why);
    closed_=true;stop_=true;
}
void NetConnection::run(){
    WSADATA wsa{};
    if(WSAStartup(MAKEWORD(2,2),&wsa)!=0){fail("WSAStartup failed");return;}
    try{
        // Same check as when the lobby is read: a usable unicast address; loopback only with DF64_LOOPBACK_ONLY=1.
        if(const char* why=frontendRefusal(lobby_.ip))throw std::runtime_error(std::string("refusing the Frontend address: ")+why);
        const SOCKET s=::socket(AF_INET,SOCK_STREAM,IPPROTO_TCP);
        if(s==INVALID_SOCKET)throw std::runtime_error("socket() failed");
        socket_=static_cast<uintptr_t>(s);
        sockaddr_in a{};a.sin_family=AF_INET;a.sin_port=htons(static_cast<u_short>(lobby_.port));std::memcpy(&a.sin_addr,lobby_.ip,4);
        char ipText[32];inet_ntop(AF_INET,&a.sin_addr,ipText,sizeof ipText);
        logInfo("Net::Connection",std::string("connecting to ")+ipText+":"+std::to_string(lobby_.port));
        if(::connect(s,reinterpret_cast<sockaddr*>(&a),sizeof a)!=0)throw std::runtime_error("connect to "+std::string(ipText)+":"+std::to_string(lobby_.port)+" failed, WSA error "+std::to_string(WSAGetLastError()));
        BOOL nodelay=TRUE;setsockopt(s,IPPROTO_TCP,TCP_NODELAY,reinterpret_cast<const char*>(&nodelay),sizeof nodelay);
        u_long nb=1;ioctlsocket(s,FIONBIO,&nb);
        state_=0;epoch_=std::chrono::steady_clock::now();
        logInfo("Net::Connection","connected");
        // 2000 Initialize from the connection constructor (00a765b0): proto, appVersion, NodeID 0, appType 1, appState 1.
        Bytes init(20);put32(init.data(),protocolVersion);put32(init.data()+4,appVersion);put32(init.data()+8,0);put32(init.data()+12,1);put32(init.data()+16,1);
        sendTransport(types::initialize,init);
        uint8_t buf[4096];
        while(!stop_){
            fd_set rd;FD_ZERO(&rd);FD_SET(s,&rd);timeval tv{0,5000};
            const int n=select(0,&rd,nullptr,nullptr,&tv);
            if(n==SOCKET_ERROR)throw std::runtime_error("select failed, WSA error "+std::to_string(WSAGetLastError()));
            if(n>0){
                const int got=recv(s,reinterpret_cast<char*>(buf),sizeof buf,0);
                if(got==0)throw std::runtime_error("Connection closed by the server");
                if(got<0){const int e=WSAGetLastError();if(e!=WSAEWOULDBLOCK)throw std::runtime_error("recv failed, WSA error "+std::to_string(e));}
                else{stats.bytesIn+=uint64_t(got);handleChunk(buf,size_t(got));}
            }
            if(!stop_)timers();
        }
    }catch(const std::exception& e){fail(e.what());}
    if(socket_!=~uintptr_t(0)){closesocket(sock(socket_));socket_=~uintptr_t(0);}
    closed_=true;
    WSACleanup();
}
void NetConnection::handleChunk(const uint8_t* p,size_t n){
    if(recvMangler_.active()){const Bytes plain=recvMangler_.mangle(p,n);decoder_.feed(plain.data(),plain.size());}
    else decoder_.feed(p,n);
    while(!stop_){
        const bool before=recvMangler_.active();
        auto r=decoder_.next(&definedType);
        if(!r)break;
        handle(*r);
        if(!before && recvMangler_.active()){
            // 2008 installed the manglers: everything after that record in the plaintext buffer is mangled stream data
            // (NETWORK_SPEC.md 2.2, x64 recommendation).
            const Bytes rest=decoder_.takeRest();
            if(!rest.empty()){const Bytes plain=recvMangler_.mangle(rest.data(),rest.size());decoder_.feed(plain.data(),plain.size());}
        }
    }
}
void NetConnection::writeRaw(const Bytes& bytes){
    // Same bytes and chunking as before. A full send buffer is waited out in 50 ms slices so stop() (shutdown join) is
    // honoured, and a peer that accepts nothing for kSendStallMs ends the connection instead of blocking the I/O thread.
    constexpr int64_t kSendStallMs=60000;
    size_t off=0;int64_t lastProgress=nowMs();
    while(off<bytes.size()){
        if(stop_)throw std::runtime_error("send abandoned: connection stopping");
        const int chunk=static_cast<int>(std::min<size_t>(bytes.size()-off,0x2000));
        const int w=::send(sock(socket_),reinterpret_cast<const char*>(bytes.data()+off),chunk,0);
        if(w>0){off+=size_t(w);stats.bytesOut+=uint64_t(w);lastProgress=nowMs();continue;}
        const int e=WSAGetLastError();
        if(w<0 && e==WSAEWOULDBLOCK){
            if(nowMs()-lastProgress>kSendStallMs)throw std::runtime_error("send stalled: the server accepted no data for 60 s");
            fd_set wr;FD_ZERO(&wr);FD_SET(sock(socket_),&wr);timeval tv{0,50000};select(0,nullptr,&wr,nullptr,&tv);continue;}
        throw std::runtime_error("send failed, WSA error "+std::to_string(e));
    }
}
void NetConnection::writeBatches(const std::vector<NetRecord>& records){
    for(const auto& b:encodeBatches(records))writeRaw(sendMangler_.mangle(b));
}
void NetConnection::sendTransport(uint16_t type,const Bytes& payload){NetRecord r;r.type=type;r.payload=payload;writeBatches({r});}
void NetConnection::addRtt(int64_t rtt){
    stats.lastRtt=rtt;
    stats.minRtt=stats.minRtt.load()<0?rtt:std::min<int64_t>(stats.minRtt.load(),rtt);
    if(rttCount_==rttWindow_.size())rttSum_-=rttWindow_[rttPos_];else ++rttCount_;
    rttWindow_[rttPos_]=rtt;rttSum_+=rtt;rttPos_=(rttPos_+1)%rttWindow_.size();
    stats.stabilizedRtt=rttSum_/int64_t(rttCount_);
}
void NetConnection::timers(){
    const int64_t now=nowMs();
    // Own pings: 100 ms before setup, 200 ms after (00a79xxx timers [D]); at most one outstanding. A lost pong is not
    // fatal (the original's timeout hook is a bare ret); after 5 s a new ping is allowed [I].
    if(peerInit_&&(!haveNonce_||state_>=3)){
        const int64_t interval=state_<3?100:200;
        if(outstanding_ && now-lastPing_>5000)outstanding_=0;
        if(!outstanding_ && now-lastPing_>=interval){
            Bytes p(17);p[0]=1;put32(p.data()+1,++pingId_);put64(p.data()+5,uint64_t(gameTimeMs()));put32(p.data()+13,extra_.load());
            outstanding_=pingId_;lastPing_=now;stats.pingSentMs=now;
            sendTransport(types::pingPong,p);
        }
    }
    // 2007 ConnectionSetupRequest once the clock is synced (NETWORK_SPEC.md 2.2/7, [L]).
    if(peerInit_ && synced_ && !setupRequested_ && state_==0){
        Bytes p(108,0);
        std::memcpy(p.data(),lobby_.name.data(),std::min<size_t>(lobby_.name.size(),63));
        put32(p.data()+0x40,lobby_.characterId);
        std::memcpy(p.data()+0x44,lobby_.token.data(),std::min<size_t>(lobby_.token.size(),39));
        sendTransport(types::setupRequest,p);
        setupRequested_=true;state_=2;
        logInfo("Net::Connection","sent ConnectionSetupRequest (account '"+lobby_.name+"', CharacterID "+std::to_string(lobby_.characterId)+")");
    }
    // 25 ms flush of application records (state 3 only).
    if(state_==3 && now-lastFlush_>=25){
        std::vector<NetRecord> out;{std::lock_guard<std::mutex> l(mutex_);out.swap(outbound_);}
        if(!out.empty())writeBatches(out);
        lastFlush_=now;
    }
}
void NetConnection::handle(const NetRecord& r){
    const int64_t now=nowMs();
    const uint8_t* p=r.payload.data();
    switch(r.type){
    case types::initialize:{
        const uint32_t proto=get32(p),ver=get32(p+4),node=get32(p+8),type=get32(p+12),st=get32(p+16);
        logInfo("Net::Connection","server Initialize proto "+std::to_string(proto)+" appVersion 0x"+hexLower(p+4,1)+" NodeID "+std::to_string(node)+" appType "+std::to_string(type)+" appState "+std::to_string(st));
        if(ver!=appVersion){fail("Application version conflict");return;}
        if(proto!=protocolVersion){fail("Protocol version conflict");return;}
        if(node==0 || type<=4 || st!=6){fail("Server with incorrect node type/state");return;}
        peerInit_=true;peerNodeId_=node;return;
    }
    case types::fatalError:fail("FatalError from server: "+cstr(p,128));return;
    case types::pingPong:{
        const bool ping=p[0]!=0;const uint32_t id=get32(p+1);const uint64_t t=get64(p+5);const uint32_t extra=get32(p+13);
        stats.peerExtra=extra;
        if(ping){
            Bytes q(17);q[0]=0;put32(q.data()+1,id);put64(q.data()+5,uint64_t(gameTimeMs()));put32(q.data()+13,extra_.load());
            sendTransport(types::pingPong,q);
            PingEntry& e=ring_[ringPos_];e.id=id;e.time=t;e.localGame=uint64_t(gameTimeMs());e.recvMs=now;
            ringPos_=(ringPos_+1)%ring_.size();if(!ringPos_)ringFull_=true;
        }else{
            if(id!=outstanding_){logWarn("Net::Connection","Got pong with incorrect identifier "+std::to_string(id));return;}
            const int64_t rtt=now-lastPing_;outstanding_=0;stats.pingSentMs=0;addRtt(rtt);
            if(rtt>500)logWarn("Net::Connection","high latency "+std::to_string(rtt)+" ms");
            ++pongs_;
        }
        return;
    }
    case types::timeSync:{
        const uint32_t pingId=get32(p),value=get32(p+4);const uint64_t t=get64(p+8);
        if(ownNodeId_!=0 && ownNodeId_<peerNodeId_){logInfo("Net::Connection","Ignoring timesync");return;}
        const PingEntry* e=nullptr;
        for(const auto& x:ring_)if(x.recvMs && x.id==pingId && x.time==t){e=&x;break;}
        if(!e){logWarn("Net::Connection","TimeSync for unknown ping "+std::to_string(pingId));return;}
        const int64_t game=int64_t(e->time)+int64_t(value/2)+(now-e->recvMs);
        if(game==0)return;
        const int64_t newOffset=game-now;
        if(!synced_){offset_=newOffset;synced_=true;logInfo("Net::Connection","Started gametime "+std::to_string(game)+" ms (ping "+std::to_string(pingId)+", rtt "+std::to_string(value)+" ms)");}
        else{const int64_t d=newOffset-offset_.load();
            switch(timeSync_.decide(offset_.load(),newOffset)){
            case TimeSyncFilter::Action::ignore:break;   // 00a59ff0: within 20 ms, the clock keeps running untouched
            case TimeSyncFilter::Action::apply:offset_=newOffset;logInfo("Net::Connection","gametime adjusted by "+std::to_string(d)+" ms");break;
            case TimeSyncFilter::Action::applyTooHigh:offset_=newOffset;logWarn("Net::Connection","TimeSync offset "+std::to_string(d)+" ms used - fail count "+std::to_string(timeSync_.failCount)+" too high");break;
            case TimeSyncFilter::Action::skip:logInfo("Net::Connection","TimeSync offset "+std::to_string(d)+" ms skipped. Fail count is "+std::to_string(timeSync_.failCount));break;
            }}
        return;
    }
    case types::stateChange:logInfo("Net::Connection","StateChange from the server ignored");return;
    case types::stateUpdate:return;
    case types::stateChangeQuery:{std::lock_guard<std::mutex> l(mutex_);inbound_.push_back(r);return;}
    default:break;
    }
    if(r.type==types::fileKey){
        logInfo("Net::Connection","FileKey "+std::to_string(p[0])+" received (archive keys unused: the port reads the unpacked data copy)");return;
    }
    if(state_<3){
        if(r.type==types::authRequest){
            std::memcpy(nonce_,p,16);haveNonce_=true;
            digest_=authDigest(nonce_,lobby_.secret,lobby_.name);
            sendTransport(types::authResponse,Bytes(digest_.begin(),digest_.end()));
            logInfo("Net::Connection","AuthenticationRequest answered");
            return;
        }
        if(r.type==types::setupResponse){
            if(!haveNonce_){fail("ConnectionSetupResponse before AuthenticationRequest");return;}
            Setup s;s.rabbit=(p[1]&1)!=0;s.text=cstr(p+0x10,32);s.nodeId=get32(p+0x30);s.serverNodeId=get32(p+0x34);s.access=get32(p+0x38);
            const SessionKeys k=deriveKeys(p,lobby_.name,lobby_.secret,nonce_,digest_);
            // Pending output would be flushed in plaintext here; this port has none (app records wait for state 3).
            sendMangler_.install(std::make_unique<qlz::Compressor>(),makeCipher(s.rabbit,k.send));
            recvMangler_.install(std::make_unique<qlz::Decompressor>(),makeCipher(s.rabbit,k.recv));
            ownNodeId_=s.nodeId;state_=3;lastFlush_=0;
            logInfo("Net::Connection","ConnectionSetupResponse: NodeID "+std::to_string(s.nodeId)+", ServerNodeID "+std::to_string(s.serverNodeId)+", access "+std::to_string(s.access)
                +", cipher "+(s.rabbit?"Rabbit":"RC4")+" + QuickLZ installed");
            {std::lock_guard<std::mutex> l(mutex_);setup_=s;}
            return;
        }
        if(++dropped_<=20)logWarn("Net::Connection",std::string("dropped ")+recordName(r.type)+" ("+std::to_string(r.type)+") before setup");
        return;
    }
    std::lock_guard<std::mutex> l(mutex_);inbound_.push_back(r);
}
// ======================================================================= ConnectionManagerModule (main thread)
ConnectionManagerModule::ConnectionManagerModule(Application& app):Module(app,"ConnectionManager"){}
ConnectionManagerModule::~ConnectionManagerModule(){shutdown();}
uint64_t ConnectionManagerModule::cmGuid()const{return guidOf(app_.nodeId,1800,2);}
bool ConnectionManagerModule::init(const XmlNode*){
    // 00a46ec0: the client opens the launcher's mapping (consumer); being the creator means "no lobby".
    SetLastError(0);
    HANDLE m=CreateFileMappingA(INVALID_HANDLE_VALUE,nullptr,PAGE_READWRITE,0,0x110,"SFLOBBY_LOGININFO_DATA");
    if(!m){logError("ConnectionManager","CreateFileMapping(SFLOBBY_LOGININFO_DATA) failed");return false;}
    const bool existed=GetLastError()==ERROR_ALREADY_EXISTS;
    if(!existed){CloseHandle(m);logError("ConnectionManager","no lobby: SFLOBBY_LOGININFO_DATA was not created by a launcher (use tools\\launch_client64.ps1 -Mode Client)");return false;}
    auto* v=static_cast<uint8_t*>(MapViewOfFile(m,FILE_MAP_ALL_ACCESS,0,0,0));
    if(!v){CloseHandle(m);logError("ConnectionManager","MapViewOfFile failed");return false;}
    if(get32(v)!=0x00010000u){UnmapViewOfFile(v);CloseHandle(m);logError("ConnectionManager","lobby block has a wrong magic");return false;}
    HANDLE ev=OpenEventA(EVENT_ALL_ACCESS,FALSE,"SFLOBBY_LOGININFO_EVENT");
    if(!ev){UnmapViewOfFile(v);CloseHandle(m);logError("ConnectionManager","no lobby: SFLOBBY_LOGININFO_EVENT missing");return false;}
    mapping_=m;view_=v;event_=ev;
    uint8_t block[0x110];std::memcpy(block,v,sizeof block);
    lobby_.present=true;lobby_.value04=get32(block+4);lobby_.characterId=get32(block+8);
    std::memcpy(lobby_.ip,block+0x14,4);lobby_.port=get32(block+0x18);
    lobby_.token=cstr(block+0x1c,40);lobby_.name=cstr(block+0x48,63);
    {std::string password=cstr(block+0xcc,68);lobby_.secret=secretFromPassword(password);SecureZeroMemory(password.data(),password.size());}
    SecureZeroMemory(block,sizeof block);
    if(const char* why=frontendRefusal(lobby_.ip)){logError("ConnectionManager","lobby Frontend address "+ipText(lobby_.ip)+" refused: "+why);return false;}
    if(!lobby_.port || lobby_.port>65535){logError("ConnectionManager","lobby Frontend port invalid");return false;}
    if(lobby_.name.empty()){logError("ConnectionManager","lobby account name empty");return false;}
    app_.characterId=lobby_.characterId;
    if(lobby_.value04)logInfo("ConnectionManager","lobby @0x04 = "+std::to_string(lobby_.value04)+" (meaning unknown, not used)");
    logInfo("ConnectionManager","lobby: account '"+lobby_.name+"', CharacterID "+std::to_string(lobby_.characterId)+(lobby_.characterId?"":" (character creation)")
        +", Frontend "+ipText(lobby_.ip)+":"+std::to_string(lobby_.port)+(loopbackOnly()?" (DF64_LOOPBACK_ONLY)":""));
    if(lobby_.characterId)releaseLobby();
    conn_=std::make_unique<NetConnection>(lobby_);
    lobby_.secret.assign(lobby_.secret.size(),'\0');
    return true;
}
void ConnectionManagerModule::releaseLobby(){   // 00a46fc0 / 00a37930 [I]: SetEvent = "block consumed", then close
    if(event_){SetEvent(static_cast<HANDLE>(event_));CloseHandle(static_cast<HANDLE>(event_));event_=nullptr;logInfo("ConnectionManager","lobby block released");}
    if(view_){UnmapViewOfFile(view_);view_=nullptr;}
    if(mapping_){CloseHandle(static_cast<HANDLE>(mapping_));mapping_=nullptr;}
}
bool ConnectionManagerModule::canChangeState(int s){
    // 1 -> 2 needs NodeID (2008) and RequiredNodes; the client counts only itself, so RequiredNodes is satisfied once
    // connected (NETWORK_SPEC.md 2.1).
    if(s==2)return setupApplied_;
    return true;
}
void ConnectionManagerModule::changeState(int s){   // changeState(1) starts the TCP connect (00a74d90 -> 00a7a940)
    if(s==1 && !started_ && conn_){started_=true;conn_->start();}
}
void ConnectionManagerModule::shutdown(){
    if(conn_){conn_->stop();
        logInfo("ConnectionManager","sent "+std::to_string(sent_)+", received "+std::to_string(received_)+", posted "+std::to_string(posted_)+", decode failures "+std::to_string(decodeFailures_)
            +", not for me "+std::to_string(notForMe_)+", bytes in "+std::to_string(conn_->stats.bytesIn.load())+", out "+std::to_string(conn_->stats.bytesOut.load()));
        conn_.reset();}
    releaseLobby();
}
void ConnectionManagerModule::tick(const GameClock& clock){
    if(!conn_)return;
    if(auto s=conn_->takeSetup()){
        app_.serverNodeId=s->serverNodeId;
        if(s->access<=16)app_.accessLevel=int(s->access);else logWarn("ConnectionManager","access level out of range: "+std::to_string(s->access));
        if(!s->text.empty())logInfo("ConnectionManager","2008 text '"+s->text+"'");
        app_.assignNodeId(s->nodeId);setupApplied_=true;
    }
    if(conn_->clockSynced())app_.clockSynced=true;
    conn_->extra(static_cast<uint32_t>(clock.frameTime>0?1.0/clock.frameTime:0));
    for(auto& r:conn_->takeInbound()){++received_;++receivedByType_[r.type];
        // One malformed record is logged and dropped like a decode failure; it must not end the tick (and the batch).
        try{route(r);}catch(const std::exception& e){
            ++decodeFailures_;
            if(decodeFailures_<=50)logError("ConnectionManager",std::string("record dropped: ")+recordName(r.type)+" ("+std::to_string(r.type)+"): "+e.what());
            Unimplemented::get().report("network route",r.type,recordName(r.type),e.what());
        }}
    sensorEvents();
    if(conn_->closed() && !closedReported_){
        closedReported_=true;
        const auto why=conn_->closeReason();
        logError("ConnectionManager","connection to the Frontend lost: "+why);
        app_.requestShutdown("connection lost: "+why);
    }
    if(clock.totalTime-lastStats_>=30){
        lastStats_=clock.totalTime;
        logInfo("ConnectionManager","stats: sent "+std::to_string(sent_)+", received "+std::to_string(received_)+", posted "+std::to_string(posted_)+", decode failures "
            +std::to_string(decodeFailures_)+", rtt "+std::to_string(conn_->stats.lastRtt.load())+" ms, bytes in "+std::to_string(conn_->stats.bytesIn.load())+" out "+std::to_string(conn_->stats.bytesOut.load())
            +"; sent by type: "+typeCounts(sentByType_)+"; received by type: "+typeCounts(receivedByType_));
    }
}
std::string ConnectionManagerModule::typeCounts(const std::map<uint16_t,uint64_t>& m)const{
    std::vector<std::pair<uint64_t,uint16_t>> v;for(const auto& [t,n]:m)v.push_back({n,t});
    std::sort(v.rbegin(),v.rend());std::string out;
    for(size_t i=0;i<v.size() && i<16;++i)out+=(i?" ":"")+std::string(recordName(v[i].second))+"/"+std::to_string(v[i].second)+"="+std::to_string(v[i].first);
    return out.empty()?"-":out;
}
void ConnectionManagerModule::route(const NetRecord& r){
    if(r.type==types::stateChangeQuery){   // 00a7cb20: answer u8 canChangeState(state), u32 state
        const uint32_t s=get32(r.payload.data()+1);
        NetRecord a;a.type=types::stateChangeQuery;a.src=cmGuid();a.dst=r.src;a.payload.resize(5);
        a.payload[0]=s<=7 && app_.canChangeState(int(s))?1:0;put32(a.payload.data()+1,s);
        conn_->send(std::move(a));return;
    }
    if(r.type==types::deliveryError){Unimplemented::get().report("network",r.type,"DeliveryError","2012 layout unknown; logged and dropped");return;}
    if(r.type==types::posData){Unimplemented::get().report("network",r.type,"PosData","type 1 delta decoder 00a758e0 not implemented (dfhost sends 404 jwu instead)");return;}
    if(r.type>=2000){logWarn("ConnectionManager",std::string("unexpected transport record ")+recordName(r.type));return;}
    // RouteManager 00a85190: drop records whose destination node is not ours.
    if(r.dst && uint32_t(r.dst>>48)!=app_.nodeId){if(++notForMe_<=20)logWarn("ConnectionManager","Received a packet not for me: "+std::string(recordName(r.type))+" to "+guidText(r.dst));return;}
    RecordPtr rec;
    try{
        const uint8_t* p=r.payload.data();const uint8_t* end=p+r.payload.size();
        rec=readStream(r.type,p,end,false);
        if(p!=end && decodeFailures_<50)logWarn("ConnectionManager",std::string(rec->name())+": "+std::to_string(end-p)+" trailing payload bytes");
    }catch(const std::exception& e){
        ++decodeFailures_;
        if(decodeFailures_<=50)logError("ConnectionManager",std::string("PacketConverter failed for ")+recordName(r.type)+" ("+std::to_string(r.type)+", "+std::to_string(r.payload.size())+" bytes): "+e.what());
        Unimplemented::get().report("network decode",r.type,recordName(r.type),e.what());
        return;
    }
    if(rec->desc->headerCount>=1)rec->header[0]=r.src;
    if(rec->desc->headerCount==2)rec->header[1]=r.dst;
    if(r.dst==cmGuid() || r.type==0x36 || r.type==0xb5 || r.type==0xe8 || r.type==0x15e){
        try{local(rec);}catch(const std::exception& e){++decodeFailures_;logError("ConnectionManager",std::string("local control record failed: ")+e.what());}
        return;}
    if(r.type==234){   // 265 fjo kick/refusal to (C,1800,1): consumed natively by the original
        const int ml=rec->fieldIndex("ml");const auto text=ml>=0?getString(*rec,size_t(ml)):std::nullopt;
        logError("ConnectionManager","login refused / kicked by the server: "+(text?*text:std::string("(no reason)")));
        app_.requestShutdown("kicked by the server");return;
    }
    if(app_.java && app_.java->post(*rec))++posted_;
}
void ConnectionManagerModule::deliver(const RecordPtr& r){
    const uint64_t dst=r->desc->headerCount==2?r->header[1]:0;
    if(uint32_t(dst>>48)==app_.nodeId){if(app_.java && app_.java->post(*r))++posted_;return;}
    Bytes payload;writeStream(*r,payload,false);
    NetRecord n;n.type=r->id;n.src=r->desc->headerCount>=1?r->header[0]:0;n.dst=dst;n.payload=std::move(payload);
    ++sentByType_[n.type];conn_->send(std::move(n));++sent_;
}
void ConnectionManagerModule::local(const RecordPtr& r){   // 00a7c690
    if(r->id!=0x36){Unimplemented::get().report("connection manager",r->id,r->name(),"statistics/delay/admin control record logged and ignored");return;}
    // 266 bsu (FUN_00a7cbf0): awN 0 add, 1 update, 2 delete; responses 267 fjm to the request's from GUID.
    const auto idx=[&](const char* n){const int i=r->fieldIndex(n);if(i<0)throw ProxyError(std::string("bsu field missing: ")+n);return size_t(i);};
    const int action=int(getInt(*r,idx("awN")));const int node=int(getInt(*r,idx("NodeID")));const int interval=int(getInt(*r,idx("cOK")));
    const uint64_t pt=getGuid(*r,idx("pt")).value_or(0),ab=getGuid(*r,idx("ab")).value_or(0),from=r->header[0];
    bool ok=false;uint64_t sensor=0;
    const bool alive=conn_ && !conn_->closed();
    if(action==0){
        if(interval>=100 && alive){
            sensor=guidOf(app_.nodeId,1801,nextSensor_++);ok=true;
            Sensor s;s.guid=sensor;s.target=from;s.interval=interval;s.next=conn_->nowMs()+interval;s.lastSample=conn_->nowMs();
            s.lastIn=conn_->stats.bytesIn;s.lastOut=conn_->stats.bytesOut;sensors_.push_back(s);
        }
    }else if(action==1){
        auto it=std::find_if(sensors_.begin(),sensors_.end(),[&](const Sensor& s){return s.guid==ab;});
        sensor=ab;
        if(it==sensors_.end())logWarn("ConnectionManager","Couldn't find a sensor with guid "+guidText(ab));
        else if(node!=0 && uint32_t(node)!=app_.nodeId)logWarn("ConnectionManager","sensor update for another node not supported");
        else if(interval<100)logWarn("ConnectionManager","Interval to low");
        else{it->interval=interval;ok=true;}
    }else if(action==2){
        sensor=ab;sensors_.erase(std::remove_if(sensors_.begin(),sensors_.end(),[&](const Sensor& s){return s.guid==ab;}),sensors_.end());
    }else{logWarn("ConnectionManager","Invalid SFMiddlewareConnectionSensorRequest Action");return;}
    logInfo("ConnectionManager","266 bsu action "+std::to_string(action)+" interval "+std::to_string(interval)+" from "+guidText(from)+" -> sensor "+guidText(sensor)+(ok?" ok":" refused"));
    if(!from || from==~uint64_t(0))return;
    auto a=makeRecord(327);   // 267 fjm
    a->header[0]=cmGuid();a->header[1]=from;
    setValue<uint64_t>(*a,size_t(a->fieldIndex("pt")),pt);setValue<uint64_t>(*a,size_t(a->fieldIndex("ab")),sensor);setInt(*a,size_t(a->fieldIndex("fm")),ok?1:0);
    deliver(a);
}
void ConnectionManagerModule::sensorEvents(){   // FUN_00a7c190
    if(sensors_.empty() || !conn_)return;
    const int64_t now=conn_->nowMs();const bool alive=!conn_->closed();
    for(auto& s:sensors_){
        if(now<s.next)continue;
        s.next=now+s.interval;
        auto e=makeRecord(171);   // 268 dgc
        e->header[0]=cmGuid();e->header[1]=s.target;
        const auto set=[&](const char* n,int64_t v){setInt(*e,size_t(e->fieldIndex(n)),v);};
        if(alive){
            const uint64_t in=conn_->stats.bytesIn,out=conn_->stats.bytesOut;const int64_t dt=std::max<int64_t>(1,now-s.lastSample);
            set("eqm",int64_t((in-s.lastIn)*1000/uint64_t(dt)));set("eqn",int64_t((out-s.lastOut)*1000/uint64_t(dt)));
            s.lastIn=in;s.lastOut=out;s.lastSample=now;
            set("eqq",int64_t(conn_->stats.peerExtra.load()));
            const int64_t sent=conn_->stats.pingSentMs.load(),last=std::max<int64_t>(0,conn_->stats.lastRtt.load());
            set("eqo",sent?std::max(last,now-sent):last);
            set("eqr",conn_->stats.minRtt.load());set("eqp",conn_->stats.stabilizedRtt.load());
        }else for(const char* n:{"eqm","eqn","eqq","eqo","eqr","eqp"})set(n,-1);
        setValue<uint64_t>(*e,size_t(e->fieldIndex("ab")),s.guid);
        deliver(e);
    }
}
void ConnectionManagerModule::send(const RecordPtr& r){
    if(!conn_)return;
    if(r->id==0x1e5 && app_.characterId==0 && event_)releaseLobby();   // 00a36cd0 -> 00a37930 on the first 264 bna [G/I]
    const uint64_t dst=r->desc->headerCount==2?r->header[1]:0;
    if(dst && dst==cmGuid()){
        try{local(r);}catch(const std::exception& e){logError("ConnectionManager",std::string("local control record failed: ")+e.what());}
        return;
    }
    try{
        Bytes payload;writeStream(*r,payload,false);
        NetRecord n;n.type=r->id;n.src=r->desc->headerCount>=1?r->header[0]:0;n.dst=dst;n.payload=std::move(payload);
        ++sentByType_[n.type];conn_->send(std::move(n));++sent_;
    }catch(const std::exception& e){logError("ConnectionManager",std::string("Couldn't pack ")+r->name()+": "+e.what());}
}
}
