/*
 * [arena rev 5 2026-10-24, owner] Who may hurt whom on the arena server. GameLogic only (default package: game classes).
 *
 *   * during a match only its participants affect each other (and its monsters): a hit from anyone else on a participant,
 *     and a participant's hit on anyone else, is undone;
 *   * monsters of the running match (Champion Spawn, "Random monsters") only hurt participants;
 *   * the platforms and the lobby (their bounds + platform.margin) are SAFE ZONES: no player-vs-player hit counts there,
 *     whatever the match state.
 * How: the game keeps, per player body, the last damage event (beo.cmF -> knq.bjm() = kcj, IW = the attacker; the same record
 * the takedown credit uses). Four times a second every online player's health is compared with the last check; a drop that
 * comes with a NEW damage event whose attacker is not allowed is given back (health restored; a knockdown it caused is revived).
 * Self-inflicted / environment damage (no attacker, or the player himself) is never touched. Buffs / debuffs cast by an
 * outsider are not undone (the game records no source for them); outsiders cannot reach the ring (the platform rule), and
 * area effects from the ring do not reach the platforms' height. Switches: guard.enabled, guard.matchOnly, guard.safeZones,
 * guard.mobs (all default true).
 */
import java.util.HashMap;
import java.util.Map;
import spenefett.util.SFGUID;
import spenefett.util.SFVector3;

final class DfArenaGuard {
    private DfArenaGuard() {
    }

    static final class Seen {
        float health;
        Object event;
        long noticeAt;
    }

    static final Map<Integer, Seen> seen = new HashMap<Integer, Seen>();
    static int undone = 0, revived = 0;

    static boolean on(String key) {
        return !"false".equalsIgnoreCase(DfArena.s(key, "true"));
    }

    static boolean inSafeZone(SFVector3 p) {
        return p != null && (DfArena.lobby.contains(p, DfArena.margin) || DfArena.red.contains(p, DfArena.margin) || DfArena.blue.contains(p, DfArena.margin));
    }

    static boolean matchRuns() {
        return DfArena.state == DfArena.COUNTDOWN || DfArena.state == DfArena.FIGHT || DfArena.state == DfArena.END;
    }

    /** null = allowed, else the notice for the attacker */
    static String disallowed(DfArena.Entry victim, DfArena.Entry attacker, boolean attackerIsMob, SFVector3 vp, SFVector3 ap) {
        if (attackerIsMob) {
            if (on("guard.mobs") && matchRuns() && !victim.participant) return "-";   // a match monster hit an outsider
            return null;
        }
        if (attacker == null || attacker == victim) return null;
        if (on("guard.safeZones") && (inSafeZone(vp) || inSafeZone(ap))) return "Safe zone - no fighting here.";
        if (on("guard.matchOnly") && matchRuns() && (victim.participant != attacker.participant))
            return attacker.participant ? "Only the players of the match can be affected." : "You can't affect the match from outside.";
        return null;
    }

    static void tick(long now) {
        if (!on("guard.enabled")) return;
        for (DfArena.Entry e : DfArena.players.values()) {
            if (!DfArena.online(e) || !e.placed) continue;
            try {
                efr h = e.body.aup().jt(352);
                if (h == null) continue;
                float cur = h.OX();
                Object raw = DfArena.lastEvent(e);
                kcj kv = raw instanceof kcj ? (kcj) raw : null;
                // the game may reuse one event object: an event is "new" when its fingerprint (object, time, attacker, cause) changed
                Object ev = kv == null ? null : System.identityHashCode(kv) + "|" + kv.kjk + "|" + kv.IW + "|" + kv.NG + "|" + kv.Type;
                Seen s = seen.get(e.m);
                if (s == null) {
                    s = new Seen();
                    seen.put(e.m, s);
                    s.health = cur;
                    s.event = ev;
                    continue;
                }
                float before = s.health;
                boolean newEvent = ev != null && !ev.equals(s.event);
                s.event = ev;
                s.health = cur;
                if (!newEvent || cur >= before - 0.01f) continue;
                if (kv == null || kv.IW == null) continue;
                SFGUID ag = kv.IW;
                DfArena.Entry attacker = DfArena.players.get(ag.getObjectSpaceGUID());
                boolean mob = attacker == null && DfArenaPve.mobs.containsKey(ag);
                if (attacker == null && !mob) continue;      // the world, a monster of no match: the game's rules
                SFVector3 vp = DfArena.pos(e), ap = attacker == null ? null : DfArena.pos(attacker);
                String why = disallowed(e, attacker, mob, vp, ap);
                if (why == null) continue;
                // undo: the health back, a knockdown it caused revived
                if (DfArena.lifeMode(e) == 2) {
                    DfArena.revive(e);
                    revived++;
                }
                h.cL(Math.min(before, h instanceof cbw ? ((cbw) h).abn() : before));
                s.health = before;
                undone++;
                if (attacker != null && now >= noticeAt(attacker)) {
                    DfArena.say(attacker, why);
                    seenOf(attacker).noticeAt = now + 4000;
                }
                DfArena.log("guard: hit on " + e.name + " by " + (attacker != null ? attacker.name : "a match monster") + " undone (" + Math.round(before - cur)
                        + " health" + (why.equals("-") ? "" : ", " + why) + ")");
            } catch (Throwable t) {
                DfArena.fail("guard", e, t);
            }
        }
    }

    static Seen seenOf(DfArena.Entry e) {
        Seen s = seen.get(e.m);
        if (s == null) {
            s = new Seen();
            seen.put(e.m, s);
        }
        return s;
    }

    static long noticeAt(DfArena.Entry e) {
        return seenOf(e).noticeAt;
    }

    static void forget(int m) {
        seen.remove(m);
    }

    static String report() {
        return "guard: undone=" + undone + " revived=" + revived;
    }
}
