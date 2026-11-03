/*
 * Decompiled with CFR 0.152.
 * [safe arrival 2026-11-01] kpe = SFSpawnPersistenceInfo (the character's bind spot fvQ + saved position fvR). The decompile, unchanged
 * except: cdV() (the position hnd spawns / respawns the character at: hnd.CH, hnd.a(eod), hnd.a(fxc), jis -> hnd.L) goes through
 * DfSafeArrival.spawn - a free spot within 2..10 m of the bindstone instead of the stone itself, or the saved login position unless it
 * is occupied; hy() (the spawn finished / the character died) lets the next spawn choose again; one cast added for javac (the
 * SortedMap entry loop in a(SFGUID[], SFVector3[])).
 */
import java.util.ArrayList;
import java.util.Map;
import java.util.SortedMap;
import spenefett.gamelogic.framework.object.chat.SFChatConstants$ChatNotificationType;
import spenefett.gamelogic.message.SFMessageBase;
import spenefett.util.SFGUID;
import spenefett.util.SFVector3;

public class kpe
extends dun {
    private static final boolean kFP = false;
    private static final boolean kFQ = false;
    private SFGUID fvP = null;
    private SFVector3 fvQ = null;
    private SFVector3 fvR = null;
    private SFVector3 kFR = null;
    private boolean fvS = false;
    private int azg = -1;
    private String qo = null;
    private boolean fvT = false;
    private boolean kFS = false;
    private boolean kFT = false;
    private static final int kFU = 1;
    private static final int kFV = 2;
    private static final int kFW = 3;
    private static final int kFX = 4;
    private static final int kFY = 1;
    private int kFZ = -1;
    private SFGUID[] kGa = null;
    private int kGb = -1;
    private boolean kGc = true;
    private static final int kGd = 0;
    private static final int kGe = 1;
    private static final int kGf = 2;
    private static final int kGg = 3;
    private int kGh = 0;
    private boolean kGi = false;
    private boolean kGj = false;
    private igf dMV = null;
    private static final int exN = 1;
    private static final int exO = 2;

    public kpe(jis jis2) {
        super(jis2);
    }

    private boolean cdJ() {
        return this.azg == 3;
    }

    private boolean cdK() {
        return this.azg == 1;
    }

    private boolean cdL() {
        return this.azg == 2;
    }

    private boolean cdM() {
        return this.azg == 4;
    }

    private void uH() {
        this.kFS = false;
        this.kFT = false;
        if (this.gT.bQJ()) {
            this.fvT = false;
        }
        this.kGh = 0;
        this.kGb = 0;
    }

    public void cdN() {
        if (this.kFS) {
            return;
        }
        if (this.cdK() && this.gT.getAlignment() < 0) {
            this.cdO();
        } else if (this.cdL() && this.gT.getAlignment() < -100) {
            this.cdO();
        }
    }

    public void Y(SFGUID sFGUID, SFGUID sFGUID2) {
        if (SFGUID.equal(sFGUID, sFGUID2)) {
            return;
        }
        if (this.cdJ()) {
            this.cdO();
        }
    }

    @Override
    public void receiveMessage(SFMessageBase sFMessageBase) {
        switch (sFMessageBase.caC()) {
            case 17410: {
                czb czb2 = (czb)sFMessageBase;
                if (czb2.ac() == 1) {
                    this.a((czb)sFMessageBase);
                    break;
                }
                if (czb2.ac() == 2) {
                    this.b((czb)sFMessageBase);
                    break;
                }
                assert (false) : "Unknown tag!";
                break;
            }
            case 17419: {
                this.a((ltr)sFMessageBase);
                break;
            }
            case 13857: {
                this.a((gcf)sFMessageBase);
                break;
            }
            case 17421: {
                this.a((cit)sFMessageBase);
                break;
            }
            case 17422: {
                this.a((kle)sFMessageBase);
                break;
            }
            case 17423: {
                this.a((aot)sFMessageBase);
                break;
            }
            case 22788: {
                this.a((fnn)sFMessageBase);
                break;
            }
            case 17425: {
                this.a((ahy)sFMessageBase);
                break;
            }
            case 17429: {
                this.a((cch)sFMessageBase);
                break;
            }
            case 11034: {
                this.a((lpv)sFMessageBase);
                break;
            }
            default: {
                super.receiveMessage(sFMessageBase);
            }
        }
    }

    private void a(lpv lpv2) {
        switch (lpv2.cpb()) {
            case 1: {
                break;
            }
            case 2: {
                break;
            }
            case 3: {
                break;
            }
            case 4: {
                break;
            }
        }
        assert (false);
        this.kFS = false;
        this.kGh = 0;
        this.cdO();
    }

    private void a(ahy ahy2) {
        if (ahy2.azf == 1) {
            this.fvP = ahy2.cC();
            this.fvS = ahy2.ain;
            this.fvQ = ahy2.aik;
            this.qo = ahy2.qo;
            this.azg = ahy2.azg;
            assert (this.kGi);
        } else {
            this.kGh = 0;
            this.cdO();
        }
    }

    private void a(cch cch2) {
        if (cch2.azf == 1) {
            this.fvP = cch2.cC();
            this.fvS = cch2.ain;
            this.fvQ = cch2.aik;
            this.qo = cch2.qo;
            this.azg = cch2.azg;
            assert (this.kGi);
            if (this.kGi) {
                this.kGj = true;
            }
        } else {
            this.kGj = true;
            this.kGi = false;
            this.kFS = false;
            this.cdO();
        }
    }

    private void a(czb czb2) {
        if (czb2.azf == 1) {
            if (!this.cdM()) {
                if (this.fvP != null && !this.fvP.equals(czb2.cC())) {
                    cfz cfz2 = (cfz)this.MessageDelegator.a(17417, this.getGUID(), this.fvP);
                    cfz2.L = this.gT.nu();
                    cfz2.kT = this.gT.getGUID();
                    this.MessageDelegator.w(cfz2);
                }
            } else if (this.fvP != null) {
                ktz ktz2 = (ktz)this.MessageDelegator.a(17430, this.getGUID(), this.fvP);
                ktz2.L = this.gT.nu();
                ktz2.kT = this.gT.getGUID();
                ktz2.kKJ = this.wC();
                this.MessageDelegator.w(ktz2);
            }
            this.c(czb2);
            this.uH();
            return;
        }
        if (this.kFT) {
            this.cdO();
        } else {
            this.kFS = false;
        }
        this.d(czb2);
    }

    private void b(czb czb2) {
        assert (this.kGh != 0);
        if (czb2.azf == 1) {
            if (this.fvP != null && !this.fvP.equals(czb2.cC())) {
                cfz cfz2 = (cfz)this.MessageDelegator.a(17417, this.getGUID(), this.fvP);
                cfz2.L = this.gT.nu();
                cfz2.kT = this.gT.getGUID();
                this.MessageDelegator.w(cfz2);
            }
            this.c(czb2);
            this.uH();
            return;
        }
        ++this.kGb;
        if (this.kGb < this.kGa.length) {
            lbp lbp2 = (lbp)this.MessageDelegator.a(17409, this.getGUID(), this.kGa[this.kGb]);
            lbp2.j(2);
            lbp2.qf(this.gT.getAlignment());
            lbp2.gb(this.gT.getGUID());
            lbp2.ga(this.gT.nu());
            lbp2.IM(this.gT.uw());
            lbp2.mP(true);
            this.MessageDelegator.w(lbp2);
        } else {
            this.cdP();
        }
    }

    private void a(kle kle2) {
        boolean bl2 = false;
        if (this.fvP == null) {
            return;
        }
        if (!this.fvP.equals(kle2.aNd)) {
            return;
        }
        String string = hsj.ch(this.fvQ);
        if (string == null) {
            string = "Unknown";
        }
        fsj fsj2 = new fsj(string);
        fsj fsj3 = new fsj(kle2.qo);
        if (kle2.cmm == 13) {
            fsj fsj4 = null;
            fsj4 = kle2.kzw != null ? new fsj(kle2.kzw) : new fsj("Unknown");
            this.a(SFChatConstants$ChatNotificationType.NOTIFICATION_BINDSTONE_CLAN_KICKED, fsj3, fsj2, fsj4);
            bl2 = true;
        } else {
            SFChatConstants$ChatNotificationType sFChatConstants$ChatNotificationType;
            fsj fsj5 = new fsj(fma.tK(kle2.cmm));
            switch (kle2.azg) {
                case 2: {
                    sFChatConstants$ChatNotificationType = SFChatConstants$ChatNotificationType.NOTIFICATION_BINDSTONE_CHAOS_LOST;
                    break;
                }
                case 3: {
                    sFChatConstants$ChatNotificationType = SFChatConstants$ChatNotificationType.NOTIFICATION_BINDSTONE_CLAN_LOST;
                    break;
                }
                case 4: {
                    sFChatConstants$ChatNotificationType = SFChatConstants$ChatNotificationType.NOTIFICATION_BINDSTONE_SIEGE_LOST;
                    break;
                }
                case 1: {
                    sFChatConstants$ChatNotificationType = SFChatConstants$ChatNotificationType.NOTIFICATION_BINDSTONE_GREATER_LOST;
                    break;
                }
                default: {
                    assert (false);
                    sFChatConstants$ChatNotificationType = SFChatConstants$ChatNotificationType.NOTIFICATION_BINDSTONE_CHAOS_LOST;
                }
            }
            this.a(sFChatConstants$ChatNotificationType, fsj3, fsj2, fsj5);
        }
        if (!bl2) {
            this.cdO();
        } else if (this.kGh == 0) {
            this.kGh = 1;
            this.cdO();
            this.cdP();
        } else {
            this.cdO();
        }
    }

    private void cdO() {
        this.kFT = true;
        if (this.kFS) {
            return;
        }
        this.kFS = true;
        if (this.kGh == 0) {
            if (this.kGc && this.gT.getAlignment() >= 0) {
                this.kGh = 2;
                cij cij2 = (cij)this.MessageDelegator.a(17420, this.getGUID(), bvd.cZr);
                cij2.azg = 1;
                cij2.dFM = this.gT.uw();
                this.MessageDelegator.w(cij2);
            } else {
                this.kGh = 3;
                cij cij3 = (cij)this.MessageDelegator.a(17420, this.getGUID(), bvd.cZr);
                cij3.azg = 2;
                cij3.dFM = this.gT.uw();
                this.MessageDelegator.w(cij3);
            }
        }
    }

    private void cdP() {
        assert (this.kGh != 0);
        if (this.kGh == 0) {
            this.kGh = 1;
        }
        if (this.kGh == 1) {
            this.kGh = this.kGc && this.gT.getAlignment() >= 0 ? 2 : 3;
        } else if (this.kGh == 2) {
            this.kGh = 3;
        } else assert (false) : "Can't change stage from chaosstones!";
        cij cij2 = (cij)this.MessageDelegator.a(17420, this.getGUID(), bvd.cZr);
        cij2.dFM = this.gT.uw();
        switch (this.kGh) {
            case 2: {
                cij2.azg = 1;
                break;
            }
            case 3: {
                cij2.azg = 2;
                break;
            }
            default: {
                assert (false) : "Can't change";
                break;
            }
        }
        this.MessageDelegator.w(cij2);
    }

    public boolean cdQ() {
        return !this.kFS && !this.kFT;
    }

    public void cS(SFVector3 sFVector3) {
        this.fvR = sFVector3;
        this.fvT = true;
    }

    public void mc(SFGUID sFGUID) {
        if (this.kFS) {
            return;
        }
        this.kFS = true;
        lbp lbp2 = (lbp)this.MessageDelegator.a(17409, this.getGUID(), sFGUID);
        lbp2.j(1);
        lbp2.qf(this.gT.getAlignment());
        lbp2.gb(this.gT.getGUID());
        lbp2.ga(this.gT.nu());
        lbp2.IM(this.gT.uw());
        lbp2.mP(true);
        this.MessageDelegator.w(lbp2);
    }

    private void a(aot aot2) {
        assert (aot2.aNd != null);
        this.mc(aot2.aNd);
    }

    private void c(czb czb2) {
        SFChatConstants$ChatNotificationType sFChatConstants$ChatNotificationType;
        this.fvP = czb2.cC();
        this.fvS = czb2.ain;
        this.fvQ = czb2.aik;
        this.qo = czb2.qo;
        this.azg = czb2.azg;
        if (this.kGi) {
            this.kGj = true;
        }
        this.kGi = false;
        fsj fsj2 = new fsj(this.qo);
        String string = hsj.ch(this.fvQ);
        if (string == null) {
            string = "Unknown";
        }
        fsj fsj3 = new fsj(string);
        switch (this.azg) {
            case 3: {
                sFChatConstants$ChatNotificationType = SFChatConstants$ChatNotificationType.NOTIFICATION_BINDSTONE_CLAN_BOUND;
                break;
            }
            case 4: {
                sFChatConstants$ChatNotificationType = SFChatConstants$ChatNotificationType.NOTIFICATION_BINDSTONE_SIEGE_BOUND;
                break;
            }
            case 1: {
                sFChatConstants$ChatNotificationType = SFChatConstants$ChatNotificationType.NOTIFICATION_BINDSTONE_GREATER_BOUND;
                break;
            }
            case 2: {
                sFChatConstants$ChatNotificationType = SFChatConstants$ChatNotificationType.NOTIFICATION_BINDSTONE_CHAOS_BOUND;
                break;
            }
            default: {
                assert (false);
                sFChatConstants$ChatNotificationType = SFChatConstants$ChatNotificationType.NOTIFICATION_BINDSTONE_CHAOS_BOUND;
            }
        }
        this.a(sFChatConstants$ChatNotificationType, fsj2, fsj3);
        this.bBt();
    }

    private void d(czb czb2) {
        SFChatConstants$ChatNotificationType sFChatConstants$ChatNotificationType;
        fsj fsj2 = new fsj(czb2.qo);
        fsj fsj3 = new fsj(fma.tK(czb2.azf));
        switch (czb2.azg) {
            case 3: {
                sFChatConstants$ChatNotificationType = SFChatConstants$ChatNotificationType.NOTIFICATION_BINDSTONE_CLAN_UNAVAILABLE;
                break;
            }
            case 1: {
                sFChatConstants$ChatNotificationType = SFChatConstants$ChatNotificationType.NOTIFICATION_BINDSTONE_GREATER_UNAVAILABLE;
                break;
            }
            case 2: {
                sFChatConstants$ChatNotificationType = SFChatConstants$ChatNotificationType.NOTIFICATION_BINDSTONE_CHAOS_UNAVAILABLE;
                break;
            }
            case 4: {
                sFChatConstants$ChatNotificationType = SFChatConstants$ChatNotificationType.NOTIFICATION_BINDSTONE_SIEGESTONE_UNAVAILABLE;
                break;
            }
            default: {
                assert (false);
                sFChatConstants$ChatNotificationType = SFChatConstants$ChatNotificationType.NOTIFICATION_BINDSTONE_CHAOS_BOUND;
            }
        }
        this.a(sFChatConstants$ChatNotificationType, fsj2, fsj3);
    }

    private void a(SFChatConstants$ChatNotificationType sFChatConstants$ChatNotificationType, hbe ... hbeArray) {
        assert (this.gT != null);
        heu heu2 = (heu)this.MessageDelegator.a(2305, this.GUID, this.GUID);
        heu2.a(sFChatConstants$ChatNotificationType);
        heu2.aKO = hbeArray;
        this.gT.receiveMessage(heu2);
    }

    private void arP() {
        if (this.dMV == null) {
            return;
        }
        fky fky2 = (fky)this.MessageDelegator.a(22786, this.getGUID(), this.gT.getGUID());
        fky2.ggu = this.dMV.ID;
        fky2.bu = 2;
        this.gT.receiveMessage(fky2);
        this.dMV = null;
    }

    private void bBt() {
        if (!this.gT.bQJ()) {
            return;
        }
        if (this.fvQ == null) {
            return;
        }
        if (this.qo == null) {
            return;
        }
        if (this.MessageDelegator == null) {
            return;
        }
        this.arP();
        assert (this.MessageDelegator != null) : "MessageDelegator is null!. GUID = " + this.GUID;
        assert (this.gT != null);
        cfw cfw2 = (cfw)this.MessageDelegator.a(22785, this.getGUID(), this.gT.getGUID());
        cfw2.Position = this.fvQ;
        cfw2.bD = this.qo;
        cfw2.ResourceType = lft.lfc;
        cfw2.dCB = false;
        cfw2.bu = 1;
        this.gT.receiveMessage(cfw2);
    }

    private void a(fnn fnn2) {
        if (fnn2.ac() == 2) {
            if (fnn2.TQ != 3) {
                return;
            }
            return;
        }
        if (fnn2.ac() == 1) {
            this.arP();
            if (fnn2.TQ != 2) {
                assert (false);
                return;
            }
            assert (fnn2.gjr != null);
            assert (fnn2.gjr.length == 1);
            this.dMV = fnn2.gjr[0];
            return;
        }
        assert (false);
    }

    public void cdR() {
        this.kGi = true;
        if (this.cdL() || this.cdK()) {
            this.fvP = null;
            this.cdS();
        } else if (this.cdJ()) {
            assert (this.cdJ());
            knp knp2 = (knp)this.MessageDelegator.a(17424, this.getGUID(), this.fvP);
            knp2.j(3);
            knp2.qf(this.gT.getAlignment());
            knp2.gb(this.gT.getGUID());
            knp2.ga(this.gT.nu());
            knp2.mP(true);
            this.MessageDelegator.w(knp2);
        } else if (this.cdM()) {
            irv irv2 = (irv)this.MessageDelegator.a(17428, this.getGUID(), this.fvP);
            irv2.j(4);
            irv2.qf(this.gT.getAlignment());
            irv2.gb(this.gT.getGUID());
            irv2.ga(this.gT.nu());
            irv2.ca(this.wC());
            irv2.mP(true);
            this.MessageDelegator.w(irv2);
        } else {
            this.kGi = false;
            this.kGj = true;
            dkh.c(5, "SFSpawnPersistenceInfo", "initializePlayer(): Can't figure out bindstone. GUID=" + this.fvP + " PSOGUID=" + this.cE().getGUID());
        }
    }

    private void cdS() {
        assert (this.qo != null);
        this.kFS = true;
        aqd aqd2 = (aqd)this.MessageDelegator.a(17418, this.getGUID(), bvd.cZr);
        aqd2.qo = this.qo;
        this.MessageDelegator.w(aqd2);
    }

    private void a(ltr ltr2) {
        if (ltr2.aNd != null) {
            this.kFS = true;
            lbp lbp2 = (lbp)this.MessageDelegator.a(17409, this.getGUID(), ltr2.aNd);
            lbp2.j(1);
            lbp2.qf(this.gT.getAlignment());
            lbp2.gb(this.gT.getGUID());
            lbp2.IM(this.gT.uw());
            if (this.gT.nu() == null) {
                lbp2.ga(bvd.cUE);
            } else {
                lbp2.ga(this.gT.nu());
            }
            lbp2.mP(true);
            this.MessageDelegator.w(lbp2);
        } else {
            this.kFS = false;
            this.cdO();
        }
    }

    private void a(gcf gcf2) {
        Cloneable cloneable;
        assert (this.kFT);
        assert (this.kGh != 0);
        if (gcf2.hdl == null || gcf2.hdl.length < 1) {
            this.cdP();
            return;
        }
        if (this.fvP != null) {
            cloneable = kvs.cgy();
            ArrayList arrayList = kvs.cgy();
            for (int i2 = 0; i2 < gcf2.hdl.length; ++i2) {
                if (this.fvP.equals(gcf2.hdl[i2])) continue;
                ((ArrayList)cloneable).add(gcf2.hdl[i2]);
                arrayList.add(gcf2.hdm[i2]);
            }
            if (((ArrayList)cloneable).size() != gcf2.hdl.length) {
                SFGUID[] sFGUIDArray = new SFGUID[((ArrayList)cloneable).size()];
                ((ArrayList)cloneable).toArray(sFGUIDArray);
                gcf2.hdl = sFGUIDArray;
                SFVector3[] sFVector3Array = new SFVector3[arrayList.size()];
                arrayList.toArray(sFVector3Array);
                gcf2.hdm = sFVector3Array;
            }
        }
        if (gcf2.hdl == null || gcf2.hdl.length < 1) {
            this.cdP();
            return;
        }
        assert (gcf2.hdm != null);
        assert (gcf2.hdl.length == gcf2.hdm.length);
        this.a(gcf2.hdl, gcf2.hdm);
        this.kGb = 0;
        cloneable = (lbp)this.MessageDelegator.a(17409, this.getGUID(), this.kGa[0]);
        ((lbp)cloneable).j(2);
        ((lbp)cloneable).qf(this.gT.getAlignment());
        ((lbp)cloneable).gb(this.gT.getGUID());
        ((lbp)cloneable).ga(this.gT.nu());
        ((lbp)cloneable).IM(this.gT.uw());
        ((SFMessageBase)cloneable).mP(true);
        this.MessageDelegator.w((SFMessageBase)cloneable);
    }

    private void a(SFGUID[] sFGUIDArray, SFVector3[] sFVector3Array) {
        int n2;
        assert (sFGUIDArray != null);
        assert (sFVector3Array != null);
        assert (sFGUIDArray.length == sFVector3Array.length);
        if (this.fvQ == null) {
            this.kGa = sFGUIDArray;
            return;
        }
        if (sFGUIDArray.length == 1) {
            this.kGa = sFGUIDArray;
            return;
        }
        SortedMap sortedMap = kvs.cgG();
        for (n2 = 0; n2 < sFVector3Array.length; ++n2) {
            SFGUID sFGUID = sFGUIDArray[n2];
            SFVector3 object = sFVector3Array[n2];
            SFVector3 sFVector3 = new SFVector3(object);
            sFVector3.subtract(this.fvQ);
            float f2 = sFVector3.length();
            sortedMap.put(Float.valueOf(f2), sFGUID);
        }
        this.kGa = new SFGUID[sFGUIDArray.length];
        n2 = 0;
        for (Map.Entry entry : (java.util.Set<Map.Entry>) (java.util.Set) sortedMap.entrySet()) {
            this.kGa[n2] = (SFGUID)entry.getValue();
            ++n2;
        }
    }

    private void a(cit cit2) {
        assert (this.kFT);
        if (cit2.dGm == null || cit2.dGm.length < 1) {
            this.cdP();
            return;
        }
        assert (cit2.dGn != null);
        assert (cit2.dGn.length == cit2.dGm.length);
        this.a(cit2.dGm, cit2.dGn);
        this.kGb = 0;
        lbp lbp2 = (lbp)this.MessageDelegator.a(17409, this.getGUID(), this.kGa[0]);
        lbp2.j(2);
        lbp2.qf(this.gT.getAlignment());
        lbp2.gb(this.gT.getGUID());
        lbp2.ga(this.gT.nu());
        lbp2.IM(this.gT.uw());
        lbp2.mP(true);
        this.MessageDelegator.w(lbp2);
    }

    public int ta() {
        return this.azg;
    }

    public void dP(int n2) {
        this.azg = n2;
    }

    public String wC() {
        return this.qo;
    }

    public void ca(String string) {
        this.qo = string;
    }

    public boolean cdT() {
        return this.kGj;
    }

    public SFGUID aGK() {
        return this.fvP;
    }

    public void gm(SFGUID sFGUID) {
        this.fvP = sFGUID;
    }

    public SFVector3 aGL() {
        return this.fvQ;
    }

    public void aR(SFVector3 sFVector3) {
        this.fvQ = sFVector3;
    }

    public SFVector3 aGM() {
        return this.fvR;
    }

    public void aS(SFVector3 sFVector3) {
        this.fvR = sFVector3;
    }

    public SFVector3 cdU() {
        return this.kFR;
    }

    public void cT(SFVector3 sFVector3) {
        this.kFR = sFVector3;
    }

    public boolean aGN() {
        return this.fvS;
    }

    public void hx(boolean bl2) {
        this.fvS = bl2;
    }

    public boolean aGO() {
        return this.fvT;
    }

    public void hy(boolean bl2) {
        this.fvT = bl2;
        DfSafeArrival.forget(this);   // [safe arrival 2026-11-01]
    }

    public SFVector3 cdV() {
        if (this.fvT) {
            assert (this.fvR != null);
            return DfSafeArrival.spawn(this, this.fvR, true, this.space());   // [safe arrival 2026-11-01]
        }
        if (this.fvQ == null) {
            assert (false);
            return this.fvR;
        }
        return DfSafeArrival.spawn(this, this.fvQ, false, this.space());   // [safe arrival 2026-11-01]
    }

    /** [safe arrival 2026-11-01] the character's object space (its own objects never block its arrival), 0 = unknown */
    private int space() {
        try {
            return this.gT == null || this.gT.getGUID() == null ? 0 : this.gT.getGUID().getObjectSpaceGUID();
        } catch (Throwable e) {
            return 0;
        }
    }

    public void bQZ() {
        if (this.fvT && !hip.bqA()) {
            this.hy(false);
        }
    }

    public void amR() {
        this.dMV = null;
    }

    public void amQ() {
        this.bBt();
    }
}

