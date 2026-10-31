# Build the private x64 stack's server classes from its OWN source (64bit\Server\server\src).
# The 64-bit server no longer snapshots the 32-bit server: src\ was forked from it once (2026-10-29) and is edited here.
#
#   .\build.ps1             compile src\ + private_layer\binary\ -> build\classes (+ build\classes.md5); never touches classes\
#   .\build.ps1 -Out <dir>  [2026-10-30] compile into <dir>\classes instead of build\ (a deploy package's own build; not with -Install)
#   .\build.ps1 -Install    also install build\classes as classes\ (the old classes\ goes to backup\classes_<stamp>);
#                           stop the stack first (private_stack.ps1 stop) and quit the x64 client; then builds the
#                           static-world type table gen\static_world_types.csv when it is missing (tools\build_static_types.ps1)
#
# Same compiler and flags as before: the private JDK (64bit\Client\rebuild64\toolchain\jdk8, Temurin 8u472), -source/-target 1.6,
# the 64-bit client's jre as boot class path and its Build\All\test1048.jar. private_layer\binary\ holds the game classes that
# ship only as compiled / bytecode-patched files (no source); they are copied over the compiled tree.
param([switch] $Install, [string] $Out = "")
$ErrorActionPreference = "Stop"
. "$(& { $d = $PSScriptRoot; while ($d -and -not (Test-Path "$d\dfi_paths.ps1")) { $d = Split-Path $d }; $d })\dfi_paths.ps1"
$S = $PSScriptRoot
$O = if ($Out) { [IO.Path]::GetFullPath($Out) } else { Join-Path $S "build" }
if ($Out -and $Install) { throw "-Out and -Install do not go together (-Install installs build\classes)" }
$jdk = Join-Path $DfiRebuild64 "toolchain\jdk8\bin"
$boot = "$DfiClient64\jre\lib\rt.jar;$DfiClient64\jre\lib\jsse.jar"; $jar = "$DfiClient64\Build\All\test1048.jar"
foreach ($p in "$jdk\javac.exe", "$DfiClient64\jre\lib\rt.jar", $jar, "$S\src") { if (-not (Test-Path -LiteralPath $p)) { throw "missing: $p" } }
function Md5($f) { (Get-FileHash -Algorithm MD5 -LiteralPath $f).Hash.ToLowerInvariant() }

if (Test-Path $O) { Remove-Item -Recurse -Force $O }
New-Item -ItemType Directory -Force -Path "$O\classes" | Out-Null
$all = @(Get-ChildItem "$S\src" -Recurse -Filter *.java | ForEach-Object { $_.FullName.Substring("$S\src\".Length).Replace('\', '/') } | Sort-Object)
Set-Content -LiteralPath "$O\sources.txt" -Value $all -Encoding ASCII
Push-Location "$S\src"
try {
    $msgs = & "$jdk\javac.exe" -nowarn -source 1.6 -target 1.6 -encoding UTF-8 -bootclasspath $boot -cp "$S\private_layer\binary;$jar" -d "$O\classes" "@$O\sources.txt" 2>&1
    $rc = $LASTEXITCODE
} finally { Pop-Location }
$msgs | Where-Object { "$_" -notmatch '^warning: \[options\]|^Note:|^\d+ warnings?$' } | ForEach-Object { Write-Host $_ }
if ($rc -ne 0 -or -not (Test-Path "$O\classes\dfhost\frontend\FrontendHost.class")) { throw "javac failed (rc $rc)" }
Copy-Item -Recurse -Path "$S\private_layer\binary\*" -Destination "$O\classes" -Force
Push-Location "$O\classes"
try { Get-ChildItem -Recurse -File | Sort-Object FullName | ForEach-Object { "{0} *{1}" -f (Md5 $_.FullName), $_.FullName.Substring("$O\classes\".Length).Replace('\', '/') } |
        Set-Content -LiteralPath "$O\classes.md5" -Encoding ASCII } finally { Pop-Location }
$n = @(Get-ChildItem "$O\classes" -Recurse -File).Count
Write-Host ("server build: {0} sources -> {1} classes in {2}" -f $all.Count, $n, "$O\classes")
if (-not $Install) { return }

$busy = @(Get-CimInstance Win32_Process -Filter "name='java.exe'" | Where-Object {
    $c = $_.CommandLine; if (-not $c) { return $false }
    (($c -match '-Ddfhost\.df64private=1(\s|$)') -and (($c -notmatch '-Ddfhost\.df64instance=') -or ($c -match '-Ddfhost\.df64instance=live(\s|$)'))) -or
    (($c -match 'spenefett\.SFMainClient') -and ($c -like "*$DfiClient64*")) })
if ($busy.Count) { throw "stop the private stack (private_stack.ps1 stop) and quit the x64 client first" }
$bk = Join-Path $S ("backup\classes_" + (Get-Date -Format "yyyyMMdd_HHmmss"))
New-Item -ItemType Directory -Force -Path (Split-Path $bk) | Out-Null
if (Test-Path "$S\classes") { Move-Item "$S\classes" $bk }
Copy-Item -Recurse "$O\classes" "$S\classes"
Copy-Item "$O\classes.md5" "$S\installed.md5" -Force
Write-Host "installed $n classes into $S\classes (previous classes in $bk)"
& (Join-Path $S "tools\build_static_types.ps1")   # [2026-10-31] DfInteractGuard / StaticWorld type table, only when missing
