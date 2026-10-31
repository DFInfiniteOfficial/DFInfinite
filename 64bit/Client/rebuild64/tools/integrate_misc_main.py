"""Prepare the misc_dev integration edits on copies (default) or apply them (--apply, coordinator only).

Check mode writes patched copies under misc_dev/out/icheck and a manifest with the source hashes. --apply requires
a previous check whose hashes still match every source file, so a concurrent edit forces a new check.
Every anchor must occur exactly once. Line endings of each file are preserved.
"""
from pathlib import Path
import argparse, hashlib, json

ap = argparse.ArgumentParser()
ap.add_argument('--apply', action='store_true')
args = ap.parse_args()
base = Path(__file__).resolve().parents[1]
own = base / 'reports/overnight/misc_integration'
dest = base if args.apply else own / 'out/icheck'
files = ['CMakeLists.txt', 'native/middleware/mw_engine.hpp', 'native/middleware/mw_engine.cpp', 'native/middleware/mw_world.cpp']
original = {name: (base / name).read_bytes() for name in files}
crlf = {name: b'\r\n' in data for name, data in original.items()}
text = {name: data.decode('utf-8-sig').replace('\r\n', '\n') for name, data in original.items()}
bom = {name: data.startswith(b'\xef\xbb\xbf') for name, data in original.items()}


def edit(name, old, new):
    if text[name].count(old) != 1:
        raise RuntimeError(f'{name}: anchor must occur exactly once ({text[name].count(old)}): {old[:160]!r}')
    text[name] = text[name].replace(old, new, 1)


cm, eh, ec, wc = files
a = 'target_link_libraries(SFMiddleWare64 PRIVATE dfaudio)'
edit(cm, a, a + '''
# Isolated cloud layer + remaining "other" engine requests (misc_dev/INTEGRATION.md).
set(DF64_MISC_LINK_CHECK OFF CACHE BOOL "Misc standalone link check" FORCE)
add_subdirectory(misc_dev "${CMAKE_CURRENT_BINARY_DIR}/misc_dev")
target_link_libraries(SFMiddleWare64 PRIVATE dfmisc)''')

a = 'namespace df64::mw {\nclass GameWorld;class CombatRuntime;'
edit(eh, a, 'namespace df64::misc {class MiscRequests;}\n' + a)
a = '    std::unique_ptr<CombatRuntime> combat_;'
edit(eh, a, a + '\n    std::unique_ptr<misc::MiscRequests> misc_;   // misc_dev: camera info, interpolating timer, system, terrain editor')

edit(ec, '#include "attachment_physics.hpp"', '#include "attachment_physics.hpp"\n#include "misc_integration.hpp"')
a = 'cameras_.onCreate=[this](const SceneCamera& c){if(world_)world_->cameraStreaming(c);};'
edit(ec, a, '''misc_=std::make_unique<misc::MiscRequests>(misc::MiscHost{   // misc_dev/INTEGRATION.md
        [this](const Record& rec){if(app_.java)app_.java->post(rec);},
        [this](uint64_t hint){return world_?world_->newLocalGuid(hint):hint;},
        [this](uint64_t g,std::array<float,3>& p,std::array<float,4>& q){   // engine 16.16 placement, not the stream render pose
            const auto* pl=world_?world_->objects().placement(g):nullptr;if(!pl)return false;p=pl->position;q=pl->rotation;return true;},
        [this](uint64_t g,const std::array<float,3>& p,const std::array<float,4>& q){
            if(!world_)return false;ObjectMovementRequest move;move.objectGuid=g;move.mode=move_modes::setAbsolute;move.position=p;move.rotation=q;
            return world_->objects().move(move)==0;},
        [this](uint64_t g)->std::optional<misc::MiscCamera>{
            const auto* c=cameras_.audioLookup(g);if(!c)return std::nullopt;
            misc::MiscCamera v;v.eye=c->view.eye;v.rotation=c->view.rotation;v.fov=c->view.fov;v.nearPlane=c->view.nearPlane;v.farPlane=c->view.farPlane;v.active=c->active;return v;},
        [this]()->std::array<int,2>{
            SIZE s{app_.config.width,app_.config.height};if(app_.window)s=app_.window->clientSize();
            return {app_.config.width>0?app_.config.width:static_cast<int>(s.cx),app_.config.height>0?app_.config.height:static_cast<int>(s.cy)};},
        [this]{return world_!=nullptr;}});
    ''' + a)
a = '    switch(r.id){\n    case 0xad:plainAssemble(r);return;'
edit(ec, a, '    if(misc_ && misc_->dispatch(r,clockTotal_))return;   // misc_dev ids (MiscRequests::handles)\n' + a)
a = '    profile.mark("requests");'
edit(ec, a, '    if(misc_)misc_->tick(clock.totalTime,clock.frameTime);   // 0126ac60 interpolating timers after the request dispatch\n' + a)

edit(wc, '#include "../texture.hpp"', '#include "../texture.hpp"\n#include "misc_integration.hpp"')
a = '    std::map<std::string,SkyAsset> skyAssets;'
edit(wc, a, a + '\n    std::unique_ptr<misc::CloudLayer> clouds;   // misc_dev cloud hemisphere (released before the device)')
a = ('        for(const auto& o:order)if(o->type==render::EnvObjectType::Hemisphere){Unimplemented::get().report("sky",0,"hemisphere",'
     '"cloud hemisphere draw (100dd530/103bace0) not reconstructed");break;}')
edit(wc, a, '''        // misc_dev CloudLayer: 013c5ec0 draw, 0129c460 fill, 013a4f50 REEnvCloudParams (misc_dev/MISC_IMPL.md).
        if(!clouds)clouds=std::make_unique<misc::CloudLayer>(misc::CloudAssets{device.Get(),root,sources.get(),shaders.get(),catalog.get()});
        drawn+=clouds->draw(environment.requests().registry(),lighting,camera.eye,view,projection,totalTime,frameTime);''')

# All anchors validated; make sure nothing changed while preparing.
for name, data in original.items():
    if (base / name).read_bytes() != data:
        raise RuntimeError(f'{name} changed during preparation; retry')
if args.apply:
    prior = own / 'out/icheck/manifest.json'
    if not prior.exists():
        raise RuntimeError('run the check first')
    checks = json.loads(prior.read_text())['source_sha256']
    for name, data in original.items():
        if checks.get(name) != hashlib.sha256(data).hexdigest():
            raise RuntimeError(f'{name} changed since the check; rerun check and compile')
for name, value in text.items():
    out = dest / name
    out.parent.mkdir(parents=True, exist_ok=True)
    data = (value.replace('\n', '\r\n') if crlf[name] else value).encode('utf-8')
    out.write_bytes((b'\xef\xbb\xbf' if bom[name] else b'') + data)
manifest = {'mode': 'apply' if args.apply else 'check',
            'source_sha256': {n: hashlib.sha256(b).hexdigest() for n, b in original.items()},
            'patched_sha256': {n: hashlib.sha256((dest / n).read_bytes()).hexdigest() for n in files}}
report = own / 'out' / ('applied.json' if args.apply else 'icheck/manifest.json')
report.parent.mkdir(parents=True, exist_ok=True)
report.write_text(json.dumps(manifest, indent=2))
print(('APPLIED' if args.apply else 'CHECK COPIES ONLY') + ': ' + str(dest))
print('\n'.join(files))
