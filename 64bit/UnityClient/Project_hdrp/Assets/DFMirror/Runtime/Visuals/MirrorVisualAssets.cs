using UnityEngine;

/// <summary>Asset references for the 2026-10-30 visuals pass (Resources/DFMirrorVisualAssets, made by DFMirrorEnviroSetup.Setup).
/// Plain UnityEngine types only, so this compiles with or without Enviro in the project.</summary>
public class MirrorVisualAssets : ScriptableObject
{
    [Tooltip("The Enviro 3 prefab (Assets/Enviro 3 - Sky and Weather/Enviro 3.prefab).")] public GameObject enviroPrefab;
    [Tooltip("DFMirror/SkyMoons material (the three moons over the Enviro sky).")] public Material moonsMaterial;
    [Tooltip("URP Particles/Unlit, alpha blended, soft particles (motes, mist, snow drift, spray, ash).")] public Material particleAlpha;
    [Tooltip("URP Particles/Unlit, additive (embers, fireflies).")] public Material particleAdditive;
    [Tooltip("Hidden/DFMirror/GodRays (light shafts + heat shimmer, MirrorGodRaysFeature).")] public Material godRaysMaterial;
    public Texture2D softDot, mistPuff;
    [Tooltip("HDRP pass 3: materials that keep the hand-written HDRP shaders in the build (flame sheets, auroras, the invisible flame submesh).")] public Material flameSheet, aurora, invisible;

    static MirrorVisualAssets cached; static bool tried;
    public static MirrorVisualAssets Get()
    {
        if (!tried) { tried = true; cached = Resources.Load<MirrorVisualAssets>("DFMirrorVisualAssets"); }
        return cached;
    }

    /// <summary>Layer of the moon dome: drawn only by the "DFMirror Moons" Render Objects feature after the skybox (before
    /// Enviro's clouds / fog), excluded from the renderers' normal opaque / transparent passes.</summary>
    public const int MoonLayer = 25;
}

/// <summary>Installs the visuals pass on the mirror rig (MirrorBootstrap.Ensure).</summary>
public static class MirrorVisuals
{
    public static void Install(GameObject rig)
    {
        if (!Application.isPlaying || MirrorArgs.Has("-dfMirrorOff")) return;
        if (MirrorVisualSettings.AllOff) { Debug.Log("[DFMirror] visuals pass off"); return; }
#if ENVIRO_3
        if (MirrorVisualSettings.On("enviro") && !rig.GetComponent<MirrorEnviro>()) rig.AddComponent<MirrorEnviro>();
#else
        if (MirrorVisualSettings.On("enviro")) Debug.Log("[DFMirror] visuals: Enviro 3 is not in this build (no ENVIRO_3) - classic sky");
#endif
        if (!rig.GetComponent<MirrorAtmosphere>()) rig.AddComponent<MirrorAtmosphere>();
        if (MirrorHd.On) { if (!rig.GetComponent<MirrorHdWeather>()) rig.AddComponent<MirrorHdWeather>(); }   // HDRP: volumetric light / clouds / fog instead of the URP-only passes
        if (MirrorHd.On && !rig.GetComponent<MirrorHdWater>()) rig.AddComponent<MirrorHdWater>();   // HDRP: waterfalls (original texture, scroll, spray / mist), river flow + foam in Crest
        if (MirrorHd.On && !rig.GetComponent<MirrorHdLava>()) rig.AddComponent<MirrorHdLava>();     // HDRP: lava moves and glows (crust, cracks, original texture), lights, embers / smoke / heat shimmer
        else if ((MirrorVisualSettings.On("light_shafts") || MirrorVisualSettings.On("heat_haze")) && !rig.GetComponent<MirrorGodRays>()) rig.AddComponent<MirrorGodRays>();
        if (MirrorVisualSettings.On("placed_effects") && !rig.GetComponent<MirrorPlacedEffects>()) rig.AddComponent<MirrorPlacedEffects>();
    }
}
