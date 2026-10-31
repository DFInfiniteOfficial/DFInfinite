# Test-phase helper (rebuild64 only): screenshot and synthetic input for the visible x64 client window.
# No network, no paths outside rebuild64. Usage:
#   window_probe.ps1 -ProcessId <java pid> -Shot <png>              screenshot of the process's top-level window
#   window_probe.ps1 -ProcessId <pid> -Key W -HoldMs 3000           foreground the window, hold a key (scan-code SendInput)
#   window_probe.ps1 -ProcessId <pid> -Info                         window title/rect
param([int]$ProcessId,[string]$Shot,[string]$Key,[int]$HoldMs=1000,[switch]$Info,[switch]$Refocus,[string]$Click,[string]$ClickAt)
$ErrorActionPreference='Stop'
. "$(& { $d = $PSScriptRoot; while ($d -and -not (Test-Path "$d\dfi_paths.ps1")) { $d = Split-Path $d }; $d })\dfi_paths.ps1"
Add-Type -AssemblyName System.Drawing
Add-Type @'
using System;using System.Runtime.InteropServices;using System.Text;
public static class W64 {
  public delegate bool EnumProc(IntPtr h, IntPtr l);
  [DllImport("user32.dll")] public static extern bool EnumWindows(EnumProc p, IntPtr l);
  [DllImport("user32.dll")] public static extern uint GetWindowThreadProcessId(IntPtr h, out uint pid);
  [DllImport("user32.dll")] public static extern bool IsWindowVisible(IntPtr h);
  [DllImport("user32.dll")] public static extern int GetWindowText(IntPtr h, StringBuilder s, int n);
  [DllImport("user32.dll")] public static extern bool GetWindowRect(IntPtr h, out RECT r);
  [DllImport("user32.dll")] public static extern bool GetClientRect(IntPtr h, out RECT r);
  [DllImport("user32.dll")] public static extern bool ClientToScreen(IntPtr h, ref POINT p);
  [DllImport("user32.dll")] public static extern bool SetForegroundWindow(IntPtr h);
  [DllImport("user32.dll")] public static extern bool ShowWindow(IntPtr h, int c);
  [DllImport("user32.dll")] public static extern IntPtr GetForegroundWindow();
  [DllImport("user32.dll")] public static extern uint MapVirtualKey(uint c, uint t);
  [DllImport("user32.dll")] public static extern void keybd_event(byte vk, byte scan, uint flags, UIntPtr extra);
  [DllImport("user32.dll")] public static extern bool PrintWindow(IntPtr h, IntPtr hdc, uint flags);
  [DllImport("user32.dll")] public static extern bool SetCursorPos(int x, int y);
  [DllImport("user32.dll")] public static extern void mouse_event(uint f, int dx, int dy, uint d, UIntPtr e);
  [StructLayout(LayoutKind.Sequential)] public struct CURSORINFO { public int cbSize; public int flags; public IntPtr hCursor; public POINT pt; }
  [DllImport("user32.dll")] public static extern bool GetCursorInfo(ref CURSORINFO ci);
  [DllImport("user32.dll")] public static extern bool DrawIcon(IntPtr hdc, int x, int y, IntPtr icon);
  [StructLayout(LayoutKind.Sequential)] public struct RECT { public int L, T, R, B; }
  [StructLayout(LayoutKind.Sequential)] public struct POINT { public int X, Y; }
  public static IntPtr Find(uint pid){ IntPtr found=IntPtr.Zero; EnumWindows((h,l)=>{ uint p; GetWindowThreadProcessId(h,out p); if(p==pid && IsWindowVisible(h)){ found=h; return false;} return true; }, IntPtr.Zero); return found; }
}
'@
$h=[W64]::Find([uint32]$ProcessId)
if($h -eq [IntPtr]::Zero){Write-Output "no visible window for pid $ProcessId";exit 2}
$sb=New-Object Text.StringBuilder 256;[void][W64]::GetWindowText($h,$sb,256)
$cr=New-Object W64+RECT;[void][W64]::GetClientRect($h,[ref]$cr)
$pt=New-Object W64+POINT;[void][W64]::ClientToScreen($h,[ref]$pt)
if($Info){Write-Output ("hwnd=0x{0:x} title='{1}' client={2}x{3} at {4},{5}" -f $h.ToInt64(),$sb,$cr.R,$cr.B,$pt.X,$pt.Y)}
if($Refocus){[void][W64]::ShowWindow($h,6);Start-Sleep -Milliseconds 800;[void][W64]::ShowWindow($h,9);[W64]::keybd_event(0x12,0,0,[UIntPtr]::Zero);[W64]::keybd_event(0x12,0,2,[UIntPtr]::Zero);[void][W64]::SetForegroundWindow($h);Start-Sleep -Milliseconds 800;Write-Output "refocused: $([W64]::GetForegroundWindow() -eq $h)"}
if($ClickAt){$xy=$ClickAt -split ',';if($xy.Count -ne 2 -or [int]$xy[0] -lt 0 -or [int]$xy[0] -ge $cr.R -or [int]$xy[1] -lt 0 -or [int]$xy[1] -ge $cr.B){throw 'ClickAt must be client x,y'};if(-not $Click){$Click='left'}}
if($Click){[void][W64]::SetForegroundWindow($h);Start-Sleep -Milliseconds 200;if($ClickAt){[void][W64]::SetCursorPos($pt.X+[int]$xy[0],$pt.Y+[int]$xy[1])}else{[void][W64]::SetCursorPos($pt.X+[int]($cr.R/2),$pt.Y+[int]($cr.B/2))};Start-Sleep -Milliseconds 100
  if($Click -eq 'right'){[W64]::mouse_event(0x8,0,0,0,[UIntPtr]::Zero);Start-Sleep -Milliseconds 80;[W64]::mouse_event(0x10,0,0,0,[UIntPtr]::Zero)}else{[W64]::mouse_event(0x2,0,0,0,[UIntPtr]::Zero);Start-Sleep -Milliseconds 80;[W64]::mouse_event(0x4,0,0,0,[UIntPtr]::Zero)}
  Write-Output "clicked $Click; foreground ok: $([W64]::GetForegroundWindow() -eq $h)"}
if($Shot -or $Key){[void][W64]::ShowWindow($h,9);[W64]::keybd_event(0x12,0,0,[UIntPtr]::Zero);[W64]::keybd_event(0x12,0,2,[UIntPtr]::Zero);[void][W64]::SetForegroundWindow($h);Start-Sleep -Milliseconds 500;Write-Output "foreground: $([W64]::GetForegroundWindow() -eq $h)"}
if($Key){
  $named=@{SPACE=0x20;SHIFT=0x10;CTRL=0x11;LEFT=0x25;UP=0x26;RIGHT=0x27;DOWN=0x28;ESC=0x1b;TAB=0x09;ENTER=0x0d}
  if($named.ContainsKey($Key.ToUpper())){$vk=[byte]$named[$Key.ToUpper()]}else{$vk=[byte][char]$Key.ToUpper()};$scan=[byte][W64]::MapVirtualKey($vk,0)
  [W64]::keybd_event($vk,$scan,0,[UIntPtr]::Zero);Start-Sleep -Milliseconds $HoldMs;[W64]::keybd_event($vk,$scan,2,[UIntPtr]::Zero)
  Write-Output "held $Key (vk $vk scan $scan) for $HoldMs ms; foreground ok: $([W64]::GetForegroundWindow() -eq $h)"
}
if($Shot){
  $w=[Math]::Max(1,$cr.R);$hh=[Math]::Max(1,$cr.B)
  $bmp=New-Object Drawing.Bitmap $w,$hh;$g=[Drawing.Graphics]::FromImage($bmp)
  $g.CopyFromScreen($pt.X,$pt.Y,0,0,(New-Object Drawing.Size $w,$hh))
  $ci=New-Object W64+CURSORINFO;$ci.cbSize=[Runtime.InteropServices.Marshal]::SizeOf($ci)   # cursor overlay (CopyFromScreen omits it)
  if([W64]::GetCursorInfo([ref]$ci)){Write-Output ("cursor showing={0} handle=0x{1:x} at {2},{3}" -f ($ci.flags -band 1),$ci.hCursor.ToInt64(),($ci.pt.X-$pt.X),($ci.pt.Y-$pt.Y))
    if(($ci.flags -band 1) -and $ci.hCursor -ne [IntPtr]::Zero){$hdc=$g.GetHdc();[void][W64]::DrawIcon($hdc,$ci.pt.X-$pt.X,$ci.pt.Y-$pt.Y,$ci.hCursor);$g.ReleaseHdc($hdc)}}
  $g.Dispose()
  $full=[IO.Path]::GetFullPath($Shot);if(-not $full.StartsWith("$DfiRebuild64\")){throw 'screenshots go under rebuild64'}
  $bmp.Save($full,[Drawing.Imaging.ImageFormat]::Png);$bmp.Dispose();Write-Output "saved $full ($w x $hh) title='$sb'"
}
