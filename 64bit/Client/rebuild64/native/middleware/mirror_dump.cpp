// mirror_dump.exe [actors=8] [--wait seconds] [--name mappingName] (v1.5 slots / extras printed when present): opens the Unity scene mirror (Local\DF64UnityMirror_v1)
// read-only and prints the header and the first actors (+ the first bones of the first skinned actor). No window.
#include "unity_mirror.hpp"
#include <windows.h>
#include <cstdio>
#include <cstdlib>
#include <string>
using namespace df64::unity_mirror;
int wmain(int argc,wchar_t** argv){
    int count=8;double wait=0;std::wstring name=kMappingName;
    for(int i=1;i<argc;++i){const std::wstring a=argv[i];
        if(a==L"--wait"&&i+1<argc)wait=_wtof(argv[++i]);else if(a==L"--name"&&i+1<argc)name=argv[++i];else count=_wtoi(argv[i]);}
    MirrorReader r;const auto start=GetTickCount64();
    while(!r.open(name.c_str())){if((GetTickCount64()-start)/1000.0>=wait){std::printf("mirror not found (%ls); is the client running with DF64_UNITY_MIRROR=1?\n",name.c_str());return 2;}Sleep(500);}
    Snapshot s;int tries=0;while(!r.read(s)){if(++tries>2000){std::printf("no consistent frame (writer busy or not a v1 mirror)\n");return 3;}Sleep(1);}
    const auto& h=s.header;
    std::printf("magic 0x%08X version %u header %u total %u seq %llu frame %llu time %.3f hwnd 0x%llX viewport %ux%u flags 0x%X%s%s%s\n",h.magic,h.version,h.headerBytes,h.totalBytes,h.seq,h.frameIndex,h.gameTimeSeconds,h.hostHwnd,h.viewportWidth,h.viewportHeight,h.flags,
        h.flags&header_flags::inWorld?" inWorld":"",h.flags&header_flags::firstPerson?" firstPerson":"",h.flags&header_flags::shuttingDown?" shuttingDown":"");
    std::printf("camera pos %.3f %.3f %.3f rot %.4f %.4f %.4f %.4f fov %.2f near %.3f far %.1f\n",h.cameraPosition[0],h.cameraPosition[1],h.cameraPosition[2],h.cameraRotation[0],h.cameraRotation[1],h.cameraRotation[2],h.cameraRotation[3],h.verticalFovDegrees,h.nearPlane,h.farPlane);
    std::printf("env tod %.2f h sunDir %.3f %.3f %.3f sun %.3f %.3f %.3f ambient %.3f %.3f %.3f fog %.3f %.3f %.3f [%.1f..%.1f]\n",h.timeOfDayHours,h.sunDirection[0],h.sunDirection[1],h.sunDirection[2],h.sunColor[0],h.sunColor[1],h.sunColor[2],h.ambientColor[0],h.ambientColor[1],h.ambientColor[2],h.fogColor[0],h.fogColor[1],h.fogColor[2],h.fogStart,h.fogEnd);
    std::printf("weather rain %.2f snow %.2f storm %.2f cloud %.2f; player %.3f %.3f %.3f\n",h.rainIntensity,h.snowIntensity,h.stormIntensity,h.cloudCover,h.playerPosition[0],h.playerPosition[1],h.playerPosition[2]);
    std::printf("actors %u (table @%u) bones %u bytes (@%u) events %u\n",h.actorCount,h.actorTableOffset,h.boneDataBytesUsed,h.boneDataOffset,h.eventCount);
    if(h.uiMode)std::printf("ui (v1.2) mode %u %s %ux%u format %u frame %llu flags 0x%X%s pid %u\n",h.uiMode,h.uiName,h.uiWidth,h.uiHeight,h.uiFormat,h.uiFrameIndex,h.uiFlags,h.uiFlags&ui_flags::mirrorOnly?" mirror-only":"",h.uiProcessId);
    if(h.minorVersion>=4)std::printf("camera layer (v1.4) near %.3f actors %u viewFlags 0x%X%s%s\n",h.cameraLayerNear,h.cameraLayerActors,h.viewFlags,h.viewFlags&view_flags::firstPersonController?" fpController":"",h.viewFlags&view_flags::cameraLayerInView?" layerInView":"");
    if(h.minorVersion>=5)std::printf("v1.5 slot %u/%u (slotSeq %llu, mapping %u) window %ux%u uiTextures %u uiGen %u publishHz %u writer pid %u dropped actors %u parts %u; local %llu mount %llu; water flags 0x%X surface %.2f%s%s\n",
        h.slotIndex,h.slotCount,h.slotSeq,h.mappingBytes,h.windowWidth,h.windowHeight,h.uiTextureCount,h.uiGeneration,h.publishHz,h.writerProcessId,h.droppedActors,h.droppedParts,h.localCharacterId,h.localMountId,h.waterFlags,h.waterSurfaceY,
        h.waterFlags&water_flags::cameraUnderwater?" cameraUnderwater":"",h.flags&header_flags::renderLost?" RENDER LOST":"");
    {const char* pk[]={"sun","red_moon","blue_moon","ghost_moon","other"};for(size_t i=0;i<s.planets.size();++i){const auto& p=s.planets[i];
        std::printf("planet %zu %s flags 0x%X dir %.3f %.3f %.3f radius %.4f rad intensity %.2f light %.2f %.2f %.2f\n",i,p.kind<5?pk[p.kind]:"?",p.flags,p.dirToPlanet[0],p.dirToPlanet[1],p.dirToPlanet[2],p.angularRadius,p.lightColor[3],p.lightColor[0],p.lightColor[1],p.lightColor[2]);}}
    if(h.flags&header_flags::clientScene)std::printf("client draws this frame (client scene / Unity player down; Unity hidden)\n");
    const char* kinds[]={"unknown","localPlayer","otherPlayer","npc","mount","ship","item","fpBody"};
    const Actor* firstSkinned=nullptr;
    for(size_t i=0;i<s.actors.size();++i){const auto& a=s.actors[i];if(!firstSkinned&&a.boneCount)firstSkinned=&a;if(int(i)>=count)continue;
        std::printf("  [%zu] id %llu %s flags 0x%X%s pos %.3f %.3f %.3f rot %.4f %.4f %.4f %.4f scale %.4f %.4f %.4f bones %u @%u %s",i,a.actorId,a.kind<8?kinds[a.kind]:"?",a.flags,a.reserved&actor_reserved::firstPersonLayer?" fp":"",
            a.position[0],a.position[1],a.position[2],a.rotation[0],a.rotation[1],a.rotation[2],a.rotation[3],a.scale[0],a.scale[1],a.scale[2],a.boneCount,a.boneOffset,a.modelName);
        if(i<s.actorExtras.size()){const auto& x=s.actorExtras[i];std::printf(" | serial %u xflags 0x%X water %d life %u parent %llu mount %llu",x.spawnSerial,x.flags,x.waterState,x.lifeState,x.attachParentId,x.mountId);}
        std::printf("\n");}
    if(firstSkinned){const size_t first=(firstSkinned->boneOffset-h.boneDataOffset)/kBoneBytes;std::printf("first bones of actor %llu:\n",firstSkinned->actorId);
        for(size_t b=0;b<firstSkinned->boneCount&&b<4&&first+b<s.bones.size();++b){const auto& o=s.bones[first+b];
            std::printf("  bone %zu pos %.3f %.3f %.3f rot %.4f %.4f %.4f %.4f scale %.3f %.3f %.3f\n",b,o.position[0],o.position[1],o.position[2],o.rotation[0],o.rotation[1],o.rotation[2],o.rotation[3],o.scale[0],o.scale[1],o.scale[2]);}}
    std::printf("parts %u (v1.%u, table @%u)\n",h.partCount,h.minorVersion,h.partTableOffset);   // v1.1
    for(size_t i=0;i<s.parts.size()&&int(i)<count*4;++i){const auto& p=s.parts[i];
        std::printf("  part %zu actor[%u] %llu src %llu flags 0x%X bone %d local %.2f %.2f %.2f q %.3f %.3f %.3f %.3f s %.2f %s shader %s",i,p.actorIndex,p.actorId,p.sourceObjectId,p.flags,p.attachBone,
            p.localPosition[0],p.localPosition[1],p.localPosition[2],p.localRotation[0],p.localRotation[1],p.localRotation[2],p.localRotation[3],p.localScale[0],p.meshName,p.shaderName);
        for(uint32_t t=0;t<p.textureCount&&t<kMaxPartTextures;++t)std::printf(" tex[%u]=%s",p.textures[t].materialIndex,p.textures[t].name);
        if(i<s.partExtras.size()){const auto& x=s.partExtras[i];std::printf(" | xflags 0x%X diffuse %.2f %.2f %.2f %.2f states %u",x.flags,x.objectDiffuse[0],x.objectDiffuse[1],x.objectDiffuse[2],x.objectDiffuse[3],x.materialStateCount);
            for(uint32_t m=0;m<x.materialStateCount&&m<kMaxPartMaterialStates;++m)if(x.materials[m].shaderUse)std::printf(" m%u use 0x%X amb %.2f %.2f %.2f %.2f",m,x.materials[m].shaderUse,x.materials[m].ambient[0],x.materials[m].ambient[1],x.materials[m].ambient[2],x.materials[m].ambient[3]);
            for(uint32_t m=0;m<kMaxPartMaterialShaders;++m)if(x.materialShaders[m][0])std::printf(" shader[%u]=%s",m+1,x.materialShaders[m]);}
        if((i+1)*kMaterialShaderSlots<=s.partMaterialShaders.size()){std::printf(" | v1.7 shaders");   // every material's shader
            for(uint32_t m=0;m<p.materialCount&&m<kMaterialShaderSlots;++m){const auto k=s.partMaterialShaders[i*kMaterialShaderSlots+m];
                std::printf(" m%u=%s",m,k<s.materialShaderNames.size()?s.materialShaderNames[k].c_str():"-");}}
        std::printf("\n");}
    if(s.effects.magic==kEffectsMagic){const auto& e=s.effectRecords;   // v1.3
        std::printf("effects (v1.3) %u bytes flags 0x%X: batches %zu particles %zu lights %zu tracers %zu (%zu vertices) decals %zu\n",s.effects.bytesUsed,e.flags,e.batches.size(),e.particles.size(),e.lights.size(),e.tracers.size(),e.tracerVertices.size(),e.decals.size());
        for(size_t i=0;i<e.batches.size()&&int(i)<count;++i){const auto& b=e.batches[i];std::printf("  batch %zu emitter %llu kind %u blend %u particles %u @%u atlas %u flags 0x%X origin %.2f %.2f %.2f %s\n",i,b.emitterId,b.kind,b.blend,b.particleCount,b.firstParticle,b.atlas,b.flags,b.origin[0],b.origin[1],b.origin[2],b.texture);}
        for(size_t i=0;i<e.lights.size()&&int(i)<count;++i){const auto& l=e.lights[i];std::printf("  light %llu pos %.2f %.2f %.2f colour %.2f %.2f %.2f %.2f radius %.2f flags 0x%X\n",l.lightId,l.position[0],l.position[1],l.position[2],l.color[0],l.color[1],l.color[2],l.color[3],l.radius,l.flags);}
        for(size_t i=0;i<e.tracers.size()&&int(i)<count;++i){const auto& t=e.tracers[i];std::printf("  tracer %llu anchor %llu vertices %u @%u origin %.2f %.2f %.2f\n",t.tracerId,t.anchorId,t.vertexCount,t.firstVertex,t.origin[0],t.origin[1],t.origin[2]);}
        for(size_t i=0;i<e.decals.size()&&int(i)<count;++i){const auto& d=e.decals[i];std::printf("  decal %llu pos %.2f %.2f %.2f scale %.2f colour %.2f %.2f %.2f %.2f %s\n",d.decalId,d.position[0],d.position[1],d.position[2],d.scale[0],d.color[0],d.color[1],d.color[2],d.color[3],d.mesh);}}
    return 0;
}
