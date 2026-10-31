import java.util.ArrayList;
import spenefett.util.SFPoint;
import spenefett.util.SFSize;

// override_ui (map sharing pass, 2026-10-23; owner: "The map has a drag handle but it can't be made much larger - the player
// should be able to make the map even bigger"; Source/notes/ui_overhaul.md 6h): the jar's WORLDMAP factory
// (java_1048debug_vf/kdr.java) with the window's maximum size raised from the 512 px picture (x GUI scale) to MAX_SIDE - the
// window base (kca.b) still clamps it to the screen, so the map can fill nearly the whole screen. The content (bfg.b) is no
// longer forced square. Size and position are saved per character by the factory as before (gui_persistence.xml WORLDMAP).
// Everything else unchanged.
public final class kdr extends iej {
   /** the largest window side asked for (the screen size limits it further) */
   static final int MAX_SIDE = 8192;
   private final bfa[] klb;
   public hcz brA = new hnh(this);

   public kdr(bcs var1) {
      this(var1, p(var1));
   }

   private kdr(bcs var1, bfa[] var2) {
      super(var1, (String)null, "WORLDMAP", 286, fti.gSN, a(var2));
      this.klb = var2;
      this.k(true);
   }

   @Override
   protected void ah() {
      this.k(false);
      super.ah();
   }

   @Override
   protected egc jT() {
      SFSize var1 = o(this.Ud);
      SFPoint var2 = this.Ud.e(this.Ud.byg.kgw, var1);
      bfa var3 = this.klb[this.iMP.getValue()];
      cuv var4 = new cuv(this.Ud, (String)null, var2, var1, new SFSize(MAX_SIDE, MAX_SIDE), new kjb(this), this.hasAttribute(256), this.brA, this.a(var3));
      bfg var5 = new bfg(this.Ud, (String)null, SFPoint.ZERO, var1.i(var4.aBW().ggb.iWk.Tl.bIy()), var3.Scale, var3.col, this.iMP);
      var4.y(var5);
      return var4;
   }

   @Override
   protected void bZ(boolean var1) {
      if (this.aGQ()) {
         bfa var2 = this.klb[this.iMP.getValue()];
         egc var3 = this.aGP();
         hiq var4 = (hiq)var3.bTL();
         var3.e(this.a(var2));
         SFPoint var5 = var4.Se().getCenterPoint();
         if (var1) {
            SFPoint var6 = var4.aFW();
            if (var4.contains(var6)) {
               var5 = var6;
            }
         }

         var4.a(var2.Scale, var2.col, var5);
      }
   }

   private static SFSize o(bcs var0) {
      SFSize var1 = ((lzk)var0.byg.kiw.bz(0, 0)).ang;
      return var1.h(var0.byJ.ggb.iWk.Tl.bIy());
   }

   private hbe a(bfa var1) {
      return eab.eUG.a(var1.bkL);
   }

   private static bfa[] p(bcs var0) {
      koy[] var1 = new koy[]{
         new koy(1.0F, var0.byg.kiw),
         new koy(1.1F, var0.byg.kiw),
         new koy(1.2F, var0.byg.kiw),
         new koy(1.3F, var0.byg.kiw),
         new koy(1.4F, var0.byg.kiw),
         new koy(1.5F, var0.byg.kiw),
         new koy(0.8F, var0.byg.kix),
         new koy(0.9F, var0.byg.kix),
         new koy(1.0F, var0.byg.kix),
         new koy(1.1F, var0.byg.kix),
         new koy(1.2F, var0.byg.kix),
         new koy(1.3F, var0.byg.kix),
         new koy(1.4F, var0.byg.kix),
         new koy(1.5F, var0.byg.kix),
         new koy(0.8F, var0.byg.kiy),
         new koy(0.9F, var0.byg.kiy),
         new koy(1.0F, var0.byg.kiy),
         new koy(1.1F, var0.byg.kiy),
         new koy(1.2F, var0.byg.kiy),
         new koy(1.3F, var0.byg.kiy),
         new koy(1.4F, var0.byg.kiy),
         new koy(1.5F, var0.byg.kiy),
         new koy(0.8F, var0.byg.kiz),
         new koy(0.9F, var0.byg.kiz),
         new koy(1.0F, var0.byg.kiz),
         new koy(1.1F, var0.byg.kiz),
         new koy(1.2F, var0.byg.kiz),
         new koy(1.3F, var0.byg.kiz),
         new koy(1.4F, var0.byg.kiz),
         new koy(1.5F, var0.byg.kiz),
         new koy(0.8F, var0.byg.kiA),
         new koy(0.9F, var0.byg.kiA),
         new koy(1.0F, var0.byg.kiA),
         new koy(1.1F, var0.byg.kiA),
         new koy(1.2F, var0.byg.kiA),
         new koy(1.3F, var0.byg.kiA),
         new koy(1.4F, var0.byg.kiA),
         new koy(1.5F, var0.byg.kiA),
         new koy(1.6F, var0.byg.kiA),
         new koy(1.7F, var0.byg.kiA),
         new koy(1.8F, var0.byg.kiA),
         new koy(1.9F, var0.byg.kiA),
         new koy(2.0F, var0.byg.kiA),
         new koy(2.1F, var0.byg.kiA),
         new koy(2.2F, var0.byg.kiA),
         new koy(2.3F, var0.byg.kiA),
         new koy(2.4F, var0.byg.kiA),
         new koy(2.5F, var0.byg.kiA),
         new koy(2.6F, var0.byg.kiA),
         new koy(2.7F, var0.byg.kiA),
         new koy(2.8F, var0.byg.kiA),
         new koy(2.9F, var0.byg.kiA),
         new koy(3.0F, var0.byg.kiA)
      };
      float var2 = var1[0].cdI();
      float var3 = var1[var1.length - 1].cdI();
      float var4 = 1.0F;
      float var5 = var3 / var2;
      ArrayList var6 = new ArrayList();

      for (int var7 = 0; var7 < var1.length; var7++) {
         koy var8 = var1[var7];
         float var9 = var8.cdI();
         float var10 = (var9 - var2) / (var3 - var2);
         assert var10 >= 0.0F && var10 <= 1.0F;
         float var11 = var4 + (var5 - var4) * var10;
         hrq var12 = new hrq(var11);
         var6.add(new bfa(var0.byg.c(var8.col), var12, var8.Scale, var8.col));
      }

      bfa[] var13 = new bfa[var6.size()];
      return (bfa[])var6.toArray(var13);
   }

   private static bk a(bfa[] var0) {
      ksx var1 = new ksx(0, var0.length - 1, 1);
      dfq var2 = var1.cfY();
      var2.l(b(var0));
      return var2;
   }

   private static int b(bfa[] var0) {
      for (int var1 = 0; var1 < var0.length; var1++) {
         if (var0[var1].Scale == 1.0F) {
            return var1;
         }
      }

      return -1;
   }

   private void k(boolean var1) {
      this.Ud.cN().gN.a(var1, fti.gSR, this.iMS);
      this.Ud.cN().gN.a(var1, fti.gSS, this.iMT);
   }
}
