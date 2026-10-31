#pragma once
// 0x9e SFLineSweepSensorRequest bookkeeping (original 0130e2a0, list insert 01275f10, delete 01275f50) and the hit
// list of one sensor run (01276000). Split out of mw_combat.cpp (2026-10-26) so the crosshair-target exclusion can be
// tested without a GameWorld. The only users are SFTargetingManager (hiv: the crosshair target / nameplate sensor,
// own body in the ExcludeList) and the override_ui shoulder-camera wall sensors (DfShoulderCam, same ExcludeList).
#include "../scene_query.hpp"
#include <algorithm>
#include <map>
#include <optional>
namespace df64::mw {
struct LineSensor{uint64_t guid=0,request=0,requesting=0,carrier=0;int attach=0,hitType=0,place=0,resource=-1;float length=0;phys::V3 offset{},euler{},direction{0,0,1};uint32_t ignore=0;std::vector<uint64_t> exclude;};
using LineSensors=std::map<uint64_t,LineSensor>;
// glQ bits: 1 create, 2 delete, 4 LineHitType + ObjectType, 8 add ExcludeList GUIDs, 0x10 remove them, 0x20 replace.
// Create (`created` = the new sensor): 0130e2a0 always builds a new sensor and 01275f10 stores it with
// map[SensorGUID] = sensor (1266b90 returns the slot, `mov [eax], ebx` overwrites a live entry); the run 01276000
// iterates that map (mgr+0x88 head), so a create for a live SensorGUID REPLACES the old sensor and its ExcludeList.
// rebuild64 used to refuse that create with -1: hiv creates its one sensor GUID (ilC) again whenever the player mesh is
// (re)assigned (v / iZ -> bqU) and the refused create left the sensor made before the mesh was known, with no
// ExcludeList, so the crosshair picked the own body ("handleSensorResponse() LineSweepSensor could not be created").
inline int lineSensorRequest(LineSensors& lines,uint64_t key,uint32_t mask,std::optional<LineSensor> created,int32_t hitType,int32_t objectType,const std::vector<uint64_t>& list){
 if(created){created->guid=key;lines.insert_or_assign(key,std::move(*created));}
 auto it=lines.find(key);if(it==lines.end())return -1;if(mask&2){lines.erase(it);return 0;}auto& s=it->second;
 if(mask&4){s.hitType=hitType;s.resource=objectType;}
 if(mask&0x20)s.exclude=list;
 if(mask&8)for(auto e:list)if(std::find(s.exclude.begin(),s.exclude.end(),e)==s.exclude.end())s.exclude.push_back(e);
 if(mask&0x10)for(auto e:list)s.exclude.erase(std::remove(s.exclude.begin(),s.exclude.end(),e),s.exclude.end());
 return 0;
}
// Hits of one run along `line` (origin / direction / length / place / IgnorePhysicsTypes already set by the caller).
// SceneQueries::line skips the ExcludeList GUIDs themselves (original 012ea1d0 skips the excluded objects' nodes).
// rebuild64 addition (owner's request 2026-10-26, not in the original): a hit whose OWNER GUID is in the ExcludeList is
// dropped as well, so nothing the excluded own body owns can be the crosshair target. Owner 0 means "no owner" and never
// matches. Only line-sweep sensors use this; combat lines, missiles, discs and camera sweeps are unchanged.
inline std::vector<SceneHit> lineSensorHits(const SceneQueries& queries,const LineSensor& s,SceneLine line){
 line.exclude=s.exclude;auto hits=queries.line(line);
 hits.erase(std::remove_if(hits.begin(),hits.end(),[&](const SceneHit& h){return h.owner!=0&&std::find(s.exclude.begin(),s.exclude.end(),h.owner)!=s.exclude.end();}),hits.end());
 return hits;
}
}
