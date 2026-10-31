# dfi_export.ps1 - make the copy of this workspace you hand to someone else.
#
#   .\dfi_export.ps1 -Dest D:\share\ProjectDFInfinite          copy the workspace there, without the private parts below
#   .\dfi_export.ps1 -Dest D:\share\ProjectDFInfinite -List    only show what would be copied / left out (robocopy /L)
#
# Left out (they stay only in your own workspace):
#   - the launcher SOURCE: 32bit\Client\Launcher (launcher_qt / launcher_gui / launcher + their old builds),
#     32bit\Client\Patcher (the launcher's patch / download / signature code and the publish tools) and
#     32bit\Server\tools\player_package (the launcher's first-run setup). The built launcher ships in
#     32bit\Client\Release\DarkfallInfiniteLauncher.
#   - .git (the history holds the launcher source too), your machine settings (dfi.local.env, local\, .claude),
#     secrets folders, Python caches, _migration (copy logs), the stale native build cache (rebuild64\out\native).
# Afterwards the copy's engine configs are reset to the @DFI_GAME_ROOT@ placeholder (dfi_setup.py --reset), so no folder path
# of yours travels with it; the receiver's first script run fills in theirs.
param(
    [Parameter(Mandatory = $true)] [string] $Dest,
    [switch] $List,
    [switch] $Slim     # also leave out the Unity caches (Library/Temp/Logs/obj, Unity rebuilds them) and the Build_* folders no *_BUILD.txt names (the newest hdrp build stays)
)
$ErrorActionPreference = "Stop"
$src = $PSScriptRoot
$dst = [IO.Path]::GetFullPath($Dest)
if ($dst.StartsWith($src.TrimEnd('\') + '\', 'OrdinalIgnoreCase') -or $dst -eq $src) { throw "-Dest must be outside the workspace ($src)" }
if ((Test-Path -LiteralPath $dst) -and -not $List -and @(Get-ChildItem -LiteralPath $dst -Force).Count) { throw "$dst is not empty" }

$xd = @(
    (Join-Path $src '.git'), (Join-Path $src '.claude'), (Join-Path $src 'local'), (Join-Path $src '_migration'),
    (Join-Path $src '32bit\Client\Launcher'), (Join-Path $src '32bit\Client\Patcher'), (Join-Path $src '32bit\Server\tools\player_package'),
    (Join-Path $src '64bit\Client\rebuild64\out\native'),
    'secrets', 'local_secrets', '__pycache__', '.claude')
if ($Slim) {
    $ub = Join-Path $src '64bit\UnityClient'
    foreach ($proj in Get-ChildItem -LiteralPath $ub -Directory | Where-Object { Test-Path -LiteralPath (Join-Path $_.FullName 'ProjectSettings') }) {
        $xd += @('Library', 'Temp', 'Logs', 'obj') | ForEach-Object { Join-Path $proj.FullName $_ }
    }
    $keep = @(Get-ChildItem -LiteralPath $ub -Filter '*_BUILD.txt' | ForEach-Object { Get-Content -LiteralPath $_.FullName } |
        Where-Object { $_ -match '^player=(.+)$' } | ForEach-Object { $Matches[1].Trim() })
    $keep += @(Get-ChildItem -LiteralPath (Join-Path $ub 'Builds') -Directory -Filter '*_hdrp*' | Sort-Object Name | Select-Object -Last 1 | ForEach-Object Name)
    $xd += @(Get-ChildItem -LiteralPath (Join-Path $ub 'Builds') -Directory | Where-Object { $keep -notcontains $_.Name } | ForEach-Object FullName)
}
$xf = @((Join-Path $src 'dfi.local.env'), '*.pyc', 'accounts*.properties', 'accounts*.properties.lock', 'bans.properties')
$rc = @($src, $dst, '/E', '/R:1', '/W:1', '/MT:16', '/NP', '/NDL', '/XJ', '/XD') + $xd + @('/XF') + $xf
if ($List) { $rc += @('/L', '/NFL') } else { $rc += '/NFL' }
& robocopy @rc | Select-String -Pattern '^\s+(Dirs|Files|Bytes) :' | ForEach-Object { $_.Line }
if ($LASTEXITCODE -ge 8) { throw "robocopy failed (exit $LASTEXITCODE)" }
if ($List) { return }

$py = Get-Command python.exe -ErrorAction SilentlyContinue
if (-not $py) { throw "python not found: run 'python $dst\dfi_setup.py --reset' yourself before sending" }
& $py.Source (Join-Path $dst 'dfi_setup.py') --reset
foreach ($p in '32bit\Client\Launcher', '32bit\Client\Patcher', '32bit\Server\tools\player_package', '.git') {
    if (Test-Path -LiteralPath (Join-Path $dst $p)) { throw "export check failed: $p was copied" }
}
Write-Host "exported to $dst (launcher source, history, settings and secrets left out; engine configs reset)"
