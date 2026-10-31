#include "graphics.hpp"
#include "asset_io.hpp"
#include "shadow_geometry.hpp"
#include <d3dx9.h>
#include <iostream>
#include <fstream>
#include <algorithm>
#include "df64_paths.hpp"
using namespace df64;
int main(){try{
 struct Window {HWND h=CreateWindowW(L"STATIC",L"DF64 original splat topology check",WS_OVERLAPPED,0,0,32,32,nullptr,nullptr,GetModuleHandleW(nullptr),nullptr);~Window(){if(h)DestroyWindow(h);}} window;
 ComPtr<IDirect3D9> api;api.Attach(Direct3DCreate9(D3D_SDK_VERSION));if(!api||!window.h)throw std::runtime_error("shadow probe device/window");
 D3DPRESENT_PARAMETERS pp{};pp.Windowed=TRUE;pp.SwapEffect=D3DSWAPEFFECT_DISCARD;pp.hDeviceWindow=window.h;pp.BackBufferWidth=32;pp.BackBufferHeight=32;
 ComPtr<IDirect3DDevice9> device;graphicsCheck(api->CreateDevice(0,D3DDEVTYPE_HAL,window.h,D3DCREATE_HARDWARE_VERTEXPROCESSING|D3DCREATE_FPU_PRESERVE,&pp,&device),"shadow probe device");
 struct Module {HMODULE h=LoadLibraryExW(L"d3dx9_32.dll",nullptr,LOAD_LIBRARY_SEARCH_SYSTEM32);~Module(){if(h)FreeLibrary(h);}} module;
 if(!module.h)throw std::runtime_error("original D3DX runtime missing");auto symbol=GetProcAddress(module.h,"D3DXLoadMeshFromXInMemory");decltype(&D3DXLoadMeshFromXInMemory) load=nullptr;std::memcpy(&load,&symbol,sizeof(load));if(!load)throw std::runtime_error("original mesh loader missing");
 int checks=0;auto check=[&](bool ok,const char* why){++checks;if(!ok)throw std::runtime_error(why);};
 for(const auto* name:{L"squirt_ball_04.x",L"squirt_ball_05.x"}){
  const auto data=readAsset(std::filesystem::path(df64path::data()/L"mesh")/name);ComPtr<ID3DXMesh> source,prepared;
  graphicsCheck(load(data.data(),static_cast<DWORD>(data.size()),D3DXMESH_MANAGED,device.Get(),nullptr,nullptr,nullptr,nullptr,&source),"load original splat mesh");
  graphicsCheck(source->CloneMeshFVF(D3DXMESH_MANAGED|D3DXMESH_32BIT,D3DFVF_XYZ|D3DFVF_NORMAL,device.Get(),&prepared),"shadow source declaration");
  std::vector<DWORD> adjacency(size_t(prepared->GetNumFaces())*3),representatives(prepared->GetNumVertices());
  graphicsCheck(prepared->GenerateAdjacency(.0001f,adjacency.data()),"original shadow adjacency");graphicsCheck(prepared->ConvertAdjacencyToPointReps(adjacency.data(),representatives.data()),"original point reps");
  lights::ShadowVertex* raw=nullptr;graphicsCheck(prepared->LockVertexBuffer(D3DLOCK_READONLY,reinterpret_cast<void**>(&raw)),"shadow source vertices");std::vector<lights::ShadowV3> positions;for(DWORD i=0;i<prepared->GetNumVertices();++i)positions.push_back(raw[i].position);prepared->UnlockVertexBuffer();
  DWORD* ix=nullptr;graphicsCheck(prepared->LockIndexBuffer(D3DLOCK_READONLY,reinterpret_cast<void**>(&ix)),"shadow source indices");std::vector<uint32_t> indices(ix,ix+size_t(prepared->GetNumFaces())*3);prepared->UnlockIndexBuffer();
  const auto geometry=lights::shadowGeometry(positions,indices,std::vector<uint32_t>(representatives.begin(),representatives.end()));
  check(geometry.boundaryEdges==static_cast<size_t>(std::count(adjacency.begin(),adjacency.end(),~DWORD(0))),"original D3DX boundary count preserved");
  check(geometry.patchFaces>0&&geometry.indices.size()>indices.size()&&geometry.vertices.size()>indices.size(),"actual open splats repaired with patch vertices");
  check(std::all_of(geometry.indices.begin(),geometry.indices.end(),[&](uint32_t i){return i<geometry.vertices.size();}),"final shadow indices bounded");
  check(std::all_of(geometry.vertices.begin(),geometry.vertices.end(),[](const auto& v){return std::all_of(v.normal.begin(),v.normal.end(),[](float x){return std::isfinite(x);});}),"finite generated face normals");
  std::wcout<<name<<L" source_faces="<<prepared->GetNumFaces()<<L" source_vertices="<<prepared->GetNumVertices()<<L" shared_edges="<<geometry.sharedEdges<<L" boundary_edges="<<geometry.boundaryEdges<<L" patch_faces="<<geometry.patchFaces<<L" final_faces="<<geometry.indices.size()/3<<L" final_vertices="<<geometry.vertices.size()<<L'\n';
 }
 std::cout<<checks<<" authored shadow topology checks passed (original D3DX import/adjacency, translated builder; no original binary pixel oracle)\n";return 0;
}catch(const std::exception& e){std::cerr<<e.what()<<'\n';return 1;}}
