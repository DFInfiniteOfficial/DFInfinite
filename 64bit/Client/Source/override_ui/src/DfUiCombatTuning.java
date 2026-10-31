// override_ui [combat fluidity 2026-10-23, Source/notes/combat_fluidity.md]: the client's combat locks, in one place.
//   PAPERDOLL_LOCK_S - exn.aKk (client inventory manager cnt): no second equip / unequip (paperdoll) move within this
//                      much game time of the previous one, else "Paperdoll inventory operation is blocked" and the chat
//                      line "The Inventory operation has failed" (nothing is sent). Original 0.5 s. The server's lock
//                      (server_host DfCombatTuning, -Ddfhost.combat.paperdollLockMs, default 100 ms) must stay BELOW this
//                      value so a move this client lets through is never refused by the server because of jitter.
//   SPELL_LOCK_S     - how soon after the release of a spell the NEXT skill may start (was: 0.75 s, the whole attack time).
//                      "sf_Spell Timer Casting" (djw.al, the jar's class patched by Source/tools/classpatch/PatchDjwCastTime,
//                      re-made by build_ui.sh) stays the ORIGINAL 0.75 s on the client, so the fire animation, the moment
//                      the spell leaves (Synchronized_StateChange, 0.2 x 0.75 = 0.15 s for most spells) and the synchronized
//                      effects play exactly as in the original game (live 2026-10-24: a 0.30 s attack time made the hand
//                      animation run ~250-300 ms ahead of the spell). Only the session block of a spell that has already
//                      fired (POST_ATTACK) ends early: kcf.Gr (patched by Source/tools/classpatch/PatchKcfRelease) asks
//                      blocks(), which lets the next skill through once the spell has fired AND SPELL_LOCK_S have passed
//                      since its attack started. The server's attack time (DfCombatTuning, -Ddfhost.combat.spellCastMs,
//                      200 ms) stays BELOW it, so the server is idle again when the next start arrives. A spell is never
//                      released before it fired (a late fire point, e.g. 0.9 x 0.75 s, keeps the lock until then); the
//                      same spell cannot restart before its own attack time ends (it is not idle). Player skills only.
//   PAPERDOLL_GAP_NS - DfUiWeaponChain paces its own item uses (weapon -> shield of a pair, a slot pressed right after
//                      another equip) this far apart: the lock + 50 ms for frame-time rounding.
public final class DfUiCombatTuning {
    public static final double PAPERDOLL_LOCK_S = 0.15;
    public static final float SPELL_LOCK_S = 0.30f;        // a fired spell -> the next NON-spell skill
    public static final float SPELL_TO_SPELL_S = 0.45f;    // a fired spell -> the next SPELL (the owner 2026-10-24: spells only)
    public static final float RAY_TO_RAY_S = 0.75f;        // a fired RAY -> the next RAY (the owner 2026-10-24: no ray spam)
    /** "ray" spells (the owner 2026-10-24): instant, no channel, heavy damage. Ray -> ray waits RAY_TO_RAY_S; ray -> other spell
     *  and other -> ray use SPELL_TO_SPELL_S as every spell. */
    static final String[] RAYS = {"s_Impale", "s_Unholy Caress", "s_Frostbite", "s_Insect Swarm", "s_Lightning Bolt", "s_Dragonbreath"};
    static final long PAPERDOLL_GAP_NS = (long) (PAPERDOLL_LOCK_S * 1000.0) * 1000000L + 50L * 1000000L;
    static final float ATTACK_S = 0.75f;   // the original "sf_Spell Timer Casting"
    private static final java.util.Map<Integer, Long> attackStartNs = new java.util.HashMap<Integer, Long>();

    /** djw.al (patched): "sf_Spell Timer Casting" for this skill - the original 0.75 s; for a player's spell the start of
     *  its attack (al is evaluated when the attack timer is created, loa.pf) is noted for blocks(). */
    public static float spellCastSeconds(kor k) {
        try {
            if (k != null && k.aty() != null) {
                Object owner = k.aty().bWI();
                if (owner instanceof dll || owner instanceof beo) attackStartNs.put(Integer.valueOf(k.gQ()), Long.valueOf(System.nanoTime()));
            }
        } catch (Throwable t) {
            // nothing noted: the spell keeps the full lock
        }
        return ATTACK_S;
    }

    /** kcf.Gr (patched): does session blocking item h block skill n? As the game (h.a), except a spell of this player that
     *  has fired (POST_ATTACK) and started its attack at least SPELL_LOCK_S ago no longer blocks other skills. */
    public static boolean blocks(hcm h, int n, kcf k) {
        if (jumpFree(h, n)) return false;
        if (!h.a(n, k)) return false;
        try {
            if (h.SkillType == n) return true;
            Long t = attackStartNs.get(Integer.valueOf(h.SkillType));
            if (t == null) return true;
            loa s = k.Go(h.SkillType);
            if (s == null || s.cnO() != spenefett.gamelogic.framework.object.skill.SFActiveSkill$SkillStates.POST_ATTACK) return true;
            long since = System.nanoTime() - t.longValue();
            boolean ok = isRay(h.SkillType) && isRay(n) ? releasedRay(since) : isSpell(n) ? releasedSpell(since) : released(since);
            return !ok;
        } catch (Throwable e) {
            return true;
        }
    }

    /** [jump while casting 2026-10-24, combat_fluidity.md 11] s_Jump is not blocked by a spell / archery skill's "all skills
     *  except movement" session block - as if the player had the game's Allow_Jumping skill extension (hcm.b). Same rule on
     *  the server (DfCombatTuning.blocks). The jump starts only its own skill: no timer of the cast / draw changes. */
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

    private static int spellsRoot = 0;

    /** is skill type n under "s_Spells" in the skill tree? */
    static boolean isSpell(int n) {
        try {
            dux tree = hsj.bvK();
            if (spellsRoot == 0) spellsRoot = tree.getType("s_Spells");
            return spellsRoot > 0 && tree.isDescendant(n, spellsRoot);
        } catch (Throwable t) {
            return true;   // unknown: the longer spell lock
        }
    }

    private static java.util.Set<Integer> rayTypes;

    /** is skill type n one of RAYS? */
    static boolean isRay(int n) {
        try {
            if (rayTypes == null) {
                java.util.Set<Integer> r = new java.util.HashSet<Integer>();
                dux tree = hsj.bvK();
                for (String name : RAYS) {
                    int t = tree.getType(name);
                    if (t > 0) r.add(Integer.valueOf(t));
                }
                rayTypes = r;
            }
            return rayTypes.contains(Integer.valueOf(n));
        } catch (Throwable t) {
            return false;
        }
    }

    /** pure: has the ray-to-ray lock run out, ns after the previous ray's attack started? */
    static boolean releasedRay(long sinceAttackNs) {
        return sinceAttackNs >= (long) (RAY_TO_RAY_S * 1000.0f) * 1000000L;
    }

    /** pure: has the spell-to-spell lock run out, ns after the previous spell's attack started? */
    static boolean releasedSpell(long sinceAttackNs) {
        return sinceAttackNs >= (long) (SPELL_TO_SPELL_S * 1000.0f) * 1000000L;
    }

    /** pure: has the lock of a fired spell run out, ns after its attack started? */
    static boolean released(long sinceAttackNs) {
        return sinceAttackNs >= (long) (SPELL_LOCK_S * 1000.0f) * 1000000L;
    }

    private DfUiCombatTuning() {
    }
}
