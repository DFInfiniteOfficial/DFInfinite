// HDRP pass 7: numeric check of the Alfar auroras (no screenshots) + the vegetation link check, one batch run.
//   -executeMethod DFMirrorAlfarCheck.Run   -> Logs/hdrp/alfar_check.txt
// Auroras: the pass 6 rule (320 m cells, 0.75 x share, drawn to 0.95 x the live far plane 380 m) against the pass 7 rule
// (256 m cells, two slots, drawn to alfar_aurora_distance) along the owner's live Alfar walk (Player.log of hdrp6).
#if DF_HDRP
using System.IO;
using System.Text;
using UnityEditor;
using UnityEngine;

public static class DFMirrorAlfarCheck
{
    // the owner's walk across the Alfar lands at night (perf-line positions, live Player.log 2026-10-30, Build_20261030_2019_hdrp6)
    static readonly Vector2[] Walk =
    {
        new Vector2(-2547, -6982), new Vector2(-2688, -6911), new Vector2(-2718, -6903), new Vector2(-2758, -6816), new Vector2(-2879, -6593),
        new Vector2(-2958, -6377), new Vector2(-2831, -6179), new Vector2(-2720, -5982), new Vector2(-2988, -6060), new Vector2(-2536, -6319),
        new Vector2(-2195, -5848), new Vector2(-2326, -5413), new Vector2(-2798, -5569), new Vector2(-2301, -5692), new Vector2(-2287, -6009),
        new Vector2(-2324, -6412), new Vector2(-2862, -6376), new Vector2(-3359, -6642), new Vector2(-4013, -6925), new Vector2(-4356, -7186),
        new Vector2(-3867, -7507), new Vector2(-3493, -7630), new Vector2(-2510, -7940), new Vector2(-2279, -8794), new Vector2(-1883, -8362),
        new Vector2(-988, -7840), new Vector2(-557, -7694), new Vector2(-191, -7622), new Vector2(91, -7194), new Vector2(924, -7104),
    };

    static float Hash(int a, int b, int c) { uint h = (uint)(a * 374761393 + b * 668265263 + c * 2246822519u); h = (h ^ (h >> 13)) * 1274126177u; return (h ^ (h >> 16)) / 4294967296f; }
    static float W(in RegionSample s) => Mathf.Clamp01(Mathf.Max(s.alfar * 1.5f, (s.race != null && s.race.Length > 2 ? s.race[2] : 0) * 0.8f));

    /// <summary>Pass 6 rule: one per 320 m cell, chance 0.75 x clamp(1.4 w) at the cell centre; anchor = path middle (approx. cell centre).</summary>
    static int OldCount(double px, double pz, float r)
    {
        const float C = 320f; int n = 0, cx = Mathf.FloorToInt((float)(px / C)), cz = Mathf.FloorToInt((float)(pz / C)), rr = Mathf.CeilToInt(r / C) + 1;
        for (int z = cz - rr; z <= cz + rr; z++)
            for (int x = cx - rr; x <= cx + rr; x++)
            {
                double ccx = (x + 0.5) * C, ccz = (z + 0.5) * C;
                var s = MirrorRegions.Sample(ccx, ccz); float w = s.valid ? W(s) : 0f;
                if (!(w > 0.08f && Hash(x, z, 7) < 0.75f * Mathf.Clamp01(w * 1.4f))) continue;
                if ((ccx - px) * (ccx - px) + (ccz - pz) * (ccz - pz) <= r * r) n++;
            }
        return n;
    }

    public static void Run()
    {
        DFMirrorHdrp.VegFix();   // repairs the vegetation links (in place) and checks them; idempotent, also runs with every player build
        var sb = new StringBuilder();
        sb.AppendLine("HDRP pass 7 Alfar check " + System.DateTime.Now.ToString("yyyy-MM-dd HH:mm"));
        sb.AppendLine("world (pass 7 rule): " + MirrorHdAurora.WorldSummary());
        float oldDraw = 380f * 0.95f, newDraw = MirrorVisualSettings.Float("alfar_aurora_distance", 1600f);
        sb.AppendLine($"walk point: Alfar share | pass 6: auroras within its real draw distance {oldDraw:F0} m (fully bright to {oldDraw * 0.75f:F0} m) | pass 7: within 500 m, within {newDraw:F0} m");
        int o1 = 0, n1 = 0, n2 = 0, zeroOld = 0, zeroNew = 0, alfarPts = 0;
        foreach (var p in Walk)
        {
            var s = MirrorRegions.Sample(p.x, p.y); float w = s.valid ? W(s) : 0f;
            int o = OldCount(p.x, p.y, oldDraw), ob = OldCount(p.x, p.y, oldDraw * 0.75f);
            MirrorHdAurora.CountAround(p.x, p.y, 500f, newDraw, out int a, out int b);
            sb.AppendLine($"  ({p.x:F0}, {p.y:F0}): {w:F2} | {o} ({ob} bright) | {a}, {b}");
            if (w > 0.08f) { alfarPts++; o1 += o; n1 += a; n2 += b; if (o == 0) zeroOld++; if (a == 0) zeroNew++; }
        }
        if (alfarPts > 0) sb.AppendLine($"mean over the {alfarPts} Alfar walk points: pass 6 {o1 / (float)alfarPts:F1} in range ({zeroOld} points with none); pass 7 {n1 / (float)alfarPts:F1} within 500 m ({zeroNew} with none), {n2 / (float)alfarPts:F1} within {newDraw:F0} m");
        var sh = Shader.Find("DFMirror/HDRP/Aurora");
        if (sh)
        {
            var tmp = new Material(sh);
            for (int i = 0; i < sh.passCount; i++) { try { ShaderUtil.CompilePass(tmp, i, true); } catch (System.Exception e) { sb.AppendLine("aurora shader compile pass " + i + ": " + e.Message); } }
            Object.DestroyImmediate(tmp);
            var msgs = ShaderUtil.GetShaderMessages(sh);
            int errs = 0; foreach (var m in msgs) if (m.severity == UnityEditor.Rendering.ShaderCompilerMessageSeverity.Error) { errs++; sb.AppendLine($"aurora shader error: {m.platform} {m.line} {m.message}"); }
            sb.AppendLine($"aurora shader: supported {sh.isSupported}, hasError {ShaderUtil.ShaderHasError(sh)}, errors {errs}");
        }
        else sb.AppendLine("aurora shader: NOT FOUND");
        int left = DFMirrorHdrp.VegLinks(false, _ => { });
        sb.AppendLine($"vegetation links / shaders still broken: {left}");
        var dir = Path.Combine(Path.GetDirectoryName(Path.GetDirectoryName(Application.dataPath)), "Logs", "hdrp");
        Directory.CreateDirectory(dir);
        File.WriteAllText(Path.Combine(dir, "alfar_check.txt"), sb.ToString());
        Debug.Log("[DFMirrorAlfarCheck]\n" + sb);
    }
}
#endif
