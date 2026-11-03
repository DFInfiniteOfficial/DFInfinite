/*
 * DF64 Unity scene mirror - Options > Graphics (HDRP) (2026-11-01). The HDRP mirror client's own graphics settings: a quality
 * preset, render scale + upscaler (TAA upscale / NVIDIA DLSS / AMD FSR 2 / FSR 1 / bicubic, DLSS / FSR 2 mode + sharpness),
 * anti-aliasing, shadows, volumetric fog / clouds, SSR / SSAO / contact shadows, view and
 * detail distance, vegetation density and LOD bias, effects intensity, ground weather layer, footprints, god rays, motion
 * blur, depth of field, vsync and an FPS cap. Shown only with DF64_UNITY_MIRROR=1 (the Options menu entry, drd).
 *   persisted:  <play folder>\dfmirror_graphics.properties (DfPrefsIO.writeFile: temp + rename, .bak kept) - per machine /
 *               play folder, not per character (graphics belong to the PC).
 *   to Unity:   %TEMP%\DF64MirrorGraphics_<client pid>.ini, the WHOLE set as "key = value" lines, rewritten (temp file +
 *               rename) at the client's start and after every change; the Unity player (Hdrp/MirrorGraphics.cs,
 *               MirrorGraphicsChannel) polls it twice a second and applies it live. MIRROR_PROTOCOL.md "Graphics settings channel".
 *   from Unity: %TEMP%\DF64MirrorGraphicsCaps_<client pid>.json (DLSS / FSR 2 supported, GPU name): unsupported upscalers are
 *               greyed out (skipped) in the window; %TEMP%\DF64MirrorStats_<client pid>.json (the 3D world's FPS / frame times,
 *               twice a second) feeds the top-right performance readout (DfUiPerfHud, "Performance readout" = perf_hud).
 * The game's own Options > Video gamma is forwarded in the same file (gamma = 0.5..2; DfFovEdit.wV -> videoApplied), so the
 * mirror's picture follows the Video slider as the DX11 client's does. Never throws into the game.
 */
import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class DfMirrorGraphics {
    static final boolean ON = enabled();
    static final String FILE = "dfmirror_graphics.properties";
    static final int TOGGLE = 0, CHOICE = 1, SLIDER = 2;

    /** one setting: key (the Unity key), label, kind, choices (CHOICE) or min/max/step/unit (SLIDER; value / div), default, hint */
    static final class Item {
        final String key, label, unit;
        final int kind, min, max, step, div;
        final String[] choices, names;
        final String def;
        final String[] hint;

        Item(String key, String label, int kind, String def, String[] choices, String[] names, int min, int max, int step, int div, String unit, String[] hint) {
            this.key = key; this.label = label; this.kind = kind; this.def = def; this.choices = choices; this.names = names;
            this.min = min; this.max = max; this.step = step; this.div = div; this.unit = unit; this.hint = hint;
        }
    }

    static Item toggle(String key, String label, boolean def, String[] hint) {
        return new Item(key, label, TOGGLE, def ? "1" : "0", null, null, 0, 0, 0, 1, "", hint);
    }

    static Item choice(String key, String label, String def, String[] choices, String[] names, String[] hint) {
        return new Item(key, label, CHOICE, def, choices, names, 0, 0, 0, 1, "", hint);
    }

    static Item slider(String key, String label, int def, int min, int max, int step, int div, String unit, String[] hint) {
        return new Item(key, label, SLIDER, div == 1 ? String.valueOf(def) : fmt(def, div), null, null, min, max, step, div, unit, hint);
    }

    static final String[] LEVELS = {"low", "medium", "high", "ultra"};
    static final String[] LEVEL_NAMES = {"Low", "Medium", "High", "Ultra"};
    static final String[] UPSCALERS = {"taau", "dlss", "fsr2", "fsr1", "bicubic"};
    static final List ITEMS = new ArrayList();
    static {
        ITEMS.add(slider("render_scale", "Render scale", 100, 50, 100, 5, 1, "%", new String[]{"Render scale", "The world renders at this share of the window's resolution and is upscaled.", "100 % = native (no upscaling). Lower = faster, softer."}));
        ITEMS.add(choice("upscaler", "Upscaler", "taau", UPSCALERS, new String[]{"TAA upscale", "DLSS (NVIDIA RTX)", "FSR 2 (any GPU)", "FSR 1", "Bicubic"}, new String[]{"Upscaler", "How the world is brought back to full size when it renders below 100 %.", "DLSS: NVIDIA RTX cards (AI, best quality per frame). FSR 2: AMD FidelityFX 2, any GPU.", "With DLSS / FSR 2 the mode below sets the render scale and they do the anti-aliasing.", "TAA upscale: temporal. FSR 1: AMD FidelityFX 1.0. Bicubic: cheapest."}));
        ITEMS.add(choice("upscaler_quality", "DLSS / FSR 2 mode", "quality", new String[]{"quality", "balanced", "performance", "ultra_performance"}, new String[]{"Quality", "Balanced", "Performance", "Ultra Perf."}, new String[]{"DLSS / FSR 2 mode", "Quality ~67 %, Balanced ~58 %, Performance 50 %, Ultra Performance ~33 % of the resolution.", "Only with the DLSS or FSR 2 upscaler."}));
        ITEMS.add(slider("upscaler_sharpness", "DLSS / FSR 2 sharpness", 50, 0, 100, 5, 1, "%", new String[]{"DLSS / FSR 2 sharpness", "Extra sharpening after DLSS / FSR 2 (0 = none).", "Only with the DLSS or FSR 2 upscaler."}));
        ITEMS.add(choice("aa", "Anti-aliasing", "smaa", new String[]{"smaa", "taa", "fxaa", "off"}, new String[]{"SMAA", "TAA", "FXAA", "Off"}, new String[]{"Anti-aliasing", "SMAA: sharp, no ghosting. TAA: smoothest edges and foliage, a little softer.", "FXAA: cheapest. Off: none."}));
        ITEMS.add(choice("shadow_quality", "Shadow quality", "high", LEVELS, LEVEL_NAMES, new String[]{"Shadow quality", "Sun / moon shadow map resolution and cascades (Low 2, Medium 3, High / Ultra 4)."}));
        ITEMS.add(slider("shadow_distance", "Shadow distance", 1000, 100, 1500, 50, 1, " m", new String[]{"Shadow distance", "How far the sun / moon shadows reach (never beyond the view distance)."}));
        ITEMS.add(toggle("volumetric_fog", "Volumetric fog", true, new String[]{"Volumetric fog", "Light scattering in the air: sun shafts, lit mist, torch glow in fog."}));
        ITEMS.add(choice("volumetric_quality", "Volumetric quality", "medium", new String[]{"low", "medium", "high"}, new String[]{"Low", "Medium", "High"}, new String[]{"Volumetric quality", "Resolution of the volumetric fog (High costs the most)."}));
        ITEMS.add(toggle("volumetric_clouds", "Volumetric clouds", true, new String[]{"Volumetric clouds", "Raymarched 3D clouds driven by the weather (~1-2 ms). Off: the flat sky clouds."}));
        ITEMS.add(choice("cloud_quality", "Cloud quality", "quality", new String[]{"quality", "performance"}, new String[]{"Quality", "Performance"}, new String[]{"Cloud quality", "Volumetric cloud detail."}));
        ITEMS.add(toggle("ssr", "Screen-space reflections", true, new String[]{"Screen-space reflections", "Reflections on wet and smooth surfaces."}));
        ITEMS.add(toggle("ssao", "Ambient occlusion", true, new String[]{"Ambient occlusion (SSAO)", "Soft contact darkening in corners, under roots, rocks and buildings."}));
        ITEMS.add(toggle("contact_shadows", "Contact shadows", false, new String[]{"Contact shadows", "Fine grounding shadows. On alpha-cut plants they can draw dark hatched patches."}));
        ITEMS.add(slider("view_distance", "View distance", 100, 50, 200, 10, 1, "%", new String[]{"View distance", "Camera draw distance as a share of the game's own (100 % = the game's).", "Beyond the game's fog / streamed land more may simply be fog."}));
        ITEMS.add(slider("detail_distance", "Grass / detail distance", 100, 25, 250, 25, 1, "%", new String[]{"Grass / detail distance", "How far grass and small ground details are drawn (100 % = the tile's own)."}));
        ITEMS.add(slider("vegetation_density", "Vegetation density", 100, 0, 100, 10, 1, "%", new String[]{"Vegetation density", "Share of the grass / detail plants drawn."}));
        ITEMS.add(slider("lod_bias", "Detail level (LOD bias)", 30, 10, 60, 5, 10, "", new String[]{"Detail level (LOD bias)", "How far trees, rocks and buildings keep their full meshes (3.0 = the Modern client's default,", "1 = Unity default). Higher = more detail farther out, more GPU."}));
        ITEMS.add(slider("effects_intensity", "Weather / particle effects", 100, 0, 200, 10, 1, "%", new String[]{"Weather / particle effects", "Amount of ambient particles: dust, embers, ash, leaves, spores, mist, smoke."}));
        ITEMS.add(toggle("ground_weather_layer", "Ground weather layer", true, new String[]{"Ground weather layer", "Blowing snow over snowy ground and wet ground in rain, to the view distance."}));
        ITEMS.add(toggle("footprints", "Footprints", true, new String[]{"Footprints", "Footprints of walking characters on snow, mud, sand and wet ground."}));
        ITEMS.add(toggle("god_rays", "God rays", true, new String[]{"God rays", "Sun shafts through forest canopies at a low sun (High / Ultra presets)."}));
        ITEMS.add(toggle("motion_blur", "Motion blur", false, new String[]{"Motion blur", "Camera motion blur when turning fast."}));
        ITEMS.add(toggle("depth_of_field", "Depth of field", true, new String[]{"Depth of field", "Out-of-focus blur where a scene uses it (the character creator)."}));
        ITEMS.add(toggle("vsync", "VSync", false, new String[]{"VSync (Modern client picture)", "The 3D world presents on the monitor refresh (no tearing, adds a little latency)."}));
        ITEMS.add(choice("fps_cap", "FPS cap", "0", new String[]{"0", "30", "60", "75", "90", "120", "144", "165", "240", "1000"}, new String[]{"Auto", "30", "60", "75", "90", "120", "144", "165", "240", "Unlimited"}, new String[]{"FPS cap", "Highest frame rate of the 3D world. Auto = the monitor refresh.", "It never runs faster than the game itself sends frames."}));
        ITEMS.add(choice("perf_hud", "Performance readout", "simple", new String[]{"off", "simple", "detailed"}, new String[]{"Off", "Simple", "Detailed"}, new String[]{"Performance readout", "Top right: the 3D world's real frame rate and frame time (Simple).", "Detailed adds GPU / CPU time, render resolution, upscaler and ping."}));
    }

    /** the quality presets: every other setting (the preset itself stays "hdrp_preset") */
    static String[] preset(String level) {
        if ("low".equals(level)) return new String[]{"render_scale", "75", "aa", "fxaa", "shadow_quality", "low", "shadow_distance", "150", "volumetric_fog", "0", "volumetric_quality", "low", "volumetric_clouds", "0", "cloud_quality", "performance", "ssr", "0", "ssao", "0", "contact_shadows", "0", "detail_distance", "50", "vegetation_density", "60", "lod_bias", "1.0", "effects_intensity", "50", "god_rays", "0"};
        if ("medium".equals(level)) return new String[]{"render_scale", "100", "aa", "smaa", "shadow_quality", "medium", "shadow_distance", "400", "volumetric_fog", "0", "volumetric_quality", "low", "volumetric_clouds", "1", "cloud_quality", "performance", "ssr", "0", "ssao", "1", "contact_shadows", "0", "detail_distance", "75", "vegetation_density", "80", "lod_bias", "2.0", "effects_intensity", "70", "god_rays", "0"};
        if ("ultra".equals(level)) return new String[]{"render_scale", "100", "aa", "taa", "shadow_quality", "ultra", "shadow_distance", "1500", "volumetric_fog", "1", "volumetric_quality", "high", "volumetric_clouds", "1", "cloud_quality", "quality", "ssr", "1", "ssao", "1", "contact_shadows", "0", "detail_distance", "150", "vegetation_density", "100", "lod_bias", "4.0", "effects_intensity", "120", "god_rays", "1"};
        return new String[]{"render_scale", "100", "aa", "smaa", "shadow_quality", "high", "shadow_distance", "1000", "volumetric_fog", "1", "volumetric_quality", "medium", "volumetric_clouds", "1", "cloud_quality", "quality", "ssr", "1", "ssao", "1", "contact_shadows", "0", "detail_distance", "100", "vegetation_density", "100", "lod_bias", "3.0", "effects_intensity", "100", "god_rays", "1"};
    }

    static final Map values = new LinkedHashMap();   // key -> String
    static boolean started, failed;
    static int revision;

    private DfMirrorGraphics() {
    }

    private static boolean enabled() {
        try {
            return "1".equals(System.getenv("DF64_UNITY_MIRROR"));
        } catch (Throwable t) {
            return false;
        }
    }

    static String fmt(int v, int div) {
        return (v / div) + "." + Math.abs(v % div);
    }

    static Item item(String key) {
        for (int i = 0; i < ITEMS.size(); i++) {
            Item it = (Item) ITEMS.get(i);
            if (it.key.equals(key)) return it;
        }
        return null;
    }

    static String get(String key) {
        Object v = values.get(key);
        if (v != null) return (String) v;
        Item it = item(key);
        if (it != null) return it.def;
        if ("hdrp_preset".equals(key)) return "high";
        if ("gamma".equals(key)) return "1.0";
        return "";
    }

    static boolean on(String key) {
        return "1".equals(get(key));
    }

    /** a slider's integer position */
    static int sliderValue(Item it) {
        try {
            String s = get(it.key);
            if (it.div == 1) return Integer.parseInt(s.trim());
            return Math.round(Float.parseFloat(s.trim()) * it.div);
        } catch (Throwable t) {
            return it.div == 1 ? Integer.parseInt(it.def) : Math.round(Float.parseFloat(it.def) * it.div);
        }
    }

    static String sliderText(Item it, int v) {
        return (it.div == 1 ? String.valueOf(v) : fmt(v, it.div)) + it.unit;
    }

    static String choiceName(Item it) {
        String v = get(it.key);
        for (int i = 0; i < it.choices.length; i++) if (it.choices[i].equals(v)) return it.names[i];
        return it.names[0];
    }

    // ---------------------------------------------------------------------------------------------- start / changes
    /** drd (the Options menu, built at GUI start): load the saved settings and hand them to Unity once. */
    static void start() {
        if (started || !ON) return;
        started = true;
        load();
        publish();
    }

    static void set(String key, String value) {
        if (value == null) return;
        values.put(key, value);
        publish();
    }

    static void setSlider(Item it, int v) {
        set(it.key, it.div == 1 ? String.valueOf(v) : fmt(v, it.div));
    }

    static void cycle(Item it) {
        String v = get(it.key);
        int at = 0;
        for (int i = 0; i < it.choices.length; i++) if (it.choices[i].equals(v)) at = i;
        for (int n = 1; n <= it.choices.length; n++) {   // the upscaler skips what this GPU cannot run (the caps file)
            String c = it.choices[(at + n) % it.choices.length];
            if (!"upscaler".equals(it.key) || supported(c)) {
                set(it.key, c);
                return;
            }
        }
    }

    // ---------------------------------------------------------------------------------------------- what the GPU can run
    /** The Unity player's report (Hdrp/MirrorGraphics.cs WriteCaps): %TEMP%\DF64MirrorGraphicsCaps_<client pid>.json,
     *  {"dlss": true/false, "fsr2": true/false, "gpu": "...", "api": "..."}. Missing = not known yet (everything offered,
     *  Unity's fallback DLSS -> FSR 2 -> TAA upscale decides). */
    static long capsStamp = -1;
    static boolean capsKnown, capsDlss, capsFsr2;
    static String capsGpu = "";

    static File capsFile() {
        return new File(channelFile().getParentFile(), "DF64MirrorGraphicsCaps_" + DfMirrorBossFx.pid() + ".json");
    }

    static void readCaps() {
        try {
            File f = capsFile();
            if (!f.exists()) return;
            long stamp = f.lastModified() ^ (f.length() << 40);
            if (stamp == capsStamp) return;
            byte[] b = DfPrefsIO.readFile(f);
            if (b == null) return;
            String j = new String(b, "UTF-8");
            capsStamp = stamp;
            capsDlss = jsonTrue(j, "dlss");
            capsFsr2 = jsonTrue(j, "fsr2");
            capsGpu = jsonString(j, "gpu");
            capsKnown = j.indexOf("\"dlss\"") >= 0;
        } catch (Throwable t) {
            dkh.c(4, "DfMirrorGraphics", "caps: " + t);
        }
    }

    static int jsonValue(String j, String key) {
        int k = j.indexOf("\"" + key + "\"");
        if (k < 0) return -1;
        int c = j.indexOf(':', k);
        if (c < 0) return -1;
        c++;
        while (c < j.length() && Character.isWhitespace(j.charAt(c))) c++;
        return c;
    }

    static boolean jsonTrue(String j, String key) {
        int c = jsonValue(j, key);
        return c >= 0 && (j.startsWith("true", c) || j.startsWith("1", c));
    }

    static String jsonString(String j, String key) {
        int c = jsonValue(j, key);
        if (c < 0 || c >= j.length() || j.charAt(c) != '"') return "";
        StringBuilder sb = new StringBuilder();
        for (int i = c + 1; i < j.length() && sb.length() < 120; i++) {
            char ch = j.charAt(i);
            if (ch == '"') break;
            if (ch == '\\' && i + 1 < j.length()) ch = j.charAt(++i);
            sb.append(ch);
        }
        return sb.toString();
    }

    /** false only when the player reported that this GPU cannot run it */
    static boolean supported(String upscaler) {
        readCaps();
        if (!capsKnown) return true;
        if ("dlss".equals(upscaler)) return capsDlss;
        if ("fsr2".equals(upscaler)) return capsFsr2;
        return true;
    }

    /** DLSS or FSR 2 is chosen (and not reported unsupported): render scale and AA are theirs */
    static boolean advancedUpscaler() {
        String u = get("upscaler");
        return ("dlss".equals(u) || "fsr2".equals(u)) && supported(u);
    }

    static String capsText() {
        readCaps();
        if (!capsKnown) return "GPU: not reported yet (the 3D world reports it once it runs)";
        return "GPU: " + (capsGpu.length() > 0 ? capsGpu : "?") + "  -  DLSS " + (capsDlss ? "yes" : "no (needs an NVIDIA RTX card)") + ", FSR 2 " + (capsFsr2 ? "yes" : "no");
    }

    static void applyPreset(String level) {
        values.put("hdrp_preset", level);
        String[] p = preset(level);
        for (int i = 0; i + 1 < p.length; i += 2) values.put(p[i], p[i + 1]);
        publish();
        save();
    }

    static void resetDefaults() {
        String g = (String) values.get("gamma");
        values.clear();
        if (g != null) values.put("gamma", g);
        publish();
        save();
    }

    /** drd (GUI start, Options menu opened): the game's live video settings (amh.aHW.kry, the persisted gamma) once known. */
    static boolean gammaSynced;
    static void syncGamma(bcs ui) {
        if (!ON || gammaSynced || ui == null) return;
        try {
            Object fbb = ui.fbb;
            if (!(fbb instanceof amh) || ((amh) fbb).aHW == null) return;
            gammaSynced = true;
            videoApplied(((amh) fbb).aHW.kry);
        } catch (Throwable t) {
            gammaSynced = true;
            dkh.c(4, "DfMirrorGraphics", "gamma sync: " + t);
        }
    }

    /** DfFovEdit.wV (Options > Video Apply / OK): the game's gamma also reaches the mirror's picture. */
    static void videoApplied(itp video) {
        if (!ON || video == null) return;
        try {
            start();
            float g = video.bJq().getValue();
            if (g < 0.5f) g = 0.5f;
            if (g > 2f) g = 2f;
            String s = String.valueOf(Math.round(g * 100f) / 100f);
            if (s.equals(values.get("gamma"))) return;
            values.put("gamma", s);
            publish();
            save();
        } catch (Throwable t) {
            dkh.c(4, "DfMirrorGraphics", "gamma: " + t);
        }
    }

    // ---------------------------------------------------------------------------------------------- persistence
    static File prefsFile() {
        return new File(System.getProperty("user.dir", "."), FILE);
    }

    static void load() {
        try {
            byte[] b = DfPrefsIO.readFile(prefsFile());
            if (b == null) return;
            String[] lines = new String(b, "UTF-8").split("\n");
            for (int i = 0; i < lines.length; i++) {
                String l = lines[i];
                int c = l.indexOf('#');
                if (c >= 0) l = l.substring(0, c);
                int eq = l.indexOf('=');
                if (eq <= 0) continue;
                String k = l.substring(0, eq).trim(), v = l.substring(eq + 1).trim();
                if (k.length() > 0 && v.length() > 0 && (item(k) != null || "hdrp_preset".equals(k) || "gamma".equals(k))) values.put(k, v);
            }
        } catch (Throwable t) {
            dkh.c(4, "DfMirrorGraphics", "load: " + t);
        }
    }

    static void save() {
        if (!ON) return;
        try {
            DfPrefsIO.writeFile(prefsFile(), text("# Darkfall Infinite - Modern (HDRP) client graphics: change them in game (Options > Graphics (HDRP)).\n", false).getBytes("UTF-8"));
        } catch (Throwable t) {
            dkh.c(4, "DfMirrorGraphics", "save: " + t);
        }
    }

    /** the set as text; full = every key (the channel), else only the ones the player set */
    static String text(String head, boolean full) {
        StringBuilder sb = new StringBuilder(head);
        if (full) {
            sb.append("hdrp_preset = ").append(get("hdrp_preset")).append('\n');
            for (int i = 0; i < ITEMS.size(); i++) {
                Item it = (Item) ITEMS.get(i);
                sb.append(it.key).append(" = ").append(get(it.key)).append('\n');
            }
            sb.append("gamma = ").append(get("gamma")).append('\n');
        } else {
            for (java.util.Iterator i = values.entrySet().iterator(); i.hasNext(); ) {
                Map.Entry e = (Map.Entry) i.next();
                sb.append(e.getKey()).append(" = ").append(e.getValue()).append('\n');
            }
        }
        return sb.toString();
    }

    // ---------------------------------------------------------------------------------------------- the channel to Unity
    static File channelFile() {
        String tmp = System.getenv("TEMP");
        if (tmp == null || tmp.length() == 0) tmp = System.getProperty("java.io.tmpdir");
        return new File(tmp, "DF64MirrorGraphics_" + DfMirrorBossFx.pid() + ".ini");
    }

    static void publish() {
        if (!ON || failed) return;
        try {
            revision++;
            File f = channelFile();
            File tmp = new File(f.getPath() + ".tmp");
            FileOutputStream o = new FileOutputStream(tmp);
            try {
                o.write(text("# DF64 mirror graphics settings v1 (DfMirrorGraphics -> Unity MirrorGraphicsChannel), rev " + revision + "\n", true).getBytes("UTF-8"));
            } finally {
                o.close();
            }
            if (f.exists() && !f.delete()) {   // the reader holds it open this instant: try once more on the next change
                tmp.delete();
                return;
            }
            if (!tmp.renameTo(f)) tmp.delete();
            if (revision == 1) cleanOld(f);
        } catch (Throwable t) {
            failed = true;
            dkh.c(4, "DfMirrorGraphics", "publish: " + t);
        }
    }

    private static void cleanOld(File f) {
        try {   // old runs' files (one per client pid) older than a day
            File[] old = f.getParentFile().listFiles();
            long cut = System.currentTimeMillis() - 86400000L;
            for (int i = 0; old != null && i < old.length; i++) {
                String n = old[i].getName();
                if ((n.startsWith("DF64MirrorGraphics_") || n.startsWith("DF64MirrorGraphicsCaps_") || n.startsWith("DF64MirrorStats_")) && old[i].lastModified() < cut) old[i].delete();
            }
        } catch (Throwable t) {
            // ignore
        }
    }
}
