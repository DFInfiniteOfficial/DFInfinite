cmake_minimum_required(VERSION 3.24)
project(DarkfallInfinite64Misc LANGUAGES CXX)
if(NOT WIN32 OR NOT CMAKE_SIZEOF_VOID_P EQUAL 8)
  message(FATAL_ERROR "Windows x64 required")
endif()
set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_MSVC_RUNTIME_LIBRARY "MultiThreaded$<$<CONFIG:Debug>:Debug>")
# rebuild64 folder for native/df64_paths.hpp (data, reports and out paths are derived from it, never absolute).
get_filename_component(DF64_PORT_DIR "${CMAKE_CURRENT_SOURCE_DIR}/.." ABSOLUTE)
add_compile_definitions("DF64_PORT_DIR=\"${DF64_PORT_DIR}\"")
get_filename_component(DF64_PORT "${CMAKE_CURRENT_SOURCE_DIR}/.." ABSOLUTE)
set(DF64_GENERATED "${DF64_PORT}/out/generated")
set(JDK "${DF64_PORT}/toolchain/jdk8")
set(D3DX_INCLUDE "${DF64_PORT}/toolchain/d3dx-9.29.952.8/build/native/include")
if(NOT EXISTS "${DF64_GENERATED}/proxy_structs.gen.hpp")
  message(FATAL_ERROR "Read-only generated proxies missing; the coordinator generates them")
endif()
# Cloud layer + remaining "other" engine requests (MISC_IMPL.md). Static library; the parent project
# links it into SFMiddleWare64, where the native/middleware objects it references already exist.
add_library(dfmisc STATIC src/misc_requests.cpp src/cloud_layer.cpp)
target_include_directories(dfmisc PUBLIC src "${DF64_PORT}/native" "${DF64_PORT}/native/middleware" "${DF64_GENERATED}")
target_include_directories(dfmisc SYSTEM PUBLIC "${D3DX_INCLUDE}")
target_link_libraries(dfmisc PUBLIC d3d9)
set(misc_targets dfmisc)
option(DF64_MISC_LINK_CHECK "Compile/link only; never execute" ON)
if(DF64_MISC_LINK_CHECK)
  add_executable(dfmisc_linkcheck src/misc_linkcheck.cpp
    "${DF64_PORT}/native/middleware/mw_core.cpp" "${DF64_PORT}/native/middleware/proxy_runtime.cpp"
    "${DF64_GENERATED}/proxy_table.gen.cpp" "${DF64_GENERATED}/proxy_structs.gen.cpp"
    "${DF64_PORT}/native/static_mesh.cpp" "${DF64_PORT}/native/animation.cpp" "${DF64_PORT}/native/animation_sample.cpp" "${DF64_PORT}/native/asset_io.cpp"
    "${DF64_PORT}/native/resource_catalog.cpp" "${DF64_PORT}/native/shader_definitions.cpp" "${DF64_PORT}/native/world_bindings.cpp"
    "${DF64_PORT}/native/texture.cpp" "${DF64_PORT}/native/graphics.cpp" "${DF64_PORT}/native/render_assets.cpp"
    "${DF64_PORT}/native/material_resolution.cpp" "${DF64_PORT}/native/legacy_effect.cpp" "${DF64_PORT}/native/shader_sources.cpp")
  target_link_libraries(dfmisc_linkcheck PRIVATE dfmisc bcrypt)
  target_compile_options(dfmisc_linkcheck PRIVATE /bigobj)
  list(APPEND misc_targets dfmisc_linkcheck)
endif()
# Compile the integration copies prepared by tools/integrate.ps1 (check mode) without touching the main build.
set(DF64_ICHECK "${CMAKE_CURRENT_SOURCE_DIR}/out/icheck/native/middleware")
if(PROJECT_IS_TOP_LEVEL AND EXISTS "${DF64_ICHECK}/mw_engine.cpp")
  add_library(dfmisc_icheck OBJECT "${DF64_ICHECK}/mw_engine.cpp" "${DF64_ICHECK}/mw_world.cpp")
  target_include_directories(dfmisc_icheck PRIVATE "${DF64_ICHECK}" src "${DF64_PORT}/native/middleware" "${DF64_PORT}/native" "${DF64_GENERATED}"
    "${JDK}/include" "${JDK}/include/win32" "${DF64_PORT}/ui_dev/src" "${DF64_PORT}/audio_dev/src" "${DF64_PORT}/visual_dev/src" "${DF64_PORT}/particles_dev/src")
  target_include_directories(dfmisc_icheck SYSTEM PRIVATE "${D3DX_INCLUDE}")
  target_compile_options(dfmisc_icheck PRIVATE /bigobj)
  list(APPEND misc_targets dfmisc_icheck)
endif()
foreach(t ${misc_targets})
  target_compile_definitions(${t} PRIVATE UNICODE _UNICODE WIN32_LEAN_AND_MEAN NOMINMAX)
  target_compile_options(${t} PRIVATE /W4 /WX /permissive- /guard:cf)
endforeach()
