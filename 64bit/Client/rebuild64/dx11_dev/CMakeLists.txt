cmake_minimum_required(VERSION 3.24)
project(DarkfallDX11 LANGUAGES CXX)
if(NOT WIN32 OR NOT CMAKE_SIZEOF_VOID_P EQUAL 8)
  message(FATAL_ERROR "DX11 backend requires Windows x64")
endif()
set(CMAKE_CXX_STANDARD 17)
set(CMAKE_MSVC_RUNTIME_LIBRARY "MultiThreaded$<$<CONFIG:Debug>:Debug>")
# rebuild64 folder for native/df64_paths.hpp (data, reports and out paths are derived from it, never absolute).
get_filename_component(DF64_PORT_DIR "${CMAKE_CURRENT_SOURCE_DIR}/.." ABSOLUTE)
add_compile_definitions("DF64_PORT_DIR=\"${DF64_PORT_DIR}\"")
add_library(dfdx11 STATIC src/device.cpp src/draw.cpp src/original_program.cpp src/original_geometry.cpp src/effect_data.cpp src/effect_state.cpp src/pass_state.cpp)
target_sources(dfdx11 PRIVATE src/prop_scene_data.cpp)
target_sources(dfdx11 PRIVATE src/swapchain.cpp)
target_include_directories(dfdx11 PUBLIC src)
target_include_directories(dfdx11 PUBLIC ../native)
target_compile_definitions(dfdx11 PUBLIC WIN32_LEAN_AND_MEAN NOMINMAX UNICODE _UNICODE)
target_compile_options(dfdx11 PRIVATE /W4 /WX /permissive-)
target_link_libraries(dfdx11 PUBLIC d3d11 dxgi d3dcompiler
  "${CMAKE_CURRENT_SOURCE_DIR}/../out/native/$<CONFIG>/dfrender_data.lib"
  "${CMAKE_CURRENT_SOURCE_DIR}/../out/native/$<CONFIG>/dfassets.lib" bcrypt)
add_executable(dfdx11_probe src/probe.cpp)
target_compile_options(dfdx11_probe PRIVATE /W4 /WX /permissive-)
target_link_libraries(dfdx11_probe PRIVATE dfdx11)
add_executable(dfdx11_draw_tests src/draw_tests.cpp)
target_compile_options(dfdx11_draw_tests PRIVATE /W4 /WX /permissive-)
target_link_libraries(dfdx11_draw_tests PRIVATE dfdx11)
add_executable(dfdx11_shader_tool src/shader_tool.cpp)
target_compile_definitions(dfdx11_shader_tool PRIVATE WIN32_LEAN_AND_MEAN NOMINMAX)
target_compile_options(dfdx11_shader_tool PRIVATE /W4 /WX /permissive-)
target_link_libraries(dfdx11_shader_tool PRIVATE d3dcompiler)
add_executable(dfdx11_original_tests src/original_program_tests.cpp)
target_compile_options(dfdx11_original_tests PRIVATE /W4 /WX /permissive-)
target_link_libraries(dfdx11_original_tests PRIVATE dfdx11)
add_executable(dfdx11_terrain_scene src/terrain_scene.cpp)
target_compile_options(dfdx11_terrain_scene PRIVATE /W4 /WX /permissive-)
target_link_libraries(dfdx11_terrain_scene PRIVATE dfdx11)
add_executable(dfdx11_effect_data_tests src/effect_data_tests.cpp)
target_compile_options(dfdx11_effect_data_tests PRIVATE /W4 /WX /permissive-)
target_link_libraries(dfdx11_effect_data_tests PRIVATE dfdx11)
add_executable(dfdx11_terrain_reference src/terrain_reference.cpp)
target_include_directories(dfdx11_terrain_reference PRIVATE ../native ../toolchain/d3dx-9.29.952.8/build/native/include)
target_compile_definitions(dfdx11_terrain_reference PRIVATE WIN32_LEAN_AND_MEAN NOMINMAX UNICODE _UNICODE)
target_compile_options(dfdx11_terrain_reference PRIVATE /W4 /WX /permissive-)
target_link_libraries(dfdx11_terrain_reference PRIVATE
 "${CMAKE_CURRENT_SOURCE_DIR}/../out/native/$<CONFIG>/dfbackend_d3d9.lib"
 "${CMAKE_CURRENT_SOURCE_DIR}/../out/native/$<CONFIG>/dfrender_data.lib"
 "${CMAKE_CURRENT_SOURCE_DIR}/../out/native/$<CONFIG>/dfassets.lib" d3d9 user32 bcrypt)
add_executable(dfdx11_fixed_tests src/fixed_function_tests.cpp)
target_include_directories(dfdx11_fixed_tests PRIVATE ../toolchain/d3dx-9.29.952.8/build/native/include)
target_compile_options(dfdx11_fixed_tests PRIVATE /W4 /WX /permissive-)
target_link_libraries(dfdx11_fixed_tests PRIVATE dfdx11
 "${CMAKE_CURRENT_SOURCE_DIR}/../out/native/$<CONFIG>/dfbackend_d3d9.lib" d3d9 user32)
add_executable(dfdx11_prop_scene src/prop_scene.cpp)
target_include_directories(dfdx11_prop_scene PRIVATE ../toolchain/d3dx-9.29.952.8/build/native/include)
target_compile_options(dfdx11_prop_scene PRIVATE /W4 /WX /permissive-)
target_link_libraries(dfdx11_prop_scene PRIVATE dfdx11
 "${CMAKE_CURRENT_SOURCE_DIR}/../out/native/$<CONFIG>/dfbackend_d3d9.lib" d3d9 user32)
add_executable(dfdx11_legacy_color_tests src/legacy_color_tests.cpp)
target_include_directories(dfdx11_legacy_color_tests PRIVATE ../toolchain/d3dx-9.29.952.8/build/native/include)
target_compile_options(dfdx11_legacy_color_tests PRIVATE /W4 /WX /permissive-)
target_link_libraries(dfdx11_legacy_color_tests PRIVATE dfdx11
 "${CMAKE_CURRENT_SOURCE_DIR}/../out/native/$<CONFIG>/dfbackend_d3d9.lib" d3d9 user32)
add_executable(dfdx11_swapchain_tests src/swapchain_tests.cpp)
target_compile_options(dfdx11_swapchain_tests PRIVATE /W4 /WX /permissive-)
target_link_libraries(dfdx11_swapchain_tests PRIVATE dfdx11 user32)
add_executable(dfdx11_actor_skin_tests src/actor_skin_tests.cpp)
target_include_directories(dfdx11_actor_skin_tests PRIVATE ../toolchain/d3dx-9.29.952.8/build/native/include)
target_compile_options(dfdx11_actor_skin_tests PRIVATE /W4 /WX /permissive-)
target_link_libraries(dfdx11_actor_skin_tests PRIVATE dfdx11
 "${CMAKE_CURRENT_SOURCE_DIR}/../out/native/$<CONFIG>/dfbackend_d3d9.lib" d3d9 user32)
add_executable(dfdx11_actor_visual_tests src/actor_visual_tests.cpp)
target_include_directories(dfdx11_actor_visual_tests PRIVATE ../toolchain/d3dx-9.29.952.8/build/native/include)
target_compile_options(dfdx11_actor_visual_tests PRIVATE /W4 /WX /permissive- /bigobj)
target_link_libraries(dfdx11_actor_visual_tests PRIVATE dfdx11
 "${CMAKE_CURRENT_SOURCE_DIR}/../out/native/$<CONFIG>/dfbackend_d3d9.lib" d3d9 user32)
add_executable(dfdx11_world_scene src/world_scene.cpp src/world_scene_data.cpp)
target_include_directories(dfdx11_world_scene PRIVATE ../toolchain/d3dx-9.29.952.8/build/native/include)
target_compile_options(dfdx11_world_scene PRIVATE /W4 /WX /permissive- /bigobj)
target_link_libraries(dfdx11_world_scene PRIVATE dfdx11
 "${CMAKE_CURRENT_SOURCE_DIR}/../out/native/$<CONFIG>/dfbackend_d3d9.lib" d3d9 user32)
add_executable(dfdx11_first_person_tests src/first_person_tests.cpp)
target_include_directories(dfdx11_first_person_tests PRIVATE ../toolchain/d3dx-9.29.952.8/build/native/include)
target_compile_options(dfdx11_first_person_tests PRIVATE /W4 /WX /permissive- /bigobj)
target_link_libraries(dfdx11_first_person_tests PRIVATE dfdx11
 "${CMAKE_CURRENT_SOURCE_DIR}/../out/native/$<CONFIG>/dfbackend_d3d9.lib" d3d9 user32)
add_executable(dfdx11_volume_tests src/volume_tests.cpp)
target_include_directories(dfdx11_volume_tests PRIVATE ../toolchain/d3dx-9.29.952.8/build/native/include)
target_compile_options(dfdx11_volume_tests PRIVATE /W4 /WX /permissive- /bigobj)
target_link_libraries(dfdx11_volume_tests PRIVATE dfdx11
 "${CMAKE_CURRENT_SOURCE_DIR}/../out/native/$<CONFIG>/dfbackend_d3d9.lib" d3d9 user32)
# ---- 2D UI on DX11 (ui11_*; owner: UI agent). Probe of D3DX9 internals (evidence tool, hidden window). ----
add_executable(dfui11_probe src/ui11_probe.cpp)
target_include_directories(dfui11_probe PRIVATE ../toolchain/d3dx-9.29.952.8/build/native/include)
target_compile_definitions(dfui11_probe PRIVATE WIN32_LEAN_AND_MEAN NOMINMAX UNICODE _UNICODE)
target_compile_options(dfui11_probe PRIVATE /W4 /WX /permissive-)
target_link_libraries(dfui11_probe PRIVATE d3d9 user32 gdi32)
# Streamed DX11 world vs the main D3D9 runtime world renderer (native RegionRenderer compiled read-only).
add_executable(dfdx11_world_stream src/world_stream_scene.cpp src/world_stream11.cpp ../native/region_objects.cpp src/bmp_texture.cpp)
target_include_directories(dfdx11_world_stream PRIVATE ../toolchain/d3dx-9.29.952.8/build/native/include)
target_compile_options(dfdx11_world_stream PRIVATE /W4 /WX /permissive- /bigobj)
target_link_libraries(dfdx11_world_stream PRIVATE dfdx11
 "${CMAKE_CURRENT_SOURCE_DIR}/../out/native/$<CONFIG>/dfbackend_d3d9.lib" d3d9 user32)
# Dynamic-geometry effects (0x233 weather, tracer ribbons): transient ring + paired MAIN D3D9 fixtures.
add_library(dfdx11_fx STATIC src/fx_dynamic_buffer.cpp src/fx_effect11.cpp src/fx_weather11.cpp src/fx_tracer11.cpp)
target_compile_options(dfdx11_fx PRIVATE /W4 /WX /permissive-)
target_link_libraries(dfdx11_fx PUBLIC dfdx11)
add_executable(dfdx11_fx_tests src/fx_tests.cpp ../native/particle_forward.cpp ../native/particle_forward_core.cpp)
target_include_directories(dfdx11_fx_tests PRIVATE ../toolchain/d3dx-9.29.952.8/build/native/include ../native/middleware ../out/generated ../particles_dev/src ../toolchain/jdk8/include ../toolchain/jdk8/include/win32)
target_compile_options(dfdx11_fx_tests PRIVATE /W4 /WX /permissive- /bigobj)
target_link_libraries(dfdx11_fx_tests PRIVATE dfdx11_fx
 "${CMAKE_CURRENT_SOURCE_DIR}/../out/native/$<CONFIG>/dflegacy_tracer_d3d9.lib"
 "${CMAKE_CURRENT_SOURCE_DIR}/../out/native/$<CONFIG>/dflegacy_tracers.lib"
 "${CMAKE_CURRENT_SOURCE_DIR}/../out/native/particles_dev/$<CONFIG>/dfparticles.lib"
 "${CMAKE_CURRENT_SOURCE_DIR}/../out/native/$<CONFIG>/dfproxy.lib"
 "${CMAKE_CURRENT_SOURCE_DIR}/../out/native/$<CONFIG>/dfbackend_d3d9.lib" d3d9 user32)
# actor_visual_tests --effects: D3DReflect USED-uniform / input read-mask checks (IID_ID3D11ShaderReflection).
target_link_libraries(dfdx11_actor_visual_tests PRIVATE dxguid)
# Environment frame + sky on DX11 (env_frame/env_sky; paired D3D9 runtime fixtures env_tests). Packs: compile_env_effects.py.
add_library(dfdx11_env STATIC src/env_frame.cpp src/env_sky.cpp)
target_include_directories(dfdx11_env PUBLIC ../misc_dev/src)
target_compile_options(dfdx11_env PRIVATE /W4 /WX /permissive-)
target_link_libraries(dfdx11_env PUBLIC dfdx11)
# Read-only D3D9 runtime reference sources (misc_dev CloudLayer + middleware core), built as-is without /WX.
add_library(dfdx11_env_d3d9ref STATIC ../misc_dev/src/cloud_layer.cpp ../native/middleware/mw_core.cpp)
target_include_directories(dfdx11_env_d3d9ref PRIVATE ../misc_dev/src ../native/middleware ../out/generated ../toolchain/d3dx-9.29.952.8/build/native/include)
target_link_libraries(dfdx11_env_d3d9ref PUBLIC dfdx11)
add_executable(dfdx11_env_tests src/env_tests.cpp)
target_include_directories(dfdx11_env_tests PRIVATE ../misc_dev/src ../native/middleware ../out/generated ../toolchain/d3dx-9.29.952.8/build/native/include)
target_compile_options(dfdx11_env_tests PRIVATE /W4 /WX /permissive- /bigobj)
target_link_libraries(dfdx11_env_tests PRIVATE dfdx11_env dfdx11_env_d3d9ref
 "${CMAKE_CURRENT_SOURCE_DIR}/../out/native/$<CONFIG>/dfbackend_d3d9.lib" d3d9 user32)
# 2D UI DX11 backend (API-neutral request layer stays in ../ui_dev, used read-only) + paired D3D9/DX11 fixtures.
add_library(dfui11 STATIC src/ui11_text.cpp src/ui11_backend.cpp)
target_include_directories(dfui11 PUBLIC src ../ui_dev/src ../native)
target_compile_definitions(dfui11 PUBLIC WIN32_LEAN_AND_MEAN NOMINMAX UNICODE _UNICODE)
target_compile_options(dfui11 PRIVATE /W4 /WX /permissive-)
target_link_libraries(dfui11 PUBLIC d3d11 d3dcompiler usp10 gdi32 user32
  "${CMAKE_CURRENT_SOURCE_DIR}/../out/native/$<CONFIG>/dfrender_data.lib"
  "${CMAKE_CURRENT_SOURCE_DIR}/../out/native/$<CONFIG>/dfassets.lib" bcrypt)
# Paired fixtures: the live D3D9 renderer (ui_dev/src/ui2d_d3d9.cpp) and request layer compiled from their read-only paths.
add_executable(dfui11_tests src/ui11_tests.cpp ../ui_dev/src/ui2d_scene.cpp ../ui_dev/src/ui2d_system.cpp ../ui_dev/src/ui2d_d3d9.cpp ../native/middleware/mw_core.cpp)
target_include_directories(dfui11_tests PRIVATE ../ui_dev/src ../native ../native/middleware ../out/generated ../toolchain/jdk8/include ../toolchain/jdk8/include/win32)
target_include_directories(dfui11_tests SYSTEM PRIVATE ../toolchain/d3dx-9.29.952.8/build/native/include)
target_compile_options(dfui11_tests PRIVATE /W4 /WX /permissive- /bigobj)
target_link_libraries(dfui11_tests PRIVATE dfui11 dfdx11
  "${CMAKE_CURRENT_SOURCE_DIR}/../out/native/$<CONFIG>/dfproxy.lib"
  "${CMAKE_CURRENT_SOURCE_DIR}/../out/native/$<CONFIG>/dfbackend_d3d9.lib" d3d9 user32 gdi32 ole32 windowscodecs)
# Original post-process graph (../POST_PROCESS_IMPL.md): DX11 port (post11_graph) + paired D3D9 reference fixture.
add_library(dfdx11_post STATIC src/post11_graph.cpp ../native/post_process_law.cpp)
target_compile_options(dfdx11_post PRIVATE /W4 /WX /permissive-)
target_link_libraries(dfdx11_post PUBLIC dfdx11)
add_executable(dfdx11_post_tests src/post11_tests.cpp ../native/post_process_d3d9.cpp)
target_include_directories(dfdx11_post_tests PRIVATE ../toolchain/d3dx-9.29.952.8/build/native/include)
target_compile_options(dfdx11_post_tests PRIVATE /W4 /WX /permissive-)
target_link_libraries(dfdx11_post_tests PRIVATE dfdx11_post
 "${CMAKE_CURRENT_SOURCE_DIR}/../out/native/$<CONFIG>/dfbackend_d3d9.lib" d3d9 user32)
# Non-water prop materials still skipped by world_stream11 (alphaglowmetal/sailshader/armoursharp_cw/tarshader + empty
# shaderpropsckey texture): mod_props.* + hidden paired fixture. Packs: compile_mod_props.py. Note: MOD_PROPS_INTEGRATION.md.
add_executable(dfdx11_mod_props_tests src/mod_props_tests.cpp src/mod_props.cpp)
target_include_directories(dfdx11_mod_props_tests PRIVATE ../toolchain/d3dx-9.29.952.8/build/native/include)
target_compile_options(dfdx11_mod_props_tests PRIVATE /W4 /WX /permissive- /bigobj)
target_link_libraries(dfdx11_mod_props_tests PRIVATE dfdx11
 "${CMAKE_CURRENT_SOURCE_DIR}/../out/native/$<CONFIG>/dfbackend_d3d9.lib" d3d9 user32)
# Enhanced image pipeline (mod_image.*: HDR + tonemap + bloom + SMAA; classic = post11 unchanged). Build dir out_mod_image.
add_library(dfdx11_mod_image STATIC src/mod_image.cpp)
target_compile_options(dfdx11_mod_image PRIVATE /W4 /WX /permissive-)
target_link_libraries(dfdx11_mod_image PUBLIC dfdx11_post)
add_executable(dfdx11_mod_image_tests src/mod_image_tests.cpp src/world_scene_data.cpp)
target_include_directories(dfdx11_mod_image_tests PRIVATE ../toolchain/d3dx-9.29.952.8/build/native/include)
target_compile_options(dfdx11_mod_image_tests PRIVATE /W4 /WX /permissive- /bigobj)
target_link_libraries(dfdx11_mod_image_tests PRIVATE dfdx11_mod_image
 "${CMAKE_CURRENT_SOURCE_DIR}/../out/native/$<CONFIG>/dfbackend_d3d9.lib" d3d9 user32 ole32 windowscodecs)
# Enhanced visuals: cascaded sun shadows (mod_shadow; packs from compile_mod_shadow_effects.py). Classic path unchanged.
add_library(dfdx11_shadow STATIC src/mod_shadow.cpp)
target_compile_options(dfdx11_shadow PRIVATE /W4 /WX /permissive-)
target_link_libraries(dfdx11_shadow PUBLIC dfdx11)
add_executable(dfdx11_mod_shadow_tests src/mod_shadow_tests.cpp src/world_scene_data.cpp)
target_compile_options(dfdx11_mod_shadow_tests PRIVATE /W4 /WX /permissive- /bigobj)
target_link_libraries(dfdx11_mod_shadow_tests PRIVATE dfdx11_shadow
 "${CMAKE_CURRENT_SOURCE_DIR}/../out/native/$<CONFIG>/dfbackend_d3d9.lib" d3d9 user32)
# Enhanced (modern) water + sky behind the classic/enhanced visual switch (mod_water/mod_sky; assets in ../assets_enhanced).
add_library(dfdx11_mod STATIC src/mod_water.cpp src/mod_sky.cpp)
target_compile_options(dfdx11_mod PRIVATE /W4 /WX /permissive-)
target_link_libraries(dfdx11_mod PUBLIC dfdx11_env dfdx11)
add_executable(dfdx11_mod_water_tests src/mod_water_tests.cpp src/world_scene_data.cpp)
target_include_directories(dfdx11_mod_water_tests PRIVATE ../misc_dev/src ../native/middleware ../out/generated ../toolchain/d3dx-9.29.952.8/build/native/include)
target_compile_options(dfdx11_mod_water_tests PRIVATE /W4 /WX /permissive- /bigobj)
target_link_libraries(dfdx11_mod_water_tests PRIVATE dfdx11_mod dfdx11_env_d3d9ref
 "${CMAKE_CURRENT_SOURCE_DIR}/../out/native/$<CONFIG>/dfbackend_d3d9.lib" d3d9 user32)
# API-neutral BMP texture decoder (bmp_texture.*: every encoding in the data, D3DX-identical) + the last rejected actor
# materials hairshader / lavashadersoft (mod_materials.*). Packs: compile_mod_materials.py. Note: MOD_MATERIALS_INTEGRATION.md.
add_library(dfdx11_bmp STATIC src/bmp_texture.cpp)
target_include_directories(dfdx11_bmp PUBLIC src ../native)
target_compile_options(dfdx11_bmp PRIVATE /W4 /WX /permissive-)
target_link_libraries(dfdx11_bmp PUBLIC "${CMAKE_CURRENT_SOURCE_DIR}/../out/native/$<CONFIG>/dfrender_data.lib")
add_library(dfdx11_mod_materials STATIC src/mod_materials.cpp)
target_compile_options(dfdx11_mod_materials PRIVATE /W4 /WX /permissive-)
target_link_libraries(dfdx11_mod_materials PUBLIC dfdx11_bmp dfdx11)
add_executable(dfdx11_mod_materials_tests src/mod_materials_tests.cpp)
target_include_directories(dfdx11_mod_materials_tests PRIVATE ../toolchain/d3dx-9.29.952.8/build/native/include)
target_compile_options(dfdx11_mod_materials_tests PRIVATE /W4 /WX /permissive- /bigobj)
target_link_libraries(dfdx11_mod_materials_tests PRIVATE dfdx11_mod_materials
 "${CMAKE_CURRENT_SOURCE_DIR}/../out/native/$<CONFIG>/dfbackend_d3d9.lib" d3d9 user32)
# Enhanced vegetation textures (trees/bushes/plants, not grass): mod_trees.* override table + hidden fixture. Assets ../assets_enhanced/trees. Note: MOD_TREES_INTEGRATION.md.
add_library(dfdx11_mod_trees STATIC src/mod_trees.cpp)
target_compile_options(dfdx11_mod_trees PRIVATE /W4 /WX /permissive-)
target_link_libraries(dfdx11_mod_trees PUBLIC dfdx11)
add_executable(dfdx11_mod_trees_tests src/mod_trees_tests.cpp)
target_compile_options(dfdx11_mod_trees_tests PRIVATE /W4 /WX /permissive- /bigobj)
target_link_libraries(dfdx11_mod_trees_tests PRIVATE dfdx11_mod_trees)
# Enhanced terrain ground textures (Gaia Pro / BEP ground layers): mod_terrain.* override table + hidden fixture
# (classic vs enhanced terrain views). Assets ../assets_enhanced/terrain. Build dir out_mod_terrain. Note: MOD_TERRAIN_INTEGRATION.md.
add_library(dfdx11_mod_terrain STATIC src/mod_terrain.cpp)
target_compile_options(dfdx11_mod_terrain PRIVATE /W4 /WX /permissive-)
target_link_libraries(dfdx11_mod_terrain PUBLIC dfdx11)
add_executable(dfdx11_mod_terrain_tests src/mod_terrain_tests.cpp src/world_scene_data.cpp)
target_include_directories(dfdx11_mod_terrain_tests PRIVATE ../toolchain/d3dx-9.29.952.8/build/native/include)
target_compile_options(dfdx11_mod_terrain_tests PRIVATE /W4 /WX /permissive- /bigobj)
target_link_libraries(dfdx11_mod_terrain_tests PRIVATE dfdx11_mod_terrain
 "${CMAKE_CURRENT_SOURCE_DIR}/../out/native/$<CONFIG>/dfbackend_d3d9.lib" d3d9 user32)
# Enhanced building textures (houses, walls, towers, keeps, docks, bridges): mod_buildings.* override table + hidden fixture,
# mod_buildings_tool (inventory / OBJ export). Assets ../assets_enhanced/buildings. Build dir out_mod_buildings. Note: MOD_BUILDINGS_INTEGRATION.md.
add_executable(dfdx11_mod_buildings_tool src/mod_buildings_tool.cpp)
target_compile_options(dfdx11_mod_buildings_tool PRIVATE /W4 /WX /permissive-)
target_link_libraries(dfdx11_mod_buildings_tool PRIVATE dfdx11)
if(EXISTS "${CMAKE_CURRENT_SOURCE_DIR}/src/mod_buildings.cpp")
  add_library(dfdx11_mod_buildings STATIC src/mod_buildings.cpp)
  target_compile_options(dfdx11_mod_buildings PRIVATE /W4 /WX /permissive-)
  target_link_libraries(dfdx11_mod_buildings PUBLIC dfdx11)
endif()
if(EXISTS "${CMAKE_CURRENT_SOURCE_DIR}/src/mod_buildings_tests.cpp")
  add_executable(dfdx11_mod_buildings_tests src/mod_buildings_tests.cpp src/world_scene_data.cpp)
  target_include_directories(dfdx11_mod_buildings_tests PRIVATE ../toolchain/d3dx-9.29.952.8/build/native/include)
  target_compile_options(dfdx11_mod_buildings_tests PRIVATE /W4 /WX /permissive- /bigobj)
  target_link_libraries(dfdx11_mod_buildings_tests PRIVATE dfdx11_mod_buildings
   "${CMAKE_CURRENT_SOURCE_DIR}/../out/native/$<CONFIG>/dfbackend_d3d9.lib" d3d9 user32)
endif()
# Enhanced short ground grass (GPU-instanced cards, deterministic per terrain tile, PvP height cap 0.45 m): mod_grass.* +
# hidden S18 fixture. Assets ../assets_enhanced/grass (compile_mod_grass.py). Build dir out_mod_grass. Note: MOD_GRASS_INTEGRATION.md.
add_library(dfdx11_mod_grass STATIC src/mod_grass.cpp)
target_compile_options(dfdx11_mod_grass PRIVATE /W4 /WX /permissive-)
target_link_libraries(dfdx11_mod_grass PUBLIC dfdx11)
add_executable(dfdx11_mod_grass_tests src/mod_grass_tests.cpp src/world_scene_data.cpp)
target_include_directories(dfdx11_mod_grass_tests PRIVATE ../toolchain/d3dx-9.29.952.8/build/native/include)
target_compile_options(dfdx11_mod_grass_tests PRIVATE /W4 /WX /permissive- /bigobj)
target_link_libraries(dfdx11_mod_grass_tests PRIVATE dfdx11_mod_grass
 "${CMAKE_CURRENT_SOURCE_DIR}/../out/native/$<CONFIG>/dfbackend_d3d9.lib" d3d9 user32)
# Enhanced tree/bush MODELS (visual-only Unity replacements): mod_tree_models.* ; fixture modes --models-* in dfdx11_mod_trees_tests. Note: MOD_TREE_MODELS_INTEGRATION.md.
add_library(dfdx11_mod_tree_models STATIC src/mod_tree_models.cpp)
target_compile_options(dfdx11_mod_tree_models PRIVATE /W4 /WX /permissive-)
target_link_libraries(dfdx11_mod_tree_models PUBLIC dfdx11)
target_link_libraries(dfdx11_mod_trees_tests PRIVATE dfdx11_mod_tree_models)
# Gaia sky + lighting (mod_gaia_sky.*; switch DF64_GAIA_SKY / XML <GaiaSky>, not in DF64_ENHANCED). Assets ../assets_enhanced/gaia_sky
# (dx11_dev/mod_gaia_sky_tool.py, generated src/mod_gaia_sky_profiles.inc). Build dir out_mod_gaia_sky. Note: MOD_GAIA_SKY_INTEGRATION.md.
add_library(dfdx11_mod_gaia_sky STATIC src/mod_gaia_sky.cpp)
target_compile_options(dfdx11_mod_gaia_sky PRIVATE /W4 /WX /permissive-)
target_link_libraries(dfdx11_mod_gaia_sky PUBLIC dfdx11_mod dfdx11_env dfdx11)
add_executable(dfdx11_mod_gaia_sky_tests src/mod_gaia_sky_tests.cpp src/world_scene_data.cpp)
target_include_directories(dfdx11_mod_gaia_sky_tests PRIVATE ../misc_dev/src ../native/middleware ../out/generated ../toolchain/d3dx-9.29.952.8/build/native/include)
target_compile_options(dfdx11_mod_gaia_sky_tests PRIVATE /W4 /WX /permissive- /bigobj)
target_link_libraries(dfdx11_mod_gaia_sky_tests PRIVATE dfdx11_mod_gaia_sky dfdx11_env_d3d9ref
 "${CMAKE_CURRENT_SOURCE_DIR}/../out/native/$<CONFIG>/dfbackend_d3d9.lib" d3d9 user32)
# Hidden classic-look reference shots (D3D9 reference path only). Build dir: out_reference.
add_executable(dfdx11_reference_shots src/reference_shots.cpp src/world_stream11.cpp ../native/region_objects.cpp src/bmp_texture.cpp)
target_include_directories(dfdx11_reference_shots PRIVATE ../toolchain/d3dx-9.29.952.8/build/native/include ../misc_dev/src ../native/middleware ../out/generated)
target_compile_options(dfdx11_reference_shots PRIVATE /W3 /permissive- /bigobj)
target_link_libraries(dfdx11_reference_shots PRIVATE dfdx11 dfdx11_env_d3d9ref "${CMAKE_CURRENT_SOURCE_DIR}/../out/native/$<CONFIG>/dfbackend_d3d9.lib" d3d9 user32)
# Gaia weather + day/night polish (mod_gaia_weather.*; switch DF64_GAIA_WEATHER / XML <GaiaWeather>, default OFF, not in DF64_ENHANCED).
# Server-driven only (area cloud cover + live 0x233 rain/snow boxes). Assets ../assets_enhanced/gaia_weather (dx11_dev/mod_gaia_weather_tool.py,
# generated src/mod_gaia_weather_presets.inc). Build dir out_mod_gaia_weather. Note: MOD_GAIA_WEATHER_INTEGRATION.md.
add_library(dfdx11_mod_gaia_weather STATIC src/mod_gaia_weather.cpp)
target_compile_options(dfdx11_mod_gaia_weather PRIVATE /W4 /WX /permissive-)
target_link_libraries(dfdx11_mod_gaia_weather PUBLIC dfdx11_mod_gaia_sky dfdx11_mod dfdx11_env dfdx11)
add_executable(dfdx11_mod_gaia_weather_tests src/mod_gaia_weather_tests.cpp src/world_scene_data.cpp)
target_include_directories(dfdx11_mod_gaia_weather_tests PRIVATE ../misc_dev/src ../native/middleware ../out/generated ../toolchain/d3dx-9.29.952.8/build/native/include)
target_compile_options(dfdx11_mod_gaia_weather_tests PRIVATE /W4 /WX /permissive- /bigobj)
target_link_libraries(dfdx11_mod_gaia_weather_tests PRIVATE dfdx11_mod_gaia_weather dfdx11_fx dfdx11_env_d3d9ref
 "${CMAKE_CURRENT_SOURCE_DIR}/../out/native/$<CONFIG>/dfbackend_d3d9.lib" d3d9 user32)
