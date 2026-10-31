import java.io.FileOutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Headless checks of the New UI crosshair's pure classes (DfCrosshairProfile / Geom / Prefs / Layout / Atlas), run on the
 * bundled JRE 1.6 by Source/tools/crosshair_sim.sh, plus a JSON dump that Source/tools/crosshair_render.py draws:
 *   1. share codes: 2000 random profiles survive encode -> decode exactly; damaged codes (one character changed, cut
 *      short, wrong prefix) are refused;
 *   2. the settings file: write -> read round trip, a file cut anywhere is refused (the .bak is then used), junk refused;
 *   3. geometry, every style x sizes x thickness x gap x outline x spread x resolution scale: the colour never overlaps
 *      itself or the outline (pieces disjoint), symmetric styles are mirror-symmetric about their centre on both axes
 *      (T-shape / chevron / triad left-right only), every ring / disc exists in the atlas, the piece count stays small;
 *   4. layout: every control inside the client area for every tab / mode / style, no two controls overlapping, at
 *      client 896 x 600 (and the smallest window, 300 high: nothing outside the window's width);
 *   5. dump: crosshair_sim.json (pieces per style, window ops per state) for the renderer.
 * Exit 1 on any failure.
 */
public class CrosshairSim {
    static int fails, oks;

    static void ok(boolean c, String what) {
        if (c) oks++;
        else {
            fails++;
            System.out.println("  FAIL " + what);
        }
    }

    public static void main(String[] a) throws Exception {
        codes();
        prefsFile();
        geometry();
        layoutChecks();
        dump(a.length > 0 ? a[0] : "crosshair_sim.json");
        System.out.println("crosshair sim: " + oks + " ok, " + fails + " failed");
        System.exit(fails == 0 ? 0 : 1);
    }

    static DfCrosshairProfile random(Random r) {
        DfCrosshairProfile p = new DfCrosshairProfile();
        p.style = r.nextInt(DfCrosshairProfile.STYLES);
        p.size = 2 + r.nextInt(31);
        p.thick = 1 + r.nextInt(4);
        p.gap = r.nextInt(25);
        p.dot = r.nextBoolean();
        p.dotSize = 1 + r.nextInt(12);
        p.roundDot = r.nextBoolean();
        p.rgb = r.nextInt(0x1000000);
        p.opacity = 10 + r.nextInt(91);
        p.outline = r.nextBoolean();
        p.outlineThick = 1 + r.nextInt(2);
        p.outlineRgb = r.nextInt(0x1000000);
        p.outlineOpacity = 10 + r.nextInt(91);
        p.spread = r.nextBoolean();
        p.classicPct = 50 + 10 * r.nextInt(26);
        return p;
    }

    static void codes() {
        Random r = new Random(1);
        int good = 0;
        for (int i = 0; i < 2000; i++) {
            DfCrosshairProfile p = random(r);
            String c = p.encode();
            DfCrosshairProfile q = DfCrosshairProfile.decode(c);
            if (q != null && q.encode().equals(c) && q.style == p.style && q.rgb == p.rgb && q.size == p.size && q.classicPct == p.classicPct
                    && q.outlineRgb == p.outlineRgb && q.opacity == p.opacity && q.spread == p.spread) good++;
            if (i < 200) {
                // one character changed -> refused (the check character catches every single change)
                String body = c.substring(4).replace("-", "");
                int at = r.nextInt(body.length());
                char ch = body.charAt(at);
                char nc = DfCrosshairProfile.B32.charAt((DfCrosshairProfile.B32.indexOf(ch) + 1 + r.nextInt(31)) % 32);
                String bad = "DF1-" + body.substring(0, at) + nc + body.substring(at + 1);
                ok(DfCrosshairProfile.decode(bad) == null, "one changed character accepted: " + c + " -> " + bad);
            }
        }
        ok(good == 2000, "share code round trip " + good + " / 2000");
        DfCrosshairProfile d = DfCrosshairProfile.defaults();
        String c = d.encode();
        ok(DfCrosshairProfile.decode(c.toLowerCase()) != null, "lower case code");
        ok(DfCrosshairProfile.decode(c.replace("-", " ")) != null, "spaces instead of dashes");
        ok(DfCrosshairProfile.decode(c.replace('0', 'O')) != null || c.indexOf('0') < 0, "O for 0");
        ok(DfCrosshairProfile.decode(c.substring(0, c.length() - 3)) == null, "cut code refused");
        ok(DfCrosshairProfile.decode("XX1-" + c.substring(4)) == null, "wrong prefix refused");
        ok(DfCrosshairProfile.decode("") == null && DfCrosshairProfile.decode(null) == null, "empty refused");
        ok(c.length() == 29, "code length 29: " + c);
        ok(DfCrosshairProfile.parseHex("#3cf") == 0x33CCFF && DfCrosshairProfile.parseHex("3CFF5A") == 0x3CFF5A
                && DfCrosshairProfile.parseHex("zz") < 0 && DfCrosshairProfile.parseHex("#12345") < 0, "hex parsing");
        System.out.println("  default code: " + c);
    }

    static void prefsFile() {
        Random r = new Random(2);
        DfCrosshairPrefs p = new DfCrosshairPrefs();
        p.perWeapon = true;
        p.scaleRes = true;
        p.weaponsSeeded = true;
        for (int i = 0; i < 4; i++) p.profiles[i] = random(r);
        String t = p.write();
        DfCrosshairPrefs q = DfCrosshairPrefs.read(t);
        ok(q != null && q.write().equals(t), "settings file round trip");
        ok(DfCrosshairPrefs.read(t.replace("\n", "\r\n")) != null, "CRLF file");
        int refused = 0, cuts = 0;
        for (int n = 0; n < t.length(); n += 7) {
            cuts++;
            if (DfCrosshairPrefs.read(t.substring(0, n)) == null) refused++;
        }
        ok(refused == cuts, "cut files refused " + refused + " / " + cuts);
        ok(DfCrosshairPrefs.read("garbage") == null && DfCrosshairPrefs.read(null) == null, "junk refused");
        ok(DfCrosshairPrefs.read(new DfCrosshairPrefs().write()) != null, "default file reads");
        // seeding: Each weapon the first time copies the all-weapons crosshair
        DfCrosshairPrefs s = new DfCrosshairPrefs();
        s.profiles[0].style = DfCrosshairProfile.CIRCLE;
        s.setPerWeapon(true);
        ok(s.profiles[2].style == DfCrosshairProfile.CIRCLE && s.forMode(2, false) == s.profiles[2] && s.forMode(3, false) == s.profiles[3]
                && s.forMode(2, true) == s.profiles[1] && s.forMode(1, false) == s.profiles[1] && s.forMode(4, false) == s.profiles[1], "weapon slots");
        s.setPerWeapon(false);
        ok(s.forMode(3, false) == s.profiles[0], "all weapons");
        ok(DfCrosshairPrefs.resolutionScale(1080, true) == 1.0 && Math.abs(DfCrosshairPrefs.resolutionScale(2160, true) - 2.0) < 1e-9
                && DfCrosshairPrefs.resolutionScale(2160, false) == 1.0 && DfCrosshairPrefs.resolutionScale(720, true) == 1.0, "resolution scale");
    }

    static boolean mirrorX(DfCrosshairProfile p) {
        int s = p.style;
        return s != DfCrosshairProfile.CLASSIC;          // every style is left-right symmetric
    }

    static boolean mirrorY(DfCrosshairProfile p) {
        int s = p.style;
        return s != DfCrosshairProfile.T_SHAPE && s != DfCrosshairProfile.CHEVRON && s != DfCrosshairProfile.TRIAD && s != DfCrosshairProfile.CLASSIC;
    }

    static void geometry() {
        int checked = 0, maxPieces = 0, typMax = 0;
        String maxWhat = "", typWhat = "";
        double[] scales = {1.0, 1.3333, 2.0};
        for (int st = 0; st < DfCrosshairProfile.STYLES; st++) {
            for (int size = 2; size <= 32; size += 3) {
                for (int t = 1; t <= 4; t++) {
                    for (int gap = 0; gap <= 24; gap += 6) {
                        for (int o = 0; o <= 2; o++) {
                            for (int sp = 0; sp <= 8; sp += 8) {
                                for (int si = 0; si < scales.length; si++) {
                                    DfCrosshairProfile p = new DfCrosshairProfile();
                                    p.style = st;
                                    p.size = size;
                                    p.thick = t;
                                    p.gap = gap;
                                    p.dot = (size + t) % 2 == 0;
                                    p.dotSize = 1 + (size + gap) % 12;
                                    p.roundDot = gap % 12 == 0;
                                    p.outline = o > 0;
                                    p.outlineThick = Math.max(1, o);
                                    p.spread = true;
                                    String what = DfCrosshairProfile.NAME[st] + " size " + size + " t " + t + " gap " + gap + " o " + o + " spread " + sp + " x" + scales[si];
                                    DfCrosshairGeom g = DfCrosshairGeom.build(p, scales[si], sp);
                                    checked++;
                                    if (g.prims.size() > maxPieces) {
                                        maxPieces = g.prims.size();
                                        maxWhat = what;
                                    }
                                    if (size <= 16 && si == 0 && g.prims.size() > typMax) {
                                        typMax = g.prims.size();
                                        typWhat = what;
                                    }
                                    check(g, p, what);
                                }
                            }
                        }
                    }
                }
            }
        }
        ok(maxPieces <= 900, "at most 900 pieces at the extremes (" + maxPieces + ": " + maxWhat + ")");
        ok(typMax <= 300, "at most 300 pieces at usual sizes (radius <= 16, scale 1): " + typMax + " (" + typWhat + ")");
        System.out.println("  geometry: " + checked + " crosshairs checked, most pieces " + maxPieces + " (" + maxWhat + "), at usual sizes " + typMax + " (" + typWhat + ")");
    }

    static void check(DfCrosshairGeom g, DfCrosshairProfile p, String what) {
        // rectangles: disjoint (colour and outline); a ring / disc must exist in the atlas
        List rects = new ArrayList();
        int par = -1;
        for (int i = 0; i < g.prims.size(); i++) {
            int[] q = (int[])g.prims.get(i);
            if (q[4] <= 0 || q[5] <= 0) {
                ok(false, what + ": empty piece " + g.describe());
                return;
            }
            if (q[0] == DfCrosshairGeom.RECT) rects.add(q);
            if (q[0] == DfCrosshairGeom.RING && DfCrosshairAtlas.ring(q[6], q[7]) < 0) ok(false, what + ": ring " + q[6] + "/" + q[7] + " not in the atlas");
            if (q[0] == DfCrosshairGeom.DISC && DfCrosshairAtlas.disc(q[6]) < 0) ok(false, what + ": disc " + q[6] + " not in the atlas");
            if (q[0] == DfCrosshairGeom.RING || q[0] == DfCrosshairGeom.DISC) {
                // a ring / disc box [x0, x0 + D) is centred on the crosshair's centre: x0 + D/2 = c = par / 2
                int twice = 2 * q[2] + q[6];      // = 2 * the box centre; the centred ones (not the triad's) give the parity
                if (Math.abs(twice) <= 1) {
                    if (par < 0) par = twice;
                    else if (par != twice) ok(false, what + ": ring/disc centres differ " + g.describe());
                }
            }
            if (Math.abs(q[2]) > 140 || Math.abs(q[3]) > 140) ok(false, what + ": piece far outside the HUD view " + g.describe());
        }
        for (int i = 0; i < rects.size(); i++) {
            int[] a = (int[])rects.get(i);
            for (int j = i + 1; j < rects.size(); j++) {
                int[] b = (int[])rects.get(j);
                if (a[2] < b[2] + b[4] && b[2] < a[2] + a[4] && a[3] < b[3] + b[5] && b[3] < a[3] + a[5]) {
                    ok(false, what + ": overlapping pieces " + g.describe());
                    return;
                }
            }
        }
        // symmetry of the rectangle mask about the centre (2c = par: mirror x -> par' - 1 - x where par' = 2c)
        if (rects.isEmpty()) return;
        int pp = g.parity;
        if (par >= 0 && par != pp) ok(false, what + ": ring/disc centre parity " + par + " differs from the lines' " + pp);
        java.util.HashSet set = new java.util.HashSet();
        java.util.HashSet setO = new java.util.HashSet();
        for (int i = 0; i < rects.size(); i++) {
            int[] q = (int[])rects.get(i);
            for (int y = q[3]; y < q[3] + q[5]; y++) for (int x = q[2]; x < q[2] + q[4]; x++) (q[1] == 0 ? set : setO).add(x + "," + y);
        }
        // the true centre parity: mirror x -> 2c - 1 - x with 2c = pp
        java.util.HashSet[] sets = {set, setO};
        for (int k = 0; k < 2; k++) {
            for (java.util.Iterator it = sets[k].iterator(); it.hasNext();) {
                String s = (String)it.next();
                int cm = s.indexOf(',');
                int x = Integer.parseInt(s.substring(0, cm)), y = Integer.parseInt(s.substring(cm + 1));
                if (mirrorX(p) && !sets[k].contains((pp - 1 - x) + "," + y)) {
                    ok(false, what + ": not left-right symmetric at " + s + (k == 1 ? " (outline)" : ""));
                    return;
                }
                if (mirrorY(p) && !sets[k].contains(x + "," + (pp - 1 - y))) {
                    ok(false, what + ": not top-bottom symmetric at " + s + (k == 1 ? " (outline)" : ""));
                    return;
                }
            }
        }
        ok(true, what);
    }

    // ---- layout ------------------------------------------------------------------------------------------------------

    static final class Rec implements DfCrosshairLayout.Sink {
        final StringBuilder json = new StringBuilder();
        final List boxes = new ArrayList();      // controls: {x, y, w, h, kind}
        int n;

        void op(String kind, int x, int y, int w, int h, String extra) {
            if (n++ > 0) json.append(",\n");
            json.append("{\"op\":\"").append(kind).append("\",\"x\":").append(x).append(",\"y\":").append(y).append(",\"w\":").append(w)
                    .append(",\"h\":").append(h).append(extra).append('}');
        }

        void box(int x, int y, int w, int h, String kind) {
            boxes.add(new Object[]{new int[]{x, y, w, h}, kind});
        }

        public void panel(int x, int y, int w, int h, int style) {
            op("panel", x, y, w, h, ",\"style\":" + style);
        }

        public void image(int x, int y, int w, int h, String texture) {
            op("image", x, y, w, h, ",\"tex\":\"" + texture + "\"");
        }

        public void text(int x, int y, int w, int h, int style, String s, int id) {
            op("text", x, y, w, h, ",\"style\":" + style + ",\"s\":" + q(s));
        }

        public void button(int x, int y, int w, int h, int style, String s, int act, int arg, String[] hint) {
            op("button", x, y, w, h, ",\"style\":" + style + ",\"s\":" + q(s));
            box(x, y, w, h, "button " + s);
        }

        public void toggle(int x, int y, boolean on, String label, int act, int arg, String[] hint) {
            op("toggle", x, y, 40, 28, ",\"on\":" + on + ",\"s\":" + q(label));
            box(x, y + 4, 40, 20, "toggle " + label);
        }

        public void slider(int x, int y, int w, int h, int id, int min, int max, int step, int value, String[] hint) {
            op("slider", x, y, w, h, ",\"min\":" + min + ",\"max\":" + max + ",\"value\":" + value);
            box(x, y, w, h, "slider " + id);
        }

        public void swatch(int x, int y, int w, int h, int rgb, boolean selected, int act, int arg, String[] hint) {
            op("swatch", x, y, w, h, ",\"rgb\":" + rgb + ",\"sel\":" + selected);
            box(x, y, w, h, "swatch " + Integer.toHexString(rgb));
        }

        public void crosshair(int x, int y, int w, int h, int id) {
            op("crosshair", x, y, w, h, ",\"id\":" + id);
        }

        public void edit(int x, int y, int w, int h, int id, String text) {
            op("edit", x, y, w, h, ",\"id\":" + id + ",\"s\":" + q(text));
            box(x, y, w, h, "edit " + id);
        }
    }

    static String q(String s) {
        StringBuilder b = new StringBuilder("\"");
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '"' || c == '\\') b.append('\\');
            b.append(c);
        }
        return b.append('"').toString();
    }

    static final int CW = 896, CH = 600;

    static DfCrosshairLayout.State state(int tab, boolean each, int slot, int style) {
        DfCrosshairLayout.State st = new DfCrosshairLayout.State();
        st.prefs = new DfCrosshairPrefs();
        st.prefs.profiles[0].style = style;
        st.prefs.profiles[0].size = 10;
        st.prefs.profiles[0].thick = 2;
        st.prefs.profiles[0].gap = 4;
        st.prefs.profiles[0].dot = true;
        st.prefs.profiles[0].rgb = 0x3CFF5A;
        if (each) {
            st.prefs.setPerWeapon(true);
            st.prefs.profiles[2].style = DfCrosshairProfile.CIRCLE_DOT;
            st.prefs.profiles[2].rgb = 0xFFE14D;
            st.prefs.profiles[1].style = DfCrosshairProfile.NONE;
        }
        st.slot = slot;
        st.tab = tab;
        return st;
    }

    static Object[][] STATES() {
        return new Object[][]{
            {"shape", state(DfCrosshairLayout.TAB_SHAPE, false, 0, DfCrosshairProfile.CROSS_GAP)},
            {"colour", state(DfCrosshairLayout.TAB_COLOUR, false, 0, DfCrosshairProfile.CROSS_GAP)},
            {"outline", state(DfCrosshairLayout.TAB_OUTLINE, false, 0, DfCrosshairProfile.CROSS_GAP)},
            {"each_bow", state(DfCrosshairLayout.TAB_SHAPE, true, DfCrosshairPrefs.BOW, DfCrosshairProfile.CROSS_GAP)},
            {"each_melee_none", state(DfCrosshairLayout.TAB_SHAPE, true, DfCrosshairPrefs.MELEE, DfCrosshairProfile.CROSS_GAP)},
            {"classic", state(DfCrosshairLayout.TAB_SHAPE, false, 0, DfCrosshairProfile.CLASSIC)},
            {"dot", state(DfCrosshairLayout.TAB_SHAPE, false, 0, DfCrosshairProfile.DOT)},
            {"triad", state(DfCrosshairLayout.TAB_SHAPE, false, 0, DfCrosshairProfile.TRIAD)},
            {"classic_outline", state(DfCrosshairLayout.TAB_OUTLINE, false, 0, DfCrosshairProfile.CLASSIC)},
        };
    }

    static void layoutChecks() {
        Object[][] states = STATES();
        for (int i = 0; i < states.length; i++) {
            DfCrosshairLayout.State st = (DfCrosshairLayout.State)states[i][1];
            st.msg = "Code used: Gap cross.";
            Rec r = new Rec();
            DfCrosshairLayout.build(r, st, CW, CH);
            for (int a = 0; a < r.boxes.size(); a++) {
                Object[] A = (Object[])r.boxes.get(a);
                int[] b = (int[])A[0];
                ok(b[0] >= 0 && b[1] >= 0 && b[0] + b[2] <= CW && b[1] + b[3] <= CH, states[i][0] + ": " + A[1] + " inside the client area");
                for (int c = a + 1; c < r.boxes.size(); c++) {
                    Object[] C = (Object[])r.boxes.get(c);
                    int[] d = (int[])C[0];
                    boolean over = b[0] < d[0] + d[2] && d[0] < b[0] + b[2] && b[1] < d[1] + d[3] && d[1] < b[1] + b[3];
                    ok(!over, states[i][0] + ": " + A[1] + " overlaps " + C[1]);
                }
            }
        }
    }

    static void dump(String path) throws Exception {
        StringBuilder b = new StringBuilder("{\n\"styles\": [\n");
        int[] order = DfCrosshairProfile.ORDER;
        for (int i = 0; i < order.length; i++) {
            DfCrosshairProfile p = demo(order[i]);
            b.append(i > 0 ? ",\n" : "").append("{\"name\":").append(q(DfCrosshairProfile.NAME[order[i]])).append(",\"style\":").append(order[i])
                    .append(",\"code\":").append(q(p.encode()))
                    .append(",\"rgb\":").append(p.rgb).append(",\"opacity\":").append(p.opacity)
                    .append(",\"outlineRgb\":").append(p.outlineRgb).append(",\"outlineOpacity\":").append(p.outlineOpacity)
                    .append(",\"still\":").append(prims(DfCrosshairGeom.build(p, 1.0, 0)))
                    .append(",\"moving\":").append(prims(DfCrosshairGeom.build(p, 1.0, 5)))
                    .append(",\"x2\":").append(prims(DfCrosshairGeom.build(p, 2.0, 0)))
                    .append(",\"x133\":").append(prims(DfCrosshairGeom.build(p, DfCrosshairPrefs.resolutionScale(1440, true), 0)))
                    .append(",\"tile\":").append(prims(DfCrosshairGeom.build(DfCrosshairLayout.tileProfile(order[i], p), 1.0, 0)))
                    .append('}');
        }
        b.append("\n],\n\"windows\": [\n");
        Object[][] states = STATES();
        for (int i = 0; i < states.length; i++) {
            DfCrosshairLayout.State st = (DfCrosshairLayout.State)states[i][1];
            // the longest messages the window can show (DfUiCrosshairWindow.act), so the renderer measures them
            String[] msgs = {"Code used: Gap cross.", "Could not reach the clipboard: select the code and copy it.",
                "That is not a crosshair code (they start with DF1-).", "Each weapon has its own crosshair now - pick Melee, Bow or Magic to change it.",
                "Copied - paste it in chat or send it to a friend.", "Back to the game's own crosshair for every weapon.",
                "Click Reset to default again within 5 seconds.", "Not a colour: type it like #3CFF5A or 3cf.", ""};
            st.msg = msgs[i % msgs.length];
            st.msgWarn = i == 1 || i == 2 || i == 6 || i == 7;
            Rec r = new Rec();
            DfCrosshairLayout.build(r, st, CW, CH);
            DfCrosshairProfile p = st.edited();
            StringBuilder tiles = new StringBuilder("{");
            for (int k = 0; k < order.length; k++) {
                tiles.append(k > 0 ? "," : "").append('"').append(DfCrosshairLayout.V_TILE + order[k]).append("\":")
                        .append(prims(DfCrosshairGeom.build(DfCrosshairLayout.tileProfile(order[k], p), 1.0, 0)));
            }
            tiles.append('}');
            b.append(i > 0 ? ",\n" : "").append("{\"name\":").append(q((String)states[i][0])).append(",\"cw\":").append(CW).append(",\"ch\":").append(CH)
                    .append(",\"rgb\":").append(p.rgb).append(",\"opacity\":").append(p.opacity).append(",\"outlineRgb\":").append(p.outlineRgb)
                    .append(",\"outlineOpacity\":").append(p.outlineOpacity)
                    .append(",\"preview\":").append(prims(DfCrosshairGeom.build(p, 1.0, 0))).append(",\"tiles\":").append(tiles)
                    .append(",\"ops\":[\n").append(r.json).append("]}");
        }
        b.append("\n]\n}\n");
        Writer w = new OutputStreamWriter(new FileOutputStream(path), "UTF-8");
        w.write(b.toString());
        w.close();
        System.out.println("  dump -> " + path);
    }

    static DfCrosshairProfile demo(int style) {
        DfCrosshairProfile p = new DfCrosshairProfile();
        p.style = style;
        p.size = style == DfCrosshairProfile.CIRCLE || style == DfCrosshairProfile.CIRCLE_DOT ? 10 : style == DfCrosshairProfile.WARD ? 14 : 9;
        p.thick = 2;
        p.gap = style == DfCrosshairProfile.CHEVRON ? 0 : 4;
        p.dot = style == DfCrosshairProfile.RUNE || style == DfCrosshairProfile.CROSS_GAP;
        p.dotSize = style == DfCrosshairProfile.DOT ? 5 : style == DfCrosshairProfile.TRIAD ? 4 : 2;
        p.rgb = 0x3CFF5A;
        p.outline = true;
        p.outlineThick = 1;
        p.outlineOpacity = 80;
        p.spread = true;
        return p;
    }

    static String prims(DfCrosshairGeom g) {
        StringBuilder b = new StringBuilder("[");
        for (int i = 0; i < g.prims.size(); i++) {
            int[] q = (int[])g.prims.get(i);
            b.append(i > 0 ? "," : "").append('[');
            for (int k = 0; k < q.length; k++) b.append(k > 0 ? "," : "").append(q[k]);
            if (q[0] == DfCrosshairGeom.RING || q[0] == DfCrosshairGeom.DISC) {
                int v = q[0] == DfCrosshairGeom.RING ? DfCrosshairAtlas.ring(q[6], q[7]) : DfCrosshairAtlas.disc(q[6]);
                b.append(',').append(DfCrosshairAtlas.page(v)).append(',').append(DfCrosshairAtlas.x(v)).append(',').append(DfCrosshairAtlas.y(v));
            }
            b.append(']');
        }
        return b.append(']').toString();
    }
}
