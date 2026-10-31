// override_ui (action bar "weapon in hand" + step 7, Source/notes/actionbar_roa_comparison.md): pressing a weapon slot
// always ends with that weapon in the hands, drawn - in one press:
//   nothing in hand / weapon sheathed  -> use the item (the game equips it), wait for the equip, then draw;
//   another weapon in hand             -> use the item (swap), wait, draw if the game left it sheathed;
//   this weapon in hand, sheathed      -> draw;
//   this weapon in hand, drawn         -> nothing (R stays the sheathe / draw toggle).
// Step 7 reuses the chain: a skill slot with a linked weapon runs the chain first and uses the skill once the weapon is
// in the hands and drawn (then = the skill activation).
//
// What the client knows (kwk, GUI side): chR() = the item in the hands (the first equipped item of the weapon class
// aur.biP, kwk.chT), chS() = it is drawn (the item's own flag), both refreshed from the server's inventory updates and
// announced by the events chO() (hand item changed) and chQ() (drawn changed). The chain advances only on those events
// (the server's confirmation), never on a fixed delay; each stage has a 3 s timeout.
// Draw = the skill "s_Unsheathe Object" (arc.aQJ), requested with the message the R key's handler sends (4617, cgs with
// that skill type, jhk.Ff), through the GUI's message pipe to the player object; if the weapon is still not drawn 1.2 s
// later the chain asks once more the way the hotbar requests any skill (12809, hng.b(..., 3, type), what kwk.m sends).
// No server change: both are the client's existing requests.
// Weapon pair (2026-10-23, Source/notes/actionbar_pairs_parry.md): usePair() runs the same chain with an off-hand item -
// weapon first (item use, wait for it in the hands), then the off-hand (item use, wait until the client sees it
// equipped: polled every frame, matched by its own GUID), then draw (if drawing is on). Weapon first because the server
// detaches a shield when a two-handed weapon / tool goes into the hands, never the other way round for a one-hander.
// Only item use / draw requests of items the player already owns: nothing is created or moved by the client itself.
// Fix 2026-10-23 (owner's live test: press -> Leafblade, press again -> shield): the client's own inventory manager
// (cnt.handleItemMoveRequest, exn.aKk) refuses any paperdoll move within 0.5 s of the previous one ("Paperdoll inventory
// operation is blocked", nothing reaches the server), and the shield's item use went out 0.2 s after the weapon's. Item
// uses of the chain are now paced (PAPERDOLL_GAP_NS after the last one, ours or the player's via the bar) and resent
// (up to 3 tries, 1 s apart) until the client sees the item on; the off-hand stage has 5 s.
public final class DfUiWeaponChain {
    static final int IDLE = 0, EQUIP = 1, DRAW = 2, OFFHAND = 3;
    static final long STAGE_NS = 3000L * 1000000L;
    static final long FALLBACK_NS = 1200L * 1000000L;
    /** the client blocks a second paperdoll move for DfUiCombatTuning.PAPERDOLL_LOCK_S of game time (exn.aKk, was 0.5 s,
     *  now 0.15 s): wait a little longer (combat fluidity 2026-10-23: 650 -> 200 ms) */
    static final long PAPERDOLL_GAP_NS = DfUiCombatTuning.PAPERDOLL_GAP_NS;
    static final long RESEND_NS = 1000L * 1000000L;
    static final int MAX_TRIES = 3;
    static final long OFFHAND_STAGE_NS = 5000L * 1000000L;

    private static int stage = IDLE;
    private static clk weapon;
    private static kwk player;
    private static Runnable then;
    private static clk offhand;                 // weapon pair: the off-hand item to equip after the weapon (null none)
    private static boolean wantDraw = true;     // weapon pair with drawing off: stop after equipping
    private static long stageStart;
    private static long lastUseNs = -PAPERDOLL_GAP_NS * 10;   // our last item use (paperdoll move request)
    private static long useSentNs;              // this stage's item use: when sent (0 = waiting for the gap)
    private static int useTries;
    private static boolean fallbackSent;
    private static boolean listening;
    private static final hcz ON_CHANGE = new hcz() {
        public void w() {
            DfUiWeaponChain.advance();
        }
    };

    private DfUiWeaponChain() {
    }

    /** the game's own test for "goes into the hands" (kwk.chT): an item of the weapon class */
    public static boolean isWeapon(lqj l) {
        try {
            return l instanceof clk && ((clk)l).agc().c(aur.biP);
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * The same item? Compared by the item's own GUID (lqj.abu). NOT clk.age(): that is the GUID of the item's owner /
     * container (clk.dJg, the target of the game's item-use message fdz.b(kyT, age(), abu)), shared by every item the
     * player carries - comparing it made every weapon look "already in the hands" (bug found in the owner's first
     * session 2026-10-21 22:07: the slot ticked, nothing was equipped).
     */
    static boolean same(clk a, clk b) {
        if (a == null || b == null) return false;
        if (a == b) return true;
        return a.abu != null && a.abu.equals(b.abu);
    }

    /** a short description for the log: name and GUID */
    static String desc(clk c) {
        if (c == null) return "nothing";
        String n;
        try {
            n = c.agc().aDl().h();
        } catch (Throwable t) {
            n = "?";
        }
        return n + " " + c.abu;
    }

    static void trace(String msg) {
        dkh.c(3, "DfUiWeaponChain", msg);
    }

    /** pure: may an item use go out now (the client's paperdoll lock has passed since the last one) */
    public static boolean gapPassed(long now, long last) {
        return now - last >= PAPERDOLL_GAP_NS;
    }

    /** pure: the item use of this stage was sent but the item is still not on: send again (until MAX_TRIES) */
    public static boolean resendDue(long now, long sent, int tries) {
        return sent != 0 && tries < MAX_TRIES && now - sent >= RESEND_NS;
    }

    /** the game's item use (fdz 7959 -> the client's paperdoll move), paced and remembered */
    private static void itemUse(kwk k, clk c, String what) {
        long now = System.nanoTime();
        useSentNs = now;
        lastUseNs = now;
        useTries++;
        trace("item use sent for " + what + desc(c) + (useTries > 1 ? " (try " + useTries + ")" : ""));
        k.m(c);
    }

    /** the stage's item (weapon in EQUIP, off-hand in OFFHAND): send it once the gap has passed, resend if it did not take */
    private static void pumpUse() {
        clk item = stage == EQUIP ? weapon : stage == OFFHAND ? offhand : null;
        if (item == null || player == null) return;
        long now = System.nanoTime();
        if (useSentNs == 0) {
            if (gapPassed(now, lastUseNs)) itemUse(player, item, stage == OFFHAND ? "the off-hand " : "");
        } else if (resendDue(now, useSentNs, useTries) && gapPassed(now, lastUseNs)) {
            itemUse(player, item, stage == OFFHAND ? "the off-hand " : "");
        }
    }

    /**
     * Put this weapon in the hands, drawn, then run after (may be null). Returns true if the item was used or a draw was
     * requested (the slot "fired"), false if nothing was needed (already in hand and drawn - after runs at once).
     */
    public static boolean use(kwk k, clk w, Runnable after) {
        listen(k);
        int what = plan(same(k.chR(), w), k.chS());
        trace("press: weapon " + desc(w) + ", hands " + desc(k.chR()) + (k.chS() ? " (drawn)" : " (sheathed)")
                + " -> " + (what == NOTHING ? "nothing to do" : what == DRAW_ONLY ? "draw" : "equip, then draw"));
        if (what == NOTHING) {
            cancel();
            if (after != null) after.run();
            return false;
        }
        if (what == DRAW_ONLY) {
            start(k, w, after, DRAW);
            requestDraw(k, false);
            return true;
        }
        start(k, w, after, EQUIP);
        pumpUse();                                  // the game's item use (now, or once the paperdoll lock has passed)
        return true;
    }

    public static final int NOTHING = 0, DRAW_ONLY = 1, EQUIP_THEN_DRAW = 2, OFFHAND_THEN_DRAW = 3;

    /**
     * Weapon pair: weapon not in the hands -> equip it, then the off-hand, then draw; weapon in the hands but the off-hand
     * not equipped -> the off-hand, then draw; both on -> draw if sheathed (and drawing is on), else nothing - what a
     * single weapon slot does when pressed again.
     */
    public static int pairPlan(boolean mainInHand, boolean drawn, boolean offEquipped, boolean draw) {
        if (!mainInHand) return EQUIP_THEN_DRAW;
        if (!offEquipped) return OFFHAND_THEN_DRAW;
        return draw && !drawn ? DRAW_ONLY : NOTHING;
    }

    /** is this item (by its own GUID) equipped on the player right now (client's view) */
    static boolean equipped(kwk k, clk item) {
        if (item == null) return false;
        try {
            for (Object o : eoq.a(k.kNU.arS(), clk.class)) {
                clk c = (clk)o;
                if (same(c, item)) return c.Xa();
            }
        } catch (Throwable t) {
            return item.Xa();
        }
        return false;
    }

    /** weapon pair: put w in the hands and off equipped (off may be null = weapon only), then draw if draw is on */
    public static boolean usePair(kwk k, clk w, clk off, boolean draw, Runnable after) {
        listen(k);
        boolean offOn = off == null || equipped(k, off);
        int what = pairPlan(same(k.chR(), w), k.chS(), offOn, draw);
        trace("pair press: weapon " + desc(w) + " + off-hand " + desc(off) + (offOn ? " (on)" : " (not on)") + ", hands " + desc(k.chR())
                + (k.chS() ? " (drawn)" : " (sheathed)") + " -> " + (what == NOTHING ? "nothing to do" : what == DRAW_ONLY ? "draw"
                : what == OFFHAND_THEN_DRAW ? "off-hand, then " + (draw ? "draw" : "done") : "weapon, off-hand, then " + (draw ? "draw" : "done")));
        if (what == NOTHING) {
            cancel();
            if (after != null) after.run();
            return false;
        }
        if (what == DRAW_ONLY) {
            start(k, w, after, DRAW);
            requestDraw(k, false);
            return true;
        }
        if (what == OFFHAND_THEN_DRAW) {
            start(k, w, after, OFFHAND);
            offhand = off;
            wantDraw = draw;
            pumpUse();
            return true;
        }
        start(k, w, after, EQUIP);
        offhand = offOn ? null : off;
        wantDraw = draw;
        pumpUse();
        return true;
    }

    /** the owner's four cases: this weapon drawn -> nothing; this weapon sheathed -> draw; anything else -> equip, then draw */
    public static int plan(boolean thisWeaponInHand, boolean drawn) {
        if (thisWeaponInHand) return drawn ? NOTHING : DRAW_ONLY;
        return EQUIP_THEN_DRAW;
    }

    public static boolean isBusy() {
        return stage != IDLE;
    }

    public static void cancel() {
        stage = IDLE;
        weapon = null;
        then = null;
        offhand = null;
        wantDraw = true;
    }

    private static void start(kwk k, clk w, Runnable after, int s) {
        player = k;
        weapon = w;
        then = after;
        stage = s;
        stageStart = System.nanoTime();
        fallbackSent = false;
        offhand = null;
        wantDraw = true;
        useSentNs = 0;
        useTries = 0;
    }

    private static void listen(kwk k) {
        if (listening && player == k) return;
        try {
            if (listening && player != null) {
                player.chO().a(false, ON_CHANGE);
                player.chQ().a(false, ON_CHANGE);
            }
            k.chO().a(true, ON_CHANGE);
            k.chQ().a(true, ON_CHANGE);
            listening = true;
            player = k;
        } catch (Throwable t) {
            dkh.c(4, "DfUiWeaponChain", "cannot watch the hands: " + t);
        }
    }

    /** chO / chQ fired (the server's inventory update reached the client), or a frame poll */
    static void advance() {
        if (stage == IDLE || player == null) return;
        clk hand = player.chR();
        boolean drawn = player.chS();
        trace("hands changed: " + desc(hand) + (drawn ? " (drawn)" : " (sheathed)") + ", stage " + (stage == EQUIP ? "equip" : stage == OFFHAND ? "off-hand" : "draw"));
        if (stage == EQUIP && same(hand, weapon) && offhand != null) {    // weapon pair: now the off-hand
            stage = OFFHAND;
            stageStart = System.nanoTime();
            useSentNs = 0;
            useTries = 0;
            if (equipped(player, offhand)) {
                offhandStep();
            } else {
                pumpUse();                                                // waits out the client's paperdoll lock
            }
            return;
        }
        if (stage == OFFHAND) {
            offhandStep();
            return;
        }
        if (stage == EQUIP && same(hand, weapon) && !wantDraw) {
            finish();
            return;
        }
        if (stage == EQUIP && same(hand, weapon)) {
            if (drawn) {
                finish();
                return;
            }
            stage = DRAW;
            stageStart = System.nanoTime();
            fallbackSent = false;
            requestDraw(player, false);
            return;
        }
        if (stage == DRAW && same(hand, weapon) && drawn) {
            finish();
        }
    }

    /** called every frame by the bar's slots: timeouts and the draw fallback */
    public static void poll() {
        if (stage == IDLE) return;
        if (stage == OFFHAND) offhandStep();             // equipping a shield fires no hands event: poll it
        if (stage == IDLE) return;
        if (stage == EQUIP || stage == OFFHAND) pumpUse();   // paced first send / resend
        long age = System.nanoTime() - stageStart;
        if (stage == DRAW && !fallbackSent && age > FALLBACK_NS) {
            fallbackSent = true;
            requestDraw(player, true);
        }
        if (age > (stage == OFFHAND ? OFFHAND_STAGE_NS : STAGE_NS)) {
            String what = stage == EQUIP ? "the weapon was not equipped" : stage == OFFHAND ? "the off-hand item was not equipped" : "the weapon was not drawn";
            trace("gave up: " + what + "; hands " + desc(player.chR()) + (player.chS() ? " (drawn)" : " (sheathed)"));
            cancel();
            DfUiHotbar.sayActive("Weapon swap gave up: " + what + " in time", true);
        }
    }

    /** weapon pair, off-hand stage: once it is equipped, draw (if wanted and not drawn) or finish */
    private static void offhandStep() {
        if (player == null || !equipped(player, offhand)) return;
        trace("off-hand on: " + desc(offhand));
        offhand = null;
        if (!wantDraw || player.chS() && same(player.chR(), weapon)) {
            finish();
            return;
        }
        stage = DRAW;
        stageStart = System.nanoTime();
        fallbackSent = false;
        requestDraw(player, false);
    }

    private static void finish() {
        trace("done: " + desc(weapon) + " in the hands, drawn");
        Runnable r = then;
        cancel();
        if (r != null) {
            try {
                r.run();
            } catch (Throwable t) {
                dkh.c(4, "DfUiWeaponChain", "follow-up: " + t);
            }
        }
    }

    /** draw = skill s_Unsheathe Object: the R handler's request (4617), fallback the hotbar skill request (12809) */
    static void requestDraw(kwk k, boolean fallback) {
        try {
            int type = arc.aQJ;
            if (type <= 0) {
                dkh.c(4, "DfUiWeaponChain", "s_Unsheathe Object unknown; press R to draw");
                return;
            }
            kki pipe = amh.aHw.fq;
            trace("draw request " + (fallback ? "12809 (fallback)" : "4617") + ", skill type " + type);
            if (!fallback) {
                cgs c = (cgs)pipe.kyT.bR(4617);       // exactly what the R key's handler sends (jhk.Ff)
                c.SkillType = type;
                c.hD(k.gQ);
                pipe.kyU.l(c);
            } else {
                pipe.kyU.l(hng.b(pipe.kyT, k.gQ, 3, type));   // the hotbar's skill request for the same skill
                dkh.c(3, "DfUiWeaponChain", "draw fallback (12809) sent");
            }
        } catch (Throwable t) {
            dkh.c(4, "DfUiWeaponChain", "draw request failed: " + t);
        }
    }
}
