/*
 * Decompiled with CFR 0.152.
 * OVERRIDE COPY (Source/override/src): 3 raw for-each casts (CFR artifact) + 1 OVERRIDE log line in the constructor.
 */
import java.util.Collection;
import java.util.Map;
import spenefett.gamelogic.framework.clientcontrol.SFGamelogicServerStatus$States;
import spenefett.gamelogic.framework.objectspace.SFObjectSpaceManager;
import spenefett.gamelogic.message.SFMessageBase;
import spenefett.middlewaremessage.SFMiddlewareMessage;
import spenefett.util.SFGUID;

public class euz
extends esw {
    private static final boolean bX = false;
    private static final String fCu = "clientobject.xml";
    private Map fCv = kvs.cgz();
    private Map fCw = kvs.cgz();
    private jnw qY = null;
    private fgv fCx = null;
    private boolean fCy = false;

    public euz() {
        dkh.c(4, "OVERRIDE", "euz (SFLoginManager) constructed from Source/override - recompiled class is live");
        if (hip.bqA()) {
            this.fCy = true;
        }
    }

    @Override
    public boolean isReadyToRun() {
        return this.fCy;
    }

    public void a(jnw jnw2) {
        this.qY = jnw2;
    }

    public void a(fgv fgv2) {
        this.fCx = fgv2;
    }

    public aaz gr(SFGUID sFGUID) {
        return (aaz)this.fCw.get(sFGUID);
    }

    public void gs(SFGUID sFGUID) {
        this.fCv.remove(sFGUID.getNodeID());
        this.qY.ra.en(sFGUID);
        aaz aaz2 = (aaz)this.fCw.remove(sFGUID);
        wr wr2 = (wr)this.MessageDelegator.a(11024, this.GUID, sFGUID);
        wr2.af(true);
        this.MessageDelegator.d(wr2);
    }

    @Override
    public void receiveMessage(SFMessageBase sFMessageBase) {
        switch (sFMessageBase.caC()) {
            case 11021: {
                assert (false);
                break;
            }
            case 11023: {
                this.a((jep)sFMessageBase);
                break;
            }
            case 11059: {
                this.a((ljo)sFMessageBase);
                break;
            }
            case 11523: {
                this.a((ipl)sFMessageBase);
                break;
            }
            case 11530: {
                this.a((hfj)sFMessageBase);
                break;
            }
            case 11083: {
                this.a((kai)sFMessageBase);
                break;
            }
            case 11090: {
                this.aIB();
                break;
            }
            default: {
                super.receiveMessage(sFMessageBase);
                return;
            }
        }
    }

    private void aIB() {
        this.fCy = true;
        ezt.aLm().a(SFGamelogicServerStatus$States.PERSISTENCE_LOADED);
    }

    private void a(kai kai2) {
        SFObjectSpaceManager sFObjectSpaceManager = ((guv)this.MessageDelegator).bkz();
        int n2 = 0;
        assert (sFObjectSpaceManager != null);
        Map map2 = sFObjectSpaceManager.yw();
        for (guv guv2 : (Iterable<guv>)(map2.values())) {
            jlk jlk2 = (jlk)this.MessageDelegator.a(11084, this.GUID, kai2.cC());
            jlk2.jJO = guv2.getGUID().toString();
            jlk2.Te = guv2.getClass().getSimpleName();
            jlk2.jJP = "---- OS ----";
            this.MessageDelegator.d(jlk2);
            Collection collection = guv2.bky();
            for (kof kof2 : (Iterable<kof>)(collection)) {
                jlk2 = (jlk)this.MessageDelegator.a(11084, this.GUID, kai2.cC());
                jlk2.jJO = kof2.getGUID().toString();
                jlk2.Te = kof2.getClass().getSimpleName();
                jlk2.jJP = kof2.toString();
                this.MessageDelegator.d(jlk2);
                ++n2;
            }
        }
        jlk jlk3 = (jlk)this.MessageDelegator.a(11084, this.GUID, kai2.cC());
        jlk3.jJO = "--- END OF LIST";
        jlk3.Te = "ObjectCount = " + n2;
        jlk3.jJP = "-----------------------------";
        jlk3.jJN = true;
        this.MessageDelegator.d(jlk3);
    }

    @Override
    public void receiveMiddlewareMessage(SFMiddlewareMessage sFMiddlewareMessage) {
        switch (sFMiddlewareMessage.getMessageType()) {
            case 258: {
                assert (false);
                break;
            }
            case 270: {
                break;
            }
            default: {
                super.receiveMiddlewareMessage(sFMiddlewareMessage);
            }
        }
    }

    public cyr rD(int n2) {
        cyr cyr2 = (cyr)this.fCv.get(n2);
        if (cyr2 == null) {
            // empty if block
        }
        return cyr2;
    }

    private void a(jep jep2) {
        if (jep2.bPf() == null) {
            return;
        }
        this.gt(jep2.bPf());
    }

    private void a(ljo ljo2) {
        cyr cyr2 = ljo2.llP;
        if (cyr2.NodeID <= 0) {
            if (ljo2.dMP) {
                this.ir("Invalid NodeID");
            }
            return;
        }
        if (cyr2.gP < 0) {
            if (ljo2.dMP) {
                this.ir("Invalid AccountID");
            }
            return;
        }
        if (cyr2.M < 0) {
            if (ljo2.dMP) {
                this.ir("Invalid CharacterID");
            }
            return;
        }
        if (cyr2.gS == null || cyr2.gS.trim().equals("")) {
            if (ljo2.dMP) {
                this.ir("Invalid AccountName");
            }
            return;
        }
        if (cyr2.ehH == -1) {
            if (ljo2.dMP) {
                this.ir("Invalid AccessLevel");
            }
            return;
        }
        if (cyr2.gP == 0 && cyr2.M == 0 && cyr2.gS.equals("AI")) {
            this.a(cyr2, ljo2.dMP);
            return;
        }
        int n2 = cyr2.NodeID;
        if (ljo2.dMP) {
            this.a(cyr2);
            return;
        }
        for (SFGUID sFGUID : (Iterable<SFGUID>)(this.fCw.keySet())) {
            if (sFGUID.getNodeID() != n2) continue;
            this.gt(sFGUID);
            return;
        }
        dkh.c(5, this.getClass().getSimpleName(), "handleSystemClientConnectMessage() : Disconnect from an unknown NodeID [" + n2 + "]. Not good at all.");
    }

    private void ir(String string) {
        lde lde2 = (lde)this.MessageDelegator.a(11071, this.GUID, bvd.cWf);
        lde2.kVq = false;
        lde2.ml = string;
        this.MessageDelegator.d(lde2);
    }

    private void a(cyr cyr2, boolean bl2) {
        assert (cyr2.NodeID > 0);
        assert (cyr2.gP == 0);
        assert (cyr2.M == 0);
        int n2 = cyr2.NodeID;
        SFGUID sFGUID = bvd.f(bvd.cUM, n2, bvd.cUM.getObjectSpaceGUID());
        if (bl2) {
            sp sp2 = (sp)this.MessageDelegator.a(11018, sFGUID, bvd.cWm);
            sp2.mv = sFGUID;
            sp2.Ob = true;
            this.MessageDelegator.d(sp2);
        } else {
            this.fCx.tc(n2);
            this.qY.ra.en(sFGUID);
        }
    }

    private void a(cyr cyr2) {
        assert (cyr2 != null) : "AccountInfo == null";
        assert (cyr2.NodeID > 0);
        assert (cyr2.gP > 0);
        assert (cyr2.M > 0);
        int n2 = cyr2.NodeID;
        SFGUID sFGUID = bvd.f(bvd.cUM, n2, cyr2.M);
        SFGUID sFGUID2 = bvd.T(this.GUID.getNodeID(), cyr2.M);
        Integer n3 = new Integer(sFGUID.getNodeID());
        if (this.fCw.containsKey(sFGUID)) {
            aaz aaz2 = (aaz)this.fCw.get(sFGUID);
            dkh.c(4, "SFLoginManager", "loginClient() SystemOSGUID already in Map. Already Logged in with SystemOSGUID=" + aaz2.kP() + " and AccountID = " + aaz2.cB() + ". New SystemOSGUID = " + sFGUID + ", and AccountID = " + cyr2.gP);
            this.s(sFGUID.getNodeID(), "Already logged in. Reason: #1");
            return;
        }
        if (hip.bqA()) {
            this.fCv.put(n3, cyr2);
            this.a(sFGUID, hip.gQ.getObjectSpaceGUID(), cyr2.gS, fCu);
            return;
        }
        aaz aaz3 = this.a(sFGUID2, sFGUID, cyr2);
        if (aaz3 == null) {
            dkh.c(4, this.getClass().getSimpleName(), "loginClient() : ClientObject == null. Client already logged in, or PSO does not exist. PSO GUID =" + sFGUID2 + ", SystemOSGUID = " + sFGUID);
            this.s(sFGUID.getNodeID(), "Already Logged in. Reason: #2");
            return;
        }
        this.fCv.put(n3, cyr2);
        aaz3.L(cyr2.gP);
        aaz3.a(cyr2.rD());
        this.fCw.put(sFGUID, aaz3);
    }

    public aaz a(SFGUID sFGUID, SFGUID sFGUID2, cyr cyr2) {
        jis jis2 = (jis)this.MessageDelegator.aKm().bkz().br(sFGUID);
        if (jis2 == null) {
            dkh.c(5, this.getClass().getSimpleName(), "setupPSOAndGetClientObject() PSO does not exist, for PSOGUID = " + sFGUID);
            return null;
        }
        if (!jis2.bQL()) {
            dkh.c(2, this.getClass().getSimpleName(), "setupPSOAndGetClientObject() PSO exists, but character is not logged out. PSO CharConnectionState = " + (Object)((Object)jis2.bQM()));
            return null;
        }
        jis2.bQD();
        jis2.d(cyr2.rD());
        jis2.pw(cyr2.OO);
        jis2.D(cyr2.gS, cyr2.gP);
        jis2.du(cyr2.NodeID);
        jis2.V(sFGUID2);
        jis2.bRI();
        if (cyr2.dMR > 0) {
            jis2.Z(cyr2.dMR);
        }
        aaz aaz2 = new aaz(jis2, sFGUID2);
        return aaz2;
    }

    private void gt(SFGUID sFGUID) {
        assert (sFGUID != null);
        aaz aaz2 = (aaz)this.fCw.get(sFGUID);
        if (aaz2 == null) {
            return;
        }
        cyr cyr2 = this.rD(sFGUID.getNodeID());
        if (cyr2 == null) {
            return;
        }
        lrj lrj2 = (lrj)this.MessageDelegator.a(11082, this.GUID, aaz2.ry());
        this.MessageDelegator.w(lrj2);
    }

    private void s(int n2, String string) {
        SFGUID sFGUID = new SFGUID(n2, 1800, 1);
        fjo fjo2 = (fjo)this.MessageDelegator.b(265, this.getGUID(), sFGUID);
        fjo2.ml = string;
        this.MessageDelegator.b(fjo2);
    }

    private void a(SFGUID sFGUID, int n2, String string, String string2) {
        ipl ipl2 = (ipl)this.MessageDelegator.a(11523, this.GUID, bvd.cUQ);
        ipl2.aL(string2);
        ipl2.V(sFGUID);
        ipl2.DG(n2);
        ipl2.setDirectoryName(string);
        this.MessageDelegator.w(ipl2);
    }

    private void a(ipl ipl2) {
        assert (hip.bqA());
        aaz aaz2 = ipl2.bIb();
        assert (aaz2 != null) : "Returned ClientObject is null!";
        this.fCw.put(aaz2.kP(), aaz2);
        cyr cyr2 = this.rD(aaz2.kP().getNodeID());
        if (cyr2 == null) {
            this.s(aaz2.kP().getNodeID(), "Client already logged in. Reason: #3");
            return;
        }
        this.fCx.gN(aaz2.kP());
    }

    private void a(hfj hfj2) {
        this.s(hfj2.bpw().getNodeID(), "IO Failure from server. Reason: #4");
    }
}

