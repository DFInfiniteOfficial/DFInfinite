#include "shadow_geometry.hpp"
#include <iostream>
#include <map>
using namespace df64::lights;
int main(){try{int checks=0;auto check=[&](bool ok,const char* why){++checks;if(!ok)throw std::runtime_error(why);};
 const std::vector<ShadowV3> triangle{{0,0,0},{1,0,0},{0,1,0}};auto shape=shadowGeometry(triangle,{0,1,2},{0,1,2});
 check(shape.vertices.size()==6&&shape.indices.size()==24&&shape.patchFaces==1&&shape.boundaryEdges==3,"original single triangle patch topology");
 check(shape.vertices[0].normal==ShadowV3{0,0,1}&&shape.vertices[3].normal[2]<0,"patch reverses facing");
 check(shape.indices==std::vector<uint32_t>{0,1,2,3,4,5,1,0,4,5,4,0,2,1,3,4,3,1,0,2,5,3,5,2},"original patch and connector winding");
 std::vector<ShadowV3> quad{{0,0,0},{1,0,0},{1,1,0},{0,1,0}};shape=shadowGeometry(quad,{0,1,2,0,2,3},{0,1,2,3});
 check(shape.sharedEdges==1&&shape.boundaryEdges==4&&shape.patchFaces==2&&shape.indices.size()==48,"original adjacent open triangles close boundary");
 const std::vector<ShadowV3> tetra{{0,0,0},{1,0,0},{0,1,0},{0,0,1}};shape=shadowGeometry(tetra,{0,2,1,0,1,3,0,3,2,1,2,3},{0,1,2,3});
 check(shape.boundaryEdges==0&&shape.sharedEdges==6&&shape.vertices.size()==12&&shape.indices.size()==48,"closed tetra volume has only connector quads");
 bool threw=false;try{(void)shadowGeometry(triangle,{0,1,5},{0,1,2});}catch(const std::invalid_argument&){threw=true;}check(threw,"invalid source index rejected");
 std::cout<<checks<<" shadow topology checks passed\n";return 0;
}catch(const std::exception& e){std::cerr<<e.what()<<'\n';return 1;}}
