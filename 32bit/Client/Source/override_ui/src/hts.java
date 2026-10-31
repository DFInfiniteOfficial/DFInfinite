/*
 * override_ui (knocked-down prompt, 2026-10-22, Source/notes/gank_mode.md): hts = the GUI side of the progress bars
 * (12808 bas from the player's SFProgressbarManager bxn). Source: Source/java_merged/hts.java (CFR 0.152), one hook in
 * case 3 (PROGRESS_RESPAWN = the knocked-down bar, started by jhk.h with start / release time hui / end huh): the game
 * keeps only start and end; DfUiDowned also gets the release time (d4 = bas.btc) for its prompt.
 */
import spenefett.util.SFGUID;

public class hts {
    public static final aej aP = xr.Xf;
    private final kki fq;
    private final dow hLI;
    private final eys izm = new eys();
    private final izs izn = new izs();
    private final aps izo = new aoo(this);
    private final aps izp = new apa(this);

    private void a(int n2, double d2, double d3, SFGUID sFGUID, double d4, boolean bl2) {
        switch (n2) {
            case 0: {
                if (d2 == 0.0) {
                    this.izn.jrb = false;
                } else {
                    this.izn.jrb = true;
                    this.izn.jrc = (float)d3;
                    this.izn.jrd = (float)d2;
                    this.izn.jre = 0.0f;
                }
                this.izm.aKM();
                break;
            }
            case 1: {
                if (d2 == 0.0) {
                    this.izn.jrl = false;
                } else {
                    this.izn.jrl = true;
                    this.izn.jrm = d3;
                    this.izn.jrn = d2;
                }
                this.izm.aKM();
                break;
            }
            case 2: {
                if (d2 == 0.0) {
                    this.izn.jro = false;
                } else {
                    this.izn.jro = true;
                    this.izn.jrp = d3;
                    this.izn.jrq = d2;
                }
                this.izm.aKM();
                break;
            }
            case 3: {
                DfUiDowned.bar(d3, d4, d2);   // knocked-down prompt: start, release allowed, end (0 = gone)
                if (d2 == 0.0) {
                    this.izn.jqY = false;
                } else {
                    this.izn.jqY = true;
                    this.izn.jqZ = d3;
                    this.izn.jra = d2;
                }
                this.izm.aKM();
                break;
            }
            case 4: {
                lqj lqj2 = this.hLI.fy(sFGUID);
                if (lqj2 == null || !(lqj2 instanceof gft)) break;
                gft gft2 = (gft)lqj2;
                gft2.b(d3, d2);
                break;
            }
            case 5: {
                if (d2 == 0.0) {
                    this.izn.jrg = false;
                } else {
                    lqj lqj3 = this.hLI.fy(sFGUID);
                    if (lqj3 == null || !(lqj3 instanceof gft)) break;
                    this.izn.jrf = (gft)lqj3;
                    this.izn.jrh = bl2;
                    this.izn.jrg = true;
                    this.izn.jri = d3;
                    this.izn.jrj = d4;
                    this.izn.jrk = d2;
                }
                this.izm.aKM();
                break;
            }
            case 6: {
                if (d2 == 0.0) {
                    this.izn.jrr = false;
                } else {
                    this.izn.jrr = true;
                    this.izn.jrs = d3;
                    this.izn.jrt = d2;
                }
                this.izm.aKM();
                break;
            }
            case 7: {
                if (d2 == 0.0) {
                    this.izn.lKe = false;
                } else {
                    this.izn.lKe = true;
                    this.izn.lKf = d3;
                    this.izn.lKg = d2;
                }
                this.izm.aKM();
                break;
            }
            default: {
                assert (false) : n2;
                return;
            }
        }
    }

    public hts(kki kki2, dow dow2) {
        this.fq = kki2;
        this.hLI = dow2;
        this.d(true);
    }

    public void dispose() {
        this.d(false);
        assert (this.izm.isEmpty());
    }

    public final gve bxh() {
        return this.izm;
    }

    public final izs bxi() {
        return this.izn.bMR();
    }

    private void d(boolean bl2) {
        this.fq.dIH.a(bl2, bas.class, this.izo);
        this.fq.dIH.a(bl2, jyl.class, this.izp);
    }

    static /* synthetic */ void a(hts hts2, int n2, double d2, double d3, SFGUID sFGUID, double d4, boolean bl2) {
        hts2.a(n2, d2, d3, sFGUID, d4, bl2);
    }

    static /* synthetic */ izs a(hts hts2) {
        return hts2.izn;
    }

    static /* synthetic */ eys b(hts hts2) {
        return hts2.izm;
    }
}

