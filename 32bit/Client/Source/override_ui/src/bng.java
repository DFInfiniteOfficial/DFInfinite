// override_ui (paperdoll protections / penalties, 2026-10-22, Source/notes/ui_overhaul.md 6e): the jar's
// INVENTORY_PAPERDOLL factory (java_1048debug_vf2/bng.java) building DfUiPaperdollWindow (the jar's window as eex.jT
// builds it + the Protections & armour penalties panel) instead of a plain egc.
import spenefett.util.SFPoint;
import spenefett.util.SFSize;

public final class bng extends eex {
   public bng(bcs var1) {
      super(var1, (String)null, "INVENTORY_PAPERDOLL", var1.byg.kcH, var1.byE, true, true, false, false, fti.gSI);
      this.b(this.Ud.cN().aHN.kNW);
   }

   public final cif SY() {
      return (cif)this.aGP().bTL();
   }

   @Override
   protected eio SZ() {
      return new cif(this.Ud, (String)null, SFPoint.ZERO, SFSize.llm, this.Ud.bzz, this.aBg());
   }

   /** eex.jT (same frame, title, close, transparency, sticky; position centred - the saved one wins) + the panel */
   @Override
   protected egc jT() {
      eio var1 = this.SZ();
      SFSize var3 = this.bus.h(this.fhw.ggb.iWk.Tl.bIy());
      int sw = this.Ud.iqK.getWidth(), sh = this.Ud.iqK.getHeight();
      SFPoint var2 = new SFPoint(Math.max(0, (sw - var3.W) / 2), Math.max(0, (sh - var3.H - DfUiArmorPanel.height()) / 3));
      DfUiPaperdollWindow var4 = new DfUiPaperdollWindow(this.Ud, var2, var3, this.fhw, this.aBg().aDl(), this.cQu, this.hasAttribute(256));
      var4.y(var1);
      return var4;
   }
}
