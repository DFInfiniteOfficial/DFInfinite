#pragma once
// Chunk E: Net::ClientConnectionManager / ConnectionEstablisher / RouteManager of the x64 SFMiddleWare for client mode
// run(1) (NETWORK_SPEC.md). One connection to the Frontend, endpoint and credentials from the launcher's lobby block
// SFLOBBY_LOGININFO_DATA (00a46ec0). Socket I/O, the transport handshake, ping/pong/TimeSync and the manglers run on a
// dedicated I/O thread (the original polls a non-blocking socket; a thread keeps pings answered while Java loads levels
// [deviation, timing only]); application records cross to the main thread through queues.
#include "mw_app.hpp"
#include "net_codec.hpp"
#include "game_clock.hpp"
#include <atomic>
#include <condition_variable>
#include <thread>
namespace df64::mw {
// Lobby block (NETWORK_SPEC.md 1.2). The password is hashed to SECRET at read time and never stored.
struct LobbyInfo {
    bool present=false;
    uint32_t value04=0,characterId=0;
    uint8_t ip[4]{};uint32_t port=0;
    std::string token,name,secret;
};

class NetConnection {
public:
    struct Setup {uint32_t nodeId=0,serverNodeId=0,access=0;std::string text;bool rabbit=false;};
    struct Stats {
        std::atomic<uint64_t> bytesIn{0},bytesOut{0};
        std::atomic<int64_t> lastRtt{-1},minRtt{-1},stabilizedRtt{-1},pingSentMs{0};
        std::atomic<uint32_t> peerExtra{0};
    };
    explicit NetConnection(const LobbyInfo& lobby);
    ~NetConnection();
    void start();
    void stop();
    // main thread
    void send(net::NetRecord r);                      // application record (held until conn state 3)
    std::vector<net::NetRecord> takeInbound();
    std::optional<Setup> takeSetup();
    bool clockSynced()const{return synced_.load();}
    int64_t gameTimeMs()const;                        // 0 before the first accepted TimeSync (wire: ping game time)
    double gameTimeSeconds()const;                    // same clock at microsecond precision (app clock, 00a55560)
    bool closed()const{return closed_.load();}
    std::string closeReason();
    int state()const{return state_.load();}           // -1 not connected, 0 after connect, 2 after 2007, 3 after 2008
    void extra(uint32_t v){extra_=v;}                 // app+0x190, sent in pings/pongs
    Stats stats;
    int64_t nowMs()const;                             // local monotonic clock of the connection
private:
    void run();
    void handleChunk(const uint8_t* p,size_t n);
    void handle(const net::NetRecord& r);
    void sendTransport(uint16_t type,const net::Bytes& payload);
    void writeBatches(const std::vector<net::NetRecord>& records);
    void writeRaw(const net::Bytes& bytes);
    void timers();
    void fail(const std::string& why);
    void addRtt(int64_t rtt);
    LobbyInfo lobby_;
    uintptr_t socket_=~uintptr_t(0);
    std::thread thread_;std::atomic<bool> stop_{false},closed_{false},synced_{false};std::atomic<int> state_{-1};
    std::atomic<int64_t> offset_{0};std::atomic<uint32_t> extra_{0};
    std::mutex mutex_;std::vector<net::NetRecord> outbound_,inbound_;std::optional<Setup> setup_;std::string closeReason_;
    // I/O thread only
    net::SendMangler sendMangler_;net::RecvMangler recvMangler_;net::RecordDecoder decoder_;
    bool peerInit_=false,setupRequested_=false;uint32_t peerNodeId_=0,ownNodeId_=0;
    uint8_t nonce_[16]{};std::array<uint8_t,20> digest_{};bool haveNonce_=false;
    struct PingEntry {uint32_t id=0;uint64_t time=0,localGame=0;int64_t recvMs=0;};
    std::array<PingEntry,200> ring_{};size_t ringPos_=0;bool ringFull_=false;
    uint32_t pingId_=0,outstanding_=0;int64_t lastPing_=0,lastFlush_=0;
    std::array<int64_t,180> rttWindow_{};size_t rttCount_=0,rttPos_=0;int64_t rttSum_=0;uint64_t pongs_=0,dropped_=0;
    std::chrono::steady_clock::time_point epoch_;
    TimeSyncFilter timeSync_;                          // I/O thread only (00a59ff0 / 00a5a360)
};

// Net::ClientConnectionManager + ConnectionEstablisher + RouteManager as one module (module order position 2).
class ConnectionManagerModule final : public Module {
public:
    explicit ConnectionManagerModule(Application& app);
    ~ConnectionManagerModule()override;
    bool init(const XmlNode* config)override;
    bool canChangeState(int s)override;
    void changeState(int s)override;
    void tick(const GameClock& clock)override;
    void shutdown()override;
    void send(const RecordPtr& r);                     // ClientModule::route for roots 0x188/0x40 (appType 1)
    bool clockSynced()const{return conn_ && conn_->clockSynced();}
    int64_t gameTimeMs()const{return conn_?conn_->gameTimeMs():0;}
    double gameTimeSeconds()const{return conn_?conn_->gameTimeSeconds():0;}
    uint64_t cmGuid()const;                            // (C,1800,2)
private:
    struct Sensor {uint64_t guid=0,target=0;int interval=0;int64_t next=0;uint64_t lastIn=0,lastOut=0;int64_t lastSample=0;};
    void route(const net::NetRecord& r);               // RouteManager 00a85190
    void local(const RecordPtr& r);                    // CM control handler 00a7c690
    void deliver(const RecordPtr& r);                  // to Java (own node) or the wire
    void sensorEvents();
    void releaseLobby();
    LobbyInfo lobby_;
    void* mapping_=nullptr;void* view_=nullptr;void* event_=nullptr;
    std::unique_ptr<NetConnection> conn_;
    bool started_=false,setupApplied_=false,closedReported_=false;
    std::vector<Sensor> sensors_;uint32_t nextSensor_=1;
    uint64_t sent_=0,received_=0,posted_=0,decodeFailures_=0,notForMe_=0;double lastStats_=0;
    std::map<uint16_t,uint64_t> sentByType_,receivedByType_;   // per proxy id, for the stats line (test evidence)
    std::string typeCounts(const std::map<uint16_t,uint64_t>& m)const;
};
}
