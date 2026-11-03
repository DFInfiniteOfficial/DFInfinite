/**
 * Glue between the chat input and the admin window.
 *
 * Typed text reaches the chat system through kxi.rd(): a line starting with '/' loses the slash and is handed to
 * amh.d(text, null, activeChatView), which sends it as a khd (2308) message to the chat command manager (jmd at
 * bvd.cXN) on the game logic thread; jmd parses it and dispatches an evi (2309) to the registered proxy.
 * The override of amh.d() calls intercept() first: "admin" toggles the window and is not forwarded.
 * The window sends its commands through send(), i.e. the SAME amh.d() call the chat input makes, so parsing,
 * access-level gating and the chat replies stay the game's.
 *
 * [one client 2026-10-31] The admin window ships in every client (one client, one set of Java files). It is shown only to
 * staff: the account's access level the server sends (hip.acL, SFPlayerAccessLevelType ordinal: Support 1, GM 15, Admin 16)
 * or the standalone client. A Player (0) or a level not known yet gets a note, never the window; a window that is open
 * closes by itself when the level drops (FRAME). The server re-checks every command the window sends.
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
        // staff only (admin_menu.md 12; one client 2026-10-31): a Player (level 0) or an unknown level gets a note, never the window
        if (!staff() && (window == null || !window.aGQ())) {
            String why = levelKnown() ? "the admin window is for staff (Support, GM, Admin)"
                    : "the admin window opens once your access level is known - enter the world first";
            dfadmin.LogTap.note(why);
            dkh.c(4, "AdminMenu", "/admin: " + why);
            return;
        }
        if (window == null || owner != ud || !window.isAlive()) {
            window = new DfAdminWindow(ud);
            owner = ud;
        }
        if (window.aGQ()) {
            window.hA(false);
        } else {
            window.hA(true);
            // [2026-10-31] as the bank / Auction House: straight into the cursor / GUI mode (bcs.c), mouse look back when it closes (FRAME)
            if (window.aGQ() && !ud.IY()) {
                ud.c(true, true);
                guiByUs = true;
            }
        }
    }

    private static boolean guiByUs;

    /** every frame: the window went away (Esc, X, /admin, access) while we had switched the cursor on - back to mouse look */
    private static void guiBack() {
        if (!guiByUs) return;
        DfAdminWindow w = window;
        if (w != null && w.aGQ()) return;
        guiByUs = false;
        try {
            if (owner != null && owner.IY()) owner.c(false, true);
        } catch (Throwable t) {
            DfAdminSafe.log("gui mode", t);
        }
    }

    /** the account's access level is known (or the standalone client, where every command is allowed) */
    public static boolean levelKnown() {
        try {
            return hip.bqA() || hip.acL != null;
        } catch (Throwable t) {
            return false;
        }
    }

    /** staff = Support (1) and above by the access level the server sent, or the standalone client; unknown level = not staff */
    public static boolean staff() {
        try {
            if (hip.bqA()) return true;
            return hip.acL != null && dfadmin.Tiers.of(hip.acL.ordinal()) >= dfadmin.Tiers.SUPPORT;
        } catch (Throwable t) {
            return false;
        }
    }

    /** every frame (DfUiChatRoute.adminFrame, run by DfUiVoiceHud): the window closes when the account is not staff (any more),
     *  then the GM-only local tools (DfAdminEnv: fly key, control file; reset when the character is not GM / Admin) */
    public static final Runnable FRAME = new Runnable() {
        public void run() {
            try {
                DfAdminWindow w = window;
                if (w != null && w.aGQ() && !staff()) {
                    w.hA(false);
                    dfadmin.LogTap.note("the admin window closed: the account is not staff");
                }
                guiBack();
            } catch (Throwable t) {
                DfAdminSafe.log("admin access check", t);
            }
            try {
                DfAdminEnv.FRAME.run();
            } catch (Throwable t) {
                DfAdminSafe.log("admin env frame", t);
            }
        }
    };

    /** Send a command line (no leading slash) exactly like the chat input does for "/line". */
    public static void send(String line) {
        if (line == null) return;
        String l = line.trim();
        if (l.startsWith("/")) l = l.substring(1).trim();
        if (l.length() == 0) return;
        if (!staff()) {                          // the window is staff-only; the server re-checks every command anyway
            dfadmin.LogTap.note("not sent (the account is not staff): /" + l);
            return;
        }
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
