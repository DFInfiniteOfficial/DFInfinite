package dfhost;

import spenefett.util.SFGUID;

/**
 * [audit3 W0-C 2026-10-27, L1-03 / L1-04] The relays' entry to the default-package DfOwnership ("the source client must own the
 * target", see there): {@link #denied} before a queued request is handed to its handler - GameLogic (mode 9): the message's source
 * node must be the client node of the player it is addressed to; gld (mode 10): the chat line's source node must have that chat
 * client record. Returns the refusal line to log, or null. A server without DfOwnership refuses nothing (old behaviour, logged once).
 */
public final class RelayOwnership {
    private RelayOwnership() { }

    private static java.lang.reflect.Method deny, denyChatLine, denyGuids, report;
    private static boolean missing = false;

    private static boolean resolve() {
        if (deny != null) return true;
        if (missing) return false;
        try {
            Class<?> c = Class.forName("DfOwnership");
            deny = c.getMethod("deny", Object.class, String.class);
            denyChatLine = c.getMethod("denyChatLine", Object.class, String.class);
            denyGuids = c.getMethod("denyGuids", SFGUID.class, SFGUID.class, String.class);
            report = c.getMethod("report");
            return true;
        } catch (Throwable e) {
            missing = true;
            HostBridge.hostLog("ownership: DfOwnership not available (" + e + ") - relays run requests unchecked");
            return false;
        }
    }

    /** Null = the request may run; else the "DENIED (not owner)" line. mode 9 = GameLogic, 10 = gld. */
    public static String denied(Object message, int mode, String what) {
        if (!resolve()) return null;
        try {
            return (String) (mode == 10 ? denyChatLine : deny).invoke(null, message, what);
        } catch (Throwable e) {
            Throwable c = e instanceof java.lang.reflect.InvocationTargetException && e.getCause() != null ? e.getCause() : e;
            return what + ": DENIED (ownership check failed: " + c + ")";   // fail closed
        }
    }

    /** Same for a (source, destination) pair on a GameLogic. */
    public static String denied(SFGUID src, SFGUID dst, String what) {
        if (!resolve()) return null;
        try {
            return (String) denyGuids.invoke(null, src, dst, what);
        } catch (Throwable e) {
            Throwable c = e instanceof java.lang.reflect.InvocationTargetException && e.getCause() != null ? e.getCause() : e;
            return what + ": DENIED (ownership check failed: " + c + ")";
        }
    }

    public static String report() {
        if (!resolve()) return "ownership: not installed";
        try {
            return String.valueOf(report.invoke(null));
        } catch (Throwable e) {
            return "ownership: " + e;
        }
    }
}
