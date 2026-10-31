#pragma once
#include "binary_reader.hpp"
#include <filesystem>
#include <fstream>
#include <string>
#include "df64_paths.hpp"
namespace df64 {
inline std::filesystem::path isolatedPath(const std::filesystem::path& input) {
    const auto p=std::filesystem::canonical(input);
    const auto root=std::filesystem::canonical(df64path::client());
    const auto rel=p.lexically_relative(root);
    if(rel.empty() || *rel.begin()==L"..") throw std::runtime_error("path outside isolated workspace");
    return p;
}
inline Bytes readAsset(const std::filesystem::path& input) {
    const auto p=isolatedPath(input); const auto n=std::filesystem::file_size(p);
    if(n>256ULL*1024*1024) throw std::runtime_error("asset exceeds 256 MiB limit");
    std::ifstream f(p,std::ios::binary); Bytes bytes(static_cast<size_t>(n));
    if(!f || (n && !f.read(reinterpret_cast<char*>(bytes.data()),static_cast<std::streamsize>(n))))
        throw std::runtime_error("cannot read asset");
    return bytes;
}
std::string sha256(const Bytes& bytes);
inline std::string jsonString(const std::string& s) {
    std::string out="\"";
    const char* hex="0123456789abcdef";
    for(unsigned char c:s) {
        if(c=='"' || c=='\\') { out+='\\'; out+=static_cast<char>(c); }
        else if(c<32) { out+="\\u00"; out+=hex[c>>4]; out+=hex[c&15]; }
        else out+=static_cast<char>(c);
    }
    return out+'"';
}
}
