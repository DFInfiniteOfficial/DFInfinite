#include "device.hpp"
#include <iostream>
#include <limits>
#include <stdexcept>
int main(int argc,char** argv){try{
    const std::string mode=argc>1?argv[1]:"--hardware";
    if(mode!="--hardware"&&mode!="--warp")throw std::runtime_error("use --hardware or --warp");
    df64::dx11::Device device(mode=="--warp"?df64::dx11::Driver::Warp:df64::dx11::Driver::Hardware);
    size_t checks=0;const auto check=[&](bool ok,const char* why){++checks;if(!ok)throw std::runtime_error(why);};
    const auto rejects=[&](auto&& operation){bool rejected=false;try{operation();}catch(const std::runtime_error&){rejected=true;}check(rejected,"invalid DX11 operation accepted");};
    rejects([&]{device.clear({1,0,0,1});});rejects([&]{(void)device.readbackBgra();});
    for(const auto size:std::array<std::array<uint32_t,2>,3>{{{{32,32}},{{257,17}},{{11,63}}}}){
        device.resize(size[0],size[1]);check(device.width()==size[0]&&device.height()==size[1],"DX11 resize dimensions");
        for(const auto color:std::array<std::array<float,4>,3>{{{{1,0,0,1}},{{0,1,0,1}},{{0,0,1,1}}}}){
            device.clear(color);const auto bytes=device.readbackBgra();check(bytes.size()==static_cast<size_t>(size[0])*size[1]*4,"DX11 readback byte count");
            const uint8_t b=static_cast<uint8_t>(color[2]*255),g=static_cast<uint8_t>(color[1]*255),r=static_cast<uint8_t>(color[0]*255);
            for(size_t pixel=0;pixel<bytes.size();pixel+=4)check(bytes[pixel]==b&&bytes[pixel+1]==g&&bytes[pixel+2]==r&&bytes[pixel+3]==255,"exact DX11 GPU color pixel");
        }
    }
    const auto before=device.readbackBgra();rejects([&]{device.resize(0,4);});check(before==device.readbackBgra(),"bad resize preserves target");
    rejects([&]{device.clear({std::numeric_limits<float>::quiet_NaN(),0,0,1});});check(before==device.readbackBgra(),"bad clear preserves pixels");
    std::cout<<"PASS "<<checks<<" DX11 device/readback checks, driver "<<mode<<", adapter "<<device.adapterName()<<", feature 0x"<<std::hex<<device.feature()<<"; no game renderer integration yet\n";return 0;
}catch(const std::exception& error){std::cerr<<"FAIL DX11: "<<error.what()<<"\n";return 1;}}
