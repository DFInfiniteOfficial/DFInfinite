# Isolated build of the 2D UI layer (rebuild64\ui_dev). Configure/build ONLY into rebuild64\ui_dev\out:
#   cmake -S rebuild64\ui_dev -B rebuild64\ui_dev\out -G "Visual Studio 17 2022" -A x64
#   cmake --build rebuild64\ui_dev\out --config Release
# Reads rebuild64\native, rebuild64\native\middleware and the generated proxy headers in rebuild64\out\generated
# (read-only); never writes there. Flags match rebuild64\CMakeLists.txt.
cmake_minimum_required(VERSION 3.24)
project(DarkfallInfinite64Ui2D LANGUAGES CXX)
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
if(NOT EXISTS "${DF64_GENERATED}/proxy_structs.gen.hpp")
  message(FATAL_ERROR "Generated proxy layer missing: ${DF64_GENERATED} (produced by the main build)")
endif()

add_library(dfui2d STATIC src/ui2d_scene.cpp src/ui2d_system.cpp src/ui2d_d3d9.cpp)
target_include_directories(dfui2d PUBLIC src "${DF64_PORT}/native" "${DF64_PORT}/native/middleware" "${DF64_GENERATED}" "${JDK}/include" "${JDK}/include/win32")
target_include_directories(dfui2d SYSTEM PUBLIC "${DF64_D3DX_INCLUDE}")
# D3DX is loaded at run time (GetProcAddress), no d3dx9.lib.
target_link_libraries(dfui2d PUBLIC d3d9 user32 gdi32)

# Link check (never run): resolves every symbol dfui2d needs against the existing sources, compiled here into
# ui_dev\out from their read-only paths. Turn off with -DDF64_UI2D_LINK_CHECK=OFF if those sources are mid-edit.
option(DF64_UI2D_LINK_CHECK "Build the ui2d link-check executable" ON)
set(ui2d_targets dfui2d)
if(DF64_UI2D_LINK_CHECK)
  add_executable(dfui2d_linkcheck src/ui2d_linkcheck.cpp
    "${DF64_PORT}/native/middleware/mw_core.cpp" "${DF64_PORT}/native/middleware/proxy_runtime.cpp"
    "${DF64_GENERATED}/proxy_table.gen.cpp" "${DF64_GENERATED}/proxy_structs.gen.cpp"
    "${DF64_PORT}/native/texture.cpp" "${DF64_PORT}/native/graphics.cpp" "${DF64_PORT}/native/render_assets.cpp" "${DF64_PORT}/native/asset_io.cpp")
  target_link_libraries(dfui2d_linkcheck PRIVATE dfui2d bcrypt)
  target_compile_options(dfui2d_linkcheck PRIVATE /bigobj)
  list(APPEND ui2d_targets dfui2d_linkcheck)
endif()
# Integration check (compile only): the INTEGRATION.md edits applied by tools/integrate.ps1 to COPIES of the
# affected middleware sources in ui_dev\out\icheck. Copies are found first (same directory); everything else
# resolves to the unmodified rebuild64\native tree.
set(DF64_ICHECK "${CMAKE_CURRENT_SOURCE_DIR}/out/icheck/native/middleware")
if(EXISTS "${DF64_ICHECK}/mw_engine.cpp")
  add_library(dfui2d_icheck OBJECT "${DF64_ICHECK}/mw_world.cpp" "${DF64_ICHECK}/mw_engine.cpp" "${DF64_ICHECK}/mw_natives.cpp")
  target_include_directories(dfui2d_icheck PRIVATE "${DF64_ICHECK}" src "${DF64_PORT}/native/middleware" "${DF64_PORT}/native" "${DF64_GENERATED}" "${JDK}/include" "${JDK}/include/win32")
  target_include_directories(dfui2d_icheck SYSTEM PRIVATE "${DF64_D3DX_INCLUDE}")
  target_compile_options(dfui2d_icheck PRIVATE /bigobj)
  list(APPEND ui2d_targets dfui2d_icheck)
endif()
foreach(t ${ui2d_targets})
  target_compile_definitions(${t} PRIVATE UNICODE _UNICODE WIN32_LEAN_AND_MEAN NOMINMAX)
  target_compile_options(${t} PRIVATE /W4 /WX /permissive- /guard:cf)
endforeach()
if(DF64_UI2D_LINK_CHECK)
  target_link_options(dfui2d_linkcheck PRIVATE /DYNAMICBASE /HIGHENTROPYVA /NXCOMPAT /guard:cf)
endif()
