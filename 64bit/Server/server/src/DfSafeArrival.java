/*
 * [safe arrival 2026-11-01] Game-side entry points of the one "safe arrival point" rule (dfhost.services.SafeArrival): players
 * never arrive inside each other or inside objects. Only the POSITION changes; every caller keeps the original game's message
 * flow (11052 bts TELEPORTING, the respawn / world-entry handshake of hnd, the original notifications).
 *
 *   bind(...)      a bindstone spot (respawn, a new character's first spawn at the capital bindstone, bindstone / capital recall):
 *                  never the stone's own spot, a free spot on rings dfhost.arrival.bindMin..bindMax (2..10 m) around it
 *   teleport(...)  a teleport / portal / login target: kept when it is free, else the nearest free spot within
 *                  dfhost.arrival.teleportMax (4 m)
 *   spawn(kpe ...) kpe.cdV (the position hnd spawns / respawns the character at): bind() for the bind spot, teleport() for a
 *                  saved login position; one answer per spawn (cached until kpe.hy - the spawn finished - or 60 s)
 * Not a GameLogic node (the gld creating characters, the stats node): the position unchanged. Logs: the first 300 decisions,
 * then every 100th; every fallback while fewer than 50, then every 20th.
 */
import java.util.Map;
import java.util.WeakHashMap;
import spenefett.util.SFVector3;

public final class DfSafeArrival {
    private DfSafeArrival() {
    }

    static final float BIND_MIN = flt("dfhost.arrival.bindMin", 2f), BIND_MAX = flt("dfhost.arrival.bindMax", 10f);
    static final float TELEPORT_MAX = flt("dfhost.arrival.teleportMax", 4f);
    static final long CACHE_MS = 60000L;
    static int decisions, fallbacks;

    static float flt(String k, float d) {
        try {
            return Float.parseFloat(System.getProperty(k, Float.toString(d)));
        } catch (Throwable e) {
            return d;
        }
    }

    static final class Entry {
        float x, y, z;
        SFVector3 result;
        long at;
    }

    /** kpe -> the spot of its current spawn (weak: a logged-out character's kpe goes away) */
    static final Map<Object, Entry> SPAWNS = new WeakHashMap<Object, Entry>();

    static boolean usable(SFVector3 p) {
        return p != null && !(p.x == 0f && p.y == 0f && p.z == 0f) && dfhost.services.SafeArrival.available();
    }

    public static SFVector3 bind(SFVector3 p, int selfSpace, String why) {
        if (!usable(p)) return p;
        return answer(dfhost.services.SafeArrival.find(p.x, p.y, p.z, BIND_MIN, BIND_MAX, false, true, selfSpace), p, why);
    }

    public static SFVector3 teleport(SFVector3 p, int selfSpace, String why) {
        if (!usable(p)) return p;
        return answer(dfhost.services.SafeArrival.find(p.x, p.y, p.z, 0f, TELEPORT_MAX, true, false, selfSpace), p, why);
    }

    static SFVector3 answer(dfhost.services.SafeArrival.Result r, SFVector3 p, String why) {
        decisions++;
        if (!r.found) {
            fallbacks++;
            if (fallbacks <= 50 || fallbacks % 20 == 0) {
                dkh.c(4, "DfSafeArrival", "[arrival] " + why + " at " + p + ": " + r.note + " - original spot kept (fallback " + fallbacks + ")");
            }
            return p;
        }
        if (decisions <= 300 || decisions % 100 == 0) {
            dkh.c(3, "DfSafeArrival", "[arrival] " + why + " at " + p + ": " + (r.moved ? "-> [" + r.x + "," + r.y + "," + r.z + "] " : "kept, ") + r.note);
        }
        return r.moved ? new SFVector3(r.x, r.y, r.z) : p;
    }

    /** kpe.cdV: base = the original answer, saved = it is the saved login position (kpe.fvT), else the bind spot. */
    public static SFVector3 spawn(Object kpe, SFVector3 base, boolean saved, int selfSpace) {
        if (!usable(base)) return base;
        long now = System.currentTimeMillis();
        synchronized (SPAWNS) {
            Entry e = SPAWNS.get(kpe);
            if (e != null && e.x == base.x && e.y == base.y && e.z == base.z && now - e.at < CACHE_MS) return e.result;
        }
        SFVector3 r = saved ? teleport(base, selfSpace, "login of " + selfSpace) : bind(base, selfSpace, "bindstone spawn of " + selfSpace);
        Entry e = new Entry();
        e.x = base.x;
        e.y = base.y;
        e.z = base.z;
        e.result = r;
        e.at = now;
        synchronized (SPAWNS) {
            SPAWNS.put(kpe, e);
        }
        return r;
    }

    /** kpe.hy: the spawn finished (or the character died): the next spawn chooses again. */
    public static void forget(Object kpe) {
        synchronized (SPAWNS) {
            SPAWNS.remove(kpe);
        }
    }

    public static String report() {
        return "safe arrival (game): decisions=" + decisions + " fallbacks=" + fallbacks + " | " + dfhost.services.SafeArrival.report();
    }
}
