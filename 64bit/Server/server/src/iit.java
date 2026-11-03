/*
 * [city conquest 2026-11-01, Research/Notes/SIEGE_HOUSING_TEST_2026-11-01.md] SERVER-SIDE override of iit (SFClanConquestManager, one
 * per clan). Source: Research/Decompiles/java_1048debug_vf_plain/iit.java (Vineflower). Two edits, marked "conquest wager":
 *  1. CN (store the wager when the attack starts, stage 3): an attacker that owns a city (jgg.jza) pays NO gold (jgg.a(aru) takes the
 *     20,000+ from the vault only for a clan without a city), yet 1.0 stored the full amount; the next server start (bEU -> bE) then
 *     credited it to the vault: free gold. Now such a clan stores only the siege stone / shard part (jgg.jzd).
 *  2. safety net: doTick deletes the clan_wager row (bET) as soon as no challenge runs. The won path already deletes it (seen in the
 *     test); [2026-11-01 second pass] jgg.uH / bPH also delete it on every end path, so this is only a second safety net (harmless).
 *  3. bE pays a fetched row back only once per stored wager: the start-up fetch and the restore of a stage 3/4 challenge both send the
 *     SELECT (seen in the restart test, 0.8 s apart, the DELETE came first that time); if both answers came first it paid twice.
 *  Seen in the private test: a clan_wager row of 30000 for a clan that owned a city and paid nothing. Everything else is the original code.
 */
import java.util.ArrayList;
import spenefett.gamelogic.message.SFMessageBase;
import spenefett.middlewaremessage.SFMiddlewareMessage;
import spenefett.util.SFGUID;
import spenefett.util.SFGameTime;

public class iit extends esw {
   private final asd jM;
   private jgg iTg = null;
   private aez iTh = null;
   protected boolean iTi = false;
   private int jV = 1;
   private static final int iTj = 1;
   private static final int iTk = 2;
   private static final int iTl = 3;
   protected static final int iTm = 1;
   protected static final int iTn = 2;
   public static double iTo = 14400.0;
   public static double iTp = 7200.0;
   public static double iTq = 86400.0;
   public static final double iTr = 1.0;
   public static final double iTs = 3600.0;
   public static final double iTt = 7200.0;
   public static final double iTu = 3600.0;
   public static final double iTv = 79200.0;
   public static final double iTw = 0.5;
   public static final boolean iTx = false;
   public static int iTy = 3;
   public static float iTz = 100.0F;
   public static float iTA = 750.0F;
   private double iTB = -3.14496E7;
   public static final int iTC = 20000;
   private boolean iTD = false;
   private double iTE = 0.0;

   public iit(asd var1) {
      this.jM = var1;
      this.iTg = new jgg(this.jM, this);
      this.iTh = new aez(this.jM, this);
   }

   @Override
   public void initialize() {
      this.iTg.setGUID(this.MessageDelegator.DT());
      this.iTh.setGUID(this.MessageDelegator.DT());
      this.MessageDelegator.a(this.iTg);
      this.MessageDelegator.a(this.iTh);
      super.initialize();
   }

   private boolean wagerStored = false;   // conquest wager: a clan_wager row of a running challenge exists

   public void doTick(SFGameTime var1) {
      this.iTg.doTick(var1);
      this.iTh.doTick(var1);
      if (!this.iTD && ezt.aLm().aLn()) {
         this.bEU();
         this.iTD = true;
      }

      if (this.wagerStored && !this.iTg.uI()) {   // conquest wager: the challenge ended (won, lost, timed out, aborted)
         this.wagerStored = false;
         this.bET();
      }
   }

   @Override
   public void receiveMessage(SFMessageBase var1) {
      switch (var1.caC()) {
         case 7179:
            this.iTg.receiveMessage(var1);
            break;
         case 17417:
         case 17428:
         case 17430:
            this.iTg.receiveMessage(var1);
            break;
         case 19969:
            this.iTg.receiveMessage(var1);
            break;
         case 19971:
            this.iTh.receiveMessage(var1);
            break;
         case 19973:
            this.iTg.receiveMessage(var1);
            this.iTh.receiveMessage(var1);
            break;
         case 19974:
            this.iTg.receiveMessage(var1);
            this.iTh.receiveMessage(var1);
            break;
         case 19976:
            this.iTg.receiveMessage(var1);
            break;
         case 19977:
            this.iTh.receiveMessage(var1);
            break;
         case 19980:
            this.iTg.receiveMessage(var1);
            break;
         case 19981:
         case 19983:
            this.iTg.receiveMessage(var1);
            break;
         case 19985:
            this.iTh.receiveMessage(var1);
            break;
         case 19986:
         case 19987:
         case 19988:
            this.iTh.receiveMessage(var1);
            break;
         case 19989:
            this.iTg.receiveMessage(var1);
            break;
         case 19991:
            this.iTh.receiveMessage(var1);
            break;
         case 19992:
            this.iTg.receiveMessage(var1);
            break;
         case 19993:
            this.iTh.receiveMessage(var1);
            break;
         case 19994:
            if (!this.uI()) {
               aju var2 = (aju)this.MessageDelegator.a(19995, this.GUID, var1.cC());
               var2.aM(1);
               this.MessageDelegator.w(var2);
            } else {
               if (this.iTg.uI()) {
                  this.iTg.receiveMessage(var1);
               }

               if (this.iTh.uI()) {
                  this.iTh.receiveMessage(var1);
               }
            }
            break;
         default:
            super.receiveMessage(var1);
      }
   }

   protected void w(SFGUID var1, boolean var2) {
      assert var1 != null;
      iki var3 = (iki)this.MessageDelegator.a(18698, this.getGUID(), var1);
      var3.ai(this.jM.getGUID());
      var3.cb(var2);
      this.MessageDelegator.w(var3);
   }

   protected void x(SFGUID var1, boolean var2) {
      assert var1 != null;
      cab var3 = (cab)this.MessageDelegator.a(18732, this.getGUID(), var1);
      var3.L = this.jM.getGUID();
      var3.dsm = var2;
      this.MessageDelegator.w(var3);
   }

   protected void a(SFGUID var1, bxt var2, boolean var3) {
      assert var1 != null;
      assert var2 != null;
      hho var4 = (hho)this.MessageDelegator.a(19978, this.jM.getGUID(), var1);
      var4.hYq = var3;
      SFGUID var5 = bvd.f(bvd.cXg, var2.uD(), var2.YO().getObjectSpaceGUID());
      SFGUID[] var6 = new SFGUID[]{var5};
      var4.hYr = var6;
      this.MessageDelegator.w(var4);
   }

   protected void y(SFGUID var1, boolean var2) {
      if (var1 != null) {
         ArrayList var3 = kvs.Il(this.jM.CS());

         for (Object var5o : this.jM.Dc().values()) { bxt var5 = (bxt)var5o;
            if (var5.uC()) {
               SFGUID var6 = bvd.f(bvd.cXg, var5.uD(), var5.YO().getObjectSpaceGUID());
               var3.add(var6);
            }
         }

         if (!var3.isEmpty()) {
            SFGUID[] var7 = new SFGUID[var3.size()];
            var3.toArray(var7);
            hho var8 = (hho)this.MessageDelegator.a(19978, this.jM.getGUID(), var1);
            var8.hYq = var2;
            var8.hYr = var7;
            this.MessageDelegator.w(var8);
         }
      }
   }

   @Override
   public void receiveMiddlewareMessage(SFMiddlewareMessage var1) {
      switch (var1.getMessageType()) {
         case 260:
            this.j((ekn)var1);
            break;
         default:
            super.receiveMiddlewareMessage(var1);
      }
   }

   private void j(ekn var1) {
      switch (var1.getContext()) {
         case 1:
            if (var1.aDP() == null) {
               dkh.c(5, "SFClanConquestManager", this.getGUID() + " handleMiddlewareSQLResultMessage(): Store wager SQLResult is null");
               this.CO(-1);
               assert false;
               return;
            }

            hsy var5 = var1.aDP();
            if (var5.getErrorCode() != 0) {
               this.CO(var5.getErrorCode());
               return;
            }

            if (var5.bxc() != 1) {
               dkh.c(5, "SFClanConquestManager", this.getGUID() + " handleMiddlewareSQLResultMessage(): Store wager rows affected: " + var5.bxc());
               this.CO(-1);
               return;
            }

            this.CO(0);
            break;
         case 2:
            if (var1.aDP() == null) {
               dkh.c(5, "SFClanConquestManager", this.getGUID() + " handleMiddlewareSQLResultMessage(): Remove wager SQLResult is null");
               this.c(false, -1);
               assert false;
               return;
            }

            hsy var4 = var1.aDP();
            if (var4.getErrorCode() != 0) {
               this.c(false, var4.getErrorCode());
               return;
            }

            if (var4.bxc() == 0) {
               this.c(false, 0);
            } else if (var4.bxc() == 1) {
               this.c(true, 0);
            } else {
               dkh.c(5, "SFClanConquestManager", this.getGUID() + " handleMiddlewareSQLResultMessage(): Remove wager rows affected: " + var4.bxc());
               this.c(true, -1);
            }
            break;
         case 3:
            if (var1.aDP() == null) {
               dkh.c(5, "SFClanConquestManager", this.getGUID() + " handleMiddlewareSQLResultMessage(): Fetch wager SQLResult is null");
               this.bE(0, -1);
               assert false;
               return;
            }

            hsy var2 = var1.aDP();
            if (var2.getErrorCode() != 0) {
               this.bE(0, var2.getErrorCode());
               return;
            }

            if (var2.bxb() == null) {
               dkh.c(5, "SFClanConquestManager", this.getGUID() + " handleMiddlewareSQLResultMessage(): Fetch wager SQLResult has no rows");
               this.bE(0, -1);
               return;
            }

            if (var2.bxa() == null) {
               dkh.c(5, "SFClanConquestManager", this.getGUID() + " handleMiddlewareSQLResultMessage(): Fetch wager SQLResult has no columns");
               this.bE(0, -1);
               return;
            }

            if (var2.bxb().length == 0) {
               this.bE(0, 0);
               return;
            }

            if (var2.bxb().length > 1) {
               dkh.c(
                  5,
                  "SFClanConquestManager",
                  this.getGUID() + " handleMiddlewareSQLResultMessage(): Fetch wager SQLResult has multiple rows: " + var2.bxb().length
               );
               this.bE(0, -1);
               return;
            }

            if (var2.bxa()[0].getType() != 0) {
               dkh.c(
                  5,
                  "SFClanConquestManager",
                  "handleMiddlewareSQLResultMessage(): Fetch wager SQLResult has incorrect column types: " + var2.bxa()[0].getType()
               );
               this.bE(0, -1);
               return;
            }

            cwa var3 = (cwa)var2.bxb()[0].bqM()[0];
            this.bE(var3.getValue(), 0);
      }
   }

   protected final void CN(int var1) {
      try {   // conquest wager: a clan with a city paid no gold - only the siege stone / shard part is at stake
         java.lang.reflect.Field za = jgg.class.getDeclaredField("jza");
         java.lang.reflect.Field zd = jgg.class.getDeclaredField("jzd");
         za.setAccessible(true);
         zd.setAccessible(true);
         if (za.getBoolean(this.iTg)) {
            var1 = zd.getInt(this.iTg);
         }
      } catch (Exception var5) {
         dkh.c(5, "SFClanConquestManager", "storeWager(): " + var5);
      }

      this.wagerStored = true;
      this.wagerRefunded = false;   // a new wager row: it may be paid back once again
      String var2 = "REPLACE INTO clan_wager(GameID, WorldID, ClanID, Amount, TS) VALUES("
         + hip.bba
         + ", "
         + hip.bbb
         + ", "
         + this.jM.getGUID().getGUID()
         + ", "
         + var1
         + ", NOW())";
      bck var3 = (bck)this.MessageDelegator.b(259, this.getGUID(), bvd.cUx);
      var3.dw("Darkfall");
      var3.setContext(1);
      var3.dx(var2);
      this.MessageDelegator.b(var3);
   }

   protected final void bET() {
      String var1 = "DELETE FROM clan_wager WHERE GameID=" + hip.bba + " AND WorldID=" + hip.bbb + " AND ClanID = " + this.jM.getGUID().getGUID();
      bck var2 = (bck)this.MessageDelegator.b(259, this.getGUID(), bvd.cUx);
      var2.dw("Darkfall");
      var2.setContext(2);
      var2.dx(var1);
      this.MessageDelegator.b(var2);
   }

   protected final void bEU() {
      String var1 = "SELECT Amount, TS from clan_wager WHERE GameID=" + hip.bba + " AND WorldID=" + hip.bbb + " AND ClanID=" + this.jM.getGUID().getGUID();
      bck var2 = (bck)this.MessageDelegator.b(259, this.getGUID(), bvd.cUx);
      var2.dw("Darkfall_Read");
      var2.setContext(3);
      var2.dx(var1);
      this.MessageDelegator.b(var2);
   }

   private final void CO(int var1) {
      if (var1 != 0) {
         dkh.c(5, "SFClanConquestManager", "wagerStored() ClanGUID: " + this.jM.getGUID() + "ErrorCode: " + var1);
      }
   }

   private final void c(boolean var1, int var2) {
      if (var2 != 0) {
         dkh.c(5, "SFClanConquestManager", "wagerRemoved() ClanGUID: " + this.jM.getGUID() + "ErrorCode: " + var2);
      }
   }

   private boolean wagerRefunded = false;   // conquest wager: a stored row was paid back in this server run (see bE)

   private final void bE(int var1, int var2) {
      if (var2 == 0 && var1 > 0 && this.wagerRefunded) {
         // conquest wager: the start-up fetch (doTick) and the restore of a stage 3/4 challenge (jgg.b(lwd)) both send this SELECT;
         // when both answers come back before the DELETE of the first one, 1.0 paid the wager twice
         dkh.c(5, "SFClanConquestManager", "wagerFetched() ClanGUID: " + this.jM.getGUID() + " wager " + var1 + " already paid back, second fetch ignored");
         this.bET();
         return;
      }

      if (var2 == 0 && var1 > 0) {
         this.wagerRefunded = true;
         this.bET();
         this.jM.y(lft.las, var1);
         jot[] var3 = new jot[]{new jot(lft.las, var1, true)};
         aaa var4 = (aaa)this.MessageDelegator.a(3585, this.getGUID(), bvd.cZm);
         var4.L = this.jM.getGUID();
         var4.ObjectType = 4;
         var4.abF = var3;
         var4.L = this.jM.getGUID();
         this.MessageDelegator.w(var4);
      }

      if (var2 != 0) {
         dkh.c(5, "SFClanConquestManager", "wagerFetched() ClanGUID: " + this.jM.getGUID() + "ErrorCode: " + var2);
      }
   }

   public void bU(SFGUID var1) {
      this.iTg.bU(var1);
   }

   public void bd(SFGUID var1) {
      this.iTh.bd(var1);
   }

   public static void bo(double var0) {
      iTo = var0;
   }

   public static double bEV() {
      return iTp;
   }

   public static void bp(double var0) {
      iTp = var0;
   }

   public void c(bxt var1) {
      this.iTg.c(var1);
      this.iTh.c(var1);
   }

   public void d(bxt var1) {
      this.iTg.d(var1);
      this.iTh.d(var1);
   }

   public void a(bxt var1) {
      this.iTg.a(var1);
      this.iTh.a(var1);
   }

   public void be(SFGUID var1) {
      this.iTg.be(var1);
      this.iTh.be(var1);
   }

   public void ee() {
      this.iTg.ee();
      this.iTh.ee();
   }

   protected boolean uI() {
      return this.iTg.uI() || this.iTh.uI();
   }

   public boolean jX(SFGUID var1) {
      boolean var2 = false;

      for (Object var4o : this.jM.Da().Qp()) { SFGUID var4 = (SFGUID)var4o;
         if (var4.equals(var1)) {
            var2 = true;
            break;
         }
      }

      return var2 && (this.iTg.bPQ() || this.iTh.bf(var1));
   }

   public final double bEW() {
      return this.iTB;
   }

   public final void bq(double var1) {
      this.iTB = var1;
   }

   public final double bEX() {
      return this.iTE;
   }

   public final void br(double var1) {
      this.iTE = var1;
   }

   public void a(lwd var1) {
      if (!hip.bqA()) {
         this.iTg.a(var1);
      }
   }

   public boolean kl(SFGUID var1) {
      return this.iTg.kl(var1) || this.iTh.kl(var1);
   }
}
