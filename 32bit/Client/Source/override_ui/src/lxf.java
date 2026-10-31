// override_ui (action bar step 1): the jar's hotbar model lxf, unchanged except one line in cv(): after the slot's skill /
// item is handed to kwk.m, DfUiSlotFx.fired(col, row) records the time (slot flash) and plays the click. Nothing else
// differs: same members, same persistence (Hotbar/Items/ColN/RowM, ColumnSelector), so the skills, spells and backpack
// windows and every saved file behave exactly as before.
// Step 4 (multi-item slots, fic): cv() lets a list slot pick its entry (priority: the first one usable now) and move on
// after a use (cycle); dfAppend() adds a dropped thing to a slot's list (Ctrl+drop, or any drop on a list slot); crQ()
// also refreshes what priority slots show when the inventory changes. Steps 6/7 hook key release (dfReleased).
// 2026-10-23 (Source/notes/actionbar_pairs_parry.md): weapon pair slots (fic.MODE_PAIR) equip weapon + off-hand in one
// press (DfUiWeaponChain.usePair); a slot holding s_Parry goes through the parry key's own path in jhk (DfUiBarParry
// queue: Hold / Toggle like the key); every edit of a slot asks DfUiBarSave for a save (debounced, not only on exit).
/*
 * Decompiled with CFR 0.152.
 */
import java.util.Collection;
import java.util.Iterator;
import java.util.List;
import spenefett.util.SFPersistence;
import spenefett.util.SFSize;

public class lxf
implements djv {
    public static final SFSize lAu = new SFSize(10, 10);
    private static final xr bK = xr.Xf;
    private final kwk aHN;
    private final esj gN;
    private final iei[] lAv;
    private final fij[] lAw;
    private final DfUiRowKey[] dfRows = new DfUiRowKey[10];   // step 6: row keys with key-up (registered instead of lAw)
    private final boolean[] dfDown = new boolean[100];         // step 7: slot key held (col * 10 + row), for releases during a swap
    private final fic[][] lAx;
    private final eys lAy;
    public final ksx lAz;
    public final dfq lAA;
    public final ksx lAB;
    public final dfq lAC;
    private final aum lAD;
    private final fak lAE;
    private final fak lAF;
    private final aum lAG;
    private final fak lAH;
    private final fak lAI;
    private final hcz ox;
    private boolean Initialized;

    public lxf(kwk kwk2, esj esj2) {
        int n2;
        this.lAv = new iei[lxf.lAu.W];
        this.lAw = new fij[lxf.lAu.H];
        this.lAx = new fic[lxf.lAu.H][lxf.lAu.W];
        this.lAy = new eys();
        this.lAz = new ksx(0, lxf.lAu.W - 1);
        this.lAA = this.lAz.cfY();
        this.lAB = new ksx(0, lxf.lAu.H - 1);
        this.lAC = this.lAB.cfY();
        this.lAD = new cav(this);
        this.lAE = new caw(this);
        this.lAF = new cao(this);
        this.lAG = new cap(this);
        this.lAH = new caq(this);
        this.lAI = new cas(this);
        this.ox = new caz(this);
        this.aHN = kwk2;
        this.gN = esj2;
        for (n2 = 0; n2 < lxf.lAu.H; ++n2) {
            for (int i2 = 0; i2 < lxf.lAu.W; ++i2) {
                this.lAx[n2][i2] = new fic(this, n2, i2);
            }
        }
        for (n2 = 0; n2 < lxf.lAu.W; ++n2) {
            this.lAv[n2] = new iei(this, n2);
        }
        for (n2 = 0; n2 < lxf.lAu.H; ++n2) {
            this.lAw[n2] = new fij(this, n2);
            this.dfRows[n2] = new DfUiRowKey(this, n2);
        }
        this.d(true);
        this.Initialized = true;
    }

    public void dispose() {
        int n2;
        assert (this.Initialized);
        assert (this.lAy.isEmpty());
        this.d(false);
        for (n2 = 0; n2 < lxf.lAu.W; ++n2) {
            this.lAv[n2] = null;
        }
        for (n2 = 0; n2 < lxf.lAu.H; ++n2) {
            this.lAw[n2] = null;
        }
        for (n2 = 0; n2 < lxf.lAu.H; ++n2) {
            for (int i2 = 0; i2 < lxf.lAu.W; ++i2) {
                this.lAx[n2][i2].dispose();
                this.lAx[n2][i2] = null;
            }
        }
        this.Initialized = false;
    }

    public final hbe LV(int n2) {
        assert (this.Initialized);
        int n3 = n2 + 1;
        if (n3 == 10) {
            n3 = 0;
        }
        return new lns(Integer.toString(n3));
    }

    public final String LW(int n2) {
        assert (this.Initialized);
        int n3 = n2 + 1;
        if (n3 == 10) {
            n3 = 0;
        }
        return Integer.toString(n3);
    }

    public final gve crO() {
        return this.lAy;
    }

    public final boolean cs(int n2, int n3) {
        assert (this.Initialized);
        assert (n2 >= 0 && n2 < lxf.lAu.H);
        assert (n3 >= 0 && n3 < lxf.lAu.W);
        if (this.lAx[n2][n3].aOV()) {
            this.crR();
            DfUiBarSave.request();
        }
        return true;
    }

    public final inm ct(int n2, int n3) {
        assert (this.Initialized);
        return this.lAx[n2][n3].aOX();
    }

    public final lqj cu(int n2, int n3) {
        assert (this.Initialized);
        return this.lAx[n2][n3].aOW();
    }

    public final void a(int n2, int n3, lqj lqj2) {
        assert (this.Initialized);
        if (this.lAx[n2][n3].h(lqj2)) {
            this.crR();
            DfUiBarSave.request();
        }
    }

    public final void crP() {
        assert (this.Initialized);
        int n2 = this.lAC.getValue();
        int n3 = this.lAA.getValue();
        this.cv(n3, n2);
    }

    public final void cv(int n2, int n3) {
        assert (this.Initialized);
        if (DfUiSpectate.on) return;                                // arena spectate: the action bar does not fire
        fic f = this.lAx[n3][n2];
        if (f.dfIsPair()) {                                         // weapon + off-hand in one press
            this.dfDown[n2 * 10 + n3] = true;
            if (this.dfUsePair(f, n2, n3)) {
                DfUiSlotFx.fired(n2, n3);
                int sw = f.dfSwitchSet();
                if (sw >= 0 && sw != this.lAA.getValue()) {
                    this.lAA.l(sw);
                }
            }
            return;
        }
        boolean changed = f.dfPickForUse(this);
        lqj lqj2 = f.aOW();
        if (lqj2 instanceof gft && dfIsParry(lqj2)) {               // the parry key's path (Hold / Toggle), see DfUiBarParry
            this.dfDown[n2 * 10 + n3] = true;
            DfUiBarParry.queuePress();
            DfUiSlotFx.fired(n2, n3);
            if (changed) this.crR();
            return;
        }
        // cycle slot + skill / spell cast later than the press (Normal, Quick, Release): the slot stays on the entry it
        // readies until that entry is cast (DfUiSlotCycle); a press while it is readied and not cast skips to the next
        boolean defer = f.dfMode() == fic.MODE_CYCLE && f.dfCount() > 1 && lqj2 instanceof gft && f.dfCast() != fic.CAST_AUTO;
        if (defer && DfUiSlotCycle.rePressSkips(n2, n3, f.dfCurrent(), lqj2, this.aHN.bFC())) {
            DfUiSlotCycle.clear();
            changed |= f.dfAfterUse(this);
            lqj2 = f.aOW();
            defer = lqj2 instanceof gft;
        }
        // 2026-10-24: a skill with "Equip first" is greyed while the wrong weapon is out (the game's check); the press still
        // goes through so its weapon comes out first and the skill follows (DfUiSkillAfterWeapon), as the option promises
        boolean dfEquipFirst = lqj2 instanceof gft && f.dfWeapon() != null && lqj2.isConstructed();
        if (lqj2 != null && lqj2.isConstructed() && (lqj2.isEnabled() || dfEquipFirst)) {
            this.dfDown[n2 * 10 + n3] = true;
            if (f.dfDrawWeapon() && DfUiBarPrefs.weaponDraw && DfUiWeaponChain.isWeapon(lqj2)) {
                DfUiWeaponChain.use(this.aHN, (clk)lqj2, f.dfAutoParry() ? AUTO_PARRY : null);   // weapon: in the hands and drawn, one press (RoA AutoParry after)
            } else if (lqj2 instanceof gft && f.dfWeapon() != null) {
                this.dfSkillWithWeapon(f, (gft)lqj2, n2, n3);         // step 7: its weapon first, then the skill
            } else {
                this.dfUseSkill(lqj2, f.dfCast(), n2, n3);
            }
            DfUiSlotFx.fired(n2, n3);
            if (defer) {
                gft g = (gft)lqj2;
                DfUiSlotCycle.arm(n2, n3, f.dfCurrent(), g, g.bdF(), g.bdG(), f.dfCast() == fic.CAST_NORMAL);
            } else {
                if (DfUiSlotCycle.armedOn(n2, n3)) DfUiSlotCycle.clear();
                changed |= f.dfAfterUse(this);                      // items / Auto: the press is the use
            }
            int sw = f.dfSwitchSet();                               // step 6: switch to another set after the use
            if (sw >= 0 && sw != this.lAA.getValue()) {
                this.lAA.l(sw);
            }
        }
        if (changed) {
            this.crR();
            DfUiBarSave.request();                                  // cycle slots moved on (CurrentIndex)
        }
    }

    /**
     * Every frame (lto.tick): the armed cycle slot (DfUiSlotCycle) moves on once its readied entry was cast (its restart
     * window changed); with cast type Normal the next entry is readied right away if the cast one was still readied, so
     * the left mouse button casts what the slot shows.
     */
    final void dfCyclePoll() {
        if (DfUiSlotPairHold.tick(System.nanoTime() / 1000000L)) {   // weapon pair key held past the tap time, both out
            DfUiBarParry.queueHoldPress();
        }
        int c = DfUiSlotCycle.armedCol();
        if (c < 0) return;
        int r = DfUiSlotCycle.armedRow();
        fic f = this.lAx[r][c];
        lqj cur = f.aOW();
        double st = 0.0, en = 0.0;
        if (cur instanceof gft) {
            st = ((gft)cur).bdF();
            en = ((gft)cur).bdG();
        }
        int res = DfUiSlotCycle.check(f.dfCurrent(), cur, st, en, this.aHN.bFC());
        if (res != DfUiSlotCycle.CAST && res != DfUiSlotCycle.CAST_READY_NEXT) return;
        f.dfAfterUse(this);
        this.crR();
        DfUiBarSave.request();
        lqj next = f.aOW();
        if (res == DfUiSlotCycle.CAST_READY_NEXT && next instanceof gft && next != cur && next.isConstructed() && next.isEnabled()) {
            gft g = (gft)next;
            this.aHN.m(g);                                          // ready what the slot now shows (the hotbar's own request)
            DfUiSlotCycle.arm(c, r, f.dfCurrent(), g, g.bdF(), g.bdG(), true);
        }
    }

    /** RoA AutoParry: the chain is done (weapon / pair out and drawn): raise parry, kept up like Toggle (jhk, queue code 5) */
    static final Runnable AUTO_PARRY = new Runnable() {
        public void run() {
            DfUiBarParry.queueAutoRaise();
        }
    };

    /** the slot's thing is the parry skill (s_Parry) */
    static boolean dfIsParry(lqj l) {
        try {
            return l != null && l.hWb != null && arc.aST > 0 && l.hWb.Type == arc.aST;
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * Weapon pair: the weapon (the one in the hands if it is of that class, else the player's first) and the off-hand
     * (an equipped one of that class if any, else the first) - both only looked up among the player's own items.
     */
    private boolean dfUsePair(fic f, final int col, final int row) {
        inm mainC = f.dfPairMain(), offC = f.dfPairOff();
        clk hand = this.aHN.chR();
        clk main = hand != null && eoq.f(hand.hWb, mainC) ? hand : this.dfItem(mainC, false);
        clk off = this.dfItem(offC, true);
        if (main == null) {
            DfUiHotbar.sayActive("You have no " + DfUiSlotList.name(mainC) + " for this weapon pair", true);
            return false;
        }
        if (off == null) {
            DfUiHotbar.sayActive("You have no " + DfUiSlotList.name(offC) + " - only the weapon", true);
        }
        boolean draw = f.dfDrawWeapon() && DfUiBarPrefs.weaponDraw;
        boolean holdParry = f.dfPairParry() && !f.dfAutoParry();
        if (holdParry) {
            // "Parry with this key": already out and drawn -> this press parries at once (while held); else tap = out, hold = out + parry
            boolean out = DfUiWeaponChain.same(hand, main) && this.aHN.chS() && (off == null || DfUiWeaponChain.equipped(this.aHN, off));
            DfUiSlotPairHold.pressed(col, row, System.nanoTime() / 1000000L, out);
        }
        Runnable ready = f.dfAutoParry() ? AUTO_PARRY : !f.dfPairParry() ? null : new Runnable() {
            public void run() {
                DfUiSlotPairHold.chainDone(col, row);               // both out (or nothing to do): a held key may parry now
            }
        };
        DfUiWeaponChain.usePair(this.aHN, main, off, draw, ready);
        if (holdParry && DfUiSlotPairHold.tick(System.nanoTime() / 1000000L)) {
            DfUiBarParry.queueHoldPress();                          // already out: parry starts with this press
        }
        return true;
    }

    /** the player's item of a class: an equipped one first (if preferEquipped), else the first found; null none */
    private clk dfItem(inm c, boolean preferEquipped) {
        if (c == null) return null;
        try {
            clk first = null;
            for (Object o : lxw.a(this.aHN.kNU.arS(), c)) {
                if (!(o instanceof clk)) continue;
                clk k = (clk)o;
                if (first == null) first = k;
                if (preferEquipped && k.Xa()) return k;
            }
            return first;
        } catch (Throwable t) {
            return null;
        }
    }

    /** make slot (row, col) a weapon pair (drop of the second item); DfUiHotbar tells the player */
    public final boolean dfMakePair(int row, int col, inm main, inm off) {
        if (!this.lAx[row][col].dfMakePair(this, main, off)) return false;
        this.crR();
        DfUiBarSave.request();
        return true;
    }

    /** replace one half (0 weapon, 1 off-hand) of the pair on slot (row, col) */
    public final boolean dfPairSet(int row, int col, int idx, inm c) {
        if (!this.lAx[row][col].dfSetPairPart(this, idx, c)) return false;
        this.crR();
        DfUiBarSave.request();
        return true;
    }

    // ---- step 4 helpers (fic and the bar use them) ----

    /** the player (hands, current skill, activation) */
    final kwk dfPlayer() {
        return this.aHN;
    }

    /** empty every slot of every set (RoA import / its Undo, which then read a whole bar) */
    public final void dfClearAll() {
        for (int r = 0; r < lxf.lAu.H; ++r) {
            for (int c = 0; c < lxf.lAu.W; ++c) {
                this.lAx[r][c].dfClearAll();
            }
        }
        this.crR();
    }

    /** the slot object (row, col) */
    public final fic dfSlot(int row, int col) {
        return this.lAx[row][col];
    }

    /** the player's first instance of a skill / spell / item class, or null (the same lookup crQ uses) */
    final lqj dfResolve(inm c) {
        if (c == null) return null;
        try {
            return this.a(c, (List)null);
        } catch (Throwable t) {
            return null;
        }
    }

    /** still the player's (crQ's test) */
    final boolean dfOwned(lqj l) {
        return l != null && this.aHN.kNU.d(l);
    }

    /** add a dropped thing to slot (row, col)'s list; an empty slot just takes it. false if it was already there / full */
    public final boolean dfAppend(int row, int col, lqj inst) {
        assert (this.Initialized);
        fic f = this.lAx[row][col];
        if (f.aOX() == null) {
            this.a(row, col, inst);
            return true;
        }
        if (f.dfAppend(inst.hWb)) {
            this.crR();
            DfUiBarSave.request();
            return true;
        }
        return false;
    }

    /** a list slot's mode changed or entries were edited: refresh what it shows and tell the bars */
    public final void dfChanged(int row, int col) {
        fic f = this.lAx[row][col];
        f.dfSelect(this, f.dfCurrent());
        f.dfRefreshDisplay(this);
        this.crR();
        DfUiBarSave.request();
    }

    /** key up on a slot (per-slot bind or row key); used by the cast types of step 6 */
    final void dfReleased(int col, int row) {
        if (DfUiSlotPairHold.released(col, row)) {                 // weapon pair held into a parry: key up drops it
            DfUiBarParry.queueHoldRelease();
        }
        if (col >= 0 && col < 10 && row >= 0 && row < 10) {
            boolean wasDown = this.dfDown[col * 10 + row];
            this.dfDown[col * 10 + row] = false;
            if (wasDown && dfIsParry(this.lAx[row][col].aOW())) {    // parry slot: key up (Hold drops parry)
                DfUiBarParry.queueRelease();
                return;
            }
        }
        DfUiCast.release(col, row);
    }

    final boolean dfKeyDown(int col, int row) {
        return col >= 0 && col < 10 && row >= 0 && row < 10 && this.dfDown[col * 10 + row];
    }

    /** use a skill / item the way its slot is set up (cast type for skills and spells) */
    final void dfUseSkill(lqj l, int cast, int col, int row) {
        if (l instanceof gft && cast != fic.CAST_NORMAL) {
            DfUiCast.press(this.aHN, (gft)l, cast, col, row);       // step 6: quick / auto / release
        } else {
            this.aHN.m(l);
        }
    }

    /**
     * Step 7: the slot's skill wants a weapon (fic.dfWeapon, a class). Any weapon of that class already in the hands counts
     * (no needless swap); else the player's first one is put in the hands, drawn (DfUiWeaponChain, waiting for the
     * server's inventory updates), and the skill is used after that (DfUiSkillAfterWeapon, cast type kept).
     */
    private void dfSkillWithWeapon(fic f, gft skill, int col, int row) {
        inm want = f.dfWeapon();
        clk hand = this.aHN.chR();
        clk w = null;
        if (hand != null && eoq.f(hand.hWb, want)) {
            w = hand;
        } else {
            lqj found = this.dfResolve(want);
            if (found instanceof clk) w = (clk)found;
        }
        if (w == null) {
            DfUiHotbar.sayActive("You have no " + DfUiSlotList.name(want) + " - using the skill without it", true);
            this.dfUseSkill(skill, f.dfCast(), col, row);
            return;
        }
        DfUiWeaponChain.use(this.aHN, w, new DfUiSkillAfterWeapon(this, skill, f.dfCast(), col, row));
    }

    public final void cw(int n2, int n3) {
        this.lAC.l(n2);
        this.lAA.l(n3);
    }

    public final void p(int n2, int n3, int n4, int n5) {
        if (this.lAx[n2][n3].a(this.lAx[n4][n5])) {
            this.crR();
            DfUiBarSave.request();
        }
    }

    @Override
    public boolean persistentPersist(SFPersistence sFPersistence) {
        boolean bl2 = false;
        bl2 |= sFPersistence.persist("ColumnSelector", this.lAA);
        bl2 |= this.o(sFPersistence.newScope("Items"));
        if (sFPersistence.isReading()) {
            bl2 |= this.crQ();
        }
        if (bl2) {
            this.crR();
        }
        return bl2;
    }

    private boolean o(SFPersistence sFPersistence) {
        boolean bl2 = false;
        for (int i2 = 0; i2 < lxf.lAu.W; ++i2) {
            bl2 |= this.a(i2, sFPersistence.newScope("Col" + (i2 + 1)));
        }
        return bl2;
    }

    private boolean a(int n2, SFPersistence sFPersistence) {
        boolean bl2 = false;
        for (int i2 = 0; i2 < lxf.lAu.H; ++i2) {
            bl2 |= sFPersistence.persist("Row" + (i2 + 1), this.lAx[i2][n2]);
        }
        return bl2;
    }

    private boolean crQ() {
        boolean bl2 = false;
        for (int i2 = 0; i2 < lxf.lAu.W; ++i2) {
            for (int i3 = 0; i3 < lxf.lAu.H; ++i3) {
                lqj lqj2;
                fic fic2 = this.lAx[i3][i2];
                if (fic2.aOX() == null || (lqj2 = fic2.aOW()) != null && this.aHN.kNU.d(lqj2) || (lqj2 = this.a(fic2.aOX(), fic2.getAttributes())) == fic2.aOW()) continue;
                fic2.h(lqj2);
                bl2 = true;
            }
        }
        for (int i2 = 0; i2 < lxf.lAu.W; ++i2) {
            for (int i3 = 0; i3 < lxf.lAu.H; ++i3) {
                bl2 |= this.lAx[i3][i2].dfRefreshDisplay(this);     // step 4: priority slots show what they would use now
            }
        }
        return bl2;
    }

    private void LX(int n2) {
        lqj lqj2;
        assert (n2 == 1 || n2 == -1);
        int n3 = this.lAC.getValue() + n2;
        if (n3 < 0) {
            n3 = lxf.lAu.H - 1;
        } else if (n3 >= lxf.lAu.H) {
            n3 = 0;
        }
        int n4 = n3;
        while ((lqj2 = this.cu(n3, this.lAA.getValue())) == null || !lqj2.isConstructed() || !lqj2.isEnabled()) {
            if ((n3 += n2) < 0) {
                n3 = lxf.lAu.H - 1;
            } else if (n3 >= lxf.lAu.H) {
                n3 = 0;
            }
            if (n3 != n4) continue;
            return;
        }
        this.lAC.l(n3);
        this.crP();
    }

    private void LY(int n2) {
        assert (n2 == 1 || n2 == -1);
        int n3 = this.lAA.getValue() + n2;
        if (n3 < 0) {
            n3 = lxf.lAu.W - 1;
        } else if (n3 >= lxf.lAu.W) {
            n3 = 0;
        }
        this.lAA.l(n3);
    }

    private void chT() {
        if (this.crQ()) {
            this.crR();
        }
    }

    private void crR() {
        this.lAy.aKM();
    }

    private lqj a(inm inm2, List list) {
        if (inm2 instanceof bie) {
            Collection collection = lxw.a(this.aHN.kNU.arS(), inm2);
            Iterator iterator = collection.iterator();
            if (iterator.hasNext()) {
                return (lqj)iterator.next();
            }
        } else {
            assert (inm2 instanceof aur);
            Collection collection = lxw.a(this.aHN.kNU.arS(), inm2);
            Iterator iterator = collection.iterator();
            if (iterator.hasNext()) {
                return (lqj)iterator.next();
            }
        }
        return null;
    }

    private void d(boolean bl2) {
        int n2;
        this.aHN.kNU.aDr().a(bl2, this.ox);
        this.gN.a(bl2, fti.gSp, this.lAG);
        this.gN.a(bl2, fti.gSo, this.lAD);
        this.gN.a(bl2, fti.gSq, this.lAE);
        this.gN.a(bl2, fti.gSr, this.lAF);
        this.gN.a(bl2, fti.gSs, this.lAH);
        this.gN.a(bl2, fti.gSt, this.lAI);
        for (n2 = 0; n2 < lxf.lAu.W; ++n2) {
            this.gN.a(bl2, fti.gSu[n2], this.lAv[n2]);
        }
        for (n2 = 0; n2 < lxf.lAu.H; ++n2) {
            this.gN.a(bl2, fti.gSv[n2], this.dfRows[n2]);
        }
        for (n2 = 0; n2 < lxf.lAu.W; ++n2) {
            for (int i2 = 0; i2 < lxf.lAu.H; ++i2) {
                this.gN.a(bl2, fti.gSw[n2][i2], this.lAx[i2][n2]);
            }
        }
    }

    static /* synthetic */ void a(lxf lxf2, int n2) {
        lxf2.LY(n2);
    }

    static /* synthetic */ void b(lxf lxf2, int n2) {
        lxf2.LX(n2);
    }

    static /* synthetic */ void a(lxf lxf2) {
        lxf2.chT();
    }
}

