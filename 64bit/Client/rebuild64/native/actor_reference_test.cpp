#include "graphics.hpp"
#include "asset_io.hpp"
#include "actor_reference_pose.hpp"
#include <d3dx9.h>
#include <iostream>
#include "df64_paths.hpp"
namespace df64 {
void testActorReferencePose(){
    struct Runtime {HMODULE module=LoadLibraryExW(L"d3dx9_32.dll",nullptr,LOAD_LIBRARY_SEARCH_SYSTEM32);~Runtime(){if(module)FreeLibrary(module);}} runtime;
    if(!runtime.module)throw std::runtime_error("D3DX actor reference oracle unavailable");
    decltype(&D3DXMatrixAffineTransformation) affine=nullptr;decltype(&D3DXQuaternionInverse) inverseQuaternion=nullptr;
    decltype(&D3DXMatrixMultiply) multiply=nullptr;decltype(&D3DXMatrixInverse) inverseMatrix=nullptr;
    auto address=GetProcAddress(runtime.module,"D3DXMatrixAffineTransformation");if(!address)throw std::runtime_error("D3DX affine unavailable");std::memcpy(&affine,&address,sizeof(affine));
    address=GetProcAddress(runtime.module,"D3DXQuaternionInverse");if(!address)throw std::runtime_error("D3DX quaternion inverse unavailable");std::memcpy(&inverseQuaternion,&address,sizeof(inverseQuaternion));
    address=GetProcAddress(runtime.module,"D3DXMatrixMultiply");if(!address)throw std::runtime_error("D3DX multiply unavailable");std::memcpy(&multiply,&address,sizeof(multiply));
    address=GetProcAddress(runtime.module,"D3DXMatrixInverse");if(!address)throw std::runtime_error("D3DX inverse unavailable");std::memcpy(&inverseMatrix,&address,sizeof(inverseMatrix));
    size_t meshes=0,bones=0;double worst=0,worstRelative=0;
    for(const auto& file:std::filesystem::recursive_directory_iterator(df64path::data()/L"mesh")){
        if(!file.is_regular_file() || file.path().extension()!=L".sfam")continue;
        const auto mesh=readStaticMesh(readAsset(file.path()));const auto pose=buildActorReferencePose(mesh.bones);
        std::vector<D3DXMATRIX> expected(mesh.bones.size());std::vector<bool> done(mesh.bones.size());
        for(size_t remaining=mesh.bones.size();remaining;){size_t advanced=0;
            for(size_t i=0;i<mesh.bones.size();++i){const auto& bone=mesh.bones[i];if(done[i] || (i && !done[bone.parent]))continue;
                D3DXQUATERNION q(bone.rotation.data());if(i==0)inverseQuaternion(&q,&q);
                const D3DXVECTOR3 p(bone.position.data());D3DXMATRIX local,inv;
                affine(&local,1,nullptr,&q,&p);if(i==0)expected[i]=local;else multiply(&expected[i],&local,&expected[bone.parent]);
                if(!inverseMatrix(&inv,nullptr,&expected[i]))throw std::runtime_error("singular original actor reference");
                // Translation cancellation makes per-element relative error misleading.
                // Compare against the matrix infinity-element scale; retain absolute error in report.
                double worldScale=1,inverseScale=1;
                for(size_t k=0;k<16;++k){worldScale=std::max(worldScale,std::abs(double(reinterpret_cast<const float*>(&expected[i])[k])));inverseScale=std::max(inverseScale,std::abs(double(reinterpret_cast<const float*>(&inv)[k])));}
                for(size_t k=0;k<16;++k){
                    const double worldError=std::abs(double(pose.world[i][k])-reinterpret_cast<const float*>(&expected[i])[k]);
                    const double inverseError=std::abs(double(pose.inverse[i][k])-reinterpret_cast<const float*>(&inv)[k]);
                    worst=std::max({worst,worldError,inverseError});
                    worstRelative=std::max({worstRelative,worldError/worldScale,inverseError/inverseScale});
                    if(worldError>0.00001*worldScale || inverseError>0.00001*inverseScale)throw std::runtime_error("actor reference differs from D3DX: "+file.path().string()+" bone "+std::to_string(i)+" element "+std::to_string(k)+" world "+std::to_string(pose.world[i][k])+" expected "+std::to_string(reinterpret_cast<const float*>(&expected[i])[k])+" inverse "+std::to_string(pose.inverse[i][k])+" expected "+std::to_string(reinterpret_cast<const float*>(&inv)[k]));
                }
                done[i]=true;++advanced;++bones;
            }
            if(!advanced)throw std::runtime_error("D3DX actor hierarchy did not advance");remaining-=advanced;
        }
        ++meshes;
    }
    if(meshes!=529)throw std::runtime_error("actor reference corpus count changed");
    std::ofstream report(std::filesystem::path(df64path::port()/L"reports")/(sizeof(void*)==8?"actor_reference_pose_x64.json":"actor_reference_pose_x86.json"));
    report<<"{\"passed\":true,\"meshes\":"<<meshes<<",\"bones\":"<<bones<<",\"maximum_absolute_matrix_error\":"<<worst<<",\"maximum_matrix_scaled_error\":"<<worstRelative<<",\"scope\":\"Recovered reference-pose recipe against D3DX; runtime animation, skin palettes and original actor rendering remain unverified\"}";
    std::cout<<"PASS actor reference poses: "<<meshes<<" original meshes, "<<bones<<" bones, D3DX max matrix error "<<worst<<"\n";
}
}
