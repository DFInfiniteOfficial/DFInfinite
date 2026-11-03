// 2026-11-01 headless check of the underwater air gate (MirrorAirGate): no weather / atmosphere effect under water, a 0.25 s
// fade at the surface crossing, everything back on surfacing. Numeric, no screenshots, no player.
//   hdrp_unity.ps1 -What "underwater air check" -Log underwater_air_check -UArgs "-executeMethod DFMirrorUnderwaterAirTest.Run"
// Checks: the gate's easing (both ways, Changing), a world-anchored field (MirrorFxField: emission k x gate, its renderer's tint
// alpha faded by a property block, switched off at 0, back on at 1 without a block), a renderer its owner had switched off stays
// off after surfacing, and destroyed renderers drop out. Writes Logs/hdrp/underwater_air_check.txt.
using System.Globalization;
using System.IO;
using System.Text;
using UnityEditor;
using UnityEngine;

public static class DFMirrorUnderwaterAirTest
{
    static readonly StringBuilder log = new StringBuilder();
    static int fails;
    static void L(string s) { log.AppendLine(s); Debug.Log("[UnderwaterAirTest] " + s); }
    static void Check(bool ok, string what) { if (!ok) fails++; L((ok ? "PASS " : "FAIL ") + what); }
    static string F(float v) => v.ToString("0.###", CultureInfo.InvariantCulture);

    public static void Run()
    {
        fails = 0; log.Clear();
        try { RunInner(); }
        catch (System.Exception e) { fails++; L("EXCEPTION " + e); }
        MirrorAirGate.Reset();
        L(fails == 0 ? "RESULT PASS" : $"RESULT FAIL ({fails})");
        var path = Path.Combine(Path.GetDirectoryName(Application.dataPath), "..", "Logs", "hdrp", "underwater_air_check.txt");
        Directory.CreateDirectory(Path.GetDirectoryName(path));
        File.WriteAllText(path, log.ToString());
        Debug.Log("[UnderwaterAirTest] written " + Path.GetFullPath(path));
        if (Application.isBatchMode) EditorApplication.Exit(fails == 0 ? 0 : 1);
    }

    static void RunInner()
    {
        // ---- easing
        MirrorAirGate.Reset();
        Check(MirrorAirGate.Visible == 1f, "starts in the air (visible 1)");
        MirrorAirGate.Step(true, 0.1f);
        Check(Mathf.Abs(MirrorAirGate.Visible - 0.6f) < 1e-3f && MirrorAirGate.Changing, $"0.1 s under water -> {F(MirrorAirGate.Visible)} (0.6), changing");
        MirrorAirGate.Step(true, 0.2f);
        Check(MirrorAirGate.Visible == 0f, $"0.3 s under water -> {F(MirrorAirGate.Visible)} (0)");
        MirrorAirGate.Step(true, 0.1f);
        Check(MirrorAirGate.Visible == 0f && !MirrorAirGate.Changing && MirrorAirGate.Underwater, "stays 0, not changing, underwater flag");
        MirrorAirGate.Step(false, 0.125f);
        Check(Mathf.Abs(MirrorAirGate.Visible - 0.5f) < 1e-3f, $"surfacing 0.125 s -> {F(MirrorAirGate.Visible)} (0.5)");
        MirrorAirGate.Step(false, 1f);
        Check(MirrorAirGate.Visible == 1f && !MirrorAirGate.Underwater, "surfaced -> 1");
        MirrorAirGate.Step(true, 0f, snap: true);
        Check(MirrorAirGate.Visible == 0f, "snap (edit mode) -> 0 at once");
        MirrorAirGate.Reset();

        // ---- a world-anchored field and its renderer
        var refs = MirrorVisualAssets.Get();
        Check(refs && refs.particleAlpha, "particle material (Resources/DFMirrorVisualAssets)");
        if (!refs || !refs.particleAlpha) return;
        var root = new GameObject("underwater air test");
        try
        {
            var mat = MirrorFx.Mat(refs.particleAlpha, "test air", MirrorFxTextures.Puff, 1f);
            var baseTint = mat.HasProperty("_Tint") ? mat.GetColor("_Tint") : Color.white;
            var field = new MirrorFxField { name = "test mist", nearR = 20, farR = 40, density = 0.05f, maxParticles = 500, weight = c => 1f }.Build(root.transform, mat);
            Check(MirrorAirGate.Registered >= 1, $"MirrorFxField.Build registers its renderer ({MirrorAirGate.Registered})");
            var ctx = new FxCtx { cam = Vector3.zero, dt = 0.05f, viewDistance = 400, quality = 1, seaLevelY = -1000 };
            field.Tick(ctx, 1f, Color.white);
            Check(Mathf.Abs(field.LastK - 1f) < 1e-4f, $"in the air the field runs at k {F(field.LastK)}");

            // an owner-disabled renderer under the gate
            var other = new GameObject("owner-off", typeof(ParticleSystem)).GetComponent<ParticleSystemRenderer>();
            other.transform.SetParent(root.transform, false); other.sharedMaterial = mat; other.enabled = false;
            MirrorAirGate.Register(other);

            MirrorAirGate.Force(0.5f);
            var mpb = new MaterialPropertyBlock();
            field.pr.GetPropertyBlock(mpb);
            var c = mpb.GetColor("_Tint");
            Check(field.pr.HasPropertyBlock() && Mathf.Abs(c.a - baseTint.a * 0.5f) < 1e-3f && field.pr.enabled, $"half way: tint alpha {F(c.a)} (base {F(baseTint.a)} x 0.5), renderer on");
            field.Tick(ctx, 1f, Color.white);
            Check(Mathf.Abs(field.LastK - 0.5f) < 1e-4f, $"half way the field emits at k {F(field.LastK)} (0.5)");

            MirrorAirGate.Force(0f);
            field.Tick(ctx, 1f, Color.white);
            Check(!field.pr.enabled && field.LastK == 0f, $"under water: renderer off, k {F(field.LastK)}");

            MirrorAirGate.Force(1f);
            field.Tick(ctx, 1f, Color.white);
            Check(field.pr.enabled && !field.pr.HasPropertyBlock() && Mathf.Abs(field.LastK - 1f) < 1e-4f, "surfaced: renderer back on, no property block, k 1");
            Check(!other.enabled, "a renderer its owner had switched off stays off after surfacing");

            // a renderer registered while the gate is closed gets hidden at the next step
            MirrorAirGate.Force(0f);
            var late = new GameObject("late", typeof(ParticleSystem)).GetComponent<ParticleSystemRenderer>();
            late.transform.SetParent(root.transform, false); late.sharedMaterial = mat;
            MirrorAirGate.Register(late);
            MirrorAirGate.Step(true, 0.05f);
            Check(!late.enabled, "a renderer registered under water is hidden at the next step");
            MirrorAirGate.Step(false, 1f);
            Check(late.enabled, "... and shown on surfacing");

            int before = MirrorAirGate.Registered;
            Object.DestroyImmediate(late.gameObject);
            MirrorAirGate.Force(0.5f); MirrorAirGate.Force(1f);
            Check(MirrorAirGate.Registered == before - 1, $"destroyed renderers drop out ({before} -> {MirrorAirGate.Registered})");
            Object.DestroyImmediate(mat);
        }
        finally { Object.DestroyImmediate(root); }
    }
}
