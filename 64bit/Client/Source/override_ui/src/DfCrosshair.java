// override_ui (crosshair, 2026-10-23, Source/notes/crosshair.md): the crosshair settings of the logged-in character,
// their file and the /crosshair command.
//
//   * prefs: what the HUD (DfCrosshairHud) draws and the window (DfUiCrosshairWindow) edits. Every change bumps
//     version (the HUD redraws on its next frame) and schedules a save 0.8 s later.
//   * file: dfcrosshair.xml in the character's folder (%APPDATA%\Darkfall\Character\<n>\<id>\, the same place and the
//     same native reader / writer as gui_persistence.xml), through DfPrefsIO: the previous good file is kept as .bak,
//     the new one is read back after writing, per server; a damaged file is kept as .corrupt and the .bak is used.
//     Loaded on the HUD's first frame of each login (the character's folder is known by then).
//   * /crosshair            opens / closes the window
//     /crosshair <code>     uses a share code for the crosshair being edited (all weapons, or the current weapon's)
//     /crosshair reset      back to the game's own crosshair
public final class DfCrosshair {
    static final String FILE = "dfcrosshair.xml";
    static final long SAVE_DELAY_MS = 800L;

    static DfCrosshairPrefs prefs = new DfCrosshairPrefs();
    /** bumped on every change (the HUD compares it each frame) */
    static int version = 1;
    private static String loadedFor;
    private static boolean loadedOnce;
    private static long saveDue;
    /** the weapon slot the HUD shows right now (MELEE / BOW / MAGIC), for "/crosshair <code>" with Each weapon */
    static int liveSlot = DfCrosshairPrefs.MELEE;

    private DfCrosshair() {
    }

    static void changed() {
        version++;
        saveDue = System.currentTimeMillis() + SAVE_DELAY_MS;
    }

    // ---- load / save ---------------------------------------------------------------------------------------------------

    /** a new HUD (a new login): load again on its first frame */
    static void newSession() {
        loadedOnce = false;
    }

    /** the HUD's frame: load once per login (the login key changes with every login) */
    static void ensureLoaded() {
        String key = hip.OO == null ? "" : hip.OO;
        if (loadedOnce && key.equals(loadedFor)) return;
        loadedOnce = true;
        loadedFor = key;
        saveDue = 0L;                     // never write one character's settings into the next one's folder
        load();
        version++;
    }

    static void load() {
        try {
            DfPrefsIO.Loaded l = DfPrefsIO.load(FILE, new DfPrefsIO.Parser() {
                public Object parse(byte[] data) throws Exception {
                    DfCrosshairPrefs p = DfCrosshairPrefs.read(new String(data, "UTF-8"));
                    if (p == null) throw new IllegalArgumentException("not a complete crosshair file");
                    return p;
                }
            });
            if (l != null && l.tree instanceof DfCrosshairPrefs) {
                prefs = (DfCrosshairPrefs) l.tree;
                dkh.c(3, "DfCrosshair", "crosshair settings loaded from " + l.from + ": " + summary());
            } else {
                prefs = new DfCrosshairPrefs();
                dkh.c(3, "DfCrosshair", "no crosshair settings for this character yet: the game's own crosshair");
            }
        } catch (Throwable t) {
            prefs = new DfCrosshairPrefs();
            dkh.c(4, "DfCrosshair", "crosshair settings could not be read (" + t + "): the game's own crosshair");
        }
    }

    /** the HUD's frame: write a pending change */
    static void tick(long now) {
        if (saveDue != 0L && now >= saveDue) save();
    }

    /** logout / the window closes: write a pending change now */
    static void flush() {
        if (saveDue != 0L) save();
    }

    static boolean save() {
        saveDue = 0L;
        if (!loadedOnce) return false;    // nothing loaded yet: there is no character folder to write to
        try {
            boolean ok = DfPrefsIO.write(FILE, prefs.write().getBytes("UTF-8"));
            if (!ok) dkh.c(4, "DfCrosshair", "crosshair settings were not saved (" + FILE + ")");
            return ok;
        } catch (Throwable t) {
            dkh.c(4, "DfCrosshair", "saving the crosshair settings failed: " + t);
            return false;
        }
    }

    static String summary() {
        DfCrosshairPrefs p = prefs;
        if (!p.perWeapon) return DfCrosshairProfile.NAME[p.profiles[0].style];
        return "melee " + DfCrosshairProfile.NAME[p.profiles[1].style] + ", bow " + DfCrosshairProfile.NAME[p.profiles[2].style]
                + ", magic " + DfCrosshairProfile.NAME[p.profiles[3].style];
    }

    // ---- /crosshair ----------------------------------------------------------------------------------------------------

    static boolean isCommand(String line) {
        if (line == null) return false;
        String t = line.trim().toLowerCase();
        return t.equals("crosshair") || t.startsWith("crosshair ") || t.equals("xhair") || t.startsWith("xhair ");
    }

    /** amh.d: the chat command (without the slash); true = handled */
    static boolean command(bcs ud, String line) {
        if (!isCommand(line) || ud == null) return false;
        try {
            String t = line.trim();
            int sp = t.indexOf(' ');
            String arg = sp < 0 ? "" : t.substring(sp + 1).trim();
            if (arg.length() == 0) {
                DfUiCrosshairWindow.toggle(ud);
            } else if (arg.equalsIgnoreCase("reset")) {
                prefs = new DfCrosshairPrefs();
                changed();
                DfUiCrosshairWindow.show(ud, "Back to the game's own crosshair.", false);
            } else {
                DfCrosshairProfile p = DfCrosshairProfile.decode(arg);
                if (p == null) {
                    DfUiCrosshairWindow.show(ud, "That is not a crosshair code (they start with DF1-).", true);
                } else {
                    int slot = prefs.perWeapon ? liveSlot : DfCrosshairPrefs.ALL;
                    prefs.profiles[slot] = p;
                    changed();
                    DfUiCrosshairWindow.showSlot(ud, slot, "Code used: " + DfCrosshairProfile.NAME[p.style]
                            + (slot == DfCrosshairPrefs.ALL ? "" : " for " + DfCrosshairPrefs.MODE_NAMES[slot].toLowerCase()) + ".");
                }
            }
        } catch (Throwable th) {
            dkh.c(4, "DfCrosshair", "/crosshair: " + th);
        }
        return true;
    }

    // ---- clipboard (the game's own debug tools use the AWT clipboard the same way) -------------------------------------

    static boolean copy(String text) {
        try {
            java.awt.datatransfer.Clipboard c = java.awt.Toolkit.getDefaultToolkit().getSystemClipboard();
            c.setContents(new java.awt.datatransfer.StringSelection(text), null);
            return true;
        } catch (Throwable t) {
            dkh.c(4, "DfCrosshair", "clipboard copy failed: " + t);
            return false;
        }
    }

    static String paste() {
        try {
            java.awt.datatransfer.Clipboard c = java.awt.Toolkit.getDefaultToolkit().getSystemClipboard();
            Object o = c.getData(java.awt.datatransfer.DataFlavor.stringFlavor);
            return o == null ? null : o.toString();
        } catch (Throwable t) {
            dkh.c(4, "DfCrosshair", "clipboard paste failed: " + t);
            return null;
        }
    }
}
