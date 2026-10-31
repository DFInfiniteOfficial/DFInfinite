"""Prepare exact integration edits on copies. --apply is for the coordinator only."""
from pathlib import Path
import argparse,hashlib,json
ap=argparse.ArgumentParser();ap.add_argument('--apply',action='store_true');args=ap.parse_args()
base=Path(__file__).resolve().parents[2];own=base/'visual_dev';dest=base if args.apply else own/'out/icheck'
files=['CMakeLists.txt','native/middleware/mw_world.hpp','native/middleware/mw_world.cpp','native/middleware/mw_engine.cpp','native/middleware/mw_engine.hpp','native/middleware/mw_physics.cpp']
original={name:(base/name).read_bytes() for name in files};text={name:data.decode('utf-8-sig').replace('\r\n','\n') for name,data in original.items()}
def edit(name,old,new):
 if text[name].count(old)!=1:raise RuntimeError(f'{name}: anchor must occur exactly once: {old[:140]}')
 text[name]=text[name].replace(old,new,1)
w='native/middleware/mw_world';e='native/middleware/mw_engine';physics='native/middleware/mw_physics.cpp'
a='target_sources(SFMiddleWare64 PRIVATE native/region_objects.cpp native/actor_world.cpp)'
edit('CMakeLists.txt',a,a+'''
# Isolated equipment/visuals adapter; link checks only belong to visual_dev's own build.
set(DF64_VISUAL_LINK_CHECK OFF CACHE BOOL "Isolated visual link check" FORCE)
add_subdirectory(visual_dev)
target_link_libraries(SFMiddleWare64 PRIVATE dfvisual)
''')
edit(w+'.hpp','#include <memory>','#include <memory>\n#include "visual_integration.hpp"')
edit(w+'.hpp','    ActorDispatch& actors();','    ActorDispatch& actors();\n    visual::VisualSystem& visuals();')
edit(w+'.cpp','std::unique_ptr<ActorWorldRenderer> actorRenderer;','std::unique_ptr<visual::VisualSystem> visuals;std::unique_ptr<visual::VisualRenderer> actorRenderer;')
edit(w+'.cpp','    m.actorRenderer=std::make_unique<ActorWorldRenderer>(m.device.Get(),*m.definitions,*m.shaders,*m.catalog);','''    m.visuals=std::make_unique<visual::VisualSystem>(*m.actors,*m.spawner,*m.definitions,*m.shaders,*m.catalog,*m.bindings,visual::VisualSystem::Host{});
    m.actorRenderer=std::make_unique<visual::VisualRenderer>(m.device.Get(),*m.visuals,*m.catalog);''')
edit(w+'.cpp','ActorObjectRequests& GameWorld::objects(){','visual::VisualSystem& GameWorld::visuals(){return *impl_->visuals;}\nActorObjectRequests& GameWorld::objects(){')
edit(w+'.cpp','void GameWorld::registerActor(uint64_t guid,const std::string& key){impl_->actorDefinitions[guid]=key;}','void GameWorld::registerActor(uint64_t guid,const std::string& key){impl_->actorDefinitions[guid]=key;impl_->visuals->track(guid,key);}')
edit(w+'.cpp','void GameWorld::forgetActor(uint64_t guid){','void GameWorld::forgetActor(uint64_t guid){impl_->visuals->forget(guid);')
edit(w+'.cpp','if(!p || !m.actors->contains(guid) || m.hidden.count(guid))continue;','if(!p || !m.visuals->renderable(guid))continue;')
edit(w+'.cpp','''            if(auto* mixer=m.actors->mixer(guid)){   // driven by the original track requests (0x66/0x65/0x62)
                if(!m.timerInactive.count(guid))m.actors->advanceTracksTo(guid,std::max(totalTime,mixer->time()));
            }else m.actors->advanceTime(guid,frameTime,1.0f);''','''            m.visuals->advanceActor(guid,totalTime,frameTime,!m.timerInactive.count(guid));''')
draw_anchors=['        if(!placed.empty()){const auto a=m.actorRenderer','        if(!placed.empty()){\n            const auto a=m.actorRenderer']
matching=[a for a in draw_anchors if text[w+'.cpp'].count(a)==1]
if len(matching)!=1:raise RuntimeError('mw_world actor draw anchor changed; inspect before updating')
edit(w+'.cpp',matching[0],'        m.visuals->tick(totalTime);\n'+matching[0])
edit(w+'.cpp','m.actorRenderer->draw(*m.actors,placed,viewProj,static_cast<float>(totalTime),static_cast<float>(frameTime),lighting)','m.actorRenderer->draw(*m.actors,placed,viewProj,static_cast<float>(totalTime),static_cast<float>(frameTime),lighting,&regionCamera.view,&regionCamera.projection)')
a='        world_->objects().physicsUnlink([this](uint64_t g,bool removed){physics_->unlink(g,removed);});'
edit(e+'.cpp',a,a+'''
        world_->visuals().host(visual::VisualSystem::Host{
            [this](const Record& rec){if(app_.java)app_.java->post(rec);},
            [this](uint64_t g,ActorPlacement& p){return world_->objectPose(g,p.position,p.rotation);},
            [this](uint64_t g){return world_->visible(g);},
            [this](uint64_t g,bool attach,bool collision){
                auto* bridge=dynamic_cast<visual::AttachmentPhysics*>(physics_.get());
                return bridge?bridge->visualAttach(g,attach,collision):!physics_->fixedPosition(g).has_value();},
            [this](uint64_t g,const ActorPlacement& p){
                if(auto* bridge=dynamic_cast<visual::AttachmentPhysics*>(physics_.get()))bridge->visualFollow(g,p);
                ObjectMovementRequest move;move.objectGuid=g;move.mode=move_modes::setAbsolute;move.position=p.position;move.rotation=p.rotation;
                (void)world_->objects().move(move);},
            [this](uint64_t g,bool visible){world_->setVisible(g,visible);}});
''')
edit(e+'.cpp','#include "ui2d_d3d9.hpp"','#include "ui2d_d3d9.hpp"\n#include "attachment_physics.hpp"')
edit(physics,'#include "mw_physics.hpp"','#include "mw_physics.hpp"\n#include "attachment_physics.hpp"')
edit(physics,'class NativePhysics final : public PhysicsWorld, private EngineLink {','class NativePhysics final : public PhysicsWorld, private EngineLink, public visual::AttachmentPhysics {\n    visual::AttachmentPhysicsState visualAttachments_;')
edit(physics,'    ~NativePhysics()override{world_.simulation(nullptr);}','''    ~NativePhysics()override{world_.simulation(nullptr);}
    bool visualAttach(uint64_t g,bool attach,bool collision)override{return visualAttachments_.change(sim_,walk_,other_,g,attach,collision);}
    void visualFollow(uint64_t g,const ActorPlacement& p)override{visualAttachments_.follow(sim_,g,p);}
''')
edit(physics,'    void unlink(uint64_t guid,bool removed)override{','    void unlink(uint64_t guid,bool removed)override{\n        visualAttachments_.erase(guid);')
a='    switch(r.id){\n    case 0xad:plainAssemble(r);return;'
edit(e+'.cpp',a,'''    if(world_ && visual::VisualSystem::handles(r.id)){world_->visuals().dispatch(r,clockTotal_);return;}
'''+a)
# Validate all anchors and concurrent source hashes before any writes.
for name,data in original.items():
 if (base/name).read_bytes()!=data:raise RuntimeError(f'{name} changed during preparation; retry')
if args.apply:
 prior=own/'out/icheck/manifest.json'
 if not prior.exists():raise RuntimeError('Run check first')
 checks=json.loads(prior.read_text())['source_sha256']
 for name,data in original.items():
  if checks.get(name)!=hashlib.sha256(data).hexdigest():raise RuntimeError(f'{name} changed since check; rerun check and compile')
for name,value in text.items():
 output=dest/name;output.parent.mkdir(parents=True,exist_ok=True)
 output.write_bytes(value.replace('\n','\r\n').encode('utf-8'))
manifest={'mode':'apply' if args.apply else 'check','source_sha256':{n:hashlib.sha256(b).hexdigest() for n,b in original.items()},'patched_sha256':{n:hashlib.sha256((dest/n).read_bytes()).hexdigest() for n in files}}
# Always keep manifests inside visual_dev, including -Apply.
report=own/'out'/('applied.json' if args.apply else 'icheck/manifest.json');report.write_text(json.dumps(manifest,indent=2))
print(('APPLIED' if args.apply else 'CHECK COPIES ONLY')+': '+str(dest));print('\n'.join(files))
