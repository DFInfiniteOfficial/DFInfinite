/*
 * [housing override 2026-10-23, notes/housing_impl.md] SERVER-SIDE override of fmx (SFPlayerVillageManagerServer, the
 * player village manager at bvd.cWL on every server node). Source: Source/java_1048debug/fmx.java plus a save-on-change
 * pass in doTick, like the ifj override for cities: the game saves villages (and through them every house: owner,
 * tenants, upgrades, tax time, and the house safe's contents via fxj.b(idv) -> jvb.save()) only in the periodic save-all
 * (every ~20 min), so a claim, an upgrade or an item put into the safe was lost when the GameLogic stopped before the
 * next save-all. Every dfhost.housing.saveSeconds (default 5; 0 = off) each village is fingerprinted (per house: owner,
 * tenants, upgrades, tax time, safe contents) and a changed one is asked to save itself with the game's own 7193 gpq
 * (byk.b(gpq) -> 7191 store, category PLAYER_VILLAGE); the 7194 kzv acknowledgement is swallowed here. A village created
 * from its file (first start) counts as changed. Log: [SFPlayerVillageManagerServer] [housing] saving village ...
 * Installed in Source/server_host/classes only.
 */
import java.util.Map;
import java.util.Set;
import spenefett.gamelogic.framework.clientcontrol.persist.SFPersistenceStorableCategory;
import spenefett.gamelogic.message.SFMessageBase;
import spenefett.util.SFGUID;
import spenefett.util.SFGameTime;

public class fmx
extends jwi {
    private Map ghQ = kvs.cgz();
    private Set ghR = kvs.cgA();
    private Map ghS = kvs.cgz();
    private static final double DF_SAVE_SECONDS = Double.parseDouble(System.getProperty("dfhost.housing.saveSeconds", "5"));
    private final java.util.HashMap dfPrints = new java.util.HashMap();
    private double dfNextCheck = -1.0;
    private int dfSaves = 0;
    private final java.util.HashSet dfLoaded = new java.util.HashSet();

    @Override
    public void doTick(SFGameTime sFGameTime) {
        super.doTick(sFGameTime);
        this.dfSaveChanged(sFGameTime);
        if (hip.bqB()) {
            try {
                DfHouses.tick(this.ghQ);   // [housing] world-map feed "[houses] ..." (notes/housing_impl.md "Map marker data")
            }
            catch (Throwable throwable) {
            }
        }
    }

    private static Object dfField(Object object, String string) {
        for (Class clazz = object.getClass(); clazz != null; clazz = clazz.getSuperclass()) {
            try {
                java.lang.reflect.Field field = clazz.getDeclaredField(string);
                field.setAccessible(true);
                return field.get(object);
            }
            catch (NoSuchFieldException noSuchFieldException) {
            }
            catch (Exception exception) {
                return null;
            }
        }
        return null;
    }

    private static Object dfCall(Object object, String string) {
        if (object == null) {
            return null;
        }
        try {
            java.lang.reflect.Method method = object.getClass().getMethod(string, new Class[0]);
            method.setAccessible(true);
            return method.invoke(object, new Object[0]);
        }
        catch (Exception exception) {
            return null;
        }
    }

    /** owner, tenants, upgrades, tax time and safe contents of every house of the village (bases and built houses) */
    static String dfPrint(byk byk2) {
        StringBuilder sb = new StringBuilder();
        Object object = dfField(byk2, "dpi");
        if (object == null) {
            return "?";
        }
        for (String string : new String[]{"aCJ", "aCK"}) {
            Map map2 = (Map)dfField(object, string);
            if (map2 == null) continue;
            java.util.TreeMap treeMap = new java.util.TreeMap();
            for (Object object2 : map2.values()) {
                if (!(object2 instanceof fxj)) continue;
                fxj fxj2 = (fxj)object2;
                StringBuilder sb2 = new StringBuilder();
                sb2.append(fxj2.br()).append(':');
                fhh fhh2 = fxj2.aYd();
                sb2.append(fhh2 == null ? "-" : String.valueOf(fhh2.SE())).append(':');
                Map map3 = (Map)dfField(fxj2, "gYi");
                if (map3 != null) { java.util.TreeSet treeSet = new java.util.TreeSet(); for (Object object6 : map3.keySet()) treeSet.add(String.valueOf(object6)); sb2.append(treeSet); }
                Map map4 = (Map)dfField(fxj2, "gYb");
                if (map4 != null) sb2.append(new java.util.TreeSet(map4.keySet()));
                Object object3 = dfField(fxj2, "gYg");
                if (object3 instanceof lqn) sb2.append(':').append(((lqn)object3).cps());
                Object object4 = dfField(fxj2, "blF");
                if (object4 != null) {
                    Object object5 = dfCall(dfCall(dfCall(dfCall(dfField(object4, "iqj"), "eR"), "rK"), "ccW"), "apb");
                    sb2.append(":safe[");
                    if (object5 instanceof gkw[]) {
                        java.util.TreeMap treeMap2 = new java.util.TreeMap();
                        for (gkw gkw2 : (gkw[])object5) {
                            if (gkw2 == null) continue;
                            treeMap2.put(String.valueOf(gkw2.GUID) + "/" + gkw2.ResourceType, Integer.valueOf(gkw2.jW));
                        }
                        sb2.append(treeMap2);
                    }
                    sb2.append(']');
                }
                treeMap.put(String.valueOf(fxj2.aXZ() == null ? null : fxj2.aXZ().aj()) + string, sb2.toString());
            }
            sb.append(treeMap).append('|');
        }
        return sb.toString();
    }

    private void dfSaveChanged(SFGameTime sFGameTime) {
        if (DF_SAVE_SECONDS <= 0.0 || !hip.bqB()) {
            return;
        }
        if (sFGameTime.TotalTime < this.dfNextCheck) {
            return;
        }
        this.dfNextCheck = sFGameTime.TotalTime + DF_SAVE_SECONDS;
        for (Object object : this.ghQ.values()) {
            if (!(object instanceof byk)) continue;
            byk byk2 = (byk)object;
            if (byk2.Zw() == null) continue;
            Object object2 = dfField(byk2, "dpi");
            if (!(object2 instanceof ajh)) continue;
            if (!this.dfLoaded.contains(byk2.getGUID())) {
                // ready: a village from its file once all plan houses exist (ajh.xt; a claim later moves a base out of aCJ),
                // a stored village once byk.doTick has applied the stored houses (dpm cleared after dpo / dpn)
                if (dfField(byk2, "dpm") != null) continue;
                if (!Boolean.TRUE.equals(dfField(byk2, "dpo")) && !((ajh)object2).xt()) continue;
                this.dfLoaded.add(byk2.getGUID());
            }
            String string = dfPrint(byk2);
            Object object3 = this.dfPrints.put(byk2.getGUID(), string);
            if (string.equals(object3)) continue;
            gpq gpq2 = (gpq)this.MessageDelegator.a(7193, this.getGUID(), byk2.getGUID());
            this.MessageDelegator.d(gpq2);
            ++this.dfSaves;
            dkh.c(3, "SFPlayerVillageManagerServer", "[housing] saving village " + byk2.Zv() + " " + byk2.getGUID() + (object3 == null ? " (first check)" : " (changed)") + " saves=" + this.dfSaves + " " + string);
        }
    }

    @Override
    public void receiveMessage(SFMessageBase sFMessageBase) {
        switch (sFMessageBase.caC()) {
            case 24321: {
                this.a((iwz)sFMessageBase);
                break;
            }
            case 7179: {
                this.a((asf)sFMessageBase);
                break;
            }
            case 7190: {
                this.a((esm)sFMessageBase);
                break;
            }
            case 24325: {
                this.a((fit)sFMessageBase);
                break;
            }
            case 7194: {
                break;
            }
            default: {
                super.receiveMessage(sFMessageBase);
            }
        }
    }

    private void a(iwz iwz2) {
        eym eym2 = (eym)this.MessageDelegator.a(24322, this.getGUID(), iwz2.cC());
        eym2.KJ = iwz2.ezq;
        this.MessageDelegator.a(iwz2, eym2);
        assert (iwz2.ezq != null);
        if (iwz2.ezq == null) {
            dkh.c(5, "SFPlayerVillageManagerServer", "handlePlayerVillageCreateRequestMessage() VILLAGEFILENAME == null!");
            eym2.fm = false;
            this.MessageDelegator.w(eym2);
            return;
        }
        gep gep2 = new gep();
        dpt dpt2 = gep2.ko(iwz2.ezq);
        if (dpt2 == null) {
            dkh.c(5, "SFPlayerVillageManagerServer", "handlePlayerVillageCreateRequestMessage() Could not parse villagefile: " + iwz2.ezq);
            assert (false);
            eym2.fm = false;
            this.MessageDelegator.w(eym2);
            return;
        }
        if (this.ghR.contains(dpt2.Zv())) {
            eym2.fm = false;
            this.MessageDelegator.w(eym2);
            return;
        }
        assert (dpt2.asx());
        if (!dpt2.asx()) {
            dkh.c(5, "SFPlayerVillageManagerServer", "handlePlayerVillageCreateRequestMessage() No control point in this village: " + iwz2.ezq);
            eym2.fm = false;
            this.MessageDelegator.w(eym2);
            return;
        }
        assert (dpt2.asy() > 0);
        if (dpt2.asy() <= 0) {
            dkh.c(5, "SFPlayerVillageManagerServer", "handlePlayerVillageCreateRequestMessage() No control point in this village: " + iwz2.ezq);
            eym2.fm = false;
            this.MessageDelegator.w(eym2);
            return;
        }
        SFGUID sFGUID = this.MessageDelegator.aKl();
        this.ghS.put(sFGUID, new gms(dpt2, iwz2));
        if (hip.bqA()) {
            esm esm2 = (esm)this.MessageDelegator.a(7190, this.getGUID(), this.getGUID());
            esm2.fzX = sFGUID;
            esm2.aCu = new SFGUID[]{this.MessageDelegator.DT()};
            this.MessageDelegator.w(esm2);
            return;
        }
        lrr lrr2 = (lrr)this.MessageDelegator.a(7189, this.getGUID(), bvd.cEh);
        lrr2.a(SFPersistenceStorableCategory.PLAYER_VILLAGE);
        lrr2.cxD = 1;
        lrr2.fzX = sFGUID;
        this.MessageDelegator.d(lrr2);
        this.ghR.add(dpt2.asB());
    }

    private jdr[] aQV() {
        if (this.ghQ.isEmpty()) {
            return null;
        }
        jdr[] jdrArray = new jdr[this.ghQ.size()];
        int n2 = 0;
        for (Object object : this.ghQ.values()) {
            byk byk2 = (byk)object;
            if (jdrArray[n2] == null) {
                jdrArray[n2] = new jdr();
            }
            byk2.a(jdrArray[n2]);
            ++n2;
        }
        return jdrArray;
    }

    private final void a(fit fit2) {
        dus dus2 = (dus)this.MessageDelegator.a(24326, this.getGUID(), fit2.cC());
        dus2.eHk = (SFGUID[])this.ghQ.keySet().toArray(new SFGUID[this.ghQ.size()]);
        dus2.eHl = new String[this.ghQ.size()];
        int n2 = 0;
        for (Object object : this.ghQ.values()) {
            byk byk2 = (byk)object;
            dus2.eHl[n2] = byk2.Zv();
            ++n2;
        }
        this.MessageDelegator.d(dus2);
    }

    private void a(asf asf2) {
        clz clz2 = (clz)this.MessageDelegator.a(7180, this.getGUID(), asf2.cC());
        clz2.bu = asf2.bu;
        clz2.jR = asf2.jR;
        lfa lfa2 = (lfa)asf2.aH;
        clz2.bT = this.c(lfa2.kWA);
        clz2.fm = clz2.bT != null;
        this.MessageDelegator.w(clz2);
    }

    private void a(esm esm2) {
        SFGUID sFGUID = esm2.fzX;
        SFGUID sFGUID2 = esm2.aCu[0];
        assert (sFGUID != null);
        assert (sFGUID2 != null);
        gms gms2 = (gms)this.ghS.remove(sFGUID);
        assert (gms2 != null);
        dpt dpt2 = (dpt)gms2.fGI;
        iwz iwz2 = (iwz)gms2.fGJ;
        eym eym2 = (eym)this.MessageDelegator.a(24322, this.getGUID(), iwz2.cC());
        eym2.KJ = iwz2.ezq;
        this.MessageDelegator.a(iwz2, eym2);
        eym2.fIv = sFGUID;
        eym2.fm = true;
        byk byk2 = new byk();
        byk2.a(this);
        byk2.dV(sFGUID2);
        byk2.setGUID(sFGUID);
        this.ghQ.put(byk2.getGUID(), byk2);
        this.MessageDelegator.a(byk2);
        byk2.a(dpt2);
        this.MessageDelegator.w(eym2);
    }

    private SFGUID c(jdr jdr2) {
        assert (jdr2.FileName != null);
        gep gep2 = new gep();
        dpt dpt2 = gep2.ko(jdr2.FileName);
        if (dpt2 == null) {
            dkh.c(5, "SFPlayerVillageManagerServer", "handlePlayerVillageCreateRequestMessage() Could not parse villagefile: " + jdr2.FileName);
            assert (false);
            return null;
        }
        if (this.ghR.contains(dpt2.Zv())) {
            return null;
        }
        assert (dpt2.asx());
        if (!dpt2.asx()) {
            dkh.c(5, "SFPlayerVillageManagerServer", "handlePlayerVillageCreateRequestMessage() No control point in this village: " + jdr2.FileName);
            return null;
        }
        assert (dpt2.asy() > 0);
        if (dpt2.asy() <= 0) {
            dkh.c(5, "SFPlayerVillageManagerServer", "handlePlayerVillageCreateRequestMessage() No control point in this village: " + jdr2.FileName);
            return null;
        }
        this.ghR.add(dpt2.asB());
        byk byk2 = new byk();
        byk2.a(this);
        byk2.setGUID(this.MessageDelegator.DT());
        byk2.dV(jdr2.jR);
        this.ghQ.put(byk2.getGUID(), byk2);
        this.MessageDelegator.a(byk2);
        byk2.a(dpt2);
        byk2.b(jdr2);
        return byk2.getGUID();
    }
}

