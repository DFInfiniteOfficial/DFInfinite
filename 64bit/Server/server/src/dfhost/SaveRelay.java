package dfhost;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;

/**
 * [persistence audit 2026-10-22, notes/persistence_audit.md] "Save everything now" for the distributor (gld, mode 10).
 *
 * The game already has the save: SFGLDPersistenceManager ({@code jao}) starts its periodic save-all (workers jhj -> the
 * GL's lbj: PSO incl. the full character of everyone logged in, clans, cities, villages, fortresses, spawnables) when
 * {@code TotalTime - lastSave >= kit.ktC} (1200 s by default, jao.java:88-101). Nothing outside the game could ask for it, so
 * a stop of the stack lost everything since the last periodic save (up to 20 min of every online player's progress).
 *
 * This relay (run loop, game thread, gld only):
 * <ul>
 * <li>{@code -Ddfhost.saveAllSeconds=N} (N >= 30) sets the periodic interval kit.ktC once at start (default: leave the game's
 *     value). Shorter interval = shorter loss window on a crash / kill / power cut.</li>
 * <li>Request file {@code <log dir>/<log base>.saveall.request} (e.g. data/dfhost_gld_live.saveall.request; any content = token):
 *     the relay waits until no save is running, then sets kit.ktC to 0 for one tick so the game's own periodic path starts a
 *     save-all now (the interval is restored as soon as the start is logged), follows the game's log lines and writes
 *     {@code <log base>.saveall.done} = {@code token=<token> result=OK|FAILED reason=... at=...}, then deletes the request.
 *     stack.ps1 / linux/stack.sh stop use it before they kill anything.</li>
 * </ul>
 * Completion is taken from the game's own log lines ({@link #onLog}, called by HostBridge.log for every Java log line):
 * "checkPeriodicSaveTimer: Starting periodic save", "Periodic save completed.", "Periodic save failed: ...".
 * -Ddfhost.saveRelay=false disables everything.
 */
public final class SaveRelay {
    private SaveRelay() { }

    private static final boolean ENABLED = !"false".equalsIgnoreCase(System.getProperty("dfhost.saveRelay", "true"));
    private static final int INTERVAL = Integer.getInteger("dfhost.saveAllSeconds", 0);
    private static final int POLL_TICKS = 25;              // request file check every 0.5 s at 50 Hz
    private static final double START_TIMEOUT_S = 30.0;    // a requested save that has not started by then: FAILED
    private static final double RUN_TIMEOUT_S = 300.0;     // a started save that has not finished by then: FAILED

    private static File requestFile, doneFile;
    private static boolean armed = false, broken = false;
    private static java.lang.reflect.Field ktC;
    private static int ticks = 0;

    // state, game thread only (onLog is called on the game thread too)
    private static volatile boolean saveRunning = false;   // any save-all (periodic or ours) between "Starting" and "completed/failed"
    private static String token = null;                    // our pending request
    private static boolean triggered = false, started = false;
    private static double savedInterval = -1, requestAt = 0, startAt = 0;
    private static String lastResult = null;
    private static int requests = 0, ok = 0, failed = 0, periodic = 0;

    private static double now() { return System.nanoTime() / 1e9; }

    private static void arm() throws Exception {
        armed = true;
        File log = new File(HostBridge.LOG_FILE);
        File dir = log.getAbsoluteFile().getParentFile();
        String base = log.getName().endsWith(".log") ? log.getName().substring(0, log.getName().length() - 4) : log.getName();
        requestFile = new File(dir, base + ".saveall.request");
        doneFile = new File(dir, base + ".saveall.done");
        ktC = Class.forName("kit").getField("ktC");
        if (INTERVAL >= 30) {
            double old = ktC.getDouble(null);
            ktC.setDouble(null, (double) INTERVAL);
            HostBridge.hostLog("saverelay: periodic save-all interval " + old + " s -> " + INTERVAL + " s (dfhost.saveAllSeconds)");
        }
        HostBridge.hostLog("saverelay: armed - request file " + requestFile + " (interval now " + ktC.getDouble(null) + " s)");
    }

    /** Run loop, game thread, gld only. */
    public static void drain(int mode) {
        if (!ENABLED || broken || mode != 10) return;
        try {
            if (!armed) arm();
            if (triggered && !started && ktC.getDouble(null) == 0.0 && now() - requestAt > START_TIMEOUT_S) {
                restoreInterval();
                finish("FAILED", "save did not start within " + (int) START_TIMEOUT_S + " s (gld persistence not ready?)");
            }
            if (started && now() - startAt > RUN_TIMEOUT_S) finish("FAILED", "save did not finish within " + (int) RUN_TIMEOUT_S + " s");
            if (++ticks % POLL_TICKS != 0) return;
            if (token == null && requestFile.isFile()) {
                token = readToken();
                requests++;
                requestAt = now();
                triggered = started = false;
                HostBridge.hostLog("saverelay: save-all requested (token " + token + ")" + (saveRunning ? " - waiting for the running save to end" : ""));
            }
            if (token != null && !triggered && !saveRunning) {
                savedInterval = ktC.getDouble(null);
                ktC.setDouble(null, 0.0);          // jao.ab fires on its next tick (TotalTime - lastSave >= 0)
                triggered = true;
                requestAt = now();
            }
        } catch (Throwable e) {
            broken = true;
            HostBridge.hostLog("saverelay: disabled after " + e);
            try { restoreInterval(); } catch (Throwable ignored) { }
        }
    }

    /** HostBridge.log, game thread: follow the game's own save-all log lines. */
    public static void onLog(String tag, String msg) {
        if (!armed || msg == null || !"SFGLDPersistenceManager".equals(tag)) return;
        if (msg.startsWith("checkPeriodicSaveTimer: Starting periodic save")) {
            saveRunning = true;
            if (triggered && !started) {
                restoreInterval();
                started = true;
                startAt = now();
                HostBridge.hostLog("saverelay: save-all started (token " + token + ")");
            } else {
                periodic++;
            }
        } else if (msg.startsWith("handlePersistenceManagerSaveAllRequest(): Periodic save completed")) {
            saveRunning = false;
            if (started) finish("OK", null);
        } else if (msg.startsWith("handlePersistenceManagerSaveAllRequest(): Periodic save failed")) {
            if (msg.indexOf("Save already in progress") >= 0) {
                // a save we did not see start is running: stop firing, wait for its end, then trigger again
                saveRunning = true;
                if (triggered && !started) { restoreInterval(); triggered = false; }
                return;
            }
            saveRunning = false;
            if (started) finish("FAILED", msg.substring(msg.indexOf(':', 45) + 1).trim());
        }
    }

    private static void restoreInterval() {
        try {
            if (savedInterval > 0 && ktC.getDouble(null) == 0.0) ktC.setDouble(null, savedInterval);
        } catch (Throwable ignored) { }
    }

    private static void finish(String result, String reason) {
        String line = "token=" + token + " result=" + result + (reason != null ? " reason=" + reason.replace('\n', ' ') : "")
                + " at=" + new SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(new Date())
                + " seconds=" + String.format("%.1f", now() - requestAt);
        if ("OK".equals(result)) ok++; else failed++;
        lastResult = line;
        HostBridge.hostLog("saverelay: save-all " + result + " " + line);
        try {
            File tmp = new File(doneFile.getPath() + ".tmp");
            OutputStream out = new FileOutputStream(tmp);
            try { out.write((line + "\n").getBytes("UTF-8")); } finally { out.close(); }
            if (doneFile.exists()) doneFile.delete();
            if (!tmp.renameTo(doneFile)) HostBridge.hostLog("saverelay: could not write " + doneFile);
            if (!requestFile.delete() && requestFile.exists()) HostBridge.hostLog("saverelay: could not delete " + requestFile);
        } catch (Exception e) {
            HostBridge.hostLog("saverelay: done file: " + e);
        }
        token = null;
        triggered = started = false;
    }

    private static String readToken() {
        try {
            InputStream in = new FileInputStream(requestFile);
            try {
                byte[] b = new byte[200];
                int n = in.read(b);
                String s = n > 0 ? new String(b, 0, n, "UTF-8").trim() : "";
                s = s.replaceAll("[^A-Za-z0-9_.:-]", "");
                return s.length() > 0 ? s : "none";
            } finally { in.close(); }
        } catch (Exception e) {
            return "none";
        }
    }

    public static String report() {
        return "saverelay: requests=" + requests + " ok=" + ok + " failed=" + failed + " periodicSeen=" + periodic
                + (lastResult != null ? " last: " + lastResult : "");
    }
}
