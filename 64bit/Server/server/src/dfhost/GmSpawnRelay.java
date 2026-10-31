package dfhost;

import java.util.ArrayList;
import java.util.List;

import spenefett.gamelogic.message.SFMessageBase;
import spenefett.util.SFGUID;

/**
 * [gm-spawn 2026-10-21, notes/spawning_and_gm_spawn.md] GM `/spawn_monster` on an AI node (mode 11).
 *
 * The GameLogic's dcg override forwards the spawn as an 11015 cvq from the function object on the GameLogic to this
 * node's system objectspace (400,15050,0). A cvq reaching an AI node from another node never happens otherwise (the AI
 * node sends cvq, it does not receive them), so {@link #offer} takes every remote cvq off the delivery path (router
 * thread, inside HostBridge.deliverFromRemote) and {@link #drain}, called by the run loop between two ticks on the game
 * thread, turns each into a DfGmSpawnpoint through the default-package helper DfGmSpawn (reflection: the game classes
 * live in the unnamed package). Nothing happens on other node kinds. -Ddfhost.gmSpawnRelay=false disables it.
 */
public final class GmSpawnRelay {
    private GmSpawnRelay() { }

    private static final boolean ENABLED = !"false".equalsIgnoreCase(System.getProperty("dfhost.gmSpawnRelay", "true"));
    private static final List<Object> pending = new ArrayList<Object>();
    private static int taken = 0, spawned = 0, failed = 0, refusedClient = 0;

    /** Router thread: true when the object was a remote cvq for this AI node and has been queued. */
    public static boolean offer(Object o, int runMode, int ownNode) {
        if (!ENABLED || runMode != 11 || o == null || !"cvq".equals(o.getClass().getName())) return false;
        SFGUID from = ((SFMessageBase) o).cC();
        if (from != null && from.getNodeID() == ownNode) return false;
        // [audit3 W0-C L1-05] a cvq from a client node (or none) is never a GM spawn: dropped here (consumed, never delivered)
        if (from == null || from.getNodeID() == 0 || from.getNodeID() >= 1024) {
            synchronized (pending) { refusedClient++; }
            if (refusedClient <= 20 || refusedClient % 100 == 0) HostBridge.hostLog("gm-spawn: REFUSED cvq from " + from + " to " + ((SFMessageBase) o).alC() + " (not a GameLogic node; #" + refusedClient + ")");
            return true;
        }
        synchronized (pending) { pending.add(o); taken++; }
        HostBridge.hostLog("gm-spawn: cvq from " + from + " to " + ((SFMessageBase) o).alC() + " queued for the game thread");
        return true;
    }

    /** Game thread, between ticks. */
    public static void drain() {
        if (!ENABLED) return;
        Object[] batch;
        synchronized (pending) {
            if (pending.isEmpty()) return;
            batch = pending.toArray();
            pending.clear();
        }
        for (Object o : batch) {
            try {
                Object result = Class.forName("DfGmSpawn").getMethod("spawn", Object.class).invoke(null, o);
                String s = String.valueOf(result);
                if (s.startsWith("rejected") || s.startsWith("not a")) failed++; else spawned++;
                HostBridge.hostLog("gm-spawn: " + s);
            } catch (Throwable e) {
                failed++;
                Throwable c = e instanceof java.lang.reflect.InvocationTargetException && e.getCause() != null ? e.getCause() : e;
                HostBridge.hostLog("gm-spawn: FAILED for " + o + ": " + c);
            }
        }
    }

    public static String report() {
        return "gm-spawn: requests=" + taken + " spawnpoints=" + spawned + " rejected/failed=" + failed + " refused (client node)=" + refusedClient;
    }
}
