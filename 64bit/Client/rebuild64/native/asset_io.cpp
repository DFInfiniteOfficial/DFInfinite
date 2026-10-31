#include "asset_io.hpp"
#include <windows.h>
#include <bcrypt.h>
#include <limits>
namespace df64 {
std::string sha256(const Bytes& bytes) {
    if(bytes.size()>std::numeric_limits<ULONG>::max()) throw std::runtime_error("hash input too large");
    BCRYPT_ALG_HANDLE algorithm=nullptr;
    if(BCryptOpenAlgorithmProvider(&algorithm,BCRYPT_SHA256_ALGORITHM,nullptr,0)<0)
        throw std::runtime_error("SHA256 provider unavailable");
    uint8_t hash[32]{};
    const auto status=BCryptHash(algorithm,nullptr,0,const_cast<PUCHAR>(bytes.data()),
                                 static_cast<ULONG>(bytes.size()),hash,32);
    BCryptCloseAlgorithmProvider(algorithm,0);
    if(status<0) throw std::runtime_error("SHA256 failed");
    std::string out; const char* hex="0123456789abcdef";
    for(auto b:hash) { out+=hex[b>>4]; out+=hex[b&15]; }
    return out;
}
}
