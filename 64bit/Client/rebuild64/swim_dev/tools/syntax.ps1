# Syntax/semantic check of ONE swim_dev source file (cl /Zs: parses and type-checks, writes no object file).
# Same include order and warning flags as swim_dev\CMakeLists.txt. Needs the integration check copies in
# out\icheck (run tools\integrate.ps1 once). Safe to run concurrently; never builds or runs anything else.
#   powershell -File rebuild64\swim_dev\tools\syntax.ps1 src\mount_requests.cpp
param([Parameter(Mandatory)][string]$File)
$ErrorActionPreference = 'Stop'
$own = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
$port = (Resolve-Path (Join-Path $own '..')).Path
. "$(& { $d = $PSScriptRoot; while ($d -and -not (Test-Path "$d\dfi_paths.ps1")) { $d = Split-Path $d }; $d })\dfi_paths.ps1"
$env:TEMP = "$DfiRebuild64\tmp"; $env:TMP = $env:TEMP
$vs = Get-DfiVsRoot; if (-not $vs) { throw 'Visual Studio 2022 Build Tools not found: set DFI_VS_ROOT in dfi.local.env (see dfi.local.env.example)' }
$vcvars = Join-Path $vs 'VC\Auxiliary\Build\vcvars64.bat'
$src = if ([IO.Path]::IsPathRooted($File)) { $File } else { Join-Path $own $File }
$inc = @("$own\out\icheck\native\middleware", "$own\out\icheck\native", "$own\src", "$port\native\middleware", "$port\native",
         "$port\out\generated", "$port\toolchain\jdk8\include", "$port\toolchain\jdk8\include\win32", "$port\visual_dev\src") |
       ForEach-Object { '/I"' + $_ + '"' }
$cmd = "`"$vcvars`" >nul && cl /nologo /Zs /std:c++17 /EHsc /W4 /WX /permissive- /DUNICODE /D_UNICODE /DWIN32_LEAN_AND_MEAN /DNOMINMAX `"/DDF64_PORT_DIR=\`"" + $port.Replace('\', '/') + "\`"`" " +($inc -join ' ') + " `"$src`""
cmd /c $cmd
if ($LASTEXITCODE -ne 0) { throw "syntax check failed: $File" }
Write-Output "syntax ok: $File"
