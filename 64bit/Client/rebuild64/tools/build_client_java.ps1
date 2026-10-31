# ONE CLIENT, ONE SET OF JAVA FILES (2026-10-31). Builds every Java class of the 64-bit client's New UI / admin tools / fixes
# from the ONE source tree 64bit\Client\Source\override_ui\src into the ONE output folder
#   rebuild64\out\java_client        (the only UI class folder on the launcher / package classpath, ahead of test1048.jar)
# The admin window and the other staff tools are normal members of the set; they open only for staff accounts (the access
# level the server sends: DfAdminHook.staff / DfAdminEnv.allowed) and the server re-checks every command.
#   pwsh -File 64bit\Client\rebuild64\tools\build_client_java.ps1 [-Test]        (also run by rebuild64\build.ps1)
# Steps (the 32-bit build_ui.sh recipe, self-contained in the 64-bit tree):
#   1. javac (Java 6 target, the compile-only desynthesized jar tools\compile_jar\test1048_compile.jar) of every .java in src
#   2. OverrideFinish (tools\perfile): every overridden GAME class (not Df* / dfadmin.*) is made binary compatible with
#      Build\All\test1048.jar (its synthetic members copied in) or the build fails
#   3. the binary class patches without source (tools\classpatch): gty (arena rules hook), djw (spell cast time), kcf (spell release)
#   4. install into out\java_client without a moment of missing classes (temp file + rename per class; a running client loads
#      classes lazily), then remove classes no longer built; write out\java_client\java_client.sha256 (the publish check)
# Replaced, and moved into rebuild64\_archive_old_java_sets_20261031 by tools\archive_old_java_sets.ps1 (README there):
# out\java_compat_ui (gze, em, DfChatOnScreen), out\admin_tools*, out\skillext_jump*, out\ocean1, the java_ui_patches\* copies
# (admin_tools1, em, mirror_life: merged into Source\override_ui\src) and the class files built into Source\override_ui itself.
param([switch]$Test)
$ErrorActionPreference = 'Stop'
. "$(& { $d = $PSScriptRoot; while ($d -and -not (Test-Path "$d\dfi_paths.ps1")) { $d = Split-Path $d }; $d })\dfi_paths.ps1"
$port = [IO.Path]::GetFullPath($PSScriptRoot + '\..')
if ($port -ne $DfiRebuild64) { throw "This build is restricted to the isolated workspace ($DfiRebuild64)." }
$root = Split-Path $port -Parent
$jdk = Join-Path $port 'toolchain\jdk8'
$tmp = Join-Path $port 'tmp'
$reports = Join-Path $port 'reports'
$src = Join-Path $root 'Source\override_ui\src'
$jar = Join-Path $root 'Build\All\test1048.jar'
$cjar = Join-Path $port 'tools\compile_jar\test1048_compile.jar'
$perfile = Join-Path $port 'tools\perfile'
$dest = Join-Path $port 'out\java_client'
$stage = Join-Path $tmp 'java_client_stage'
New-Item -ItemType Directory -Force -Path $tmp, $reports | Out-Null
$env:TEMP = $tmp; $env:TMP = $tmp
$env:JAVA_TOOL_OPTIONS = $null; $env:_JAVA_OPTIONS = $null; $env:JDK_JAVA_OPTIONS = $null
foreach ($p in @($src, $jar, $cjar, "$root\jre\lib\rt.jar", "$jdk\bin\javac.exe")) { if (-not (Test-Path -LiteralPath $p)) { throw "missing $p" } }
$libs = (@('commons-collections-3.1', 'xercesImpl', 'xmlParserAPIs', 'resin', 'javax.servlet', 'jgraph-2.0-java1.4', 'swing-layout-1.0.4') | ForEach-Object { "$root\Build\All\Bin\$_.jar" }) -join ';'
foreach ($d in @($stage, "$stage.empty", "$stage.patch")) { if (Test-Path -LiteralPath $d) { Remove-Item -Recurse -Force -LiteralPath $d }; New-Item -ItemType Directory -Force -Path $d | Out-Null }

# 1. compile the one tree
$files = @(Get-ChildItem -LiteralPath $src -Recurse -Filter '*.java' -File | Sort-Object FullName | ForEach-Object { $_.FullName })
$argFile = Join-Path $tmp 'java_client_sources.txt'
[IO.File]::WriteAllLines($argFile, ($files | ForEach-Object { '"' + $_.Replace('\', '/') + '"' }))
Write-Output "javac $($files.Count) files -> $stage"
$eap = $ErrorActionPreference; $ErrorActionPreference = 'Continue'   # javac prints unchecked notes on stderr
& "$jdk\bin\javac.exe" '-J-XX:-UsePerfData' "-J-Djava.io.tmpdir=$tmp" -nowarn -Xlint:none -source 1.6 -target 1.6 -encoding UTF-8 -Xmaxerrs 10000 -implicit:none -proc:none `
    -bootclasspath "$root\jre\lib\rt.jar;$root\jre\lib\jsse.jar" -cp "$cjar;$libs" -sourcepath "$stage.empty" -d $stage "@$argFile" 2>&1 | Where-Object { $_ -notmatch '^Note: ' } | ForEach-Object { "$_" }
$rc = $LASTEXITCODE; $ErrorActionPreference = $eap
if ($rc -ne 0) { throw 'client Java compilation failed (nothing installed)' }

# 2. binary compatibility of the overridden game classes
if (-not (Test-Path -LiteralPath "$perfile\OverrideFinish.class")) {
    & "$jdk\bin\javac.exe" '-J-XX:-UsePerfData' -nowarn '-XDignore.symbol.file' -d $perfile "$perfile\OverrideFinish.java"
    if ($LASTEXITCODE -ne 0) { throw 'OverrideFinish compile failed' }
}
$game = @($files | ForEach-Object { $_.Substring($src.Length + 1).Replace('\', '.') -replace '\.java$', '' } | Where-Object { $_ -notmatch '^(Df|dfadmin\.|dfui\.)' })
& "$jdk\bin\java.exe" -XX:-UsePerfData -cp $perfile OverrideFinish $jar $stage "$reports\java_client_override_finish.tsv" @game
if ($LASTEXITCODE -ne 0) { throw "binary check of the game classes failed (see $reports\java_client_override_finish.tsv); nothing installed" }

# 3. binary patches of jar classes that have no source here
$cp = Join-Path $port 'tools\classpatch'
& "$jdk\bin\javac.exe" '-J-XX:-UsePerfData' -nowarn '-XDignore.symbol.file' -d "$stage.patch" "$cp\PatchArena.java" "$cp\PatchDjwCastTime.java" "$cp\PatchKcfRelease.java"
if ($LASTEXITCODE -ne 0) { throw 'class patcher compile failed' }
& "$jdk\bin\java.exe" -XX:-UsePerfData -cp "$stage.patch" PatchArena client $jar $stage DfUiArenaRules
if ($LASTEXITCODE -ne 0) { throw 'gty patch failed' }
& "$jdk\bin\java.exe" -XX:-UsePerfData -cp "$stage.patch" PatchDjwCastTime $jar $stage DfUiCombatTuning
if ($LASTEXITCODE -ne 0) { throw 'djw patch failed' }
& "$jdk\bin\java.exe" -XX:-UsePerfData -cp "$stage.patch" PatchKcfRelease $jar $stage
if ($LASTEXITCODE -ne 0) { throw 'kcf patch failed' }
foreach ($c in @('gty', 'djw', 'kcf', 'fr', 'gze', 'em', 'dkh', 'DfAdminWindow')) { if (-not (Test-Path -LiteralPath "$stage\$c.class")) { throw "build FAILED: $c.class missing" } }

# 4. install (temp + rename per class, then the stale ones), and the content list the publisher checks
New-Item -ItemType Directory -Force -Path $dest | Out-Null
$built = @{}
$stageFiles = @(Get-ChildItem -LiteralPath $stage -Recurse -File -Filter '*.class')
foreach ($f in $stageFiles) {
    $rel = $f.FullName.Substring($stage.Length + 1)
    $built[$rel.ToLowerInvariant()] = $true
    $to = Join-Path $dest $rel
    New-Item -ItemType Directory -Force -Path (Split-Path $to) | Out-Null
    if ((Test-Path -LiteralPath $to) -and ((Get-FileHash -LiteralPath $to -Algorithm SHA256).Hash -eq (Get-FileHash -LiteralPath $f.FullName -Algorithm SHA256).Hash)) { continue }
    $new = "$to.new$PID"
    Copy-Item -LiteralPath $f.FullName -Destination $new -Force
    Move-Item -LiteralPath $new -Destination $to -Force
}
foreach ($old in @(Get-ChildItem -LiteralPath $dest -Recurse -File)) {
    $rel = $old.FullName.Substring($dest.Length + 1)
    if ($rel -eq 'java_client.sha256') { continue }
    if (-not $built.ContainsKey($rel.ToLowerInvariant())) { Remove-Item -LiteralPath $old.FullName -Force }
}
Get-ChildItem -LiteralPath $dest -Recurse -Directory | Sort-Object { $_.FullName.Length } -Descending | Where-Object { -not (Get-ChildItem -LiteralPath $_.FullName -Force) } | Remove-Item -Force
$lines = foreach ($f in @(Get-ChildItem -LiteralPath $dest -Recurse -File | Where-Object { $_.Name -ne 'java_client.sha256' } | Sort-Object { $_.FullName.Substring($dest.Length + 1).Replace('\', '/') } -Culture ([Globalization.CultureInfo]::InvariantCulture))) {
    '{0}  {1}' -f (Get-FileHash -LiteralPath $f.FullName -Algorithm SHA256).Hash.ToLowerInvariant(), $f.FullName.Substring($dest.Length + 1).Replace('\', '/')
}
[IO.File]::WriteAllLines("$dest\java_client.sha256.new$PID", [string[]]$lines)
Move-Item -LiteralPath "$dest\java_client.sha256.new$PID" -Destination "$dest\java_client.sha256" -Force
Write-Output "installed $($stageFiles.Count) classes into $dest ($($files.Count) sources, $($game.Count) game classes binary-checked)"

if ($Test) {
    # every class exactly once on the launcher classpath (tools\launch_client64.ps1 -ClassPathOnly -OverrideUi; the jar may be overridden)
    $testOut = Join-Path $port 'out\java'
    New-Item -ItemType Directory -Force -Path $testOut | Out-Null
    & "$jdk\bin\javac.exe" '-J-XX:-UsePerfData' "-J-Djava.io.tmpdir=$tmp" -source 8 -target 8 -d $testOut "$port\tests\ClassPathDuplicateTest.java"
    if ($LASTEXITCODE -ne 0) { throw 'classpath duplicate test compile failed' }
    $launcherCp = (& "$port\tools\launch_client64.ps1" -ClassPathOnly -OverrideUi | Select-Object -Last 1)
    & "$jdk\bin\java.exe" -XX:-UsePerfData -cp $testOut ClassPathDuplicateTest $launcherCp 2>&1 | Tee-Object "$reports\classpath_duplicate_test.log"
    if ($LASTEXITCODE -ne 0) { throw 'a class exists in two classpath folders' }
    # the mirror life bridge (fr + DfMirrorLife, formerly java_ui_patches\mirror_life) cold-loads and verifies from the one set
    & "$jdk\bin\javac.exe" '-J-XX:-UsePerfData' "-J-Djava.io.tmpdir=$tmp" -source 8 -target 8 -cp $jar -d $testOut "$port\tests\MirrorLifeClassTest.java"
    if ($LASTEXITCODE -ne 0) { throw 'mirror life class test compile failed' }
    $env:DF64_UNITY_MIRROR = $null
    & "$jdk\bin\java.exe" -XX:-UsePerfData "-Djava.io.tmpdir=$tmp" -Xverify:all -cp "$testOut;$dest;$port\out\java_compat;$jar" MirrorLifeClassTest java_client 2>&1 | Tee-Object "$reports\mirror_life_class_test.log"
    if ($LASTEXITCODE -ne 0) { throw 'mirror life class test failed' }
    # the music switch (DfMusic): music level = Options music volume x on / off, live preview, /music on|off on the client
    & "$jdk\bin\javac.exe" '-J-XX:-UsePerfData' "-J-Djava.io.tmpdir=$tmp" -source 8 -target 8 -nowarn -cp "$dest;$jar" -d $testOut "$port\tests\MusicVolumeTest.java"
    if ($LASTEXITCODE -ne 0) { throw 'music volume test compile failed' }
    & "$jdk\bin\java.exe" -XX:-UsePerfData "-Djava.io.tmpdir=$tmp" -Xverify:all -cp "$testOut;$dest;$port\out\java_compat;$jar;$libs" MusicVolumeTest 2>&1 | Tee-Object "$reports\music_volume_test.log"
    if ($LASTEXITCODE -ne 0) { throw 'music volume test failed' }
}
