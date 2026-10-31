#include "region_objects.hpp"
#include <optional>
#include "legacy_effect.hpp"
#include "material_resolution.hpp"
#include "world_transform.hpp"
#include "asset_io.hpp"
#include "object_bounds.hpp"
#include "bitmap.hpp"
#include "../dx11_dev/src/bmp_texture.hpp"
#include "scene_visibility.hpp"
#include "prop_spatial_index.hpp"
#include "prop_shader_bounds.hpp"
#include <set>
#include <iostream>
#include <tuple>
#include <chrono>
#include "df64_paths.hpp"
namespace df64 {
struct RegionRenderer::Impl {
    std::optional<RegionCamera> gameCamera;
    ComPtr<IDirect3DDevice9> device;const WorldBindings& bindings;const ShaderDefinitions& shaders;const ResourceCatalog& catalog;
    const std::filesystem::path root=df64path::data(),port=df64path::port();
    struct Mesh {GpuMesh gpu;std::vector<MeshSubsetRange> ranges;uint64_t used=0,bytes=0;};
    // ---- PERF P6: original submission model (mw 01256790 / 0139f2b0; reports/perf_judder/ORIGINAL_CULLING_LOD.md) ----
    // Subsets are queued per material (effect) bucket during the walk; each bucket is flushed with ONE effect
    // Begin(D3DXFX_DONOTSAVESTATE) + BeginPass, per object only its parameters + CommitChanges + draw, EndPass/End once.
    // DF64_D3D9_LEGACY_SUBMIT=1: the previous x64 per-subset Begin(0)/End (state saved and restored around every subset).
    struct Queued {LegacyEffect* effect=nullptr;const GpuMesh* gpu=nullptr;MeshSubsetRange range{};std::array<float,16> world{};IDirect3DBaseTexture9* texture=nullptr;
        IDirect3DBaseTexture9* environmentMap=nullptr;std::vector<std::pair<std::string,IDirect3DBaseTexture9*>> layers;bool bounded=false;std::array<float,6> box{};std::array<float,3> windObject{};};
    struct Bucket {LegacyEffect* effect=nullptr;std::vector<Queued> items;};
    std::vector<Bucket> buckets;std::map<const LegacyEffect*,size_t> bucketIndex;
    RegionObjectClipping clipping{objectClippingEnv()!=0};
    static int objectClippingEnv(){static const int value=[](){char* v=nullptr;size_t n=0;_dupenv_s(&v,&n,"DF64_OBJECT_CLIPPING");const int r=v?(*v=='0'?0:1):-1;free(v);return r;}();return value;}   // -1 unset
    // Default (slice 48): the original bucketed submission. DF64_D3D9_LEGACY_SUBMIT=1 = the previous x64 per-subset path.
    static bool legacySubmit(){static const bool yes=[](){char* v=nullptr;size_t n=0;_dupenv_s(&v,&n,"DF64_D3D9_LEGACY_SUBMIT");const bool r=v&&*v=='1';free(v);return r;}();return yes;}
    void bindItem(const Queued& q){
        q.effect->texture("REPTextureDirect",q.texture);q.effect->matrix("REPWorldMatrix",q.world);
        if(q.environmentMap)q.effect->texture("REEnvGlobalEnvironmentMap",q.environmentMap);
        for(const auto& [name,t]:q.layers)q.effect->texture(name.c_str(),t);
        if(q.bounded){q.effect->vector3("REBBoundingBoxMin",{q.box[0],q.box[1],q.box[2]});q.effect->vector3("REBBoundingBoxMax",{q.box[3],q.box[4],q.box[5]});q.effect->vector3("REEnvWindDirectionObjectSpace",q.windObject);}}
    void unbindItem(const Queued& q,bool streaming){if(!streaming)return;q.effect->texture("REPTextureDirect",nullptr);if(q.environmentMap)q.effect->texture("REEnvGlobalEnvironmentMap",nullptr);for(const auto& l:q.layers)q.effect->texture(l.first.c_str(),nullptr);}
    // Review (slice 48): with DONOTSAVESTATE each bucket inherits whatever the previous bucket's effect left set (the
    // original's leak; S18 water came out lighter). The frame's pre-prop device state is captured once per flush and
    // re-applied before every bucket and after the last one, so each bucket starts (and the later passes continue) from
    // the same state as the per-subset save/restore path, at bucket instead of subset cost. DF64_D3D9_STATE_LEAK=1 = raw leak.
    ComPtr<IDirect3DStateBlock9> baseline;
    static bool rawLeak(){static const bool yes=[](){char* v=nullptr;size_t n=0;_dupenv_s(&v,&n,"DF64_D3D9_STATE_LEAK");const bool r=v&&*v=='1';free(v);return r;}();return yes;}
    void flushBuckets(bool streaming){
        const bool restore=!rawLeak()&&std::any_of(buckets.begin(),buckets.end(),[](const Bucket& b){return !b.items.empty();});
        if(restore){if(!baseline)graphicsCheck(device->CreateStateBlock(D3DSBT_ALL,&baseline),"region baseline state");else graphicsCheck(baseline->Capture(),"region baseline capture");}
        for(auto& bucket:buckets){if(bucket.items.empty())continue;auto* fx=bucket.effect->get();const GpuMesh* bound=nullptr;UINT passes=0;
            if(restore)graphicsCheck(baseline->Apply(),"region baseline apply");
            try{graphicsCheck(fx->Begin(&passes,D3DXFX_DONOTSAVESTATE),"begin region bucket");
                try{for(UINT pass=0;pass<passes;++pass){graphicsCheck(fx->BeginPass(pass),"region bucket pass");
                    try{for(const auto& q:bucket.items){
                            if(q.gpu!=bound){graphicsCheck(device->SetVertexDeclaration(q.gpu->declaration.Get()),"region declaration");graphicsCheck(device->SetStreamSource(0,q.gpu->vertices.Get(),0,q.gpu->stride),"region vertices");graphicsCheck(device->SetIndices(q.gpu->indices.Get()),"region indices");bound=q.gpu;}
                            bindItem(q);graphicsCheck(fx->CommitChanges(),"region commit");
                            graphicsCheck(device->DrawIndexedPrimitive(D3DPT_TRIANGLELIST,0,q.range.firstVertex,q.range.vertexCount,q.range.firstFace*3,q.range.faceCount),"region object draw");}}
                    catch(...){fx->EndPass();throw;}
                    graphicsCheck(fx->EndPass(),"end region bucket pass");}}
                catch(...){fx->End();throw;}
                graphicsCheck(fx->End(),"end region bucket");}
            catch(...){for(const auto& q:bucket.items)try{unbindItem(q,streaming);}catch(...){}throw;}
            unbindItem(bucket.items.back(),streaming);bucket.items.clear();}
        if(restore)graphicsCheck(baseline->Apply(),"region baseline restore");
        buckets.clear();bucketIndex.clear();}   // effects may be evicted after the frame: no pointer keys survive it
    const RegionRendererOptions options;std::map<uint32_t,uint64_t> textureBytes;uint64_t meshBytesTotal=0,textureBytesTotal=0;
    std::string gapLevel;size_t toleratedGaps=0;
    struct MeshInfo {std::array<float,6> box;std::vector<MeshSubsetRange> ranges;std::optional<std::array<float,3>> normals;std::vector<std::array<float,4>> spheres;};
    // Per-range bounding sphere (local centre, radius; radius -1 = empty) for the original per-subset clipping (013b14f0).
    static void subsetSpheres(const StaticMesh& source,MeshInfo& info){info.spheres.clear();for(const auto& r:info.ranges){std::array<float,6> b{1e30f,1e30f,1e30f,-1e30f,-1e30f,-1e30f};
        for(size_t v=r.firstVertex;v<size_t(r.firstVertex)+r.vertexCount&&v<source.positions.size();++v)for(size_t k=0;k<3;++k){b[k]=std::min(b[k],source.positions[v][k]);b[k+3]=std::max(b[k+3],source.positions[v][k]);}
        if(b[0]>b[3]){info.spheres.push_back({0,0,0,-1});continue;}const float x=b[3]-b[0],y=b[4]-b[1],z=b[5]-b[2];info.spheres.push_back({(b[0]+b[3])*.5f,(b[1]+b[4])*.5f,(b[2]+b[5])*.5f,.5f*std::sqrt(x*x+y*y+z*z)});}}
    std::map<std::string,MeshInfo> meshInfo;std::map<uint32_t,unsigned> positionPrograms;uint64_t frame=0;
    std::map<std::string,Mesh> meshes;std::map<uint32_t,GpuTexture> textures;std::map<std::string,std::unique_ptr<LegacyEffect>> effects;
    std::map<uint32_t,uint64_t> textureUse;std::map<std::string,uint64_t> effectUse,globalFrame;
    const render::ShaderSources sources=loadOriginalShaderSources();
    ObjectBounds bounds{readAsset(port/L"out/assets/object_bounds.bin")};
    // Deduplicated gap diagnostics across all frames (newly encountered gaps only, bounded).
    std::set<std::string> gapKeys;std::ofstream gapLog;size_t gapLines=0;bool gapTruncated=false;static constexpr size_t gapLimit=4096;
    void gap(uint32_t guid,uint32_t typeId,const char* reason,long long subset=-1,const std::string& shader={},const std::string& mesh={}){
        const std::string key=gapLevel+"|"+std::to_string(guid)+"|"+std::to_string(subset)+"|"+reason+"|"+shader;
        if(gapKeys.count(key))return;
        if(gapLines>=gapLimit){if(!gapTruncated){gapTruncated=true;gapLog<<"{\"truncated\":true,\"limit\":"<<gapLimit<<",\"frame\":"<<frame<<"}\n";gapLog.flush();}return;}
        gapKeys.insert(key);++gapLines;
        gapLog<<"{\"frame\":"<<frame;if(!gapLevel.empty())gapLog<<",\"level\":"<<jsonString(gapLevel);gapLog<<",\"guid\":"<<guid<<",\"type\":"<<typeId;
        if(subset>=0)gapLog<<",\"subset\":"<<subset;
        gapLog<<",\"reason\":"<<jsonString(reason);
        if(!shader.empty())gapLog<<",\"shader\":"<<jsonString(shader);
        if(!mesh.empty())gapLog<<",\"mesh\":"<<jsonString(mesh);
        gapLog<<"}\n";gapLog.flush();
    }
    std::map<std::pair<const ObjectRenderBinding*,uint32_t>,const ShaderDefinition*> subsetShaderCache;
    std::map<std::string,const ResourceRecord*,std::less<>> textureResolutionCache;
    const ShaderDefinition* subsetShader(const ObjectRenderBinding& object,uint32_t subset){const auto key=std::make_pair(&object,subset);const auto found=subsetShaderCache.find(key);if(found!=subsetShaderCache.end())return found->second;const auto* result=authoredSubsetShader(object,subset,shaders);subsetShaderCache.emplace(key,result);return result;}
    const ResourceRecord* resolvedTexture(const std::string& name){const auto found=textureResolutionCache.find(name);if(found!=textureResolutionCache.end())return found->second;const auto* result=resolveDdsTexture(catalog,name);textureResolutionCache.emplace(name,result);return result;}
    unsigned programs(const ObjectRenderBinding& binding,const MeshInfo& info){
        const auto found=positionPrograms.find(binding.typeId);if(found!=positionPrograms.end())return found->second;
        unsigned result=0;for(const auto& range:info.ranges){const auto* shader=subsetShader(binding,range.attribute);
            const unsigned program=shader?propPositionProgram(ResourceCatalog::normalizeName(shader->effect())):0;
            if(!program){result=0;break;}result|=program;}
        positionPrograms.emplace(binding.typeId,result);return result;
    }
    GpuTexture environment;
    // Tolerant mode only: an asset gap is logged once and the object/subset skipped instead of aborting.
    bool tolerate(uint32_t guid,uint32_t typeId,const char* reason,long long subset=-1,const std::string& shader={},const std::string& mesh={}){
        if(!options.tolerant)return false;++toleratedGaps;gap(guid,typeId,reason,subset,shader,mesh);return true;}
    static uint64_t surfaceBytes(D3DFORMAT format,UINT width,UINT height){
        const UINT bw=std::max(1u,(width+3)/4),bh=std::max(1u,(height+3)/4);
        switch(format){case D3DFMT_DXT1:return uint64_t(bw)*bh*8;case D3DFMT_DXT2:case D3DFMT_DXT3:case D3DFMT_DXT4:case D3DFMT_DXT5:return uint64_t(bw)*bh*16;
            case D3DFMT_A8R8G8B8:case D3DFMT_X8R8G8B8:case D3DFMT_A8B8G8R8:case D3DFMT_X8B8G8R8:return uint64_t(width)*height*4;
            case D3DFMT_R8G8B8:return uint64_t(width)*height*3;case D3DFMT_A16B16G16R16F:return uint64_t(width)*height*8;case D3DFMT_A32B32G32R32F:return uint64_t(width)*height*16;
            case D3DFMT_L8:case D3DFMT_A8:case D3DFMT_P8:return uint64_t(width)*height;default:return uint64_t(width)*height*2;}
    }
    // Measured from the created D3D9 resources (every mip level, six faces for cubes).
    static uint64_t measure(const GpuTexture& t){uint64_t total=0;
        if(t.texture){for(DWORD level=0;level<t.texture->GetLevelCount();++level){D3DSURFACE_DESC desc{};graphicsCheck(t.texture->GetLevelDesc(level,&desc),"texture level size");total+=surfaceBytes(desc.Format,desc.Width,desc.Height);}}
        else if(t.cube){for(DWORD level=0;level<t.cube->GetLevelCount();++level){D3DSURFACE_DESC desc{};graphicsCheck(t.cube->GetLevelDesc(level,&desc),"cube level size");total+=6*surfaceBytes(desc.Format,desc.Width,desc.Height);}}
        return total;}
    static uint64_t measure(const GpuMesh& m){uint64_t total=0;
        if(m.vertices){D3DVERTEXBUFFER_DESC desc{};graphicsCheck(m.vertices->GetDesc(&desc),"vertex buffer size");total+=desc.Size;}
        if(m.indices){D3DINDEXBUFFER_DESC desc{};graphicsCheck(m.indices->GetDesc(&desc),"index buffer size");total+=desc.Size;}
        return total;}
    void trackTexture(uint32_t id,const GpuTexture& t){const auto bytes=measure(t);textureBytes[id]=bytes;textureBytesTotal+=bytes;}
    // PERF P1/P2 (reports/perf_judder): per-process switches and per-binding / per-shader resolution are cached once
    // instead of being rebuilt per frame / per object / per subset. Same decisions, same order, no allocation in the loop.
    static bool envFlag(const wchar_t* name){wchar_t value[2]{};return GetEnvironmentVariableW(name,value,2)!=0;}
    static bool envOne(const wchar_t* name){wchar_t value[2]{};return GetEnvironmentVariableW(name,value,2) && value[0]==L'1';}
    const bool profilingEnv=envOne(L"DF64_PROFILE"),disableIndexEnv=envFlag(L"DF64_DISABLE_PROP_INDEX"),disableShaderBoundsEnv=envFlag(L"DF64_DISABLE_SHADER_BOUNDS");
    const std::set<std::string> supported{"defaultshader.teq","defaultshader_a.teq","defaultshader_a_cw.teq","tentshader.teq","treepineshadervp.teq","treepineshader.teq","sfx_nolight_textureanim_16f.teq","water_coast.teq","water_mud.teq","armoursharp.teq","prop_alphametal.teq","alphaglow.teq","wavebanner.teq","wavehangbanner.teq"};
    std::map<const ObjectRenderBinding*,bool> terrainBinding;   // binding mesh has the .ter extension
    bool isTerrain(const ObjectRenderBinding& b){const auto f=terrainBinding.find(&b);if(f!=terrainBinding.end())return f->second;const bool t=std::filesystem::path(b.mesh).extension()==".ter";terrainBinding.emplace(&b,t);return t;}
    struct EffectFile {std::string file;bool supported=false,water=false,metal=false,tex0Only=false,banner=false,vegetation=false,animated=false;};
    std::map<const ShaderDefinition*,EffectFile> effectFiles;
    const EffectFile& effectFile(const ShaderDefinition& s){auto f=effectFiles.find(&s);if(f!=effectFiles.end())return f->second;EffectFile e;e.file=ResourceCatalog::normalizeName(s.effect());const auto& n=e.file;
        e.supported=supported.count(n)!=0;e.water=n=="water_coast.teq" || n=="water_mud.teq";e.metal=n=="armoursharp.teq" || n=="prop_alphametal.teq";
        e.tex0Only=n=="alphaglow.teq" || n=="wavebanner.teq" || n=="wavehangbanner.teq";e.banner=n=="wavebanner.teq" || n=="wavehangbanner.teq";
        e.vegetation=n=="treepineshadervp.teq" || n=="treepineshader.teq";e.animated=n=="sfx_nolight_textureanim_16f.teq" || n=="alphaglow.teq";
        return effectFiles.emplace(&s,std::move(e)).first->second;}
    Impl(IDirect3DDevice9* d,const WorldBindings& b,const ShaderDefinitions& s,const ResourceCatalog& c,const RegionRendererOptions& o):device(d),bindings(b),shaders(s),catalog(c),options(o){
        if(options.retainWithinBudget && (!options.gpuByteBudget || !options.effectCacheLimit))throw std::runtime_error("warm prop residency requires bounded byte/effect budgets");
        gapLog.open(options.gapLog,std::ios::trunc);if(!gapLog)throw std::runtime_error("cannot open region gap log");}
    struct PageIndex {std::vector<LevelObject> objects;std::unique_ptr<PropSpatialIndex> index;float windCap=1;bool conservative=false;std::vector<uint8_t> nonRigid;};
    std::map<const Level*,PageIndex> pageIndexes;
    void dropTextureBytes(uint32_t id){const auto it=textureBytes.find(id);if(it!=textureBytes.end()){textureBytesTotal-=it->second;textureBytes.erase(it);}}
    const MeshInfo& metadata(const ObjectRenderBinding& binding){
        auto found=meshInfo.find(binding.mesh);if(found!=meshInfo.end())return found->second;
        const auto source=readStaticMesh(readAsset(root/L"mesh"/binding.mesh));
        if(source.animated || source.positions.empty())throw std::runtime_error("spatial prop requires static positions");
        MeshInfo value{{1e30f,1e30f,1e30f,-1e30f,-1e30f,-1e30f},{},propNormalExtent(source)};
        for(const auto& p:source.positions)for(size_t a=0;a<3;++a){value.box[a]=std::min(value.box[a],p[a]);value.box[a+3]=std::max(value.box[a+3],p[a]);}
        for(size_t i=0;i<source.materials.size();++i)value.ranges.push_back(meshSubsetRange(source,i));subsetSpheres(source,value);
        return meshInfo.emplace(binding.mesh,std::move(value)).first->second;
    }
    // PERF P5: with shader bounds on, vegetation / rotate-Y placements get a static CONSERVATIVE tree entry
    // (propShaderConservativeEntry): the tree culls them hierarchically, the exact per-frame law below still decides.
    std::vector<bool> spatialSelection(const Level& page,const std::array<float,16>& view,bool conservative,const render::EnvironmentLighting& lighting){
        auto& cached=pageIndexes[&page];const float windCap=conservative?propWindCap(lighting):1.f;
        const auto equal=[](const LevelObject& a,const LevelObject& b){return a.guid==b.guid && a.space==b.space && a.typeId==b.typeId && a.flags==b.flags && a.position==b.position && a.rotation==b.rotation;};
        if(!cached.index || cached.conservative!=conservative || (windCap>cached.windCap&&windCap>0) || cached.objects.size()!=page.objects.size() || !std::equal(cached.objects.begin(),cached.objects.end(),page.objects.begin(),equal)){
            cached.conservative=conservative;cached.windCap=std::max(windCap,1.f);cached.nonRigid.assign(page.objects.size(),0);
            std::vector<PropSpatialIndex::Entry> entries;entries.reserve(page.objects.size());
            for(const auto& object:page.objects){PropSpatialIndex::Entry entry;const auto* binding=bindings.find(object.typeId);
                if(binding && !object.space && !object.flags && !isTerrain(*binding)){
                    // Tolerant mode: an unreadable or animated mesh stays unbounded here; the draw path reports it.
                    const MeshInfo* found=nullptr;
                    if(options.tolerant){try{found=&metadata(*binding);}catch(const std::runtime_error&){}}else found=&metadata(*binding);
                    if(!found){entries.push_back(entry);continue;}
                    const auto& info=*found;const auto program=programs(*binding,info);const bool rigid=program==propRigid;
                    if(rigid)entry=PropSpatialIndex::placed(info.box,placementMatrix(object));
                    else if(conservative&&program){entry=propShaderConservativeEntry(info.box,program,info.normals,bounds.find(object.typeId),placementMatrix(object),cached.windCap);cached.nonRigid[entries.size()]=entry.bounded?1:0;}
                }
                entries.push_back(entry);
            }
            auto replacement=std::make_unique<PropSpatialIndex>(std::move(entries));cached.objects=page.objects;cached.index=std::move(replacement);
        }
        auto result=cached.index->visible(view);
        if(conservative&&windCap<0)for(size_t i=0;i<result.size();++i)if(cached.nonRigid[i])result[i]=true;   // non-finite wind: the exact law keeps them
        return result;
    }
    RegionDrawStats draw(const std::vector<RegionPageView>& pageViews,const std::array<float,16>& view,float time,float delta,bool streaming,const render::EnvironmentLighting& lighting){
    if(!std::isfinite(time)||!std::isfinite(delta)||time<0||delta<0)throw std::runtime_error("invalid region frame time");
    std::vector<const Level*> pages;
    for(const auto& v:pageViews){if(!v.level)throw std::runtime_error("null world prop page");if(v.present && v.present->size()!=v.level->objects.size())throw std::runtime_error("level presence mask size mismatch");pages.push_back(v.level);}
    RegionDrawStats stats;size_t spatialRejected=0;
    const bool profiling=profilingEnv;
    auto profileLast=std::chrono::steady_clock::now();const auto profileMark=[&](size_t i){if(!profiling)return;const auto now=std::chrono::steady_clock::now();stats.profileMs[i]+=std::chrono::duration<double,std::milli>(now-profileLast).count();profileLast=now;};
    const bool spatial=streaming && !disableIndexEnv;
    const bool shaderBounds=streaming && !disableShaderBoundsEnv;
    // Drop indexes for departed pages; retained entries are checked against contents.
    for(auto it=pageIndexes.begin();it!=pageIndexes.end();)if(std::find(pages.begin(),pages.end(),it->first)==pages.end())it=pageIndexes.erase(it);else ++it;
    for(const auto& pageView:pageViews){const auto* page=pageView.level;gapLevel=pageView.name;
    const auto visible=spatial?spatialSelection(*page,view,shaderBounds,lighting):std::vector<bool>{};size_t objectIndex=0;
    for(const auto& object:page->objects){
        const size_t index=objectIndex++;
        if(pageView.present && !(*pageView.present)[index]){++stats.notInserted;continue;}
        if(spatial && !visible[index]){++stats.culledInstances;++spatialRejected;continue;}
        const auto* binding=bindings.find(object.typeId);
        if(!binding){++stats.unresolvedInstances;gap(object.guid,object.typeId,"unresolved type");continue;}
        if(isTerrain(*binding))continue;
        if(object.space || object.flags){++stats.unresolvedInstances;gap(object.guid,object.typeId,"unsupported space or flags",-1,{},binding->mesh);continue;}
        const auto world=placementMatrix(object);
        auto info=meshInfo.find(binding->mesh);std::unique_ptr<StaticMesh> meshSource;
        if(info==meshInfo.end()){
            if(options.tolerant){try{meshSource=std::make_unique<StaticMesh>(readStaticMesh(readAsset(root/L"mesh"/binding->mesh)));}
                catch(const std::exception& e){tolerate(object.guid,object.typeId,"mesh unreadable",-1,e.what(),binding->mesh);++stats.unresolvedInstances;continue;}}
            else meshSource=std::make_unique<StaticMesh>(readStaticMesh(readAsset(root/L"mesh"/binding->mesh)));
            if(meshSource->animated){if(tolerate(object.guid,object.typeId,"animated mesh needs actor path",-1,{},binding->mesh)){++stats.unresolvedInstances;continue;}throw std::runtime_error("animated region geometry needs actor path");}
            if(meshSource->positions.empty() && tolerate(object.guid,object.typeId,"mesh has no positions",-1,{},binding->mesh)){++stats.unresolvedInstances;continue;}
            MeshInfo value{{1e30f,1e30f,1e30f,-1e30f,-1e30f,-1e30f},{},propNormalExtent(*meshSource)};
            if(meshSource->positions.empty())throw std::runtime_error("region mesh has no positions");
            for(const auto& p:meshSource->positions)for(size_t axis=0;axis<3;++axis){value.box[axis]=std::min(value.box[axis],p[axis]);value.box[axis+3]=std::max(value.box[axis+3],p[axis]);}
            for(size_t i=0;i<meshSource->materials.size();++i)value.ranges.push_back(meshSubsetRange(*meshSource,i));subsetSpheres(*meshSource,value);
            info=meshInfo.emplace(binding->mesh,std::move(value)).first;
        }
        // Bounds include every position the unchanged shader can produce, including
        // raw-normal leaf extrusion and the original BBMin.y/height precedence.
        // Unknown programs/layouts fail open; no subset sorting or batching changes.
        // Original object clipping (SFRenderOptimizer, mw 013b1490): R <= 100, R/dist <= 1/200, dist >= 10 -> not drawn
        // (visual only). Applied with a game camera (the client). Settings: Java 0x49 (objectClipping()), DF64_OBJECT_CLIPPING=0 = off.
        if(streaming&&gameCamera&&clipping.enabled){const auto& bx=info->second.box;const std::array<float,3> centre{(bx[0]+bx[3])*.5f,(bx[1]+bx[4])*.5f,(bx[2]+bx[5])*.5f};
            const float ex=bx[3]-bx[0],ey=bx[4]-bx[1],ez=bx[5]-bx[2];const float radius=.5f*std::sqrt(ex*ex+ey*ey+ez*ez);
            if(std::isfinite(radius)&&radius<=clipping.maxRadius){const auto c=transformPosition(world,centre);const auto& e=gameCamera->eye;const float dx=c[0]-e[0],dy=c[1]-e[1],dz=c[2]-e[2];const float reach=std::max(clipping.k*radius,clipping.minDistance);
                if(dx*dx+dy*dy+dz*dz>=reach*reach){++stats.culledInstances;continue;}}}
        if(streaming){const auto program=programs(*binding,info->second);
            if(program==propRigid){if(!boxVisible(info->second.box,world,view)){++stats.culledInstances;continue;}}
            else if(shaderBounds){const auto box=propShaderWorldBounds(info->second.box,program,info->second.normals,bounds.find(object.typeId),world,lighting);
                static constexpr std::array<float,16> identity{1,0,0,0,0,1,0,0,0,0,1,0,0,0,0,1};
                if(box && !boxVisible(*box,identity,view)){++stats.culledInstances;continue;}}
        }
        auto found=meshes.find(binding->mesh);if(found==meshes.end()){
            if(!meshSource)meshSource=std::make_unique<StaticMesh>(readStaticMesh(readAsset(root/L"mesh"/binding->mesh)));
            Mesh mesh;mesh.gpu=uploadMesh(device.Get(),prepareMesh(*meshSource));mesh.ranges=info->second.ranges;mesh.bytes=measure(mesh.gpu);meshBytesTotal+=mesh.bytes;
            found=meshes.emplace(binding->mesh,std::move(mesh)).first;++stats.meshUploads;
        }
        profileMark(0);found->second.used=frame;
        const auto& mesh=found->second;bool drawn=false;size_t rangeIndex=0;const bool subsetClip=streaming&&gameCamera&&clipping.enabled;
        const bool legacy=legacySubmit();
        if(legacy){graphicsCheck(device->SetVertexDeclaration(mesh.gpu.declaration.Get()),"region declaration");graphicsCheck(device->SetStreamSource(0,mesh.gpu.vertices.Get(),0,mesh.gpu.stride),"region vertices");graphicsCheck(device->SetIndices(mesh.gpu.indices.Get()),"region indices");}
        for(const auto& range:mesh.ranges){const auto* shader=subsetShader(*binding,range.attribute);const size_t ri=rangeIndex++;
            // Per-subset object clipping (013b14f0): subset sphere radius <= max radius, distance >= max(k*radius, 10).
            if(subsetClip&&ri<info->second.spheres.size()){const auto& sph=info->second.spheres[ri];if(sph[3]>=0&&sph[3]<=clipping.maxRadius){const auto c=transformPosition(world,{sph[0],sph[1],sph[2]});const auto& e=gameCamera->eye;
                const float dx=c[0]-e[0],dy=c[1]-e[1],dz=c[2]-e[2];const float reach=std::max(clipping.k*sph[3],clipping.minDistance);if(dx*dx+dy*dy+dz*dz>=reach*reach)continue;}}
            const EffectFile* ef=shader?&effectFile(*shader):nullptr;
            if(!shader || !ef->supported){++stats.unsupportedSubsets;gap(object.guid,object.typeId,"shader integration pending",range.attribute,shader?shader->name()+" effect="+shader->effect():std::string("<no authored shader>"),binding->mesh);continue;}
            const auto& file=ef->file;const bool water=ef->water;
            const bool metal=ef->metal;
            // alphaglow/wavebanner/wavehangbanner declare NumberOfTextures=1 but list an extra Texture1 record;
            // their unchanged effects sample only DEFAULT_SAMPLER_2 (Tex0 = REPTextureDirect), so Texture1 cannot affect pixels.
            const bool tex0Only=ef->tex0Only;
            if(!water && ((tex0Only?(shader->textures.empty() || shader->textures.size()>2):shader->textures.size()!=(metal?2u:1u)) || shader->textures[0].slot!=0 || shader->textures[0].name!="SF_DEFAULT" || shader->textures[0].type!="SF2DTEXTURE")){
                if(tolerate(object.guid,object.typeId,"material contract differs from recovered direct-texture path",range.attribute,shader->name(),binding->mesh)){++stats.unsupportedSubsets;continue;}
                throw std::runtime_error("region material contract differs from recovered direct-texture path");}
            const auto* override=authoredTextureOverride(*binding,range.attribute,0);const auto* resource=override&&!override->authoredName.empty()?resolvedTexture(override->authoredName):nullptr;
            if(!resource){++stats.missingTextures;gap(object.guid,object.typeId,"empty or missing explicit texture",range.attribute,shader->name(),binding->mesh);continue;}
            auto texture=textures.find(resource->id);if(texture==textures.end()){
                GpuTexture uploaded;
                if(options.tolerant){try{uploaded=uploadTexture(device.Get(),readTexture(readAsset(root/resource->name)));}
                    catch(const std::runtime_error& e){tolerate(object.guid,object.typeId,"texture unreadable",range.attribute,e.what(),binding->mesh);++stats.missingTextures;continue;}}
                else uploaded=uploadTexture(device.Get(),readTexture(readAsset(root/resource->name)));
                texture=textures.emplace(resource->id,std::move(uploaded)).first;trackTexture(resource->id,texture->second);++stats.textureUploads;}
            textureUse[resource->id]=frame;effectUse[shader->name()]=frame;
            auto& effect=effects[shader->name()];if(!effect){effect=std::make_unique<LegacyEffect>(device.Get(),sources,shader->effect(),LegacyCompiler::ExperimentalD3DX31);effect->technique(shader->defaultTechnique());}
            const auto previousGlobals=globalFrame.find(shader->name());
            const bool globals=previousGlobals==globalFrame.end() || previousGlobals->second!=frame;
            profileMark(1);Queued q;q.effect=effect.get();q.gpu=&mesh.gpu;q.range=range;q.world=world;q.texture=texture->second.base();
            // All page batches share a frame camera/environment snapshot. Bind these once per
            // effect/frame; object matrices, bounds and object-space wind remain per draw.
            if(globals){effect->matrix("REPViewProjectionMatrix",view);effect->environmentLighting(lighting);globalFrame[shader->name()]=frame;}
            if(metal){
                if(!environment.base()){
                    const auto bytes=readAsset(port/L"out/assets/scene_environment.bin");BinaryReader r(bytes);if(r.u32()!=0x4e454644 || r.u32()!=1)throw std::runtime_error("invalid scene environment");const auto size=r.count(1);if(size>4096)throw std::runtime_error("environment name limit");const auto nameBytes=r.take(size);r.end();const std::string name(nameBytes.begin(),nameBytes.end());
                    const auto* resourceMap=resolvedTexture(name);if(!resourceMap)resourceMap=catalog.byName("texture/"+ResourceCatalog::normalizeName(name));if(!resourceMap)throw std::runtime_error("authored environment map absent");
                    const auto source=readTexture(readAsset(root/resourceMap->name));if(!source.cube)throw std::runtime_error("authored environment map is not a cube");environment=uploadTexture(device.Get(),source);
                }
                q.environmentMap=environment.base();
                if(globals && gameCamera){effect->matrix("REPViewMatrix",gameCamera->view);effect->matrix("REPProjectionMatrix",gameCamera->projection);}
                else if(globals){
                const float eyeX=-view[12]/view[0],eyeZ=-view[13]/view[9],eyeY=(0.1f-view[14])/view[6]+1000;
                const std::array<float,16> camera{1,0,0,0,0,0,-1,0,0,1,0,0,-eyeX,-eyeZ,eyeY,1};
                std::array<float,16> projection{};projection[0]=view[0];projection[5]=view[9];projection[10]=-view[6];projection[14]=view[14]+eyeY*view[6];projection[15]=1;
                effect->matrix("REPViewMatrix",camera);effect->matrix("REPProjectionMatrix",projection);}if(globals)effect->vector3("REEnvPlanetaryLightDir1",render::planetaryLightDir1(lighting));
                if(globals && file=="prop_alphametal.teq")effect->vector("REPTimeParams",{time,delta,time,std::sin(time)});
            }
            if(water && options.tolerant){bool usable=true;
                for(const auto& layer:shader->textures){const auto* named=layer.type=="SF2DTEXTURE" && layer.name!="SF_DEFAULT"?resolvedTexture(layer.name):nullptr;
                    if(!named && layer.type=="SF2DTEXTURE" && layer.name!="SF_DEFAULT")named=catalog.byName("texture/"+ResourceCatalog::normalizeName(layer.name));
                    if(!named){usable=false;break;}}
                if(!usable){tolerate(object.guid,object.typeId,"water layer type or authored layer missing",range.attribute,shader->name(),binding->mesh);++stats.unsupportedSubsets;effect->texture("REPTextureDirect",nullptr);continue;}
            }
            if(water){std::string waterLayerError;
                for(const auto& layer:shader->textures){if(layer.type!="SF2DTEXTURE" || layer.name=="SF_DEFAULT")throw std::runtime_error("unimplemented water layer type");
                    // Original 0124e610/01250c40 selects remapped DDS when present, otherwise the authored resource.
                    const auto* named=resolvedTexture(layer.name);if(!named)named=catalog.byName("texture/"+ResourceCatalog::normalizeName(layer.name));
                    if(!named)throw std::runtime_error("missing authored water layer: "+layer.name);
                    auto it=textures.find(named->id);if(it==textures.end()){
                        Texture source;
                        try{const auto bytes=readAsset(root/named->name);source=bytes.size()>=2 && bytes[0]=='B' && bytes[1]=='M'?bmp::decodeLegacy(bytes):readTexture(bytes);}   // MOD_MATERIALS: every BMP encoding (D3DX-identical; 24-bit = readBmp24 bytes)
                        catch(const std::runtime_error& e){if(!options.tolerant)throw;waterLayerError=named->name+": "+e.what();break;}   // tolerant: unreadable water layer -> subset skipped
                        it=textures.emplace(named->id,uploadTexture(device.Get(),source)).first;trackTexture(named->id,it->second);++stats.textureUploads;}
                    textureUse[named->id]=frame;
                    q.layers.push_back({"REPTexture"+std::to_string(layer.slot),it->second.base()});
                }
                if(!waterLayerError.empty()){tolerate(object.guid,object.typeId,("unreadable water layer "+waterLayerError).c_str(),range.attribute,shader->name(),binding->mesh);++stats.unsupportedSubsets;effect->texture("REPTextureDirect",nullptr);continue;}
                if(globals){effect->vector("REPTimeParams",{time,delta,time,std::sin(time)});effect->vector("REEnvWindParams",render::windParams(lighting));}
            }
            // Banners use the same original objectbounding/windswing fragments as vegetation. WIND_SPEED comes from a
            // wind environment object (0x52); without one it stays zero, so the wave is frozen at its phase offset.
            const bool banner=ef->banner;
            if(ef->vegetation || banner){
                const auto* box=bounds.find(object.typeId);if(!box || (*box)[4]<=(*box)[1]){
                    if(tolerate(object.guid,object.typeId,"vegetation/banner without authored nonzero-height bounds",range.attribute,shader->name(),binding->mesh)){++stats.unsupportedSubsets;effect->texture("REPTextureDirect",nullptr);if(metal)effect->texture("REEnvGlobalEnvironmentMap",nullptr);continue;}
                    throw std::runtime_error("vegetation/banner requires authored nonzero-height bounds");}
                q.bounded=true;q.box=*box;q.windObject=render::windDirectionObjectSpace(lighting,world);
                if(globals){effect->vector("REEnvWindParams",render::windParams(lighting));effect->vector3("REEnvWindDirection",render::windDirection(lighting));}
                if(globals)effect->vector3("REPEyePos",gameCamera?gameCamera->eye:std::array<float,3>{-view[12]/view[0],(0.1f-view[14])/view[6]+1000,-view[13]/view[9]});
                if(globals)effect->vector("REPTimeParams",{time,delta,time,std::sin(time)});
            }
            if(globals && ef->animated)effect->vector("REPTimeParams",{time,delta,time,std::sin(time)});
            // D3DX effects retain COM texture references. Release parameter bindings
            // after use so removing a cache entry can actually release that texture.
            const auto unbind=[&]{
                if(!streaming)return;
                effect->texture("REPTextureDirect",nullptr);
                if(metal)effect->texture("REEnvGlobalEnvironmentMap",nullptr);
                if(water)for(const auto& layer:shader->textures)effect->texture(("REPTexture"+std::to_string(layer.slot)).c_str(),nullptr);
            };
            if(!legacy){auto at=bucketIndex.find(q.effect);if(at==bucketIndex.end()){at=bucketIndex.emplace(q.effect,buckets.size()).first;buckets.push_back({q.effect,{}});}
                buckets[at->second].items.push_back(std::move(q));profileMark(2);profileMark(3);profileMark(4);++stats.subsets;drawn=true;continue;}
            bindItem(q);
            // Same exception safety as particle_forward.cpp submit(): a failing pass still reaches EndPass/End, and the
            // streaming textures are unbound before the error propagates.
            profileMark(2);UINT passes=0;
            try{
                // P3 tried D3DXFX_DONOTSAVESTATE (+ one state block per pass): it changed S18 pixels (effect state leaks between
                // subsets; 2026-10-25 slice46 regressions), so the per-subset save/restore stays.
                graphicsCheck(effect->get()->Begin(&passes,0),"begin region material");
                try{for(UINT pass=0;pass<passes;++pass){graphicsCheck(effect->get()->BeginPass(pass),"region material pass");
                    try{graphicsCheck(device->DrawIndexedPrimitive(D3DPT_TRIANGLELIST,0,range.firstVertex,range.vertexCount,range.firstFace*3,range.faceCount),"region object draw");}catch(...){effect->get()->EndPass();throw;}
                    graphicsCheck(effect->get()->EndPass(),"end region pass");}}
                catch(...){effect->get()->End();throw;}
                graphicsCheck(effect->get()->End(),"end region material");
            }catch(...){try{unbind();}catch(...){}throw;}
            profileMark(3);
            unbind();
            profileMark(4);++stats.subsets;drawn=true;
        }
        if(drawn)++stats.instances;
    }
    }
    if(!legacySubmit())flushBuckets(streaming);
    // Diagnostic defaults retain their original two-frame expiration. Live worlds
    // keep warm resources under the measured byte budget, so looking back does not
    // reread/reupload/recompile assets that still fit in the cache.
    if(streaming && !options.retainWithinBudget)for(auto it=meshes.begin();it!=meshes.end();){
        if(frame-it->second.used>2){meshBytesTotal-=it->second.bytes;it=meshes.erase(it);++stats.meshEvictions;}else ++it;
    }
    if(streaming && !options.retainWithinBudget){
        for(auto it=textures.begin();it!=textures.end();){
            const auto used=textureUse.find(it->first);
            if(used!=textureUse.end() && frame-used->second>2){textureUse.erase(used);dropTextureBytes(it->first);it=textures.erase(it);++stats.textureEvictions;}else ++it;
        }
        for(auto it=effects.begin();it!=effects.end();){
            const auto used=effectUse.find(it->first);
            if(used!=effectUse.end() && frame-used->second>2){effectUse.erase(used);globalFrame.erase(it->first);it=effects.erase(it);++stats.effectEvictions;}else ++it;
        }
    }
    if(streaming && options.retainWithinBudget && effects.size()>options.effectCacheLimit){
        std::vector<std::pair<uint64_t,std::string>> order;
        for(const auto& [name,effect]:effects){(void)effect;const auto used=effectUse.find(name);if(used!=effectUse.end() && used->second!=frame)order.emplace_back(used->second,name);}
        std::sort(order.begin(),order.end());
        for(const auto& [used,name]:order){(void)used;if(effects.size()<=options.effectCacheLimit)break;
            effectUse.erase(name);globalFrame.erase(name);effects.erase(name);++stats.effectEvictions;}
    }
    // Measured GPU byte budget (streaming only, opt-in): evict least recently used resources that this frame
    // did not touch, oldest first, until the total fits. Resources used this frame are never evicted.
    if(streaming && options.gpuByteBudget && meshBytesTotal+textureBytesTotal>options.gpuByteBudget){
        std::vector<std::tuple<uint64_t,int,std::string,uint32_t>> order;
        for(const auto& [name,mesh]:meshes)if(mesh.used!=frame)order.emplace_back(mesh.used,0,name,0);
        for(const auto& [id,texture]:textures){const auto used=textureUse.find(id);if(used!=textureUse.end() && used->second!=frame)order.emplace_back(used->second,1,std::string(),id);}
        std::sort(order.begin(),order.end());
        for(const auto& [used,kind,name,id]:order){if(meshBytesTotal+textureBytesTotal<=options.gpuByteBudget)break;
            if(kind==0){auto it=meshes.find(name);meshBytesTotal-=it->second.bytes;meshes.erase(it);++stats.meshEvictions;}
            else{textureUse.erase(id);dropTextureBytes(id);textures.erase(id);++stats.textureEvictions;}
            ++stats.budgetEvictions;}
    }
    // P1: the live client (warm residency) never prints per frame; the diagnostics (test_prop_spatial) keep the line.
    if(spatial && !options.retainWithinBudget)std::cout<<"Prop spatial index rejected "<<spatialRejected<<" placements before submission\n";
    ++frame;
    stats.cachedMeshes=meshes.size();stats.cachedTextures=textures.size();stats.cachedEffects=effects.size();
    stats.meshBytes=meshBytesTotal;stats.textureBytes=textureBytesTotal;stats.toleratedGaps=toleratedGaps;gapLevel.clear();return stats;
}
};
RegionRenderer::RegionRenderer(IDirect3DDevice9* d,const WorldBindings& b,const ShaderDefinitions& s,const ResourceCatalog& c,const RegionRendererOptions& o):impl_(std::make_unique<Impl>(d,b,s,c,o)){}
RegionRenderer::~RegionRenderer()=default;
RegionDrawStats RegionRenderer::drawPages(const std::vector<const Level*>& pages,const std::array<float,16>& v,float time,float delta,bool streaming,const render::EnvironmentLighting& lighting){
    std::vector<RegionPageView> views;views.reserve(pages.size());for(const auto* page:pages)views.push_back({page,nullptr,{}});return impl_->draw(views,v,time,delta,streaming,lighting);}
RegionDrawStats RegionRenderer::draw(const Level& l,const std::array<float,16>& v,float time,float delta,bool streaming,const render::EnvironmentLighting& lighting){return impl_->draw({RegionPageView{&l,nullptr,{}}},v,time,delta,streaming,lighting);}
void RegionRenderer::objectClipping(const RegionObjectClipping& c){impl_->clipping=c;if(Impl::objectClippingEnv()==0)impl_->clipping.enabled=false;}   // DF64_OBJECT_CLIPPING=0 always wins
void RegionRenderer::camera(const RegionCamera* c){if(c)impl_->gameCamera=*c;else impl_->gameCamera.reset();}
RegionDrawStats RegionRenderer::drawStreamed(const std::vector<RegionPageView>& pages,const std::array<float,16>& v,float time,float delta,const render::EnvironmentLighting& lighting){return impl_->draw(pages,v,time,delta,true,lighting);}
}

