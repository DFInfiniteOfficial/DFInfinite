# Isolated build of the physics extension layer (swim / ladder / mount / boat / ... controllers, water query, sensors) (rebuild64\swim_dev). Build ONLY into swim_dev\out:
#   powershell -File rebuild64\swim_dev\tools\integrate.ps1          (check mode: patched COPIES in swim_dev\out\icheck)
#   cmake -S rebuild64\swim_dev -B rebuild64\swim_dev\out -G "Visual Studio 17 2022" -A x64
#   cmake --build rebuild64\swim_dev\out --config Release
# Reads rebuild64\native, native\middleware, visual_dev\src and out\generated (read-only); never writes there.
# The layer needs the Simulation hooks, so it compiles against the PATCHED physics_sim.hpp copy in
# out\icheck\native (searched first). Flags match rebuild64\CMakeLists.txt. Nothing here is executed.
cmake_minimum_required(VERSION 3.24)
project(DarkfallInfinite64Swim LANGUAGES CXX)
if(NOT WIN32 OR NOT CMAKE_SIZEOF_VOID_P EQUAL 8)
  message(FATAL_ERROR "This port requires a Windows x64 toolchain")
endif()
set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_MSVC_RUNTIME_LIBRARY "MultiThreaded$<$<CONFIG:Debug>:Debug>")
# rebuild64 folder for native/df64_paths.hpp (data, reports and out paths are derived from it, never absolute).
get_filename_component(DF64_PORT_DIR "${CMAKE_CURRENT_SOURCE_DIR}/.." ABSOLUTE)
add_compile_definitions("DF64_PORT_DIR=\"${DF64_PORT_DIR}\"")
get_filename_component(DF64_PORT "${CMAKE_CURRENT_SOURCE_DIR}/.." ABSOLUTE)
set(JDK "${DF64_PORT}/toolchain/jdk8")
set(DF64_GENERATED "${DF64_PORT}/out/generated")
set(DF64_D3DX_INCLUDE "${DF64_PORT}/toolchain/d3dx-9.29.952.8/build/native/include")
set(DF64_ICHECK "${CMAKE_CURRENT_SOURCE_DIR}/out/icheck/native")
if(NOT EXISTS "${DF64_GENERATED}/proxy_structs.gen.hpp")
  message(FATAL_ERROR "Generated proxy layer missing: ${DF64_GENERATED} (produced by the main build)")
endif()
if(NOT EXISTS "${DF64_ICHECK}/physics_sim.hpp")
  message(FATAL_ERROR "Run swim_dev/tools/integrate.ps1 (check mode) first: it writes the patched copies to ${DF64_ICHECK}")
endif()
set(swim_includes "${DF64_ICHECK}/middleware" "${DF64_ICHECK}" src "${DF64_PORT}/native/middleware" "${DF64_PORT}/native" "${DF64_GENERATED}" "${JDK}/include" "${JDK}/include/win32")

# The layer itself (what INTEGRATION.md adds to SFMiddleWare64: physics_ext.cpp + every *_requests.cpp module).
file(GLOB swim_sources CONFIGURE_DEPENDS src/physics_ext.cpp src/*_requests.cpp)
add_library(dfswim STATIC ${swim_sources})
target_include_directories(dfswim PRIVATE ${swim_includes})
set(swim_targets dfswim)

# Integration check (compile only): the patched mw_physics.cpp copy (includes the patched physics_sim.hpp and
# physics_ext.hpp) plus a TU that instantiates every swim_physics.hpp function against the patched Simulation.
set(icheck_sources "${DF64_ICHECK}/middleware/mw_physics.cpp" src/swim_header_check.cpp)
# Other middleware sources an edits_*.ps1 fragment patched (compiled only when the patched copy exists).
foreach(f mw_engine.cpp mw_combat.cpp)
  if(EXISTS "${DF64_ICHECK}/middleware/${f}")
    list(APPEND icheck_sources "${DF64_ICHECK}/middleware/${f}")
  endif()
endforeach()
add_library(dfswim_icheck OBJECT ${icheck_sources})
target_include_directories(dfswim_icheck PRIVATE ${swim_includes} "${DF64_PORT}/visual_dev/src" "${DF64_PORT}/ui_dev/src" "${DF64_PORT}/audio_dev/src" "${DF64_PORT}/particles_dev/src")
target_include_directories(dfswim_icheck SYSTEM PRIVATE "${DF64_D3DX_INCLUDE}")
target_compile_options(dfswim_icheck PRIVATE /bigobj)
list(APPEND swim_targets dfswim_icheck)

foreach(t ${swim_targets})
  target_compile_definitions(${t} PRIVATE UNICODE _UNICODE WIN32_LEAN_AND_MEAN NOMINMAX)
  target_compile_options(${t} PRIVATE /W4 /WX /permissive- /guard:cf)
endforeach()
