/*
 * [bow draw enforcement 2026-10-24, Source/notes/combat_fluidity.md 10] SERVER only.
 *
 * A charging skill (the bow: SkillController_Charging, minimum charge 1.0) on the server goes CHARGING -> PRE_ATTACK /
 * PERFORMING when the CLIENT's state-change message (4620 es, hR 4 / 5) arrives - loa.b(es) never checks the server's own
 * charge timer (only the stop-message path loa.a(aow) does). A modified client could therefore shoot without drawing.
 *
 * loa.b(Les;)V is patched (Source/tools/classpatch/PatchLoaBowDraw.java) to ask defer(loa, es) first: on the server, while
 * the skill is CHARGING and more than TOLERANCE_S of the server's draw is left, an es PRE_ATTACK / PERFORMING is held back
 * (queued) instead of applied; nu.doTick (also patched) calls tick(), which hands the held messages to loa.b in their order
 * as soon as the draw has (nearly) run out - so an early release still shoots, but only at full draw, exactly as the game's
 * own early-release rule (AWAITING_CHARGINGTIMER_TIMEOUT) does. A legit client releases at its full draw, which reaches the
 * server about one draw time after the server started it (both clocks start on the same press): within the tolerance it
 * passes untouched, never delayed. Held messages of a skill that went IDLE or started a new session are dropped.
 *   -Ddfhost.bowDraw=false        switches it off;   -Ddfhost.bowDraw.toleranceMs=N   (default 100)
 */
import java.util.ArrayList;
import spenefett.gamelogic.framework.object.skill.SFActiveSkill$SkillStates;

public final class DfBowDraw {
    static final boolean ON = !"false".equalsIgnoreCase(System.getProperty("dfhost.bowDraw", "true"));
    static final double TOLERANCE_S = ms(System.getProperty("dfhost.bowDraw.toleranceMs", "100")) / 1000.0;
    static final long MAX_HOLD_MS = 10000L;    // safety: a held message older than this is dropped
    static final int MAX_QUEUE = 256;

    private static final ArrayList held = new ArrayList();   // Held, in arrival order (GL thread only)
    private static boolean delivering;
    private static int logged;

    private static final class Held {
        final loa skill;
        final es msg;
        final long since = System.currentTimeMillis();

        Held(loa l, es e) {
            this.skill = l;
            this.msg = e;
        }
    }

    private DfBowDraw() {
    }

    private static double ms(String s) {
        try {
            return Math.max(0.0, Double.parseDouble(s.trim()));
        } catch (Throwable e) {
            return 100.0;
        }
    }

    /** seconds of the server's draw still left until the skill's minimum charge (0 when no draw is running) */
    static double remaining(loa l) {
        try {
            nu n = l.HM.bWR();
            if (n == null || n.kK() <= 0.0) return 0.0;
            float need = l.cnU() instanceof jvp ? ((jvp) l.cnU()).jSM : 1.0f;   // the skill's minimum charge (all 163: 1.0)
            return Math.max(0.0, (need - n.kL()) * n.kK());
        } catch (Throwable e) {
            return 0.0;
        }
    }

    private static boolean queuedFor(loa l) {
        for (int i = 0; i < held.size(); i++) if (((Held) held.get(i)).skill == l) return true;
        return false;
    }

    /** pure rule: hold back an attack state change that arrives while charging with more than the tolerance left */
    static boolean early(boolean server, boolean charging, int state, double remainingS, double toleranceS) {
        if (!server || !charging) return false;
        if (state != SFActiveSkill$SkillStates.PRE_ATTACK.ordinal() && state != SFActiveSkill$SkillStates.PERFORMING.ordinal()) return false;
        return remainingS > toleranceS;
    }

    /** patched loa.b(es) entry: true = held back (loa.b returns at once) */
    public static boolean defer(loa l, es e) {
        if (!ON || delivering || l == null || e == null) return false;
        try {
            if (!l.cdE()) return false;
            boolean charging = l.cnO() == SFActiveSkill$SkillStates.CHARGING;
            boolean hold = queuedFor(l) && l.coc()           // keep the order behind an already held message
                    || early(true, charging, e.hR, remaining(l), TOLERANCE_S);
            if (!hold) return false;
            if (held.size() >= MAX_QUEUE) held.remove(0);
            held.add(new Held(l, e));
            if (logged < 200) {
                logged++;
                log("held " + l.getName() + " state " + e.hR + " session " + e.hQ + ": " + Math.round(remaining(l) * 1000.0)
                        + " ms of the draw left (tolerance " + Math.round(TOLERANCE_S * 1000.0) + " ms)");
            }
            return true;
        } catch (Throwable t) {
            log("defer failed: " + t);
            return false;
        }
    }

    /** patched nu.doTick entry: deliver held messages whose draw has run out */
    public static void tick() {
        if (held.isEmpty() || delivering) return;
        delivering = true;
        try {
            long now = System.currentTimeMillis();
            ArrayList waiting = new ArrayList();   // skills still drawing: their later messages wait too
            for (int i = 0; i < held.size(); ) {
                Held h = (Held) held.get(i);
                loa l = h.skill;
                if (waiting.contains(l)) { i++; continue; }
                boolean gone = !l.coc() || l.BO() != h.msg.hQ || now - h.since > MAX_HOLD_MS;
                if (gone) {
                    held.remove(i);
                    log("dropped held " + l.getName() + " state " + h.msg.hR + " (skill " + (l.coc() ? "session changed / too old" : "idle") + ")");
                    continue;
                }
                if (l.cnO() == SFActiveSkill$SkillStates.CHARGING && remaining(l) > TOLERANCE_S) {
                    waiting.add(l);
                    i++;
                    continue;
                }
                held.remove(i);
                if (logged < 400) {
                    logged++;
                    log("delivered " + l.getName() + " state " + h.msg.hR + " after " + (now - h.since) + " ms held (draw done)");
                }
                try {
                    l.b(h.msg);
                } catch (Throwable t) {
                    log("deliver failed: " + t);
                }
            }
        } finally {
            delivering = false;
        }
    }

    static void log(String s) {
        try {
            dfhost.HostBridge.hostLog("[bowdraw] " + s);
        } catch (Throwable e) {
        }
    }
}
