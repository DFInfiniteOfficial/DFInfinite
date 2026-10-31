# dfi_paths.ps1 - workspace paths and machine settings for PowerShell scripts.
# Dot-source it from any script in the tree (it finds the root by walking up from the script):
#   . "$(& { $d = $PSScriptRoot; while ($d -and -not (Test-Path "$d\dfi_paths.ps1")) { $d = Split-Path $d }; $d })\dfi_paths.ps1"
# Paths come from this file's own location; machine settings from dfi.local.env (see dfi.local.env.example).

$DfiRoot = $PSScriptRoot

# ---- workspace layout (README.md "Layout")
$DfiGame32         = Join-Path $DfiRoot '32bit\Client\Game'
$DfiClient32Src    = Join-Path $DfiRoot '32bit\Client\Source'
$DfiLauncher32     = Join-Path $DfiRoot '32bit\Client\Launcher'
$DfiPatcher32      = Join-Path $DfiRoot '32bit\Client\Patcher'
$DfiPublish32      = Join-Path $DfiRoot '32bit\Client\Publish'
$DfiWorldbuilder32 = Join-Path $DfiRoot '32bit\Client\Worldbuilder'
$DfiDfhost         = Join-Path $DfiRoot '32bit\Server\dfhost'
$DfiServerTools32  = Join-Path $DfiRoot '32bit\Server\tools'
$DfiLinux32        = Join-Path $DfiRoot '32bit\Server\linux'
$DfiAdminPanel     = Join-Path $DfiRoot '32bit\Server\admin_panel'
$DfiMasterList     = Join-Path $DfiRoot '32bit\Server\master_list'
$DfiLogwatch       = Join-Path $DfiRoot '32bit\Server\logwatch'
$DfiServerDrafts   = Join-Path $DfiRoot '32bit\Server\server_drafts'
$DfiClient64       = Join-Path $DfiRoot '64bit\Client'
$DfiRebuild64      = Join-Path $DfiRoot '64bit\Client\rebuild64'
$DfiServer64       = Join-Path $DfiRoot '64bit\Server'
$DfiUnity          = Join-Path $DfiRoot '64bit\UnityClient'
$DfiUnityWorld     = Join-Path $DfiRoot '64bit\UnityClient\World'
$DfiResearch       = Join-Path $DfiRoot 'Research'
$DfiDecompiles     = Join-Path $DfiRoot 'Research\Decompiles'
$DfiNativeDumps    = Join-Path $DfiRoot 'Research\NativeDumps'
$DfiNotes          = Join-Path $DfiRoot 'Research\Notes'
$DfiReports64      = Join-Path $DfiRoot 'Research\Reports64'
$DfiLocal          = Join-Path $DfiRoot 'local'   # untracked machine data (secrets, outputs)

# ---- private folder: secrets + machine settings, kept OUTSIDE the workspace so it never travels with a copy.
# DFI_PRIVATE_DIR (environment), else the folder 'DFInfinite_Private' next to the workspace, else the workspace itself.
$DfiPrivate = [Environment]::GetEnvironmentVariable('DFI_PRIVATE_DIR')
if ([string]::IsNullOrWhiteSpace($DfiPrivate)) { $DfiPrivate = Join-Path (Split-Path -Parent $DfiRoot) 'DFInfinite_Private' }
if (-not (Test-Path -LiteralPath $DfiPrivate -PathType Container)) { $DfiPrivate = '' }

# ---- machine settings: environment variable > dfi.local.env (private folder, else workspace) > default
$script:DfiLocalEnv = @{}
$__dfiEnvFile = if ($DfiPrivate -and (Test-Path -LiteralPath (Join-Path $DfiPrivate 'dfi.local.env'))) { Join-Path $DfiPrivate 'dfi.local.env' } else { Join-Path $DfiRoot 'dfi.local.env' }
$DfiEnvFile = $__dfiEnvFile
if (Test-Path -LiteralPath $__dfiEnvFile) {
    foreach ($__l in Get-Content -LiteralPath $__dfiEnvFile) {
        if ($__l -match '^\s*([A-Za-z_][A-Za-z0-9_]*)\s*=(.*)$') { $script:DfiLocalEnv[$Matches[1]] = ($Matches[2] -replace '\s+#.*$', '').Trim() }
    }
}

function Get-DfiSetting([string] $Name, [string] $Default = '') {
    $v = [Environment]::GetEnvironmentVariable($Name)
    if ([string]::IsNullOrWhiteSpace($v)) { $v = $script:DfiLocalEnv[$Name] }
    if ([string]::IsNullOrWhiteSpace($v)) { return $Default }
    return $v
}

function Get-DfiRequiredSetting([string] $Name) {
    $v = Get-DfiSetting $Name
    if (-not $v) { throw "$Name is not set: add it to $DfiEnvFile (see dfi.local.env.example) or set it as an environment variable" }
    return $v
}

$DfiSecrets = Get-DfiSetting 'DFI_SECRETS_DIR' $(if ($DfiPrivate) { Join-Path $DfiPrivate 'secrets' } else { Join-Path $DfiLocal 'secrets' })
$DfiOut     = Get-DfiSetting 'DFI_OUT_DIR' (Join-Path $DfiLocal 'out')

# ---- tool detectors (each returns '' when nothing is found)
function Get-DfiJdk8 {
    $v = Get-DfiSetting 'DFI_JDK8' $env:JAVA8_HOME
    if ($v) { return $v }
    $bases = @($env:ProgramFiles, ${env:ProgramFiles(x86)}) | Where-Object { $_ } | ForEach-Object { Get-ChildItem -Directory $_ -ErrorAction SilentlyContinue }
    $jdk = $bases | ForEach-Object { Get-ChildItem -Directory $_.FullName -ErrorAction SilentlyContinue } |
        Where-Object { $_.Name -match '^(jdk-?8|jdk1\.8|zulu-?8|openjdk-?8)' -and (Test-Path (Join-Path $_.FullName 'bin\javac.exe')) } |
        Sort-Object Name -Descending | Select-Object -First 1
    if ($jdk) { return $jdk.FullName }
    return ''
}

function Get-DfiUnityEditor {
    $v = Get-DfiSetting 'DFI_UNITY_EDITOR'
    if ($v) { return $v }
    $p = Join-Path $env:ProgramFiles 'Unity\Hub\Editor\6000.0.37f1\Editor\Unity.exe'
    if (Test-Path $p) { return $p }
    return ''
}

function Get-DfiVsRoot {
    $v = Get-DfiSetting 'DFI_VS_ROOT'
    if ($v) { return $v }
    $vswhere = Join-Path ${env:ProgramFiles(x86)} 'Microsoft Visual Studio\Installer\vswhere.exe'
    if (Test-Path $vswhere) {
        $p = & $vswhere -latest -products * -version '[17.0,18.0)' -requires Microsoft.VisualStudio.Component.VC.Tools.x86.x64 -property installationPath 2>$null | Select-Object -First 1
        if ($p) { return $p }
    }
    return ''
}

function Get-DfiGitHome {
    $v = Get-DfiSetting 'DFI_GIT_HOME'
    if ($v) { return $v }
    $git = Get-Command git.exe -ErrorAction SilentlyContinue
    if ($git) {
        $d = Split-Path $git.Source
        while ($d -and -not (Test-Path (Join-Path $d 'usr\bin\bash.exe'))) { $d = Split-Path $d }
        if ($d) { return $d }
    }
    return ''
}

function Get-DfiPython {
    $v = Get-DfiSetting 'DFI_PYTHON'
    if ($v) { return $v }
    $py = Get-Command python.exe -ErrorAction SilentlyContinue
    if ($py) { return $py.Source }
    return 'python'
}

# ---- old absolute / old-layout paths -> this tree (dfi_layout.tsv)
$script:DfiLayout = @(Get-Content -LiteralPath (Join-Path $DfiRoot 'dfi_layout.tsv') | Where-Object { $_ -and -not $_.StartsWith('#') } |
    ForEach-Object { $a = $_.Split("`t"); [pscustomobject]@{ Old = $a[0]; New = $a[1] } } | Sort-Object { $_.Old.Length } -Descending)

# Resolve-DfiLegacyPath 'C:\DFInfinite64\data_trees_v1'      -> <root>\64bit\Client\data_trees_v1
# Resolve-DfiLegacyPath 'Source\server_host\classes'         -> <root>\32bit\Server\dfhost\classes (old 32-bit relative)
# Resolve-DfiLegacyPath '64bit\Client\data_trees_v1'         -> <root>\64bit\Client\data_trees_v1 (already workspace-relative)
function Resolve-DfiLegacyPath([string] $Path) {
    $p = $Path.Replace('\', '/')
    $key = $null
    if ($p -match '^(?i)[a-z]:/+DFStandalone0\.(31|2)(/|$)') { $key = '@32' + $p.Substring($Matches[0].Length - $Matches[2].Length) }
    elseif ($p -match '^(?i)[a-z]:/+DFInfinite64(/|$)') { $key = '@64' + $p.Substring($Matches[0].Length - $Matches[1].Length) }
    elseif ($p -match '^(?i)[a-z]:/+DFUnityWorld(/|$)') { $key = '@world' + $p.Substring($Matches[0].Length - $Matches[1].Length) }
    elseif ($p -match '^(?i)[a-z]:/+(dump_agent|dump)(/|$)') { $key = '@' + $Matches[1].ToLower() + $p.Substring($Matches[0].Length - $Matches[2].Length) }
    elseif ($p -match '^(?i)[a-z]:/' -or $p.StartsWith('/')) { return $Path }
    elseif ($p -match '^(32bit|64bit|Research)(/|$)') { return (Join-Path $DfiRoot $p.Replace('/', '\')) }
    else { $key = '@32/' + $p.TrimStart('/') }
    foreach ($m in $script:DfiLayout) {
        $old = $m.Old.TrimEnd('*')
        $hit = if ($m.Old.EndsWith('*')) { $key.StartsWith($old, 'OrdinalIgnoreCase') }
               else { $key.Equals($old, 'OrdinalIgnoreCase') -or $key.StartsWith($old + '/', 'OrdinalIgnoreCase') }
        if ($hit) { return (Join-Path $DfiRoot ($m.New + $key.Substring($old.Length)).Replace('/', '\')) }
    }
    return $Path
}

# ---- engine configs: point Build\All\bin\*.xml at this workspace the first time (dfi_setup.py)
foreach ($__g in @($DfiGame32, $DfiClient64)) {
    $__x = Join-Path $__g 'Build\All\bin\client.xml'
    if ((Test-Path -LiteralPath $__x) -and -not (Select-String -LiteralPath $__x -SimpleMatch "-Djava.class.path=$__g'" -Quiet)) {
        & (Get-DfiPython) (Join-Path $DfiRoot 'dfi_setup.py') | Out-Host
        break
    }
}
