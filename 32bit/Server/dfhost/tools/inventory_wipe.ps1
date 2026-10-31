# [inventory clear 2026-10-22, Source/notes/inventory_clear_fix.md] Owner emergency tool (home / Windows stack): list / wipe the
# inventory of an OFFLINE character through the running dbgate (31104), the same storage path the GameLogic uses.
#   powershell -File 32bit\Server\dfhost\tools\inventory_wipe.ps1 list 50001
#   powershell -File 32bit\Server\dfhost\tools\inventory_wipe.ps1 wipe 50001 under:r_Arrows [--dry-run] [--bank] [--keep-starting-gear no]
#   powershell -File 32bit\Server\dfhost\tools\inventory_wipe.ps1 wipe 50001 backpack | all
#   powershell -File 32bit\Server\dfhost\tools\inventory_wipe.ps1 restore 50001 <backup .bin>
# A wipe / restore runs backup_db.ps1 first; the tool refuses while the character is online or left < 90 s ago.
$ErrorActionPreference = "Stop"
. "$(& { $d = $PSScriptRoot; while ($d -and -not (Test-Path "$d\dfi_paths.ps1")) { $d = Split-Path $d }; $d })\dfi_paths.ps1"
$here  = $DfiDfhost
$root  = $DfiGame32
$java  = "$(Get-DfiJdk8)\bin\java.exe"
if (-not (Test-Path $java)) { $java = "$root\jre\bin\java.exe" }
$cp    = "$here\classes;$DfiServerTools32\quest_check\xstream_jvm_shadow\classes;$root\Build\All\test1048.jar"
if ($args.Count -lt 2) { Write-Host "usage: inventory_wipe.ps1 list|wipe|restore <CharacterID> ..."; exit 2 }
if ($args[0] -ne "list" -and -not ($args -contains "--dry-run")) {
    & powershell -NoProfile -File "$here\tools\backup_db.ps1" | Out-Host
}
Push-Location $root
try {
    & $java -Xmx512m "-Ddfhost.dataRoot=$root\data\dev\dfdata" -cp $cp dfhost.dbgate.InventoryWipeTool @args `
        --gate 127.0.0.1:31104 --frontend-log "$root\data\frontend_host.log" --backup-dir "$here\dbgate"
    exit $LASTEXITCODE
} finally { Pop-Location }
