#include "ui2d_scene.hpp"
namespace df64::ui2d {
void Scene::zInsert(Object& o){
    if(o.inZ)return;
    o.zIt=z_.insert(std::make_pair(o.z,&o));   // multimap insert = upper bound: equal keys after existing ones (0127d6f0)
    o.inZ=true;
}
void Scene::zErase(Object& o){
    if(!o.inZ)return;
    z_.erase(o.zIt);o.inZ=false;
}
int32_t Scene::add(std::unique_ptr<Object> object){
    Object& o=*object;
    auto& map=o.type==object_type::font?fonts_:drawables_;
    auto it=map.find(o.guid);
    if(it!=map.end()){
        // 01266b90 overwrites the key and does not free the previous object [G]: it stays drawn while visible.
        orphans_.push_back(std::move(it->second));
        it->second=std::move(object);
    }else map.emplace(o.guid,std::move(object));
    if(o.type!=object_type::font && o.visible)zInsert(o);
    return 0;
}
Object* Scene::find(uint64_t guid)const{
    if(const auto a=drawables_.find(guid);a!=drawables_.end())return a->second.get();
    if(const auto b=fonts_.find(guid);b!=fonts_.end())return b->second.get();
    return nullptr;
}
Font* Scene::font(uint64_t guid)const{
    const auto b=fonts_.find(guid);
    return b==fonts_.end()?nullptr:static_cast<Font*>(b->second.get());
}
std::unique_ptr<Object> Scene::remove(uint64_t guid){
    std::unique_ptr<Object> out;
    if(auto a=drawables_.find(guid);a!=drawables_.end()){out=std::move(a->second);drawables_.erase(a);}
    else if(auto b=fonts_.find(guid);b!=fonts_.end()){out=std::move(b->second);fonts_.erase(b);}
    if(out){
        zErase(*out);
        for(auto it=draw_.begin();it!=draw_.end();)if(*it==out.get())it=draw_.erase(it);else ++it;
    }
    return out;
}
void Scene::setVisible(Object& o,bool visible){
    if(o.visible==visible)return;
    o.visible=visible;
    if(o.type==object_type::font)return;
    if(visible)zInsert(o);else zErase(o);
}
void Scene::setZ(Object& o,float z){
    if(o.z==z)return;
    const bool wasIn=o.inZ;zErase(o);o.z=z;
    if(wasIn)zInsert(o);
}
const std::vector<Object*>& Scene::rebuildDrawVector(){
    draw_.clear();draw_.reserve(z_.size());
    for(const auto& [z,o]:z_)draw_.push_back(o);   // begin -> end: ascending Z [I traversal direction]
    return draw_;
}
void Scene::clear(){
    z_.clear();draw_.clear();drawables_.clear();fonts_.clear();orphans_.clear();
}
}
