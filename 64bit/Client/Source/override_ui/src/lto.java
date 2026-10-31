// override_ui (stage 3): the hotbar slot button = the jar's lto plus: the icon is scaled with the slot (DfUiSlotIcon:
// 1:1 at 32 px, magnified up to 2x at 64 px), and a locked bar refuses to start a drag (the click still activates the
// slot). Same members as the jar's class.
// Action bar step 1 (2026-10-22, Source/notes/actionbar_roa_comparison.md): click-through overlays on top of the icon -
// an accent flash when the slot fires (DfUiSlotFx, fed by lxf.cv), a radial cooldown sweep (24 pre-rendered frames,
// gui/dfui/hud/sweep_NN, swapped per frame) with the seconds left, and the stack count of item slots (total of every
// stack of that item in the backpack). Step 2: in bind mode (DfUiBindMode) the slot under the pointer is outlined and
// a press neither fires the slot nor starts a drag.
// Weapon pair (2026-10-23, Source/notes/actionbar_pairs_parry.md): a pair slot shows both icons split diagonally - the
// weapon in the top-left 70 %, the off-hand in the bottom-right 60 % on top (dimmed when the player has none); no pip.
import java.util.Collection;
import java.util.Iterator;
import spenefett.gui.framework.components.SFComponentText$ALIGNMENT_X;
import spenefett.gui.framework.components.SFComponentText$ALIGNMENT_Y;
import spenefett.gui.framework.components.controls.SFControlButton$Mode;
import spenefett.util.SFColorRGBA;
import spenefett.util.SFPoint;
import spenefett.util.SFSize;

public class lto
extends gh
implements fzu {
    private final iiv bd = new iiv(null);
    public final int gcR;
    public final int gcS;
    public final hcz cDn = new hjm(this);
    private boolean Initialized;
    private hgi ltX;
    private DfUiBarSettings.IconBox pairBox;      // weapon pair: the off-hand icon (click-through)
    private inm pairShown;                        // the off-hand class shown, null = not a pair

    // ---- step 1/2 overlays (all click-through, re-added above the icon whenever the icon is rebuilt) ----
    static final int SWEEP_FRAMES = 24;
    static final lzk FLASH = new lzk(64, 64, "gui/dfui/hud/flash.dds", true, true);
    static final lzk[] SWEEP = sweep();
    static final lzk[] BIND = {
        new lzk(32, 32, "gui/dfui/hud/slot_bind_32.dds"), new lzk(36, 36, "gui/dfui/hud/slot_bind_36.dds"),
        new lzk(40, 40, "gui/dfui/hud/slot_bind_40.dds"), new lzk(44, 44, "gui/dfui/hud/slot_bind_44.dds"),
        new lzk(48, 48, "gui/dfui/hud/slot_bind_48.dds"), new lzk(52, 52, "gui/dfui/hud/slot_bind_52.dds"),
        new lzk(56, 56, "gui/dfui/hud/slot_bind_56.dds"), new lzk(60, 60, "gui/dfui/hud/slot_bind_60.dds"),
        new lzk(64, 64, "gui/dfui/hud/slot_bind_64.dds")};
    private DfUiOverlay fxSweep;
    private DfUiOverlay fxFlash;
    private DfUiOverlay fxBind;
    private DfUiOverlay fxReady;                 // step 6: this slot's spell is readied (aim with the crosshair, click)
    private boolean fxReadyShown;
    private DfUiText fxSecs;
    private DfUiBadge fxCount;
    private DfUiBadge fxPip;
    private String fxPipText = "";
    private int fxPipMode = -1;
    private int fxFrame = -1;
    private String fxSecsText = "";
    private String fxCountText = "";
    private float fxFlashAlpha = -1.0f;
    private boolean fxBindShown;
    private double fxNextCount;
    private int fxSecsKey = Integer.MIN_VALUE;      // perf: seconds() only when the displayed second / tenth changes
    private String fxSecsKeyText = "";
    private int fxPipCur = -1, fxPipCnt = -1;     // perf: the "2/5" pip string only when the entry / count changes
    private String fxPipStr = "";
    private final hcz fxTick = new DfUiTick(this);

    static lzk[] sweep() {
        lzk[] r = new lzk[SWEEP_FRAMES];
        for (int i = 0; i < SWEEP_FRAMES; i++) {
            r[i] = new lzk(64, 64, "gui/dfui/hud/sweep_" + (i < 10 ? "0" : "") + i + ".dds", true, true);
        }
        return r;
    }

    public lto(bcs bcs2, String string, SFPoint sFPoint, SFSize sFSize, bjl bjl2, int n2, int n3) {
        super(bcs2, string, sFPoint, sFSize, SFControlButton$Mode.Click, bjl2);
        this.gcR = n2;
        this.gcS = n3;
    }

    public final void refresh() {
        inm inm2 = this.cN().aHP.ct(this.gcR, this.gcS);
        assert (inm2 != null);
        lqj lqj2 = this.cN().aHP.cu(this.gcR, this.gcS);
        fic dfModel = this.cN().aHP.dfSlot(this.gcR, this.gcS);
        inm dfOff = dfModel.dfPairOff();
        if (this.ltX != null && (inm2 != this.ltX.hWb || lqj2 != this.ltX.fgo || dfOff != this.pairShown)) {
            this.cqM();
        }
        if (this.ltX == null) {
            this.a(inm2, lqj2);
        }
        this.cqL();
    }

    @Override
    public void df() {
        assert (this.Initialized);
        assert (this.cM().bAE.acF());
        if (this.eE()) {
            this.eO();
        }
    }

    @Override
    public void dg() {
        this.cqK();
    }

    @Override
    public boolean a(alc alc2, boolean bl2) {
        if (alc2 instanceof gur) {
            if (!bl2) {
                this.b(this.cM().bAE.acA());
                this.cN().aHP.cs(this.gcR, this.gcS);
                return false;
            }
        } else {
            if (alc2 instanceof hlw) {
                hlw hlw2 = (hlw)alc2;
                return hlw2.a(this, bl2);
            }
            return false;
        }
        return true;
    }

    @Override
    public void dh() {
    }

    @Override
    protected void A() {
        assert (!this.Initialized);
        super.A();
        this.k(true);
        this.Initialized = true;
        this.fvt.JP.aun().a(true, this.fxTick);
    }

    @Override
    protected void B() {
        assert (this.Initialized);
        this.fvt.JP.aun().a(false, this.fxTick);
        if (this.ltX != null) {
            this.pp(false);
        }
        this.k(false);
        super.B();
        this.Initialized = false;
    }

    @Override
    protected void G() {
        assert (this.Initialized);
        super.G();
        if (DfUiBindMode.isActive()) {
            return;     // bind mode: the press picks the slot for the key; no drag
        }
        eqi parent = this.aFV();
        if (parent instanceof hlw && ((hlw)parent).isLocked()) {
            return;     // locked bar: no drag out; the click (eK) still fires the slot
        }
        this.cM().bAE.b(this, this.fvt.bsZ());
    }

    @Override
    protected void eK() {
        super.eK();
        alc dfGrid = this.aFV();
        if (dfGrid instanceof hlw && ((hlw)dfGrid).dfPick != null) {      // a slot picture in Action Bar Settings: select it
            ((hlw)dfGrid).dfPick.picked(this.gcR, this.gcS);
            return;
        }
        if (DfUiBindMode.isActive()) {
            return;     // bind mode: clicking a slot never fires it
        }
        if (this.fvt.bsW()) {                     // step 4: Alt+click switches normal / cycle / priority
            fic f = this.cN().aHP.dfSlot(this.gcR, this.gcS);
            if (f.dfIsPair()) {
                DfUiHotbar.say(this, "Weapon pair " + DfUiSlotList.name(f.dfPairMain()) + " + " + DfUiSlotList.name(f.dfPairOff())
                        + ": Shift+click to split it", false);
                return;
            }
            int next = (f.dfMode() + 1) % 3;
            f.dfSetMode(next);
            this.cN().aHP.dfChanged(this.gcR, this.gcS);
            DfUiHotbar.say(this, "Set " + (this.gcS + 1) + ", slot " + this.cN().aHP.LW(this.gcR) + ": " + DfUiSlotList.modeName(next)
                    + (f.dfCount() < 2 ? " (Ctrl+drop more onto it)" : " - " + f.dfCount() + " entries"), false);
            return;
        }
        if (this.fvt.bsV()) {                     // 2026-10-24: Ctrl+click lists the slot's entries (DfUiSlotMenu)
            DfUiSlotMenu.open(this.cM(), this.gcR, this.gcS);
            return;
        }
        if (this.fvt.bsU()) {                     // step 6: Shift+click opens Action Bar Settings on this slot
            DfUiBarSettings.openSlot(this.cM(), this.gcR, this.gcS);
            return;
        }
        // 2026-10-22 (ui_overhaul 5i): fire exactly this slot, like its own key does (fic.a -> lxf.cv). The jar's
        // cw(row, col) + crP() also made the clicked slot's set the ACTIVE set, so a click on bar 2 silently re-pointed
        // the row keys 1..0 (and, with bar 1 following the active set, would have flipped bar 1).
        this.cN().aHP.cv(this.gcS, this.gcR);
        this.cN().aHP.dfReleased(this.gcS, this.gcR);   // a click is press + release (cast types Quick / Release)
    }

    protected final bcs cM() {
        return (bcs)this.fvt;
    }

    protected final amh cN() {
        return this.cM().cN();
    }

    private void cqK() {
        assert (this.Initialized);
        SFColorRGBA sFColorRGBA = SFColorRGBA.COLORSHIFT_NEUTRAL;
        if (this.ltX.fgo == null) {
            sFColorRGBA = sFColorRGBA.newShiftedBy(this.cM().byg.kbk);
        } else if (this.ltX.fgo.isConstructed() && !this.ltX.fgo.isEnabled()) {
            sFColorRGBA = sFColorRGBA.newShiftedBy(this.cM().kCZ.arp);
        }
        if (this.cM().bAE.acF() && this.cM().bAE.acy() == this) {
            if (!this.cM().bAE.acz()) {
                sFColorRGBA = sFColorRGBA.newShiftedBy(this.cM().byg.kbh);
            }
        } else if (this.aGp()) {
            sFColorRGBA = sFColorRGBA.newShiftedBy(this.cM().kCZ.arq);
        }
        this.bd.T(sFColorRGBA);
    }

    private void cqL() {
        lqj lqj2 = this.cN().aHP.cu(this.gcR, this.gcS);
        // 2026-10-24 (tester: "a spell is greyed out with my sword out and I cannot set the bind"): the jar disabled the
        // button while its skill / item could not be used now (wrong weapon in hand, item not owned) - a disabled slot took
        // no click, so it could not be picked for a key, opened with Shift+click, listed with Ctrl+click or dragged. It
        // stays grey (cqK tints it) but is always clickable; using it still follows the game's rules (lxf.cv).
        this.pv(false);
        this.cqK();
    }

    private void a(inm inm2, lqj lqj2) {
        assert (this.ltX == null);
        if (inm2 instanceof aur) {
            this.ltX = new fzj(this.cM(), null, SFPoint.ZERO, this.getSize(), (clk)lqj2, (aur)inm2, true, false, false, true);
            DfUiSlotIcon.fit(this.ltX.hM, inm2.kW(), this.getSize());   // fzj shows the kW() rectangle (heo, bl2 = true)
        } else if (inm2 instanceof bie) {
            this.ltX = new DfUiSlotIcon(this.cM(), SFPoint.ZERO, Math.min(this.getWidth(), this.getHeight()), (bie)inm2, (gft)lqj2);
        } else assert (false) : lqj2;
        fic dfPair = this.cN().aHP.dfSlot(this.gcR, this.gcS);
        if (dfPair.dfIsPair()) {                  // weapon pair: the weapon icon shrinks to the top-left (before init, like the fit above)
            int side = Math.max(16, Math.min(this.getWidth(), this.getHeight()) * 70 / 100);
            DfUiSlotIcon.fit(this.ltX.hM, inm2.kW(), new SFSize(side, side));
        }
        this.c(this.ltX);
        this.pairIcon(inm2);
        this.pp(true);
        this.overlays();
    }

    /** weapon pair: shrink the weapon icon to the top-left and put the off-hand icon bottom-right */
    private void pairIcon(inm main) {
        this.pairShown = null;
        this.pairBox = null;
        fic f = this.cN().aHP.dfSlot(this.gcR, this.gcS);
        inm off = f.dfPairOff();
        if (off == null) return;
        this.pairShown = off;
        try {
            int w = this.getWidth(), h = this.getHeight(), side = Math.min(w, h);
            int small = Math.max(14, side * 60 / 100);
            SFSize sz = new SFSize(small, small);
            this.pairBox = new DfUiBarSettings.IconBox(this.cM(), new SFPoint(w - small, h - small), sz);
            DfUiOverlay ic = new DfUiOverlay(this.cM(), SFPoint.ZERO, null, off.kS());
            DfUiSlotIcon.fit(ic, off.kW(), sz);
            this.pairBox.c(ic);
            this.c(this.pairBox);
            boolean owned = false;
            for (Object o : lxw.a(this.cN().aHN.kNU.arS(), off)) {
                owned = true;
                break;
            }
            if (!owned) ic.b(new SFColorRGBA(1.0f, 1.0f, 1.0f, 0.35f));
        } catch (Throwable t) {
            dkh.c(4, "lto", "pair icon: " + t);
        }
    }

    /** (re)create the overlays above the icon */
    private void overlays() {
        if (this.fxSweep != null) {
            this.fxSweep.remove(); this.fxFlash.remove(); this.fxBind.remove(); this.fxSecs.remove(); this.fxCount.remove(); this.fxPip.remove(); this.fxReady.remove();
        }
        int w = this.getWidth(), h = this.getHeight(), side = Math.min(w, h);
        bcs b = this.cM();
        SFSize full = new SFSize(w, h);
        this.fxSweep = new DfUiOverlay(b, SFPoint.ZERO, full, SWEEP[SWEEP_FRAMES - 1]);
        this.c(this.fxSweep);
        this.fxSweep.ht(true);
        this.fxFlash = new DfUiOverlay(b, SFPoint.ZERO, full, FLASH);
        this.c(this.fxFlash);
        this.fxFlash.ht(true);
        int bi = Math.max(0, Math.min(BIND.length - 1, (DfUiHotbarLayout.snapSlot(side) - DfUiHotbarLayout.MIN_SLOT) / DfUiHotbarLayout.STEP));
        this.fxBind = new DfUiOverlay(b, SFPoint.ZERO, full, BIND[bi]);
        this.c(this.fxBind);
        this.fxBind.ht(true);
        this.fxReady = new DfUiOverlay(b, SFPoint.ZERO, full, BIND[bi]);
        this.c(this.fxReady);
        this.fxReady.ht(true);
        this.fxReadyShown = false;
        int secsPt = side <= 36 ? 12 : side <= 48 ? 14 : 16;
        this.fxSecs = new DfUiText(b, SFPoint.ZERO, full, DfUiTheme.font(secsPt, 700), DfUiTheme.TEXT, SFComponentText$ALIGNMENT_X.CENTER, SFComponentText$ALIGNMENT_Y.MIDDLE);
        this.c(this.fxSecs);
        int countPt = side <= 36 ? 10 : side <= 48 ? 11 : 12;
        // count (bottom right) and list pip (bottom left): dark rounded badges like the key label, laid out together
        this.fxCount = new DfUiBadge(b, this, countPt);
        this.fxPip = new DfUiBadge(b, this, countPt);
        this.fxPipText = "";
        this.fxPipMode = -1;
        this.fxFrame = -1; this.fxSecsText = ""; this.fxCountText = ""; this.fxFlashAlpha = -1.0f; this.fxBindShown = false; this.fxNextCount = 0.0;
    }

    /** every frame (DfUiTick): flash, cooldown sweep + seconds, stack count (4 Hz), bind-mode outline */
    final void tick() {
        if (!this.Initialized || this.ltX == null || this.fxSweep == null) return;
        // [audit3 L2-05] DfUiWeaponChain / DfUiCast / DfUiAutoTool.poll now run once per tick from jhk.doTick (DfUiBarPolls)
        this.cN().aHP.dfCyclePoll();            // cycle slots: move on once the readied entry was cast (cheap when idle)
        double now = this.fvt.JP.auk();
        // flash: fades out over FLASH_SECONDS after the slot fired (keys, clicks - lxf.cv)
        double age = DfUiSlotFx.age(this.gcS, this.gcR);
        float alpha = age < DfUiSlotFx.FLASH_SECONDS ? (float)(1.0 - age / DfUiSlotFx.FLASH_SECONDS) : 0.0f;
        if (alpha != this.fxFlashAlpha) {
            this.fxFlashAlpha = alpha;
            this.fxFlash.ht(alpha <= 0.0f);
            if (alpha > 0.0f) this.fxFlash.b(new SFColorRGBA(1.0f, 1.0f, 1.0f, alpha));
        }
        // cooldown: skills and spells carry their restart window (gft.bdF / bdG, the clock cew uses too)
        int frame = -1;
        String secs = "";
        lqj inst = this.ltX.fgo;
        if (inst instanceof gft) {
            gft g = (gft)inst;
            double st = g.bdF(), en = g.bdG();
            if (en > st && now >= st && now < en) {
                double left = en - now;
                double frac = left / (en - st);
                frame = Math.max(0, Math.min(SWEEP_FRAMES - 1, (int)Math.ceil(frac * SWEEP_FRAMES) - 1));
                secs = this.secondsCached(left);
                if (this.ltX instanceof DfUiSlotIcon) ((DfUiSlotIcon)this.ltX).hideRestartOverlay();
            }
        }
        if (frame != this.fxFrame) {
            this.fxFrame = frame;
            this.fxSweep.ht(frame < 0);
            if (frame >= 0) this.fxSweep.b(SWEEP[frame]);
        }
        if (!DfUiBarPrefs.cdSeconds) secs = "";             // Action Bar Settings: "Show cooldown seconds" off
        if (!secs.equals(this.fxSecsText)) {
            this.fxSecsText = secs;
            this.fxSecs.D(secs);
        }
        // stack count: items that stack show the total of every stack of that item (what the slot can still use)
        if (now >= this.fxNextCount) {
            this.fxNextCount = now + 0.25;
            String c = "";
            if (this.ltX.hWb instanceof aur && ((aur)this.ltX.hWb).zu()) {
                c = String.valueOf(this.total((aur)this.ltX.hWb));
            }
            if (!c.equals(this.fxCountText)) {
                this.fxCountText = c;
                this.fxPipText = null;                 // force the pip / count layout below
            }
        }
        // step 4: list slots show where they are ("2/5"; cycle in accent, priority in green)
        fic model = this.cN().aHP.dfSlot(this.gcR, this.gcS);
        String pip = "";
        if (model.dfIsList() && !model.dfIsPair()) {
            int pc = model.dfCurrent(), pn = model.dfCount();
            if (pc != this.fxPipCur || pn != this.fxPipCnt) {
                this.fxPipCur = pc;
                this.fxPipCnt = pn;
                this.fxPipStr = (pc + 1) + "/" + pn;
            }
            pip = this.fxPipStr;
        }
        if (!pip.equals(this.fxPipText) || model.dfMode() != this.fxPipMode) {
            this.fxPipText = pip;
            this.fxPipMode = model.dfMode();
            this.layoutBadges(pip, model.dfCurrent() + 1, model.dfMode());
        }
        // step 6: the readied skill / spell pulses (the aim indicator of cast type Normal; the crosshair is the game's)
        boolean ready = DfUiCast.isReadied(this.cN().aHP.dfPlayer(), this.ltX.fgo);
        if (ready != this.fxReadyShown) {
            this.fxReadyShown = ready;
            this.fxReady.ht(!ready);
        }
        if (ready) {
            float a = (float)(0.55 + 0.45 * Math.sin(now * 6.0));
            this.fxReady.b(new SFColorRGBA(1.0f, 1.0f, 1.0f, a));
        }
        // bind mode: outline the slot under the pointer
        boolean hover = DfUiBindMode.isActive() && this.contains(this.aFW());
        if (hover != this.fxBindShown) {
            this.fxBindShown = hover;
            this.fxBind.ht(!hover);
        }
    }

    /**
     * Count bottom-right, pip bottom-left, never touching: if both do not fit side by side the pip shortens to its
     * position ("2"); still too tight, it moves to the top-left corner on slots of 44 px and more (the key badge sits
     * top-right), else it is left out (the tooltip still lists the entries).
     */
    private void layoutBadges(String pip, int position, int mode) {
        int w = this.getWidth(), h = this.getHeight();
        String count = this.fxCountText;
        int cw = this.fxCount.widthFor(count);
        if (cw > 0) {
            this.fxCount.show(count, w - 1 - cw, h - 1 - this.fxCount.h, "0".equals(count) ? DfUiTheme.DANGER : DfUiTheme.TEXT);
        } else {
            this.fxCount.hide();
        }
        if (pip.length() == 0) {
            this.fxPip.hide();
            return;
        }
        spenefett.util.SFColorRGBA colour = mode == fic.MODE_FIRST ? DfUiTheme.OK : DfUiTheme.TEXT_ACCENT;
        int room = w - 2 - (cw > 0 ? cw + 2 : 0);
        String t = pip;
        if (this.fxPip.widthFor(t) > room) t = String.valueOf(position);
        if (this.fxPip.widthFor(t) <= room) {
            this.fxPip.show(t, 1, h - 1 - this.fxPip.h, colour);
        } else if (Math.min(w, h) >= 44) {
            this.fxPip.show(pip, 1, 1, colour);
        } else {
            this.fxPip.hide();
        }
    }

    private int total(aur item) {
        try {
            Collection all = lxw.a(this.cN().aHN.kNU.arS(), item);
            int n = 0;
            for (Iterator it = all.iterator(); it.hasNext();) {
                Object o = it.next();
                if (o instanceof clk) n += ((clk)o).eo();
            }
            return n;
        } catch (Throwable t) {
            return 0;
        }
    }

    /** seconds(t), but the String is rebuilt only when the shown value changes (it did so every frame of a cooldown) */
    private String secondsCached(double t) {
        int key = t >= 60.0 ? 1000000 + (int)Math.ceil(t / 60.0) : t >= 3.0 ? (int)Math.ceil(t) : -(int)Math.ceil(t * 10.0);
        if (key != this.fxSecsKey) {
            this.fxSecsKey = key;
            this.fxSecsKeyText = seconds(t);
        }
        return this.fxSecsKeyText;
    }

    /** 75 s -> "2m", 12.3 -> "13", 4.2 -> "5", 2.4 -> "2.4" */
    static String seconds(double t) {
        if (t >= 60.0) return ((int)Math.ceil(t / 60.0)) + "m";
        if (t >= 3.0) return String.valueOf((int)Math.ceil(t));
        int tenths = (int)Math.ceil(t * 10.0);
        return (tenths / 10) + "." + (tenths % 10);
    }

    private void cqM() {
        assert (this.ltX != null);
        this.pp(false);
        if (this.ltX.isInitialized()) {
            this.ltX.remove();
        }
        this.ltX = null;
        if (this.pairBox != null) {
            if (this.pairBox.isInitialized()) this.pairBox.remove();
            this.pairBox = null;
        }
        this.pairShown = null;
    }

    private void pp(boolean bl2) {
        this.bd.a(bl2, this.ltX.hM);
        if (this.ltX.fgo != null) {
            this.ltX.fgo.gO().a(bl2, this.cDn);
        }
    }

    private void k(boolean bl2) {
        assert (kax.nt(bl2));
    }

    static /* synthetic */ void a(lto lto2) {
        lto2.cqL();
    }
}
