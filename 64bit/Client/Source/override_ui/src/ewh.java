// override_ui [character creation rework 2026-10-31, Research/Notes/CHARACTER_CREATION_DESIGN.md]: ewh = the client's character
// creator system object (SFCharacterCreatorManager). Source: Research/Decompiles/java_1048debug_vf/ewh.java (Vineflower), raw
// generics cast, the enum switches turned into if-chains (no synthetic ewh$1 switch map). Every original member is kept.
//
// What changed (DfCharCreate holds the layout maths and the walk animations):
//  * the 12 race models no longer stand in the ring of cc_setup.xml: DfCharCreate.apply() rewrites the loaded race configs (gcz)
//    so the six MALES stand side by side in a line in the middle of the creator plaza, facing one overview camera; the females
//    wait hidden under the floor; every close-up / face camera is moved with its model (same framing as the original)
//  * the camera graph gets an overview point and a gender point and is fully connected (direct glides)
//  * race step (state 2): new actions 6..11 pick a race directly (the race buttons of kqk); Choose (4) makes the chosen male walk
//    forward to the centre while the camera glides there, the other races vanish, the female of that race appears beside him,
//    then the gender screen (dhx) is shown
//  * gender step (state 3): new actions 6 / 7 pick male / female (no camera move); Choose (4) makes the chosen one walk to the
//    camera, the other vanishes, then the appearance screen (cwn) opens as before; Back (5) walks back to the race line
//  * appearance step (state 4): Back (5) walks the character back to the gender spot and shows the gender screen again
//  * while a walk runs every creator input is ignored (no screen can change under it)
// Round 2 (owner's live test): the camera is driven by DfCharCreate (eased glides sent as fhv 2049 every tick; the 64-bit client
// never played the creator's animated camera path, so o() is a no-op with the line-up); walks play the race's walk animation
// (7425) straight towards / away from the camera; the female walks in from the side; the appearance step uses a body camera
// and closes on the face for face / hair edits (actions 26 / 30, the Body / Face buttons 4|40 / 4|41 of cwn); the game's
// "camera arrived" UI update (aJt) is sent when a glide ends.
// Name step (2026-10-31): "Check name" (5|6) asks the gld and answers inline (14342 type 6); after a good name the character is
// created at once (ccFinish: no village step; the server starts it at the race's capital); the name camera frames the character.
// If the layout cannot be applied (missing config values, any exception) the original ring and behaviour stay as they were.
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Map.Entry;
import spenefett.gamelogic.darkfall.charactercreator.SFCharacterCreatorBindstoneLocation;
import spenefett.gamelogic.darkfall.charactercreator.SFCharacterCreatorManager$NameCheckStates;
import spenefett.gamelogic.darkfall.charactercreator.SFCharacterCreatorStateConstants$Features;
import spenefett.gamelogic.darkfall.charactercreator.SFCharacterCreatorUtility$SFNameCheckResult;
import spenefett.gamelogic.darkfall.charactercreator.SFCharacterSheet;
import spenefett.gamelogic.darkfall.charactercreator.SFCharacterSheetFeature;
import spenefett.gamelogic.darkfall.charactercreator.SFStartingTownConfig;
import spenefett.gamelogic.framework.object.SFObject$States;
import spenefett.gamelogic.framework.object.meshobject.SFMeshObjectConstants$MeshTypes;
import spenefett.gamelogic.message.SFMessageBase;
import spenefett.middlewaremessage.SFMiddlewareMessage;
import spenefett.util.SFColorRGBA;
import spenefett.util.SFGUID;
import spenefett.util.SFGameTime;
import spenefett.util.SFVector3;
import spenefett.util.jni.SFJNIUtils;

public class ewh extends esw implements lct {
   public static final String fEh = "DRESS_CLOTHES";
   public static final String fEi = "DRESS_FEATURES";
   public static final int fEj = Integer.MAX_VALUE;
   public static final String fEk = "";
   public static final String fEl = "zz_charcreator";
   private static final boolean bX = false;
   private static final float fEm = 2.5F;
   private String fEn;
   private SFVector3 ajg = null;
   private jei fEo = null;
   private SFGUID fEp;
   private int cxa = 0;
   private int cxb = 0;
   private final int fEq = 2;
   private Map fEr = kvs.cgz();
   private float fEs = 0.0F;
   private int fEt = 0;
   private Map fEu;
   private lxu fEv;
   private int[] fEw = new int[]{3, 6, 2, 4, 5, 1};
   private int fEx = 0;
   private boolean fEy = false;
   private boolean fEz = false;
   private int fEA = 0;
   private int fEB = 0;
   private boolean fEC = false;
   private int fED = 1;
   private Map fEE = kvs.cgz();
   private boolean fEF = false;
   private final double fEG = 6.0;
   private double fEH;
   /** the line-up layout and walks; null = the original ring (layout not applied) */
   private DfCharCreate cc = null;
   /** -Ddf.cc.ring=true keeps the original ring (and gives the class the static initializer the jar's ewh has) */
   private static final boolean RING = Boolean.getBoolean("df.cc.ring");
   /** the character was sent: stop driving the camera and the models */
   private boolean ccDone = false;
   private long ccLastCamSend = 0;
   /** name-check tokens of "Check name" (answer inline, do not advance) */
   private final java.util.Set ccCheckOnly = new java.util.HashSet();

   public ewh() {
      this.cxa = 1 + new Random().nextInt(6);
      int var1 = 0;

      for (int var2 = this.fEw.length; var1 < var2; var1++) {
         int var3 = this.fEw[var1];
         if (var3 == this.cxa) {
            this.fEx = var1;
            break;
         }
      }

      dkh.c(0, this.getClass().getSimpleName(), "doTick() : ");
   }

   @Override
   public void doTick(SFGameTime var1) {
      if (this.CurrentObjectState == SFObject$States.INITIALIZED) {
         this.a(SFObject$States.READY);
      } else if (this.CurrentObjectState == SFObject$States.READY) {
         this.a(SFObject$States.RUNNING);
      }

      if (this.cc != null) {
         this.ccTick();
      }

      if (!this.fEz && this.fEy) {
         this.fEB++;
         if (this.fEB == 100) {
            this.fEz = true;
            String var2 = SFJNIUtils.getRegistryValue("AutoCreateCharacter");
            if (var2 != null && var2.equalsIgnoreCase("yes")) {
               bdg var3 = (bdg)this.MessageDelegator.a(14341, this.getGUID(), bvd.cZq);
               var3.he(257);
               this.MessageDelegator.y(var3);
               dkh.c(3, "SFCharacterCreatorManager", "doTick(): Autocreating character");
            }
         }
      }

      if (!this.fEF && this.fEy) {
         if (var1.TickCount < this.fEH + 6.0) {
            return;
         }

         this.fEF = true;
         this.aJp();
         gcz var4 = (gcz)this.fEu.get(igs.Cq(this.cxa));
         kod var5 = (kod)this.MessageDelegator.a(1805, this.GUID, bvd.cYI);
         var5.kFl = 2.5F;
         var5.kFk = var4.bbZ();
         this.MessageDelegator.w(var5);
      }
   }

   private final void a(SFObject$States var1) {
      if (var1 == null) {
         return;
      }
      if (var1 == SFObject$States.READY) {
         this.iy("zz_charcreator");
      } else if (var1 == SFObject$States.PREPARE_FOR_CLEANUP) {
         this.ScheduledForRemoval = true;
      }
      this.CurrentObjectState = var1;
   }

   @Override
   public void initialize() {
      hip.idh = true;
      dqn var1 = new dqn();
      this.fEu = null;

      try {
         this.fEu = var1.asN();
      } catch (Exception var4) {   // kfc (the compile jar declares no throws)
         var4.printStackTrace();
         if (var4 instanceof RuntimeException) {
            throw (RuntimeException)var4;
         }
         throw new RuntimeException(var4);
      }

      DfCharCreate layout = new DfCharCreate();
      DfCharCreate.active = false;
      if (!RING && layout.apply(this.fEu)) {
         DfCharCreate.active = true;
         DfCharCreate.current = layout;
         layout.chosen = this.cxa;
         this.cc = layout;
         dkh.c(1, "DfCharCreate", "character creator: race line-up layout applied");
      } else {
         dkh.c(4, "DfCharCreate", "character creator: line-up layout not applied, original ring kept");
      }

      gcz var2 = (gcz)this.fEu.get(igs.Cq(this.cxa));
      kod var3 = (kod)this.MessageDelegator.a(1805, this.GUID, bvd.cYI);
      var3.kFl = 2.5F;
      var3.kFk = var2.bbZ();
      this.MessageDelegator.w(var3);
      if (hip.ier) {
         kcz var5 = (kcz)this.MessageDelegator.a(1804, this.GUID, bvd.cYI);
         var5.ioR = true;
         var5.kkj = false;
         this.MessageDelegator.w(var5);
      }

      var2 = (gcz)this.fEu.get(igs.Cq(this.cxa));
      this.ajg = var2.bbt();
      this.fEo = new jei(var2.bbz());
      this.fEp = bvd.jG(this.GUID.getNodeID());
      if (this.CurrentObjectState == SFObject$States.UNINITIALIZED) {
         this.fEn = hip.idZ;
         hip.idZ = "character_creator";
         this.a(SFObject$States.INITIALIZED);
      }

      this.aJn();
      super.initialize();
   }

   private void aJn() {
      this.fEv = new lxu(this);
      this.fEv.setGUID(this.MessageDelegator.DT());
      ArrayList var1 = kvs.cgy();
      ArrayList var2 = kvs.cgy();
      ArrayList var3 = kvs.cgy();
      int var4 = 0;
      int var5 = this.fEw.length;

      for (int var6 = 0; var6 < var5; var6++) {
         int var7 = this.fEw[var6];
         gcz var8 = (gcz)this.fEu.get(igs.Cq(var7));
         SFVector3 var9 = var8.bbt();
         jei var10 = new jei(var8.bbz());
         var1.add(var9);
         var2.add(var10);
         var3.add(var4);
         var4++;
      }

      for (int var15 = 0; var15 < var5; var15++) {
         int var18 = this.fEw[var15];
         gcz var21 = (gcz)this.fEu.get(igs.Cq(var18));
         SFVector3 var24 = var21.bbr();
         jei var31 = new jei(var21.bbx());
         var1.add(var24);
         var2.add(var31);
         var3.add(var4);
         var4++;
         var24 = var21.bbp();
         var31 = new jei(var21.bbv());
         var1.add(var24);
         var2.add(var31);
         var3.add(var4);
         var4++;
      }

      for (int var16 = 0; var16 < var5; var16++) {
         int var19 = this.fEw[var16];
         gcz var22 = (gcz)this.fEu.get(igs.Cq(var19));
         SFVector3 var26 = var22.bbs();
         jei var33 = new jei(var22.bby());
         var1.add(var26);
         var2.add(var33);
         var3.add(var4);
         var4++;
         var26 = var22.bbq();
         var33 = new jei(var22.bbw());
         var1.add(var26);
         var2.add(var33);
         var3.add(var4);
         var4++;
      }

      ArrayList var17 = kvs.cgy();
      ArrayList var20 = kvs.cgy();
      {
         // (with the line-up the camera is driven by DfCharCreate; this path graph is only kept for the classic flow)
         for (int var28 = 0; var28 < var5; var28++) {
            var17.add(var28);
            if (var28 == var5 - 1) {
               var17.add(0);
            } else {
               var17.add(var28 + 1);
            }
         }

         int var29 = var5;

         for (int var35 = 0; var35 < var5; var35++) {
            int var11 = var35 + var35 + var29;
            var17.add(var35);
            var17.add(var11);
            var17.add(var35);
            var17.add(var11 + 1);
            var17.add(var11);
            var17.add(var11 + 1);
         }

         var29 = var5 * 3;

         for (int var36 = 0; var36 < var5; var36++) {
            int var38 = var5 + var36 + var36;
            int var12 = var36 + var36 + var29;
            var17.add(var38);
            var17.add(var12);
            var17.add(var38 + 1);
            var17.add(var12 + 1);
         }
      }

      for (int var37 = 0; var37 < var17.size(); var37++) {
         var20.add(4.0F);
      }

      this.fEv.bu(var3);
      this.fEv.bs(var17);
      this.fEv.bt(var20);
      this.fEv.j(var1);
      this.fEv.br(var2);
      this.MessageDelegator.a(this.fEv);
   }

   @Override
   public void receiveMiddlewareMessage(SFMiddlewareMessage var1) {
      switch (var1.getMessageType()) {
         case 263:
            this.a((akj)var1);
            break;
         default:
            super.receiveMiddlewareMessage(var1);
      }
   }

   private void a(akj var1) {
      hip.gQ = var1.cD();
      eov var2 = (eov)this.MessageDelegator.a(11043, this.GUID, bvd.cXb);
      this.MessageDelegator.w(var2);
      aif var3 = (aif)this.MessageDelegator.a(14342, this.GUID, bvd.cXH);
      var3.dU(3);
      var3.dT(0);
      var3.dS(0);
      this.MessageDelegator.w(var3);
      khi var4 = (khi)this.MessageDelegator.a(7684, this.GUID, var1.cC());
      var4.gW(hip.gQ.getObjectSpaceGUID());
      this.MessageDelegator.w(var4);
      ebo var5 = (ebo)this.MessageDelegator.a(11072, this.GUID, bvd.cVW);
      var5.fdC = true;
      this.MessageDelegator.w(var5);
   }

   @Override
   public void receiveMessage(SFMessageBase var1) {
      switch (var1.caC()) {
         case 2566:
            this.a((fdi)var1);
            break;
         case 3843:
            this.b((lgw)var1);
            break;
         case 9475:
            this.a((khn)var1);
            break;
         case 14338:
            this.a((igr)var1);
            break;
         case 14341:
            this.a((bdg)var1);
            break;
         case 14344:
            this.a((gam)var1);
            break;
         default:
            super.receiveMessage(var1);
      }
   }

   private void a(fdi var1) {
      ebo var2 = (ebo)this.MessageDelegator.a(11072, this.GUID, bvd.cVW);
      var2.fdC = false;
      this.MessageDelegator.w(var2);
   }

   private void a(gam var1) {
      SFCharacterCreatorManager$NameCheckStates var2 = (SFCharacterCreatorManager$NameCheckStates)this.fEE.remove(var1.bxN);
      if (var2 != null) {
         SFCharacterCreatorUtility$SFNameCheckResult r = var1.aZZ();
         boolean checkOnly = this.ccCheckOnly.remove(var1.bxN);
         if (this.cc != null) {
            // the name step's inline result line (fna 14342 type 6 -> bjy.status)
            aif st = (aif)this.MessageDelegator.a(14342, this.GUID, bvd.cXH);
            st.dU(6);
            st.dS(r.ordinal());
            this.MessageDelegator.w(st);
            if (checkOnly) {
               return;
            }
         }
         if (r == SFCharacterCreatorUtility$SFNameCheckResult.NameOK) {
            if (var2 == SFCharacterCreatorManager$NameCheckStates.TO_GO_NEXT_SCREEN) {
               if (this.cc != null) {
                  this.ccFinish();
               } else {
                  this.rM(5);
               }
            }
         } else if (this.cc != null) {
            return;   // the reason is on the name screen's result line
         } else {
            czx var3 = (czx)this.MessageDelegator.a(14345, this.GUID, bvd.cXH);
            String var4;
            if (r == SFCharacterCreatorUtility$SFNameCheckResult.AlreadyInUse) {
               var4 = imk.iWY.h();
            } else if (r == SFCharacterCreatorUtility$SFNameCheckResult.ContainsReservedWord) {
               var4 = imk.iWX.h();
            } else if (r == SFCharacterCreatorUtility$SFNameCheckResult.InvalidCharacters) {
               var4 = imk.iWU.h();
            } else if (r == SFCharacterCreatorUtility$SFNameCheckResult.NotLongEnough) {
               var4 = imk.iWV.h();
            } else if (r == SFCharacterCreatorUtility$SFNameCheckResult.ServerError) {
               var4 = imk.iXa.h();
            } else if (r == SFCharacterCreatorUtility$SFNameCheckResult.TooLong) {
               var4 = imk.iWW.h();
            } else if (r == SFCharacterCreatorUtility$SFNameCheckResult.TooManyDigits) {
               var4 = imk.iWZ.h();
            } else {
               return;
            }

            var3.eiW = var4;
            this.MessageDelegator.w(var3);
         }
      }
   }

   private void a(khn var1) {
      kof var2 = var1.caZ();
      if (var2 instanceof igg) {
         this.MessageDelegator.a(var2);
         igg var3 = (igg)var2;
         int var4 = lft.rz(var3.dX());
         if (var4 >= 0) {
            cs var5 = new cs();
            var5.a(var3);
            SFGUID var6 = this.MessageDelegator.DT();
            var5.setGUID(var6);
            this.MessageDelegator.a(var5);
            String var7 = igs.Ct(var4);
            if (var7 != null) {
               gcz var8 = (gcz)this.fEu.get(var7);
               Map var9 = kvs.cgz();
               if (igs.Cx(var4)) {
                  var8.r(var9);
                  var8.hM(var5.getGUID());
                  this.b(var8.bbo(), var9);
                  this.b((List)var8.bbo().get("DRESS_CLOTHES"), var6);
                  this.a((List)var8.bbo().get("DRESS_FEATURES"), var6);
                  this.a(var8.bbo(), var8.bbH());
               } else {
                  var8.q(var9);
                  var8.hL(var5.getGUID());
                  this.b(var8.bbn(), var9);
                  this.b((List)var8.bbn().get("DRESS_CLOTHES"), var6);
                  this.a((List)var8.bbn().get("DRESS_FEATURES"), var6);
                  this.a(var8.bbn(), var8.bbG());
               }

               this.fEA++;
               if (this.fEA == 12) {
                  dkh.c(1, this.getClass().getSimpleName(), "handleObjectAddMessage() : All races Loaded");
                  this.fEy = true;
                  this.fEH = this.MessageDelegator.yx().TickCount;
               }
            }
         }
      }
   }

   private void a(Map var1, Map var2) {
      for (Object o : (List)var1.get("DRESS_FEATURES")) {
         String var5 = (String)o;
         SFCharacterCreatorStateConstants$Features[] var6 = SFCharacterCreatorStateConstants$Features.values();

         for (int var7 = 0; var7 < var6.length; var7++) {
            SFCharacterCreatorStateConstants$Features var8 = var6[var7];
            List var9 = (List)var1.get(var8.getName());
            if (var9 != null && !var9.isEmpty()) {
               int var10 = var9.indexOf(var5);
               if (var10 != -1) {
                  var2.put(var8.getName(), var10);
                  break;
               }
            }
         }
      }
   }

   private void a(bdg var1) {
      if (this.cc != null && this.cc.busy()) {
         return;   // a walk / camera glide is running: the screen it leads to is already decided
      }
      this.W(var1.JF());
      int var2 = var1.getNewState() >> 8;
      switch (var2) {
         case 1:
            this.b(var1);
            break;
         case 2:
            this.c(var1);
            break;
         case 3:
            this.d(var1);
            break;
         case 4:
            this.e(var1);
            return;
         case 5:
            this.f(var1);
            break;
         case 9:
            this.g(var1);
            break;
         default:
            break;
      }
   }

   private void W(Object[] var1) {
      if (var1 != null) {
         for (int var2 = 0; var2 < var1.length; var2++) {
            Object var3 = var1[var2];
            if (var3 != null && var3 instanceof hcb) {
               this.fEr.put(((hcb)var3).bod(), var3);
            }
         }
      }
   }

   private void aJo() {
      Object var1 = null;
      var1 = this.fEr.remove(dyd.eKy);
      var1 = this.fEr.remove(dyd.eKz);
      var1 = this.fEr.remove(dyd.eKG);
      var1 = this.fEr.remove(dyd.eKF);
      var1 = this.fEr.remove(dyd.eKE);
   }

   private void b(lgw var1) {
      if (this.cc != null && this.ajg != null) {
         this.cc.glide(this.cc.overview());   // first frame: straight to the overview of the line-up
      }
      if (this.ajg != null) {
         this.o(this.ajg, this.fEo);
         this.aJq();
      }
   }

   private void aJp() {
      fuh var1 = (fuh)this.MessageDelegator.a(14337, this.GUID, bvd.cXH);
      gcz var2 = (gcz)this.fEu.get(igs.Cq(this.cxa));
      var1.gUn = var2;
      this.MessageDelegator.w(var1);
   }

   private void aJq() {
      if (hip.bqz() || hip.bqA()) {
         SFGUID var1 = null;

         for (Object o : this.fEu.entrySet()) {
            Entry var3 = (Entry)o;
            gcz var4 = (gcz)var3.getValue();
            int var5 = igs.nz(var4.bbu());
            var1 = this.a(var5, 2, var4.bbA(), var4.bbD());
            var4.hJ(var1);
            Map var6 = kvs.cgz();
            var4.q(var6);
            var6 = kvs.cgz();
            var4.r(var6);
            var1 = this.a(var5, 1, var4.bbC(), var4.bbB());
            var4.hK(var1);
         }
      }
   }

   private void aJr() {
      if (hip.bqz()) {
         for (Object o : this.fEu.entrySet()) {
            Entry var2 = (Entry)o;
            gcz var3 = (gcz)var2.getValue();
            SFGUID var5 = var3.bbE();
            this.MessageDelegator.bv(var5);
            SFGUID var6 = var3.bbF();
            this.MessageDelegator.bv(var6);
         }
      }
   }

   private SFGUID a(int var1, int var2, SFVector3 var3, SFVector3 var4) {
      int var5 = igs.bD(var1, var2);
      cex var6 = (cex)hsj.bvJ().pi(var5);
      if (var6 == null) {
         return null;
      }

      String var7 = var6.bv();
      SFGUID var8 = this.MessageDelegator.DT();
      iqx var9 = (iqx)this.MessageDelegator.a(11521, this.GUID, bvd.cUQ);
      var9.aL("xml-files/object/animation/" + var7);
      var9.aH(var8);
      var9.setPosition(new SFVector3(var3));
      var9.setRotation(new SFVector3(var4));
      var9.kh(this.GUID);
      var9.setServerObject(false);
      var9.mo(true);
      var9.d(SFMeshObjectConstants$MeshTypes.GENERIC_ANIMATED_MESH);
      this.MessageDelegator.w(var9);
      return var8;
   }

   private void a(igr var1) {
      if (var1.bEx() == 1) {
         hip.idZ = this.fEn;
         this.ajg = null;
         this.aJs();
      }
   }

   @Override
   public void cleanUp() {
      super.cleanUp();
   }

   private void iy(String var1) {
      hao var2 = (hao)this.MessageDelegator.a(3842, this.GUID, bvd.cZo);
      var2.kd(var1);
      var2.yz(1);
      var2.W(true);
      this.MessageDelegator.w(var2);
   }

   private void o(SFVector3 var1, jei var2) {
      if (this.cc != null) {
         return;   // the line-up camera is driven by DfCharCreate (the native client ignores this path anyway)
      }
      this.fEv.w(var1, var2);
   }

   private void aJs() {
      if (this.fEy) {
         if (!this.fEC) {
            this.fEC = true;
            SFCharacterSheet var1 = new SFCharacterSheet();
            Map var2 = null;
            Map var3 = null;
            gcz var4 = (gcz)this.fEu.get(igs.Cq(this.cxa));
            if (this.cxb == 2) {
               var2 = var4.bbn();
               var3 = var4.bbG();
            } else {
               var2 = var4.bbo();
               var3 = var4.bbH();
            }

            Integer var5 = new Integer(this.cxa);
            hcb var6 = new hcb();
            var6.h(dyd.eKA);
            var6.ai(var5);
            this.fEr.put(var6.bod(), var6);
            var5 = new Integer(this.cxb);
            var6 = new hcb();
            var6.h(dyd.eKB);
            var6.ai(var5);
            this.fEr.put(var6.bod(), var6);
            float var20 = 0.0F;
            var6 = (hcb)this.fEr.get(dyd.eKF);
            if (var6 != null) {
               var20 = ((Double)var6.boc()).floatValue();
            }

            float var23 = 0.0F;
            hcb var7 = (hcb)this.fEr.get(dyd.eKE);
            if (var7 != null) {
               var23 = ((Double)var7.boc()).floatValue();
            }

            String var24 = null;
            hcb var8 = (hcb)this.fEr.get(dyd.eKG);
            if (var8 != null) {
               var24 = (String)var8.boc();
            }

            ArrayList var25 = kvs.cgy();
            SFCharacterCreatorStateConstants$Features[] var9 = SFCharacterCreatorStateConstants$Features.values();

            for (int var10 = 0; var10 < var9.length; var10++) {
               SFCharacterCreatorStateConstants$Features var11 = var9[var10];
               String var12 = var11.getName();
               int var13 = var11.getDataType();
               if (var3.get(var12) != null && (Integer)var3.get(var12) != -1) {
                  String var14 = this.a(var2, var3, var12);
                  if (!var14.equals("")) {
                     hcb var15 = new hcb();
                     var15.h(var13);
                     var15.ai(var14);
                     this.fEr.put(var15.bod(), var15);
                     SFCharacterSheetFeature var16 = new SFCharacterSheetFeature();
                     var16.setName(var14);
                     var25.add(var16);
                  }
               }
            }

            hip.idZ = this.fEn;
            this.ajg = null;
            jcl var26 = new jcl();
            var1.setRace(this.cxa);
            var1.setGender(this.cxb);
            var1.setFirstName((String)((hcb)this.fEr.get(dyd.eKy)).boc());
            var1.setLastName((String)((hcb)this.fEr.get(dyd.eKz)).boc());
            var1.setFeatures(var25);
            var1.setBindstoneName(var24);
            var1.setHairColorValue(var23);
            var1.setSkinToneValue(var20);
            if (!hip.bqA()) {
               evo var27 = (evo)this.MessageDelegator.b(262, this.GUID, this.fEp);
               var27.ix(jcl.a(var1));
               this.MessageDelegator.b(var27);
            }

            hip.idh = false;
            this.ccDone = true;            // the world takes the camera over now
            DfCharCreate.active = false;
            DfCharCreate.current = null;
            this.aJr();
            this.MessageDelegator.bv(this.fEv.getGUID());
            if (hip.bqA()) {
               cgk var28 = (cgk)((guv)this.MessageDelegator).bkz().bu(bvd.cUM);
               var28.et(false);
               aif var31 = (aif)this.MessageDelegator.a(14342, this.GUID, bvd.cXH);
               var31.dU(3);
               var31.dT(0);
               var31.dS(0);
               this.MessageDelegator.w(var31);
               ebo var33 = (ebo)this.MessageDelegator.a(11072, this.GUID, bvd.cVW);
               var33.fdC = true;
               this.MessageDelegator.w(var33);
            }

            if (hip.ier) {
               kcz var29 = (kcz)this.MessageDelegator.a(1804, this.GUID, bvd.cYI);
               var29.ioR = true;
               var29.kkj = true;
               this.MessageDelegator.w(var29);
            }

            fvx var30 = new fvx();
            String var32 = "xml-files/object/environment/" + hip.ikO;
            btu var34 = new btu();
            var34.a(var32, var30);
            if (var30.aWP() == 0) {
               dkh.c(4, this.getClass().getSimpleName(), "handeSetEnvironment() : EnvironmentFile not found: " + var32);
            } else {
               if (hip.ier) {
                  kod var35 = (kod)this.MessageDelegator.a(1805, this.GUID, bvd.cYI);
                  var35.kFk = var30;
                  var35.kFl = 2.5F;
                  this.MessageDelegator.w(var35);
               }
            }
         }
      }
   }

   private void a(int var1, int var2, Object[] var3) {
      cvs var4 = (cvs)this.MessageDelegator.a(14339, this.GUID, bvd.cXH);
      var4.dT(var1);
      var4.my(var2);
      var4.B(var3);
      this.MessageDelegator.w(var4);
      this.fEt = var1;
   }

   private void aO(int var1, int var2) {
      gcz var3 = (gcz)this.fEu.get(igs.Cq(this.cxa));
      aif var4 = (aif)this.MessageDelegator.a(14342, this.GUID, bvd.cXH);
      var4.dU(1);
      var4.dT(var1);
      var4.dS(var2);
      var4.a(var3);
      this.MessageDelegator.w(var4);
   }

   private void aP(int var1, int var2) {
      aif var3 = (aif)this.MessageDelegator.a(14342, this.GUID, bvd.cXH);
      var3.dU(2);
      var3.dT(var1);
      var3.dV(var2);
      this.MessageDelegator.w(var3);
   }

   public void aJt() {
      aif var1 = (aif)this.MessageDelegator.a(14342, this.GUID, bvd.cXH);
      var1.dU(5);
      var1.dT(this.fEt);
      this.MessageDelegator.w(var1);
   }

   private void b(bdg var1) {
      int var2 = var1.getNewState() >> 8;
      if (var2 == 1) {
         jvn var3 = new jvn();
         if (this.cxa == 0) {
            this.cxa = 3;
         }

         if (this.cxb == 0) {
            this.cxb = 1;
         }

         String var4 = null;
         String var5 = null;
         hcb var6 = (hcb)this.fEr.get(dyd.eKy);
         if (var6 != null) {
            var4 = (String)var6.boc();
         }

         var6 = (hcb)this.fEr.get(dyd.eKz);
         if (var6 != null) {
            var5 = (String)var6.boc();
         }

         if (var4 == null || var4.isEmpty()) {
            hcb var7 = new hcb();
            var7.h(dyd.eKy);
            var7.ai(var3.aa(igs.Cq(this.cxa), igs.Cy(this.cxb)));
            this.fEr.put(dyd.eKy, var7);
         }

         if (var5 == null || var5.isEmpty()) {
            hcb var9 = new hcb();
            var9.h(dyd.eKz);
            var9.ai("QuickStart");
            this.fEr.put(dyd.eKz, var9);
         }

         hcb var10 = new hcb();
         var10.h(dyd.eKG);
         var10.ai("DFLauncherBindstone");
         this.fEr.put(dyd.eKG, var10);
         this.aJs();
      }
   }

   private void c(bdg var1) {
      if (this.cxa == 0) {
         this.cxa = 3;
      }

      int var2 = var1.getNewState() >> 8;
      if (var2 != 2) {
         return;
      }
      this.fEv.px(true);
      int act = var1.getNewState() & 0xFF;
      if (this.cc != null && act >= 6 && act < 6 + DfCharCreate.ORDER.length) {
         // line-up: a race button (kqk) picks that race directly
         int race = DfCharCreate.ORDER[act - 6];
         if (race != this.cxa) {
            this.cxa = race;
            for (int i = 0; i < this.fEw.length; i++) {
               if (this.fEw[i] == race) {
                  this.fEx = i;
               }
            }
            this.aO(var2, this.cxa);
            gcz g = (gcz)this.fEu.get(igs.Cq(this.cxa));
            this.cc.chosen = this.cxa;
            this.cc.glide(this.cc.focus(this.cxa));
            if (hip.ier) {
               kod k = (kod)this.MessageDelegator.a(1805, this.GUID, bvd.cYI);
               k.kFl = 2.5F;
               k.kFk = g.bbZ();
               this.MessageDelegator.w(k);
            }
            this.aJo();
         }
         return;
      }
      switch (act) {
         case 2:
            if (this.fEx > 0) {
               this.fEx--;
               this.cxa = this.fEw[this.fEx];
            } else {
               this.fEx = this.fEw.length - 1;
               this.cxa = this.fEw[this.fEx];
            }

            this.aO(var2, this.cxa);
            gcz var7 = (gcz)this.fEu.get(igs.Cq(this.cxa));
            this.o(var7.bbt(), new jei(var7.bbz()));
            if (hip.ier) {
               kod var8 = (kod)this.MessageDelegator.a(1805, this.GUID, bvd.cYI);
               var8.kFl = 2.5F;
               var8.kFk = var7.bbZ();
               this.MessageDelegator.w(var8);
            }

            this.aJo();
            break;
         case 3:
            if (this.fEx < this.fEw.length - 1) {
               this.fEx++;
               this.cxa = this.fEw[this.fEx];
            } else {
               this.fEx = 0;
               this.cxa = this.fEw[this.fEx];
            }

            this.aO(var2, this.cxa);
            gcz var6 = (gcz)this.fEu.get(igs.Cq(this.cxa));
            this.o(var6.bbt(), new jei(var6.bbz()));
            if (hip.ier) {
               kod var4 = (kod)this.MessageDelegator.a(1805, this.GUID, bvd.cYI);
               var4.kFl = 2.5F;
               var4.kFk = var6.bbZ();
               this.MessageDelegator.w(var4);
            }

            this.aJo();
            break;
         case 4:
            if (this.cxa == 0) {
               return;
            }

            if (this.cxb == 0) {
               this.cxb = 1;
            }

            if (this.cc != null) {
               // line-up: the chosen male walks straight towards the camera while it glides in to him, the other races
               // leave the shot, the female of his race walks in beside him; then the gender screen
               this.cc.chosen = this.cxa;
               this.cc.glide(this.ccStepCam(3));
               for (int i = 0; i < DfCharCreate.ORDER.length; i++) {
                  int r = DfCharCreate.ORDER[i];
                  if (r != this.cxa) {
                     this.cc.place(r, 1, this.cc.hidden(r, 1), 0.55);
                  }
                  if (r != this.cxa) {
                     this.cc.place(r, 2, this.cc.hidden(r, 2), 0.0);
                  }
               }
               this.cc.walk(this.cxa, 1, this.cc.line(this.cxa), this.cc.genderSpot(1), 0.0);
               this.cc.place(this.cxa, 2, this.cc.femaleEntry(), 0.6);
               this.cc.walk(this.cxa, 2, this.cc.femaleEntry(), this.cc.genderSpot(2), 0.65);
               this.cc.after(DfCharCreate.TO_GENDER);
               return;
            }

            this.a(3, 2, new Integer[]{this.cxb, this.cxa});
            gcz var5 = (gcz)this.fEu.get(igs.Cq(this.cxa));
            if (this.cxb == 2) {
               this.o(var5.bbp(), new jei(var5.bbv()));
            } else {
               this.o(var5.bbr(), new jei(var5.bbx()));
            }
            break;
         default:
            break;
      }
   }

   public SFVector3 aJu() {
      gcz var1 = (gcz)this.fEu.get(igs.Cq(this.cxa));
      return var1.bbt();
   }

   private void d(bdg var1) {
      int var2 = var1.getNewState() >> 8;
      if (var2 != 3) {
         return;
      }
      int act = var1.getNewState() & 0xFF;
      if (this.cc != null) {
         if (act == 2 || act == 3 || act == 6 || act == 7) {
            // line-up: Male / Female buttons (6 / 7) or the old toggles (2 / 3); both models stay where they are
            this.cxb = act == 6 ? 1 : act == 7 ? 2 : (this.cxb == 2 ? 1 : 2);
            this.aP(var2, this.cxb);
            this.aJo();
            this.cc.glide(this.cc.gender(this.cxb == 2 ? 1 : -1));   // a slight lean towards the one picked
            return;
         }
         if (act == 4) {
            // the chosen one walks straight to the camera, the other walks out of the shot; then the appearance screen
            int other = this.cxb == 2 ? 1 : 2;
            this.cc.walk(this.cxa, this.cxb, this.cc.genderSpot(this.cxb), this.cc.appearanceSpot(this.cxb), 0.0);
            if (other == 2) {
               this.cc.walkOut(this.cxa, 2, this.cc.genderSpot(2), this.cc.femaleEntry(), 0.0);
            } else {
               this.cc.place(this.cxa, 1, this.cc.hidden(this.cxa, 1), 0.35);
            }
            this.cc.glide(this.ccStepCam(4));
            this.cc.after(DfCharCreate.TO_APPEARANCE);
            return;
         }
         if (act == 5) {
            // Back to the race line: the female walks out, the male walks back into the line, the other races return
            this.cc.walkOut(this.cxa, 2, this.cc.genderSpot(2), this.cc.femaleEntry(), 0.0);
            this.cc.walk(this.cxa, 1, this.cc.genderSpot(1), this.cc.line(this.cxa), 0.0);
            for (int i = 0; i < DfCharCreate.ORDER.length; i++) {
               int r = DfCharCreate.ORDER[i];
               if (r != this.cxa) {
                  this.cc.place(r, 1, this.cc.line(r), 0.35);   // the others are back in the line as the camera pulls out
               }
            }
            this.cc.glide(this.ccStepCam(2));   // Back: the race step's own framing (the overview of the line)
            this.cc.after(DfCharCreate.TO_RACE);
            return;
         }
         return;
      }
      switch (act) {
         case 2:
            if (this.cxb > 1) {
               this.cxb--;
            } else {
               this.cxb = 2;
            }

            this.hI(true);
            this.aP(var2, this.cxb);
            this.aJo();
            break;
         case 3:
            if (this.cxb < 2) {
               this.cxb++;
            } else {
               this.cxb = 1;
            }

            this.hI(true);
            this.aP(var2, this.cxb);
            this.aJo();
            break;
         case 4:
            this.aJv();
            this.rK(3);
            break;
         case 5:
            this.aJv();
            gcz var3 = (gcz)this.fEu.get(igs.Cq(this.cxa));
            this.o(var3.bbt(), new jei(var3.bbz()));
            this.a(2, 3, new Object[]{this.fEu.get(igs.Cq(this.cxa))});
            break;
         default:
            break;
      }
   }

   private void e(bdg var1) {
      SFGUID var2 = null;
      gcz var3 = (gcz)this.fEu.get(igs.Cq(this.cxa));
      if (this.cxb == 2) {
         var2 = var3.bbU();
      } else {
         var2 = var3.bbV();
      }

      int var4 = var1.getNewState() >> 8;
      if (var4 != 4) {
         return;
      }
      switch (var1.getNewState() & 0xFF) {
         case 4:
            this.ccAppearance(false);
            this.rL(var4);
            break;
         case 5:
            this.ccAppearance(false);
            this.aJv();
            if (this.cc != null) {
               // Back to the gender step: walk backwards to the gender spot, the camera pulls back, the other one returns
               int other = this.cxb == 2 ? 1 : 2;
               this.cc.glide(this.ccStepCam(3));   // Back: the gender step's own framing
               this.cc.walk(this.cxa, this.cxb, this.cc.appearanceSpot(this.cxb), this.cc.genderSpot(this.cxb), 0.0);
               if (other == 2) {
                  this.cc.place(this.cxa, 2, this.cc.femaleEntry(), 0.2);
                  this.cc.walk(this.cxa, 2, this.cc.femaleEntry(), this.cc.genderSpot(2), 0.25);
               } else {
                  this.cc.place(this.cxa, 1, this.cc.genderSpot(1), 0.5);
               }
               this.cc.after(DfCharCreate.TO_GENDER);
               break;
            }
            this.hI(false);
            this.a(3, 4, new Integer[]{this.cxb, this.cxa});
            break;
         case 26:
            hcb[] var9 = var1.JF();
            int var10 = 0;
            String var7 = null;
            if (var9 != null && var9[0] != null) {
               var10 = var9[0].bod();
               var7 = (String)var9[0].boc();
            } else {
               return;
            }

            this.a(var7, var10, var2);
            if (this.cc != null) {
               this.cc.zoomTo(1.0);   // a face / hair / beard / accessory edit: close on the face
            }
            break;
         case 40:
            if (this.cc != null) {
               this.cc.zoomTo(0.0);   // the Body view button of cwn
            }
            break;
         case 41:
            if (this.cc != null) {
               this.cc.zoomTo(1.0);   // the Face view button of cwn
            }
            break;
         case 27:
            hcb[] var5 = var1.JF();
            if (var5 != null && var5[0] != null) {
               float var6 = (Float)var5[0].boc();
               this.d(var2, var6);
            }
            break;
         case 29:
            this.b(var1.JF(), var2);
            if (this.cc != null) {
               this.cc.zoomTo(0.0);   // skin tone: the whole body
            }
            break;
         case 30:
            this.a(var1.JF(), var2);
            if (this.cc != null) {
               this.cc.zoomTo(1.0);   // hair colour: the face
            }
            break;
         default:
            break;
      }
   }

   private void a(hcb[] var1, SFGUID var2) {
      hcb var3 = new hcb();
      var3.h(dyd.eKE);
      var3.ai((Double)var1[1].boc());
      this.fEr.put(var3.bod(), var3);
      hwk var4 = (hwk)this.MessageDelegator.a(20738, this.GUID, var2);
      var4.Color = (SFColorRGBA)var1[0].boc();
      var4.RV = 1;
      this.MessageDelegator.w(var4);
   }

   private void b(hcb[] var1, SFGUID var2) {
      hcb var3 = new hcb();
      var3.h(dyd.eKF);
      var3.ai((Double)var1[1].boc());
      this.fEr.put(var3.bod(), var3);
      hwk var4 = (hwk)this.MessageDelegator.a(20738, this.GUID, var2);
      var4.Color = (SFColorRGBA)var1[0].boc();
      var4.RV = 2;
      this.MessageDelegator.w(var4);
   }

   private void aJv() {
      this.fEs = 0.5F;
   }

   private void d(SFGUID var1, float var2) {
      float var3 = var2 - this.fEs;
      this.fEs = var2;
      cs var4 = (cs)this.MessageDelegator.br(var1);
      SFGUID var5 = var4.bq().getGUID();
      bmi var6 = (bmi)this.MessageDelegator.a(1039, this.GUID, var5);
      var6.aDQ = 4;
      var6.Rotation = new jei(new SFVector3(0.0, var3 * Math.PI * 2.0, 0.0));
      this.MessageDelegator.d(var6);
   }

   private void a(String var1, int var2, SFGUID var3) {
      List var4 = null;
      Map var5 = null;
      gcz var6 = (gcz)this.fEu.get(igs.Cq(this.cxa));
      if (this.cxb == 2) {
         var4 = (List)var6.bbn().get(var1);
         var5 = var6.bbG();
      } else {
         var4 = (List)var6.bbo().get(var1);
         var5 = var6.bbH();
      }

      if (var4 == null || var5 == null || var2 < 0 || var2 >= var4.size()) {
         return;
      }

      String var8 = (String)var4.get(var2);
      if (var8.equals("")) {
         Integer var16 = (Integer)var5.get(var1);
         if (var16 != null && var16 >= 0 && var16 < var4.size()) {
            var8 = (String)var4.get(var16);
            int var17 = hsj.bvJ().getType(var8);
            if (var17 > 0) {
               this.b(var17, var3, false);
               var5.put(var1, var2);
            }
         }
      } else {
         var5.put(var1, var2);
         var8 = (String)var4.get(var2);
         int var9 = hsj.bvJ().getType(var8);
         if (var9 > 0) {
            this.b(var9, var3, true);
         }
      }
   }

   private String a(Map var1, Map var2, String var3) {
      List var4 = (List)var1.get(var3);
      Integer var5 = (Integer)var2.get(var3);
      int var6 = var5;
      return (String)var4.get(var6);
   }

   private void b(int var1, SFGUID var2, boolean var3) {
      byte var4 = 3;
      if (!var3) {
         var4 = 4;
      }

      jyo var5 = (jyo)this.MessageDelegator.a(20737, this.GUID, var2);
      var5.ResourceType = var1;
      var5.RV = var4;
      this.MessageDelegator.w(var5);
   }

   private void a(List var1, SFGUID var2) {
      for (Object o : var1) {
         String var4 = (String)o;
         int var5 = hsj.bvJ().getType(var4);
         if (var5 < 0) {
            return;
         }

         this.b(var5, var2, true);
      }
   }

   private void b(Map var1, Map var2) {
      for (Object k : var1.keySet()) {
         String var4 = (String)k;
         if (!((List)var1.get(var4)).isEmpty()) {
            var2.put(var4, -1);
         }
      }
   }

   private void b(List var1, SFGUID var2) {
      for (Object o : var1) {
         String var4 = (String)o;
         int var5 = hsj.bvJ().getType(var4);
         if (var5 <= 0) {
            return;
         }

         jyo var6 = (jyo)this.MessageDelegator.a(20737, this.GUID, var2);
         var6.ResourceType = var5;
         var6.RV = 1;
         this.MessageDelegator.w(var6);
      }
   }

   private void f(bdg var1) {
      int var2 = var1.getNewState() >> 8;
      switch (var1.getNewState() & 0xFF) {
         case 6:
            // the name step's "Check name": the gld's check only, the answer goes to the result line
            if (this.fEr.get(dyd.eKy) == null || this.fEr.get(dyd.eKz) == null) {
               return;
            }
            this.fED++;
            this.fEE.put(this.fED, SFCharacterCreatorManager$NameCheckStates.TO_GO_NEXT_SCREEN);
            this.ccCheckOnly.add(this.fED);
            dib chk = (dib)this.MessageDelegator.a(14343, this.GUID, bvd.cWf);
            chk.bxN = this.fED;
            chk.esh = (String)((hcb)this.fEr.get(dyd.eKy)).boc();
            chk.esi = (String)((hcb)this.fEr.get(dyd.eKz)).boc();
            this.MessageDelegator.d(chk);
            break;
         case 4:
            if (hip.bqA()) {
               if (this.cc != null) {
                  this.ccFinish();
               } else {
                  this.rM(var2);
               }
               return;
            }

            this.fED++;
            this.fEE.put(this.fED, SFCharacterCreatorManager$NameCheckStates.TO_GO_NEXT_SCREEN);
            dib var3 = (dib)this.MessageDelegator.a(14343, this.GUID, bvd.cWf);
            var3.bxN = this.fED;
            String var4 = (String)((hcb)this.fEr.get(dyd.eKy)).boc();
            String var5 = (String)((hcb)this.fEr.get(dyd.eKz)).boc();
            var3.esh = var4;
            var3.esi = var5;
            this.MessageDelegator.d(var3);
            break;
         case 5:
            this.rK(var2);
            if (this.cc != null) {
               this.ccAppearance(true);
               this.cc.glide(this.ccStepCam(4));   // Back from the name: the appearance step's own framing (the body shot)
            }
            break;
         default:
            break;
      }
   }

   private void g(bdg var1) {
      int var2 = var1.getNewState() >> 8;
      switch (var1.getNewState() & 0xFF) {
         case 4:
            this.b(var1.JF());
            this.aJs();
            break;
         case 5:
            this.rL(var2);
            break;
         default:
            break;
      }
   }

   private void b(hcb[] var1) {
      if (var1 != null) {
         for (int var2 = 0; var2 < var1.length; var2++) {
            hcb var3 = var1[var2];
            if (var3 != null) {
               if (var3.bod().equals(dyd.eKG)) {
                  this.fEr.put(var3.bod(), var3);
               }
            }
         }
      }
   }

   private void hI(boolean var1) {
      if (var1) {
         this.aP(3, this.cxb);
      }

      gcz var2 = (gcz)this.fEu.get(igs.Cq(this.cxa));
      if (this.cxb == 2) {
         this.o(var2.bbp(), new jei(var2.bbv()));
      } else {
         this.o(var2.bbr(), new jei(var2.bbx()));
      }
   }

   private void aJw() {
      gcz var1 = (gcz)this.fEu.get(igs.Cq(this.cxa));
      if (this.cxb == 2) {
         this.o(var1.bbq(), new jei(var1.bbw()));
      } else {
         this.o(var1.bbs(), new jei(var1.bby()));
      }
   }

   private void rK(int var1) {
      Map var2 = null;
      Map var3 = null;
      ArrayList var4 = kvs.cgy();
      gcz var5 = (gcz)this.fEu.get(igs.Cq(this.cxa));
      if (this.cxb == 2) {
         var2 = var5.bbn();
         var3 = var5.bbG();
      } else {
         var2 = var5.bbo();
         var3 = var5.bbH();
      }

      SFCharacterCreatorStateConstants$Features[] feats = SFCharacterCreatorStateConstants$Features.values();
      for (int fi = 0; fi < feats.length; fi++) {
         SFCharacterCreatorStateConstants$Features var9 = feats[fi];
         String var10 = var9.getName();
         List var11 = (List)var2.get(var10);
         if (var11 != null) {
            this.a(var11, var4, var9, (Integer)var3.get(var10));
         }
      }

      Object[] var14 = new Object[var4.size() + 1];
      var14[0] = new Integer(this.cxa);
      int var15 = 1;

      for (Object o : var4) {
         var14[var15] = (ach)o;
         var15++;
      }

      this.aJw();
      this.a(4, var1, var14);
   }

   private void a(List var1, List var2, SFCharacterCreatorStateConstants$Features var3, Integer var4) {
      ach var5 = null;
      if (var1 != null && !var1.isEmpty() && var4 != null) {
         if (var4 < 0) {
            var4 = 0;
         }

         var5 = new ach();
         var5.setDisplayName(var3.getHumanReadableName());
         var5.bs(var3.getName());
         var5.cX(0);
         var5.cY(0);
         var5.da(var4);
         var5.cZ(var1.size() - 1);
         var2.add(var5);
      }
   }

   private void rL(int var1) {
      if (this.cc != null) {
         this.cc.glide(this.ccStepCam(5));   // the name step: the whole character, centred, above the name panel
      }
      Object[] var2 = new Object[4];
      hcb var3 = (hcb)this.fEr.get(dyd.eKy);
      if (var3 == null) {
         var3 = new hcb();
         var3.h(dyd.eKy);
         var3.ai("");
      }

      var2[0] = var3;
      var3 = (hcb)this.fEr.get(dyd.eKz);
      if (var3 == null) {
         var3 = new hcb();
         var3.h(dyd.eKz);
         var3.ai("");
      }

      var2[1] = var3;
      var2[2] = new Integer(this.cxb);
      var2[3] = new Integer(this.cxa);
      this.a(5, var1, var2);
   }

   private void rM(int var1) {
      Object[] var2 = null;
      gcz var3 = (gcz)this.fEu.get(igs.Cq(this.cxa));
      SFStartingTownConfig var4 = var3.bbW();
      var2 = new Object[]{var4, null};
      hcb var5 = (hcb)this.fEr.get(dyd.eKG);
      Integer var6 = null;
      String var7 = null;
      if (var5 != null) {
         var7 = (String)var5.boc();
      }

      if (var7 != null) {
         for (Object o : var4.Bindstones) {
            SFCharacterCreatorBindstoneLocation var9 = (SFCharacterCreatorBindstoneLocation)o;
            if (var9.getBindstoneName().equals(var7)) {
               var6 = var4.Bindstones.indexOf(var9);
            }
         }
      } else {
         int var11 = var4.Bindstones.size();
         int var12 = new Random().nextInt(var11);
         var6 = new Integer(var12);
      }

      if (var6 == null) {
         var6 = new Integer(0);
      }
      var2[1] = var6;
      this.a(9, var1, var2);
   }

   // ------------------------------------------------------------------ line-up helpers (DfCharCreate)

   /** after the name check: no village step any more - the sheet gets the race's first village as a valid placeholder (the
    *  server starts every new character at its race's capital) and the character is created at once */
   private void ccFinish() {
      try {
         gcz g = (gcz)this.fEu.get(igs.Cq(this.cxa));
         SFStartingTownConfig towns = g.bbW();
         String stone = "";
         if (towns != null && towns.Bindstones != null && !towns.Bindstones.isEmpty()) {
            stone = ((SFCharacterCreatorBindstoneLocation)towns.Bindstones.get(0)).getBindstoneName();
         }
         hcb b = new hcb();
         b.h(dyd.eKG);
         b.ai(stone);
         this.fEr.put(dyd.eKG, b);
      } catch (RuntimeException e) {
         dkh.c(4, "DfCharCreate", "start village placeholder: " + e);
      }
      this.aJs();
   }

   /** the mesh object (igg) of a race / gender model, null while it is not loaded yet */
   private SFGUID ccMesh(int race, int gender) {
      gcz g = (gcz)this.fEu.get(igs.Cq(race));
      if (g == null) {
         return null;
      }
      SFGUID csGuid = gender == 2 ? g.bbU() : g.bbV();
      if (csGuid == null) {
         return null;
      }
      Object o = this.MessageDelegator.br(csGuid);
      if (!(o instanceof cs) || ((cs)o).bq() == null) {
         return null;
      }
      return ((cs)o).bq().getGUID();
   }

   /** puts a model at a position at once, facing the camera */
   private void ccPlace(int race, int gender, SFVector3 pos) {
      this.ccSet(race, gender, pos, this.cc.faceYaw());
   }

   private void ccSet(int race, int gender, SFVector3 pos, double yaw) {
      SFGUID mesh = this.ccMesh(race, gender);
      if (mesh == null) {
         return;
      }
      bmi m = (bmi)this.MessageDelegator.a(1039, this.GUID, mesh);
      m.aDQ = 3;
      m.Position = new SFVector3(pos);
      m.Rotation = new jei(new SFVector3(0.0, yaw, 0.0));
      this.MessageDelegator.d(m);
   }

   /** plays an animation state of the model (7425 animation start, as wildlife does: normal_walk_forward, normal_idle, ...) */
   private void ccAnim(int race, int gender, String state) {
      SFGUID mesh = this.ccMesh(race, gender);
      if (mesh == null) {
         return;
      }
      int id = byg.eL(state);
      if (id <= 0) {
         return;
      }
      jgp m = (jgp)this.MessageDelegator.a(7425, this.GUID, mesh);
      m.jzv = id;
      m.abQ = 0.0F;
      this.MessageDelegator.w(m);
   }

   /** the one framing of each creator step, used going forward AND back (2 race line overview, 3 gender pair, 4 body shot,
    *  5 name), so Back always lands exactly where that step was entered */
   private DfCharCreate.Cam ccStepCam(int step) {
      if (step == 2) {
         return this.cc.overview();
      }
      if (step == 3) {
         return this.cc.gender(0);
      }
      if (step == 4) {
         return this.cc.body(this.cxb);
      }
      return this.cc.nameCam(this.cxb);
   }

   /** a step's screen opens: make sure the camera ends on that step's framing (also after a face close-up or a lean) */
   private void ccSettle(int step) {
      DfCharCreate.Cam want = this.ccStepCam(step);
      DfCharCreate.Cam to = this.cc.camTo;
      if (to == null || Math.abs(to.pos.x - want.pos.x) + Math.abs(to.pos.y - want.pos.y) + Math.abs(to.pos.z - want.pos.z) > 0.01
            || Math.abs(to.yaw - want.yaw) + Math.abs(to.pitch - want.pitch) > 0.001) {
         this.cc.glide(want);
      }
   }

   /** the appearance step starts (true) or ends (false): the drag spin and the wheel zoom apply only while it shows; both
    *  start from the step's framing (zoom 0 = the body shot, the model facing the camera) */
   private void ccAppearance(boolean on) {
      if (this.cc == null) {
         return;
      }
      this.cc.resetView();
      this.cc.gender = this.cxb;
      this.cc.appearance = on;
      if (!on) {
         this.cc.spinShown = 0.0;
      }
   }

   /** eases the model's shown spin towards the dragged one (only while nothing walks) */
   private void ccSpinTick() {
      if (!this.cc.moves.isEmpty()) {
         return;
      }
      double d = this.cc.spin - this.cc.spinShown;
      if (Math.abs(d) < 1e-4) {
         return;
      }
      this.cc.spinShown = Math.abs(d) < 0.002 ? this.cc.spin : this.cc.spinShown + d * 0.25;
      this.ccSet(this.cxa, this.cxb, this.cc.appearanceSpot(this.cxb), this.cc.faceYaw() + this.cc.spinShown);
   }

   /** the creator camera's pose (fhv 2049 position + rotation, as the game's camera object sends it) */
   private void ccCamSend(DfCharCreate.Cam c) {
      fhv m = (fhv)this.MessageDelegator.ef(2049);
      m.i(this.GUID);
      m.ba(bvd.cyr);
      m.qT(12);
      m.setPosition(new SFVector3(c.pos));
      m.setRotation(new jei((float)c.q[0], (float)c.q[1], (float)c.q[2], (float)c.q[3]));
      this.MessageDelegator.a(m);
   }

   /** every tick: the camera glide, the walks; when the last walk ends, the screen it leads to */
   private void ccTick() {
      if (this.ccDone) {
         return;
      }
      try {
         DfCharCreate.Cam cam = this.cc.camTick();
         long now = System.nanoTime();
         if (cam == null && this.cc.camNow != null && now - this.ccLastCamSend > 250000000L) {
            cam = this.cc.camNow;   // hold the pose (nothing else may move the creator camera)
         }
         if (cam != null) {
            this.ccCamSend(cam);
            this.ccLastCamSend = now;
         }
         if (this.cc.camArrived) {
            this.cc.camArrived = false;
            if (this.fEv != null && this.fEv.crW()) {
               this.aJt();   // the game's "camera arrived" (enables the Back / Next of the original screens)
            }
         }
         this.ccSpinTick();
         for (Iterator it = this.cc.moves.iterator(); it.hasNext(); ) {
            DfCharCreate.Move mv = (DfCharCreate.Move)it.next();
            double t = mv.progress();
            if (t < 0) {
               continue;
            }
            if (!mv.started && mv.walking()) {
               mv.started = true;
               this.ccAnim(mv.race, mv.gender, mv.anim);
            }
            if (mv.started && !mv.idleSent && mv.walked()) {
               mv.idleSent = true;
               this.ccAnim(mv.race, mv.gender, "normal_idle");
            }
            this.ccSet(mv.race, mv.gender, mv.pos(), mv.yaw());
            if (t >= 1.0) {
               if (mv.started && !mv.idleSent) {
                  this.ccAnim(mv.race, mv.gender, "normal_idle");
               }
               if (mv.hideAtEnd != null) {
                  this.ccPlace(mv.race, mv.gender, mv.hideAtEnd);
               }
               it.remove();
            }
         }
         if (!this.cc.moves.isEmpty() || this.cc.next == 0) {
            return;
         }
         int next = this.cc.next;
         this.cc.next = 0;
         if (next == DfCharCreate.TO_GENDER) {
            this.ccSettle(3);
            this.a(3, 2, new Integer[]{this.cxb, this.cxa});
         } else if (next == DfCharCreate.TO_APPEARANCE) {
            this.aJv();
            this.rK(3);
            this.ccAppearance(true);
            this.ccSettle(4);
         } else if (next == DfCharCreate.TO_RACE) {
            this.ccSettle(2);
            for (int i = 0; i < DfCharCreate.ORDER.length; i++) {
               int r = DfCharCreate.ORDER[i];
               this.ccPlace(r, 1, this.cc.line(r));
            }
            this.a(2, 3, new Object[]{this.fEu.get(igs.Cq(this.cxa))});
         }
      } catch (RuntimeException e) {
         dkh.c(4, "DfCharCreate", "creator tick failed: " + e);
         this.cc.moves.clear();
         this.cc.next = 0;
      }
   }
}
