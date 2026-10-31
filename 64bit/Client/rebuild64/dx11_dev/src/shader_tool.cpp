#include <d3dcompiler.h>
#include <d3d11shader.h>
#include <wrl/client.h>
#include <filesystem>
#include <fstream>
#include <iostream>
#include <map>
#include <stdexcept>
#include <string>
#include <vector>
namespace {
using Microsoft::WRL::ComPtr;
std::vector<char> read(const std::filesystem::path& path){
 std::ifstream input(path,std::ios::binary);if(!input)throw std::runtime_error("shader input missing");
 return {std::istreambuf_iterator<char>(input),std::istreambuf_iterator<char>()};
}
class Includes final:public ID3DInclude{
 std::filesystem::path root_;std::map<const void*,std::vector<char>> opened_;
public:
 explicit Includes(std::filesystem::path root):root_(std::move(root)){}
 HRESULT STDMETHODCALLTYPE Open(D3D_INCLUDE_TYPE,LPCSTR name,LPCVOID,LPCVOID* data,UINT* size)override{
  try{const std::filesystem::path relative(name);if(relative.has_parent_path()||relative.is_absolute())return E_INVALIDARG;
   auto bytes=read(root_/relative);if(bytes.empty()||bytes.size()>UINT_MAX)return E_FAIL;
   *size=static_cast<UINT>(bytes.size());*data=bytes.data();opened_.emplace(*data,std::move(bytes));return S_OK;
  }catch(...){return E_FAIL;}
 }
 HRESULT STDMETHODCALLTYPE Close(LPCVOID data)override{return opened_.erase(data)?S_OK:E_INVALIDARG;}
};
void write(const std::filesystem::path& path,ID3DBlob* blob){std::ofstream output(path,std::ios::binary);if(!output)throw std::runtime_error("shader output unavailable");output.write(static_cast<const char*>(blob->GetBufferPointer()),static_cast<std::streamsize>(blob->GetBufferSize()));if(!output)throw std::runtime_error("shader output failed");}
void reflect(const std::vector<char>& bytes,const std::filesystem::path& path){
 ComPtr<ID3D11ShaderReflection> reflection;
 if(FAILED(D3DReflect(bytes.data(),bytes.size(),__uuidof(ID3D11ShaderReflection),&reflection)))throw std::runtime_error("shader reflection failed");
 D3D11_SHADER_DESC desc{};reflection->GetDesc(&desc);std::ofstream out(path);if(!out)throw std::runtime_error("reflection output unavailable");
 out<<"{\"constant_buffers\":[";
 for(UINT i=0;i<desc.ConstantBuffers;++i){auto* buffer=reflection->GetConstantBufferByIndex(i);D3D11_SHADER_BUFFER_DESC b{};buffer->GetDesc(&b);if(i)out<<',';
  out<<"{\"name\":\""<<b.Name<<"\",\"size\":"<<b.Size<<",\"variables\":[";
  for(UINT j=0;j<b.Variables;++j){auto* variable=buffer->GetVariableByIndex(j);D3D11_SHADER_VARIABLE_DESC v{};variable->GetDesc(&v);D3D11_SHADER_TYPE_DESC type{};variable->GetType()->GetDesc(&type);if(j)out<<',';
   out<<"{\"name\":\""<<v.Name<<"\",\"offset\":"<<v.StartOffset<<",\"size\":"<<v.Size<<",\"used\":"<<((v.uFlags&D3D_SVF_USED)?"true":"false")<<",\"class\":"<<type.Class<<",\"rows\":"<<type.Rows<<",\"columns\":"<<type.Columns<<",\"elements\":"<<type.Elements<<'}';}
  out<<"]}";
 }
 out<<"],\"resources\":[";for(UINT i=0;i<desc.BoundResources;++i){D3D11_SHADER_INPUT_BIND_DESC binding{};reflection->GetResourceBindingDesc(i,&binding);if(i)out<<',';out<<"{\"name\":\""<<binding.Name<<"\",\"type\":"<<binding.Type<<",\"slot\":"<<binding.BindPoint<<",\"count\":"<<binding.BindCount<<",\"dimension\":"<<binding.Dimension<<'}';}
 out<<']';
 for(const bool input:{true,false}){out<<",\""<<(input?"inputs":"outputs")<<"\":[";const UINT count=input?desc.InputParameters:desc.OutputParameters;
  for(UINT i=0;i<count;++i){D3D11_SIGNATURE_PARAMETER_DESC p{};if(input)reflection->GetInputParameterDesc(i,&p);else reflection->GetOutputParameterDesc(i,&p);if(i)out<<',';out<<"{\"semantic\":\""<<p.SemanticName<<"\",\"index\":"<<p.SemanticIndex<<",\"register\":"<<p.Register<<",\"mask\":"<<unsigned(p.Mask)<<",\"system_value\":"<<p.SystemValueType<<'}';}out<<']';}
 out<<"}\n";if(!out)throw std::runtime_error("reflection write failed");
}
}
int main(int argc,char** argv){try{
 if(argc!=4&&argc!=6)throw std::runtime_error("usage: shader_tool preprocess input output | shader_tool compile input output entry profile");
 const std::filesystem::path source=argv[2];auto bytes=read(source);
 if(std::string(argv[1])=="reflect"&&argc==4){reflect(bytes,argv[3]);return 0;}
 Includes includes(source.parent_path());ComPtr<ID3DBlob> result,errors;HRESULT status;
 if(std::string(argv[1])=="preprocess"&&argc==4)status=D3DPreprocess(bytes.data(),bytes.size(),source.filename().string().c_str(),nullptr,&includes,&result,&errors);
 else if(std::string(argv[1])=="compile"&&argc==6)status=D3DCompile(bytes.data(),bytes.size(),source.filename().string().c_str(),nullptr,&includes,argv[4],argv[5],D3DCOMPILE_ENABLE_BACKWARDS_COMPATIBILITY|D3DCOMPILE_OPTIMIZATION_LEVEL3,0,&result,&errors);
 else throw std::runtime_error("invalid shader tool operation");
 if(errors)std::cerr.write(static_cast<const char*>(errors->GetBufferPointer()),static_cast<std::streamsize>(errors->GetBufferSize()));
 if(FAILED(status))return 1;write(argv[3],result.Get());return 0;
}catch(const std::exception& error){std::cerr<<error.what()<<'\n';return 1;}}
