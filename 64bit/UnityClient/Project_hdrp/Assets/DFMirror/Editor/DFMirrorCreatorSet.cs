// 2026-10-31 HDRP character creator, pass 2: the purpose-built set ("dusk courtyard of the six races") around the line-up of
// DfCharCreate (the creator flow's Java: six models 1.6 m apart along +X at z = 1872, floor 219.40, cameras looking along +Z;
// numbers in MirrorCreatorStage.Line*). Built into the creator scene by DFMirrorDungeons.BuildCreator from Darkfall's own models
// (Assets/DFWorld/DF/Prefabs, read only; mesh + materials referenced, double-sided copies for the banners):
//   * a dressed stone floor (chaldean elevation tiles, top flush with the floor) under the line-up and the camera path;
//   * behind each race its own great banner (all_banner_big_<race>001) in line-up order, hung from a beam between two columns;
//   * the Chaldean triumphal arch behind the line-up with the Eanna statue in it: the low dusk sun shines through it at the
//     camera (god rays in the volumetric fog);
//   * broken colonnades left and right, two tall braziers flanking the line-up, two low braziers by the camera (fire glow);
//   * markers the runtime stage reads: "fire" (point light + embers), "mist" (ground mist), "motes" (dust in the light).
// The page's own props inside the set's footprint (the old ring stands, the plaza chimera in front of the overview camera, the
// dwarf stand behind) are left out (Clears); the far vignettes, castle, trees and water stay as the vista.
using System.Collections.Generic;
using System.IO;
using UnityEditor;
using UnityEngine;
using UnityEngine.Rendering;

public static class DFMirrorCreatorSet
{
    const string Prefabs = "Assets/DFWorld/DF/Prefabs";
    const float CX = MirrorCreatorStage.LineCX, CZ = MirrorCreatorStage.LineCZ, F = MirrorCreatorStage.LineFloor, S = MirrorCreatorStage.LineSpacing;
    static readonly string[] Races = { "human", "dwarf", "alfar", "mahirim", "mirdain", "ork" };   // DfCharCreate.ORDER (screen left to right)

    /// <summary>True for a page prop the set replaces (inside its footprint). Water / lava / terrain sheets always stay.</summary>
    public static bool Clears(Vector3 p, string mesh)
    {
        if (mesh.StartsWith("character_creator_3D_scene", System.StringComparison.OrdinalIgnoreCase)) return false;
        return p.x > CX - 24 && p.x < CX + 22 && p.z > CZ - 16 && p.z < CZ + 44;
    }

    static string dir;
    static int placed, missing;
    static readonly List<string> missingNames = new List<string>();

    public static void Build(Transform root, string sceneDir)
    {
        dir = sceneDir + "/Materials"; Directory.CreateDirectory(dir);
        placed = missing = 0; missingNames.Clear();
        var set = new GameObject("Creator set").transform; set.SetParent(root, false);
        // the race step: ONE stepped stone dais (a chaldean elevation tile stretched to 20 x 14 m), top (+0.89) flush with the
        // line-up floor, its steps down to the plaza only at the outer rim (a grid of tiles showed every tile's own steps)
        Put(set, "chaldean_interior_chamber_elevation001", new Vector3(CX, F - 0.89f, CZ - 1.5f), 0, new Vector3(3.4f, 1f, 2.3f));
        // its top dressed with flat 6 x 6 m stone tiles (chaldean_column_floor001, the plane at +0.8) at their own texel density
        for (int ix = -1; ix <= 1; ix++) for (int iz = -1; iz <= 0; iz++)
            Put(set, "chaldean_column_floor001", new Vector3(CX + ix * 6, F - 0.8f + 0.006f, CZ - 1.5f + (iz + 0.5f) * 6), 0);
        // banners (pass 3, owner's live look on hdrp11): a banner wall BanZ behind the line, each banner exactly behind its character
        // as the overview camera sees it (x spread by (overview distance + BanZ) / overview distance), hung from a timber beam carried
        // by two columns, the beam inside the overview frame (top of a 45 deg vertical view from 1.45 m: ~6.2 m at BanZ)
        float bz = CZ + BanZ, top = F + BeamY, spread = (OverviewDistance + BanZ) / OverviewDistance;
        for (int i = 0; i < 6; i++)
        {
            var b = Put(set, $"all_banner_big_{Races[i]}001", new Vector3(CX + (i - 2.5f) * S * spread, top - 0.14f, bz), 180, new Vector3(0.8f, 0.4f, 1), true, false);
            if (b) b.name = "banner " + Races[i];
        }
        float half = 2.5f * S * spread + 1.4f;
        Beam(set, new Vector3(CX, top + 0.02f, bz), new Vector3(2 * half + 1.2f, 0.3f, 0.36f));
        Put(set, "all_ruins_columns001", new Vector3(CX - half - 1.3f, F, bz), 0, null, false, false);
        Put(set, "all_ruins_columns001", new Vector3(CX + half + 1.3f, F, bz), 180, null, false, false);
        // the arch and its statue: the sun's window (no shadows: the low sun must reach the line-up as a rim light)
        Put(set, "chaldean_triumphal_arch_01", new Vector3(CX, F - 0.3f, CZ + 24), 0, null, false, false);
        Put(set, "chaldean_statue_eanna001", new Vector3(CX, F, CZ + 36), 180, null, false, false);
        // colonnades (broken) left and right of the hall, receding to the arch
        for (int k = 0; k < 4; k++)
        {
            float z = CZ - 6 + k * 7.5f;
            Put(set, k % 2 == 0 ? "all_ruins_columns001" : "all_ruins_columns003", new Vector3(CX - 14, F, z), 90 + k * 23, null, false, false);
            Put(set, k % 2 == 1 ? "all_ruins_columns001" : "all_ruins_columns003", new Vector3(CX + 14, F, z), 270 - k * 31, null, false, false);
        }
        Put(set, "chaldean_ruined_column001", new Vector3(CX - 10.5f, F, CZ + 13), 35, null, false, false);
        Put(set, "chaldean_ruined_column002", new Vector3(CX + 11, F, CZ + 15), 160, null, false, false);
        // braziers, all inside the overview frame, open bowls (Darkfall's braziers carry no flame of their own: the stage lights a
        // particle fire in each "fire" marker): two low dwarf bowls just beyond the ends of the line and BEHIND it (the outer races
        // walk forward and inwards to the gender row, never past them), two slender stand braziers at the banner wall
        Brazier(set, "dwarf_brazier_floor001", new Vector3(CX - 3 * S - 1.5f, F, CZ + 0.9f), 1.0f, 0.85f);
        Brazier(set, "dwarf_brazier_floor001", new Vector3(CX + 3 * S + 1.5f, F, CZ + 0.9f), 1.0f, 0.85f);
        Brazier(set, "human_brazier_floor003", new Vector3(CX - half + 0.4f, F, bz - 0.9f), 1.5f, 0.55f);
        Brazier(set, "human_brazier_floor003", new Vector3(CX + half - 0.4f, F, bz - 0.9f), 1.5f, 0.55f);
        // pass 5: no rugs (they shouted); the floor recedes into the stage's vignette and the dark between the brazier pools
        // effect markers
        Marker(set, "mist", new Vector3(CX, F + 0.15f, CZ + 9f), new Vector3(30, 1, 16));
        // pass 5: no mist in front of the line (clear air around the characters), only behind the banner wall
        Marker(set, "motes", new Vector3(CX, F + 2.2f, CZ - 0.5f), new Vector3(14, 4.4f, 9));
        Marker(set, "shaft", new Vector3(CX - 2f, F + 9f, CZ + 40f), Vector3.one);   // the light shaft through the arch (MirrorCreatorStage)
        AssetDatabase.SaveAssets();
        Debug.Log($"[DFMirror] creator set: {placed} pieces{(missing > 0 ? $", {missing} missing ({string.Join(", ", missingNames)})" : "")}");
    }

    // the overview camera of cc_lineup.properties (overview.distance) and the banner wall (pass 3)
    const float OverviewDistance = 8.4f, BanZ = 6.5f, BeamY = 5.8f;   // cc_lineup.properties (round 3: 8.4 m back, 1.45 high, aim 1.20)

    static Transform Put(Transform parent, string prefab, Vector3 pos, float yaw, Vector3? scale = null, bool doubleSided = false, bool shadows = true)
    {
        var pf = AssetDatabase.LoadAssetAtPath<GameObject>($"{Prefabs}/{prefab}.prefab");
        var mf = pf ? pf.GetComponent<MeshFilter>() : null; var mr = pf ? pf.GetComponent<MeshRenderer>() : null;
        if (!mf || !mr || !mf.sharedMesh) { missing++; missingNames.Add(prefab); return null; }
        var go = new GameObject(prefab);
        go.transform.SetParent(parent, false);
        go.transform.SetPositionAndRotation(pos, Quaternion.Euler(0, yaw, 0));
        if (scale.HasValue) go.transform.localScale = scale.Value;
        go.AddComponent<MeshFilter>().sharedMesh = mf.sharedMesh;
        var r = go.AddComponent<MeshRenderer>();
        var mats = mr.sharedMaterials;
        if (doubleSided) { mats = (Material[])mats.Clone(); for (int i = 0; i < mats.Length; i++) mats[i] = DoubleSided(mats[i]); }
        r.sharedMaterials = mats;
        r.shadowCastingMode = shadows ? ShadowCastingMode.On : ShadowCastingMode.Off; r.receiveShadows = true;
        placed++;
        return go.transform;
    }

    static Material DoubleSided(Material m)
    {
        if (!m) return m;
        var path = $"{dir}/{m.name}_2s.mat";
        var c = AssetDatabase.LoadAssetAtPath<Material>(path);
        bool create = !c;
        if (create) c = new Material(m); else c.CopyPropertiesFromMaterial(m);
        c.name = m.name + "_2s";
        if (c.HasProperty("_DoubleSidedEnable")) c.SetFloat("_DoubleSidedEnable", 1);
        if (c.HasProperty("_CullMode")) c.SetFloat("_CullMode", 0);
        if (c.HasProperty("_CullModeForward")) c.SetFloat("_CullModeForward", 0);
        if (c.HasProperty("_Cull")) c.SetFloat("_Cull", 0);
        if (c.HasProperty("_DoubleSidedNormalMode")) c.SetFloat("_DoubleSidedNormalMode", 1);   // mirror normals
        c.EnableKeyword("_DOUBLESIDED_ON");
        c.doubleSidedGI = true;
        if (create) AssetDatabase.CreateAsset(c, path); else EditorUtility.SetDirty(c);
        return c;
    }

    static void Beam(Transform parent, Vector3 centre, Vector3 size)
    {
        // a dark timber beam carrying the banners (a unit cube with the column's stone material would read as concrete)
        var wood = AssetDatabase.LoadAssetAtPath<GameObject>($"{Prefabs}/all_banner_rack_big001.prefab");
        var go = GameObject.CreatePrimitive(PrimitiveType.Cube); go.name = "beam (banners)";
        Object.DestroyImmediate(go.GetComponent<Collider>());
        go.transform.SetParent(parent, false); go.transform.position = centre; go.transform.localScale = size;
        var r = go.GetComponent<MeshRenderer>();
        var src = wood ? wood.GetComponent<MeshRenderer>() : null;
        if (src && src.sharedMaterial) r.sharedMaterial = src.sharedMaterial;
        r.shadowCastingMode = ShadowCastingMode.Off;
        placed++;
    }

    static void Brazier(Transform parent, string prefab, Vector3 pos, float fireHeight, float size)
    {
        var b = Put(parent, prefab, pos, 0);
        if (!b) return;
        var f = new GameObject("fire").transform; f.SetParent(b, false); f.localPosition = new Vector3(0, fireHeight, 0);
        f.localScale = Vector3.one * size;
    }

    static void Marker(Transform parent, string name, Vector3 pos, Vector3 size)
    {
        var m = new GameObject(name).transform; m.SetParent(parent, false); m.position = pos; m.localScale = size;
    }
}
