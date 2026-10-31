#include "original_program.hpp"
#include <d3dcompiler.h>
#include <d3d11shader.h>
#include <cmath>
#include <cstring>
#include <memory>
#include <stdexcept>
#include <map>
#include <string_view>
namespace df64::dx11 {
namespace {
void check(HRESULT result,const char* reason){if(FAILED(result))throw std::runtime_error(reason);}
struct Variable {std::string semantic;UINT offset=0,size=0,rows=0,columns=0,elements=0;D3D_SHADER_VARIABLE_CLASS kind{};bool integer=false;};
struct Buffer {ComPtr<ID3D11Buffer> gpu;std::vector<uint8_t> bytes;std::vector<Variable> variables;UINT slot=0;bool dirty=true;};
struct Resource {std::string name;D3D_SHADER_INPUT_TYPE type{};UINT slot=0;};
struct Stage {std::vector<Buffer> buffers;std::vector<Resource> resources;};
Stage reflect(Device& device,const std::vector<uint8_t>& code,const std::vector<SemanticName>& semantics,bool integers){
 ComPtr<ID3D11ShaderReflection> reflection;check(D3DReflect(code.data(),code.size(),__uuidof(ID3D11ShaderReflection),&reflection),"original SM5 reflection");D3D11_SHADER_DESC desc{};check(reflection->GetDesc(&desc),"original SM5 description");Stage out;
 for(UINT i=0;i<desc.BoundResources;++i){D3D11_SHADER_INPUT_BIND_DESC resource{};check(reflection->GetResourceBindingDesc(i,&resource),"original SM5 resource");
  if(resource.BindCount!=1)throw std::runtime_error("original SM5 resource array not implemented");
  if(resource.Type==D3D_SIT_CBUFFER){auto* source=reflection->GetConstantBufferByName(resource.Name);D3D11_SHADER_BUFFER_DESC b{};check(source->GetDesc(&b),"original SM5 buffer");Buffer buffer;buffer.slot=resource.BindPoint;buffer.bytes.resize((b.Size+15u)&~15u);
   for(UINT j=0;j<b.Variables;++j){auto* field=source->GetVariableByIndex(j);D3D11_SHADER_VARIABLE_DESC v{};check(field->GetDesc(&v),"original SM5 variable");D3D11_SHADER_TYPE_DESC t{};check(field->GetType()->GetDesc(&t),"original SM5 type");
    if(v.StartOffset+uint64_t(v.Size)>buffer.bytes.size())throw std::runtime_error("original SM5 uniform bounds");
    if(v.DefaultValue)std::memcpy(buffer.bytes.data()+v.StartOffset,v.DefaultValue,v.Size);
    if(!(v.uFlags&D3D_SVF_USED))continue;
    std::string semantic=v.Name;for(const auto& name:semantics)if(name.variable==v.Name){semantic=name.semantic;break;}
    // Opt-in integer scalars (vs_1_1 "const int" uniforms, e.g. particle NumTextures): SM1 has no integer registers,
    // D3DX SetInt stores the value; SM5 keeps an int32 that ints() writes. Other effects keep refusing them.
    const bool integer=integers&&t.Type==D3D_SVT_INT&&t.Class==D3D_SVC_SCALAR&&!t.Elements;
    if(t.Type!=D3D_SVT_FLOAT&&!integer)throw std::runtime_error("original SM5 nonfloat uniform not implemented");
    buffer.variables.push_back({std::move(semantic),v.StartOffset,v.Size,t.Rows,t.Columns,t.Elements,t.Class,integer});
   }
   D3D11_BUFFER_DESC allocation{};allocation.ByteWidth=static_cast<UINT>(buffer.bytes.size());allocation.Usage=D3D11_USAGE_DEFAULT;allocation.BindFlags=D3D11_BIND_CONSTANT_BUFFER;check(device.device()->CreateBuffer(&allocation,nullptr,&buffer.gpu),"original SM5 uniform allocation");out.buffers.push_back(std::move(buffer));
  }else if(resource.Type==D3D_SIT_TEXTURE||resource.Type==D3D_SIT_SAMPLER)out.resources.push_back({resource.Name,resource.Type,resource.BindPoint});
  else throw std::runtime_error("original SM5 unsupported resource category");
 }
 return out;
}
}
struct OriginalProgram::Impl {
 ComPtr<ID3D11VertexShader> vertex;ComPtr<ID3D11PixelShader> pixel;Stage vs,ps;
 std::map<std::string,ComPtr<ID3D11ShaderResourceView>,std::less<>> textures;
 std::map<std::string,ComPtr<ID3D11SamplerState>,std::less<>> samplers;
 // PERF P4: every used variable of both stages, by semantic (VS first, declaration order = the old scan order).
 struct Ref {Buffer* buffer;const Variable* variable;};
 std::map<std::string,std::vector<Ref>,std::less<>> index;
 const std::vector<Ref>* find(std::string_view semantic)const{const auto f=index.find(semantic);return f==index.end()?nullptr:&f->second;}
 void build(){for(auto* stage:{&vs,&ps})for(auto& buffer:stage->buffers)for(const auto& v:buffer.variables)index[v.semantic].push_back({&buffer,&v});}
 // A cbuffer is uploaded again only when a write changed its bytes.
 static void write(Buffer& b,size_t offset,const void* data,size_t bytes){auto* at=b.bytes.data()+offset;if(std::memcmp(at,data,bytes)){std::memcpy(at,data,bytes);b.dirty=true;}}
};
OriginalProgram::OriginalProgram(Device& device,const std::vector<uint8_t>& vertex,const std::vector<uint8_t>& pixel,const std::vector<SemanticName>& semantics,bool integerUniforms):impl_(std::make_unique<Impl>()){
 impl_->vs=reflect(device,vertex,semantics,integerUniforms);impl_->ps=reflect(device,pixel,semantics,integerUniforms);impl_->build();
 check(device.device()->CreateVertexShader(vertex.data(),vertex.size(),nullptr,&impl_->vertex),"original SM5 vertex program");
 check(device.device()->CreatePixelShader(pixel.data(),pixel.size(),nullptr,&impl_->pixel),"original SM5 pixel program");
}
OriginalProgram::~OriginalProgram()=default;
OriginalProgram::Counters& OriginalProgram::counters(){static Counters c;return c;}
bool OriginalProgram::floats(std::string_view semantic,const float* values,size_t count){
 if(!values||!count)throw std::runtime_error("empty original uniform");for(size_t i=0;i<count;++i)if(!std::isfinite(values[i]))throw std::runtime_error("nonfinite original uniform");
 const auto* refs=impl_->find(semantic);if(!refs)return false;
 for(const auto& r:*refs){const auto& v=*r.variable;if(v.integer||v.elements||v.rows!=1||count!=v.columns||(v.kind!=D3D_SVC_SCALAR&&v.kind!=D3D_SVC_VECTOR))throw std::runtime_error("original float semantic type mismatch");}
 for(const auto& r:*refs)Impl::write(*r.buffer,r.variable->offset,values,count*sizeof(float));return true;
}
bool OriginalProgram::ints(std::string_view semantic,int32_t value){
 const auto* refs=impl_->find(semantic);if(!refs)return false;
 for(const auto& r:*refs){if(!r.variable->integer)throw std::runtime_error("original integer semantic type mismatch");Impl::write(*r.buffer,r.variable->offset,&value,sizeof value);}
 return true;
}
bool OriginalProgram::matrix(std::string_view semantic,const std::array<float,16>& values){
 for(auto f:values)if(!std::isfinite(f))throw std::runtime_error("nonfinite original matrix");
 const auto* refs=impl_->find(semantic);if(!refs)return false;
 for(const auto& r:*refs){const auto& v=*r.variable;if(v.elements||v.rows!=4||v.columns!=4||(v.kind!=D3D_SVC_MATRIX_ROWS&&v.kind!=D3D_SVC_MATRIX_COLUMNS))throw std::runtime_error("original matrix semantic type mismatch");}
 for(const auto& r:*refs){const auto& v=*r.variable;float packed[16];for(UINT row=0;row<4;++row)for(UINT c=0;c<4;++c)packed[v.kind==D3D_SVC_MATRIX_COLUMNS?c*4+row:row*4+c]=values[row*4+c];Impl::write(*r.buffer,v.offset,packed,sizeof packed);}
 return true;
}
namespace {
// Register layout of one reflected matrix-array element. D3D_SVC_MATRIX_COLUMNS stores one
// float4 register per column (lanes=rows); MATRIX_ROWS one register per row (lanes=columns).
// Every element starts on a register boundary; only the final register may be truncated.
struct MatrixArrayLayout {UINT registers=0,lanes=0;};
MatrixArrayLayout matrixArrayLayout(const Variable& v,size_t count){
 if(!v.elements||(v.kind!=D3D_SVC_MATRIX_ROWS&&v.kind!=D3D_SVC_MATRIX_COLUMNS)||!v.rows||!v.columns||v.rows>4||v.columns>4)throw std::runtime_error("original matrix array semantic type mismatch");
 if(count!=v.elements)throw std::runtime_error("original matrix array count mismatch");
 const bool columns=v.kind==D3D_SVC_MATRIX_COLUMNS;MatrixArrayLayout out{columns?v.columns:v.rows,columns?v.rows:v.columns};
 if(uint64_t(v.elements-1)*out.registers*16+uint64_t(out.registers-1)*16+out.lanes*4!=v.size)throw std::runtime_error("original matrix array reflected size mismatch");
 return out;
}
}
bool OriginalProgram::matrixArray(std::string_view semantic,const std::vector<std::array<float,16>>& values){
 if(values.empty())throw std::runtime_error("empty original matrix array");for(const auto& m:values)for(float f:m)if(!std::isfinite(f))throw std::runtime_error("nonfinite original matrix array");
 const auto* refs=impl_->find(semantic);if(!refs)return false;
 for(const auto& r:*refs){const auto& v=*r.variable;matrixArrayLayout(v,values.size());if(uint64_t(v.offset)+v.size>r.buffer->bytes.size())throw std::runtime_error("original matrix array bounds");}
 for(const auto& r:*refs){const auto& v=*r.variable;const auto layout=matrixArrayLayout(v,values.size());const bool columns=v.kind==D3D_SVC_MATRIX_COLUMNS;
  for(size_t e=0;e<values.size();++e)for(UINT row=0;row<v.rows;++row)for(UINT c=0;c<v.columns;++c){const size_t at=v.offset+e*layout.registers*16+(columns?c*16+row*4:row*16+c*4);Impl::write(*r.buffer,at,&values[e][row*4+c],sizeof(float));}}
 return true;
}
OriginalProgram::UniformShape OriginalProgram::shape(std::string_view semantic)const{
 UniformShape out;const auto* refs=impl_->find(semantic);if(!refs||refs->empty())return out;const auto& v=*refs->front().variable;
 out.found=true;out.matrix=v.kind==D3D_SVC_MATRIX_ROWS||v.kind==D3D_SVC_MATRIX_COLUMNS;out.rows=v.rows;out.columns=v.columns;out.elements=v.elements;
 return out;
}
void OriginalProgram::texture(std::string_view name,ID3D11ShaderResourceView* view){auto f=impl_->textures.find(name);if(f==impl_->textures.end())impl_->textures.emplace(std::string(name),view);else f->second=view;}
void OriginalProgram::bindTexture(ID3D11DeviceContext* context,std::string_view name,ID3D11ShaderResourceView* view){
 texture(name,view);if(!context||!view)return;
 for(const auto& r:impl_->vs.resources)if(r.type==D3D_SIT_TEXTURE&&r.name==name)context->VSSetShaderResources(r.slot,1,&view);
 for(const auto& r:impl_->ps.resources)if(r.type==D3D_SIT_TEXTURE&&r.name==name)context->PSSetShaderResources(r.slot,1,&view);
}
void OriginalProgram::sampler(std::string_view name,ID3D11SamplerState* state){auto f=impl_->samplers.find(name);if(f==impl_->samplers.end())impl_->samplers.emplace(std::string(name),state);else f->second=state;}
void OriginalProgram::fixedState(const render::EffectState& state,const std::array<float,4>& color){
 bool control=false,fogColor=false;for(const auto& buffer:impl_->ps.buffers)for(const auto& v:buffer.variables){control|=v.semantic=="DF64FixedControl";fogColor|=v.semantic=="DF64FixedFogColor";}
 if((state.alphaTest||state.fog)&&(!control||!fogColor))throw std::runtime_error("original shader lacks verified fixed-function wrapper");
 if(!control)return;
 if(state.alphaReference>255||static_cast<unsigned>(state.alphaCompare)>7)throw std::runtime_error("invalid original alpha comparison");
 const float values[]={state.alphaTest?1.f:0.f,static_cast<float>(state.alphaCompare),state.alphaReference/255.f,state.fog?1.f:0.f};
 // Validate fog input before either update so malformed state cannot partly configure a program.
 for(float value:color)if(!std::isfinite(value)||value<0||value>1)throw std::runtime_error("invalid original packed fog color");
 floats("DF64FixedControl",values,4);floats("DF64FixedFogColor",color.data(),4);
}
void OriginalProgram::bind(ID3D11DeviceContext* context){
 if(!context)throw std::runtime_error("missing original SM5 context");
 for(const auto* stage:{&impl_->vs,&impl_->ps})for(const auto& r:stage->resources){
  if(r.type==D3D_SIT_TEXTURE){auto found=impl_->textures.find(r.name);if(found==impl_->textures.end()||!found->second)throw std::runtime_error("original texture binding missing: "+r.name);}
  else{auto found=impl_->samplers.find(r.name);if(found==impl_->samplers.end()||!found->second)throw std::runtime_error("original sampler binding missing: "+r.name);}}
 auto& count=counters();++count.binds;
 context->VSSetShader(impl_->vertex.Get(),nullptr,0);context->PSSetShader(impl_->pixel.Get(),nullptr,0);
 for(bool vertex:{true,false}){auto& stage=vertex?impl_->vs:impl_->ps;
  for(auto& buffer:stage.buffers){if(buffer.dirty){context->UpdateSubresource(buffer.gpu.Get(),0,nullptr,buffer.bytes.data(),0,0);buffer.dirty=false;++count.uploads;count.uploadBytes+=buffer.bytes.size();}ID3D11Buffer* gpu=buffer.gpu.Get();if(vertex)context->VSSetConstantBuffers(buffer.slot,1,&gpu);else context->PSSetConstantBuffers(buffer.slot,1,&gpu);}
  for(const auto& r:stage.resources)if(r.type==D3D_SIT_TEXTURE){auto* view=impl_->textures.find(r.name)->second.Get();if(vertex)context->VSSetShaderResources(r.slot,1,&view);else context->PSSetShaderResources(r.slot,1,&view);}else{auto* sampler=impl_->samplers.find(r.name)->second.Get();if(vertex)context->VSSetSamplers(r.slot,1,&sampler);else context->PSSetSamplers(r.slot,1,&sampler);}
 }
}
}
