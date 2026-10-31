#pragma once
#include "render_data.hpp"
#include <memory>
namespace df64::render {
// Move-only owning resources. No COM objects, device pointers or 32-bit pointer
// handles cross this boundary. Resources must be released before device teardown.
class MeshResource {
public:
    virtual ~MeshResource()=default;
};
class TextureResource {
public:
    virtual ~TextureResource()=default;
};
class ResourceUploader {
public:
    virtual ~ResourceUploader()=default;
    virtual std::unique_ptr<MeshResource> createMesh(const MeshData& data)=0;
    virtual std::unique_ptr<TextureResource> createTexture(const TextureData& data)=0;
};
// Shader/material/draw interfaces live in render_commands.hpp, separate from import.
}
