// Character / equipment textures (Assets/DFMirror/Characters/_Textures, written by Tools\convert_actors.py) get their final
// import settings on the FIRST import (same values DFCharacterImport.ConfigureTextures enforces), so adding hundreds of
// part textures does not import every PNG twice.
// Wave D (2026-10-26): textures that are alpha-tested in Darkfall (Tools\out\texture_styles.txt style cut / cut2, plus any
// hair / beard texture) get alphaIsTransparency (colour dilated under the cut-away texels, no dark fringes) and mip
// coverage preservation at the original's threshold (alpha > 127/255 ~ 0.5) so far-away fringes / lace / fur do not vanish.
using System.Collections.Generic;
using System.IO;
using UnityEditor;
using UnityEngine;

public class DFMirrorTexturePostprocessor : AssetPostprocessor
{
    static string StylesFile => DFPaths.Combine(DFPaths.ToolsOut, "texture_styles.txt");
    static Dictionary<string, float> cutStems; static System.DateTime cutStamp;

    /// <summary>True for a _Textures PNG whose Darkfall shader alpha-tests it (or hair / beard).</summary>
    public static bool IsCutout(string assetPath) => Cutoff(assetPath) > 0;

    /// <summary>Alpha-test threshold of a cut-out _Textures PNG (hair / beard 0.5), 0 when it is not cut out.</summary>
    public static float Cutoff(string assetPath)
    {
        var p = assetPath.Replace('\\', '/').ToLowerInvariant();
        if (p.Contains("hair") || p.Contains("beard")) return 0.5f;
        var stamp = File.Exists(StylesFile) ? File.GetLastWriteTimeUtc(StylesFile) : default;
        if (cutStems == null || stamp != cutStamp)
        {
            cutStems = new Dictionary<string, float>(); cutStamp = stamp;
            if (stamp != default)
                foreach (var line in File.ReadAllLines(StylesFile))
                {
                    var f = line.Trim().Split('	');
                    if (f.Length >= 2 && (f[1] == "cut" || f[1] == "cut2")) cutStems[f[0].ToLowerInvariant()] = f.Length > 2 && float.TryParse(f[2], System.Globalization.NumberStyles.Float, System.Globalization.CultureInfo.InvariantCulture, out var c) ? c : 0.5f;
                }
        }
        return cutStems.TryGetValue(Path.GetFileNameWithoutExtension(p), out var v) ? v : 0;
    }

    public static void Configure(TextureImporter ti, bool cut, float cutoff = 0.5f)
    {
        ti.textureType = TextureImporterType.Default; ti.sRGBTexture = true; ti.mipmapEnabled = true; ti.anisoLevel = 4;
        ti.maxTextureSize = 1024; ti.textureCompression = TextureImporterCompression.Compressed; ti.alphaIsTransparency = cut;
        ti.mipMapsPreserveCoverage = cut; ti.alphaTestReferenceValue = cut ? Mathf.Clamp(cutoff, 0.01f, 0.99f) : 0.5f;
        ti.wrapMode = TextureWrapMode.Repeat;
    }

    void OnPreprocessTexture()
    {
        if (assetPath.StartsWith("Assets/DFMirror/Resources/DFMirrorFx/"))   // v1.3 effect textures: alpha-shaped sprites / atlases
        {
            var fx = (TextureImporter)assetImporter;
            fx.textureType = TextureImporterType.Default; fx.sRGBTexture = true; fx.mipmapEnabled = true; fx.alphaIsTransparency = true;
            fx.maxTextureSize = 1024; fx.textureCompression = TextureImporterCompression.Compressed; fx.wrapMode = TextureWrapMode.Clamp;
            return;
        }
        if (!assetPath.StartsWith("Assets/DFMirror/Characters/_Textures/")) return;
        float c = Cutoff(assetPath);
        Configure((TextureImporter)assetImporter, c > 0, c);
    }
}
