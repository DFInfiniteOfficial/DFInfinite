// override_ui (2026-10-23, Source/notes/actionbar_pairs_parry.md): the action bar is saved within ~1.5 s of a change,
// not only on a clean exit. Owner: "players spend hours perfecting their bars".
//
// Before this, the game wrote both files only when the GUI shut down (amh.ah() -> amh.a(OUTPUT) for
// gui_manager_persistence.xml = the slots, lxf; amh.zJ() -> kns.a(OUTPUT) for gui_persistence.xml = the windows, incl.
// the bar's switches) - a crash or a killed client lost every change of the session.
//
// request() (called by every user change: drops, swaps, clears, list / pair edits, Action Bar Settings, the bar's own
// buttons) arms a timer; the GUI's frame tick writes both files through exactly the game's exit path once no change came
// for DELAY_MS (debounce). Same writer, same file names, same content as an exit save.
// The write itself is DfPrefsSave's (atomic, .bak fallback on load, Source/notes/settings_persistence.md); the old
// <name>_backup.xml copy is gone (it read the shared file and could pick up another server's bar).
public final class DfUiBarSave {
    static final long DELAY_MS = 1500L;
    static final String SLOTS = "gui_manager_persistence";
    static final String WINDOWS = "gui_persistence";

    private static long due;
    private static boolean hooked;
    private static hnf hookedOn;
    private static int saves;
    private static final hcz TICK = new hcz() {
        public void w() {
            DfUiBarSave.tick();
        }
    };

    private DfUiBarSave() {
    }

    /** something the player set up changed: save soon (debounced) */
    public static void request() {
        due = System.currentTimeMillis() + DELAY_MS;
        try {
            amh a = amh.aHw;
            if (a == null) return;
            kns k = a.zB();
            if (k == null) return;
            if (hooked && hookedOn == k) return;
            // [audit3 L2-20] hooked on a GUI that is gone (re-created on a level load within the debounce): that kns never
            // ticks again, so drop the old hook and schedule on the current one - else every later save was skipped
            if (hooked) unhook();
            k.JP.aun().a(true, TICK);
            hookedOn = k;
            hooked = true;
        } catch (Throwable t) {
            dkh.c(4, "DfUiBarSave", "cannot schedule the save: " + t);
        }
    }

    static void tick() {
        if (System.currentTimeMillis() < due) return;
        unhook();
        saveNow();
    }

    private static void unhook() {
        if (!hooked) return;
        hooked = false;
        try {
            hookedOn.JP.aun().a(false, TICK);
        } catch (Throwable t) {
            // the GUI is going away; the exit save follows
        }
        hookedOn = null;
    }

    /** write the bar's files now through DfPrefsSave (atomic temp + rename, .bak / .pre-update.bak kept, only files
     *  whose content changed) - 2026-10-23 settings persistence, Source/notes/settings_persistence.md */
    public static void saveNow() {
        DfPrefsSave.saveNow();
        saves++;
        dkh.c(3, "DfUiBarSave", "action bar save " + saves + " of this session (DfPrefsSave)");
    }
}
