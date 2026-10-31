/*
 * Decompiled with CFR 0.152.
 *
 * [invisible after teleport 2026-10-23, notes/invisible_after_teleport.md] SERVER-ONLY override of idi (SFEngineAOI),
 * identical to Source/java_1048debug/idi.java except bBz():
 *   The original bBz() ("release the inner set", called by lfu.mC when an AOI is removed) walks the inner set iKY but
 *   calls dI() - the OUTER-set release, which bBy() has already emptied - so it does nothing: every object that had
 *   entered the inner radius (531 joe -> jP -> lfu.a(idi, guid), +1 on lfu's per-object count lhK) keeps that count
 *   after its AOI is gone. On a teleport / respawn the session removes the player's AOI (jnw lzm -> lfu.oG(true)) and
 *   kw.a(lek) unsubscribes the client from everything; the leaked counts stay >= 1, so when the new AOI reports the
 *   same objects (other players, monsters, portals) lfu only increments the count and never subscribes the client
 *   again - they stay invisible until the client logs in again (new lfu). Same bytecode bug in the 1.0 jar
 *   (javap: bBz -> invokespecial dI).
 *   Fix: bBz() releases the inner set through jQ() (the inner-set leave, -> lfu.b(idi, guid)), as the leave path of a
 *   531 joe already does.
 * Never copy this class to Source/override (the client).
 */
import java.util.LinkedList;
import java.util.Map;
import java.util.Set;
import spenefett.response.SFResponseBase;
import spenefett.util.SFGUID;
import spenefett.util.SFVector3;

public abstract class idi
extends esw {
    private final int iKT = -1;
    private final int iKU = -77841;
    private final int iKV = -1974465;
    private final int iKW = -2044113;
    private Map iKX = kvs.cgz();
    private Set iKY = kvs.cgA();
    protected SFGUID ab = null;
    private final float OuterRadius;
    private float InnerRadius = 0.0f;
    private v iKZ = null;
    private final Set iLa = kvs.cgA();

    protected idi(float f2) {
        this.OuterRadius = f2;
        this.InnerRadius = f2;
    }

    public float getOuterRadius() {
        return this.OuterRadius;
    }

    public float getInnerRadius() {
        return this.InnerRadius;
    }

    public void a(iis iis2) {
        this.iLa.add(iis2);
    }

    public void bBy() {
        LinkedList linkedList = kvs.cgD();
        linkedList.addAll(this.iKX.keySet());
        for (SFGUID sFGUID : (Iterable<SFGUID>)(linkedList)) {
            this.dI(sFGUID);
        }
    }

    public void bBz() {
        LinkedList linkedList = kvs.cgD();
        linkedList.addAll(this.iKY);
        for (SFGUID sFGUID : (Iterable<SFGUID>)(linkedList)) {
            this.jQ(sFGUID);
        }
    }

    public void b(iis iis2) {
        this.iLa.remove(iis2);
    }

    public boolean jL(SFGUID sFGUID) {
        return this.iKX.containsKey(sFGUID);
    }

    public boolean jM(SFGUID sFGUID) {
        return this.iKY.contains(sFGUID);
    }

    public int jN(SFGUID sFGUID) {
        Integer n2 = (Integer)this.iKX.get(sFGUID);
        return n2 == null ? -1 : n2;
    }

    public Map bBA() {
        return this.iKX;
    }

    @Override
    public void cleanUp() {
        if (this.ab != null) {
            this.bBB();
            this.ab = null;
        }
        super.cleanUp();
    }

    private void bBB() {
        agc agc2 = (agc)this.MessageDelegator.ef(535);
        agc2.i(this.GUID);
        agc2.ey(false);
        agc2.a(this.ab);
        this.MessageDelegator.a(agc2);
    }

    public final void hL(float f2) {
        if (this.ab == null) {
            dkh.c(5, "SFEngineAOI", "changeInnerRadius(): " + this.getGUID() + ": No sensor guid");
            return;
        }
        assert (this.iKZ != null);
        if ((double)Math.abs(f2 - this.InnerRadius) < 0.1) {
            return;
        }
        this.InnerRadius = f2;
        hqy hqy2 = (hqy)this.MessageDelegator.ef(540);
        hqy2.i(this.GUID);
        hqy2.mP(false);
        hqy2.ey(false);
        hqy2.b(false);
        hqy2.c(false);
        hqy2.a(this.ab);
        hqy2.hKE = -1;
        hqy2.hKF = -1974465;
        hqy2.InnerRadius = this.InnerRadius;
        hqy2.OuterRadius = this.OuterRadius;
        this.MessageDelegator.a(hqy2);
    }

    public final void hM(float f2) {
        if (this.ab == null) {
            dkh.c(5, "SFEngineAOI", "changeInnerRadius(): " + this.getGUID() + ": No sensor guid");
            return;
        }
        assert (this.iKZ != null);
        if ((double)Math.abs(f2 - this.InnerRadius) < 0.1) {
            return;
        }
        this.InnerRadius = f2;
        hqy hqy2 = (hqy)this.MessageDelegator.ef(540);
        hqy2.i(this.GUID);
        hqy2.mP(false);
        hqy2.ey(false);
        hqy2.b(false);
        hqy2.c(false);
        hqy2.a(this.ab);
        hqy2.hKE = -1;
        hqy2.hKF = -1974465;
        hqy2.InnerRadius = this.InnerRadius;
        hqy2.OuterRadius = this.InnerRadius;
        this.MessageDelegator.a(hqy2);
    }

    protected final void cp(SFVector3 sFVector3) {
        assert (this.ab == null);
        assert (this.iKZ == null);
        geb geb2 = (geb)this.MessageDelegator.ef(532);
        geb2.wE = true;
        geb2.i(this.GUID);
        geb2.ey(true);
        geb2.b(true);
        geb2.c(false);
        geb2.a(bvd.cUz);
        geb2.hKE = -77841;
        geb2.hKF = -2044113;
        geb2.InnerRadius = this.InnerRadius;
        geb2.OuterRadius = this.OuterRadius;
        geb2.ggh = sFVector3;
        this.MessageDelegator.a(geb2);
        this.iKZ = geb2;
    }

    protected final void jO(SFGUID sFGUID) {
        assert (this.ab == null);
        assert (this.iKZ == null);
        eij eij2 = (eij)this.MessageDelegator.ef(531);
        eij2.wE = true;
        eij2.ada = this.GUID;
        eij2.awP = true;
        eij2.V = true;
        eij2.aa = false;
        eij2.ab = bvd.cUz;
        eij2.OuterRadius = this.OuterRadius;
        eij2.InnerRadius = this.InnerRadius;
        eij2.hKF = -1974465;
        eij2.hKE = -1;
        eij2.dzd = sFGUID;
        this.MessageDelegator.a(eij2);
        this.iKZ = eij2;
    }

    private boolean BG(int n2) {
        return n2 == lft.ldL;
    }

    private void F(SFGUID sFGUID, int n2) {
        if (this.BG(n2)) {
            return;
        }
        if (this.iKX.containsKey(sFGUID)) {
            return;
        }
        this.iKX.put(sFGUID, n2);
        for (iis iis2 : (Iterable<iis>)(this.iLa)) {
            iis2.a(this, sFGUID, n2);
        }
    }

    private void dI(SFGUID sFGUID) {
        Integer n2 = (Integer)this.iKX.get(sFGUID);
        if (n2 == null) {
            return;
        }
        this.iKX.remove(sFGUID);
        for (iis iis2 : (Iterable<iis>)(this.iLa)) {
            iis2.b(this, sFGUID, n2);
        }
    }

    private void jP(SFGUID sFGUID) {
        if (this.iKY.contains(sFGUID)) {
            return;
        }
        this.iKY.add(sFGUID);
        for (iis iis2 : (Iterable<iis>)(this.iLa)) {
            iis2.a(this, sFGUID);
        }
    }

    private void jQ(SFGUID sFGUID) {
        if (!this.iKY.contains(sFGUID)) {
            return;
        }
        this.iKY.remove(sFGUID);
        for (iis iis2 : (Iterable<iis>)(this.iLa)) {
            iis2.b(this, sFGUID);
        }
    }

    private void a(fwe fwe2) {
        if (this.iKZ == null) {
            return;
        }
        if (!this.iKZ.getGUID().equals(fwe2.gJ())) {
            return;
        }
        if (fwe2.getResult() != 0) {
            return;
        }
        if (this.ab != null) {
            return;
        }
        this.ab = fwe2.Jr();
        assert (this.ab != null);
    }

    private void a(fif fif2) {
        int n2;
        SFGUID[] sFGUIDArray;
        if (fif2.egu != null) {
            sFGUIDArray = fif2.egu;
            int[] nArray = fif2.egv;
            if (nArray == null) {
                return;
            }
            if (sFGUIDArray.length != nArray.length) {
                return;
            }
            int n3 = sFGUIDArray.length;
            for (n2 = 0; n2 < n3; ++n2) {
                this.F(sFGUIDArray[n2], nArray[n2]);
            }
        }
        if (fif2.egx != null) {
            sFGUIDArray = fif2.egx;
            n2 = sFGUIDArray.length;
            for (int i2 = 0; i2 < n2; ++i2) {
                this.dI(sFGUIDArray[i2]);
            }
        }
    }

    private void a(joe joe2) {
        int n2;
        int n3;
        SFGUID[] sFGUIDArray;
        if (joe2.jMN != null) {
            sFGUIDArray = joe2.jMN;
            n3 = sFGUIDArray.length;
            for (n2 = 0; n2 < n3; ++n2) {
                this.jP(sFGUIDArray[n2]);
            }
        }
        if (joe2.jMO != null) {
            sFGUIDArray = joe2.jMO;
            n3 = sFGUIDArray.length;
            for (n2 = 0; n2 < n3; ++n2) {
                this.jQ(sFGUIDArray[n2]);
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
            case 530: {
                this.a((fif)sFResponseBase);
                break;
            }
            case 531: {
                this.a((joe)sFResponseBase);
                break;
            }
            default: {
                super.receiveResponse(sFResponseBase);
            }
        }
    }
}

