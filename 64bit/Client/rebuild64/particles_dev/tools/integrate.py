"""Check prepares copies. Apply is a future coordinator action, never used in isolation."""
from pathlib import Path
import argparse,hashlib,json
parser=argparse.ArgumentParser();parser.add_argument('--apply',action='store_true');args=parser.parse_args()
base=Path(__file__).resolve().parents[2];own=base/'particles_dev';dest=base if args.apply else own/'out/icheck'
files=['CMakeLists.txt','native/middleware/mw_world.hpp','native/middleware/mw_world.cpp','native/middleware/mw_engine.cpp']
original={name:(base/name).read_bytes() for name in files};text={n:b.decode('utf-8-sig').replace('\r\n','\n') for n,b in original.items()}
def edit(name,old,new):
 if text[name].count(old)!=1:raise RuntimeError(f'{name}: anchor must occur exactly once: {old[:120]}')
 text[name]=text[name].replace(old,new,1)
w='native/middleware/mw_world';e='native/middleware/mw_engine.cpp'
a='target_sources(SFMiddleWare64 PRIVATE native/region_objects.cpp native/actor_world.cpp)'
edit('CMakeLists.txt',a,a+'\nadd_subdirectory(particles_dev)\ntarget_link_libraries(SFMiddleWare64 PRIVATE dfparticles)\n')
edit(w+'.hpp','#include <memory>','#include <memory>\n#include "particle_system.hpp"')
edit(w+'.hpp','    ActorDispatch& actors();','    ActorDispatch& actors();\n    particles::ParticleSystem& particles();')
edit(w+'.cpp','#include "mw_world.hpp"','#include "mw_world.hpp"\n#include "particle_d3d9.hpp"\n#include "particle_random.hpp"')
edit(w+'.cpp','    std::function<void()> overlay,onLost;','''    std::unique_ptr<particles::ParticleSystem> particleSystem;
    std::unique_ptr<particles::D3D9Renderer> particleRenderer;
    std::function<void()> overlay,onLost;''')
a='    m.objects=std::make_unique<ActorObjectRequests>(*m.actors);'
edit(w+'.cpp',a,a+'''
    m.particleSystem=std::make_unique<particles::ParticleSystem>();
    particles::D3D9Renderer::Host particleHost;
    // Original random law; isolated seed is a fidelity limitation (PARTICLES_IMPL.md).
    auto particleRandom=std::make_shared<particles::LegacyRandom>(1);
    particleHost.random=[particleRandom](float lo,float hi){return particleRandom->range(lo,hi);};
    particleHost.visible=[this](uint64_t g){return impl_->objects->placement(g)!=nullptr&&visible(g);};
    // Do not opt in to approximate render-box weather.
    m.particleRenderer=std::make_unique<particles::D3D9Renderer>(m.device.Get(),*m.catalog,std::move(particleHost));
''')
edit(w+'.cpp','ActorDispatch& GameWorld::actors(){','particles::ParticleSystem& GameWorld::particles(){return *impl_->particleSystem;}\nActorDispatch& GameWorld::actors(){')
edit(w+'.cpp','void GameWorld::forgetActor(uint64_t guid){','void GameWorld::forgetActor(uint64_t guid){impl_->particleSystem->forget(guid);')
a='        profile.mark("actors");if(m.overlay)m.overlay();profile.mark("ui");'
edit(w+'.cpp',a,'''        profile.mark("actors");
        particles::Frame particleFrame;particleFrame.view=regionCamera.view;particleFrame.viewProjection=viewProj;
        particleFrame.totalTime=static_cast<float>(totalTime);particleFrame.accurateTime=static_cast<float>(totalTime);
        particleFrame.delta=static_cast<float>(frameTime);particleFrame.lighting=lighting;
        const auto particleStats=m.particleRenderer->draw(*m.particleSystem,particleFrame);
        for(const auto& reason:particleStats.reasons)Unimplemented::get().report("particles",0,"draw",reason.first);
'''+a)
a='if(m.onLost)m.onLost();'
if text[w+'.cpp'].count(a)!=2:raise RuntimeError('world lost-device anchors changed')
text[w+'.cpp']=text[w+'.cpp'].replace(a,'m.particleRenderer->lost();'+a)
a='        world_->objects().physicsUnlink([this](uint64_t g,bool removed){physics_->unlink(g,removed);});'
edit(e,a,a+'''
        world_->particles().host(particles::ParticleSystem::Host{
            [this](const Record& response){if(app_.java)app_.java->post(response);},
            [this](uint64_t hint){return world_->newLocalGuid(hint);},
            [this](uint64_t id,const particles::V3& position){
                if(world_->objects().exists(id))return false;
                world_->objects().insertEngineObject(id,ActorPlacement{position,{0,0,0,1}});return true;},
            [this](uint64_t id){ObjectRemoveRequest r;r.objectGuid=id;r.mode=2;return world_->objects().remove(r);},
            [this](uint64_t id,particles::V3& position){std::array<float,4> rotation{};return world_->objectPose(id,position,rotation);},
            [this](uint64_t id,const particles::V3& position){ObjectMovementRequest r;r.objectGuid=id;r.mode=move_modes::setAbsolute;r.position=position;return world_->objects().move(r)==0;},
            [](uint16_t id,const std::string& why){Unimplemented::get().report("particles",id,"request",why);}});
''')
a='    switch(r.id){\n    case 0xad:plainAssemble(r);return;'
edit(e,a,'    if(world_&&particles::ParticleSystem::handles(r.id)){world_->particles().dispatch(r);return;}\n'+a)
for n,b in original.items():
 if (base/n).read_bytes()!=b:raise RuntimeError(f'{n} changed during check; retry')
if args.apply:
 manifest=own/'out/icheck/manifest.json'
 if not manifest.exists():raise RuntimeError('Run check and compile copies before Apply')
 checked=json.loads(manifest.read_text())
 for n,b in original.items():
  if checked['source_sha256'].get(n)!=hashlib.sha256(b).hexdigest():raise RuntimeError(f'{n} changed since check')
  if checked['patched_sha256'].get(n)!=hashlib.sha256(text[n].replace('\n','\r\n').encode('utf-8')).hexdigest():raise RuntimeError('Patch changed since check; rerun check')
for n,t in text.items():
 output=dest/n;output.parent.mkdir(parents=True,exist_ok=True);output.write_bytes(t.replace('\n','\r\n').encode('utf-8'))
manifest={'mode':'apply' if args.apply else 'check','source_sha256':{n:hashlib.sha256(b).hexdigest() for n,b in original.items()},'patched_sha256':{n:hashlib.sha256((dest/n).read_bytes()).hexdigest() for n in files}}
(own/'out'/('applied.json' if args.apply else 'icheck/manifest.json')).write_text(json.dumps(manifest,indent=2))
print(('APPLIED' if args.apply else 'CHECK COPIES ONLY')+': '+str(dest));print('\n'.join(files))
