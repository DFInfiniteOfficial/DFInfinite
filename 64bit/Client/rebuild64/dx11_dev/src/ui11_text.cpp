#include "ui11_text.hpp"
#include <algorithm>
#include <cstring>
#include <stdexcept>
namespace df64::ui11 {
LOGFONTW d3dxLogFont(const ui2d::FontDesc& d){
    LOGFONTW lf{};
    lf.lfHeight=d.height;lf.lfWidth=static_cast<LONG>(d.width);lf.lfWeight=d.weight;lf.lfItalic=d.italic?TRUE:FALSE;
    lf.lfCharSet=static_cast<BYTE>(d.charSet);lf.lfOutPrecision=static_cast<BYTE>(d.outputPrecision);lf.lfClipPrecision=0;
    // D3DX stores ANTIALIASED_QUALITY for a DEFAULT_QUALITY request (probe: D3DXFONT_DESC.Quality and LOGFONTW = 4).
    lf.lfQuality=static_cast<BYTE>(d.quality==DEFAULT_QUALITY?ANTIALIASED_QUALITY:d.quality);
    lf.lfPitchAndFamily=static_cast<BYTE>(d.pitchAndFamily);
    // D3DXCreateFontA: ANSI face name (active code page), at most LF_FACESIZE-1 characters.
    MultiByteToWideChar(CP_ACP,0,d.face.c_str(),-1,lf.lfFaceName,LF_FACESIZE);lf.lfFaceName[LF_FACESIZE-1]=0;
    return lf;
}
GdiFont::GdiFont(const ui2d::FontDesc& desc):logFont_(d3dxLogFont(desc)){
    font_=CreateFontIndirectW(&logFont_);
    if(!font_)throw std::runtime_error("CreateFontIndirectW failed for "+desc.face);
    dc_=CreateCompatibleDC(nullptr);
    if(!dc_){DeleteObject(font_);throw std::runtime_error("CreateCompatibleDC failed");}
    oldFont_=SelectObject(dc_,font_);
    if(!GetTextMetricsW(dc_,&metrics_)){SelectObject(dc_,oldFont_);DeleteDC(dc_);DeleteObject(font_);throw std::runtime_error("GetTextMetricsW failed");}
}
GdiFont::~GdiFont(){
    if(cache_)ScriptFreeCache(&cache_);
    if(dc_){SelectObject(dc_,oldFont_);DeleteDC(dc_);}
    if(font_)DeleteObject(font_);
}
const GlyphImage& GdiFont::glyph(uint32_t index){
    if(auto it=glyphs_.find(index);it!=glyphs_.end())return it->second;
    GlyphImage g;
    GLYPHMETRICS gm{};const MAT2 identity{{0,1},{0,0},{0,0},{0,1}};
    const bool fallback=(index&kFallbackBit)!=0;
    if(fallback){gm.gmBlackBoxX=static_cast<UINT>(4*metrics_.tmHeight);gm.gmBlackBoxY=static_cast<UINT>(2*metrics_.tmHeight);gm.gmCellIncX=static_cast<short>(4*metrics_.tmHeight);}
    if(fallback||GetGlyphOutlineW(dc_,index,GGO_METRICS|GGO_GLYPH_INDEX,&gm,0,nullptr,&identity)!=GDI_ERROR){
        // Render the single glyph with the pen at (pad,pad) in a DIB large enough for any ink, then take D3DX's box:
        // the ink bounding box (alpha != 0) of the part at or right of the pen and at or below the line top,
        // grown by one empty pixel on every side (dfui11_tests glyph-image check against GetGlyphData).
        const int32_t pad=std::max<int32_t>(64,2*metrics_.tmHeight);
        const int32_t dw=std::max<int32_t>(static_cast<int32_t>(gm.gmBlackBoxX),gm.gmCellIncX)+std::abs(static_cast<int32_t>(gm.gmptGlyphOrigin.x))+2*pad,dh=metrics_.tmHeight+static_cast<int32_t>(gm.gmBlackBoxY)+2*pad;
        BITMAPINFO bi{};bi.bmiHeader.biSize=sizeof(BITMAPINFOHEADER);bi.bmiHeader.biWidth=dw;bi.bmiHeader.biHeight=-dh;bi.bmiHeader.biPlanes=1;bi.bmiHeader.biBitCount=32;bi.bmiHeader.biCompression=BI_RGB;
        void* bits=nullptr;HDC mdc=CreateCompatibleDC(nullptr);
        HBITMAP bmp=mdc?CreateDIBSection(mdc,&bi,DIB_RGB_COLORS,&bits,nullptr,0):nullptr;
        if(!bmp||!bits){if(mdc)DeleteDC(mdc);throw std::runtime_error("glyph DIB section failed");}
        HGDIOBJ ob=SelectObject(mdc,bmp),of=SelectObject(mdc,font_);
        std::memset(bits,0,static_cast<size_t>(dw)*dh*4);
        SetTextColor(mdc,RGB(255,255,255));SetBkMode(mdc,TRANSPARENT);SetTextAlign(mdc,TA_TOP|TA_LEFT|TA_NOUPDATECP);
        const WORD gi=static_cast<WORD>(index);
        if(fallback){const std::wstring& txt=fallbackText_.at(index&~kFallbackBit);ExtTextOutW(mdc,pad,pad,0,nullptr,txt.c_str(),static_cast<UINT>(txt.size()),nullptr);}
        else ExtTextOutW(mdc,pad,pad,ETO_GLYPH_INDEX,nullptr,reinterpret_cast<LPCWSTR>(&gi),1,nullptr);
        GdiFlush();
        const auto* px=static_cast<const uint32_t*>(bits);
        const auto at=[&](int32_t x,int32_t y)->uint8_t{return static_cast<uint8_t>((px[static_cast<size_t>(y)*dw+x]>>8)&0xff);};
        int32_t l=dw,t=dh,r=-1,b=-1;
        for(int32_t y=0;y<dh;++y)for(int32_t x=pad;x<dw;++x)if(at(x,y)){l=std::min(l,x);r=std::max(r,x);t=std::min(t,y);b=std::max(b,y);}
        if(r>=0){
            // One empty row above the ink even when that row is above the line top (Times -19 glyph 204, Arial -32
            // italic glyph 102: GetGlyphData cell y -1); the left edge never starts left of pen-1 (ink there is dropped).
            const int32_t top=t-1;
            g.empty=false;g.cellX=l-1-pad;g.cellY=top-pad;g.width=r-l+3;g.height=b-top+2;
            g.alpha.assign(static_cast<size_t>(g.width)*g.height,0);
            for(int32_t y=t;y<=b;++y)for(int32_t x=l;x<=r;++x)g.alpha[static_cast<size_t>(y-top)*g.width+(x-l+1)]=at(x,y);
        }
        SelectObject(mdc,of);SelectObject(mdc,ob);DeleteObject(bmp);DeleteDC(mdc);
    }
    return glyphs_.emplace(index,std::move(g)).first->second;
}
void GdiFont::shape(const std::wstring& s,Shaped& out){
    out=Shaped{};
    const int n=static_cast<int>(s.size());
    if(!n)return;
    out.attrs.resize(static_cast<size_t>(n));
    std::vector<SCRIPT_ITEM> items(static_cast<size_t>(n)+16);   int count=0;   // ScriptItemize needs cMaxItems >= 2
    while(ScriptItemize(s.c_str(),n,static_cast<int>(items.size())-1,nullptr,nullptr,items.data(),&count)==E_OUTOFMEMORY)items.resize(items.size()*2);
    for(int it=0;it<count;++it){
        const int start=items[static_cast<size_t>(it)].iCharPos,len=items[static_cast<size_t>(it)+1].iCharPos-start;
        SCRIPT_ANALYSIS a=items[static_cast<size_t>(it)].a;
        ScriptBreak(s.c_str()+start,len,&a,out.attrs.data()+start);
        std::vector<WORD> glyphs(static_cast<size_t>(len)*3/2+16),clusters(static_cast<size_t>(len));std::vector<SCRIPT_VISATTR> vis(glyphs.size());int ng=0;
        HRESULT hr;
        for(;;){
            hr=ScriptShape(dc_,&cache_,s.c_str()+start,len,static_cast<int>(glyphs.size()),&a,glyphs.data(),clusters.data(),vis.data(),&ng);
            if(hr==E_OUTOFMEMORY){glyphs.resize(glyphs.size()*2);vis.resize(glyphs.size());continue;}
            if(hr==USP_E_SCRIPT_NOT_IN_FONT){a.eScript=SCRIPT_UNDEFINED;continue;}
            break;
        }
        if(FAILED(hr))throw std::runtime_error("ScriptShape failed");
        std::vector<int> adv(static_cast<size_t>(ng));std::vector<GOFFSET> off(static_cast<size_t>(ng));ABC abc{};
        if(FAILED(ScriptPlace(dc_,&cache_,glyphs.data(),ng,vis.data(),&a,adv.data(),off.data(),&abc)))throw std::runtime_error("ScriptPlace failed");
        // glyph -> first character of its cluster (LTR runs; the game's text is left-to-right)
        std::vector<int> charOf(static_cast<size_t>(ng),start+len-1);
        for(int c=len-1;c>=0;--c){
            const int g0=clusters[static_cast<size_t>(c)];
            int g1=ng;for(int k=c+1;k<len;++k)if(clusters[static_cast<size_t>(k)]!=g0){g1=clusters[static_cast<size_t>(k)];break;}
            for(int g=g0;g<g1 && g<ng;++g)charOf[static_cast<size_t>(g)]=start+c;
        }
        // Missing characters (the font's default glyph): D3DX draws them from another font (dfui11_tests
        // c_text_missing_glyphs). Draw the cluster as text so GDI font linking picks the substitute; advance from
        // GetTextExtentPoint32W (also font-linked).
        SCRIPT_FONTPROPERTIES fp{};fp.cBytes=sizeof fp;ScriptGetFontProperties(dc_,&cache_,&fp);
        std::vector<uint32_t> ids(glyphs.begin(),glyphs.begin()+ng);
        for(int g=0;g<ng;++g){
            if(glyphs[static_cast<size_t>(g)]!=fp.wgDefault)continue;
            const int c0=charOf[static_cast<size_t>(g)];int c1=c0+1;
            while(c1<start+len && clusters[static_cast<size_t>(c1-start)]==clusters[static_cast<size_t>(c0-start)])++c1;
            const std::wstring txt=s.substr(static_cast<size_t>(c0),static_cast<size_t>(c1-c0));
            auto fit=fallbackIds_.find(txt);
            if(fit==fallbackIds_.end()){fit=fallbackIds_.emplace(txt,kFallbackBit|static_cast<uint32_t>(fallbackText_.size())).first;fallbackText_.push_back(txt);}
            ids[static_cast<size_t>(g)]=fit->second;
            SIZE sz{};GetTextExtentPoint32W(dc_,txt.c_str(),static_cast<int>(txt.size()),&sz);adv[static_cast<size_t>(g)]=sz.cx;
        }
        for(int g=0;g<ng;++g){out.glyphs.push_back(ids[static_cast<size_t>(g)]);out.advances.push_back(adv[static_cast<size_t>(g)]);out.offsets.push_back(off[static_cast<size_t>(g)]);out.charOfGlyph.push_back(charOf[static_cast<size_t>(g)]);}
    }
}
int32_t GdiFont::layout(const std::wstring& textIn,const ui2d::RectI& rect,uint32_t format,std::vector<GlyphQuad>& out,int32_t* textWidth){
    out.clear();
    const std::wstring text=textIn.substr(0,textIn.find(L'\0'));
    const bool single=(format&DT_SINGLELINE)!=0,wrap=(format&DT_WORDBREAK)!=0 && !single;
    const int32_t width=rect.right-rect.left,lh=metrics_.tmHeight;
    struct Line {std::wstring para;size_t paraIndex=0;int begin=0,end=0;int32_t width=0;};
    std::vector<std::wstring> paras;
    if(single)paras.push_back(text);
    else{
        std::wstring cur;
        for(size_t i=0;i<text.size();++i){
            if(text[i]==L'\r'){paras.push_back(cur);cur.clear();if(i+1<text.size()&&text[i+1]==L'\n')++i;}
            else if(text[i]==L'\n'){paras.push_back(cur);cur.clear();}
            else cur+=text[i];
        }
        paras.push_back(cur);
    }
    std::vector<Shaped> shaped(paras.size());
    std::vector<Line> lines;
    for(size_t p=0;p<paras.size();++p){
        shape(paras[p],shaped[p]);
        const Shaped& sh=shaped[p];
        const int n=static_cast<int>(paras[p].size());
        std::vector<int32_t> adv(static_cast<size_t>(n),0);
        for(size_t g=0;g<sh.glyphs.size();++g)adv[static_cast<size_t>(sh.charOfGlyph[g])]+=sh.advances[g];
        const auto white=[&](int c){return sh.attrs.empty()?false:sh.attrs[static_cast<size_t>(c)].fWhiteSpace!=0;};
        const auto lineWidth=[&](int b,int e){int32_t w=0;int last=e;while(last>b && white(last-1))--last;for(int c=b;c<last;++c)w+=adv[static_cast<size_t>(c)];return w;};
        int b=0;
        if(wrap && n>0){
            // D3DX word break (dfui11_probe sweep): every character counts toward the width, a space that does not
            // fit also ends the line; break at the last soft break of the line, else inside the word (>= 1 char).
            int32_t x=0;int lastBreak=-1;
            for(int c=0;c<n;++c){
                if(c>b && sh.attrs[static_cast<size_t>(c)].fSoftBreak)lastBreak=c;
                if(c>b && x+adv[static_cast<size_t>(c)]>width){
                    const int e=lastBreak>b?lastBreak:c;
                    lines.push_back({paras[p],p,b,e,lineWidth(b,e)});
                    b=e;lastBreak=-1;x=0;for(int k=b;k<c;++k)x+=adv[static_cast<size_t>(k)];
                }
                x+=adv[static_cast<size_t>(c)];
            }
        }
        lines.push_back({paras[p],p,b,n,lineWidth(b,n)});
    }
    const int32_t total=static_cast<int32_t>(lines.size())*lh;
    if(textWidth){*textWidth=0;for(const Line& l:lines)*textWidth=std::max(*textWidth,l.width);}
    // D3DX centres with floor division (probe sweep: room -1 -> -1, room -11 -> -6), not C truncation.
    const auto half=[](int32_t v){return v>=0?v/2:-((-v+1)/2);};
    int32_t y=rect.top;
    if(format&DT_VCENTER)y=rect.top+half(rect.bottom-rect.top-total);
    else if(format&DT_BOTTOM)y=rect.bottom-total;
    const int32_t textTop=y;
    for(const Line& l:lines){
        const Shaped& sh=shaped[l.paraIndex];
        int32_t x0=rect.left;
        if(format&DT_CENTER)x0=rect.left+half(width-l.width);   // floor like DT_VCENTER [checked by c_text narrow-centre cases]
        else if(format&DT_RIGHT)x0=rect.right-l.width;
        int32_t pen=0;
        for(size_t g=0;g<sh.glyphs.size();++g){
            const int c=sh.charOfGlyph[g];
            if(c<l.begin||c>=l.end)continue;
            const GlyphImage& im=glyph(sh.glyphs[g]);
            if(!im.empty){
                GlyphQuad q;q.glyph=sh.glyphs[g];
                ui2d::RectI dst{x0+pen+sh.offsets[g].du+im.cellX,y-sh.offsets[g].dv+im.cellY,0,0};dst.right=dst.left+im.width;dst.bottom=dst.top+im.height;
                ui2d::RectI src{0,0,im.width,im.height};
                if(!(format&DT_NOCLIP)){
                    if(dst.left<rect.left){src.left+=rect.left-dst.left;dst.left=rect.left;}
                    if(dst.top<rect.top){src.top+=rect.top-dst.top;dst.top=rect.top;}
                    if(dst.right>rect.right){src.right-=dst.right-rect.right;dst.right=rect.right;}
                    if(dst.bottom>rect.bottom){src.bottom-=dst.bottom-rect.bottom;dst.bottom=rect.bottom;}
                }
                if(src.right>src.left && src.bottom>src.top){q.x=dst.left;q.y=dst.top;q.src=src;out.push_back(q);}
            }
            pen+=sh.advances[g];
        }
        y+=lh;
    }
    return textTop+total-rect.top;
}
}
