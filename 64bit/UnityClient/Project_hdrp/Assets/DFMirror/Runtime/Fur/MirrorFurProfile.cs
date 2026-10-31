// Shell-fur configuration (2026-10-27): Resources/DFMirrorFur/fur_profiles.json, one entry per character model (the
// MirrorSkeletonDriver.model name). Adding a race or monster = a new entry + its fur maps
// (Resources/DFMirrorFur/<mapFolder>/<texture stem>_fur.png, made by Runtime/Fur/Tools~/make_fur_masks.py).
using System;
using System.Collections.Generic;
using System.Text.RegularExpressions;
using UnityEngine;

[Serializable]
public class MirrorFurProfile
{
    [Serializable] public class BoneLength { public string bone; public float factor = 1; }
    [Serializable] public class MapAlias { public string pattern; public string replace; }

    public string model;
    [Tooltip("Body part mesh stems that may grow fur (the naked section meshes; armour swaps such as torso02 are not listed).")]
    public string[] meshes;
    [Tooltip("Regex on the effective texture stem: only the bare race skin grows fur (painted armour / robes never do).")]
    public string skinTexture;
    public string mapFolder;
    [Tooltip("Texture stems without their own fur map use the first alias that matches (e.g. other faces -> a1 face).")]
    public MapAlias[] mapAliases;
    public float lengthMetres = 0.018f;
    [Tooltip("Spacing of the shell clumps (locks), mm.")] public float strandSpacingMm = 14f;
    [Tooltip("Spacing of the fin (silhouette card) clumps, mm.")] public float finClumpMm = 9f;
    [Tooltip("Fins only where the length factor is at least this (short face / hand fur gets none).")] public float finMinLength = 0.5f;
    [Tooltip("How far the strands lie along the body (bone direction, down the back, along the limbs).")] public float comb = 0.6f;
    public float spec = 0.25f, transmission = 0.6f;
    public float thickness = 0.5f, gravity = 0.3f, rootDark = 0.5f, tipLight = 0.1f, wrap = 0.35f;
    [Tooltip("Extra length (fraction) where the surface is seen edge-on: fuzzy silhouette.")] public float rimBoost = 0.8f;
    [Tooltip("Brightness gain of the fur lighting, calibrated so furred and furless bodies have the same mean luminance.")] public float brightness = 1f;
    [Tooltip("Ambient (sky) brightness gain of the fur.")] public float ambientBrightness = 1f;
    public int nearShells = 20, midShells = 6, nearSubdivisions = 2, midSubdivisions = 1;
    public float nearDistance = 15, midDistance = 40;
    [Tooltip("Length factor by bone name (substring, first match); a vertex blends its bones' factors by skin weight.")]
    public BoneLength[] boneLength;
    [Tooltip("Attached meshes (name substring) that never shorten fur: hair, beards, weapons, shields, effects.")]
    public string[] occluderIgnore;

    [NonSerialized] Regex skinRx;
    [NonSerialized] HashSet<string> meshSet;

    public bool IsBodyMesh(string stem)
    {
        if (meshSet == null) meshSet = new HashSet<string>(meshes ?? new string[0], StringComparer.OrdinalIgnoreCase);
        return stem != null && meshSet.Contains(stem);
    }

    public bool IsSkin(string textureStem)
    {
        if (string.IsNullOrEmpty(textureStem) || string.IsNullOrEmpty(skinTexture)) return false;
        if (skinRx == null) skinRx = new Regex(skinTexture, RegexOptions.IgnoreCase | RegexOptions.CultureInvariant);
        return skinRx.IsMatch(textureStem);
    }

    public bool Ignored(string meshName)
    {
        if (occluderIgnore == null || meshName == null) return false;
        foreach (var s in occluderIgnore) if (!string.IsNullOrEmpty(s) && meshName.IndexOf(s, StringComparison.OrdinalIgnoreCase) >= 0) return true;
        return false;
    }

    public float BoneFactor(string boneName)
    {
        if (boneLength == null || boneName == null) return 1;
        foreach (var b in boneLength) if (!string.IsNullOrEmpty(b.bone) && boneName.IndexOf(b.bone, StringComparison.OrdinalIgnoreCase) >= 0) return b.factor;
        return 1;
    }

    readonly Dictionary<string, Texture2D> maps = new Dictionary<string, Texture2D>();
    /// <summary>The fur map of a skin texture stem (own map, else the first alias), null = no fur for that texture.</summary>
    public Texture2D FurMap(string textureStem)
    {
        if (maps.TryGetValue(textureStem, out var t)) return t;
        t = Resources.Load<Texture2D>($"{MirrorFurProfiles.Root}/{mapFolder}/{textureStem}_fur");
        if (!t && mapAliases != null)
            foreach (var a in mapAliases)
            {
                if (string.IsNullOrEmpty(a.pattern) || !Regex.IsMatch(textureStem, a.pattern, RegexOptions.IgnoreCase)) continue;
                var alt = Regex.Replace(textureStem, a.pattern, a.replace ?? "", RegexOptions.IgnoreCase);
                t = Resources.Load<Texture2D>($"{MirrorFurProfiles.Root}/{mapFolder}/{alt}_fur");
                if (t) break;
            }
        maps[textureStem] = t;
        return t;
    }
}

public static class MirrorFurProfiles
{
    public const string Root = "DFMirrorFur";
    [Serializable] class FileJ { public MirrorFurProfile[] profiles; }
    static Dictionary<string, MirrorFurProfile> byModel;

    public static MirrorFurProfile For(string model)
    {
        if (byModel == null)
        {
            byModel = new Dictionary<string, MirrorFurProfile>(StringComparer.OrdinalIgnoreCase);
            var ta = Resources.Load<TextAsset>(Root + "/fur_profiles");
            if (ta)
            {
                try
                {
                    var f = JsonUtility.FromJson<FileJ>(ta.text);
                    if (f?.profiles != null) foreach (var p in f.profiles) if (!string.IsNullOrEmpty(p.model)) byModel[p.model] = p;
                }
                catch (Exception e) { Debug.LogWarning("[DFMirror] fur: bad fur_profiles.json: " + e.Message); }
            }
        }
        return model != null && byModel.TryGetValue(model, out var pr) ? pr : null;
    }

    public static void Reload() { byModel = null; }
}
