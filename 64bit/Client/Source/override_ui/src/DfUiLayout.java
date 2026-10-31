// override_ui (default layout, 2026-10-22, Source/notes/ui_overhaul.md 6d; owner: "players can move it around if they
// like, but they should have this cleanly organised interface when they first join, and the client should remember all
// the settings and UI placement/layout so the next time they load in it is as they left it").
//
// The default layout, anchored to the screen so it works from 1280 x 720 to 4K:
//   main menu bar   top centre                  compass        centred under the menu bar
//   minimap         top-right corner            chat (System is a tab of it)   bottom-left corner
//   action bar      bottom centre (1 bar, 10 x 1, 44 px, set 1)    description (the target's name / info, the small
//                                                                   panel; DESCRIPTION, 200 x 100)  bottom-right corner
// Applied (a) the first time a character logs in - the game found no gui_persistence.xml for it (bcs.b, per character
// under %APPDATA%\Darkfall\Character\<shard>\<character>\) - and (b) on the chat command /resetui. Everything else is
// the game's own persistence (window position anchored to the nearest screen edge, size, open state, opacity, chat
// windows / tabs / filters, the action bar's keys, the options), saved per character at logout / exit.
// Centred windows: the game stores a position as the distance to the nearest edge, which loses "centred" on another
// resolution; the menu bar, compass and action bar remember whether they were centred (keys DfLayout/Center*) and are
// centred again after a load and after a resolution change.
import java.lang.reflect.Field;
import java.util.Collection;
import java.util.Iterator;
import spenefett.util.SFPersistence;
import spenefett.util.SFPoint;
import spenefett.util.SFSize;

public final class DfUiLayout {
    public static final int M = 8;               // gap to the screen edges
    public static final int CENTER_TOLERANCE = 6;
    public static final String[] CENTRED = {"MAIN_MENU", "COMPASS", "HOTBAR"};
    /** indices of plan(): */
    public static final int MENU = 0, COMPASS = 1, MINIMAP = 2, CHAT = 3, HOTBAR = 4, DESCRIPTION = 5;

    static boolean pendingDefault;
    /** the minimap window's saved size already includes the recall strip (DfUiMinimapWindow) */
    static boolean minimapBar;
    /** the minimap's saved size has been grown by the recall strip (second, fixed version) */
    static boolean minimapStrip;
    /** the world map's layers (DfUiMapData bits) and whether its legend is open (ui_overhaul 6g) */
    static int worldMapLayers = DfUiMapData.DEFAULT_LAYERS;
    static boolean worldMapLegend = true;
    static boolean pendingRecentre;
    static final boolean[] centred = {true, true, true};
    private static hcz tick;
    private static int frames;

    private DfUiLayout() {
    }

    // ---- pure geometry (the simulator checks it for many screen sizes) -----------------------------------------------

    /**
     * Positions of the six windows for a W x H client area. sizes[i] = {w, h} in the order MENU, COMPASS, MINIMAP, CHAT,
     * HOTBAR, DESCRIPTION. Returns {x, y, w, h} per window (the chat may get narrower so it never reaches the action bar;
     * the minimap / description move below / above their neighbour when the screen is too narrow for both in a row).
     */
    public static int[][] plan(int W, int H, int[][] sizes) {
        int[][] r = new int[6][4];
        for (int i = 0; i < 6; i++) {
            r[i][2] = sizes[i][0];
            r[i][3] = sizes[i][1];
        }
        r[MENU][0] = (W - r[MENU][2]) / 2;
        r[MENU][1] = 0;
        r[COMPASS][0] = (W - r[COMPASS][2]) / 2;
        r[COMPASS][1] = r[MENU][3] + 4;
        r[MINIMAP][0] = W - r[MINIMAP][2] - M;
        r[MINIMAP][1] = M;
        if (r[MINIMAP][0] < r[MENU][0] + r[MENU][2] + M) r[MINIMAP][1] = r[MENU][3] + 4;     // narrow: under the menu bar
        r[HOTBAR][0] = (W - r[HOTBAR][2]) / 2;
        r[HOTBAR][1] = H - r[HOTBAR][3] - M;
        int side = r[HOTBAR][0] - 2 * M;                                                     // room left of the action bar
        r[CHAT][2] = Math.max(240, Math.min(r[CHAT][2], side));
        r[CHAT][0] = M;
        r[CHAT][1] = H - r[CHAT][3] - M;
        r[DESCRIPTION][0] = W - r[DESCRIPTION][2] - M;
        r[DESCRIPTION][1] = H - r[DESCRIPTION][3] - M;
        if (r[DESCRIPTION][0] < r[HOTBAR][0] + r[HOTBAR][2] + M) {                           // narrow: above the action bar
            r[DESCRIPTION][1] = r[HOTBAR][1] - r[DESCRIPTION][3] - M;
        }
        if (r[CHAT][0] + r[CHAT][2] > r[HOTBAR][0] - M) {                                    // still too narrow: chat above
            r[CHAT][1] = r[HOTBAR][1] - r[CHAT][3] - M;
        }
        return r;
    }

    public static boolean isCentred(int x, int w, int W) {
        return Math.abs(x + w / 2 - W / 2) <= CENTER_TOLERANCE;
    }

    // ---- hooks ---------------------------------------------------------------------------------------------------------

    /** bcs.b(INPUT): the layout file was read (loaded = false: none yet for this character -> the default layout) */
    static void loaded(bcs ud, boolean loaded) {
        if (!loaded) {
            pendingDefault = true;
            dkh.c(3, "DfUiLayout", "no saved layout for this character: the default layout is applied once the windows are up");
        } else {
            pendingRecentre = true;
        }
        start(ud);
    }

    /** bcs.persistentPersist: scope DfLayout - which windows were centred */
    static void persist(bcs ud, SFPersistence p) {
        if (p.isWriting()) {
            for (int i = 0; i < CENTRED.length; i++) {
                egc w = window(ud, CENTRED[i]);
                if (w != null) centred[i] = isCentred(w.aFX().X, w.getWidth(), ud.iqK.getWidth());
            }
        }
        DfUiArmorPanel.expanded = p.persist("PaperdollExpanded", DfUiArmorPanel.expanded);   // ui_overhaul 6e
        minimapBar = p.persist("MinimapBar", minimapBar);                                     // ui_overhaul 6f
        minimapStrip = p.persist("MinimapStrip2", minimapStrip);
        worldMapLayers = p.persist("WorldMapLayers", worldMapLayers);                         // ui_overhaul 6g
        worldMapLegend = p.persist("WorldMapLegend", worldMapLegend);
        boolean layers6h = p.persist("WorldMapLayersShare", p.isReading() ? false : true);          // ui_overhaul 6h
        if (p.isReading() && !layers6h) worldMapLayers |= DfUiMapData.NEW_LAYERS_6H;
        // third-person aim (Source/notes/third_person_aim.md): Options > Input switches; a file without them reads OFF
        DfAim.bow = p.persist("ThirdPersonBow", p.isReading() ? false : DfAim.bow);
        DfAim.magic = p.persist("ThirdPersonMagic", p.isReading() ? false : DfAim.magic);
        DfAim.shoulderLeft = p.persist("ShoulderLeft", p.isReading() ? false : DfAim.shoulderLeft);   // section 9: right by default
        DfAim.shoulderAmount = Math.max(0, Math.min(3, p.persist("ShoulderOffset", p.isReading() ? 2 : DfAim.shoulderAmount)));   // Medium by default
        if (p.isReading()) DfAim.reapply();
        // hold to attack (Source/notes/combat_fluidity.md 9): Options > Input "Hold to keep attacking"; absent = ON
        DfHoldAttack.on = p.persist("HoldToAttack", p.isReading() ? DfHoldAttack.DEF_ON : DfHoldAttack.on);
        // field of view (Source/notes/fov.md): Options > Video; 0 = original, else horizontal degrees; absent = 0
        int fov = p.persist("FieldOfView", p.isReading() ? 0 : DfFov.hfov);
        if (p.isReading()) DfFov.loaded(fov);
        int v = p.persist("Version", p.isReading() ? 0 : 1);
        if (p.isReading() && v == 0) {                       // a layout saved before this version: nothing is moved
            for (int i = 0; i < CENTRED.length; i++) centred[i] = false;
            return;
        }
        for (int i = 0; i < CENTRED.length; i++) centred[i] = p.persist("Center" + i, centred[i]);
    }

    public static boolean isResetCommand(String cmd) {
        String c = cmd == null ? "" : cmd.trim().toLowerCase();
        return c.equals("resetui") || c.equals("reset_ui") || c.equals("resetlayout");
    }

    /** the chat command /resetui (amh.d) */
    static boolean intercept(bcs ud, String cmd) {
        if (!isResetCommand(cmd)) return false;
        DfUiModeHud.resetPosition();                          // the game-mode match strip back to its default place too
        pendingDefault = true;
        start(ud);
        return true;
    }

    /** the screen size changed (bcs.a): keep the centred windows centred */
    static void resized(bcs ud, boolean[] wasCentred) {
        for (int i = 0; i < CENTRED.length; i++) {
            if (wasCentred[i]) centre(ud, CENTRED[i]);
        }
    }

    static boolean[] centredNow(bcs ud) {
        boolean[] b = new boolean[CENTRED.length];
        for (int i = 0; i < CENTRED.length; i++) {
            egc w = window(ud, CENTRED[i]);
            b[i] = w != null && isCentred(w.aFX().X, w.getWidth(), ud.iqK.getWidth());
        }
        return b;
    }

    private static void start(final bcs ud) {
        if (tick != null) return;
        frames = 0;
        tick = new hcz() {
            public void w() {
                DfUiLayout.frame(ud);
            }
        };
        ud.JP.aun().a(true, tick);
    }

    /** a few frames after the load (the windows open from their factories meanwhile), then once */
    static void frame(bcs ud) {
        frames++;
        boolean ready = window(ud, "MAIN_MENU") != null && window(ud, "HOTBAR") != null;
        if (!ready && frames < 600) return;                                           // up to ~10 s
        if (frames < 30) return;                                                      // let the factories settle
        try {
            if (pendingDefault) {
                applyDefault(ud);
            } else if (pendingRecentre) {
                for (int i = 0; i < CENTRED.length; i++) if (centred[i]) centre(ud, CENTRED[i]);
            }
        } catch (Throwable t) {
            dkh.c(4, "DfUiLayout", "layout: " + t);
        }
        pendingDefault = false;
        pendingRecentre = false;
        ud.JP.aun().a(false, tick);
        tick = null;
    }

    // ---- applying ------------------------------------------------------------------------------------------------------

    static eqn factory(bcs ud, String name) {
        Collection all = ud.dfFactories();
        for (Iterator it = all.iterator(); it.hasNext();) {
            eqn f = (eqn)it.next();
            if (name.equals(f.buq)) return f;
        }
        return null;
    }

    static egc window(bcs ud, String name) {
        eqn f = factory(ud, name);
        return f != null && f.aGQ() ? f.aGP() : null;
    }

    static void centre(bcs ud, String name) {
        egc w = window(ud, name);
        if (w == null) return;
        int W = ud.iqK.getWidth();
        w.x(new SFPoint(Math.max(0, (W - w.getWidth()) / 2), w.aFX().Y));
    }

    static egc open(bcs ud, String name) {
        eqn f = factory(ud, name);
        if (f == null) return null;
        if (!f.aGQ()) f.hA(true);
        return f.aGQ() ? f.aGP() : null;
    }

    static egc chatWindow(bcs ud) {
        try {
            kxi k = ud.bAB.aEE.v("chat");
            if (!k.aGQ()) k.setVisible(true);
            Field f = kxi.class.getDeclaredField("kPb");
            f.setAccessible(true);
            return (egc)f.get(k);
        } catch (Throwable t) {
            dkh.c(4, "DfUiLayout", "chat window: " + t);
            return null;
        }
    }

    static void applyDefault(bcs ud) {
        DfUiHotbar bar = DfUiHotbar.activeBar();
        if (bar == null) {
            open(ud, "HOTBAR");
            bar = DfUiHotbar.activeBar();
        }
        if (bar != null) bar.layoutDefaults();                                   // 1 bar, 10 x 1, 44 px, set 1
        egc[] w = {open(ud, "MAIN_MENU"), open(ud, "COMPASS"), open(ud, "MINIMAP"), chatWindow(ud), open(ud, "HOTBAR"), open(ud, "DESCRIPTION")};
        int[][] sizes = new int[6][2];
        for (int i = 0; i < 6; i++) {
            sizes[i][0] = w[i] == null ? 0 : w[i].getWidth();
            sizes[i][1] = w[i] == null ? 0 : w[i].getHeight();
        }
        int W = ud.iqK.getWidth(), H = ud.iqK.getHeight();
        int[][] r = plan(W, H, sizes);
        for (int i = 0; i < 6; i++) {
            if (w[i] == null) continue;
            if (r[i][2] != sizes[i][0] || r[i][3] != sizes[i][1]) w[i].e(new SFSize(r[i][2], r[i][3]));
            w[i].x(new SFPoint(r[i][0], r[i][1]));
        }
        for (int i = 0; i < centred.length; i++) centred[i] = true;
        dkh.c(3, "DfUiLayout", "default layout applied for " + W + " x " + H);
        DfUiHotbar.sayActive("Default layout applied - drag any window where you like; /resetui brings this back", false);
    }
}
