#pragma once
// API-independent translation of original shadow-volume topology builder01414050.
#include <array>
#include <cmath>
#include <cstdint>
#include <stdexcept>
#include <vector>
namespace df64::lights {
using ShadowV3=std::array<float,3>;
struct ShadowVertex {ShadowV3 position{},normal{};};
struct ShadowGeometry {std::vector<ShadowVertex> vertices;std::vector<uint32_t> indices;size_t sharedEdges=0,boundaryEdges=0,patchFaces=0;};
inline ShadowV3 shadowSub(const ShadowV3& a,const ShadowV3& b){return {a[0]-b[0],a[1]-b[1],a[2]-b[2]};}
inline ShadowV3 shadowCross(const ShadowV3& a,const ShadowV3& b){return {a[1]*b[2]-a[2]*b[1],a[2]*b[0]-a[0]*b[2],a[0]*b[1]-a[1]*b[0]};}
inline ShadowV3 shadowNormal(ShadowV3 a){const float n=std::sqrt(a[0]*a[0]+a[1]*a[1]+a[2]*a[2]);if(n==0)return {};for(auto& x:a)x/=n;return a;}
inline ShadowGeometry shadowGeometry(const std::vector<ShadowV3>& positions,const std::vector<uint32_t>& source,const std::vector<uint32_t>& representatives){
    if(source.empty()||source.size()%3||source.size()>300000||representatives.size()!=positions.size())throw std::invalid_argument("shadow topology input size");
    for(const auto& p:positions)for(float v:p)if(!std::isfinite(v))throw std::invalid_argument("nonfinite shadow vertex");
    for(auto i:source)if(i>=positions.size())throw std::invalid_argument("shadow source index");
    for(auto i:representatives)if(i>=positions.size())throw std::invalid_argument("shadow point representative");
    struct Edge {uint32_t a=0,b=0;std::array<uint32_t,2> first{},second{};bool matched=false;};
    ShadowGeometry out;out.vertices.reserve(source.size()*2);out.indices.reserve(source.size()*8);std::vector<Edge> edges;
    auto triangle=[&](uint32_t a,uint32_t b,uint32_t c){out.indices.insert(out.indices.end(),{a,b,c});};
    auto bridge=[&](const std::array<uint32_t,2>& a,const std::array<uint32_t,2>& b){triangle(a[1],a[0],b[0]);triangle(b[1],b[0],a[0]);};
    for(size_t face=0;face<source.size();face+=3){
        const auto base=static_cast<uint32_t>(out.vertices.size());const auto& a=positions[source[face]];const auto& b=positions[source[face+1]];const auto& c=positions[source[face+2]];
        const auto normal=shadowNormal(shadowCross(shadowSub(b,a),shadowSub(c,b)));
        out.vertices.insert(out.vertices.end(),{{a,normal},{b,normal},{c,normal}});triangle(base,base+1,base+2);
        for(uint32_t side=0;side<3;++side){
            const auto next=(side+1)%3;const uint32_t p=representatives[source[face+side]],q=representatives[source[face+next]];
            size_t found=0;while(found<edges.size()&&(edges[found].a!=q||edges[found].b!=p))++found;
            const std::array<uint32_t,2> vertices{base+side,base+next};
            if(found==edges.size())edges.push_back({p,q,vertices,{},false});
            else{bridge(edges[found].first,vertices);edges[found]=edges.back();edges.pop_back();++out.sharedEdges;}
        }
    }
    out.boundaryEdges=edges.size();
    //01414abf+: consume boundary edges in compacted table order; stitch a reversed patch
    //triangle across two adjoining edges, retaining their chord in the later entry.
    for(size_t i=0;i<edges.size();++i){
        auto& edge=edges[i];if(edge.matched){bridge(edge.first,edge.second);continue;}
        bool found=false;
        for(size_t j=i+1;j<edges.size();++j){auto& later=edges[j];if(later.matched)continue;
            const int matches=int(later.a==edge.b)+int(later.b==edge.a);
            if(matches==2){later.second=edge.first;later.matched=true;found=true;break;}
            if(matches!=1)continue;
            const Edge& a=later.a==edge.b?later:edge;const Edge& b=later.a==edge.b?edge:later;
            const auto base=static_cast<uint32_t>(out.vertices.size());
            const auto p=out.vertices[a.first[1]].position,q=out.vertices[b.first[1]].position,r=out.vertices[b.first[0]].position;
            //01414eca/01414eda normalize each edge separately, cross without normalizing again.
            const auto normal=shadowCross(shadowNormal(shadowSub(q,p)),shadowNormal(shadowSub(r,q)));
            out.vertices.insert(out.vertices.end(),{{p,normal},{q,normal},{r,normal}});triangle(base,base+1,base+2);
            bridge(b.first,{base+1,base+2});bridge(a.first,{base,base+1});
            if(later.a==edge.b)later.a=edge.a;else later.b=edge.b;
            later.first={base+2,base};++out.patchFaces;found=true;break;
        }
        if(!found)throw std::runtime_error("shadow boundary cannot be repaired by original adjacent-edge law");
    }
    return out;
}
}
