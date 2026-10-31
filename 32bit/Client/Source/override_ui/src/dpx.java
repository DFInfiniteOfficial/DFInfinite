/*
 * override_ui (knocked-down prompt, 2026-10-22, Source/notes/gank_mode.md): dpx = bgs's (HUD progress bars) refresh
 * callback. Source: Source/java_merged/dpx.java (CFR 0.152), one call at the end: DfUiDowned shows / hides its prompt
 * over the knocked-down bar (bgs.crm) whenever the bar data change.
 */
class dpx
implements hcz {
    final /* synthetic */ bgs ezu;

    dpx(bgs bgs2) {
        this.ezu = bgs2;
    }

    @Override
    public final void w() {
        bmw bmw2;
        izs izs2 = this.ezu.cN().aHI.bxi();
        bgs.a(this.ezu, izs2);
        bmw bmw3 = bmw2 = izs2.jrh ? bgs.a(this.ezu) : bgs.b(this.ezu);
        if (bmw2 != null) {
            bmw2.ht(!izs2.jrg);
        }
        bgs.c(this.ezu).ht(!izs2.jqY);
        bgs.d(this.ezu).ht(!izs2.jrb);
        bgs.e(this.ezu).ht(!izs2.jrl);
        bgs.f(this.ezu).ht(!izs2.jro);
        bgs.g(this.ezu).ht(!izs2.jrr);
        bgs.h(this.ezu).ht(!izs2.lKe);
        if (izs2.jrb) {
            bgs.d(this.ezu).K(izs2.jrc, izs2.jrd);
            bgs.d(this.ezu).aP(izs2.jre);
        }
        if (izs2.jqY) {
            bgs.c(this.ezu).a(izs2.jqZ, izs2.jqZ, izs2.jra);
        }
        if (izs2.jrg && bmw2 != null) {
            bmw2.a(izs2.jri, izs2.jrj, izs2.jrk);
        }
        if (izs2.jrl) {
            bgs.e(this.ezu).a(izs2.jrm, izs2.jrm, izs2.jrn);
        }
        if (izs2.jro) {
            bgs.f(this.ezu).a(izs2.jrp, izs2.jrp, izs2.jrq);
        }
        if (izs2.jrr) {
            bgs.g(this.ezu).a(izs2.jrs, izs2.jrs, izs2.jrt);
        }
        if (izs2.lKe) {
            bgs.h(this.ezu).a(izs2.lKf, izs2.lKf, izs2.lKg);
        }
        DfUiDowned.update(this.ezu, izs2.jqY);
    }
}

