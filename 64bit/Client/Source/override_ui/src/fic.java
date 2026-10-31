// override_ui (action bar steps 4, 6, 7; Source/notes/actionbar_roa_comparison.md): one hotbar slot of the model (lxf),
// the jar's fic (autofixed java_merged copy) plus RoA-style entries:
//  - up to MAX_ENTRIES things (skills, spells, items) in one slot, a mode NORMAL (use the current entry), CYCLE (each
//    use moves to the next entry) or FIRST (priority: use the first entry you still have / can use, e.g. potion tiers);
//  - per-slot options for steps 6 and 7 (cast type, switch set after use, the weapon a skill equips first).
// Everything the original expects is unchanged: gcT / gcU / fgo always describe the CURRENT entry, so the icon, the
// tooltip, activation (lxf.cv), instance re-resolution (lxf.crQ) and the swap / clear / drop paths of the skills, spells
// and backpack windows see an ordinary one-thing slot. The jar's persistence keys (Class, AttributeCount, AttributeN)
// hold the current entry; the new keys sit beside them in the same RowN scope and are written only for slots that use
// the new features, named like RoA's (Mode, CyclingMode, ItemCount, ClassOfItemN, CurrentIndex) plus our own
// (CastType, SwitchSet, WeaponLink, ForceWeapon). A file without them reads as today.
// Weapon pair (2026-10-23, Source/notes/actionbar_pairs_parry.md): MODE_PAIR = RoA's HANDER_SHIELD - entries [one-hand
// weapon, off-hand (shield)], current = the weapon; saved as Mode HANDER_SHIELD + ItemCount 2 + ClassOfItem1/2 (an older
// client reads it as a normal 2-entry list that uses the weapon). Only classes are stored - nothing is ever created.
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import spenefett.util.SFPersistence;

public class fic
implements djv,
fak {
    private static final xr bK = xr.Xf;
    private final lxf gcQ;
    public final int gcR;
    public final int gcS;
    private inm gcT;
    private final ArrayList gcU = new ArrayList();
    private final List dJj = Collections.unmodifiableList(this.gcU);
    private lqj fgo;

    // ---- step 4: entries ----
    public static final int MAX_ENTRIES = 10;
    public static final int MODE_NORMAL = 0;
    public static final int MODE_CYCLE = 1;
    public static final int MODE_FIRST = 2;
    public static final int MODE_PAIR = 3;      // weapon + off-hand, one press equips both (RoA HANDER_SHIELD)
    // ---- weapon pair roles ----
    public static final int ROLE_NONE = 0;
    public static final int ROLE_MAIN = 1;      // a weapon the server lets you hold with a shield (one-handed, not a tool)
    public static final int ROLE_OFF = 2;       // an off-hand item (paperdoll layer LAYER_SHIELD: every r_Shields item)
    public static final int ROLE_WEAPON = 3;    // any other weapon (two-handed, bow, staff, tool): never paired
    // ---- step 6: cast types ----
    public static final int CAST_NORMAL = 0;    // the game's way: the key readies the spell / skill, the trigger (left mouse) uses it
    public static final int CAST_QUICK = 1;     // key down readies and presses the trigger, key up releases it (hold to aim, release to fire)
    public static final int CAST_AUTO = 2;      // key down readies and fires at once
    public static final int CAST_RELEASE = 3;   // key down readies, key up fires
    public static final String[] CAST_NAMES = {"Normal", "Quick", "Auto", "Release"};
    private final ArrayList dfEntries = new ArrayList();   // inm; empty = a plain one-thing slot (gcT)
    private int dfCur = 0;
    private int dfMode = MODE_NORMAL;
    private int dfCast = CAST_NORMAL;
    private int dfSwitchSet = -1;              // set (0..9) to switch to after a use, -1 none
    private inm dfWeapon = null;               // step 7: equip this first (an item class), null none
    private boolean dfForceWeapon = false;     // step 7: also when another weapon of the same kind is in hand
    private boolean dfAutoParry = false;       // RoA AutoParry: once the weapon (pair) is out and drawn, raise parry and keep it up
    private boolean dfPairParry = true;        // weapon pair: holding the key parries once both are out (DfUiSlotPairHold)
    private boolean dfDraw = true;             // weapon slots: equip AND draw in one press (DfUiWeaponChain); off = the game's plain item use

    public fic(lxf lxf2, int n2, int n3) {
        this.gcQ = lxf2;
        this.gcR = n2;
        this.gcS = n3;
    }

    public final void dispose() {
    }

    public final boolean aOV() {
        if (this.gcT == null) {
            return false;
        }
        this.gcT = null;
        this.fgo = null;
        this.gcU.clear();
        this.dfReset();
        return true;
    }

    public final boolean a(fic fic2) {
        assert (this.gcQ == fic2.gcQ);
        inm inm2 = this.gcT;
        this.gcT = fic2.gcT;
        fic2.gcT = inm2;
        ArrayList arrayList = new ArrayList(this.gcU);
        this.gcU.clear();
        this.gcU.addAll(fic2.gcU);
        fic2.gcU.clear();
        fic2.gcU.addAll(arrayList);
        lqj lqj2 = this.fgo;
        this.fgo = fic2.fgo;
        fic2.fgo = lqj2;
        // the entries and options travel with the slot
        ArrayList e = new ArrayList(this.dfEntries);
        this.dfEntries.clear();
        this.dfEntries.addAll(fic2.dfEntries);
        fic2.dfEntries.clear();
        fic2.dfEntries.addAll(e);
        int t;
        t = this.dfCur; this.dfCur = fic2.dfCur; fic2.dfCur = t;
        t = this.dfMode; this.dfMode = fic2.dfMode; fic2.dfMode = t;
        t = this.dfCast; this.dfCast = fic2.dfCast; fic2.dfCast = t;
        t = this.dfSwitchSet; this.dfSwitchSet = fic2.dfSwitchSet; fic2.dfSwitchSet = t;
        inm w = this.dfWeapon; this.dfWeapon = fic2.dfWeapon; fic2.dfWeapon = w;
        boolean f = this.dfForceWeapon; this.dfForceWeapon = fic2.dfForceWeapon; fic2.dfForceWeapon = f;
        f = this.dfDraw; this.dfDraw = fic2.dfDraw; fic2.dfDraw = f;
        f = this.dfPairParry; this.dfPairParry = fic2.dfPairParry; fic2.dfPairParry = f;
        f = this.dfAutoParry; this.dfAutoParry = fic2.dfAutoParry; fic2.dfAutoParry = f;
        return true;
    }

    public final lqj aOW() {
        return this.fgo;
    }

    public final boolean h(lqj lqj2) {
        if (lqj2 == this.fgo) {
            return false;
        }
        this.fgo = lqj2;
        if (this.fgo != null) {
            this.gcT = this.fgo.hWb;
            this.gcU.clear();
            for (dsy dsy2 : (Iterable<dsy>)(this.fgo.getAttributes())) {
                int n2 = dsy2.getDataType();
                if (n2 != 0 && n2 != 2 && n2 != 3) continue;
                this.gcU.add(dsy2);
            }
            // a different thing put into a list slot that does not hold it: the slot becomes a plain slot again
            if (!this.dfEntries.isEmpty() && this.dfIndexOf(this.gcT) < 0) {
                this.dfEntries.clear();
                this.dfCur = 0;
                this.dfMode = MODE_NORMAL;
            }
        }
        return true;
    }

    public final inm aOX() {
        return this.gcT;
    }

    public final List getAttributes() {
        return this.dJj;
    }

    @Override
    public final void a(cef cef2, boolean bl2) {
        assert (kax.bz(cef2));
        if (bl2) {
            this.gcQ.cv(this.gcS, this.gcR);
        } else {
            this.gcQ.dfReleased(this.gcS, this.gcR);    // step 6: key up (fire on release / quick cast)
        }
    }

    @Override
    public final boolean persistentPersist(SFPersistence sFPersistence) {
        boolean bl2 = false;
        inm inm2 = (inm)sFPersistence.persist("Class", this.gcT, inm.Persistor);
        if (!eoq.f(inm2, this.gcT)) {
            assert (sFPersistence.isReading());
            this.gcT = inm2;
            bl2 = true;
        }
        int n2 = this.gcU.size();
        n2 = sFPersistence.persist("AttributeCount", n2);
        if (sFPersistence.isReading()) {
            this.gcU.clear();
        }
        for (int i2 = 0; i2 < n2; ++i2) {
            dsy dsy2 = sFPersistence.isReading() ? null : (dsy)this.gcU.get(i2);
            dsy2 = this.a(sFPersistence.newScope("Attribute" + (i2 + 1)), dsy2);
            if (!sFPersistence.isReading()) continue;
            this.gcU.add(dsy2);
        }
        bl2 |= this.dfPersist(sFPersistence);
        return bl2;
    }

    private dsy a(SFPersistence sFPersistence, dsy dsy2) {
        int n2 = dsy2 == null ? 0 : dsy2.getType();
        n2 = sFPersistence.persist("type", n2);
        if (sFPersistence.isReading()) {
            int n3 = nc.bf(n2);
            switch (n3) {
                case 0: {
                    dsy2 = new exf();
                    break;
                }
                case 2: {
                    dsy2 = new efr();
                    break;
                }
                case 3: {
                    dsy2 = new biu();
                    break;
                }
                default: {
                    dsy2 = new efr();
                    assert (false);
                    break;
                }
            }
            dsy2.setType(n2);
        } else assert (dsy2 != null);
        Object object = dsy2.getValue();
        object = sFPersistence.persistObject("value", object);
        dsy2.setValue(object);
        return dsy2;
    }

    // =================================================================================================================
    // step 4: entries
    // =================================================================================================================

    /** empty the slot completely, options included (RoA import, its Undo) */
    public final void dfClearAll() {
        this.gcT = null;
        this.fgo = null;
        this.gcU.clear();
        this.dfReset();
    }

    private void dfReset() {
        this.dfEntries.clear();
        this.dfCur = 0;
        this.dfMode = MODE_NORMAL;
        this.dfCast = CAST_NORMAL;
        this.dfSwitchSet = -1;
        this.dfWeapon = null;
        this.dfForceWeapon = false;
        this.dfDraw = true;
        this.dfPairParry = true;
        this.dfAutoParry = false;
    }

    /** the entries (classes) of this slot: the list, or just the current thing for a plain slot */
    public final List dfList() {
        if (!this.dfEntries.isEmpty()) return Collections.unmodifiableList(this.dfEntries);
        ArrayList one = new ArrayList();
        if (this.gcT != null) one.add(this.gcT);
        return one;
    }

    public final int dfCount() {
        return this.dfEntries.isEmpty() ? (this.gcT == null ? 0 : 1) : this.dfEntries.size();
    }

    public final int dfCurrent() {
        return this.dfEntries.isEmpty() ? 0 : this.dfCur;
    }

    public final int dfMode() {
        return this.dfMode;
    }

    /** more than one entry, or a list mode */
    public final boolean dfIsList() {
        return this.dfEntries.size() > 1 || this.dfMode != MODE_NORMAL;
    }

    final int dfIndexOf(inm c) {
        for (int i = 0; i < this.dfEntries.size(); i++) {
            if (eoq.f(this.dfEntries.get(i), c)) return i;
        }
        return -1;
    }

    private void dfEnsureList() {
        if (this.dfEntries.isEmpty() && this.gcT != null) {
            this.dfEntries.add(this.gcT);
            this.dfCur = 0;
        }
    }

    /** add a thing to the slot's list (Ctrl+drop, options window); false if already there or full. A plain slot becomes CYCLE. */
    public final boolean dfAppend(inm c) {
        if (c == null) return false;
        if (this.gcT == null) return false;
        if (this.dfIsPair()) return false;          // a pair holds exactly a weapon and an off-hand item
        this.dfEnsureList();
        if (this.dfIndexOf(c) >= 0 || this.dfEntries.size() >= MAX_ENTRIES) return false;
        this.dfEntries.add(c);
        if (this.dfMode == MODE_NORMAL) this.dfMode = MODE_CYCLE;
        return true;
    }

    /** remove entry i (options window); the last entry left makes it a plain slot again */
    public final boolean dfRemove(int i, lxf m) {
        this.dfEnsureList();
        if (i < 0 || i >= this.dfEntries.size() || this.dfEntries.size() <= 1) return false;
        boolean pair = this.dfIsPair();
        this.dfEntries.remove(i);
        if (pair) {                                  // splitting a pair: the other item stays as a plain slot
            this.dfMode = MODE_NORMAL;
            this.dfCur = 0;
            if (m != null) this.dfSelect(m, 0);
            else this.gcT = (inm)this.dfEntries.get(0);
            this.dfEntries.clear();
            return true;
        }
        if (this.dfCur >= this.dfEntries.size()) this.dfCur = 0;
        else if (i < this.dfCur) this.dfCur--;
        this.dfSelect(m, this.dfCur);
        if (this.dfEntries.size() == 1 && this.dfMode != MODE_NORMAL) {
            // keep the mode: a one-entry priority slot is still meaningful while the player builds the list
        }
        return true;
    }

    /** move entry i one place up (dir -1) or down (+1); the current entry stays current */
    public final boolean dfMove(int i, int dir) {
        if (this.dfIsPair()) return false;          // weapon first, off-hand second: fixed
        this.dfEnsureList();
        int j = i + dir;
        if (i < 0 || j < 0 || i >= this.dfEntries.size() || j >= this.dfEntries.size()) return false;
        Object a = this.dfEntries.get(i);
        this.dfEntries.set(i, this.dfEntries.get(j));
        this.dfEntries.set(j, a);
        if (this.dfCur == i) this.dfCur = j;
        else if (this.dfCur == j) this.dfCur = i;
        return true;
    }

    public final boolean dfSetMode(int mode) {
        if (mode < MODE_NORMAL || mode > MODE_FIRST || mode == this.dfMode || this.dfIsPair()) return false;
        this.dfEnsureList();
        this.dfMode = mode;
        return true;
    }

    /** make entry idx current: the jar's fields follow it (its instance, or none if the player has none) */
    public final boolean dfSelect(lxf m, int idx) {
        if (this.dfEntries.isEmpty()) return false;
        if (idx < 0 || idx >= this.dfEntries.size()) idx = 0;
        inm c = (inm)this.dfEntries.get(idx);
        lqj inst = m.dfResolve(c);
        boolean changed = idx != this.dfCur || c != this.gcT || inst != this.fgo;
        this.dfCur = idx;
        this.fgo = inst;
        this.gcT = c;
        this.gcU.clear();
        if (inst != null) {
            for (dsy d : (Iterable<dsy>)(inst.getAttributes())) {
                int t = d.getDataType();
                if (t == 0 || t == 2 || t == 3) this.gcU.add(d);
            }
        }
        return changed;
    }

    static boolean usable(lqj l) {
        return l != null && l.isConstructed() && l.isEnabled();
    }

    /** before a use: FIRST picks the first entry the player can use now; CYCLE / NORMAL make sure the current one is resolved */
    public final boolean dfPickForUse(lxf m) {
        if (this.dfEntries.isEmpty()) return false;
        if (this.dfMode == MODE_FIRST) {
            for (int i = 0; i < this.dfEntries.size(); i++) {
                if (usable(m.dfResolve((inm)this.dfEntries.get(i)))) return this.dfSelect(m, i);
            }
            return false;                                    // none usable: keep showing the current one
        }
        if (this.fgo == null || !m.dfOwned(this.fgo)) return this.dfSelect(m, this.dfCur);
        return false;
    }

    /** after a use: CYCLE moves on to the next entry */
    public final boolean dfAfterUse(lxf m) {
        if (this.dfEntries.size() < 2 || this.dfMode != MODE_CYCLE) return false;
        return this.dfSelect(m, (this.dfCur + 1) % this.dfEntries.size());
    }

    /** inventory changed: a priority slot shows the entry it would use now */
    public final boolean dfRefreshDisplay(lxf m) {
        if (this.dfEntries.isEmpty() || this.dfMode != MODE_FIRST) return false;
        return this.dfPickForUse(m);
    }

    // =================================================================================================================
    // weapon pair (MODE_PAIR)
    // =================================================================================================================

    /** RoA AutoParry: after this weapon / pair is out and drawn, parry goes up and stays up (DfUiBarParry.autoRaise) */
    public final boolean dfAutoParry() {
        return this.dfAutoParry;
    }

    public final boolean dfSetAutoParry(boolean on) {
        if (on == this.dfAutoParry) return false;
        this.dfAutoParry = on;
        return true;
    }

    /** weapon pair: hold the key = equip / draw both, then parry while held */
    public final boolean dfPairParry() {
        return this.dfPairParry;
    }

    public final boolean dfSetPairParry(boolean on) {
        if (on == this.dfPairParry) return false;
        this.dfPairParry = on;
        return true;
    }

    public final boolean dfIsPair() {
        return this.dfMode == MODE_PAIR && this.dfEntries.size() == 2;
    }

    public final inm dfPairMain() {
        return this.dfIsPair() ? (inm)this.dfEntries.get(0) : null;
    }

    public final inm dfPairOff() {
        return this.dfIsPair() ? (inm)this.dfEntries.get(1) : null;
    }

    /** make this slot a pair: main = a one-hand weapon class, off = an off-hand class (m may be null in tests) */
    public final boolean dfMakePair(lxf m, inm main, inm off) {
        if (main == null || off == null || eoq.f(main, off)) return false;
        this.dfEntries.clear();
        this.dfEntries.add(main);
        this.dfEntries.add(off);
        this.dfMode = MODE_PAIR;
        this.dfCur = 0;
        if (m != null) {
            this.dfSelect(m, 0);
        } else {
            this.gcT = main;
        }
        return true;
    }

    /** replace one half of a pair (0 = weapon, 1 = off-hand); false if not a pair or nothing changes */
    public final boolean dfSetPairPart(lxf m, int idx, inm c) {
        if (!this.dfIsPair() || c == null || idx < 0 || idx > 1 || eoq.f(this.dfEntries.get(idx), c)) return false;
        this.dfEntries.set(idx, c);
        this.dfCur = 0;
        if (m != null) {
            this.dfSelect(m, 0);
        } else {
            this.gcT = (inm)this.dfEntries.get(0);
        }
        return true;
    }

    /**
     * Dropping a thing of role drop onto a plain slot holding role held: 1 = pair (held is the weapon, drop the off-hand),
     * 2 = pair (drop is the weapon, held the off-hand), 0 = no pair (the drop replaces the slot as before).
     */
    public static int pairPlan(int held, int drop) {
        if (held == ROLE_MAIN && drop == ROLE_OFF) return 1;
        if (held == ROLE_OFF && drop == ROLE_MAIN) return 2;
        return 0;
    }

    /** dropping onto a pair: which half the thing replaces (0 weapon, 1 off-hand), -1 = it replaces the whole slot */
    public static int pairPart(int drop) {
        return drop == ROLE_MAIN ? 0 : drop == ROLE_OFF ? 1 : -1;
    }

    /** what a class is for a pair (the game's own data: paperdoll layer, weapon class, weapon type) */
    public static int pairRole(inm c) {
        if (!(c instanceof aur)) return ROLE_NONE;
        try {
            aur a = (aur)c;
            if (a.zr() == spenefett.gamelogic.framework.object.paperdoll.SFPaperdollConstants$LayerTypes.LAYER_SHIELD) return ROLE_OFF;
            if (a.c(aur.biP)) return shieldAllowed(a.Type) ? ROLE_MAIN : ROLE_WEAPON;
        } catch (Throwable t) {
            // unknown class: no pair
        }
        return ROLE_NONE;
    }

    /**
     * The server's rule (jua.attachInventoryItem): a shield stays on only beside a weapon whose type is one-handed and
     * not a tool (WeaponTypes.isOneHandedWeapon && != TOOL). The type decision mirrors WeaponTypes.getWeaponType's order
     * on the shared resource tree: axe, club, sithra, sword, throwable = yes; bow, staff, great*, knives, polearm, siege,
     * natural weapons, tools = no.
     */
    static boolean shieldAllowed(int t) {
        dux r = hsj.bvJ();
        if (r.isDescendant(t, lft.kZf) || r.isDescendant(t, lft.kZm)) return false;
        if (r.isDescendant(t, lft.kZn)) {
            if (r.isDescendant(t, lft.kZe) || r.isDescendant(t, lft.kZg)) return true;
            if (r.isDescendant(t, lft.kZh) || r.isDescendant(t, lft.kZi) || r.isDescendant(t, lft.kZj) || r.isDescendant(t, lft.kZl)
                    || r.isDescendant(t, lft.kZs) || r.isDescendant(t, lft.kZx)) return false;
            return r.isDescendant(t, lft.kZt) || r.isDescendant(t, lft.kZu);
        }
        if (r.isDescendant(t, lft.kZr)) return false;
        return r.isDescendant(t, lft.kZv);
    }

    // =================================================================================================================
    // steps 6 and 7: options
    // =================================================================================================================

    public final int dfCast() {
        return this.dfCast;
    }

    public final boolean dfSetCast(int c) {
        if (c < CAST_NORMAL || c > CAST_RELEASE || c == this.dfCast) return false;
        this.dfCast = c;
        return true;
    }

    public final int dfSwitchSet() {
        return this.dfSwitchSet;
    }

    public final boolean dfSetSwitchSet(int s) {
        if (s < -1 || s > 9 || s == this.dfSwitchSet) return false;
        this.dfSwitchSet = s;
        return true;
    }

    public final inm dfWeapon() {
        return this.dfWeapon;
    }

    public final boolean dfForceWeapon() {
        return this.dfForceWeapon;
    }

    public final boolean dfSetWeapon(inm w, boolean force) {
        if (eoq.f(w, this.dfWeapon) && force == this.dfForceWeapon) return false;
        this.dfWeapon = w;
        this.dfForceWeapon = w != null && force;
        return true;
    }

    public final boolean dfDrawWeapon() {
        return this.dfDraw;
    }

    public final boolean dfSetDrawWeapon(boolean on) {
        if (on == this.dfDraw) return false;
        this.dfDraw = on;
        return true;
    }

    /** anything beyond a plain slot to save */
    final boolean dfHasExtras() {
        return this.dfIsList() || this.dfCast != CAST_NORMAL || this.dfSwitchSet >= 0 || this.dfWeapon != null || !this.dfDraw || this.dfAutoParry;
    }

    /** the new keys, beside the jar's ones in the RowN scope; written only when used, read always (defaults) */
    private boolean dfPersist(SFPersistence p) {
        boolean reading = p.isReading();
        if (!reading && !this.dfHasExtras()) return false;
        boolean changed = false;
        String mode = this.dfMode == MODE_PAIR ? "HANDER_SHIELD" : this.dfMode == MODE_NORMAL ? "NORMAL" : "CYCLING";
        String cyc = this.dfMode == MODE_FIRST ? "FirstAvailable" : "Cycle";
        mode = p.persist("Mode", mode);
        cyc = p.persist("CyclingMode", cyc);
        int count = this.dfEntries.size();
        count = p.persist("ItemCount", count);
        int cur = this.dfCur;
        cur = p.persist("CurrentIndex", cur);
        int cast = p.persist("CastType", this.dfCast);
        int sw = p.persist("SwitchSet", this.dfSwitchSet);
        inm weapon = (inm)p.persist("WeaponLink", this.dfWeapon, inm.Persistor);
        boolean force = p.persist("ForceWeapon", this.dfForceWeapon);
        boolean draw = p.persist("DrawWeapon", this.dfDraw);
        boolean pairParry = p.persist("PairParry", this.dfPairParry);
        boolean autoParry = p.persist("AutoParry", this.dfAutoParry);   // RoA's key and meaning (absent = off, RoA's default)   // 2026-10-23: weapon pair hold-to-parry (absent = on)
        if (reading) {
            this.dfEntries.clear();
            count = Math.max(0, Math.min(MAX_ENTRIES, count));
            for (int i = 0; i < count; i++) {
                inm c = (inm)p.persist("ClassOfItem" + (i + 1), (inm)null, inm.Persistor);
                if (c != null) this.dfEntries.add(c);
            }
            this.dfMode = "HANDER_SHIELD".equals(mode) ? MODE_PAIR : !"CYCLING".equals(mode) ? MODE_NORMAL : "FirstAvailable".equals(cyc) ? MODE_FIRST : MODE_CYCLE;
            if (this.dfMode == MODE_PAIR && this.dfEntries.size() != 2) this.dfMode = this.dfEntries.size() > 1 ? MODE_CYCLE : MODE_NORMAL;   // damaged pair: keep what is there
            this.dfCur = cur >= 0 && cur < this.dfEntries.size() ? cur : 0;
            // the jar's Class is the current entry; if the list does not match it (file edited / older), trust Class
            if (!this.dfEntries.isEmpty() && this.gcT != null && this.dfIndexOf(this.gcT) < 0) {
                this.dfEntries.clear();
                this.dfMode = MODE_NORMAL;
                this.dfCur = 0;
            } else if (!this.dfEntries.isEmpty() && this.gcT != null) {
                this.dfCur = this.dfIndexOf(this.gcT);
            }
            if (this.dfMode == MODE_PAIR && this.dfCur != 0) {   // a pair always shows / uses its weapon
                this.dfCur = 0;
                this.gcT = (inm)this.dfEntries.get(0);
            }
            if (this.gcT == null && !this.dfEntries.isEmpty()) {     // a RoA-style row (no Class key): the list's current entry
                this.dfCur = Math.max(0, Math.min(this.dfEntries.size() - 1, this.dfCur));
                this.gcT = (inm)this.dfEntries.get(this.dfMode == MODE_PAIR ? 0 : this.dfCur);
            }
            if (this.dfEntries.size() == 1 && this.dfMode == MODE_NORMAL) this.dfEntries.clear();
            this.dfCast = cast >= CAST_NORMAL && cast <= CAST_RELEASE ? cast : CAST_NORMAL;
            this.dfSwitchSet = sw >= -1 && sw <= 9 ? sw : -1;
            this.dfWeapon = weapon;
            this.dfForceWeapon = weapon != null && force;
            this.dfDraw = draw;
            this.dfPairParry = pairParry;
            this.dfAutoParry = autoParry;
            changed = true;
        } else {
            for (int i = 0; i < this.dfEntries.size(); i++) {
                p.persist("ClassOfItem" + (i + 1), (inm)this.dfEntries.get(i), inm.Persistor);
            }
        }
        return changed;
    }
}
