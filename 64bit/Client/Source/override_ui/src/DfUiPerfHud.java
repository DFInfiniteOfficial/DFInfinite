// override_ui (2026-11-01): the performance readout of the HDRP mirror client. There the Unity player draws the 3D world and
// the native renderer only the UI, so the game's own FPS (hip.axc, the chat title) and overlays hooked into the native
// present only see the UI. The Unity player reports the world's real numbers (Hdrp/MirrorStats.cs):
//     %TEMP%\DF64MirrorStats_<client pid>.json  (MIRROR_PROTOCOL.md "Performance stats channel"), twice a second
// and this shows them as a small card in the top-right corner, under the minimap when the minimap sits there:
//     simple:    "112 FPS        8.9 ms"
//     detailed:  + "GPU 6.0 ms   CPU 7.1 ms" / "DLSS Quality  1707 x 960 (67 %)" / "Ping 42 ms"
// Fields the player could not measure are left out (no N/A). Options > Graphics (HDRP) "Performance readout" (perf_hud:
// off / simple / detailed, default simple). Only with DF64_UNITY_MIRROR=1 (DfMirrorGraphics.ON): the plain DX11 client keeps
// its own counter untouched. Hidden while the stats are older than 3 s (the player is gone / starting). While the client
// draws its own scene (header bit6, e.g. character select: Unity idles) the client's own frame rate is shown.
// Built on the HUD layer bcs.bAH like DfUiModeHud (always shown, never takes the mouse). Driven from DfUiMode.frame.
import java.io.File;
import spenefett.gui.framework.components.SFComponentText$ALIGNMENT_X;
import spenefett.gui.framework.components.SFComponentText$ALIGNMENT_Y;
import spenefett.util.SFPoint;
import spenefett.util.SFSize;

public final class DfUiPerfHud {
    static final int W_SIMPLE = 150, W_DETAIL = 240, H_TOP = 26, ROW = 17, PAD = 10, M = 8, LINES = 3;
    static final long STALE_MS = 3000L;

    private static bgs layer;
    private static DfUiOverlay border, bg;
    private static DfUiText fpsText, msText;
    private static final DfUiText[] detail = new DfUiText[LINES];
    private static boolean shown;
    private static int shownW = -1, shownLines = -1;
    private static int sx, sy;
    private static long nextRead, nextPlace, statsStamp = -1, statsAt;
    private static String[] lastShown = new String[2 + LINES];
    // the last stats read
    static float fps = -1f, frameMs = -1f, cpuMs = -1f, gpuMs = -1f, scale = 1f;
    static int renderW, renderH, outW, outH;
    static String upscaler = "", mode = "";
    static boolean clientScene;

    private DfUiPerfHud() {
    }

    // ---- what it shows (pure) ---------------------------------------------------------------------------------------------

    static String level() {
        String v = DfMirrorGraphics.get("perf_hud");
        return "detailed".equals(v) || "off".equals(v) ? v : "simple";
    }

    static String one(float v) {
        if (v < 0f) return "";
        int t = Math.round(v * 10f);
        return (t / 10) + "." + (t % 10);
    }

    static String upscalerName(String u, String m) {
        String mn = "balanced".equals(m) ? "Balanced" : "performance".equals(m) ? "Performance" : "ultra_performance".equals(m) ? "Ultra Perf." : "Quality";
        if ("dlss".equals(u)) return "DLSS " + mn;
        if ("fsr2".equals(u)) return "FSR 2 " + mn;
        if ("taau".equals(u)) return "TAA upscale";
        if ("fsr".equals(u) || "fsr1".equals(u)) return "FSR 1";
        if ("bicubic".equals(u) || "catmullrom".equals(u)) return "Bicubic";
        if ("cas".equals(u)) return "CAS";
        return "Native";
    }

    /** {fps line, ms line, detail lines...}; null = nothing to show */
    static String[] content(String lvl, long now, int ping, int clientFps) {
        if ("off".equals(lvl) || statsAt == 0L || now - statsAt > STALE_MS) return null;
        if (clientScene) return clientFps > 0 ? new String[]{clientFps + " FPS", ""} : null;
        if (fps < 0f) return null;
        boolean det = "detailed".equals(lvl);
        String[] r = new String[2 + (det ? LINES : 0)];
        r[0] = Math.round(fps) + " FPS";
        r[1] = frameMs > 0f ? one(frameMs) + " ms" : "";
        if (!det) return r;
        int n = 2;
        String t = (gpuMs > 0f ? "GPU " + one(gpuMs) + " ms" : "") + (gpuMs > 0f && cpuMs > 0f ? "    " : "") + (cpuMs > 0f ? "CPU " + one(cpuMs) + " ms" : "");
        if (t.length() > 0) r[n++] = t;
        if (renderW > 0 && renderH > 0) {
            String u = upscalerName(upscaler, mode);
            r[n++] = u + "   " + renderW + " x " + renderH + ("Native".equals(u) ? "" : " (" + Math.round(scale * 100f) + " %)");
        }
        if (ping > 0) r[n++] = "Ping " + ping + " ms";
        String[] c = new String[n];
        System.arraycopy(r, 0, c, 0, n);
        return c;
    }

    // ---- the stats file ---------------------------------------------------------------------------------------------------

    static File statsFile() {
        return new File(DfMirrorGraphics.channelFile().getParentFile(), "DF64MirrorStats_" + DfMirrorBossFx.pid() + ".json");
    }

    static float num(String j, String key, float def) {
        int c = DfMirrorGraphics.jsonValue(j, key);
        if (c < 0) return def;
        int e = c;
        while (e < j.length() && "-+.0123456789eE".indexOf(j.charAt(e)) >= 0) e++;
        try {
            return e > c ? Float.parseFloat(j.substring(c, e)) : def;
        } catch (Throwable t) {
            return def;
        }
    }

    static void parse(String j) {
        fps = num(j, "fps", -1f);
        frameMs = num(j, "frame_ms", -1f);
        cpuMs = num(j, "cpu_ms", -1f);
        gpuMs = num(j, "gpu_ms", -1f);
        scale = num(j, "scale", 1f);
        renderW = (int)num(j, "render_w", 0f);
        renderH = (int)num(j, "render_h", 0f);
        outW = (int)num(j, "out_w", 0f);
        outH = (int)num(j, "out_h", 0f);
        upscaler = DfMirrorGraphics.jsonString(j, "upscaler");
        mode = DfMirrorGraphics.jsonString(j, "mode");
        clientScene = DfMirrorGraphics.jsonTrue(j, "client_scene");
    }

    static void read(long now) {
        if (now < nextRead) return;
        nextRead = now + 500L;
        try {
            File f = statsFile();
            long m = f.lastModified();
            if (m == 0L) return;
            long stamp = m ^ (f.length() << 40);
            if (stamp == statsStamp) return;
            byte[] b = DfPrefsIO.readFile(f);
            if (b == null) return;
            statsStamp = stamp;
            parse(new String(b, "UTF-8"));
            statsAt = now;
        } catch (Throwable t) {
            nextRead = now + 5000L;
            dkh.c(4, "DfUiPerfHud", "stats: " + t);
        }
    }

    // ---- game glue ----------------------------------------------------------------------------------------------------------

    static void frame(long now) {
        if (!DfMirrorGraphics.ON) return;
        try {
            if (layer != null && stale()) drop();
            String lvl = level();
            if ("off".equals(lvl) && !shown) return;
            read(now);
            String[] c = content(lvl, now, hip.ids, hip.axc);
            boolean want = c != null;
            if (!want && !shown) return;
            if (layer == null && !build()) return;
            if (want != shown) {
                border.ht(!want);
                bg.ht(!want);
                fpsText.ht(!want);
                msText.ht(!want);
                if (!want) for (int i = 0; i < LINES; i++) detail[i].ht(true);
                shown = want;
                shownLines = -1;
                nextPlace = 0L;
            }
            if (!want) return;
            int lines = c.length - 2;
            int w = lines > 0 ? W_DETAIL : W_SIMPLE;
            if (w != shownW || lines != shownLines) {
                int h = H_TOP + (lines > 0 ? lines * ROW + 6 : 0);
                bg.e(new SFSize(w, h));
                border.e(new SFSize(w + 2, h + 2));
                fpsText.e(new SFSize(w / 2, H_TOP));
                msText.e(new SFSize(w / 2 - PAD, H_TOP));
                for (int i = 0; i < LINES; i++) {
                    detail[i].e(new SFSize(w - 2 * PAD, ROW));
                    detail[i].ht(i >= lines);
                }
                shownW = w;
                shownLines = lines;
                nextPlace = 0L;
            }
            if (now >= nextPlace) place(now);
            for (int i = 0; i < c.length; i++) {
                if (c[i].equals(lastShown[i])) continue;
                lastShown[i] = c[i];
                (i == 0 ? fpsText : i == 1 ? msText : detail[i - 2]).D(c[i]);
            }
        } catch (Throwable t) {
            dkh.c(4, "DfUiPerfHud", "frame: " + t);
        }
    }

    /** top-right corner; under the minimap when the minimap covers that corner (rechecked every second: it can be dragged) */
    static void place(long now) {
        nextPlace = now + 1000L;
        bcs ui = (bcs)layer.fvt;
        int sw = ui.iqK.getWidth(), sh = ui.iqK.getHeight();
        int w = shownW, h = H_TOP + (shownLines > 0 ? shownLines * ROW + 6 : 0);
        int x = sw - w - M, y = M;
        try {
            egc mm = DfUiLayout.window(ui, "MINIMAP");
            if (mm != null) {
                int[] a = DfUiModeHud.abs(mm);
                boolean overX = a[0] < x + w && a[0] + mm.getWidth() > x;
                boolean overY = a[1] < y + h && a[1] + mm.getHeight() > y;
                if (overX && overY) y = a[1] + mm.getHeight() + 6;
            }
        } catch (Throwable t) {
            // the corner
        }
        y = Math.max(0, Math.min(y, sh - h));
        sx = x;
        sy = y;
        int[] la = DfUiModeHud.abs(layer);
        int lx = sx - la[0], ly = sy - la[1];
        border.x(new SFPoint(lx - 1, ly - 1));
        bg.x(new SFPoint(lx, ly));
        fpsText.x(new SFPoint(lx + PAD, ly));
        msText.x(new SFPoint(lx + w / 2, ly));
        for (int i = 0; i < LINES; i++) detail[i].x(new SFPoint(lx + PAD, ly + H_TOP + i * ROW));
    }

    static boolean stale() {
        try {
            amh a = amh.aHw;
            return a == null || (bcs)layer.fvt != a.cM();
        } catch (Throwable t) {
            return true;
        }
    }

    static void drop() {
        layer = null;
        border = bg = null;
        fpsText = msText = null;
        for (int i = 0; i < LINES; i++) detail[i] = null;
        shown = false;
        shownW = shownLines = -1;
        lastShown = new String[2 + LINES];
        nextPlace = 0L;
    }

    private static boolean build() {
        try {
            if (amh.aHw == null) return false;
            bcs ui = amh.aHw.cM();
            if (ui == null) return false;
            java.lang.reflect.Field f = bcs.class.getDeclaredField("bAH");
            f.setAccessible(true);
            bgs bars = (bgs)f.get(ui);
            if (bars == null) return false;
            SFPoint o = SFPoint.ZERO;
            border = new DfUiOverlay(ui, o, new SFSize(W_SIMPLE + 2, H_TOP + 2), DfUiCityBuilder.F_BORDER);
            bg = new DfUiOverlay(ui, o, new SFSize(W_SIMPLE, H_TOP), DfUiCityBuilder.F_GROUND);
            fpsText = new DfUiText(ui, o, new SFSize(W_SIMPLE / 2, H_TOP),
                DfAdminSkin.font(15, 700), DfUiTheme.TEXT, SFComponentText$ALIGNMENT_X.LEFT, SFComponentText$ALIGNMENT_Y.MIDDLE);
            msText = new DfUiText(ui, o, new SFSize(W_SIMPLE / 2 - PAD, H_TOP),
                DfAdminSkin.font(13, 600), DfUiTheme.TEXT_DIM, SFComponentText$ALIGNMENT_X.RIGHT, SFComponentText$ALIGNMENT_Y.MIDDLE);
            for (int i = 0; i < LINES; i++) {
                detail[i] = new DfUiText(ui, o, new SFSize(W_DETAIL - 2 * PAD, ROW),
                    DfAdminSkin.font(12, 600), i == 0 ? DfUiTheme.TEXT_DIM : DfUiTheme.TEXT_MUTED, SFComponentText$ALIGNMENT_X.LEFT, SFComponentText$ALIGNMENT_Y.MIDDLE);
            }
            eqi[] all = {border, bg, fpsText, msText, detail[0], detail[1], detail[2]};
            for (int i = 0; i < all.length; i++) {
                bars.c(all[i]);
                all[i].ht(true);
            }
            shown = false;
            shownW = shownLines = -1;
            layer = bars;
            dkh.c(3, "DfUiPerfHud", "performance readout built (" + level() + ")");
            return true;
        } catch (Throwable t) {
            dkh.c(4, "DfUiPerfHud", "build: " + t);
            return false;
        }
    }
}
