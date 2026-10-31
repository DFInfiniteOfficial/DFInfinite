/*
 * [revive fix 2026-10-23, notes/revive_fix.md] Helpers of the server-side ewt override (SFReviveCreatureFO).
 *   -Ddfhost.revive.deadlineSeconds   an open revive (name lookup / confirmation dialog) ends after this (default 30)
 *   -Ddfhost.revive.defaultSkill      skill level when the reviver's own cannot be read (default 50 -> 30 % health)
 * GameLogic only; default package because the game classes it touches (ayz, beo, arc) are in the default package.
 */
import java.util.HashMap;
import java.util.Map;
import spenefett.util.SFGUID;

public final class DfRevive {
    private DfRevive() {
    }

    private static final Map<String, Object> PENDING = new HashMap<String, Object>();

    public static double deadlineSeconds() {
        try {
            double d = Double.parseDouble(System.getProperty("dfhost.revive.deadlineSeconds", "30"));
            return d >= 5.0 ? d : 5.0;
        } catch (Exception e) {
            return 30.0;
        }
    }

    /** -Ddfhost.revive.defaultSkill (50): level used when the reviver's own level cannot be read; revived health = 10 % + level x 0.4 %. */
    public static float defaultSkill() {
        try { return Float.parseFloat(System.getProperty("dfhost.revive.defaultSkill", "50")); } catch (Exception e) { return 50f; }
    }

    private static String key(SFGUID g) {
        return g.getNodeID() + "," + g.getObjectSpaceGUID() + "," + g.getObjectGUID();
    }

    /** true = this function object may revive the target now; false = another revive of it is still open. */
    public static synchronized boolean claim(SFGUID target, Object fo) {
        String k = key(target);
        Object cur = PENDING.get(k);
        if (cur != null && cur != fo) return false;
        PENDING.put(k, fo);
        return true;
    }

    public static synchronized void release(SFGUID target, Object fo) {
        String k = key(target);
        if (PENDING.get(k) == fo) PENDING.remove(k);
    }

    public static synchronized int pendingCount() {
        return PENDING.size();
    }

    /**
     * Skill level for the revive (0..100; beo.KH: revived health = 10 % + level / 100 * 40 %): jfa.SkillLevel when the request
     * carries one (SFReviveSkill, /action_revive), else the reviver's s_Revive level (the request's IW, else its source), at
     * least 1 so an untrained reviver still revives (with 10 % health).
     */
    public static float skillLevel(epa fo, ayz r) {
        float lvl = 0f;
        if (r instanceof jfa) lvl = ((jfa) r).SkillLevel;
        if (lvl <= 0f) {
            try {
                SFGUID who = r.IW != null ? r.IW : r.SourceObjectGUID;
                Object o = who == null ? null : fo.MessageDelegator.br(who);
                if (o instanceof beo) {
                    kcf k = ((beo) o).aty();
                    lvl = k.Gx(arc.aSV);
                    float sub = 0f;
                    if (lvl <= 0f) {   // the container skill s_Revive may only hold its level on the performing sub-skill
                        int t = hsj.bvK().getType("s_Revive_1");
                        if (t > 0) sub = k.Gx(t);
                        lvl = sub;
                    }
                    dkh.c(3, "DfRevive", "reviver " + who + " s_Revive level " + k.Gx(arc.aSV) + ", s_Revive_1 level " + sub);
                }
            } catch (Throwable t) {
                dkh.c(3, "DfRevive", "skill level lookup failed: " + t);
            }
        }
        if (lvl <= 0f) {
            // the function object runs in the TARGET's object space (bgm forwards the request there), where the reviver's
            // player object is usually not reachable (br() = null), and the plain ayz carries no level: use the default
            lvl = defaultSkill();
            dkh.c(3, "DfRevive", "reviver's s_Revive level not readable here - using dfhost.revive.defaultSkill " + lvl);
        }
        if (lvl < 1f) lvl = 1f;
        if (lvl > 100f) lvl = 100f;
        return lvl;
    }
}
