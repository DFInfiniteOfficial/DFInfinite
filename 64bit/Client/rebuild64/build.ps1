param([switch]$Test,[switch]$GraphicsTest)
$ErrorActionPreference = 'Stop'
. "$(& { $d = $PSScriptRoot; while ($d -and -not (Test-Path "$d\dfi_paths.ps1")) { $d = Split-Path $d }; $d })\dfi_paths.ps1"
$port = [IO.Path]::GetFullPath($PSScriptRoot)
if ($port -ne $DfiRebuild64) { throw "This build is restricted to the isolated workspace ($DfiRebuild64)." }
$root = Split-Path $port -Parent
# CMake bundled with Visual Studio 2022 (Build Tools): DFI_VS_ROOT in dfi.local.env, else vswhere (dfi_paths.ps1)
$vs = Get-DfiVsRoot
if (-not $vs) { throw "Visual Studio 2022 (Build Tools) with the C++ x64 tools not found: set DFI_VS_ROOT in $DfiRoot\dfi.local.env (see dfi.local.env.example)" }
$cmake = Join-Path $vs 'Common7\IDE\CommonExtensions\Microsoft\CMake\CMake\bin\cmake.exe'
# The main build's compile-only jar and OverrideFinish checker (read only; the 64-bit client carries no Source\tools copy).
$mainTools = Join-Path $port 'tools'   # compile_jar, perfile: the 64-bit copies (no path into 32bit)
$jdk = Join-Path $port 'toolchain\jdk8'
$out = Join-Path $port 'out'
$reports = Join-Path $port 'reports'
$tmp = Join-Path $port 'tmp'
New-Item -ItemType Directory -Force -Path $out,$reports,$tmp,"$out\java" | Out-Null
$env:TEMP = $tmp
$env:TMP = $tmp
$env:JAVA_TOOL_OPTIONS = $null
$env:_JAVA_OPTIONS = $null
$env:JDK_JAVA_OPTIONS = $null
$env:SFBASE = $root
Push-Location $port
try {
    python -I "$port\tools\prepare_archive_index.py"
    if ($LASTEXITCODE -ne 0) { throw 'Archive index preparation failed' }
    python -I "$port\tools\compile_world_bindings.py"
    if ($LASTEXITCODE -ne 0) { throw 'World bindings preparation failed' }
    python -I "$port\tools\compile_shader_definitions.py"
    if ($LASTEXITCODE -ne 0) { throw 'Shader definition preparation failed' }
    python -I "$port\tools\compile_actor_definitions.py"
    if ($LASTEXITCODE -ne 0) { throw 'Actor definition preparation failed' }
    python -I "$port\tools\compile_actor_collision.py"
    if ($LASTEXITCODE -ne 0) { throw 'Actor collision preparation failed' }
    python -I "$port\tools\compile_world_collision.py"
    if ($LASTEXITCODE -ne 0) { throw 'World collision preparation failed' }
    python -I "$port\tools\compile_animation_templates.py"
    if ($LASTEXITCODE -ne 0) { throw 'Animation template preparation failed' }
    python -I "$port\tools\compile_terrain_materials.py"
    if ($LASTEXITCODE -ne 0) { throw 'Terrain material preparation failed' }
    python -I "$port\tools\compile_object_bounds.py"
    if ($LASTEXITCODE -ne 0) { throw 'Object bounds preparation failed' }
    python -I "$port\tools\compile_scene_environment.py"
    if ($LASTEXITCODE -ne 0) { throw 'Scene environment preparation failed' }
    python -I "$port\tools\compile_environment_data.py"
    if ($LASTEXITCODE -ne 0) { throw 'Environment data preparation failed' }
    python -I "$port\tools\compile_proxy_table.py"
    if ($LASTEXITCODE -ne 0) { throw 'Proxy table generation failed' }
    # A build tree configured in another folder (copied or moved workspace) cannot be reused: CMake refuses it.
    $cache = "$out\native\CMakeCache.txt"
    if ((Test-Path -LiteralPath $cache) -and -not (Select-String -LiteralPath $cache -SimpleMatch "CMAKE_HOME_DIRECTORY:INTERNAL=$($port.Replace('\','/'))" -Quiet)) {
        throw "$out\native was configured for another folder; delete $out\native (or only its CMakeCache.txt and CMakeFiles) and rebuild" }
    & $cmake -S $port -B "$out\native" -G 'Visual Studio 17 2022' -A x64 2>&1 | Tee-Object "$reports\configure.log"
    if ($LASTEXITCODE -ne 0) { throw 'CMake configuration failed' }
    & $cmake --build "$out\native" --config Release --parallel 4 2>&1 | Tee-Object "$reports\build.log"
    if ($LASTEXITCODE -ne 0) { throw 'Native build failed' }
    & "$jdk\bin\javac.exe" '-J-XX:-UsePerfData' "-J-Djava.io.tmpdir=$tmp" -encoding UTF-8 -source 8 -target 8 -cp "$root\Build\All\test1048.jar" -d "$out\java" "$port\tests\df64\NativeBoundaryTest.java" "$port\tests\df64\ResourceBoundaryTest.java"
    if ($LASTEXITCODE -ne 0) { throw 'Original-JAR integration test compile failed' }
    New-Item -ItemType Directory -Force -Path "$out\java_launcher" | Out-Null
    & "$jdk\bin\javac.exe" '-J-XX:-UsePerfData' "-J-Djava.io.tmpdir=$tmp" -encoding UTF-8 -source 8 -target 8 -d "$out\java_launcher" "$port\tools\java\df64\VendorCompatMain.java"
    if ($LASTEXITCODE -ne 0) { throw 'Launcher vendor shim compile failed' }
    python -I "$port\tools\prepare_java_compat.py"
    if ($LASTEXITCODE -ne 0) { throw 'Original module shutdown patch preparation failed' }
    & "$jdk\bin\javac.exe" '-J-XX:-UsePerfData' "-J-Djava.io.tmpdir=$tmp" -encoding UTF-8 -source 8 -target 8 -d "$out\java_compat" "$port\tools\java\df64\ModuleShutdownSnapshot.java"
    if ($LASTEXITCODE -ne 0) { throw 'Module shutdown helper compile failed' }
    # A gze in java_compat (always on the launcher classpath) would shadow the client set's gze.
    Get-ChildItem -LiteralPath "$out\java_compat" -Filter 'gze*.class' -ErrorAction SilentlyContinue | Remove-Item -Force
    # ONE client, one set of Java files (2026-10-31): every UI / admin / fix class (gze release router, em combat text,
    # fr mirror life, the admin window for staff, ...) from Source\override_ui\src into out\java_client. It replaces
    # the old java_compat_ui (gze, em, DfChatOnScreen), the per-feature admin_tools* / skillext_jump* / ocean1 sets and the
    # class files built into Source\override_ui (all archived: _archive_old_java_sets_20261031). -Test also checks that every
    # class is in one classpath folder only and that the mirror life bridge verifies.
    & "$port\tools\build_client_java.ps1" -Test:$Test
    if (-not $?) { throw 'Client Java set build failed' }
    & "$jdk\bin\javac.exe" '-J-XX:-UsePerfData' "-J-Djava.io.tmpdir=$tmp" -encoding UTF-8 -source 8 -target 8 -cp "$root\Build\All\test1048.jar" -d "$out\java" "$port\tests\ModuleShutdownTest.java"
    if ($LASTEXITCODE -ne 0) { throw 'Original module shutdown test compile failed' }
    if ($Test) {
        & "$jdk\bin\javac.exe" '-J-XX:-UsePerfData' "-J-Djava.io.tmpdir=$tmp" -source 8 -target 8 -d "$out\java" "$port\tests\ReleaseRouterClassTest.java"
        if ($LASTEXITCODE -ne 0) { throw 'Release router cold class test compile failed' }
        & "$jdk\bin\java.exe" -XX:-UsePerfData "-Djava.io.tmpdir=$tmp" -Xverify:all -cp "$out\java_client;$out\java_compat;$out\java;$root\Build\All\test1048.jar" ReleaseRouterClassTest "$out\java_client" 2>&1 | Tee-Object "$reports\release_router_class_test.log"
        if ($LASTEXITCODE -ne 0) { throw 'Release router cold class verification failed' }
        & "$jdk\bin\javac.exe" '-J-XX:-UsePerfData' "-J-Djava.io.tmpdir=$tmp" -source 8 -target 8 -cp "$out\java_client;$root\Build\All\test1048.jar" -d "$out\java" "$port\tests\CombatOnScreenTest.java"
        if ($LASTEXITCODE -ne 0) { throw 'Combat on-screen test compile failed' }
        & "$jdk\bin\java.exe" -XX:-UsePerfData "-Djava.io.tmpdir=$tmp" -Xverify:all -cp "$out\java_client;$out\java_compat;$out\java;$root\Build\All\test1048.jar" CombatOnScreenTest "$out\java_client" 2>&1 | Tee-Object "$reports\combat_onscreen_test.log"
        if ($LASTEXITCODE -ne 0) { throw 'Combat on-screen routing test failed' }
        # Launcher classpath class resolution (no game start): default mode must use the JAR's gze, -OverrideUi the fix.
        & "$jdk\bin\javac.exe" '-J-XX:-UsePerfData' "-J-Djava.io.tmpdir=$tmp" -source 8 -target 8 -d "$out\java" "$port\tests\LauncherClassPathTest.java"
        if ($LASTEXITCODE -ne 0) { throw 'Launcher classpath test compile failed' }
        $launcherCp = (& "$port\tools\launch_client64.ps1" -ClassPathOnly | Select-Object -Last 1)
        & "$jdk\bin\java.exe" -XX:-UsePerfData "-Djava.io.tmpdir=$tmp" -Xverify:all -cp "$launcherCp;$out\java" LauncherClassPathTest "gze=$root\Build\All\test1048.jar" "jtq=$out\java_compat" 2>&1 | Tee-Object "$reports\launcher_classpath_test.log"
        if ($LASTEXITCODE -ne 0) { throw 'Launcher classpath test (no -OverrideUi) failed' }
        $launcherCp = (& "$port\tools\launch_client64.ps1" -ClassPathOnly -OverrideUi | Select-Object -Last 1)
        & "$jdk\bin\java.exe" -XX:-UsePerfData "-Djava.io.tmpdir=$tmp" -Xverify:all -cp "$launcherCp;$out\java" LauncherClassPathTest "gze=$out\java_client" "em=$out\java_client" "fr=$out\java_client" "dkh=$out\java_client" "DfAdminWindow=$out\java_client" "jtq=$out\java_compat" 2>&1 | Tee-Object -Append "$reports\launcher_classpath_test.log"
        if ($LASTEXITCODE -ne 0) { throw 'Launcher classpath test (-OverrideUi) failed' }
        & "$jdk\bin\java.exe" -XX:-UsePerfData "-Djava.io.tmpdir=$tmp" -Xverify:all '-Ddf64.expectOriginalFailure=true' -cp "$out\java;$root\Build\All\test1048.jar" ModuleShutdownTest 2>&1 | Tee-Object "$reports\module_shutdown_original_control.log"
        if ($LASTEXITCODE -ne 0) { throw 'Original shutdown failure control failed' }
        & "$jdk\bin\java.exe" -XX:-UsePerfData "-Djava.io.tmpdir=$tmp" -Xverify:all -cp "$out\java_compat;$out\java;$root\Build\All\test1048.jar" ModuleShutdownTest 2>&1 | Tee-Object "$reports\module_shutdown_patched_test.log"
        if ($LASTEXITCODE -ne 0) { throw 'Patched original shutdown test failed' }
        & "$out\native\Release\dfrender_contract_test.exe" 2>&1 | Tee-Object "$reports\render_contract_test.log"
        if ($LASTEXITCODE -ne 0) { throw 'Renderer contract test failed' }
        & "$out\native\Release\dfgeometry_tests.exe" 2>&1 | Tee-Object "$reports\geometry_test.log"
        if ($LASTEXITCODE -ne 0) { throw 'Geometry-reader test failed' }
        & "$out\native\Release\dfassets64.exe" --self-test 2>&1 | Tee-Object "$reports\asset_test.log"
        if ($LASTEXITCODE -ne 0) { throw 'Asset-reader test failed' }
        & "$out\native\Release\dfclient64.exe" --self-test 2>&1 | Tee-Object "$reports\native_boundary_test.log"
        if ($LASTEXITCODE -ne 0) { throw 'Native boundary integration test failed' }
    }
    if ($GraphicsTest) {
        & "$out\native\Release\dfgraphics_test.exe" 2>&1 | Tee-Object "$reports\graphics_test.log"
        if ($LASTEXITCODE -ne 0) { throw 'Offscreen graphics test failed' }
    }
} finally { Pop-Location }
