// override_ui (recall buttons, 2026-10-22, Source/notes/ui_overhaul.md 6f; mock-up recall_mockups/recall_buttons.png,
// approved): the strip of three buttons under the minimap - Bindstone Recall (left), House Recall (centre), Capital
// Recall (right). Click = "!recall <type>" (a click while that recall channels = "!recall cancel"). Each button shows:
// ready (bright glyph) / cooling (the action bar's radial sweep + the time left on the dark count badge) / unavailable
// (no house: red slash) / channelling (blue outline; the band over the map's bottom edge has the progress and seconds).
// The window (DfUiMinimapWindow) asks for the hover text (hintAt). State: DfUiRecall.
import spenefett.gui.framework.components.controls.SFControlButton$Mode;
import spenefett.util.SFColorRGBA;
import spenefett.util.SFPoint;
import spenefett.util.SFSize;

public final class DfUiRecallBar
extends alc {
    public static final int BAR_H = 52;
    public static final int BTN = 44;
    public static final int BAND_H = 34;
    static final lzk[] ICONS = {
        new lzk(32, 32, "gui/dfui/hud/rc_bind_normal.dds"), new lzk(32, 32, "gui/dfui/hud/rc_house_normal.dds"),
        new lzk(32, 32, "gui/dfui/hud/rc_capital_normal.dds")};
    static final lzk OFF = new lzk(44, 44, "gui/dfui/hud/rc_off.dds");
    static final SFColorRGBA DIM = new SFColorRGBA(0.5f, 0.52f, 0.56f, 1f);

    private final bcs ud;
    private final DfAdminSkin sk;
    private final bua[] buttons = new bua[3];
    private final att[] icons = new att[3];
    private final att[] sweeps = new att[3];
    private final att[] offs = new att[3];
    private final att[] rings = new att[3];
    private final DfUiBadge[] badges = new DfUiBadge[3];
    private final String[] shown = new String[3];
    private final int[] frame = {-2, -2, -2};
    private final SFColorRGBA[] iconCol = new SFColorRGBA[3];   // perf: the icon tint is set only when it changes (att.b(colour) always recomputes)
    private final int[] shownKey = {-1, -1, -1};                // perf: the clock text is rebuilt only when the seconds left change
    private int bandCl = -1, bandChannel = -2, bandChanges = -1;   // perf: band texts only when they change
    private boolean bandWasOn;
    private ids band;
    private dck bandText, bandSecs;
    private att bandFill, bandTrack;
    private int bandW;
    private boolean Initialized;
    private long nextStatus;
    private int seenChanges = -1;
    private final hcz onFrame = new hcz() {
        public void w() {
            DfUiRecallBar.this.frame();
        }
    };

    DfUiRecallBar(bcs ud, SFPoint pos, int width) {
        super(ud, null, pos, new SFSize(width, BAR_H));
        this.ud = ud;
        this.sk = new DfAdminSkin(ud);
    }

    // ---- layout -------------------------------------------------------------------------------------------------------

    @Override
    protected void A() {
        super.A();
        this.Initialized = true;
        for (int t = 0; t < 3; t++) {
            this.iconCol[t] = null;
            this.shownKey[t] = -1;
            final int type = t;
            bua b = new bua(this.ud, null, SFPoint.ZERO, new SFSize(BTN, BTN), SFControlButton$Mode.Click, this.sk.btnSecondaryCard, "");
            b.eB().a(true, new hcz() {
                public void w() {
                    DfUiRecallBar.this.pressed(type);
                }
            });
            this.c(b);
            this.buttons[t] = b;
            att ic = new DfUiOverlay(this.ud, SFPoint.ZERO, new SFSize(32, 32), ICONS[t]);   // click-through: the button takes it
            this.c(ic);
            this.icons[t] = ic;
            this.sweeps[t] = new DfUiOverlay(this.ud, SFPoint.ZERO, new SFSize(BTN, BTN), lto.SWEEP[0]);
            this.c(this.sweeps[t]);
            this.sweeps[t].ht(true);
            this.offs[t] = new DfUiOverlay(this.ud, SFPoint.ZERO, new SFSize(BTN, BTN), OFF);
            this.c(this.offs[t]);
            this.offs[t].ht(true);
            this.rings[t] = new DfUiOverlay(this.ud, SFPoint.ZERO, new SFSize(BTN, BTN), lto.BIND[Math.max(0, Math.min(lto.BIND.length - 1, (BTN - 32) / 4))]);
            this.c(this.rings[t]);
            this.rings[t].ht(true);
            this.badges[t] = new DfUiBadge(this.ud, this, 11);
        }
        this.place();
        this.ud.JP.aun().a(true, this.onFrame);
        DfUiRecall.planStatus(System.currentTimeMillis(), 500L);           // fresh cooldowns when the minimap opens
    }

    @Override
    protected void B() {
        this.ud.JP.aun().a(false, this.onFrame);
        super.B();
        this.Initialized = false;
    }

    /** the window's width changed: buttons left / centre / right */
    void place() {
        int w = this.getWidth();
        int[] xs = {4, (w - BTN) / 2, w - BTN - 4};
        for (int t = 0; t < 3; t++) {
            if (this.buttons[t] == null) continue;
            SFPoint p = new SFPoint(xs[t], (BAR_H - BTN) / 2);
            this.buttons[t].x(p);
            this.icons[t].x(new SFPoint(xs[t] + 6, p.Y + 6));
            this.sweeps[t].x(p);
            this.offs[t].x(p);
            this.rings[t].x(p);
            this.shown[t] = null;                                        // badges re-placed on the next frame
        }
    }

    /** the band over the bottom of the map (a child of DfUiMinimapBody, above the map) */
    void band(ids b, dck text, dck secs, att track, att fill, int w) {
        this.bandTrack = track;
        this.band = b;
        this.bandText = text;
        this.bandSecs = secs;
        this.bandFill = fill;
        this.bandW = w;
        this.bandWasOn = false;                                              // (re)written on the next frame while it shows
        this.bandCl = -1;
    }

    // ---- behaviour ----------------------------------------------------------------------------------------------------

    void pressed(int t) {
        if (DfUiRecall.channel == t) {
            DfUiRecall.request("cancel");
            return;
        }
        if (!DfUiRecall.available(t)) {
            DfUiRecall.note[t] = "You do not own a house";
            DfUiRecall.noteAt[t] = System.currentTimeMillis();
            return;
        }
        DfUiRecall.request(DfUiRecall.TYPES[t]);
    }

    private void frame() {
        long now = System.currentTimeMillis();
        if (now >= this.nextStatus) {                                      // every 30 s while the minimap is open
            this.nextStatus = now + 30000L;
            DfUiRecall.planStatus(now, 0L);
        }
        DfUiRecall.tick(now);
        for (int t = 0; t < 3; t++) {
            int left = DfUiRecall.left(t, now);
            boolean avail = DfUiRecall.available(t);
            boolean chan = DfUiRecall.channel == t && DfUiRecall.channelLeft(now) > 0;
            int fr = -1;
            if (left > 0 && avail) {
                float f = DfUiRecall.sweep(t, now);
                fr = Math.max(0, Math.min(lto.SWEEP_FRAMES - 1, (int)Math.ceil(f * lto.SWEEP_FRAMES) - 1));
            }
            if (fr != this.frame[t]) {
                this.frame[t] = fr;
                this.sweeps[t].ht(fr < 0);
                if (fr >= 0) this.sweeps[t].b(lto.SWEEP[fr]);
            }
            this.offs[t].ht(avail);
            this.rings[t].ht(!chan);
            SFColorRGBA tint = avail && left == 0 ? SFColorRGBA.COLORSHIFT_NEUTRAL : DIM;
            if (tint != this.iconCol[t]) {
                this.iconCol[t] = tint;
                this.icons[t].b(tint);
            }
            int key = left > 0 && avail ? left : 0;
            String s;
            if (key != this.shownKey[t] || this.shown[t] == null) {
                this.shownKey[t] = key;
                s = key > 0 ? DfUiRecall.clock(key) : "";
            } else {
                s = this.shown[t];
            }
            if (!s.equals(this.shown[t])) {
                this.shown[t] = s;
                if (s.length() == 0) {
                    this.badges[t].hide();
                } else {
                    SFPoint p = this.buttons[t].aFX();
                    int bw = this.badges[t].widthFor(s);
                    this.badges[t].show(s, p.X + (BTN - bw) / 2, p.Y + BTN - this.badges[t].h - 2, DfUiTheme.TEXT);
                }
            }
        }
        // the channel band
        if (this.band != null) {
            int cl = DfUiRecall.channelLeft(now);
            boolean on = DfUiRecall.channel >= 0 && cl > 0;
            this.band.ht(!on);
            this.bandText.ht(!on);
            this.bandSecs.ht(!on);
            this.bandFill.ht(!on);
            this.bandTrack.ht(!on);
            if (on) {
                if (!this.bandWasOn || DfUiRecall.changes != this.bandChanges || DfUiRecall.channel != this.bandChannel) {
                    this.bandChanges = DfUiRecall.changes;
                    this.bandChannel = DfUiRecall.channel;
                    this.bandText.D(DfUiRecall.bandText());   // recall or [dungeon portals] portal channel
                }
                if (!this.bandWasOn || cl != this.bandCl) {
                    this.bandCl = cl;
                    this.bandSecs.D(cl + " s");
                }
                float p = 1f - (DfUiRecall.channelEnd - now) / (DfUiRecall.channelLen * 1000f);
                this.bandFill.aJ(Math.max(2, (int)(this.bandW * Math.max(0f, Math.min(1f, p)))), 7);
            }
            this.bandWasOn = on;
        }
    }

    /** hover text for a point in the window (null = not a button) */
    String[] hintAt(eqi window, SFPoint p) {
        for (int t = 0; t < 3; t++) {
            bua b = this.buttons[t];
            if (b == null) continue;
            try {
                if (!b.contains(b.b(window, p))) continue;
            } catch (Throwable e) {
                continue;
            }
            long now = System.currentTimeMillis();
            String state;
            int left = DfUiRecall.left(t, now);
            if (!DfUiRecall.available(t)) state = "Unavailable: you do not own a house.";
            else if (DfUiRecall.channel == t && DfUiRecall.channelLeft(now) > 0) state = "Recalling - " + DfUiRecall.channelLeft(now) + " s. Click to cancel.";
            else if (left > 0) state = "Ready in " + DfUiRecall.clock(left) + ".";
            else state = DfUiRecall.known ? "Ready." : "Asking the server...";
            String last = DfUiRecall.note[t] != null && now - DfUiRecall.noteAt[t] < 120000L ? DfUiRecall.note[t] + "." : "";
            return new String[]{DfUiRecall.TITLES[t], DfUiRecall.where(t),
                "Stand still 10 s, weapon and spells away. Cooldown " + DfUiRecall.clock(DfUiRecall.full[t]) + ".", state, last};
        }
        return null;
    }
}
