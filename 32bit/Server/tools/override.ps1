# Rebuild single game classes from the decompiled source (Research\Decompiles\java_*) under their ORIGINAL obfuscated
# names, into Source\override (32bit\Client\Source\override), so the server host (and, with the patched loader, the standalone client) runs them instead of
# the jar copy. Full description: Source\notes\java_override_pipeline.md.
#
#   .\override.ps1 -Classes euz                 # build Source\override\euz.class from Source\override\src\euz.java
#                                               # (first time: the source is copied there from the best tree)
#   .\override.ps1 -Classes euz,ewj -AutoFix    # apply the mechanical fixers when a source does not compile
#   .\override.ps1 -Classes spenefett.gamelogic.SFObjectLogicModuleManager
#   .\override.ps1 -Classes 'SFInventoryConstants$WeaponTypes'   # names with $ need single quotes
#   .\override.ps1 -Edit euz                    # only copy the source to Source\override\src for editing
#   .\override.ps1 -List                        # what is overridden right now
#   .\override.ps1 -Remove euz                  # delete the built class (and its inner classes); the source stays
#   .\override.ps1 -HostTest [-Ticks 300]       # boot one headless GameLogic host (mode 9, node 300, no ports)
#                                               # with Source\override first and show the OVERRIDE / error lines
#
# Steps per build: pick source -> javac (Java 6 target, compile-only desynthesized jar on the class path) ->
# OverrideFinish (copies synthetic bridges/accessors from the jar, refuses classes that lost a real member) ->
# install into Source\override. Nothing is installed when any step fails.
param(
    [string[]] $Classes = @(),
    [string[]] $Edit = @(),
    [string[]] $Remove = @(),
    [switch]   $AutoFix,
    [switch]   $List,
    [switch]   $HostTest,
    [int]      $Ticks = 300
)
$ErrorActionPreference = "Stop"
. "$(& { $d = $PSScriptRoot; while ($d -and -not (Test-Path "$d\dfi_paths.ps1")) { $d = Split-Path $d }; $d })\dfi_paths.ps1"
$root     = $DfiGame32                     # game install root: jre, Build, data
$srcRoot  = $DfiDecompiles                 # the decompiled trees java_merged, java_1048debug (old Source)
$ovr      = "$DfiClient32Src/override"
$ovrSrc   = "$ovr/src"
$tools    = $DfiServerTools32
$jdk      = Get-DfiJdk8
if (-not $jdk -or -not (Test-Path "$jdk\bin\javac.exe")) { throw "no JDK 8 found: set DFI_JDK8 in $DfiRoot\dfi.local.env (see dfi.local.env.example)" }
$jdk      = "$jdk/bin"
$jar      = "$root/Build/All/test1048.jar"
$cjar     = "$tools/compile_jar/test1048_compile.jar"
$rt       = "$root/jre/lib/rt.jar"
$bin      = "$root/Build/All/Bin"
$libs     = @("commons-collections-3.1.jar","xercesImpl.jar","xmlParserAPIs.jar","resin.jar","javax.servlet.jar",
              "jgraph-2.0-java1.4.jar","swing-layout-1.0.4.jar") | ForEach-Object { "$bin/$_" }
$trees    = @("java_merged", "java_1048debug")
$keywords = @("do","for","if","int","do_","for_","if_","int_")
# the server host replaces these with its own bridge classes; an override would hide the host's version
$hostOwned = @("grr","spenefett.util.jni.SFJNIUtils","spenefett.util.jni.SFJNStub")

function Rel([string] $c) { return $c.Replace('.', '/') }

function Ensure-Tools {
    if (-not (Test-Path $cjar)) {
        Write-Host "creating the compile-only jar $cjar"
        New-Item -ItemType Directory -Force -Path (Split-Path $cjar) | Out-Null
        & python -I "$tools/desynth_jar.py" $jar $cjar
        if ($LASTEXITCODE -ne 0) { throw "desynth_jar.py failed" }
    }
    if (-not (Test-Path "$tools/perfile/OverrideFinish.class")) {
        & "$jdk/javac.exe" -nowarn -XDignore.symbol.file -d "$tools/perfile" "$tools/perfile/OverrideFinish.java"
        if ($LASTEXITCODE -ne 0) { throw "could not build OverrideFinish" }
    }
}

# javac one or more files into $out; returns @{ ok; errors; text }
function Invoke-Javac([string[]] $files, [string] $out) {
    if (Test-Path $out) { Remove-Item -Recurse -Force $out }
    New-Item -ItemType Directory -Force -Path $out | Out-Null
    $empty = "$env:TEMP/override_empty_sourcepath"
    New-Item -ItemType Directory -Force -Path $empty | Out-Null
    $cp = (@($ovr, $cjar) + $libs) -join ";"
    $javacArgs = @("-nowarn", "-Xlint:none", "-source", "1.6", "-target", "1.6", "-encoding", "UTF-8", "-Xmaxerrs", "10000",
                   "-implicit:none", "-proc:none", "-bootclasspath", $rt, "-cp", $cp, "-sourcepath", $empty, "-d", $out) + $files
    $prev = $ErrorActionPreference; $ErrorActionPreference = "Continue"
    $text = (& "$jdk/javac.exe" @javacArgs 2>&1 | ForEach-Object { "$_" }) -join "`n"
    $code = $LASTEXITCODE
    $ErrorActionPreference = $prev
    $errs = ([regex]::Matches($text, ": error: ")).Count
    return @{ ok = ($code -eq 0); errors = $errs; text = $text }
}

function Pick-Source([string] $c) {
    $rel = Rel $c
    $dst = "$ovrSrc/$rel.java"
    if (Test-Path $dst) { return $dst }
    $best = $null; $bestErr = [int]::MaxValue
    foreach ($t in $trees) {
        $f = "$srcRoot/$t/$rel.java"
        if (-not (Test-Path $f)) { continue }
        $r = Invoke-Javac @($f) "$env:TEMP/override_probe"
        Write-Host ("  {0,-15} {1}" -f $t, $(if ($r.ok) { "compiles" } else { "$($r.errors) error(s)" }))
        if ($r.ok) { $best = $f; $bestErr = 0; break }
        if ($r.errors -lt $bestErr) { $best = $f; $bestErr = $r.errors }
    }
    if (-not $best) { throw "no source for $c in $($trees -join ', ')" }
    New-Item -ItemType Directory -Force -Path (Split-Path $dst) | Out-Null
    $text = [IO.File]::ReadAllText($best)
    $from = $best.Substring($srcRoot.Length + 1)
    [IO.File]::WriteAllText($dst, "// override copy of Research/Decompiles/$from, made $(Get-Date -Format 'yyyy-MM-dd HH:mm') by override.ps1`n" + $text)
    Write-Host "  source copied: $from -> Source/override/src/$rel.java"
    return $dst
}

function Fix-Source([string] $file) {
    for ($round = 1; $round -le 3; $round++) {
        $r = Invoke-Javac @($file) "$env:TEMP/override_probe"
        if ($r.ok) { return $true }
        $log = "$env:TEMP/override_autofix.log"
        [IO.File]::WriteAllText($log, ($r.text -replace '\\', '/'))
        Write-Host "  autofix round $round ($($r.errors) error(s))"
        & python -I "$tools/apply_generic_fixes.py" $log | ForEach-Object { Write-Host "    raw-type casts: $_" }
        & python -I "$tools/override_autofix.py" $log | ForEach-Object { Write-Host "    throws fixes:   $_" }
    }
    return (Invoke-Javac @($file) "$env:TEMP/override_probe").ok
}

if ($List) {
    $tops = Get-ChildItem $ovr -Recurse -Filter *.class |
        Where-Object { $_.FullName -notmatch '[\\/](src|reports|client_loader)[\\/]' -and $_.Name -notmatch '\$' }
    if (-not $tops) { Write-Host "Source/override holds no classes" }
    foreach ($f in $tops) {
        $rel = $f.FullName.Substring((Resolve-Path $ovr).Path.Length + 1) -replace '\\', '/' -replace '\.class$', ''
        $hasSrc = Test-Path "$ovrSrc/$rel.java"
        Write-Host ("{0,-60} built {1:yyyy-MM-dd HH:mm}  source: {2}" -f $rel.Replace('/', '.'), $f.LastWriteTime, $(if ($hasSrc) { "src/$rel.java" } else { "(none)" }))
    }
}

foreach ($c in $Remove) {
    $rel = Rel $c
    $dir = Split-Path "$ovr/$rel"; $leaf = Split-Path -Leaf $rel
    $gone = @(Get-ChildItem $dir -File -ErrorAction SilentlyContinue | Where-Object { $_.Name -eq "$leaf.class" -or $_.Name -like "$leaf`$*.class" })
    $gone | ForEach-Object { Remove-Item $_.FullName; Write-Host "removed $($_.Name)" }
    if (-not $gone) { Write-Host "nothing built for $c" }
}

foreach ($c in $Edit) {
    Ensure-Tools
    Write-Host "$c"
    $f = Pick-Source $c
    Write-Host "  edit $f, then run: .\override.ps1 -Classes $c"
}

if ($Classes.Count -gt 0) {
    Ensure-Tools
    $files = @()
    foreach ($c in $Classes) {
        $leaf = ($c -split '[./]')[-1]
        if ($keywords -contains $leaf) { throw "$c is a keyword-renamed class: the game loads it as '$($leaf.TrimEnd('_'))', which Java source cannot name" }
        if ($hostOwned -contains $c) { throw "$c is replaced by the server host itself (32bit/Server/dfhost/src); edit it there" }
        Write-Host "$c"
        $f = Pick-Source $c
        $probe = Invoke-Javac @($f) "$env:TEMP/override_probe"
        if (-not $probe.ok) {
            if (-not $AutoFix) {
                Write-Host $probe.text
                throw "$c does not compile ($($probe.errors) error(s)); fix Source/override/src/$(Rel $c).java by hand or rerun with -AutoFix"
            }
            if (-not (Fix-Source $f)) {
                Write-Host (Invoke-Javac @($f) "$env:TEMP/override_probe").text
                throw "$c still does not compile after -AutoFix; the rest is hand work in $f"
            }
            Write-Host "  autofix: compiles now (the edits are in $f)"
        }
        $files += $f
    }
    # one javac call for all requested classes, so co-edited classes see each other's new members
    $stage = "$env:TEMP/override_stage"
    $r = Invoke-Javac $files $stage
    if (-not $r.ok) { Write-Host $r.text; throw "javac failed" }
    $report = "$env:TEMP/override_finish.tsv"
    $prev = $ErrorActionPreference; $ErrorActionPreference = "Continue"
    $finish = & "$jdk/java.exe" -cp "$tools/perfile" OverrideFinish $jar $stage $report @Classes 2>&1
    $finishCode = $LASTEXITCODE
    $ErrorActionPreference = $prev
    Get-Content $report | ForEach-Object { Write-Host "  binary: $_" }
    if ($finishCode -ne 0) { throw "binary check failed (see FAIL lines): nothing installed" }
    $stageFull = (Resolve-Path $stage).Path
    foreach ($c in $Classes) {
        $rel = Rel $c
        $dir = Split-Path "$ovr/$rel"; $leaf = Split-Path -Leaf $rel
        New-Item -ItemType Directory -Force -Path $dir | Out-Null
        Get-ChildItem $dir -File -ErrorAction SilentlyContinue | Where-Object { $_.Name -eq "$leaf.class" -or $_.Name -like "$leaf`$*.class" } |
            ForEach-Object { Remove-Item $_.FullName }
    }
    Get-ChildItem $stage -Recurse -Filter *.class | ForEach-Object {
        $rel = $_.FullName.Substring($stageFull.Length + 1)
        $dst = Join-Path $ovr $rel
        New-Item -ItemType Directory -Force -Path (Split-Path $dst) | Out-Null
        Copy-Item $_.FullName $dst -Force
        Write-Host "  installed Source/override/$($rel -replace '\\', '/')"
    }
    Write-Host ""
    Write-Host "server host: put $ovr FIRST on the class path (see the note), or run .\override.ps1 -HostTest"
}

if ($HostTest) {
    $log = "$root/data/dfhost_override_test.log"
    if (Test-Path $log) { Remove-Item $log }
    $cp = @($ovr, "$DfiDfhost/classes", $jar) -join ";"
    Write-Host "headless GameLogic host, mode 9 node 300, $Ticks ticks, no listen port / peers (log: $log)"
    Push-Location "$root/data/dev"
    try {
        $prev = $ErrorActionPreference; $ErrorActionPreference = "Continue"
        & "$jdk/java.exe" -Xmx2048m "-Ddfhost.mode=9" "-Ddfhost.nodeId=300" "-Ddfhost.serverNodeId=300" `
            "-Ddfhost.javaConfig=xml-files/config/configuration_server_local.xml" "-Ddfhost.maxTicks=$Ticks" "-Ddfhost.log=$log" `
            -cp $cp dfhost.Main *> $null
        $ErrorActionPreference = $prev
        Write-Host "host exit code $LASTEXITCODE"
    } finally { Pop-Location }
    Select-String -Path $log -Pattern 'OVERRIDE|FATAL|Exception|Error:' | ForEach-Object { Write-Host "  $($_.Line)" }
}
