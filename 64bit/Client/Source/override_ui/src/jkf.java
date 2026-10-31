/*
 * Decompiled with CFR 0.152.
 *
 * override_ui [vanilla clan markers 2026-10-23, Source/notes/map_sharing.md 7]: the client's clan member marker manager
 * ("r_Marker Clan Member" for clan mates within view range), the jar's code except that a mate's marker is drawn only
 * while DfUiMapDots.vanillaMarker allows it - the "Share my position" toggle governs it like the New UI's dots (when either
 * side has sharing off there is no marker). The game's own data is unchanged (players in view are replicated anyway).
 */
import java.util.Iterator;
import java.util.Map;
import java.util.Set;
import spenefett.gamelogic.message.SFMessageBase;
import spenefett.gamelogic.message.gui.SFGuiMarkerRequestMessage$OPERATION;
import spenefett.util.SFGUID;
import spenefett.util.SFGameTime;
import spenefett.util.SFVector2;
import spenefett.util.SFVector3;

public class jkf
extends esw
implements lct {
    public static final int jHo = 0;
    public static final int jHp = 1;
    public static final int jHq = 2;
    public static final int jHr = 3;
    private Map hXm = kvs.cgz();
    private hxp jHs = null;
    private Map jHt = kvs.cgz();
    private Set jHu = kvs.cgA();
    private Set jHv = kvs.cgA();
    private Set jHw = kvs.cgA();
    private Set jHx = kvs.cgA();
    private double jHy = 0.1;
    private double Xe = Double.MIN_VALUE;
    private static final boolean jHz = false;
    private boolean jHA = false;
    /** [vanilla clan markers] GUIDs of the mates whose marker is on the map now */
    private Set dfShown = kvs.cgA();

    @Override
    public void receiveMessage(SFMessageBase sFMessageBase) {
        switch (sFMessageBase.caC()) {
            case 13901: {
                this.a((kiw)sFMessageBase);
                break;
            }
            case 13906: {
                this.a((aeu)sFMessageBase);
                break;
            }
            default: {
                super.receiveMessage(sFMessageBase);
            }
        }
    }

    private void a(kiw kiw2) {
    }

    private void a(aeu aeu2) {
        block8: {
            block10: {
                block9: {
                    block7: {
                        if (aeu2.RV == 5) {
                            this.jHx.clear();
                            this.jHw.clear();
                            return;
                        }
                        if (aeu2.anE == null) {
                            return;
                        }
                        if (aeu2.anE.length == 0) {
                            return;
                        }
                        if (aeu2.RV != 3) break block7;
                        for (int i2 = 0; i2 < aeu2.anE.length; ++i2) {
                            this.jHx.add(aeu2.anE[i2]);
                        }
                        break block8;
                    }
                    if (aeu2.RV != 4) break block9;
                    for (int i3 = 0; i3 < aeu2.anE.length; ++i3) {
                        this.jHx.remove(aeu2.anE[i3]);
                    }
                    break block8;
                }
                if (aeu2.RV != 1) break block10;
                for (int i4 = 0; i4 < aeu2.anE.length; ++i4) {
                    this.jHw.add(aeu2.anE[i4]);
                }
                break block8;
            }
            if (aeu2.RV != 2) break block8;
            for (int i5 = 0; i5 < aeu2.anE.length; ++i5) {
                this.jHw.remove(aeu2.anE[i5]);
            }
        }
    }

    public int py(String string) {
        if (this.jHw.contains(string)) {
            return 1;
        }
        if (this.jHx.contains(string)) {
            return 2;
        }
        if (this.jHs != null && string.equals(this.jHs.K)) {
            return 3;
        }
        return 0;
    }

    @Override
    public void doTick(SFGameTime sFGameTime) {
        if (!hip.icS) {
            return;
        }
        if (this.Xe < this.MessageDelegator.yx().TotalTime) {
            this.Xe = this.MessageDelegator.yx().TotalTime + this.jHy;
            if (!this.jHv.isEmpty()) {
                long dfNow = System.currentTimeMillis();
                for (Object dfO : this.jHv) {
                    dll dll2 = (dll)dfO;
                    if (dll2 == null || dll2.bu() == null) continue;
                    boolean dfOk = DfUiMapDots.vanillaMarker(dll2.getGUID().getObjectSpaceGUID(), true, dfNow);
                    if (this.dfShown.contains(dll2.getGUID())) {
                        if (dfOk) {
                            this.j(dll2.getGUID(), dll2.bu().getPosition());
                            continue;
                        }
                        this.dfShown.remove(dll2.getGUID());
                        this.cj(dll2.getGUID());
                        continue;
                    }
                    if (!dfOk) continue;
                    this.i(dll2.getGUID(), dll2.bu().getPosition());
                    this.dfShown.add(dll2.getGUID());
                }
            }
        }
        if (!this.jHu.isEmpty()) {
            Iterator iterator = this.jHu.iterator();
            while (iterator.hasNext()) {
                dll dll2;
                dll2 = (dll)iterator.next();
                if (dll2.bu() == null || !dll2.bu().dY() || dll2.bu().Jr() == null || dll2.bu().Js() == null) continue;
                iterator.remove();
                assert (!this.jHt.containsKey(dll2));
                SFGUID sFGUID = this.e(dll2);
                this.jHt.put(dll2, sFGUID);
                if (DfUiMapDots.vanillaMarker(dll2.getGUID().getObjectSpaceGUID(), true, System.currentTimeMillis())) {
                    this.i(dll2.getGUID(), dll2.bu().getPosition());
                    this.dfShown.add(dll2.getGUID());
                }
                this.jHv.add(dll2);
            }
        }
    }

    public void a(String string, dll dll2) {
        assert (string != null);
        assert (dll2 != null);
        hxp hxp2 = (hxp)this.hXm.get(string);
        if (hxp2 == null) {
            hxp2 = new hxp();
            hxp2.K = string;
            this.hXm.put(string, hxp2);
        }
        if (dll2.eS()) {
            assert (this.jHs == null);
            this.jHs = hxp2;
            for (Object dll3 : this.jHs.iFa) {
                this.jHu.add(dll3);
            }
        } else if (this.jHs == hxp2) {
            this.jHu.add(dll2);
        }
        if (hxp2.iFa.contains(dll2)) {
            return;
        }
        hxp2.iFa.add(dll2);
    }

    public void b(String string, dll dll2) {
        Object object;
        assert (string != null);
        assert (dll2 != null);
        if (this.jHt != null && this.jHt.containsKey(dll2) && (object = (SFGUID)this.jHt.remove(dll2)) != null) {
            this.la((SFGUID)object);
        }
        if (this.jHv.remove(dll2) && this.dfShown.remove(dll2.getGUID())) {
            this.cj(dll2.getGUID());
        }
        this.jHu.remove(dll2);
        if (dll2.eS()) {
            this.f(dll2);
        }
        if ((object = (hxp)this.hXm.get(string)) == null) {
            return;
        }
        if (!((hxp)object).iFa.contains(dll2)) {
            return;
        }
        ((hxp)object).iFa.remove(dll2);
        if (((hxp)object).iFa.isEmpty()) {
            this.hXm.remove(string);
        }
    }

    public void d(dll dll2) {
        Object object;
        if (this.jHt != null && this.jHt.containsKey(dll2) && (object = (SFGUID)this.jHt.remove(dll2)) != null) {
            this.la((SFGUID)object);
        }
        this.jHu.remove(dll2);
        if (this.jHv.remove(dll2) && this.dfShown.remove(dll2.getGUID())) {
            this.cj(dll2.getGUID());
        }
        if (dll2.eS()) {
            this.f(dll2);
        }
        for (Object dfH : this.hXm.values()) {
            hxp hxp2 = (hxp)dfH;
            if (!hxp2.iFa.contains(dll2)) continue;
            if (!hxp2.iFa.remove(dll2)) {
                return;
            }
            if (hxp2.iFa.isEmpty()) {
                this.hXm.remove(hxp2.K);
            }
            return;
        }
    }

    private SFGUID e(dll dll2) {
        if (!this.jHA) {
            return null;
        }
        SFGUID sFGUID = this.MessageDelegator.bk(bvd.cZb);
        gmp gmp2 = (gmp)this.MessageDelegator.a(13057, this.getGUID(), bvd.cZb);
        gmp2.SpecialEffectType = lut.lyb;
        gmp2.kl = sFGUID;
        gmp2.kt(false);
        gmp2.ku(false);
        gmp2.TargetObjectGUID = dll2.bu().getGUID();
        gmp2.TargetPosition = dll2.bu().getPosition();
        this.MessageDelegator.w(gmp2);
        return sFGUID;
    }

    private void la(SFGUID sFGUID) {
        if (sFGUID == null) {
            return;
        }
        cvu cvu2 = (cvu)this.MessageDelegator.a(13058, this.GUID, bvd.cZb);
        cvu2.eer = 1;
        cvu2.kl = sFGUID;
        this.MessageDelegator.w(cvu2);
    }

    private void f(dll dll2) {
        if (dll2.eS()) {
            if (this.jHt != null) {
                for (Object dfE : this.jHt.entrySet()) {
                    Map.Entry entry = (Map.Entry)dfE;
                    if (entry.getValue() == null) continue;
                    this.la((SFGUID)entry.getValue());
                }
                this.jHt.clear();
            }
            this.jHs = null;
            this.jHu.clear();
            for (Object dfO : this.jHv) {
                if (!this.dfShown.remove(((kof)dfO).getGUID())) continue;
                this.cj(((kof)dfO).getGUID());
            }
            this.jHv.clear();
            this.dfShown.clear();
        }
    }

    private void i(SFGUID sFGUID, SFVector3 sFVector3) {
        jly jly2 = (jly)this.MessageDelegator.a(2571, this.GUID, bvd.cXH);
        jly2.jKl = SFGuiMarkerRequestMessage$OPERATION.CREATE;
        jly2.abu = sFGUID;
        jly2.Ou = new lns("");
        jly2.hO = new lzk(16, 16, "gui/targeticons/take.dds");
        jly2.ResourceType = lft.lca;
        jly2.egB = sFVector3;
        jly2.Rotation = 0.0f;
        jly2.auR = new SFVector2(1.0f, 1.0f);
        this.MessageDelegator.w(jly2);
    }

    private void j(SFGUID sFGUID, SFVector3 sFVector3) {
        jly jly2 = (jly)this.MessageDelegator.a(2571, this.GUID, bvd.cXH);
        jly2.jKl = SFGuiMarkerRequestMessage$OPERATION.MODIFY;
        jly2.abu = sFGUID;
        jly2.Ou = new lns("");
        jly2.hO = new lzk(16, 16, "gui/targeticons/take.dds");
        jly2.ResourceType = lft.lca;
        jly2.egB = sFVector3;
        jly2.Rotation = 0.0f;
        jly2.auR = new SFVector2(1.0f, 1.0f);
        this.MessageDelegator.w(jly2);
    }

    private void cj(SFGUID sFGUID) {
        jly jly2 = (jly)this.MessageDelegator.a(2571, this.GUID, bvd.cXH);
        jly2.jKl = SFGuiMarkerRequestMessage$OPERATION.DELETE;
        jly2.abu = sFGUID;
        this.MessageDelegator.w(jly2);
    }
}

