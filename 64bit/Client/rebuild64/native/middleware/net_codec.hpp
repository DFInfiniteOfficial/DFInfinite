#pragma once
// Chunk E network codec of the x64 SFMiddleWare (NETWORK_SPEC.md sections 3-6). Pure byte-level code, no sockets, no
// JNI, so it is unit-testable (dfnet_tests) and byte-comparable with the dfhost reference implementation
// (rebuild64\server\src\dfhost\net\{Handshake,RC4,Rabbit,QuickLZ,Mangler,RecordCodec}.java, which interoperated with the
// real 32-bit client). Original addresses (unpatched sfmiddleware.dll) are given per item.
#include <array>
#include <cstdint>
#include <memory>
#include <optional>
#include <stdexcept>
#include <string>
#include <vector>
namespace df64::net {
using Bytes=std::vector<uint8_t>;
struct CorruptData : std::runtime_error {using std::runtime_error::runtime_error;};

// ---------- SHA-1 (Utils::SHA1Hasher 0x00a8f130..0x00a8f2e0: standard constants, padding, big-endian output) ----------
class Sha1 {
    std::array<uint32_t,5> h_{};std::array<uint8_t,64> block_{};size_t used_=0;uint64_t total_=0;
    void compress(const uint8_t* b);
public:
    Sha1(){reset();}
    void reset();
    void update(const void* data,size_t n);
    void update(const std::string& s){update(s.data(),s.size());}
    std::array<uint8_t,20> final();          // does not reset (the original works on a copy)
    static std::array<uint8_t,20> of(const void* data,size_t n){Sha1 s;s.update(data,n);return s.final();}
};
std::string hexUpper(const uint8_t* p,size_t n);   // 0x00a8dff0 ('0'+n / '7'+n)
std::string hexLower(const uint8_t* p,size_t n);
// SECRET = 40 upper-case hex chars of SHA-1(password) (00a36450).
std::string secretFromPassword(const std::string& password);
// D = SHA1(N | SECRET | N | NAME | N) (00a76e40; the trailing N is the live-test correction, NETWORK_SPEC.md 4).
std::array<uint8_t,20> authDigest(const uint8_t nonce[16],const std::string& secret,const std::string& name);
struct SessionKeys {std::array<uint8_t,20> recv{},send{};};
// recv = SHA1(R16|NAME|N|SECRET|D) (client decrypt key), send = SHA1(R16|SECRET|N|NAME|D) (00a770c0).
SessionKeys deriveKeys(const uint8_t r16[16],const std::string& name,const std::string& secret,const uint8_t nonce[16],const std::array<uint8_t,20>& digest);

// ---------- stream ciphers (BufferManglerCipher<...>, one state per direction) ----------
struct Cipher {virtual ~Cipher()=default;virtual void process(uint8_t* p,size_t n)=0;virtual const char* name()const=0;};
class Rc4 final : public Cipher {   // Utils::StreamCipherRC4: KSA 0x00a99b60 (key[i % len]), PRGA 0x00a99d00, no discard
    uint8_t s_[256];uint8_t i_=0,j_=0;
public:
    Rc4(const uint8_t* key,size_t n);
    void process(uint8_t* p,size_t n)override;
    const char* name()const override{return "RC4";}
};
class Rabbit final : public Cipher {   // Utils::StreamCipherRabbit, sfmiddleware variant (0x00a9a190, 0x00a9a230, 0x00a99d80)
    uint32_t x_[8]{},c_[8]{},carry_=0;uint8_t ks_[16]{};int used_=16;bool extractFirst_;
    void nextState();void extract();
public:
    // dll=true: 20->16 byte key fold, counter mix c4..7^=c0..3; c0..3^=c4..7, extract-before-advance (NETWORK_SPEC 5.2).
    // dll=false: standard RFC 4503 key-only setup (test vectors only).
    Rabbit(const uint8_t* key,size_t n,bool dll=true);
    void process(uint8_t* p,size_t n)override;
    const char* name()const override{return extractFirst_?"Rabbit(sfmiddleware)":"Rabbit";}
};
std::unique_ptr<Cipher> makeCipher(bool rabbit,const std::array<uint8_t,20>& key);

// ---------- QuickLZ 1.5.0 level 1, streaming buffer 100000 (0x00a98b60/0x00a98690, 0x00a98cf0/0x00a988f0) ----------
namespace qlz {
constexpr size_t streamingBuffer=100000,hashValues=4096,maxBlock=16u*1024u*1024u;
size_t headerSize(uint8_t flags);
uint64_t sizeCompressed(const uint8_t* b);     // needs headerSize(b[0]) bytes
uint64_t sizeDecompressed(const uint8_t* b);
class Compressor {
    std::vector<uint8_t> stream_;size_t streamCounter_=0;
    std::array<uint32_t,hashValues> cache_{},offset_{};std::array<uint8_t,hashValues> counter_{};
    size_t core(const uint8_t* in,size_t inLen,size_t s0,size_t size,uint8_t* out,size_t d0);
public:
    explicit Compressor(size_t stream=streamingBuffer):stream_(stream){}
    Bytes compress(const uint8_t* src,size_t size);   // one complete block, header included
};
class Decompressor {
    std::vector<uint8_t> stream_;size_t streamCounter_=0;std::array<int32_t,hashValues> hash_{};
    void core(const uint8_t* blk,size_t csize,size_t hdr,uint8_t* out,size_t d0,size_t size);
    size_t updateHashUpto(const uint8_t* out,size_t outLen,long long lastHashed,long long max);
public:
    explicit Decompressor(size_t stream=streamingBuffer):stream_(stream){hash_.fill(-1);}
    // blk must hold exactly the block announced by its header.
    Bytes decompress(const uint8_t* blk,size_t avail);
};
}

// ---------- per-direction mangler chain (send = QuickLZ then cipher; receive = cipher then QuickLZ) ----------
class SendMangler {
    std::unique_ptr<qlz::Compressor> qlz_;std::unique_ptr<Cipher> cipher_;
public:
    void install(std::unique_ptr<qlz::Compressor> q,std::unique_ptr<Cipher> c){qlz_=std::move(q);cipher_=std::move(c);}
    bool active()const{return qlz_||cipher_;}
    Bytes mangle(const Bytes& batch);
};
class RecvMangler {
    std::unique_ptr<qlz::Decompressor> qlz_;std::unique_ptr<Cipher> cipher_;Bytes pending_;
public:
    void install(std::unique_ptr<qlz::Decompressor> q,std::unique_ptr<Cipher> c){qlz_=std::move(q);cipher_=std::move(c);}
    bool active()const{return qlz_||cipher_;}
    size_t pending()const{return pending_.size();}
    // Appends one received chunk; returns the plaintext record bytes that became available (throws CorruptData).
    Bytes mangle(const uint8_t* p,size_t n);
};

// ---------- record framing (Net::Packet 0x00a822e0, encoder 0x00a82ca0, decoder 0x00a825b0) ----------
namespace types {
constexpr uint16_t posData=1,initialize=2000,fatalError=2001,pingPong=2002,timeSync=2003,stateChangeQuery=2004,stateChange=2005,
    stateUpdate=2006,setupRequest=2007,setupResponse=2008,authRequest=2009,authResponse=2010,fileKey=2011,deliveryError=2012;
}
size_t fixedSize(uint16_t type);   // 0 = variable
const char* transportName(uint16_t type);
struct NetRecord {
    uint16_t type=0;uint64_t src=0,dst=0;Bytes payload;uint8_t flags=0;
};
constexpr size_t batchLimit=4500,batchReserve=21;
void encodeRecord(const NetRecord& r,Bytes& out);   // the client always writes 8-byte GUIDs (absent when 0)
// Packs records like 0x00a82ca0: append while batch empty or batch+payload+21 <= 4500.
std::vector<Bytes> encodeBatches(const std::vector<NetRecord>& records);
// Incremental decoder (records may span chunks). isDefined(type) gives the packet registry (transport + proxy ids).
class RecordDecoder {
    Bytes buf_;size_t start_=0;bool failed_=false;
public:
    void feed(const uint8_t* p,size_t n);
    size_t buffered()const{return buf_.size()-start_;}
    // Returns the next complete record, nullopt when more bytes are needed; throws CorruptData.
    std::optional<NetRecord> next(bool(*isDefined)(uint16_t));
    // Bytes buffered after the last complete record (used once at the 2008 plaintext/cipher boundary).
    Bytes takeRest();
};

// little-endian helpers
inline void put32(uint8_t* b,uint32_t v){for(int i=0;i<4;++i)b[i]=uint8_t(v>>(8*i));}
inline void put64(uint8_t* b,uint64_t v){for(int i=0;i<8;++i)b[i]=uint8_t(v>>(8*i));}
inline uint32_t get32(const uint8_t* b){return uint32_t(b[0])|uint32_t(b[1])<<8|uint32_t(b[2])<<16|uint32_t(b[3])<<24;}
inline uint64_t get64(const uint8_t* b){return uint64_t(get32(b))|uint64_t(get32(b+4))<<32;}
std::string cstr(const uint8_t* p,size_t max);   // NUL-bounded string of a fixed field
}
