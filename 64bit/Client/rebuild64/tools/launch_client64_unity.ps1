# Launcher for the x64 client (PLAYABLE_DESIGN.md chunk A "Launcher"). NOT run by the build; nothing in the build calls it.
# Opens a visible game window. Isolation (audited 2026-10-24):
#   - java.exe of the private Temurin 8u472 x64 JDK in rebuild64\toolchain\jdk8 (no system Java, no downloads);
#   - classes: 64bit\Client\Build\All\test1048.jar; out\java_compat (jtq shutdown fix) always first; with -OverrideUi the
#     ONE client class set out\java_client between them (tools\build_client_java.ps1 from Source\override_ui\src: New UI,
#     admin tools for staff accounts, fixes - one client, one set of Java files since 2026-10-31). Every class is in one
#     folder only (tests\ClassPathDuplicateTest). -ClassPathOnly prints the classpath and exits (used by the build's
#     LauncherClassPathTest / ClassPathDuplicateTest; starts nothing).
#   - natives: rebuild64\out\native_unity37\Release (SFMiddleWare.dll, SFJNIUtils.dll), config standalone.xml/client.xml there;
#   - data: 64bit\Client\data\dev\dfdata through the natives; outputs: rebuild64\reports, rebuild64\tmp, rebuild64\userdata;
#   - no path into the 32-bit main build (32bit\). -Mode Standalone: no network endpoint.
#   - -Mode Client (chunk E, NETWORK_SPEC.md 1.4): this script is the lobby launcher. It creates SFLOBBY_LOGININFO_DATA
#     (272 bytes) + SFLOBBY_LOGININFO_EVENT, fills them for the PRIVATE Frontend 127.0.0.1:<FrontendPort> (loopback only, hard
#     check), account -Account, CharacterID -CharacterId (default: the first character of the account in
#     64bit\Server\server\state\accounts\accounts.properties, 0 = character creation) and the dev password read from
#     <DFI_SECRETS_DIR>\df64_dev_password.txt (written by private_stack.ps1; never printed, never on a command line), then runs run(1) and keeps
#     the mapping open until java exits.
#   - Display options (2026-10-30; the 32-bit launcher's names display_mode / window_mode, plus monitor):
#       -DisplayMode windowed|resizable|maximized|borderless|fullscreen   (maximized = resizable window started maximized; fullscreen = exclusive display mode)
#       -WindowMode  WxH | WxH@Hz | native                       (borderless is always the monitor size)
#       -Monitor     0 = primary | N = Windows display number (Settings > Display > Identify)
#     Given values are saved in rebuild64\userdata\display.properties and used by every later start (the client also saves
#     its Alt+Enter switch and a resized window there); -DisplayOnce applies them to this launch only (env DF64_DISPLAY_MODE /
#     DF64_WINDOW_MODE / DF64_MONITOR) without saving. Needs a native_unity26 or newer SFMiddleWare.dll (older ones ignore it).
param([ValidateSet('Standalone','Client')][string]$Mode='Standalone',[switch]$OverrideUi,[switch]$Jdwp,[switch]$NoVendorShim,[switch]$ClassPathOnly,
      [string]$Account='df64dev',[int]$CharacterId=-1,[string]$FrontendHost='127.0.0.1',[int]$FrontendPort=46000,[string]$Token='df64',
      [ValidateSet('','windowed','resizable','maximized','borderless','fullscreen')][string]$DisplayMode='',[string]$WindowMode='',[string]$Monitor='',[switch]$DisplayOnce,[string]$NativeDir='native_display2',[switch]$ListDisplayModes)
$ErrorActionPreference='Stop'
# -ListDisplayModes: prints JSON for a launcher's resolution lists and exits (starts nothing). Per monitor (number 0 = the
# primary entry first, then every display by its Windows number): native size, the standard landscape window sizes that fit
# (windowed / resizable), and the landscape modes the monitor offers (exclusive fullscreen, highest refresh each).
if($ListDisplayModes){
    Add-Type -AssemblyName System.Windows.Forms
    Add-Type @'
using System;using System.Runtime.InteropServices;
public static class DfiModes{[StructLayout(LayoutKind.Sequential,CharSet=CharSet.Unicode)] public struct DEVMODE{[MarshalAs(UnmanagedType.ByValTStr,SizeConst=32)]public string n;public short a,b,size,extra;public int fields;public int x,y;public int orient,fixedout;public short color,duplex,yres,tt,coll;[MarshalAs(UnmanagedType.ByValTStr,SizeConst=32)]public string form;public short lp;public int bpp,w,h,flags,freq;public int i1,i2,i3,i4,i5,i6,i7,i8;}
[DllImport("user32.dll",CharSet=CharSet.Unicode)] public static extern bool EnumDisplaySettingsW(string dev,int i,ref DEVMODE d);}
'@
    $standard=@('1280x720','1280x800','1366x768','1440x900','1600x900','1680x1050','1920x1080','1920x1200','2560x1080','2560x1440','2560x1600','3440x1440','3840x1600','3840x2160','5120x1440','5120x2160','7680x4320')
    $out=foreach($sc in [System.Windows.Forms.Screen]::AllScreens){
        $num=if($sc.DeviceName -match '(\d+)$'){[int]$Matches[1]}else{0}
        $cur=New-Object DfiModes+DEVMODE;$cur.size=[Runtime.InteropServices.Marshal]::SizeOf($cur);[void][DfiModes]::EnumDisplaySettingsW($sc.DeviceName,-1,[ref]$cur)
        $modes=@{};for($i=0;;$i++){$d=New-Object DfiModes+DEVMODE;$d.size=[Runtime.InteropServices.Marshal]::SizeOf($d);if(-not [DfiModes]::EnumDisplaySettingsW($sc.DeviceName,$i,[ref]$d)){break}
            if($d.bpp -eq 32 -and $d.w -gt $d.h -and $d.w -ge 1024){$k="$($d.w)x$($d.h)";if(-not $modes.ContainsKey($k) -or $modes[$k] -lt $d.freq){$modes[$k]=$d.freq}}}
        $wa=$sc.WorkingArea
        [ordered]@{monitor=$(if($sc.Primary){0}else{$num});display=$num;device=$sc.DeviceName;primary=$sc.Primary;native="$($cur.w)x$($cur.h)";refresh=$cur.freq;landscape=($cur.w -gt $cur.h)
            windowed=@($standard|Where-Object{$p=$_ -split 'x';[int]$p[0] -lt $wa.Width -and [int]$p[1] -lt $wa.Height})
            fullscreen=@($modes.Keys|Sort-Object {[int]($_ -split 'x')[0]*[int]($_ -split 'x')[1]} -Descending|ForEach-Object{"$_@$($modes[$_])"})}
    }
    @($out|Sort-Object {-not $_.primary},{$_.display})|ConvertTo-Json -Depth 4;exit 0
}
. "$(& { $d = $PSScriptRoot; while ($d -and -not (Test-Path "$d\dfi_paths.ps1")) { $d = Split-Path $d }; $d })\dfi_paths.ps1"
$port=[IO.Path]::GetFullPath($PSScriptRoot+'\..')
if($port -ne $DfiRebuild64){throw "This launcher is restricted to the isolated workspace ($DfiRebuild64)."}
$root=Split-Path $port -Parent
$java=Join-Path $port 'toolchain\jdk8\bin\java.exe'
$bin=Join-Path $port 'out\native_unity37\Release'
# -NativeDir <name>: natives from out\<name>\Release (default native_display2 = the Classic build with the display options, runtime root and any Frontend; native_display = the build before; "native" = the old out\native build)
if($NativeDir){if($NativeDir -notmatch '^native[A-Za-z0-9_]*$'){throw 'bad -NativeDir'};$bin=Join-Path $port "out\$NativeDir\Release"}
foreach($p in @($java,(Join-Path $bin 'SFMiddleWare.dll'),(Join-Path $bin 'SFJNIUtils.dll'),(Join-Path $root 'Build\All\test1048.jar'))){if(-not(Test-Path -LiteralPath $p)){throw "missing $p"}}
$tmp=Join-Path $port 'tmp';New-Item -ItemType Directory -Force -Path $tmp,(Join-Path $port 'reports'),(Join-Path $port 'userdata')|Out-Null
$env:TEMP=$tmp;$env:TMP=$tmp;$env:SFBASE=$root
$env:JAVA_TOOL_OPTIONS=$null;$env:_JAVA_OPTIONS=$null;$env:JDK_JAVA_OPTIONS=$null
$cp=Join-Path $root 'Build\All\test1048.jar'
if($OverrideUi){
    # the one client class set (New UI + admin tools + fixes), built by rebuild64\tools\build_client_java.ps1
    $clientJava=Join-Path $port 'out\java_client'
    foreach($name in @('fr.class','gze.class','em.class','DfAdminWindow.class','java_client.sha256')){if(-not(Test-Path -LiteralPath (Join-Path $clientJava $name))){throw 'client Java set missing; run rebuild64\tools\build_client_java.ps1 first.'}}
    $cp=$clientJava+';'+$cp
}
# Only the audited original shutdown iteration sites differ from the copied JAR.
$compat=Join-Path $port 'out\java_compat'
foreach($name in @('jtq.class','df64\ModuleShutdownSnapshot.class')){if(-not(Test-Path -LiteralPath (Join-Path $compat $name))){throw 'Java compatibility layer missing; run rebuild64\build.ps1 first.'}}
if(Test-Path -LiteralPath (Join-Path $compat 'gze.class')){throw 'stale out\java_compat\gze.class (it needs override_ui); rerun rebuild64\build.ps1'}
$cp=$compat+';'+$cp
$main=if($Mode -eq 'Client'){'spenefett.SFMainClient'}else{'spenefett.SFMainStandalone'}
$dbg=@();if($Jdwp){$dbg=@('-agentlib:jdwp=transport=dt_socket,server=y,suspend=n,address=127.0.0.1:8787')}   # test phase: debugger on loopback only
# Vendor shim (tools\java\df64\VendorCompatMain, built by build.ps1 into out\java_launcher): restores XStream's Sun
# reflection provider as on the original bundled Sun VM. -NoVendorShim runs the original main class directly.
$shim=Join-Path $port 'out\java_launcher'
if(-not $NoVendorShim -and (Test-Path -LiteralPath (Join-Path $shim 'df64\VendorCompatMain.class'))){$cp=$shim+';'+$cp;$entry=@('df64.VendorCompatMain',$main)}else{$entry=@($main)}
if($ClassPathOnly){Write-Output $cp;exit 0}
# Display options: validated, then saved (remembered) or given to this launch only.
if($WindowMode -and $WindowMode -notmatch '^(native|\d{3,5}x\d{3,5}(@\d{2,3})?)$'){throw "bad -WindowMode '$WindowMode' (WxH, WxH@Hz or native)"}
if($WindowMode -match '^(\d+)x(\d+)' -and [int]$Matches[2] -gt [int]$Matches[1]){throw "portrait size '$WindowMode' not supported (landscape only)"}
if($Monitor -and $Monitor -notmatch '^\d{1,2}$'){throw "bad -Monitor '$Monitor' (0 = primary, N = display number)"}
foreach($k in 'DF64_DISPLAY_MODE','DF64_WINDOW_MODE','DF64_MONITOR'){Remove-Item "env:$k" -ErrorAction SilentlyContinue}
if($DisplayMode -or $WindowMode -or $Monitor){
    if($DisplayOnce){if($DisplayMode){$env:DF64_DISPLAY_MODE=$DisplayMode};if($WindowMode){$env:DF64_WINDOW_MODE=$WindowMode};if($Monitor){$env:DF64_MONITOR=$Monitor}
        Write-Output "display (this launch only): $DisplayMode $WindowMode $(if($Monitor){"monitor $Monitor"})"}
    else{
        $df=Join-Path $port 'userdata\display.properties';$kv=[ordered]@{display_mode='windowed';window_mode='1600x900';monitor='0'}
        if(Test-Path -LiteralPath $df){foreach($ln in Get-Content -LiteralPath $df){if($ln -match '^\s*(display_mode|window_mode|monitor)\s*=\s*(.*?)\s*$'){$kv[$Matches[1]]=$Matches[2]}}}
        if($DisplayMode){$kv.display_mode=$DisplayMode};if($WindowMode){$kv.window_mode=$WindowMode};if($Monitor){$kv.monitor=$Monitor}
        $txt=@('# 64-bit client display settings (written by tools\launch_client64.ps1 and by the client: Alt+Enter, resizable window size)',
               '# display_mode = windowed | resizable | maximized | borderless | fullscreen ; window_mode = WxH[@Hz] | native ; monitor = 0 (primary) | Windows display number')+@($kv.Keys|ForEach-Object{"$_=$($kv[$_])"})
        Set-Content -LiteralPath $df -Value $txt -Encoding ASCII
        Write-Output "display: $($kv.display_mode) $($kv.window_mode) monitor $($kv.monitor) (saved in userdata\display.properties)"
        # As the 32-bit launcher (launcher\dflaunch.py patch_persistence_file): the game's own Video Options keys
        # MEMBER_VIDEO_RESOLUTION (WxH@Hz) / MEMBER_VIDEO_FULLSCREEN in the private userdata\gui_manager_persistence.xml show
        # the chosen size; written whole through a temp file, a torn or unparsable file is left alone.
        try{
            $gp=Join-Path $port 'userdata\gui_manager_persistence.xml'
            if(Test-Path -LiteralPath $gp){
                Add-Type -AssemblyName System.Windows.Forms
                $scr=[System.Windows.Forms.Screen]::PrimaryScreen;if($kv.monitor -ne '0'){foreach($x in [System.Windows.Forms.Screen]::AllScreens){if($x.DeviceName -match "(\d+)$" -and $Matches[1] -eq $kv.monitor){$scr=$x}}}
                if($kv.display_mode -eq 'borderless' -or $kv.window_mode -eq 'native'){$w=$scr.Bounds.Width;$h=$scr.Bounds.Height;$hz=60}
                elseif($kv.window_mode -match '^(\d+)x(\d+)(@(\d+))?$'){$w=[int]$Matches[1];$h=[int]$Matches[2];$hz=if($Matches[4]){[int]$Matches[4]}else{60}}
                $t=[IO.File]::ReadAllText($gp)
                $t2=[regex]::Replace($t,'(<MEMBER_VIDEO_RESOLUTION>\s*<Value Value=")[^"]*(")',"`${1}${w}x${h}@${hz}`${2}",1)
                $t2=[regex]::Replace($t2,'(<MEMBER_VIDEO_FULLSCREEN>\s*<Value Value=")[^"]*(")',"`${1}$(if($kv.display_mode -eq 'fullscreen'){'true'}else{'false'})`${2}",1)
                if($w -and $t2 -ne $t){[void]([xml]$t2);if(-not(Test-Path -LiteralPath "$gp.orig")){Copy-Item -LiteralPath $gp "$gp.orig"}
                    [IO.File]::WriteAllText("$gp.launcher.tmp",$t2);Move-Item -LiteralPath "$gp.launcher.tmp" $gp -Force}
            }
        }catch{Write-Output "video options not updated: $($_.Exception.Message)"}
    }
}
# [audit3 L4-17] Java 6 (32-bit client) sorted with the legacy merge sort; TimSort on Java 8 throws on inconsistent comparators.
$jargs=$dbg+@('-Xms1024m','-Xmx2048m','-XX:-UsePerfData','-Djava.util.Arrays.useLegacyMergeSort=true',"-Djava.io.tmpdir=$tmp","-XX:ErrorFile=$port\reports\hs_err_pid%p.log","-Djava.library.path=$bin",'-cp',$cp)+$entry
$lobby=$null;$lobbyEvent=$null
if($Mode -eq 'Client'){
    if($FrontendHost -ne '127.0.0.1'){throw 'Client mode is restricted to the private loopback Frontend 127.0.0.1'}
    if($FrontendPort -lt 1 -or $FrontendPort -gt 65535){throw 'bad Frontend port'}
    if($Account -notmatch '^[A-Za-z0-9_]{1,63}$'){throw 'account name must be 1..63 ASCII letters/digits/_'}
    if($CharacterId -lt 0){
        $CharacterId=0
        $acc=Join-Path $DfiServer64 'server\state\accounts\accounts.properties'
        if(Test-Path -LiteralPath $acc){
            $line=Select-String -LiteralPath $acc -Pattern ("^account\."+[regex]::Escape($Account)+"\.characters=(.*)$")|Select-Object -First 1
            if($line){$first=($line.Matches[0].Groups[1].Value -split '[,; ]')|Where-Object{$_ -match '^\d+$'}|Select-Object -First 1;if($first){$CharacterId=[int]$first}}
        }
    }
    $pwFile=Join-Path $DfiSecrets 'df64_dev_password.txt'
    if(-not(Test-Path -LiteralPath $pwFile)){throw "missing $pwFile (64bit\Server\server\private_stack.ps1 start generates it; DFI_SECRETS_DIR moves it)"}
    $b=New-Object byte[] 272
    $put32={param($o,[uint32]$v)[BitConverter]::GetBytes($v).CopyTo($b,$o)}
    & $put32 0 0x00010000;& $put32 4 1;& $put32 8 ([uint32]$CharacterId)
    $b[0x10]=2;$b[0x12]=[byte](($FrontendPort -shr 8) -band 0xff);$b[0x13]=[byte]($FrontendPort -band 0xff)
    $b[0x14]=127;$b[0x15]=0;$b[0x16]=0;$b[0x17]=1;& $put32 0x18 ([uint32]$FrontendPort)
    [Text.Encoding]::ASCII.GetBytes($Token.Substring(0,[Math]::Min(40,$Token.Length))).CopyTo($b,0x1c)
    [Text.Encoding]::ASCII.GetBytes($Account).CopyTo($b,0x48)
    $pw=[IO.File]::ReadAllText($pwFile).Trim();$pwb=[Text.Encoding]::ASCII.GetBytes($pw);$pw=$null
    if($pwb.Length -gt 67){throw 'dev password too long for the lobby block'}
    $pwb.CopyTo($b,0xcc);[Array]::Clear($pwb,0,$pwb.Length)
    try{$lobby=[IO.MemoryMappedFiles.MemoryMappedFile]::CreateNew('SFLOBBY_LOGININFO_DATA',0x110)}catch{throw 'SFLOBBY_LOGININFO_DATA already exists (another launcher or client owns it)'}
    $view=$lobby.CreateViewAccessor();$view.WriteArray(0,$b,0,272);$view.Dispose();[Array]::Clear($b,0,$b.Length)
    $created=$false;$lobbyEvent=New-Object Threading.EventWaitHandle($false,[Threading.EventResetMode]::ManualReset,'SFLOBBY_LOGININFO_EVENT',[ref]$created)
    if(-not $created){$lobby.Dispose();throw 'SFLOBBY_LOGININFO_EVENT already exists'}
    Write-Output "lobby: account $Account, CharacterID $CharacterId, Frontend 127.0.0.1:$FrontendPort"
}
Push-Location -LiteralPath $port
try{
    if(-not $lobby){& $java @jargs;exit $LASTEXITCODE}
    # Client mode: keep the lobby block until the client signals SFLOBBY_LOGININFO_EVENT ("block consumed", 00a46fc0) or
    # exits, then close it (NETWORK_SPEC.md 1.4 step 4), so another private client can be launched afterwards.
    $argLine=($jargs|ForEach-Object{if($_ -match '[\s"]'){'"'+($_ -replace '"','\"')+'"'}else{$_}}) -join ' '
    $proc=Start-Process -FilePath $java -ArgumentList $argLine -NoNewWindow -PassThru
    while(-not $proc.HasExited){
        if($lobbyEvent -and $lobbyEvent.WaitOne(500)){$lobbyEvent.Dispose();$lobbyEvent=$null;$lobby.Dispose();$lobby=$null;Write-Output 'lobby block consumed by the client; released'}
        elseif(-not $lobbyEvent){$proc.WaitForExit(1000)|Out-Null}
    }
    $proc.WaitForExit();exit $proc.ExitCode
}finally{Pop-Location;if($lobbyEvent){$lobbyEvent.Dispose()};if($lobby){$lobby.Dispose()}}

