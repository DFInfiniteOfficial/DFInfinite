/**
 * Glue between the chat input and the admin window.
 *
 * Typed text reaches the chat system through kxi.rd(): a line starting with '/' loses the slash and is handed to
 * amh.d(text, null, activeChatView), which sends it as a khd (2308) message to the chat command manager (jmd at
 * bvd.cXN) on the game logic thread; jmd parses it and dispatches an evi (2309) to the registered proxy.
 * The override of amh.d() calls intercept() first: "admin" toggles the window and is not forwarded.
 * The window sends its commands through send(), i.e. the SAME amh.d() call the chat input makes, so parsing,
 * access-level gating and the chat replies stay the game's.
 */
public final class DfAdminHook {
    private static DfAdminWindow window;
    private static bcs owner;
    /** The chat view id of the window the user typed /admin in; command replies are routed to it. */
    private static String chatView = "";

    private DfAdminHook() {}

    /** Called by amh.d() with the slash-less line. Returns true when the line was consumed. */
    public static boolean intercept(amh gui, String text, String view) {
        if (text == null) return false;
        String t = text.trim().toLowerCase();
        if (!(t.equals("admin") || t.equals("adminmenu") || t.equals("admin_menu"))) return false;
        try {
            if (view != null) chatView = view;
            toggle(gui);
        } catch (Throwable e) {
            dkh.c(5, "AdminMenu", "could not open the admin window: " + e);
            dkh.log("AdminMenu", e);
        }
        return true;
    }

    public static void toggle(amh gui) {
        bcs ud = gui.cM();
        if (ud == null) {
            dkh.c(5, "AdminMenu", "GUI not built yet");
            return;
        }
        // staff only (admin_menu.md 12): a Player (level 0) gets a note, never the window; unknown level / standalone: open
        try {
            if (!hip.bqA() && hip.acL != null && dfadmin.Tiers.of(hip.acL.ordinal()) == dfadmin.Tiers.PLAYER
                    && (window == null || !window.aGQ())) {
                dfadmin.LogTap.note("the admin window is for staff (Support, GM, Admin)");
                dkh.c(4, "AdminMenu", "/admin: the admin window is for staff (Support, GM, Admin)");
                return;
            }
        } catch (Throwable t) {
            // level unknown: open as before (the server gates every command anyway)
        }
        if (window == null || owner != ud || !window.isAlive()) {
            window = new DfAdminWindow(ud);
            owner = ud;
        }
        if (window.aGQ()) {
            window.hA(false);
        } else {
            window.hA(true);
        }
    }

    /** Send a command line (no leading slash) exactly like the chat input does for "/line". */
    public static void send(String line) {
        if (line == null) return;
        String l = line.trim();
        if (l.startsWith("/")) l = l.substring(1).trim();
        if (l.length() == 0) return;
        amh gui = amh.aHw;
        if (gui == null) {
            dkh.c(5, "AdminMenu", "no GUI to send through");
            return;
        }
        dfadmin.LogTap.note("sent: /" + l);
        gui.d(l, null, chatView == null ? "" : chatView);
    }

    public static String chatView() {
        return chatView;
    }
}
