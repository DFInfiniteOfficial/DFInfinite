#pragma once
// 0x28f mesh swap acceptance (original 01321910 -> 01346710, material copy 0135b480): the original never compares the
// new mesh's skeleton with the old one; the container skeleton comes from the first mesh only (0135a5a0 -> 0135b020).
// Human/alfar/mirdain armour has 41 bones (hum_fLArmIKTarg at 35) against the 40-bone body, so an exact skeleton match
// hid armour the original showed (reports/code_review/hum_armour_bones.md). Accept an animated mesh whose skin bone
// mappings stay inside the current skeleton; the renderer keeps its own bone-index guards.
#include "../../native/static_mesh.hpp"
namespace df64 {
inline bool meshSwapCompatible(const StaticMesh& mesh,const StaticMesh& old){
    if(!mesh.animated)return false;
    for(const auto& sm:mesh.skinMaterials)for(const auto& b:sm.boneMapping)if(b[1]>=old.bones.size())return false;
    return true;
}
}
