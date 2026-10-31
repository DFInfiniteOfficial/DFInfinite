# WAVES COPY (2026-10-28, modern ocean - reports\MODERN_OCEAN_2026-10-28.md): test_session_unity_ocean.ps1 with
#   -Waves   the build set is read from 64bit\UnityClient\WAVES_BUILD.txt (player=, native=, java=, port=, collision=, env=)
#   -Plain   the PLAIN 64-bit client (own DX11 renderer, no Unity mirror: no DF64_UNITY_MIRROR / DF64_UNITY_PLAYER; the modern
#            ocean is drawn by dx11_dev/src/mod_ocean.cpp); without it the Unity mirror client as before
#   -FrontendPort n  the private Frontend port (default: the port= line of the build file, else 46000); the modern-ocean instance is 47000
#   -Token t the launcher's lobby token (default df64 = the 64-bit client; "dfi1:test" imitates a 32-bit client: refused on a
#            modern-ocean server at login - the refusal text is in the client log and the Frontend log)
#   A modern-ocean session:  pwsh -File 64bit\Client\rebuild64\test_session_unity_waves.ps1 -Waves -Start -OverrideUi -MirrorOnly -ManualInput
#                            pwsh -File 64bit\Client\rebuild64\test_session_unity_waves.ps1 -Waves -Plain -Start -OverrideUi -ManualInput
#                            ... -Waves -Stop
# (the -Ocean switch still reads OCEAN_BUILD.txt as before)
# Unity scene-mirror interactive session helper (rebuild64 only). Clone of tools\test_session_phase6.ps1: client mode run(1)
# against the PRIVATE stack (rebuild64\server\private_stack.ps1, 127.0.0.1:46000), but with the EXPERIMENTAL natives from
# rebuild64\out\native_unity\Release (the playable build in out\native\Release is never touched, nothing is copied: a launcher
# variant tools\launch_client64_unity.ps1 is derived from tools\launch_client64.ps1 with only the native folder swapped).
# Environment given to the launched client (only to it, see L4-07 below): DF64_UNITY_MIRROR=1, DF64_RENDER_BACKEND=dx11, DF64_UNITY_PLAYER=...\DFMirror.exe
#   default       side-by-side: our client draws everything, Unity draws on top
#   -MirrorOnly   adds DF64_UNITY_MIRROR_ONLY=1 (client draws only the UI, Unity draws the world)
#   -CpuUi        adds DF64_UNITY_MIRROR_UI=cpu (UI image through CPU memory instead of the shared texture)
#   test_session_unity.ps1 -Start [-OverrideUi] [-ManualInput] [-MirrorOnly] [-CpuUi] [-Account a] [-CharacterId m] -Tag t
#   test_session_unity.ps1 -In "pos 100 200;button 0 1;button 0 0"      injector commands (';' separated)
#   test_session_unity.ps1 -Text "hello"                                 WM_CHAR per character
#   test_session_unity.ps1 -Shot name                                    screenshot -> reports\test_unity\live\<tag>_<name>.png
#   -Session b: a second simultaneous client (own state/input/log files)
#   test_session_unity.ps1 -Stop                                         stop JVM + launcher (verified PIDs) and the Unity player, copy logs as <tag>_<launch>_*
# Typical live test: .\test_session_unity.ps1 -Start -OverrideUi -ManualInput -Account df64dev -CharacterId 50000 [-MirrorOnly]
# [audit3 W2-E 2026-10-27] L4-06: -Start archives an existing client log (live\archived_<lastWriteUtc>_*) instead of deleting it;
#   stdout/stderr and the -Stop copies carry the launch time. L4-07: DF64_* variables go to the launched child only (the
#   caller's environment is restored, every DF64_* the child gets is set explicitly). Own injector file
#   tmp\df64_test_input_unity_<session>.txt. L4-08: -Stop kills a PID only when Win32_Process shows the expected name, command
#   line and a CreationDate matching launchUtc; a state file whose processes are gone is removed (also on -Start).
#   -TestLauncher <ps1> (TEST ONLY): a stand-in launcher that never opens a game window (skips the published-build checks).
# [2026-10-28] tree collision: -CollisionOverlay <dir>|latest|off (default latest = the collision= line of LATEST_BUILD.txt, none = off)
#   gives the client DF64_COLLISION_OVERLAY=<dir>; -CollisionCatalog <file>|latest (collision_catalog= line, else
#   out\assets_trees_v1\world_collision.bin when it exists) gives DF64_COLLISION_CATALOG (only together with the overlay).
param([switch]$Ocean,[switch]$Waves,[switch]$Plain,[int]$FrontendPort=0,[string]$Token='df64',[switch]$Start,[switch]$OverrideUi,[switch]$Jdwp,[switch]$ManualInput,[switch]$MirrorOnly,[switch]$CpuUi,[string]$Tag='u',[string]$Session='a',[string]$Account='df64dev',[int]$CharacterId=-1,[string]$In,[string]$Text,[string]$Shot,[switch]$Stop,[int]$WaitMs=0,[string]$NativeDir='latest',[string]$PlayerDir='latest',[string]$JavaPatchDir='latest',[string]$TestLauncher='',[string]$CollisionOverlay='latest',[string]$CollisionCatalog='latest',[string]$DisplayMode='',[string]$WindowMode='',[string]$Monitor='',[switch]$DisplayOnce)
$ErrorActionPreference='Stop'
. "$(& { $d = $PSScriptRoot; while ($d -and -not (Test-Path "$d\dfi_paths.ps1")) { $d = Split-Path $d }; $d })\dfi_paths.ps1"
$port=$DfiRebuild64;$L="$port\reports\test_unity\live";New-Item -ItemType Directory -Force $L|Out-Null
if($Session -notmatch '^[A-Za-z0-9_]{1,16}$'){throw 'bad -Session'};if($Tag -notmatch '^[A-Za-z0-9_.-]{1,64}$'){throw 'bad -Tag'}
$state="$port\tmp\unity_session_$Session.json"
$log=if($Session -eq 'a'){"$port\reports\sfmiddleware64_client.log"}else{"$port\reports\sfmiddleware64_client_$Session.log"}
$unimpl="$port\reports\sfmiddleware64_unimplemented.json"
$DF64=@('DF64_TEST_INPUT_FILE','DF64_TEST_LOG_FILE','DF64_TEST_UI2D_DUMP','DF64_UNITY_MIRROR','DF64_RENDER_BACKEND','DF64_UNITY_PLAYER','DF64_UNITY_MIRROR_ONLY','DF64_UNITY_MIRROR_UI','DF64_COLLISION_OVERLAY','DF64_COLLISION_CATALOG')
# launchUtc comes back from ConvertFrom-Json as a UTC DateTime (pwsh 7) or as the ISO string (pwsh 5 / fresh value)
function Utc($v){if($v -is [DateTime]){$v.ToUniversalTime()}else{[DateTime]::Parse([string]$v,[Globalization.CultureInfo]::InvariantCulture,[Globalization.DateTimeStyles]::RoundtripKind).ToUniversalTime()}}
function Stamp($iso){(Utc $iso).ToString('yyyyMMddTHHmmssZ')}
function Verified($procId,[string]$name,$launchUtc,[double]$before,[double]$after,[string]$cmdLike){
  if(-not $procId){return $null}
  $p=Get-CimInstance Win32_Process -Filter "ProcessId=$([int]$procId)" -ErrorAction SilentlyContinue
  if(-not $p -or $p.Name -ne $name -or -not $launchUtc){return $null}
  $t0=Utc $launchUtc
  $d=($p.CreationDate.ToUniversalTime()-$t0).TotalSeconds
  if($d -lt -$before -or $d -gt $after){return $null}
  if($cmdLike -and ($p.CommandLine -notlike $cmdLike)){return $null}
  return $p
}
function SessionProcs($s){
  $lp=Verified $s.launcher 'pwsh.exe' $s.launchUtc 5 15 '*launch_client64*'
  $jp=Verified $s.java 'java.exe' $s.launchUtc 5 90 $(if($s.javaLike){$s.javaLike}else{'*spenefett.SFMainClient*'})
  return @{launcher=$lp;java=$jp}
}
function Archive([string]$f,[string]$suffix){
  if(Test-Path -LiteralPath $f){$st=(Get-Item -LiteralPath $f).LastWriteTimeUtc.ToString('yyyyMMddTHHmmssZ')
    $dst="$L\archived_${st}_$suffix";$n=1;while(Test-Path -LiteralPath $dst){$dst="$L\archived_${st}_${n}_$suffix";$n++}
    try{Move-Item -LiteralPath $f -Destination $dst;Write-Output "archived $f -> $dst"}catch{Write-Output "could not archive $f (in use?): $($_.Exception.Message)";throw}}
}
if($Start){
  if(Test-Path -LiteralPath $state){$old=Get-Content -LiteralPath $state|ConvertFrom-Json;$pp=SessionProcs $old
    if($pp.java -or $pp.launcher){throw "session $Session is still running (tag $($old.tag)); -Stop it first"}
    Remove-Item -LiteralPath $state;Write-Output "removed stale state file $state (its processes are gone)"}
  $pub=@{}
  if($TestLauncher){$ul=[IO.Path]::GetFullPath($TestLauncher);$player="$DfiUnity\TEST_ONLY_no_player\DFMirror.exe"}
  else{
  # 'latest' = the published build in 64bit\UnityClient\LATEST_BUILD.txt (player=, native=, java= lines).
  $lf=if($Waves){"$DfiUnity\WAVES_BUILD.txt"}elseif($Ocean){"$DfiUnity\OCEAN_BUILD.txt"}else{"$DfiUnity\LATEST_BUILD.txt"};if(Test-Path $lf){foreach($ln in Get-Content $lf){if($ln -match '^\s*(\w+)\s*=\s*(.*?)\s*$'){$pub[$Matches[1]]=$Matches[2]}}}
  if($PlayerDir -eq 'latest'){$PlayerDir=$pub['player']};if($NativeDir -eq 'latest'){$NativeDir=$pub['native']};if($JavaPatchDir -eq 'latest'){$JavaPatchDir=if($pub['java']){$pub['java']}else{''}}
  if(-not $NativeDir -or (-not $Plain -and -not $PlayerDir)){throw "no published build: write player=/native= into $lf or pass -PlayerDir/-NativeDir"}
  if($FrontendPort -eq 0){$FrontendPort=if($pub['port']){[int]$pub['port']}else{46000}}
  $unityBin="$port\out\$NativeDir\Release";$player=if($Plain){"$DfiUnity\PLAIN_no_player\DFMirror.exe"}else{"$DfiUnity\Builds\$PlayerDir\DFMirror.exe"}
  foreach($p in @("$unityBin\SFMiddleWare.dll","$unityBin\SFJNIUtils.dll")+$(if($Plain){@()}else{@($player)})){if(-not(Test-Path -LiteralPath $p)){throw "missing $p"}}
  # Launcher variant: identical to launch_client64.ps1 except the native folder (it lives in tools\ because it derives its paths from $PSScriptRoot).
  $ul="$port\tools\launch_client64_unity.ps1"
  $src=(Get-Content -Raw -LiteralPath "$port\tools\launch_client64.ps1").Replace('out\native\Release',"out\$NativeDir\Release")
  if($src.Contains('out\native\Release')-or -not $src.Contains("out\$NativeDir\Release")){throw 'could not derive the unity launcher'}
  # -JavaPatchDir / the pointer's java= (one client, one set of Java files since 2026-10-31): must be the one client class set
  # out\java_client (tools\build_client_java.ps1), which the launcher puts on the classpath itself with -OverrideUi. Any other
  # class folder would shadow classes of the one set (the reason the auction hooks never ran), so it is refused.
  if($JavaPatchDir){$jp=[IO.Path]::GetFullPath((Join-Path $port $JavaPatchDir)).TrimEnd('\');$one=Join-Path $port 'out\java_client'
    if($jp -ne $one){throw "java=$JavaPatchDir is not the one client class set out\java_client (no other class folder may go on the classpath)"}
    if(-not(Test-Path -LiteralPath (Join-Path $jp 'java_client.sha256'))){throw "missing $jp\java_client.sha256 (run tools\build_client_java.ps1)"}
    if(-not $OverrideUi){$OverrideUi=[switch]$true;Write-Output 'java=out\java_client: -OverrideUi switched on (the client class set is only used with it)'}}
  Set-Content -LiteralPath $ul -Value $src -Encoding UTF8
  }
  # tree collision overlay (client: WorldCollision::loadShape reads <overlay>\collision\partial first; off when unset)
  if($CollisionOverlay -eq 'latest'){$CollisionOverlay=if($pub['collision']){Resolve-DfiLegacyPath $pub['collision']}else{'off'}}
  $collOv=$null;$collCat=$null
  if($CollisionOverlay -and $CollisionOverlay -ne 'off'){$collOv=[IO.Path]::GetFullPath($CollisionOverlay)
    if(-not(Test-Path -LiteralPath (Join-Path $collOv 'collision\partial'))){throw "collision overlay $collOv has no collision\partial folder"}
    if($CollisionCatalog -eq 'latest'){$CollisionCatalog=if($pub['collision_catalog']){Resolve-DfiLegacyPath $pub['collision_catalog']}elseif(Test-Path -LiteralPath "$port\out\assets_trees_v1\world_collision.bin"){"$port\out\assets_trees_v1\world_collision.bin"}else{''}}
    if($CollisionCatalog){$collCat=if([IO.Path]::IsPathRooted($CollisionCatalog)){[IO.Path]::GetFullPath($CollisionCatalog)}else{[IO.Path]::GetFullPath((Join-Path $port $CollisionCatalog))};if(-not(Test-Path -LiteralPath $collCat)){throw "missing collision catalog $collCat"}}}
  $launchUtc=[DateTime]::UtcNow.ToString("o");$stamp=Stamp $launchUtc
  $inj="$port\tmp\df64_test_input_unity_$Session.txt"
  Archive $log 'sfmiddleware64.log'
  if($Session -eq 'a'){Archive $unimpl 'unimplemented.json'}
  Set-Content -LiteralPath $inj -Value '' -NoNewline
  # exactly the DF64_* set this client gets (everything else DF64_* is removed for the child)
  $childEnv=@{DF64_UNITY_MIRROR=$(if($Plain){$null}else{'1'});DF64_RENDER_BACKEND='dx11';DF64_UNITY_PLAYER=$(if($Plain){$null}else{$player})
    DF64_UNITY_MIRROR_ONLY=$(if($MirrorOnly){'1'}else{$null});DF64_UNITY_MIRROR_UI=$(if($CpuUi){'cpu'}else{$null})
    DF64_TEST_INPUT_FILE=$(if($ManualInput){$null}else{$inj});DF64_TEST_LOG_FILE=$(if($Session -ne 'a'){$log}else{$null});DF64_TEST_UI2D_DUMP="$L\${Tag}_${stamp}_ui2d_dump.txt"
    DF64_COLLISION_OVERLAY=$collOv;DF64_COLLISION_CATALOG=$collCat}
  # -Ocean: extra client environment from the env= line (KEY=VAL;KEY=VAL)
  if(($Ocean -or $Waves) -and $pub['env']){foreach($kv in ($pub['env'] -split ';')){if($kv -match '^\s*(\w+)\s*=\s*(.*?)\s*$'){$childEnv[$Matches[1]]=$Matches[2]}}}
  if($FrontendPort -eq 0){$FrontendPort=46000}
  $la=@('-NoProfile','-File',$ul,'-Mode','Client','-Account',$Account,'-CharacterId',$CharacterId,'-FrontendPort',$FrontendPort,'-Token',$Token)
  # [2026-10-31] the launcher's own -NativeDir (default native_display2) overrides its out\native\Release line, so the
  # replacement above alone loaded native_display2 for every session since 2026-10-30: pass the pointer's native= explicitly
  if(-not $TestLauncher -and $NativeDir){$la+=@('-NativeDir',$NativeDir)};if($OverrideUi){$la+='-OverrideUi'};if($Jdwp){$la+='-Jdwp'}
  # display options (2026-10-30, tools\launch_client64.ps1 header): -DisplayMode windowed|resizable|maximized|borderless|fullscreen -WindowMode WxH[@Hz]|native -Monitor N; -DisplayOnce = not saved
  if($DisplayMode){$la+=@('-DisplayMode',$DisplayMode)};if($WindowMode){$la+=@('-WindowMode',$WindowMode)};if($Monitor){$la+=@('-Monitor',$Monitor)};if($DisplayOnce){$la+='-DisplayOnce'}
  $saved=@{};foreach($e in @(Get-ChildItem env: | Where-Object{$_.Name -like 'DF64_*'})){$saved[$e.Name]=$e.Value;Remove-Item "env:$($e.Name)"}
  try{
    foreach($k in $childEnv.Keys){if($null -ne $childEnv[$k]){Set-Item "env:$k" $childEnv[$k]}}
    $p=Start-Process -FilePath pwsh -ArgumentList $la -WorkingDirectory $port -RedirectStandardOutput "$L\${Tag}_${stamp}_stdout.log" -RedirectStandardError "$L\${Tag}_${stamp}_stderr.log" -PassThru -WindowStyle Hidden
  }finally{
    foreach($k in $DF64+@($childEnv.Keys)){Remove-Item "env:$k" -ErrorAction SilentlyContinue}
    foreach($k in $saved.Keys){Set-Item "env:$k" $saved[$k]}
  }
  $java=$null;for($i=0;$i -lt 30 -and -not $java;$i++){Start-Sleep 1;$java=Get-CimInstance Win32_Process -Filter "Name='java.exe' AND ParentProcessId=$($p.Id)"}
  if(-not $java){Write-Output 'java did not start';Get-Content "$L\${Tag}_${stamp}_stderr.log" -ErrorAction SilentlyContinue;exit 2}
  @{tag=$Tag;launcher=$p.Id;java=$java.ProcessId;launchUtc=$launchUtc;stamp=$stamp;inj=$inj;log=$log;player=$player;manualInput=[bool]$ManualInput;mirrorOnly=[bool]$MirrorOnly;cpuUi=[bool]$CpuUi;collisionOverlay=$collOv;collisionCatalog=$collCat}|ConvertTo-Json|Set-Content $state;Write-Output "started java $($java.ProcessId) tag $Tag port $FrontendPort token $Token plain=$([bool]$Plain) mirror=$(if($MirrorOnly){'only'}else{'side-by-side'}) ui=$(if($CpuUi){'cpu'}else{'shared'}) collision=$(if($collOv){$collOv}else{'original'})$(if($collCat){" catalog=$collCat"})";exit 0
}
if(-not(Test-Path -LiteralPath $state)){throw "no session $Session ($state missing)"}
$s=Get-Content -LiteralPath $state|ConvertFrom-Json
$inj=if($s.inj){$s.inj}else{"$port\tmp\df64_test_input_$Session.txt"}   # state files written before audit3
if($s.log){$log=$s.log}
$stamp=if($s.stamp){$s.stamp}elseif($s.launchUtc){Stamp $s.launchUtc}else{'nolaunch'}
if(($In -or $Text) -and $s.manualInput){throw "Manual-input client: use physical keyboard/mouse. Injection is disabled."}
if($In -or $Text){& "$port\tools\window_probe.ps1" -ProcessId $s.java -Refocus | Out-Null;Start-Sleep -Milliseconds 150}
if($In){foreach($c in ($In -split ';')){Add-Content -LiteralPath $inj -Value $c.Trim();Start-Sleep -Milliseconds 120}}
if($Text){foreach($ch in $Text.ToCharArray()){Add-Content -LiteralPath $inj -Value ("char "+[int]$ch);Start-Sleep -Milliseconds 60}}
if($WaitMs){Start-Sleep -Milliseconds $WaitMs}
if($Shot){& "$port\tools\window_probe.ps1" -ProcessId $s.java -Shot "$L\$($s.tag)_$Shot.png"}
if($Stop){
  $pp=SessionProcs $s
  $jpid=if($pp.java){$pp.java.ProcessId}else{$null}
  if($pp.java){Stop-Process -Id $jpid -Force -ErrorAction SilentlyContinue;Start-Sleep 1;Write-Output "stopped java $jpid"}
  elseif($s.java){Write-Output "java $($s.java): not running or not this session's process (name/start time/command line differ) - left alone"}
  $pp=SessionProcs $s
  if($pp.launcher){Stop-Process -Id $pp.launcher.ProcessId -Force -ErrorAction SilentlyContinue;Start-Sleep 1;Write-Output "stopped launcher $($pp.launcher.ProcessId)"}
  elseif($s.launcher){Write-Output "launcher $($s.launcher): not running or not this session's process - left alone"}
  # A leftover mirror player is stopped only when it is a child of THIS session's verified client JVM and has the published-build path.
  if($jpid){Get-CimInstance Win32_Process -Filter "Name='DFMirror.exe' AND ParentProcessId=$jpid" -ErrorAction SilentlyContinue|
    Where-Object{$_.ExecutablePath -like "$DfiUnity\Builds\Build*\DFMirror.exe"}|ForEach-Object{Stop-Process -Id $_.ProcessId -Force -ErrorAction SilentlyContinue;Write-Output "stopped mirror player $($_.ProcessId)"}}
  if(Test-Path -LiteralPath $log){Copy-Item -LiteralPath $log "$L\$($s.tag)_${stamp}_sfmiddleware64.log"}
  if(Test-Path -LiteralPath $unimpl){Copy-Item -LiteralPath $unimpl "$L\$($s.tag)_${stamp}_unimplemented.json"}
  Get-ChildItem "$port\reports\hs_err_pid*.log" -ErrorAction SilentlyContinue|ForEach-Object{Move-Item $_.FullName $L -Force;Write-Output "JVM crash log $($_.Name)"}
  Remove-Item -LiteralPath $state;Write-Output 'stopped'
}
