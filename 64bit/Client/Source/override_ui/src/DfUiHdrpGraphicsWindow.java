// override_ui (Options > Graphics (HDRP), 2026-11-01): the Modern (HDRP mirror) client's graphics settings window. Opened from
// Options > Graphics (HDRP) (drd; the entry exists only with DF64_UNITY_MIRROR=1). Every change goes to the Unity player at once
// (DfMirrorGraphics -> %TEMP%\DF64MirrorGraphics_<pid>.ini -> MirrorGraphicsChannel) and is saved in the play folder
// (dfmirror_graphics.properties). A quality preset row (Low / Medium / High / Ultra) sets every setting below it; each one
// can then be changed on its own. Upscalers this GPU cannot run (the Unity player's caps file, DfMirrorGraphics.readCaps) are
// skipped; with DLSS / FSR 2 the render scale and AA rows are greyed (theirs), without them their mode / sharpness rows are. Built in the /admin skin like the voice chat window; a button rebuilds the window in place,
// sliders change the value live.
import java.util.ArrayList;
import java.util.LinkedList;
import java.util.List;
import spenefett.gui.framework.components.controls.SFControlButton$Mode;
import spenefett.input.framework.winmsg.SFKeyModifier;
import spenefett.util.SFPoint;
import spenefett.util.SFSize;

public final class DfUiHdrpGraphicsWindow
extends eqn {
    static final int KEY_ESC = 27;
    static final int W = 900;
    static final int ROW = 34;
    static final String CREDIT = "Uses NVIDIA DLSS and AMD FidelityFX Super Resolution 2. NVIDIA and NVIDIA DLSS are trademarks of NVIDIA Corporation.";
    static final String[] CREDIT_HINT = {"Credits", "NVIDIA DLSS: NVIDIA, the NVIDIA logo and NVIDIA DLSS are trademarks and/or registered trademarks", "of NVIDIA Corporation in the U.S. and other countries.", "AMD FidelityFX Super Resolution 2: Copyright (c) 2022-2023 Advanced Micro Devices, Inc. (MIT licence).", "Full notices: THIRD_PARTY_NOTICES.txt next to the Modern client (DFMirror.exe)."};
    static final int A_CLOSE = 0, A_PRESET = 1, A_DEFAULTS = 2, A_TOGGLE = 3, A_CYCLE = 4;
    private static DfUiHdrpGraphicsWindow instance;
    private final DfAdminSkin sk;
    private egc win;
    private hfa root;
    private boolean rebuilding;
    private final List hints = new ArrayList();
    private final kii escCb = new kii() {
        public boolean cO() {
            if (DfUiHdrpGraphicsWindow.this.aGQ()) DfUiHdrpGraphicsWindow.this.hA(false);
            return true;
        }
    };

    private DfUiHdrpGraphicsWindow(bcs ud) {
        super(ud, null, "DFUI_HDRP_GRAPHICS", 276, null);
        this.sk = new DfAdminSkin(ud);
    }

    static void toggle(bcs ud) {
        try {
            DfMirrorGraphics.start();
            if (instance == null || instance.Ud != ud) instance = new DfUiHdrpGraphicsWindow(ud);
            instance.hA(!instance.aGQ());
        } catch (Throwable t) {
            dkh.c(4, "DfMirrorGraphics", "window: " + t);
        }
    }

    final class Win
    extends egc {
        Win(SFPoint pos, SFSize size) {
            super(DfUiHdrpGraphicsWindow.this.Ud, (String) null, pos, size, DfUiHdrpGraphicsWindow.this.sk.windowFrame);
        }

        @Override
        protected void B() {
            if (!DfUiHdrpGraphicsWindow.this.rebuilding) DfMirrorGraphics.save();
            super.B();
        }

        @Override
        protected void cK() {
            SFPoint p = this.aFW();
            List h = DfUiHdrpGraphicsWindow.this.hints;
            for (int i = 0; i + 1 < h.size(); i += 2) {
                eqi c = (eqi) h.get(i);
                boolean hit;
                try {
                    hit = c.isInitialized() && c.contains(c.b(this, p));
                } catch (Throwable t) {
                    hit = false;
                }
                if (hit) {
                    String[] lines = (String[]) h.get(i + 1);
                    LinkedList l = new LinkedList();
                    for (int k = 0; k < lines.length; k++) l.add(new az(((bcs) this.fvt).dED, lines[k]));
                    this.fvt.a(null, l);
                    return;
                }
            }
            super.cK();
        }
    }

    protected egc jT() {
        this.hints.clear();
        int e = DfAdminSkinData.WINDOW_EDGE, barH = DfAdminSkinData.TITLE_BAR_H;
        List items = DfMirrorGraphics.ITEMS;
        int perCol = (items.size() + 1) / 2;
        int clientH = 114 + perCol * ROW + 16 + 26;   // + the upscalers' credit line
        int sw = this.Ud.iqK.getWidth(), sh = this.Ud.iqK.getHeight();
        int w = Math.min(W, Math.max(640, sw - 16));
        SFSize size = new SFSize(w, clientH + barH + e);
        SFPoint pos = this.Ud.e(new SFPoint(Math.max(0, (sw - w) / 2), Math.max(8, (sh - size.H) / 3)), size);
        this.win = new Win(pos, size);
        this.label(this.win, e + 8, 0, 260, barH, this.sk.title, "Graphics (HDRP)");
        this.label(this.win, e + 190, 0, 420, barH, this.sk.small, "Modern client - changes apply at once");
        jat close = this.icon(this.win, w - e - 8 - 24, (barH - 24) / 2, this.sk.iconClose, new Act(A_CLOSE, 0));
        this.hint(close, new String[]{"Close", "Esc closes it too. Your settings are saved."});
        SFSize client = this.win.bWC();
        this.root = new hfa(this.Ud, null, SFPoint.ZERO, client, this.sk.panelWindow);
        this.win.y(this.root);
        int x = 16, y = 12, cw = client.W - 32;
        try {
            this.text(x, y + 4, 120, 22, this.sk.subheading, "Quality preset");
            String cur = DfMirrorGraphics.get("hdrp_preset");
            int bx = x + 150;
            for (int i = 0; i < DfMirrorGraphics.LEVELS.length; i++) {
                boolean lit = DfMirrorGraphics.LEVELS[i].equals(cur);
                bua b = this.button(bx, y, 96, 30, lit ? this.sk.btnPrimaryCard : this.sk.btnSecondaryCard, DfMirrorGraphics.LEVEL_NAMES[i], new Act(A_PRESET, i));
                this.hint(b, new String[]{DfMirrorGraphics.LEVEL_NAMES[i] + " preset", "Sets every setting below to the " + DfMirrorGraphics.LEVEL_NAMES[i] + " values;", "you can change each one afterwards."});
                bx += 104;
            }
            bua d = this.button(x + cw - 120, y, 120, 30, this.sk.btnSecondaryCard, "Defaults", new Act(A_DEFAULTS, 0));
            this.hint(d, new String[]{"Defaults", "Back to the High preset and the client's default settings."});
            y += 40;
            this.text(x, y, cw, 22, this.sk.small, "Brightness: Options > Video Options > Gamma (also used here). Resolution / window mode: Options > Video Options.");
            y += 22;
            this.text(x, y, cw, 22, this.sk.small, DfMirrorGraphics.capsText());
            y += 30;
            int colW = (cw - 24) / 2;
            for (int i = 0; i < items.size(); i++) {
                DfMirrorGraphics.Item it = (DfMirrorGraphics.Item) items.get(i);
                int cx = x + (i < perCol ? 0 : colW + 24);
                int cy = y + (i < perCol ? i : i - perCol) * ROW;
                this.row(cx, cy, colW, i, it);
            }
            // the upscalers' attribution (NVIDIA RTX SDKs licence: credit DLSS in the game's about / credits; AMD FSR 2: MIT)
            dck credit = this.text(x, y + perCol * ROW + 4, cw, 22, this.sk.small, CREDIT);
            this.hint(credit, CREDIT_HINT);
        } catch (Throwable t) {
            dkh.c(4, "DfMirrorGraphics", "build: " + t);
            this.text(16, 16, 600, 22, this.sk.errText, "Could not build this window: " + t);
        }
        this.win.a(true, this.escCb, KEY_ESC, SFKeyModifier.SetOfNone);
        this.root.a(true, this.escCb, KEY_ESC, SFKeyModifier.SetOfNone);
        return this.win;
    }

    private void row(int x, int y, int w, int index, DfMirrorGraphics.Item it) {
        int labelW = 200, ctlX = x + labelW, ctlW = w - labelW;
        // DLSS / FSR 2 own the render scale (their mode) and the anti-aliasing (HDRP turns the camera's AA off under them);
        // their mode / sharpness only matter with them: the other side is shown greyed (a dim note instead of the control)
        boolean adv = DfMirrorGraphics.advancedUpscaler();
        String greyed = null;
        if (adv && ("render_scale".equals(it.key) || "aa".equals(it.key)))
            greyed = "render_scale".equals(it.key) ? "Set by the DLSS / FSR 2 mode" : "Done by DLSS / FSR 2";
        else if (!adv && ("upscaler_quality".equals(it.key) || "upscaler_sharpness".equals(it.key)))
            greyed = "Only with DLSS / FSR 2";
        if (greyed != null) {
            dck t = this.text(x, y + 2, labelW, 24, this.sk.small, it.label);
            this.hint(t, it.hint);
            dck g = this.text(ctlX, y + 2, ctlW, 24, this.sk.small, greyed);
            this.hint(g, it.hint);
            return;
        }
        if (it.kind == DfMirrorGraphics.TOGGLE) {
            jat b = this.icon(this.root, ctlX, y + 4, DfMirrorGraphics.on(it.key) ? DfUiCrosshairWindow.TGL_ON : DfUiCrosshairWindow.TGL_OFF, new Act(A_TOGGLE, index));
            this.hint(b, it.hint);
            dck t = this.text(x, y + 2, labelW, 24, this.sk.body, it.label);
            this.hint(t, it.hint);
        } else if (it.kind == DfMirrorGraphics.CHOICE) {
            dck t = this.text(x, y + 2, labelW, 24, this.sk.body, it.label);
            this.hint(t, it.hint);
            String name = DfMirrorGraphics.choiceName(it);
            String[] hint = it.hint;
            if ("upscaler".equals(it.key)) {
                String u = DfMirrorGraphics.get(it.key);
                if (!DfMirrorGraphics.supported(u)) name = name + " - n/a";   // saved on another PC: Unity falls back
                String[] h = new String[hint.length + 1];
                System.arraycopy(hint, 0, h, 0, hint.length);
                h[hint.length] = DfMirrorGraphics.capsText();
                hint = h;
            }
            bua b = this.button(ctlX, y, Math.min("upscaler".equals(it.key) ? 210 : 150, ctlW), 28, this.sk.btnSecondaryCard, name, new Act(A_CYCLE, index));
            this.hint(b, hint);
        } else {
            dck t = this.text(x, y + 2, labelW, 24, this.sk.body, it.label);
            this.hint(t, it.hint);
            int v = DfMirrorGraphics.sliderValue(it);
            dck val = this.text(x + w - 64, y + 2, 64, 24, this.sk.bodyBold, DfMirrorGraphics.sliderText(it, v));
            dfq m = new dfq(new ksx(it.min, it.max, it.step), Math.max(it.min, Math.min(it.max, v)));
            gxf s = new gxf(this.Ud, null, new SFPoint(ctlX, y + 4), new SFSize(ctlW - 72, 20), this.Ud.baf, m, false);
            m.gO().a(true, new Slide(it, m, val));
            this.root.c(s);
            this.hint(s, it.hint);
        }
    }

    private void rebuild() {
        if (!this.aGQ()) return;
        this.rebuilding = true;
        try {
            SFPoint keep = this.win.aFX();
            this.hA(false);
            this.hA(true);
            if (this.win != null) this.win.x(keep);
        } finally {
            this.rebuilding = false;
        }
    }

    void act(int kind, int arg) {
        switch (kind) {
            case A_CLOSE:
                this.hA(false);
                return;
            case A_PRESET:
                DfMirrorGraphics.applyPreset(DfMirrorGraphics.LEVELS[arg]);
                break;
            case A_DEFAULTS:
                DfMirrorGraphics.resetDefaults();
                break;
            case A_TOGGLE: {
                DfMirrorGraphics.Item it = (DfMirrorGraphics.Item) DfMirrorGraphics.ITEMS.get(arg);
                DfMirrorGraphics.set(it.key, DfMirrorGraphics.on(it.key) ? "0" : "1");
                DfMirrorGraphics.save();
                break;
            }
            case A_CYCLE: {
                DfMirrorGraphics.Item it = (DfMirrorGraphics.Item) DfMirrorGraphics.ITEMS.get(arg);
                DfMirrorGraphics.cycle(it);
                DfMirrorGraphics.save();
                break;
            }
            default:
                return;
        }
        this.rebuild();
    }

    final class Act
    implements hcz {
        private final int kind, arg;

        Act(int kind, int arg) {
            this.kind = kind;
            this.arg = arg;
        }

        public void w() {
            try {
                DfUiHdrpGraphicsWindow.this.act(this.kind, this.arg);
            } catch (Throwable t) {
                dkh.c(4, "DfMirrorGraphics", "action " + this.kind + ": " + t);
            }
        }
    }

    final class Slide
    implements hcz {
        private final DfMirrorGraphics.Item it;
        private final dfq m;
        private final dck val;

        Slide(DfMirrorGraphics.Item it, dfq m, dck val) {
            this.it = it;
            this.m = m;
            this.val = val;
        }

        public void w() {
            try {
                int v = this.m.getValue();
                DfMirrorGraphics.setSlider(this.it, v);
                if (this.val != null) this.val.D(DfMirrorGraphics.sliderText(this.it, v));
            } catch (Throwable t) {
                dkh.c(4, "DfMirrorGraphics", "slider: " + t);
            }
        }
    }

    // ---- building blocks (the voice chat window's) --------------------------------------------------------------------

    private dck text(int x, int y, int w, int h, evp style, String s) {
        dck t = new DfUiCrosshairWindow.Txt(this.Ud, new SFPoint(x, y), new SFSize(w, h), style, s);
        this.root.c(t);
        return t;
    }

    private void hint(eqi c, String[] lines) {
        if (c == null || lines == null) return;
        this.hints.add(c);
        this.hints.add(lines);
    }

    private dck label(alc parent, int x, int y, int w, int h, evp style, String text) {
        dck l = new dck(this.Ud, null, new SFPoint(x, y), new SFSize(w, h), style, text == null ? "" : text);
        parent.c(l);
        return l;
    }

    private bua button(int x, int y, int w, int h, duq style, String text, hcz cb) {
        bua b = new bua(this.Ud, null, new SFPoint(x, y), new SFSize(w, h), SFControlButton$Mode.Click, style, text);
        if (cb != null) b.eB().a(true, cb);
        this.root.c(b);
        return b;
    }

    private jat icon(alc parent, int x, int y, eig sprite, hcz cb) {
        jat b = new jat(this.Ud, null, new SFPoint(x, y), null, SFControlButton$Mode.Click, this.sk.control, sprite);
        if (cb != null) b.eB().a(true, cb);
        parent.c(b);
        return b;
    }
}
