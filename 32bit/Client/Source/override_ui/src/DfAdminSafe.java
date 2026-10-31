// override_ui: an error inside the admin / skill-extension windows must never reach the engine's tick (it shuts the client
// down with "Java exception in tick"). Callers catch Throwable and report here: one line to the client log (dkh) and the full
// stack trace to df64_admin_errors.log in the client's working directory (capped at ~256 KB).
import java.io.File;
import java.io.FileWriter;
import java.io.PrintWriter;
import java.io.StringWriter;

public final class DfAdminSafe {
    private static final long MAX = 256 * 1024L;
    private static long lastMs;
    private static String lastKey = "";

    private DfAdminSafe() {
    }

    public static void log(String where, Throwable t) {
        try {
            String key = where + t;
            long now = System.currentTimeMillis();
            if (key.equals(lastKey) && now - lastMs < 2000L) return;       // a per-frame error would flood the file
            lastKey = key;
            lastMs = now;
            try {
                dkh.c(4, "AdminMenu", where + ": " + t);
            } catch (Throwable x) {
                // no log
            }
            File f = new File(System.getProperty("user.dir", "."), "df64_admin_errors.log");
            if (f.length() > MAX) return;
            StringWriter sw = new StringWriter();
            t.printStackTrace(new PrintWriter(sw, true));
            FileWriter w = new FileWriter(f, true);
            try {
                w.write(new java.util.Date() + " [" + where + "] " + sw + "\n");
            } finally {
                w.close();
            }
        } catch (Throwable x) {
            // logging must not fail either
        }
    }
}
