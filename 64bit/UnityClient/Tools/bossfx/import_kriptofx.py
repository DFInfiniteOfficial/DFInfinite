"""Restores the KriptoFX "Magic Effects Pack v5" copy that the pirate boss effects use (Asset Store licence: never in git).

    python import_kriptofx.py --pack "<...>/Assets/KriptoFX/Magic Effects Pack v5" [--project <Project_hdrp>]

What it does (2026-10-31, the steps of the first import, repeatable):
  1. reads the pack (the URP original) and its HDRP patch (URP and HDRP patches/HDRP_Patch.unitypackage, HDRP shader graphs,
     materials and prefabs with the same GUIDs), the patch wins;
  2. copies the GUID closure of effects #13 / #14 / #15 / #19 (+ their hand effects) and every MagicFX5 script into
     <project>/Assets/DFMirror/BossFx/KriptoFX with fresh deterministic GUIDs (md5 of "DFBossFx:" + the pack GUID), so a full
     import of the pack next to it never collides and the generated prefabs keep their links;
  3. patches the scripts for the game (no Cinemachine: one static shake hook; no physics push / ragdoll / rope pull; a light
     scale + cap; the target's material overlay only when allowed) and writes their asmdef (HDRP only);
  4. adds DFBossFxGain.hlsl + SG_Lighting.cginc and puts a "DFBossFxGain" node in front of the HDRP BaseColor (unlit graphs)
     / Emission (lit graphs) of the shader graphs (the night brightness rule, MirrorBossFx).
Then open the project (or batch -executeMethod DFMirrorBossFxTest.BuildAndRun) to build the game prefabs and test them.
The source project may be open in Unity: this script only reads it.
"""
import argparse, hashlib, io, json, os, re, shutil, sys, tarfile, uuid

HERE = os.path.dirname(os.path.abspath(__file__))
ROOTS = ["Prefabs/MainEffects/High Quality/Effect13.prefab", "Prefabs/MainEffects/High Quality/Effect14.prefab",
         "Prefabs/MainEffects/High Quality/Effect15.prefab", "Prefabs/MainEffects/High Quality/Effect19.prefab",
         "Prefabs/HandEffect/Effect13_Hand.prefab", "Prefabs/HandEffect/Effect14_Hand.prefab", "Prefabs/HandEffect/Effect15_Hand.prefab"]
PACK_PREFIX = "Assets/KriptoFX/Magic Effects Pack v5/"
GUID_RE = re.compile(rb"guid: ([0-9a-f]{32})|\\?\"guid\\?\"\s*:\s*\\?\"([0-9a-f]{32})|\"m_FunctionSource\"\s*:\s*\"([0-9a-f]{32})\"")
TEXT = (".prefab", ".mat", ".controller", ".anim", ".shadergraph", ".shadersubgraph", ".asset", ".mesh", ".meta", ".overrideController", ".mask")
NO_SCAN = (".png", ".tga", ".jpg", ".psd", ".exr", ".wav", ".mp3", ".ogg", ".fbx", ".obj", ".tif", ".tiff", ".cs")


def newguid(g):
    return hashlib.md5(("DFBossFx:" + g).encode()).hexdigest()


def load_pack(pack, patch):
    g = {}   # guid -> (rel inside the pack, bytes-getter of asset, bytes-getter of meta)
    for root, _, files in os.walk(pack):
        for f in files:
            if not f.endswith(".meta"):
                continue
            meta = os.path.join(root, f)
            m = re.search(rb"guid: ([0-9a-f]{32})", open(meta, "rb").read(400))
            if not m:
                continue
            asset = meta[:-5]
            if os.path.isfile(asset):
                rel = os.path.relpath(asset, pack).replace("\\", "/")
                g[m.group(1).decode()] = (rel, (lambda p=asset: open(p, "rb").read()), (lambda p=meta: open(p, "rb").read()))
    n = 0
    if patch and os.path.isfile(patch):
        entries = {}
        with tarfile.open(patch, "r:gz") as tf:
            for mem in tf.getmembers():
                if not mem.isfile():
                    continue
                parts = mem.name.replace("\\", "/").lstrip("./").split("/")
                if len(parts) != 2:
                    continue
                entries.setdefault(parts[0], {})[parts[1]] = tf.extractfile(mem).read()
        for guid, e in entries.items():
            if "pathname" not in e or "asset" not in e:
                continue
            path = e["pathname"].decode("utf-8").splitlines()[0].strip()
            if not path.startswith(PACK_PREFIX):
                continue
            rel = path[len(PACK_PREFIX):]
            g[guid] = (rel, (lambda b=e["asset"]: b), (lambda b=e.get("asset.meta", b""): b))
            n += 1
    print(f"pack: {len(g)} assets ({n} from the HDRP patch)")
    return g


def closure(g):
    want = [k for k, v in g.items() if v[0] in ROOTS]
    if len(want) != len(ROOTS):
        sys.exit("roots not found in the pack: " + ", ".join(r for r in ROOTS if r not in {v[0] for v in g.values()}))
    seen, order = set(), []
    while want:
        k = want.pop()
        if k in seen or k not in g:
            continue
        seen.add(k); order.append(k)
        if os.path.splitext(g[k][0])[1].lower() in NO_SCAN:
            continue
        for m in GUID_RE.finditer(g[k][1]()):
            gg = (m.group(1) or m.group(2) or m.group(3)).decode()
            if gg not in seen:
                want.append(gg)
    for k, v in g.items():   # every script (they depend on each other by type, not GUID)
        if v[0].startswith("EffectResources/Scripts/") and v[0].endswith(".cs") and k not in seen:
            seen.add(k); order.append(k)
    return order


def sub(t, a, b, f):
    if a not in t:
        sys.exit(f"script patch anchor not found in {f}: {a[:70]!r} (pack version changed?)")
    return t.replace(a, b, 1)


SHAKE = '''using System.Collections;
using UnityEngine;

// DFMirror BossFx (2026-10-31): Cinemachine removed. When this part of the effect turns on, it asks the game for a camera shake
// through one static hook (MirrorBossFx answers it: a mild PvP-friendly shake, scaled / switched off in DFMirrorVisuals.ini).
namespace MagicFX5
{
    public class MagicFX5_CinemachineImpulseTrigger : MonoBehaviour
    {
        public MagicFX5_EffectSettings EffectSettings;
        [Tooltip("Relative strength of this shake (1 = the pack's main impact).")] public float Amplitude = 1f;

        /// <summary>(world position, relative strength). Null = no shake.</summary>
        public static System.Action<Vector3, float> Shake;

        void OnEnable()
        {
            if (EffectSettings != null && EffectSettings.UseCameraShakeCinemachine && Shake != null) StartCoroutine(OneFrameDelay());
        }

        void OnDisable() { StopAllCoroutines(); }

        IEnumerator OneFrameDelay()
        {
            yield return null; // as the original: Instantiate -> OnEnable -> delay scripts, so shake one frame later
            Shake?.Invoke(transform.position, Amplitude);
        }
    }
}
'''

ASMDEF = '''{
    "name": "DFBossFx.MagicFX5",
    "rootNamespace": "MagicFX5",
    "references": [
        "Unity.RenderPipelines.Core.Runtime",
        "Unity.RenderPipelines.HighDefinition.Runtime"
    ],
    "includePlatforms": [],
    "excludePlatforms": [],
    "allowUnsafeCode": false,
    "overrideReferences": false,
    "precompiledReferences": [],
    "autoReferenced": true,
    "defineConstraints": [],
    "versionDefines": [
        {
            "name": "com.unity.render-pipelines.high-definition",
            "expression": "0.0",
            "define": "USING_HDRP"
        }
    ],
    "noEngineReferences": false
}
'''

GAIN_HLSL = """// DFMirror BossFx (2026-10-31): one global brightness gain on the KriptoFX effects' self-lit colour, set by MirrorBossFx every
// frame from MirrorLighting.Current (night share / exposure) and DFMirrorVisuals.ini. 0 (never set) = 1 = the pack's own look.
#ifndef DFBOSSFX_GAIN_INCLUDED
#define DFBOSSFX_GAIN_INCLUDED
float _DFBossFxGain;
void DFBossFxGain_float(float3 In, out float3 Out)
{
    float g = _DFBossFxGain > 0 ? _DFBossFxGain : 1;
    Out = In * g;
}
void DFBossFxGain_half(half3 In, out half3 Out)
{
    half g = _DFBossFxGain > 0 ? (half)_DFBossFxGain : (half)1;
    Out = In * g;
}
#endif
"""


def patch_script(name, t):
    f = name
    if name == "MagicFX5_CinemachineImpulseTrigger.cs":
        return SHAKE
    if name == "MagicFX5_PhysicsForce.cs":
        t = re.sub(r'public void SetForce\(\)\s*\{.*?\n        \}\n', 'public void SetForce()\n        {\n            // DFMirror BossFx: no physics push - knockback comes from the server.\n        }\n', t, flags=re.S)
        t = sub(t, 'if (EffectSettings.UseForce) Invoke("SetForce", Delay);', '// DFMirror BossFx: disabled (server-side knockback)', f)
        return sub(t, 'if (EffectSettings.UseForce) CancelInvoke("SetForce");', '', f)
    if name == "MagicFX5_RagdollTrigger.cs":
        i = t.index('        private List<Hip>')
        return t[:i] + '''        // DFMirror BossFx: the demo ragdoll is removed (damage, knockback and death come from the server). The fields stay so the
        // copied prefabs keep loading; the component does nothing.
    }
}
'''
    if name == "MagicFX5_RopePhysics.cs":
        t = sub(t, '        void FixedUpdate()\n        {', '        void FixedUpdate()\n        {\n            return; // DFMirror BossFx: no pull force on the target - the server moves the player\n#pragma warning disable CS0162', f)
        j = t.index('#pragma warning disable CS0162'); k = t.index('        }\n', j)
        return t[:k] + '#pragma warning restore CS0162\n' + t[k:]
    if name == "MagicFX5_CollisionImpactEffect.cs":
        t = sub(t, '    public class MagicFX5_CollisionImpactEffect : MagicFX5_IScriptInstance\n    {', '    public class MagicFX5_CollisionImpactEffect : MagicFX5_IScriptInstance\n    {\n        /// <summary>DFMirror BossFx: add the burning material to the target\'s own renderers (off by default: the mirror owns the actors\' materials).</summary>\n        public static bool AllowSkinMaterial = false;\n', f)
        t = sub(t, '            if (ImpactSkinMaterial != null)\n            {\n                matInstance', '            if (ImpactSkinMaterial != null && AllowSkinMaterial)\n            {\n                matInstance', f)
        t = sub(t, '            if (ImpactSkinMaterial != null)\n            {\n                var matSettings', '            if (matInstance != null)\n            {\n                var matSettings', f)
        t = sub(t, '            if (ImpactSkinMaterial != null)\n            {\n                Renderer rend', '            if (matInstance != null)\n            {\n                Renderer rend', f)
        return sub(t, '            _materialInstances.Clear();', '            DeactivateMesh = false; // DFMirror BossFx: never hide a player\'s / monster\'s mesh\n            _materialInstances.Clear();', f)
    if name == "MagicFX5_Light.cs":
        t = sub(t, '    public class MagicFX5_Light : MagicFX5_IScriptInstance\n    {', '    public class MagicFX5_Light : MagicFX5_IScriptInstance\n    {\n        /// <summary>DFMirror BossFx: scene-light scale (night / day, DFMirrorVisuals.ini) and a cap, set by MirrorBossFx every frame.</summary>\n        public static float GlobalScale = 1f, MaxIntensity = float.MaxValue;\n', f)
        t = sub(t, '_light.intensity = IntensityOverTime.Evaluate(0);', '_light.intensity = Mathf.Min(IntensityOverTime.Evaluate(0) * _startIntensity * GlobalScale, MaxIntensity);', f)
        return sub(t, '_light.intensity = IntensityOverTime.Evaluate(leftTime / Duration) * _startIntensity;', '_light.intensity = Mathf.Min(IntensityOverTime.Evaluate(leftTime / Duration) * _startIntensity * GlobalScale, MaxIntensity);', f)
    return t


GAIN_PLAN = {"ParticlesUnlit.shadergraph": "SurfaceDescription.BaseColor", "Nebula.shadergraph": "SurfaceDescription.BaseColor",
             "Lit.shadergraph": "SurfaceDescription.Emission", "Chain.shadergraph": "SurfaceDescription.Emission",
             "ParallaxDecalLit.shadergraph": "SurfaceDescription.Emission"}   # Distortion samples the scene colour: no gain


def insert_gain(name, txt, hlsl_guid):
    if name not in GAIN_PLAN or "DFBossFxGain" in txt:
        return txt
    objs = [json.loads(c) for c in txt.split("\n\n") if c.strip()]
    g = objs[0]
    blocks = [o["m_ObjectId"] for o in objs if o.get("m_Type", "").endswith("BlockNode") and o.get("m_SerializedDescriptor") == GAIN_PLAN[name]]
    edges = [e for e in g["m_Edges"] if e["m_InputSlot"]["m_Node"]["m_Id"] in blocks]
    if len(edges) != 1:
        sys.exit(f"{name}: {len(edges)} edges into {GAIN_PLAN[name]} (expected 1)")
    e = edges[0]
    node, sin, sout = uuid.uuid4().hex, uuid.uuid4().hex, uuid.uuid4().hex
    objs.append({"m_SGVersion": 1, "m_Type": "UnityEditor.ShaderGraph.CustomFunctionNode", "m_ObjectId": node, "m_Group": {"m_Id": ""},
                 "m_Name": "DFBossFxGain (Custom Function)",
                 "m_DrawState": {"m_Expanded": True, "m_Position": {"serializedVersion": "2", "x": -300.0, "y": 0.0, "width": 200.0, "height": 100.0}},
                 "m_Slots": [{"m_Id": sin}, {"m_Id": sout}], "synonyms": ["code", "HLSL"], "m_Precision": 0, "m_PreviewExpanded": False,
                 "m_DismissedVersion": 0, "m_PreviewMode": 0, "m_CustomColors": {"m_SerializableColors": []}, "m_SourceType": 0,
                 "m_FunctionName": "DFBossFxGain", "m_FunctionSource": hlsl_guid, "m_FunctionBody": "Out = In;"})
    for sid, idx, nm, st in ((sin, 0, "In", 0), (sout, 1, "Out", 1)):
        objs.append({"m_SGVersion": 0, "m_Type": "UnityEditor.ShaderGraph.Vector3MaterialSlot", "m_ObjectId": sid, "m_Id": idx, "m_DisplayName": nm,
                     "m_SlotType": st, "m_Hidden": False, "m_ShaderOutputName": nm, "m_StageCapability": 3,
                     "m_Value": {"x": 0.0, "y": 0.0, "z": 0.0}, "m_DefaultValue": {"x": 0.0, "y": 0.0, "z": 0.0}, "m_Labels": []})
    g["m_Nodes"].append({"m_Id": node})
    g["m_Edges"].remove(e)
    g["m_Edges"].append({"m_OutputSlot": e["m_OutputSlot"], "m_InputSlot": {"m_Node": {"m_Id": node}, "m_SlotId": 0}})
    g["m_Edges"].append({"m_OutputSlot": {"m_Node": {"m_Id": node}, "m_SlotId": 1}, "m_InputSlot": e["m_InputSlot"]})
    print("  gain node ->", name, GAIN_PLAN[name])
    return "\n\n".join(json.dumps(o, indent=4) for o in objs) + "\n\n"


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--pack", required=True, help='the "Magic Effects Pack v5" folder of a project that has the pack imported')
    ap.add_argument("--patch", default=None, help="HDRP_Patch.unitypackage (default: inside the pack)")
    ap.add_argument("--project", default=os.path.normpath(os.path.join(HERE, "..", "..", "Project_hdrp")))
    a = ap.parse_args()
    patch = a.patch or os.path.join(a.pack, "URP and HDRP patches", "HDRP_Patch.unitypackage")
    dst = os.path.join(a.project, "Assets", "DFMirror", "BossFx", "KriptoFX")
    g = load_pack(a.pack, patch)
    order = closure(g)
    remap = {k: newguid(k) for k in order}
    pat = re.compile("|".join(sorted(remap, key=len, reverse=True)))
    hlsl_guid = hashlib.md5(b"DFBossFx:DFBossFxGain.hlsl").hexdigest()
    for k in order:
        rel, get_asset, get_meta = g[k]
        out = os.path.join(dst, rel)
        os.makedirs(os.path.dirname(out), exist_ok=True)
        ext = os.path.splitext(rel)[1].lower()
        data = get_asset()
        if ext in TEXT and (data[:5] == b"%YAML" or ext in (".shadergraph", ".shadersubgraph")):
            t = pat.sub(lambda m: remap[m.group(0)], data.decode("utf-8"))
            if ext == ".shadergraph":
                t = insert_gain(os.path.basename(rel), t, hlsl_guid)
            open(out, "w", encoding="utf-8", newline="").write(t)
        elif ext == ".cs":
            t = patch_script(os.path.basename(rel), data.decode("utf-8-sig").replace("\r\n", "\n"))
            open(out, "w", encoding="utf-8", newline="").write(t)
        else:
            open(out, "wb").write(data)
        open(out + ".meta", "w", encoding="utf-8", newline="").write(pat.sub(lambda m: remap[m.group(0)], get_meta().decode("utf-8")))
    sdir = os.path.join(dst, "EffectResources", "Scripts")
    open(os.path.join(sdir, "DFBossFx.MagicFX5.asmdef"), "w", encoding="utf-8", newline="\n").write(ASMDEF)
    shd = os.path.join(dst, "EffectResources", "Shaders")
    open(os.path.join(shd, "DFBossFxGain.hlsl"), "w", encoding="utf-8", newline="\n").write(GAIN_HLSL)
    open(os.path.join(shd, "DFBossFxGain.hlsl.meta"), "w", encoding="utf-8", newline="\n").write(
        "fileFormatVersion: 2\nguid: %s\nShaderIncludeImporter:\n  externalObjects: {}\n  userData: \n  assetBundleName: \n  assetBundleVariant: \n" % hlsl_guid)
    print(f"copied {len(order)} assets into {dst}")


if __name__ == "__main__":
    main()
