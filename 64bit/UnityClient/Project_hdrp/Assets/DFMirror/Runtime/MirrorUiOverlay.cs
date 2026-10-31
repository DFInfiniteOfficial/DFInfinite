// v1.2 UI overlay (MIRROR_PROTOCOL.md "## v1.2 UI overlay"): shows the game client's UI image full-screen over the Unity
// picture. The client renders its UI into an offscreen BGRA8 target cleared to transparent (premultiplied alpha, gamma-space
// colour, rows top-down) and shares it either as a named D3D11 texture with a keyed mutex (uiMode 1, opened by the
// DFMirrorUI native plugin on Unity's own D3D11 device) or as a CPU copy in a second mapping (uiMode 2, uploaded with
// LoadRawTextureData). Drawn by a screen-space-overlay canvas (after URP post-processing) through DFMirror/UIOverlay
// (Blend One OneMinusSrcAlpha, vertical flip, gamma -> linear for a linear-space project).
//   -dfMirrorNoUi   do not show the client UI
// AUDIT3 W4-C (2026-10-27): a queued copy is only "done" when the plugin reports it copied (DFUI_TexCopies); an image skipped on a
// busy keyed mutex is re-queued next frame (U6: the last image before the UI stops changing was lost). WAIT_ABANDONED (the
// previous player died holding the mutex) closes both textures; they are reopened when the client bumps uiGeneration (it
// recreates them on a player relaunch, W3-F) or, for a writer that never does, after abandonedRetrySeconds (L5-03 Unity half).
using System;
using System.Runtime.InteropServices;
using DFMirror;
using UnityEngine;
using UnityEngine.UI;

[DefaultExecutionOrder(-990)]
public class MirrorUiOverlay : MonoBehaviour
{
    [Tooltip("DFMirror/UIOverlay material (Resources/DFMirrorUIOverlay).")]
    public Material overlayMaterial;
    public Texture Texture => mode == MirrorProtocol.UiModeSharedTexture ? (Texture)external : cpuTexture;
    public uint Mode => mode;
    public ulong UiFrameIndex => lastUiFrame;
    /// <summary>Human-readable state (built on read: the per-frame states only store the frame number - no string per frame).</summary>
    public string Status
    {
        get => statusKind == 1 ? $"shared texture, UI frame {statusFrame}" : statusKind == 2 ? $"CPU block, UI frame {statusFrame}" : statusText;
        private set { statusText = value; statusKind = 0; }
    }
    string statusText = "no UI"; int statusKind; ulong statusFrame;
    int reopenFrame;
    uint uiGeneration, uiTextureCount = 1; bool secondOpen;
    [DllImport(Plugin, CharSet = CharSet.Unicode)] static extern int DFUI_OpenSecond(string name);

    const string Plugin = "DFMirrorUI";
    [DllImport(Plugin)] static extern int DFUI_Available();
    [DllImport(Plugin, CharSet = CharSet.Unicode)] static extern int DFUI_Open(string name);
    [DllImport(Plugin)] static extern void DFUI_Close();
    [DllImport(Plugin)] static extern IntPtr DFUI_Texture();
    [DllImport(Plugin)] static extern int DFUI_Width();
    [DllImport(Plugin)] static extern int DFUI_Height();
    [DllImport(Plugin)] public static extern int DFUI_Copies();
    [DllImport(Plugin)] public static extern int DFUI_Busy();
    [DllImport(Plugin)] static extern int DFUI_LastError();
    [DllImport(Plugin)] static extern IntPtr DFUI_GetRenderEventFunc();
    [DllImport(Plugin)] static extern int DFUI_InitFromTexture(IntPtr texture);
    [DllImport(Plugin)] static extern int DFUI_TexCopies(int tex);
    [DllImport(Plugin)] static extern int DFUI_TexBusy(int tex);
    [DllImport(Plugin)] static extern int DFUI_TexAbandoned(int tex);

    [Tooltip("After an abandoned keyed mutex, reopen anyway after this long when the client does not recreate the textures (s).")]
    public float abandonedRetrySeconds = 5;
    /// <summary>Copies re-queued because the plugin found the texture busy (tests / log).</summary>
    public int BusyRequeues { get; private set; }
    /// <summary>Abandoned keyed mutexes seen (each closes the shared textures).</summary>
    public int AbandonedCount { get; private set; }
    // the copy queued last (its result arrives with the render thread): frame, texture, plugin counters before it
    bool inFlight; ulong flightFrame; int flightTex, flightCopies, flightBusy, flightAbandoned, flightAge;
    bool resultCounters = true;            // false = an older DFMirrorUI.dll without the counters (fire and forget, as before)
    uint abandonedGeneration = uint.MaxValue; float abandonedRetryAt;

    static bool PluginDevice()
    {
        if (DFUI_Available() == 1) return true;
        if (SystemInfo.graphicsDeviceType != UnityEngine.Rendering.GraphicsDeviceType.Direct3D11) return false;
        var probe = new Texture2D(1, 1); probe.Apply();   // its native pointer is an ID3D11Texture2D on Unity's device
        int ok = DFUI_InitFromTexture(probe.GetNativeTexturePtr());
        Destroy(probe); return ok == 1;
    }

    readonly byte[] header = new byte[MirrorProtocol.HeaderBytes];
    uint mode; string name = ""; ulong lastUiFrame = ulong.MaxValue; bool openFailed; float retryAt;
    Texture2D external, cpuTexture; byte[] cpuPixels; MirrorSharedMemory cpuBlock;
    Canvas canvas; RawImage image;

    void OnEnable() { if (!overlayMaterial) overlayMaterial = Resources.Load<Material>("DFMirrorUIOverlay"); }
    void OnDisable() { Close(); if (canvas) Destroy(canvas.gameObject); canvas = null; image = null; }

    // Update (early, order -990) instead of LateUpdate: the shared -> private copy is queued before this frame's scene
    // rendering, so the keyed mutex the client waits on is released as early as possible (audit M5).
    void Update()
    {
        bool show = UpdateNow();
        EnsureCanvas();
        image.texture = Texture;
        image.enabled = show && Texture;
    }

    /// <summary>Reads the header UI fields and refreshes the UI texture. Returns true when a UI image is available. Public for edit-mode tests.</summary>
    public bool UpdateNow()
    {
        var reader = MirrorReader.Instance ? MirrorReader.Instance : FindFirstObjectByType<MirrorReader>();
        var shm = reader ? reader.Memory : null;
        if (shm == null || !shm.TryReadHeader(header)) return Texture != null;
        uint flags = BitConverter.ToUInt32(header, MirrorProtocol.O_Flags);
        uint m = (flags & MirrorProtocol.FlagUiTexture) != 0 ? BitConverter.ToUInt32(header, MirrorProtocol.O_UiMode) : MirrorProtocol.UiModeNone;
        string n = MirrorProtocol.ReadName(header, MirrorProtocol.O_UiName, MirrorProtocol.UiNameBytes);
        ulong uiFrame = BitConverter.ToUInt64(header, MirrorProtocol.O_UiFrameIndex);
        uint minor = BitConverter.ToUInt32(header, MirrorProtocol.O_MinorVersion);
        uint gen = 0, count = 1;
        if (minor >= 5)
        {
            // v1.5: publishUi no longer bumps seq - the newest complete image is on the control page; two alternating textures
            ulong live = shm.ReadUiFrameLive(); if (live > uiFrame) uiFrame = live;
            gen = BitConverter.ToUInt32(header, MirrorProtocol.O_UiGeneration);
            count = Math.Max(1u, Math.Min(2u, BitConverter.ToUInt32(header, MirrorProtocol.O_UiTextureCount)));
        }
        if (m != mode || n != name || gen != uiGeneration || count != uiTextureCount) { Close(); mode = m; name = n; uiGeneration = gen; uiTextureCount = count; openFailed = false; lastUiFrame = ulong.MaxValue; }
        if (mode == MirrorProtocol.UiModeNone || (flags & MirrorProtocol.FlagShuttingDown) != 0) { Status = "no UI"; return false; }
        if (uiFrame == 0) { Status = "UI announced, no image yet"; return false; }
        if (mode == MirrorProtocol.UiModeSharedTexture) return UpdateShared(uiFrame);
        if (mode == MirrorProtocol.UiModeCpu) return UpdateCpu(uiFrame);
        Status = "unknown uiMode " + mode; return false;
    }

    bool UpdateShared(ulong uiFrame)
    {
        if (!external)
        {
            // L5-03: after WAIT_ABANDONED wait for new textures (uiGeneration) - the same named surface stays inconsistent
            if (abandonedGeneration != uint.MaxValue)
            {
                if (uiGeneration == abandonedGeneration && Time.realtimeSinceStartup < abandonedRetryAt) { Status = "UI texture abandoned - waiting for the client to recreate it"; return false; }
                abandonedGeneration = uint.MaxValue;
            }
            if (openFailed && Time.realtimeSinceStartup < retryAt) return false;
            if (Time.frameCount < reopenFrame) return false;   // the render thread is still closing the previous texture
            int r;
            try { r = PluginDevice() ? DFUI_Open(name) : -1; }
            catch (Exception e) { Status = "DFMirrorUI plugin missing: " + e.Message; openFailed = true; retryAt = float.MaxValue; Debug.LogWarning("[DFMirror] " + Status); return false; }
            if (r != 1)
            {
                openFailed = true; retryAt = Time.realtimeSinceStartup + 1;
                Status = $"shared UI texture {name} not opened (code {r}, hr 0x{DFUI_LastError():x8}{(DFUI_Available() == 1 ? "" : ", Unity is not on D3D11")})";
                Debug.LogWarning("[DFMirror] " + Status + " - start the client with DF64_UNITY_MIRROR_UI=cpu for the CPU path");
                return false;
            }
            secondOpen = false;
            if (uiTextureCount >= 2)
            {
                int r1;
                try { r1 = DFUI_OpenSecond(name + "_1"); }
                catch (EntryPointNotFoundException) { r1 = -100; }   // an older DFMirrorUI.dll: images in texture 1 are skipped
                secondOpen = r1 == 1;
                if (!secondOpen) Debug.LogWarning($"[DFMirror] UI overlay: second shared texture {name}_1 not opened (code {r1}) - only every other UI image is shown");
            }
            external = Texture2D.CreateExternalTexture(DFUI_Width(), DFUI_Height(), TextureFormat.BGRA32, false, true, DFUI_Texture());
            external.name = "DFMirror client UI (shared)"; external.filterMode = FilterMode.Point; external.wrapMode = TextureWrapMode.Clamp;
            Debug.Log($"[DFMirror] UI overlay: shared D3D11 texture {name} {external.width}x{external.height}");
        }
        // W4-C: the result of the copy queued last (the render thread ran it before this Update in a normal frame)
        if (inFlight && resultCounters)
        {
            int c, b, a;
            try { c = DFUI_TexCopies(flightTex); b = DFUI_TexBusy(flightTex); a = DFUI_TexAbandoned(flightTex); }
            catch (EntryPointNotFoundException) { resultCounters = false; c = flightCopies + 1; b = flightBusy; a = flightAbandoned; Debug.LogWarning("[DFMirror] UI overlay: old DFMirrorUI.dll without copy results - busy images are not retried"); }
            if (c > flightCopies) { inFlight = false; lastUiFrame = flightFrame; }
            else if (a > flightAbandoned)
            {
                inFlight = false; AbandonedCount++;
                Debug.LogWarning($"[DFMirror] UI overlay: shared texture {(flightTex == 0 ? name : name + "_1")} keyed mutex ABANDONED (a previous owner died holding it) - closing the UI textures until the client recreates them (uiGeneration {uiGeneration})");
                abandonedGeneration = uiGeneration; abandonedRetryAt = Time.realtimeSinceStartup + abandonedRetrySeconds;
                Close(); return false;
            }
            else if (b > flightBusy) { inFlight = false; BusyRequeues++; }   // skipped: the same image is queued again below
            else if (++flightAge > 4) inFlight = false;                       // no result (event dropped): queue again
        }
        if (!inFlight && uiFrame != lastUiFrame)
        {
            // v1.5: image n is in texture n % uiTextureCount (event 1 = texture 0, 5 = texture 1); the plugin acquires with 0 ms
            int tex = uiTextureCount >= 2 ? (int)(uiFrame % uiTextureCount) : 0;
            if (tex == 0 || secondOpen)
            {
                if (resultCounters)
                {
                    try { flightCopies = DFUI_TexCopies(tex); flightBusy = DFUI_TexBusy(tex); flightAbandoned = DFUI_TexAbandoned(tex); inFlight = true; flightFrame = uiFrame; flightTex = tex; flightAge = 0; }
                    catch (EntryPointNotFoundException) { resultCounters = false; }
                }
                if (!resultCounters) lastUiFrame = uiFrame;
                GL.IssuePluginEvent(DFUI_GetRenderEventFunc(), tex == 0 ? 1 : 5);
            }
        }
        statusKind = 1; statusFrame = uiFrame; return true;
    }

    bool UpdateCpu(ulong uiFrame)
    {
        if (cpuBlock == null)
        {
            cpuBlock = MirrorSharedMemory.TryOpen(name, 0);
            if (cpuBlock == null) { Status = "UI block " + name + " not open yet"; return false; }
            Debug.Log("[DFMirror] UI overlay: CPU block " + name);
        }
        if (uiFrame == lastUiFrame && cpuTexture) return true;
        if (!cpuBlock.TryReadUiSlot(ref cpuPixels, out int w, out int h, out ulong slotFrame)) return cpuTexture != null; // torn: keep the previous image
        if (!cpuTexture || cpuTexture.width != w || cpuTexture.height != h)
        {
            if (cpuTexture) Destroy(cpuTexture);
            cpuTexture = new Texture2D(w, h, TextureFormat.BGRA32, false, true) { name = "DFMirror client UI (cpu)", filterMode = FilterMode.Point, wrapMode = TextureWrapMode.Clamp };
        }
        cpuTexture.LoadRawTextureData(cpuPixels); cpuTexture.Apply(false);
        lastUiFrame = uiFrame; statusKind = 2; statusFrame = slotFrame; return true;
    }

    void EnsureCanvas()
    {
        if (image) return;
        var go = new GameObject("DFMirror UI overlay");
        go.transform.SetParent(transform, false);
        canvas = go.AddComponent<Canvas>();
        canvas.renderMode = RenderMode.ScreenSpaceOverlay; canvas.sortingOrder = 32767; canvas.pixelPerfect = false;
        var img = new GameObject("Client UI", typeof(RectTransform));
        img.transform.SetParent(go.transform, false);
        var rt = (RectTransform)img.transform; rt.anchorMin = Vector2.zero; rt.anchorMax = Vector2.one; rt.offsetMin = rt.offsetMax = Vector2.zero;
        image = img.AddComponent<RawImage>(); image.raycastTarget = false; image.material = overlayMaterial; image.enabled = false;
    }

    /// <summary>Composites the UI over an already rendered target (edit-mode tests): the same material as the canvas.</summary>
    public bool Composite(RenderTexture target)
    {
        var tex = Texture; if (!tex || !overlayMaterial) return false;
        Graphics.Blit(tex, target, overlayMaterial);
        return true;
    }

    void Close()
    {
        inFlight = false;
        if (external)
        {
            // Unity's render thread may still have draws queued that sample the plugin's SRV: detach it, then let the plugin close
            // on the render thread (event 2) after those draws, and do not reopen for two frames (audit m8)
            if (image) image.texture = null;
            Destroy(external); external = null;
            if (Application.isPlaying) { try { GL.IssuePluginEvent(DFUI_GetRenderEventFunc(), 2); } catch (Exception) { } reopenFrame = Time.frameCount + 2; }
            else { try { DFUI_Close(); } catch (Exception) { } }
        }
        if (cpuTexture) { Destroy(cpuTexture); cpuTexture = null; }
        cpuBlock?.Dispose(); cpuBlock = null;
    }

    static new void Destroy(UnityEngine.Object o) { if (Application.isPlaying) UnityEngine.Object.Destroy(o); else DestroyImmediate(o); }
}
