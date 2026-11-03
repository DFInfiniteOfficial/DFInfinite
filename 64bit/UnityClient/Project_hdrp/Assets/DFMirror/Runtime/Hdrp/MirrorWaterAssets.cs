using UnityEngine;

/// <summary>Resources/DFMirrorWaterAssets (DFMirrorWaterSetup.Setup, re-made before every player build): what MirrorHdWater needs
/// that no tile scene references - the original waterfall / river textures (the world generator gave those meshes the one
/// untextured DF_GaiaWater material), the materials that keep the hand-written shaders and the Crest flow variant in the build,
/// and the original material table (material slot -> texture, Darkfall shader) for the water slots it fixes.</summary>
public class MirrorWaterAssets : ScriptableObject
{
    [Tooltip("Lines '<mesh>_m<slot> <texture.png> <shader.xml>' for every water slot of shaderwaterfall* / shaderwaterriver* (World/Export materials.csv).")]
    [TextArea(4, 12)] public string table = "";
    [Tooltip("The textures named in the table (Assets/DFWorld/DF/Textures).")] public Texture2D[] textures = new Texture2D[0];
    [Tooltip("DFMirror/HDRP/Waterfall template.")] public Material waterfall;
    [Tooltip("Crest/Inputs/Flow/DFMirror River Mesh (river flow from the mesh).")] public Material riverFlow;
    [Tooltip("Crest/Inputs/Foam/Add From Vertex Colors (rapids, waterfall pools).")] public Material foam;
    [Tooltip("A copy of the world's Crest water material with _CREST_FLOW_LOD on: only keeps that shader variant in the player.")] public Material crestFlowVariant;
    [Tooltip("DFMirror/HDRP/Lava template (MirrorHdLava: moving, glowing lava).")] public Material lava;
    [Tooltip("DFMirror/HDRP/LavaHeat (heat shimmer particles over lava, distortion only).")] public Material lavaHeat;
    [Tooltip("Volcanic dressing around lava (Meshy rocks, 64bit/Art/volcanic_rocks; DFMirrorWaterSetup.SetupLava): unit-size prefabs, bottom at 0.")] public GameObject[] lavaRocks = new GameObject[0];

    static MirrorWaterAssets cached; static bool tried;
    public static MirrorWaterAssets Get()
    {
        if (!tried) { tried = true; cached = Resources.Load<MirrorWaterAssets>("DFMirrorWaterAssets"); }
        return cached;
    }
    public static void Forget() { tried = false; cached = null; }

    public Texture2D Texture(string file)
    {
        if (string.IsNullOrEmpty(file)) return null;
        string stem = System.IO.Path.GetFileNameWithoutExtension(file);
        foreach (var t in textures) if (t && string.Equals(t.name, stem, System.StringComparison.OrdinalIgnoreCase)) return t;
        return null;
    }
}
