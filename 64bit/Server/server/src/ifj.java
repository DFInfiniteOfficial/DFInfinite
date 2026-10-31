/*
 * [holdings override 2026-10-21, notes/holdings_impl.md] SERVER-SIDE override of ifj (SFCityManagerServer, the clan
 * city / hamlet manager at bvd.cXs on every server node). Source: Source/java_1048debug/ifj.java plus a save-on-change
 * pass in doTick: the game saves cities only through the periodic save-all (lbj -> lvk SAVE_ALL_CITIES, every ~20 min),
 * so a claim or a finished building was lost when a host was killed before the next save-all. Every
 * dfhost.holdings.saveSeconds (default 5; 0 = off) the manager fingerprints each city (owner, per element level /
 * enabled) and asks a changed city to save itself with the game's own 7193 gpq (kfi.a(gpq) -> 7191 store); the 7194 kzv
 * acknowledgement is swallowed here. A city created from its plan (first start, empty storage) counts as changed.
 * Installed in Source/server_host/classes only.
 */
import java.util.Iterator;
import java.util.Map;
import java.util.Set;
import spenefett.gamelogic.framework.clientcontrol.persist.SFPersistenceStorableCategory;
import spenefett.gamelogic.message.SFMessageBase;
import spenefett.util.SFGUID;
import spenefett.util.SFGameTime;
import spenefett.util.SFVector3;

public class ifj
extends cuc
implements lct {
    private Map iOa = kvs.cgz();
    private Map iOb = kvs.cgz();
    private Map iOc = kvs.cgz();
    private Set iOd = kvs.cgA();
    private static final double DF_SAVE_SECONDS = Double.parseDouble(System.getProperty("dfhost.holdings.saveSeconds", "5"));
    private final java.util.HashMap dfPrints = new java.util.HashMap();
    private double dfNextCheck = -1.0;
    private int dfSaves = 0;

    @Override
    public void initialize() {
        super.initialize();
    }

    @Override
    public void receiveMessage(SFMessageBase sFMessageBase) {
        switch (sFMessageBase.caC()) {
            case 18689: {
                this.a((fhs)sFMessageBase);
                break;
            }
            case 7190: {
                this.a((esm)sFMessageBase);
                break;
            }
            case 18725: {
                this.a((lzh)sFMessageBase);
                break;
            }
            case 7179: {
                this.a((asf)sFMessageBase);
                break;
            }
            case 18733: {
                this.a((bec)sFMessageBase);
                break;
            }
            case 18737: {
                this.a((ax)sFMessageBase);
                break;
            }
            case 7194: {
                break;
            }
            case 7186: {   // [auction house 2026-10-30] DfAuction's single-character saves name this manager as the sender
                DfAuction.onSaveReply(sFMessageBase);
                break;
            }
            default: {
                super.receiveMessage(sFMessageBase);
            }
        }
    }

    @Override
    public void cleanUp() {
        super.cleanUp();
    }

    private void a(fhs fhs2) {
        if (fhs2.aOU() == null) {
            assert (fhs2.aOU() != null);
            return;
        }
        if (!fhs2.aOU().zm()) {
            assert (false);
            return;
        }
        if (this.iOd.contains(fhs2.aOU().pe())) {
            dkh.c(5, "SFCityManagerServer", "handleCityCreateMessage() City already exists: " + fhs2.aOU().pe());
            return;
        }
        SFGUID sFGUID = this.MessageDelegator.aKl();
        this.iOb.put(sFGUID, fhs2.aOU());
        if (hip.bqA()) {
            esm esm2 = (esm)this.MessageDelegator.a(7190, this.GUID, this.GUID);
            esm2.fzX = sFGUID;
            esm2.aCu = new SFGUID[]{this.MessageDelegator.DT()};
            this.MessageDelegator.w(esm2);
            return;
        }
        lrr lrr2 = (lrr)this.MessageDelegator.a(7189, this.getGUID(), bvd.cEh);
        lrr2.fzX = sFGUID;
        lrr2.a(SFPersistenceStorableCategory.CITY);
        lrr2.cxD = 1;
        this.MessageDelegator.d(lrr2);
    }

    private void a(esm esm2) {
        SFGUID sFGUID = esm2.fzX;
        SFGUID sFGUID2 = esm2.aCu[0];
        alr alr2 = (alr)this.iOb.remove(sFGUID);
        if (alr2 == null) {
            dkh.c(5, "SFCityManagerServer", "handlePersistenceManagerGUIDAllocationResponseMessage: CityInfo is null for City GUID = " + sFGUID);
            assert (false);
            return;
        }
        kfi kfi2 = new kfi();
        kfi2.a(this);
        kfi2.setGUID(this.MessageDelegator.aKl());
        this.iOa.put(kfi2.getGUID(), kfi2);
        this.MessageDelegator.a(kfi2);
        kfi2.d(alr2);
        this.iOd.add(alr2.pe());
        kfi2.aK(sFGUID2);
    }

    private void a(lzh lzh2) {
        ldm ldm2 = (ldm)this.MessageDelegator.a(18726, this.getGUID(), lzh2.cC());
        this.MessageDelegator.a(lzh2, ldm2);
        ldm2.fm = false;
        if (!this.iOd.contains(lzh2.fG)) {
            this.MessageDelegator.w(ldm2);
            return;
        }
        cpl cpl2 = null;
        for (Object dfO : this.iOa.values()) { cpl cpl3 = (cpl)dfO;
            if (cpl3 == null || !cpl3.pe().equals(lzh2.fG)) continue;
            cpl2 = cpl3;
            break;
        }
        if (cpl2 == null) {
            assert (false);
            dkh.c(5, "SFCityManagerServer", "handleCityAdminModifyMessage() Could not find the city");
            this.MessageDelegator.w(ldm2);
            return;
        }
        if (lzh2.FO == 1) {
            kfi kfi2 = (kfi)cpl2;
            kfi2.bYR();
            ldm2.fm = true;
        }
        this.MessageDelegator.w(ldm2);
    }

    private void a(bec bec2) {
        kkl kkl2 = (kkl)this.MessageDelegator.a(18734, this.getGUID(), bec2.cC());
        kkl2.bu = bec2.bu;
        if (bec2.fG == null) {
            dkh.c(5, "SFCityManagerServer", "handleCityLocateMessage(): Message.CityName == null");
            this.MessageDelegator.d(kkl2);
            return;
        }
        cpl cpl2 = null;
        for (Object dfO : this.iOa.values()) { cpl cpl3 = (cpl)dfO;
            if (cpl3 == null || !cpl3.pe().equalsIgnoreCase(bec2.fG)) continue;
            cpl2 = cpl3;
            break;
        }
        if (cpl2 == null) {
            this.MessageDelegator.d(kkl2);
            return;
        }
        if (!(cpl2 instanceof kfi)) {
            this.MessageDelegator.d(kkl2);
            return;
        }
        kfi kfi2 = (kfi)cpl2;
        if (kfi2.koH == null) {
            this.MessageDelegator.d(kkl2);
            return;
        }
        if (kfi2.koH.jxW == null) {
            this.MessageDelegator.d(kkl2);
            return;
        }
        kkl2.Position = kfi2.koH.jxW.getPosition();
        kkl2.fG = cpl2.pe();
        this.MessageDelegator.d(kkl2);
    }

    private void a(ax ax2) {
        efm efm2 = (efm)this.MessageDelegator.a(18738, this.getGUID(), ax2.cC());
        this.MessageDelegator.a(ax2, efm2);
        if (!this.iOa.isEmpty()) {
            int[] nArray = new int[this.iOa.size()];
            String[] stringArray = new String[this.iOa.size()];
            SFGUID[] sFGUIDArray = new SFGUID[this.iOa.size()];
            SFVector3[] sFVector3Array = new SFVector3[this.iOa.size()];
            float[] fArray = new float[this.iOa.size()];
            String[] stringArray2 = new String[this.iOa.size()];
            SFGUID[] sFGUIDArray2 = new SFGUID[this.iOa.size()];
            int n2 = 0;
            for (Object dfE : this.iOa.entrySet()) { Map.Entry entry = (Map.Entry)dfE;
                cpl cpl2 = (cpl)entry.getValue();
                int n3 = cpl2.bwr.ordinal();
                String string = cpl2.fG;
                SFGUID sFGUID = (SFGUID)entry.getKey();
                SFVector3 sFVector3 = cpl2.aHb;
                float f2 = cpl2.aHc;
                SFGUID sFGUID2 = cpl2.dSx;
                String string2 = cpl2.dSw;
                nArray[n2] = n3;
                stringArray[n2] = string;
                sFGUIDArray[n2] = sFGUID;
                sFVector3Array[n2] = sFVector3;
                fArray[n2] = f2;
                sFGUIDArray2[n2] = sFGUID2 != null ? sFGUID2 : bvd.cVR;
                stringArray2[n2] = string2 != null ? string2 : "";
                ++n2;
            }
            efm2.boo = sFGUIDArray2;
            efm2.anE = stringArray2;
            efm2.fiC = sFGUIDArray;
            efm2.csK = stringArray;
            efm2.cKs = sFVector3Array;
            efm2.fiD = fArray;
            efm2.fiB = nArray;
        }
        this.MessageDelegator.w(efm2);
    }

    private void b(asf asf2, SFGUID sFGUID) {
        clz clz2 = (clz)this.MessageDelegator.a(7180, this.getGUID(), asf2.cC());
        clz2.bu = asf2.bu;
        clz2.bT = sFGUID;
        clz2.jR = asf2.jR;
        clz2.fm = sFGUID != null;
        this.MessageDelegator.d(clz2);
    }

    private void a(asf asf2) {
        if (asf2.aH == null) {
            dkh.c(5, "SFCityManagerServer", "handlePersistenceManagerApplyDataRequestMessage: Storable is null");
            this.b(asf2, null);
            assert (false);
            return;
        }
        if (!(asf2.aH instanceof fdt)) {
            dkh.c(5, "SFCityManagerServer", "handlePersistenceManagerApplyDataRequestMessage: Storable of invalid type: " + asf2.aH);
            this.b(asf2, null);
            assert (false);
            return;
        }
        fdt fdt2 = (fdt)asf2.aH;
        if (fdt2.kb == null) {
            dkh.c(5, "SFCityManagerServer", "createFromPersistence: CityGUID is null in " + fdt2);
            this.b(asf2, null);
            assert (false);
            return;
        }
        if (fdt2.fXT == null) {
            dkh.c(5, "SFCityManagerServer", "createFromPersistence: CityInfo is null in " + fdt2);
            this.b(asf2, null);
            assert (false);
            return;
        }
        fdy fdy2 = fdt2.aNz();
        for (Object dfG : fdy2.fXY.zk()) { gfh gfh2 = (gfh)dfG;
            gfh2.akg();
        }
        if (!fdy2.fXY.zm()) {
            dkh.c(5, "SFCityManagerServer", "createCityFromPersistence: City doesn't have a bindstone: " + fdt2);
            this.b(asf2, null);
            assert (false);
            return;
        }
        if (this.iOd.contains(fdy2.fXY.pe())) {
            dkh.c(5, "SFCityManagerServer", "createCityFromPersistence: City name already exists: " + fdt2);
            this.b(asf2, null);
            assert (false);
            return;
        }
        if (this.iOa.containsKey(fdy2.kb)) {
            dkh.c(5, "SFCityManagerServer", "createCityFromPersistence: City GUID already exists: " + fdt2);
            this.b(asf2, null);
            assert (false);
            return;
        }
        kfi kfi2 = new kfi();
        kfi2.a(this);
        kfi2.setGUID(fdy2.kb);
        this.iOa.put(kfi2.getGUID(), kfi2);
        this.iOd.add(fdy2.fXY.pe());
        this.MessageDelegator.a(kfi2);
        kfi2.b(fdy2);
        kfi2.aK(asf2.jR);
        this.iOc.put(kfi2, asf2);
    }

    private static String dfPrint(kfi kfi2) {
        StringBuilder sb = new StringBuilder();
        sb.append(kfi2.aiv()).append('|').append(kfi2.aiw()).append('|');
        if (kfi2.koH != null && kfi2.koH.ceY() != null) {
            sb.append(kfi2.koH.bda()).append(',');
        }
        if (kfi2.koI != null) {
            for (Object object : kfi2.koI) {
                kre kre2 = (kre)object;
                if (kre2.ceY() == null) {
                    sb.append('?');
                } else {
                    sb.append(kre2.bda()).append(kre2.isEnabled() ? 'e' : 'd');
                }
                sb.append(',');
            }
        }
        return sb.toString();
    }

    private void dfSaveChanged(SFGameTime sFGameTime) {
        if (DF_SAVE_SECONDS <= 0.0 || !hip.bqB()) {   // GameLogic nodes only: only they run the persistence manager (bvd.cEh) the save goes to
            return;
        }
        if (sFGameTime.TotalTime < this.dfNextCheck) {
            return;
        }
        this.dfNextCheck = sFGameTime.TotalTime + DF_SAVE_SECONDS;
        for (Object object : this.iOa.values()) {
            if (!(object instanceof kfi)) continue;
            kfi kfi2 = (kfi)object;
            if (!kfi2.bYF() || kfi2.AV() == null || this.iOc.containsKey(kfi2)) continue;
            String string = dfPrint(kfi2);
            Object object2 = this.dfPrints.put(kfi2.getGUID(), string);
            if (string.equals(object2)) continue;
            gpq gpq2 = (gpq)this.MessageDelegator.a(7193, this.getGUID(), kfi2.getGUID());
            this.MessageDelegator.d(gpq2);
            ++this.dfSaves;
            if (object2 == null && this.dfSaves > 3 && this.dfSaves % 25 != 0) continue;
            dkh.c(3, "SFCityManagerServer", "[holdings] saving city " + kfi2.pe() + " " + kfi2.getGUID() + (object2 == null ? " (first check)" : " (changed: owner " + kfi2.aiv() + " '" + kfi2.aiw() + "')") + " saves=" + this.dfSaves);
        }
    }

    @Override
    public void doTick(SFGameTime sFGameTime) {
        this.dfSaveChanged(sFGameTime);
        if (!this.iOc.isEmpty()) {
            Iterator iterator = this.iOc.keySet().iterator();
            while (iterator.hasNext()) {
                kfi kfi2 = (kfi)iterator.next();
                if (!kfi2.bYF()) continue;
                asf asf2 = (asf)this.iOc.get(kfi2);
                iterator.remove();
                this.b(asf2, kfi2.getGUID());
            }
        }
    }
}

