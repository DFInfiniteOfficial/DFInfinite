/*
 * [combat fluidity 2026-10-23, Source/notes/combat_fluidity.md] SERVER-SIDE switches for the hidden combat locks, read once
 * at class load from -D properties (the defaults are the new values; the original game's values are given in brackets):
 *
 *   -Ddfhost.combat.spellFizzle=false      [true]  the spell success roll (drk.atv = "sf_Spell Skill Check", 0.98 minus an
 *                                                  armour-encumbrance penalty, at most 0.99). false = a spell never fizzles;
 *                                                  every hard requirement (mana / stamina / health cost, reagents, target,
 *                                                  weapon mode, silence / blocking effects, cooldowns) is checked as before.
 *                                                  GM "/skill_always_fail" (lji.KZ) still wins (it is decided before the roll).
 *   -Ddfhost.combat.paperdollLockMs=100    [500]   exn.aKk: no second paperdoll (equip / unequip) move within this time of the
 *                                                  previous one. The client's own lock (override_ui DfUiCombatTuning, 150 ms)
 *                                                  stays ABOVE this so a request the client lets through is never refused
 *                                                  here because of network jitter (margin = client - server = 50 ms).
 *   -Ddfhost.combat.spellCastMs=200       [750]   "sf_Spell Timer Casting" (djw.al, patched by Source/tools/classpatch/
 *                                                  PatchDjwCastTime): a player's spell attack time, release -> end of the cast.
 *                                                  The spell fires at a fraction of it (0.2 for most spells) and no other
 *                                                  skill can start before it ends: the ~0.6 s "global cooldown" after every
 *                                                  spell. The client's lock (DfUiCombatTuning.SPELL_LOCK_S, 300 ms) stays ABOVE this
 *                                                  so the client never starts a spell the server still counts as busy.
 *                                                  Monsters (any owner that is not a player, beo) keep 0.75 s, and so do the
 *                                                  3 spells the server performs on its own timer (no SFEnterStatePostAttack).
 *                                                  [2026-10-24] The CLIENT now keeps the original 0.75 s attack time (animation
 *                                                  and fire point as the original) and only ends the lock early (0.30 s).
 *   -Ddfhost.combat.refusalNotice=true    [off]   kcf.d (patched by Source/tools/classpatch/PatchKcfRefusal): a skill start the
 *                                                  server refuses (cooldown, still blocked by another skill, not idle) was
 *                                                  answered with a bare 4628 ikw - the client cancels the charge and the player
 *                                                  sees nothing. Now the player also gets the game's own chat notice
 *                                                  NOTIFICATION_SKILL_NOT_STARTED ("Skill X could not be started."), at most
 *                                                  one per skill per 1.5 s. Monsters never.
 *   -Ddfhost.combat.log=true               [off]   one GL log line per spell skill check (TEST: chance, roll result).
 *   -Ddfhost.combat.jumpWhileCasting=true [off]   kcf.Gr (patched by Source/tools/classpatch/PatchKcfRefusal): a running spell or
 *                                                  bow (s_Spells / s_Archery Skills) no longer blocks s_Jump - as if every
 *                                                  player had the game's own "Allow_Jumping" skill extension (hcm.b). The jump
 *                                                  touches no timer of the cast / draw (combat_fluidity.md section 11).
 */
public final class DfCombatTuning {
    public static final boolean SPELL_FIZZLE = Boolean.parseBoolean(System.getProperty("dfhost.combat.spellFizzle", "false"));
    public static final double PAPERDOLL_LOCK_S = clampMs("dfhost.combat.paperdollLockMs", 100, 0, 500) / 1000.0;
    public static final float SPELL_CAST_S = clampMs("dfhost.combat.spellCastMs", 200, 50, 750) / 1000f;
    public static final boolean REFUSAL_NOTICE = Boolean.parseBoolean(System.getProperty("dfhost.combat.refusalNotice", "true"));
    public static final boolean LOG = Boolean.getBoolean("dfhost.combat.log");
    private static final java.util.Map<String, Long> lastNotice = new java.util.HashMap<String, Long>();
    private static int refusals;
    private static int checks;

    private DfCombatTuning() {
    }

    private static int clampMs(String key, int def, int lo, int hi) {
        int v = def;
        try {
            v = Integer.parseInt(System.getProperty(key, String.valueOf(def)).trim());
        } catch (NumberFormatException e) {
            v = def;
        }
        return Math.max(lo, Math.min(hi, v));
    }

    /** drk.atv: the result of the spell success roll the game would make with this chance. */
    public static boolean spellCheck(String skill, float chance, boolean rolled) {
        boolean result = SPELL_FIZZLE ? rolled : true;
        if (LOG) {
            log("spell check #" + (++checks) + " " + skill + " chance=" + chance + " roll=" + (rolled ? "pass" : "FIZZLE")
                    + " -> " + (result ? "cast" : "fizzled") + (SPELL_FIZZLE ? "" : " (fizzle off)"));
        }
        return result;
    }

    /** djw.al (patched): "sf_Spell Timer Casting" for this skill. Players: SPELL_CAST_S; everything else the original 0.75 s. */
    public static float spellCastSeconds(kor k) {
        try {
            if (k != null && k.aty() != null && k.aty().bWI() instanceof beo) {
                // [2026-10-24] a spell WITHOUT SFEnterStatePostAttack (Earthquake, Healing Chant, Soothing Chant) is performed
                // by the server when this timer runs out, not on the client's fire message: keep 0.75 s so it goes off with
                // the client's (original-speed) animation
                if (k instanceof loa) {
                    hda h = ((loa) k).k(spenefett.gamelogic.framework.object.skill.SFSkillConstants$SkillPartTypes.SKILLPART_ATTACK);
                    if (h instanceof bdk && !((bdk) h).JG()) return 0.75f;
                }
                return SPELL_CAST_S;
            }
        } catch (Throwable t) {
            // fall through: the original value
        }
        return 0.75f;
    }

    public static final boolean JUMP_WHILE_CASTING = Boolean.parseBoolean(System.getProperty("dfhost.combat.jumpWhileCasting", "true"));

    /** kcf.Gr (patched): does session blocking item h block skill n? Exactly hcm.a, except that s_Jump is not blocked by a
     *  spell / archery skill's "all skills except movement" block (hcm.a lets the jump through there only with the
     *  Allow_Jumping extension). Nothing else changes: the spell / draw keeps its own session, timers and states. */
    public static boolean blocks(hcm h, int n, kcf k) {
        if (JUMP_WHILE_CASTING && jumpFree(h, n)) return false;
        return h.a(n, k);
    }

    static boolean jumpFree(hcm h, int n) {
        try {
            if (n <= 0 || n != arc.aQQ) return false;
            spenefett.gamelogic.framework.object.skill.SFSkillConstants$BlockingTypes t = h.hTj;
            if (t != spenefett.gamelogic.framework.object.skill.SFSkillConstants$BlockingTypes.BLOCK_ALL_SKILLS_EXCEPT_MOVEMENT_SKILLS
                    && t != spenefett.gamelogic.framework.object.skill.SFSkillConstants$BlockingTypes.BLOCK_ALL_SKILLS_AND_ROTATION_EXCEPT_MOVEMENT_SKILLS) return false;
            return arc.fg(h.SkillType);
        } catch (Throwable e) {
            return false;
        }
    }

    /** kcf.d(cgs) (patched): the server refused a skill start; d.w(ikw) is the original send. */
    public static void skillRefused(exv d, spenefett.gamelogic.message.SFMessageBase ikw, kcf k, cgs c) {
        d.w(ikw);
        try {
            if (!REFUSAL_NOTICE || k == null || c == null || k.kiY == null || k.kiY.KL() || !(k.kiY instanceof beo)) return;
            loa skill = k.Go(c.SkillType);
            String name = skill != null ? skill.cdz() : "?";
            String key = String.valueOf(k.kiY.getGUID()) + "/" + c.SkillType;
            long now = System.currentTimeMillis();
            Long last = lastNotice.get(key);
            if (LOG) log("skill start refused #" + (++refusals) + " " + name + " hQ=" + c.hQ + (last != null && now - last < 1500 ? " (notice suppressed)" : ""));
            if (last != null && now - last < 1500) return;
            if (lastNotice.size() > 5000) lastNotice.clear();
            lastNotice.put(key, now);
            k.d(spenefett.gamelogic.framework.object.chat.SFChatConstants$ChatNotificationType.NOTIFICATION_SKILL_NOT_STARTED, new hbe[] {new lns(name)});
        } catch (Throwable t) {
            log("refusal notice failed: " + t);
        }
    }

    public static void log(String s) {
        dkh.c(3, "DfCombatTuning", s);
    }

    static {
        dkh.c(3, "DfCombatTuning", "combat tuning: spellFizzle=" + SPELL_FIZZLE + " paperdollLock=" + (int) Math.round(PAPERDOLL_LOCK_S * 1000) + " ms"
                + " spellCast=" + Math.round(SPELL_CAST_S * 1000) + " ms (players) refusalNotice=" + REFUSAL_NOTICE + " jumpWhileCasting=" + JUMP_WHILE_CASTING);
    }
}
