// override_ui (Source/notes/loading_screen.md): the jar's zone loader (autofixed java_merged copy) + three one-line calls
// erm.dfStage(n) that report real loading milestones to the loading screen. Nothing else changed.
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import spenefett.gamelogic.framework.object.SFObject$States;
import spenefett.gamelogic.message.SFMessageBase;
import spenefett.resource.response.SFResourceResponseBase;
import spenefett.response.SFResponseBase;
import spenefett.util.SFGUID;
import spenefett.util.SFGameTime;
import spenefett.util.SFVector3;

public class lob extends esw implements lct {
   private final boolean bX = false;
   private Map loR = kvs.cgz();
   private Map loS = kvs.cgz();
   private int jV = 1;
   private Map loT = kvs.cgz();
   private Map loU = kvs.cgz();
   private SFGUID loV = null;
   private SFGUID dAO;
   private final int loW = 120;
   private boolean loX = false;
   private double loY = 0.0;
   private int loZ = 0;
   private int lpa = 0;
   private int lpb = 0;
   private int lpc = 500;
   private boolean lpd = false;
   private erm lpe = null;
   private fzs lpf = null;
   private boolean lpg = false;
   private boolean lph;
   private boolean lpi;
   private int lpj = 0;
   private final int lpk = 28;
   private static final boolean lpl = false;
   public static boolean lpm;
   private List lpn = kvs.cgy();
   // $VF: synthetic field
   static final boolean s = !lob.class.desiredAssertionStatus();

   public lob() {
      this.setGUID(bvd.cZo);
      if (hip.bqD() || hip.bqE()) {
         this.lpd = true;
      }

      if (hip.bqz()) {
         hip.idZ = null;
      }
   }

   @Override
   public void initialize() {
      assert hip.idX : "Dynamic loading must be set!";
      this.cox();
      this.a(SFObject$States.INITIALIZED);
      super.initialize();
   }

   private void cox() {
      this.lpe = new erm();
      this.MessageDelegator.a(this.lpe);
   }

   @Override
   public void doTick(SFGameTime var1) {
      if (lpm) {
         if (this.lpe.isEnabled()) {
            this.lpe.disable();
         } else {
            this.lpe.enable();
         }

         lpm = false;
      }

      if (!this.lpg) {
         if (hip.bqy()) {
            if (hip.idE == 4 || hip.idE == 5 || hip.idE == 6) {
               this.c((fzs)krb.iYS.get(hip.idZ));
               this.lpg = true;
            }
         } else if (hip.bqz() || hip.bqA()) {
            this.ph(true);
            this.lpg = true;
         }
      }

      if (this.CurrentObjectState == SFObject$States.RUNNING) {
         if (this.lph) {
            if (var1.TotalTime < this.loY) {
               return;
            }

            if (this.lpe.isEnabled()) {
               this.lpe.disable();
            }

            this.lph = false;
         }

         if (this.loX) {
         }
      } else if (this.CurrentObjectState == SFObject$States.INITIALIZED) {
         this.a(SFObject$States.READY);
      } else if (this.CurrentObjectState == SFObject$States.READY) {
         this.a(SFObject$States.RUNNING);
      }
   }

   private void coy() {
      assert this.loV != null;
      lgw var1 = (lgw)this.MessageDelegator.a(3843, this.GUID, this.loV);
      var1.ni(true);
      var1.FA(this.loZ);
      var1.FB(this.lpa);
      this.MessageDelegator.w(var1);
      this.loV = null;
      hip.idf = true;
   }

   private final void a(SFObject$States var1) {
      if (var1 == null) {
         assert false;
      } else {
         switch (var1) {
            case UNINITIALIZED:
               return;
            case INITIALIZED:
            case READY:
            case RUNNING:
            case CLEANUP:
               break;
            case PREPARE_FOR_CLEANUP:
               this.ScheduledForRemoval = true;
               break;
            default:
               assert false : "Unknown state type!";
         }

         this.CurrentObjectState = var1;
      }
   }

   private void ph(boolean var1) {
      ela var2 = (ela)this.MessageDelegator.ef(522);
      var2.gg(this.GUID);
      var2.i(this.GUID);
      var2.a(this.MessageDelegator.DT());
      if (var1) {
         var2.qC(1);
      } else {
         var2.qC(2);
      }

      this.MessageDelegator.a(var2);
   }

   private void c(fzs var1) {
      if (var1 == null) {
         assert false;
      } else if (var1.aZM() != null) {
         List var2 = var1.aZL();
         if (var2 == null) {
            assert false;
         } else {
            if (hip.bqz() || hip.bqA()) {
               this.lpe.enable();
            }

            erm.dfStage(1);   // override_ui: the zone's level files are requested
            for (kic var4 : (Iterable<kic>)(var2)) {
               if (var4 != null) {
                  kkc var5 = (kkc)this.MessageDelegator.eh(16);
                  var5.fG(var4.cbi());
                  var5.i(this.GUID);
                  var5.aH(this.lpd);
                  this.MessageDelegator.a(var5);
               }
            }
         }
      }
   }

   @Override
   public void receiveMessage(SFMessageBase var1) {
      switch (var1.caC()) {
         case 3842:
            this.a((hao)var1);
            break;
         case 3844:
            this.a((ilf)var1);
            break;
         case 3845:
            this.a((due)var1);
            break;
         case 13059:
            this.b((ecw)var1);
            break;
         default:
            super.receiveMessage(var1);
      }
   }

   private void a(due var1) {
      if (hip.bqy() && hip.ieb) {
         fzs var2 = (fzs)krb.iYS.get(hip.idZ);
         if (var2 == null) {
            assert false;
         } else if (var2.aZM() != null) {
            List var3 = var2.aZL();
            if (var3 == null) {
               assert false;
            } else {
               for (kic var5 : (Iterable<kic>)(var3)) {
                  if (var5 != null && hip.bqy()) {
                     this.q(var5.cbj());
                  }
               }
            }
         }
      } else {
         assert false : "loadDyanmicObjectsFromMessage is only supported on AI nodes.";
      }
   }

   private void a(ilf var1) {
      Map var2 = (Map)((HashMap)this.loR).clone();

      for (SFGUID var5 : (Iterable<SFGUID>)(var2.keySet())) {
         this.mS(var5);
      }
   }

   private void a(hao var1) {
      assert var1.aZM() != null : "ZoneName is null!";
      fzs var2 = (fzs)krb.iYS.get(var1.aZM());
      if (var2 == null) {
         String var5 = "Zone [" + var1.aZM() + "] not found in ZoneMap. Missing config for zone [" + var1.aZM() + "] in 'zones.xml' file probably!";
         assert false : var5;
      } else if (!var2.isLoaded()) {
         for (fzs var4 : (Iterable<fzs>)(krb.iYS.values())) {
            if (var4.isLoaded()) {
               this.d(var4);
            }
         }

         this.lpf = var2;
         this.lpf.z(true);
         this.c(this.lpf);
         this.loV = var1.cC();
         this.e(true, false);
      } else {
         this.loV = var1.cC();
         this.e(true, false);
         if (hip.bqz() || hip.bqA()) {
            this.lpe.enable();
         }
         erm.dfStage(2);   // override_ui: the zone was already loaded (after enable(), which starts a new count)
      }
   }

   private void e(boolean var1, boolean var2) {
      byte var3 = 1;
      if (this.dAO == null) {
         if (var2) {
            return;
         }

         this.dAO = this.MessageDelegator.DT();
      } else {
         if (!var2) {
            assert false : "Can't add when sensor isn't null!";
         }

         var3 = 2;
      }

      pd var4 = (pd)this.MessageDelegator.ef(524);
      var4.bH(var3);
      var4.i(this.GUID);
      var4.setPosition(new SFVector3());
      var4.setRadius(100.0F);
      var4.a(this.dAO);
      var4.b(false);
      var4.W(var1);
      this.MessageDelegator.a(var4);
      if (var3 == 2) {
         this.dAO = null;
      }
   }

   private void d(fzs var1) {
      if (!var1.isLoaded()) {
         assert false;
      } else {
         for (kic var4 : (Iterable<kic>)(var1.aZL())) {
            dia var5 = (dia)this.MessageDelegator.ef(1036);
            var5.nV(1);
            var5.c(SFGUID.DUMMY_GUID);
            var5.fG(var4.cbi());
            var5.i(this.GUID);
            this.MessageDelegator.a(var5);
            SFGUID var6 = (SFGUID)this.loU.get(var4.cbj());
            if (var6 != null) {
               this.mS(var6);
            }
         }

         var1.z(false);
         var1.jS(false);
      }
   }

   @Override
   public void receiveResponse(SFResponseBase var1) {
      switch (var1.azW()) {
         case 521:
            this.a((im)var1);
            break;
         case 524:
            this.a((jna)var1);
            break;
         default:
            super.receiveResponse(var1);
      }
   }

   private void a(jna var1) {
      if (var1.bSv()) {
         if (var1.bSw() == 0 && var1.aoT() == 0) {
            return;
         }

         if (!this.loX) {
            this.loX = true;
            this.lph = true;
            this.loY = this.MessageDelegator.yx().TotalTime + 120.0;
            this.loZ = var1.bSw();
            this.lpa = var1.aoT();
            if (this.lpf != null) {
               this.lpf.jS(true);
               this.lpf = null;
            }

            erm.dfStage(3);   // override_ui: the area sensor around the player reported in (zone loaded)
            this.coy();
            this.e(true, true);
            this.loX = false;
            this.loZ = 0;
            this.lpb = 0;
            this.coz();
         } else {
            this.loZ = var1.bSw();
            this.lpa = var1.aoT();
         }
      } else if (this.loX && this.lpb != this.lpc) {
         this.loX = false;
         this.loY = this.MessageDelegator.yx().TotalTime + 120.0;
      }
   }

   private void a(im var1) {
      SFGUID var2 = var1.Jr();
      if (var1.isLoaded()) {
         erm.dfStage(2);   // override_ui: a level of the zone reported loaded
         this.mP(var2);
      } else {
         this.mS(var2);
      }
   }

   private void b(ecw var1) {
      SFGUID var2 = this.O(var1);
      if (var2 == null) {
         assert false;
      } else {
         List var3 = (List)this.loR.get(var2);
         if (var3 == null) {
            var3 = kvs.cgy();
            this.loR.put(var2, var3);
         }

         var3.add(var1.kl);
      }
   }

   private SFGUID O(SFMessageBase var1) {
      if (var1 instanceof hbm) {
         Integer var2 = new Integer(((hbm)var1).ac());
         SFGUID var3 = (SFGUID)this.loT.remove(var2);
         if (var3 == null) {
            assert false;
            return null;
         } else {
            return var3;
         }
      } else {
         return null;
      }
   }

   @Override
   public void receiveResourceResponse(SFResourceResponseBase var1) {
      switch (var1.aFn()) {
         case 6:
            this.a((ll)var1);
            break;
         case 8:
            this.a((csa)var1);
            break;
         default:
            super.receiveResourceResponse(var1);
      }
   }

   private void a(ll var1) {
      if (var1.getResult() != 0) {
         dkh.c(5, this.getClass().getName(), "handleResourceAudioAssembleResponse() : error assembling audio resource " + var1.aj());
      }
   }

   private void a(csa var1) {
      if (var1.getResult() != 0) {
         assert false;
      }
   }

   public String rS(String var1) {
      String var2 = var1;
      int var3 = var2.lastIndexOf(46);
      if (var3 != -1) {
         var2 = var2.substring(0, var3);
      }

      var2 = var2.toLowerCase();
      String var4 = "_empty";
      if (var2.endsWith(var4)) {
         var2 = var2.substring(0, var2.indexOf(var4));
      }

      return var2 + ".lvl";
   }

   private void mP(SFGUID var1) {
      int var2 = var1.getObjectSpaceGUID();
      if (!this.loU.containsKey(var2)) {
         this.mR(var1);
         this.q(var2);
         this.m(var2);
         this.n(var2);
         this.o(var2);
         this.p(var2);
         this.l(var2);
         this.mQ(var1);
         this.loU.put(var2, var1);
      }
   }

   private void l(Integer var1) {
      if (hip.bqA()) {
         ;
      }
   }

   private void m(Integer var1) {
      if (hip.bqA()) {
         List var2 = (List)krb.kHT.get(var1);
         if (var2 != null && !var2.isEmpty()) {
            int var3 = 0;

            for (int var4 = var2.size(); var3 < var4; var3++) {
               ckm var5 = (ckm)var2.get(var3);
               this.a((git)var5);
            }
         }
      }
   }

   private void n(Integer var1) {
      if (hip.bqA()) {
         List var2 = (List)krb.kHU.get(var1);
         if (var2 != null && !var2.isEmpty()) {
            Map var3 = krb.kHU;
            if (!var3.isEmpty()) {
               List var4 = (List)var3.get(var1);
               if (var4 != null) {
                  for (ckm var6 : (Iterable<ckm>)(var4)) {
                     assert var6 instanceof dzy;
                     dzy var7 = (dzy)var6;
                     SFGUID var8 = bvd.cWe;
                     bzz var9 = (bzz)this.MessageDelegator.a(22275, this.GUID, var8);
                     var9.Filename = var7.getResourceName();
                     var9.Name = var7.getName();
                     var9.Position = var7.getPosition();
                     var9.Rotation = var7.getRotation();
                     this.MessageDelegator.w(var9);
                  }
               }
            }
         }
      }
   }

   private void o(Integer var1) {
      if (hip.bqA()) {
         List var2 = (List)krb.kHV.get(var1);
         if (var2 != null && !var2.isEmpty()) {
            Map var3 = krb.kHV;
            if (!var3.isEmpty()) {
               List var4 = (List)var3.get(var1);
               if (var4 != null) {
                  for (ckm var6 : (Iterable<ckm>)(var4)) {
                     assert var6 instanceof bgt;
                     bgt var7 = (bgt)var6;
                     SFGUID var8 = bvd.cWe;
                     jfo var9 = (jfo)this.MessageDelegator.a(22276, this.GUID, var8);
                     var9.Filename = var7.getResourceName();
                     var9.Position = var7.getPosition();
                     var9.Rotation = var7.getRotation();
                     this.MessageDelegator.w(var9);
                  }
               }
            }
         }
      }
   }

   private void p(Integer var1) {
      if (hip.bqA()) {
         List var2 = (List)krb.kHW.get(var1);
         if (var2 != null && !var2.isEmpty()) {
            Map var3 = krb.kHW;
            if (!var3.isEmpty()) {
               List var4 = (List)var3.get(var1);
               if (var4 != null) {
                  for (ckm var6 : (Iterable<ckm>)(var4)) {
                     assert var6 instanceof kjx;
                     kjx var7 = (kjx)var6;
                     SFGUID var8 = bvd.cWe;
                     bz var9 = (bz)this.MessageDelegator.a(22277, this.GUID, var8);
                     var9.ResourceName = var7.ResourceName;
                     var9.Position = var7.Position;
                     var9.Rotation = var7.Rotation;
                     var9.da = var7.da;
                     var9.db = var7.db;
                     var9.dc = var7.dc;
                     var9.DisplayName = var7.DisplayName;
                     this.MessageDelegator.w(var9);
                  }
               }
            }
         }
      }
   }

   private void mQ(SFGUID var1) {
      if (hip.bqA() || hip.bqz() || hip.bqE()) {
         ;
      }
   }

   private void coz() {
      for (SFGUID var2 : (Iterable<SFGUID>)(this.lpn)) {
         guv var3 = this.MessageDelegator.aKm().bkz().bu(var2);
         int var4 = var2.getObjectSpaceGUID();
         List var5 = (List)krb.kHX.get(var4);
         if (var5 == null || var5.isEmpty()) {
            return;
         }

         List var6 = (List)this.loS.get(var4);
         if (var6 == null) {
            var6 = kvs.cgy();
            this.loS.put(var2, var6);
         }

         for (ckm var8 : (Iterable<ckm>)(var5)) {
            bia var9 = (bia)var8;
            SFGUID var10 = this.MessageDelegator.DT();
            var6.add(var10);
            byn var11 = new byn();
            var11.i(this.GUID);
            var11.kx(1);
            var11.ky(2);
            var11.aH(true);
            var11.c(var10);
            var11.bt(var9.MY());
            var11.dU(true);
            var11.aJ(true);
            var11.setMaxDistance(var9.getMaxRadius());
            var11.setMinDistance(var9.MZ());
            var11.setPosition(var9.getPosition());
            var11.setInsideConeAngle(var9.MU());
            var11.setOutsideConeAngle(var9.MW());
            var11.setConeOrientation(var9.MV());
            var11.setConeOutsideVolume(var9.getConeOutsideVolume());
            var11.setVelocity(new SFVector3(0.0F, 0.0F, 0.0F));
            var11.setMode(0);
            var11.setRollOffType(var9.getRollOffType());
            this.MessageDelegator.a(var11);
         }
      }

      this.lpn.clear();
   }

   private void mR(SFGUID var1) {
      if (hip.bqA() || hip.bqz() || hip.bqE()) {
         int var2 = var1.getObjectSpaceGUID();
         List var3 = (List)krb.kHR.get(var2);
         if (var3 != null && !var3.isEmpty()) {
            int var4 = 0;

            for (int var5 = var3.size(); var4 < var5; var4++) {
               ckm var6 = (ckm)var3.get(var4);
               this.a(var1, (kjv)var6);
            }
         }
      }
   }

   private void q(Integer var1) {
      if (!hip.bqA() || hip.ieb) {
         if (hip.bqA() && hip.ieg || hip.bqy() && hip.ieb) {
            List var2 = (List)krb.kHS.get(var1);
            if (var2 != null && !var2.isEmpty()) {
               int var3 = 0;

               for (int var4 = var2.size(); var3 < var4; var3++) {
                  ckm var5 = (ckm)var2.get(var3);
                  this.a((dhi)var5);
               }
            }
         }
      }
   }

   private void mS(SFGUID var1) {
      Integer var2 = new Integer(var1.getObjectSpaceGUID());
      if (this.loU.containsKey(var2)) {
         this.loU.remove(var2);
         List var3 = (List)this.loS.remove(var2);
         if (var3 != null) {
            for (SFGUID var5 : (Iterable<SFGUID>)(var3)) {
               awh var6 = (awh)this.MessageDelegator.ef(1287);
               var6.gH(var5);
               var6.gj(1);
               var6.i(this.GUID);
               var6.ey(false);
               this.MessageDelegator.a(var6);
            }
         }

         List var7 = (List)this.loR.remove(var1);
         if (var7 != null) {
            int var8 = 0;

            for (int var9 = var7.size(); var8 < var9; var8++) {
               this.mT((SFGUID)var7.get(var8));
            }

            var7.clear();
         }
      }
   }

   private void mT(SFGUID var1) {
      if (hip.bqz() || hip.bqA()) {
         cvu var2 = (cvu)this.MessageDelegator.a(13058, this.GUID, bvd.cZb);
         var2.kl = var1;
         var2.eer = 1;
         this.MessageDelegator.w(var2);
      }
   }

   private void a(SFGUID var1, kjv var2) {
      int var3 = var2.es();
      SFVector3 var4 = var2.getSourcePosition();
      SFVector3 var5 = var2.getTargetPosition();
      if (var3 <= 0) {
         assert false;
      } else {
         SFGUID var6 = null;
         if (bvd.cZb != null) {
            var6 = bvd.cZb;
         } else {
            var6 = bvd.cZc;
         }

         gmp var7 = (gmp)this.MessageDelegator.a(13057, this.GUID, var6);
         var7.setDuration(-2.0);
         var7.setTargetPosition(var5);
         byte var8 = 8;
         if (var4 != null) {
            var7.setSourcePosition(var4);
            var8 |= 2;
         }

         var7.wC(var8);
         var7.setSpecialEffectType(var3);
         var7.ku(true);
         this.e(var1, var7);
         this.MessageDelegator.w(var7);
      }
   }

   private void a(git var1) {
      lnk var2 = (lnk)this.MessageDelegator.a(20225, this.GUID, bvd.cWF);
      var2.rR(var1.bi());
      var2.setPosition(var1.getPosition());
      var2.setRotation(new jei(var1.getRotation()));
      var2.pa(true);
      this.MessageDelegator.w(var2);
   }

   private void a(dhi var1) {
      SFGUID var2 = lp.hR().aO(bvd.cVt.getObjectSpaceGUID()).DT();
      if (hip.bqA()) {
         var2 = lp.hR().i(7000, bvd.cVt.getObjectSpaceGUID()).DT();
         assert var2.getNodeID() == 7000;
         lp.hR().i(7000, var2.getObjectSpaceGUID()).ho(var2);
      } else {
         lp.hR().aO(var2.getObjectSpaceGUID()).ho(var2);
      }

      String var3 = "xml-files/object/spawnpoint/";
      iqx var4 = (iqx)this.MessageDelegator.a(11521, this.GUID, bvd.cUQ);
      var4.aL(var3 + var1.bi());
      var4.setPosition(var1.getPosition());
      var4.aH(var2);
      var4.mo(false);
      var4.kr(false);
      var4.setServerObject(false);
      this.MessageDelegator.w(var4);
   }

   private void e(SFGUID var1, SFMessageBase var2) {
      if (var2 instanceof hbm) {
         ((hbm)var2).j(this.jV);
         this.loT.put(new Integer(this.jV), var1);
         this.jV++;
         if (this.jV == Integer.MAX_VALUE) {
            this.jV = 0;
         }
      }
   }

   @Override
   public void cleanUp() {
      super.cleanUp();
   }
}
