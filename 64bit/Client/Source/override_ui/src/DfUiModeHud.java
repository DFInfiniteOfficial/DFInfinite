// override_ui (game mode protocol v1 + v1.1, 2026-10-24, Source/notes/game_mode_protocol.md 9): the generic match strip while a
// game mode's match counts down or runs and the player is on a team:
//     Team vs Team - 9:32 left                       | Champion Spawn - phase 2 of 4 - 1:40 | You are down - revive in 0:23 ...
//     Red team: 2 standing, 1 downed   Blue team: 1 standing        18 of 30 slain   ...
//     [progress bar: Champion Spawn kills / target, or the champion's health]
//     MOVE! Fireball hits here in 3 s               (a "warn" area spell, right under the strip: red when the player stands
//                                                     in it, else amber with distance and direction; also outside a match)
// The big centre texts (countdown numbers, FIGHT!, the winner) stay the server's own on-screen notifications.
// [2026-10-24, owner: "sits right in the CENTER of the screen ... players must be able to RELOCATE it"] Default place: top
// centre, under the compass (the default layout: menu bar, compass under it), clamped to the screen. In GUI (cursor) mode
// the strip can be dragged anywhere (a press on it, DfUiHudDrag); the position is kept per character (dfmodehud.xml via
// DfPrefsIO, as a fraction of the screen so it survives a resolution change) and /resetui puts it back to the default.
// Built on the HUD layer bcs.bAH (always shown, also in mouse-look), positioned in SCREEN coordinates (the layer's own
// origin is measured, not assumed); only ever built after a "[mode] hello" (DfUiMode.frame). Never shown without a mode.
import spenefett.gui.framework.components.SFComponentText$ALIGNMENT_X;
import spenefett.gui.framework.components.SFComponentText$ALIGNMENT_Y;
import spenefett.util.SFPoint;
import spenefett.util.SFSize;

public final class DfUiModeHud {
    public static final int W = 440, H = 56, PAD = 12, BAR_H = 6, WARN_H = 26, GAP = 8, FALLBACK_TOP = 110;
    static final String FILE = "dfmodehud.xml";

    private static bgs layer;
    private static DfUiOverlay border, track, fill, warnBg;
    private static DfUiHudDrag bg;
    private static DfUiText line1, line2, warn, specText;
    private static DfUiHudButton specBg;
    private static boolean shownSpec;
    public static final int SPEC_W = 360, SPEC_H = 30;
    private static boolean shown, shownBar, shownWarn;
    private static String s1 = "", s2 = "", s3 = "";
    private static int shownPct = -2, shownWarnIn = -1;
    private static long lastText;
    /** the strip's top-left in screen pixels (placed = a position is set), and the saved / dragged fraction of the screen */
    static int sx, sy;
    static boolean placed;
    static float fx = -1f, fy = -1f;
    private static String loadedFor;
    private static long saveDue;

    private DfUiModeHud() {
    }

    // ---- what it shows (pure) ---------------------------------------------------------------------------------------------

    /** should the match strip show now */
    public static boolean wanted() {
        if (!DfUiMode.active || (DfUiMode.myTeam().equals("none") && !DfUiSpectate.on)) return false;   // a spectator sees it too
        String p = DfUiMode.phase();
        return p.equals("countdown") || p.equals("fight");
    }

    /** {line1, line2, progress 0..100 or -1, warning text or null, "1" if standing in it} */
    public static Object[] content(long now, float px, float pz, boolean posKnown) {
        String[] w = DfUiMode.active ? DfUiMode.warnText(now, px, pz, posKnown) : null;
        boolean m = wanted();
        return new Object[]{m ? DfUiMode.hudText(now) : null, m ? DfUiMode.statusLine(now) : null,
            new Integer(m ? DfUiMode.champProgress() : -1), w == null ? null : w[0], w == null ? "0" : w[1]};
    }

    // ---- where it sits (pure: the simulator renders it at several screen sizes) ---------------------------------------------

    /** the default top-left for a sw x sh screen whose compass ends at compassBottom (<= 0: not known) */
    public static int[] defaultPos(int sw, int sh, int compassBottom) {
        int y = compassBottom > 0 ? compassBottom + GAP : FALLBACK_TOP;
        return clamp((sw - W) / 2, y, sw, sh);
    }

    /** a top-left kept on the screen (the whole strip + its warning line) */
    public static int[] clamp(int x, int y, int sw, int sh) {
        int h = H + BAR_H + 6 + GAP + WARN_H;
        return new int[]{Math.max(0, Math.min(x, sw - W)), Math.max(0, Math.min(y, sh - h))};
    }

    /** the top-left for a saved fraction (the strip's centre x and top y as parts of the screen) */
    public static int[] fromFraction(float fx, float fy, int sw, int sh) {
        return clamp(Math.round(fx * sw) - W / 2, Math.round(fy * sh), sw, sh);
    }

    public static String writePrefs(float fx, float fy) {
        return "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<dfmodehud version=\"1\" fx=\"" + fx + "\" fy=\"" + fy + "\"/>\n";
    }

    /** {fx, fy} from the file, or null */
    public static float[] readPrefs(String t) {
        if (t == null || t.indexOf("<dfmodehud") < 0) return null;
        if (t.indexOf(" reset=\"1\"") >= 0) return new float[]{-1f, -1f};   // /resetui: the default place
        float a = attr(t, "fx"), b = attr(t, "fy");
        if (Float.isNaN(a) || Float.isNaN(b) || a < 0f || a > 1f || b < 0f || b > 1f) return null;
        return new float[]{a, b};
    }

    static float attr(String t, String k) {
        int p = t.indexOf(" " + k + "=\"");
        if (p < 0) return Float.NaN;
        int s = p + k.length() + 3, e = t.indexOf('"', s);
        try {
            return Float.parseFloat(t.substring(s, e));
        } catch (Throwable x) {
            return Float.NaN;
        }
    }

    // ---- game glue ----------------------------------------------------------------------------------------------------------

    static void frame(long now) {
        if (saveDue != 0L && now >= saveDue) save();
        if (layer != null && stale()) drop();                     // [audit3 L2-07] the GUI was re-created (level load)
        boolean want = wanted();
        boolean anyWarn = DfUiMode.active && !DfUiMode.warns.isEmpty();
        boolean spec = DfUiSpectate.on;
        if (!want && !anyWarn && !spec && !shown && !shownWarn && !shownSpec) return;
        try {
            if (layer == null && !build()) return;
            ensureLoaded();
            if (!placed) place();
            if (spec != shownSpec) {                              // spec 9.7: the spectate pill (click = back to the character)
                specBg.ht(!spec);
                specText.ht(!spec);
                shownSpec = spec;
                layoutAt();
            }
            if (spec) specText.D(DfUiSpectate.hudText());
            if (now - lastText < 200L && want == shown) return;
            lastText = now;
            float[] p = anyWarn ? DfUiMode.myPosition() : null;
            Object[] c = content(now, p == null ? 0f : p[0], p == null ? 0f : p[2], p != null);
            int pct = ((Integer)c[2]).intValue();
            boolean bar = want && pct >= 0;
            if (want != shown) {
                bg.ht(!want);
                border.ht(!want);
                line1.ht(!want);
                line2.ht(!want);
                shown = want;
            }
            if (bar != shownBar) {
                int h = H + (bar ? BAR_H + 6 : 0);
                bg.e(new SFSize(W, h));
                border.e(new SFSize(W + 2, h + 2));
                track.ht(!bar);
                fill.ht(!bar);
                shownBar = bar;
                shownPct = -2;
                layoutAt();
            }
            if (want) {
                String a = (String)c[0], b = (String)c[1];
                if (!a.equals(s1)) line1.D(s1 = a);
                if (!b.equals(s2)) line2.D(s2 = b);
                if (bar && pct != shownPct) {
                    fill.e(new SFSize(Math.max(2, (W - 2 * PAD) * pct / 100), BAR_H));
                    fill.b(DfUiModeWindow.colour(DfUiMode.str(DfUiMode.champ, "boss", "0").equals("1") ? 0xEF4444 : 0x3B82F6));
                    shownPct = pct;
                }
            }
            String wt = (String)c[3];
            boolean wOn = wt != null;
            int wIn = "1".equals(c[4]) ? 1 : 0;
            if (wOn != shownWarn || (wOn && wIn != shownWarnIn)) {
                warnBg.ht(!wOn);
                warn.ht(!wOn);
                if (wOn) warnBg.b(DfUiModeWindow.colour(wIn == 1 ? 0x7F1D1D : 0x3B2A08));
                shownWarnIn = wIn;
                shownWarn = wOn;
                layoutAt();
            }
            if (wOn && !wt.equals(s3)) warn.D(s3 = wt);
        } catch (Throwable t) {
            dkh.c(4, "DfUiModeHud", "frame: " + t);
        }
    }

    /** the per-character position, once per login (the login key changes with every login) */
    static void ensureLoaded() {
        String key = hip.OO == null ? "" : hip.OO;
        if (key.equals(loadedFor)) return;
        loadedFor = key;
        saveDue = 0L;
        fx = fy = -1f;
        placed = false;
        try {
            DfPrefsIO.Loaded l = DfPrefsIO.load(FILE, new DfPrefsIO.Parser() {
                public Object parse(byte[] data) throws Exception {
                    float[] v = readPrefs(new String(data, "UTF-8"));
                    if (v == null) throw new IllegalArgumentException("not a match strip position");
                    return v;
                }
            });
            if (l != null && l.tree instanceof float[]) {
                fx = ((float[])l.tree)[0];
                fy = ((float[])l.tree)[1];
            }
        } catch (Throwable t) {
            dkh.c(4, "DfUiModeHud", "position not read: " + t);
        }
    }

    static void save() {
        saveDue = 0L;
        if (fx < 0f) return;
        try {
            DfPrefsIO.write(FILE, writePrefs(fx, fy).getBytes("UTF-8"));
        } catch (Throwable t) {
            dkh.c(4, "DfUiModeHud", "position not saved: " + t);
        }
    }

    static int[] screen() {
        bcs ui = (bcs)layer.fvt;
        return new int[]{ui.iqK.getWidth(), ui.iqK.getHeight()};
    }

    /** the strip's default or saved place */
    static void place() {
        int[] sc = screen();
        int[] p;
        if (fx >= 0f) {
            p = fromFraction(fx, fy, sc[0], sc[1]);
        } else {
            int cb = -1;
            try {
                egc c = DfUiLayout.window((bcs)layer.fvt, "COMPASS");
                if (c != null) cb = abs(c)[1] + c.getHeight();
            } catch (Throwable t) {
                cb = -1;
            }
            p = defaultPos(sc[0], sc[1], cb);
        }
        sx = p[0];
        sy = p[1];
        placed = true;
        layoutAt();
        int[] la = abs(layer);
        dkh.c(3, "DfUiModeHud", "match strip at " + sx + "," + sy + " on " + sc[0] + "x" + sc[1] + (fx >= 0f ? " (saved)" : " (default)") + ", layer origin " + la[0] + "," + la[1]);
    }

    /** /resetui: back to the default place (and forget the saved one) */
    static void resetPosition() {
        fx = fy = -1f;
        placed = false;
        if (layer != null) place();
        try {
            DfPrefsIO.write(FILE, "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<dfmodehud version=\"1\" reset=\"1\"/>\n".getBytes("UTF-8"));
        } catch (Throwable t) {
            // the default is used anyway until the next drag
        }
    }

    /** DfUiHudDrag: the strip dragged to a new top-left (screen pixels) */
    static void dragTo(int x, int y) {
        int[] sc = screen();
        int[] p = clamp(x, y, sc[0], sc[1]);
        sx = p[0];
        sy = p[1];
        layoutAt();
    }

    static void dragDone() {
        int[] sc = screen();
        fx = (sx + W / 2) / (float)Math.max(1, sc[0]);
        fy = sy / (float)Math.max(1, sc[1]);
        saveDue = System.currentTimeMillis() + 800L;
    }

    /** the absolute (screen) position of a component: its position plus every parent's */
    static int[] abs(eqi c) {
        int x = 0, y = 0;
        for (eqi p = c; p != null; p = p.aFV()) {
            SFPoint q = p.aFX();
            x += q.X;
            y += q.Y;
        }
        return new int[]{x, y};
    }

    /** every element at (sx, sy), in the layer's own coordinates */
    static void layoutAt() {
        if (layer == null) return;
        int[] la = abs(layer);
        int x = sx - la[0], y = sy - la[1];
        int h = H + (shownBar ? BAR_H + 6 : 0);
        border.x(new SFPoint(x - 1, y - 1));
        bg.x(new SFPoint(x, y));
        line1.x(new SFPoint(x + PAD, y + 6));
        line2.x(new SFPoint(x + PAD, y + 30));
        track.x(new SFPoint(x + PAD, y + 54));
        fill.x(new SFPoint(x + PAD, y + 54));
        int wy = y + (shown ? h + GAP : 0);
        warnBg.x(new SFPoint(x, wy));
        warn.x(new SFPoint(x + PAD, wy));
        int py = wy + (shownWarn ? WARN_H + GAP : 0);
        specBg.x(new SFPoint(x + (W - SPEC_W) / 2, py));
        specText.x(new SFPoint(x + (W - SPEC_W) / 2, py));
    }

    /** [audit3 L2-07] true when the strip's layer belongs to a GUI that is gone: the game re-creates the in-game GUI
     *  (amh / bcs) in one process on a level load (client log "in-game GUI gone"), disposing the old layer */
    static boolean stale() {
        try {
            amh a = amh.aHw;
            return a == null || (bcs)layer.fvt != a.cM();
        } catch (Throwable t) {
            return true;
        }
    }

    /** forget the old GUI's components (the old bcs disposed them); the next frame builds on the new GUI. The saved
     *  position (fx, fy) and the login key stay. */
    static void drop() {
        dkh.c(3, "DfUiModeHud", "the in-game GUI was re-created: rebuilding the match strip");
        layer = null;
        border = track = fill = warnBg = null;
        bg = null;
        line1 = line2 = warn = specText = null;
        specBg = null;
        shown = shownBar = shownWarn = shownSpec = false;
        s1 = s2 = s3 = "";
        shownPct = -2;
        shownWarnIn = -1;
        lastText = 0L;
        placed = false;
    }

    private static boolean build() {
        try {
            if (amh.aHw == null) return false;
            bcs ui = amh.aHw.cM();
            if (ui == null) return false;
            java.lang.reflect.Field f = bcs.class.getDeclaredField("bAH");
            f.setAccessible(true);
            bgs bars = (bgs)f.get(ui);
            if (bars == null) return false;
            SFPoint o = SFPoint.ZERO;
            border = new DfUiOverlay(ui, o, new SFSize(W + 2, H + 2), DfUiCityBuilder.F_BORDER);
            bg = new DfUiHudDrag(ui, o, new SFSize(W, H), DfUiCityBuilder.F_GROUND);
            line1 = new DfUiText(ui, o, new SFSize(W - 2 * PAD, 24),
                DfAdminSkin.font(17, 700), DfUiTheme.TEXT, SFComponentText$ALIGNMENT_X.CENTER, SFComponentText$ALIGNMENT_Y.MIDDLE);
            line2 = new DfUiText(ui, o, new SFSize(W - 2 * PAD, 20),
                DfAdminSkin.font(12, 600), DfUiTheme.TEXT_DIM, SFComponentText$ALIGNMENT_X.CENTER, SFComponentText$ALIGNMENT_Y.MIDDLE);
            track = new DfUiOverlay(ui, o, new SFSize(W - 2 * PAD, BAR_H), DfUiCityBuilder.F_TRACK);
            fill = new DfUiOverlay(ui, o, new SFSize(2, BAR_H), DfCrosshairView.FLAT);
            warnBg = new DfUiOverlay(ui, o, new SFSize(W, WARN_H), DfCrosshairView.FLAT);
            warn = new DfUiText(ui, o, new SFSize(W - 2 * PAD, WARN_H),
                DfAdminSkin.font(14, 700), DfUiTheme.TEXT, SFComponentText$ALIGNMENT_X.CENTER, SFComponentText$ALIGNMENT_Y.MIDDLE);
            specBg = new DfUiHudButton(ui, o, new SFSize(SPEC_W, SPEC_H), DfUiCityBuilder.F_GROUND);
            specText = new DfUiText(ui, o, new SFSize(SPEC_W, SPEC_H),
                DfAdminSkin.font(13, 700), DfUiTheme.TEXT_ACCENT, SFComponentText$ALIGNMENT_X.CENTER, SFComponentText$ALIGNMENT_Y.MIDDLE);
            eqi[] all = {border, bg, track, fill, warnBg, line1, line2, warn, specBg, specText};
            for (int i = 0; i < all.length; i++) {
                bars.c(all[i]);
                all[i].ht(true);
            }
            shown = shownBar = shownWarn = shownSpec = false;
            layer = bars;
            return true;
        } catch (Throwable t) {
            dkh.c(4, "DfUiModeHud", "build: " + t);
            return false;
        }
    }
}
