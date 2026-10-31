#pragma once
#include <cstdint>
namespace df64 {
// Original0127c100 invokes particle requests0127c310 before relation requests
// 0127c2a0, independent of arrival order. Recover only the tracer phase here;
// other original manager phase ordering is not yet reconstructed.
template<class Records,class Dispatch>
void dispatchTracerPhase(const Records& work,Dispatch&& dispatch){
    for(const auto& record:work)if(record->id!=uint16_t(0x127))dispatch(record);
    for(const auto& record:work)if(record->id==uint16_t(0x127))dispatch(record);
}
}
