/*
 * [strongbox no-expiry 2026-11-01] SERVER-SIDE override of brh (SFDeployablePhysicalObjectManager, GameLogic). Source:
 * Research/Decompiles/java_1048debug_vf_plain/brh.java (Vineflower). One edit, marked "strongbox no-expiry": a strongbox
 * deployable with TTL 0 (xml-files/server/deployableobjects/deployableobjectdefinitions.xml: personal / party / clan / ship
 * strongboxes never expire) no longer gets the timeout warning timer and the name countdown. 1.0 scheduled both for every
 * strongbox, so a box without a TTL sent NOTIFICATION_STRONGBOX_TIMEOUT_WARNING (negative minutes) to its owner every 60 s and
 * renamed itself "<name>[-N]" every minute (seen in the 2026-11-01 smoke test). A box with a TTL behaves as before.
 * Everything else is the original code.
 */
import java.util.Iterator;
import java.util.Map;
import java.util.Map.Entry;
import spenefett.gamelogic.framework.object.chat.SFChatConstants$ChatNotificationType;
import spenefett.gamelogic.framework.object.inventory.SFInventoryConstants$InventoryType;
import spenefett.gamelogic.message.SFMessageBase;
import spenefett.util.SFGUID;
import spenefett.util.SFGameTime;
import spenefett.util.SFVector3;

public class brh extends esw implements cuf, lug {
   private final gun cMY;
   private static final float bob = 200.0F;
   private cir bxz = new cir();
   private cir bxA = new cir();
   private cir bxB = new cir();
   private Map bxD = kvs.cgz();
   private Map cMZ = kvs.cgz();
   private Map cNa = kvs.cgz();
   private Map cNb = kvs.cgz();
   private Map cNc = kvs.cgz();
   private int cNd = 1;
   private int cNe = 1;
   private Map bxE = kvs.cgz();
   private int bxF = 0;
   private Map bxG = kvs.cgz();
   private int bxH = 0;
   private static final boolean bxs = false;
   private static final double bxt = 0.5;
   private static final double bxu = 600.0;
   private static final double bxv = 1800.0;
   private static final double bxw = 120.0;
   private static final double bxx = 300.0;
   private static final boolean cNf = true;
   private static final double bxy = 10.0;
   private double RE = -1.0;

   public brh(gun var1) {
      this.cMY = var1;
   }

   public void doTick(SFGameTime var1) {
      if (!this.bxD.isEmpty()) {
         this.t(var1);
         dkl var2 = (dkl)this.bxz.V(var1.TotalTime);
         if (var2 != null) {
            if (lft.JS(var2.acg.br())) {
               var2.acg.iC().bjl();
               this.b(var2.acg);
            } else {
               this.a(var2);
               this.bxD.remove(var2.acg);
               this.b(var2.acg, true);
               this.cMY.c(var2.acg, true);
            }
         }

         var2 = (dkl)this.bxA.V(var1.TotalTime);
         if (var2 != null) {
            if (!(var2.acg instanceof ieb)) {
               dkh.c(5, "SFDeployablePhysicalObjectManager", "doTick(): Don't know how to report for " + var2.acg);
               assert false;
               return;
            }

            int var3 = (int)(var2.etF - var1.TotalTime);
            int var4 = (var3 + 30) / 60;
            ieb var5 = (ieb)var2.acg;
            fsj var6 = new fsj(Integer.toString(var4));
            hbe var7 = lft.Jo(var5.br());
            fsj var8;
            if (var5.bu() != null && var5.bu().Js() != null) {
               var8 = new fsj(hip.cb(var5.bu().Js()));
            } else {
               var8 = new fsj("Unknown");
            }

            this.cMY.cE().g(SFChatConstants$ChatNotificationType.NOTIFICATION_STRONGBOX_TIMEOUT_WARNING, var7, var8, var6);
            if (var3 <= 300.0) {
               var2.etG += 60.0;
            } else {
               var2.etG += 1800.0;
            }

            this.bxA.a(var2.etG, var2);
         }

         var2 = (dkl)this.bxB.V(var1.TotalTime);
         if (var2 != null) {
            if (!(var2.acg instanceof ieb)) {
               dkh.c(5, "SFDeployablePhysicalObjectManager", "doTick(): Don't know how to update attributes for " + var2.acg);
               assert false;
               return;
            }

            int var11 = (int)(var2.etF - var1.TotalTime);
            int var12 = (var11 + 30) / 60;
            ieb var13 = (ieb)var2.acg;
            var13.kg(var13.bBX() + "[" + var12 + "]");
            var2.etH += 60.0;
            this.bxB.a(var2.etH, var2);
         }
      }
   }

   private void t(SFGameTime var1) {
      if (var1.TotalTime - this.RE >= 10.0) {
         Iterator var2 = this.bxD.entrySet().iterator();

         while (var2.hasNext()) {
            Entry var3 = (Entry)var2.next();
            if (lft.JT(((gcu)var3.getKey()).br())) {
               ieb var4 = (ieb)var3.getKey();
               boolean var5 = var4.bsI().eR().rK().isEmpty();
               if (var5) {
                  this.a((dkl)var3.getValue());
                  var2.remove();
                  this.b((gcu)var3.getKey(), true);
                  this.cMY.c((gcu)var3.getKey(), true);
               }
            }
         }

         this.RE = var1.TotalTime;
      }
   }

   private void a(dkl var1) {
      if (var1.etF > 0.0) {
         this.bxz.b(var1.etF, var1);
         var1.etF = -1.0;
      }

      if (var1.etG > 0.0) {
         this.bxA.b(var1.etG, var1);
         var1.etG = -1.0;
      }

      if (var1.etH > 0.0) {
         this.bxB.b(var1.etH, var1);
         var1.etH = -1.0;
      }
   }

   public void a(iwp var1, SFVector3 var2, jei var3, SFGUID var4) {
      if (hsj.bvJ().isDescendant(var1.br(), lft.laQ) || hsj.bvJ().isDescendant(var1.br(), lft.lgL)) {
         this.c(var1.br(), var2, var3);
      } else if (hsj.bvJ().isDescendant(var1.br(), lft.laV)) {
         this.a(var1.br(), var2, var3, var4, -1);
      } else {
         this.d(var1.br(), var2, var3);
      }
   }

   @Override
   public void receiveMessage(SFMessageBase var1) {
      switch (var1.caC()) {
         case 12812:
            this.a((aem)var1);
            break;
         case 19458:
            this.c((hgk)var1);
            break;
         case 22788:
            this.a((fnn)var1);
            break;
         case 25346:
            this.b((dh)var1);
            break;
         case 25858:
            this.a((avy)var1);
            break;
         default:
            super.receiveMessage(var1);
      }
   }

   private void c(int var1, SFVector3 var2, jei var3) {
      lkj var4 = (lkj)this.MessageDelegator.a(25345, this.getGUID(), bvd.cWP);
      var4.dBa = true;
      var4.Position = var2;
      var4.Rotation = var3;
      var4.ResourceType = var1;
      var4.dBb = null;
      this.MessageDelegator.w(var4);
   }

   private void a(int var1, SFVector3 var2, jei var3, SFGUID var4, int var5) {
      eyy var6 = (eyy)this.MessageDelegator.a(25857, this.getGUID(), bvd.cWR);
      var6.S(var1);
      var6.setPosition(var2);
      var6.setRotation(var3);
      var6.ep(true);
      if (lft.JS(var1)) {
         if (var4 == null) {
            dkh.c(5, "SFDeployablePhysicalObjectManager", "sendLocalStorageObjectCreateRequest(): OwnerGUID == null");
            assert false;
            return;
         }

         var6.j(this.bxF);
         this.bxE.put(this.bxF, var4);
         this.bxF++;
      } else if (lft.JT(var1)) {
         assert var4 == null;
         var6.j(var5);
      }

      this.MessageDelegator.w(var6);
   }

   private void h(SFGUID var1, int var2) {
      bxo var3 = (bxo)this.MessageDelegator.a(25859, this.getGUID(), bvd.cWR);
      var3.jse = true;
      var3.blE = var1;
      var3.apc = false;
      this.MessageDelegator.w(var3);
   }

   private void dE(SFGUID var1) {
      kdc var2 = (kdc)this.MessageDelegator.a(25347, this.getGUID(), bvd.cWP);
      var2.fo = var1;
      var2.apc = false;
      this.MessageDelegator.w(var2);
   }

   private void d(int var1, SFVector3 var2, jei var3) {
      hyl var4 = (hyl)this.MessageDelegator.a(19457, this.getGUID(), bvd.cWB);
      var4.dBa = true;
      var4.Position = var2;
      var4.Rotation = var3;
      var4.ResourceType = var1;
      var4.dBb = null;
      this.MessageDelegator.w(var4);
   }

   private void dF(SFGUID var1) {
      cjx var2 = (cjx)this.MessageDelegator.a(19459, this.getGUID(), bvd.cWB);
      var2.Xd = var1;
      var2.dGZ = false;
      this.MessageDelegator.w(var2);
   }

   private void b(dh var1) {
      if (var1.fp == null) {
         assert false;
      } else {
         iwp var2 = (iwp)hsj.bvX().get(var1.fp.br());
         if (var2 == null) {
            this.dE(var1.fp.getGUID());
            assert false;
         } else {
            this.a(var1.fp, var2);
            var1.fp.a(this);
            var1.fp.d(this);
         }
      }
   }

   private void c(hgk var1) {
      assert var1.hXb != null;
      if (var1.hXb != null) {
         iwp var2 = (iwp)hsj.bvX().get(var1.hXb.br());
         if (var2 == null) {
            this.dF(var1.Xd);
            assert false;
         } else {
            this.a(var1.hXb, var2);
            var1.hXb.c((cuf)this);
            var1.hXb.c((lug)this);
         }
      }
   }

   private void a(avy var1) {
      if (var1.blE == null) {
         dkh.c(5, "SFDeployablePhysicalObjectManager", "handleLocalStorageObjectCreateResponseMessage(): Message.LocalStorageObjectGUID == null");
         assert false;
      } else if (var1.blF == null) {
         dkh.c(5, "handleLocalStorageObjectCreateResponseMessage", "registerObject() Local Storage == null");
         assert false;
      } else if (!(var1.FI() instanceof ieb)) {
         assert false;
      } else {
         ieb var2 = (ieb)var1.FI();
         int var3 = var2.br();
         iwp var4 = (iwp)hsj.bvX().get(var3);
         if (var4 == null) {
            dkh.c(5, "SFDeployablePhysicalObjectManager", "handleLocalStorageObjectCreateResponseMessage(): Info == null for RT " + var3);
            this.h(var1.blE, var3);
            assert false;
         } else {
            this.a(var2, var4);
            var2.jo();
            var2.a(this);
            int var5 = var1.ac();
            if (lft.JS(var3)) {
               SFGUID var6 = (SFGUID)this.bxE.remove(var5);
               if (var6 == null) {
                  dkh.c(5, "SFDeployablePhysicalObjectManager", "handleLocalStorageObjectCreateResponseMessage(): OwnerGUID=null for MT " + var5);
                  assert false;
                  return;
               }

               var2.f(this);
               var2.jS(var6);
               var1.blF.a((dfp)null);
            } else if (lft.JT(var3)) {
               ng[] var10 = (ng[])this.bxG.remove(var5);
               if (var10 == null) {
                  dkh.c(5, "SFDeployablePhysicalObjectManager", "handleLocalStorageObjectCreateResponseMessage(): Items is null for MT " + var5);
                  assert false;
                  return;
               }

               SFInventoryConstants$InventoryType var7 = SFInventoryConstants$InventoryType.getInventoryTypeByResourceType(var2.br());
               if (var7 == null) {
                  dkh.c(5, "SFDeployablePhysicalObjectManager", "handleLocalStorageObjectCreateResponseMessage(): InvType is null for RT " + var2.br());
                  assert false;
                  return;
               }

               le var8 = new le();
               var8.d(var7);
               var8.setGUID(this.MessageDelegator.DT());
               hty var9 = new hty();
               var9.setGUID(this.MessageDelegator.DT());
               var9.setObjectType(115);
               var9.S(lft.lcT);
               var9.eR().setGUID(this.MessageDelegator.DT());
               var9.eR().a(var8);
               var8.b(var10);
               this.MessageDelegator.a(var9);
               var2.b(var9);
            }
         }
      }
   }

   private void a(gcu var1, iwp var2) {
      this.b(var1, var2);
      dkl var3 = new dkl(this, var1);
      if (var2.bKY() > 0.0F) {
         var3.etF = var2.bKY() + this.MessageDelegator.yx().TotalTime;
         this.bxz.a(var3.etF, var3);
      }

      if (lft.JS(var1.br()) && var3.etF > 0.0) {   // [strongbox no-expiry] only a box that expires (TTL > 0) gets the warnings / countdown
         var3.etG = this.MessageDelegator.yx().TotalTime;
         this.bxA.a(var3.etG, var3);
         var3.etH = this.MessageDelegator.yx().TotalTime;
         this.bxB.a(var3.etH, var3);
      } else if (hsj.bvJ().isDescendant(var1.br(), lft.lgL)) {
      }

      this.bxD.put(var1, var3);
   }

   private void b(gcu var1, iwp var2) {
      if (var2.bKZ() > 0) {
         if (var1 == null) {
            assert false;
         } else if (var1.bu() == null) {
            assert false;
         } else if (var1.bu().Js() == null) {
            assert false;
         } else {
            assert !this.cNa.containsKey(this.cNd);
            this.cNa.put(this.cNd, var1);
            cfw var3 = (cfw)this.MessageDelegator.a(22785, this.getGUID(), this.cMY.cE().getGUID());
            var3.Position = var1.bu().getPosition();
            var3.bD = var2.bLa();
            var3.ResourceType = var2.bKZ();
            var3.dCB = false;
            var3.bu = this.cNd++;
            this.cMY.cE().receiveMessage(var3);
         }
      }
   }

   private void a(fnn var1) {
      if (var1.TQ != 3) {
         if (var1.TQ != 2) {
            dkh.c(5, "SFDeployablePhysicalObjectManager", "handleAnnotationResponseMessage() Failed in adding annotation. Responsetype: " + var1.TQ);
            assert false;
         } else {
            gcu var2 = (gcu)this.cNa.remove(var1.ac());
            assert var1.gjr != null;
            assert var1.gjr.length == 1;
            assert var2 != null;
            if (var1.gjr != null && var1.gjr.length == 1) {
               igf var3 = var1.gjr[0];
               if (var2 == null) {
                  this.c(var3);
               } else if (!this.bxD.containsKey(var2)) {
                  this.c(var3);
               } else {
                  this.cMZ.put(var2, var3);
               }
            } else {
               dkh.c(5, "SFDeployablePhysicalObjectManager", "handleAnnotationResponseMessage() Annotations fucked up");
            }
         }
      }
   }

   private void c(igf var1) {
      assert var1 != null;
      if (var1 != null) {
         fky var2 = (fky)this.MessageDelegator.a(22786, this.getGUID(), this.cMY.cE().getGUID());
         var2.ggu = var1.ID;
         this.cMY.cE().receiveMessage(var2);
      }
   }

   @Override
   public void b(gcu var1) {
      dkl var2 = (dkl)this.bxD.remove(var1);
      if (var2 == null) {
         dkh.c(5, "SFDeployablePhysicalObjectManager", "handleDeadObject() Could not find this PO: " + var1);
         assert false;
      } else {
         this.a(var2);
         boolean var3 = true;
         if (var1 instanceof jvb) {
            igf var10 = (igf)this.cMZ.remove(var1);
            if (var10 != null) {
               this.c(var10);
            }

            if (lft.JS(var1.br())) {
               ieb var5 = (ieb)var1;
               hty var6 = var5.bsI();
               if (var6 != null) {
                  gxu var7 = (gxu)var6.eR().rK();
                  if (var7 != null) {
                     ng[] var8 = var7.blw();
                     if (var8 != null && var8.length > 0) {
                        int var9 = lft.JU(var1.br());
                        assert var9 != -1;
                        this.a(var9, var1.bu().getPosition(), var1.bu().getRotation(), null, this.bxH);
                        this.bxG.put(this.bxH, var8);
                        this.bxH++;
                        var3 = false;
                     }
                  }
               }

               this.b(var1, var3);
               dsy var11 = var5.baZ().js(352);
               if (var11 != null && var11 instanceof efr) {
                  efr var12 = (efr)var11;
                  float var13 = var12.OX();
                  if (var13 <= 0.0F) {
                     this.cMY.a(var1, var1.iC().bjm(), var3);
                  } else {
                     this.cMY.c(var1, var3);
                  }
               }
            }
         } else if (hsj.bvJ().isDescendant(var1.br(), lft.laQ)) {
            igf var4 = (igf)this.cMZ.remove(var1);
            if (var4 != null) {
               this.c(var4);
            }

            this.b(var2.acg, true);
            this.cMY.a(var1, var1.iC().bjm(), true);
         } else {
            this.cMY.a(var1, var1.iC().bjm(), var3);
         }
      }
   }

   private void b(gcu var1, boolean var2) {
      if (var1 == null) {
         assert false;
      } else {
         iwp var3 = (iwp)hsj.bvX().get(var1.br());
         if (var3 != null && var3.bLb() > 0 && var2) {
            var1.vx(var3.bLb());
         }

         if (var1 instanceof fwj) {
            this.dF(var1.getGUID());
         } else if (var1 instanceof frf) {
            this.dE(var1.getGUID());
         } else if (var1 instanceof ieb) {
            this.h(var1.getGUID(), var1.br());
         } else {
            dkh.c(5, "SFDeployablePhysicalObjectManager", "removeObject() Unknown objectype: " + var1.getClass().getSimpleName());
            assert false;
         }

         igf var4 = (igf)this.cMZ.remove(var1);
         if (var4 != null) {
            this.c(var4);
         }
      }
   }

   @Override
   public void a(gcu var1, efr var2) {
      if (!this.bxD.containsKey(var1)) {
         dkh.c(5, "SFDeployablePhysicalObjectManager", "handleFloatAttributeChanged() Does not contain this object: " + var1.getResourceName());
         assert false;
      } else if (var2.getType() == 352) {
         if (var1 instanceof ieb) {
            ieb var3 = (ieb)var1;
            if (var3.bBZ() + 0.5 < this.MessageDelegator.yx().TotalTime) {
               var3.bk(this.MessageDelegator.yx().TotalTime);
               hbe var4 = lft.Jo(var1.br());
               fsj var5;
               if (var1.bu() != null && var1.bu().Js() != null) {
                  var5 = new fsj(hip.cb(var1.bu().Js()));
               } else {
                  var5 = new fsj("Unknown");
               }

               fsj var6 = new fsj(Integer.toString((int)var2.OX()));
               this.cMY.cE().g(SFChatConstants$ChatNotificationType.NOTIFICATION_STRONGBOX_HEALTH_CHANGED, var4, var5, var6);
            }
         }
      }
   }

   @Override
   public boolean b(gcu var1, efr var2) {
      return true;
   }

   @Override
   public boolean a(SFMessageBase var1, esw var2) {
      switch (var1.caC()) {
         case 1046:
            if (!(var2 instanceof gcu)) {
               dkh.c(0, "SFDeployablePhysicalObjectManager", "acceptMessage() not a physicalobject!");
               assert false;
               return false;
            } else {
               gcu var3 = (gcu)var2;
               if (!hsj.bvJ().isDescendant(var3.br(), lft.lgL)) {
                  assert false;
                  return false;
               }

               this.a((lgx)var1, var3);
               return true;
            }
         default:
            return false;
      }
   }

   private void a(lgx var1, gcu var2) {
      if (!this.cNb.containsKey(var2)) {
         this.cNb.put(var2, var1);
         this.cNc.put(this.cNe, var2);
         gmi var3 = (gmi)this.MessageDelegator.a(12811, this.getGUID(), var1.mD);
         var3.j(this.cNe);
         this.MessageDelegator.w(var3);
         this.cNe++;
      }
   }

   private void a(aem var1) {
      gcu var2 = (gcu)this.cNc.remove(var1.ac());
      assert var2 != null;
      if (var2 != null) {
         lgx var3 = (lgx)this.cNb.remove(var2);
         assert var3 != null;
         if (var3 != null) {
            if (this.bxD.containsKey(var2)) {
               fsj var4 = new fsj(var1.us() + " " + var1.ut());
               this.a(
                  SFChatConstants$ChatNotificationType.NOTIFICATION_PLAYER_USE_FLAGS_AREA_PLAYER_FOUND_FLAG, var2.bu().getPosition(), var4, this.cMY.cE().aiS()
               );
               this.cMY.cE().g(SFChatConstants$ChatNotificationType.NOTIFICATION_PLAYER_USE_FLAGS_PERSONAL_PLAYER_FOUND_FLAG, var4);
               dkl var5 = (dkl)this.bxD.remove(var2);
               if (var5 == null) {
                  dkh.c(5, "SFDeployablePhysicalObjectManager", "handleDeadObject() Could not find this PO: " + var2);
                  assert false;
               } else {
                  this.a(var5);
                  this.bxD.remove(var2);
                  this.b(var2, true);
                  this.cMY.f(var2.br(), var2.bu().getPosition());
               }
            }
         }
      }
   }

   private void a(SFChatConstants$ChatNotificationType var1, SFVector3 var2, hbe... var3) {
      fcb var4 = (fcb)this.MessageDelegator.a(2347, this.getGUID(), bvd.cWb);
      var4.a(var1);
      var4.aKO = var3;
      var4.eiH = var2;
      var4.SphereRadius = 200.0F;
      this.MessageDelegator.w(var4);
   }
}
