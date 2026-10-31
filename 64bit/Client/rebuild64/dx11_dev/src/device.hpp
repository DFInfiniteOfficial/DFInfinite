#pragma once
// API-specific backend. These COM types must not enter the public render contract.
#include <d3d11.h>
#include <wrl/client.h>
#include <array>
#include <cstdint>
#include <string>
#include <vector>
namespace df64::dx11 {
template<class T> using ComPtr=Microsoft::WRL::ComPtr<T>;
enum class Driver { Hardware,Warp };
class Device {
    ComPtr<ID3D11Device> device_;
    ComPtr<ID3D11DeviceContext> context_;
    ComPtr<ID3D11Texture2D> target_;
    ComPtr<ID3D11RenderTargetView> view_;
    D3D_FEATURE_LEVEL feature_{};
    uint32_t width_=0,height_=0;
public:
    explicit Device(Driver driver);
    Device(const Device&)=delete;
    Device& operator=(const Device&)=delete;
    void resize(uint32_t width,uint32_t height);
    void clear(const std::array<float,4>& linearColor);
    std::vector<uint8_t> readbackBgra();
    ID3D11Device* device()const{return device_.Get();}
    ID3D11DeviceContext* context()const{return context_.Get();}
    ID3D11RenderTargetView* target()const{return view_.Get();}
    uint32_t width()const{return width_;}
    uint32_t height()const{return height_;}
    D3D_FEATURE_LEVEL feature()const{return feature_;}
    std::string adapterName()const;
};
}
