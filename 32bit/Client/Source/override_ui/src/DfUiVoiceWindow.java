// override_ui (proximity voice 2026-10-24, Source/notes/voice_chat.md): Voice Chat settings. Opened from Options > Voice Chat
// Options (drd) or the chat command /voice. Voice on / off, the push-to-talk key (shown; changed in Options > Input like every
// game key: "Voice Push To Talk"), keep Caps Lock off, voice volume, microphone gain, which microphone, and the players heard
// lately with a Mute / Unmute button each (muted players are never played; the list is saved per character). Built in the
// /admin skin like the crosshair window; a button rebuilds the window in place, sliders change the value live.
import java.util.ArrayList;
import java.util.LinkedList;
import java.util.List;
import spenefett.gui.framework.components.controls.SFControlButton$Mode;
import spenefett.input.framework.winmsg.SFKeyModifier;
import spenefett.util.SFPoint;
import spenefett.util.SFSize;

public final class DfUiVoiceWindow
extends eqn {
    static final int KEY_ESC = 27;
    static final int W = 520;
    static final int A_CLOSE = 0, A_ENABLE = 1, A_CAPS = 2, A_MIC_NEXT = 3, A_MUTE = 4, A_REFRESH = 5;
    private static DfUiVoiceWindow instance;
    private final DfAdminSkin sk;
    private egc win;
    private hfa root;
    private boolean rebuilding;
    private dck volLabel, gainLabel, statusLabel;
    private List muteNames = new ArrayList();
    private final List hints = new ArrayList();
    private final kii escCb = new kii() {
        public boolean cO() {
            if (DfUiVoiceWindow.this.aGQ()) DfUiVoiceWindow.this.hA(false);
            return true;
        }
    };

    private DfUiVoiceWindow(bcs ud) {
        super(ud, null, "DFUI_VOICE", 276, null);
        this.sk = new DfAdminSkin(ud);
    }

    static void toggle(bcs ud) {
        try {
            if (instance == null || instance.Ud != ud) instance = new DfUiVoiceWindow(ud);
            instance.hA(!instance.aGQ());
        } catch (Throwable t) {
            dkh.c(4, "DfVoice", "window: " + t);
        }
    }

    final class Win
    extends egc {
        Win(SFPoint pos, SFSize size) {
            super(DfUiVoiceWindow.this.Ud, (String) null, pos, size, DfUiVoiceWindow.this.sk.windowFrame);
        }

        @Override
        protected void B() {
            if (!DfUiVoiceWindow.this.rebuilding) DfUiVoice.save();
            super.B();
        }

        @Override
        protected void cK() {
            SFPoint p = this.aFW();
            List h = DfUiVoiceWindow.this.hints;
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

    static String statusText() {
        if (!DfVoiceEngine.enabled) return "Voice chat is off.";
        if (DfUiVoice.serverOff) return "This server has no voice chat.";
        if (DfVoiceEngine.connected()) {
            String s = "Connected - you hear players within " + Math.round(DfVoiceEngine.rangeDm / 10.0) + " m.";
            return DfVoiceEngine.micError.length() > 0 ? s + " Microphone: " + DfVoiceEngine.micError : s;
        }
        return "Not connected yet (" + DfVoiceEngine.status + ").";
    }

    protected egc jT() {
        this.hints.clear();
        int e = DfAdminSkinData.WINDOW_EDGE, barH = DfAdminSkinData.TITLE_BAR_H;
        this.muteNames = DfUiVoice.muteList();
        int rows = Math.min(8, this.muteNames.size());
        int clientH = 330 + Math.max(1, rows) * 30;
        int sw = this.Ud.iqK.getWidth(), sh = this.Ud.iqK.getHeight();
        SFSize size = new SFSize(W, clientH + barH + e);
        SFPoint pos = this.Ud.e(new SFPoint(Math.max(0, (sw - W) / 2), Math.max(8, (sh - size.H) / 3)), size);
        this.win = new Win(pos, size);
        this.label(this.win, e + 8, 0, 200, barH, this.sk.title, "Voice Chat");
        this.label(this.win, e + 120, 0, 300, barH, this.sk.small, "players near you, push to talk");
        jat close = this.icon(this.win, W - e - 8 - 24, (barH - 24) / 2, this.sk.iconClose, new Act(A_CLOSE, 0));
        this.hint(close, new String[]{"Close", "Esc closes it too. Your settings are saved."});
        SFSize client = this.win.bWC();
        this.root = new hfa(this.Ud, null, SFPoint.ZERO, client, this.sk.panelWindow);
        this.win.y(this.root);
        int x = 16, y = 12, cw = client.W - 32;
        try {
            this.statusLabel = this.text(x, y, cw, 22, this.sk.label, statusText());
            y += 30;
            this.toggle(x, y, DfVoiceEngine.enabled, "Voice chat on", new Act(A_ENABLE, 0),
                    new String[]{"Voice chat", "On: you hear the players near you and can talk with your push-to-talk key.", "Off: nothing is sent or played."});
            y += 34;
            this.text(x, y, 150, 22, this.sk.body, "Push to talk:");
            this.text(x + 120, y, 120, 22, this.sk.bodyBold, DfUiVoice.keyLabel());
            this.text(x + 230, y, cw - 230, 22, this.sk.small, "change: Options > Input > Voice Push To Talk");
            y += 30;
            this.toggle(x, y, DfUiVoice.keepCapsOff, "Keep Caps Lock off after talking", new Act(A_CAPS, 0),
                    new String[]{"Caps Lock as push-to-talk", "Windows switches Caps Lock on with every press. On: it is switched back off", "when you let go, so your chat is not in capitals."});
            y += 38;
            this.text(x, y, 150, 22, this.sk.body, "Voice volume");
            this.volLabel = this.text(x + cw - 60, y, 60, 22, this.sk.bodyBold, DfVoiceEngine.outVolume + " %");
            this.slider(x + 130, y + 2, cw - 200, 20, 0, 0, 200, 5, DfVoiceEngine.outVolume,
                    new String[]{"Voice volume", "How loud the other players are (100 % = as sent)."});
            y += 34;
            this.text(x, y, 150, 22, this.sk.body, "Microphone gain");
            this.gainLabel = this.text(x + cw - 60, y, 60, 22, this.sk.bodyBold, DfVoiceEngine.micGain + " %");
            this.slider(x + 130, y + 2, cw - 200, 20, 1, 0, 400, 10, DfVoiceEngine.micGain,
                    new String[]{"Microphone gain", "Raise it when others hear you too quietly, lower it when you sound distorted."});
            y += 34;
            String dev = DfVoiceEngine.inputDevice.length() == 0 ? "System default" : DfVoiceEngine.inputDevice;
            this.text(x, y + 4, 120, 22, this.sk.body, "Microphone");
            this.text(x + 120, y + 4, cw - 120 - 150, 22, this.sk.bodyBold, dev);
            bua nx = this.button(x + cw - 140, y, 140, 30, this.sk.btnSecondaryCard, "Next microphone", new Act(A_MIC_NEXT, 0));
            this.hint(nx, new String[]{"Microphone", "Switches to the next recording device (then back to the system default)."});
            y += 44;
            this.text(x, y, 200, 22, this.sk.subheading, "Players heard lately");
            bua rf = this.button(x + cw - 100, y - 4, 100, 28, this.sk.btnSecondaryCard, "Refresh", new Act(A_REFRESH, 0));
            this.hint(rf, new String[]{"Refresh", "Update the list of players you heard in the last 10 minutes."});
            y += 30;
            if (this.muteNames.isEmpty()) {
                this.text(x, y, cw, 22, this.sk.small, "Nobody yet. Players you hear show up here; mute anybody you do not want to hear.");
            }
            for (int i = 0; i < rows; i++) {
                String n = (String) this.muteNames.get(i);
                boolean m = DfVoiceEngine.isMuted(n);
                this.text(x, y + 4, cw - 120, 22, m ? this.sk.small : this.sk.body, n + (m ? "  (muted)" : ""));
                this.button(x + cw - 100, y, 100, 28, m ? this.sk.btnPrimaryCard : this.sk.btnSecondaryCard, m ? "Unmute" : "Mute", new Act(A_MUTE, i));
                y += 30;
            }
        } catch (Throwable t) {
            dkh.c(4, "DfVoice", "build: " + t);
            this.text(16, 16, 480, 22, this.sk.errText, "Could not build this window: " + t);
        }
        this.win.a(true, this.escCb, KEY_ESC, SFKeyModifier.SetOfNone);
        this.root.a(true, this.escCb, KEY_ESC, SFKeyModifier.SetOfNone);
        return this.win;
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
            case A_ENABLE:
                DfUiVoice.setEnabled(!DfVoiceEngine.enabled);
                break;
            case A_CAPS:
                DfUiVoice.keepCapsOff = !DfUiVoice.keepCapsOff;
                DfUiVoice.changed();
                break;
            case A_MIC_NEXT: {
                List l = DfVoiceEngine.inputDevices();
                int at = l.indexOf(DfVoiceEngine.inputDevice);
                DfVoiceEngine.inputDevice = at + 1 < l.size() ? (String) l.get(at + 1) : "";
                DfUiVoice.changed();
                break;
            }
            case A_MUTE:
                if (arg < this.muteNames.size()) {
                    String n = (String) this.muteNames.get(arg);
                    DfVoiceEngine.setMuted(n, !DfVoiceEngine.isMuted(n));
                    DfUiVoice.changed();
                }
                break;
            case A_REFRESH:
                break;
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
                DfUiVoiceWindow.this.act(this.kind, this.arg);
            } catch (Throwable t) {
                dkh.c(4, "DfVoice", "action " + this.kind + ": " + t);
            }
        }
    }

    final class Slide
    implements hcz {
        private final int id;
        private final dfq m;

        Slide(int id, dfq m) {
            this.id = id;
            this.m = m;
        }

        public void w() {
            try {
                int v = this.m.getValue();
                if (this.id == 0) {
                    DfVoiceEngine.outVolume = v;
                    if (DfUiVoiceWindow.this.volLabel != null) DfUiVoiceWindow.this.volLabel.D(v + " %");
                } else {
                    DfVoiceEngine.micGain = v;
                    if (DfUiVoiceWindow.this.gainLabel != null) DfUiVoiceWindow.this.gainLabel.D(v + " %");
                }
                DfUiVoice.changed();
            } catch (Throwable t) {
                dkh.c(4, "DfVoice", "slider: " + t);
            }
        }
    }

    // ---- building blocks (the crosshair window's) ---------------------------------------------------------------------

    private dck text(int x, int y, int w, int h, evp style, String s) {
        dck t = new DfUiCrosshairWindow.Txt(this.Ud, new SFPoint(x, y), new SFSize(w, h), style, s);
        this.root.c(t);
        return t;
    }

    private void toggle(int x, int y, boolean on, String label, hcz cb, String[] hint) {
        jat b = this.icon(this.root, x, y + 4, on ? DfUiCrosshairWindow.TGL_ON : DfUiCrosshairWindow.TGL_OFF, cb);
        int tw = this.Ud.b(DfAdminSkin.font(14, 400), label).W;
        dck t = this.text(x + 48, y, tw + 8, 28, this.sk.body, label);
        if (hint != null) {
            this.hint(b, hint);
            this.hint(t, hint);
        }
    }

    private void slider(int x, int y, int w, int h, int id, int min, int max, int step, int value, String[] hint) {
        dfq m = new dfq(new ksx(min, max, step), Math.max(min, Math.min(max, value)));
        gxf s = new gxf(this.Ud, null, new SFPoint(x, y), new SFSize(w, h), this.Ud.baf, m, false);
        m.gO().a(true, new Slide(id, m));
        this.root.c(s);
        if (hint != null) this.hint(s, hint);
    }

    private void hint(eqi c, String[] lines) {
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
