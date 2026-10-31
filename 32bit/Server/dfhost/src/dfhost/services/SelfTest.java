package dfhost.services;

import java.util.ArrayList;
import java.util.List;

import spenefett.util.SFGUID;
import spenefett.util.SFVector3;

/**
 * Self test for the native service emulation: builds request objects the way the game's factories do
 * (reflection on the obfuscated classes), feeds them to NativeServices.handle() and checks the captured responses
 * field by field. Needs the game jar and the data root (navmesh / level / xml checks use real files).
 *
 *   cd 32bit\Client\Game\data\dev
 *   java -cp "../../../../Server/dfhost/classes;../../Build/All/test1048.jar" dfhost.services.SelfTest
 *
 * Exit code 0 = all checks passed.
 */
public final class SelfTest {
    private SelfTest() {}

    static final List<Object> resource = new ArrayList<Object>(), ai = new ArrayList<Object>(), responses = new ArrayList<Object>();
    static int checks = 0, failures = 0;

    public static void main(String[] args) {
        if (System.getProperty("dfhost.log") == null) System.setProperty("dfhost.log", dfhost.Home.path("data/dfhost_services_selftest.log"));
        NativeServices.Sink sink = new NativeServices.Sink() {
            public void resource(Object r) { resource.add(r); }
            public void ai(Object r) { ai.add(r); }
            public void response(Object r) { responses.add(r); }
        };
        NativeServices s = new NativeServices(sink, NativeServices.DATA_ROOT, false);
        try {
            if (args.length > 0 && "positions".equals(args[0])) sensors(s);
            else if (args.length > 0 && "shooter".equals(args[0])) shooter(s);
            else { run(s); shooter(s); }
        } catch (Throwable e) {
            failures++;
            System.out.println("FAIL: test threw " + e);
            e.printStackTrace(System.out);
        }
        System.out.println(s.report());
        System.out.println((failures == 0 ? "SELFTEST PASSED" : "SELFTEST FAILED") + ": " + checks + " checks, " + failures + " failures");
        System.exit(failures == 0 ? 0 : 1);
    }

    static void run(NativeServices s) {
        SFGUID obj = new SFGUID(300, 15064, 10002), engine = new SFGUID(300, 15064, 10002);

        // ---- resource: adf -> exm (file present below dfdata/xml)
        Object adf = Refl.newInstance("adf");
        Refl.set(adf, "ada", obj);
        Refl.set(adf, "bT", engine);
        Refl.set(adf, "aeI", "building//all//clan_cities//all_clanstone_chaos001.xml");
        Refl.set(adf, "ObjectType", 100321);
        Refl.set(adf, "ajr", 1);
        Refl.set(adf, "ajs", 8);
        take(s, adf, true);
        Object exm = one(resource, "adf");
        eq("exm.aFn", 1, ((spenefett.resource.response.SFResourceResponseBase) exm).aFn());
        eq("exm class", "exm", exm.getClass().getName());
        eq("exm.ada", obj, Refl.get(exm, "ada"));
        eq("exm.bT (engine GUID = request bT)", engine, Refl.get(exm, "bT"));
        eq("exm.cW", 0, Refl.getInt(exm, "cW"));
        eq("exm.ResourceType", 100321, Refl.getInt(exm, "ResourceType"));

        // the same instance again = stale pipe slot: consumed, no second response
        take(s, adf, true);
        eq("stale re-send answered", 0, resource.size());

        // adf with AssignGUID (0x80) and no bT -> fresh engine GUID
        Object adf2 = Refl.newInstance("adf");
        Refl.set(adf2, "ada", obj);
        Refl.set(adf2, "aeI", "building//all//clan_cities//all_clanstone_chaos001.xml");
        Refl.set(adf2, "ajs", 0x80);
        take(s, adf2, true);
        Object exm2 = one(resource, "adf AssignGUID");
        check("exm.bT assigned", Refl.get(exm2, "bT") != null && !obj.equals(Refl.get(exm2, "bT")));

        // missing file: lenient (default) answers OK, strict answers SF_NOT_FOUND with ResourceType -1
        Object adf3 = Refl.newInstance("adf");
        Refl.set(adf3, "ada", obj);
        Refl.set(adf3, "bT", engine);
        Refl.set(adf3, "aeI", "building//does//not//exist_selftest.xml");
        s.resource.strict = true;
        take(s, adf3, true);
        s.resource.strict = false;
        Object exm3 = one(resource, "adf missing");
        eq("exm(missing).cW", -5, Refl.getInt(exm3, "cW"));
        eq("exm(missing).ResourceType", -1, Refl.getInt(exm3, "ResourceType"));
        check("exm(missing).rX", String.valueOf(Refl.get(exm3, "rX")).contains("exist_selftest"));

        // ---- resource: gws -> eyu carries the spawn transform from the attached move request (gng)
        Object gng = Refl.newInstance("gng");
        SFVector3 spawnPos = new SFVector3(5400.8f, 219.4f, -3250.4f);
        Refl.set(gng, "Position", spawnPos);
        Object gws = Refl.newInstance("gws");
        Refl.set(gws, "ada", obj);
        Refl.set(gws, "bT", obj);
        Refl.set(gws, "aeI", "building//all//clan_cities//all_clanstone_chaos001.xml");
        Refl.set(gws, "cvc", gng);
        take(s, gws, true);
        Object eyu = one(resource, "gws");
        eq("eyu.aFn", 4, ((spenefett.resource.response.SFResourceResponseBase) eyu).aFn());
        eq("eyu.cW", 0, Refl.getInt(eyu, "cW"));
        eq("eyu.Position", spawnPos, Refl.get(eyu, "Position"));
        check("eyu.Rotation not null", Refl.get(eyu, "Rotation") != null);

        // ---- resource: kkc -> csa (level present / missing)
        Object kkc = Refl.newInstance("kkc");
        Refl.set(kkc, "ada", new SFGUID(101, 8, 8));
        Refl.set(kkc, "dYt", "t19.lvl");
        take(s, kkc, true);
        Object csa = one(resource, "kkc");
        eq("csa.aFn", 8, ((spenefett.resource.response.SFResourceResponseBase) csa).aFn());
        eq("csa.cW", 0, Refl.getInt(csa, "cW"));
        eq("csa.dYt", "t19.lvl", Refl.get(csa, "dYt"));
        eq("csa.ada", new SFGUID(101, 8, 8), Refl.get(csa, "ada"));
        Object kkc2 = Refl.newInstance("kkc");
        Refl.set(kkc2, "ada", new SFGUID(101, 8, 8));
        Refl.set(kkc2, "dYt", "no_such_level_selftest.lvl");
        take(s, kkc2, true);
        eq("csa(missing).cW", -1, Refl.getInt(one(resource, "kkc missing"), "cW"));

        // ---- AI: hbt load navmesh -> cso
        SFGUID sp = new SFGUID(7000, 26, 1001231);
        Object hbt = ai("hbt", 7, sp, new SFGUID(0, 0, 41));
        Refl.set(hbt, "FileName", "nm_s20_spawns_01");
        take(s, hbt, true);
        Object cso = one(ai, "hbt");
        eq("cso.apS", 5, ((spenefett.airesponse.SFAIResponseBase) cso).apS());
        eq("cso.cW", 0, Refl.getInt(cso, "cW"));
        eq("cso.FileName", "nm_s20_spawns_01", Refl.get(cso, "FileName"));
        eq("cso.ada", sp, Refl.get(cso, "ada"));
        eq("cso.pt (request GUID)", new SFGUID(0, 0, 41), Refl.get(cso, "pt"));
        int handle = Refl.getInt(cso, "cLE");
        check("cso.cLE >= 1", handle >= 1);
        check("cso.dYQ (size) > 0", Refl.getInt(cso, "dYQ") > 0);

        Object hbtMissing = ai("hbt", 7, sp, new SFGUID(0, 0, 42));
        Refl.set(hbtMissing, "FileName", "nm_a05_spawns_01");   // a real spawnpoint whose navmesh was never generated
        take(s, hbtMissing, true);
        Object csoMissing = one(ai, "hbt missing");
        eq("cso(missing).cW (SF_NOT_FOUND)", -5, Refl.getInt(csoMissing, "cW"));
        eq("cso(missing).cLE", -1, Refl.getInt(csoMissing, "cLE"));

        // ---- AI: dki random points -> gnc (hup never null)
        Object dki = ai("dki", 6, sp, new SFGUID(0, 0, 43));
        Refl.set(dki, "etE", handle);
        Refl.set(dki, "etD", 100);
        Refl.set(dki, "Radius", 130f);
        Refl.set(dki, "Position", new SFVector3(2669.5f, 254.4f, -1646.9f));
        take(s, dki, true);
        Object gnc = one(ai, "dki");
        eq("gnc.apS", 3, ((spenefett.airesponse.SFAIResponseBase) gnc).apS());
        eq("gnc.cW", 0, Refl.getInt(gnc, "cW"));
        check("gnc.hup not null", Refl.get(gnc, "hup") != null);
        Object dkiBad = ai("dki", 6, sp, new SFGUID(0, 0, 44));
        Refl.set(dkiBad, "etE", 999999);
        take(s, dkiBad, true);
        Object gncBad = one(ai, "dki bad handle");
        eq("gnc(bad handle).cW", -5, Refl.getInt(gncBad, "cW"));
        check("gnc(bad handle).hup not null", Refl.get(gncBad, "hup") != null);

        // ---- AI: bqq path -> dvg; gdi random path -> cxz; hwl point -> hns
        Object bqq = ai("bqq", 4, sp, new SFGUID(0, 0, 45));
        Refl.set(bqq, "cLE", handle);
        Refl.set(bqq, "cLC", new SFVector3(1, 0, 1));
        Refl.set(bqq, "cLF", new SFVector3(9, 0, 9));
        take(s, bqq, true);
        Object dvg = one(ai, "bqq");
        eq("dvg.apS", 1, ((spenefett.airesponse.SFAIResponseBase) dvg).apS());
        eq("dvg.cW", 0, Refl.getInt(dvg, "cW"));
        eq("dvg.pt", new SFGUID(0, 0, 45), Refl.get(dvg, "pt"));
        if (!NativeServices.STRAIGHT_PATHS) {
            eq("dvg.egz (no source polygon)", -1, Refl.getInt(dvg, "egz"));
            eq("dvg.egA length", 0, ((Object[]) Refl.get(dvg, "egA")).length);
        }
        Object gdi = ai("gdi", 5, sp, new SFGUID(0, 0, 46));
        Refl.set(gdi, "cLE", 424242);
        Refl.set(gdi, "cLC", new SFVector3(1, 0, 1));
        take(s, gdi, true);
        Object cxz = one(ai, "gdi");
        eq("cxz.apS", 2, ((spenefett.airesponse.SFAIResponseBase) cxz).apS());
        eq("cxz.cW (handle not loaded)", -5, Refl.getInt(cxz, "cW"));
        Object hwl = ai("hwl", 1, sp, new SFGUID(0, 0, 47));
        Refl.set(hwl, "cLE", handle);
        SFVector3 p = new SFVector3(3, 4, 5);
        Refl.set(hwl, "dxd", p);
        take(s, hwl, true);
        Object hns = one(ai, "hwl");
        eq("hns.apS", 4, ((spenefett.airesponse.SFAIResponseBase) hns).apS());
        eq("hns.cW", 0, Refl.getInt(hns, "cW"));
        eq("hns.dxd", p, Refl.get(hns, "dxd"));

        // ---- AI: real navmesh queries on nm_s18_spawns_02 (spawnpoint s18_spawns_02, radius 100)
        Object hbt2 = ai("hbt", 7, sp, new SFGUID(0, 0, 70));
        Refl.set(hbt2, "FileName", "nm_s18_spawns_02");
        Refl.set(hbt2, "hRB", true);
        take(s, hbt2, true);
        Object cso2 = one(ai, "hbt s18_spawns_02");
        eq("cso2.cW", 0, Refl.getInt(cso2, "cW"));
        int h2 = Refl.getInt(cso2, "cLE");
        eq("cso2.dYP (indices, hRB)", 3 * 2366, ((int[]) Refl.get(cso2, "dYP")).length);
        eq("cso2.dYR (vertices, hRB)", 1618, ((SFVector3[]) Refl.get(cso2, "dYR")).length);
        SFVector3 spPos = new SFVector3(2360.984f, 296.991f, -1198.213f);
        Object dki2 = ai("dki", 6, sp, new SFGUID(0, 0, 71));
        Refl.set(dki2, "etE", h2);
        Refl.set(dki2, "etD", 100);
        Refl.set(dki2, "Radius", 100f);
        Refl.set(dki2, "Position", spPos);
        take(s, dki2, true);
        Object gnc2 = one(ai, "dki s18_spawns_02");
        SFVector3[] hup = (SFVector3[]) Refl.get(gnc2, "hup");
        eq("gnc2.cW", 0, Refl.getInt(gnc2, "cW"));
        eq("gnc2.hup length (100 spawn positions)", 100, hup.length);
        boolean within = true;
        for (SFVector3 q : hup) within &= Math.hypot(q.x - spPos.x, q.z - spPos.z) < 100 / Math.sqrt(3) + 15;
        check("gnc2.hup within Radius/sqrt(3) (+ height slack)", within);
        Object hwl2 = ai("hwl", 1, sp, new SFGUID(0, 0, 72));
        Refl.set(hwl2, "cLE", h2);
        Refl.set(hwl2, "dxd", hup[0]);
        take(s, hwl2, true);
        Object hns2 = one(ai, "hwl on mesh");
        eq("hns2.irU (spawn position is inside)", true, Refl.get(hns2, "irU"));
        check("hns2.etE >= 0", Refl.getInt(hns2, "etE") >= 0);
        Object hwl3 = ai("hwl", 1, sp, new SFGUID(0, 0, 73));
        Refl.set(hwl3, "cLE", h2);
        Refl.set(hwl3, "dxd", new SFVector3(hup[0].x, hup[0].y + 10, hup[0].z));
        take(s, hwl3, true);
        eq("hns3.irU (10 m above the mesh)", false, Refl.get(one(ai, "hwl above mesh"), "irU"));
        Object bqq2 = ai("bqq", 4, sp, new SFGUID(0, 0, 74));
        Refl.set(bqq2, "cLE", h2);
        Refl.set(bqq2, "cLC", spPos);
        Refl.set(bqq2, "cLF", hup[hup.length - 1]);
        take(s, bqq2, true);
        Object dvg2 = one(ai, "bqq on mesh");
        eq("dvg2.cW", 0, Refl.getInt(dvg2, "cW"));
        check("dvg2.egz (source triangle) >= 0", Refl.getInt(dvg2, "egz") >= 0);
        check("dvg2.egy (destination triangle) >= 0", Refl.getInt(dvg2, "egy") >= 0);
        spenefett.util.SFVector2[] way = (spenefett.util.SFVector2[]) Refl.get(dvg2, "egA");
        check("dvg2.egA has >= 2 waypoints", way.length >= 2);
        check("dvg2.egA ends at the destination (x, z)", way.length > 0 && Math.abs(way[way.length - 1].x - hup[hup.length - 1].x) < 0.01f
                && Math.abs(way[way.length - 1].y - hup[hup.length - 1].z) < 0.01f);
        Object gdi2 = ai("gdi", 5, sp, new SFGUID(0, 0, 75));
        Refl.set(gdi2, "cLE", h2);
        Refl.set(gdi2, "cLC", spPos);
        take(s, gdi2, true);
        Object cxz2 = one(ai, "gdi on mesh");
        check("cxz2 random path has >= 2 waypoints", ((Object[]) Refl.get(cxz2, "egA")).length >= 2);
        check("cxz2.egz/egy >= 0", Refl.getInt(cxz2, "egz") >= 0 && Refl.getInt(cxz2, "egy") >= 0);

        // ---- AI: kh generate -> gnp (fm true only when the pathgraph exists, rr deletes the file on false)
        Object kh = ai("kh", 2, sp, new SFGUID(0, 0, 48));
        Refl.set(kh, "FileName", "nm_s20_spawns_01");
        take(s, kh, true);
        Object gnp = one(ai, "kh");
        eq("gnp.apS", 0, ((spenefett.airesponse.SFAIResponseBase) gnp).apS());
        eq("gnp.fm (existing file)", true, Refl.get(gnp, "fm"));
        Object kh2 = ai("kh", 2, sp, new SFGUID(0, 0, 49));
        Refl.set(kh2, "FileName", "nm_selftest_missing");
        take(s, kh2, true);
        eq("gnp.fm (missing file)", false, Refl.get(one(ai, "kh missing"), "fm"));

        // ---- AI: gqj unload -> hei
        Object gqj = ai("gqj", 8, sp, new SFGUID(0, 0, 50));
        Refl.set(gqj, "cLE", handle);
        take(s, gqj, true);
        Object hei = one(ai, "gqj");
        eq("hei.apS", 6, ((spenefett.airesponse.SFAIResponseBase) hei).apS());
        eq("hei.cLE", handle, Refl.getInt(hei, "cLE"));
        eq("hei.fm (was loaded)", true, Refl.get(hei, "fm"));
        Object gqj2 = ai("gqj", 8, sp, new SFGUID(0, 0, 51));
        Refl.set(gqj2, "cLE", handle);
        take(s, gqj2, true);
        eq("hei.fm (already unloaded)", false, Refl.get(one(ai, "gqj again"), "fm"));
        // after unload, queries on that handle are SF_NOT_FOUND
        Object dkiAfter = ai("dki", 6, sp, new SFGUID(0, 0, 52));
        Refl.set(dkiAfter, "etE", handle);
        take(s, dkiAfter, true);
        eq("gnc(after unload).cW", -5, Refl.getInt(one(ai, "dki after unload"), "cW"));

        // ---- AI: ewp writes a file natively, no response
        Object ewp = ai("ewp", 9, sp, new SFGUID(0, 0, 53));
        take(s, ewp, true);
        eq("ewp response count", 0, ai.size());

        // ---- SFRequestBase: receipt only when awP is set; family base response (1026 -> family 1024 -> agy)
        Object dyu = Refl.newInstance("dyu");
        Refl.set(dyu, "ada", obj);
        Refl.set(dyu, "GUID", new SFGUID(0, 0, 60));
        Refl.set(dyu, "bT", engine);
        take(s, dyu, true);
        eq("no receipt requested -> no response", 0, responses.size());
        Object dyu2 = Refl.newInstance("dyu");
        Refl.set(dyu2, "ada", obj);
        Refl.set(dyu2, "GUID", new SFGUID(0, 0, 61));
        Refl.set(dyu2, "bT", engine);
        Refl.set(dyu2, "awP", true);
        take(s, dyu2, true);
        Object agy = one(responses, "dyu receipt");
        eq("receipt class", "agy", agy.getClass().getName());
        eq("receipt.azW", 1024, ((spenefett.response.SFResponseBase) agy).azW());
        eq("receipt.ada", obj, Refl.get(agy, "ada"));
        eq("receipt.pt", new SFGUID(0, 0, 61), Refl.get(agy, "pt"));
        eq("receipt.ckF", engine, Refl.get(agy, "ckF"));
        eq("receipt.cW", 0, Refl.getInt(agy, "cW"));

        sensors(s);

        // ---- audio resource request -> ll with SF_NOT_SUPPORTED (no audio module on a server)
        Object aci = Refl.newInstance("aci");
        Refl.set(aci, "ada", obj);
        Refl.set(aci, "bT", engine);
        Refl.set(aci, "aeI", "3DAudioSpellStart.xml");
        take(s, aci, true);
        Object ll = one(resource, "aci");
        eq("ll.aFn", 6, ((spenefett.resource.response.SFResourceResponseBase) ll).aFn());
        eq("ll.cW", -3, Refl.getInt(ll, "cW"));
        eq("ll.bT", engine, Refl.get(ll, "bT"));

        // ---- unknown resource request type (renderer-side eo, type 3): consumed, counted, no response
        Object eo = Refl.newInstance("eo");
        Refl.set(eo, "ada", obj);
        take(s, eo, true);
        eq("unknown resource request answered", 0, resource.size());

        // ---- non-request objects are not ours
        take(s, "not a request", false);
    }

    // ------------------------------------------------------------------ sensor manager (family 512)
    static Object sensorReq(String cls, SFGUID ada, SFGUID guid, SFGUID ab, boolean receipt) {
        Object r = Refl.newInstance(cls);
        Refl.set(r, "ada", ada);
        Refl.set(r, "GUID", guid);
        Refl.set(r, "ab", ab);
        Refl.set(r, "awP", receipt);
        return r;
    }

    static Object bog(SFGUID ada, SFGUID engine, float x, float y, float z) {
        Object m = Refl.newInstance("bog");
        Refl.set(m, "ada", ada);
        Refl.set(m, "GUID", new SFGUID(0, 0, 900));
        Refl.set(m, "bT", engine);
        Refl.set(m, "cIB", 8);
        Refl.set(m, "cIC", x);
        Refl.set(m, "cID", y);
        Refl.set(m, "cIE", z);
        Refl.set(m, "cIF", 1f);
        return m;
    }

    static void sensors(NativeServices s) {
        SensorService ss = s.sensors;
        responses.clear();
        // a far-away test world: three engine objects, as adf would have registered them
        int base = ss.objectCount();                              // objects the resource tests above registered
        SFGUID spawn = new SFGUID(400, 15066, 10558);            // an eal spawnpoint (requesting object)
        SFGUID pEngine = new SFGUID(300, 0xFFFFFF0, 5001), pOwner = new SFGUID(300, 50000, 10401);   // a player character's mesh object
        SFGUID mEngine = new SFGUID(300, 0xFFFFFF0, 5002), mOwner = new SFGUID(300, 1100007, 10402); // a monster
        SFGUID wEngine = new SFGUID(300, 0xFFFFFF0, 5003), wOwner = new SFGUID(300, 15067, 10403);   // a world object far outside
        ss.objectCreated(pEngine, pOwner, null, 777001, new SFVector3(20010f, 100f, 20005f));
        ss.objectCreated(mEngine, mOwner, null, 777002, new SFVector3(20040f, 100f, 20000f));
        ss.objectCreated(wEngine, wOwner, null, 777003, new SFVector3(20500f, 100f, 20000f));
        eq("index size", base + 3, ss.objectCount());

        // ---- 534 fkv static sphere, Receipt with the DUMMY placeholder -> engine-assigned sensor GUID in ckF (ahv pattern)
        Object fkv = sensorReq("fkv", spawn, new SFGUID(0, 0, 700), SFGUID.DUMMY_GUID, true);
        Refl.set(fkv, "wC", 60f);
        Refl.set(fkv, "wB", 0.5f);
        Refl.set(fkv, "wD", true);
        Refl.set(fkv, "wE", true);
        Refl.set(fkv, "ggh", new SFVector3(20000f, 100f, 20000f));
        take(s, fkv, true);
        Object fwe = one(responses, "fkv receipt");
        eq("fkv receipt class", "fwe", fwe.getClass().getName());
        eq("fkv receipt.azW", 512, ((spenefett.response.SFResponseBase) fwe).azW());
        eq("fkv receipt.ada", spawn, Refl.get(fwe, "ada"));
        eq("fkv receipt.pt", new SFGUID(0, 0, 700), Refl.get(fwe, "pt"));
        eq("fkv receipt.cW", 0, Refl.getInt(fwe, "cW"));
        SFGUID sensorGuid = (SFGUID) Refl.get(fwe, "ckF");
        check("fkv receipt.ckF is an engine-assigned sensor GUID", sensorGuid != null && !sensorGuid.equals(SFGUID.DUMMY_GUID) && sensorGuid.getObjectSpaceGUID() == SensorService.SENSOR_SPACE);
        check("sensor registered under ckF", ss.sensor(sensorGuid) != null);

        // first evaluation: the two objects inside -> one kqf with entered = {player, monster}, nothing left
        ss.tick(1.0);
        Object kqf = one(responses, "kqf initial contents");
        eq("kqf class", "kqf", kqf.getClass().getName());
        eq("kqf.azW", 532, ((spenefett.response.SFResponseBase) kqf).azW());
        eq("kqf.ada (routed to the spawnpoint)", spawn, Refl.get(kqf, "ada"));
        eq("kqf.pt (create request)", new SFGUID(0, 0, 700), Refl.get(kqf, "pt"));
        eq("kqf.ckF (sensor)", sensorGuid, Refl.get(kqf, "ckF"));
        eq("kqf.cW", 0, Refl.getInt(kqf, "cW"));
        SFGUID[] kGC = (SFGUID[]) Refl.get(kqf, "kGC");
        SFGUID[] kGB = (SFGUID[]) Refl.get(kqf, "kGB");
        int[] egv = (int[]) Refl.get(kqf, "egv");
        SFVector3[] kGD = (SFVector3[]) Refl.get(kqf, "kGD");
        eq("kqf entered count", 2, kGC.length);
        eq("kqf arrays same length", true, kGB.length == 2 && egv.length == 2 && kGD.length == 2);
        int ip = pOwner.equals(kGC[0]) ? 0 : 1;
        eq("kqf.kGC[player] = owner GUID", pOwner, kGC[ip]);
        eq("kqf.kGB[player] = engine GUID", pEngine, kGB[ip]);
        eq("kqf.egv[player] = resource type", 777001, egv[ip]);
        eq("kqf.kGD[player] = position", new SFVector3(20010f, 100f, 20005f), kGD[ip]);
        eq("kqf.kGC[monster]", mOwner, kGC[1 - ip]);
        eq("kqf.kGE (left) empty", 0, ((SFGUID[]) Refl.get(kqf, "kGE")).length);
        // not due yet, then due with no change: silence
        ss.tick(1.2);
        ss.tick(1.6);
        eq("no change -> no kqf", 0, responses.size());

        // the player walks out through a bog move request (family 1024, no receipt): the next evaluation reports it as left
        take(s, bog(pOwner, pEngine, 20100f, 100f, 20000f), true);
        eq("bog consumed without response", 0, responses.size());
        ss.tick(2.2);
        Object kqf2 = one(responses, "kqf left");
        eq("kqf2 entered empty", 0, ((SFGUID[]) Refl.get(kqf2, "kGC")).length);
        SFGUID[] kGE = (SFGUID[]) Refl.get(kqf2, "kGE");
        eq("kqf2 left count", 1, kGE.length);
        eq("kqf2 left = player owner GUID", pOwner, kGE[0]);
        // and back in: entered again
        take(s, bog(pOwner, pEngine, 20020f, 100f, 20000f), true);
        ss.tick(2.8);
        Object kqf3 = one(responses, "kqf re-entered");
        eq("kqf3 entered = player", pOwner, ((SFGUID[]) Refl.get(kqf3, "kGC"))[0]);

        // the client position stream (20483 exx to (node, M, obj)) moves every object of character M
        Object exx = Refl.newInstance("exx");
        Object mq = Refl.newInstance("mq", new Class<?>[] { int.class, int.class, int.class, int.class, float.class, float.class, float.class, float.class, boolean.class },
                new Object[] { 1, (int) (65536f * 20400f), (int) (65536f * 100f), (int) (65536f * 20000f), 0f, 0f, 0f, 1f, false });
        Refl.set(exx, "aQa", mq);
        ((spenefett.gamelogic.message.SFMessageBase) exx).hD(new SFGUID(300, 50000, 10100));
        ss.observeMessage(exx);
        SensorService.Obj po = ss.find(pEngine);
        eq("exx moved the character's object (x)", 20400f, po.x);
        ss.tick(3.4);
        Object kqf4 = one(responses, "kqf left after exx");
        eq("kqf4 left = player", pOwner, ((SFGUID[]) Refl.get(kqf4, "kGE"))[0]);

        // removing the monster (1026 dyu) reports it as left
        Object dyuM = Refl.newInstance("dyu");
        Refl.set(dyuM, "ada", mOwner);
        Refl.set(dyuM, "GUID", new SFGUID(0, 0, 701));
        Refl.set(dyuM, "bT", mEngine);
        take(s, dyuM, true);
        eq("index size after remove", base + 2, ss.objectCount());
        ss.tick(4.0);
        Object kqf5 = one(responses, "kqf after remove");
        eq("kqf5 left = monster", mOwner, ((SFGUID[]) Refl.get(kqf5, "kGE"))[0]);

        // ---- type filter (wI) and the eal pattern: ab chosen by the Java, no receipt
        SFGUID ealSensor = new SFGUID(400, 15066, 20001);
        Object fkv2 = sensorReq("fkv", spawn, new SFGUID(0, 0, 702), ealSensor, false);
        Refl.set(fkv2, "wC", 1000f);
        Refl.set(fkv2, "wB", 0f);
        Refl.set(fkv2, "wD", true);
        Refl.set(fkv2, "wE", true);
        Refl.set(fkv2, "wI", new int[] { 777003 });
        Refl.set(fkv2, "ggh", new SFVector3(20000f, 100f, 20000f));
        take(s, fkv2, true);
        eq("eal-style create: no receipt", 0, responses.size());
        check("sensor registered under the Java's ab", ss.sensor(ealSensor) != null);
        check("wB=0 clamped to one evaluation period", ss.sensor(ealSensor).interval > 0);
        ss.tick(5.0);
        Object kqf6 = one(responses, "filtered kqf");
        eq("filtered kqf.ada", spawn, Refl.get(kqf6, "ada"));
        eq("filtered: only the world object (type 777003) reported", 1, ((SFGUID[]) Refl.get(kqf6, "kGC")).length);
        eq("filtered: owner", wOwner, ((SFGUID[]) Refl.get(kqf6, "kGC"))[0]);

        // ---- 535 agc delete: unknown -> SF_NOT_FOUND receipt; known with aqi -> cxy with the lost contents, then receipt
        Object agcBad = sensorReq("agc", spawn, new SFGUID(0, 0, 703), new SFGUID(400, 15066, 29999), true);
        take(s, agcBad, true);
        Object badReceipt = one(responses, "delete unknown receipt");
        eq("delete unknown -> cW SF_NOT_FOUND", -5, Refl.getInt(badReceipt, "cW"));
        Object agcCond = sensorReq("agc", spawn, new SFGUID(0, 0, 704), new SFGUID(400, 15066, 29998), false);
        Refl.set(agcCond, "jse", true);
        take(s, agcCond, true);
        eq("conditional receipt only on failure -> fwe", 1, responses.size());
        eq("conditional receipt cW", -5, Refl.getInt(responses.remove(0), "cW"));
        Object agc = sensorReq("agc", spawn, new SFGUID(0, 0, 705), ealSensor, true);
        Refl.set(agc, "aqi", true);
        take(s, agc, true);
        eq("delete with ReportLostStuff -> cxy + receipt", 2, responses.size());
        Object cxy = responses.remove(0);
        eq("cxy class", "cxy", cxy.getClass().getName());
        eq("cxy.ada", spawn, Refl.get(cxy, "ada"));
        eq("cxy lost = world object", wOwner, ((SFGUID[]) Refl.get(cxy, "egu"))[0]);
        eq("cxy types", 777003, ((int[]) Refl.get(cxy, "egv"))[0]);
        Object delReceipt = responses.remove(0);
        eq("delete receipt.ckF = sensor", ealSensor, Refl.get(delReceipt, "ckF"));
        eq("delete receipt.cW", 0, Refl.getInt(delReceipt, "cW"));
        check("sensor gone", ss.sensor(ealSensor) == null);
        Object agcCond2 = sensorReq("agc", spawn, new SFGUID(0, 0, 706), sensorGuid, false);
        Refl.set(agcCond2, "jse", true);
        take(s, agcCond2, true);
        eq("conditional receipt, success -> nothing", 0, responses.size());
        check("first sensor gone too", ss.sensor(sensorGuid) == null);

        // ---- 533 elo: sphere attached to an engine object follows it
        SFGUID guard = new SFGUID(300, 15066, 10700);
        Object elo = sensorReq("elo", guard, new SFGUID(0, 0, 707), new SFGUID(300, 15066, 20002), true);
        Refl.set(elo, "dzd", pEngine);
        Refl.set(elo, "wC", 30f);
        Refl.set(elo, "wB", 0.1f);
        Refl.set(elo, "wD", true);
        Refl.set(elo, "wE", true);
        take(s, elo, true);
        eq("elo receipt cW", 0, Refl.getInt(one(responses, "elo receipt"), "cW"));
        ss.objectCreated(mEngine, mOwner, null, 777002, new SFVector3(20410f, 100f, 20000f));   // monster re-created 10 m from the player
        ss.tick(6.0);
        Object kqf7 = one(responses, "attached sphere contents");
        eq("attached: monster seen, not the carrier itself", 1, ((SFGUID[]) Refl.get(kqf7, "kGC")).length);
        eq("attached: monster owner", mOwner, ((SFGUID[]) Refl.get(kqf7, "kGC"))[0]);
        take(s, bog(pOwner, pEngine, 21000f, 100f, 20000f), true);   // the carrier walks away
        ss.tick(6.5);
        eq("attached: monster left", mOwner, ((SFGUID[]) Refl.get(one(responses, "attached left"), "kGE"))[0]);
        Object agcElo = sensorReq("agc", guard, new SFGUID(0, 0, 708), new SFGUID(300, 15066, 20002), false);
        take(s, agcElo, true);

        // ---- 532 geb area of interest with the idi pattern (ab = bvd.cUz placeholder, Receipt): fif for the outer radius, joe for the inner
        SFGUID aoiObj = new SFGUID(300, 15064, 10800);
        Object geb = sensorReq("geb", aoiObj, new SFGUID(0, 0, 709), new SFGUID(100, 666, 666), true);
        Refl.set(geb, "InnerRadius", 50f);
        Refl.set(geb, "OuterRadius", 300f);
        Refl.set(geb, "hKE", -77841);
        Refl.set(geb, "hKF", -2044113);
        Refl.set(geb, "ggh", new SFVector3(20400f, 100f, 20000f));
        take(s, geb, true);
        Object gebReceipt = one(responses, "geb receipt");
        SFGUID aoiGuid = (SFGUID) Refl.get(gebReceipt, "ckF");
        check("geb receipt.ckF assigned (not the cUz placeholder)", aoiGuid != null && aoiGuid.getObjectSpaceGUID() == SensorService.SENSOR_SPACE);
        ss.tick(7.0);
        // monster at 10 m (inner + outer), world object at 100 m (outer only), player at 600 m (outside)
        eq("aoi: fif + joe", 2, responses.size());
        Object fif = responses.remove(0), joe = responses.remove(0);
        eq("fif class", "fif", fif.getClass().getName());
        eq("fif.azW", 530, ((spenefett.response.SFResponseBase) fif).azW());
        eq("fif.ada", aoiObj, Refl.get(fif, "ada"));
        eq("fif.ckF", aoiGuid, Refl.get(fif, "ckF"));
        eq("fif entered (outer) count", 2, ((SFGUID[]) Refl.get(fif, "egu")).length);
        eq("fif types length", 2, ((int[]) Refl.get(fif, "egv")).length);
        eq("joe class", "joe", joe.getClass().getName());
        eq("joe.azW", 531, ((spenefett.response.SFResponseBase) joe).azW());
        eq("joe entered (inner) = monster only", 1, ((SFGUID[]) Refl.get(joe, "jMN")).length);
        eq("joe entered = monster owner", mOwner, ((SFGUID[]) Refl.get(joe, "jMN"))[0]);
        // 540 hqy: shrink the inner radius under 10 m -> the monster leaves the inner set (joe.jMO), stays in the outer
        Object hqy = sensorReq("hqy", aoiObj, new SFGUID(0, 0, 710), aoiGuid, false);
        Refl.set(hqy, "InnerRadius", 5f);
        Refl.set(hqy, "OuterRadius", 300f);
        take(s, hqy, true);
        ss.tick(7.5);
        Object joe2 = one(responses, "joe after radius change");
        eq("joe2 class", "joe", joe2.getClass().getName());
        eq("joe2 left inner = monster", mOwner, ((SFGUID[]) Refl.get(joe2, "jMO"))[0]);
        // 541 jlc: move the AOI 2 km away -> everything leaves the outer set
        Object jlc = sensorReq("jlc", aoiObj, new SFGUID(0, 0, 711), aoiGuid, true);
        Refl.set(jlc, "gmY", new SFVector3(22400f, 100f, 20000f));
        take(s, jlc, true);
        eq("jlc receipt cW", 0, Refl.getInt(one(responses, "jlc receipt"), "cW"));
        ss.tick(8.0);
        Object fif2 = one(responses, "fif after move");
        eq("fif2 left count", 2, ((SFGUID[]) Refl.get(fif2, "egx")).length);
        // 541 on an unknown sensor -> SF_NOT_FOUND
        Object jlcBad = sensorReq("jlc", aoiObj, new SFGUID(0, 0, 712), new SFGUID(300, 15064, 29997), true);
        Refl.set(jlcBad, "gmY", new SFVector3());
        take(s, jlcBad, true);
        eq("jlc unknown -> SF_NOT_FOUND", -5, Refl.getInt(one(responses, "jlc bad receipt"), "cW"));

        // ---- 531 eij attached AOI to an object this host has not seen: lenient default = dormant sensor, cW 0
        Object eij = sensorReq("eij", aoiObj, new SFGUID(0, 0, 713), new SFGUID(100, 666, 666), true);
        Refl.set(eij, "dzd", new SFGUID(300, 0xFFFFFF0, 9999));
        Refl.set(eij, "InnerRadius", 300f);
        Refl.set(eij, "OuterRadius", 300f);
        take(s, eij, true);
        Object eijReceipt = one(responses, "eij receipt");
        eq("eij (unknown object, lenient) receipt cW", 0, Refl.getInt(eijReceipt, "cW"));
        ss.tick(9.0);
        eq("dormant sensor reports nothing", 0, responses.size());

        // ---- other family-512 types keep the generic receipt (524 pd area load sensor from lob, Receipt set)
        Object pd = sensorReq("pd", new SFGUID(300, 19, 3), new SFGUID(0, 0, 714), new SFGUID(300, 19, 777), true);
        Refl.set(pd, "Radius", 100f);
        take(s, pd, true);
        Object pdReceipt = one(responses, "pd generic receipt");
        eq("pd receipt class", "fwe", pdReceipt.getClass().getName());
        eq("pd receipt.ckF = ab", new SFGUID(300, 19, 777), Refl.get(pdReceipt, "ckF"));
        eq("pd receipt.cW", 0, Refl.getInt(pdReceipt, "cW"));
        check("sensor report line", ss.report().startsWith("sensors: objects indexed="));

        mcpos(s);
    }

    // ------------------------------------------------------------------ [positions 2026-10-21] sendMCPosUpdates feed
    static void mcpos(NativeServices s) {
        SensorService ss = s.sensors;
        responses.clear();
        // a monster's mesh engine object, owned by its game object (as gws/adf registered it, OwnerGUID = eQ)
        SFGUID mEngine = new SFGUID(300, 0xFFFFFF0, 6001), mOwner = new SFGUID(300, 1102096, 10003);
        ss.objectCreated(mEngine, mOwner, null, 102121, new SFVector3(100f, 10f, 100f));
        SensorService.Obj mo = ss.find(mEngine);
        eq("mcpos: monster indexed", mOwner, mo.owner);
        eq("mcpos: monster at start x", true, mo.x == 100f);

        // a sendMCPosUpdates entry whose destination is the subscriber's client-side copy of the monster's state object:
        // bvd.f keeps the object space and object id, replaces the node with the subscriber's (a client), so on this node
        // the mover is (ownNode, mOwner.os, mOwner.obj). byOwner finds the engine object directly.
        long destClientCopy = new SFGUID(1024, mOwner.getObjectSpaceGUID(), mOwner.getObjectGUID()).getGUID();
        ss.observeMCPosUpdate(destClientCopy, 2, 140f, 11f, 160f);
        mo = ss.find(mEngine);
        eq("mcpos: byOwner moved x", true, mo.x == 140f);
        eq("mcpos: byOwner moved y", true, mo.y == 11f);
        eq("mcpos: byOwner moved z", true, mo.z == 160f);

        // a second monster whose owner is not keyed directly (no byOwner hit): fall back to the owner's object space
        SFGUID m2Engine = new SFGUID(300, 0xFFFFFF0, 6002), m2Owner = new SFGUID(300, 1102097, 10003);
        ss.objectCreated(m2Engine, m2Owner, null, 102121, new SFVector3(200f, 10f, 200f));
        long destSpaceOnly = new SFGUID(1024, m2Owner.getObjectSpaceGUID(), 999999).getGUID();   // obj id the index does not hold
        ss.observeMCPosUpdate(destSpaceOnly, 2, 250f, 12f, 260f);
        eq("mcpos: bySpace moved x", true, ss.find(m2Engine).x == 250f);

        // multicast group: a 281 htd (gdp 0 create) names the group GUID (pseudo-node 65529) and the member client-side
        // copies; an update to the group GUID is mapped through its first member
        SFGUID group = new SFGUID(65529, 0x4B00000 >> 0, 7);   // a group GUID as jnw.bSJ builds them (pseudo-node 65529)
        Object htd = Refl.newInstance("htd");
        Refl.set(htd, "gdp", Integer.valueOf(0));
        Refl.set(htd, "izc", group);
        Refl.set(htd, "aCu", new SFGUID[]{ new SFGUID(destClientCopy) });
        ss.observeSent(htd);
        eq("mcpos: group tracked", 1, ss.groupCount());
        ss.observeMCPosUpdate(group.getGUID(), 2, 300f, 13f, 320f);
        mo = ss.find(mEngine);
        eq("mcpos: group update moved the monster x", true, mo.x == 300f);
        eq("mcpos: group update moved the monster z", true, mo.z == 320f);

        // an unknown destination is counted, never crashes
        ss.observeMCPosUpdate(new SFGUID(1024, 7777777, 123).getGUID(), 2, 1f, 1f, 1f);
        check("mcpos report line", ss.report().contains("mcPos="));

        reportSensors(s);
    }

    // ------------------------------------------------------------------ [positions pass 2] 517 kef -> 516 dit, remote moves, feed
    static void reportSensors(NativeServices s) {
        SensorService ss = s.sensors;
        responses.clear();
        ss.testDrainFeed();   // forget the moves the tests above queued
        // the AI node's monster mesh (izh) and its engine object, as the live AI log shows them
        SFGUID engine = new SFGUID(400, 1102066, 10003), mesh = new SFGUID(400, 1102066, 1000015);
        ss.objectCreated(engine, mesh, null, 102121, new SFVector3(1000f, 50f, 2000f));
        // kef create exactly as izh.biv(): kmQ=1 kmR=3 kmS=1 kmT=1 dzd=engine hBu=hBv=0 aJg=25 ab=engine Receipt
        Object kef = sensorReq("kef", mesh, new SFGUID(0, 0, 2063), engine, true);
        Refl.set(kef, "kmQ", Integer.valueOf(1)); Refl.set(kef, "kmR", Integer.valueOf(3)); Refl.set(kef, "kmS", Integer.valueOf(1)); Refl.set(kef, "kmT", Integer.valueOf(1));
        Refl.set(kef, "dzd", engine); Refl.set(kef, "hBu", Float.valueOf(0f)); Refl.set(kef, "hBv", Float.valueOf(0f)); Refl.set(kef, "aJg", Integer.valueOf(25));
        take(s, kef, true);
        Object rc = one(responses, "kef receipt");
        eq("kef receipt class", "fwe", rc.getClass().getName());
        eq("kef receipt.pt", new SFGUID(0, 0, 2063), Refl.get(rc, "pt"));
        eq("kef receipt.cW", 0, Refl.getInt(rc, "cW"));
        SFGUID rs = (SFGUID) Refl.get(rc, "ckF");
        check("kef receipt.ckF = engine-assigned sensor GUID", rs != null && rs.getObjectSpaceGUID() == SensorService.SENSOR_SPACE);
        // first evaluation: one unconditional dit with the current transform, Vs = 1
        ss.tick(100.0);
        Object dit = one(responses, "initial dit");
        eq("dit class", "dit", dit.getClass().getName());
        eq("dit.azW (family 512 response, fdI 516)", 516, ((spenefett.response.SFResponseBase) dit).azW());
        eq("dit.ada (the mesh object)", mesh, Refl.get(dit, "ada"));
        eq("dit.pt (create request)", new SFGUID(0, 0, 2063), Refl.get(dit, "pt"));
        eq("dit.ckF (sensor)", rs, Refl.get(dit, "ckF"));
        eq("dit.Position", new SFVector3(1000f, 50f, 2000f), Refl.get(dit, "Position"));
        check("dit.Rotation identity", Refl.getFloat(Refl.get(dit, "Rotation"), "jxk") == 1f);
        eq("dit.Vs (outstanding) = 1", 1, Refl.getInt(dit, "Vs"));
        // no move -> no report
        ss.tick(100.1); ss.tick(100.2);
        eq("no move -> no dit", 0, responses.size());
        // a bog move with rotation -> one dit with the new transform, Vs = 2
        Object bog2 = bog(mesh, engine, 1001f, 50f, 2000f);
        Refl.set(bog2, "cym", Float.valueOf(0f)); Refl.set(bog2, "cyn", Float.valueOf(0.7f)); Refl.set(bog2, "cyo", Float.valueOf(0f)); Refl.set(bog2, "cIF", Float.valueOf(0.7f));
        take(s, bog2, true);
        ss.tick(100.3);
        Object dit2 = one(responses, "dit after move");
        eq("dit2.Position", new SFVector3(1001f, 50f, 2000f), Refl.get(dit2, "Position"));
        check("dit2.Rotation from bog", Refl.getFloat(Refl.get(dit2, "Rotation"), "y") == 0.7f);
        eq("dit2.Vs = 2", 2, Refl.getInt(dit2, "Vs"));
        // the Java acknowledges (kmQ=4, ab = sensor): outstanding back to 1; the receipt is conditional only (jse) -> none on success
        Object ack = sensorReq("kef", mesh, new SFGUID(0, 0, 2064), rs, false);
        Refl.set(ack, "kmQ", Integer.valueOf(4)); Refl.set(ack, "kmS", Integer.valueOf(1)); Refl.set(ack, "dzd", engine);
        take(s, ack, true);
        eq("ack -> no response", 0, responses.size());
        eq("ack -> outstanding 1", 1, ss.sensor(rs).counter);
        // window: shrink to 2 outstanding (kmQ 0x10 reset + two moves + a third blocked)
        Object rst = sensorReq("kef", mesh, new SFGUID(0, 0, 2065), rs, false);
        Refl.set(rst, "kmQ", Integer.valueOf(0x10)); Refl.set(rst, "kmS", Integer.valueOf(1)); Refl.set(rst, "dzd", engine);
        take(s, rst, true);
        ss.sensor(rs).window = 2;
        take(s, bog(mesh, engine, 1002f, 50f, 2000f), true); ss.tick(100.4);
        take(s, bog(mesh, engine, 1003f, 50f, 2000f), true); ss.tick(100.5);
        take(s, bog(mesh, engine, 1004f, 50f, 2000f), true); ss.tick(100.6);
        eq("window of 2 -> two reports, the third waits", 2, responses.size());
        responses.clear();
        // posDelta: set 0.5 m through the modify action (0x40), a 0.2 m move is not reported, a 0.6 m one is
        Object rst2 = sensorReq("kef", mesh, new SFGUID(0, 0, 2066), rs, false);
        Refl.set(rst2, "kmQ", Integer.valueOf(0x10 | 0x40)); Refl.set(rst2, "kmS", Integer.valueOf(1)); Refl.set(rst2, "dzd", engine); Refl.set(rst2, "hBu", Float.valueOf(0.5f));
        take(s, rst2, true);
        // The last delivered sample was 1003; 1004 was window-blocked. Drain that pending move first.
        ss.tick(100.7); responses.clear();
        take(s, bog(mesh, engine, 1004.2f, 50f, 2000f), true); ss.tick(100.8);
        eq("0.2 m < posDelta 0.5 -> no dit", 0, responses.size());
        take(s, bog(mesh, engine, 1004.8f, 50f, 2000f), true); ss.tick(100.9);
        eq("0.6 m > posDelta -> dit", 1, responses.size());
        responses.clear();
        // unknown sensor -> -5 (Receipt), delete -> receipt and gone
        Object bad = sensorReq("kef", mesh, new SFGUID(0, 0, 2067), new SFGUID(400, 1, 999), true);
        Refl.set(bad, "kmQ", Integer.valueOf(4)); Refl.set(bad, "kmS", Integer.valueOf(1));
        take(s, bad, true);
        eq("unknown kef sensor -> SF_NOT_FOUND", -5, Refl.getInt(one(responses, "kef unknown receipt"), "cW"));
        Object del = sensorReq("kef", mesh, new SFGUID(0, 0, 2068), rs, true);
        Refl.set(del, "kmQ", Integer.valueOf(2)); Refl.set(del, "kmS", Integer.valueOf(1)); Refl.set(del, "dzd", engine);
        take(s, del, true);
        eq("kef delete receipt.ckF", rs, Refl.get(one(responses, "kef delete receipt"), "ckF"));
        check("report sensor gone", ss.sensor(rs) == null);
        // ---- cross-host feed: local moves queue ObjectMove frames (engine GUID + transform); remote moves apply without re-queueing
        ss.testDrainFeed();
        take(s, bog(mesh, engine, 1010f, 51f, 2010f), true);
        List<Object[]> due = ss.testDrainFeed();
        eq("one ObjectMove frame queued for the moved object", 1, due == null ? 0 : due.size());
        if (due != null && due.size() == 1) {
            eq("frame engine GUID", engine.getGUID(), ((Long) due.get(0)[0]).longValue());
            float[] f = dfhost.cluster.ObjectMove.decode((byte[]) due.get(0)[1]);
            check("frame transform", f[0] == 1010f && f[1] == 51f && f[2] == 2010f && f[6] == 1f);
        }
        // the GL-side copy of the same mesh (node 300) receives the frame with the AI node's engine GUID: resolved via own node id
        SFGUID glEngine = new SFGUID(NativeServices.OWN_NODE, 1102066, 10003);
        ss.objectRemoved(engine); // a separate GL index does not also contain the AI's local record
        ss.objectCreated(glEngine, new SFGUID(NativeServices.OWN_NODE, 1102066, 10003), null, 102121, new SFVector3(0f, 0f, 0f));
        ss.objectMovedRemote(new SFGUID(400, 1102066, 10003).getGUID(), 1010f, 51f, 2010f, 0f, 0.7f, 0f, 0.7f);
        check("remote move applied to the own-node copy", ss.find(glEngine).x == 1010f && ss.find(glEngine).qy == 0.7f);
        List<Object[]> due2 = ss.testDrainFeed();
        check("remote move is not forwarded again", due2 == null || due2.isEmpty() || !((Long) due2.get(0)[0]).equals(Long.valueOf(glEngine.getGUID())));
        ss.objectMovedRemote(new SFGUID(400, 7777777, 1).getGUID(), 1f, 1f, 1f, 0f, 0f, 0f, 1f);
        check("report line has reports/feed", ss.report().contains("reports(dit)=") && ss.report().contains("remoteIn applied="));
    }

    // ------------------------------------------------------------------ shooter (family 2304 auto timers)
    /**
     * Projectiles: the requests exactly as yc.ax / yc.createVelocityAutoTimer / yc.qi build them (live example in the GL
     * log: dc{eR=300 eS=1 eU=1 eV=100 MaxVelocity=500 eX=true fa=true fb=[1] V=true kre=true awP=true StartDirection=[0,0,1]}).
     * Objects come from the sensor index; the ground from Ground (real navmesh/terrain data at the live test spot).
     */
    static void shooter(NativeServices s) {
        SensorService ss = s.sensors;
        ShooterService sh = s.shooter;
        responses.clear();
        // a flat test world far above any terrain data, so only objects can be hit
        float X = 30000f, Y = 5000f, Z = 30000f;
        SFGUID missile = new SFGUID(300, 15054, 10001), shooterBody = new SFGUID(300, 50000, 10024), shooterOwner = new SFGUID(300, 50000, 10023);
        SFGUID mEngine = new SFGUID(300, 1102113, 10003), mOwner = new SFGUID(300, 1102113, 10003);
        SFGUID m2Engine = new SFGUID(300, 1102114, 10003), m2Owner = new SFGUID(300, 1102114, 10003);
        ss.objectCreated(shooterBody, shooterOwner, null, 100132, new SFVector3(X, Y, Z));                 // the archer (excluded through fb)
        ss.objectCreated(mEngine, mOwner, null, 102016, new SFVector3(X, Y - 1.5f, Z + 20f));              // monster 20 m ahead, feet 1.5 m below the launch point
        ss.objectCreated(m2Engine, m2Owner, null, 102016, new SFVector3(X, Y - 1.5f, Z + 40f));            // a second one 40 m ahead
        // looks at the archer: [faithful melee / archery 2026-10-29] with -Ddfhost.melee.faithful=true bodies face local -Z (012efbe0), so
        // the identity already faces the archer; the old +Z rule needs the 180 deg turn about Y. Either way the shot is a FRONT hit.
        if (!RequestService.MELEE_FAITHFUL) ss.objectRotated(mEngine, 0f, 1f, 0f, 0f);

        sh.tick(0.0);
        // ---- 1. straight shot (2308 jdj) at 50 m/s: 6144 om with an allocated timer GUID, then 6145 anr hit on the first monster
        Object jdj = timer("jdj", missile, new SFGUID(0, 0, 1001), new SFVector3(X, Y, Z), new SFVector3(0f, 0f, 1f), 200f, 1f, shooterBody);
        Refl.set(jdj, "jwz", Float.valueOf(50f));
        take(s, jdj, true);
        Object om = one(responses, "jdj launch");
        eq("om class", "om", om.getClass().getName());
        eq("om.fdI", 6144, ((spenefett.response.SFResponseBase) om).azW());
        eq("om.ada (missile object)", missile, Refl.get(om, "ada"));
        eq("om.pt (request GUID)", new SFGUID(0, 0, 1001), Refl.get(om, "pt"));
        eq("om.cW", 0, Refl.getInt(om, "cW"));
        SFGUID timer1 = (SFGUID) Refl.get(om, "ckF");
        check("om.ckF = allocated timer GUID (V=true, dt reserved)", timer1 != null && !timer1.equals(SFGUID.RESERVED_GUID) && timer1.getObjectSpaceGUID() == ShooterService.SHOOTER_SPACE);
        eq("shot registered", 1, sh.active());
        sh.tick(0.2);   // 10 m: nothing yet
        eq("in flight: no response at 10 m", 0, responses.size());
        sh.tick(0.5);   // 25 m: the step 10 -> 25 m crosses the monster at 20 m
        Object anr = one(responses, "jdj hit");
        eq("anr class", "anr", anr.getClass().getName());
        eq("anr.fdI", 6145, ((spenefett.response.SFResponseBase) anr).azW());
        eq("anr.ada", missile, Refl.get(anr, "ada"));
        eq("anr.ckF (timer)", timer1, Refl.get(anr, "ckF"));
        eq("anr.aKQ HasHit", Boolean.TRUE, Refl.get(anr, "aKQ"));
        eq("anr.aKR MaxDistanceTravelled", Boolean.FALSE, Refl.get(anr, "aKR"));
        eq("anr.bT = hit engine GUID", mEngine, Refl.get(anr, "bT"));
        eq("anr.eQ = hit owner GUID", mOwner, Refl.get(anr, "eQ"));
        eq("anr.ResourceType", 102016, Refl.getInt(anr, "ResourceType"));
        eq("anr.aKP hit in the front (target faces the archer)", 0, Refl.getInt(anr, "aKP"));
        SFVector3 hp = (SFVector3) Refl.get(anr, "Position");
        check("anr.Position on the body's near side (" + hp + ")", hp != null && Math.abs(hp.x - X) < 0.01f && Math.abs(hp.y - Y) < 0.01f && hp.z > Z + 19f && hp.z < Z + 20f);
        check("anr.aKS = distance travelled (" + Refl.getFloat(anr, "aKS") + ")", Math.abs(Refl.getFloat(anr, "aKS") - (hp.z - Z)) < 0.05f);
        eq("shot removed after its result", 0, sh.active());
        // the Java cancels after the result (yc.qi): consumed, no response, counted as unknown
        take(s, cancel(missile, timer1), true);
        eq("late cancel: no response", 0, responses.size());

        // ---- 2. physics shot (2309 dc) like the live arrow: V=true, awP=true, hits the first monster (not the excluded archer)
        Object dc = timer("dc", missile, new SFGUID(0, 0, 1002), new SFVector3(X, Y, Z), new SFVector3(0f, 0f, 1f), 300f, 1f, shooterBody);
        Refl.set(dc, "eU", Float.valueOf(1f)); Refl.set(dc, "eV", Float.valueOf(100f)); Refl.set(dc, "MaxVelocity", Float.valueOf(500f)); Refl.set(dc, "eW", new SFVector3());
        take(s, dc, true);
        Object om2 = one(responses, "dc launch");
        SFGUID timer2 = (SFGUID) Refl.get(om2, "ckF");
        check("second timer GUID differs", timer2 != null && !timer2.equals(timer1));
        sh.tick(0.6);   // 10 m (a 50 ms frame is 5 m, the test takes one big step 0 -> 10 m)
        sh.tick(0.75);  // 25 m
        Object ecr = one(responses, "dc hit");
        eq("ecr class", "ecr", ecr.getClass().getName());
        eq("ecr.fdI", 6146, ((spenefett.response.SFResponseBase) ecr).azW());
        eq("ecr.aKQ", Boolean.TRUE, Refl.get(ecr, "aKQ"));
        eq("ecr.bT", mEngine, Refl.get(ecr, "bT"));
        eq("ecr.eQ", mOwner, Refl.get(ecr, "eQ"));
        SFVector3 hp2 = (SFVector3) Refl.get(ecr, "Position");
        check("ecr.Position dropped a little under gravity (" + hp2 + ")", hp2 != null && hp2.y < Y && hp2.y > Y - 1.5f && hp2.z > Z + 19f);
        check("ecr.Vt velocity set", Refl.get(ecr, "Vt") instanceof SFVector3 && ((SFVector3) Refl.get(ecr, "Vt")).z > 90f);
        check("ecr.feN normal points back at the archer", Refl.get(ecr, "feN") instanceof SFVector3 && ((SFVector3) Refl.get(ecr, "feN")).z < -0.9f);
        check("ecr.SourcePosition = end of the step", Refl.get(ecr, "SourcePosition") instanceof SFVector3 && ((SFVector3) Refl.get(ecr, "SourcePosition")).z > hp2.z);

        // ---- 3. exclusion list: the first monster in fb (with the archer's body, as bib.bQ lists several GUIDs) -> the shot
        //         passes it and hits the second one at 40 m. (Without the archer in fb the shot hits the archer at 0 m: the
        //         native excluded only fb entries too, which is why bib.bQ always puts the shooter's own body there.)
        Object jdj3 = timer("jdj", missile, new SFGUID(0, 0, 1003), new SFVector3(X, Y, Z), new SFVector3(0f, 0f, 1f), 200f, 1f, shooterBody);
        Refl.set(jdj3, "fb", new SFGUID[] {new SFGUID(3, shooterBody.getObjectSpaceGUID(), shooterBody.getObjectGUID()), mEngine});   // node id differs on purpose (bvd.i rewrites it)
        Refl.set(jdj3, "jwz", Float.valueOf(100f));
        take(s, jdj3, true);
        one(responses, "jdj3 launch");
        sh.tick(1.0); sh.tick(1.25); sh.tick(1.5);
        Object anr3 = one(responses, "jdj3 hit");
        eq("excluded monster skipped, second one hit", m2Engine, Refl.get(anr3, "bT"));

        // ---- 4. cancel (2310 gxa) stops the shot: no result afterwards
        Object jdj4 = timer("jdj", missile, new SFGUID(0, 0, 1004), new SFVector3(X, Y, Z), new SFVector3(0f, 0f, 1f), 200f, 1f, shooterBody);
        Refl.set(jdj4, "jwz", Float.valueOf(50f));
        take(s, jdj4, true);
        SFGUID timer4 = (SFGUID) Refl.get(one(responses, "jdj4 launch"), "ckF");
        sh.tick(1.6);
        take(s, cancel(missile, timer4), true);
        eq("cancel: no response (no receipt asked)", 0, responses.size());
        eq("cancel removed the shot", 0, sh.active());
        sh.tick(2.5);
        eq("cancelled shot never answers", 0, responses.size());

        // ---- 5. maximum distance: a shot into the void (-Z, nothing there) ends with MaxDistanceTravelled at eR
        Object jdj5 = timer("jdj", missile, new SFGUID(0, 0, 1005), new SFVector3(X, Y, Z), new SFVector3(0f, 0f, -1f), 200f, 1f, shooterBody);
        Refl.set(jdj5, "jwz", Float.valueOf(100f));
        take(s, jdj5, true);
        one(responses, "jdj5 launch");
        sh.tick(3.0); sh.tick(3.5);
        eq("in flight at 100 m", 0, responses.size());
        sh.tick(5.0);
        Object anr5 = one(responses, "jdj5 expired");
        eq("anr.aKR MaxDistanceTravelled", Boolean.TRUE, Refl.get(anr5, "aKR"));
        eq("anr.aKQ", Boolean.FALSE, Refl.get(anr5, "aKQ"));
        SFVector3 ep = (SFVector3) Refl.get(anr5, "Position");
        check("expired at eR = 200 m (" + ep + ")", ep != null && Math.abs((Z - ep.z) - 200f) < 0.01f);
        eq("anr.eQ reserved (no object)", SFGUID.RESERVED_GUID, Refl.get(anr5, "eQ"));

        // ---- 6. V=false keeps the caller's timer GUID (hgr SFObjectShooter: dt = its own GUID, no receipt)
        SFGUID own = new SFGUID(300, 15054, 777);
        Object dc6 = timer("dc", missile, new SFGUID(0, 0, 1006), new SFVector3(X, Y, Z), new SFVector3(0f, 0f, 1f), 9000f, 0.2f, shooterBody);
        Refl.set(dc6, "V", Boolean.FALSE); Refl.set(dc6, "awP", Boolean.FALSE); Refl.set(dc6, "dt", own);
        Refl.set(dc6, "eU", Float.valueOf(0.2f)); Refl.set(dc6, "eV", Float.valueOf(4f)); Refl.set(dc6, "MaxVelocity", Float.valueOf(300f));
        take(s, dc6, true);
        eq("no om without awP", 0, responses.size());
        check("timer registered under dt", sh.shot(own) != null);
        take(s, cancel(missile, own), true);
        eq("cancel by dt", 0, sh.active());

        // ---- 7. physics arc into the ground at the live test spot (real terrain under Ground): eQ = RESERVED_GUID, ResourceType r_Terrain (103404, area spells 2026-10-22)
        SFVector3 live = new SFVector3(-4055.278f, 231.44691f + 1.5f, 942.15247f);
        float g0 = Ground.heightAt(live.x, live.z, live.y + 2f, 60f);
        if (Float.isNaN(g0)) {
            System.out.println("skip ground test: no ground data at " + live + " (terrain service unavailable here)");
        } else {
            Object dc7 = timer("dc", missile, new SFGUID(0, 0, 1007), live, new SFVector3(0f, -0.3f, 1f), 300f, 1f, shooterBody);
            Refl.set(dc7, "eU", Float.valueOf(1f)); Refl.set(dc7, "eV", Float.valueOf(100f)); Refl.set(dc7, "MaxVelocity", Float.valueOf(500f)); Refl.set(dc7, "eW", new SFVector3());
            take(s, dc7, true);
            one(responses, "dc7 launch");
            for (int i = 1; i <= 40 && responses.isEmpty(); i++) sh.tick(5.0 + i * 0.05);
            Object ecr7 = one(responses, "dc7 ground hit");
            eq("ground: aKQ HasHit", Boolean.TRUE, Refl.get(ecr7, "aKQ"));
            eq("ground: eQ = RESERVED_GUID (bvd.cVR)", SFGUID.RESERVED_GUID, Refl.get(ecr7, "eQ"));
            eq("ground: ResourceType r_Terrain", RequestService.GROUND_RESOURCE_TYPE, Refl.getInt(ecr7, "ResourceType"));
            eq("ground: aKP -1", -1, Refl.getInt(ecr7, "aKP"));
            SFVector3 gp = (SFVector3) Refl.get(ecr7, "Position");
            float gAt = gp == null ? Float.NaN : Ground.heightAt(gp.x, gp.z, gp.y + 5f, 60f);
            check("ground: hit point on the ground (" + gp + ", ground " + gAt + ")", gp != null && !Float.isNaN(gAt) && Math.abs(gp.y - gAt) < 1.5f && gp.z > live.z);
        }
        check("shooter report", sh.report().contains("hits: objects=3"));
        System.out.println(sh.report());
        ss.objectRemoved(shooterBody); ss.objectRemoved(mEngine); ss.objectRemoved(m2Engine);
    }

    /** A 2308 / 2309 request the way yc builds it (server object): awP, V, kre, dt reserved, exclusion list = the shooter's engine GUID. */
    static Object timer(String cls, SFGUID ada, SFGUID guid, SFVector3 pos, SFVector3 dir, float maxDist, float line, SFGUID exclude) {
        Object r = Refl.newInstance(cls);
        Refl.set(r, "ada", ada); Refl.set(r, "GUID", guid); Refl.set(r, "eQ", ada);
        Refl.set(r, "V", Boolean.TRUE); Refl.set(r, "awP", Boolean.TRUE); Refl.set(r, "kre", Boolean.TRUE);
        Refl.set(r, "Position", pos); Refl.set(r, "Rotation", Refl.newInstance("jei")); Refl.set(r, "StartDirection", dir);
        Refl.set(r, "eR", Float.valueOf(maxDist)); Refl.set(r, "eS", Float.valueOf(line)); Refl.set(r, "eT", Float.valueOf(0f));
        Refl.set(r, "eX", Boolean.TRUE); Refl.set(r, "eY", Boolean.FALSE);
        Refl.set(r, "fa", Boolean.TRUE); Refl.set(r, "fb", new SFGUID[] {exclude});
        Refl.set(r, "bT", SFGUID.RESERVED_GUID); Refl.set(r, "dt", SFGUID.RESERVED_GUID);
        return r;
    }

    static Object cancel(SFGUID ada, SFGUID timer) {
        Object r = Refl.newInstance("gxa");
        Refl.set(r, "ada", ada); Refl.set(r, "GUID", new SFGUID(0, 0, 1999)); Refl.set(r, "dt", timer);
        return r;
    }

    // ------------------------------------------------------------------ helpers
    static Object ai(String cls, int type, SFGUID ada, SFGUID guid) {
        Object r = Refl.newInstance(cls);
        Refl.set(r, "ada", ada);
        Refl.set(r, "GUID", guid);
        eq(cls + ".ia", type, Refl.getInt(r, "ia"));
        return r;
    }

    static void take(NativeServices s, Object req, boolean expectConsumed) {
        eq("handle(" + req.getClass().getName() + ") consumed", expectConsumed, s.handle(req));
    }

    static Object one(List<Object> q, String what) {
        eq(what + ": responses queued", 1, q.size());
        return q.isEmpty() ? null : q.remove(0);
    }

    static void check(String what, boolean ok) {
        checks++;
        if (!ok) { failures++; System.out.println("FAIL: " + what); }
        else System.out.println("ok   " + what);
    }

    static void eq(String what, Object expected, Object actual) {
        boolean ok = expected == null ? actual == null : expected.equals(actual);
        checks++;
        if (!ok) { failures++; System.out.println("FAIL: " + what + ": expected " + expected + " got " + actual); }
        else System.out.println("ok   " + what + " = " + actual);
    }
}
