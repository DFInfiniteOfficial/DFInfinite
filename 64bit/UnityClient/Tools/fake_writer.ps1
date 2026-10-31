# Out-of-process fake DF64 mirror writer (stands in for the x64 client while testing DFMirror.exe).
# Compiles the Unity project's pure-.NET protocol files with Add-Type and publishes frames at ~60 Hz:
# orbiting camera around the S18 settlement, a full day every -DaySeconds, rain/snow cycle, placeholder actors.
#   pwsh -File 64bit\UnityClient\Tools\fake_writer.ps1 [-Seconds 120] [-DaySeconds 120] [-StartHours 7]
param([double]$Seconds = 120, [double]$DaySeconds = 120, [double]$StartHours = 7)
. "$(& { $d = $PSScriptRoot; while ($d -and -not (Test-Path "$d\dfi_paths.ps1")) { $d = Split-Path $d }; $d })\dfi_paths.ps1"
$rt = "$DfiUnity\Project\Assets\DFMirror\Runtime"
if (-not ('DFMirror.MirrorFakeWriter' -as [type])) {
    Add-Type -Path "$rt\MirrorProtocol.cs", "$rt\MirrorSharedMemory.cs", "$rt\MirrorFakeWriter.cs"
}
$w = [DFMirror.MirrorFakeWriter]::new()
$sw = [Diagnostics.Stopwatch]::StartNew()
Write-Host "fake writer: Local\DF64UnityMirror_v1, $Seconds s"
try {
    while ($sw.Elapsed.TotalSeconds -lt $Seconds) {
        $t = $sw.Elapsed.TotalSeconds
        $hours = [float](($StartHours + $t / $DaySeconds * 24) % 24)
        $ph = ($t / 40) % 1
        $rain = [float]$(if ($ph -gt 0.25 -and $ph -lt 0.5) { 1 } else { 0 })
        $snow = [float]$(if ($ph -gt 0.75) { 1 } else { 0 })
        $w.WriteFrame($t, $hours, $rain, $snow, 0, -1, 6)
        Start-Sleep -Milliseconds 16
    }
    $w.WriteShutdown()
} finally { $w.Dispose() }
