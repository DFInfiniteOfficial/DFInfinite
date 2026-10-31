// override_ui (display mode, 2026-10-30): copied from Research/Decompiles/java_merged/fip.java (SFVideoResolutionOptions).
// Edits marked "display mode": the live instance is remembered (DfDisplayMode sends the Options > Video Display mode
// dropdown through this sensor's own dur request) and df64Display(); raw-list loops got casts. Behaviour otherwise unchanged.
import java.util.ArrayList;
import java.util.List;

public class fip
extends ixg {
    public static final char gdG = 'x';
    public static final char gdH = '@';
    public static final char gdI = ';';
    public static final int gdJ = 1024;
    public static final int gdK = 768;
    public static final int gdL = 60;
    public static final String gdM = Integer.toString(1024) + 'x' + Integer.toString(768) + '@' + Integer.toString(60);
    private String gdN = gdM;
    public static final String gdO = gdM + ';';
    private String gdP = gdO;
    public static final boolean gdQ = false;
    private boolean gdR = false;
    /** display mode: the live instance (fxx creates one) */
    static fip df64Instance;

    public fip() {
        df64Instance = this;   // display mode
    }

    @Override
    public void a(itp itp2) {
        ivd ivd2;
        ivd ivd3;
        if (itp2.bJD().getValue() != this.aPn()) {
            this.iH(itp2.bJD().getValue());
            this.aPk();
        }
        if (!this.a(ivd3 = fip.ja(itp2.bJB().getValue()), ivd2 = fip.ja(this.gdN), false)) {
            this.iX(itp2.bJB().getValue());
            this.m(ivd3.hFm, ivd3.bE, ivd3.jiB);
        }
    }

    @Override
    public void b(itp itp2) {
        itp2.bJB().iN(this.gdN);
        itp2.bJC().iN(this.gdP);
        itp2.bJD().pi(this.aPn());
    }

    private void aPk() {
        dur dur2 = this.bhR();
        dur2.oX(32);
        dur2.gp(this.aPn());
        this.MessageDelegator.a(dur2);
    }

    private void m(int n2, int n3, int n4) {
        dur dur2 = this.bhR();
        dur2.oX(64);
        dur2.oY(n2);
        dur2.oZ(n3);
        this.MessageDelegator.a(dur2);
    }

    private boolean a(ivd ivd2, ivd ivd3, boolean bl2) {
        if (ivd2.bE != ivd3.bE) {
            return false;
        }
        if (ivd2.hFm != ivd3.hFm) {
            return false;
        }
        return !bl2 || ivd2.jiB == ivd3.jiB;
    }

    public String aPl() {
        return this.gdN;
    }

    public void iX(String string) {
        this.gdN = string;
    }

    public String aPm() {
        return this.gdP;
    }

    public void iY(String string) {
        this.gdP = string;
    }

    public boolean aPn() {
        return this.gdR;
    }

    public void iH(boolean bl2) {
        this.gdR = bl2;
    }

    public static String an(List list) {
        StringBuilder stringBuilder = new StringBuilder();
        for (Object o : list) {
            ivd ivd2 = (ivd) o;
            stringBuilder.append(fip.n(ivd2.hFm, ivd2.bE, ivd2.jiB));
            stringBuilder.append(';');
        }
        return stringBuilder.toString();
    }

    public static String n(int n2, int n3, int n4) {
        StringBuilder stringBuilder = new StringBuilder();
        stringBuilder.append(n2);
        stringBuilder.append('x');
        stringBuilder.append(n3);
        stringBuilder.append('@');
        stringBuilder.append(n4);
        return stringBuilder.toString();
    }

    public static List iZ(String string) {
        ArrayList arrayList = kvs.cgy();
        int n2 = 0;
        int n3 = string.indexOf(59, n2);
        assert (n3 >= 0);
        while (n3 > 0) {
            String string2 = string.substring(n2, n3);
            arrayList.add(string2);
            n2 = n3 + 1;
            if (n2 >= string.length()) break;
            n3 = string.indexOf(59, n2);
        }
        return arrayList;
    }

    public static List ao(List list) {
        ArrayList arrayList = kvs.Il(list.size());
        for (Object o : list) {
            String string = (String) o;
            ivd ivd2 = fip.ja(string);
            if (ivd2 != null) {
                arrayList.add(ivd2);
                continue;
            }
            assert (false);
        }
        return arrayList;
    }

    public static int a(List list, String string, boolean bl2) {
        List list2 = fip.ao(list);
        ivd ivd2 = fip.ja(string);
        return fip.a(list2, ivd2, bl2);
    }

    public static int a(List list, ivd ivd2, boolean bl2) {
        int n2 = 0;
        for (Object o : list) {
            ivd ivd3 = (ivd) o;
            if (ivd3.bE != ivd2.bE) {
                ++n2;
                continue;
            }
            if (ivd3.hFm != ivd2.hFm) {
                ++n2;
                continue;
            }
            if (bl2 && ivd3.jiB != ivd2.hFm) {
                ++n2;
                continue;
            }
            return n2;
        }
        return -1;
    }

    public static ivd ja(String string) {
        int n2 = string.indexOf(120);
        if (n2 < 0) {
            assert (false);
            return null;
        }
        ivd ivd2 = new ivd();
        String string2 = string.substring(0, n2).trim();
        try {
            ivd2.hFm = Integer.parseInt(string2);
        }
        catch (NumberFormatException numberFormatException) {
            dkh.c(5, "SFVideoResolutionOptions", "getDisplayModeFromString() Could not parse this string: " + string2);
            ivd2.hFm = 1024;
        }
        ++n2;
        assert (n2 < string.length());
        int n3 = string.indexOf(64);
        if (n3 < 0) {
            assert (false);
            return null;
        }
        assert (n3 > n2);
        string2 = string.substring(n2, n3).trim();
        try {
            ivd2.bE = Integer.parseInt(string2);
        }
        catch (NumberFormatException numberFormatException) {
            dkh.c(5, "SFVideoResolutionOptions", "getDisplayModeFromString() Could not parse this string: " + string2);
            ivd2.bE = 768;
        }
        n2 = n3;
        ++n2;
        assert (n2 < string.length());
        n3 = string.length();
        assert (n3 > n2);
        string2 = string.substring(n2, n3).trim();
        try {
            ivd2.jiB = Integer.parseInt(string2);
        }
        catch (NumberFormatException numberFormatException) {
            dkh.c(5, "SFVideoResolutionOptions", "getDisplayModeFromString() Could not parse this string: " + string2);
            ivd2.jiB = 60;
        }
        return ivd2;
    }
    /**
     * display mode: one dur for the Display mode dropdown (mask 32, eHf = 0x44460000 | pick, eGX x eGY = the resolution
     * shown; mask 64 too when the player picked that resolution in this Apply). The 64-bit native switches the mode
     * (GameWindow::videoDisplay); the original never sets eHf, so its own mask 32 / 64 keep their meaning. The members are
     * updated so a(itp) after the Apply finds nothing left to send.
     */
    void df64Display(int pick, String resolution, boolean sizePicked) {
        ivd r = fip.ja(resolution);
        dur d = this.bhR();
        d.oX(32 | (sizePicked ? 64 : 0));
        d.gp(pick == 1);
        if (r != null) {
            d.oY(r.hFm);
            d.oZ(r.bE);
        }
        d.pa(0x44460000 | pick);
        this.MessageDelegator.a(d);
        this.iH(pick == 1);
        this.iX(resolution);
    }

    /** display mode: the resolution string differs from the applied one (sizes only, as a(itp)) */
    boolean df64SizeChanged(String resolution) {
        ivd a = fip.ja(resolution);
        ivd b = fip.ja(this.gdN);
        return a != null && b != null && !this.a(a, b, false);
    }
}
