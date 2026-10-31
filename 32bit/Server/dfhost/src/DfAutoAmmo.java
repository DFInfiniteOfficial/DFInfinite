/*
 * [auto ammo 2026-10-23, notes/auto_ammo.md] SERVER-SIDE helper of the patched jua (SFInventoryPlayerServer): arrows go
 * into the paperdoll ammunition slot by themselves. GameLogic only; default package because the game classes it uses
 * (jua, buk, fba, iop, lft, hsj ...) are in the default package. Never copy it to a client override tree.
 *
 * One source of truth: the item really MOVES. Every move here is the game's own synchronous attach
 * jua.a(buk, 0, true, false) - the same call the attach message (7942 chw, used by /equip "*item") makes: the stack leaves
 * the backpack tree, is hung under the paperdoll container, the slot points at it, the clients get the usual 12040
 * notifications. Nothing is ever created or copied, so the total number of arrows in the inventory cannot change
 * (every operation logs an audit line "arrows before=N after=N"). Merging extra stacks of the same type into the slot
 * stack uses the inventory's own primitives: gxu.A(guid, q) (decreaseItemQuantity, removes the source at 0) and then
 * gxu.d(buk, q) (the private increase the game uses for merges); the source is decreased first, so a failure can
 * never leave a copy.
 *
 * Hooks (Source/tools/classpatch/PatchJuaAutoAmmo.java):
 *  - jua.h(buk, Z) entry               -> beforeUnsheathe: the player readies a bow with an empty ammo slot -> fill it.
 *  - jua.a(dao) / jua.a(chw) returns    -> afterMove: a bow was just attached (moved / equipped onto the paperdoll) and
 *                                          the ammo slot is empty -> fill it; ammo attached by hand -> remember its type.
 *  - jua.b(buk, Z, Z), the bow sheathe  -> sheatheForAmmoDetach: the slot stack is being removed because the last arrow
 *    when the ammo leaves the slot         was fired (quantity 0). With another stack of the SAME type in the backpack
 *                                          the bow stays drawn and afterRemoved refills the slot; otherwise the original
 *                                          sheathe runs (a different arrow type has another damage modifier, which the
 *                                          game caches at the draw) and the slot is refilled for the next draw.
 *  - jua.iw(guid) end (item removed)    -> afterRemoved: performs that refill once the old stack is gone.
 * A manual unequip of the ammo never triggers anything: the next fill happens only when the player readies or equips a
 * bow again (or the slot runs empty while firing). Nothing moves while the inventory is busy: a queued move request,
 * an open transaction session (trade / bank / vault / loot transfer in flight), an inventory-wide system lock, a locked
 * candidate item or container, or inventory operations disabled for the owner.
 *
 * Compatible ammunition: descendants of r_Arrows whose layer is LAYER_AMMUNITION, never protected items (lft.Km: the
 * developer r_Arrow AntiTank, natural ammo ...), never anything inside the paperdoll, the enchantment container or the
 * dynamic (trade / loot) container. Preference: the type last used, then the largest stack.
 * [archery faithful 2026-10-29, ARCHERY_DEEP_RESEARCH fix C] never an ammo type without a flight entry (no SFMissileInfo for it in
 * hsj.bvT(), gamelogicinfo/missileinfolist.xml): the Sheath Arrow (r_Arrow_02) has none, so hrd.d logs "Missileinfo is null"
 * and nothing flies - auto ammo loaded it and the player shot blanks. r_Arrow_02 is refused by name as well.
 *
 *   -Ddfhost.autoAmmo=false          off (the original game rules: drag the arrows onto the slot)
 *   -Ddfhost.autoAmmo.merge=false    attach one stack only, never merge
 *   -Ddfhost.autoAmmo.maxMerge=N     stacks merged per operation (default 100)
 *   -Ddfhost.autoAmmo.log=false      no log lines
 */
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

import spenefett.gamelogic.framework.object.inventory.SFInventoryConstants$WeaponTypes;
import spenefett.gamelogic.framework.object.paperdoll.SFPaperdollConstants$LayerTypes;
import spenefett.util.SFGUID;

public final class DfAutoAmmo {
    private DfAutoAmmo() {
    }

    static final boolean ENABLED = !"false".equalsIgnoreCase(System.getProperty("dfhost.autoAmmo", "true"));
    static final boolean MERGE = !"false".equalsIgnoreCase(System.getProperty("dfhost.autoAmmo.merge", "true"));
    static final boolean LOG = !"false".equalsIgnoreCase(System.getProperty("dfhost.autoAmmo.log", "true"));
    static final int MAX_MERGE = intProp("dfhost.autoAmmo.maxMerge", 100);
    /** a refill decided when the last arrow left and not done within this time is dropped (the safety sheathe runs). */
    static final long PENDING_MS = 5000L;

    static final class State {
        int lastType;
        SFGUID pendingConsumed;
        int pendingType;
        boolean pendingKeepDrawn;
        long pendingAt;
    }

    private static final Map<jua, State> STATES = new WeakHashMap<jua, State>();
    private static final ThreadLocal<Boolean> INSIDE = new ThreadLocal<Boolean>();

    /** counters (tests / report) */
    public static volatile long fills, refills, keptDrawn, merges, mergedArrows, skippedBusy, failures, auditErrors;

    private static int arrowsType = -2;
    private static Method increase;          // gxu.d(buk, int), private
    private static Field moveQueue;          // fba.fUg (List of queued 7960 ctc)
    private static Field sessions;           // iop.jaP (Map of transaction sessions)
    private static boolean reflectionOk;

    static {
        try {
            increase = gxu.class.getDeclaredMethod("d", buk.class, int.class);
            increase.setAccessible(true);
            moveQueue = fba.class.getDeclaredField("fUg");
            moveQueue.setAccessible(true);
            sessions = iop.class.getDeclaredField("jaP");
            sessions.setAccessible(true);
            reflectionOk = true;
        } catch (Throwable t) {
            reflectionOk = false;
            log("reflection setup failed (" + t + ") - auto ammo is OFF");
        }
    }

    private static int intProp(String k, int d) {
        try { return Integer.parseInt(System.getProperty(k, String.valueOf(d)).trim()); } catch (Exception e) { return d; }
    }

    static void log(String s) {
        if (!LOG) return;
        try { dkh.c(3, "DfAutoAmmo", s); } catch (Throwable ignored) { }
    }

    static boolean on() {
        return ENABLED && reflectionOk;
    }

    private static synchronized State st(jua inv) {
        State s = STATES.get(inv);
        if (s == null) { s = new State(); STATES.put(inv, s); }
        return s;
    }

    static int arrows() {
        if (arrowsType == -2) {
            int t = -1;
            try { t = hsj.bvJ().getType("r_Arrows"); } catch (Throwable ignored) { }
            arrowsType = t > 0 ? t : -1;
        }
        return arrowsType;
    }

    // =================================================================== hooks

    /** jua.h(buk, Z) entry (unsheatheInventoryItem): readying a bow with an empty ammo slot fills the slot first. */
    public static void beforeUnsheathe(jua inv, buk weapon) {
        if (!on() || INSIDE.get() != null || weapon == null) return;
        try {
            if (weapon.zr() != SFPaperdollConstants$LayerTypes.LAYER_WEAPON || !isBow(weapon)) return;
            resolveStalePending(inv);
            if (inv.c(SFPaperdollConstants$LayerTypes.LAYER_AMMUNITION) != null) return;
            fill(inv, "draw", 0, 0);
        } catch (Throwable t) {
            failures++;
            log("beforeUnsheathe failed: " + t);
        }
    }

    /** jua.a(dao) / jua.a(chw) at every return: a bow just attached with an empty ammo slot -> fill; ammo attached -> remember. */
    public static void afterMove(jua inv, Object msg) {
        if (!on() || INSIDE.get() != null || msg == null) return;
        try {
            SFGUID g = msg instanceof dao ? ((dao) msg).Mb : msg instanceof chw ? ((chw) msg).Mb : null;
            if (g == null || !inv.lZ(g)) return;
            buk it = inv.e(g);
            if (it == null || !it.Xa()) return;
            if (it.zr() == SFPaperdollConstants$LayerTypes.LAYER_AMMUNITION) {
                st(inv).lastType = it.br();
                return;
            }
            if (it.zr() != SFPaperdollConstants$LayerTypes.LAYER_WEAPON || !isBow(it)) return;
            resolveStalePending(inv);
            if (inv.c(SFPaperdollConstants$LayerTypes.LAYER_AMMUNITION) != null) return;
            fill(inv, "bow equipped", 0, msg instanceof dao ? 1 : 0);   // a dao ends the bow move session, which is still open here
        } catch (Throwable t) {
            failures++;
            log("afterMove failed: " + t);
        }
    }

    /**
     * Replaces jua.b(buk, Z, Z)'s call of the bow sheathe a(bow, Z, Z, Z) that runs when the ammunition leaves the slot
     * while the bow is drawn. Returns what the sheathe would return (true when the bow is kept drawn).
     */
    public static boolean sheatheForAmmoDetach(jua inv, buk bow, boolean a, boolean b, boolean c) {
        DfAutoAmmoHost host = (DfAutoAmmoHost) inv;
        if (!on() || INSIDE.get() != null) return host.dfAutoAmmoSheathe(bow, a, b, c);
        buk ammo = null;
        try {
            ammo = inv.c(SFPaperdollConstants$LayerTypes.LAYER_AMMUNITION);
            if (ammo != null && ammo.eo() <= 0) {
                // the last arrow of the slot stack was fired: the stack is being removed (gxu.c -> removeInventoryItem)
                State s = st(inv);
                s.lastType = ammo.br();
                if (!busy(inv, null, 0)) {
                    buk same = pick(inv, ammo.br(), true);
                    if (same != null) {
                        s.pendingConsumed = ammo.getGUID();
                        s.pendingType = ammo.br();
                        s.pendingKeepDrawn = true;
                        s.pendingAt = System.currentTimeMillis();
                        keptDrawn++;
                        log("slot stack " + ammo.getGUID() + " " + name(ammo.br()) + " empty while firing: bow " + bow.getGUID()
                                + " stays drawn, refill from " + same.getGUID() + " x" + same.eo());
                        return true;
                    }
                    if (pick(inv, ammo.br(), false) != null) {
                        s.pendingConsumed = ammo.getGUID();
                        s.pendingType = ammo.br();
                        s.pendingKeepDrawn = false;
                        s.pendingAt = System.currentTimeMillis();
                        log("slot stack " + ammo.getGUID() + " " + name(ammo.br()) + " empty: only another arrow type left - bow sheathed, slot refilled");
                    }
                }
            }
        } catch (Throwable t) {
            failures++;
            log("sheatheForAmmoDetach failed: " + t);
        }
        return host.dfAutoAmmoSheathe(bow, a, b, c);
    }

    /** jua.iw(guid) end (performItemRemoval notified the clients): refill decided by sheatheForAmmoDetach. */
    public static void afterRemoved(jua inv, SFGUID removed) {
        if (!on() || INSIDE.get() != null || removed == null) return;
        State s;
        synchronized (DfAutoAmmo.class) { s = STATES.get(inv); }
        if (s == null || s.pendingConsumed == null || !same(s.pendingConsumed, removed)) return;
        boolean keep = s.pendingKeepDrawn;
        int type = s.pendingType;
        s.pendingConsumed = null;
        boolean ok = false;
        try {
            if (inv.c(SFPaperdollConstants$LayerTypes.LAYER_AMMUNITION) == null) {
                ok = fill(inv, keep ? "refill (bow kept drawn)" : "refill", keep ? -type : type, 0) != null;
                if (ok) refills++;
            }
        } catch (Throwable t) {
            failures++;
            log("afterRemoved refill failed: " + t);
        }
        if (!ok && keep) safetySheathe(inv, "refill failed");
    }

    // =================================================================== core

    /**
     * Fills the empty ammunition slot. type > 0: prefer that type; type < 0: ONLY type -type (the bow stays drawn);
     * 0: the last used type, else the largest stack. ownSessions: transaction sessions of the caller itself that are still
     * open (1 for the bow move whose handler calls us). Returns the attached stack or null.
     */
    static buk fill(jua inv, String why, int type, int ownSessions) {
        if (busy(inv, why, ownSessions)) return null;
        State s = st(inv);
        buk pick;
        if (type < 0) pick = pick(inv, -type, true);
        else pick = pick(inv, type > 0 ? type : s.lastType, false);
        if (pick == null) {
            log(why + ": no movable arrows for " + inv.getGUID());
            return null;
        }
        long before = countArrows(inv);
        int q0 = pick.eo();
        SFGUID from = pick.rL();
        boolean ok;
        INSIDE.set(Boolean.TRUE);
        try {
            ok = inv.a(pick, 0, true, false);
        } finally {
            INSIDE.remove();
        }
        if (!ok || !pick.Xa() || pick.zr() != SFPaperdollConstants$LayerTypes.LAYER_AMMUNITION) {
            failures++;
            log(why + ": attach of " + pick.getGUID() + " " + name(pick.br()) + " x" + q0 + " refused by the inventory");
            return null;
        }
        fills++;
        s.lastType = pick.br();
        int merged = 0, mergedQty = 0;
        if (MERGE) {
            for (buk o : candidates(inv, pick.br())) {
                if (merged >= MAX_MERGE) break;
                if (o == pick) continue;
                int q = o.eo();
                if (q <= 0) continue;
                if (!inv.A(o.getGUID(), q)) continue;          // source first: it is gone before the target grows
                try {
                    increase.invoke(inv, pick, q);
                } catch (Throwable t) {
                    // cannot happen with a resolved private method; logged loudly because q arrows would be lost
                    failures++;
                    auditErrors++;
                    log("MERGE FAILED after removing " + q + " " + name(pick.br()) + " from " + o.getGUID() + ": " + t);
                    break;
                }
                merged++;
                mergedQty += q;
            }
            merges += merged;
            mergedArrows += mergedQty;
        }
        long after = countArrows(inv);
        if (after != before) auditErrors++;
        log(why + ": " + inv.getGUID() + " ammo slot <- " + pick.getGUID() + " " + name(pick.br()) + " x" + q0 + " (from container " + from + ")"
                + (merged > 0 ? " + merged " + merged + " stack(s) x" + mergedQty + " = x" + pick.eo() : "")
                + "; arrows before=" + before + " after=" + after + (after == before ? " conserved" : " AUDIT MISMATCH"));
        return pick;
    }

    /** A bow left drawn with an empty slot (refill impossible) gets the original sheathe. */
    static void safetySheathe(jua inv, String why) {
        try {
            buk bow = inv.c(SFPaperdollConstants$LayerTypes.LAYER_WEAPON);
            if (bow != null && isBow(bow) && bow.Xc() && inv.c(SFPaperdollConstants$LayerTypes.LAYER_AMMUNITION) == null) {
                ((DfAutoAmmoHost) inv).dfAutoAmmoSheathe(bow, true, false, false);
                log(why + ": bow " + bow.getGUID() + " sheathed (original rule)");
            }
        } catch (Throwable t) {
            failures++;
            log("safety sheathe failed: " + t);
        }
    }

    /** A refill that never happened (the removal did not reach iw) is resolved at the next hook call. */
    static void resolveStalePending(jua inv) {
        State s;
        synchronized (DfAutoAmmo.class) { s = STATES.get(inv); }
        if (s == null || s.pendingConsumed == null) return;
        if (System.currentTimeMillis() - s.pendingAt < PENDING_MS && inv.lZ(s.pendingConsumed)) return;
        boolean keep = s.pendingKeepDrawn;
        s.pendingConsumed = null;
        if (keep) safetySheathe(inv, "stale refill");
    }

    /** true = do not touch this inventory now. */
    static boolean busy(jua inv, String why, int ownSessions) {
        String r = null;
        try {
            if (!inv.isServerObject()) r = "not a server inventory";
            else if (inv.ccX() == null || inv.ccW() == null) r = "not initialised";
            else if (inv.ccX().bnq()) r = "inventory system lock";
            else if (inv.ccW().apg() == null) r = "no paperdoll container";
            else {
                czu owner = inv.fGQ;
                if (!(owner instanceof drx)) r = "owner is not a creature";
                else {
                    exn mgr = ((drx) owner).eR();
                    if (mgr == null) r = "no inventory manager";
                    else if (!mgr.bro) r = "inventory operations disabled";
                    else if (mgr instanceof fba) {
                        Object q = moveQueue.get(mgr);
                        if (q instanceof Collection && !((Collection) q).isEmpty()) r = "move request queued";
                        else {
                            iop t = ((fba) mgr).aLP();
                            Object m = t == null ? null : sessions.get(t);
                            if (m instanceof Map && ((Map) m).size() > ownSessions) r = "transaction in progress";
                        }
                    }
                }
            }
        } catch (Throwable t) {
            r = "check failed: " + t;
        }
        if (r != null) {
            skippedBusy++;
            if (why != null) log(why + ": skipped for " + inv.getGUID() + " (" + r + ")");
            return true;
        }
        return false;
    }

    /** The stack to attach: of type `type` (when > 0) first, else / then the largest compatible stack. */
    static buk pick(jua inv, int type, boolean onlyThatType) {
        buk best = null, bestOfType = null;
        for (buk b : candidates(inv, 0)) {
            if (type > 0 && b.br() == type && (bestOfType == null || b.eo() > bestOfType.eo())) bestOfType = b;
            if (best == null || b.eo() > best.eo()) best = b;
        }
        if (bestOfType != null) return bestOfType;
        return onlyThatType ? null : best;
    }

    /** Backpack arrow stacks that may be moved now (type 0 = every compatible type). */
    static List<buk> candidates(jua inv, int type) {
        List<buk> out = new ArrayList<buk>();
        int arrows = arrows();
        if (arrows <= 0) return out;
        har locks = inv.ccX();
        for (Object o : inv.ccW().aoX().values()) {
            aji n = (aji) o;
            if (!(n.xA() instanceof buk)) continue;
            buk b = (buk) n.xA();
            if (type > 0 && b.br() != type) continue;
            if (!compatible(b.br()) || b.zr() != SFPaperdollConstants$LayerTypes.LAYER_AMMUNITION) continue;
            if (b.Xa() || b.Xb() || b.eo() <= 0) continue;
            if (!inBackpack(n)) continue;
            // har.ix: neither the stack, anything under it nor any container above it holds an item lock (a pending trade /
            // bank / loot / split / move transaction locks its items). A lock on a SIBLING (e.g. the bow whose move into
            // the paperdoll is finishing) does not block this stack.
            if (b.rL() == null || !locks.ix(b.getGUID())) continue;
            out.add(b);
        }
        return out;
    }

    static boolean compatible(int type) {
        int arrows = arrows();
        if (arrows <= 0 || type <= 0) return false;
        try {
            if (!hsj.bvJ().isDescendant(type, arrows) || type == arrows) return false;
            if (lft.Km(type)) return false;                                  // protected: AntiTank, natural ammo ...
            int anti = lft.kZY;
            if (anti > 0 && (type == anti || hsj.bvJ().isDescendant(type, anti))) return false;
            return flies(type);                                              // [archery faithful] a missile entry exists
        } catch (Throwable t) {
            return false;
        }
    }

    private static final Map<Integer, Boolean> FLIES = new java.util.HashMap<Integer, Boolean>();
    private static int sheathType = -2;

    /** [archery faithful 2026-10-29] Does ammo `type` fly: is there a missile info keyed (any skill, type) - htv.ResourceType - and
     *  is it not the Sheath Arrow (r_Arrow_02)? Before the missile infos are loaded (empty map) only the Sheath Arrow is refused. */
    static boolean flies(int type) {
        synchronized (FLIES) {
            Boolean known = FLIES.get(Integer.valueOf(type));
            if (known != null) return known.booleanValue();
            if (sheathType == -2) { int t = -1; try { t = hsj.bvJ().getType("r_Arrow_02"); } catch (Throwable ignored) { } sheathType = t > 0 ? t : -1; }
            Map<?, ?> missiles = null;
            try { missiles = hsj.bvT(); } catch (Throwable ignored) { }
            if (missiles == null || missiles.isEmpty()) return type != sheathType;   // not decided yet: not cached
            boolean f = type != sheathType && hasMissile(missiles.keySet(), type);
            FLIES.put(Integer.valueOf(type), Boolean.valueOf(f));
            if (!f) {
                String name = String.valueOf(type) + (type == sheathType ? " (r_Arrow_02 Sheath Arrow)" : "");
                try { dkh.c(3, "DfAutoAmmo", "ammo type " + name + " has no missile entry (it fires nothing): never auto-loaded"); } catch (Throwable ignored) { }
            }
            return f;
        }
    }

    /** True when one of the missile info keys (htv: SkillType, ResourceType) is for ammo `type`. */
    static boolean hasMissile(Collection<?> keys, int type) {
        for (Object k : keys) if (k instanceof htv && ((htv) k).ResourceType == type) return true;
        return false;
    }

    /** Not inside the paperdoll, enchantment or dynamic (trade / loot) container. */
    static boolean inBackpack(aji n) {
        aji p = n.xy();
        int guard = 0;
        while (p != null && guard++ < 16) {
            Object x = p.xA();
            if (x instanceof ewq || x instanceof lnh || x instanceof lbi) return false;
            p = p.xy();
        }
        return true;
    }

    static boolean isBow(buk b) {
        try {
            return SFInventoryConstants$WeaponTypes.getWeaponType(b.br()) == SFInventoryConstants$WeaponTypes.BOW;
        } catch (Throwable t) {
            return false;
        }
    }

    /** Every r_Arrows item of the inventory (backpack, paperdoll, bags), summed quantity. */
    public static long countArrows(jua inv) {
        int arrows = arrows();
        long n = 0;
        if (arrows <= 0) return -1;
        for (Object o : inv.ccW().aoX().values()) {
            aji a = (aji) o;
            if (!(a.xA() instanceof buk)) continue;
            buk b = (buk) a.xA();
            if (hsj.bvJ().isDescendant(b.br(), arrows)) n += b.eo();
        }
        return n;
    }

    static boolean same(SFGUID a, SFGUID b) {
        return a.getObjectSpaceGUID() == b.getObjectSpaceGUID() && a.getObjectGUID() == b.getObjectGUID();
    }

    static String name(int type) {
        try { return hsj.bvJ().getName(type); } catch (Throwable t) { return "res " + type; }
    }

    public static String report() {
        return "autoAmmo: " + (on() ? "on" : "OFF") + " fills=" + fills + " refills=" + refills + " keptDrawn=" + keptDrawn + " merges=" + merges
                + " (x" + mergedArrows + ") skippedBusy=" + skippedBusy + " failures=" + failures + " auditErrors=" + auditErrors;
    }
}
