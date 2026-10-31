param([string]$Mode, [string]$Groups = "forest,city,night,closeup,cave|coast|island", [string]$Extra = "")
. "$(& { $d = $PSScriptRoot; while ($d -and -not (Test-Path "$d\dfi_paths.ps1")) { $d = Split-Path $d }; $d })\dfi_paths.ps1"
$i = 0
foreach ($g in $Groups.Split('|')) {
    $i++
    & "$PSScriptRoot\hdrp_unity.ps1" -What "$Mode shots $g" -Log "${Mode}_shots_$i" -NoQuit -TimeoutMin 40 -UArgs "-executeMethod DFHdrpPilot.Run -dfMode $Mode -dfSpots $g $Extra" |
        Where-Object { $_ -notmatch '^\s+at ' } | Select-Object -First 25 | ForEach-Object { $_.Substring(0, [Math]::Min(260, $_.Length)) }
}
$R = "$DfiUnity\Screenshots\hdrp_pilot\raw"
& (Get-DfiPython) -I "$PSScriptRoot\sheet.py" "$PSScriptRoot\${Mode}_sheet.png" "$R\forest_$Mode.png" "$R\coast_$Mode.png" "$R\cave_$Mode.png" "$R\city_$Mode.png" "$R\night_$Mode.png" "$R\closeup_$Mode.png" "$R\island_$Mode.png"
