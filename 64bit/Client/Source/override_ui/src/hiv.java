// override_ui: copied from Source/java_merged/hiv.java (SFTargetingManager, client) 2026-10-23; one edit marked "auto tool":
// F (a_Use, iY) at a harvestable node within the use range asks DfUiAutoTool first - with the node's tool in the hands or
// the backpack it equips / draws it and starts the harvest; without one the original F below runs unchanged.
// "audit3 L2-13" (2026-10-27): the line-sweep response's per-hit refusal lines are logged at most once a second per
// reason (dfSensorLog), and a hit with an invalid ResourceType clears the target like an empty hit array (ilE.DL()).
// "static owner" (2026-10-31): a line-sweep hit with owner 0 (the x64 native's static level objects) gets the RESERVED owner
// the original engine reports, so atl.DK() makes it a static target again (bank chest F / G).
// "use range" (2026-10-31): F / G accept the hit distance the game's own in-range flag uses (atl.DO: 10.5 m from the camera in
// third person, 5.5 m in first person) instead of 5.5 m always, and log one DfUse line per press (why nothing happened + hits).
// "camera inside" (2026-10-31): a dynamic line-sweep hit at <= 5 cm (the third-person camera eye inside a client-side prop's
// spheres) is dropped before the target is chosen, so it no longer hides the bank / station behind it.
// "no ground use" (2026-11-01): a static r_Terrain hit (ground / walls) ends the hit list and a static hit the game marks as
// not usable (lft.Ks false, e.g. r_Generic Prop) is skipped, so F / G never start a use on bare ground.
/*
 * Decompiled with CFR 0.152.
 */
import spenefett.gamelogic.message.SFMessageBase;
import spenefett.response.SFResponseBase;
import spenefett.util.SFGUID;
import spenefett.util.SFVector3;

public class hiv
extends esw {
    public static final float ilz = 5.5f;
    public static final float ilA = 10.5f;
    private final jhk aaM;
    private SFGUID OB = null;
    private SFGUID ilB = null;
    private SFGUID ilC = null;
    private SFVector3 DeltaPos = null;
    private SFVector3 dee = new SFVector3(0.0f, 0.0f, 0.0f);
    private SFVector3 StartDirection = new SFVector3(0.0f, 0.0f, 1.0f);
    private SFGUID[] glU = null;
    private boolean ilD = true;
    private atl ilE = null;

    public hiv(jhk jhk2) {
        this.aaM = jhk2;
    }

    public SFGUID ado() {
        return this.OB;
    }

    public void ar(SFGUID sFGUID) {
        assert (this.OB == null);
        if (sFGUID == null) {
            dkh.c(5, "SFTargetingManager", "setPlayerObjectGUID() ObjectGUID is null.");
            return;
        }
        this.OB = sFGUID;
    }

    public void iV(SFGUID sFGUID) {
        assert (this.OB != null);
        if (sFGUID == null) {
            dkh.c(5, "SFTargetingManager", "replacePlayerObjectGUID() ObjectGUID is null.");
            return;
        }
        this.OB = sFGUID;
    }

    public void iW(SFGUID sFGUID) {
        this.ilB = sFGUID;
        if (hip.bqA()) {
            if (hip.ieg && hip.ieh) {
                this.glU = new SFGUID[3];
                this.glU[0] = this.ilB;
                this.glU[1] = this.bqP();
                this.glU[2] = bvd.i(this.ilB, 7000);
            } else if (hip.ieg) {
                this.glU = null;
            } else if (hip.ieh) {
                this.glU = new SFGUID[2];
                this.glU[0] = this.ilB;
                this.glU[1] = this.bqP();
            }
        } else {
            this.glU = new SFGUID[1];
            this.glU[0] = this.ilB;
        }
    }

    public void setDeltaPos(SFVector3 sFVector3) {
        this.DeltaPos = sFVector3;
    }

    public void setStartDirection(SFVector3 sFVector3) {
        this.StartDirection = sFVector3;
    }

    public atl bqN() {
        return this.ilE;
    }

    @Override
    public void initialize() {
        super.initialize();
        this.ilC = this.MessageDelegator.DT();
        this.ilE = new atl();
        this.ilE.setGUID(this.MessageDelegator.DT());
        this.MessageDelegator.a(this.ilE);
    }

    public void b(cxo cxo2) {
        if (this.ilE.DI() == null) {
            return;
        }
        if (cxo2.cKV.equalsObjectSpace(this.ilE.DI())) {
            this.ilE.a(cxo2);
        }
    }

    @Override
    public void receiveMessage(SFMessageBase sFMessageBase) {
        switch (sFMessageBase.caC()) {
            case 4632: {
                this.a((brw)sFMessageBase);
                break;
            }
            default: {
                super.receiveMessage(sFMessageBase);
            }
        }
    }

    @Override
    public void receiveResponse(SFResponseBase sFResponseBase) {
        switch (sFResponseBase.azW()) {
            case 512: {
                this.a((fwe)sFResponseBase);
                break;
            }
            case 517: {
                this.a((bxg)sFResponseBase);
                break;
            }
            default: {
                super.receiveResponse(sFResponseBase);
            }
        }
    }

    public void iX(SFGUID sFGUID) {
        assert (this.OB != null);
        cyv cyv2 = this.ilE.DK();
        if (knm.kCh) {
            cyv2 = this.bqO();
        }
        if (cyv2 == null) {
            dfUseLog("G", "no target under the crosshair", null);
            return;
        }
        if (cyv2.aau == null) {
            dfUseLog("G", "target without a physical object (aau null)", cyv2);
            return;
        }
        if (cyv2.eQ == null) {
            return;
        }
        if (cyv2.ResourceType <= 0) {
            return;
        }
        if (cyv2.Position == null) {
            return;
        }
        if (cyv2.lB > this.dfUseRange()) {   // [use range 2026-10-31] third person: the game's own in-range rule (atl.DO)
            dfUseLog("G", "out of use range (" + cyv2.lB + " m from the camera, limit " + this.dfUseRange() + ")", cyv2);
            return;
        }
        dfUseLog("G", "use", cyv2);
        this.b(sFGUID, cyv2.eQ, cyv2.aau, cyv2.ResourceType);
    }

    public void iY(SFGUID sFGUID) {
        cyv cyv2 = this.ilE.DK();
        if (knm.kCh) {
            cyv2 = this.bqO();
        }
        if (cyv2 == null) {
            dfUseLog("F", "no target under the crosshair", null);
            return;
        }
        if (cyv2.aau == null) {
            dfUseLog("F", "target without a physical object (aau null)", cyv2);
            return;
        }
        if (cyv2.eQ == null) {
            return;
        }
        if (cyv2.ResourceType <= 0) {
            return;
        }
        if (cyv2.Position == null) {
            return;
        }
        if (cyv2.lB > this.dfUseRange()) {   // [use range 2026-10-31] third person: the game's own in-range rule (atl.DO)
            dfUseLog("F", "out of use range (" + cyv2.lB + " m from the camera, limit " + this.dfUseRange() + ")", cyv2);
            return;
        }
        dfUseLog("F", "use", cyv2);
        if (DfUiAutoTool.want(this, this.aaM.bPW().dy(), cyv2.ResourceType)) {   // auto tool: tool from the hands / backpack, then harvest
            return;
        }
        int n2 = cyv2.ResourceType == mcj.lKu ? arc.cJH : arc.aQL;
        cgs cgs2 = (cgs)this.MessageDelegator.a(4617, this.GUID, sFGUID);
        cgs2.SkillType = n2;
        cgs2.ConfigType = 12;
        cgs2.TargetObjectGUID = cyv2.aau;
        cgs2.IU = cyv2.eQ;
        cgs2.TargetResourceType = cyv2.ResourceType;
        cgs2.TargetPosition = cyv2.Position;
        if (n2 == arc.cJH) {
            this.MessageDelegator.w(cgs2);
            return;
        }
        keb keb2 = this.aaM.bPW().dy().iH().LI();
        if (keb2.bYe()) {
            this.MessageDelegator.w(cgs2);
        } else {
            if (lft.Kq(cyv2.ResourceType)) {
                dkh.c(3, "DfUse", "F: weapon / tool drawn and this target cannot sheathe-and-use - nothing sent (weapon mode " + keb2.bXK() + ")");
                return;
            }
            dkh.c(3, "DfUse", "F: weapon / tool drawn (weapon mode " + keb2.bXK() + ") - sheathe first, then use (4631)");   // [portal log 2026-11-01]
            gml gml2 = (gml)this.MessageDelegator.a(4631, this.GUID, sFGUID);
            gml2.ewx = cgs2;
            this.MessageDelegator.w(gml2);
        }
    }

    // [use range 2026-10-31] F / G at a target: the crosshair sensor is attached to the CAMERA (bqU glS 2), so its hit
    // distance lB is measured from the camera eye. The game's own in-range flag (atl.DO, the nameplate / use cursor) allows
    // 5.5 m in first person and 10.5 m in third person, but iY / iX refused everything past 5.5 m - in third person (the
    // x64 client's default camera, ~3.4 m arm) a bank chest at arm's length is 5.5-7 m from the eye, so F and G did nothing
    // while the target showed as in range. F / G now use the same rule as atl.DO; the server still checks the real range
    // from the player (DfInteractGuard static range, the use / session range checks).
    private float dfUseRange() {
        try {
            if (this.aaM.bPV().cmf()) return 10.5f;
        } catch (Throwable t) {
        }
        return 5.5f;
    }

    private static long dfUseLogAt;
    private static int dfUseLogs;
    private static java.lang.reflect.Field dfHitsField;

    /** one client log line per F / G press (at most 3 a second, 500 a session): what the press did and the sensor's hits */
    private void dfUseLog(String key, String what, cyv t) {
        long now = System.currentTimeMillis();
        if (dfUseLogs >= 500 || now - dfUseLogAt < 300L) return;
        dfUseLogAt = now;
        dfUseLogs++;
        StringBuilder b = new StringBuilder(key).append(": ").append(what);
        try {
            if (t != null) b.append(" | target ").append(hsj.bvJ().getName(t.ResourceType)).append(" owner ").append(t.eQ).append(" aau ").append(t.aau)
                    .append(" lB ").append(t.lB);
            if (dfHitsField == null) {
                dfHitsField = atl.class.getDeclaredField("bcq");
                dfHitsField.setAccessible(true);
            }
            cyv[] all = (cyv[]) dfHitsField.get(this.ilE);
            b.append(" | hits ").append(all == null ? 0 : all.length);
            for (int i = 0; all != null && i < all.length && i < 4; i++) {
                cyv h = all[i];
                if (h != null) b.append(" [").append(hsj.bvJ().getName(h.ResourceType)).append(" owner ").append(h.eQ).append(" ").append(Math.round(h.lB * 100) / 100.0).append(" m]");
            }
        } catch (Throwable e) {
            b.append(" (").append(e).append(")");
        }
        dkh.c(3, "DfUse", b.toString());
    }

    private cyv bqO() {
        cgk cgk2 = (cgk)this.MessageDelegator;
        lgb lgb2 = cgk2.cca();
        cyv cyv2 = new cyv();
        cyv2.GUID = lgb2.lig;
        cyv2.eQ = lgb2.lig;
        cyv2.ResourceType = lgb2.ecW;
        cyv2.Position = ((bdf)cgk2.bkz().br(cyv2.eQ)).getPosition();
        cyv2.lB = 1.0f;
        cyv2.aau = lgb2.lif;
        return cyv2;
    }

    private SFGUID bqP() {
        lvf lvf2 = (lvf)((guv)this.MessageDelegator).bkz();
        SFGUID sFGUID = bvd.i(this.ilB, 3);
        bdf bdf2 = (bdf)lvf2.crj().br(sFGUID);
        if (bdf2 == null) {
            return null;
        }
        return bdf2.Jr();
    }

    private void a(brw brw2) {
        switch (brw2.cOj) {
            case 1: {
                if (this.OB == null) {
                    return;
                }
                this.iZ(this.aaM.bPW().dy().bu().getGUID());
                break;
            }
            default: {
                dkh.c(5, "SFTargetingManager", "handleSkillExtensionChangedMessage() Invalid changetype provided: " + brw2.cOj);
                return;
            }
        }
    }

    private void b(SFGUID sFGUID, SFGUID sFGUID2, SFGUID sFGUID3, int n2) {
        assert (sFGUID != null);
        assert (sFGUID2 != null);
        assert (n2 > 0);
        deb deb2 = (deb)this.MessageDelegator.a(4866, this.GUID, sFGUID);
        deb2.bp = sFGUID2;
        deb2.aau = sFGUID3;
        deb2.ResourceType = n2;
        this.MessageDelegator.w(deb2);
    }

    public void bqQ() {
        if (this.glU == null) {
            dkh.c(5, "SFTargetingManager", "addIgnoreGUIDs() ExcludeList is null.");
            return;
        }
        fpk fpk2 = (fpk)this.MessageDelegator.ef(518);
        fpk2.ada = this.GUID;
        fpk2.awP = true;
        fpk2.ab = this.ilC;
        fpk2.glQ = 8;
        fpk2.bT = this.ilB;
        fpk2.glU = this.glU;
        this.MessageDelegator.a(fpk2);
    }

    public void iZ(SFGUID sFGUID) {
        assert (this.Initialized);
        this.bqV();
        this.iW(sFGUID);
        this.bqU();
    }

    public void v(SFGUID sFGUID) {
        assert (this.Initialized);
        this.iW(sFGUID);
        this.bqU();
    }

    public SFGUID bqR() {
        assert (this.ilE != null);
        return this.ilE.DI();
    }

    public void bqS() {
        assert (this.Initialized);
        this.bqV();
        this.bqU();
    }

    public void bqT() {
        fpk fpk2 = (fpk)this.MessageDelegator.ef(518);
        fpk2.ada = this.GUID;
        fpk2.awP = true;
        fpk2.ab = this.ilC;
        fpk2.glQ = 16;
        fpk2.bT = this.ilB;
        fpk2.glU = this.glU;
        this.MessageDelegator.a(fpk2);
    }

    private void bqU() {
        dll dll2 = this.aaM.bPW().dy();
        float f2 = lgv.k(dll2);
        fpk fpk2 = (fpk)this.MessageDelegator.ef(518);
        fpk2.ada = this.GUID;
        fpk2.awP = true;
        fpk2.ab = this.ilC;
        fpk2.glQ = 65;
        if (this.glU != null && this.glU.length > 0) {
            fpk2.glQ |= 8;
        }
        fpk2.glR = 0;
        fpk2.glT = 0;
        fpk2.Length = f2;
        fpk2.glU = this.glU;
        fpk2.StartDirection = this.StartDirection;
        fpk2.glV = true;
        if (this.ilD) {
            fpk2.glS = 2;
            fpk2.bT = bvd.cyr;
            fpk2.DeltaPos = new SFVector3();
            fpk2.dee = new SFVector3();
        } else {
            fpk2.glS = 1;
            fpk2.bT = this.ilB;
            fpk2.DeltaPos = this.DeltaPos;
            fpk2.dee = this.dee;
            fpk2.StartDirection = this.dee;
        }
        this.MessageDelegator.a(fpk2);
    }

    // [audit3 L2-13] the per-hit refusal lines of the line-sweep response, at most once a second per reason (the jar logged
    // every response: 13,302 lines in 50 s at a house door); the count of swallowed repeats is added to the next line
    private static final long[] dfSensorLogAt = new long[6];
    private static final int[] dfSensorLogMuted = new int[6];

    static void dfSensorLog(int reason, int hit, String what) {
        long now = System.currentTimeMillis();
        if (now - dfSensorLogAt[reason] < 1000L) {
            dfSensorLogMuted[reason]++;
            return;
        }
        int muted = dfSensorLogMuted[reason];
        dfSensorLogAt[reason] = now;
        dfSensorLogMuted[reason] = 0;
        dkh.c(5, "SFTargetingManager", "handleLineSweepSensorResponse() SensorHit[" + hit + "]: " + what
                + (muted > 0 ? " (" + muted + " more in the last second)" : ""));
    }

    private void a(bxg bxg2) {
        if (bxg2.SourcePosition == null) {
            dkh.c(5, "SFTargetingManager", "handleLineSweepSensorResponse() SourcePosition is null.");
            return;
        }
        if (bxg2.ddH == null) {
            dkh.c(5, "SFTargetingManager", "handleLineSweepSensorResponse() Hits array is null.");
            return;
        }
        if (bxg2.ddH.length == 0) {
            this.ilE.DL();
            return;
        }
        cyv[] cyvArray = bxg2.ddH;
        int n2 = cyvArray.length;
        for (int i2 = 0; i2 < n2; ++i2) {
            cyv cyv2 = cyvArray[i2];
            if (cyv2.GUID == null) {
                dfSensorLog(1, i2, "GUID is null.");
                return;
            }
            if (cyv2.eQ == null) {
                dfSensorLog(2, i2, "OwnerGUID is null.");
                return;
            }
            if (cyv2.ResourceType < 0) {
                // [audit3 L2-13] the server answered with a hit whose ResourceType is unset (seen at a house door: ~270
                // responses/s): treat it like "no hit" so the previous target does not stay under the crosshair
                dfSensorLog(3, i2, "ResourceType is invalid.");
                this.ilE.DL();
                return;
            }
            if (cyv2.lB < 0.0f) {
                dfSensorLog(4, i2, "Distance < 0.");
                return;
            }
            if (cyv2.Position == null) {
                dfSensorLog(5, i2, "Position is null.");
                return;
            }
            // [static owner 2026-10-31] the x64 native reports a static level object (bank chest, water, static
            // workstation ...) with owner 0 ("no owner"); the original engine reports RESERVED there, and atl.DK() only
            // treats a RESERVED owner as static (aau = RESERVED). With 0 it looked the owner up as a dynamic object, found
            // nothing and returned no target, so F (iY) and G (iX) did nothing at a bank. An owner of 0 can never resolve.
            if (cyv2.eQ.getGUID() == 0L) {
                cyv2.eQ = bvd.cVR;
            }
            assert (!cyv2.GUID.equals(bvd.cVR));
            if (!hip.bqA() || cyv2.GUID.getNodeID() == 1024 || cyv2.GUID.equals(bvd.cVR) || cyv2.eQ.equals(bvd.cVR)) continue;
            cyv2.GUID = cyv2.eQ = bvd.j(cyv2.eQ, 1024);
        }
        // [camera inside 2026-10-31] the sensor starts at the camera eye; in third person the eye regularly sits inside a
        // client-side r_Props object's bounding spheres (owner [<client>,<own space>,1000532] in the owner's DfUse log, 8 of 11
        // F presses at the bank), which the native reports at distance 0. Being first, it became the target (no use cursor)
        // and atl.DK() found no physical object for it, so F did nothing until the camera moved out of it - the "spot to look
        // at" seemed smaller than the bank. A dynamic hit at <= 5 cm (the eye inside it) is dropped; the next hit counts.
        // [no ground use 2026-11-01] since the static-owner fix every static hit is a target again, bare ground / walls
        // (r_Terrain) and decorative static props included, so F / G started a "use" on the ground (the player lock fixed
        // server-side in 701f883). The original engine reported those the same way, but they are never usable: a static
        // r_Terrain hit now ends the list (it occludes what is behind it - no use through a wall), and a static hit the game
        // marks as not usable (lft.Ks: no use config / object info, e.g. r_Generic Prop) is skipped so the next hit counts.
        // Liquid planes stay (atl.DK() already looks past them).
        int dfKeep = 0;
        int dfEnd = n2;
        for (int i2 = 0; i2 < n2; ++i2) {
            if (dfTerrain(cyvArray[i2])) { dfEnd = i2; break; }
        }
        for (int i2 = 0; i2 < dfEnd; ++i2) {
            if (!dfDropHit(cyvArray[i2])) ++dfKeep;
        }
        if (dfKeep < n2) {
            if (dfKeep == 0) {
                this.ilE.DL();
                return;
            }
            cyv[] kept = new cyv[dfKeep];
            int k = 0;
            for (int i2 = 0; i2 < dfEnd; ++i2) {
                if (!dfDropHit(cyvArray[i2])) kept[k++] = cyvArray[i2];
            }
            cyvArray = kept;
        }
        cyv cyv3 = cyvArray[0];
        if (this.ilE.cp() == null) {
            this.ilE.a(cyv3, cyvArray);
        } else if (this.ilE.cp().equals(cyv3.GUID)) {
            if (this.ilE.br() != cyv3.ResourceType) {
                this.ilE.a(cyv3, cyvArray);
            } else {
                this.ilE.b(cyv3, cyvArray);
            }
        } else {
            this.ilE.a(cyv3, cyvArray);
        }
    }

    /** [no ground use 2026-11-01] a static (RESERVED owner) hit on bare ground / level geometry */
    private static boolean dfTerrain(cyv h) {
        try {
            return h.eQ.equals(bvd.cVR) && h.ResourceType > 0 && hsj.bvJ().isDescendant(h.ResourceType, lft.laC);
        } catch (Throwable t) {
            return false;
        }
    }

    /** [camera inside] a dynamic hit with the eye inside it, or [no ground use] a static hit the game marks as not usable */
    private static boolean dfDropHit(cyv h) {
        boolean stat = h.eQ.equals(bvd.cVR);
        if (!stat) return h.lB <= 0.05f;
        try {
            if (h.ResourceType <= 0) return false;
            if (hsj.bvJ().isDescendant(h.ResourceType, lft.lfl)) return false;   // water: atl.DK() handles it
            return !lft.Ks(h.ResourceType);
        } catch (Throwable t) {
            return false;
        }
    }

    private void a(fwe fwe2) {
        if (fwe2.getResult() != 0) {
            dkh.c(5, "SFTargetingManager", "handleSensorResponse() LineSweepSensor could not be created.");
        }
    }

    private void bqV() {
        fpk fpk2 = (fpk)this.MessageDelegator.ef(518);
        fpk2.ada = this.GUID;
        fpk2.ab = this.ilC;
        fpk2.glQ = 2;
        fpk2.bT = this.ilD ? bvd.cyr : this.ilB;
        fpk2.DeltaPos = this.DeltaPos;
        fpk2.dee = this.dee;
        this.MessageDelegator.a(fpk2);
    }
}

