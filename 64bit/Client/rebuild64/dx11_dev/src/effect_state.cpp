#include "effect_state.hpp"
#include <algorithm>
#include <cctype>
#include <stdexcept>
#include <set>
namespace df64::render {
namespace {
std::string upper(std::string value){for(auto& c:value)c=static_cast<char>(std::toupper(static_cast<unsigned char>(c)));return value;}
std::string compact(std::string value){value.erase(std::remove_if(value.begin(),value.end(),[](unsigned char c){return std::isspace(c)!=0;}),value.end());return upper(std::move(value));}
bool boolean(const std::string& value){if(value=="TRUE"||value=="1")return true;if(value=="FALSE"||value=="0")return false;throw std::runtime_error("invalid original effect boolean");}
uint32_t integer(const std::string& value){size_t end=0;const auto number=std::stoull(value,&end,0);if(end!=value.size()||number>UINT32_MAX)throw std::runtime_error("invalid original effect integer");return static_cast<uint32_t>(number);}
EffectCompare comparison(const std::string& value){const char* names[]={"NEVER","LESS","EQUAL","LESSEQUAL","GREATER","NOTEQUAL","GREATEREQUAL","ALWAYS"};for(unsigned i=0;i<8;++i)if(value==names[i])return static_cast<EffectCompare>(i);throw std::runtime_error("unsupported original compare: "+value);}
EffectStencilOp stencilOp(const std::string& value){const char* names[]={"KEEP","ZERO","REPLACE","INCRSAT","DECRSAT","INVERT","INCR","DECR"};for(unsigned i=0;i<8;++i)if(value==names[i])return static_cast<EffectStencilOp>(i);throw std::runtime_error("unsupported original stencil operation: "+value);}
EffectBlend blend(const std::string& value){const char* names[]={"ZERO","ONE","SRCCOLOR","INVSRCCOLOR","SRCALPHA","INVSRCALPHA","DESTALPHA","INVDESTALPHA","DESTCOLOR","INVDESTCOLOR","SRCALPHASAT"};for(unsigned i=0;i<11;++i)if(value==names[i])return static_cast<EffectBlend>(i);throw std::runtime_error("unsupported original blend: "+value);}
}
EffectState resolveEffectState(const EffectAssignments& assignments,const EffectState& inherited){
 auto out=inherited;std::set<std::string> assigned;for(const auto& assignment:assignments){const auto key=upper(assignment.first),value=compact(assignment.second);if(!assigned.insert(key).second||value.empty())throw std::runtime_error("ambiguous/empty original pass assignment");
  if(key=="VERTEXSHADER"||key=="PIXELSHADER")continue;
  if(key=="ZENABLE")out.depth=boolean(value);
  else if(key=="ZWRITEENABLE")out.depthWrite=boolean(value);
  else if(key=="ZFUNC")out.depthCompare=comparison(value);
  else if(key=="ALPHABLENDENABLE")out.blend=boolean(value);
  else if(key=="SRCBLEND")out.sourceBlend=blend(value);
  else if(key=="DESTBLEND")out.destinationBlend=blend(value);
  else if(key=="ALPHATESTENABLE")out.alphaTest=boolean(value);
  else if(key=="ALPHAFUNC")out.alphaCompare=comparison(value);
  else if(key=="ALPHAREF"){out.alphaReference=integer(value);if(out.alphaReference>255)throw std::runtime_error("original alpha reference outside byte range");}
  else if(key=="FOGENABLE")out.fog=boolean(value);
  else if(key=="CULLMODE"){if(value=="NONE")out.cull=EffectCull::None;else if(value=="CW")out.cull=EffectCull::Clockwise;else if(value=="CCW")out.cull=EffectCull::CounterClockwise;else throw std::runtime_error("unsupported original cull mode");}
  else if(key=="FILLMODE"){if(value=="SOLID")out.wireframe=false;else if(value=="WIREFRAME")out.wireframe=true;else throw std::runtime_error("original point fill requires recovery");}
  else if(key=="COLORWRITEENABLE"){out.colorWriteMask=0;size_t first=0;while(first<value.size()){const auto last=value.find('|',first);const auto token=value.substr(first,last==std::string::npos?last:last-first);if(token=="RED")out.colorWriteMask|=1;else if(token=="GREEN")out.colorWriteMask|=2;else if(token=="BLUE")out.colorWriteMask|=4;else if(token=="ALPHA")out.colorWriteMask|=8;else{const auto numeric=integer(token);if(numeric>15)throw std::runtime_error("unsupported color write mask");out.colorWriteMask|=numeric;}if(last==std::string::npos)break;first=last+1;}}
  else if(key=="STENCILENABLE")out.stencil=boolean(value);
  else if(key=="TWOSIDEDSTENCILMODE")out.twoSidedStencil=boolean(value);
  else if(key=="STENCILREF"){out.stencilReference=integer(value);if(out.stencilReference>255)throw std::runtime_error("original stencil reference outside the 8-bit stencil plane");}
  else if(key=="STENCILMASK")out.stencilReadMask=integer(value);
  else if(key=="STENCILWRITEMASK")out.stencilWriteMask=integer(value);
  else if(key=="STENCILFUNC")out.stencilFaces.compare=comparison(value);
  else if(key=="STENCILFAIL")out.stencilFaces.fail=stencilOp(value);
  else if(key=="STENCILZFAIL")out.stencilFaces.depthFail=stencilOp(value);
  else if(key=="STENCILPASS")out.stencilFaces.pass=stencilOp(value);
  else if(key=="CCW_STENCILFUNC")out.counterClockwiseStencil.compare=comparison(value);
  else if(key=="CCW_STENCILFAIL")out.counterClockwiseStencil.fail=stencilOp(value);
  else if(key=="CCW_STENCILZFAIL")out.counterClockwiseStencil.depthFail=stencilOp(value);
  else if(key=="CCW_STENCILPASS")out.counterClockwiseStencil.pass=stencilOp(value);
  // Lighting/specular/Gouraud are fixed-function vertex states; original HLSL VS
  // supplies these outputs. Flat shading and point/dither states need evidence.
  else if(key=="LIGHTING"||key=="SPECULARENABLE"){boolean(value);}
  else if(key=="SHADEMODE"&&value=="GOURAUD"){}
  else throw std::runtime_error("unrecovered original pass state: "+assignment.first);
 }
 return out;
}
EffectState resolveEffectState(const EffectAssignments& assignments,const EffectIndexedAssignments& indexed,const EffectState& inherited){
 for(const auto& state:indexed)if(state.handler.empty())throw std::runtime_error("unrecovered original indexed pass state: "+state.name+"["+std::to_string(state.index)+"]");
 return resolveEffectState(assignments,inherited);
}
EffectState resolveEffectPassState(const EffectPass& pass,const EffectState& inherited){return resolveEffectState(pass.states,pass.indexed,inherited);}
}
