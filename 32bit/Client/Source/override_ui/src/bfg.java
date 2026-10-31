import spenefett.gui.framework.components.controls.SFControlButton$Mode;
import spenefett.util.SFPersistence;
import spenefett.util.SFPoint;
import spenefett.util.SFSize;
import spenefett.util.SFVector2;
import spenefett.util.SFVector3;

// override_ui (World Map points of interest + spawn markers, 2026-10-22, Source/notes/ui_overhaul.md 6g): the jar's world
// map content with DfUiWorldMapView (our markers) as its picture instead of icq, and the DfUiMapLegend panel in its
// top-right corner. Everything else is the jar's code unchanged (decompiled java_1048debug_vf/bfg.java).
// ui_overhaul 6h (map sharing, 2026-10-23): the "Share my position" switch (DfUiShareToggle) in the bottom-left corner, and the
// content is no longer forced square (b(): any shape from 1:2 to 12:5, so a big map can use a wide screen; kdr raised the max).
// game mode map view (2026-10-24, Source/notes/game_mode_protocol.md): dfModeFrame() - only after a server's "[mode] map" line.
public class bfg extends hiq implements djv {
   private DfUiMapLegend dfLegend;
   private DfUiShareToggle dfShare;
   private final alc coo;
   private final gh cop;
   private final gh coq;
   private final gh cor;
   private final hka cos;
   private final gh cot;
   private final bk cou;
   private final iiv bd = new iiv((String)null);
   private final iaz cov;
   private final hcz cow = new icv(this);
   private final hcz cox = new icy(this);
   private final hcz coy = new ida(this);
   private final hcz coz = new ibh(this);
   private boolean Initialized;
   private boolean coA;

   public bfg(bcs var1, String var2, SFPoint var3, SFSize var4, float var5, iey var6, bk var7) {
      super(var1, var2, var3, var4, new DfUiWorldMapView(var1, (String)null, var5, var6));
      ((DfUiWorldMapView)this.ilu).host = this;
      this.cou = var7;
      this.coo = new alc(var1, (String)null, new SFPoint(10, 10), SFSize.llm);
      this.c(this.coo);
      this.cov = new iaz(var1.JP, this.bd, 5.0F, 5.0F);
      int var8 = 0;
      byte var9 = 0;
      this.cop = new jat(var1, (String)null, new SFPoint(var9, var8), null, SFControlButton$Mode.Click, var1.Tm, var1.byg.kiC);
      this.coo.c(this.cop);
      var8 += this.cop.getHeight();
      this.coq = new jat(var1, (String)null, new SFPoint(var9, var8), null, SFControlButton$Mode.Toggle, var1.Tm, var1.byg.kiD);
      this.coo.c(this.coq);
      var8 += this.coq.getHeight();
      this.cor = new jat(var1, (String)null, new SFPoint(var9, var8), null, SFControlButton$Mode.Keyboard, var1.Tm, var1.byg.kiE);
      this.coo.c(this.cor);
      var8 += this.cor.getHeight();
      this.cos = new gxf(var1, (String)null, new SFPoint(var9, var8), var1.byg.kiH.ang, var1.bzB, this.cou, true);
      this.coo.c(this.cos);
      var8 += this.cos.getHeight();
      this.cot = new jat(var1, (String)null, new SFPoint(var9, var8), null, SFControlButton$Mode.Keyboard, var1.Tm, var1.byg.kiF);
      this.coo.c(this.cot);
      var8 += this.cot.getHeight();
      this.coo.aJ(var1.byg.kiC.ang.W, var8);
      this.Ll();
      this.Lf();
      this.Lg();
      this.Lh();
      this.Lo();
      this.refresh();
      this.dfLegend = new DfUiMapLegend(var1, (DfUiWorldMapView)this.ilu);
      this.c(this.dfLegend);
      this.dfShare = new DfUiShareToggle(var1);
      this.c(this.dfShare);
      this.dfPlaceLegend();
   }

   /** the data has loaded: the legend's counts */
   final void dfLegendTick() {
      if (this.dfLegend != null) this.dfLegend.tick();
   }

   /** the legend in the top-right corner (10 px in); the share switch in the bottom-left corner (10 px in) */
   final void dfPlaceLegend() {
      if (this.dfLegend != null) {
         this.dfLegend.x(new SFPoint(Math.max(60, this.getWidth() - DfUiMapLegend.W - 10), 10));
      }
      if (this.dfShare != null) {
         this.dfShare.x(new SFPoint(10, Math.max(10, this.getHeight() - DfUiShareToggle.H - 10)));
      }
   }

   // ---- game mode map view (Source/notes/game_mode_protocol.md 3 "map"; 2026-10-24) -----------------------------------------
   // A server that announced a game mode with "[mode] map <x> <z> <radius>" (the arena) gets a fixed view of that area: the
   // map is zoomed once so the circle fills the view, centred there, kept within the radius (panning is clamped), the zoom
   // buttons / slider / follow button, the legend and the share switch are hidden and the wheel does not zoom; DfUiWorldMapView
   // drops the world-wide layers (cities, spawns, houses). No "map" line (the main server): none of this runs.
   private boolean dfModeOn, dfModeFitted;
   private int dfModeZoom = -1, dfModeLastDir, dfModeSign = 1, dfModeSteps;
   private float dfModeLastPpm;

   final void dfModeFrame() {
      if (!DfUiMode.mapOn) {
         if (this.dfModeOn) {                                   // the mode went away (bye / another server): the normal map again
            this.dfModeOn = false;
            this.dfModeFitted = false;
            this.dfModeZoom = -1;
            this.coo.ht(false);
            if (this.dfLegend != null) this.dfLegend.ht(false);
            if (this.dfShare != null) this.dfShare.ht(false);
            ((DfUiWorldMapView)this.ilu).rebuild();
         }
         return;
      }
      if (!this.dfModeOn) {
         this.dfModeOn = true;
         this.dfModeFitted = false;
         this.dfModeLastDir = 0;
         this.dfModeSteps = 0;
         this.dfModeLastPpm = 0f;
         this.coA = false;
         this.coo.ht(true);
         if (this.dfLegend != null) this.dfLegend.ht(true);
         if (this.dfShare != null) this.dfShare.ht(true);
         ((DfUiWorldMapView)this.ilu).rebuild();
      }
      DfUiWorldMapView v = (DfUiWorldMapView)this.ilu;
      float target = Math.min(this.getWidth(), this.getHeight()) / (2f * DfUiMode.mapR);
      float ppm = v.ppm();
      if (!this.dfModeFitted) {
         // one zoom step per frame (the factory re-levels the picture on every step): in while the whole circle still fits
         // the view, back out once a step overshot -> the largest zoom at which the circle fits. A higher zoom value is
         // expected to zoom in; if a step in made the picture smaller, the direction is flipped. At most 80 steps.
         if (this.dfModeLastDir == 1 && this.dfModeLastPpm > 0f && ppm < this.dfModeLastPpm * 0.999f) this.dfModeSign = -this.dfModeSign;
         this.dfModeLastPpm = ppm;
         boolean maxIn = this.dfModeSign > 0 ? this.cou.at() : this.cou.au(), maxOut = this.dfModeSign > 0 ? this.cou.au() : this.cou.at();
         if (++this.dfModeSteps > 80) {
            this.dfModeFitted = true;
         } else if (ppm > target * 1.02f) {
            if (maxOut) this.dfModeFitted = true;
            else {
               this.cou.m(-this.dfModeSign);
               this.dfModeLastDir = -1;
            }
         } else if (this.dfModeLastDir == -1 || maxIn) {
            this.dfModeFitted = true;
         } else {
            this.cou.m(this.dfModeSign);
            this.dfModeLastDir = 1;
         }
         if (this.dfModeFitted) this.dfModeZoom = this.cou.getValue();
         this.a(new SFVector2(DfUiMode.mapX, DfUiMode.mapZ), this.Se().getCenterPoint());
         return;
      }
      if (this.dfModeZoom >= 0 && this.cou.getValue() != this.dfModeZoom) this.cou.l(this.dfModeZoom);   // fixed zoom
      // keep the view's centre within (radius - half the view) of the area's centre
      SFPoint c = this.Se().getCenterPoint();
      SFVector2 w = this.B(c);
      float half = ppm > 0f ? Math.min(this.getWidth(), this.getHeight()) / (2f * ppm) : 0f;
      float allowed = Math.max(0f, DfUiMode.mapR - half);
      float dx = w.x - DfUiMode.mapX, dz = w.y - DfUiMode.mapZ;
      float d = (float)Math.sqrt(dx * dx + dz * dz);
      if (d > allowed + 0.5f) {
         float k = d > 0f ? allowed / d : 0f;
         this.a(new SFVector2(DfUiMode.mapX + dx * k, DfUiMode.mapZ + dz * k), c);
      }
   }

   /** every frame (DfUiWorldMapView.frame): the switch follows the server's answer */
   final void dfToggleTick() {
      this.dfModeFrame();
      if (this.dfShare != null) this.dfShare.tick();
      if (this.dfLegend != null) this.dfLegend.tick();      // the member / house counts
   }

   @Override
   public boolean persistentPersist(SFPersistence var1) {
      boolean var2 = false;
      SFPoint var3 = this.Se().getCenterPoint();
      SFVector2 var4 = this.B(var3);
      SFVector2 var5 = new SFVector2(var4);
      var5.x = var1.persist("PositionX", var5.x);
      var5.y = var1.persist("PositionY", var5.y);
      var2 |= !var5.equals(var4);
      boolean var6 = var1.persist("FollowPlayer", this.coA);
      var2 |= var6 != this.coA;
      this.coA = var6;
      if (var2) {
         this.a(var5, var3);
         this.refresh();
      }

      return var2;
   }

   @Override
   protected void A() {
      assert !this.Initialized;
      super.A();
      this.d(true);
      this.Initialized = true;
   }

   @Override
   protected void B() {
      assert this.Initialized;
      this.d(false);
      super.B();
      this.Initialized = false;
   }

   /** 6h: any shape between 1:2 and 12:5 (was square: (W + H) / 2, which also capped the size); only ever shrinks a side */
   @Override
   protected SFSize b(SFSize var1) {
      return dfShape(var1);
   }

   static SFSize dfShape(SFSize var1) {
      int w = var1.W, h = var1.H;
      if (w * 5 > h * 12) w = h * 12 / 5;
      if (h > w * 2) h = w * 2;
      return new SFSize(w, h);
   }

   @Override
   protected void cL() {
      assert this.Initialized;
      super.cL();
      this.Lj();
      this.dfPlaceLegend();
      if (this.dfModeOn) {                                      // game mode map view: fit the zoom again to the new size
         this.dfModeFitted = false;
         this.dfModeSteps = 0;
         this.dfModeLastDir = 0;
         this.dfModeLastPpm = 0f;
      }
      ((DfUiWorldMapView)this.ilu).rebuild();
   }

   @Override
   protected boolean ar(int var1) {
      if (DfUiMode.mapOn) return true;                          // game mode map view: fixed zoom
      this.cM().bAj.G(var1, true);
      return true;
   }

   @Override
   protected void KZ() {
      assert this.Initialized;
      super.KZ();
      if (this.dfLegend != null) this.dfLegend.tick();
      if (this.coA) {
         this.Ll();
      }

      this.Lf();
   }

   @Override
   protected void La() {
      assert this.Initialized;
      super.La();
      this.Lg();
   }

   @Override
   protected void Lb() {
      assert this.Initialized;
      super.Lb();
      this.Lh();
   }

   @Override
   protected boolean Lc() {
      return true;
   }

   @Override
   protected void Ld() {
      super.Ld();
      this.Le();
   }

   @Override
   protected void di() {
      assert this.Initialized;
      super.di();
      this.Lo();
   }

   @Override
   protected void dj() {
      assert this.Initialized;
      super.dj();
      this.Lo();
   }

   @Override
   protected gdn eF() {
      assert this.Initialized;
      if (this.dfLegend != null && this.dfLegend.aGp()) {
         return this.dfLegend.aGj();                                // the legend takes its own presses (like the controls)
      }
      if (this.dfShare != null && this.dfShare.aGp()) {
         return this.dfShare.aGj();                                 // 6h: so does the share switch
      }

      return this.coo.aGp() ? this.coo.aGj() : super.eF();
   }

   private void refresh() {
      this.coq.p(this.coA);
      this.Lj();
   }

   private void Le() {
      this.Lj();
   }

   private void Lf() {
      this.Lj();
   }

   private void Lg() {
   }

   private void Lh() {
      this.Lk();
   }

   private SFVector2 Li() {
      SFVector3 var1 = this.cN().aHN.getPosition();
      return new SFVector2(var1.x, var1.z);
   }

   private void Lj() {
      boolean var1 = false;
      if (this.coA) {
         var1 = true;
      } else {
         SFPoint var2 = this.e(this.Li());
         int var3 = this.Se().getCenterPoint().distanceLengthSquared(var2);
         var1 = var3 < this.cM().byg.kiL;
      }

      this.cop.pv(var1);
   }

   private void Lk() {
      this.cor.pv(this.cou.at());
      this.cot.pv(this.cou.au());
   }

   private void Ll() {
      SFPoint var1 = this.Se().getCenterPoint();
      this.a(this.Li(), var1);
   }

   private void Lm() {
      this.cM().bAj.G(1, false);
   }

   private void Ln() {
      this.cM().bAj.G(-1, false);
   }

   private void Lo() {
      boolean var1 = this.Lp();
      this.cov.lL(var1);
   }

   private boolean Lp() {
      if (!this.Initialized) {
         return false;
      }

      if (this.aGp()) {
         return true;
      }

      eqi var1 = this.fvt.bth();
      return var1 != null && this.h(var1);
   }

   private void d(boolean var1) {
      this.coo.b(var1, this.bd);
      this.cop.eB().a(var1, this.cow);
      this.coq.eB().a(var1, this.coz);
      this.cor.eB().a(var1, this.cox);
      this.cot.eB().a(var1, this.coy);
   }
}
