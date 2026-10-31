import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import spenefett.util.SFPersistence;

/**
 * Headless check of the action bar weapon pairs and Parry Hold / Toggle (Source/notes/actionbar_pairs_parry.md) against
 * the installed classes of Source/override_ui and the real jar:
 *   bash Source/tools/pair_parry_check.sh
 * 1. DfUiBarParry: hold / toggle decisions, the game ending parry, death, refused raise, untracked fallback, mode switch,
 *    the bar slot queue order;
 * 2. DfUiWeaponChain.pairPlan and fic.pairPlan / pairPart;
 * 3. fic pair model on fabricated item classes: make, append / mode / move refused, swap a half, split, swap slots;
 * 4. persistence round trip through a map-backed SFPersistence (the same calls the game's file store makes): an old plain
 *    slot and an old cycle list read back unchanged, a pair round-trips as HANDER_SHIELD, a damaged pair keeps its items,
 *    plain slots write no new keys;
 * 5. DfUiBarPrefs: Parry defaults to Hold, reset goes back to Hold;
 * 6. DfUiSlotCycle: a cycle slot shows the spell its click / next press casts.
 * Exit code 1 on any failure.
 */
public class PairParryCheck {
    /** Workspace root: -Ddfi.root=<dir>, else the first folder at or above the working folder that holds dfi_layout.tsv. */
    static String workspaceRoot() {
        String p = System.getProperty("dfi.root");
        if (p != null && p.length() > 0) return p.replace('\\', '/');
        for (java.io.File d = new java.io.File("").getAbsoluteFile(); d != null; d = d.getParentFile())
            if (new java.io.File(d, "dfi_layout.tsv").isFile()) return d.getPath().replace('\\', '/');
        throw new IllegalStateException("workspace root not found (no dfi_layout.tsv at or above " + new java.io.File("").getAbsolutePath()
            + "): run inside the workspace or pass -Ddfi.root=<dir>");
    }
    static int failures;

    static void ok(String s) { System.out.println("  ok   " + s); }
    static void fail(String s) { failures++; System.out.println("  FAIL " + s); }
    static void check(boolean c, String s) { if (c) ok(s); else fail(s); }

    /** a tree of values, written then read like the game's XML store */
    static final class MapStore extends SFPersistence {
        final Map<String, Object> values = new HashMap<String, Object>();
        final Map<String, MapStore> scopes = new HashMap<String, MapStore>();
        boolean reading;

        public Object onPersistObject(String name, Object v, Class c) {
            if (!reading) { values.put(name, v); return v; }
            return values.containsKey(name) ? values.get(name) : v;
        }

        public SFPersistence onNewScope(String name) {
            MapStore s = scopes.get(name);
            if (s == null) { s = new MapStore(); scopes.put(name, s); }
            s.reading = reading;
            return s;
        }

        public boolean onIsReading() { return reading; }

        void setReading(boolean r) { reading = r; for (MapStore s : scopes.values()) s.setReading(r); }

        int keys() { int n = values.size(); for (MapStore s : scopes.values()) n += s.keys(); return n; }
    }

    public static void main(String[] a) throws Exception {
        System.out.println("1. Parry Hold / Toggle (DfUiBarParry)");
        final int N = DfUiBarParry.NONE, ST = DfUiBarParry.START, SP = DfUiBarParry.STOP;
        DfUiBarParry.reset();
        check(DfUiBarParry.press(false, 0) == ST && DfUiBarParry.release(false) == SP && !DfUiBarParry.isUp(), "Hold: press starts, release stops (the game's own behaviour)");
        check(DfUiBarParry.press(true, 1) == ST && DfUiBarParry.release(true) == N && DfUiBarParry.isUp()
                && DfUiBarParry.press(true, 2) == SP && DfUiBarParry.release(true) == N && !DfUiBarParry.isUp(), "Toggle: tap starts, tap stops, releases send nothing");
        // the game ends parry (stamina out / attack / sheathe): the client saw it active, then not
        DfUiBarParry.press(true, 10);
        int t1 = DfUiBarParry.tick(true, 10.1, true, true, false);   // not yet active (lag)
        int t2 = DfUiBarParry.tick(true, 10.2, true, true, true);    // active
        int t3 = DfUiBarParry.tick(true, 15.0, true, true, true);
        int t4 = DfUiBarParry.tick(true, 15.1, true, true, false);   // ended by the game
        check(t1 == N && t2 == N && t3 == N && t4 == N && !DfUiBarParry.isUp() && DfUiBarParry.press(true, 16) == ST,
                "Toggle: the game ended parry -> dropped without a message; the next tap RAISES it (no desync)");
        check(DfUiBarParry.tick(true, 16.5, false, true, false) == SP && !DfUiBarParry.isUp() && DfUiBarParry.press(true, 20) == ST,
                "Toggle: death -> stop sent, dropped; the next tap raises");
        check(DfUiBarParry.tick(true, 20.2, true, false, true) == SP && !DfUiBarParry.isUp(), "Toggle: knocked down / resting / respawning -> stop sent, dropped");
        DfUiBarParry.press(true, 30);                                // tracking is proven (seen active above)
        DfUiBarParry.tick(true, 30.5, true, true, false);
        check(DfUiBarParry.isUp() && DfUiBarParry.tick(true, 31.2, true, true, false) == N && !DfUiBarParry.isUp(),
                "Toggle: a raise the game refused (never active within " + DfUiBarParry.CONFIRM_S + " s) is dropped; the next tap raises");
        DfUiBarParry.press(true, 40);
        check(DfUiBarParry.tick(false, 40.1, true, true, true) == SP && !DfUiBarParry.isUp(), "switching to Hold while raised sends the stop");
        DfUiBarParry.reset();
        DfUiBarParry.resetTracking();
        DfUiBarParry.press(true, 50);
        DfUiBarParry.tick(true, 55, true, true, false);
        check(DfUiBarParry.isUp() && DfUiBarParry.press(true, 56) == SP, "untracked (client never reports the skill): plain flip, never auto-dropped");
        DfUiBarParry.reset();
        DfUiBarParry.queuePress(); DfUiBarParry.queueRelease(); DfUiBarParry.queuePress(); DfUiBarParry.queueRelease();
        int q1 = DfUiBarParry.takeQueued(), q2 = DfUiBarParry.takeQueued(), q3 = DfUiBarParry.takeQueued(), q4 = DfUiBarParry.takeQueued(), q5 = DfUiBarParry.takeQueued();
        check(q1 == 1 && q2 == 2 && q3 == 1 && q4 == 2 && q5 == 0, "bar parry slot: presses / releases reach jhk in order (two clicks = up, down)");
        DfUiBarParry.reset();

        System.out.println("2. weapon pair plans");
        int[][] pc = {{0, 0, 0, 1, 2}, {0, 1, 1, 1, 2}, {1, 0, 0, 1, 3}, {1, 1, 0, 1, 3}, {1, 0, 1, 1, 1}, {1, 1, 1, 1, 0}, {1, 0, 1, 0, 0}};
        String[] pw = {"weapon not in hand -> weapon, off-hand, draw", "other weapon drawn -> weapon, off-hand, draw", "weapon sheathed, no shield -> off-hand, draw",
                "weapon drawn, no shield -> off-hand, draw", "both on, sheathed -> draw", "both on, drawn -> nothing (like a weapon slot)", "both on, draw off -> nothing"};
        int bad = 0;
        for (int i = 0; i < pc.length; i++) {
            int got = DfUiWeaponChain.pairPlan(pc[i][0] == 1, pc[i][1] == 1, pc[i][2] == 1, pc[i][3] == 1);
            if (got != pc[i][4]) { bad++; fail("pair plan " + pw[i] + ": got " + got); }
        }
        if (bad == 0) ok("pair press plan: " + pc.length + " cases (" + pw[0] + "; ...; " + pw[5] + ")");
        check(fic.pairPlan(fic.ROLE_MAIN, fic.ROLE_OFF) == 1 && fic.pairPlan(fic.ROLE_OFF, fic.ROLE_MAIN) == 2 && fic.pairPlan(fic.ROLE_WEAPON, fic.ROLE_OFF) == 0
                && fic.pairPlan(fic.ROLE_MAIN, fic.ROLE_MAIN) == 0 && fic.pairPlan(fic.ROLE_NONE, fic.ROLE_OFF) == 0 && fic.pairPlan(fic.ROLE_OFF, fic.ROLE_OFF) == 0,
                "drop rules: shield on one-hander / one-hander on shield = pair; two-hander + shield, weapon on weapon, shield on shield = replace");
        check(fic.pairPart(fic.ROLE_MAIN) == 0 && fic.pairPart(fic.ROLE_OFF) == 1 && fic.pairPart(fic.ROLE_WEAPON) == -1 && fic.pairPart(fic.ROLE_NONE) == -1,
                "drop on a pair: weapon swaps the weapon half, shield the off-hand half, anything else replaces the slot");

        System.out.println("3. fic pair model (fabricated item classes)");
        Constructor<?> aurK = Class.forName("aur").getDeclaredConstructor(int.class);
        aurK.setAccessible(true);
        Object sword = aurK.newInstance(500001), shield = aurK.newInstance(500002), axe = aurK.newInstance(500003), shield2 = aurK.newInstance(500004), potion = aurK.newInstance(500005);
        Field gcT = fic.class.getDeclaredField("gcT");
        gcT.setAccessible(true);
        fic f = new fic(null, 0, 0);
        gcT.set(f, sword);
        check(f.dfMakePair(null, (inm)sword, (inm)shield) && f.dfIsPair() && f.dfPairMain() == sword && f.dfPairOff() == shield && f.aOX() == sword && f.dfCount() == 2,
                "make pair: [sword, shield], the slot shows / uses the sword");
        check(!f.dfAppend((inm)potion) && !f.dfSetMode(fic.MODE_CYCLE) && !f.dfMove(0, 1) && f.dfIsPair(), "a pair refuses Ctrl+drop, mode changes (Alt+click, Reset this slot) and reordering");
        check(f.dfSetPairPart(null, 1, (inm)shield2) && f.dfPairOff() == shield2 && f.dfSetPairPart(null, 0, (inm)axe) && f.dfPairMain() == axe && f.aOX() == axe
                && !f.dfSetPairPart(null, 0, (inm)axe), "swap a half: new shield, new weapon; the same item again changes nothing");
        fic g = new fic(null, 1, 0);
        gcT.set(g, potion);
        f.a(g);
        check(g.dfIsPair() && g.dfPairMain() == axe && !f.dfIsPair() && f.aOX() == potion, "dragging a pair slot onto another slot carries the pair");
        check(g.dfRemove(0, null) && !g.dfIsPair() && !g.dfIsList() && g.aOX() == shield2 && g.dfMode() == fic.MODE_NORMAL, "split (x on the weapon): the shield stays as a plain slot");
        g.dfMakePair(null, (inm)axe, (inm)shield2);
        check(g.dfRemove(1, null) && g.aOX() == axe && !g.dfIsList(), "split (x on the off-hand): the weapon stays as a plain slot");
        g.dfMakePair(null, (inm)axe, (inm)shield2);
        g.aOV();
        check(!g.dfIsPair() && g.aOX() == null && g.dfCount() == 0, "clearing the slot (drag off) clears the pair");
        check(!g.dfMakePair(null, (inm)axe, (inm)axe) && !g.dfMakePair(null, null, (inm)shield), "a pair needs two different items");

        System.out.println("4. persistence (old bars load unchanged; pairs round-trip)");
        // old plain slot (written exactly like the jar: no new keys)
        fic plain = new fic(null, 0, 0);
        gcT.set(plain, sword);
        MapStore st = new MapStore();
        plain.persistentPersist(st);
        boolean noNew = !st.values.containsKey("Mode") && !st.values.containsKey("ItemCount");
        st.setReading(true);
        fic back = new fic(null, 0, 0);
        back.persistentPersist(st);
        check(noNew && back.aOX() != null && ((inm)back.aOX()).Type == 500001 && !back.dfIsList(), "a plain slot writes only the jar's keys and reads back as the same plain slot");
        // old cycle list (written by the 2026-10-22 client)
        fic cyc = new fic(null, 0, 0);
        gcT.set(cyc, sword);
        cyc.dfAppend((inm)axe);
        cyc.dfAppend((inm)potion);
        st = new MapStore();
        cyc.persistentPersist(st);
        st.setReading(true);
        back = new fic(null, 0, 0);
        back.persistentPersist(st);
        List bl = back.dfList();
        check("CYCLING".equals(st.values.get("Mode")) && back.dfMode() == fic.MODE_CYCLE && bl.size() == 3 && ((inm)bl.get(2)).Type == 500005 && !back.dfIsPair(),
                "an old cycle list reads back unchanged (CYCLING, 3 entries)");
        // pair
        fic pr = new fic(null, 0, 0);
        gcT.set(pr, sword);
        pr.dfMakePair(null, (inm)sword, (inm)shield);
        st = new MapStore();
        pr.persistentPersist(st);
        st.setReading(true);
        back = new fic(null, 0, 0);
        back.persistentPersist(st);
        check("HANDER_SHIELD".equals(st.values.get("Mode")) && Integer.valueOf(2).equals(st.values.get("ItemCount")) && back.dfIsPair()
                && ((inm)back.dfPairMain()).Type == 500001 && ((inm)back.dfPairOff()).Type == 500002 && ((inm)back.aOX()).Type == 500001,
                "a pair saves as Mode HANDER_SHIELD, ItemCount 2, ClassOfItem1/2 and reads back as the same pair");
        // damaged pair: HANDER_SHIELD with one item -> a plain slot holding it, nothing lost
        st.setReading(false);
        st.values.put("ItemCount", Integer.valueOf(1));
        st.setReading(true);
        back = new fic(null, 0, 0);
        back.persistentPersist(st);
        check(!back.dfIsPair() && back.aOX() != null && ((inm)back.aOX()).Type == 500001, "a damaged pair (1 item) loads as a plain slot with its weapon, not wiped");
        // unknown mode text from some future client: keeps the items as a list
        st = new MapStore();
        cyc.persistentPersist(st);
        st.values.put("Mode", "SOMETHING_NEW");
        st.setReading(true);
        back = new fic(null, 0, 0);
        back.persistentPersist(st);
        check(back.aOX() != null && back.dfCount() == 3, "an unknown Mode keeps all entries (read as a normal list)");

        System.out.println("5. prefs");
        check(!DfUiBarPrefs.DEF_PARRY_TOGGLE && !DfUiBarPrefs.parryToggle, "Parry defaults to Hold (the original behaviour)");
        DfUiBarPrefs.parryToggle = true;
        DfUiBarPrefs.reset();
        check(!DfUiBarPrefs.parryToggle, "Reset defaults puts Parry back to Hold");
        Field vol = DfUiBarPrefs.class.getField("parryToggle");
        check(java.lang.reflect.Modifier.isVolatile(vol.getModifiers()), "parryToggle is volatile (read by the game-logic side)");

        System.out.println("6. cycle slots: the shown entry is the one cast (DfUiSlotCycle)");
        {
            final int CN = DfUiSlotCycle.NONE, CD = DfUiSlotCycle.DROPPED, CC = DfUiSlotCycle.CAST, CR = DfUiSlotCycle.CAST_READY_NEXT;
            Object heal = "Heal Self", brew = "Witcher Brew";
            DfUiSlotCycle.clear();
            // Normal: key readies Heal Self (entry 0, cooldown 0..0); before the click nothing moves
            DfUiSlotCycle.arm(0, 3, 0, heal, 0, 0, true);
            boolean waits = DfUiSlotCycle.check(0, heal, 0, 0, heal) == CN && DfUiSlotCycle.check(0, heal, 0, 0, heal) == CN;
            // the click casts it: a new restart window -> move on and ready the next (still readied)
            int cast = DfUiSlotCycle.check(0, heal, 100, 104, heal);
            check(waits && cast == CR && !DfUiSlotCycle.armedOn(0, 3), "Normal: the slot keeps showing the readied spell until it is cast, then moves on and readies the next");
            DfUiSlotCycle.arm(0, 3, 0, heal, 0, 0, false);
            check(DfUiSlotCycle.check(0, heal, 100, 104, null) == CC, "Quick / Release (or no longer readied): cast seen -> move on, nothing readied");
            DfUiSlotCycle.arm(0, 3, 0, heal, 50, 60, true);
            check(DfUiSlotCycle.check(0, heal, 50, 58, heal) == CN && DfUiSlotCycle.check(0, heal, 50, 60, heal) == CN, "a spell still cooling from before: no false cast");
            DfUiSlotCycle.arm(0, 3, 0, heal, 0, 0, true);
            check(DfUiSlotCycle.rePressSkips(0, 3, 0, heal, heal) && !DfUiSlotCycle.rePressSkips(0, 3, 0, heal, brew) && !DfUiSlotCycle.rePressSkips(1, 3, 0, heal, heal),
                    "a second press while the shown spell is readied and not cast skips to the next; not when another spell is readied or for another slot");
            check(DfUiSlotCycle.check(1, brew, 0, 0, heal) == CD && !DfUiSlotCycle.armedOn(0, 3), "the slot changed under it (entry picked in the settings, list edited): dropped, no move");
            DfUiSlotCycle.clear();
            check(DfUiSlotCycle.check(0, heal, 1, 2, heal) == CN, "nothing armed: nothing happens");
        }

        System.out.println("7. weapon pair: one press brings out both (paced item uses); hold = parry (DfUiSlotPairHold)");
        {
            long G = DfUiWeaponChain.PAPERDOLL_GAP_NS, R = DfUiWeaponChain.RESEND_NS, ms = 1000000L;
            // owner's log 17:22:18: weapon use at .506, shield use at .710 -> client "Paperdoll inventory operation is blocked" (0.5 s lock)
            // combat fluidity 2026-10-23: the client lock is DfUiCombatTuning.PAPERDOLL_LOCK_S (0.15 s, was 0.5 s); the gap = lock + 50 ms
            long L = (long) (DfUiCombatTuning.PAPERDOLL_LOCK_S * 1000.0) * ms;
            check(!DfUiWeaponChain.gapPassed(L, 0) && !DfUiWeaponChain.gapPassed(L + 49 * ms, 0) && DfUiWeaponChain.gapPassed(G, 0) && G > L && G == L + 50 * ms && G < 500 * ms,
                    "the off-hand use waits out the client's " + (L / ms) + " ms paperdoll lock (" + (G / ms) + " ms after the weapon's)");
            long ms2 = 1000000L;
            check(!DfUiCombatTuning.released(299 * ms2) && DfUiCombatTuning.released(300 * ms2) && !DfUiCombatTuning.releasedSpell(449 * ms2) && DfUiCombatTuning.releasedSpell(450 * ms2) && !DfUiCombatTuning.releasedRay(749 * ms2) && DfUiCombatTuning.releasedRay(750 * ms2) && DfUiCombatTuning.RAYS.length == 6 && DfUiCombatTuning.ATTACK_S == 0.75f && DfUiCombatTuning.SPELL_LOCK_S >= 0.2f + 0.1f,
                    "spell lock: the original 0.75 s attack (animation / fire point), a fired spell stops blocking other skills " + (int) (DfUiCombatTuning.SPELL_LOCK_S * 1000) + " ms after its release (server attack 200 ms + 100 ms margin)");
            check(DfUiCombatTuning.PAPERDOLL_LOCK_S * 1000.0 >= 100.0 + 50.0,
                    "client paperdoll lock (" + (int) (DfUiCombatTuning.PAPERDOLL_LOCK_S * 1000.0) + " ms) >= the server's default 100 ms + 50 ms jitter margin");
            check(!DfUiWeaponChain.resendDue(R - 1, 0, 0) && DfUiWeaponChain.resendDue(R + 5, 5, 1) && !DfUiWeaponChain.resendDue(R * 9, 5, DfUiWeaponChain.MAX_TRIES)
                    && !DfUiWeaponChain.resendDue(R / 2 + 5, 5, 1), "an item use that did not take is resent after 1 s, at most " + DfUiWeaponChain.MAX_TRIES + " tries");
            DfUiSlotPairHold.pressed(0, 2, 1000, false);
            DfUiSlotPairHold.chainDone(0, 2);
            boolean early = DfUiSlotPairHold.tick(1100);
            boolean tap = DfUiSlotPairHold.released(0, 2);
            check(!early && !tap && !DfUiSlotPairHold.tick(2000), "tap (released before " + DfUiSlotPairHold.HOLD_MS + " ms): equip / draw only, never a parry");
            DfUiSlotPairHold.pressed(0, 2, 1000, false);
            DfUiSlotPairHold.chainDone(0, 2);
            boolean at = DfUiSlotPairHold.tick(1000 + DfUiSlotPairHold.HOLD_MS);
            boolean again = DfUiSlotPairHold.tick(1600);
            check(at && !again && DfUiSlotPairHold.released(0, 2), "hold: parry starts at " + DfUiSlotPairHold.HOLD_MS + " ms (once), key up stops it");
            DfUiSlotPairHold.pressed(0, 2, 1000, false);
            boolean beforeReady = DfUiSlotPairHold.tick(1400);
            DfUiSlotPairHold.chainDone(0, 2);
            check(!beforeReady && DfUiSlotPairHold.tick(1700) && DfUiSlotPairHold.released(0, 2), "hold while the weapon / shield are still coming out: parry right after they are out and drawn");
            DfUiSlotPairHold.pressed(0, 2, 1000, false);
            DfUiSlotPairHold.released(0, 2);
            DfUiSlotPairHold.chainDone(0, 2);
            check(!DfUiSlotPairHold.tick(1900), "released before the chain finished: no parry afterwards");
            DfUiSlotPairHold.pressed(0, 2, 1000, false);
            DfUiSlotPairHold.chainDone(0, 2);
            check(!DfUiSlotPairHold.released(1, 2) && DfUiSlotPairHold.tick(1300) && DfUiSlotPairHold.released(0, 2), "another slot's key up does not end this hold");
            // weapons already out and drawn: every press parries at once while held, release stops, the next press parries again
            DfUiSlotPairHold.pressed(0, 2, 5000, true);
            DfUiSlotPairHold.chainDone(0, 2);
            boolean now1 = DfUiSlotPairHold.tick(5000);
            boolean stop1 = DfUiSlotPairHold.released(0, 2);
            DfUiSlotPairHold.pressed(0, 2, 5100, true);
            DfUiSlotPairHold.chainDone(0, 2);
            boolean now2 = DfUiSlotPairHold.tick(5100);
            boolean stop2 = DfUiSlotPairHold.released(0, 2);
            check(now1 && stop1 && now2 && stop2, "already out and drawn: each press parries at once (no tap delay), release stops, the next press parries again");
            DfUiBarParry.reset();
            DfUiBarParry.queueHoldPress(); DfUiBarParry.queueHoldRelease();
            check(DfUiBarParry.takeQueued() == 3 && DfUiBarParry.takeQueued() == 4 && DfUiBarParry.takeQueued() == 0, "pair hold queues hold-press / hold-release (jhk sends them as Hold, whatever the Parry setting)");
            fic pp = new fic(null, 0, 0);
            gcT.set(pp, sword);
            pp.dfMakePair(null, (inm)sword, (inm)shield);
            boolean def = pp.dfPairParry();
            pp.dfSetPairParry(false);
            MapStore ps = new MapStore();
            pp.persistentPersist(ps);
            ps.setReading(true);
            fic pb = new fic(null, 0, 0);
            pb.persistentPersist(ps);
            MapStore old = new MapStore();
            fic po = new fic(null, 0, 0);
            gcT.set(po, sword);
            po.dfMakePair(null, (inm)sword, (inm)shield);
            po.persistentPersist(old);
            old.values.remove("PairParry");
            old.setReading(true);
            fic pob = new fic(null, 0, 0);
            pob.persistentPersist(old);
            check(def && !pb.dfPairParry() && pb.dfIsPair() && pob.dfPairParry(), "hold-to-parry: on by default, saved as PairParry, a pair saved before this reads as on");
        }

        System.out.println("8. Rise of Agon ports: AutoParry, RoA rows without the jar's Class key");
        {
            DfUiBarParry.reset();
            int r1 = DfUiBarParry.autoRaise(100), r2 = DfUiBarParry.autoRaise(101);
            int holdTick = DfUiBarParry.tick(false, 101.5, true, true, true);
            check(r1 == DfUiBarParry.START && r2 == DfUiBarParry.NONE && holdTick == DfUiBarParry.NONE && DfUiBarParry.isUp(),
                    "AutoParry raises parry once and keeps it up even with Parry = Hold");
            check(DfUiBarParry.tick(false, 105, true, true, false) == DfUiBarParry.NONE && !DfUiBarParry.isUp(), "AutoParry drops when the game ends parry (no message)");
            DfUiBarParry.autoRaise(110);
            check(DfUiBarParry.press(true, 111) == DfUiBarParry.STOP && !DfUiBarParry.isUp(), "parry key (Toggle) while AutoParry is up: lowers it");
            DfUiBarParry.autoRaise(120);
            check(DfUiBarParry.press(false, 121) == DfUiBarParry.START && DfUiBarParry.release(false) == DfUiBarParry.STOP, "parry key (Hold) while AutoParry is up: takes it over, release lowers it");
            DfUiBarParry.reset();
            check(DfUiBarParry.tick(true, 130, false, true, false) == DfUiBarParry.NONE, "nothing up: tick does nothing");
            // a RoA weapon-and-shield row (owner's RoA save, Col1/Row10): Mode HANDER_SHIELD, AutoParry true, CurrentIndex -1, no Class key
            MapStore roa = new MapStore();
            roa.values.put("Mode", "HANDER_SHIELD"); roa.values.put("CyclingMode", "Cycle"); roa.values.put("AutoParry", Boolean.TRUE);
            roa.values.put("ItemCount", Integer.valueOf(2)); roa.values.put("CurrentIndex", Integer.valueOf(-1));
            MapStore c1 = (MapStore) roa.onNewScope("ClassOfItem1"); c1.values.put("Type", Integer.valueOf(500001));
            MapStore c2 = (MapStore) roa.onNewScope("ClassOfItem2"); c2.values.put("Type", Integer.valueOf(500002));
            roa.setReading(true);
            fic rf = new fic(null, 0, 0);
            rf.persistentPersist(roa);
            check(rf.dfIsPair() && rf.aOX() != null && ((inm) rf.aOX()).Type == 500001 && rf.dfAutoParry(), "a RoA HANDER_SHIELD row (no Class key, AutoParry) loads as our weapon pair with Auto parry on");
            fic plain2 = new fic(null, 0, 0);
            check(!plain2.dfAutoParry(), "Auto parry is off by default (RoA's default)");
        }

        System.out.println("8b. Hold to attack (DfHoldAttack, combat_fluidity.md 9): pace never faster than clicking");
        holdAttack();

        System.out.println("9. Rise of Agon import (copies of the owner's two RoA characters; the RoA folder is only read)");
        roaImport();

        System.out.println(failures == 0 ? "ALL OK" : failures + " FAILURE(S)");
        System.exit(failures == 0 ? 0 : 1);
    }

    static String readAll(java.io.File f) throws Exception {
        java.io.ByteArrayOutputStream b = new java.io.ByteArrayOutputStream();
        java.io.FileInputStream in = new java.io.FileInputStream(f);
        byte[] buf = new byte[65536];
        int n;
        while ((n = in.read(buf)) > 0) b.write(buf, 0, n);
        in.close();
        return new String(b.toByteArray(), "UTF-8");
    }

    static void copyFile(java.io.File a, java.io.File b) throws Exception {
        java.io.FileInputStream in = new java.io.FileInputStream(a);
        java.io.FileOutputStream out = new java.io.FileOutputStream(b);
        byte[] buf = new byte[65536];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        in.close();
        out.close();
    }

    static java.util.Set<Integer> treeValues(String f) throws Exception {
        java.util.Set<Integer> out = new java.util.HashSet<Integer>();
        String t = readAll(new java.io.File(f));
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("<SFValue>\\s*<SFInteger Value=\"(-?\\d+)\"").matcher(t);
        while (m.find()) out.add(Integer.valueOf(m.group(1)));
        return out;
    }

    static void roaImport() {
        try {
            java.io.File src = new java.io.File(System.getenv("APPDATA"), "DarkfallRoA/Character");
            java.io.File copy = new java.io.File(System.getProperty("java.io.tmpdir"), "roa_import_check/Character");
            int copied = 0;
            java.io.File[] accts = src.listFiles();
            if (accts == null) { ok("no RoA saves on this PC: import check skipped"); return; }
            for (java.io.File acct : accts) {
                java.io.File[] chars = acct.listFiles();
                if (chars == null) continue;
                for (java.io.File ch : chars) {
                    java.io.File to = new java.io.File(copy, acct.getName() + "/" + ch.getName());
                    to.mkdirs();
                    for (String n : new String[]{"gui_manager_persistence.xml", "gui_persistence.xml", "input_persistence.xml"}) {
                        java.io.File f = new java.io.File(ch, n);
                        if (!f.isFile()) continue;
                        copyFile(f, new java.io.File(to, n));
                        copied++;
                    }
                }
            }
            String G = workspaceRoot() + "/32bit/Client/Game/data/dev/dfdata/xml-files/gamelogicinfo/";
            final java.util.Set<Integer> res = treeValues(G + "resourcetree.xml"), sk = treeValues(G + "skilltree.xml");
            final java.util.Set<String> actions = new java.util.HashSet<String>();
            java.io.File ours = new java.io.File(System.getenv("APPDATA"), "Darkfall/Character/1/50001/input_persistence.xml");
            if (ours.isFile()) {
                java.util.regex.Matcher m = java.util.regex.Pattern.compile("<Name Value=\"([^\"]+)\"").matcher(readAll(ours));
                while (m.find()) actions.add(m.group(1));
            }
            DfUiRoaImport.Known k = new DfUiRoaImport.Known() {
                public boolean resource(int t) { return t > 0 && res.contains(t); }
                public boolean skill(int t) { return t > 0 && sk.contains(t); }
                public boolean action(String n) { return actions.contains(n); }
                public String name(int e) { return String.valueOf(e); }
            };
            java.util.List chars = DfUiRoaImport.characters(copy, k);
            check(chars.size() >= 2, copied + " RoA files copied to a temp folder; " + chars.size() + " characters found there");
            for (Object o : chars) {
                DfUiRoaImport.Char c = (DfUiRoaImport.Char) o;
                DfUiRoaImport.Plan p = DfUiRoaImport.plan(c, k);
                System.out.println("       character " + c.id + ": " + DfUiRoaImport.summary(p));
                for (int i = 0; i < Math.min(6, p.skipped.size()); i++) System.out.println("         skipped: " + p.skipped.get(i));
                // load every RoA row through our own loader (fic) via the Store: what the import puts into the bar
                int loaded = 0, pairs = 0, autoParry = 0, bad = 0;
                org.w3c.dom.Element items = DfUiRoaImport.child(p.hotbar, "Items");
                for (int col = 1; col <= 10; col++) for (int row = 1; row <= 10; row++) {
                    org.w3c.dom.Element r = DfUiRoaImport.child(DfUiRoaImport.child(items, "Col" + col), "Row" + row);
                    if (r == null) continue;
                    fic f = new fic(null, row - 1, col - 1);
                    f.persistentPersist(new DfUiRoaImport.Store(r, k));
                    if (f.aOX() != null) loaded++;
                    if (f.dfIsPair()) pairs++;
                    if (f.dfAutoParry()) autoParry++;
                    for (Object e : f.dfList()) { int t = ((inm) e).Type; if (!(e instanceof bie ? sk.contains(t) : res.contains(t))) bad++; }
                }
                check(loaded == p.slots && bad == 0 && pairs >= 1 && autoParry >= 1, "character " + c.id + ": " + loaded + " slots load into our model (plan said " + p.slots
                        + "), " + pairs + " weapon pair with Auto parry (RoA HANDER_SHIELD), no id outside Darkfall 1.0 gets in");
                boolean binds = p.binds.size() > 20;
                boolean noWheelOnSlots = true, noProtected = true;
                for (Object b : p.binds) {
                    String[] x = (String[]) b;
                    if (x[1].indexOf("WHEEL") >= 0 && x[0].startsWith("Gui_Hotbar_Col_") && x[0].indexOf("_Row_") > 0) noWheelOnSlots = false;
                    if (x[0].equals("a_Run_Forward") || x[0].equals("Gui_GuiMode_Toggle")) noProtected = false;
                }
                check(binds && noWheelOnSlots && noProtected, "character " + c.id + ": " + p.binds.size() + " key binds to apply (no wheel on slots, protected actions left alone)");
            }
            java.io.File gm = new java.io.File(src, "0/230065/gui_manager_persistence.xml");
            check(!gm.isFile() || gm.lastModified() < System.currentTimeMillis() - 60000L, "the RoA folder was not written to");
        } catch (Throwable t) {
            fail("RoA import check: " + t);
        }
    }

    /** a model of the client gate: melee = press -> swing, IDLE again T ms after the start; bow = press -> draw, full draw
     *  after D ms (a release before it waits for it), shot at max(full draw, release), IDLE again T ms after the shot */
    static long[] simulate(boolean bow, boolean hold, long D, long T, long lenMs, long frame) {
        DfHoldAttack.reset();
        String st = "IDLE";
        long start = 0, fired = -1, idleAt = 0, n = 0, minGap = Long.MAX_VALUE, last = -1, earlyPresses = 0;
        boolean released = false;
        for (long t = 0; t <= lenMs; t += frame) {
            // the game's own timers
            if (!st.equals("IDLE") && fired < 0 && bow && t >= start + D) {
                if (released) { fired = t; st = "POST_ATTACK"; idleAt = t + T; }
                else st = "AWAITING_STOP_MESSAGE";
            }
            if (!st.equals("IDLE") && fired >= 0 && t >= idleAt) st = "IDLE";
            boolean gate = st.equals("IDLE");
            boolean press = false, release = false;
            if (!hold) {                               // the perfect clicker: a click (press + release) every frame
                press = true; release = true;
            } else {
                if (t == 0) { DfHoldAttack.button(true, t); press = true; }
                int d = DfHoldAttack.tick(true, true, st, gate, t);
                if (d == DfHoldAttack.PRESS) press = true;
                if (d == DfHoldAttack.RELEASE) release = true;
                if (d == DfHoldAttack.PRESS && !gate) earlyPresses++;
            }
            if (press && gate) {                      // kcf.a: accepted only when IDLE (and unblocked)
                start = t; fired = -1; released = false; n++;
                if (last >= 0) minGap = Math.min(minGap, t - last);
                last = t;
                if (bow) st = "CHARGING"; else { st = "PRE_ATTACK"; fired = t; idleAt = t + T; }
            }
            if (release && bow) {                     // loa.a(aow): before full draw -> waits for it; at full draw -> shoots
                if (st.equals("CHARGING")) { released = true; st = "AWAITING_CHARGINGTIMER_TIMEOUT"; }
                else if (st.equals("AWAITING_STOP_MESSAGE")) { fired = t; st = "POST_ATTACK"; idleAt = t + T; }
            }
        }
        return new long[] {n, minGap, earlyPresses};
    }

    static void holdAttack() {
        try {
            check(spenefett.gamelogic.framework.object.skill.SFActiveSkill$SkillStates.valueOf("IDLE") != null
                    && spenefett.gamelogic.framework.object.skill.SFActiveSkill$SkillStates.valueOf("AWAITING_STOP_MESSAGE") != null,
                    "the state names DfHoldAttack reads exist in the jar's SFActiveSkill$SkillStates");
        } catch (Throwable t) {
            fail("skill states: " + t);
        }
        DfHoldAttack.reset();
        check(DfHoldAttack.on && DfHoldAttack.DEF_ON, "Hold to keep attacking defaults to ON");
        check(DfHoldAttack.isBasic("s_Swords") && DfHoldAttack.isBasic("s_Archery") && DfHoldAttack.isBasic("s_Clubs and Maces")
                && !DfHoldAttack.isBasic("s_Power Attack_sword") && !DfHoldAttack.isBasic("s_Fireball") && !DfHoldAttack.isBasic("s_Disabling Blow_sword")
                && !DfHoldAttack.isBasic(null), "only the weapons' basic attacks repeat (no powers, no spells)");
        int N = DfHoldAttack.NONE, P = DfHoldAttack.PRESS, R = DfHoldAttack.RELEASE;
        check(DfHoldAttack.decide(true, true, true, true, "IDLE", true, 1000, 0) == P
                && DfHoldAttack.decide(true, true, true, true, "IDLE", false, 1000, 0) == N
                && DfHoldAttack.decide(true, true, true, true, "POST_ATTACK", true, 1000, 0) == N
                && DfHoldAttack.decide(true, true, true, true, "PRE_ATTACK", true, 1000, 0) == N
                && DfHoldAttack.decide(true, true, true, true, "CHARGING", true, 1000, 0) == N
                && DfHoldAttack.decide(true, true, true, true, "AWAITING_CHARGINGTIMER_TIMEOUT", true, 1000, 0) == N,
                "press only when IDLE and the client gate is open; never while swinging, drawing or in post-attack");
        check(DfHoldAttack.decide(true, true, true, true, "AWAITING_STOP_MESSAGE", false, 1000, 0) == R,
                "bow at full draw (waiting for the release): release");
        check(DfHoldAttack.decide(false, true, true, true, "IDLE", true, 1000, 0) == N && DfHoldAttack.decide(true, false, true, true, "IDLE", true, 1000, 0) == N
                && DfHoldAttack.decide(true, true, false, true, "IDLE", true, 1000, 0) == N && DfHoldAttack.decide(true, true, true, false, "IDLE", true, 1000, 0) == N,
                "nothing when switched off, not held, not a basic attack, or not ready (dead / sheathed / mounted / not normal)");
        check(DfHoldAttack.decide(true, true, true, true, "IDLE", true, 1099, 1000) == N && DfHoldAttack.decide(true, true, true, true, "IDLE", true, 1100, 1000) == P,
                "at most one press per " + DfHoldAttack.RETRY_MS + " ms (99 ms: no, 100 ms: yes)");
        DfHoldAttack.reset();
        DfHoldAttack.button(true, 0);
        boolean h1 = DfHoldAttack.holding();
        DfHoldAttack.inputMode(false);
        boolean h2 = DfHoldAttack.holding();
        DfHoldAttack.inputMode(true);
        boolean h3 = DfHoldAttack.holding();
        DfHoldAttack.button(false, 10);
        check(h1 && !h2 && !h3 && !DfHoldAttack.holding(), "cursor / text field (router leaves DirectInput) ends the hold; back in game mode it needs a new press");
        DfHoldAttack.reset();
        DfHoldAttack.button(true, 500);
        check(DfHoldAttack.tick(true, true, "IDLE", true, 550) == N && DfHoldAttack.tick(true, true, "IDLE", true, 600) == P,
                "the player's own press counts: no hold press within " + DfHoldAttack.RETRY_MS + " ms of it");
        // pacing: perfect clicker vs held button, frame 16 ms and 33 ms, melee and bow
        long[][] cases = {{0, 0, 600}, {0, 0, 1000}, {0, 0, 1350}, {1, 1000, 700}, {1, 1500, 1000}, {1, 800, 550}};
        long[] frames = {16, 33};
        boolean pace = true;
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < cases.length; i++) for (int f = 0; f < frames.length; f++) {
            boolean bow = cases[i][0] == 1;
            long D = cases[i][1], T = cases[i][2], fr = frames[f];
            long[] click = simulate(bow, false, D, T, 60000, fr);
            long[] hold = simulate(bow, true, D, T, 60000, fr);
            long cycle = bow ? D + T : T;
            boolean okCase = hold[0] <= click[0] && hold[0] >= click[0] - 60000 / cycle / 20 - 1   // never more; at most ~5 % fewer (frame rounding)
                    && hold[1] >= click[1] && hold[1] >= cycle && hold[2] == 0;
            if (!okCase) { pace = false; sb.append(" FAILED(" + i + "," + fr + ": click " + click[0] + "/" + click[1] + " hold " + hold[0] + "/" + hold[1] + "/" + hold[2] + ")"); }
            if (f == 0) sb.append(bow ? " bow " + D + "+" + T : " melee " + T).append(" ms: click ").append(click[0]).append(" / hold ").append(hold[0]).append(" in 60 s;");
        }
        DfHoldAttack.reset();
        check(pace, "held button never attacks more often than a perfect clicker (60 s, 16 / 33 ms frames), min gap >= the attack cycle, no press before the gate opens:" + sb);
    }
}
