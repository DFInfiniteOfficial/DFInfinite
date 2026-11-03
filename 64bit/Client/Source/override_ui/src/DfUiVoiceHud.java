// override_ui (proximity voice 2026-10-24, Source/notes/voice_chat.md): the small voice indicator - a mic card while you
// talk ("Talking" + a level bar, red when the microphone fails) and one card per player talking near you ("((o)) Name").
// Lives in the crosshair layer fdb (always up while in the world, never takes the mouse) at its left edge, below the
// middle. Its frame callback also drives DfUiVoice.frame() (the key hook, the hello request, panning, saving).
import java.util.ArrayList;
import java.util.List;
import spenefett.util.SFPoint;
import spenefett.util.SFSize;

final class DfUiVoiceHud
extends alc {
    static final int W = 230, ROW = 24, ROWS = 5;
    private final bcs ud;
    private final DfAdminSkin sk;
    private final List comps = new ArrayList();
    private String shown = "";
    // [audit3 L2-08] the mic level bar is built once per card (both looks of every segment) and updated by visibility;
    // the level is no longer part of the rebuild key, so talking no longer rebuilds the whole tree up to 20x a second
    private final eqi[] segOff = new eqi[10], segOn = new eqi[10], segHi = new eqi[10];
    private boolean segBuilt;
    private int shownLevel = -1;
    private boolean hooked;
    private int frame;
    private final hcz tick = new hcz() {
        public void w() {
            DfUiVoiceHud.this.frame();
        }
    };

    DfUiVoiceHud(bcs ud, SFPoint pos) {
        super(ud, null, pos, new SFSize(W, ROW * ROWS + 8));
        this.ud = ud;
        this.sk = new DfAdminSkin(ud);
    }

    @Override
    protected boolean e(int x, int y) {
        return false;
    }

    @Override
    protected void A() {
        super.A();
        if (!this.hooked) {
            this.hooked = true;
            this.ud.JP.aun().a(true, this.tick);
        }
    }

    @Override
    protected void B() {
        if (this.hooked) {
            this.hooked = false;
            try {
                this.ud.JP.aun().a(false, this.tick);
            } catch (Throwable t) {
                // the GUI is going away
            }
        }
        DfUiVoice.save();
        super.B();
    }

    private void frame() {
        Runnable adm = DfUiChatRoute.adminFrame;               // staff tools tick (DfAdminHook.FRAME), gated by the access level
        if (adm != null) {
            try {
                adm.run();
            } catch (Throwable t) {
                // never let the HUD frame fail because of the admin tools
            }
        }
        try {
            DfUiVoice.frame();
        } catch (Throwable t) {
            dkh.c(4, "DfVoice", "frame: " + t);
        }
        try {
            DfUiSkillExt.frame(this.ud);   // skill_extensions.md: the window key, queued !ext lines, window refresh
            DfUiSkillExtWindow.poll();
        } catch (Throwable t) {
            dkh.c(4, "DfSkillExt", "frame: " + t);
        }
        try {
            DfUiAuction.frame(this.ud);   // [auction house 2026-10-30] queued !ah lines, the window opened by the server, refresh
            DfUiAuctionWindow.poll();
        } catch (Throwable t) {
            dkh.c(4, "DfAuction", "frame: " + t);
        }
        try {
            DfUiCraft.frame(this.ud);   // [crafting window 2026-10-31] the craft queue, queued !craft lines
            DfUiCraftWindow.poll();
        } catch (Throwable t) {
            dkh.c(4, "DfCraft", "frame: " + t);
        }
        try {
            DfUiEnchant.frame(this.ud);   // [enchanting window 2026-11-01] the enchant queue (the game's moves / request), queued !ench lines
            DfUiEnchantWindow.poll();
        } catch (Throwable t) {
            dkh.c(4, "DfEnchant", "frame: " + t);
        }
        try {
            DfUiBank.frame(this.ud);   // [bank tabs 2026-10-31] bank tabs / tools window, Loot all bar, quick-move queue
        } catch (Throwable t) {
            dkh.c(4, "DfBank", "frame: " + t);
        }
        if (++this.frame % 3 != 0) return;                     // the cards: 20 times a second is plenty
        try {
            long now = System.currentTimeMillis();
            StringBuilder key = new StringBuilder();
            boolean talk = DfVoiceEngine.ptt && DfVoiceEngine.enabled;
            String mic = null;
            boolean bad = false;
            if (talk) {
                if (DfVoiceEngine.micError.length() > 0) { mic = "Microphone not working"; bad = true; }
                else if (!DfVoiceEngine.connected()) { mic = "Voice not connected"; bad = true; }
                else mic = "Talking";
                key.append(mic).append('|');
            }
            List sp = DfVoiceEngine.recent(400L);
            List names = new ArrayList();
            for (int i = 0; i < sp.size() && names.size() < ROWS - 1; i++) {
                DfVoiceEngine.Speaker s = (DfVoiceEngine.Speaker) sp.get(i);
                if (s.talking(now) && !DfVoiceEngine.isMuted(s.name)) names.add(s.name);
            }
            for (int i = 0; i < names.size(); i++) key.append(';').append(names.get(i));
            String k = key.toString();
            if (!k.equals(this.shown)) {
                this.shown = k;
                this.build(mic, bad, names);
            }
            if (this.segBuilt) this.level(level(DfVoiceEngine.micLevel));
        } catch (Throwable t) {
            dkh.c(4, "DfVoice", "hud: " + t);
        }
    }

    private void build(String mic, boolean bad, List names) {
        for (int i = 0; i < this.comps.size(); i++) ((eqi) this.comps.get(i)).remove();
        this.comps.clear();
        this.segBuilt = false;
        this.shownLevel = -1;
        int y = 0;
        if (mic != null) {
            this.card(y, W);
            this.add(new DfUiBarSettings.Txt(this.ud, new SFPoint(10, y), new SFSize(46, ROW),
                    DfAdminSkin.text(11, 700, bad ? DfUiTheme.DANGER : DfUiTheme.OK, false), "MIC"));
            this.add(new DfUiBarSettings.Txt(this.ud, new SFPoint(44, y), new SFSize(W - 110, ROW),
                    DfAdminSkin.text(12, 600, DfUiTheme.TEXT, false), mic + (bad ? "" : " (" + DfUiVoice.keyLabel() + ")")));
            if (!bad) {                                         // the level: a bar of up to 10 segments (lit / unlit by visibility)
                for (int i = 0; i < 10; i++) {
                    SFPoint at = new SFPoint(W - 62 + i * 5, y + 8);
                    SFSize sz = new SFSize(4, ROW - 16);
                    this.add(this.segOff[i] = new ids(this.ud, null, at, sz, this.sk.flatCard));
                    this.add(this.segOn[i] = new ids(this.ud, null, at, sz, this.sk.flatInput));
                    this.add(this.segHi[i] = new kkb(this.ud, null, at, sz, this.sk.cardHiBorder));
                }
                this.segBuilt = true;
                this.level(level(DfVoiceEngine.micLevel));
            }
            y += ROW + 2;
        }
        for (int i = 0; i < names.size(); i++) {
            String n = (String) names.get(i);
            this.card(y, W);
            this.add(new DfUiBarSettings.Txt(this.ud, new SFPoint(10, y), new SFSize(34, ROW),
                    DfAdminSkin.text(11, 700, DfUiTheme.ACCENT, false), "((o))"));
            this.add(new DfUiBarSettings.Txt(this.ud, new SFPoint(48, y), new SFSize(W - 56, ROW),
                    DfAdminSkin.text(12, 600, DfUiTheme.TEXT_ACCENT, false), n));
            y += ROW + 2;
        }
    }

    /** the number of lit segments (0..10) for a microphone level */
    static int level(double micLevel) {
        return (int) (Math.min(1.0, micLevel * 6) * 10);
    }

    /** light the first lv segments: only the segments whose state changed are touched */
    private void level(int lv) {
        if (lv == this.shownLevel) return;
        for (int i = 0; i < 10; i++) {
            boolean on = i < lv;
            if (this.shownLevel >= 0 && on == i < this.shownLevel) continue;
            this.segOff[i].ht(on);
            this.segOn[i].ht(!on);
            this.segHi[i].ht(!on);
        }
        this.shownLevel = lv;
    }

    private void card(int y, int w) {
        this.add(new ids(this.ud, null, new SFPoint(0, y), new SFSize(w, ROW), this.sk.flatCard));
        this.add(new kkb(this.ud, null, new SFPoint(0, y), new SFSize(w, ROW), this.sk.cardBorder));
    }

    private void add(eqi c) {
        this.c(c);
        this.comps.add(c);
    }
}
