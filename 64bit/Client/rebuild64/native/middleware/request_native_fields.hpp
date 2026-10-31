#pragma once
#include "proxy_runtime.hpp"
namespace df64::mw {
// JNI is a local request transfer, not writeStream. Original01307ce0 reads bxk
// transform values only for the masks below. Java lit.cmq removes with both null.
// Do not alter wire descriptors/nullability to accommodate unused native fields.
inline bool nativeFieldConsumed(const Record& r,const FieldDesc& field){
    if(r.id!=0x8c)return true;
    const std::string name=field.name;if(name!="DeltaPos"&&name!="dee")return true;
    const auto index=r.fieldIndex("deb");if(index<0)return true;
    const auto mask=static_cast<uint32_t>(getInt(r,static_cast<size_t>(index)));
    if(!(mask&1)&&(mask&0x20))return false;
    const bool modes=(mask&(1|0x200))!=0;
    if(name=="DeltaPos")return (mask&0x400)||(modes&&(mask&(0x40|0x100)));
    if(name=="dee")return (mask&0x800)||(modes&&(mask&0x80));
    return true;
}
}
