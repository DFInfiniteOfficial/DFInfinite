#pragma once
// SF2DScene (*(owner+0x1c)+0x1a4) and its render objects (specs/requests/01_ui_2d.md 1.3, per-request sections).
//   Map A (+0x0c): GUID -> drawable (text, scroll, sprite, spriteDC, cursor, polyline); insert 01266b90 overwrites a
//                  key WITHOUT freeing the old object [G] (kept here as an owned orphan that stays in the Z multimap).
//   Map B (+0x6c): GUID -> fonts (0127d690). Find 0127d300 = A then B. Remove 0127d350.
//   Z multimap (+0x30): std::multimap<float,obj*>, equal keys after existing ones (0127d6f0); an object is in it only
//                  while Visible (0127d050 / 0127d0b0 / 0127d140).
//   Draw vector (+0x74): rebuilt each frame by in-order traversal (0127d250): ascending ZPos, higher Z on top.
// API-independent: objects hold backend ids, never device resources.
#include "ui2d_backend.hpp"
#include <map>
#include <memory>
#include <string>
#include <vector>
namespace df64::ui2d {
namespace object_type {   // vtbl[1] type ids
constexpr uint32_t text=0x16,scroll=0x17,sprite=0x18,font=0x29,spriteDC=0x39,cursor=0x40,polyLine=0x4a;
}
struct Object {
    uint32_t type=0;uint64_t guid=0,requesting=0;float z=0;bool visible=false;int32_t group=0;
    bool inZ=false;std::multimap<float,Object*>::iterator zIt{};
    explicit Object(uint32_t t):type(t){}
    virtual ~Object()=default;
};
struct Font final : Object {FontId font=0;std::string desc;Font():Object(object_type::font){}};   // desc: diagnostics only
struct Text final : Object {
    RectI postClip{};bool usePostClip=false;uint32_t color=0;int32_t displayMethod=0;uint32_t format=0;uint64_t fontGuid=0;
    float posX=0,posY=0,stopX=0,stopY=0;std::wstring text;
    Text():Object(object_type::text){}
};
struct Scroll final : Object {   // stored, never drawn (no case in 01210be0) [D]
    uint32_t color=0;uint64_t fontGuid=0;bool forward=false;int32_t x=0,y=0,width=0,tempo=0;std::string text;
    Scroll():Object(object_type::scroll){}
};
struct Sprite final : Object {
    bool inScreenSpace=false,useScaling=false,useRotation=false,clipping=false;
    float scaleX=1,scaleY=1;std::array<float,3> centre{};
    float drawX=0,drawY=0;          // +0x44 draw position
    float baseX=0,baseY=0;          // +0x50 base position
    float rotation=0;TextureId texture=0;std::string textureName;uint32_t color=0;
    RectI source{};                 // +0x6c current source RECT
    RectI clip{};                   // +0x7c base clip RECT
    Sprite():Object(object_type::sprite){}
};
struct SpriteDC final : Object {   // browser surface sprite; pixels from ui2d::setSurfaceSource (the browser host)
    mutable bool filled=false;      // [2026-10-28] the first copy is the whole view (00d13400 flag +0x30)
    uint64_t callId=0;int32_t width=0,height=0;bool exactSize=false,clipping=false,useScaling=false,useRotation=false;
    float scaleX=1,scaleY=1,rotation=0,transX=0,transY=0;std::array<float,3> centre{};RectI clip{};uint32_t color=0;TextureId texture=0;
    SpriteDC():Object(object_type::spriteDC){}
};
struct Cursor final : Object {
    TextureId texture=0;int32_t hotX=0,hotY=0,x=0,y=0;bool hotDirty=true,posDirty=true;
    Cursor():Object(object_type::cursor){}
};
struct PolyLine final : Object {
    uint32_t color=0;std::vector<std::array<float,3>> points;float posX=0,posY=0,scaleX=0,scaleY=0;
    PolyLine():Object(object_type::polyLine){}
};

class Scene {
public:
    // 0127d050: map A (or B for fonts); into the Z multimap only if visible. Result 0.
    int32_t add(std::unique_ptr<Object> object);
    Object* find(uint64_t guid)const;                    // 0127d300
    std::unique_ptr<Object> remove(uint64_t guid);       // 0127d350 (nullptr = absent)
    void setVisible(Object& o,bool visible);             // 0127d0b0
    void setZ(Object& o,float z);                        // 0127d140
    const std::vector<Object*>& rebuildDrawVector();     // 0127d250
    Font* font(uint64_t guid)const;
    size_t duplicates()const{return orphans_.size();}
    // Every owned object (map A, map B, orphans): used for teardown/release.
    template<class F> void forEach(F&& f)const{for(const auto& [g,o]:drawables_)f(*o);for(const auto& [g,o]:fonts_)f(*o);for(const auto& o:orphans_)f(*o);}
    void clear();
private:
    void zInsert(Object& o);
    void zErase(Object& o);
    std::map<uint64_t,std::unique_ptr<Object>> drawables_,fonts_;
    std::vector<std::unique_ptr<Object>> orphans_;   // duplicate-GUID leak of 01266b90, still drawn while visible
    std::multimap<float,Object*> z_;
    std::vector<Object*> draw_;
};
}
