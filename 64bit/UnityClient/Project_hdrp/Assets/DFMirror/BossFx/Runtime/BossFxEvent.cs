// Pirate boss event lines (Research/Notes/PIRATE_BOSS_ABILITIES.md "Client event contract") as the Java client hands them
// to the Unity player (DfMirrorBossFx.java):  "DFPB1 <unix ms received> [pb] <event> key=value key=value ..."
// The bare "[pb] ..." form (no envelope) is accepted too (tests, replays). Unknown keys are kept and ignored by the player.
// Free-text values are percent-encoded (%25 %20 %2C %3D %3B %7C). Pure C#: the parser tests run without a scene.
using System;
using System.Collections.Generic;
using System.Globalization;
using System.Text;

public sealed class BossFxEvent
{
    public string name;                 // appear / state / phase / cast / impact / cancel / minion / explode / fizzle / death / end
    public long receivedUnixMs;         // when the Java client received the line (0 = unknown: now)
    public readonly Dictionary<string, string> keys = new Dictionary<string, string>(StringComparer.Ordinal);
    public string raw;

    public string Str(string k, string def = null) => keys.TryGetValue(k, out var v) ? v : def;
    public string Text(string k) => keys.TryGetValue(k, out var v) ? Decode(v) : null;
    public int Int(string k, int def = 0) => keys.TryGetValue(k, out var v) && int.TryParse(v, NumberStyles.Integer, CultureInfo.InvariantCulture, out var i) ? i : def;
    public float Float(string k, float def = 0) => keys.TryGetValue(k, out var v) && float.TryParse(v, NumberStyles.Float, CultureInfo.InvariantCulture, out var f) ? f : def;
    public double Double(string k, double def = 0) => keys.TryGetValue(k, out var v) && double.TryParse(v, NumberStyles.Float, CultureInfo.InvariantCulture, out var f) ? f : def;

    /// <summary>A guid value "0x" + hex (also the Java side's *_actor keys); 0 for "-", missing or malformed.</summary>
    public ulong Guid(string k) => keys.TryGetValue(k, out var v) ? ParseGuid(v) : 0UL;

    /// <summary>A world position "x,y,z" (game axes, y up; Darkfall world == Unity world before the floating origin).</summary>
    public bool Pos(string k, out double x, out double y, out double z)
    {
        x = y = z = 0;
        return keys.TryGetValue(k, out var v) && ParsePos(v, out x, out y, out z);
    }

    /// <summary>"x,y,z;x,y,z;..." (the drowned spawn spots). Malformed entries are skipped.</summary>
    public List<(double x, double y, double z)> PosList(string k)
    {
        var list = new List<(double, double, double)>();
        if (!keys.TryGetValue(k, out var v) || string.IsNullOrEmpty(v) || v == "-") return list;
        foreach (var part in v.Split(';'))
            if (ParsePos(part, out var x, out var y, out var z)) list.Add((x, y, z));
        return list;
    }

    public static ulong ParseGuid(string v)
    {
        if (string.IsNullOrEmpty(v) || v == "-") return 0UL;
        if (v.StartsWith("0x", StringComparison.OrdinalIgnoreCase)) v = v.Substring(2);
        return ulong.TryParse(v, NumberStyles.HexNumber, CultureInfo.InvariantCulture, out var g) ? g : 0UL;
    }

    public static bool ParsePos(string v, out double x, out double y, out double z)
    {
        x = y = z = 0;
        if (string.IsNullOrEmpty(v)) return false;
        var p = v.Split(',');
        if (p.Length != 3) return false;
        const NumberStyles s = NumberStyles.Float;
        var c = CultureInfo.InvariantCulture;
        return double.TryParse(p[0], s, c, out x) && double.TryParse(p[1], s, c, out y) && double.TryParse(p[2], s, c, out z)
            && !double.IsNaN(x) && !double.IsNaN(y) && !double.IsNaN(z) && !double.IsInfinity(x) && !double.IsInfinity(y) && !double.IsInfinity(z);
    }

    /// <summary>Percent-decoding of the contract's free text (%25 %20 %2C %3D %3B %7C, and any other %XX).</summary>
    public static string Decode(string v)
    {
        if (v == null || v.IndexOf('%') < 0) return v;
        var sb = new StringBuilder(v.Length);
        for (int i = 0; i < v.Length; i++)
        {
            if (v[i] == '%' && i + 2 < v.Length && int.TryParse(v.Substring(i + 1, 2), NumberStyles.HexNumber, CultureInfo.InvariantCulture, out var b))
            { sb.Append((char)b); i += 2; }
            else sb.Append(v[i]);
        }
        return sb.ToString();
    }

    /// <summary>One line of the hand-over file (or a bare "[pb] ..." line). Null when it is not a pirate boss line.</summary>
    public static BossFxEvent Parse(string line)
    {
        if (string.IsNullOrEmpty(line)) return null;
        line = line.Trim();
        long ms = 0;
        if (line.StartsWith("DFPB1 ", StringComparison.Ordinal))
        {
            int sp = line.IndexOf(' ', 6);
            if (sp < 0 || !long.TryParse(line.Substring(6, sp - 6), NumberStyles.Integer, CultureInfo.InvariantCulture, out ms)) return null;
            line = line.Substring(sp + 1).TrimStart();
        }
        int k = line.IndexOf("[pb] ", StringComparison.Ordinal);
        if (k < 0) return null;
        var body = line.Substring(k + 5).Trim();
        if (body.Length == 0) return null;
        var parts = body.Split(new[] { ' ' }, StringSplitOptions.RemoveEmptyEntries);
        if (parts[0].IndexOf('=') >= 0) return null;  // no event name
        var e = new BossFxEvent { name = parts[0], receivedUnixMs = ms, raw = line };
        for (int i = 1; i < parts.Length; i++)
        {
            int eq = parts[i].IndexOf('=');
            if (eq <= 0) continue;
            e.keys[parts[i].Substring(0, eq)] = parts[i].Substring(eq + 1);
        }
        return e;
    }
}
