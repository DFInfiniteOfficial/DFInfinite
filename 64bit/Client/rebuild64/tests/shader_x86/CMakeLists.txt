cmake_minimum_required(VERSION 3.24)
project(DFShaderX86Oracle LANGUAGES CXX)
if(NOT WIN32 OR NOT CMAKE_SIZEOF_VOID_P EQUAL 4)
  message(FATAL_ERROR "This isolated comparison harness requires Win32")
endif()
set(CMAKE_CXX_STANDARD 17)
set(CMAKE_MSVC_RUNTIME_LIBRARY "MultiThreaded")
# rebuild64 folder for native/df64_paths.hpp (data, reports and out paths are derived from it, never absolute).
get_filename_component(DF64_PORT_DIR "${CMAKE_CURRENT_SOURCE_DIR}/../.." ABSOLUTE)
add_compile_definitions("DF64_PORT_DIR=\"${DF64_PORT_DIR}\"")
set(NATIVE "${CMAKE_CURRENT_SOURCE_DIR}/../../native")
add_executable(dfshader_x86_oracle
  "${NATIVE}/graphics_test.cpp" "${NATIVE}/graphics.cpp" "${NATIVE}/shader_validation.cpp"
  "${NATIVE}/d3d9_uploader.cpp" "${NATIVE}/render_upload_test.cpp"
  "${NATIVE}/d3d9_shaders.cpp" "${NATIVE}/render_commands.cpp"
  "${NATIVE}/shader_sources.cpp"
  "${NATIVE}/legacy_effect.cpp" "${NATIVE}/original_effect_test.cpp"
  "${NATIVE}/shader_definitions.cpp"
  "${NATIVE}/original_mesh_test.cpp" "${NATIVE}/material_resolution.cpp" "${NATIVE}/world_bindings.cpp"
  "${NATIVE}/terrain.cpp" "${NATIVE}/terrain_materials.cpp"
  "${NATIVE}/world_terrain_scene.cpp" "${NATIVE}/level.cpp"
  "${NATIVE}/region_objects.cpp" "${NATIVE}/../dx11_dev/src/bmp_texture.cpp" "${NATIVE}/actor_scene.cpp" "${NATIVE}/actor_world.cpp" "${NATIVE}/animation.cpp" "${NATIVE}/animation_sample.cpp"
  "${NATIVE}/world_transform_test.cpp" "${NATIVE}/actor_reference_test.cpp"
  "${NATIVE}/draw_test.cpp" "${NATIVE}/render_scene_test.cpp"
  "${NATIVE}/asset_io.cpp" "${NATIVE}/resource_catalog.cpp"
  "${NATIVE}/static_mesh.cpp" "${NATIVE}/texture.cpp" "${NATIVE}/render_assets.cpp" "${NATIVE}/collision.cpp")
target_compile_definitions(dfshader_x86_oracle PRIVATE UNICODE _UNICODE WIN32_LEAN_AND_MEAN NOMINMAX)
target_compile_options(dfshader_x86_oracle PRIVATE /W4 /WX /permissive- /guard:cf)
target_link_options(dfshader_x86_oracle PRIVATE /DYNAMICBASE /NXCOMPAT /guard:cf)
target_link_libraries(dfshader_x86_oracle PRIVATE d3d9 user32 bcrypt)
target_include_directories(dfshader_x86_oracle SYSTEM PRIVATE "${CMAKE_CURRENT_SOURCE_DIR}/../../toolchain/d3dx-9.29.952.8/build/native/include")
# bmp_texture.cpp (MOD_MATERIALS BMP decoder used by region_objects.cpp) includes native headers by name.
set_source_files_properties("${NATIVE}/../dx11_dev/src/bmp_texture.cpp" PROPERTIES INCLUDE_DIRECTORIES "${NATIVE}")
