import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import spenefett.gamelogic.framework.object.chat.SFChatConstants$ChatNotificationType;
import spenefett.gamelogic.message.SFMessageBase;
import spenefett.gamelogic.message.city.SFCityBuildingOperationType;
import spenefett.input.gamelogic.SFCameraManager$CameraControllerTypes;
import spenefett.util.SFGUID;
import spenefett.util.SFGameTime;
import spenefett.util.SFVector3;

// override_ui (City Builder overhaul, 2026-10-22, Source/notes/ui_overhaul.md 5h): the jar's SFPlayerCityManagement
// (decompiled, java_1048debug_vf2/gri.java) plus, for the new City Builder window (DfUiCityBuilder):
//  * read access to the holding (dfList / dfCenter / dfManaging / dfCity - the city name of the last structure list);
//  * the result of the last build / upgrade request (dfResultSeq counts the server's 18695 replies; dfLastResult is the
//    reply's code 0..13, dfLastElement the element id it was for, dfLastWait the seconds of a "too soon" refusal);
//  * camera distance: goToStructure / the session start put the camera dfCamFactor times as high above the structure
//    as the jar did (1 = the jar's ~31 m; the window's Near / Medium / Far set 1 / 2 / 3.2). Still straight down.
// Every message sent stays the jar's (same ids, fields and order).
public class gri extends esw implements lct {
   public static float dfCamFactor = 2.0F;
   public static String dfCity = "";
   public static int dfResultSeq = 0;
   public static int dfLastResult = -1;
   public static int dfLastElement = -1;
   public static float dfLastWait = 0.0F;
   /** the city's built elements (18705 kdh.kkI: one kbx per built element - type, level, category), newest answer */
   public static kbx[] dfBuilt = null;
   public static int dfBuiltSeq = 0;
   public static long dfBuiltAskedAt = 0L;
   public static long dfBuiltAnsweredAt = 0L;
   private boolean hBP = false;
   public static SFGUID hBQ = null;
   public static gri hBR = null;
   private log[] hBS = null;
   private log hBT = null;
   private Set hBU = kvs.cgA();
   private Map hBV = kvs.cgz();
   private boolean hBW = false;
   private cet hBX = null;
   private SFGUID OB = null;
   private int hBY = -1;
   // $VF: synthetic field
   static final boolean s = !gri.class.desiredAssertionStatus();

   public gri() {
      hBR = this;
   }

   @Override
   public void initialize() {
      super.initialize();
   }

   @Override
   public void doTick(SFGameTime var1) {
      if (this.hBP) {
         if (this.hBY > 0 && this.hBY == this.MessageDelegator.yx().TickCount) {
            if (this.hBT == null) {
               return;
            }

            this.a(this.hBT.Position, this.hBT.Rotation, this.hBT.ResourceType);
            this.hBY = -1;
         }
      }
   }

   public void id(SFGUID var1) {
      assert var1 != null;
      this.OB = var1;
      if (this.hBP) {
         this.biJ();
      }
   }

   private void biJ() {
      if (this.OB == null) {
         dkh.c(5, "SFPlayerCityManagement", "registerCreatureListener() Can not register creature listener, since PlayerObjectGUID == null");
      } else {
         qf var1 = (qf)this.MessageDelegator.a(23558, this.GUID, this.OB);
         dkh.c(0, "SFPlayerCityManagement", "setupListener() Registering listener with " + var1.alC());
         this.MessageDelegator.w(var1);
      }
   }

   @Override
   public void receiveMessage(SFMessageBase var1) {
      switch (var1.caC()) {
         case 18694:
            this.b((dty)var1);
            break;
         case 18695:
            this.b((dkf)var1);
            break;
         case 22019:
            this.a((bqr)var1);
            break;
         case 22020:
            this.a((dsg)var1);
            break;
         case 22022:
            this.a((cet)var1);
            break;
         case 23557:
            this.a((asz)var1);
            break;
         case 18705:                                                  // City Builder: the built elements
            dfBuilt = ((kdh)var1).kkI;
            dfBuiltSeq++;
            dfBuiltAnsweredAt = System.currentTimeMillis();
            dkh.c(3, "DfUiCityBuilder", "built elements: " + (dfBuilt == null ? 0 : dfBuilt.length));
            break;
         default:
            super.receiveMessage(var1);
      }
   }

   private void a(asz var1) {
      assert this.OB != null;
      if (!this.hBP) {
         dkh.c(5, "SFPlayerCityManagement", "handleCreatureListenerNotifyMessage() We are not managing the city");
      } else {
         lhu var2 = (lhu)this.MessageDelegator.a(22018, this.getGUID(), bvd.cXH);
         this.biM();
         this.MessageDelegator.w(var2);
         this.biK();
      }
   }

   private void biK() {
      if (this.OB != null) {
         hcd var1 = (hcd)this.MessageDelegator.a(23559, this.GUID, this.OB);
         dkh.c(0, "SFPlayerCityManagement", "handleCreatureListenerNotifyMessage() Unregistering listener");
         this.MessageDelegator.w(var1);
      }
   }

   /** the structures the server offers (built or buildable), null when no holding is being managed */
   public static log[] dfList() {
      gri g = hBR;
      return g != null && g.hBP ? g.hBS : null;
   }

   /** the holding's centre entry (the clan stone), null when not managing */
   public static log dfCenter() {
      gri g = hBR;
      return g != null && g.hBP ? g.hBT : null;
   }

   public static boolean dfManaging() {
      return hBR != null && hBR.hBP;
   }

   /**
    * Ask the city which elements are built (18704 kao -> 18705 kdh): the 18694 / 18695 lists (kfi.bYO) leave out every
    * element that is built AND at its highest level, so the City Builder counts from this answer.
    */
   public static void dfRequestBuilt() {
      gri g = hBR;
      if (g == null || !g.hBP || hBQ == null) return;
      try {
         kao var1 = (kao)g.MessageDelegator.a(18704, g.getGUID(), hBQ);
         var1.bu = 0x4446;                                          // our tag, echoed back
         g.MessageDelegator.w(var1);
         dfBuiltAskedAt = System.currentTimeMillis();
      } catch (Throwable var2) {
         dkh.c(4, "DfUiCityBuilder", "built-structures query: " + var2);
      }
   }

   private void b(dty var1) {
      hBQ = var1.cC();
      dfCity = var1.pe() == null ? "" : var1.pe();
      this.c(var1);
      if (this.hBP) {
         dkh.c(5, "SFPlayerCityManagement", "handleCityStructureListResponseMessage() Already managing a city!");
      } else if (var1.aqt() == null) {
         dkh.c(0, "SFPlayerCityManagement", "handleCityStructureListResponseMessage() Structure is null");
      } else if (var1.aqt().length <= 0) {
         dkh.c(0, "SFPlayerCityManagement", "handleCityStructureListResponseMessage() Length is 0");
      } else {
         this.hBP = true;
         this.hBT = var1.etr;
         this.hBS = var1.etq;
         this.hBY = -2;
         ldd var2 = (ldd)this.MessageDelegator.a(2052, this.getGUID(), bvd.cWX);
         var2.csm = SFCameraManager$CameraControllerTypes.SIMPLE_ANIMATED;
         var2.ConfigType = 1;
         var2.kVo = false;
         this.MessageDelegator.w(var2);
         this.hBY = this.MessageDelegator.yx().TickCount + 2;
         eja var4 = (eja)this.MessageDelegator.a(22017, this.getGUID(), bvd.cXH);
         int[] var3 = this.biL();
         var4.foh = var3;
         this.MessageDelegator.w(var4);
         this.biJ();
         dfBuilt = null;
         dfRequestBuilt();
      }
   }

   private int[] biL() {
      if (this.hBT != null && this.hBS != null) {
         String var1 = "r_Clan City Category_";
         int var2 = hsj.bvJ().getType("r_Clan City Category_unknown");
         assert var2 > 0;
         this.hBU.clear();
         this.hBV.clear();

         for (log var6 : this.hBS) {
            int var7 = var6.aF;
            if (var7 == 0) {
               var7 = 2;
            }

            String var8 = "r_Clan City Category_" + var7;
            int var9 = hsj.bvJ().getType(var8);
            if (var9 <= 0) {
               var9 = var2;
            }

            this.hBU.add(var9);
            this.hBV.put(var9, var6.aF);
         }

         int[] var10 = new int[this.hBU.size()];
         int var11 = 0;

         for (Object var13 : this.hBU) {
            var10[var11] = (Integer)var13;
            var11++;
         }

         return var10;
      } else {
         dkh.c(5, "SFPlayerCityManagement", "handleCityStructureListModifyResponseMessage() NULL!");
         return null;
      }
   }

   private void b(dkf var1) {
      dfLastResult = var1.getResult();
      dfLastElement = this.hBX != null ? this.hBX.dBx : -1;
      dfLastWait = var1.aqs();
      dfResultSeq++;
      dkh.c(3, "DfUiCityBuilder", "server reply 18695: result " + dfLastResult + " for element " + dfLastElement
         + (dfLastResult == 4 ? " (wait " + dfLastWait + " s)" : ""));
      this.c(var1);
      if (!this.hBP) {
         dkh.c(5, "SFPlayerCityManagement", "handleCityStructureListModifyResponseMessage() Not managing the city anymore");
      } else {
         boolean var2 = false;
         if (var1.getResult() == 0) {
            var2 = true;
         }

         dkh.c(0, "SFPlayerCityManagement", "handleCityStructureListModifyResponseMessage() Received CityStructureModifyResponse!");
         if (var2) {
            dfRequestBuilt();                                      // City Builder: levels changed
            this.hBT = var1.etr;
            this.hBS = var1.etq;
            assert this.hBT != null;
            assert this.hBS != null;
            int[] var3 = this.biL();
         }

         if (this.hBW && this.hBX != null) {
            if (!this.hBV.containsKey(this.hBX.dBy)) {
               this.ie(this.hBX.cC());
            } else {
               this.y(this.hBX.cC(), this.hBX.dBy);
               this.ie(this.hBX.cC());
            }

            this.hBW = false;
         }
      }
   }

   private void c(dkf var1) {
      switch (var1.getResult()) {
         case 1:
            this.e(SFChatConstants$ChatNotificationType.NOTIFICATION_CITY_BUILDING_NOT_ENOUGH_CLAN_VAULT_RESOURCES);
            break;
         case 2:
            this.e(SFChatConstants$ChatNotificationType.NOTIFICATION_CITY_BUILDING_RANK_NOT_SUFFICIENT);
            break;
         case 3:
            this.e(SFChatConstants$ChatNotificationType.NOTIFICATION_CITY_BUILDING_STRCUTURE_ALREADY_AT_TARGET_LEVEL);
            break;
         case 4:
            this.e(SFChatConstants$ChatNotificationType.NOTIFICATION_CITY_BUILDING_STRUCTURE_TIME_ERROR);
            break;
         case 5:
            this.e(SFChatConstants$ChatNotificationType.NOTIFICATION_CITY_BUILDING_TARGET_LEVEL_WRONG);
            break;
         case 6:
            this.e(SFChatConstants$ChatNotificationType.NOTIFICATION_CITY_BUILDING_STRUCTURE_BEING_UPGRADED);
            break;
         case 7:
            this.e(SFChatConstants$ChatNotificationType.NOTIFICATION_CITY_BUILDING_UNKNOWN_STRUCTURE);
            break;
         case 8:
            this.e(SFChatConstants$ChatNotificationType.NOTIFICATION_CITY_BUILDING_CLAN_UNKNOWN);
            break;
         case 9:
            this.e(SFChatConstants$ChatNotificationType.NOTIFICATION_CITY_BUILDING_ASSUMED_STRUCTURE_STATE_NOT_CORRECT);
            break;
         case 10:
            this.e(SFChatConstants$ChatNotificationType.NOTIFICATION_CITY_BUILDING_NOT_ENOUGH_RESOURCES_IN_BACKPACK);
            break;
         case 11:
            this.e(SFChatConstants$ChatNotificationType.NOTIFICATION_CITY_BUILDING_CAN_NOT_UPGRADE_STRUCTURE_IS_DISABLED);
            break;
         case 12:
            this.e(SFChatConstants$ChatNotificationType.NOTIFICATION_CITY_BUILDING_UNKNOWN_ERROR);
            break;
         case 13:
            this.e(SFChatConstants$ChatNotificationType.NOTIFICATION_CLAN_CITY_CITY_VULNERABLE_CAN_NOT_BUILD);
      }
   }

   private final void e(SFChatConstants$ChatNotificationType var1) {
      SFGUID var2 = bvd.cXO;
      heu var3 = (heu)this.MessageDelegator.a(2305, this.GUID, var2);
      var3.a(var1);
      var3.aKO = null;
      this.MessageDelegator.w(var3);
   }

   private final void d(SFChatConstants$ChatNotificationType var1, hbe... var2) {
      SFGUID var3 = bvd.cXO;
      heu var4 = (heu)this.MessageDelegator.a(2305, this.GUID, var3);
      var4.a(var1);
      var4.aKO = var2;
      this.MessageDelegator.w(var4);
   }

   private void ie(SFGUID var1) {
      jfn var2 = (jfn)this.MessageDelegator.a(22023, this.getGUID(), var1);
      int[] var3 = this.biL();
      var2.foh = var3;
      this.MessageDelegator.w(var2);
   }

   private void y(SFGUID var1, int var2) {
      int var3 = (Integer)this.hBV.get(var2);
      ArrayList var4 = kvs.cgy();
      ArrayList var5 = kvs.cgy();
      ArrayList var6 = kvs.cgy();
      ArrayList var7 = kvs.cgy();
      this.a(var3, var4, var5, var6, var7);
      diw var8 = (diw)this.MessageDelegator.a(22024, this.getGUID(), var1);
      var8.dBy = var2;
      var8.esy = var7;
      var8.esw = var5;
      var8.esx = var6;
      var8.esv = var4;
      this.MessageDelegator.w(var8);
   }

   private void a(dsg var1) {
      if (!this.hBP) {
         dkh.c(5, "SFPlayerCityManagement", "handleCityBuildingSessionCategoryRequestMessage() NOT managing a city!");
      } else if (!this.hBV.containsKey(var1.eCC)) {
         this.ie(var1.cC());
      } else {
         assert this.hBV.containsKey(var1.eCC);
         assert this.hBS != null;
         int var2 = (Integer)this.hBV.get(var1.eCC);
         ArrayList var3 = kvs.cgy();
         ArrayList var4 = kvs.cgy();
         ArrayList var5 = kvs.cgy();
         ArrayList var6 = kvs.cgy();
         this.a(var2, var3, var4, var5, var6);
         khh var7 = (khh)this.MessageDelegator.a(22021, this.getGUID(), var1.cC());
         var7.esy = var6;
         var7.esw = var4;
         var7.esx = var5;
         var7.esv = var3;
         var7.dBy = var1.eCC;
         this.MessageDelegator.w(var7);
      }
   }

   private void a(int var1, List var2, List var3, List var4, List var5) {
      boolean var6 = false;

      for (log var10 : this.hBS) {
         if (var10.aF == var1) {
            var6 = true;
            break;
         }
      }

      assert var6 : "Could not find catgegory: " + var1;

      for (log var16 : this.hBS) {
         if (var16.aF == var1) {
            EnumSet var11 = EnumSet.noneOf(SFCityBuildingOperationType.class);
            var11.add(SFCityBuildingOperationType.View);
            if (var16.dvo == 1) {
               boolean var12 = false;
            }

            if (var16.dvo < 0) {
               var11.add(SFCityBuildingOperationType.Build);
            } else if (var16.dvo == var16.dvl) {
               var11.add(SFCityBuildingOperationType.Downgrade);
            } else {
               var11.add(SFCityBuildingOperationType.Upgrade);
               if (var16.dvo > 0) {
                  var11.add(SFCityBuildingOperationType.Downgrade);
               } else {
                  var11.add(SFCityBuildingOperationType.Destroy);
               }
            }

            var2.add(var16.ResourceType);
            var3.add(var16.dvo + 1);
            var5.add(var16.kIe);
            var4.add(Collections.unmodifiableSet(var11));
         }
      }
   }

   private void a(cet var1) {
      if (!this.hBP) {
         dkh.c(5, "SFPlayerCityManagement", "handleCityBuildingSessionObjectActivatedRequestMessage() Not managing city");
      } else if (this.hBS == null) {
         dkh.c(5, "SFPlayerCityManagement", "handleCityBuildingSessionObjectActivatedRequestMessage() CurrentStructureInfo == null");
      } else {
         log var2 = null;

         for (log var6 : this.hBS) {
            if (var6.kIe == var1.dBx) {
               var2 = var6;
               break;
            }
         }

         if (var2 == null) {
            dkh.c(5, "SFPlayerCityManagement", "handleCityBuildingSessionObjectActivatedRequestMessage() Could not find Element: " + var1.dBx);
            this.ie(var1.cC());
         } else {
            assert this.hBV.containsKey(var1.dBy);
            assert this.hBS != null;
            int var7 = (Integer)this.hBV.get(var1.dBy);
            if (var1.dBz == SFCityBuildingOperationType.View) {
               this.xd(var1.dBx);
               this.y(var1.cC(), var1.dBy);
            } else {
               boolean var8 = true;
               epg var9 = (epg)this.MessageDelegator.a(18714, this.getGUID(), bvd.my);
               var9.pR(var2.kIe);
               var9.r(hBQ);
               switch (var1.dBz) {
                  case Build:
                     if (var2.dvo >= 0) {
                        dkh.c(
                           5,
                           "SFPlayerCityManagement",
                           "handleCityBuildingSessionObjectActivatedRequestMessage() Trying to BUILD a structure that's already built"
                        );
                        var8 = false;
                     } else {
                        var9.pS(0);
                        var9.iY(4);
                     }
                     break;
                  case Upgrade:
                     if (var2.dvo >= 0 && var2.dvo != var2.dvl) {
                        var9.pS(var2.dvo + 1);
                        var9.iY(1);
                        break;
                     }

                     dkh.c(
                        5,
                        "SFPlayerCityManagement",
                        "handleCityBuildingSessionObjectActivatedRequestMessage() Trying to UPGRADE a structure that can't be upgraded"
                     );
                     var8 = false;
                     break;
                  case Downgrade:
                     if (var2.dvo <= 0) {
                        dkh.c(
                           5,
                           "SFPlayerCityManagement",
                           "handleCityBuildingSessionObjectActivatedRequestMessage() Trying to DOWNGRADE a structure that can't be downgraded"
                        );
                        var8 = false;
                     } else {
                        var9.pS(var2.dvo - 1);
                        var9.iY(2);
                     }
                     break;
                  case Destroy:
                     if (var2.dvo != 0) {
                        dkh.c(
                           5,
                           "SFPlayerCityManagement",
                           "handleCityBuildingSessionObjectActivatedRequestMessage() Trying to DESTROY a structure that can't be destroyed"
                        );
                        var8 = false;
                     } else {
                        var9.pS(-1);
                        var9.iY(3);
                     }
                     break;
                  default:
                     assert false : "Unknown operation";
               }

               if (var8) {
                  this.hBW = true;
                  this.MessageDelegator.w(var9);
                  this.hBX = var1;
               } else if (!this.hBV.containsKey(var1.dBy)) {
                  this.ie(var1.cC());
               } else {
                  this.y(var1.cC(), var1.dBy);
               }
            }
         }
      }
   }

   private void a(bqr var1) {
      lhu var2 = (lhu)this.MessageDelegator.a(22018, this.getGUID(), var1.cC());
      this.MessageDelegator.w(var2);
      if (!this.hBP) {
         dkh.c(5, "SFPlayerCityManagement", "handleCityBuildingSessionCategoryRequestMessage() NOT managing a city!");
      } else {
         this.biK();
         this.biM();
      }
   }

   private void c(dty var1) {
      dkh.c(0, "SFPlayerCityManagement", "debugPrintStructureList() CityName:  " + var1.pe());
      if (var1.aqt() == null) {
         dkh.c(0, "SFPlayerCityManagement", "debugPrintStructureList() NO AVAILABLE BUILDS!");
      } else {
         dkh.c(0, "SFPlayerCityManagement", "debugPrintStructureList() START PRINT");

         for (int var2 = 0; var2 < var1.aqt().length; var2++) {
            log var3 = var1.aqt()[var2];
            String var4 = "Category: "
               + var3.aF
               + " ElementID: "
               + var3.kIe
               + " ResourceType: "
               + hsj.bvJ().getName(var3.ResourceType)
               + " CurrentLevel: "
               + var3.dvo
               + " MaxLevel: "
               + var3.dvl
               + " Pos:"
               + var3.Position
               + " Rot: "
               + var3.Rotation.bPb();
            dkh.c(0, "SFPlayerCityManagement", var4);
         }
      }
   }

   public void biM() {
      this.hBP = false;
      ldd var1 = (ldd)this.MessageDelegator.a(2052, this.getGUID(), bvd.cWX);
      var1.ConfigType = 2;
      var1.kVo = true;
      var1.kVp = SFCameraManager$CameraControllerTypes.SIMPLE_ANIMATED;
      this.MessageDelegator.w(var1);
      this.hBS = null;
      this.hBT = null;
   }

   public void xd(int var1) {
      if (!this.hBP) {
         dkh.c(0, "SFPlayerCityManagement", "goToStructure() NOT Managing a city");
      } else {
         assert this.hBS != null;
         if (var1 < 0) {
            this.a(this.hBT.Position, this.hBT.Rotation, this.hBT.ResourceType);
         } else {
            for (int var2 = 0; var2 < this.hBS.length; var2++) {
               log var3 = this.hBS[var2];
               if (var3.kIe == var1) {
                  this.a(var3.Position, var3.Rotation, var3.ResourceType);
                  return;
               }
            }

            dkh.c(5, "SFPlayerCityManagement", "goToStructure() Could not find the ID: " + var1);
         }
      }
   }

   private void a(SFVector3 var1, jei var2, int var3) {
      SFVector3 var4 = this.xe(var3);
      float var5 = var4.y;
      var4.add(var1);
      var4.y += var5 * 0.25F;
      var4.y += var5 * 1.25F * (Math.max(0.5F, Math.min(5.0F, dfCamFactor)) - 1.0F);   // City Builder: Near / Medium / Far
      SFVector3 var6 = var2.bPb();
      var6.x = 1.5607964F;
      var6.z = 0.0F;
      ion var7 = (ion)this.MessageDelegator.ef(2058);
      var7.wp = bvd.cWY;
      var7.ba(bvd.cyr);
      var7.i(this.getGUID());
      var7.mP(false);
      var7.ey(false);
      var7.Position = var4;
      var7.Rotation = new jei(var6);
      var7.Acceleration = 20.0F;
      var7.jaK = 0.0F;
      var7.edO = 30.0F;
      var7.jaJ = 30;
      this.MessageDelegator.a(var7);
   }

   private SFVector3 xe(int var1) {
      SFVector3 var2 = new SFVector3(0.0F, 25.0F, 0.0F);
      if (hsj.bvJ().isDescendant(var1, lft.lcA)) {
         return new SFVector3(0.0F, 20.0F, 0.0F);
      } else {
         String var3 = lft.Jv(var1);
         Map var4 = ezk.iG(var3);
         if (var4 == null) {
            dkh.c(5, "SFPlayerCityManagement", "getSpawnPos() Attmap == null for : " + var3);
            return var2;
         } else {
            dqc var5 = (dqc)var4.get("AttachPoint_Structure Spawn Delta");
            if (var5 == null) {
               dkh.c(5, "SFPlayerCityManagement", "getSpawnPos() Attachpoint == null for :" + var3);
               return var2;
            } else {
               SFVector3 var6 = new SFVector3(var5.kD());
               var6.x = var6.z = 0.0F;
               return var6;
            }
         }
      }
   }
}
