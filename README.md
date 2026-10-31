# Darkfall Infinite - Unity client (branch `64bitGraphical`)

The Unity scene-mirror client: `64bit/UnityClient/Project_hdrp` (current track, Unity **6000.0.37f1**, HDRP 17.0.3) with
its own scripts, shaders, editor tools and settings, the build pointer files (`LATEST_BUILD.txt`, `WAVES_BUILD.txt`,
`OCEAN_BUILD.txt`), `MIRROR_PROTOCOL.md`, the Unity tools (`64bit/UnityClient/Tools`) and the world tools
(`64bit/UnityClient/World`). The native side it mirrors from lives in branch `64bit`.

Held in git: `Assets/DFMirror` and `Assets/DFWorld` code (`*.cs`, `*.asmdef`, `*.shader`, `*.hlsl`, `*.cginc`,
`*.compute`, `*.md` + `.meta`), `Assets/Settings`, root `Assets/*.asset`, `ProjectSettings/*.asset` + `ProjectVersion.txt`,
`Packages/manifest.json` + `packages-lock.json`. Not held: Library, Temp, Logs, obj, UserSettings, Builds, generated
scenes / prefabs / materials / textures / terrain (regenerate them with `DFMirrorTools`, `DFWorldGen`, `DFMirrorDungeons`;
see `THIRD_PARTY_ASSETS.md` and `World/README.md`), `Assets/Plugins/x86_64/DFMirrorUI.dll` (build it with
`Tools/plugin/build_plugin.cmd`).

## Import from your own Asset Store licence

These packs are purchased and are **not** in this repository or in R2. Import each with your own licence
(Package Manager > My Assets) at the path shown, then open the project (long first import).

| Package | Publisher | Version | Path |
|---|---|---|---|
| Gaia Pro (incl. HDRP time of day) | Procedural Worlds | as imported 2026-10 (current Gaia Pro for Unity 6) | `Assets/_World Assets/Procedural Worlds/Gaia` |
| GeNa Pro | Procedural Worlds | as imported 2026-10 | `Assets/_World Assets/Procedural Worlds/GeNa` |
| Flora | Procedural Worlds | as imported 2026-10 | `Assets/_World Assets/Procedural Worlds/Flora` |
| Procedural Worlds frameworks (Common5, CleanUp2, CleanUp4, PWAddressables1) | Procedural Worlds | come with Gaia / GeNa / Flora | `Assets/_World Assets/Procedural Worlds/Frameworks` |
| BIG Environment Pack terrain textures (Cobbles, Sand_01, Sand_Dirt) | BIG Environment Pack | as imported 2026-10 | `Assets/_World Assets/BEP_TerrainTextures` |
| Crest Ocean System | Wave Harmonic | 5.9.4 (embedded package) | `Packages/com.waveharmonic.crest` |
| Magic Effects Pack v5 | KriptoFX | as in the owner's Character Controller22 project | `Assets/DFMirror/BossFx/KriptoFX` via `python 64bit/UnityClient/Tools/bossfx/import_kriptofx.py --pack "<project>/Assets/KriptoFX/Magic Effects Pack v5"` |
| Enviro 3 - Sky and Weather | Hendrik Haupt | 3.2.0 | `Assets/Enviro 3 - Sky and Weather` (used by `Project`, not by `Project_hdrp`) |
| Character Controller22 / Lawless packages | (owner's Asset Store packages) | as owned | source of the KriptoFX copy; not imported into this project directly |

`Assets/HDRPDefaultResources` is recreated by the HDRP wizard on first open. Unity-registry packages (HDRP, URP, Shader
Graph, VFX Graph, AI Navigation, Newtonsoft JSON, ...) restore themselves from `Packages/manifest.json`.

## Assets (R2)

`assets/bundles.json` / `assets/manifest.json`, remote `r2:dfi-share/dfi-repo-assets/64bitGraphical/v1`. **No bundle
is uploaded yet**: the generated scenes / textures in `Assets/DFMirror` and `Assets/DFWorld` must first be screened so
no purchased-pack content (Gaia terrain layers, BEP textures, Crest materials) goes into a bundle. Until then,
regenerate them with the project's tools or copy them from the workspace.

## Checks

`python dfi_check.py --install-hook` once per clone. Secrets and machine settings stay in `..\DFInfinite_Private`.
