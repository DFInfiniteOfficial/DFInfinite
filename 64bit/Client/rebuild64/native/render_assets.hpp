#pragma once
#include "render_data.hpp"
#include "static_mesh.hpp"
#include "texture.hpp"
#include "terrain.hpp"
namespace df64 {
render::MeshData prepareMesh(const StaticMesh& mesh);
render::TextureData prepareTexture(const Texture& texture);
render::MeshData prepareTerrain(const Terrain& terrain);
}
