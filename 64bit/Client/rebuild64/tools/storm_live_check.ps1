# [storm swells / rain / underwater, 2026-10-28, reports\STORM_RAIN_UNDERWATER_2026-10-28.md] One live check on the 47000 ocean
# instance with the SECOND account (df64dev2, session p, Unity mirror client, injected input): teleport to the open sea, GM storm
# (!ocean weather storm), wait for the 45 s ramp, screenshots of the swell + rain, a dive (look down + swim), screenshots under water,
# calm again. Never touches the owner's session a. Leaves the sea weather as it found it (calm).
#   pwsh -File 64bit\Client\rebuild64\tools\storm_live_check.ps1 [-Plain] [-Tag st1]
param([switch]$Plain,[string]$Tag='st1',[string]$Sea='[-14807, 216, -12346]')
$ErrorActionPreference='Stop'
. "$(& { $d = $PSScriptRoot; while ($d -and -not (Test-Path "$d\dfi_paths.ps1")) { $d = Split-Path $d }; $d })\dfi_paths.ps1"
$R=$DfiRebuild64;$S="$R\test_session_unity_waves.ps1";$L="$R\reports\test_unity\live"
[string[]]$mode=if($Plain){'-Plain'}else{'-MirrorOnly'}   # an array (a scalar string would be splatted per character)
function Inj([string]$cmds){& pwsh -NoProfile -File $S -Waves @mode -Session p -In $cmds | Out-Null}
function Chat([string]$text){Inj 'key 28 1;key 28 0';Start-Sleep -Milliseconds 400;& pwsh -NoProfile -File $S -Waves @mode -Session p -Text $text | Out-Null;Start-Sleep -Milliseconds 300;Inj 'key 28 1;key 28 0'}
function Shot([string]$n){& pwsh -NoProfile -File $S -Waves @mode -Session p -Shot $n | Out-Null;"shot $L\${Tag}_$n.png"}
& pwsh -NoProfile -File $S -Waves @mode -Start -OverrideUi -Session p -Account df64dev2 -Tag $Tag
$log="$R\reports\sfmiddleware64_client_p.log"
try {
  $deadline=(Get-Date).AddSeconds(180);$ok=$false
  while((Get-Date) -lt $deadline){Start-Sleep 5;if((Test-Path $log) -and (Select-String -Path $log -Pattern 'ocean MODERN' -Quiet)){$ok=$true;break}}
  if(-not $ok){"no 'ocean MODERN' line within 180 s - see $log";return}
  Start-Sleep 10
  Chat "/gm_teleport_to_position $Sea"
  Start-Sleep 25
  Shot 'calm'
  Chat '!ocean weather storm'
  Start-Sleep 55
  Shot 'storm1'
  Inj 'move 700 0';Start-Sleep 2
  Shot 'storm2'
  Inj 'move 0 -250';Start-Sleep 2   # look up a little: the swell against the sky
  Shot 'storm3'
  # dive: look down, swim forward
  Inj 'move 0 900';Start-Sleep 1
  Inj 'key 17 1';Start-Sleep 4;Inj 'key 17 0';Start-Sleep 1
  Shot 'dive1'
  Inj 'move 0 -500';Start-Sleep 1.5
  Shot 'dive2'
  Inj 'key 17 1';Start-Sleep 2;Inj 'key 17 0';Start-Sleep 1
  Shot 'dive3'
  "---- client lines:"
  Select-String -Path $log -Pattern 'ocean MODERN|DF64Ocean|local character|AdminEnv' | Select-Object -Last 12 | ForEach-Object { $_.Line.Substring(0,[Math]::Min(260,$_.Line.Length)) }
} finally {
  try { Chat '!ocean weather file' } catch {}
  Start-Sleep 2
  & pwsh -NoProfile -File $S -Waves @mode -Session p -Stop
}
