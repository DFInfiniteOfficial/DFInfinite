#include "render_device.hpp"
#include "render_assets.hpp"
#include "asset_io.hpp"
#include "df64_paths.hpp"
#ifdef _WINDOWS_
#error Resource consumer must not depend on Windows or DirectX types
#endif
namespace df64 {
void testPortableResourceConsumer(render::ResourceUploader& uploader) {
    const std::filesystem::path root=df64path::data();
    auto mesh=prepareMesh(readStaticMesh(readAsset(root/L"mesh/sfa/goblin_scout.sfam")));
    auto texture=prepareTexture(readTexture(readAsset(root/L"texture/skin_diff_map.dds")));
    auto gpuMesh=uploader.createMesh(mesh);
    auto gpuTexture=uploader.createTexture(texture);
    if(!gpuMesh || !gpuTexture) throw std::runtime_error("backend returned an empty resource");
    // Resource ownership is independent of temporary decoded/upload data.
    mesh={};texture={};gpuTexture.reset();gpuMesh.reset();
}
}
