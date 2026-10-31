#include "bmp_texture.hpp"
#include <algorithm>
#include <array>
#include <cstring>
#include <stdexcept>
namespace df64::bmp {
namespace {
uint32_t u16(const std::vector<uint8_t>& b,size_t at){if(at+2>b.size())throw std::runtime_error("truncated bitmap header");return uint32_t(b[at])|uint32_t(b[at+1])<<8;}
uint32_t u32(const std::vector<uint8_t>& b,size_t at){if(at+4>b.size())throw std::runtime_error("truncated bitmap header");return uint32_t(b[at])|uint32_t(b[at+1])<<8|uint32_t(b[at+2])<<16|uint32_t(b[at+3])<<24;}
constexpr uint32_t rgb=0,rle8=1,rle4=2,bitfields=3,alphaBitfields=6;
// Expands an n-bit channel value to 8 bits the way D3DX does for 5/6-bit fields (bit replication).
uint8_t expand(uint32_t value,uint32_t bits){if(!bits)return 255;if(bits>=8)return uint8_t(value>>(bits-8));uint32_t v=value<<(8-bits);for(uint32_t s=bits;s<8;s+=bits)v|=v>>bits;return uint8_t(v);}
struct Mask {uint32_t mask=0,shift=0,bits=0;};
Mask mask(uint32_t m){Mask r;r.mask=m;if(!m)return r;while(!((m>>r.shift)&1))++r.shift;while(r.shift+r.bits<32&&((m>>(r.shift+r.bits))&1))++r.bits;
 if(((m>>r.shift)>>r.bits)!=0&&r.shift+r.bits<32)throw std::runtime_error("non-contiguous bitmap channel mask");return r;}
uint8_t channel(uint32_t pixel,const Mask& m){return m.mask?expand((pixel&m.mask)>>m.shift,m.bits):255;}
}
std::string Info::encoding()const{
 std::string s=std::to_string(bitCount)+"-bit";
 if(bitCount<=8)s+=" palettized ("+std::to_string(paletteEntries)+" entries)";
 s+=compression==rgb?"":compression==bitfields?" BI_BITFIELDS":compression==alphaBitfields?" BI_ALPHABITFIELDS":compression==rle8?" RLE8":compression==rle4?" RLE4":" compression "+std::to_string(compression);
 s+=headerSize==12?" core-header":headerSize==40?"":headerSize==108?" V4-header":headerSize==124?" V5-header":" header"+std::to_string(headerSize);
 return s+(topDown?" top-down":" bottom-up");}
bool isBmp(const std::vector<uint8_t>& b){return b.size()>=2&&b[0]=='B'&&b[1]=='M';}
Info inspect(const std::vector<uint8_t>& b){
 if(!isBmp(b))throw std::runtime_error("not a bitmap");
 Info i;i.fileSize=u32(b,2);i.pixelOffset=u32(b,10);i.headerSize=u32(b,14);
 if(i.headerSize==12){i.width=u16(b,18);i.height=u16(b,20);if(u16(b,22)!=1)throw std::runtime_error("invalid bitmap planes");i.bitCount=uint16_t(u16(b,24));}
 else if(i.headerSize==40||i.headerSize==52||i.headerSize==56||i.headerSize==108||i.headerSize==124){
  const auto w=static_cast<int32_t>(u32(b,18)),h=static_cast<int32_t>(u32(b,22));
  if(w<=0||h==0||h==INT32_MIN)throw std::runtime_error("invalid bitmap dimensions");
  i.width=uint32_t(w);i.topDown=h<0;i.height=h<0?uint32_t(-int64_t(h)):uint32_t(h);
  if(u16(b,26)!=1)throw std::runtime_error("invalid bitmap planes");i.bitCount=uint16_t(u16(b,28));i.compression=u32(b,30);i.paletteEntries=u32(b,46);}
 else throw std::runtime_error("unsupported bitmap DIB");
 if(!i.width||i.width>16384||!i.height||i.height>16384)throw std::runtime_error("invalid bitmap dimensions");
 if(i.compression==rle8||i.compression==rle4)throw std::runtime_error("unsupported bitmap encoding: RLE (not present in the original data)");
 const bool palettized=i.bitCount==1||i.bitCount==4||i.bitCount==8;
 if(!palettized&&i.bitCount!=16&&i.bitCount!=24&&i.bitCount!=32)throw std::runtime_error("unsupported bitmap encoding: "+std::to_string(i.bitCount)+"-bit");
 if(i.compression!=rgb&&!((i.compression==bitfields||i.compression==alphaBitfields)&&(i.bitCount==16||i.bitCount==32)))throw std::runtime_error("unsupported bitmap encoding: compression "+std::to_string(i.compression));
 if(palettized){const uint32_t most=1u<<i.bitCount;if(!i.paletteEntries)i.paletteEntries=most;if(i.paletteEntries>most)throw std::runtime_error("invalid bitmap palette size");}
 else i.paletteEntries=0;
 // Real files carry exact sizes (all 2,764 in the data); a smaller declared size or a pixel block past the end is truncation.
 if(i.fileSize!=0&&i.fileSize>b.size())throw std::runtime_error("truncated bitmap pixels");
 const uint64_t stride=((uint64_t(i.width)*i.bitCount+31)/32)*4;
 if(i.pixelOffset<14+i.headerSize||uint64_t(i.pixelOffset)+stride*i.height>b.size())throw std::runtime_error("truncated bitmap pixels");
 return i;}
render::TextureData decode(const std::vector<uint8_t>& b,const Options& options){
 const auto i=inspect(b);const uint64_t stride=((uint64_t(i.width)*i.bitCount+31)/32)*4;
 // Palette: RGBQUAD (4 bytes) after the info header, RGBTRIPLE (3 bytes) after a core header.
 std::array<std::array<uint8_t,4>,256> palette{};
 if(i.paletteEntries){const size_t entry=i.headerSize==12?3:4;size_t at=14+i.headerSize;
  if(at+entry*i.paletteEntries>i.pixelOffset)throw std::runtime_error("truncated bitmap palette");
  for(uint32_t k=0;k<i.paletteEntries;++k,at+=entry)palette[k]={b[at],b[at+1],b[at+2],255};}
 Mask r,g,bl,a;bool masked=false;
 if(i.bitCount==16||i.bitCount==32){
  if(i.compression==bitfields||i.compression==alphaBitfields){const size_t at=14+40;   // masks follow a 40-byte header, or sit at the same offset inside V4/V5
   r=mask(u32(b,at));g=mask(u32(b,at+4));bl=mask(u32(b,at+8));if(i.compression==alphaBitfields||i.headerSize>=56)a=mask(u32(b,at+12));masked=true;}
  else if(i.bitCount==16){r=mask(0x7c00);g=mask(0x03e0);bl=mask(0x001f);masked=true;}}
 render::TextureData t;t.width=i.width;t.height=i.height;t.mips=1;t.format=render::PixelFormat::Bgra8Unorm;
 render::Surface s;s.width=i.width;s.height=i.height;s.rowBytes=i.width*4;s.rows=i.height;s.bytes.resize(size_t(i.width)*i.height*4);
 for(uint32_t y=0;y<i.height;++y){const uint8_t* row=b.data()+i.pixelOffset+stride*(i.topDown?y:i.height-1-y);uint8_t* out=s.bytes.data()+size_t(y)*i.width*4;
  for(uint32_t x=0;x<i.width;++x,out+=4){
   switch(i.bitCount){
    case 1:case 4:case 8:{const uint32_t bit=x*i.bitCount;const uint32_t index=(row[bit>>3]>>(8-i.bitCount-(bit&7)))&((1u<<i.bitCount)-1);
     if(index>=i.paletteEntries)throw std::runtime_error("bitmap palette index out of range");std::memcpy(out,palette[index].data(),4);break;}
    case 24:out[0]=row[x*3];out[1]=row[x*3+1];out[2]=row[x*3+2];out[3]=255;break;
    case 16:case 32:{const uint32_t p=i.bitCount==16?uint32_t(row[x*2])|uint32_t(row[x*2+1])<<8:uint32_t(row[x*4])|uint32_t(row[x*4+1])<<8|uint32_t(row[x*4+2])<<16|uint32_t(row[x*4+3])<<24;
     if(masked){out[0]=channel(p,bl);out[1]=channel(p,g);out[2]=channel(p,r);out[3]=channel(p,a);}
     else{out[0]=uint8_t(p);out[1]=uint8_t(p>>8);out[2]=uint8_t(p>>16);out[3]=uint8_t(p>>24);}break;}
   }}}
 t.surfaces.push_back(std::move(s));
 if(options.mipChain){
  while(t.surfaces.back().width>1||t.surfaces.back().height>1){const auto& p=t.surfaces.back();render::Surface m;m.mip=p.mip+1;m.width=std::max(1u,p.width/2);m.height=std::max(1u,p.height/2);m.rowBytes=m.width*4;m.rows=m.height;m.bytes.resize(size_t(m.width)*m.height*4);
   for(uint32_t y=0;y<m.height;++y)for(uint32_t x=0;x<m.width;++x)for(uint32_t c=0;c<4;++c){const uint32_t x0=std::min(p.width-1,x*2),x1=std::min(p.width-1,x*2+1),y0=std::min(p.height-1,y*2),y1=std::min(p.height-1,y*2+1);
    const auto at=[&](uint32_t px,uint32_t py){return uint32_t(p.bytes[(size_t(py)*p.width+px)*4+c]);};m.bytes[(size_t(y)*m.width+x)*4+c]=uint8_t((at(x0,y0)+at(x1,y0)+at(x0,y1)+at(x1,y1)+2)/4);}
   t.surfaces.push_back(std::move(m));}
  t.mips=static_cast<uint32_t>(t.surfaces.size());}
 render::validate(t);return t;}
Texture decodeLegacy(const std::vector<uint8_t>& bytes){
 auto d=decode(bytes);Texture t;t.width=d.width;t.height=d.height;t.mips=1;t.format=21;
 TextureSurface s;s.width=d.width;s.height=d.height;s.rowBytes=d.width*4;s.rows=d.height;s.data=std::move(d.surfaces[0].bytes);t.surfaces.push_back(std::move(s));return t;}
}
