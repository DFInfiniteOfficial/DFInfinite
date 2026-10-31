// override_ui (stage 3, Source/notes/ui_overhaul.md): the hotbar grid, rewritten as 1-3 horizontal BARS of 10 slots.
// The jar's hlw shows the whole 10x10 model (lxf: column = set, row = slot, keys 1..0 fire the rows of the active
// column, Shift+1..0 pick the column). Every drop target in the game tests `instanceof hlw` and calls a(lto|hgi, boolean)
// (cew, fzj, lto), so this class keeps its name, its public final methods and the synthetic accessors a(hlw)/b(hlw)
// that the jar's callback classes ipy/ipv call; only the geometry is new: bar b shows model column cols[b], slot i of a
// bar is model row i. Geometry (wrap 10x1 / 5x2 / 4x3 / 2x5 / 1x10, slot 32..64 px) lives in DfUiHotbarLayout, so the
// pixel -> slot mapping that every drop goes through (p()) is the same code the simulator tests headless.
// Action bar step 2 (2026-10-22): every slot shows the key that really fires it - its own binding
// (Gui_Hotbar_Col_N_Row_M) if it has one, else the row key for the active set - abbreviated by DfUiKeys (S+Q, A+F1, RMB,
// M4, N7, Caps ...) in a badge that grows with the text and is click-through; any binding change (Options window or bind
// mode) refreshes the badges; the tooltip lists every key that fires the slot.
import java.util.LinkedList;
import spenefett.gui.framework.components.SFComponentText$ALIGNMENT_X;
import spenefett.gui.framework.components.SFComponentText$ALIGNMENT_Y;
import spenefett.util.SFColorRGBA;
import spenefett.util.SFDimension;
import spenefett.util.SFPoint;
import spenefett.util.SFSize;

public class hlw extends alc implements ajy {
   public static final SFSize ioS = new SFSize(16, 16);   // kept for the jar (the old grid's header size)
   public static final SFSize ioT = new SFSize(32, 32);   // kept for the jar (the old tile size)
   public static final int GAP = DfUiHotbarLayout.GAP;
   public static final int MARGIN = DfUiHotbarLayout.MARGIN;   // room for the active-set marker on the left
   // one tile per slot size (32..64 step 4): the 1 px border and rounded corners stay crisp at every size
   static final lzk[] TILES = {
      new lzk(32, 32, "gui/dfui/hud/slot_32.dds"),
      new lzk(36, 36, "gui/dfui/hud/slot_36.dds"),
      new lzk(40, 40, "gui/dfui/hud/slot_40.dds"),
      new lzk(44, 44, "gui/dfui/hud/slot_44.dds"),
      new lzk(48, 48, "gui/dfui/hud/slot_48.dds"),
      new lzk(52, 52, "gui/dfui/hud/slot_52.dds"),
      new lzk(56, 56, "gui/dfui/hud/slot_56.dds"),
      new lzk(60, 60, "gui/dfui/hud/slot_60.dds"),
      new lzk(64, 64, "gui/dfui/hud/slot_64.dds")};
   static final lzk BADGE_L = new lzk(4, 16, "gui/dfui/hud/keybadge_l.dds", false, true);
   static final lzk BADGE_M = new lzk(4, 16, "gui/dfui/hud/keybadge_m.dds", true, true);
   static final lzk BADGE_R = new lzk(4, 16, "gui/dfui/hud/keybadge_r.dds", false, true);
   static final lzk MARKER = new lzk(4, 32, "gui/dfui/hud/active_marker.dds", false, true);

   // the jar's private fields, kept (unused) so the binary check sees the same members
   private final att ioU = null;
   private final att ioV = null;
   private final att ioW = null;
   private final bvr cvk = null;
   private final att ioX = null;
   private final int[] cols;
   private final int slot;
   private final int perRow;
   private final boolean locked;
   /** Action Bar Settings: set when this grid is the window's slot picture (clicks select instead of firing) */
   public DfUiSlotPick dfPick;
   private final lto[][] slots;
   private final DfUiText[][] labels;
   private final DfUiOverlay[][][] badges;
   private final String[][] shownKey;
   private final dhe badgeFont;
   private final int badgeH;
   private final hcz onBindings = new DfUiRefresh(this);
   private final att[] markers;
   private final evp labelStyle;
   private final hcz ioY = new ipy(this);
   private final hcz ioZ = new ipv(this);
   private boolean Initialized;
   // $VF: synthetic field
   static final boolean s = !hlw.class.desiredAssertionStatus();

   /** the jar's constructor: one bar of the first set, 32 px slots, one row, unlocked */
   public hlw(bcs var1, String var2, SFPoint var3) {
      this(var1, var2, var3, new int[]{0}, 32, 10, false);
   }

   public hlw(bcs bcs2, String name, SFPoint pos, int[] cols, int slotSize, int perRow, boolean locked) {
      super(bcs2, name, pos, size(cols.length, perRow, slotSize));
      this.cols = (int[])cols.clone();
      this.slot = DfUiHotbarLayout.snapSlot(slotSize);
      this.perRow = DfUiHotbarLayout.wrap(perRow);
      this.locked = locked;
      this.slots = new lto[cols.length][lxf.lAu.H];
      this.labels = new DfUiText[cols.length][lxf.lAu.H];
      this.badges = new DfUiOverlay[cols.length][lxf.lAu.H][];
      this.shownKey = new String[cols.length][lxf.lAu.H];
      int sz = DfUiHotbarLayout.snapSlot(slotSize);
      int pt = sz <= 40 ? 9 : sz <= 52 ? 10 : 11;
      this.badgeFont = DfUiTheme.font(pt, 700);
      this.badgeH = pt + 5;
      this.markers = new att[cols.length];
      this.labelStyle = new ilv(DfUiTheme.font(9, 700), DfUiTheme.TEXT, SFComponentText$ALIGNMENT_X.CENTER, SFComponentText$ALIGNMENT_Y.MIDDLE);
      int s = this.slot;
      lzk tile = TILES[(s - DfUiHotbarLayout.MIN_SLOT) / DfUiHotbarLayout.STEP];
      for (int b = 0; b < cols.length; b++) {
         this.markers[b] = new att((hnf)bcs2, (String)null, new SFPoint(DfUiHotbarLayout.barX(this.perRow, s, b), DfUiHotbarLayout.barY(this.perRow, s, b)),
               new SFSize(4, DfUiHotbarLayout.barH(this.perRow, s)), MARKER);
         this.c(this.markers[b]);
         for (int r = 0; r < lxf.lAu.H; r++) {
            att t = new att((hnf)bcs2, (String)null, this.slotPos(b, r), new SFSize(s, s), tile);
            this.c(t);
         }
      }
   }

   public static SFSize size(int bars, int perRow, int slotSize) {
      int p = DfUiHotbarLayout.wrap(perRow), s = DfUiHotbarLayout.snapSlot(slotSize);
      return new SFSize(DfUiHotbarLayout.gridW(bars, p, s), DfUiHotbarLayout.gridH(bars, p, s));
   }

   public final boolean isLocked() {
      return this.locked;
   }

   public final int slotSize() {
      return this.slot;
   }

   public final int perRow() {
      return this.perRow;
   }

   /** top-left of slot r (model row) of bar b */
   final SFPoint slotPos(int b, int r) {
      return new SFPoint(DfUiHotbarLayout.slotX(this.perRow, this.slot, b, r), DfUiHotbarLayout.slotY(this.perRow, this.slot, b, r));
   }

   /** grid pixel -> bar * 10 + slot, or -1 */
   public final int slotAt(int x, int y) {
      return DfUiHotbarLayout.hit(this.cols.length, this.perRow, this.slot, x, y);
   }

   /**
    * Kept for the jar (only the unused kvy called it): HORIZONTAL: pixel -> column of the first bar's rows (-1 in a
    * gap); VERTICAL: pixel -> visual row of the whole grid. The real mapping is slotAt() / p().
    */
   public final int c(SFDimension var1, int var2) {
      int pitch = this.slot + GAP;
      if (var2 < 0) return -1;
      if (var1 == SFDimension.HORIZONTAL) {
         int v = var2 - MARGIN;
         if (v < 0) return -1;
         int i = v / pitch;
         return i < this.perRow && v % pitch < this.slot ? i : -1;
      }
      int i = var2 / pitch;
      return var2 < this.getHeight() && var2 % pitch < this.slot ? i : -1;
   }

   /** kept for the jar: HORIZONTAL: column -> x in the first bar; VERTICAL: visual row -> y */
   public final int d(SFDimension var1, int var2) {
      return var1 == SFDimension.HORIZONTAL ? MARGIN + var2 * (this.slot + GAP) : var2 * (this.slot + GAP);
   }

   /** mouse point -> model (X = column/set, Y = row/slot), or null; every drop onto the bar resolves through this */
   public final SFPoint p(SFPoint var1) {
      int i = this.slotAt(var1.X, var1.Y);
      return i < 0 ? null : new SFPoint(this.cols[i / DfUiHotbarLayout.SLOTS], i % DfUiHotbarLayout.SLOTS);
   }

   /** model (X = column, Y = row) -> pixel of that slot (first bar showing the column; (0,0) if none) */
   public final SFPoint q(SFPoint var1) {
      for (int b = 0; b < this.cols.length; b++) {
         if (this.cols[b] == var1.X) return this.slotPos(b, var1.Y);
      }
      return SFPoint.ZERO;
   }

   /**
    * Mouse routing inside the grid: the key badge and its text lie on the slot's top-right corner (added after the
    * slots), so alc's child lookup (topmost direct child) would hand a press there to the badge; the slot takes it.
    */
   @Override
   protected eqi c(SFPoint var1, Class var2) {
      eqi e = super.c(var1, var2);
      if (e != null && !(e instanceof lto) && this.slots != null) {
         int i = this.slotAt(var1.X, var1.Y);
         if (i >= 0) {
            lto l = this.slots[i / DfUiHotbarLayout.SLOTS][i % DfUiHotbarLayout.SLOTS];
            if (l != null && var2.isInstance(l)) return l;
         }
      }
      return e;
   }

   /** a slot dragged from a bar (or the old grid) is dropped here: swap in the model */
   public final boolean a(lto var1, boolean var2) {
      if (this.locked) return false;
      SFPoint var3 = this.aFW();
      SFPoint var4 = this.p(var3);
      if (var4 != null) {
         if (!var2) {
            var1.b(this);
            var1.x(this.cM().bAE.acB());
            this.cN().aHP.p(var4.Y, var4.X, var1.gcR, var1.gcS);
         }
         return true;
      } else {
         return false;
      }
   }

   /** an item / skill / spell icon dragged from the backpack, skills or spells window is dropped here */
   public final boolean a(hgi var1, boolean var2) {
      if (this.locked) return false;
      SFPoint var3 = this.aFW();
      SFPoint var4 = this.p(var3);
      if (var4 != null) {
         if (var1.fgo == null) {
            return false;
         } else if (!var1.hWb.kT()) {
            return false;
         } else if (!this.cN().aHN.kNU.d(var1.fgo)) {
            return false;
         } else if (!var2) {
            fic f = this.cN().aHP.dfSlot(var4.Y, var4.X);
            // weapon pair (2026-10-23, notes/actionbar_pairs_parry.md): a shield dropped on a one-hand weapon (or the
            // weapon on a shield) makes the slot a pair; on a pair, a weapon / shield replaces its half, anything else
            // replaces the whole slot. Only the classes are stored: the items stay where they are.
            String where = "Set " + (var4.X + 1) + ", slot " + this.cN().aHP.LW(var4.Y);
            int dropRole = fic.pairRole(var1.fgo.hWb);
            if (f.dfIsPair()) {
               if (this.fvt.bsV()) {
                  DfUiHotbar.say(this, "A weapon pair holds one weapon and one off-hand item - drop without Ctrl to swap a half", true);
                  return false;
               }
               int part = fic.pairPart(dropRole);
               if (part >= 0) {
                  if (this.cN().aHP.dfPairSet(var4.Y, var4.X, part, var1.fgo.hWb)) {
                     DfUiHotbar.say(this, where + ": weapon pair " + DfUiSlotList.name(f.dfPairMain()) + " + " + DfUiSlotList.name(f.dfPairOff()), false);
                  } else {
                     DfUiHotbar.say(this, "Already in that weapon pair", true);
                  }
                  return false;
               }
            } else if (f.aOX() != null && !this.fvt.bsV() && !f.dfIsList()) {
               int plan = fic.pairPlan(fic.pairRole(f.aOX()), dropRole);
               if (plan != 0) {
                  inm held = f.aOX(), drop = var1.fgo.hWb;
                  if (this.cN().aHP.dfMakePair(var4.Y, var4.X, plan == 1 ? held : drop, plan == 1 ? drop : held)) {
                     DfUiHotbar.say(this, where + ": weapon pair " + DfUiSlotList.name(f.dfPairMain()) + " + " + DfUiSlotList.name(f.dfPairOff())
                           + " - one press equips both. Shift+click to split it", false);
                  }
                  return false;
               }
               if (dropRole == fic.ROLE_OFF && fic.pairRole(f.aOX()) == fic.ROLE_WEAPON) {
                  DfUiHotbar.say(this, "Only one-handed weapons pair with a shield - the slot was replaced", true);
               }
            }
            // step 4: Ctrl+drop (or any drop on a list slot) adds the thing to the slot's list instead of replacing it
            if (f.aOX() != null && !f.dfIsPair() && (this.fvt.bsV() || f.dfIsList()) && f.aOX() != var1.fgo.hWb) {
               if (this.cN().aHP.dfAppend(var4.Y, var4.X, var1.fgo)) {
                  DfUiHotbar.say(this, "Added to set " + (var4.X + 1) + ", slot " + this.cN().aHP.LW(var4.Y) + ": " + f.dfCount() + " entries ("
                        + DfUiSlotList.modeName(f.dfMode()) + ")", false);
               } else {
                  DfUiHotbar.say(this, f.dfCount() >= fic.MAX_ENTRIES ? "That slot already holds " + fic.MAX_ENTRIES + " entries" : "Already in that slot", true);
               }
               return false;
            }
            this.cN().aHP.a(var4.Y, var4.X, var1.fgo);
            return false;
         } else {
            return true;
         }
      } else {
         return false;
      }
   }

   @Override
   public boolean a(eqi var1) {
      assert this.Initialized;
      return var1 instanceof lto ? true : var1 instanceof hgi;
   }

   @Override
   public void qH() {
   }

   @Override
   public void qI() {
   }

   @Override
   protected void A() {
      assert !this.Initialized;
      this.Initialized = true;
      super.A();
      this.d(true);
      this.bss();
      this.bst();
   }

   @Override
   protected void B() {
      assert this.Initialized;
      this.d(false);
      super.B();
      this.Initialized = false;
   }

   @Override
   protected void cK() {
      assert this.Initialized;
      SFPoint var1 = this.aFW();
      SFPoint var2 = this.p(var1);
      if (var2 != null) {
         lqj var7 = this.cN().aHP.cu(var2.Y, var2.X);
         if (var7 != null && var7 instanceof gft) {
            bie var4 = (bie)var7.hWb;
            if (var4 == null) {
               return;
            }
            if (hsj.bvK().isDescendant(var4.Type, arc.aSL)) {
               bus var10 = new bus(this.fvt, "test tooltip", this.aFW(), new SFSize(256, 145), ((bcs)this.fvt).bzC, var4.kS(), var4);
               this.fvt.a(var4.kS(), var10);
               return;
            }
         }
         LinkedList var8 = new LinkedList();
         lzk var9 = null;
         inm var5 = this.cN().aHP.ct(var2.Y, var2.X);
         if (var5 == null) {
            var8.add(new az(this.cM().kEC, eab.eVg.h()));
            var8.add(new az(this.cM().dEE, eab.eVh.h()));
            var8.add(new az(this.cM().dED, "Set " + (var2.X + 1) + ", slot " + this.cN().aHP.LW(var2.Y) + (this.locked ? " (locked)" : "")));
         } else {
            lqj var6 = this.cN().aHP.cu(var2.Y, var2.X);
            this.cM().a(var6, var5, var8);
            var9 = var5.kS();
         }
         fic slotModel = this.cN().aHP.dfSlot(var2.Y, var2.X);
         if (slotModel.dfIsList()) {
            var8.add(new az(this.cM().kED, DfUiSlotList.describe(slotModel)));
         }
         var8.add(new az(this.cM().dED, this.keysLine(var2.X, var2.Y)));
         if (var5 != null) {
            var8.add(new az(this.cM().dED, slotModel.dfIsPair() ? "Weapon pair: one press equips both; drop a weapon / shield to swap a half; Shift+click to split"
                  : "Ctrl+drop adds more to this slot; Alt+click: normal / cycle / priority; Shift+click: slot options"));
         }
         this.fvt.a(var9, var8);
      } else {
         LinkedList var3 = new LinkedList();
         var3.add(new az(this.cM().dED, eab.eVf.h()));
         this.fvt.a(null, var3);
      }
   }

   protected final bcs cM() {
      return (bcs)this.fvt;
   }

   protected final amh cN() {
      return this.cM().cN();
   }

   /** (re)build the slot buttons from the model */
   private void bss() {
      for (int b = 0; b < this.cols.length; b++) {
         for (int r = 0; r < lxf.lAu.H; r++) {
            lto var3 = this.slots[b][r];
            inm var4 = this.cN().aHP.ct(r, this.cols[b]);
            if (var4 == null != (var3 == null)) {
               if (var3 != null) {
                  var3.remove();
                  var3 = null;
               } else {
                  var3 = new lto(this.cM(), (String)null, this.slotPos(b, r), new SFSize(this.slot, this.slot), this.cM().Tm, r, this.cols[b]);
                  this.c(var3);
                  this.dropBadge(b, r);   // the new slot was added on top of its badge: rebuild the badge above it
               }
               this.slots[b][r] = var3;
            }
            if (var3 != null) {
               var3.refresh();
            }
         }
      }
      this.bsu();
   }

   /** active set: marker on its bar, key labels follow it */
   private void bst() {
      int var1 = this.cN().aHP.lAA.getValue();
      for (int b = 0; b < this.cols.length; b++) {
         this.markers[b].ht(this.cols[b] != var1);
      }
      this.bsu();
   }

   /** key badges on top of every slot: the slot's own key, else (active set) the row key; hidden when none */
   private void bsu() {
      int active = this.cN().aHP.lAA.getValue();
      for (int b = 0; b < this.cols.length; b++) {
         for (int r = 0; r < lxf.lAu.H; r++) {
            String text = this.badgeText(this.cols[b], r, active);
            if (text.equals(this.shownKey[b][r])) continue;
            this.shownKey[b][r] = text;
            this.placeBadge(b, r, text);
         }
      }
   }

   /** the label for slot (col, row): own binding first, then the row key if col is the active set */
   final String badgeText(int col, int row, int active) {
      if (!DfUiBarPrefs.keyLabels) return "";          // Action Bar Settings: "Show key labels on the slots" off
      return DfUiKeys.badge(binding(this.cM(), fti.gSw[col][row]), col == active ? binding(this.cM(), fti.gSv[row]) : "", col, active);
   }

   /** fit the label into the slot (full "S+Q", then compact "SQ", then cut) and size the badge to it */
   private void placeBadge(int b, int r, String text) {
      int avail = this.slot - 6;
      String t = text;
      if (t.length() > 0 && this.textW(t) + 6 > avail) t = DfUiKeys.compact(t);
      while (t.length() > 1 && this.textW(t) + 6 > avail) t = t.substring(0, t.length() - 1);
      int bw = t.length() == 0 ? 8 : Math.max(this.badgeH, this.textW(t) + 6);
      SFPoint o = this.slotPos(b, r);
      int x = o.X + this.slot - 2 - bw, y = o.Y + 2;
      if (this.badges[b][r] == null) {
         bcs c = this.cM();
         this.badges[b][r] = new DfUiOverlay[]{
            new DfUiOverlay(c, new SFPoint(x, y), new SFSize(4, this.badgeH), BADGE_L),
            new DfUiOverlay(c, new SFPoint(x + 4, y), new SFSize(Math.max(1, bw - 8), this.badgeH), BADGE_M),
            new DfUiOverlay(c, new SFPoint(x + bw - 4, y), new SFSize(4, this.badgeH), BADGE_R)};
         for (int i = 0; i < 3; i++) this.c(this.badges[b][r][i]);
         this.labels[b][r] = new DfUiText(c, new SFPoint(x, y), new SFSize(bw, this.badgeH), this.badgeFont, DfUiTheme.TEXT,
               spenefett.gui.framework.components.SFComponentText$ALIGNMENT_X.CENTER, spenefett.gui.framework.components.SFComponentText$ALIGNMENT_Y.MIDDLE);
         this.c(this.labels[b][r]);
      } else {
         this.badges[b][r][0].x(new SFPoint(x, y));
         this.badges[b][r][1].x(new SFPoint(x + 4, y));
         this.badges[b][r][1].e(new SFSize(Math.max(1, bw - 8), this.badgeH));
         this.badges[b][r][2].x(new SFPoint(x + bw - 4, y));
         this.labels[b][r].x(new SFPoint(x, y));
         this.labels[b][r].e(new SFSize(bw, this.badgeH));
      }
      this.labels[b][r].D(t);
      boolean show = t.length() > 0;
      for (int i = 0; i < 3; i++) this.badges[b][r][i].ht(!show);
      this.labels[b][r].ht(!show);
   }

   private void dropBadge(int b, int r) {
      if (this.badges[b][r] != null) {
         for (int i = 0; i < 3; i++) this.badges[b][r][i].remove();
         this.labels[b][r].remove();
         this.badges[b][r] = null;
         this.labels[b][r] = null;
      }
      this.shownKey[b][r] = null;
   }

   private int textW(String t) {
      return t.length() == 0 ? 0 : this.fvt.b(this.badgeFont, t).W;
   }

   /** tooltip line: every key that fires this slot */
   final String keysLine(int col, int row) {
      String own = binding(this.cM(), fti.gSw[col][row]);
      String rowKey = binding(this.cM(), fti.gSv[row]);
      boolean active = col == this.cN().aHP.lAA.getValue();
      StringBuilder sb = new StringBuilder("Keys: ");
      if (own.length() > 0) sb.append(DfUiKeys.label(own)).append(" (this slot)");
      if (rowKey.length() > 0) {
         if (own.length() > 0) sb.append(", ");
         sb.append(DfUiKeys.label(rowKey)).append(active ? " (row key, this set is active)" : " (row key, when set " + (col + 1) + " is active)");
      }
      if (own.length() == 0 && rowKey.length() == 0) sb.append("none - use the key button on the bar to bind one");
      return sb.toString();
   }

   /** the game's text of an action's binding ("LEFT_SHIFT+Q", "BUTTON_3"), "" if unbound */
   static String binding(bcs bcs2, bet key) {
      try {
         lmh m = bcs2.bAv.e(key);
         return m == null ? "" : m.aqY();
      } catch (Throwable t) {
         return "";
      }
   }

   /** kept for callers of the old helper: short text of a binding */
   static String keyText(bcs bcs2, bet key) {
      return DfUiKeys.label(binding(bcs2, key));
   }

   /** the binding table changed (Options window or bind mode): refresh every badge */
   final void bindingsChanged() {
      if (this.Initialized) this.bsu();
   }

   private void d(boolean var1) {
      this.cN().aHP.crO().a(var1, this.ioY);
      this.cN().aHP.lAA.gO().a(var1, this.ioZ);
      this.cM().bAv.gO().a(var1, this.onBindings);
   }

   // $VF: synthetic method (the jar's ipy calls it)
   static void a(hlw var0) {
      var0.bss();
   }

   // $VF: synthetic method (the jar's ipv calls it)
   static void b(hlw var0) {
      var0.bst();
   }
}
