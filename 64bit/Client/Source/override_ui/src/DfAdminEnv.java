import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.BufferedReader;
import java.io.Writer;
import java.util.Locale;

/**
 * [admin tools 2026-10-27, rebuild64\java_ui_patches\admin_tools1] The admin's LOCAL test controls: time of day, weather,
 * fly and speed. Nothing goes to the server; the values are written to the control file the engine side reads
 * (agent B's half, the fixed interface):
 *
 *   %LOCALAPPDATA%\DFInfinite64\admin_env.txt   UTF-8 key=value lines, rewritten atomically (tmp + rename) on every change
 *     seq=<n>                 +1 per write
 *     hour=<0..24>|off        off = the server's time
 *     weather=clear|cloud|rain|storm|off
 *     intensity=<0..1>
 *     fly=0|1
 *     speed=<1..10>
 *
 * Written only while the logged-in character is GM (15) or Admin (16) (or the standalone client). At the first frame of a
 * GM / Admin character the file is read back (time / weather survive a relog) and fly / speed are reset to 0 / 1, so a
 * client never starts flying from an old session. The fly key is the game action fti.dfAdminFly ("Admin Fly Toggle",
 * default Alt+F, rebindable in Options > Input), hooked from the HUD frame (DfUiChatRoute.adminFrame, set by the admin dkh).
 */
public final class DfAdminEnv {
    private DfAdminEnv() {
    }

    public static final String[] WEATHERS = {"clear", "cloud", "rain", "storm"};
    public static final String[] WEATHER_NAMES = {"Clear", "Cloudy", "Rain", "Storm"};

    /** -1 = off (server time) */
    static float hour = -1f;
    /** "off" = the server's weather */
    static String weather = "off";
    static float intensity = 1f;
    static boolean fly;
    static int speed = 1;
    static long seq;
    static long version;           // the window refreshes when this changes
    static String lastError = "";
    static long lastWrite;
    private static boolean loaded;
    private static String file;

    // ---- access ------------------------------------------------------------------------------------------------------

    /** GM 15 / Admin 16 character (or the standalone client); unknown level = not allowed (the file stays untouched) */
    public static boolean allowed() {
        try {
            if (hip.bqA()) return true;
            return hip.acL != null && hip.acL.ordinal() >= 15;
        } catch (Throwable t) {
            return false;
        }
    }

    public static String path() {
        if (file == null) {
            String base = System.getenv("LOCALAPPDATA");
            if (base == null || base.length() == 0) base = System.getProperty("user.home") + File.separator + "AppData" + File.separator + "Local";
            file = base + File.separator + "DFInfinite64" + File.separator + "admin_env.txt";
        }
        return file;
    }

    // ---- setters (each one writes the file) --------------------------------------------------------------------------

    public static void setHour(float h) {
        if (h < 0f) hour = -1f;
        else {
            while (h >= 24f) h -= 24f;
            hour = Math.round(h * 4f) / 4f;      // quarter hours
        }
        changed();
    }

    public static void setWeather(String w) {
        weather = w == null ? "off" : w;
        changed();
    }

    public static void setIntensity(float v) {
        intensity = Math.max(0f, Math.min(1f, Math.round(v * 10f) / 10f));
        changed();
    }

    public static void setFly(boolean on) {
        fly = on;
        changed();
    }

    public static void toggleFly() {
        setFly(!fly);
    }

    public static void setSpeed(int s) {
        speed = Math.max(1, Math.min(10, s));
        changed();
    }

    static void changed() {
        version++;
        write();
    }

    static String fmt(float f) {
        String s = String.format(Locale.ROOT, "%.2f", new Object[]{new Float(f)});
        while (s.endsWith("0")) s = s.substring(0, s.length() - 1);
        if (s.endsWith(".")) s = s.substring(0, s.length() - 1);
        return s;
    }

    /** "13:30" / "Server time" */
    public static String hourText(float h) {
        if (h < 0f) return "Server time";
        int m = Math.round(h * 60f);
        int hh = (m / 60) % 24, mm = m % 60;
        return (hh < 10 ? "0" : "") + hh + ":" + (mm < 10 ? "0" : "") + mm;
    }

    public static String content() {
        StringBuilder b = new StringBuilder();
        b.append("seq=").append(seq).append("\r\n");
        b.append("hour=").append(hour < 0f ? "off" : fmt(hour)).append("\r\n");
        b.append("weather=").append(weather).append("\r\n");
        b.append("intensity=").append(fmt(intensity)).append("\r\n");
        b.append("fly=").append(fly ? 1 : 0).append("\r\n");
        b.append("speed=").append(speed).append("\r\n");
        return b.toString();
    }

    /** writes the whole file (tmp + rename); false when not allowed or the write failed (lastError says why) */
    static synchronized boolean write() {
        if (!allowed()) {
            lastError = "not written: only GM and Admin characters";
            return false;
        }
        seq++;
        File dst = new File(path());
        File tmp = new File(path() + ".tmp");
        try {
            File dir = dst.getParentFile();
            if (dir != null && !dir.isDirectory()) dir.mkdirs();
            Writer w = new OutputStreamWriter(new FileOutputStream(tmp), "UTF-8");
            try {
                w.write(content());
            } finally {
                w.close();
            }
            if (!atomicMove(tmp, dst)) {
                // Java 6 runtime: no atomic replace; delete + rename (a reader may miss the file for a moment, never a half file)
                dst.delete();
                if (!tmp.renameTo(dst)) throw new java.io.IOException("rename " + tmp + " -> " + dst + " failed");
            }
            lastError = "";
            lastWrite = System.currentTimeMillis();
            return true;
        } catch (Throwable t) {
            lastError = "write failed: " + t;
            try {
                dkh.c(4, "AdminMenu", "admin_env.txt " + lastError);
            } catch (Throwable t2) {
                // no logger
            }
            return false;
        }
    }

    /** java.nio.file.Files.move(tmp, dst, REPLACE_EXISTING, ATOMIC_MOVE) by reflection (JDK 7+; the x64 client runs JDK 8) */
    static boolean atomicMove(File tmp, File dst) {
        try {
            Class files = Class.forName("java.nio.file.Files");
            Class pathC = Class.forName("java.nio.file.Path");
            Class optC = Class.forName("java.nio.file.CopyOption");
            Class std = Class.forName("java.nio.file.StandardCopyOption");
            Object src = File.class.getMethod("toPath", new Class[0]).invoke(tmp, new Object[0]);
            Object to = File.class.getMethod("toPath", new Class[0]).invoke(dst, new Object[0]);
            Object opts = java.lang.reflect.Array.newInstance(optC, 2);
            java.lang.reflect.Array.set(opts, 0, std.getField("REPLACE_EXISTING").get(null));
            java.lang.reflect.Array.set(opts, 1, std.getField("ATOMIC_MOVE").get(null));
            files.getMethod("move", new Class[]{pathC, pathC, opts.getClass()}).invoke(null, new Object[]{src, to, opts});
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /** first GM / Admin frame: take time / weather from the file, reset fly / speed (never start a session flying) */
    static void loadOnce() {
        if (loaded || !allowed()) return;
        loaded = true;
        try {
            File f = new File(path());
            if (f.isFile()) {
                BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(f), "UTF-8"));
                try {
                    String l;
                    while ((l = r.readLine()) != null) {
                        int k = l.indexOf('=');
                        if (k <= 0) continue;
                        String key = l.substring(0, k).trim(), v = l.substring(k + 1).trim();
                        int c = v.indexOf('#');
                        if (c >= 0) v = v.substring(0, c).trim();
                        try {
                            if (key.equals("seq")) seq = Long.parseLong(v);
                            else if (key.equals("hour")) hour = v.equals("off") ? -1f : Math.max(0f, Math.min(24f, Float.parseFloat(v)));
                            else if (key.equals("weather")) weather = known(v) ? v : "off";
                            else if (key.equals("intensity")) intensity = Math.max(0f, Math.min(1f, Float.parseFloat(v)));
                        } catch (NumberFormatException e) {
                            // keep the default
                        }
                    }
                } finally {
                    r.close();
                }
            }
        } catch (Throwable t) {
            lastError = "read failed: " + t;
        }
        fly = false;
        speed = 1;
        changed();
    }

    static boolean known(String w) {
        if ("off".equals(w)) return true;
        for (int i = 0; i < WEATHERS.length; i++) if (WEATHERS[i].equals(w)) return true;
        return false;
    }

    // ---- the fly key and the per-frame tick ---------------------------------------------------------------------------

    static amh hookedOn;
    static long keyAt;

    static final fak KEY = new fak() {
        public void a(cef action, boolean down) {
            if (!down || DfTextFocus.active() || !allowed()) return;
            long now = System.currentTimeMillis();
            if (now - keyAt < 150L) return;         // one toggle per press
            keyAt = now;
            toggleFly();
            note(fly ? "fly ON (" + keyLabel() + " again to stop)" : "fly off");
        }
    };

    /** DfUiVoiceHud's frame (through DfUiChatRoute.adminFrame): hook the fly key once per GUI, load the file once */
    public static final Runnable FRAME = new Runnable() {
        public void run() {
            amh a = amh.aHw;
            if (a != null && a != hookedOn) {
                hookedOn = a;
                try {
                    a.gN.a(true, fti.dfAdminFly, KEY);
                } catch (Throwable t) {
                    note("fly key hook: " + t);
                }
            }
            if (!loaded) loadOnce();
            if (!revoked) revokeOnce();
        }
    };

    private static boolean revoked;

    /** [one client 2026-10-31] a character known to be below GM: an admin_env.txt left by an earlier GM session on this PC
     *  (fly / speed / time / weather not at the defaults) is reset once, so the engine side does not apply it to a player.
     *  (A hand-edited file is not stopped by this: the engine reads the file without an access check.) */
    static synchronized void revokeOnce() {
        try {
            if (allowed() || hip.acL == null) return;          // GM / Admin / standalone, or the level is not known yet
        } catch (Throwable t) {
            return;
        }
        revoked = true;
        fly = false;
        speed = 1;
        hour = -1f;
        weather = "off";
        intensity = 1f;
        File f = new File(path());
        if (!f.isFile()) return;
        try {
            boolean stale = false;
            BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(f), "UTF-8"));
            try {
                for (String l; (l = r.readLine()) != null; ) {
                    String t = l.replace(" ", "");
                    if (t.equals("fly=1") || (t.startsWith("speed=") && !t.equals("speed=1")) || (t.startsWith("hour=") && !t.equals("hour=off"))
                            || (t.startsWith("weather=") && !t.equals("weather=off"))) stale = true;
                }
            } finally {
                r.close();
            }
            if (!stale) return;                                 // already the defaults
            seq++;
            File tmp = new File(path() + ".tmp");
            Writer w = new OutputStreamWriter(new FileOutputStream(tmp), "UTF-8");
            try {
                w.write(content());
            } finally {
                w.close();
            }
            if (!atomicMove(tmp, f)) {
                f.delete();
                tmp.renameTo(f);
            }
            note("admin_env.txt reset (this character is not GM / Admin)");
        } catch (Throwable t) {
            lastError = "reset failed: " + t;
        }
    }

    /** the fly key's label ("Alt+F", "not bound") */
    public static String keyLabel() {
        try {
            amh a = amh.aHw;
            String b = a == null || a.cM() == null ? "" : hlw.binding(a.cM(), fti.dfAdminFly);
            return b == null || b.length() == 0 ? "not bound" : DfUiKeys.label(b);
        } catch (Throwable t) {
            return "Alt+F";
        }
    }

    static void note(String s) {
        try {
            dfadmin.LogTap.note(s);
        } catch (Throwable t) {
            // no tap
        }
    }
}
