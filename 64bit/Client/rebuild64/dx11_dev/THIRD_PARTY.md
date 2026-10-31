# Third-party code in dx11_dev

| Component | Where | Source / version | Licence |
|---|---|---|---|
| SMAA 1x (SMAA.hlsl, AreaTex.h, SearchTex.h) | `mod_image_third_party/smaa/` (used by `src/mod_image.cpp`) | github.com/iryoku/smaa commit `71c806a838bdd7d517df19192a20f0c61b3ca29d`, fetched 2026-10-25 from raw.githubusercontent.com (official repo). sha256: SMAA.hlsl `4db53d92...beb9`, AreaTex.h `1933bf43...3af2`, SearchTex.h `1fac315a...37a`, LICENSE.txt `2b848b67...ae` | MIT (Jimenez, Echevarria, Masia, Navarro, Gutierrez 2013); `mod_image_third_party/smaa/LICENSE.txt`. Unmodified. |
| ACES fitted tonemap (RRT+ODT fit, matrices) | `src/mod_image.cpp` (`AcesIn/AcesOut`, `RRTAndODTFit`) | Stephen Hill, BakingLab `ACES.hlsl` (re-typed constants) | MIT |
| AgX tonemap (optional, not default) | `src/mod_image.cpp` | Our own code from the published AgX numeric constants (Troy Sobotka's AgX; minimal polynomial form by Benjamin Wrensch, 2023). Numeric constants only, no copied source. | n/a (constants); attribute Sobotka / Wrensch |
| 13-tap bloom downsample, 3x3 tent upsample, Karis average | `src/mod_image.cpp` | Algorithm from Jimenez, "Next Generation Post Processing in Call of Duty: Advanced Warfare" (SIGGRAPH 2014). Our own code. | n/a |
