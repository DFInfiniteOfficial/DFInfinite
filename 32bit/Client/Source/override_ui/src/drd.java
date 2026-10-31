// override_ui (crosshair, 2026-10-23, Source/notes/crosshair.md): copied from Source/java_1048debug/drd.java (the
// Options menu: Input / Video / Audio / ... / Close). Edit marked "crosshair": a "Crosshair Options" entry above Close
// opens the New UI crosshair window (DfUiCrosshairWindow).
/*
 * Decompiled with CFR 0.152.
 */
import java.util.ArrayList;
import spenefett.util.SFPoint;
import spenefett.util.SFSize;

public final class drd
extends eqn {
    private final hcz eAO = new jqp(this);
    private final hcz eAP = new jqo(this);
    private final hcz eAQ = new jqt(this);
    private final hcz eAR = new jqq(this);
    private final hcz eAS = new jqw(this);
    private final hcz eAT = new jqu(this);
    private final hcz eAU = new jqx(this);
    private final hcz eAV = new kjb(this);
    private final hcz dfCrosshair = new hcz() {   // crosshair
        public void w() {
            DfUiCrosshairWindow.toggle(drd.this.Ud);
        }
    };

    private final hcz dfVoice = new hcz() {   // voice chat
        public void w() {
            DfUiVoiceWindow.toggle(drd.this.Ud);
        }
    };

    private final hcz dfSkillExt = new hcz() {   // skill extensions (skill_extensions.md)
        public void w() {
            DfUiSkillExtWindow.toggle(drd.this.Ud);
        }
    };

    public drd(bcs bcs2) {
        super(bcs2, null, "OPTIONS", 278, fti.gSG);
    }

    @Override
    protected egc jT() {
        fkr fkr2 = this.Ud.byE;
        ArrayList<fmg> arrayList = new ArrayList<fmg>();
        arrayList.add(new fmg(this.eAO, eab.eSi));
        arrayList.add(new fmg(this.eAP, eab.eSj));
        arrayList.add(new fmg(this.eAQ, eab.eSk));
        arrayList.add(new fmg(this.eAR, eab.eSl));
        arrayList.add(new fmg(this.eAS, eab.eSm));
        arrayList.add(new fmg(this.eAT, eab.eSo));
        arrayList.add(new fmg(this.dfCrosshair, new fsj("Crosshair Options")));   // crosshair
        arrayList.add(new fmg(this.dfVoice, new fsj("Voice Chat Options")));   // voice chat (voice_chat.md)
        arrayList.add(new fmg(this.dfSkillExt, new fsj("Skill Extensions")));   // skill extensions (skill_extensions.md)
        arrayList.add(new fmg(this.eAV, eab.eRq));
        ght ght2 = new ght(this.Ud, null, SFPoint.ZERO, this.Ud.byz, this.Ud.byg.kgK, arrayList, this.eAV);
        SFSize sFSize = ght2.getSize().h(fkr2.ggb.iWk.Tl.bIy());
        SFPoint sFPoint = this.Ud.e(this.Ud.byg.kgJ, sFSize);
        egc egc2 = new egc(this.Ud, (String)null, sFPoint, sFSize, fkr2, new kfn(eab.eUC), new coz(this.eAV), new pi(true), new kwl(this.hasAttribute(256)));
        egc2.y(ght2);
        return egc2;
    }

    static /* synthetic */ bcs a(drd drd2) {
        return drd2.Ud;
    }

    static /* synthetic */ bcs b(drd drd2) {
        return drd2.Ud;
    }

    static /* synthetic */ bcs c(drd drd2) {
        return drd2.Ud;
    }

    static /* synthetic */ bcs d(drd drd2) {
        return drd2.Ud;
    }

    static /* synthetic */ bcs e(drd drd2) {
        return drd2.Ud;
    }

    static /* synthetic */ bcs f(drd drd2) {
        return drd2.Ud;
    }

    static /* synthetic */ bcs g(drd drd2) {
        return drd2.Ud;
    }
}

