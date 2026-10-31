package dfhost.frontend;

import dfhost.proxy.ProxyCodec;
import dfhost.proxy.ProxyTable;

/**
 * [fall rescue 2026-10-23, notes/fall_rescue.md] TEST ONLY. Transport-level client for the below-the-world rescue on a private
 * stack (Source/server_host/tools/falltest_stack.sh, Frontend 22200). Built on RecallTest / EconomyTest (same package).
 * The client streams its position (799 exx every 100 ms) like a real one; heights come from dfhost.terrain.TerrainHeight
 * on the client side. Steps (separated by |):
 *   tp:x,y,z              GM quick teleport (16645 gnw FO 6), then 4 s
 *   ground:x,z[,s]        stand on the terrain at (x, z) for s seconds (default 1.5)
 *   walk:x0,z0,x1,z1,s    walk on the terrain from (x0, z0) to (x1, z1) in s seconds
 *   fall:x,z,below,mps,s  start `below` m under the terrain at (x, z) and sink mps m/s for s seconds (a fall through the world)
 *   drop:x0,z0,x1,z1,s    walk off a ledge: horizontal x0,z0 -> x1,z1, the height from the terrain at the start falling
 *                         (gravity 9.8, clamped at the terrain) - a cliff jump
 *   at:x,y,z,s            hold an exact position for s seconds (swimming at a water height, a dungeon floor ...)
 *   sink:x,y,z,mps,s      from an exact position sink mps m/s for s seconds (a fall through a dungeon floor)
 *   say:TEXT              chat line in the area channel (e.g. say:!unstuck)
 *   wait:s                hold the current position
 *   expect:TEXT           PASS when a "[fallrescue] ..." line containing TEXT arrived since the previous expect / none
 *   none                  PASS when no "[fallrescue] rescued/unstuck" line and no teleport arrived since the previous expect / none
 *   near:x,y,z,tol        PASS when the last teleport (11035 aCl) was within tol m of (x, y, z)
 *   nearlast:tol          PASS when the last teleport was within tol m of the last position streamed by ground / walk / at
 * java -cp ... dfhost.frontend.FallRescueTest --port 22200 [--account A] [--character M] --steps "..."
 */
public final class FallRescueTest {
    static int fails = 0, mark = 0, tpMark = 0;
    static final java.util.List<String> lines = new java.util.ArrayList<String>();
    static final java.util.List<float[]> teleports = new java.util.ArrayList<float[]>();
    static dfhost.terrain.TerrainHeight terrain;
    static float[] lastGround;   // last position streamed by ground / walk / at

    static void log(String s) { EconomyTest.out.println(EconomyTest.ts() + " " + s); }

    public static void main(String[] args) throws Exception {
        String account = "fall" + (System.currentTimeMillis() % 100000), steps = "wait:5";
        int character = 0;
        for (int i = 0; i < args.length; i++) {
            if (args[i].equals("--port")) EconomyTest.port = Integer.parseInt(args[++i]);
            else if (args[i].equals("--account")) account = args[++i];
            else if (args[i].equals("--character")) character = Integer.parseInt(args[++i]);
            else if (args[i].equals("--steps")) steps = args[++i];
        }
        terrain = new dfhost.terrain.TerrainHeight(new java.io.File(dfhost.terrain.TerrainHeight.DEFAULT_ROOT), true, 16);
        EconomyTest.loadResourceTree();
        EconomyTest.table = ProxyTable.loadDefault();
        EconomyTest.msgs = new Msgs(new ProxyCodec(EconomyTest.table));
        EconomyTest.t0 = System.currentTimeMillis();
        EconomyTest.C c = new EconomyTest.C();
        c.account = account;
        c.lobbyM = character;
        if (!HoldingsTest.enter(c)) { log("FAIL login"); System.exit(2); }
        EconomyTest.LOGGED.add(EconomyTest.P_IBS);
        EconomyTest.LOGGED.add(50);
        for (String st : steps.split("[|]")) {
            EconomyTest.out.println();
            log("===== step " + st);
            String arg = st.indexOf(':') > 0 ? st.substring(st.indexOf(':') + 1) : "";
            String name = st.indexOf(':') > 0 ? st.substring(0, st.indexOf(':')) : st;
            float[] v = arg.length() > 0 && !name.equals("say") && !name.equals("expect") ? nums(arg) : new float[0];
            if (name.equals("tp")) { EconomyTest.teleport(c, v); hold(c, 0); }
            else if (name.equals("ground")) { set(c, v[0], th(v[0], v[1]), v[1]); lastGround = new float[] {c.x, c.y, c.z}; hold(c, (long) ((v.length > 2 ? v[2] : 1.5f) * 1000)); }
            else if (name.equals("walk")) walk(c, v[0], v[1], v[2], v[3], v[4]);
            else if (name.equals("fall")) fall(c, v[0], v[1], v[2], v[3], v[4]);
            else if (name.equals("sink")) sink(c, v[0], v[1], v[2], v[3], v[4]);
            else if (name.equals("drop")) drop(c, v[0], v[1], v[2], v[3], v[4]);
            else if (name.equals("at")) { set(c, v[0], v[1], v[2]); lastGround = new float[] {c.x, c.y, c.z}; hold(c, (long) (v[3] * 1000)); }
            else if (name.equals("say")) say(c, arg);
            else if (name.equals("wait")) hold(c, (long) (v[0] * 1000));
            else if (name.equals("expect")) expect(arg);
            else if (name.equals("none")) none();
            else if (name.equals("near")) near(v[0], v[1], v[2], v[3]);
            else if (name.equals("nearlast")) near(lastGround[0], lastGround[1], lastGround[2], v[0]);
            else log("unknown step " + st);
        }
        EconomyTest.out.println();
        log("===== end; " + (fails == 0 ? "ALL PASS" : fails + " FAILURE(S)"));
        c.login.c.close();
        System.exit(fails == 0 ? 0 : 1);
    }

    static float[] nums(String s) {
        String[] p = s.split(",");
        float[] f = new float[p.length];
        for (int i = 0; i < p.length; i++) f[i] = Float.parseFloat(p[i].trim());
        return f;
    }

    static float th(float x, float z) {
        float h = terrain.heightAt(x, z);
        if (Float.isNaN(h)) throw new IllegalStateException("no terrain at " + x + "," + z);
        return h;
    }

    static void set(EconomyTest.C c, float x, float y, float z) { c.x = x; c.y = y; c.z = z; }

    static void walk(EconomyTest.C c, float x0, float z0, float x1, float z1, float secs) throws Exception {
        int n = Math.max(1, (int) (secs * 10));
        for (int i = 0; i <= n; i++) {
            float f = i / (float) n, x = x0 + (x1 - x0) * f, z = z0 + (z1 - z0) * f;
            set(c, x, th(x, z), z);
            lastGround = new float[] {c.x, c.y, c.z};
            if (hold(c, 100)) return;
        }
        log(String.format("walked to [%.1f, %.1f, %.1f]", c.x, c.y, c.z));
    }

    static void fall(EconomyTest.C c, float x, float z, float below, float mps, float secs) throws Exception {
        float y0 = th(x, z) - below;
        log(String.format("FALL through the world at (%.1f, %.1f): from %.1f (terrain %.1f) sinking %.0f m/s for %.0f s", x, z, y0, th(x, z), mps, secs));
        sink(c, x, y0, z, mps, secs);
    }

    static void sink(EconomyTest.C c, float x, float y0, float z, float mps, float secs) throws Exception {
        long start = System.currentTimeMillis(), end = start + (long) (secs * 1000);
        while (System.currentTimeMillis() < end) {
            set(c, x, y0 - mps * (System.currentTimeMillis() - start) / 1000f, z);
            if (hold(c, 100)) { log(String.format("fall ended by a teleport after %.1f s", (System.currentTimeMillis() - start) / 1000.0)); return; }
        }
        log(String.format("fall ended at [%.1f, %.1f, %.1f] without a teleport", c.x, c.y, c.z));
    }

    static void drop(EconomyTest.C c, float x0, float z0, float x1, float z1, float secs) throws Exception {
        float y = th(x0, z0), vy = 0f;
        int n = Math.max(1, (int) (secs * 10));
        for (int i = 0; i <= n; i++) {
            float f = i / (float) n, x = x0 + (x1 - x0) * f, z = z0 + (z1 - z0) * f;
            vy -= 9.8f * 0.1f;
            y = Math.max(th(x, z), y + vy * 0.1f);
            set(c, x, y, z);
            if (hold(c, 100)) return;
        }
        lastGround = new float[] {c.x, c.y, c.z};
        log(String.format("landed at [%.1f, %.1f, %.1f] (terrain %.1f)", c.x, c.y, c.z, th(c.x, c.z)));
    }

    /** Streams the position for ms, collects "[fallrescue] ..." lines, follows a system teleport. True = teleported. */
    static boolean hold(EconomyTest.C c, long ms) throws Exception {
        int seen = c.answers.size();
        boolean tp = false;
        long end = System.currentTimeMillis() + ms, next = 0;
        do {
            long now = System.currentTimeMillis();
            if (now >= next) { next = now + 100; EconomyTest.sendExx(c); }
            EconomyTest.drain(c, 10);
            for (; seen < c.answers.size(); seen++) {
                Object a = c.answers.get(seen);
                String cls = a.getClass().getName();
                if (cls.equals("ibs")) {
                    spenefett.util.SFVector3 p = (spenefett.util.SFVector3) EconomyTest.msgs.get(a, "aCl");
                    set(c, p.x, p.y, p.z);
                    c.session = EconomyTest.msgs.headerGuid(a, 0);
                    EconomyTest.send(c, EconomyTest.msgs.create(414, c.systemOs, c.session));
                    teleports.add(new float[] {p.x, p.y, p.z});
                    tp = true;
                    log(String.format("TELEPORTED: 11035 ibs aCl [%.1f, %.1f, %.1f] -> 11036 sent", p.x, p.y, p.z));
                    continue;
                }
                if (cls.equals("dfu")) {
                    EconomyTest.send(c, EconomyTest.msgs.create(416, c.systemOs, EconomyTest.msgs.headerGuid(a, 0)));
                    log("TELEPORTED: 11027 dfu -> 11028 sent");
                    continue;
                }
                String d = EconomyTest.msgs.describe(a);
                int i = d.indexOf("'[fallrescue] ");
                if (i >= 0) { String l = d.substring(i + 1, d.indexOf('\'', i + 1)); lines.add(l); log("FALLRESCUE LINE " + l); }
                else if (d.indexOf("aKO=[lns@") >= 0) { int j = d.indexOf(": '"); if (j > 0) log("CHAT " + d.substring(j + 2, Math.min(d.length(), j + 140))); }
            }
        } while (System.currentTimeMillis() < end);
        if (tp) hold(c, 3000);   // let the re-entry settle (11027/11028), keep streaming the new spot
        return tp;
    }

    static void expect(String text) {
        boolean ok = false;
        for (int i = mark; i < lines.size(); i++) if (lines.get(i).contains(text)) ok = true;
        mark = lines.size();
        tpMark = teleports.size();
        log((ok ? "PASS" : "FAIL") + " expected a [fallrescue] line with '" + text + "'");
        if (!ok) fails++;
    }

    static void none() {
        boolean bad = false;
        for (int i = mark; i < lines.size(); i++) if (lines.get(i).contains("rescued") || lines.get(i).contains("unstuck")) bad = true;
        boolean moved = teleports.size() > tpMark;
        mark = lines.size();
        tpMark = teleports.size();
        log((!bad && !moved ? "PASS" : "FAIL") + " expected no rescue (lines " + (bad ? "YES" : "no") + ", teleports " + (moved ? "YES" : "no") + ")");
        if (bad || moved) fails++;
    }

    static void near(float x, float y, float z, float tol) {
        if (teleports.isEmpty()) { log("FAIL near: no teleport at all"); fails++; return; }
        float[] p = teleports.get(teleports.size() - 1);
        float d = (float) Math.sqrt((p[0] - x) * (p[0] - x) + (p[1] - y) * (p[1] - y) + (p[2] - z) * (p[2] - z));
        boolean ok = d <= tol;
        log(String.format("%s last teleport [%.1f, %.1f, %.1f] is %.1f m from [%.1f, %.1f, %.1f] (tolerance %.1f)", ok ? "PASS" : "FAIL", p[0], p[1], p[2], d, x, y, z, tol));
        if (!ok) fails++;
    }

    static void say(EconomyTest.C c, String text) throws Exception {
        Object cmt = EconomyTest.msgs.create(EconomyTest.msgs.codec().classOf(RecallTest.newCmt()).id, Guid.make(c.node, 21, 6), Guid.make(101, 8, 6));
        EconomyTest.msgs.set(cmt, "dNi", 1);   // CHATTARGET_AREA
        EconomyTest.msgs.set(cmt, "dNk", text);
        EconomyTest.send(c, cmt);
        log("SAY '" + text + "' -> 2316 cmt to the chat server (101,8,6)");
        hold(c, 2500);
    }
}
