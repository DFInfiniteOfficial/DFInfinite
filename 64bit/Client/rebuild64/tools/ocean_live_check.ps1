# [modern ocean round 7, 2026-10-28] One short live check of the sailing-frame / wave-visual build on the 47000 ocean instance with
# the SECOND account (df64dev2, session p, plain DX11 client with injected input): teleport onto the deck of the test raft at the
# B29 coast, stand, walk, screenshot, and read the client's own "Ocean: hull ... riders N" lines. Never touches the owner's session a.
#   pwsh -File 64bit\Client\rebuild64\tools\ocean_live_check.ps1            (start, check, stop; ~2.5 min)
#   pwsh -File 64bit\Client\rebuild64\tools\ocean_live_check.ps1 -KeepOpen  (leave the client running for a second look)
param([switch]$KeepOpen,[string]$Tag='r7',[string]$Deck='[-14790, 218.5, -12305]')
$ErrorActionPreference='Stop'
. "$(& { $d = $PSScriptRoot; while ($d -and -not (Test-Path "$d\dfi_paths.ps1")) { $d = Split-Path $d }; $d })\dfi_paths.ps1"
$R=$DfiRebuild64;$S="$R\test_session_unity_waves.ps1";$L="$R\reports\test_unity\live"
function Inj([string]$cmds){& pwsh -NoProfile -File $S -Waves -Plain -Session p -In $cmds | Out-Null}
function Chat([string]$text){Inj 'key 28 1;key 28 0';Start-Sleep -Milliseconds 400;& pwsh -NoProfile -File $S -Waves -Plain -Session p -Text $text | Out-Null;Start-Sleep -Milliseconds 300;Inj 'key 28 1;key 28 0'}
function Shot([string]$n){& pwsh -NoProfile -File $S -Waves -Plain -Session p -Shot $n | Out-Null;"shot $L\${Tag}_$n.png"}
& pwsh -NoProfile -File $S -Waves -Plain -Start -OverrideUi -Session p -Account df64dev2 -Tag $Tag
$log="$R\reports\sfmiddleware64_client_p.log"
# wait for the world + the server's [ocean] line (DfUiOcean asks 6 s after entering the world)
$deadline=(Get-Date).AddSeconds(150);$ok=$false
while((Get-Date) -lt $deadline){Start-Sleep 5;if((Test-Path $log) -and (Select-String -Path $log -Pattern 'ocean MODERN' -Quiet)){$ok=$true;break}}
if(-not $ok){"no 'ocean MODERN' line within 150 s - see $log";if(-not $KeepOpen){& pwsh -NoProfile -File $S -Waves -Plain -Session p -Stop};exit 1}
Start-Sleep 8
Chat "/gm_teleport_to_position $Deck"
Start-Sleep 30
Shot 'deck_stand'
Inj 'key 17 1';Start-Sleep 2;Inj 'key 17 0';Start-Sleep 1   # W: walk 2 s on the deck
Shot 'deck_walk'
Inj 'key 30 1';Start-Sleep 1.5;Inj 'key 30 0';Start-Sleep 2   # A: 1.5 s
Shot 'deck_after'
"---- client lines (Ocean / aboard / trace):"
Select-String -Path $log -Pattern 'Ocean: hull|aboard:|DF64Ocean: mode|trace body' | Select-Object -Last 14 | ForEach-Object { $_.Line.Substring(0,[Math]::Min(230,$_.Line.Length)) }
if(-not $KeepOpen){& pwsh -NoProfile -File $S -Waves -Plain -Session p -Stop}
