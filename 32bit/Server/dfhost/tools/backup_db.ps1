# Back up the live dfhost database (dbgate TSV tables + object storage + journal), the Frontend accounts file and the side files.
#   .\backup_db.ps1                 -> 32bit\Server\dfhost\backups\<yyyyMMdd_HHmmss>.zip, keeps the newest 96
#   .\backup_db.ps1 -Keep 200       -> keep more
#   .\backup_db.ps1 -Verify         -> also list the zip's entries
#   .\backup_db.ps1 -NoSave         -> do not ask the game for a save-all first (stack down / emergency)
# [audit 3, W1-B: L1-22 / L1-25 / L1-32] The same rules as linux/backup_db.sh: asks the game for a save-all first (stack.ps1 save),
# copies storage\ FIRST and sql\ LAST (re-checks objects.dat size/time, max 3 tries), leaves out events.log, *.torn-*, *.tmp* and
# dbgate\recovery, adds the side files (arena_loadouts, arena_mode, map_sharing, tester token files, webgate_xml, holdings cache)
# and verifies the zip before it keeps it.
# Restore = stop the stack, unzip over 32bit\Server\dfhost\dbgate and accounts, state\ files as listed in state\README.txt, start.
# Run it from the scheduled task (docs\OPS_SECURITY.md) or by hand before a deploy. Nothing here touches a running process.
param(
    [int]    $Keep = 96,
    [switch] $Verify,
    [switch] $NoSave,
    [string] $Root = ""   # game install root (data\); default this workspace's 32bit\Client\Game
)
$ErrorActionPreference = "Stop"
. "$(& { $d = $PSScriptRoot; while ($d -and -not (Test-Path "$d\dfi_paths.ps1")) { $d = Split-Path $d }; $d })\dfi_paths.ps1"
if (-not $Root) { $Root = $DfiGame32 }
$here     = $DfiDfhost
$dbgate   = "$here\dbgate"
$accounts = "$here\accounts"
$backups  = "$here\backups"
$stamp    = Get-Date -Format "yyyyMMdd_HHmmss"
$zip      = "$backups\$stamp.zip"
New-Item -ItemType Directory -Force -Path $backups | Out-Null

# --- 1. save-all through the stack script (it waits for the game's own result); a failure only warns - the stack may be down
if (-not $NoSave -and (Test-Path "$here\stack.ps1")) {
    try {
        $saveOut = & powershell -NoProfile -File "$here\stack.ps1" save 2>&1 | Out-String
        $saveLast = ($saveOut.Trim() -split "`n" | Select-Object -Last 1)
        if ($LASTEXITCODE -eq 0) { Write-Host "save-all OK: $saveLast" }
        else { Write-Warning "no confirmed save-all ($saveLast) - the storage is as fresh as the last periodic save" }
    } catch { Write-Warning "save-all request failed: $_" }
}

# copy first (a file the gate is rewriting at this instant could otherwise be read half-written), then zip the copy.
# storage\ first, sql\ last: a character row without its object record restores as "Inconsistent character".
$stage = Join-Path ([IO.Path]::GetTempPath()) "dfhost_backup_$stamp"
New-Item -ItemType Directory -Force -Path "$stage\dbgate", "$stage\accounts", "$stage\state" | Out-Null
function Copy-Part($name) {
    $src = "$dbgate\$name"
    if (-not (Test-Path $src)) { return }
    New-Item -ItemType Directory -Force -Path "$stage\dbgate\$name" | Out-Null
    Get-ChildItem -Path $src -Recurse -File -Force | Where-Object {
        $_.Name -notlike "*.torn-*" -and $_.Name -notlike "*.tmp" -and $_.Name -notlike "*.tmp.*" -and $_.Name -notlike "*.tmp-*" -and
        $_.Name -ne "events.log" -and $_.FullName -notlike "*\recovery\*"
    } | ForEach-Object {
        $rel = $_.FullName.Substring($src.Length).TrimStart([char]92)
        $dst = Join-Path "$stage\dbgate\$name" $rel
        New-Item -ItemType Directory -Force -Path (Split-Path $dst) | Out-Null
        Copy-Item -Force $_.FullName $dst
    }
}
function Sig($f) { if (Test-Path $f) { $i = Get-Item $f; "$($i.Length):$($i.LastWriteTimeUtc.Ticks)" } else { "none" } }
try {
    $objects = "$dbgate\storage\objects.dat"
    for ($try = 1; $try -le 3; $try++) {
        Remove-Item -Recurse -Force "$stage\dbgate\*" -ErrorAction SilentlyContinue
        $before = Sig $objects
        Copy-Part "storage"
        Copy-Part "sql"
        Get-ChildItem -Path $dbgate -File -Force | Where-Object { $_.Name -ne "events.log" -and $_.Name -notlike "*.torn-*" -and $_.Name -notlike "*.tmp*" } |
            ForEach-Object { Copy-Item -Force $_.FullName "$stage\dbgate" }
        $after = Sig $objects
        if ($before -eq $after) { break }
        if ($try -lt 3) { Write-Host "objects.dat changed during the copy ($before -> $after) - copying again ($try/3)"; Start-Sleep -Seconds 2 }
        else { Write-Warning "objects.dat kept changing during the copy; using the last copy (the gate repairs a torn tail on start)" }
    }
    Copy-Item -Force "$accounts\*.properties" "$stage\accounts"
    # [persistence audit 2026-10-22] game state kept outside the dbgate: recall cooldowns (DfRecall, GL cwd data\dev -> data\),
    # the server listing settings and the news. [audit 3 L1-25] + arena loadouts / mode, map sharing, tester token files,
    # the webgate XML dumps and the admin panel's holdings cache. Secrets (32bit\Server\dfhost\secrets) are NOT included
    # on purpose - keep a separate offline copy.
    foreach ($n in @("recall_cooldowns.properties", "clan_build_ranks.properties", "map_sharing.properties", "arena_mode.properties",
                     "arena_loadouts.properties", "arena_maxout_notkept.txt", "tester_token_ledger.txt", "tester_token.properties")) {
        if (Test-Path "$Root\data\$n") { Copy-Item -Force "$Root\data\$n" "$stage\state" }
    }
    foreach ($f in @("$here\listing.properties", "$here\news.json", "$DfiAdminPanel\state\holdings_live.json")) {
        if (Test-Path $f) { Copy-Item -Force $f "$stage\state" }
    }
    if (Test-Path "$Root\data\webgate_xml") {
        $xmlBytes = (Get-ChildItem "$Root\data\webgate_xml" -Recurse -File | Measure-Object Length -Sum).Sum
        if ($xmlBytes -le 50MB) { Copy-Item -Recurse -Force "$Root\data\webgate_xml" "$stage\state\webgate_xml" }
        else { Write-Warning ("data\webgate_xml is {0} MB (> 50) - left out" -f [int]($xmlBytes / 1MB)) }
    }
    "Restore map: dbgate -> 32bit\Server\dfhost\dbgate, accounts -> 32bit\Server\dfhost\accounts, listing.properties + news.json -> 32bit\Server\dfhost\, holdings_live.json -> 32bit\Server\admin_panel\state\, everything else in state (incl. webgate_xml) -> 32bit\Client\Game\data\" |
        Set-Content "$stage\state\README.txt"
    $zipTmp = "$stage.partial.zip"
    Compress-Archive -Path "$stage\dbgate", "$stage\accounts", "$stage\state" -DestinationPath $zipTmp -CompressionLevel Optimal
    # verify before keeping: the archive reads back and holds the key files
    Add-Type -AssemblyName System.IO.Compression.FileSystem
    $z = [IO.Compression.ZipFile]::OpenRead($zipTmp)
    try { $names = @($z.Entries | ForEach-Object { $_.FullName.Replace([string][char]92, "/") }) } finally { $z.Dispose() }
    foreach ($must in @("state/README.txt", "accounts/accounts.properties")) {
        if (-not ($names -contains $must)) { Remove-Item -Force $zipTmp; throw "backup zip lacks $must" }
    }
    if ((Test-Path $objects) -and -not ($names -contains "dbgate/storage/objects.dat")) { Remove-Item -Force $zipTmp; throw "backup zip lacks objects.dat" }
    Move-Item -Force $zipTmp $zip
} finally {
    Remove-Item -Recurse -Force $stage -ErrorAction SilentlyContinue
    Remove-Item -Force "$stage.partial.zip" -ErrorAction SilentlyContinue
}
$size = (Get-Item $zip).Length
Write-Host ("backup {0}  ({1:N0} bytes)" -f $zip, $size)

# keep the newest $Keep
$old = Get-ChildItem $backups -Filter "*.zip" | Sort-Object Name -Descending | Select-Object -Skip $Keep
foreach ($o in $old) { Remove-Item $o.FullName -Force; Write-Host "pruned $($o.Name)" }

if ($Verify) {
    Add-Type -AssemblyName System.IO.Compression.FileSystem
    $z = [IO.Compression.ZipFile]::OpenRead($zip)
    try { $z.Entries | ForEach-Object { Write-Host ("  {0,10:N0}  {1}" -f $_.Length, $_.FullName) } } finally { $z.Dispose() }
}
