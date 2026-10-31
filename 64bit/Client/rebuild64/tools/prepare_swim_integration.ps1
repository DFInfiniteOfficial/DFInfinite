# Main coordinator, CHECK COPIES ONLY. Never writes inside swim_dev/misc_dev/particles_dev.
# Reuses the reviewed isolated layer's exact edits, redirecting its output to reports.
# No -Apply switch: compile/review the copies before a separate main-only application.
param()
$ErrorActionPreference='Stop'
$port=[IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..'))
. "$(& { $d = $PSScriptRoot; while ($d -and -not (Test-Path "$d\dfi_paths.ps1")) { $d = Split-Path $d }; $d })\dfi_paths.ps1"
if($port -ne $DfiRebuild64){throw 'Unexpected isolated workspace'}
$env:TEMP=Join-Path $port 'tmp';$env:TMP=$env:TEMP
$own=Join-Path $port 'reports\overnight\swim_integration'
$copies=Join-Path $own 'icheck'
$tools=Join-Path $port 'swim_dev\tools'
$script=Get-Content -LiteralPath (Join-Path $tools 'integrate.ps1') -Raw
function Replace-One([string]$old,[string]$new){
    $i=$script:script.IndexOf($old,[StringComparison]::Ordinal)
    if($i -lt 0 -or $script:script.IndexOf($old,$i+$old.Length,[StringComparison]::Ordinal) -ge 0){throw "Adapter anchor missing or ambiguous: $old"}
    $script:script=$script:script.Substring(0,$i)+$new+$script:script.Substring($i+$old.Length)
}
Replace-One '$port = (Resolve-Path (Join-Path $PSScriptRoot ''..\..'')).Path' ('$port = '''+$port+'''')
Replace-One '$dest = if ($Apply) { $port } else { Join-Path $port ''swim_dev\out\icheck'' }' ('$dest = '''+$copies+'''')
$script=$script.Replace('$PSScriptRoot',("'"+$tools+"'"))
$inputs=@('CMakeLists.txt','native\physics_sim.hpp','native\middleware\mw_physics.cpp','native\middleware\mw_physics.hpp','native\middleware\mw_engine.cpp','native\middleware\mw_combat.cpp')
$inputs+=@(Get-ChildItem (Join-Path $port 'swim_dev\src'),$tools -File | ForEach-Object {$_.FullName.Substring($port.Length+1)})
$hashes=[ordered]@{}
foreach($file in $inputs){$hashes[$file]=(Get-FileHash -LiteralPath (Join-Path $port $file) -Algorithm SHA256).Hash.ToLowerInvariant()}
New-Item -ItemType Directory -Force $own,$copies,(Join-Path $own 'project')|Out-Null
# No arguments are forwarded: the isolated script's $Apply always stays false.
& ([scriptblock]::Create($script))
foreach($file in $inputs){if((Get-FileHash -LiteralPath (Join-Path $port $file) -Algorithm SHA256).Hash.ToLowerInvariant() -ne $hashes[$file]){throw "Input changed during check: $file"}}
$manifest=[ordered]@{mode='check';source_sha256=$hashes;patched_sha256=[ordered]@{}}
foreach($file in @('CMakeLists.txt','native\physics_sim.hpp','native\middleware\mw_physics.cpp','native\middleware\mw_physics.hpp','native\middleware\mw_engine.cpp','native\middleware\mw_combat.cpp')){
    $manifest.patched_sha256[$file]=(Get-FileHash -LiteralPath (Join-Path $copies $file) -Algorithm SHA256).Hash.ToLowerInvariant()
}
$manifest|ConvertTo-Json -Depth 5|Set-Content -LiteralPath (Join-Path $own 'manifest.json') -Encoding utf8
$cmake=@'
cmake_minimum_required(VERSION 3.24)
project(DF64SwimMainCheck LANGUAGES CXX)
if(NOT WIN32 OR NOT CMAKE_SIZEOF_VOID_P EQUAL 8)
 message(FATAL_ERROR "Windows x64 required")
endif()
set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_MSVC_RUNTIME_LIBRARY "MultiThreaded$<$<CONFIG:Debug>:Debug>")
get_filename_component(PORT "${CMAKE_CURRENT_SOURCE_DIR}/../../../.." ABSOLUTE)
add_compile_definitions("DF64_PORT_DIR=\"${PORT}\"")
set(COPIES "${CMAKE_CURRENT_SOURCE_DIR}/../icheck/native")
file(GLOB SOURCES CONFIGURE_DEPENDS "${PORT}/swim_dev/src/physics_ext.cpp" "${PORT}/swim_dev/src/*_requests.cpp")
add_library(dfswim_main_check STATIC ${SOURCES})
add_library(dfswim_middleware_check OBJECT "${COPIES}/middleware/mw_physics.cpp" "${COPIES}/middleware/mw_engine.cpp" "${COPIES}/middleware/mw_combat.cpp" "${PORT}/swim_dev/src/swim_header_check.cpp")
foreach(T dfswim_main_check dfswim_middleware_check)
 target_include_directories(${T} PRIVATE "${COPIES}/middleware" "${COPIES}" "${PORT}/swim_dev/src" "${PORT}/native/middleware" "${PORT}/native" "${PORT}/out/generated" "${PORT}/toolchain/jdk8/include" "${PORT}/toolchain/jdk8/include/win32" "${PORT}/visual_dev/src" "${PORT}/audio_dev/src" "${PORT}/ui_dev/src" "${PORT}/particles_dev/src" "${PORT}/misc_dev/src")
 target_include_directories(${T} SYSTEM PRIVATE "${PORT}/toolchain/d3dx-9.29.952.8/build/native/include")
 target_compile_definitions(${T} PRIVATE UNICODE _UNICODE WIN32_LEAN_AND_MEAN NOMINMAX)
 target_compile_options(${T} PRIVATE /W4 /WX /permissive- /guard:cf /bigobj)
endforeach()
'@
Set-Content -LiteralPath (Join-Path $own 'project\CMakeLists.txt') -Value $cmake -Encoding utf8
Write-Output "CHECK ONLY; no main sources or isolated layer files changed: $own"
