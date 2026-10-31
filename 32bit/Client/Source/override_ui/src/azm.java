// override_ui (recall buttons, 2026-10-22, Source/notes/ui_overhaul.md 6f): the jar's MINIMAP factory (java_1048debug_vf2/azm.java)
// building DfUiMinimapWindow; everything else unchanged.
import spenefett.util.SFPoint;
import spenefett.util.SFSize;

public final class azm extends iej {
   private static final int bry = kvr.bry;
   private final cum[] brz;
   public hcz brA = new jiw(this);

   public azm(bcs var1) {
      this(var1, c(var1));
   }

   private azm(bcs var1, cum[] var2) {
      super(var1, (String)null, "MINIMAP", 319, fti.gSF, a(var2));
      this.brz = var2;
      this.k(true);
   }

   @Override
   protected void ah() {
      this.k(false);
      super.ah();
   }

   /** ui_overhaul 6f: DfUiMinimapWindow (the jar's kji + the recall strip under the map); the default size grows by the strip */
   @Override
   protected egc jT() {
      SFSize var1 = this.Ud.byg.kcz;
      SFSize var1w = new SFSize(var1.W, var1.H + DfUiRecallBar.BAR_H);
      SFPoint var2 = this.Ud.e(this.Ud.byg.kgx, var1w);
      cum var3 = this.brz[this.iMP.getValue()];
      kji var4 = new DfUiMinimapWindow(this.Ud, (String)null, var2, var1w, new kjb(this), this.hasAttribute(256), this.brA, this.a(var3));
      SFSize var6 = var1w.i(var4.aBW().ggb.iWk.Tl.bIy());
      khq var5 = new khq(this.Ud, (String)null, SFPoint.ZERO, new SFSize(var6.W, var6.H - DfUiRecallBar.BAR_H), var3.Scale, var3.eaf);
      var4.y(new DfUiMinimapBody(this.Ud, var6, var5));
      return var4;
   }

   @Override
   protected void bZ(boolean var1) {
      if (this.aGQ()) {
         cum var2 = this.brz[this.iMP.getValue()];
         egc var3 = this.aGP();
         hiq var4 = DfUiMinimapWindow.map(var3);
         DfUiMinimapWindow.title(var3, this.a(var2));
         var4.a(var2.Scale, var2.eaf, null);
      }
   }

   private final hbe a(cum var1) {
      return eab.eUB.a(var1.bkL);
   }

   private static cum[] c(bcs var0) {
      int var1 = bry + hip.idM.W + bry;
      int var2 = bry + hip.idM.H + bry;
      lgp var3 = new lgp(var2, var1);

      for (int var4 = 0; var4 < var2; var4++) {
         for (int var5 = 0; var5 < var1; var5++) {
            lzk var6 = a(var0, var5, var4);
            var3.a(var4, var5, var6);
         }
      }

      return new cum[]{
         a(0.6F, var3),
         a(0.65F, var3),
         a(0.7F, var3),
         a(0.75F, var3),
         a(0.8F, var3),
         a(0.85F, var3),
         a(0.9F, var3),
         a(1.0F, var3),
         a(1.1F, var3),
         a(1.2F, var3),
         a(1.3F, var3),
         a(1.4F, var3),
         a(1.6F, var3),
         a(1.8F, var3),
         a(2.0F, var3),
         a(2.25F, var3),
         a(2.5F, var3),
         a(2.75F, var3),
         a(3.0F, var3)
      };
   }

   private static cum a(float var0, lgp var1) {
      return new cum(new aj(var0), var0, var1);
   }

   private static lzk a(bcs var0, int var1, int var2) {
      if (var1 >= bry && var1 < bry + hip.idM.W && var2 >= bry && var2 < bry + hip.idM.H) {
         var1 -= bry;
         var2 -= bry;
         return (lzk)var0.byg.kiB.bz(var2, var1);
      }

      if (var1 == bry - 1) {
         if (var2 == bry - 1) {
            return var0.byg.kdg;
         }

         if (var2 == bry + hip.idM.H) {
            return var0.byg.kdb;
         }

         if (var2 >= bry && var2 < bry + hip.idM.H) {
            return var0.byg.kdd;
         }
      } else if (var1 == bry + hip.idM.W) {
         if (var2 == bry - 1) {
            return var0.byg.kde;
         }

         if (var2 == bry + hip.idM.H) {
            return var0.byg.kcZ;
         }

         if (var2 >= bry && var2 < bry + hip.idM.H) {
            return var0.byg.kdc;
         }
      } else if (var1 >= bry && var1 < bry + hip.idM.W) {
         if (var2 == bry - 1) {
            return var0.byg.kdf;
         }

         if (var2 == bry + hip.idM.H) {
            return var0.byg.kda;
         }
      }

      return var0.byg.kdh;
   }

   private static bk a(cum[] var0) {
      ksx var1 = new ksx(0, var0.length - 1, 1);
      dfq var2 = var1.cfY();
      var2.l(b(var0));
      return var2;
   }

   private static int b(cum[] var0) {
      for (int var1 = 0; var1 < var0.length; var1++) {
         if (var0[var1].Scale == 1.0F) {
            return var1;
         }
      }

      return -1;
   }

   private void k(boolean var1) {
      this.Ud.cN().gN.a(var1, fti.gSP, this.iMS);
      this.Ud.cN().gN.a(var1, fti.gSQ, this.iMT);
   }
}
