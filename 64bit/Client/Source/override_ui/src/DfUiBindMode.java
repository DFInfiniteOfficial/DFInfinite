// override_ui (action bar step 2, Source/notes/actionbar_roa_comparison.md): hover-to-bind. While the mode is on, the
// player points at a slot and presses any key or mouse button (with Shift / Ctrl / Alt): that key becomes the slot's own
// binding, the game action Gui_Hotbar_Col_<set>_Row_<slot> (fti.gSw[set][slot]) that fires that slot from any set.
// Esc ends the mode, Backspace / Delete clear the slot's binding.
// Action Bar Settings (2026-10-22): the owner is a DfUiBindTarget - the bar (hover-to-bind) or the settings window
// ("Set key..." on the slot picked in its picture, one key and done). Only one owner at a time; a new owner ends the old.
//
// Capture is the game's own: the Options binding prompt (fav/bxh) switches the input bridge to raw delivery
// (amh.cP(true)) and subscribes to amh.aIy, which hands every key / button event (fef: key, pressed) and axis event (hbx)
// to the single subscriber; modifiers are tracked from their own press/release events, like bxh does.
//
// Writing the bind: bcs.bAv (lzf) is the GUI's live binding table - the Options window edits the same object. Its
// change event goes through bcs.bAV (cmc) -> amh.c(table) -> message dku to the input module, which applies the table and
// saves it per character in input_persistence.xml, exactly as an Options rebind does. lzf.a(action, key) already moves a
// key away from the action that held it; we read the old owner first so the player is told where it came from.
// A few actions are never taken away (they would lock the player out): GUI mode toggle/enter, chat mode, the
// trigger/attack button, logout and the movement keys; pressing one of those keys reports the clash instead.
import java.util.EnumSet;
import spenefett.input.framework.action.SFModifierOfAction;

public final class DfUiBindMode {
    static final String[] PROTECTED = {"Gui_GuiMode_Toggle", "Gui_GuiMode_Enter", "Gui_ChatMode_Toggle", "Gui_Logout",
        "a_Trigger_Current_Item", "a_Run_Forward", "a_Run_Backward", "a_Run_Left", "a_Run_Right", "a_Jump"};

    private static DfUiBindTarget owner;
    private static amh game;
    private static final EnumSet MODS = EnumSet.noneOf(SFModifierOfAction.class);
    private static final aps LISTENER = new aps() {
        public void l(Object o) {
            DfUiBindMode.event(o);
        }
    };

    private DfUiBindMode() {
    }

    public static boolean isActive() {
        return owner != null;
    }

    /** true while this target owns the capture */
    public static boolean ownedBy(Object t) {
        return owner != null && owner == t;
    }

    /** start the mode for this target; false (and a message) if another key prompt already owns the raw input */
    static boolean enter(DfUiBindTarget t, amh a, String hint) {
        if (owner == t) return true;
        if (owner != null) exit();
        if (amh.v(a) != null) {
            t.bindStatus("Close the Options key prompt first", true);
            return false;
        }
        MODS.clear();
        a.cP(true);
        a.aIy.a(true, LISTENER);
        owner = t;
        game = a;
        t.bindStatus(hint, false);
        return true;
    }

    static void exit() {
        if (owner == null) return;
        DfUiBindTarget bar = owner;
        try {
            game.aIy.a(false, LISTENER);
            game.cP(false);
        } catch (Throwable t) {
            dkh.c(4, "DfUiBindMode", "leaving bind mode: " + t);
        }
        owner = null;
        game = null;
        MODS.clear();
        bar.bindEnded();
    }

    static boolean isProtected(String action) {
        for (int i = 0; i < PROTECTED.length; i++) if (PROTECTED[i].equals(action)) return true;
        return false;
    }

    static void event(Object o) {
        DfUiBindTarget bar = owner;
        if (bar == null) return;
        try {
            if (o instanceof hbx) {
                bar.bindStatus("The mouse wheel is an axis; it cannot fire one slot", true);
                return;
            }
            if (!(o instanceof fef)) return;
            fef e = (fef)o;
            jav keys = game.baK;
            SFModifierOfAction m = keys.a(e.fYn);
            if (m != null) {                                   // Shift / Ctrl / Alt: remember, never bind alone
                if (e.fYo) MODS.add(m); else MODS.remove(m);
                return;
            }
            if (!e.fYo) return;                                // act on the press
            String name = e.fYn.getName();
            if ("ESCAPE".equals(name)) {
                exit();
                return;
            }
            boolean clear = "BACK".equals(name) || "DELETE".equals(name);
            bar.bindKey(clear ? null : new lmh(keys, e.fYn, EnumSet.copyOf(MODS)));
        } catch (Throwable t) {
            dkh.c(4, "DfUiBindMode", "bind event: " + t);
        }
    }

    /**
     * Apply a bind for the slot (set col, slot row): key null = clear. Returns the message for the player.
     * table = bcs.bAv. Pure decision logic is in decide() (tested headless by the simulator).
     */
    static String apply(lzf table, int col, int row, lmh key) {
        bet action = fti.gSw[col][row];
        String slot = "Set " + (col + 1) + ", slot " + DfUiKeys.key(String.valueOf((row + 1) % 10));
        if (key == null) {
            if (table.e(action) == null) return slot + " has no key of its own";
            table.a(action, (lmh)null);
            return slot + ": key cleared";
        }
        String label = DfUiKeys.label(key.aqY());
        bet holder = table.b(key);
        String verdict = decide(holder == null ? null : holder.Name, action.Name);
        if ("same".equals(verdict)) return label + " already fires " + slot;
        if ("refuse".equals(verdict)) return label + " is " + holder.KQ().h() + " - change it in Options first";
        table.a(action, key);                                  // lzf moves the key away from its old holder
        return "moved".equals(verdict) ? label + " -> " + slot + " (taken from " + holder.KQ().h() + ")" : label + " -> " + slot;
    }

    /** "new" (key was free), "moved" (taken from another action), "same", or "refuse" (a protected action holds it) */
    public static String decide(String holder, String target) {
        if (holder == null) return "new";
        if (holder.equals(target)) return "same";
        if (isProtected(holder)) return "refuse";
        return "moved";
    }
}
