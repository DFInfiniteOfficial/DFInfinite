# Darkfall Infinite - 64-bit source

Private source repository of the Darkfall Infinite 64-bit client (native x64 engine + client Java), the 64-bit server, and
the launcher. Game data, the 2015 client install, the toolchain and the game-derived build inputs are **not** in git; they
come from Cloudflare R2 as versioned archives (see "Assets").

The folder layout is the same as the full workspace (`ProjectDFInfinite`), so every script works unchanged: each one finds
the root by walking up to `dfi_paths.*`.

```
64bit/Client/rebuild64/        native x64 client: CMakeLists.txt, build.ps1, native/, *_dev/ modules (dx11, audio, ui,
                               particles, visual, swim, misc), tools/ (data compilers, launch_client64.ps1,
                               build_client_java.ps1), tests/, config/, specs/, key design docs
64bit/Client/Source/override_ui/   client Java (src/: New UI, admin tools, fixes) + first-party UI art and loading music
64bit/Server/server/           64-bit server: src/, tools/, arena tests, build.ps1, private_stack.ps1, templates
64bit/Server/catalog/          proxy catalog (tables the server and the native build generate the proxy layer from)
64bit/Server/linux/            Linux deploy scripts and templates (stack64.sh, install_dfi64.sh, ...)
32bit/Client/Launcher/         the launcher (launcher_qt + launcher_gui core + dflaunch); it plays 32- and 64-bit servers
32bit/Client/Patcher/          the launcher's patch / signature / content code and the publish tools
32bit/Server/tools/player_package/  the launcher's first-run setup
assets/                        asset manifest + fetch / bundle scripts
dfi_paths.*, dfi_setup.py, dfi_layout.tsv, dfi_check.py, dfi_export.ps1   shared workspace helpers
```

(The launcher keeps its old `32bit/...` path because its build and tests use those relative paths; moving it is a later
clean-up.)

## Branches

`64bit` (this one, default), `32bit` (the 32-bit server / client / launcher line), `64bitGraphical` (the Unity HDRP
client). Each branch has its own history, README, `.gitignore` and asset manifest.

## Clone

```
git clone -b 64bit https://github.com/DFInfiniteOfficial/DFInfinite.git DFInfinite
cd DFInfinite
python dfi_check.py --install-hook
pwsh -File assets\fetch_assets.ps1
```

## Requirements

- Windows 10/11 x64, PowerShell 7 (`pwsh`), Python 3.12+, Git
- Visual Studio 2022 or Build Tools 2022 with "Desktop development with C++" (MSVC x64 + the bundled CMake)
- rclone (`winget install Rclone.Rclone`) with read access to the asset bucket
- Launcher only: `pip install PySide6 pyinstaller pillow`

JDK 8 and D3DX 9 are not installed system-wide: they come in the `toolchain64` asset bundle.

## Machine settings

Copy `dfi.local.env.example` to `dfi.local.env` (or keep it in the private folder `..\DFInfinite_Private\dfi.local.env`)
and fill in what auto-detection does not find (`DFI_VS_ROOT`, ...). Never commit it. Secrets (signing key, keystore,
passwords) live in `DFI_SECRETS_DIR` / the private folder, never in this repository.

## Assets

```
pwsh -File assets\fetch_assets.ps1 -List        # what exists and what is installed
pwsh -File assets\fetch_assets.ps1              # download + verify + unpack every non-optional bundle (~12 GB of data)
python assets\fetch_assets.py                    # the same in Python
```

- `assets/manifest.json` (committed) lists every archive with its SHA-256 and size. The fetch refuses an archive whose
  hash differs, refuses archive members outside the bundle's folders, unpacks into the repository folders (all
  git-ignored) and records what it installed in `.assets_state.json`. After the client runtime bundle it runs
  `dfi_setup.py`, which points the engine configs (`Build/All/bin/*.xml`) at this folder.
- Remote: `DFI_ASSETS_REMOTE` (environment or `dfi.local.env`), default `r2:dfi-share/dfi-repo-assets/64bit/v1`. Credentials stay in your
  rclone config (`rclone config` -> remote `r2`, type s3, provider Cloudflare), or `DFI_RCLONE_CONFIG` names a config file
  in the private folder, or `RCLONE_CONFIG_R2_*` environment variables. Use a **read-only** R2 token for fetching.
- Bundles (`assets/bundles.json`): `toolchain64`, `buildlibs64`, `client64-runtime`, `trees64`, `data64-core`,
  `data64-mesh`, `data64-texture`, `data64-collision`, `data64-audio`, `data64-pathgraphs-generated`, `enhanced64`
  (Modern renderer assets), and the optional `enhanced64-gaia` (converted from a purchased Asset Store pack) and
  `data64-sfad` (the original packed archives, only for the 2015 engine).
- Making / updating bundles (asset machine only): `python assets\make_asset_bundles.py --root <full workspace> --out
  <folder outside the repo> [--only name,...] [--upload]`, then commit the new `assets/manifest.json`. Bump a bundle's
  `version` in `bundles.json` when its content changes.

## Build

```
pwsh -File 64bit\Client\rebuild64\build.ps1          # data compilers -> CMake (VS 2022, x64, Release) -> client Java set
pwsh -File 64bit\Client\rebuild64\build.ps1 -Test    # plus the Java / native self-tests
pwsh -File 64bit\Client\rebuild64\tools\build_client_java.ps1 [-Test]   # client Java only (out\java_client)
pwsh -File 64bit\Server\server\build.ps1             # server classes -> 64bit\Server\server\build\classes
pwsh -File 64bit\Server\server\build.ps1 -Install    # also install as classes\ (+ generates gen\static_world_types.csv)
32bit\Client\Launcher\launcher_qt\build_exe.bat      # launcher exe (needs DFI_VPS_HOST; DFI_DIST picks the output folder)
```

Outputs: `64bit/Client/rebuild64/out/` (native `out/native/Release`, `out/java_client`, `out/java_compat`, generated
proxy layer), reports in `rebuild64/reports/`. All git-ignored.

## Run (developer)

```
pwsh -File 64bit\Server\server\private_stack.ps1 start      # private 64-bit server stack on this PC
pwsh -File 64bit\Client\rebuild64\tools\launch_client64.ps1 # the 64-bit client against it
```

## Checks before every commit

`python dfi_check.py --install-hook` once per clone; every commit then runs `dfi_check.py --staged` (personal identifiers
from the private `scrub_terms.txt`, e-mail addresses, IPs, secrets, machine paths). Files over 50 MB never belong here.

## Legal

The repository contains reverse-engineered material from the original 2015 Darkfall client (modified decompiled game
classes in `override_ui/src`, the proxy catalog, protocol notes). It must stay **private**; do not make it public or add
outside collaborators without deciding that first.
