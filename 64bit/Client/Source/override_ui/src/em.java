import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import spenefett.airesponse.SFAIResponseBase;
import spenefett.gamelogic.framework.object.chat.SFChatConstants;
import spenefett.gamelogic.framework.object.chat.SFChatConstants$ChatMessageTarget;
import spenefett.gamelogic.framework.object.chat.filter.SFChatFilterPropertyID;
import spenefett.gamelogic.message.SFMessageBase;
import spenefett.gui.darkfall.chat.SFChatHighlightLevel;
import spenefett.gui.darkfall.chat.SFChatUIConfig$ChatOption;
import spenefett.gui.darkfall.chat.SFChatUIConfig$ScrollerLocation;
import spenefett.gui.darkfall.components.SFComponentTextScroller$VerticalOrdering;
import spenefett.middlewaremessage.SFMiddlewareMessage;
import spenefett.renderresponse.SFRenderResponseBase;
import spenefett.resource.response.SFResourceResponseBase;
import spenefett.response.SFResponseBase;
import spenefett.util.SFColorRGBA;
import spenefett.util.SFPersistence;
import spenefett.util.SFPoint;
import spenefett.util.SFSize;
import spenefett.util.SFVector3;

// override_ui (one chat window, 2026-10-22, Source/notes/ui_overhaul.md 6c; owner: "We don't need a separate chatbox for
// system and chat. System can simply be a tab inside the chat ... FPS and Ping in the top bar of the Chat box ... By
// default FPS should be turned on."): the jar's chat manager (decompiled java_1048debug_vf2/em.java; generic loops,
// two overload casts and the undeclared checked iyg made compilable) plus:
//  * the window "system" is folded into the window "chat": every lookup / creation of window "system" (the System view,
//    the filters' DefaultWindow "System", views without a window) resolves to "chat" (dfWin), so System becomes a tab of
//    the chat window; a saved layout's "system" window is not restored and its views (WindowID "system") open as tabs
//    of the chat window - other windows and tabs the player made, and every filter, stay as they are; a tab dragged out
//    into its own window keeps working (custom window ids are untouched);
//  * FPS / Ping (/ bandwidth) are appended to the CHAT window's title (kxi.cX, the jar's code; it did this for the
//    "system" window only); the option Display FPS (Options, default off in the jar) is switched on once (persisted
//    marker DfFpsOn in the chat scope), and the player can switch it off again in Options.
//  * options audit 2026-11-01: Options > Chat "Log all chat" (GlobalLogging) was read by nothing in the jar; every
//    shown chat line is now appended to chatlogs\chat_<date>.txt while it is on (DfChatLog, marked "chat log"), and
//    the Chat options' Apply saves gui_persistence.xml soon (DfSaveOnApply, marked "save on apply").
public class em implements bba {
   static final String DF_MAIN = "Chat";
   private boolean dfFpsOn;

   /** the window id a lookup really means: "system" is the chat window now */
   static String dfWin(String id) {
      return id != null && id.trim().equalsIgnoreCase("system") ? DF_MAIN : id;
   }

   public static final boolean DEBUG = true;
   public final bcs aK;
   public final hyu hj = new hyu(this);
   private boolean hk = true;
   private ehh hl = null;
   private hw hm = null;
   private final Map hn = kvs.cgz();
   private final Map ho = kvs.cgz();
   private final Set hp = kvs.cgA();
   private final Set hq = kvs.cgA();
   private final List hr = kvs.cgy();
   private final List hs = kvs.cgD();
   private final List ht = kvs.cgD();
   private final List hu = kvs.cgD();
   private final hab hv;
   private final hab hw;
   private final hab hx;
   private aps hy = new lqf(this);
   private hcz hz = new lqc(this);
   // $VF: synthetic field
   static final boolean s = !em.class.desiredAssertionStatus();

   public em(bcs var1) {
      this.aK = var1;
      this.aK.JP.aun().a(true, this.hz);
      this.aK.cN().fq.dIH.a(true, hni.class, this.hy);
      this.hv = new hab(this.aK, "Scroller", this.aK.kEb);
      this.hv.a(SFComponentTextScroller$VerticalOrdering.ORDERING_INSERT_TOP);
      this.hw = new hab(this.aK, "Scroller", this.aK.kEc);
      this.hw.a(SFComponentTextScroller$VerticalOrdering.ORDERING_INSERT_TOP);
      this.hx = new hab(this.aK, "Scroller", this.aK.kEd);
      this.hx.a(SFComponentTextScroller$VerticalOrdering.ORDERING_INSERT_BOTTOM);
      this.hm = new hw(this);
      this.hm.fA();
   }

   public void dispose() {
      this.aK.JP.aun().a(false, this.hz);
      this.aK.cN().fq.dIH.a(false, hni.class, this.hy);
      this.hp.clear();
      this.hq.clear();
      this.hr.clear();
      this.hs.clear();

      for (Object var2_o : this.hn.values()) {

         ecy var2 = (ecy)var2_o;
         if (var2.aAO()) {
            var2.aAN();
         }
      }

      this.hn.clear();

      for (Object var4_o : this.ho.values()) {

         kxi var4 = (kxi)var4_o;
         var4.setVisible(false);
      }

      this.ho.clear();
      this.hv.remove();
      this.hw.remove();
      this.hx.remove();
      if (this.hm != null) {
         this.hm.fB();
         this.hm = null;
      }
   }

   void cP() {
      this.hj.a(this.hv, this.hj.bzt());
      this.hv.a(SFComponentTextScroller$VerticalOrdering.ORDERING_INSERT_BOTTOM);
      this.hv.yo(300);
      this.hv.yp(8);
      this.hv.yq(300);
      this.hv.yr(20000);
      this.hv.ys(200);
      this.hv.yt(200);
      this.hv.yu(2);
      this.hv.yv(10);
      this.hj.a(this.hx, this.hj.bzv());
      this.hx.a(SFComponentTextScroller$VerticalOrdering.ORDERING_INSERT_TOP);
      this.hx.yo(600);
      this.hx.yp(4);
      this.hx.yq(300);
      this.hx.yr(5000);
      this.hx.ys(300);
      this.hx.yt(1000);
      this.hx.yu(2);
      this.hx.yv(10);
      this.hj.a(this.hw, this.hj.bzu());
      this.hw.a(SFComponentTextScroller$VerticalOrdering.ORDERING_INSERT_TOP);
      this.hw.yo(600);
      this.hw.yp(4);
      this.hw.yq(1000);
      this.hw.yr(5000);
      this.hw.ys(300);
      this.hw.yt(1000);
      this.hw.yu(2);
      this.hw.yv(10);
   }

   private void a(avz var1) {
      this.hu.add(var1);

      while (this.hu.size() > this.hj.bzq()) {
         this.hu.remove(0);
      }

      long var2 = System.currentTimeMillis() - this.hj.bzr() * 60L * 60L * 1000L;

      while (!this.hu.isEmpty() && ((avz)this.hu.get(0)).blX < var2) {
         this.hu.remove(0);
      }
   }

   public void t(String var1) {
      ecy var2 = this.a(var1, "Chat", "msg " + var1, var1, true, true);
      if (!var2.aAO()) {
         var2.gG(true);
      } else {
         this.v(var2.aAM()).f(var2);
      }

      this.v(var2.aAM()).setVisible(true);
      this.v(var2.aAM()).D(true);
   }

   public void a(boolean var1, avz var2) {
      if (DfUiRecall.fromChat(var2, var1)) {
         return;                                   // ui_overhaul 6f: a "[recall] ..." machine line - read, never shown or kept
      }
      if (DfUiCityRights.fromChat(var2, var1)) {
         return;                                   // ui_overhaul 5j: a "[citybuild] ..." machine line - read, never shown or kept
      }
      if (DfUiMode.quietFromChat(this, var2, var1)) {
         return;                                   // game_mode_protocol.md 9.5: "skill added" while the server says rule quiet_skill_added on (one summary instead)
      }
      if (DfUiMode.fromChat(var2, var1)) {
         return;                                   // game_mode_protocol.md: a "[mode] ..." machine line (game-mode servers only) - read, never shown or kept
      }
      if (DfUiArena.fromChat(var2, var1)) {
         return;                                   // [arena 2026-10-23] an "[arena] ..." machine line (arena servers only) - read, never shown or kept
      }
      if (DfUiParty.fromChat(var2, var1)) {
         return;                                   // party_impl.md 8: a "[party] leader ..." machine line - read, never shown or kept
      }
      if (DfUiVoice.fromChat(var2, var1)) {
         return;                                   // voice_chat.md: a "[voice] hello|off" machine line - read, never shown or kept
      }
      if (DfUiAuction.fromChat(var2, var1)) {
         return;                                   // [auction house 2026-10-30] an "[ah] ..." machine line (the Auction House window) - read, never shown or kept
      }
      if (DfUiBank.fromChat(var2, var1)) {
         return;                                   // [bank tabs 2026-10-31] a "[bank] ..." machine line (the bank tools window) - read, never shown or kept
      }
      if (DfUiEnchant.fromChat(var2, var1)) {
         return;                                   // [enchanting window 2026-11-01] an "[ench] ..." machine line (the enchanting window) - read, never shown or kept
      }
      if (DfUiCraft.fromChat(var2, var1)) {
         return;                                   // [crafting window 2026-10-31] a "[craft] ..." machine line (the crafting window) - read, never shown or kept
      }
      if (DfUiSkillExt.fromChat(var2, var1)) {
         return;                                   // skill_extensions.md: an "[ext] ..." machine line (the Skill Extensions window) - read, never shown or kept
      }
      if (DfMirrorBossFx.fromChat(var2, var1)) {
         return;                                   // PIRATE_BOSS_ABILITIES.md: a "[pb] ..." machine line (pirate boss effects -> the Unity mirror) - read, never shown or kept
      }
      if (DfUiMapDots.fromChat(var2, var1) || DfUiMapHouses.fromChat(var2, var1)) {
         return;                                   // ui_overhaul 6h: "[mapdots] ..." / "[houses] ..." machine lines - read, never shown or kept
      }
      if (SFChatConstants.RestrictRedsChatAccess || !var2.bD.startsWith("<Chaos ")) {
         this.a(var2);
         hbw var3 = hsj.ixU;
         gul var4 = new gul(var3, var2);
         var3.d(var4);
         var2.blY = var4.a(SFChatFilterPropertyID.DisplayText).get().toString();
         DfUiChatTap.offer(var2.blY != null ? var2.blY : var2.bD, var2.blZ != null, var1);   // admin window: server replies (admin_menu.md 11)
         if (!var1) DfChatLog.line(this.hj, var2);                                            // chat log: Options > Chat "Log all chat"
         mo var5 = (mo)var4.a(SFChatFilterPropertyID.DisplayTargets);

         for (Object var7_o : var5.iB()) {

            String var7 = (String)var7_o;
            String var8 = "say";
            if (var7.indexOf(124) > 0) {
               var8 = var7.substring(var7.indexOf(124) + 1);
               var7 = var7.substring(0, var7.indexOf(124));
            }

            gul var9 = var3.a(var4, var7);
            if (var7.equals("OnScreenSmall")) {
               if (!var1 && DfChatOnScreen.allow(var2.blZ) && this.hj.bzt() != SFChatUIConfig$ScrollerLocation.Hidden) {   // x64: combat notifications never go on screen
                  this.hv.ll(var2.FJ());
               }
            } else if (var7.equals("OnScreenMedium")) {
               if (!var1 && DfChatOnScreen.allow(var2.blZ) && this.hj.bzu() != SFChatUIConfig$ScrollerLocation.Hidden) {   // x64: combat notifications never go on screen
                  this.hw.ll(var2.FJ());
               }
            } else if (var7.equals("OnScreenLarge")) {
               if (!var1 && DfChatOnScreen.allow(var2.blZ) && this.hj.bzv() != SFChatUIConfig$ScrollerLocation.Hidden) {   // x64: combat notifications never go on screen
                  this.hx.ll(var2.FJ());
               }
            } else if (var7.equals("Effect")) {
               if (!var1) {
                  this.z(((hmz)var9.a(SFChatFilterPropertyID.UserString1)).Value);
               }
            } else if (var7.equals("MessageBox")) {
               if (!var1) {
                  jmh var17 = new jmh(this, null);
                  ljj var18 = new ljj(eab.eRk);
                  var17.jKC = new fek(this.aK, null, var2.bma.length >= 2 ? new lns(var2.bma[0]) : eab.eRs, new lns(var2.FJ()), new ljj[]{var18}, var18, var17);
                  var17.jKC.aGS();
               }
            } else {
               lew var10 = new lew();
               String var11 = (String)var9.a(SFChatFilterPropertyID.DefaultWindow).get();
               this.v(var11);
               int var12 = (Integer)var9.a(SFChatFilterPropertyID.HighlightLevel).get();
               if (var12 < 0 || var12 >= SFChatHighlightLevel.VALUES.length) {
                  var12 = SFChatHighlightLevel.LEVEL_NONE.ordinal();
               }

               var10.kWr = var1 ? SFChatHighlightLevel.LEVEL_NONE : SFChatHighlightLevel.VALUES[var12];
               var10.kWo = (String)var9.a(SFChatFilterPropertyID.BaseColor).get();
               long var13 = System.currentTimeMillis();
               if ((!var1 || var2.blX == 0L || (var13 - var2.blX) / 1000L <= this.hj.bzr() * 60 * 60)
                  && (!var1 || var2.blX == 0L || (var13 - var2.blX) / 1000L <= this.hj.ng(var7.toLowerCase().replaceAll(" ", "_")) * 60 * 60)) {
                  ecy var15 = this.a(var7, var11, var8, var7, true, true);
                  var15.a(var1, var2, var10);
                  if (var2.bD == null || var2.bD.equals("")) {
                     kxi var16 = this.v(var15.aAM());
                     if (var16 != null) {
                        var16.f(var15);
                     }
                  }
               }
            }
         }
      }
   }

   public String cQ() {
      int var1 = 1;

      while (this.ho.containsKey("custom" + var1)) {
         var1++;
      }

      return "Custom" + var1;
   }

   public void u(String var1) {
      this.hq.add(var1.toLowerCase());
   }

   public ecy a(String var1, String var2, String var3, String var4, boolean var5, boolean var6) {
      var2 = dfWin(var2);
      ecy var7 = (ecy)this.hn.get(var1.toLowerCase().replaceAll(" ", "_"));
      if (var7 != null) {
         return var7;
      }

      var7 = new ecy(this, var1.toLowerCase(), var2, var3, var4, var5, var6);
      this.hn.put(var7.ffw, var7);
      return var7;
   }

   public kxi v(String var1) {
      var1 = dfWin(var1);
      kxi var2 = (kxi)this.ho.get(var1.toLowerCase());
      if (var2 != null) {
         return var2;
      }

      var2 = new kxi(this, var1);
      this.ho.put(var1.toLowerCase(), var2);
      return var2;
   }

   void a(ecy var1) {
      this.hp.add(var1);
   }

   void b(ecy var1) {
      this.ht.remove(var1.ffw);
      this.ht.add(var1.ffw);
   }

   void c(ecy var1) {
      this.ht.remove(var1.ffw);
   }

   private void a(ecy var1, kxi var2, int var3) {
      if (var1.aAM() != null && var1.aAM().equalsIgnoreCase(var2.ffw)) {
         var2.a(var1, var3);
      } else {
         if (var1.aAO()) {
            var1.aAN();
         }

         var1.r(var2.ffw, var3);
      }
   }

   public void b(ecy var1, kxi var2, int var3) {
      jex var4 = new jex(this, null);
      var4.del = var1;
      var4.fcd = var2;
      var4.dG = var3;
      this.hs.add(var4);
   }

   public void w(String var1) {
      this.hr.remove(var1);
      this.hr.add(var1);
   }

   // $VF: Unable to simplify switch on enum
   // Please report this to the Vineflower issue tracker, at https://github.com/Vineflower/vineflower/issues with a copy of the class file (if you have the rights to distribute it!)
   private void a(hni var1) {
      switch (var1.irb) {
         case CHAT_CONFIGURE_GLOBAL:
            this.cR();
            break;
         case CHAT_CONFIGURE_TAB:
            this.x(var1.bmb);
            break;
         case CHAT_CONFIGURE_WINDOW:
            this.y(var1.bmb);
            break;
         case CHAT_RENAME_WINDOW:
            this.a(var1.bmb, (String)var1.irc[0]);
      }
   }

   private void x(String var1) {
      if (var1 != null) {
         ecy var2 = (ecy)this.hn.get(var1.toLowerCase().replaceAll(" ", "_"));
         if (var2 != null) {
            var2.aAR();
         }
      }
   }

   private void y(String var1) {
      String var2 = null;
      if (var1 != null) {
         ecy var3 = (ecy)this.hn.get(var1.toLowerCase().replaceAll(" ", "_"));
         if (var3 != null) {
            var2 = var3.aAM();
         }
      }

      if (var2 != null) {
         kxi var4 = (kxi)this.ho.get(dfWin(var2).toLowerCase());
         if (var4 != null) {
            var4.aAR();
         }
      }
   }

   public void cR() {
      if (this.hl == null) {
         this.hl = new ehh(this);
      }

      this.hl.hA(true);
   }

   private void a(String var1, String var2) {
      String var3 = null;
      if (var1 != null) {
         ecy var4 = (ecy)this.hn.get(var1.toLowerCase().replaceAll(" ", "_"));
         if (var4 != null) {
            var3 = var4.aAM();
         }
      }

      if (var3 != null) {
         kxi var5 = (kxi)this.ho.get(dfWin(var3).toLowerCase());
         if (var5 != null) {
            var5.re(var2);
         }
      }
   }

   // $VF: Unable to simplify switch on enum
   // Please report this to the Vineflower issue tracker, at https://github.com/Vineflower/vineflower/issues with a copy of the class file (if you have the rights to distribute it!)
   public void a(SFChatUIConfig$ChatOption var1) {
      switch (var1) {
         case GlobalSmallScrollerLocation:
            this.hj.a(this.hv, this.hj.bzt());
            break;
         case GlobalMediumScrollerLocation:
            this.hj.a(this.hw, this.hj.bzu());
            break;
         case GlobalLargeScrollerLocation:
            this.hj.a(this.hx, this.hj.bzv());
            break;
         case GlobalTimestamps:
         case GlobalSecondsInTimestamps:
            this.cS();
      }
   }

   public void a(String var1, SFChatUIConfig$ChatOption var2) {
   }

   public void b(String var1, SFChatUIConfig$ChatOption var2) {
   }

   private void cS() {
   }

   public void cT() {
      String var1 = "chat";
      if (!this.hr.isEmpty()) {
         var1 = (String)this.hr.get(this.hr.size() - 1);
      }

      this.v(var1).setVisible(true);
      this.v(var1).D(true);
   }

   public void cU() {
      LinkedList var1 = kvs.cgD();
      var1.addAll(this.hn.keySet());
      kxi var2 = this.v("chat");

      for (Object var4_o : var1) {

         String var4 = (String)var4_o;
         ecy var5 = (ecy)this.hn.get(var4);
         if (!var5.aAO()) {
            if (var5.aAM() == null) {
               var5.r("chat", var2.getViewCount());
            } else {
               var5.gG(false);
            }
         }
      }
   }

   public void cV() {
      for (Object var2_o : this.ho.values()) {
         kxi var2 = (kxi)var2_o;
         if (var2.getViewCount() > 0) {
            var2.setVisible(true);
         }
      }
   }

   public void cW() {
      int var1 = 0;
      int var2 = 0;

      for (Object var4_o : this.ho.values()) {

         kxi var4 = (kxi)var4_o;
         if (var4.getViewCount() > 0 && this.hj.nb(var4.ffw)) {
            var1++;
            if (var4.aGQ()) {
               var2++;
            }
         }
      }

      boolean var6 = var2 < var1;

      for (Object var5_o : this.ho.values()) {

         kxi var5 = (kxi)var5_o;
         if (var5.getViewCount() > 0 && this.hj.nb(var5.ffw)) {
            var5.setVisible(var6);
         }
      }
   }

   public boolean b(SFPersistence var1) {
      this.hj.l(var1.newScope("Config"));
      this.dfFpsOn = var1.persist("DfFpsOn", false);
      int var2 = var1.persist("WindowCount", 0);

      for (int var3 = 0; var3 < var2; var3++) {
         try {
            kxi var4 = new kxi(this, var1.newScope("Window" + var3));
            if (var4.ffw.equals("system")) {
               dkh.c(3, "DfUiChat", "saved layout: the System window is now a tab of the Chat window");
            } else if (!this.ho.containsKey(var4.ffw)) {
               this.ho.put(var4.ffw, var4);
            }
         } catch (Exception var6) {   // iyg (invalid persistence) - checked, not declared in the jar
         }
      }

      var2 = var1.persist("ViewCount", 0);

      for (int var10 = 0; var10 < var2; var10++) {
         try {
            ecy var12 = new ecy(this, var1.newScope("View" + var10));
            if ((!var12.getDisplayName().startsWith("Chaos") || SFChatConstants.RestrictRedsChatAccess) && !this.hn.containsKey(var12.ffw)) {
               this.hn.put(var12.ffw, var12);
            }
         } catch (Exception var7) {   // iyg
         }
      }

      SFPersistence var11 = var1.newScope("History");
      var2 = var11.persist("EntryCount", 0);

      for (int var13 = 0; var13 < var2; var13++) {
         avz var5 = avz.d(var11.newScope("Entry" + var13));
         this.a(var5);
      }

      return true;
   }

   public boolean c(SFPersistence var1) {
      this.hj.e(var1.newScope("Config"));
      var1.persist("DfFpsOn", this.dfFpsOn);
      int var2 = 0;

      for (Object var4_o : this.ho.values()) {

         kxi var4 = (kxi)var4_o;
         var4.e(var1.newScope("Window" + var2));
         var2++;
      }

      var1.persist("WindowCount", var2);
      var2 = 0;

      for (Object var10_o : this.hn.values()) {

         ecy var10 = (ecy)var10_o;
         var10.e(var1.newScope("View" + var2));
         var2++;
      }

      var1.persist("ViewCount", var2);
      var2 = 0;
      SFPersistence var9 = var1.newScope("History");

      for (Object var5_o : this.hu) {

         avz var5 = (avz)var5_o;
         var5.e(var9.newScope("Entry" + var2));
         var2++;
      }

      var9.persist("EntryCount", var2);
      return true;
   }

   public boolean persistentPersist(SFPersistence var1) {
      if (var1.isReading() && !var1.isWriting()) {
         return this.b(var1);
      }

      if (var1.isWriting() && !var1.isReading()) {
         return this.c(var1);
      }

      assert false : "wtf?";
      return false;
   }

   public void cX() {
      kxi var1 = (kxi)this.ho.get("chat");                         // FPS / Ping in the chat window's title
      if (var1 == null) {
         var1 = (kxi)this.ho.get("system");
      }
      if (var1 != null) {
         var1.cX();
      }
   }

   private void cY() {
      if (this.hk) {
         this.hk = false;
         this.cP();
         this.aK.bAF.c(this.hv);
         this.aK.bAF.c(this.hw);
         this.aK.bAF.c(this.hx);

         for (Object var2_o : this.hn.values()) {

            ecy var2 = (ecy)var2_o;
            var2.aAK();
         }

         for (Object var14_o : this.ho.values()) {

            kxi var14 = (kxi)var14_o;
            var14.aAK();
         }

         ecy var9 = this.a("System", "System", "say", "System", false, false);
         if (!var9.aAO()) {
            var9.gG(false);
         }

         kxi var15 = this.v("System");                               // = the chat window (dfWin)
         if (!this.dfFpsOn) {
            this.dfFpsOn = true;
            try {
               this.aK.bAJ.sy().pi(true);                            // Display FPS on, once; Options can switch it off
            } catch (Throwable var30) {
               dkh.c(4, "DfUiChat", "FPS option: " + var30);
            }
         }
         var15.setVisible(true);
         var15.D(false);
         LinkedList var3 = kvs.cgD();
         var3.addAll(this.hu);
         this.hu.clear();

         for (Object var5_o : var3) {

            avz var5 = (avz)var5_o;
            this.a(true, var5);
         }

         avz var22 = new avz(
            System.currentTimeMillis(), "Welcome to Dark^N^fall", "Darkfall Server", null, SFChatConstants$ChatMessageTarget.CHATTARGET_AREA, null, 0, null
         );
         this.a(false, var22);
         if (!this.hp.isEmpty()) {
            Set var24 = kvs.cgA();
            var24.addAll(this.hp);
            this.hp.clear();

            for (Object var7_o : var24) {

               ecy var7 = (ecy)var7_o;
               var7.ffB = false;
               var7.cY();
               var7.ffB = true;
            }
         }
      }

      if (!this.hp.isEmpty()) {
         Set var10 = kvs.cgA();
         var10.addAll(this.hp);
         this.hp.clear();

         for (Object var20_o : var10) {

            ecy var20 = (ecy)var20_o;
            var20.cY();
         }
      }

      if (!this.hq.isEmpty()) {
         for (Object var17_o : this.hq) {
            String var17 = (String)var17_o;
            kxi var21 = (kxi)this.ho.get(var17);
            if (var21 != null) {
               assert var21.getViewCount() == 0;
               boolean var23 = false;

               for (Object var26_o : this.hn.values()) {

                  ecy var26 = (ecy)var26_o;
                  if (var26.aAM() != null && var26.aAM().equalsIgnoreCase(var17)) {
                     var23 = true;
                     break;
                  }
               }

               var21.setVisible(false);
               if (!var23) {
                  this.ho.remove(var17);
                  this.hr.remove(var17);
               }
            }
         }

         this.hq.clear();
      }

      if (!this.hs.isEmpty()) {
         for (Object var18_o : this.hs) {
            jex var18 = (jex)var18_o;
            this.a(var18.del, var18.fcd, var18.dG);
         }

         this.hs.clear();
      }

      if (this.ht.size() > this.hj.bzz()) {
         String var13 = (String)this.ht.get(0);
         this.ht.remove(0);
         ecy var19 = (ecy)this.hn.get(var13);
         if (var19 != null) {
            this.hn.remove(var13);
         }

         this.hj.mY(var13);
      }
   }

   public static SFColorRGBA a(String var0, SFColorRGBA var1) {
      for (Object var3_o : hsj.ixV) {
         ejn var3 = (ejn)var3_o;
         if (var3.DisplayName.equalsIgnoreCase(var0)) {
            return var3.Color;
         }
      }

      SFColorRGBA var4 = dai.gl(var0);
      return var4 != null ? var4 : var1;
   }

   public egc cZ() {
      fkr var1 = this.aK.byJ;
      SFSize var2 = this.aK.byg.khf;
      SFPoint var3 = this.aK.e(this.aK.byg.khe, var2);
      egc var4 = new egc(
         this.aK, (String)null, var3, var2, var1, new et(this.aK.byg.khg, this.aK.byg.khh), new kfn(eab.eSo), new coz(this.hl.dem), new pi(true), new kwl(true)
      );
      kzw var5 = new kzw(this.aK, (String)null, SFPoint.ZERO, var4.bWC(), this.aK.kEA, true, true, true, true, this.hl.dem, eab.eVL.h());
      gqc var6 = new gqc(this, var5, SFPoint.ZERO, 464);
      var4.y(var5);
      var5.a((aiw)new DfSaveOnApply(var6));   // save on apply
      var5.a((hfa)var6);
      return var4;
   }

   private final void z(String var1) {
      int var2 = lut.Q(var1);
      if (var2 <= 0) {
         assert false;
      } else {
         gmp var3 = (gmp)this.hm.getMessageDelegator().a(13057, this.hm.getGUID(), bvd.cZb);
         var3.SpecialEffectType = var2;
         var3.SourceObjectGUID = null;
         var3.TargetObjectGUID = null;
         var3.TargetPosition = SFVector3.ZERO;
         this.hm.getMessageDelegator().w(var3);
      }
   }

   @Override
   public boolean a(SFAIResponseBase var1) {
      return false;
   }

   @Override
   public boolean b(SFMessageBase var1) {
      return false;
   }

   @Override
   public boolean a(SFMiddlewareMessage var1) {
      return false;
   }

   @Override
   public boolean a(SFRenderResponseBase var1) {
      return false;
   }

   @Override
   public boolean a(SFResourceResponseBase var1) {
      return false;
   }

   @Override
   public boolean a(SFResponseBase var1) {
      return false;
   }

   // $VF: synthetic method
   static void a(em var0, hni var1) {
      var0.a(var1);
   }

   // $VF: synthetic method
   static void a(em var0) {
      var0.cY();
   }
}
