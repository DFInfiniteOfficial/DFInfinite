/*
 * [drawn weapon after a respawn 2026-11-01, rev 2] The owner: "after I log in, zone / dungeon load or teleport with my weapon
 * drawn I can't swing until I sheathe and draw again or switch weapons."
 *
 * Evidence (live VPS gl300.log 2026-11-01 07:58-08:00 UTC): after each teleport every swing of the drawn weapon is
 *   (5) [SFSkillManager] startSkill() ServerSkill: Name='s_Swords' ... is disabled.
 * (s_Parry the same), while the client has the weapon drawn and sends the skill starts.
 *
 * Cause (rev 1, a589fc8, was wrong: it blamed the weapon info drx.eCn, which is already set at that point):
 * a weapon skill's server Enabled (loa.isEnabled -> refresh -> coh) needs, before anything about the weapon, the creature's
 * state machine WeaponMode (keb.bXK, mode type 7) to be "WeaponMode Combat" (2; spells: "WeaponMode Spell" 3). The server owns
 * that mode (biq.a(bool,int): modes 3 and 7 are server-side); it changes ONLY through the playerstatemanager.xml rule
 * "Event_Weapon_Unsheathed -> WeaponMode Combat", whose requirement is LifeMode Alive. The event is fired only by drx.k
 * (notifyWeaponUnsheathed), and drx.k does nothing once eCn is set. A teleport / zone load re-enters the world (LifeMode Alive ->
 * Limbo -> Alive, seen on the private 47000 stack) and comes back with WeaponMode Unarmed while eCn (and the drawn weapon) stay
 * set; a death respawn goes through lyl (Dead -> Alive: bga.pi, keb defaults = WeaponMode Unarmed). After that no unsheathe
 * event ever comes again while the weapon stays drawn, and coh answers "keb.bXK() != 2 -> false" =
 * "is disabled". A sheathe (drx.j resets eCn) + draw (drx.k fires the event, now Alive) fixes it - the owner's workaround.
 *
 * A relog is different: the server loads the character's weapon SHEATHED (gl300 "updateWeaponItemProperty() ... Sheathed=true",
 * layer item attached, unsheathed=false, no weapon info) - nothing is drawn on the server, so a refused swing is consistent there.
 * Rev 1's case (an unsheathed weapon without weapon info) was not seen in any test; it is only logged now (once per item).
 * Rev 1 also ran from DfRecall.pollCombat, whose chat-client map exists only on gld101 - it never ran on the GameLogic at all.
 *
 * Fix: GameLogic game thread (DfChatCommands.tick, mode 9), every 250 ms: each online body that is LifeMode Alive with weapon
 * info for a weapon skill (eCn.fmA under s_Weapon Skills) but WeaponMode not Combat (or a staff, s_Spells, without WeaponMode
 * Spell) gets the event drx.k would have fired (iH().a(EVENT_WEAPON_UNSHEATHED / EVENT_MAGIC_STAFF_UNSHEATHED)): the game's own
 * rule sets the mode, with its Handle_WeaponMode_Changed operation. -Ddfhost.drawnWeaponFix=false = log only (no repair);
 * -Ddfhost.drawnWeapon.trace=true also logs every change of a body's (LifeMode, WeaponMode, weapon info) tuple.
 */
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import spenefett.gamelogic.framework.object.objectstate.SFObjectStateConstants$EventTypes;
import spenefett.gamelogic.framework.object.paperdoll.SFPaperdollConstants$LayerTypes;

public final class DfDrawnWeapon {
    static final boolean ON = !"false".equalsIgnoreCase(System.getProperty("dfhost.drawnWeaponFix", "true"));
    static final boolean TRACE = "true".equalsIgnoreCase(System.getProperty("dfhost.drawnWeapon.trace", "false"));
    static final int COMBAT = 2, SPELL = 3;
    private static long next;
    private static int repaired, notified, failures;
    private static final Map<Integer, String> last = new HashMap<Integer, String>();
    private static final Set<Integer> reported = new HashSet<Integer>();
    private static final Map<Integer, Object> notifiedItem = new HashMap<Integer, Object>();   // one notification per drawn item

    private DfDrawnWeapon() {
    }

    /** pure decision: the WeaponMode the drawn weapon needs, or 0 when nothing is to be done */
    static int needed(boolean alive, int weaponSkillType, boolean melee, boolean staff, int weaponMode) {
        if (!alive || weaponSkillType <= 0) return 0;
        int want = melee ? COMBAT : staff ? SPELL : 0;
        return want != 0 && weaponMode != want ? want : 0;
    }

    /** GameLogic game thread, every tick (DfChatCommands.tick) */
    public static void tick() {
        long now = System.currentTimeMillis();
        if (now < next) return;
        next = now + 250;
        try {
            Set<Integer> here = new HashSet<Integer>();
            for (beo b : DfSkillExt.onlineBodies()) {
                Integer m = Integer.valueOf(b.getGUID().getObjectSpaceGUID());
                here.add(m);
                check(b, m);
            }
            last.keySet().retainAll(here);
            reported.retainAll(here);
            notifiedItem.keySet().retainAll(here);
        } catch (Throwable t) {
            if (++failures <= 10) dkh.c(4, "DfDrawnWeapon", "tick failed: " + t);
        }
    }

    static void check(beo b, Integer m) {
        try {
            if (!b.isInitialized() || b.iH() == null) return;
            keb s = b.iH().LI();
            imm w = b.atA();
            if (s == null || w == null) return;
            buk drawn = drawnItem(b);
            if (drawn == null || w.bGo()) notifiedItem.remove(m);
            if (drawn != null && !w.bGo() && s.isAlive() && hsj.bvJ().isDescendant(drawn.br(), lft.kZw) && !drawn.getGUID().equals(notifiedItem.get(m))) {
                // rev 1's theory (an unsheathed weapon without weapon info); never seen in the 2026-11-01 tests, logged once per item
                notifiedItem.put(m, drawn.getGUID());
                notified++;
                dkh.c(3, "DfDrawnWeapon", who(b) + ": weapon " + drawn.getResourceName() + " " + drawn.getGUID() + " unsheathed without weapon info (life="
                        + s.bBF() + " weaponMode=" + s.bXK() + ") - not repaired");
            }
            int fmA = w.fmA;
            boolean melee = fmA > 0 && hsj.bvK().isDescendant(fmA, arc.aRZ), staff = fmA > 0 && hsj.bvK().isDescendant(fmA, arc.aSL);
            String tuple = "life=" + s.bBF() + " weaponMode=" + s.bXK() + " weaponSkill=" + fmA + " weapon=" + w.ahJ + " item=" + w.Mb
                    + " drawn=" + (drawn == null ? "-" : drawn.getGUID().toString()) + (TRACE ? " layer=" + layerInfo(b) : "");
            if (TRACE && !tuple.equals(last.get(m))) dkh.c(3, "DfDrawnWeapon", "trace " + who(b) + ": " + tuple + (last.containsKey(m) ? " (was " + last.get(m) + ")" : ""));
            last.put(m, tuple);
            int want = needed(s.isAlive(), fmA, melee, staff, s.bXK());
            if (want == 0) {
                reported.remove(m);
                return;
            }
            if (!ON) {
                if (reported.add(m)) dkh.c(3, "DfDrawnWeapon", who(b) + ": weapon drawn but WeaponMode " + s.bXK() + " (needs " + want
                        + ") -> every weapon skill is disabled on the server; " + tuple + " (repair off: -Ddfhost.drawnWeaponFix=false)");
                return;
            }
            b.iH().a(want == COMBAT ? SFObjectStateConstants$EventTypes.EVENT_WEAPON_UNSHEATHED : SFObjectStateConstants$EventTypes.EVENT_MAGIC_STAFF_UNSHEATHED);
            repaired++;
            dkh.c(3, "DfDrawnWeapon", who(b) + ": weapon drawn but WeaponMode was " + tuple.substring(tuple.indexOf("weaponMode=") + 11, tuple.indexOf(' ', tuple.indexOf("weaponMode=")))
                    + " (needs " + want + "); unsheathe event fired again -> WeaponMode " + s.bXK() + (s.bXK() == want ? " OK" : " STILL WRONG") + "; " + tuple
                    + " (repairs " + repaired + ")");
        } catch (Throwable t) {
            if (++failures <= 10) dkh.c(4, "DfDrawnWeapon", "check failed: " + t);
        }
    }

    /** the weapon-layer item when it is attached and unsheathed (the server inventory's own flags), else null */
    static buk drawnItem(beo b) {
        exn mgr = b.eR();
        if (mgr == null || !(mgr.rK() instanceof jua)) return null;
        jua inv = (jua) mgr.rK();
        if (!inv.isInitialized()) return null;
        buk item = inv.c(SFPaperdollConstants$LayerTypes.LAYER_WEAPON);
        return item != null && item.Xa() && item.Xc() ? item : null;
    }

    static String layerInfo(beo b) {
        try {
            exn mgr = b.eR();
            if (mgr == null || !(mgr.rK() instanceof jua)) return "no-inventory";
            jua inv = (jua) mgr.rK();
            buk item = inv.c(SFPaperdollConstants$LayerTypes.LAYER_WEAPON);
            return item == null ? "empty" : item.getResourceName() + " " + item.getGUID() + " attached=" + item.Xa() + " stored=" + item.Xb() + " unsheathed=" + item.Xc();
        } catch (Throwable t) {
            return "? " + t;
        }
    }

    static String who(beo b) {
        try {
            jis p = b.Kw();
            return "player " + (p == null ? String.valueOf(b.getGUID()) : p.kQ() + " " + b.getGUID());
        } catch (Throwable t) {
            return "player " + b.getGUID();
        }
    }

    public static String report() {
        return "drawnweapon: " + (ON ? "on" : "log only") + ", weapon mode repairs " + repaired + ", unsheathed without weapon info (logged) " + notified + ", failures " + failures;
    }
}
