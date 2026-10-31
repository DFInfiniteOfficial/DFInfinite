// override_ui (City Builder overhaul, 2026-10-22, Source/notes/ui_overhaul.md 5h): the jar's CITYBUILDING window factory
// (java_1048debug_vf2/iet.java) building DfUiCityWindow / DfUiCityBuilder; listeners and session handling unchanged.
import spenefett.gui.darkfall.managers.SFManagerForCitybuilding$SESSIONSTATE;
import spenefett.util.SFPoint;
import spenefett.util.SFSize;

public final class iet extends eqn {
   private final hcz cQu = new bjb(this);
   private final hcz fju = new biy(this);
   private final hcz iNo = new bix(this);
   // $VF: synthetic field
   static final boolean s = !iet.class.desiredAssertionStatus();

   public iet(bcs var1) {
      super(var1, (String)null, "CITYBUILDING", 12, null);
      this.bCl();
      this.d(true);
   }

   /** City Builder overhaul (DfUiCityBuilder): one resizable window for every session state instead of the jar's plain
    *  egc with the category list (xc) or the item list (hyx). The close button still ends the session (cQu -> Wb). */
   @Override
   protected egc jT() {
      return DfUiCityBuilder.window(this.Ud, this.cQu);
   }

   @Override
   protected void ah() {
      this.d(false);
      super.ah();
   }

   /** session state changed: the jar closed and re-opened the window for every category switch; the new window shows
    *  every state itself, so it only opens on a session start and closes on its end */
   private void bCl() {
      SFManagerForCitybuilding$SESSIONSTATE var1 = this.Ud.cN().aHU.bUU();
      if (var1 == SFManagerForCitybuilding$SESSIONSTATE.INACTIVE) {
         this.hA(false);
      } else if (!this.aGQ()) {
         this.aGS();
      }
   }

   private amh cN() {
      return this.Ud.cN();
   }

   private void d(boolean var1) {
      this.Ud.IW().a(var1, this.fju);
      this.cN().aHU.bUR().a(var1, this.iNo);
   }

   // $VF: synthetic method
   static amh a(iet var0) {
      return var0.cN();
   }

   // $VF: synthetic method
   static bcs b(iet var0) {
      return var0.Ud;
   }

   // $VF: synthetic method
   static void c(iet var0) {
      var0.bCl();
   }
}
