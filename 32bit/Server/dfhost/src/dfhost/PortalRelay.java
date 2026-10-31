package dfhost;

import java.util.ArrayList;
import java.util.List;

import spenefett.gamelogic.message.SFMessageBase;
import spenefett.util.SFGUID;

/**
 * [dungeon portals 2026-10-23, notes/dungeon_portals.md] Portal channel support on a GameLogic node (mode 9).
 *
 * The channel itself is started by the dgy override (default package) through DfPortal.channel. This relay only
 * (1) copies, on the router thread inside HostBridge.deliverFromRemote, the destination and SkillType of every 4617 cgs
 * a client (node >= 1024) sends - never consuming it - so DfPortal can interrupt a channel when the player uses another
 * skill, and (2) ticks DfPortal on the game thread (run loop, between two ticks): health / movement / weapon checks and
 * the teleport when the channel completes. -Ddfhost.portal=false disables the relay (a started channel then never
 * completes; use -Ddfhost.portal.channelSeconds=0 for the game's instant teleport instead).
 */
public final class PortalRelay {
    private PortalRelay() { }

    private static final boolean ENABLED = !"false".equalsIgnoreCase(System.getProperty("dfhost.portal", "true"));
    private static final List<Object[]> actions = new ArrayList<Object[]>();
    private static java.lang.reflect.Method action, tick, report;
    private static boolean broken = false;
    private static int seen = 0, refused = 0;

    private static void resolve() throws Exception {
        if (action != null) return;
        Class<?> p = Class.forName("DfPortal");
        action = p.getMethod("action", SFGUID.class, int.class);
        tick = p.getMethod("tick");
        report = p.getMethod("report");
    }

    private static Object field(Object o, String name) throws Exception {
        for (Class<?> k = o.getClass(); k != null; k = k.getSuperclass()) {
            try { java.lang.reflect.Field f = k.getDeclaredField(name); f.setAccessible(true); return f.get(o); } catch (NoSuchFieldException ignored) { }
        }
        throw new NoSuchFieldException(name);
    }

    /** Router thread: notes a client's skill request; never consumes the message. */
    public static void offer(Object o, int runMode) {
        if (!ENABLED || broken || runMode != 9 || !(o instanceof SFMessageBase) || !"cgs".equals(o.getClass().getName())) return;
        SFMessageBase m = (SFMessageBase) o;
        SFGUID from = m.cC();
        if (from == null || from.getNodeID() < 1024) return;
        try {
            SFGUID dst = m.alC();
            if (dst == null) return;
            Object[] copy = { new SFGUID(dst.getGUID()), Integer.valueOf(((Number) field(o, "SkillType")).intValue()), new SFGUID(from.getGUID()) };
            synchronized (actions) { actions.add(copy); seen++; }
        } catch (Throwable e) {
            broken = true;
            HostBridge.hostLog("portal: disabled after " + e);
        }
    }

    /** Game thread, between ticks. */
    public static void drain(int mode) {
        if (!ENABLED || broken || mode != 9) return;
        Object[] q;
        synchronized (actions) {
            q = actions.isEmpty() ? null : actions.toArray();
            actions.clear();
        }
        try {
            resolve();
            if (q != null) for (Object e : q) {
                Object[] a = (Object[]) e;
                // [audit3 W0-C] only the player's own skill use interrupts his portal channel
                if (RelayOwnership.denied((SFGUID) a[2], (SFGUID) a[0], "portal") != null) { refused++; continue; }
                action.invoke(null, a[0], a[1]);
            }
            tick.invoke(null);
        } catch (Throwable e) {
            Throwable c = e instanceof java.lang.reflect.InvocationTargetException && e.getCause() != null ? e.getCause() : e;
            broken = true;   // never spam the log every tick; the host log has the cause
            HostBridge.hostLog("portal: FAILED, portal channel ticks disabled until the next restart: " + c);
            java.io.StringWriter sw = new java.io.StringWriter();
            c.printStackTrace(new java.io.PrintWriter(sw));
            HostBridge.hostLog(sw.toString());
        }
    }

    public static String report() {
        try {
            if (action == null) return "portal: requests=" + seen + " refused=" + refused;
            return "portal: requests=" + seen + " refused=" + refused + " | " + report.invoke(null);
        } catch (Throwable e) {
            return "portal: " + e;
        }
    }
}
