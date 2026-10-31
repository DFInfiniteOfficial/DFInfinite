#pragma once
#include "static_mesh.hpp"
#include <cmath>
#include <algorithm>
namespace df64 {
using ActorMatrix=std::array<float,16>;
inline ActorMatrix actorMultiply(const ActorMatrix& a,const ActorMatrix& b){
    ActorMatrix out{};
    for(size_t row=0;row<4;++row)for(size_t column=0;column<4;++column){
        double value=0;for(size_t k=0;k<4;++k)value+=double(a[row*4+k])*b[k*4+column];
        out[row*4+column]=static_cast<float>(value);
    }
    return out;
}
inline ActorMatrix actorInverse(const ActorMatrix& input){
    double rows[4][8]{};
    for(size_t r=0;r<4;++r)for(size_t c=0;c<4;++c){rows[r][c]=input[r*4+c];rows[r][c+4]=r==c?1:0;}
    for(size_t c=0;c<4;++c){
        size_t pivot=c;for(size_t r=c+1;r<4;++r)if(std::abs(rows[r][c])>std::abs(rows[pivot][c]))pivot=r;
        if(!std::isfinite(rows[pivot][c]) || std::abs(rows[pivot][c])<1e-12)throw std::runtime_error("singular actor reference transform");
        for(size_t k=0;k<8;++k)std::swap(rows[c][k],rows[pivot][k]);
        const double scale=rows[c][c];for(auto& v:rows[c])v/=scale;
        for(size_t r=0;r<4;++r)if(r!=c){const double factor=rows[r][c];for(size_t k=0;k<8;++k)rows[r][k]-=factor*rows[c][k];}
    }
    ActorMatrix out{};for(size_t r=0;r<4;++r)for(size_t c=0;c<4;++c){out[r*4+c]=static_cast<float>(rows[r][c+4]);if(!std::isfinite(out[r*4+c]))throw std::runtime_error("invalid actor inverse");}
    return out;
}
// SF3DEngine 10326c90: root uses inverse quaternion, child uses authored quaternion.
// D3DXMatrixAffineTransformation(scale=1,center=null) does not normalize it.
inline ActorMatrix actorReferenceLocal(const ReferenceBone& bone,bool root){
    auto q=bone.rotation;
    for(auto f:q)if(!std::isfinite(f))throw std::runtime_error("non-finite actor quaternion");
    for(auto f:bone.position)if(!std::isfinite(f))throw std::runtime_error("non-finite actor position");
    const float norm=q[0]*q[0]+q[1]*q[1]+q[2]*q[2]+q[3]*q[3];
    if(!std::isfinite(norm)||norm<1e-12f)throw std::runtime_error("degenerate actor quaternion");
    if(root){for(size_t i=0;i<3;++i)q[i]=-q[i]/norm;q[3]/=norm;}
    const float x=q[0],y=q[1],z=q[2],w=q[3];
    return {1-2*(y*y+z*z),2*(x*y+z*w),2*(x*z-y*w),0,
        2*(x*y-z*w),1-2*(x*x+z*z),2*(y*z+x*w),0,
        2*(x*z+y*w),2*(y*z-x*w),1-2*(x*x+y*y),0,
        bone.position[0],bone.position[1],bone.position[2],1};
}
struct ActorReferencePose {std::vector<ActorMatrix> world,inverse;};
inline ActorReferencePose buildActorReferencePose(const std::vector<ReferenceBone>& bones){
    if(bones.empty() || bones[0].parent!=0)throw std::runtime_error("actor root absent");
    ActorReferencePose pose;pose.world.resize(bones.size());pose.inverse.resize(bones.size());
    std::vector<uint8_t> state(bones.size());
    for(size_t i=0;i<bones.size();++i){
        std::vector<size_t> chain;size_t j=i;
        while(!state[j]){
            if(bones[j].id!=j || bones[j].parent>=bones.size() || (j && bones[j].parent==j))throw std::runtime_error("invalid actor hierarchy");
            state[j]=1;chain.push_back(j);if(j==0)break;j=bones[j].parent;
        }
        if(j!=0 && state[j]==1)throw std::runtime_error("cyclic actor hierarchy");
        for(auto it=chain.rbegin();it!=chain.rend();++it){const auto index=*it;const auto local=actorReferenceLocal(bones[index],index==0);
            pose.world[index]=index==0?local:actorMultiply(local,pose.world[bones[index].parent]);
            pose.inverse[index]=actorInverse(pose.world[index]);state[index]=2;
        }
    }
    return pose;
}
}
