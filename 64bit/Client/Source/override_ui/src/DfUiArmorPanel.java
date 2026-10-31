// override_ui (paperdoll protections / penalties, 2026-10-22, Source/notes/ui_overhaul.md 6e; owner: "The paperdoll needs
// a clickable Expand at the bottom that, when clicked, expands out the details of the player's armor penalties and
// protections. This should also update in real time as the player changes armor pieces").
//
// The bar + panel at the bottom of the Paperdoll window (DfUiPaperdollWindow). The numbers are the game's own: the
// character's stat values the Character stats window (iss / cro) shows, kept by the client in kwk.kOi - Arrow,
// Bludgeoning, Piercing, Slashing, Impact, Acid, Arcane, Cold, Fire, Holy, Lightning, Unholy, Malediction, Mental,
// Infliction (protections) and Melee, Archery, Magic, Encumbrance (armour penalties / load). The server computes them
// (attribute ids 1680 .. 6416, "WayToTrack.Specially") and sends them on request (kwk.chJ, message ase) and with every
// PLAYER_STATS_UPDATE; each value has a change event (iya.gO) that this panel listens to. While the panel is open it
// also asks for fresh values every 1.5 s (chJ) so a swapped piece shows up at once.
// Colours: the value as the game colours it (below / above the character's base: kcc.keD / keE); the change since the
// last swap (all changes within 0.8 s count as one swap) in green (better) / red (worse) - for penalties and
// encumbrance a higher number is worse. Expanded / collapsed is remembered per character (DfLayout scope).
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import spenefett.gui.framework.components.controls.SFControlButton$Mode;
import spenefett.util.SFColorRGBA;
import spenefett.util.SFPoint;
import spenefett.util.SFSize;

public final class DfUiArmorPanel
extends alc {
    public static final int BAR_H = 26;
    public static final int ROW_H = 13;
    public static final String[][] LEFT = {
        {"#Physical"}, {"Slashing"}, {"Piercing"}, {"Bludgeoning"}, {"Arrow"}, {"Impact"},
        {"#Magic"}, {"Fire"}, {"Cold"}, {"Lightning"}, {"Acid"}, {"Arcane"}, {"Holy"}, {"Unholy"}};
    public static final String[][] RIGHT = {
        {"Melee"}, {"Archery"}, {"Magic"}, {"Encumbrance"}, {"#Other protections"}, {"Malediction"}, {"Mental"}, {"Infliction"}};
    /** penalty-like lines: a higher value is worse */
    public static final String[] WORSE_WHEN_HIGHER = {"Melee", "Archery", "Magic", "Encumbrance"};
    public static final int PANEL_H = 34 + 14 * ROW_H + 10;

    static boolean expanded = false;
    static final Map lastValue = new HashMap();
    static final Map delta = new HashMap();
    static long lastChange;

    private final bcs ud;
    private final DfAdminSkin sk;
    private final DfUiPaperdollWindow win;
    private final List hints = new ArrayList();
    private final Map values = new HashMap();         // name -> dck (value)
    private final Map deltas = new HashMap();         // name -> dck (change)
    private final List hooked = new ArrayList();
    private boolean Initialized;
    private boolean polling;
    private long nextAsk;
    private final hcz onToggle = new hcz() {
        public void w() {
            DfUiArmorPanel.this.toggle();
        }
    };
    private final hcz onChange = new hcz() {
        public void w() {
            DfUiArmorPanel.this.changed();
        }
    };
    private final hcz onFrame = new hcz() {
        public void w() {
            DfUiArmorPanel.this.frame();
        }
    };

    DfUiArmorPanel(bcs ud, DfUiPaperdollWindow win, SFPoint pos, int width) {
        super(ud, null, pos, new SFSize(width, BAR_H + (expanded ? PANEL_H : 0)));
        this.ud = ud;
        this.win = win;
        this.sk = new DfAdminSkin(ud);
    }

    static int height() {
        return BAR_H + (expanded ? PANEL_H : 0);
    }

    // ---- lifecycle ------------------------------------------------------------------------------------------------------

    @Override
    protected void A() {
        super.A();
        this.Initialized = true;
        this.build();
        this.hook(true);
    }

    @Override
    protected void B() {
        this.hook(false);
        super.B();
        this.Initialized = false;
    }

    private void hook(boolean on) {
        if (on) {
            try {
                String[][][] cols = {LEFT, RIGHT};
                for (int c = 0; c < 2; c++) {
                    for (int i = 0; i < cols[c].length; i++) {
                        String n = cols[c][i][0];
                        if (n.startsWith("#")) continue;
                        iya v = this.ud.cN().aHN.kOi.hx(n);
                        if (v != null) {
                            v.gO().a(true, this.onChange);
                            this.hooked.add(v);
                        }
                    }
                }
            } catch (Throwable t) {
                dkh.c(4, "DfUiArmorPanel", "listen: " + t);
            }
        } else {
            for (int i = 0; i < this.hooked.size(); i++) {
                try {
                    ((iya)this.hooked.get(i)).gO().a(false, this.onChange);
                } catch (Throwable t) {
                    // gone
                }
            }
            this.hooked.clear();
        }
        this.poll(on && expanded);
    }

    private void poll(boolean on) {
        if (on == this.polling) return;
        this.polling = on;
        try {
            this.ud.JP.aun().a(on, this.onFrame);
        } catch (Throwable t) {
            this.polling = false;
        }
    }

    /** while open: ask the server for fresh values every 1.5 s (the reply fires the change events) */
    private void frame() {
        long now = System.currentTimeMillis();
        if (now < this.nextAsk) return;
        this.nextAsk = now + 1500L;
        try {
            this.ud.cN().aHN.chJ();
        } catch (Throwable t) {
            // not in the world yet
        }
    }

    private void toggle() {
        expanded = !expanded;
        this.poll(expanded);
        if (expanded) this.nextAsk = 0L;
        this.win.dfPanelResized();
        this.build();
    }

    // ---- values ---------------------------------------------------------------------------------------------------------

    static float value(bcs ud, String name) {
        try {
            iya v = ud.cN().aHN.kOi.hx(name);
            return v instanceof iqv ? ((iqv)v).getValue() : Float.NaN;
        } catch (Throwable t) {
            return Float.NaN;
        }
    }

    static float base(bcs ud, String name) {
        try {
            iya v = ud.cN().aHN.kOh.hx(name);
            return v instanceof iqv ? ((iqv)v).getValue() : Float.NaN;
        } catch (Throwable t) {
            return Float.NaN;
        }
    }

    static boolean worseWhenHigher(String name) {
        for (int i = 0; i < WORSE_WHEN_HIGHER.length; i++) if (WORSE_WHEN_HIGHER[i].equals(name)) return true;
        return false;
    }

    /**
     * Pure bookkeeping of the change since the last swap (the simulator tests it): a new value for name at time now;
     * changes within 0.8 s of each other belong to one swap, a later change starts a new swap (old changes cleared).
     */
    public static void record(String name, float v, long now) {
        Float old = (Float)lastValue.get(name);
        if (now - lastChange > 800L) delta.clear();
        if (old != null && Math.abs(v - old.floatValue()) > 0.005f) {
            Float had = (Float)delta.get(name);
            delta.put(name, new Float((had == null ? 0f : had.floatValue()) + v - old.floatValue()));
            lastChange = now;
        }
        lastValue.put(name, new Float(v));
    }

    public static float changeOf(String name) {
        Float d = (Float)delta.get(name);
        return d == null ? 0f : d.floatValue();
    }

    private void changed() {
        long now = System.currentTimeMillis();
        String[][][] cols = {LEFT, RIGHT};
        for (int c = 0; c < 2; c++) {
            for (int i = 0; i < cols[c].length; i++) {
                String n = cols[c][i][0];
                if (n.startsWith("#")) continue;
                float v = value(this.ud, n);
                if (!Float.isNaN(v)) record(n, v, now);
            }
        }
        this.refreshTexts();
    }

    private void refreshTexts() {
        for (java.util.Iterator it = this.values.keySet().iterator(); it.hasNext();) {
            String n = (String)it.next();
            float v = value(this.ud, n);
            float b = base(this.ud, n);
            dck lab = (dck)this.values.get(n);
            lab.D(Float.isNaN(v) ? "-" : new jhx(v).h());
            SFColorRGBA col = SFColorRGBA.COLORSHIFT_NEUTRAL;
            if (!Float.isNaN(v) && !Float.isNaN(b)) {
                if (v < b - 0.01f) col = this.ud.byg.keD;
                else if (v > b + 0.01f) col = this.ud.byg.keE;
            }
            lab.b(col);
            dck dl = (dck)this.deltas.get(n);
            float d = changeOf(n);
            if (Math.abs(d) < 0.005f) {
                dl.D("");
            } else {
                boolean worse = worseWhenHigher(n) ? d > 0 : d < 0;
                dl.D((d > 0 ? "+" : "") + new jhx(d).h());
                dl.a(DfAdminSkin.text(10, 700, worse ? new SFColorRGBA(0.99f, 0.65f, 0.65f, 1f) : new SFColorRGBA(0.53f, 0.94f, 0.67f, 1f), true));
            }
        }
    }

    // ---- building -------------------------------------------------------------------------------------------------------

    private void build() {
        if (!this.Initialized) return;
        List kids = new ArrayList(this.yk());
        for (int i = 0; i < kids.size(); i++) ((eqi)kids.get(i)).remove();
        this.hints.clear();
        this.values.clear();
        this.deltas.clear();
        int w = this.getWidth();
        this.e(new SFSize(w, height()));
        ids bar = new ids(this.ud, null, SFPoint.ZERO, new SFSize(w, height()), this.sk.flatWindow);
        this.c(bar);
        bua b = new bua(this.ud, null, new SFPoint(2, 2), new SFSize(w - 4, BAR_H - 4), SFControlButton$Mode.Click, this.sk.btnSecondaryBar,
                "Protections & armour penalties  " + (expanded ? "^" : "v"));
        b.eB().a(true, this.onToggle);
        this.c(b);
        this.hint(b, new String[]{"Protections & armour penalties", expanded ? "Click to fold the details away." : "Click to show your protections and",
            expanded ? "" : "armour penalties - they follow every piece you put on."});
        if (!expanded) return;
        int cw = w / 2;
        String[][][] cols = {LEFT, RIGHT};
        String[] titles = {"Protections", "Armor penalties"};
        for (int c = 0; c < 2; c++) {
            int x = 8 + c * cw;
            int y = BAR_H + 6;
            this.text(x, y, cw - 10, 18, DfAdminSkin.text(13, 700, DfUiTheme.TEXT, false), titles[c]);
            y += 20;
            for (int i = 0; i < cols[c].length; i++) {
                String n = cols[c][i][0];
                if (n.startsWith("#")) {
                    this.text(x, y, cw - 10, ROW_H, DfAdminSkin.text(10, 700, DfUiTheme.TEXT_ACCENT, false), n.substring(1));
                    y += ROW_H;
                    continue;
                }
                dck name = this.text(x + 6, y, cw - 50, ROW_H, DfAdminSkin.text(11, 400, DfUiTheme.TEXT_DIM, false), n);
                this.hint(name, tip(n));
                dck val = this.text(x + cw - 86, y, 44, ROW_H, DfAdminSkin.text(11, 700, DfUiTheme.TEXT, true), "");
                dck dl = this.text(x + cw - 44, y, 34, ROW_H, DfAdminSkin.text(10, 700, DfUiTheme.TEXT, true), "");
                this.values.put(n, val);
                this.deltas.put(n, dl);
                y += ROW_H;
            }
            if (c == 1) {
                y += 6;
                dck note = new dck(this.ud, null, new SFPoint(x, y), new SFSize(cw - 14, 44), DfAdminSkin.textWrap(10, 400, DfUiTheme.TEXT_MUTED),
                        "Change since your last armour swap: green better, red worse.");
                this.c(note);
            }
        }
        this.refreshTexts();
    }

    /** plain words for every line (the game's own category names; it does not say more about them) */
    static String[] tip(String n) {
        String what;
        if (n.equals("Slashing")) what = "Less damage from slashing hits (swords, axes).";
        else if (n.equals("Piercing")) what = "Less damage from piercing hits (daggers, spears).";
        else if (n.equals("Bludgeoning")) what = "Less damage from blunt hits (maces, clubs, fists).";
        else if (n.equals("Arrow")) what = "Less damage from arrows and bolts.";
        else if (n.equals("Impact")) what = "Less damage from impact damage.";
        else if (n.equals("Melee")) what = "How much your armour hinders melee fighting.";
        else if (n.equals("Archery")) what = "How much your armour hinders archery.";
        else if (n.equals("Magic")) what = "How much your armour hinders spell casting.";
        else if (n.equals("Encumbrance")) what = "How heavily loaded you are (armour and pack).";
        else if (n.equals("Malediction") || n.equals("Mental") || n.equals("Infliction")) what = "Protection against " + n.toLowerCase() + " effects.";
        else what = "Less damage from " + n.toLowerCase() + " damage (spells, effects).";
        return new String[]{n + (worseWhenHigher(n) ? " penalty" : " protection"), what,
            worseWhenHigher(n) ? "Lower is better." : "Higher is better.", "The game's own value, as in Character stats."};
    }

    private void hint(eqi c, String[] lines) {
        this.hints.add(c);
        this.hints.add(lines);
    }

    /** the window's hover hints (DfUiPaperdollWindow.cK) */
    String[] hintAt(eqi window, SFPoint p) {
        for (int i = 0; i + 1 < this.hints.size(); i += 2) {
            eqi c = (eqi)this.hints.get(i);
            try {
                if (c.isInitialized() && c.contains(c.b(window, p))) return (String[])this.hints.get(i + 1);
            } catch (Throwable t) {
                // removed
            }
        }
        return null;
    }

    private dck text(int x, int y, int w, int h, evp style, String t) {
        dck l = new dck(this.ud, null, new SFPoint(x, y), new SFSize(Math.max(1, w), h), style, t);
        this.c(l);
        return l;
    }
}
