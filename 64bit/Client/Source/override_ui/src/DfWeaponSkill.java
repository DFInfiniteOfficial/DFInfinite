// override_ui (2026-11-01, the owner: "after I load in or teleport with my weapon drawn I can't swing until I switch weapons
// or sheathe and draw again").
//
// The left mouse button (12803 coa) swings the player's SELECTED skill: dll.a(coa) reads dll.aqL().aKG() (eyh, the
// SFSkillSelectionManager) and does nothing at all - no animation, no request to the server - while it is null. The selected
// skill of a drawn weapon is only ever set by dll.aqP(): drx.k (notifyWeaponUnsheathed) calls it, and aqP looks the weapon's
// DEFAULT_WEAPON_SKILL up in the client skill manager (kcf.jm, the skills related to the creature with 1028) and returns
// WITHOUT selecting anything (and without kui.d, the view managers' weapon) when that skill is not there yet, or when the
// player object is not initialized yet. A login, a zone / dungeon load and every teleport (recall, GM teleport, portal: the
// server's park / despawn / respawn) create a NEW player object, and its inventory reports the weapon that is still drawn
// (hxm.hE / the 0x1000 property update -> drx.k -> aqP) before that object has its skills, so aqP gives up; nothing calls it
// again when the skills arrive (drx.addRelation 1028 only adds them, dll.initialize never calls aqP). Sheathe + draw or a
// weapon switch runs drx.k -> aqP again with the skills present, which is why that "fixes" it. The weapon's skill
// extensions (imm.iXp = kcf.Gv, also computed in drx.k) are missing for the same reason.
//
// Fix: while a weapon is drawn and nothing is selected, run the game's own aqP again - once per new player object and again
// whenever the skill set grows (jhk.doTick), and right before every attack press (jhk, forced) - and refresh imm.iXp. aqP
// is the exact path a draw takes, so this is the state the player would have had if the draw had come after the skills.
public final class DfWeaponSkill {
    private static dll attemptedOwner;
    private static int attemptedSkills = -1;
    private static int logged;
    private static final int LOG_MAX = 20;

    private DfWeaponSkill() {
    }

    /** pure decision: re-derive the selected skill now */
    static boolean due(boolean initialized, boolean weaponDrawn, boolean hasSelected, boolean force, boolean sameOwner,
            int skills, int lastSkills) {
        if (!initialized || !weaponDrawn || hasSelected) return false;
        return force || !sameOwner || skills != lastSkills;
    }

    /** jhk: every tick (force = false) and before an attack press (force = true) */
    static void check(dll d, boolean force) {
        if (d == null) return;
        try {
            imm w = d.atA();
            boolean drawn = w != null && w.bGo();
            eyh sel = d.aqL();
            boolean has = sel == null || sel.aKG() != null;   // no selection manager: nothing to repair
            int skills = d.HM == null ? -1 : d.HM.bWP().size();
            if (!due(d.isInitialized(), drawn, has, force, d == attemptedOwner, skills, attemptedSkills)) return;
            attemptedOwner = d;
            attemptedSkills = skills;
            d.aqP();
            boolean ok = sel.aKG() != null;
            if (ok && d.HM != null) w.iXp = d.HM.Gv(w.fmA);   // the weapon's skill extensions, as drx.k computes them
            if (logged < LOG_MAX) {
                logged++;
                dkh.c(3, "DfWeaponSkill", "weapon in hand " + hsj.bvK().getName(w.fmA) + " had no selected skill ("
                        + (force ? "attack press" : "player object / skill set changed") + ", " + skills + " skills): "
                        + (ok ? "default skill " + sel.aKG().getName() + " selected" : "its default skill is not in the skill set yet"));
            }
        } catch (Throwable t) {
            if (logged < LOG_MAX) {
                logged++;
                dkh.c(4, "DfWeaponSkill", "check failed: " + t);
            }
        }
    }
}
