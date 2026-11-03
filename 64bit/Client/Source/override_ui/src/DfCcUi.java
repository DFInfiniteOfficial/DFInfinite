// override_ui [character creation rework 2026-10-31]: shared pieces of the creator screens of the lobby (fna): kqk (race), dhx
// (gender), cwn (appearance). The lobby is its own GUI desktop (fna, not the in-game bcs), so only the lobby widgets are used:
// bua buttons with duq skins, dck text, att images. Every click ends in the creator's own 14341 message (fna.tP).
// Round 2 (owner: "tiny dark rectangles with tiny text"): the creator's own button skins, 48 px tall, 16 px semibold text:
//   GLASS  dark glass with a light rim, pressed a shade lighter (race / gender / Back / Random / Body / Face)
//   GO     green (Choose ..., Next)
//   RING   the accent outline drawn over the selected race / gender button
// Art: the premium set (rebuild64/tools/premium_button_art.py --install): buttons, the ring and the panels as 9-slice pieces
// gui/dfui/lobby/cc9/<style>_<state>_<piece>.dds (iron, go, ring, panel); tabs cc_tab_*.dds, the underline cc_tab_underline.dds.
import spenefett.gui.framework.components.SFComponentText$ALIGNMENT_X;
import spenefett.gui.framework.components.SFComponentText$ALIGNMENT_Y;
import spenefett.gui.framework.components.controls.SFControlButton$Mode;
import spenefett.util.SFColorRGBA;
import spenefett.util.SFPoint;
import spenefett.util.SFSize;

public final class DfCcUi {
    private DfCcUi() {
    }

    static final eig GO = new eig(256, 48, "gui/dfui/lobby/button_go_normal.dds", "gui/dfui/lobby/button_go_pressed.dds");
    static final eig GLASS = new eig(256, 48, "gui/dfui/lobby/cc_button_normal.dds", "gui/dfui/lobby/cc_button_pressed.dds");
    static final lzk RING = new lzk(256, 48, "gui/dfui/lobby/cc_button_ring.dds");
    // [round 3] tabs on a translucent panel, the gold underline of the selected tab, the panel art of every creator panel
    static final eig TAB = new eig(256, 48, "gui/dfui/lobby/cc_tab_normal.dds", "gui/dfui/lobby/cc_tab_pressed.dds");
    static final lzk UNDERLINE = new lzk(256, 16, "gui/dfui/lobby/cc_tab_underline.dds", true, true);
    static final lzk PANEL = new lzk(512, 256, "gui/dfui/lobby/cc_panel.dds", true, true);
    private static duq tabSkin;

    /** the tab skin (text only on the panel behind the row, a faint lift when pressed) */
    static duq tab(fna f) {
        skins(f);
        return tabSkin;
    }

    /** the background of a creator panel (gra): transparent; the panel itself is a 9-slice backdrop (backdrop()) as its
     *  first child, so its corners stay crisp at every size */
    static lty panelBackground() {
        return new lty(new lzk(256, 48, "gui/dfui/lobby/cc_tab_normal.dds"), SFColorRGBA.COLORSHIFT_NEUTRAL);
    }

    /** a 9-slice creator panel (premium art cc9/panel_*, 24 px corners): a text-less button without a click handler */
    static bua panel(fna f, int x, int y, int w, int h) {
        skins(f);
        return new bua(f, "", new SFPoint(x, y), new SFSize(w, h), SFControlButton$Mode.Click, panelSkin, "");
    }

    /** the 9-slice gold selection ring (cc9/ring_*): place it over the selected button; off screen = none */
    static bua ringButton(fna f) {
        skins(f);
        return new bua(f, "", new SFPoint(-8000, -8000), new SFSize(32, 32), SFControlButton$Mode.Click, ringSkin, "");
    }

    /** the pixel width of a text in the lobby font */
    static int textWidth(fna f, int size, int weight, String text) {
        return f.b(DfUiTheme.font(size, weight), text).W;
    }

    static final String NINE = "gui/dfui/lobby/cc9/";

    /** a 3x3 koc skin of the premium 9-slice pieces cc9/<style>_<normal|pressed>_<piece>.dds (like DfAdminSkin.button) */
    static duq nine(fna f, String style, int corner, evp text, int padL, int padT, int padR, int padB) {
        fvv[] grid = {new fvv(new int[]{corner, 16, corner}), new fvv(new int[]{corner, 16, corner})};
        String[][] names = {{"tl", "t", "tr"}, {"l", "m", "r"}, {"bl", "b", "br"}};
        eig[][] cells = new eig[3][3];
        for (int r = 0; r < 3; r++) {
            for (int c = 0; c < 3; c++) {
                int w = c == 1 ? 16 : corner, h = r == 1 ? 16 : corner;
                cells[r][c] = new eig(w, h, NINE + style + "_normal_" + names[r][c] + ".dds", NINE + style + "_pressed_" + names[r][c] + ".dds");
            }
        }
        return new duq(new koc(f.Tm, grid, cells, new SFPoint(1, 1)), text, padL, padT, padR, padB, new SFSize(0, 1));
    }

    /** the gold underline of the selected tab (off screen = none) */
    static att underline(fna f) {
        return new att((hnf) f, (String) null, new SFPoint(-8000, -8000), new SFSize(1, 1), UNDERLINE);
    }

    /** lines a text needs at this width (greedy word wrap with the lobby's font metrics; explicit line breaks kept) */
    static int lines(fna f, dhe font, String text, int width) {
        if (text == null || text.length() == 0) return 0;
        int n = 0;
        String[] paras = text.replace("\r", "").split("\n");
        for (int p = 0; p < paras.length; p++) {
            String[] words = paras[p].trim().split("\\s+");
            String cur = "";
            n++;
            for (int i = 0; i < words.length; i++) {
                String next = cur.length() == 0 ? words[i] : cur + " " + words[i];
                if (cur.length() > 0 && f.b(font, next).W > width) {
                    n++;
                    cur = words[i];
                } else {
                    cur = next;
                }
            }
        }
        return n;
    }

    /** a text box tall enough for one line of this font: the measured line (ascent + descent) plus 8 px, never clipped */
    static int textBox(fna f, int size, int weight) {
        return lineHeight(f, size, weight) + 8;
    }

    /** the line height of a font in this lobby */
    static int lineHeight(fna f, int size, int weight) {
        return f.b(DfUiTheme.font(size, weight), "ÅGgjpqy|").H;   // capitals with an accent and descenders: the full height
    }
    static final SFColorRGBA SELECTED = DfUiTheme.ACCENT;
    static final SFColorRGBA WHITE = new SFColorRGBA(1.0f, 1.0f, 1.0f, 1.0f);
    private static fna skinOwner;
    private static duq goSkin, glassSkin, smallSkin, panelSkin, ringSkin;

    private static void skins(fna f) {
        if (skinOwner == f && goSkin != null) return;
        evp big = new ilv(DfUiTheme.font(17, 700), WHITE, SFComponentText$ALIGNMENT_X.CENTER, SFComponentText$ALIGNMENT_Y.MIDDLE);
        evp mid = new ilv(DfUiTheme.font(16, 600), DfUiTheme.TEXT, SFComponentText$ALIGNMENT_X.CENTER, SFComponentText$ALIGNMENT_Y.MIDDLE);
        evp small = new ilv(DfUiTheme.font(14, 600), DfUiTheme.TEXT, SFComponentText$ALIGNMENT_X.CENTER, SFComponentText$ALIGNMENT_Y.MIDDLE);
        // [round 4] the premium 9-slice art: crisp corners at every button size, text padding 12 px
        goSkin = nine(f, "go", 16, big, 14, 6, 14, 6);
        glassSkin = nine(f, "iron", 16, mid, 14, 6, 14, 6);
        smallSkin = nine(f, "iron", 16, small, 12, 4, 12, 4);
        panelSkin = nine(f, "panel", 24, small, 0, 0, 0, 0);
        ringSkin = nine(f, "ring", 16, small, 0, 0, 0, 0);
        evp tabText = new ilv(DfUiTheme.font(18, 600), DfUiTheme.TEXT, SFComponentText$ALIGNMENT_X.CENTER, SFComponentText$ALIGNMENT_Y.MIDDLE);
        tabSkin = new duq(new koc(f.Tm, TAB, false), tabText, 8, 4, 8, 10, f.kCZ.aqU);
        skinOwner = f;
    }

    /** the green button skin (Choose ..., Next) */
    static duq go(fna f) {
        skins(f);
        return goSkin;
    }

    /** the dark glass button skin */
    static duq glass(fna f) {
        skins(f);
        return glassSkin;
    }

    /** the dark glass skin with smaller text (Body / Face, Random) */
    static duq small(fna f) {
        skins(f);
        return smallSkin;
    }

    static bua button(fna f, int x, int y, int w, int h, duq skin, String text, hcz click) {
        bua b = new bua(f, "", new SFPoint(x, y), new SFSize(w, h), SFControlButton$Mode.Click, skin, text);
        b.eB().a(true, click);
        return b;
    }

    /** the selection ring (place it over the selected button; off screen = none) */
    static att ring(fna f) {
        return new att((hnf) f, (String) null, new SFPoint(-8000, -8000), new SFSize(1, 1), RING);
    }

    /** moves the given widgets off the screen (the creator's next screen rebuilds the desktop anyway) */
    static void hide(eqi[] parts) {
        for (int i = 0; i < parts.length; i++) {
            if (parts[i] != null) {
                parts[i].f(-8000, -8000, 1, 1);
            }
        }
    }

    static void send(fna f, int code) {
        fna.a(f, code);
    }

    /** a button that sends one creator action (state << 8 | action), optionally hiding a screen first */
    static final class Send implements hcz {
        final fna f;
        final int code;
        eqi[] hideFirst;

        Send(fna f, int code) {
            this.f = f;
            this.code = code;
        }

        public void w() {
            if (this.hideFirst != null) {
                hide(this.hideFirst);
            }
            send(this.f, this.code);
        }
    }

    /** race button: picks the race directly (line-up), or browses to it with the old next-arrow action (original ring) */
    static final class Race implements hcz {
        final fna f;
        final kqk screen;
        final int index;

        Race(fna f, kqk screen, int index) {
            this.f = f;
            this.screen = screen;
            this.index = index;
        }

        public void w() {
            if (DfCharCreate.active) {
                send(this.f, 2 << 8 | (6 + this.index));
                return;
            }
            // original order of the arrows: Human, Ork, Dwarf, Mahirim, Mirdain, Alfar
            int[] ring = {3, 6, 2, 4, 5, 1};
            int from = -1, to = -1;
            for (int i = 0; i < ring.length; i++) {
                if (ring[i] == this.screen.race) from = i;
                if (ring[i] == DfCharCreate.ORDER[this.index]) to = i;
            }
            if (from < 0 || to < 0) return;
            for (int k = (to - from + ring.length) % ring.length; k > 0; k--) {
                send(this.f, 2 << 8 | 3);
            }
        }
    }

    /** name screen (bjy): Random */
    static final class NameRandom implements hcz {
        final bjy screen;

        NameRandom(bjy screen) {
            this.screen = screen;
        }

        public void w() {
            this.screen.randomName();
        }
    }

    /** name screen (bjy): Check name */
    static final class NameCheck implements hcz {
        final bjy screen;

        NameCheck(bjy screen) {
            this.screen = screen;
        }

        public void w() {
            this.screen.checkName();
        }
    }

    /** name screen (bjy): Back / Create character through bjy.ii (the client rules, then the creator action) */
    static final class NameCall implements hcz {
        final bjy screen;
        final int code;

        NameCall(bjy screen, int code) {
            this.screen = screen;
            this.code = code;
        }

        public void w() {
            this.screen.ii(this.code);
        }
    }

    /** the Random button of the appearance screen */
    static final class Randomize implements hcz {
        final cwn screen;

        Randomize(cwn screen) {
            this.screen = screen;
        }

        public void w() {
            this.screen.randomize();
        }
    }

    /** gender button: picks it directly (line-up) or toggles when it is not the current one (original) */
    static final class Gender implements hcz {
        final fna f;
        final dhx screen;
        final int gender;

        Gender(fna f, dhx screen, int gender) {
            this.f = f;
            this.screen = screen;
            this.gender = gender;
        }

        public void w() {
            if (DfCharCreate.active) {
                send(this.f, 3 << 8 | (this.gender == 2 ? 7 : 6));
            } else if (this.screen.gender != this.gender) {
                send(this.f, 3 << 8 | 3);
            }
        }
    }
}
