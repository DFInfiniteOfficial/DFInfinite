/*
 * [holdings override 2026-10-21, notes/holdings_impl.md] SERVER-SIDE override of cak (the stored form of one clan city
 * element, inside the CITY storable fdt/euw). Source: Source/java_1048debug/cak.java, one change in aaM(): a stored
 * all-zero element GUID comes back as null (see the comment there). Installed in Source/server_host/classes only.
 */
import spenefett.util.SFGUID;
import spenefett.util.SFVector3;

public class cak
extends dox {
    private SFGUID dvi;
    private String dvj = null;
    private int dvk = -1;
    private int dvl = -1;
    private boolean dvm = false;
    private String aDH = null;
    private float dvn = 0.0f;
    private int dvo = -1;
    private boolean dvp = false;
    private int[] dvq;
    private int[] dvr;
    private String[] dvs;
    private int[] dvt;
    private int dvu;
    private int[] dvv;
    private SFVector3 Position;
    private jei Rotation;

    private cak() {
    }

    public cak(gfh gfh2) {
        this.b(gfh2);
    }

    public gfh aaM() {
        gfh gfh2 = new gfh();
        // [holdings] the plan files carry no element GUIDs (dvi null); the storage codec writes a null SFGUID in this
        // non-nullable proxy field as (0,0,0), and the city loaders (hax / ewj) then never match a stored element to its
        // plan element ("MatchingElementsCount: 0") and drop every built level. Give the loaders their null back.
        gfh2.hP(this.dvi != null && this.dvi.getGUID() == 0L ? null : this.dvi);
        gfh2.kq(this.dvj);
        gfh2.vR(this.dvk);
        gfh2.vS(this.dvl);
        gfh2.ka(this.dvm);
        gfh2.kr(this.aDH);
        gfh2.gu(this.dvn);
        gfh2.vU(this.dvo);
        gfh2.setEnabled(this.dvp);
        gfh2.D(this.dvq);
        gfh2.E(this.dvr);
        gfh2.r(this.dvs);
        gfh2.F(this.dvt);
        gfh2.vV(this.dvu);
        gfh2.G(this.dvv);
        gfh2.setPosition(this.Position);
        gfh2.setRotation(this.Rotation);
        return gfh2;
    }

    private void b(gfh gfh2) {
        this.dvi = gfh2.bdb();
        this.dvj = gfh2.bcM();
        this.dvk = gfh2.bcL();
        this.dvl = gfh2.bcN();
        this.dvm = gfh2.bcO();
        this.aDH = gfh2.mN();
        this.dvn = gfh2.bcZ();
        this.dvo = gfh2.bda();
        this.dvp = gfh2.isEnabled();
        this.dvq = gfh2.bdc();
        this.dvr = gfh2.bdd();
        this.dvs = gfh2.bde();
        this.dvt = gfh2.bdf();
        this.dvu = gfh2.bdg();
        this.dvv = gfh2.bdh();
        this.Position = gfh2.getPosition();
        this.Rotation = gfh2.getRotation();
    }
}

