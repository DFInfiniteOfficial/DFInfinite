# Build and (optionally) run the Darkfall 1.0 server host.
#   .\build.ps1            -> compile src into classes (this folder, 32bit\Server\dfhost)
#   .\build.ps1 -Run       -> compile, then boot headless (mode 9, node 300) for -MaxTicks ticks
param(
    [switch] $Run,
    [switch] $NoBuild,
    [int]    $Mode = 9,
    [int]    $NodeId = 300,
    [int]    $ServerNodeId = 300,
    [string] $JavaConfig = "configuration_server_local.xml",
    [int]    $MaxTicks = 600,
    [string] $ListenPort = "",    # one port or a comma list, e.g. "31102,31103" (one inbound node link per port)
    [string] $Peers = "",
    [string] $LogName = "dfhost_1.log",
    [string] $RequestHandler = "dfhost.services.NativeServices",   # "" to run without native service emulation
    [string[]] $JavaProps = @(),      # extra -D options, e.g. -JavaProps "dfhost.gameLogicNodes=300,102"
    [string] $Jdk = "",               # JDK 8 home; default DFI_JDK8 from dfi.local.env, else auto-detected (dfi_paths.ps1)
    # [audit3 W2-D 2026-10-28] -FullTree: compile the WHOLE src tree (as deployment_backups\deploy_audit3_r1\make_package.sh does)
    # into <FullTreeOut>\main and the arena overrides (arena\src, *.java.arena) into <FullTreeOut>\arena, then write
    # <FullTreeOut>\classes.md5 (main/<path>, arena/<path>). Never touches .\classes. Same JDK / flags / class path as the
    # deploy packages, so an unchanged source compiles to the bytes the VPS runs.
    [switch] $FullTree,
    [string] $FullTreeOut = ""
)
$ErrorActionPreference = "Stop"
. "$(& { $d = $PSScriptRoot; while ($d -and -not (Test-Path "$d\dfi_paths.ps1")) { $d = Split-Path $d }; $d })\dfi_paths.ps1"
$game = $DfiGame32   # game install root: jre, Build, data
if (-not $Jdk) { $Jdk = Get-DfiJdk8 }
if (-not $Jdk -or -not (Test-Path "$Jdk\bin\javac.exe")) { throw "no JDK 8 found: set DFI_JDK8 in $DfiRoot\dfi.local.env (see dfi.local.env.example) or pass -Jdk" }
if ($FullTree) {
    $here = $DfiDfhost
    $out = if ($FullTreeOut) { [IO.Path]::GetFullPath($FullTreeOut) } else { "$here\build_full" }
    if ($out -eq "$here\classes" -or $out -eq "$here\classes_arena") { throw "-FullTreeOut must not be the live classes folder" }
    if (Test-Path $out) { Remove-Item -Recurse -Force $out }
    New-Item -ItemType Directory -Force -Path "$out\main", "$out\arena", "$out\src_arena" | Out-Null
    $boot = "$game\jre\lib\rt.jar;$game\jre\lib\jsse.jar"; $jarF = "$game\Build\All\test1048.jar"
    $all = @(Get-ChildItem "$here\src" -Recurse -Filter *.java | ForEach-Object { $_.FullName.Substring("$here\src\".Length).Replace('\', '/') } | Sort-Object)
    Set-Content -LiteralPath "$out\sources.txt" -Value $all -Encoding ASCII
    Push-Location "$here\src"
    try { & "$Jdk\bin\javac.exe" -nowarn -source 1.6 -target 1.6 -encoding UTF-8 -bootclasspath $boot -cp "$here\classes;$jarF" -d "$out\main" "@$out\sources.txt" 2>&1 |
            Where-Object { "$_" -notmatch '^warning: \[options\]|^Note:|^\d+ warnings?$' } | ForEach-Object { Write-Host $_ } } finally { Pop-Location }
    if (-not (Test-Path "$out\main\dfhost\frontend\FrontendHost.class")) { throw "full-tree javac failed" }
    Get-ChildItem "$here\arena\src" -Filter *.java | Where-Object { $_.Name -ne "PatchArena.java" } | Copy-Item -Destination "$out\src_arena"
    Copy-Item "$here\arena\src\DfChatCommands.java.arena" "$out\src_arena\DfChatCommands.java"; Copy-Item "$here\arena\src\dgy.java.arena" "$out\src_arena\dgy.java"
    $arenaSrc = @(Get-ChildItem "$out\src_arena" -Filter *.java | ForEach-Object { $_.FullName })
    & "$Jdk\bin\javac.exe" -nowarn -source 1.6 -target 1.6 -encoding UTF-8 -bootclasspath $boot -cp "$out\main;$here\classes;$jarF" -sourcepath "$here\src" `
        -implicit:none -d "$out\arena" @arenaSrc 2>&1 | Where-Object { "$_" -notmatch '^warning: \[options\]|^Note:|^\d+ warnings?$' } | ForEach-Object { Write-Host $_ }
    if (-not (Test-Path "$out\arena\DfChatCommands.class")) { throw "arena javac failed" }
    $md5 = foreach ($t in @("main", "arena")) { Get-ChildItem "$out\$t" -Recurse -File | Sort-Object FullName | ForEach-Object {
        "{0}  {1}/{2}" -f (Get-FileHash -Algorithm MD5 -LiteralPath $_.FullName).Hash.ToLowerInvariant(), $t, $_.FullName.Substring("$out\$t\".Length).Replace('\', '/') } }
    Set-Content -LiteralPath "$out\classes.md5" -Value $md5 -Encoding ASCII
    Write-Host ("full tree: {0} sources -> {1} main + {2} arena classes in {3} (classes.md5)" -f $all.Count,
        @(Get-ChildItem "$out\main" -Recurse -File).Count, @(Get-ChildItem "$out\arena" -Recurse -File).Count, $out)
    return
}
$here = $DfiDfhost
$classes = "$here\classes"
$jar = "$game\Build\All\test1048.jar"
$bin = "$game\Build\All\Bin"
# Runtime class path mirrors the real inner JVM (-Djava.class.path=<game root> + the game classes):
# the jar bundles its own copies of XStream/commons-collections, and the game asserts that the XML
# parser is the JDK's built-in one, so no extra Bin jars here.
$cp = @($classes, $jar) -join ";"

New-Item -ItemType Directory -Force -Path $classes | Out-Null
# host core only: dfhost\*.java (not the net/ and proxy/ sub-packages, which have their own build steps
# while they are being written) plus the generated replacements for the native-declaring classes
$sources = @(Get-ChildItem "$here\src\dfhost" -Filter *.java | ForEach-Object { $_.FullName }) +
           @(Get-ChildItem "$here\src\dfhost\proxy" -Filter *.java | ForEach-Object { $_.FullName }) +
           @(Get-ChildItem "$here\src\dfhost\cluster" -Filter *.java | ForEach-Object { $_.FullName }) +
           @(Get-ChildItem "$here\src\spenefett" -Recurse -Filter *.java | ForEach-Object { $_.FullName }) +
           @(Get-ChildItem "$here\src" -Filter *.java | ForEach-Object { $_.FullName })
if (-not $NoBuild) {
    Write-Host "compiling $($sources.Count) sources -> $classes"
    & "$Jdk\bin\javac.exe" -nowarn -source 1.6 -target 1.6 -encoding UTF-8 -bootclasspath "$game\jre\lib\rt.jar" -cp "$jar" -d $classes @sources
    if ($LASTEXITCODE -ne 0) { throw "javac failed" }
    Write-Host "build ok"
}

if ($Run) {
    Push-Location "$game\data\dev"
    try {
        $log = "$game\data\$LogName"
        if (Test-Path $log) { Remove-Item $log }
        Write-Host "running dfhost mode=$Mode node=$NodeId config=$JavaConfig maxTicks=$MaxTicks listen=$ListenPort peers=$Peers (log: $log)"
        $extra = @()
        if ($ListenPort -ne "" -and $ListenPort -ne "0") { $extra += "-Ddfhost.listenPort=$ListenPort" }
        if ($Peers -ne "")     { $extra += "-Ddfhost.peers=$Peers" }
        if ($RequestHandler -ne "") { $extra += "-Ddfhost.requestHandler=$RequestHandler" }
        foreach ($p in $JavaProps) { if ($p -ne "") { $extra += "-D$p" } }
        # no -ea: the real launch never enables assertions and several startup paths assert on standalone-only state
        & "$Jdk\bin\java.exe" -Xmx2048m "-Ddfhost.mode=$Mode" "-Ddfhost.nodeId=$NodeId" "-Ddfhost.serverNodeId=$ServerNodeId" `
            "-Ddfhost.javaConfig=$JavaConfig" "-Ddfhost.maxTicks=$MaxTicks" "-Ddfhost.log=$log" @extra -cp $cp dfhost.Main
        Write-Host "dfhost exit code $LASTEXITCODE"
    } finally { Pop-Location }
}
