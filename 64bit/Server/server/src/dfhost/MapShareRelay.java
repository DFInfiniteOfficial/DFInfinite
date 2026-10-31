package dfhost;

import java.util.ArrayList;
import java.util.List;

import spenefett.gamelogic.message.SFMessageBase;
import spenefett.util.SFGUID;

/**
 * [map sharing 2026-10-23, notes/map_sharing.md] Hooks of DfMapShare (default package, game classes): the clan / party map
 * dots feed and its "!mapshare" toggle. Called from RecallRelay's offer / drain / report inside a try/catch (a server without
 * these classes goes on without them).
 * {@link #offer} (router thread): a client's chat line 2316 cmt starting with "!mapshare" on the gld (mode 10) or the line the
 * gld forwarded to the GameLogic (mode 9) is taken off the delivery path (never broadcast) and queued.
 * {@link #drain} (game thread, between ticks): gld = forward, GL = handle; on a GameLogic it also ticks the feed (self-throttled
 * to -Ddfhost.mapshare.intervalMs). -Ddfhost.mapshare=false disables everything.
 */
public final class MapShareRelay {
    private MapShareRelay() { }

    private static final boolean ENABLED = !"false".equalsIgnoreCase(System.getProperty("dfhost.mapshare", "true"));
    private static final List<Object> requests = new ArrayList<Object>();
    private static java.lang.reflect.Method handle, forward, tick, report;
    private static boolean broken = false;
    private static int taken = 0;

    private static void resolve() throws Exception {
        if (handle != null) return;
        Class<?> r = Class.forName("DfMapShare");
        handle = r.getMethod("handle", Object.class);
        forward = r.getMethod("forward", Object.class);
        tick = r.getMethod("tick");
        report = r.getMethod("report");
    }

    /** Router thread: true when the message was a "!mapshare" chat line and has been queued. */
    public static boolean offer(Object o, int runMode) {
        if (!ENABLED || broken || (runMode != 9 && runMode != 10) || !(o instanceof SFMessageBase)) return false;
        if (!o.getClass().getName().equals("cmt")) return false;
        SFGUID from = ((SFMessageBase) o).cC();
        if (from == null || from.getNodeID() < 1024) return false;
        try {
            java.lang.reflect.Field f = o.getClass().getDeclaredField("dNk");
            f.setAccessible(true);
            Object text = f.get(o);
            if (!(text instanceof String)) return false;
            String t = ((String) text).trim().toLowerCase();
            if (!t.equals("!mapshare") && !t.startsWith("!mapshare ")) return false;
            synchronized (requests) { requests.add(o); taken++; }
            return true;
        } catch (Throwable e) {
            broken = true;
            HostBridge.hostLog("mapshare: relay disabled after " + e);
            return false;
        }
    }

    /** Game thread, between ticks. */
    public static void drain(int mode) {
        if (!ENABLED || broken || (mode != 9 && mode != 10)) return;
        Object[] req;
        synchronized (requests) {
            req = requests.isEmpty() ? null : requests.toArray();
            requests.clear();
        }
        if (req != null) {
            for (Object o : req) {
                try {
                    resolve();
                    String own = RelayOwnership.denied(o, mode, "mapshare");   // [audit3 W0-C] the source client must own the target
                    HostBridge.hostLog(own != null ? own : String.valueOf((mode == 10 ? forward : handle).invoke(null, o)));
                } catch (Throwable e) {
                    Throwable c = e instanceof java.lang.reflect.InvocationTargetException && e.getCause() != null ? e.getCause() : e;
                    HostBridge.hostLog("mapshare: request failed: " + c);   // one bad line never stops the feed
                }
            }
        }
        if (mode != 9) return;
        try {
            resolve();
            tick.invoke(null);
        } catch (Throwable e) {
            Throwable c = e instanceof java.lang.reflect.InvocationTargetException && e.getCause() != null ? e.getCause() : e;
            broken = true;   // never spam the log every tick
            HostBridge.hostLog("mapshare: FAILED, map dots disabled until the next restart: " + c);
            java.io.StringWriter sw = new java.io.StringWriter();
            c.printStackTrace(new java.io.PrintWriter(sw));
            HostBridge.hostLog(sw.toString());
        }
    }

    public static String report() {
        try {
            return "mapshare: taken=" + taken + (handle == null ? "" : " | " + report.invoke(null)) + (broken ? " BROKEN" : "");
        } catch (Throwable e) {
            return "mapshare: " + e;
        }
    }
}
