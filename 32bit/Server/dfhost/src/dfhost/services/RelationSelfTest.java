package dfhost.services;

import java.util.ArrayList;
import java.util.List;

import spenefett.util.SFGUID;
import spenefett.util.SFVector3;

/**
 * Headless self test of RelationService (family 768): create / modify / delete / query relations through the real
 * request classes (782 lcu, 778 clc, 769 cmv, 770 gqd, 783 erk), the receipt rule (gbx with ckF = relation GUID,
 * sent for awP, or jse with a non-zero result), and child-follows-parent through the sensor index.
 *
 *   java -cp "classes;..\..\Client\Game\Build\All\test1048.jar" dfhost.services.RelationSelfTest     (from 32bit\Server\dfhost; exit 0 = pass)
 */
public final class RelationSelfTest {
    static int checks = 0, failures = 0;
    static final List<Object> responses = new ArrayList<Object>();

    public static void main(String[] args) {
        if (System.getProperty("dfhost.log") == null) System.setProperty("dfhost.log", dfhost.Home.path("data/dfhost_relation_selftest.log"));
        NativeServices.Sink sink = new NativeServices.Sink() {
            public void resource(Object r) { }
            public void ai(Object r) { }
            public void response(Object r) { responses.add(r); }
        };
        NativeServices s = new NativeServices(sink, NativeServices.DATA_ROOT, false);
        try {
            run(s);
        } catch (Throwable e) {
            failures++;
            System.out.println("FAIL: test threw " + e);
            e.printStackTrace(System.out);
        }
        System.out.println(s.relations.report());
        System.out.println((failures == 0 ? "RELATION SELFTEST PASSED" : "RELATION SELFTEST FAILED") + ": " + checks + " checks, " + failures + " failures");
        System.exit(failures == 0 ? 0 : 1);
    }

    static void run(NativeServices s) {
        RelationService rs = s.relations;
        SensorService ss = s.sensors;
        SFGUID mountObj = new SFGUID(300, 50000, 10500), mount = new SFGUID(300, 50000, 10501);   // aje (Java object) and its mesh engine object
        SFGUID riderObj = new SFGUID(300, 50001, 10400), rider = new SFGUID(300, 50001, 10409);
        SFGUID bagObj = new SFGUID(300, 50001, 10410), bag = new SFGUID(300, 50001, 10411);
        ss.objectCreated(mount, mountObj, null, 100500, new SFVector3(100f, 10f, 200f));
        ss.objectCreated(rider, riderObj, null, 100132, new SFVector3(0f, 0f, 0f));
        ss.objectCreated(bag, bagObj, null, 100200, new SFVector3(0f, 0f, 0f));

        // ---- 782 lcu: mount the rider (aje.xi: V=true, awP=true, RelationGUID = iU(), fWp, dIO=64, DeltaPos/DeltaRot)
        Object lcu = req("lcu", mountObj, new SFGUID(300, 50000, 777));
        Refl.set(lcu, "awP", Boolean.TRUE);
        Refl.set(lcu, "V", Boolean.TRUE);
        Refl.set(lcu, "RelationGUID", mount);
        Refl.set(lcu, "amv", mount);
        Refl.set(lcu, "amw", rider);
        Refl.set(lcu, "fWp", Boolean.TRUE);
        Refl.set(lcu, "dIO", Integer.valueOf(64));
        Refl.set(lcu, "DeltaPos", new SFVector3(0f, 1.2f, 0f));
        Refl.set(lcu, "DeltaRot", quat(0f, 0f, 0f, 1f));
        responses.clear();
        check("lcu consumed", s.handle(lcu));
        Object gbx = one("gbx");
        check("lcu receipt is gbx", gbx != null);
        if (gbx != null) {
            check("gbx.ckF = RelationGUID (the handle the dismount passes back)", mount.equals(Refl.get(gbx, "ckF")));
            check("gbx.pt = request GUID", new SFGUID(300, 50000, 777).equals(Refl.get(gbx, "pt")));
            check("gbx.ada = requester", mountObj.equals(Refl.get(gbx, "ada")));
            check("gbx.cW = 0", Refl.getInt(gbx, "cW") == 0);
        }
        RelationService.Rel r1 = rs.relation(mount);
        check("relation recorded under RelationGUID", r1 != null && rider.equals(r1.child) && mount.equals(r1.parent) && r1.collider && r1.flags == 0x10);
        check("childrenOf(mount) = rider", rs.childrenOf(mount).size() == 1 && rider.equals(rs.childrenOf(mount).get(0).child));
        check("parentsOf(rider) = mount", rs.parentsOf(rider).size() == 1);
        SensorService.Obj ro = ss.find(rider);
        check("rider placed at mount + delta on create (" + ro + ")", ro != null && near(ro.x, 100f) && near(ro.y, 11.2f) && near(ro.z, 200f));

        // ---- the mount moves and turns 90 degrees about Y: the rider follows (position, rotation)
        float s45 = (float) Math.sin(Math.PI / 4), c45 = (float) Math.cos(Math.PI / 4);
        ss.objectMoved(mount, 110f, 10f, 200f, 0f, s45, 0f, c45);
        ro = ss.find(rider);
        check("rider follows the mount's move (" + ro + ")", ro != null && near(ro.x, 110f) && near(ro.y, 11.2f) && near(ro.z, 200f));
        check("rider takes the mount's rotation", ro != null && near(ro.qy, s45) && near(ro.qw, c45));

        // ---- a second child with a delta along +Z: rotated by 90 deg about Y it ends up at +X (allocated relation GUID)
        Object lcu2 = req("lcu", bagObj, new SFGUID(300, 50001, 778));
        Refl.set(lcu2, "awP", Boolean.TRUE);
        Refl.set(lcu2, "amv", mount);
        Refl.set(lcu2, "amw", bag);
        Refl.set(lcu2, "dIO", Integer.valueOf(64));
        Refl.set(lcu2, "DeltaPos", new SFVector3(0f, 0f, 2f));
        responses.clear();
        s.handle(lcu2);
        Object gbx2 = one("gbx");
        SFGUID allocated = gbx2 == null ? null : (SFGUID) Refl.get(gbx2, "ckF");
        check("allocated relation GUID in the relation space", allocated != null && allocated.getObjectSpaceGUID() == RelationService.RELATION_SPACE);
        SensorService.Obj bo = ss.find(bag);
        check("rotated delta: bag at mount + 2 m along +X (" + bo + ")", bo != null && near(bo.x, 112f) && near(bo.y, 10f) && near(bo.z, 200f));
        check("two children of the mount", rs.childrenOf(mount).size() == 2);

        // ---- 778 clc dIO=256 (aje.e: rotation update, no receipt flags) on the first relation
        Object clc = req("clc", mountObj, new SFGUID(300, 50000, 779));
        Refl.set(clc, "RelationGUID", mount);
        Refl.set(clc, "amv", mount);
        Refl.set(clc, "amw", rider);
        Refl.set(clc, "dIO", Integer.valueOf(256));
        Refl.set(clc, "DeltaRot", quat(0f, 1f, 0f, 0f));   // 180 degrees about Y
        responses.clear();
        s.handle(clc);
        check("clc without receipt flags -> no response", responses.isEmpty());
        ro = ss.find(rider);
        check("rider rotation = mount (x) delta after the clc modify", ro != null && Math.abs(Math.abs(ro.qy) - s45) < 0.01f && Math.abs(Math.abs(ro.qw) - c45) < 0.01f && rs.relation(mount).qy == 1f);

        // ---- 778 clc for an unknown relation: -5; receipt only via awP, or via jse because the result is non-zero
        Object bad = req("clc", mountObj, new SFGUID(300, 50000, 780));
        Refl.set(bad, "RelationGUID", new SFGUID(300, 99, 99));
        Refl.set(bad, "amv", mount);
        Refl.set(bad, "amw", mount);
        Refl.set(bad, "dIO", Integer.valueOf(1));
        Refl.set(bad, "jse", Boolean.TRUE);
        responses.clear();
        s.handle(bad);
        Object gbxBad = one("gbx");
        check("unknown relation + ConditionalReceipt -> receipt", gbxBad != null);
        if (gbxBad != null) {
            check("unknown relation -> cW = -5 (SF_NOT_FOUND)", Refl.getInt(gbxBad, "cW") == NativeServices.SF_NOT_FOUND);
            check("unknown relation -> ckF = the RelationGUID passed in", new SFGUID(300, 99, 99).equals(Refl.get(gbxBad, "ckF")));
        }
        Object badQuiet = req("clc", mountObj, new SFGUID(300, 50000, 781));
        Refl.set(badQuiet, "RelationGUID", new SFGUID(300, 99, 98));
        Refl.set(badQuiet, "dIO", Integer.valueOf(1));
        responses.clear();
        s.handle(badQuiet);
        check("unknown relation without receipt flags -> nothing", responses.isEmpty());

        // ---- 778 clc dIO=1 (aje.xj dismount): relation gone, the rider stops following
        Object del = req("clc", mountObj, new SFGUID(300, 50000, 782));
        Refl.set(del, "RelationGUID", mount);
        Refl.set(del, "amv", mountObj);
        Refl.set(del, "amw", mountObj);
        Refl.set(del, "V", Boolean.TRUE);
        Refl.set(del, "dIO", Integer.valueOf(1));
        responses.clear();
        s.handle(del);
        check("dismount: relation removed", rs.relation(mount) == null && rs.childrenOf(mount).size() == 1 && rs.parentsOf(rider).isEmpty());
        ss.objectMoved(mount, 120f, 10f, 200f);
        ro = ss.find(rider);
        check("rider no longer follows (" + ro + ")", ro != null && near(ro.x, 110f));
        bo = ss.find(bag);
        check("bag still follows (" + bo + ")", bo != null && near(bo.x, 122f));

        // ---- removing the parent from the index: the child stays where it was, the relation stays (native: relation survives until deleted)
        ss.objectRemoved(mount);
        ss.objectMoved(bag, 1f, 1f, 1f);
        check("relation count after parent removal", rs.count() == 1);

        // ---- 769 cmv / 771 gkv: receipt with result 0 and no relation
        Object cmv = req("cmv", mountObj, new SFGUID(300, 50000, 783));
        Refl.set(cmv, "awP", Boolean.TRUE);
        Refl.set(cmv, "amv", mount);
        responses.clear();
        s.handle(cmv);
        Object gbx3 = one("gbx");
        check("cmv -> receipt 0 with ckF = amv", gbx3 != null && Refl.getInt(gbx3, "cW") == 0 && mount.equals(Refl.get(gbx3, "ckF")));
        check("cmv creates no relation", rs.count() == 1);

        // ---- 770 gqd (not handled by the native either) and 783 erk: consumed, no receipt even with awP
        Object gqd = req("gqd", mountObj, new SFGUID(300, 50000, 784));
        Refl.set(gqd, "awP", Boolean.TRUE);
        responses.clear();
        check("gqd consumed", s.handle(gqd));
        check("gqd -> no receipt (Unknown Relation Request)", responses.isEmpty());
        Object erk = req("erk", mountObj, new SFGUID(300, 50000, 785));
        Refl.set(erk, "awP", Boolean.TRUE);
        responses.clear();
        check("erk consumed", s.handle(erk));
        check("erk -> no receipt", responses.isEmpty());

        // ---- 775 hgf attach point (client class, but a record + receipt is kept)
        Object hgf = req("hgf", riderObj, new SFGUID(300, 50001, 786));
        Refl.set(hgf, "awP", Boolean.TRUE);
        Refl.set(hgf, "amv", rider);
        Refl.set(hgf, "amw", bag);
        Refl.set(hgf, "RelationGUID", new SFGUID(300, 50001, 10499));
        responses.clear();
        s.handle(hgf);
        Object gbx4 = one("gbx");
        check("hgf -> receipt with ckF = RelationGUID", gbx4 != null && new SFGUID(300, 50001, 10499).equals(Refl.get(gbx4, "ckF")));
        check("hgf recorded", rs.relation(new SFGUID(300, 50001, 10499)) != null && rs.count() == 2);

        // ---- report and diagnostic do not throw without a GameLogic in the JVM
        check("report line", rs.report().startsWith("relations: live=2"));
        String d = RelationService.diagnose(2);
        check("diagnose() answers (" + d.replace('\n', ' ').substring(0, Math.min(80, d.length())) + ")", d != null && d.startsWith("relations diag"));
        System.out.println(rs.report());
    }

    static Object req(String cls, SFGUID ada, SFGUID guid) {
        Object r = Refl.newInstance(cls);
        Refl.set(r, "ada", ada);
        Refl.set(r, "GUID", guid);
        return r;
    }

    static Object quat(float x, float y, float z, float w) {
        Object q = Refl.newInstance("jei");
        Refl.set(q, "x", Float.valueOf(x));
        Refl.set(q, "y", Float.valueOf(y));
        Refl.set(q, "z", Float.valueOf(z));
        Refl.set(q, "jxk", Float.valueOf(w));
        return q;
    }

    static Object one(String cls) {
        for (Object o : responses) if (o.getClass().getName().equals(cls)) return o;
        return null;
    }

    static boolean near(float a, float b) { return Math.abs(a - b) < 0.01f; }

    static void check(String what, boolean ok) {
        checks++;
        if (!ok) failures++;
        System.out.println((ok ? "ok   " : "FAIL ") + what);
    }
}
