// Builds the game-ready boss effect prefabs (Assets/DFMirror/BossFx/Resources/DFBossFx) from the copied KriptoFX pack
// (Assets/DFMirror/BossFx/KriptoFX, HDRP patch shader graphs). The pack's own prefabs stay untouched.
//   -executeMethod DFMirrorBossFxSetup.Build
// Every game prefab: Cinemachine impulse sources (missing scripts) removed, the demo ragdoll / physics force / collider
// triggers / rigidbodies / colliders removed (damage and knockback are the server's), EffectSettings force flags off, lights
// without shadows and with 15 % volumetric fog contribution, renderers without shadows, 3D audio limited to 90 m.
// The abyssal (teal / sea-green) Reaper variant: copies of #14's materials / particle colours / lights / textures hue-shifted.
using System.Collections.Generic;
using System.IO;
using System.Linq;
using MagicFX5;
using UnityEditor;
using UnityEngine;
using UnityEngine.Rendering;
using UnityEngine.Rendering.HighDefinition;

public static class DFMirrorBossFxSetup
{
    public const string Pack = "Assets/DFMirror/BossFx/KriptoFX/";
    public const string Out = "Assets/DFMirror/BossFx/Resources/DFBossFx/";
    public const string Gen = "Assets/DFMirror/BossFx/Generated/Abyssal/";
    const string Main = Pack + "Prefabs/MainEffects/High Quality/", Hand = Pack + "Prefabs/HandEffect/", Sub = Pack + "EffectResources/SubPrefabs/";
    public const float AbyssalHue = 0.47f;   // ~170 deg: teal / sea-green

    public static void Build()
    {
        UnityEditor.SceneManagement.EditorSceneManager.NewScene(UnityEditor.SceneManagement.NewSceneSetup.EmptyScene, UnityEditor.SceneManagement.NewSceneMode.Single);
        Directory.CreateDirectory(Out); Directory.CreateDirectory(Gen);
        AssetDatabase.Refresh();
        Make(Main + "Effect13.prefab", "BossFx13", Prep13);
        Make(Hand + "Effect13_Hand.prefab", "BossFx13_Hand", null);
        Make(Main + "Effect14.prefab", "BossFx14", null);
        Make(Hand + "Effect14_Hand.prefab", "BossFx14_Hand", null);
        MakeRing();
        Make(Hand + "Effect15_Hand.prefab", "BossFx15_Hand", null);
        Make(Sub + "Effect15_Skeleton.prefab", "BossFx15_Rise", PrepRise);
        Make(Main + "Effect19.prefab", "BossFx19_Bomb", PrepBomb);
        Make(Main + "Effect19.prefab", "BossFx19_Ground", PrepGround);
        // abyssal Reaper (a first build of 2026-10-31 had made double-shifted "_Abyssal_Abyssal" copies: removed)
        foreach (var g in AssetDatabase.FindAssets("_Abyssal_Abyssal", new[] { Gen.TrimEnd('/') })) AssetDatabase.DeleteAsset(AssetDatabase.GUIDToAssetPath(g));
        var map = new Dictionary<Object, Object>();
        foreach (var n in new[] { "BossFx14", "BossFx14_Hand", "BossFx14_Ring" }) MakeAbyssal(n, map);
        AssetDatabase.SaveAssets();
        Debug.Log("[BossFx] build done: " + string.Join(", ", Directory.GetFiles(Out, "*.prefab").Select(Path.GetFileNameWithoutExtension)));
    }

    delegate void Prep(GameObject root);

    static void Make(string src, string name, Prep prep)
    {
        var root = Load(src);
        try
        {
            root.name = name;
            root.transform.localPosition = Vector3.zero; root.transform.localRotation = Quaternion.identity;
            prep?.Invoke(root);
            Clean(root);
            PrefabUtility.SaveAsPrefabAsset(root, Out + name + ".prefab");
        }
        finally { Object.DestroyImmediate(root); }
    }

    /// <summary>A plain scene copy of a prefab asset (the HDRP patch's Effect13.prefab carries a second, stray root object, so
    /// PrefabUtility.LoadPrefabContents refuses it; Instantiate takes the main root only).</summary>
    static GameObject Load(string path)
    {
        var asset = AssetDatabase.LoadAssetAtPath<GameObject>(path);
        if (!asset) throw new System.Exception("missing prefab " + path);
        var go = (GameObject)Object.Instantiate(asset);
        go.name = asset.name;
        return go;
    }

    /// <summary>Strips what the game must not run (shared by every game prefab).</summary>
    public static void Clean(GameObject root)
    {
        foreach (var t in root.GetComponentsInChildren<Transform>(true)) GameObjectUtility.RemoveMonoBehavioursWithMissingScript(t.gameObject);
        foreach (var c in root.GetComponentsInChildren<MagicFX5_ColliderTrigger>(true)) Object.DestroyImmediate(c, true);
        foreach (var c in root.GetComponentsInChildren<MagicFX5_RagdollTrigger>(true)) Object.DestroyImmediate(c, true);
        foreach (var c in root.GetComponentsInChildren<MagicFX5_PhysicsForce>(true)) Object.DestroyImmediate(c, true);
        foreach (var c in root.GetComponentsInChildren<Joint>(true)) Object.DestroyImmediate(c, true);
        foreach (var c in root.GetComponentsInChildren<Rigidbody>(true)) Object.DestroyImmediate(c, true);
        foreach (var c in root.GetComponentsInChildren<Collider>(true)) Object.DestroyImmediate(c, true);
        foreach (var s in root.GetComponentsInChildren<MagicFX5_EffectSettings>(true))
        { s.UseForce = false; s.UseRagdollForce = false; s.UseAnimatorTriggerAfterCollision = false; s.Targets = new Transform[0]; }
        foreach (var l in root.GetComponentsInChildren<Light>(true))
        {
            l.shadows = LightShadows.None;
            var hd = l.GetComponent<HDAdditionalLightData>();
            if (hd) hd.volumetricDimmer = 0.15f;
        }
        foreach (var r in root.GetComponentsInChildren<Renderer>(true)) { r.shadowCastingMode = ShadowCastingMode.Off; r.receiveShadows = false; r.lightProbeUsage = LightProbeUsage.Off; r.reflectionProbeUsage = ReflectionProbeUsage.Off; }
        foreach (var a in root.GetComponentsInChildren<AudioSource>(true)) { a.spatialBlend = 1; a.rolloffMode = AudioRolloffMode.Logarithmic; a.minDistance = Mathf.Max(a.minDistance, 4); a.maxDistance = Mathf.Min(a.maxDistance, 90); a.dopplerLevel = 0; }
        foreach (var ps in root.GetComponentsInChildren<ParticleSystem>(true))
        {
            var col = ps.collision; if (col.enabled && col.type == ParticleSystemCollisionType.World) col.enabled = false;   // no world physics queries
        }
    }

    // #13: the rift (CrackPortal + fragments) centred over the effect root in x/z, so the root goes right under `from`
    static void Prep13(GameObject root)
    {
        var portal = Find(root, "CrackPortal");
        if (!portal) { Debug.LogError("[BossFx] Effect13: no CrackPortal"); return; }
        var off = new Vector3(portal.localPosition.x, 0, portal.localPosition.z);
        foreach (var n in new[] { "CrackPortal", "CrackFragments", "CrackFragmentsExplosion" }) { var t = Find(root, n); if (t) t.localPosition -= off; }
        var ch = root.GetComponentInChildren<MagicFX5_ChainEffect>(true); if (ch) ch.OverrideStartPositionToChainCenter = true;
    }

    // #14 ring: the impact shockwave ring (WaveDecal) alone, at scale 1 under a fresh root, for the wind-up telegraph
    static void MakeRing()
    {
        var root = Load(Main + "Effect14.prefab");
        try
        {
            var w = Find(root, "WaveDecal");
            var go = new GameObject("BossFx14_Ring");
            var copy = Object.Instantiate(w.gameObject, go.transform);
            copy.name = "WaveDecal"; copy.transform.localPosition = new Vector3(0, 0.05f, 0); copy.transform.localRotation = w.rotation; copy.transform.localScale = Vector3.one;
            Clean(go);
            PrefabUtility.SaveAsPrefabAsset(go, Out + "BossFx14_Ring.prefab");
            Object.DestroyImmediate(go);
        }
        finally { Object.DestroyImmediate(root); }
    }

    // #15: the summon only - the skeleton, its run-at-target capsule / explosion and the flying bones go; the fire eruption
    // from the ground, its light / sound / shake and the burnt-ground decal stay
    static void PrepRise(GameObject root)
    {
        foreach (var tm in root.GetComponentsInChildren<MagicFX5_TransformMotion>(true))
        {
            var kill = new List<GameObject>();
            if (tm.Transform && tm.Transform.gameObject != root) kill.Add(tm.Transform.gameObject);
            // the skeleton's burst of fire / lava (its end in the demo) becomes the eruption where a crewman rises
            var burst = tm.ImpactGameObjectAtFinish;
            if (burst && burst != root)
            {
                burst.name = "Eruption"; burst.SetActive(true);
                burst.transform.SetParent(tm.transform, false); burst.transform.localPosition = new Vector3(0, 0.45f, 0);
                foreach (var f in burst.GetComponentsInChildren<MagicFX5_FollowTarget>(true)) Object.DestroyImmediate(f, true);
                foreach (var sh in burst.GetComponentsInChildren<MagicFX5_CinemachineImpulseTrigger>(true)) sh.Amplitude = 0.35f;
            }
            if (tm.DeactivateGameobjectAfterImpact && tm.DeactivateGameobjectAfterImpact != root) kill.Add(tm.DeactivateGameobjectAfterImpact);
            Object.DestroyImmediate(tm, true);
            foreach (var k in kill) if (k) Object.DestroyImmediate(k, true);
        }
        foreach (var d in root.GetComponentsInChildren<MagicFX5_DelayActivation>(true)) if (!d.GameObject) Object.DestroyImmediate(d, true);
        foreach (var a in root.GetComponentsInChildren<Animator>(true)) Object.DestroyImmediate(a.gameObject, true);
        foreach (var smr in root.GetComponentsInChildren<SkinnedMeshRenderer>(true)) Object.DestroyImmediate(smr.gameObject, true);
        var bones = Find(root, "BonesExplosion"); if (bones) Object.DestroyImmediate(bones.gameObject, true);
    }

    // #19 bomb: the flying part (trails, light, launch sound); MirrorBossFx moves it on the ballistic arc
    static void PrepBomb(GameObject root)
    {
        var ex = Find(root, "Explosion"); if (ex) Object.DestroyImmediate(ex.gameObject, true);
        foreach (var c in root.GetComponentsInChildren<MagicFX5_TransformMotion>(true)) Object.DestroyImmediate(c, true);
        foreach (var c in root.GetComponentsInChildren<MagicFX5_FreezeRotation>(true)) Object.DestroyImmediate(c, true);
    }

    // #19 ground: the burning marker (the pack's 2 s "accumulation") and the explosion (ShockWave, its delay set at run time to
    // the server's impact); the explosion sound moves under ShockWave, the marker's own shake goes
    static void PrepGround(GameObject root)
    {
        var ex = Find(root, "Explosion");
        var keep = new List<Transform>();
        foreach (Transform ch in root.transform) keep.Add(ch);
        ex.SetParent(root.transform, false); ex.localPosition = Vector3.zero;
        foreach (var t in keep) if (t != ex) Object.DestroyImmediate(t.gameObject, true);
        foreach (var c in root.GetComponentsInChildren<MagicFX5_TransformMotion>(true)) Object.DestroyImmediate(c, true);
        foreach (var c in root.GetComponentsInChildren<MagicFX5_FreezeRotation>(true)) Object.DestroyImmediate(c, true);
        var acc = Find(root, "AccumulationEffect");
        if (acc) foreach (Transform ch in acc) if (ch.name.StartsWith("CinemachineCameraShake")) { Object.DestroyImmediate(ch.gameObject, true); break; }
        var shock = Find(root, "ShockWave");
        foreach (Transform ch in ex) if (ch.name == "Audio" && shock) { ch.SetParent(shock, false); break; }
    }

    static Transform Find(GameObject root, string name) => root.GetComponentsInChildren<Transform>(true).FirstOrDefault(t => t.name == name);

    // ------------------------------------------------------------------ abyssal (teal / sea-green) variant
    static void MakeAbyssal(string name, Dictionary<Object, Object> map)
    {
        var root = Load(Out + name + ".prefab");
        try
        {
            root.name = name + "_Abyssal";
            foreach (var r in root.GetComponentsInChildren<Renderer>(true))
            {
                var mats = r.sharedMaterials;
                for (int i = 0; i < mats.Length; i++) if (mats[i]) mats[i] = AbyssalMaterial(mats[i], map);
                r.sharedMaterials = mats;
                if (r is TrailRenderer tr) tr.colorGradient = Shift(tr.colorGradient);
                if (r is LineRenderer lr) lr.colorGradient = Shift(lr.colorGradient);
            }
            foreach (var ps in root.GetComponentsInChildren<ParticleSystem>(true))
            {
                var m = ps.main; m.startColor = Shift(m.startColor);
                var col = ps.colorOverLifetime; if (col.enabled) col.color = Shift(col.color);
                var cbs = ps.colorBySpeed; if (cbs.enabled) cbs.color = Shift(cbs.color);
                var tr = ps.trails; if (tr.enabled) { tr.colorOverLifetime = Shift(tr.colorOverLifetime); tr.colorOverTrail = Shift(tr.colorOverTrail); }
            }
            foreach (var l in root.GetComponentsInChildren<Light>(true)) l.color = Shift(l.color);
            foreach (var c in root.GetComponentsInChildren<MagicFX5_ShaderColorCurve>(true)) { var so = new SerializedObject(c); ShiftGradients(so); }
            foreach (var c in root.GetComponentsInChildren<MagicFX5_Light>(true)) { var so = new SerializedObject(c); ShiftGradients(so); }
            PrefabUtility.SaveAsPrefabAsset(root, Out + name + "_Abyssal.prefab");
        }
        finally { Object.DestroyImmediate(root); }
    }

    static void ShiftGradients(SerializedObject so)
    {
        var it = so.GetIterator(); bool enter = true;
        while (it.Next(enter))
        {
            enter = true;
            if (it.propertyType == SerializedPropertyType.Gradient) { it.gradientValue = Shift(it.gradientValue); enter = false; }
            else if (it.propertyType == SerializedPropertyType.Color) it.colorValue = Shift(it.colorValue);
        }
        so.ApplyModifiedPropertiesWithoutUndo();
    }

    public static Color Shift(Color c)
    {
        Color.RGBToHSV(c, out float h, out float s, out float v);
        if (s < 0.08f) return c;          // greys / white / black stay
        var o = Color.HSVToRGB(AbyssalHue + (h > 0.5f && h < 0.95f ? 0.04f : 0f), s, v, true);   // violets a little bluer
        o.a = c.a; return o;
    }
    static Gradient Shift(Gradient g)
    {
        if (g == null) return null;
        var n = new Gradient { mode = g.mode };
        n.SetKeys(g.colorKeys.Select(k => new GradientColorKey(Shift(k.color), k.time)).ToArray(), g.alphaKeys);
        return n;
    }
    static ParticleSystem.MinMaxGradient Shift(ParticleSystem.MinMaxGradient g)
    {
        switch (g.mode)
        {
            case ParticleSystemGradientMode.Color: return new ParticleSystem.MinMaxGradient(Shift(g.color));
            case ParticleSystemGradientMode.TwoColors: return new ParticleSystem.MinMaxGradient(Shift(g.colorMin), Shift(g.colorMax));
            case ParticleSystemGradientMode.Gradient: return new ParticleSystem.MinMaxGradient(Shift(g.gradient));
            case ParticleSystemGradientMode.TwoGradients: return new ParticleSystem.MinMaxGradient(Shift(g.gradientMin), Shift(g.gradientMax));
            default: { var r = new ParticleSystem.MinMaxGradient(Shift(g.gradient)) { mode = g.mode }; return r; }
        }
    }

    static Material AbyssalMaterial(Material m, Dictionary<Object, Object> map)
    {
        if (map.TryGetValue(m, out var done)) return (Material)done;
        if (m.name.EndsWith("_Abyssal")) return m;
        var path = Gen + Safe(m.name) + "_Abyssal.mat";
        var copy = new Material(m) { name = m.name + "_Abyssal" };
        var sh = m.shader;
        for (int i = 0; i < sh.GetPropertyCount(); i++)
        {
            var id = sh.GetPropertyNameId(i);
            var type = sh.GetPropertyType(i);
            if (type == ShaderPropertyType.Color) copy.SetColor(id, Shift(m.GetColor(id)));
            else if (type == ShaderPropertyType.Texture && m.GetTexture(id) is Texture2D tex) { var t2 = AbyssalTexture(tex, map); if (t2) copy.SetTexture(id, t2); }
        }
        AssetDatabase.CreateAsset(copy, path);
        map[m] = copy;
        return copy;
    }

    /// <summary>A hue-shifted copy of a clearly coloured texture (mean saturation of the visible texels > 0.25); null = keep.</summary>
    static Texture2D AbyssalTexture(Texture2D tex, Dictionary<Object, Object> map)
    {
        if (map.TryGetValue(tex, out var done)) return (Texture2D)done;
        map[tex] = null;
        var srcPath = AssetDatabase.GetAssetPath(tex);
        var imp = AssetImporter.GetAtPath(srcPath) as TextureImporter;
        if (imp == null || imp.textureType == TextureImporterType.NormalMap || !imp.sRGBTexture) return null;
        int w = Mathf.Min(tex.width, 1024), h = Mathf.Min(tex.height, 1024);
        var rt = RenderTexture.GetTemporary(w, h, 0, RenderTextureFormat.ARGB32, RenderTextureReadWrite.sRGB);
        Graphics.Blit(tex, rt);
        var prev = RenderTexture.active; RenderTexture.active = rt;
        var read = new Texture2D(w, h, TextureFormat.RGBA32, false, false);
        read.ReadPixels(new Rect(0, 0, w, h), 0, 0); read.Apply();
        RenderTexture.active = prev; RenderTexture.ReleaseTemporary(rt);
        var px = read.GetPixels();
        double sat = 0, wsum = 0;
        foreach (var p in px) { Color.RGBToHSV(p, out _, out float s, out float v); float wt = p.a * v; sat += s * wt; wsum += wt; }
        float meanSat = wsum > 0 ? (float)(sat / wsum) : 0;
        if (meanSat < 0.25f) { Object.DestroyImmediate(read); return null; }
        for (int i = 0; i < px.Length; i++) { var a = px[i].a; px[i] = Shift(px[i]); px[i].a = a; }
        read.SetPixels(px); read.Apply();
        var outPath = Gen + Safe(tex.name) + "_Abyssal.png";
        File.WriteAllBytes(outPath, read.EncodeToPNG());
        Object.DestroyImmediate(read);
        AssetDatabase.ImportAsset(outPath);
        var ni = (TextureImporter)AssetImporter.GetAtPath(outPath);
        ni.textureType = imp.textureType; ni.sRGBTexture = true; ni.alphaIsTransparency = imp.alphaIsTransparency; ni.wrapMode = imp.wrapMode;
        ni.mipmapEnabled = imp.mipmapEnabled; ni.textureCompression = TextureImporterCompression.CompressedHQ; ni.SaveAndReimport();
        var t = AssetDatabase.LoadAssetAtPath<Texture2D>(outPath);
        map[tex] = t;
        Debug.Log($"[BossFx] abyssal texture {tex.name} (mean saturation {meanSat:F2}) -> {outPath}");
        return t;
    }

    static string Safe(string n) { foreach (var c in Path.GetInvalidFileNameChars()) n = n.Replace(c, '_'); return n.Replace(' ', '_'); }
}
