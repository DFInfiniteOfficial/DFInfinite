// SF2DRequestManager (dispatcher 01314d00, receipt 01314c00) and SF2DSceneManager draw pass (01210be0) of the x64
// SFMiddleWare. Request semantics: specs/requests/01_ui_2d.md (evidence tags there; [D] disassembly, [G] Ghidra).
#include "ui_integration.hpp"
#include "ui2d_scene.hpp"
#include "mw_core.hpp"
#include "proxy_structs.gen.hpp"
#include <windows.h>
#include <atomic>
#include <cmath>
#include <limits>
#include <map>
#include <array>
#include <cstdio>
namespace df64::ui2d {
namespace {
std::atomic<bool> gNewInputMethod{false};
std::atomic<SurfaceSource> gSurfaceSource{nullptr};   // [2026-10-28] browser host (mw_browser.cpp)
namespace ids {
constexpr uint16_t font=0x93,life=0x94,base=0x95,scroll=0x96,spriteDC=0x97,sprite=0x98,text=0x99,cursor=0x9a,polyLine=0x461,textureInfo=0x62d;
}
namespace result {constexpr int32_t ok=0,error=-1,wrongType=-2,notFound=-5;}
constexpr uint64_t kNoGuid=~0ull;   // mgr+0x40/+0x44 = 0xffffffff:0xffffffff

// x87 float -> int conversion (FISTP, default round-to-nearest-even) of the colour channel [D]:
// byte = f >= 1 ? 255 : f > 0 ? round(f*255 + 0.5) : 0.
uint32_t colorByte(float f){
    if(f>=1.0f)return 255;
    if(!(f>0.0f))return 0;
    const long v=std::lrint(static_cast<double>(f)*255.0+0.5);
    return static_cast<uint32_t>(v<0?0:(v>255?255:v));
}
uint32_t pack(const std::optional<mw::ColorRGBA>& c){
    if(!c)return 0;
    return colorByte(c->a)<<24 | colorByte(c->r)<<16 | colorByte(c->g)<<8 | colorByte(c->b);
}
// C float -> int truncation (cvttss2si / x87 chop); non-finite and out-of-range give the x86 "integer indefinite".
int32_t truncInt(double v){
    if(!std::isfinite(v) || v>=2147483648.0 || v<-2147483648.0)return std::numeric_limits<int32_t>::min();
    return static_cast<int32_t>(v);
}
// Java DisplayMethod bits -> DT_* (01314f70) [D].
uint32_t drawTextFormat(int32_t java){
    uint32_t f=0;
    if(java&0x1)f|=0x100;    // DT_NOCLIP
    if(java&0x2)f|=0x8;      // DT_BOTTOM
    if(java&0x8)f|=0x2;      // DT_RIGHT
    if(java&0x10)f|=0x20;    // DT_SINGLELINE
    if(java&0x20)f|=0x1;     // DT_CENTER
    if(java&0x80)f|=0x10;    // DT_WORDBREAK
    if(java&0x100)f|=0x4;    // DT_VCENTER
    return f;                // 0x4 DT_LEFT and 0x40 DT_TOP are 0
}
// UTF-8 -> UTF-16 (MultiByteToWideChar(CP_UTF8), at most 0x1000 characters) [D 01314920].
std::wstring utf16(const std::optional<std::string>& s){
    if(!s || s->empty())return {};
    const int n=MultiByteToWideChar(CP_UTF8,0,s->data(),static_cast<int>(s->size()),nullptr,0);
    if(n<=0)return {};
    std::wstring w(static_cast<size_t>(n),L'\0');
    MultiByteToWideChar(CP_UTF8,0,s->data(),static_cast<int>(s->size()),w.data(),n);
    if(w.size()>0x1000)w.resize(0x1000);
    return w;
}
RectI rect(int32_t left,int32_t top,int32_t right,int32_t bottom){return RectI{left,top,right,bottom};}
std::array<float,3> vec3(const std::optional<mw::Vec3>& v){return v?std::array<float,3>{v->x,v->y,v->z}:std::array<float,3>{};}
}
namespace {
// Backend resources held by every owned object (teardown / backend change).
void releaseAll(const Scene& scene,Backend& b){
    scene.forEach([&b](const Object& o){
        switch(o.type){
        case object_type::sprite:b.releaseTexture(static_cast<const Sprite&>(o).texture);break;
        case object_type::spriteDC:b.releaseTexture(static_cast<const SpriteDC&>(o).texture);break;
        case object_type::cursor:b.releaseTexture(static_cast<const Cursor&>(o).texture);break;
        case object_type::font:b.releaseFont(static_cast<const Font&>(o).font);break;
        default:break;
        }});
}
}
void setNewInputMethod(bool on){gNewInputMethod.store(on);}
bool newInputMethod(){return gNewInputMethod.load();}
void setSurfaceSource(SurfaceSource source){gSurfaceSource.store(source);}

struct Ui2DSystem::Manager {
    Ui2DSystem& sys;
    uint64_t engineGuid=kNoGuid;    // mgr+0x40/+0x44
    uint16_t currentId=0;
    std::map<std::string,uint64_t> loggedOnce;
    std::map<uint16_t,std::array<uint64_t,3>> perId;   // diagnostics: requests, non-zero results, receipts (logged every 10 s)
    uint64_t nextStatsLog=0;
    std::map<std::pair<uint16_t,uint64_t>,std::array<uint64_t,2>> perSender;   // diagnostics: (id, requesting GUID) -> requests, with Receipt flag
    explicit Manager(Ui2DSystem& s):sys(s){}
    Scene& scene(){return *sys.scene_;}
    Backend* be(){return sys.backend_.get();}
    void once(const std::string& key,const std::string& text){if(loggedOnce[key]++==0)mw::logWarn("SF2DRequestManager",text);}
    uint64_t assign(bool assignGuid,const std::optional<uint64_t>& objectGuid){
        const uint64_t g=objectGuid.value_or(0);
        if(assignGuid && sys.host_.newGuid)return sys.host_.newGuid(g);
        return g;
    }
    void receipt(uint64_t requesting,bool receiptFlag,bool conditional,const std::optional<uint64_t>& requestGuid,int32_t res){
        // 01314c00: Receipt -> always; ConditionalReceipt and result != 0 -> send; else nothing.
        if(!(receiptFlag || (conditional && res!=0)) || !sys.host_.post)return;
        mw::px::P219_ny n;n.ada=requesting;n.ckF=engineGuid;n.pt=requestGuid.value_or(0);n.cW=res;
        sys.host_.post(*n.to());++sys.stats_.receipts;++perId[currentId][2];
    }
    // ----- per-type destroy (013163e0) -----
    void destroy(std::unique_ptr<Object> o){
        if(!o)return;
        Backend* b=be();
        switch(o->type){
        case object_type::sprite:if(b)b->releaseTexture(static_cast<Sprite&>(*o).texture);break;
        case object_type::spriteDC:if(b)b->releaseTexture(static_cast<SpriteDC&>(*o).texture);break;
        case object_type::font:if(b)b->releaseFont(static_cast<Font&>(*o).font);break;
        case object_type::cursor:if(b){b->removeCursor();b->releaseTexture(static_cast<Cursor&>(*o).texture);}break;
        case object_type::text:case object_type::scroll:case object_type::polyLine:break;
        default:mw::logWarn("SF2DRequestManager","Tried to delete an unknown 2DRenderObject");
        }
        // GUID release 0120b1c0 vtbl[2] (&obj+0x10): the GUID service is not recovered; nothing to release here [I].
    }
    // ----- 0x93 ieg SF2DFontRequest (01316630) -----
    int32_t font(const mw::Record& r){
        const auto p=mw::px::P147_ieg::from(r);
        if(p.iMN&1){
            Backend* b=be();if(!b)return result::error;
            FontDesc d;d.height=-MulDiv(p.dJz,b->logPixelsY(),72);d.width=0;d.weight=p.dJy;d.mipLevels=0;d.italic=p.erd;
            d.charSet=0;d.outputPrecision=0;d.quality=0;
            d.pitchAndFamily=0;   // FontPitch store at [esp+0x40] is overwritten before the call [D, to verify]; Java sends 0
            d.face=p.iMO.value_or("");
            const FontId id=b->acquireFont(d);
            if(!id)return result::error;
            auto f=std::make_unique<Font>();f->requesting=p.ada;f->guid=assign(p.V,p.bT);f->font=id;
            f->desc=d.face+" "+std::to_string(p.dJz)+"pt h"+std::to_string(d.height)+" w"+std::to_string(d.weight)+(d.italic?" italic":"");
            engineGuid=f->guid;
            return scene().add(std::move(f));
        }
        if(p.iMN&2){
            Object* o=scene().find(p.bT.value_or(0));
            if(!o){mw::logWarn("SF2DRequestManager","Could not find font");return result::notFound;}
            if(o->type!=object_type::font){mw::logWarn("SF2DRequestManager","Not a font object");return result::error;}
            destroy(scene().remove(o->guid));
        }
        return result::ok;
    }
    // ----- 0x94 aba SF2DLifeRequest (01316280) -----
    int32_t life(const mw::Record& r){
        const auto p=mw::px::P148_aba::from(r);
        const uint64_t g=p.bT.value_or(0);
        if(p.acP&1){
            auto o=scene().remove(g);
            if(!o)return result::notFound;
            destroy(std::move(o));
        }else if(p.acP&2){
            if(!scene().find(g)){mw::logWarn("SF2DRequestManager","Could not find the object");return result::notFound;}
        }
        return result::ok;
    }
    // ----- 0x96 hgg SF2DScrollRequest (01315690): stored, never drawn -----
    int32_t scroll(const mw::Record& r){
        const auto p=mw::px::P150_hgg::from(r);
        const auto apply=[&](Scroll& s,int32_t m){
            bool any=false;
            if(m&2){s.text=p.bsK.value_or("");any=true;}
            if(m&4){s.x=p.bsI?truncInt(p.bsI->x):0;s.y=p.bsI?truncInt(p.bsI->y):0;any=true;}
            if(m&8){s.color=pack(p.Color);any=true;}
            if(m&0x10){s.forward=p.elI;any=true;}
            if(m&0x20){s.tempo=p.hWT;any=true;}
            if(m&0x40){s.width=p.hWS;any=true;}
            if(m&0x80){s.fontGuid=p.FontGUID.value_or(0);any=true;}
            return any;
        };
        if(p.hWR&1){
            auto s=std::make_unique<Scroll>();s->requesting=p.ada;s->guid=p.bT.value_or(0);   // AssignGUID ignored; Visible/ZPos not copied [G]
            apply(*s,0xfe);
            return scene().add(std::move(s));   // mgr+0x40 not set: receipt ckF -1
        }
        Object* o=scene().find(p.bT.value_or(0));
        if(!o)return result::notFound;
        if(o->type!=object_type::scroll)return result::wrongType;
        return apply(static_cast<Scroll&>(*o),p.hWR)?result::ok:result::wrongType;
    }
    // ----- 0x97 hrt SF2DSpriteDCRequest (01316990): browser surface, blank texture here -----
    int32_t spriteDC(const mw::Record& r){
        const auto p=mw::px::P151_hrt::from(r);
        const auto apply=[&](SpriteDC& s,int32_t m,bool create){
            if(m&4)s.useScaling=p.UseScaling;
            if(m&8){s.scaleX=p.Scaling?p.Scaling->x:0;s.scaleY=p.Scaling?p.Scaling->y:0;}
            if(m&0x10)s.useRotation=p.UseRotation;
            if(m&0x20)s.rotation=p.Rotation;
            if(m&0x40)s.centre=vec3(p.RotationCenter);
            if(m&0x80){s.transX=p.Translation?p.Translation->x:0;s.transY=p.Translation?p.Translation->y:0;}
            if(m&0x200){if(create)s.visible=p.Visible;else scene().setVisible(s,p.Visible);}
            if(create && (m&0x400))s.clipping=p.ivG;    // not applied on modify [G]
            if(m&0x800)s.clip=rect(p.hFa,p.hFc,p.hFb,p.hFd);
            if(m&0x1000)s.color=pack(p.Color);
            if(m&0x2000){if(create)s.z=p.dIP;else scene().setZ(s,p.dIP);}   // own ZPos field (+0xa0)
            if(m&0x8000){const uint64_t id=p.ivH.value_or(0);if(id!=s.callId)s.filled=false;s.callId=id;}
        };
        if(p.ivF&1){
            auto s=std::make_unique<SpriteDC>();s->requesting=p.ada;s->guid=assign(p.V,p.bT);engineGuid=s->guid;
            s->width=p.dpR;s->height=p.dpS;
            apply(*s,0xffff,true);
            Backend* b=be();
            if(s->width>3 && s->height>3 && b)s->texture=b->createSurfaceTexture(s->width,s->height,s->exactSize);
            if(!s->texture){mw::logWarn("SF2DRequestManager","Failed to get Texture for DC");return result::error;}
            if(!gSurfaceSource.load())once("spritedc","SF2DSpriteDC created: no browser host attached, the surface stays blank");
            return scene().add(std::move(s));
        }
        Object* o=scene().find(p.bT.value_or(0));
        if(!o)return result::notFound;
        if(o->type!=object_type::spriteDC)return result::wrongType;
        apply(static_cast<SpriteDC&>(*o),p.ivF,false);
        return result::ok;
    }
    // 013e4b20 old-GUI clip model.
    static void recompute(Sprite& s){
        if(!s.clipping){s.drawX=s.baseX;s.drawY=s.baseY;return;}
        s.source=s.clip;
        if(s.useScaling){
            s.source.left=truncInt(static_cast<double>(s.clip.left)/s.scaleX);
            s.source.right=truncInt(static_cast<double>(s.clip.right+1)/s.scaleX);
            s.source.top=truncInt(static_cast<double>(s.clip.top)/s.scaleY);
            s.source.bottom=truncInt(static_cast<double>(s.clip.bottom+1)/s.scaleY);
        }
        s.drawX=s.baseX+static_cast<float>(s.clip.left);s.drawY=s.baseY+static_cast<float>(s.clip.top);
    }
    bool loadSpriteTexture(Sprite& s,const std::string& name){
        Backend* b=be();if(!b)return false;
        TextureSize size;const TextureId id=b->acquireTexture("dds/"+name,size,false);
        if(!id)return false;
        b->releaseTexture(s.texture);s.texture=id;s.textureName=name;
        return true;
    }
    // ----- 0x98 gsw SF2DSpriteRequest (01315ae0) -----
    int32_t sprite(const mw::Record& r){
        const auto p=mw::px::P152_gsw::from(r);
        const auto clipRect=rect(p.hFa,p.hFc,p.hFb,p.hFd);
        if(p.hEY&1){
            auto s=std::make_unique<Sprite>();s->requesting=p.ada;s->guid=assign(p.V,p.bT);engineGuid=s->guid;
            s->visible=p.Visible;s->z=p.dIP;s->group=p.LB;s->inScreenSpace=p.auV;s->useScaling=p.UseScaling;s->useRotation=p.UseRotation;
            s->scaleX=p.Scaling?p.Scaling->x:0;s->scaleY=p.Scaling?p.Scaling->y:0;s->centre=vec3(p.RotationCenter);
            s->baseX=p.bsI?p.bsI->x:0;s->baseY=p.bsI?p.bsI->y:0;s->rotation=p.Rotation;s->clipping=p.hEZ;s->color=pack(p.Color);
            s->clip=clipRect;s->source=clipRect;
            recompute(*s);
            if(!loadSpriteTexture(*s,p.TextureName.value_or(""))){
                once("tex:"+p.TextureName.value_or(""),"sprite texture not loaded: dds/"+p.TextureName.value_or(""));
                engineGuid=kNoGuid;return result::error;   // object destroyed
            }
            return scene().add(std::move(s));
        }
        Object* o=scene().find(p.bT.value_or(0));
        if(!o)return result::notFound;
        if(o->type!=object_type::sprite){mw::logWarn("SF2DRequestManager","NOT a 2D Sprite Object");return result::wrongType;}
        auto& s=static_cast<Sprite&>(*o);
        const int32_t m=p.hEY;
        if(m&2){destroy(scene().remove(s.guid));return result::ok;}
        // Handler order [G]: 8,4,0x40,0x80,0x20,0x10,0x1000,0x8000,0x100,0x2000,0x200,0x4000,0x400,0x800.
        if(m&8){s.scaleX=p.Scaling?p.Scaling->x:0;s.scaleY=p.Scaling?p.Scaling->y:0;recompute(s);}
        if(m&4){s.useScaling=p.UseScaling;recompute(s);}
        if(m&0x40)s.centre=vec3(p.RotationCenter);
        if(m&0x80){s.baseX=p.bsI?p.bsI->x:0;s.baseY=p.bsI?p.bsI->y:0;recompute(s);}
        if(m&0x20)s.rotation=p.Rotation;
        if(m&0x10)s.useRotation=p.UseRotation;
        if(m&0x1000)s.color=pack(p.Color);
        if(m&0x8000)s.group=p.LB;
        if(m&0x100){if(!loadSpriteTexture(s,p.TextureName.value_or(""))){
            once("tex:"+p.TextureName.value_or(""),"sprite texture not loaded: dds/"+p.TextureName.value_or(""));return result::error;}}
        if(m&0x2000)scene().setZ(s,p.dIP);
        if(m&0x200)scene().setVisible(s,p.Visible);
        if(m&0x4000){s.inScreenSpace=p.auV;recompute(s);}
        if(m&0x400){s.clipping=p.hEZ;recompute(s);}
        if(m&0x800){s.clip=clipRect;recompute(s);}
        return result::ok;
    }
    // ----- 0x99 eep SF2DTextRequest (01314f70) -----
    int32_t text(const mw::Record& r){
        const auto p=mw::px::P153_eep::from(r);
        const auto post=rect(p.fgO,p.fgQ,p.fgP,p.fgR);
        if(p.bsG&1){
            if(p.fgN && (post.left==post.right || post.top==post.bottom))mw::logWarn("SF2DRequestManager","text post-clipping rectangle is empty");
            auto t=std::make_unique<Text>();t->requesting=p.ada;t->guid=assign(p.V,p.bT);engineGuid=t->guid;
            t->group=p.LB;t->postClip=post;t->usePostClip=p.fgN;t->visible=p.Visible;t->z=p.dIP;t->color=pack(p.Color);
            t->displayMethod=p.bsH;t->format=drawTextFormat(p.bsH);t->fontGuid=p.FontGUID.value_or(0);
            t->posX=p.bsI?p.bsI->x:0;t->posY=p.bsI?p.bsI->y:0;t->stopX=p.bsJ?p.bsJ->x:0;t->stopY=p.bsJ?p.bsJ->y:0;t->text=utf16(p.bsK);
            return scene().add(std::move(t));
        }
        Object* o=scene().find(p.bT.value_or(0));
        if(!o){mw::logWarn("SF2DRequestManager","Could not find Text with GUID");return result::notFound;}
        if(o->type!=object_type::text)return result::wrongType;
        auto& t=static_cast<Text&>(*o);
        const int32_t m=p.bsG;
        // Handler order [D]: 2,4,8,0x10,0x20,0x40,0x100,0x800,0x80,0x200,0x400.
        if(m&2)t.text=utf16(p.bsK);
        if(m&4){t.posX=p.bsI?p.bsI->x:0;t.posY=p.bsI?p.bsI->y:0;}
        if(m&8)t.color=pack(p.Color);
        if(m&0x10)scene().setZ(t,p.dIP);
        if(m&0x20)scene().setVisible(t,p.Visible);
        if(m&0x40)t.fontGuid=p.FontGUID.value_or(0);
        if(m&0x100){t.stopX=p.bsJ?p.bsJ->x:0;t.stopY=p.bsJ?p.bsJ->y:0;}
        if(m&0x800)t.group=p.LB;   // old-GUI dpi "delete" sends exactly this bit: no native removal [D]
        if(m&0x80){t.displayMethod=p.bsH;t.format=drawTextFormat(p.bsH);}
        if(m&0x200)t.usePostClip=p.fgN;
        if(m&0x400)t.postClip=post;
        return result::ok;
    }
    // ----- 0x9a jk SF2DCursorRequest (01316ff0); no Java sender -----
    int32_t cursor(const mw::Record& r){
        const auto p=mw::px::P154_jk::from(r);
        Backend* b=be();
        if(p.Type&1){
            if(p.pb){if(b)b->gdiCursor(true);return result::ok;}
            if(!b)return result::notFound;
            TextureSize size;const TextureId id=b->acquireTexture(p.TextureName.value_or(""),size,true);   // no "dds/" prefix [G]
            if(!id)return result::notFound;
            auto c=std::make_unique<Cursor>();c->requesting=p.ada;c->guid=assign(p.V,p.bT);engineGuid=c->guid;
            c->texture=id;c->hotX=p.oX;c->hotY=p.oY;c->x=p.oZ;c->y=p.pa;c->visible=p.Visible;c->z=p.dIP;
            return scene().add(std::move(c));
        }
        Object* o=scene().find(p.bT.value_or(0));
        if(!o)return result::notFound;
        if(o->type!=object_type::cursor)return result::error;
        auto& c=static_cast<Cursor&>(*o);
        if(p.Type&0x10)scene().setVisible(c,p.Visible);
        if((p.Type&0x20) && b)b->gdiCursor(p.pb);
        if(p.Type&2){c.hotX=p.oX;c.hotY=p.oY;c.hotDirty=true;}
        if(p.Type&4){c.x=p.oZ;c.y=p.pa;c.posDirty=true;}
        if(p.Type&8){   // Java constant 8 = texture; the wire condition of TextureName is (Type & 0x81) [to verify]
            if(!b)return result::error;
            TextureSize size;const TextureId id=b->acquireTexture(p.TextureName.value_or(""),size,true);
            if(!id)return result::error;
            b->releaseTexture(c.texture);c.texture=id;c.hotDirty=true;
        }
        return result::ok;
    }
    // ----- 0x461 dmu SF2DPolyLineRequest (01317460) -----
    int32_t polyLine(const mw::Record& r){
        const auto p=mw::px::P1121_dmu::from(r);
        const auto points=[&]{std::vector<std::array<float,3>> v;if(p.ewv)for(const auto& q:*p.ewv)v.push_back({q.x,q.y,0.0f});return v;};
        if(p.ewu&1){
            auto l=std::make_unique<PolyLine>();l->requesting=p.ada;l->guid=assign(p.V,p.bT);engineGuid=l->guid;
            l->points=points();l->posX=p.bsI?p.bsI->x:0;l->posY=p.bsI?p.bsI->y:0;l->scaleX=p.auR?p.auR->x:0;l->scaleY=p.auR?p.auR->y:0;
            l->color=pack(p.Color);l->z=p.dIP;l->visible=p.Visible;
            return scene().add(std::move(l));
        }
        Object* o=scene().find(p.bT.value_or(0));
        if(!o)return result::notFound;
        if(o->type!=object_type::polyLine)return result::wrongType;
        auto& l=static_cast<PolyLine&>(*o);
        if(p.ewu&2)l.points=points();
        if(p.ewu&4){l.posX=p.bsI?p.bsI->x:0;l.posY=p.bsI?p.bsI->y:0;}
        if(p.ewu&8){l.scaleX=p.auR?p.auR->x:0;l.scaleY=p.auR?p.auR->y:0;}
        if(p.ewu&0x10)l.color=pack(p.Color);
        if(p.ewu&0x20)scene().setZ(l,p.dIP);
        if(p.ewu&0x40)scene().setVisible(l,p.Visible);
        return result::ok;
    }
    // ----- 0x62d jog SF2DTextureInfoRequest (01317a20): typed reply 0x62e imi, no receipt -----
    void textureInfo(const mw::Record& r){
        const auto p=mw::px::P1581_jog::from(r);
        mw::px::P1582_imi i;i.ada=p.ada;i.ckF=0;i.pt=p.GUID.value_or(0);i.cW=0;i.iWo=std::vector<int8_t>{};
        const std::string name="dds/"+p.TextureName.value_or("");
        Backend* b=be();
        TextureSize size;const TextureId id=b?b->acquireTexture(name,size,false):0;
        if(!id){i.cW=result::notFound;once("info:"+name,"texture info: texture missing "+name);}
        else{
            if(p.jMS&1){i.iWm=static_cast<int32_t>(size.width);i.iWn=static_cast<int32_t>(size.height);}
            if(p.jMS&2){
                AlphaImage a;std::string error;
                if(b->readAlpha(name,a,error)!=AlphaResult::ok){i.cW=result::error;mw::logWarn("SF2DRequestManager","texture info "+name+": "+error);}
                else{
                    const uint32_t w=a.width,h=a.height;
                    int32_t left=static_cast<int32_t>(w),top=static_cast<int32_t>(h),right=0,bottom=0;
                    std::vector<int8_t> bits((static_cast<size_t>(w)*h+7)/8,0);
                    const float cutoff=p.jMT;
                    for(uint32_t y=0;y<h;++y)for(uint32_t x=0;x<w;++x){
                        const size_t k=static_cast<size_t>(y)*w+x;
                        if(static_cast<float>(a.alpha[k])*(1.0f/255.0f)>=cutoff){
                            bits[k>>3]=static_cast<int8_t>(static_cast<uint8_t>(bits[k>>3])|(1u<<(k&7)));
                            const int32_t xi=static_cast<int32_t>(x),yi=static_cast<int32_t>(y);
                            if(xi<left)left=xi;if(yi<top)top=yi;if(xi>right)right=xi;if(yi>bottom)bottom=yi;
                        }
                    }
                    i.hFq=left;i.hFo=top;i.hFr=right;i.hFp=bottom;i.iWo=std::move(bits);
                }
            }
            b->releaseTexture(id);
        }
        ++sys.stats_.textureInfos;if(i.cW!=0)++perId[ids::textureInfo][1];
        if(sys.host_.post)sys.host_.post(*i.to());
    }
    template<class P> void receiptFor(const mw::Record& r,int32_t res){
        if(res!=0){++perId[r.id][1];once("res:"+std::to_string(r.id)+":"+std::to_string(res),"2D request "+std::to_string(r.id)+" result "+std::to_string(res)+" (first occurrence)");}
        const auto p=P::from(r);auto& ps=perSender[{r.id,p.ada}];++ps[0];if(p.awP)++ps[1];
        if(!p.awP && noReceiptLogged<40){++noReceiptLogged;mw::logInfo("SF2DRequestManager","diag: request "+std::to_string(r.id)+" without Receipt: ada "+std::to_string(p.ada)+" guid "+std::to_string(p.GUID.value_or(0))+" object "+std::to_string(p.bT.value_or(0))+" conditional "+std::to_string(p.jse?1:0)+" "+r.name());}
        receipt(p.ada,p.awP,p.jse,p.GUID,res);}
    int noReceiptLogged=0;
    // Test-only scene dump (DF64_TEST_UI2D_DUMP=<file under rebuild64>): the draw vector in draw order, rewritten with each stats line.
    void dump(const std::vector<Object*>& objects){
        static const std::wstring file=[]{wchar_t b[1024];const DWORD n=GetEnvironmentVariableW(L"DF64_TEST_UI2D_DUMP",b,1024);
            std::wstring f=(n>0&&n<1024)?std::wstring(b,n):std::wstring();return !f.empty()&&mw::insidePort(f)?f:std::wstring();}();
        if(file.empty())return;
        FILE* out=nullptr;if(_wfopen_s(&out,file.c_str(),L"wb")!=0||!out)return;
        const auto narrow=[](const std::wstring& w){if(w.empty())return std::string();const int n=WideCharToMultiByte(CP_UTF8,0,w.data(),static_cast<int>(w.size()),nullptr,0,nullptr,nullptr);
            std::string o(static_cast<size_t>(n),' ');WideCharToMultiByte(CP_UTF8,0,w.data(),static_cast<int>(w.size()),o.data(),n,nullptr,nullptr);for(auto& c:o)if(c=='\n'||c=='\r')c='|';return o;};
        fprintf(out,"newGUI(scissor clip)=%d objects=%zu\n",newInputMethod()?1:0,objects.size());
        size_t k=0;
        for(Object* o:objects){
            fprintf(out,"%zu z=%.6f guid=%llu ",k++,o->z,static_cast<unsigned long long>(o->guid));
            switch(o->type){
            case object_type::text:{const auto& t=static_cast<const Text&>(*o);const Font* f=scene().font(t.fontGuid);
                fprintf(out,"TEXT rect=%d,%d,%d,%d color=%08x dm=0x%x dt=0x%x font=[%s] postclip=%d(%d,%d,%d,%d) \"%s\"\n",truncInt(t.posX),truncInt(t.posY),truncInt(t.stopX),truncInt(t.stopY),
                    t.color,t.displayMethod,t.format,f?f->desc.c_str():"MISSING",t.usePostClip?1:0,t.postClip.left,t.postClip.top,t.postClip.right,t.postClip.bottom,narrow(t.text).c_str());break;}
            case object_type::sprite:{const auto& s=static_cast<const Sprite&>(*o);
                fprintf(out,"SPRITE %s base=%.1f,%.1f draw=%.1f,%.1f color=%08x clip=%d(%d,%d,%d,%d) src=(%d,%d,%d,%d) scale=%d(%.3f,%.3f) rot=%d(%.3f)\n",s.textureName.c_str(),s.baseX,s.baseY,s.drawX,s.drawY,s.color,
                    s.clipping?1:0,s.clip.left,s.clip.top,s.clip.right,s.clip.bottom,s.source.left,s.source.top,s.source.right,s.source.bottom,s.useScaling?1:0,s.scaleX,s.scaleY,s.useRotation?1:0,s.rotation);break;}
            default:fprintf(out,"type 0x%x\n",o->type);
            }
        }
        fclose(out);
    }
    void logStats(const Ui2DStats& st,const std::vector<Object*>& objects){
        const size_t drawn=objects.size();
        const uint64_t now=GetTickCount64();if(now<nextStatsLog)return;nextStatsLog=now+10000;
        dump(objects);
        std::string t="stats: frames "+std::to_string(st.framesDrawn)+" objects in draw vector "+std::to_string(drawn)+" receipts "+std::to_string(st.receipts)+" imi "+std::to_string(st.textureInfos)+" missing-font draws "+std::to_string(st.missingFonts)+"; per id [requests/non-zero/receipts]:";
        for(const auto& [id,c]:perId)t+=" 0x"+[](uint16_t v){char b[8];snprintf(b,sizeof b,"%x",v);return std::string(b);}(id)+"="+std::to_string(c[0])+"/"+std::to_string(c[1])+"/"+std::to_string(c[2]);
        t+="; per sender [id:requesting GUID=requests/with Receipt]:";
        for(const auto& [k,c]:perSender)t+=" "+std::to_string(k.first)+":"+std::to_string(k.second)+"="+std::to_string(c[0])+"/"+std::to_string(c[1]);
        mw::logInfo("SF2DRequestManager",t);
    }
    void dispatch(const mw::Record& r){
        engineGuid=kNoGuid;currentId=r.id;++perId[r.id][0];
        int32_t res=result::error;
        switch(r.id){
        case ids::font:res=font(r);receiptFor<mw::px::P147_ieg>(r,res);return;
        case ids::life:res=life(r);receiptFor<mw::px::P148_aba>(r,res);return;
        case ids::scroll:res=scroll(r);receiptFor<mw::px::P150_hgg>(r,res);return;
        case ids::spriteDC:res=spriteDC(r);receiptFor<mw::px::P151_hrt>(r,res);return;
        case ids::sprite:res=sprite(r);receiptFor<mw::px::P152_gsw>(r,res);return;
        case ids::text:res=text(r);receiptFor<mw::px::P153_eep>(r,res);return;
        case ids::cursor:res=cursor(r);receiptFor<mw::px::P154_jk>(r,res);return;
        case ids::polyLine:res=polyLine(r);receiptFor<mw::px::P1121_dmu>(r,res);return;
        case ids::textureInfo:textureInfo(r);return;
        default:   // 0x95 cld abstract base and anything else: SF2DRequestManager.cpp:170, no receipt
            ++sys.stats_.unknown;
            mw::logWarn("SF2DRequestManager",std::string("Unknown 2D Request: ")+std::to_string(r.id));
            mw::Unimplemented::get().report("2D request",r.id,r.name(),"Unknown 2D Request (original: logged, no receipt)");
        }
    }
};

Ui2DSystem::Ui2DSystem(Host host):host_(std::move(host)),scene_(std::make_unique<Scene>()),manager_(std::make_unique<Manager>(*this)){}
Ui2DSystem::~Ui2DSystem(){
    // Release every backend resource before the backend (and then the device) goes away.
    if(backend_)releaseAll(*scene_,*backend_);
    scene_->clear();manager_.reset();backend_.reset();
}
bool Ui2DSystem::handles(uint16_t id){
    switch(id){
    case ids::font:case ids::life:case ids::base:case ids::scroll:case ids::spriteDC:case ids::sprite:case ids::text:case ids::cursor:
    case ids::polyLine:case ids::textureInfo:return true;
    default:return false;
    }
}
void Ui2DSystem::backend(std::unique_ptr<Backend> b){
    if(backend_){
        // Objects reference ids of the old backend: the scene cannot survive a backend change.
        releaseAll(*scene_,*backend_);
        scene_->clear();
    }
    backend_=std::move(b);
}
void Ui2DSystem::dispatch(const mw::Record& r){
    ++stats_.requests;
    try{manager_->dispatch(r);}
    catch(const std::exception& e){
        mw::logError("SF2DRequestManager",std::string("request ")+std::to_string(r.id)+" ("+r.name()+") failed: "+e.what());
        mw::Unimplemented::get().report("2D request failure",r.id,r.name(),e.what());
    }
}
void Ui2DSystem::render(){
    Backend* b=backend_.get();
    if(!enabled_ || !b || !b->ready())return;
    const bool scissorClip=newInputMethod();
    const auto& objects=scene_->rebuildDrawVector();
    b->begin();
    for(Object* o:objects){
        switch(o->type){
        case object_type::text:{
            const auto& t=static_cast<const Text&>(*o);
            if((t.color>>24)==0)break;
            const Font* f=scene_->font(t.fontGuid);
            if(!f){++stats_.missingFonts;manager_->once("font:"+std::to_string(t.fontGuid),"Could not find the font for this text");break;}
            TextDraw d;d.font=f->font;d.text=&t.text;d.format=t.format;d.color=t.color;
            d.rect=RectI{truncInt(t.posX),truncInt(t.posY),truncInt(t.stopX),truncInt(t.stopY)};
            // The post-clipping rectangle is relative to the text position: 01211224-01211279 [D] add
            // cvttss2si(Position.x) to left/right and cvttss2si(Position.y) to top/bottom before SetScissorRect.
            // (Java eir sends getClipX()/getClipY() + size, i.e. text-local coordinates.)
            d.scissor=t.usePostClip;
            d.scissorRect=RectI{t.postClip.left+d.rect.left,t.postClip.top+d.rect.top,t.postClip.right+d.rect.left,t.postClip.bottom+d.rect.top};
            b->draw(d);++stats_.texts;break;}
        case object_type::sprite:{
            const auto& s=static_cast<const Sprite&>(*o);
            if((s.color>>24)==0)break;
            SpriteDraw d;d.texture=s.texture;d.color=s.color;
            if(s.clipping && !scissorClip){d.useSource=true;d.source=s.source;d.x=s.drawX;d.y=s.drawY;}
            else if(s.clipping){d.scissor=true;d.scissorRect=s.clip;d.x=s.baseX;d.y=s.baseY;}
            else{d.x=s.drawX;d.y=s.drawY;}
            if(s.useRotation){d.transform=SpriteDraw::Transform::rotate;d.rotation=s.rotation;d.centre=s.centre;d.rotateScales=s.useScaling;d.scaleX=s.scaleX;d.scaleY=s.scaleY;}
            else if(s.useScaling){d.transform=SpriteDraw::Transform::scale;d.scaleX=s.scaleX;d.scaleY=s.scaleY;}
            b->draw(d);++stats_.sprites;break;}
        case object_type::spriteDC:{
            const auto& s=static_cast<const SpriteDC&>(*o);
            if(const SurfaceSource src=gSurfaceSource.load(); src && s.texture && s.callId){   // [2026-10-28] 00d13400 isDirty -> lockBuffer -> copy
                SurfaceFrame f;
                if(src(s.callId,!s.filled,f) && f.pixels){b->updateSurfaceTexture(s.texture,f.pixels,f.strideBytes,f.rect);s.filled=true;}
            }
            if((s.color>>24)==0)break;
            SpriteDraw d;d.texture=s.texture;d.color=s.color;d.x=s.transX;d.y=s.transY;
            if(s.clipping){d.useSource=true;d.source=s.clip;}
            if(s.useRotation){d.transform=SpriteDraw::Transform::rotate;d.rotation=s.rotation;d.centre=s.centre;d.rotateScales=s.useScaling;d.scaleX=s.scaleX;d.scaleY=s.scaleY;}
            else if(s.useScaling){d.transform=SpriteDraw::Transform::scale;d.scaleX=s.scaleX;d.scaleY=s.scaleY;}
            b->draw(d);++stats_.sprites;break;}
        case object_type::cursor:{
            auto& c=static_cast<Cursor&>(*o);
            CursorUpdate u;u.texture=c.texture;u.hotX=c.hotX;u.hotY=c.hotY;u.x=c.x;u.y=c.y;u.properties=c.hotDirty;u.position=c.posDirty;
            if(u.properties||u.position)b->updateCursor(u);
            c.hotDirty=c.posDirty=false;break;}
        default:break;   // 0x17 scroll is never drawn [D]; 0x4a polylines in the second pass
        }
    }
    b->end();
    for(Object* o:objects){
        if(o->type!=object_type::polyLine)continue;
        const auto& l=static_cast<const PolyLine&>(*o);
        if(l.points.size()<2){if(l.points.empty())manager_->once("polyline0","polyline without points (original aborts)");continue;}
        PolyLineDraw d;d.points=&l.points;d.color=l.color;b->polyLine(d);++stats_.polyLines;
    }
    b->finish();
    ++stats_.framesDrawn;
    manager_->logStats(stats_,objects);
}
void Ui2DSystem::deviceLost(){if(backend_)backend_->lostDevice();}
void Ui2DSystem::deviceReset(){if(backend_)backend_->resetDevice();windowActive(true);}
void Ui2DSystem::windowActive(bool active){
    if(!active)return;
    scene_->forEach([](const Object& o){if(o.type==object_type::cursor){auto& c=const_cast<Cursor&>(static_cast<const Cursor&>(o));c.hotDirty=c.posDirty=true;}});
}
}
