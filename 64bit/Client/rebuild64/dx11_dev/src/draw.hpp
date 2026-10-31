#pragma once
#include "device.hpp"
#include "render_commands.hpp"
namespace df64::dx11 {
// Device owns the target/context and must outlive this adapter. Resources retain
// their GPU objects independently; no DX11 pointer enters the public contract.
std::unique_ptr<render::DrawDevice> createDrawDevice(Device& device);
}
