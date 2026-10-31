# One-off: copy the Gaia "Procedural Worlds" assets from the owner's own Unity project (DFI_GAIA_ASSETS_SRC = its
# Assets\_World Assets\Procedural Worlds folder) into the world project.
. "$(& { $d = $PSScriptRoot; while ($d -and -not (Test-Path "$d\dfi_paths.ps1")) { $d = Split-Path $d }; $d })\dfi_paths.ps1"
$src = Get-DfiRequiredSetting 'DFI_GAIA_ASSETS_SRC'
$dst = "$DfiUnityWorld\Project\Assets\_World Assets\Procedural Worlds"
robocopy "$src" "$dst" /E /MT:16 /NFL /NDL /NP /XD "$src\Gaia\Stamps" "$src\Gaia\Documentation" "$src\Gaia\Gaia Pro\Assets\Sounds" "$src\Content Packs" | Select-Object -Last 12
Copy-Item "$src.meta" "$dst.meta"
