#include "terrain.hpp"
#include <filesystem>
#include <fstream>
#include <iostream>
#include <iterator>
#include <stdexcept>
#include <string>
#include <cstring>
#include "df64_paths.hpp"

static void put(std::vector<uint8_t>& b, size_t p, uint32_t v) {
    for (size_t i = 0; i < 4; ++i) b.at(p+i) = static_cast<uint8_t>(v >> (i*8));
}
static void require(bool good, const char* why) { if (!good) throw std::runtime_error(why); }
static void rejects(const std::vector<uint8_t>& b) {
    try { df64::readTerrain(b); } catch (const std::runtime_error&) { return; }
    throw std::runtime_error("malformed terrain unexpectedly accepted");
}
static void test() {
    std::vector<uint8_t> b(24 + 32*3 + 4*3);
    put(b,0,0x45544653); put(b,4,1); put(b,8,3); put(b,12,3);
    put(b,24,0x3f800000); put(b,24+24,0x11223344); put(b,24+28,0xaabbccdd);
    put(b,120,0); put(b,124,1); put(b,128,2);
    auto t = df64::readTerrain(b);
    require(t.vertices.size()==3 && t.indices.size()==3, "geometry counts");
    require(t.vertices[0].position[0]==1.0f, "IEEE float preserved");
    require(t.vertices[0].blendWeights==0x11223344 && t.vertices[0].blendIndices==0xaabbccdd, "blend bytes preserved");
    require(t.indices[2]==2, "indices preserved");
    for (size_t n=0;n<b.size();++n) rejects(std::vector<uint8_t>(b.begin(),b.begin()+n));
    auto bad=b; put(bad,8,0xffffffff); rejects(bad);
    bad=b; put(bad,12,0xfffffffc); rejects(bad);
    bad=b; put(bad,4,2); rejects(bad);
    bad=b; put(bad,128,3); rejects(bad);
    bad=b; put(bad,24,0x7fc00000); rejects(bad);
    auto material=b;material.insert(material.begin()+24,28,0);put(material,16,1);put(material,20,1);
    put(material,24,2);put(material,28,0);put(material,32,7);put(material,36,1);put(material,48,3);
    auto parsed=df64::readTerrain(material);
    require(parsed.materials.size()==1 && parsed.materials[0].palette==std::vector<uint32_t>({0,7}),"terrain palette preserved");
    require(parsed.materials[0].ranges[0].faceCount==1 && parsed.materials[0].ranges[0].vertexCount==3,"terrain ranges preserved");
    for(size_t n=0;n<material.size();++n)rejects(std::vector<uint8_t>(material.begin(),material.begin()+n));
    for(auto offset:{16u,20u,24u,36u,40u,44u,48u}){bad=material;put(bad,offset,0xffffffff);rejects(bad);}
    bad=material;put(bad,44,1);put(bad,48,2);rejects(bad);
    bad=material;bad.insert(bad.begin()+52,4,0);rejects(bad);
    std::cout << "PASS SFTE reader: exact geometry/palette/ranges, 292 truncated prefixes, oversized counts, range/index and NaN rejection\n";
}
int wmain(int argc, wchar_t** argv) {
    try {
        static_assert(sizeof(void*)==8, "x64 only");
        if(argc==2 && std::wstring(argv[1])==L"--self-test") { test(); return 0; }
        if(argc!=3 || std::wstring(argv[1])!=L"--terrain") {
            std::cerr << "Usage: dfassets64 --self-test | --terrain <copied .ter file>\n"; return 2;
        }
        auto path=std::filesystem::canonical(argv[2]);
        auto root=std::filesystem::canonical(df64path::client());
        auto rel=path.lexically_relative(root);
        if(rel.empty() || *rel.begin()==L".." || path.extension()!=L".ter") throw std::runtime_error("Only isolated .ter assets may be read");
        const auto size=std::filesystem::file_size(path);
        if(size>256ULL*1024*1024) throw std::runtime_error("asset exceeds 256 MiB limit");
        std::ifstream f(path,std::ios::binary);
        if(!f) throw std::runtime_error("cannot open asset");
        std::vector<uint8_t> bytes(static_cast<size_t>(size));
        if(!f.read(reinterpret_cast<char*>(bytes.data()),static_cast<std::streamsize>(size))) throw std::runtime_error("short asset read");
        auto t=df64::readTerrain(bytes);
        auto lo=t.vertices[0].position, hi=lo;
        for(const auto& v:t.vertices) for(size_t i=0;i<3;++i) { if(v.position[i]<lo[i]) lo[i]=v.position[i]; if(v.position[i]>hi[i]) hi[i]=v.position[i]; }
        std::cout << "x64 SFTE: vertices=" << t.vertices.size() << " triangles=" << t.indices.size()/3 << " materialChunks=" << t.materialChunks << "\n";
        std::cout << "bounds=" << lo[0] << "," << lo[1] << "," << lo[2] << " to " << hi[0] << "," << hi[1] << "," << hi[2] << "\n";
        return 0;
    } catch(const std::exception& e) { std::cerr << e.what() << "\n"; return 1; }
}
