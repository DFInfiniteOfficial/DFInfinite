# Deploy the 64-bit PUBLIC server to the VPS (2026-10-30). Runs on the Windows dev PC; every step is a separate switch so the
# owner runs (and sees) each one. Nothing here runs unless asked; there is no default action.
#   .\deploy64.ps1 -Bundle <dfi64_full_*.tar.gz> -Upload     copy the bundle to the VPS (/tmp) and sync the signed 64-bit client
#                                                           package (64bit\Client\Publish\patchroot -> /opt/dfi64/patchroot, rsync
#                                                           through WSL: resumable, only changed files)
#   .\deploy64.ps1 -Bundle <...> -Install                    unpack on the VPS and run dfi64/linux/install_dfi64.sh (sudo)
#   .\deploy64.ps1 -Start                                    systemctl start dfi64, then wait for READY (stack64.sh check)
#   .\deploy64.ps1 -Verify                                   /api/status over HTTPS: client type x64, patch manifest, listing
#   .\deploy64.ps1 -Stop                                     systemctl stop dfi64 (save-all first)
#   .\deploy64.ps1 -Rollback [-Code <backup tar on the VPS>] stop + disable dfi64 (the arena is not touched); with -Code: put that
#                                                           code backup (made by every install) back and start again
#   -PatchRoot <dir>   default 64bit\Client\Publish\patchroot      -Root <dir on the VPS>  default /opt/dfi64
# Settings from dfi.local.env: DFI_VPS_HOST (required; unset = STOP), DFI_VPS_USER (default ubuntu), DFI_VPS_SSH_KEY (optional).
param(
    [string] $Bundle = "",
    [switch] $Upload, [switch] $Install, [switch] $Start, [switch] $Verify, [switch] $Stop, [switch] $Rollback,
    [string] $Code = "",
    [string] $PatchRoot = "",
    [string] $Root = "/opt/dfi64",
    [int] $PortBase = 24000
)
$ErrorActionPreference = "Stop"
. "$(& { $d = $PSScriptRoot; while ($d -and -not (Test-Path "$d\dfi_paths.ps1")) { $d = Split-Path $d }; $d })\dfi_paths.ps1"
$vps = Get-DfiSetting 'DFI_VPS_HOST'
if (-not $vps) { throw "DFI_VPS_HOST is not set: put DFI_VPS_HOST=<VPS IP or DNS name> into $DfiRoot\dfi.local.env" }
if ($vps -notmatch '^[A-Za-z0-9.:-]+$') { throw "DFI_VPS_HOST '$vps' is not an IP address or DNS name" }
if (-not ($Upload -or $Install -or $Start -or $Verify -or $Stop -or $Rollback)) { throw "nothing to do: give -Upload, -Install, -Start, -Verify, -Stop or -Rollback" }
$user = Get-DfiSetting 'DFI_VPS_USER' 'ubuntu'
$key = Get-DfiSetting 'DFI_VPS_SSH_KEY'
$sshOpt = @("-o", "BatchMode=yes", "-o", "ConnectTimeout=20") + $(if ($key) { @("-i", $key) } else { @() })
$target = "$user@$vps"
function Remote([string] $cmd) {
    Write-Host "ssh $target $cmd"
    & ssh @sshOpt $target $cmd
    if ($LASTEXITCODE -ne 0) { throw "remote command failed ($LASTEXITCODE): $cmd" }
}
if (($Upload -or $Install) -and -not $Bundle) { throw "-Upload / -Install need -Bundle <dfi64_*.tar.gz> (make_bundle64.ps1)" }
$bname = if ($Bundle) { Split-Path -Leaf $Bundle } else { "" }

if ($Upload) {
    if (-not (Test-Path -LiteralPath $Bundle)) { throw "no bundle $Bundle" }
    Write-Host "scp $Bundle -> ${target}:/tmp/$bname"
    & scp @sshOpt $Bundle "${target}:/tmp/$bname"; if ($LASTEXITCODE -ne 0) { throw "scp failed" }
    if (Test-Path -LiteralPath "$Bundle.sha256") { & scp @sshOpt "$Bundle.sha256" "${target}:/tmp/$bname.sha256"; Remote "cd /tmp && sha256sum -c $bname.sha256" }
    if (-not $PatchRoot) { $PatchRoot = Join-Path $DfiClient64 "Publish\patchroot" }
    $man = Join-Path $PatchRoot "manifest.json"
    if (-not (Test-Path -LiteralPath $man)) { throw "no $man - publish the 64-bit client first (publish_client64.py)" }
    if (-not (Test-Path -LiteralPath (Join-Path $PatchRoot "manifest.sig.json"))) { throw "the patch root is not signed (dfi_sign.py sign-client64 with the official key)" }
    if (-not (Test-Path -LiteralPath (Join-Path $PatchRoot "files"))) { throw "$PatchRoot has no files\ folder: publish WITHOUT --no-copy for the VPS" }
    $wslSrc = (& wsl.exe wslpath -a ($PatchRoot -replace '\\', '/')).Trim()
    $wslKey = if ($key) { (& wsl.exe wslpath -a ($key -replace '\\', '/')).Trim() } else { "" }
    # [2026-11-01] no DFI_VPS_SSH_KEY: WSL has no Windows ssh agent / default key; use WSL's ~/.ssh/dfi_vps when it exists
    if (-not $wslKey) { $wslKey = "$(& wsl.exe bash -c 'test -f ~/.ssh/dfi_vps && echo ~/.ssh/dfi_vps')".Trim() }
    $e = "ssh -o BatchMode=yes" + $(if ($wslKey) { " -i '$wslKey'" } else { "" })
    Remote "sudo install -d -o dfi -g dfi -m 750 $Root $Root/patchroot"
    Write-Host "rsync $PatchRoot -> ${target}:$Root/patchroot (as dfi)"
    & wsl.exe rsync -a --delete --info=progress2 -e $e --rsync-path="sudo -u dfi rsync" "$wslSrc/" "${target}:$Root/patchroot/"
    if ($LASTEXITCODE -ne 0) { throw "rsync of the patch root failed ($LASTEXITCODE) - rerun -Upload (it resumes)" }
}
if ($Install) {
    Remote "rm -rf /tmp/dfi64_stage && mkdir -p /tmp/dfi64_stage && tar -xzf /tmp/$bname -C /tmp/dfi64_stage && sudo DFI64_ROOT=$Root bash /tmp/dfi64_stage/dfi64/linux/install_dfi64.sh /tmp/dfi64_stage/dfi64"
}
if ($Stop -or $Rollback) { Remote "sudo systemctl stop dfi64" }
if ($Rollback) {
    if ($Code) {
        Remote "sudo -u dfi tar -xzf '$Code' -C $Root && sudo systemctl start dfi64 && sudo -u dfi $Root/linux/stack64.sh check 900"
    } else {
        Remote "sudo systemctl disable dfi64; sudo ufw delete allow $PortBase/tcp; sudo ufw delete allow $($PortBase + 80)/tcp; sudo ufw delete allow $($PortBase + 443)/tcp; echo 'dfi64 stopped and disabled; $Root kept (database, accounts, secrets)'"
    }
}
if ($Start) { Remote "sudo systemctl start dfi64 && sudo -u dfi $Root/linux/stack64.sh check 900" }
if ($Verify) {
    Remote "sudo -u dfi $Root/linux/stack64.sh status"
    $py = Get-DfiPython
    & $py -I (Join-Path $PSScriptRoot "verify64.py") --host $vps --port-base $PortBase
    if ($LASTEXITCODE -ne 0) { throw "verify failed" }
}
