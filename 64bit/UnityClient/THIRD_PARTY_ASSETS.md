# Unity projects: what git holds and how to restore the rest

Git holds only the projects' OWN code and settings (decided 2026-10-30, scripts-only, no Git LFS):

- `Assets/DFMirror`, `Assets/DFWorld`: code only (`*.cs`, `*.asmdef`, `*.shader`, `*.hlsl`, `*.cginc`, `*.compute`, `*.md` and their `.meta`, so script GUIDs stay stable)
- `Assets/Settings/**/*.asset`, the root `Assets/*.asset` (URP / volume settings), `ProjectSettings/*.asset` + `ProjectVersion.txt`
- `Packages/manifest.json`, `Packages/packages-lock.json` (Unity registry packages restore themselves on open)

Not in git (rebuilt or restored by hand):

- `Library/`, `Temp/`, `Logs/`, `UserSettings/`, the generated `*.csproj` / `*.sln`: Unity rebuilds them on the first open (long first import).
- Generated scenes, prefabs, materials, textures and terrain data under `Assets/DFMirror` and `Assets/DFWorld` (several GB): regenerate them with the project's own editor tools (`DFMirrorTools`, `DFWorldGen`, `DFMirrorDungeons`; see `Tools/` and `World/README.md`) from the game data and `World/Export`, or copy them from an existing workspace.
- `Assets/Plugins/x86_64/DFMirrorUI.dll`: built output of the native client (`64bit/Client/rebuild64`); copy it from a build.
- `Builds/`, `Screenshots/`, `World/Export`, `World/Reference`, the data files in `Tools/` and `World/Tools/`: output and reference data.

## Third-party Asset Store packages (owned by the project owner; licences do not allow putting them in git)

Re-download each from the Unity Asset Store with the owner's account (Package Manager > My Assets) and import it into the project at the path shown. Unity editor: **6000.0.37f1**.

| Package | Publisher | Version here | Path in the project | Projects |
|---|---|---|---|---|
| Gaia Pro (incl. `Gaia Pro` HDRP time of day, stamps, samples) | Procedural Worlds | as imported 2026-10 (config base 2020.3.0; take the current Gaia Pro for Unity 6) | `Assets/_World Assets/Procedural Worlds/Gaia` | Project, Project_ocean, Project_hdrp |
| GeNa Pro | Procedural Worlds | as imported 2026-10 | `Assets/_World Assets/Procedural Worlds/GeNa` | all three |
| Flora | Procedural Worlds | as imported 2026-10 | `Assets/_World Assets/Procedural Worlds/Flora` | all three |
| Procedural Worlds frameworks (Common5, CleanUp2, CleanUp4, PWAddressables1) | Procedural Worlds | come with Gaia / GeNa / Flora | `Assets/_World Assets/Procedural Worlds/Frameworks` | all three |
| BEP terrain textures (Cobbles, Sand_01, Sand_Dirt) | from the BIG Environment Pack | as imported 2026-10 | `Assets/_World Assets/BEP_TerrainTextures` | all three |
| Crest Ocean System (embedded package `com.waveharmonic.crest`) | Wave Harmonic | 5.9.4 | `Packages/com.waveharmonic.crest` | all three |
| Enviro 3 - Sky and Weather | Hendrik Haupt | 3.2.0 | `Assets/Enviro 3 - Sky and Weather` | Project (added 2026-10-30) |
| Magic Effects Pack v5 (effects #13 / #14 / #15 / #19, their hand effects, the HDRP patch's shader graphs, the MagicFX5 scripts) | KriptoFX | as in the owner's Character Controller22 project (Unity 6000.0.37f1) | `Assets/DFMirror/BossFx/KriptoFX` (a patched copy with new GUIDs, ignored by `.gitignore`) | Project_hdrp (pirate boss effects, added 2026-10-31). Restore: `python 64bit/UnityClient/Tools/bossfx/import_kriptofx.py --pack "<project>/Assets/KriptoFX/Magic Effects Pack v5"`, then batch `-executeMethod DFMirrorBossFxTest.BuildAndRun` (builds `Resources/DFBossFx` and tests it) |

Notes:
- The Gaia stock post-processing / lens-flare sample folders were already left out of this workspace (README decision D12); they are not used by our scenes.
- `Project_hdrp` also has `Assets/HDRPDefaultResources` (created by the HDRP wizard) and the HDRP package in its manifest; open it once and let the HDRP wizard recreate the defaults.
- Other Unity-registry packages (URP 17.0.3, HDRP 17.0.3, Shader Graph, VFX Graph, AI Navigation, Newtonsoft JSON, ...) are listed in each `Packages/manifest.json` and download automatically.
- When a new Asset Store package is added, add a row here; `.gitignore` already keeps every `Assets/` folder other than DFMirror / DFWorld / Settings out of git.

## Free / CC0 assets (may be redistributed with the game)

| Asset | Source | Licence | Path in the project | Restore |
|---|---|---|---|---|
| Lava001, Lava004 (2K JPG: Color, Emission, NormalGL, Displacement) | ambientCG (ambientcg.com/view?id=Lava001, Lava004) | CC0 1.0 Universal (public domain, no attribution required, commercial use and redistribution allowed) | `Project_hdrp/Assets/DFMirror/Materials/Lava/` | download `Lava001_2K-JPG.zip` / `Lava004_2K-JPG.zip` from ambientcg.com, copy the four maps each; batch `-executeMethod DFMirrorWaterSetup.SetupLava` |
| Volcanic dressing rocks (01_crust_boulder, 02_jagged_basalt, 03_bank_slab, 04_rubble_pile) | own: OpenAI image concepts + Meshy image-to-3D (project's Meshy account, 2026-11-02) | project-owned generated assets | `Project_hdrp/Assets/DFMirror/Materials/Lava/Rocks/` (fbx + base colour + normal) | copy from `64bit/Art/volcanic_rocks/meshy/`; `SetupLava` builds the prefabs |
