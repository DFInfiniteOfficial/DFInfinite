// override_ui [bank tabs 2026-10-31, Research/Notes/BANK_TABS_DESIGN.md]: quick moves between open inventories, done with the game's
// OWN move request (amh.a: the same request a drag and drop sends), so the server checks every move as usual (ownership, loot rights,
// criminal flags, weight, the bank's room).
//  - shift+click an item: backpack -> the open bank (its selected tab), else an open loot window / container; anything else -> backpack.
//    A stackable item goes onto a stack of the same type there, else to the first free spot.
//  - double-click an item in a loot window: into the backpack.
//  - Loot all (DfUiLootWindow): every item of the loot window into the backpack, one request every 120 ms.
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Iterator;
import java.util.LinkedList;
import java.util.List;
import java.util.Set;
import spenefett.gamelogic.framework.object.inventory.SFInventoryConstants$InventoryType;
import spenefett.input.framework.winmsg.SFKeyModifier;
import spenefett.util.SFPoint;
import spenefett.util.SFSize;

public final class DfUiQuick {
    private DfUiQuick() {
    }

    static Field modifiers;

    /** the GUI root's held modifier keys (grc.oG) */
    static boolean shiftDown(Object ud) {
        try {
            if (modifiers == null) {
                Field f = grc.class.getDeclaredField("oG");
                f.setAccessible(true);
                modifiers = f;
            }
            Set s = (Set) modifiers.get(ud);
            return s != null && (s.contains(SFKeyModifier.Shift) || s.contains(SFKeyModifier.LeftShift) || s.contains(SFKeyModifier.RightShift));
        } catch (Throwable t) {
            return false;
        }
    }

    static amh gui() {
        return amh.aHw;
    }

    static eis backpack() {
        amh a = gui();
        return a == null ? null : a.aHN.kNV;
    }

    static eis bank() {
        amh a = gui();
        return a == null ? null : a.aHN.kNY;
    }

    static boolean isBackpack(eio e) {
        return e != null && e.fhC == backpack();
    }

    static boolean isBank(eio e) {
        return e != null && e.fhC == bank();
    }

    static boolean isLoot(eio e) {
        if (e == null || e.fhC == null || e.fhC.fnS == null) return false;
        String n = e.fhC.fnS.name();
        return n.startsWith("INVENTORY_LOOT") || n.indexOf("LOOTABLE") >= 0 || n.equals("INVENTORY_SHIP_FLOATING_STRONG_BOX");
    }

    /** an inventory a quick move may go to: not the paperdoll, enchanting, vendor, trade or exchange areas */
    static boolean movable(eio e) {
        if (e == null || e.fhC == null || !e.dfInitialized()) return false;
        SFInventoryConstants$InventoryType t = e.fhC.fnS;
        if (t == null) return false;
        switch (t) {
            case INVENTORY_NONE:
            case INVENTORY_CONTAINER_PAPERDOLL:
            case INVENTORY_CONTAINER_ENCHANTMENT:
            case INVENTORY_CONTAINER_EXCHANGE:
            case INVENTORY_VENDOR:
            case INVENTORY_OWNED_VENDOR:
            case INVENTORY_TRADING_OTHER:
            case INVENTORY_TRADING_OWN:
                return false;
            default:
                return true;
        }
    }

    /** the open item areas (visible windows only) */
    static List open() {
        List r = new ArrayList();
        for (int i = 0; i < eio.LIVE.size(); i++) {
            eio e = (eio) eio.LIVE.get(i);
            if (e.dfInitialized()) r.add(e);   // initialized = in a window on screen (A / B)
        }
        return r;
    }

    static eio find(boolean bank, boolean loot, boolean backpack, eio not) {
        List l = open();
        for (int i = 0; i < l.size(); i++) {
            eio e = (eio) l.get(i);
            if (e == not || !movable(e)) continue;
            if (bank && isBank(e)) return e;
            if (loot && isLoot(e)) return e;
            if (backpack && isBackpack(e)) return e;
        }
        return null;
    }

    /** backpack -> bank, else loot window, else another container; anything else -> backpack */
    static eio target(eio from) {
        if (isBackpack(from)) {
            eio t = find(true, false, false, from);
            if (t == null) t = find(false, true, false, from);
            if (t == null) {
                List l = open();
                for (int i = 0; i < l.size() && t == null; i++) {
                    eio e = (eio) l.get(i);
                    if (e != from && movable(e) && !isBackpack(e)) t = e;
                }
            }
            return t;
        }
        return find(false, false, true, from);
    }

    /** hgi.G: shift+click on an item */
    static boolean shiftClick(hgi w) {
        try {
            if (!(w.fgo instanceof clk) || !shiftDown(w.fvt)) return false;
            alc p = w.aFV();
            if (!(p instanceof eio)) return false;
            eio from = (eio) p;
            if (!movable(from)) return false;
            eio to = target(from);
            if (to == null) {
                DfUiBank.say("Open a bank, loot window or container first (shift+click moves an item there).", true);
                return true;
            }
            return move((clk) w.fgo, to);
        } catch (Throwable t) {
            log("shift+click: " + t);
            return false;
        }
    }

    /** hgi.G: a double-click on an item in a loot window loots it into the backpack */
    static boolean lootDoubleClick(hgi w) {
        try {
            if (!(w.fgo instanceof clk)) return false;
            alc p = w.aFV();
            if (!(p instanceof eio) || !isLoot((eio) p)) return false;
            eio to = find(false, false, true, (eio) p);
            if (to == null) {
                DfUiBank.say("Open your backpack to loot into it.", true);
                return true;
            }
            return move((clk) w.fgo, to);
        } catch (Throwable t) {
            log("loot double-click: " + t);
            return false;
        }
    }

    /** one item into another inventory with the game's own request: onto a stack of the same type, else to a free spot */
    static boolean move(clk c, eio to) {
        amh a = gui();
        if (a == null || c == null || to == null) return false;
        if (stackable(c)) {
            clk onto = stackOf(to, c);
            if (onto != null) {
                a.b(c, onto);   // the game's merge onto a stack (7969 ivt, what a drop onto a stack sends: fzj), not 7960 "into" the item
                return true;
            }
        }
        a.a(c, to, free(to, c), -1);
        return true;
    }

    static boolean stackable(clk c) {
        try {
            return c.agc().zu();
        } catch (Throwable t) {
            return false;
        }
    }

    /** a stack of the same type in that inventory (the visible tab only for the bank, so the item stays where the player looks) */
    static clk stackOf(eio to, clk c) {
        try {
            Collection w = to.dfWidgets();
            for (Iterator it = w.iterator(); it.hasNext();) {
                fzj z = (fzj) it.next();
                clk o = z.aZr();
                if (o != null && o != c && o.hWb.Type == c.hWb.Type && !o.abu.equals(c.abu)) return o;
            }
        } catch (Throwable t) {
            // none
        }
        return null;
    }

    /** the first free spot (left to right, top to bottom) for the item's icon among the shown widgets; null = the game picks one */
    static SFPoint free(eio to, clk c) {
        try {
            SFSize s = c.agc().kS().ang;
            int w = to.getWidth(), h = to.getHeight();
            List rects = new ArrayList();
            for (Iterator it = to.dfWidgets().iterator(); it.hasNext();) {
                fzj z = (fzj) it.next();
                SFPoint p = z.aFX();
                rects.add(new int[]{p.X, p.Y, p.X + z.getWidth(), p.Y + z.getHeight()});
            }
            for (int y = 2; y + s.H <= h; y += 6) {
                for (int x = 2; x + s.W <= w; x += 6) {
                    boolean hit = false;
                    for (int i = 0; i < rects.size() && !hit; i++) {
                        int[] r = (int[]) rects.get(i);
                        hit = x < r[2] && x + s.W > r[0] && y < r[3] && y + s.H > r[1];
                    }
                    if (!hit) return new SFPoint(x, y);
                }
            }
        } catch (Throwable t) {
            // the game places it
        }
        return null;
    }

    // ---- Loot all ----------------------------------------------------------------------------------------------------------

    static final LinkedList lootQueue = new LinkedList();   // clk
    static eio lootFrom, lootTo;
    static long lootNext;

    static void lootAll(eio from) {
        eio to = find(false, false, true, from);
        if (to == null) {
            DfUiBank.say("Open your backpack to loot into it.", true);
            return;
        }
        lootQueue.clear();
        for (Iterator it = from.fhC.arS().iterator(); it.hasNext();) {
            Object o = it.next();
            if (o instanceof clk && ((lqj) o).isConstructed()) lootQueue.add(o);
        }
        lootFrom = from;
        lootTo = to;
        lootNext = 0;
        if (lootQueue.isEmpty()) DfUiBank.say("Nothing to loot.", false);
    }

    /** every frame: one queued loot move every 120 ms while both windows stay open */
    static void frame() {
        if (lootQueue.isEmpty()) return;
        long now = System.currentTimeMillis();
        if (now < lootNext) return;
        lootNext = now + 120;
        if (lootFrom == null || lootTo == null || !lootFrom.dfInitialized() || !lootTo.dfInitialized()) {
            lootQueue.clear();
            return;
        }
        clk c = (clk) lootQueue.removeFirst();
        try {
            if (c.isConstructed() && lootFrom.fhC.arS().contains(c)) move(c, lootTo);
        } catch (Throwable t) {
            log("loot all: " + t);
        }
    }

    static void log(String s) {
        try {
            dkh.c(3, "DfBank", s);
        } catch (Throwable t) {
            System.out.println(s);
        }
    }
}
