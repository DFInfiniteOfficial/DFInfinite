// Prints the hierarchy / timing of the copied KriptoFX prefabs (names, active state, components, delays, particle durations,
// lights) to the log, to design the event timing. -executeMethod DFMirrorBossFxDump.Run
using System.Text;
using UnityEditor;
using UnityEngine;

public static class DFMirrorBossFxDump
{
    const string Root = "Assets/DFMirror/BossFx/KriptoFX/";
    static readonly string[] Prefabs =
    {
        "Prefabs/MainEffects/High Quality/Effect13.prefab", "Prefabs/MainEffects/High Quality/Effect14.prefab",
        "Prefabs/MainEffects/High Quality/Effect15.prefab", "Prefabs/MainEffects/High Quality/Effect19.prefab",
        "Prefabs/HandEffect/Effect13_Hand.prefab", "Prefabs/HandEffect/Effect14_Hand.prefab", "Prefabs/HandEffect/Effect15_Hand.prefab",
        "EffectResources/SubPrefabs/Effect15_Skeleton.prefab", "EffectResources/SubPrefabs/Effect13_Chain.prefab",
    };

    public static void Run()
    {
        foreach (var p in Prefabs)
        {
            var go = AssetDatabase.LoadAssetAtPath<GameObject>(Root + p);
            var sb = new StringBuilder("[BossFxDump] ==== " + p + (go ? "" : " MISSING") + "\n");
            if (go) Walk(go.transform, 0, sb);
            Debug.Log(sb.ToString());
        }
    }

    static void Walk(Transform t, int depth, StringBuilder sb)
    {
        sb.Append(new string(' ', depth * 2)).Append(t.gameObject.activeSelf ? "+" : "-").Append(t.name)
          .Append($" pos({t.localPosition.x:F2},{t.localPosition.y:F2},{t.localPosition.z:F2}) s{t.localScale.x:F2}");
        foreach (var c in t.GetComponents<Component>())
        {
            if (c == null) { sb.Append(" [MISSING SCRIPT]"); continue; }
            if (c is Transform) continue;
            sb.Append(" [").Append(c.GetType().Name);
            if (c is ParticleSystem ps)
            {
                var m = ps.main;
                sb.Append($" dur{m.duration:F2} delay{m.startDelay.constantMax:F2} life{m.startLifetime.constantMax:F2} loop{(m.loop ? 1 : 0)} max{m.maxParticles} sim{m.simulationSpace}");
                var r = ps.GetComponent<ParticleSystemRenderer>();
                if (r && r.sharedMaterial) sb.Append(" mat=").Append(r.sharedMaterial.name).Append("/").Append(r.sharedMaterial.shader ? r.sharedMaterial.shader.name : "null");
            }
            else if (c is Light l) sb.Append($" {l.type} I{l.intensity:F1} range{l.range:F1} col({l.color.r:F2},{l.color.g:F2},{l.color.b:F2}) shadows{l.shadows}");
            else if (c is Renderer rr && !(c is ParticleSystemRenderer))
            {
                foreach (var mm in rr.sharedMaterials) sb.Append(" mat=").Append(mm ? mm.name + "/" + (mm.shader ? mm.shader.name : "null") : "null");
            }
            else if (c is AudioSource a) sb.Append(" clip=").Append(a.clip ? a.clip.name : "-").Append($" vol{a.volume:F2} 3d{a.spatialBlend:F1} max{a.maxDistance:F0} awake{(a.playOnAwake ? 1 : 0)}");
            else if (c is MonoBehaviour mb)
            {
                var so = new SerializedObject(mb); var it = so.GetIterator(); bool enter = true; int n = 0;
                while (it.NextVisible(enter) && n < 14)
                {
                    enter = false;
                    if (it.name == "m_Script") continue;
                    if (it.propertyType == SerializedPropertyType.Float) { sb.Append($" {it.name}={it.floatValue:F2}"); n++; }
                    else if (it.propertyType == SerializedPropertyType.Integer || it.propertyType == SerializedPropertyType.Enum) { sb.Append($" {it.name}={it.intValue}"); n++; }
                    else if (it.propertyType == SerializedPropertyType.Boolean) { sb.Append($" {it.name}={(it.boolValue ? 1 : 0)}"); n++; }
                    else if (it.propertyType == SerializedPropertyType.ObjectReference && it.objectReferenceValue) { sb.Append($" {it.name}->{it.objectReferenceValue.name}"); n++; }
                }
            }
            sb.Append("]");
        }
        sb.Append("\n");
        foreach (Transform ch in t) Walk(ch, depth + 1, sb);
    }
}
