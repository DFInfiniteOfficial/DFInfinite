// Runs on scene load in the player (and in editor play mode): makes sure the scene has a mirror rig
// (MirrorReader + MirrorEnvironment + MirrorActors, MirrorCamera on the main camera), disables the fly camera,
// sets frame pacing, and optionally starts an in-process fake writer (-dfMirrorFake) for testing without the game.
//
// Command line (player):
//   -dfMirrorFake            run the built-in fake writer (orbit camera + day cycle + weather + actors)
//   -dfMirrorName <name>     shared memory name (default Local\DF64UnityMirror_v1)
//   -dfMirrorFps <n>         frame-rate cap (default: monitor refresh, 30..240; 0 = unlimited); Unity follows the client's rate below it
//   -dfMirrorPace off        do not follow the client's frame rate (fixed -dfMirrorFps)
//   -dfMirrorQuality <q>     low | medium | high (default) | ultra (MirrorPerf.cs)
//   -dfMirrorShowFps         small FPS text in the top-right corner (always: a perf line in Player.log every 10 s)
//   -dfMirrorMinFar <m>      minimum far plane
//   -dfMirrorFogScale <k>    multiply the client's fog distances;  -dfMirrorSceneFog  keep the scene's own fog
//   -dfMirrorFly             keep DFFlyCamera active (debug)
//   -dfMirrorStayOpen        do not quit when the client exits
//   -dfMirrorNoUi            do not show the client's UI overlay (v1.2)
//   -dfMirrorNoEffects       do not draw the client's particles / tracers / lights / blood (v1.3)
//   plus Unity's own: -parentHWND <hwnd> [delayed], -screen-width/-screen-height, -window-mode windowed
using DFMirror;
using UnityEngine;

public static class MirrorBootstrap
{
    [RuntimeInitializeOnLoadMethod(RuntimeInitializeLoadType.AfterSceneLoad)]
    static void OnSceneLoaded()
    {
        if (MirrorArgs.Has("-dfMirrorOff")) return;
        var rig = Ensure(Resources.Load<MirrorAssets>("DFMirrorAssets"));
        Application.runInBackground = true;
        // WAVE-B 2026-10-26: quality preset, frame pacing to the client + FPS log (MirrorPerf.cs); the mirror uses no physics
        // (tile colliders are stripped on load), so the physics step is switched off.
        MirrorQuality.Apply(MirrorArgs.Get("-dfMirrorQuality") ?? "high");
        MirrorPerf.Install(rig);
        MirrorGraphicsChannel.Install(rig);   // Options > Graphics (HDRP): the Java client's live graphics settings (Hdrp/MirrorGraphics.cs)
        MirrorStats.Install(rig);   // the 3D world's FPS / CPU / GPU ms / render size / upscaler for the Java HUD (Hdrp/MirrorStats.cs)
        Physics.simulationMode = SimulationMode.Script;
        if (MirrorArgs.Has("-dfMirrorStayOpen")) rig.GetComponent<MirrorReader>().quitWithClient = false;
        if (MirrorArgs.Has("-dfMirrorFake") && !rig.GetComponent<MirrorFakeWriterBehaviour>()) rig.AddComponent<MirrorFakeWriterBehaviour>();
        if (!Application.isEditor && MirrorArgs.Get("-parentHWND") != null && !MirrorArgs.Has("-dfMirrorInput")) DisableOwnChildWindow();
        Debug.Log("[DFMirror] bootstrap ready, scene " + UnityEngine.SceneManagement.SceneManager.GetActiveScene().name);
    }

    // When parented into the game window, keep mouse/keyboard with the game: disable our child window (WS_DISABLED), so input
    // over it goes to the parent. -dfMirrorInput keeps Unity's window enabled (debugging).
    delegate bool EnumProc(System.IntPtr hwnd, System.IntPtr lp);
    [System.Runtime.InteropServices.DllImport("user32.dll")] static extern bool EnumChildWindows(System.IntPtr parent, EnumProc cb, System.IntPtr lp);
    [System.Runtime.InteropServices.DllImport("user32.dll")] static extern uint GetWindowThreadProcessId(System.IntPtr hwnd, out uint pid);
    [System.Runtime.InteropServices.DllImport("user32.dll")] static extern bool EnableWindow(System.IntPtr hwnd, bool enable);

    static void DisableOwnChildWindow()
    {
        if (!long.TryParse(MirrorArgs.Get("-parentHWND"), out long parent) || parent == 0) return;
        uint me = (uint)System.Diagnostics.Process.GetCurrentProcess().Id; int n = 0;
        EnumChildWindows(new System.IntPtr(parent), (h, lp) =>
        {
            GetWindowThreadProcessId(h, out uint pid);
            if (pid == me) { EnableWindow(h, false); n++; }
            return true;
        }, System.IntPtr.Zero);
        Debug.Log($"[DFMirror] parented to {parent}: disabled {n} own child window(s) so input stays with the game");
    }

    /// <summary>Find or create the rig in the open scene. Shared by the bootstrap and the editor setup.</summary>
    public static GameObject Ensure(MirrorAssets assets)
    {
        var reader = Object.FindFirstObjectByType<MirrorReader>();
        GameObject rig = reader ? reader.gameObject : new GameObject("DFMirror");
        if (!rig.GetComponent<MirrorReader>()) rig.AddComponent<MirrorReader>();
        var env = rig.GetComponent<MirrorEnvironment>(); if (!env) env = rig.AddComponent<MirrorEnvironment>();
        var act = rig.GetComponent<MirrorActors>(); if (!act) act = rig.AddComponent<MirrorActors>();
        // v1.3: particles / tracers / lights / blood inside the scene (-dfMirrorNoEffects disables it)
        if (!MirrorArgs.Has("-dfMirrorNoEffects") && !rig.GetComponent<MirrorEffects>()) rig.AddComponent<MirrorEffects>();
        // v1.2: the client's UI over the Unity picture (-dfMirrorNoUi disables it)
        if (!MirrorArgs.Has("-dfMirrorNoUi") && !rig.GetComponent<MirrorUiOverlay>()) rig.AddComponent<MirrorUiOverlay>();
        if (assets)
        {
            if (!env.rainPrefab) env.rainPrefab = assets.rainPrefab;
            if (!env.snowPrefab) env.snowPrefab = assets.snowPrefab;
            if (!act.placeholderMaterial) act.placeholderMaterial = assets.placeholderMaterial;
        }
        var cam = Camera.main;
        if (!cam)
        {
            var go = new GameObject("Main Camera") { tag = "MainCamera" };
            cam = go.AddComponent<Camera>(); cam.farClipPlane = 4000;
        }
        if (!cam.GetComponent<MirrorCamera>()) cam.gameObject.AddComponent<MirrorCamera>();
        MirrorVisuals.Install(rig);   // 2026-10-30 visuals pass (Enviro sky / weather, atmosphere); DFMirrorVisuals.ini
        var fly = cam.GetComponent<DFFlyCamera>();
        if (fly) fly.enabled = MirrorArgs.Has("-dfMirrorFly");
        return rig;
    }
}

