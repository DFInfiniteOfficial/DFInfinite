// override_ui [character creation rework 2026-10-31, owner's sketch]: the NAME step of the character creator = the jar's bjy
// (Research/Decompiles/java_merged/bjy.java) rebuilt in the creator's premium style:
//   * the chosen character stands large in the middle of the scene (ewh: DfCharCreate.nameCam, idle)
//   * one centred 9-slice panel under it: "Name your character", the "First name" and "Last name" inputs side by side (the
//     lobby's own text inputs bpb), Random (the game's random names, jvn from cc_names.xml: the original gsh / gsi handlers),
//     "Check name" (creator action 5|6: ewh runs the gld's 14343 name check and answers inline, 14342 type 6 -> status())
//     and the result line (green "Name available", or the red reason)
//   * under the panel: Back (5|5: the appearance step) and the big green "Create character" (5|4: the name check, then the
//     character is created at once; the village step is gone, the server starts every new character at its race's capital)
// The client-side name rules (ehz: letters / digits, 3..20, at most 2 digits, reserved words) are checked first, as the original
// did. Every jar member is kept (the jar's gs* handler classes reach them).
import spenefett.gui.framework.components.SFComponentText$ALIGNMENT_X;
import spenefett.gui.framework.components.SFComponentText$ALIGNMENT_Y;
import spenefett.gamelogic.darkfall.charactercreator.SFCharacterCreatorUtility$SFNameCheckResult;
import spenefett.input.framework.winmsg.SFKeyModifier;
import spenefett.util.SFColorRGBA;
import spenefett.util.SFPoint;
import spenefett.util.SFSize;

public class bjy extends gra implements fal {
   private static final int PANEL_W = 780, PAD = 28, INPUT_W = 300, GAP = 24, BTN_H = 56;
   static final SFColorRGBA OK = new SFColorRGBA(0.45f, 0.86f, 0.52f, 1.0f);
   static final SFColorRGBA BAD = new SFColorRGBA(0.96f, 0.45f, 0.42f, 1.0f);
   private final SFSize cwU = new SFSize(250, 65);
   private final SFSize cwV = new SFSize(0, 75);
   private final SFSize os = new SFSize(15, 20);
   private static final int cwW = 4;
   private jvn cwX;
   private bpb cwY;
   private bpb cwZ;
   private int cxa;
   private int cxb;
   private boolean Initialized;
   private final hcz cxc = new gsf(this);
   private final kii bjK = new gse(this);
   private final hcz cxd = new gsi(this);
   private final hcz cxe = new gsh(this);
   private final hcz cxf = new gsk(this);
   private final hcz cxg = new gsj(this);
   private final hcz cxh = new gsm(this);
   private dck status;
   private final eqi[] below = new eqi[2];
   private static final long BUILT = System.currentTimeMillis();   // (the jar's bjy has a static initializer)

   public bjy(fna var1, SFPoint var2) {
      super(var1, "", bjy.at(var1), bjy.size(var1), DfCcUi.panelBackground());
   }

   static int inputH(fna f) {
      iri ins = f.kEo.Tq.ewK.Tl;
      return 16 + ins.bIv() + ins.bIx();
   }

   static int panelH(fna f) {
      return PAD + DfCcUi.textBox(f, 24, 700) + 10 + DfCcUi.textBox(f, 14, 600) + inputH(f) + 18 + 48 + 12 + DfCcUi.textBox(f, 15, 600) + PAD - 8;
   }

   private static SFSize size(fna f) {
      return new SFSize(PANEL_W, bjy.panelH(f));
   }

   private static SFPoint at(fna f) {
      SFSize s = f.iqK.getSize();
      return new SFPoint((s.W - PANEL_W) / 2, Math.max(120, s.H - bjy.panelH(f) - BTN_H - 16 - 32));
   }

   @Override
   protected void A() {
      super.A();
      this.Initialized = true;
      fna f = this.OT();
      SFSize box = bjy.size(f);
      SFPoint pos = bjy.at(f);
      this.c(DfCcUi.panel(f, 0, 0, box.W, box.H));   // the 9-slice panel, below everything else
      int titleH = DfCcUi.textBox(f, 24, 700), labelH = DfCcUi.textBox(f, 14, 600), ih = bjy.inputH(f);
      evp titleStyle = new ilv(DfUiTheme.font(24, 700), DfUiTheme.TEXT, SFComponentText$ALIGNMENT_X.CENTER, SFComponentText$ALIGNMENT_Y.TOP);
      evp labelStyle = new ilv(DfUiTheme.font(14, 600), DfUiTheme.TEXT_DIM, SFComponentText$ALIGNMENT_X.LEFT, SFComponentText$ALIGNMENT_Y.TOP);
      this.c(new dck(f, "", new SFPoint(PAD, PAD), new SFSize(box.W - 2 * PAD, titleH), titleStyle, "Name your character"));
      int x1 = (box.W - 2 * INPUT_W - GAP) / 2, x2 = x1 + INPUT_W + GAP;
      int y = PAD + titleH + 10;
      this.c(new dck(f, "", new SFPoint(x1, y), new SFSize(INPUT_W, labelH), labelStyle, "First name"));
      this.c(new dck(f, "", new SFPoint(x2, y), new SFSize(INPUT_W, labelH), labelStyle, "Last name"));
      y += labelH;
      this.cwY = new bpb(this.fvt, "", new SFPoint(x1, y), new SFSize(INPUT_W, ih), f.kEo, 20);
      this.c(this.cwY);
      this.cwZ = new bpb(this.fvt, "", new SFPoint(x2, y), new SFSize(INPUT_W, ih), f.kEo, 20);
      this.c(this.cwZ);
      y += ih + 18;
      this.c(DfCcUi.button(f, x1, y, 140, 48, DfCcUi.small(f), "Random", new DfCcUi.NameRandom(this)));
      this.c(DfCcUi.button(f, x1 + 152, y, 180, 48, DfCcUi.glass(f), "Check name", new DfCcUi.NameCheck(this)));
      y += 48 + 12;
      evp statusStyle = new ilv(DfUiTheme.font(15, 600), DfUiTheme.TEXT_DIM, SFComponentText$ALIGNMENT_X.CENTER, SFComponentText$ALIGNMENT_Y.TOP);
      this.status = new dck(f, "", new SFPoint(PAD, y), new SFSize(box.W - 2 * PAD, DfCcUi.textBox(f, 15, 600)), statusStyle,
         "Letters and digits, 3 to 20 characters each.");
      this.c(this.status);
      // under the panel: Back left, the big Create character centred
      int by = pos.Y + box.H + 16;
      this.below[0] = DfCcUi.button(f, pos.X, by, 170, BTN_H, DfCcUi.glass(f), "Back", new DfCcUi.NameCall(this, 5 << 8 | 5));
      this.below[1] = DfCcUi.button(f, pos.X + (box.W - 380) / 2, by, 380, BTN_H, DfCcUi.go(f), "Create character", new DfCcUi.NameCall(this, 5 << 8 | 4));
      f.giY.c(this.below[0]);
      f.giY.c(this.below[1]);
      this.d(true);
   }

   public String OR() {
      return this.cwY.Uy().Dq();
   }

   public void dT(String var1) {
      this.cwY.Uy().iJ(var1);
   }

   public String OS() {
      return this.cwZ.Uy().Dq();
   }

   public void dU(String var1) {
      this.cwZ.Uy().iJ(var1);
   }

   /** Random: the game's random first and last name for this race and gender (the original gsh / gsi buttons) */
   void randomName() {
      this.cxe.w();
      this.cxd.w();
      this.status("Letters and digits, 3 to 20 characters each.", DfUiTheme.TEXT_DIM);
   }

   /** Check name: the client rules first, then the gld's check (5|6); the answer comes back through status(int) */
   void checkName() {
      String why = bjy.problem(this.OR(), this.OS());
      if (why != null) {
         this.status(why, BAD);
         return;
      }
      this.status("Checking ...", DfUiTheme.TEXT_DIM);
      this.send(5 << 8 | 6, this.names());
   }

   /** the inline answer of a name check (ewh -> fna 14342 type 6): the SFNameCheckResult ordinal */
   public void status(int result) {
      SFCharacterCreatorUtility$SFNameCheckResult[] v = SFCharacterCreatorUtility$SFNameCheckResult.values();
      if (result < 0 || result >= v.length) return;
      if (v[result] == SFCharacterCreatorUtility$SFNameCheckResult.NameOK) {
         this.status("Name available", OK);
      } else {
         this.status(bjy.text(v[result]), BAD);
      }
   }

   void status(String text, SFColorRGBA colour) {
      if (this.status != null) {
         this.status.D(text);
         this.status.b(colour);
      }
   }

   static String problem(String first, String last) {
      SFCharacterCreatorUtility$SFNameCheckResult r = ehz.a(first, last, hip.acL, null);
      return r == SFCharacterCreatorUtility$SFNameCheckResult.NameOK ? null : bjy.text(r);
   }

   static String text(SFCharacterCreatorUtility$SFNameCheckResult r) {
      if (r == SFCharacterCreatorUtility$SFNameCheckResult.AlreadyInUse) return imk.iWY.h();
      if (r == SFCharacterCreatorUtility$SFNameCheckResult.ContainsReservedWord) return imk.iWX.h();
      if (r == SFCharacterCreatorUtility$SFNameCheckResult.InvalidCharacters) return imk.iWU.h();
      if (r == SFCharacterCreatorUtility$SFNameCheckResult.NotLongEnough) return imk.iWV.h();
      if (r == SFCharacterCreatorUtility$SFNameCheckResult.ServerError) return imk.iXa.h();
      if (r == SFCharacterCreatorUtility$SFNameCheckResult.TooLong) return imk.iWW.h();
      if (r == SFCharacterCreatorUtility$SFNameCheckResult.TooManyDigits) return imk.iWZ.h();
      return "";
   }

   private hcb[] names() {
      hcb[] var2 = new hcb[2];
      hcb var3 = new hcb();
      var3.h(dyd.eKy);
      var3.ai(this.OR());
      var2[0] = var3;
      hcb var4 = new hcb();
      var4.h(dyd.eKz);
      var4.ai(this.OS());
      var2[1] = var4;
      return var2;
   }

   private void send(int code, hcb[] values) {
      bdg var6 = (bdg)this.OT().fbb.fq.kyT.bR(14341);
      var6.he(code);
      var6.a(values);
      var6.hD(bvd.cZq);
      this.OT().fbb.fq.kyU.l(var6);
   }

   @Override
   protected void B() {
      this.d(false);
      super.B();
      this.Initialized = false;
   }

   private fna OT() {
      return (fna)this.fvt;
   }

   private static lty OU() {
      return DfCcUi.panelBackground();
   }

   private void d(boolean var1) {
      this.aFU().a(var1, this.cxf);
      this.a(var1, this.bjK, 9, SFKeyModifier.SetOfNone);
      this.cwZ.aFR().a(var1, this.cxg);
      this.cwY.aFR().a(var1, this.cxh);
   }

   public void a(jvn var1) {
      this.cwX = var1;
   }

   public void ig(int var1) {
      this.cxb = var1;
   }

   public void ih(int var1) {
      this.cxa = var1;
   }

   /** Back (5|5) and Create character (5|4, after the client rules; the inline status shows a problem instead of a popup) */
   @Override
   public void ii(int var1) {
      hcb[] var2 = null;
      if ((var1 & 0xFF) == 4) {
         String why = bjy.problem(this.OR(), this.OS());
         if (why != null) {
            this.status(why, BAD);
            return;
         }
         this.status("Creating your character ...", DfUiTheme.TEXT_DIM);
         var2 = this.names();
      } else {
         DfCcUi.hide(new eqi[]{this.below[0], this.below[1], this});
      }
      this.send(var1, var2);
   }

   protected final fna OV() {
      return (fna)this.fvt;
   }

   static boolean a(bjy var0) {
      return var0.Initialized;
   }

   static fna b(bjy var0) {
      return var0.OT();
   }

   static bpb c(bjy var0) {
      return var0.cwY;
   }

   static bpb d(bjy var0) {
      return var0.cwZ;
   }

   static int e(bjy var0) {
      return var0.cxa;
   }

   static jvn f(bjy var0) {
      return var0.cwX;
   }

   static int g(bjy var0) {
      return var0.cxb;
   }
}
