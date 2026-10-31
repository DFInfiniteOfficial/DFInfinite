# Darkfall Infinite - 32-bit source (branch `32bit`)

The 32-bit line: the Java server (`32bit/Server/dfhost`) with its tools, Linux stack, admin panel, master list and log
watcher; the 32-bit client UI source (`32bit/Client/Source`); the launcher and patcher; the hand-edited server content XML
inside the install tree. Same folder layout as the full workspace; scripts find the root through `dfi_paths.*`.

```
32bit/Server/dfhost/        server source (src/), arena, catalog, data_patches, tools, build.ps1, stack.ps1
32bit/Server/tools/         content / data / arena tools, player package
32bit/Server/linux/         VPS stack scripts (stack.sh, watchdog, wipes, bundle)
32bit/Server/admin_panel/, master_list/, logwatch/
32bit/Client/Source/        override_ui (New UI Java + art), override, override_wb, build_override.ps1
32bit/Client/Launcher/      launcher_qt / launcher_gui / dflaunch
32bit/Client/Patcher/       patch, signature and publish tools
32bit/Client/Game/data/dev/dfdata/xml-files/...   tracked server content (config, zones, gamelogicinfo, quests, ...)
```

## Assets

The 2015 install (Build, jre, data, ...) is not in git. Bundles are defined in `assets/bundles.json` (remote
`r2:dfi-share/dfi-repo-assets/32bit/v1`); **they are not packed / uploaded yet** (the install is ~50 GB). Once
`assets/manifest.json` lists them: `pwsh -File assets\fetch_assets.ps1` (or `python assets\fetch_assets.py`). Files git
tracks are excluded from the bundles, so a fetch never overwrites them.

## Build

```
pwsh -File 32bit\Server\dfhost\build.ps1                 # server classes
pwsh -File 32bit\Client\Source\build_override.ps1         # client UI override
32bit\Client\Launcher\launcher_qt\build_exe.bat           # launcher exe (needs DFI_VPS_HOST)
```

Requires JDK 8 (`DFI_JDK8` in `dfi.local.env` if not detected), Python 3.12+, and the install tree from the assets.

## Checks

`python dfi_check.py --install-hook` once per clone. Secrets and machine settings stay in `..\DFInfinite_Private`.

## Legal

Contains modified decompiled classes of the original 2015 Darkfall client / server and reverse-engineered protocol
tables. Keep the repository private.
