#include "mod_terrain.hpp"
#include <algorithm>
#include <cctype>
#include <cstdlib>
#include <system_error>
#include <windows.h>
#include "../../native/df64_paths.hpp"
namespace df64::modterrain {
namespace {
std::string lower(std::string_view s){std::string o(s);for(auto& c:o)c=static_cast<char>(std::tolower(static_cast<unsigned char>(c)));return o;}
std::optional<std::string> env(const char* name){char* v=nullptr;size_t n=0;if(_dupenv_s(&v,&n,name)||!v)return std::nullopt;std::string s(v);std::free(v);return s;}
std::optional<bool> parse(const std::optional<std::string>& value){
 if(!value)return std::nullopt;const auto v=lower(*value);
 if(v=="1"||v=="on"||v=="true"||v=="enhanced"||v=="modern")return true;
 if(v=="0"||v=="off"||v=="false"||v=="classic")return false;
 return std::nullopt;}
}
const std::vector<Override>& overrides(){
 // original, enhanced dds, surface, baked repeats, uv scale  (MANIFEST.json order: terrain material id)
 static const std::vector<Override> table{
  {"terrain_dirt_01_dt","terrain/terrain_dirt_01_dt.dds","dirt",2,1.f},
  {"terrain_wasteland_01_dt","terrain/terrain_wasteland_01_dt.dds","dirt",2,1.f},
  {"terrain_swamp_01_dt","terrain/terrain_swamp_01_dt.dds","swamp",2,1.f},
  {"terrain_sand_01_dt","terrain/terrain_sand_01_dt.dds","sand",2,1.f},
  {"terrain_pebbles_01","terrain/terrain_pebbles_01.dds","pebbles",2,1.f},
  {"terrain_sand_volcanic_01","terrain/terrain_sand_volcanic_01.dds","volcanic sand",2,1.f},
  {"terrain_sea_bottom_01","terrain/terrain_sea_bottom_01.dds","sea bottom",2,1.f},
  {"terrain_grass_normal_01_dt","terrain/terrain_grass_normal_01_dt.dds","grass",2,1.f},
  {"terrain_grass_autumn_01_dt","terrain/terrain_grass_autumn_01_dt.dds","autumn leaves",4,1.f},
  {"terrain_grass_highlands_01_dt","terrain/terrain_grass_highlands_01_dt.dds","grass",2,1.f},
  {"terrain_grass_jungle_01_dt","terrain/terrain_grass_jungle_01_dt.dds","lush grass",2,1.f},
  {"terrain_grass_yellow_01_dt","terrain/terrain_grass_yellow_01_dt.dds","dry grass",2,1.f},
  {"terrain_forestfloor_01","terrain/terrain_forestfloor_01.dds","forest floor",2,1.f},
  {"terrain_burned_ground_01","terrain/terrain_burned_ground_01.dds","burned ground",2,1.f},
  {"terrain_rock_light_01","terrain/terrain_rock_light_01.dds","rock",2,1.f},
  {"terrain_rock_dark_01","terrain/terrain_rock_dark_01.dds","rock",2,1.f},
  {"terrain_rock_central_area_01","terrain/terrain_rock_central_area_01.dds","rock",2,1.f},
  {"terrain_rock_jungle_01","terrain/terrain_rock_jungle_01.dds","mossy rock",2,1.f},
  {"terrain_central_01_dt","terrain/terrain_central_01_dt.dds","dark dirt",2,1.f},
  {"terrain_snow_normal_01","terrain/terrain_snow_normal_01.dds","snow",1,1.f},
  {"terrain_snow_dirty_01","terrain/terrain_snow_dirty_01.dds","dirty snow",1,1.f},
  {"terrain_stone_tiles_01_dt","terrain/terrain_stone_tiles_01_dt.dds","gravel",2,1.f},
  {"terrain_stone_tiles_02_dt","terrain/terrain_stone_tiles_02_dt.dds","gravel",2,1.f},
  {"terrain_stone_tiles_03_dt","terrain/terrain_stone_tiles_03_dt.dds","cobbles",2,1.f},
 };
 return table;}
const std::vector<std::string_view>& keptClassic(){
 static const std::vector<std::string_view> kept{"terrain_rock_red_01","terrain_rock_alfar_01","terrain_snow_glacier_01_dt","terrain_lava_crust_01_dt",
  "terrain_cropfield_01","terrain_stone_tiles_04_dt","terrain_stone_tiles_05_dt","terrain_stone_tiles_ruins_01","terrain_stone_tiles_snow_01_dt"};
 return kept;}
std::string normalizeName(std::string_view name){
 auto s=lower(name);const auto slash=s.find_last_of("/\\");if(slash!=std::string::npos)s.erase(0,slash+1);
 if(s.size()>4&&s.compare(s.size()-4,4,".dds")==0)s.resize(s.size()-4);return s;}
const Override* find(std::string_view originalName){
 const auto key=normalizeName(originalName);for(const auto& o:overrides())if(key==o.original)return &o;return nullptr;}
bool enabledFromConfig(const std::optional<std::string>& enhancedValue,const std::optional<std::string>& terrainValue){
 if(const auto t=parse(terrainValue))return *t;if(const auto e=parse(enhancedValue))return *e;return false;}
bool enabledFromEnvironment(){return enabledFromConfig(env("DF64_ENHANCED"),env("DF64_TERRAIN_TEXTURES"));}
std::filesystem::path defaultAssetRoot(){
 if(const auto v=env("DF64_ENHANCED_ASSETS");v&&!v->empty())return std::filesystem::path(*v);
 wchar_t buf[MAX_PATH*4];const DWORD n=GetModuleFileNameW(nullptr,buf,DWORD(std::size(buf)));
 if(n&&n<std::size(buf)){std::error_code ec;const auto shipped=std::filesystem::path(buf).parent_path()/L"assets_enhanced";if(std::filesystem::is_directory(shipped/L"terrain",ec))return shipped;}
 return df64path::port()/L"assets_enhanced";}
TerrainTextureOverrides::TerrainTextureOverrides(bool enabled,std::filesystem::path assetRoot):enabled_(enabled),root_(std::move(assetRoot)){
 present_.assign(overrides().size(),false);if(!enabled_)return;
 for(size_t i=0;i<overrides().size();++i){std::error_code ec;present_[i]=std::filesystem::is_regular_file(root_/overrides()[i].dds,ec);available_+=present_[i];}}
TerrainTextureOverrides TerrainTextureOverrides::fromEnvironment(){return TerrainTextureOverrides(enabledFromEnvironment(),defaultAssetRoot());}
std::optional<std::filesystem::path> TerrainTextureOverrides::resolve(std::string_view originalName)const{
 if(!enabled_)return std::nullopt;const auto* o=find(originalName);if(!o)return std::nullopt;
 const auto index=size_t(o-overrides().data());if(!present_[index])return std::nullopt;return root_/o->dds;}
}
