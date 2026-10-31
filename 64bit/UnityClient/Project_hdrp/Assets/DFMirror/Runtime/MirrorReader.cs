// Reads the DF64 mirror block every frame (seqlock snapshot) and hands the decoded frame to the other Mirror* components.
// Execution order: runs before MirrorCamera / MirrorEnvironment / MirrorActors (which read Current in their LateUpdate/Update).
using System;
using System.Collections.Generic;
using DFMirror;
using UnityEngine;

[DefaultExecutionOrder(-1000)]
public class MirrorReader : MonoBehaviour
{
    public static MirrorReader Instance { get; private set; }

    [Tooltip("Shared memory name (spec: Local\\DF64UnityMirror_v1). -dfMirrorName overrides.")]
    public string mappingName = MirrorProtocol.MappingName;
    [Tooltip("Seconds between attempts to open the mapping while the client is not running.")]
    public float retrySeconds = 0.5f;
    [Tooltip("Snapshot attempts per frame when the writer is mid-write.")]
    public int maxAttempts = 4;
    [Tooltip("Quit the player when the client sets the shutting-down flag or its window disappears.")]
    public bool quitWithClient = true;

    public bool Connected => shm != null;
    /// <summary>The open mirror mapping (null until connected); the v1.2 UI overlay reads its header from it.</summary>
    public MirrorSharedMemory Memory => shm;
    public bool HasFrame { get; private set; }
    public MirrorHeader Current;               // last accepted frame
    public readonly List<MirrorActorState> Actors = new List<MirrorActorState>();
    /// <summary>v1.1 parts of the last frame (empty for a v1.0 writer), in table order.</summary>
    public readonly List<MirrorPartState> Parts = new List<MirrorPartState>();
    public byte[] BoneData => bones;
    /// <summary>v1.3 effects block of the last frame (raw bytes from eventTableOffset; EffectsBytes = 0 when none).</summary>
    public byte[] EffectsData => fxBuf;
    public int EffectsBytes { get; private set; }            // bone bytes of the last frame, index = boneOffset - boneDataOffset
    public uint BoneDataOffset => Current.boneDataOffset;
    public ulong FramesAccepted { get; private set; }
    public ulong FramesTorn { get; private set; }
    public bool NewFrameThisUpdate { get; private set; }
    /// <summary>The accepted frame carried only a header (load screen / shutdown; the actor, part and effect tables were not read).</summary>
    public bool HeaderOnlyThisUpdate { get; private set; }
    public ulong HeaderOnlyFrames { get; private set; }
    public event Action<MirrorReader> FrameReceived;

    MirrorSharedMemory shm;
    float nextTry;
    readonly byte[] header = new byte[MirrorProtocol.HeaderBytes];
    byte[] actorBuf = new byte[64 * MirrorProtocol.ActorBytes];
    byte[] bones = new byte[64 * 1024];
    byte[] partBuf = new byte[64 * MirrorProtocol.PartBytes];
    byte[] fxBuf = new byte[64 * 1024];
    byte[] actorExtraBuf = new byte[64 * MirrorProtocol.ActorExtraBytes], partExtraBuf = new byte[64 * MirrorProtocol.PartExtraBytes];
    public int PartExtrasBytes { get; private set; }
    /// <summary>v1.5 flags bit5: the client lost its D3D device and publishes no more world frames.</summary>
    public bool RenderLost => HasFrame && Current.RenderLost;
    /// <summary>AUDIT3 W4-A / U3: header flags bit6 - the client draws this frame itself and hides the Unity window. The world
    /// streamer, actors, effects, env probe and camera idle meanwhile and MirrorPerf runs at 5 fps.</summary>
    public bool ClientSceneActive => HasFrame && Current.ClientScene;

    /// <summary>AUDIT3 L5-05: effective shader name of material m of a part (part extras +368 char[3][48] = materials 1..3 when the
    /// global shader is off). Material 0, a global shader, an empty entry or no extras = the part's own shaderName.</summary>
    public string PartMaterialShader(in MirrorPartState p, int material)
    {
        var t = TableShader(p, material);   // v1.7: every material's own shader
        if (t != null) return t;
        if (material <= 0 || material > 3 || !p.HasExtras || (p.extraFlags & MirrorProtocol.PartExtraGlobalShader) != 0) return p.shaderName;
        int o = p.ExtraIndex * MirrorProtocol.PartExtraBytes;
        if (o + MirrorProtocol.PartExtraBytes > PartExtrasBytes) return p.shaderName;
        var s = MirrorProtocol.ReadName(partExtraBuf, o + MirrorProtocol.PX_MaterialShaders + MirrorProtocol.PartExtraShaderBytes * (material - 1), MirrorProtocol.PartExtraShaderBytes);
        return string.IsNullOrEmpty(s) ? p.shaderName : s;
    }

    /// <summary>v1.5 part extras: material m's diffuse (dye colour, rgba) of the part whose ExtraIndex is given. False = no state for it.</summary>
    public bool TryGetPartMaterialDiffuse(int extraIndex, int material, out Color c)
    {
        c = Color.white;
        int o = extraIndex * MirrorProtocol.PartExtraBytes;
        if (extraIndex < 0 || material < 0 || o + MirrorProtocol.PartExtraBytes > PartExtrasBytes) return false;
        if (material >= Math.Min(BitConverter.ToUInt32(partExtraBuf, o + 4), (uint)MirrorProtocol.PartExtraMaterials)) return false;
        int m = o + MirrorProtocol.PX_Materials + material * MirrorProtocol.PartExtraMaterialBytes + 16;   // f32[4] ambient, then f32[4] diffuse
        c = new Color(BitConverter.ToSingle(partExtraBuf, m), BitConverter.ToSingle(partExtraBuf, m + 4), BitConverter.ToSingle(partExtraBuf, m + 8), BitConverter.ToSingle(partExtraBuf, m + 12));
        return true;
    }
    /// <summary>Round 2: material m's local ambient, diffuse and shaderUse (part extras per material +0 / +16 / +36). shaderUse 0 =
    /// unknown (pre-round-2 writer or unresolved shader): callers keep the v1.5 rule.</summary>
    public bool TryGetPartMaterial(int extraIndex, int material, out Color diffuse, out Vector4 ambient, out uint shaderUse)
    {
        diffuse = Color.white; ambient = Vector4.zero; shaderUse = 0;
        int o = extraIndex * MirrorProtocol.PartExtraBytes;
        if (extraIndex < 0 || material < 0 || o + MirrorProtocol.PartExtraBytes > PartExtrasBytes) return false;
        if (material >= Math.Min(BitConverter.ToUInt32(partExtraBuf, o + 4), (uint)MirrorProtocol.PartExtraMaterials)) return false;
        int m = o + MirrorProtocol.PX_Materials + material * MirrorProtocol.PartExtraMaterialBytes;
        float F(int k) => BitConverter.ToSingle(partExtraBuf, m + k);
        ambient = new Vector4(F(0), F(4), F(8), F(12));
        diffuse = new Color(F(16), F(20), F(24), F(28));
        shaderUse = BitConverter.ToUInt32(partExtraBuf, m + MirrorProtocol.PXM_ShaderUse);
        return true;
    }

    /// <summary>Tests: install a part-extras buffer (as the snapshot would) without a writer.</summary>
    public void SetPartExtrasForTest(byte[] buf, int bytes) { partExtraBuf = buf; PartExtrasBytes = bytes; }

    // ---- v1.7 material shader table (decoded once per accepted table frame)
    readonly string[] materialShaderNames = new string[MirrorProtocol.MaxMaterialShaderNames];
    int materialShaderNameCount, materialShaderRowCount;
    byte[] materialShaderRows = new byte[0];
    /// <summary>v1.7: parts with a row in the material shader table this frame (0 = the writer sends none: the v1.5 rule).</summary>
    public int MaterialShaderRowCount => materialShaderRowCount;

    /// <summary>v1.7: material m's effective shader from the table (null = no table / no entry).</summary>
    public string TableShader(in MirrorPartState p, int material)
    {
        if (p.tableSlot <= 0 || p.tableSlot > materialShaderRowCount || material < 0 || material >= MirrorProtocol.MaterialShaderSlots) return null;
        int k = BitConverter.ToUInt16(materialShaderRows, (p.tableSlot - 1) * MirrorProtocol.MaterialShaderRowBytes + material * 2);
        return k < materialShaderNameCount ? materialShaderNames[k] : null;
    }

    /// <summary>True when the writer told material m's own shader (table entry, part extras 1..3 entry, or the part's global
    /// shader); false = PartMaterialShader only fell back to material 0's shader (v1.5 writers: every material above 3).</summary>
    public bool HasOwnMaterialShader(in MirrorPartState p, int material)
    {
        if (material <= 0 || TableShader(p, material) != null) return true;
        if (!p.HasExtras) return false;
        if ((p.extraFlags & MirrorProtocol.PartExtraGlobalShader) != 0) return true;
        if (material > 3) return false;
        int o = p.ExtraIndex * MirrorProtocol.PartExtraBytes;
        if (o + MirrorProtocol.PartExtraBytes > PartExtrasBytes) return false;
        return partExtraBuf[o + MirrorProtocol.PX_MaterialShaders + MirrorProtocol.PartExtraShaderBytes * (material - 1)] != 0;
    }

    /// <summary>Test hook: a material shader table (names, rows of MaterialShaderSlots u16; null = none).</summary>
    public void SetMaterialShadersForTest(string[] names, ushort[] rows)
    {
        materialShaderNameCount = names?.Length ?? 0; materialShaderRowCount = rows == null ? 0 : rows.Length / MirrorProtocol.MaterialShaderSlots;
        for (int i = 0; i < materialShaderNameCount; i++) materialShaderNames[i] = names[i];
        materialShaderRows = new byte[Math.Max(0, materialShaderRowCount * MirrorProtocol.MaterialShaderRowBytes)];
        if (rows != null) Buffer.BlockCopy(rows, 0, materialShaderRows, 0, materialShaderRows.Length);
    }

    /// <summary>Round 2 sky planets table (highest intensity first); PlanetCount 0 = none sent. Kept across header-only frames.</summary>
    public readonly MirrorPlanet[] Planets = new MirrorPlanet[MirrorProtocol.MaxPlanets];
    // HDRP pass 4: the live environment values the client sends, logged every 15 s (the offline fake writer is tuned to match them)
    double envLogAt = -100;
    void EnvLog(in MirrorHeader h)
    {
        double now = Time.realtimeSinceStartupAsDouble; if (now - envLogAt < 15) return; envLogAt = now;
        var sb = new System.Text.StringBuilder();
        sb.Append($"[DFMirror] env: tod {h.timeOfDay:F2} sunDir ({h.sunDirX:F3},{h.sunDirY:F3},{h.sunDirZ:F3}) sun rgb ({h.sunR:F2},{h.sunG:F2},{h.sunB:F2}) amb ({h.ambR:F2},{h.ambG:F2},{h.ambB:F2}) fog ({h.fogR:F2},{h.fogG:F2},{h.fogB:F2}) {h.fogStart:F0}..{h.fogEnd:F0} m rain {h.rain:F2} snow {h.snow:F2} storm {h.storm:F2} cloud {h.cloud:F2} planets {PlanetCount}:");
        for (int k = 0; k < PlanetCount; k++) { var p = Planets[k]; sb.Append($" [{k} kind {p.kind} flags {p.flags} dir ({p.dirX:F2},{p.dirY:F2},{p.dirZ:F2}) I {p.intensity:F2}]"); }
        var env = FindFirstObjectByType<MirrorEnvironment>();
        if (env) sb.Append($" -> {MirrorLighting.Current.Describe()} | day {env.DayI:F2} elev {env.SunElevation:F2} unknown {env.SunUnknown} light {(env.sun ? env.sun.intensity.ToString("F2") : "-")} {(env.sun ? env.sun.color.ToString() : "")} exposure limits {MirrorHd.LastExposureLimits} | {MirrorHd.LightState}");   // HDRP pass 7: cave eye, torch scale, probe refreshes
        Debug.Log(sb.ToString());
    }
    public int PlanetCount { get; private set; }

    ulong lastFrameIndex = ulong.MaxValue;
    float nextAliveCheck; bool quitting;
    double lastAcceptTime;
    [Tooltip("Frame pacing: longest wait (ms) for a client frame that is due.")] public float maxWaitMs = 3;

    [System.Runtime.InteropServices.DllImport("user32.dll")] static extern bool IsWindow(IntPtr hwnd);

    void OnEnable()
    {
        Instance = this;
        var arg = MirrorArgs.Get("-dfMirrorName"); if (!string.IsNullOrEmpty(arg)) mappingName = arg;
    }
    void OnDisable() { if (Instance == this) Instance = null; Close(); }

    void Close() { shm?.Dispose(); shm = null; }

    void Update()
    {
        WaitForDueFrame();
        Poll();
        // the client's liveness is checked every 2 s whether or not it still publishes (before: only on accepted frames, so a
        // client that stopped publishing never made the player quit)
        if (HasFrame && Time.unscaledTime > nextAliveCheck) { nextAliveCheck = Time.unscaledTime + 2; CheckClientAlive(Current, true); }
    }

    /// <summary>Frame pacing (MirrorPerf): when the next client frame is due within a few ms, wait for it instead of rendering a
    /// duplicate of the last one (60 Hz client + 60 Hz Unity would otherwise drift into duplicate / skipped frame pairs).</summary>
    void WaitForDueFrame()
    {
        if (shm == null || !HasFrame || !MirrorPerf.PacingEnabled || !Application.isPlaying) return;
        double interval = MirrorPerf.ClientInterval;
        if (interval <= 0 || shm.PeekFrameIndex() != lastFrameIndex) return;
        double now = Time.realtimeSinceStartupAsDouble, due = lastAcceptTime + interval;
        double until = Math.Min(now + maxWaitMs / 1000.0, lastAcceptTime + interval * 1.5);
        if (due - now > maxWaitMs / 1000.0 || until <= now) return;
        while (Time.realtimeSinceStartupAsDouble < until && shm.PeekFrameIndex() == lastFrameIndex) System.Threading.Thread.Yield();
    }

    /// <summary>Open if needed and take a snapshot. Returns true if a new frame was accepted. Public for edit-mode tests.</summary>
    public bool Poll(bool force = false)
    {
        NewFrameThisUpdate = false; HeaderOnlyThisUpdate = false;
        if (shm == null)
        {
            if (!force && Time.unscaledTime < nextTry) return false;
            nextTry = Time.unscaledTime + retrySeconds;
            shm = MirrorSharedMemory.TryOpen(mappingName);
            if (shm == null) return false;
            Debug.Log("[DFMirror] connected to " + mappingName);
        }
        for (int i = 0; i < maxAttempts; i++)
        {
            // header first: the tables are copied only for a new in-world frame
            if (!shm.TrySnapshot(header, ref actorBuf, ref bones, ref partBuf, ref fxBuf, ref actorExtraBuf, ref partExtraBuf, HasFrame ? lastFrameIndex : ulong.MaxValue, out bool tables,
                    out int aBytes, out _, out int pBytes, out int fxBytes, out int axBytes, out int pxBytes)) { FramesTorn++; continue; }
            var h = MirrorHeader.Decode(header);
            if (!tables)
            {
                // Header-only: the same frameIndex (a v1.4 writer's load-screen / shutdown publish keeps it; the UI publish too) or a
                // frame outside the world (v1.5 header-only frames advance frameIndex). Accept it when it says something new.
                bool newIndex = h.frameIndex != lastFrameIndex;
                if (HasFrame && !newIndex && h.flags == Current.flags && h.viewW == Current.viewW && h.viewH == Current.viewH) return false;
                if (h.RenderLost && !(HasFrame && Current.RenderLost)) Debug.LogWarning("[DFMirror] the client lost its graphics device (render lost) - no more world frames");
                lastFrameIndex = h.frameIndex;
                Current = h;
                if (!h.InWorld) { Actors.Clear(); Parts.Clear(); EffectsBytes = 0; PartExtrasBytes = 0; }
                HasFrame = true; NewFrameThisUpdate = true; HeaderOnlyThisUpdate = true; FramesAccepted++; HeaderOnlyFrames++;
                lastAcceptTime = Time.realtimeSinceStartupAsDouble;
                FrameReceived?.Invoke(this);
                CheckClientAlive(h, false);
                return true;
            }
            lastFrameIndex = h.frameIndex;
            Current = h;
            Actors.Clear();
            for (int k = 0; k < h.actorCount; k++)
            {
                var a = MirrorActorState.Decode(actorBuf, k * MirrorProtocol.ActorBytes);
                if ((k + 1) * MirrorProtocol.ActorExtraBytes <= axBytes) a.DecodeExtras(actorExtraBuf, k * MirrorProtocol.ActorExtraBytes);   // v1.5
                Actors.Add(a);
            }
            PartExtrasBytes = pxBytes;
            materialShaderRowCount = shm.MaterialShaderRowCount; materialShaderNameCount = 0;   // v1.7
            if (materialShaderRowCount > 0)
            {
                materialShaderNameCount = shm.MaterialShaderNameCount;
                for (int n = 0; n < materialShaderNameCount; n++)
                    materialShaderNames[n] = MirrorProtocol.ReadName(shm.MaterialShaderNames, n * MirrorProtocol.MaterialShaderNameBytes, MirrorProtocol.MaterialShaderNameBytes);
                materialShaderRows = shm.MaterialShaderRows;
            }
            EffectsBytes = fxBytes;
            PlanetCount = shm.PlanetCount;
            for (int k = 0; k < PlanetCount; k++) Planets[k] = MirrorPlanet.Decode(shm.Planets, k * MirrorProtocol.PlanetEntryBytes);
            Parts.Clear();
            for (int k = 0; (k + 1) * MirrorProtocol.PartBytes <= pBytes; k++)
            {
                var p = MirrorPartState.Decode(partBuf, k * MirrorProtocol.PartBytes);
                p.tableSlot = k + 1;   // v1.7 material shader row
                if ((k + 1) * MirrorProtocol.PartExtraBytes <= pxBytes) p.DecodeExtras(partExtraBuf, k * MirrorProtocol.PartExtraBytes, k);   // v1.5
                if (p.actorIndex < h.actorCount) Parts.Add(p);
            }
            HasFrame = true; NewFrameThisUpdate = true; FramesAccepted++;
            lastAcceptTime = Time.realtimeSinceStartupAsDouble;
            if (FramesAccepted == 1) Debug.Log($"[DFMirror] first frame {h.frameIndex}: cam ({h.camX:F1},{h.camY:F1},{h.camZ:F1}) tod {h.timeOfDay:F2} actors {h.actorCount}");
            EnvLog(h);
            FrameReceived?.Invoke(this);
            CheckClientAlive(h, false);
            return true;
        }
        return false;
    }

    void CheckClientAlive(in MirrorHeader h, bool checkWindow)
    {
        if (!quitWithClient || !Application.isPlaying || Application.isEditor) return;
        bool gone = h.ShuttingDown;
        if (!gone && checkWindow && h.hostHwnd != 0) gone = !IsWindow(new IntPtr((long)h.hostHwnd));
        if (gone && !quitting) { quitting = true; Debug.Log("[DFMirror] client shut down - quitting"); Application.Quit(); }
    }

    /// <summary>Read bone i of an actor from the last frame: local position, rotation, scale (client bone order).</summary>
    public bool TryGetBone(in MirrorActorState a, int i, out Vector3 pos, out Quaternion rot, out Vector3 scale)
    {
        pos = default; rot = Quaternion.identity; scale = Vector3.one;
        if (i < 0 || i >= a.boneCount) return false;
        long o = (long)a.boneOffset - Current.boneDataOffset + (long)i * MirrorProtocol.BoneBytes;
        if (o < 0 || o + MirrorProtocol.BoneBytes > Current.boneDataBytesUsed || o + MirrorProtocol.BoneBytes > bones.Length) return false;
        var span = new ReadOnlySpan<byte>(bones, (int)o, MirrorProtocol.BoneBytes);
        pos = System.Runtime.InteropServices.MemoryMarshal.Read<Vector3>(span);
        rot = System.Runtime.InteropServices.MemoryMarshal.Read<Quaternion>(span.Slice(12));
        scale = System.Runtime.InteropServices.MemoryMarshal.Read<Vector3>(span.Slice(28));
        return true;
    }
}

/// <summary>Command-line helpers (-dfMirrorX value).</summary>
public static class MirrorArgs
{
    public static string Get(string name)
    {
        var a = Environment.GetCommandLineArgs();
        for (int i = 0; i < a.Length - 1; i++) if (string.Equals(a[i], name, StringComparison.OrdinalIgnoreCase)) return a[i + 1];
        return null;
    }
    public static bool Has(string name)
    {
        foreach (var s in Environment.GetCommandLineArgs()) if (string.Equals(s, name, StringComparison.OrdinalIgnoreCase)) return true;
        return false;
    }
    public static float GetFloat(string name, float def)
    {
        var s = Get(name);
        return s != null && float.TryParse(s, System.Globalization.NumberStyles.Float, System.Globalization.CultureInfo.InvariantCulture, out var v) ? v : def;
    }
}
