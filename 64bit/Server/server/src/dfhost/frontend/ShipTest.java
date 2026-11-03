package dfhost.frontend;

import java.io.BufferedReader;
import java.io.FileReader;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import dfhost.cluster.PosData;
import dfhost.frontend.EconomyTest.C;
import dfhost.frontend.EconomyTest.Obj;
import dfhost.net.Record;
import dfhost.proxy.ProxyCodec;
import dfhost.proxy.ProxyTable;

/**
 * [ships 2026-11-01, Research/Notes/SHIPS_PASS_2026-11-01.md] TEST ONLY. Several transport-level clients in one JVM that play
 * a naval scene on a private stack: launch a ship from its figurine, take the helm (5121 fpr attach + 5122 bte + 11010 arj
 * posture Attached, then the 20482 gbk hull stream the real client sends while fw != 0, ltk.java:102-118), stand on the deck
 * while the ship sails (the deck carry the native client does: the rider's 20483 exx follows the hull pose this client
 * RECEIVED from the server), fire a cannon (s_Fire Cannon, SFFireGunSkill kcw -> 8452 jqs to the gun), watch hulls take
 * damage and sink. Every client is pumped together (10 Hz position stream, answers for teleports / controller changes).
 * Script, one step per line ('#' comments):
 * <pre>
 *   login T ACCOUNT [M]          log in (M = character id; 0 / missing = new character)
 *   wait S                       pump every client S seconds
 *   T gm                         every skill 100 + /config skip-invulnerability (no newbie protection: figurines work)
 *   T cfg N true|false           16648 fff
 *   T equip LIST                 GM /equip (r_X:qty;r_Y)
 *   T tp X Y Z                   GM quick teleport
 *   T summon FIGURINE YAW PITCH  use the figurine looking YAW deg (0 = +z) and PITCH deg down
 *   T objs [FILTER]              objects whose resource name contains FILTER, with attributes
 *   T use FILTER                 s_Use Object on the newest object whose resource name contains FILTER
 *   T helm [FILTER]              use the steering wheel of the own ship (default filter "steer"), wait for the attach
 *   T sail DX DZ SECS            captain: the hull moves DX DZ over SECS (gbk stream), bow turned to the heading
 *   T turn DEG SECS              captain: the hull turns DEG over SECS where it is
 *   T board CAPTAIN DX DY DZ     stand on CAPTAIN's ship at hull-local offset (x starboard, y up, z bow) and ride it
 *   T deck DX DZ SECS            walk on the deck (hull-local) while riding
 *   T ashore                     stop riding (the client keeps its last position)
 *   T fire YAW PITCH [N] [GAP]   gunner: s_Fire Cannon N times GAP s apart, aim YAW / PITCH (deg, pitch up +)
 *   T quit | T relog S           close the socket | wait S, log in again with the same character
 *   T me                         print the client's state
 *   T near X Y Z R               PASS when the client's own position is within R m
 *   T seen OTHER R               PASS when this client's last jwu for OTHER's body is within R m of OTHER's position
 *   T hull OTHER                 print the hull health (attribute 352) of OTHER's ship as seen by T
 *   T swimming [R]               PASS when T is in the water (not riding, within R m of the sea surface, default 2.5) - a rider
 *                                whose hull is removed (sunk) falls into the sea and swims there, as the native client does
 *   T ladder CAPTAIN [SECS]      swim to the net ladder (r_Ship Fishnet*) of CAPTAIN's ship, climb it to the deck, ride the ship
 *   note TEXT
 * </pre>
 * java -cp classes;test1048.jar dfhost.frontend.ShipTest --port 48000 --password-file F --script file
 */
public final class ShipTest {
    static final int P_IBS = 411, P_FXC = 414, P_FFX = 416, P_DFU = 50, P_FPR = 489, P_BTE = 664, P_ARJ = 38, P_BRV = 368,
            P_HEU = 356, P_CGS = 471, P_GBK = 798, P_EXX = 799, P_FFF = 579, P_AOW = 472, P_ES = 474, P_IKW = 1184;

    static java.io.PrintStream out = System.out;
    static Msgs msgs;
    static final Map<String, C> clients = new LinkedHashMap<String, C>();
    static final Map<C, S> state = new LinkedHashMap<C, S>();
    static int passes, fails;

    /** Per-client naval state beside EconomyTest.C. */
    static final class S {
        String tag;
        int fw;                       // 0 free, else attached (fpr cPO 8); fw value of the attach (1 boat, 3 gun)
        long external, externalMesh;  // client GUIDs (fpr fv / cBh)
        float sx, sy, sz, syaw;       // captain: the hull pose it streams
        boolean shipKnown;
        C rideOn;                     // passenger: the captain whose ship carries this client
        float lx, ly, lz;             // passenger: hull-local offset
        int carried, carriedFromStream, carriedFromCaptain;
        final Map<Long, float[]> jwu = new LinkedHashMap<Long, float[]>();   // dst (client node form) -> {x,y,z,qx,qy,qz,qw,count,ms}
        final List<String> notes = new ArrayList<String>();
        final Map<Long, Float> hullHealth = new LinkedHashMap<Long, Float>();
        long myShip;                  // client GUID of the own hull (first r_Warship / r_Ship created after summon)
        int skillRefusals, fires;
        boolean inWater;              // fell off a sunk hull: swims at the sea surface
        float sinkT = -1, detachT = -1;   // client clock of the hull removal / the server's 5121 fpr detach
    }
    static final float SEA = 214.8376f, SWIM_DEPTH = 1.3f;   // dfhost.OceanWaves.SEA_LEVEL; a swimmer's origin under the surface

    static S st(C c) { S s = state.get(c); if (s == null) { s = new S(); state.put(c, s); } return s; }
    static String ts() { return EconomyTest.ts(); }
    static void log(String s) { out.println(ts() + " " + s); }
    static void result(boolean ok, String what) { if (ok) passes++; else fails++; log((ok ? "PASS " : "FAIL ") + what); }

    public static void main(String[] args) throws Exception {
        String script = null;
        for (int i = 0; i < args.length; i++) {
            if (args[i].equals("--port")) EconomyTest.port = Integer.parseInt(args[++i]);
            else if (args[i].equals("--script")) script = args[++i];
            else if (args[i].equals("--password-file")) EconomyTest.password = dfhost.webgate.AccountWeb.Options.readSecret(new java.io.File(args[++i]));
        }
        EconomyTest.loadResourceTree();
        EconomyTest.table = ProxyTable.loadDefault();
        msgs = new Msgs(new ProxyCodec(EconomyTest.table));
        EconomyTest.msgs = msgs;
        EconomyTest.t0 = System.currentTimeMillis();
        EconomyTest.LOGGED.remove(P_HEU);   // printed by mine() without the house / map-dot lists
        BufferedReader r = new BufferedReader(new FileReader(script));
        String line;
        while ((line = r.readLine()) != null) {
            line = line.trim();
            if (line.length() == 0 || line.startsWith("#")) continue;
            out.println();
            log("===== " + line);
            try { step(line); } catch (Exception e) { result(false, line + ": " + e); e.printStackTrace(out); }
        }
        r.close();
        out.println();
        for (C c : clients.values()) {
            S s = st(c);
            log(s.tag + ": carried " + s.carried + " steps (" + s.carriedFromStream + " from the hull stream it received, " + s.carriedFromCaptain + " from the captain's own pose), fires " + s.fires + ", skill refusals " + s.skillRefusals);
            for (String n : s.notes) out.println("   " + n);
            if (!c.closed) c.login.c.close();
        }
        log("RESULT " + passes + " passed, " + fails + " failed");
    }

    static String[] words(String s) { return s.trim().split("\\s+"); }

    static void step(String line) throws Exception {
        String[] w = words(line);
        if (w[0].equals("note")) { log("NOTE " + line.substring(4).trim()); return; }
        if (w[0].equals("wait")) { pump((long) (Float.parseFloat(w[1]) * 1000)); return; }
        if (w[0].equals("login")) { login(w[1], w[2], w.length > 3 ? Integer.parseInt(w[3]) : 0); return; }
        C c = clients.get(w[0]);
        if (c == null) throw new IllegalArgumentException("unknown client " + w[0]);
        S s = st(c);
        String v = w[1];
        if (v.equals("say")) { say(c, line.substring(line.indexOf("say") + 3).trim()); return; }
        if (v.equals("gm")) { EconomyTest.skillSetAll(c, 100f); pump(1500); config(c, 20, true); pump(1500); }
        else if (v.equals("cfg")) { config(c, Integer.parseInt(w[2]), Boolean.parseBoolean(w[3])); pump(1500); }
        else if (v.equals("equip")) { EconomyTest.equip(c, line.substring(line.indexOf("equip") + 5).trim()); pump(4000); }
        else if (v.equals("tp")) teleport(c, f(w[2]), f(w[3]), f(w[4]));
        else if (v.equals("summon")) summon(c, line.substring(line.indexOf("summon") + 6).trim());
        else if (v.equals("objs")) objs(c, w.length > 2 ? w[2] : "");
        else if (v.equals("use")) use(c, w[2]);
        else if (v.equals("helm")) helm(c, w.length > 2 ? w[2] : "steer");
        else if (v.equals("sail")) sail(c, f(w[2]), f(w[3]), 0f, f(w[4]));
        else if (v.equals("turn")) sail(c, 0f, 0f, f(w[2]), f(w[3]));
        else if (v.equals("board")) board(c, clients.get(w[2]), f(w[3]), f(w[4]), f(w[5]));
        else if (v.equals("deck")) deck(c, f(w[2]), f(w[3]), f(w[4]));
        else if (v.equals("ashore")) { log(s.tag + " stops riding at " + pos(c)); s.rideOn = null; }
        else if (v.equals("fireat")) fireAt(c, clients.get(w[2]), w.length > 3 ? Integer.parseInt(w[3]) : 1, w.length > 4 ? f(w[4]) : 7f, w.length > 5 ? f(w[5]) : 180f);
        else if (v.equals("fire")) fire(c, f(w[2]), f(w[3]), w.length > 4 ? Integer.parseInt(w[4]) : 1, w.length > 5 ? f(w[5]) : 7f);
        else if (v.equals("quit")) { log(s.tag + " closes the socket"); c.login.c.close(); c.closed = true; }
        else if (v.equals("relog")) relog(c, Integer.parseInt(w[2]));
        else if (v.equals("me")) me(c);
        else if (v.equals("near")) { float d = dist(c.x, c.y, c.z, f(w[2]), f(w[3]), f(w[4])); result(d <= f(w[5]), s.tag + " at " + pos(c) + " is " + Math.round(d * 10) / 10f + " m from the expected spot (max " + w[5] + ")"); }
        else if (v.equals("seen")) seen(c, clients.get(w[2]), f(w[3]));
        else if (v.equals("hull")) hull(c, clients.get(w[2]));
        else if (v.equals("swimming")) swimming(c, w.length > 2 ? f(w[2]) : 2.5f);
        else if (v.equals("ladder")) ladder(c, clients.get(w[2]), w.length > 3 ? f(w[3]) : 4f);
        else throw new IllegalArgumentException("unknown verb " + v);
    }

    static float f(String s) { return Float.parseFloat(s); }
    static String pos(C c) { return String.format("[%.1f,%.1f,%.1f]", c.x, c.y, c.z); }
    static float dist(float a, float b, float c, float x, float y, float z) { return (float) Math.sqrt((a - x) * (a - x) + (b - y) * (b - y) + (c - z) * (c - z)); }

    // ================================================================== login / pump

    static void login(String tag, String account, int m) throws Exception {
        C c = new C();
        c.account = account; c.lobbyM = m;
        S s = st(c); s.tag = tag;
        clients.put(tag, c);
        boolean ok = EconomyTest.enter(c);
        result(ok, tag + " (" + account + ") entered the world as M=" + c.characterId + " at " + pos(c));
        if (ok) pump(1000);
    }

    static void relog(C c, int secs) throws Exception {
        S s = st(c);
        if (!c.closed) { c.login.c.close(); c.closed = true; }
        pump(secs * 1000L);
        C n = new C();
        n.account = c.account; n.lobbyM = c.characterId;
        state.put(n, s); state.remove(c);
        s.fw = 0; s.rideOn = null; s.jwu.clear();
        clients.put(s.tag, n);
        boolean ok = EconomyTest.enter(n);
        result(ok, s.tag + " logged in again at " + pos(n));
        if (ok) pump(1000);
    }

    /** Pumps every open client for ms: 10 Hz position streams, carried riders, and every record drained. */
    static void pump(long ms) throws Exception {
        long end = System.currentTimeMillis() + ms;
        long next = 0;
        do {
            long now = System.currentTimeMillis();
            if (now >= next) { next = now + 100; for (C c : clients.values()) if (!c.closed) { carry(c); sendPos(c); } }
            for (C c : new ArrayList<C>(clients.values())) if (!c.closed) drain(c, 3);
        } while (System.currentTimeMillis() < end);
    }

    static void drain(C c, long ms) throws Exception {
        long end = System.currentTimeMillis() + ms;
        Record r;
        try {
            while ((r = SelfTest.nextApp(c.login.c, Math.max(1, end - System.currentTimeMillis()))) != null) {
                EconomyTest.note(c, r);
                mine(c, r);
                if (System.currentTimeMillis() >= end) break;
            }
        } catch (java.io.EOFException e) {
            if (!c.closed) { log(st(c).tag + ": server closed the connection"); c.closed = true; }
        } catch (java.net.SocketException e) {
            if (!c.closed) { log(st(c).tag + ": socket " + e); c.closed = true; }
        }
    }

    static long clientGuid(C c, long g) { return g == 0 ? 0 : Guid.make(c.node, Guid.os(g), Guid.obj(g)); }

    static void mine(C c, Record r) throws Exception {
        S s = st(c);
        switch (r.type) {
            case P_IBS: {
                Object m = msgs.decode(r.type, r.payload, r.src, r.dst);
                spenefett.util.SFVector3 p = (spenefett.util.SFVector3) msgs.get(m, "aCl");
                c.session = r.src;
                c.x = p.x; c.y = p.y; c.z = p.z;
                log(s.tag + ": 11035 ibs new position " + pos(c) + "; answering 414");
                EconomyTest.send(c, msgs.create(P_FXC, c.systemOs, c.session));
                break;
            }
            case P_DFU: EconomyTest.send(c, msgs.create(P_FFX, c.systemOs, r.src)); break;
            case P_FPR: {
                Object m = msgs.decode(r.type, r.payload, r.src, r.dst);
                int cpo = msgs.getInt(m, "cPO"), fw = msgs.getInt(m, "fw");
                long fv = msgs.getGuid(m, "fv"), cbh = msgs.getGuid(m, "cBh");
                log(s.tag + ": 5121 fpr " + msgs.describe(m));
                if (cpo == 8) { s.fw = fw; s.external = clientGuid(c, fv); s.externalMesh = clientGuid(c, cbh); }
                if (cpo == 9) {
                    // a captain let go of the wheel stands on his own deck (the native carry keeps him there), at deck height by the helm
                    float[] h = s.fw == 1 && s.rideOn == null && s.myShip != 0 ? shipPose(c, c) : null;
                    if (h != null) {
                        float cs0 = (float) Math.cos(h[3]), sn = (float) Math.sin(h[3]), dx = c.x - h[0], dz = c.z - h[2];
                        s.lx = cs0 * dx - sn * dz; s.lz = sn * dx + cs0 * dz; s.ly = 5.4f; s.rideOn = c;
                        log(s.tag + String.format(": left the helm, stands on the own deck at local (%.1f, %.1f, %.1f)", s.lx, s.ly, s.lz));
                    }
                    s.fw = 0; s.detachT = now();
                }
                Object bte = msgs.create(P_BTE, r.dst, EconomyTest.serverGuid(c, c.playerObj));
                msgs.set(bte, "cPN", Boolean.TRUE);
                msgs.set(bte, "cPO", cpo);
                EconomyTest.send(c, bte);
                if (cpo == 8 || cpo == 9) posture(c, cpo == 8 ? (fw == 4 ? 4 : 1) : 6);   // keb: 1 Attached, 4 Mounted, 6 Standing
                break;
            }
            case P_HEU: {
                Object m = msgs.decode(r.type, r.payload, r.src, r.dst);
                String d = msgs.describe(m);
                if (d.contains("[houses]") || d.contains("[mapdots]")) break;
                String n = s.tag + ": 2305 heu " + (d.length() > 260 ? d.substring(0, 260) : d);
                s.notes.add(ts() + " " + n);
                log(n);
                break;
            }
            case P_IKW: {
                s.skillRefusals++;
                Object m = msgs.decode(r.type, r.payload, r.src, r.dst);
                log(s.tag + ": 4628 ikw (skill refused) " + msgs.describe(m));
                break;
            }
            case P_BRV: {
                Object m = msgs.decode(r.type, r.payload, r.src, r.dst);
                int act = msgs.getInt(m, "aGI");
                long bT = clientGuid(c, msgs.getGuid(m, "bT"));
                Obj o = c.objs.get(bT);
                if (act == 1) {
                    int res = msgs.getInt(m, "aJE");
                    String rn = EconomyTest.rn(res).toLowerCase();
                    if (naval(rn)) log(s.tag + ": CREATE " + (o != null ? o.label() : Guid.str(bT) + " res " + rn) + " type " + msgs.getInt(m, "ObjectType"));
                } else if (act == 2) {
                    if (o != null && naval(EconomyTest.rn(o.res).toLowerCase())) log(s.tag + ": REMOVE " + o.label());
                    // the hull this client stands on (or steers / mans a gun of) is gone: the native client drops the body into the
                    // sea, where it swims (the deck under it vanished; nothing on the server carries it)
                    C cap = s.rideOn != null ? s.rideOn : (s.fw != 0 ? c : null);
                    long ship = cap == null ? 0 : st(cap).myShip;
                    if (s.fw != 0 && s.external != 0 && Guid.os(s.external) == Guid.os(bT) && Guid.obj(s.external) == Guid.obj(bT)) ship = bT;
                    if (ship != 0 && Guid.os(ship) == Guid.os(bT) && Guid.obj(ship) == Guid.obj(bT)) {
                        s.rideOn = null; s.inWater = true; s.sinkT = now();
                        log(s.tag + String.format(": the hull under me was removed at [%.1f,%.1f,%.1f] (fw %d) - falling into the sea", c.x, c.y, c.z, s.fw));
                    }
                } else if (o != null) {
                    String a = o.attrs.toString();
                    for (Map.Entry<String, String> e : o.attrs.entrySet()) if (e.getKey().endsWith("#352") && isHull(o)) {
                        float h = firstFloat(e.getValue());
                        Float old = s.hullHealth.get(bT);
                        if (old == null || Math.abs(old - h) > 0.01f) { log(s.tag + ": HULL " + o.label() + " health " + (old == null ? "?" : old) + " -> " + h); s.hullHealth.put(bT, h); }
                    }
                    if (a == null) break;
                }
                break;
            }
            case PosData.JWU: {
                Object m = msgs.decode(r.type, r.payload, r.src, r.dst);
                Object ess = msgs.get(m, "jTC");
                float x = PosTest.fieldInt(ess, "fAe") / 65536f, y = PosTest.fieldInt(ess, "fAf") / 65536f, z = PosTest.fieldInt(ess, "fAg") / 65536f;
                float qx = fieldF(ess, "fAh"), qy = fieldF(ess, "fAi"), qz = fieldF(ess, "fAj"), qw = fieldF(ess, "fAk");
                long dst = clientGuid(c, r.dst);
                float[] e = s.jwu.get(dst);
                if (e == null) { e = new float[9]; s.jwu.put(dst, e); }
                e[0] = x; e[1] = y; e[2] = z; e[3] = qx; e[4] = qy; e[5] = qz; e[6] = qw; e[7]++; e[8] = (float) ((System.currentTimeMillis() - EconomyTest.t0) / 1000.0);
                break;
            }
            default: break;
        }
    }

    static boolean naval(String rn) { return rn.contains("ship") || rn.contains("boat") || rn.contains("cannon") || rn.contains("steer") || rn.contains("wheel") || rn.contains("gun") || rn.contains("raft") || rn.contains("helm") || rn.contains("debris"); }
    static boolean isHull(Obj o) { return o.type == 84; }   // SFBoatServer (the hull object; its mesh is a type-5 object of the same space)

    // ---- object poses: a type-5 mesh carries gne#2 blw (position) and bhw#3 ctt (euler, [1] = yaw); a type-37 relation carries lxk#1
    //      parent mesh, lxk#2 child mesh (server GUIDs), gne#7 blw (offset in the parent frame) [observed 2026-11-01]
    static float[] vec3(String attr) {
        if (attr == null) return null;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\[(-?[\\d.E-]+),(-?[\\d.E-]+),(-?[\\d.E-]+)\\]").matcher(attr);
        return m.find() ? new float[] { Float.parseFloat(m.group(1)), Float.parseFloat(m.group(2)), Float.parseFloat(m.group(3)) } : null;
    }
    static String attr(Obj o, String suffix) { for (Map.Entry<String, String> e : o.attrs.entrySet()) if (e.getKey().endsWith(suffix)) return e.getValue(); return null; }
    static int resOf(Obj o) { String a = attr(o, "kyx#4"); if (a == null) return -1; java.util.regex.Matcher m = java.util.regex.Pattern.compile("Value=(-?\\d+)").matcher(a); return m.find() ? Integer.parseInt(m.group(1)) : -1; }
    /** the type-5 mesh of a part (same object space, kyx#4 = the part's resource) */
    static Obj meshFor(C c, Obj part) {
        // every ship of a figurine lives in the same object space (15060): the part's own mesh is the matching one created right after it
        Obj best = null;
        for (Obj o : c.objs.values())
            if (o.type == 5 && Guid.os(o.guid) == Guid.os(part.guid) && resOf(o) == part.res && Guid.obj(o.guid) > Guid.obj(part.guid)
                    && (best == null || Guid.obj(o.guid) < Guid.obj(best.guid))) best = o;
        return best;
    }
    /** {x, y, z, yaw}: the newest of the jwu stream and the mesh attributes */
    static float[] pose(C c, Obj mesh) {
        if (mesh == null) return null;
        float[] e = st(c).jwu.get(mesh.guid);
        if (e != null) return new float[] { e[0], e[1], e[2], (float) (2 * Math.atan2(e[4], e[6])) };
        float[] p = vec3(attr(mesh, "gne#2")), r = vec3(attr(mesh, "bhw#3"));
        if (p == null) return null;
        // a mesh that moved carries its last stream sample in ckd#5 (ry / rw): the euler bhw#3 stays at the launch heading
        String k = attr(mesh, "ckd#5");
        java.util.regex.Matcher m = k == null ? null : java.util.regex.Pattern.compile("ry=(-?[\\d.E-]+), rz=(-?[\\d.E-]+), rw=(-?[\\d.E-]+)").matcher(k);
        if (m != null && m.find()) return new float[] { p[0], p[1], p[2], (float) (2 * Math.atan2(Float.parseFloat(m.group(1)), Float.parseFloat(m.group(3)))) };
        return new float[] { p[0], p[1], p[2], r == null ? 0f : r[1] };
    }
    /** the relation offset of a child mesh in its parent's frame (type-37 object whose lxk#2 names the child) */
    static float[] offsetOf(C c, Obj childMesh) {
        for (Obj o : c.objs.values()) {
            if (o.type != 37) continue;
            String ch = attr(o, "lxk#2");
            // res 1027 relations tie a part object to its own mesh (no offset); the res 1282 ones place a mesh on the hull mesh (gne#7)
            float[] off = vec3(attr(o, "gne#7"));
            if (off != null && ch != null && ch.contains("," + Guid.os(childMesh.guid) + "," + Guid.obj(childMesh.guid) + ")")) return off;
        }
        return null;
    }
    /** the parent mesh of a placed child mesh (lxk#1 of its offset relation), as this client's object */
    static Obj parentMesh(C c, Obj childMesh) {
        for (Obj o : c.objs.values()) {
            if (o.type != 37 || vec3(attr(o, "gne#7")) == null) continue;
            String ch = attr(o, "lxk#2"), pa = attr(o, "lxk#1");
            if (ch == null || pa == null || !ch.contains("," + Guid.os(childMesh.guid) + "," + Guid.obj(childMesh.guid) + ")")) continue;
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\((\\d+),(\\d+),(\\d+)\\)").matcher(pa);
            if (m.find()) return c.objs.get(Guid.make(c.node, Integer.parseInt(m.group(2)), Integer.parseInt(m.group(3))));
        }
        return null;
    }
    static float[] world(float[] hull, float[] local) {
        float cs = (float) Math.cos(hull[3]), sn = (float) Math.sin(hull[3]);
        return new float[] { hull[0] + cs * local[0] + sn * local[2], hull[1] + local[1], hull[2] - sn * local[0] + cs * local[2] };
    }

    static float fieldF(Object o, String name) {
        Object v = EconomyTest.getF(o, name);
        return v instanceof Number ? ((Number) v).floatValue() : Float.NaN;
    }

    static float firstFloat(String s) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("=(-?\\d+\\.\\d+(E-?\\d+)?)").matcher(s);
        return m.find() ? Float.parseFloat(m.group(1)) : Float.NaN;
    }

    // ================================================================== position stream / carry

    static Object mq(C c, float x, float y, float z, float yaw) throws Exception {
        Class<?> mqClass = Class.forName("mq");
        java.lang.reflect.Constructor<?> ctor = mqClass.getDeclaredConstructor(int.class, int.class, int.class, int.class, float.class, float.class, float.class, float.class, boolean.class);
        ctor.setAccessible(true);
        float half = yaw / 2;
        return ctor.newInstance(c.step++, (int) (x * 65536f), (int) (y * 65536f), (int) (z * 65536f), 0f, (float) Math.sin(half), 0f, (float) Math.cos(half), false);
    }

    /** 20483 exx with the body normally; while attached to a ship (fw 1) 20482 gbk with the HULL pose (ltk.doTick: the external object's movement). */
    static void sendPos(C c) throws Exception {
        S s = st(c);
        if (c.closed || c.playerObj == 0) return;
        long dst = EconomyTest.serverGuid(c, c.playerObj);
        long src = Guid.make(c.node, c.characterId, 1000004);
        boolean helm = s.fw == 1 && s.shipKnown;
        Object pm = msgs.create(helm ? P_GBK : P_EXX, src, dst);
        msgs.set(pm, "aQa", helm ? mq(c, s.sx, s.sy, s.sz, s.syaw) : mq(c, c.x, c.y, c.z, c.yaw));
        if (s.fw == 0 || helm) EconomyTest.send(c, pm);   // attached to a gun: the gun pose is the server's, the client sends nothing
    }

    /** The deck carry: the rider's position = the hull pose THIS client received (jwu / mesh attributes of the hull) + the hull-local offset. */
    static void carry(C c) {
        S s = st(c);
        if (s.inWater && s.fw == 0) {   // falling (about 10 m/s) to the swim depth, then floating there
            float target = SEA - SWIM_DEPTH;
            c.y = Math.max(target, c.y - 1.0f);
            return;
        }
        if (s.rideOn == null) return;
        S cs = st(s.rideOn);
        float[] h = shipPose(c, s.rideOn);
        if (h != null) s.carriedFromStream++;
        else { h = new float[] { cs.sx, cs.sy, cs.sz, cs.syaw }; s.carriedFromCaptain++; }
        float[] w = world(h, new float[] { s.lx, s.ly, s.lz });
        c.x = w[0]; c.y = w[1]; c.z = w[2]; c.yaw = h[3];
        s.carried++;
    }

    /** captain's hull as seen by viewer: {x, y, z, yaw} or null */
    static float[] shipPose(C viewer, C captain) {
        S cs = st(captain);
        if (cs.myShip == 0) return null;
        Obj hull = viewer.objs.get(Guid.make(viewer.node, Guid.os(cs.myShip), Guid.obj(cs.myShip)));
        return hull == null ? null : pose(viewer, meshFor(viewer, hull));
    }

    /** world position of a ship part (cannon, helm) from the hull pose and the part's relation offset; else the part mesh's own pose */
    static float[] partWorld(C c, Obj part) {
        Obj mesh = meshFor(c, part);
        if (mesh == null) return null;
        float[] off = offsetOf(c, mesh);
        Obj hullMesh = off == null ? null : parentMesh(c, mesh);
        float[] hp = hullMesh == null ? null : pose(c, hullMesh);
        return hp != null ? world(hp, off) : pose(c, mesh);
    }

    // ================================================================== GM / skills

    static void config(C c, int type, boolean v) throws Exception {
        Object fff = msgs.create(P_FFF, EconomyTest.proxyGuid(c), EconomyTest.serverGuid(c, c.playerObj));
        msgs.set(fff, "ConfigType", type);
        msgs.set(fff, "aS", v);
        EconomyTest.send(c, fff);
        log(st(c).tag + " GM /config " + type + " = " + v);
    }

    static void teleport(C c, float x, float y, float z) throws Exception {
        Object gnw = msgs.create(1352, EconomyTest.proxyGuid(c), EconomyTest.serverGuid(c, c.playerObj));
        msgs.set(gnw, "FO", 6);
        msgs.set(gnw, "hwl", Boolean.TRUE);
        msgs.set(gnw, "Position", new spenefett.util.SFVector3(x, y, z));
        EconomyTest.send(c, gnw);
        c.x = x; c.y = y; c.z = z;
        log(st(c).tag + String.format(" GM quick teleport to [%.1f,%.1f,%.1f]", x, y, z));
        pump(4000);
    }

    static void posture(C c, int posture) throws Exception {
        Class<?> kebc = Class.forName("keb");
        java.lang.reflect.Constructor<?> k = kebc.getDeclaredConstructor(); k.setAccessible(true);
        Object keb = k.newInstance();
        java.lang.reflect.Method go = kebc.getDeclaredMethod("GO", int.class); go.setAccessible(true);
        go.invoke(keb, posture);
        Object arj = msgs.create(P_ARJ, Guid.make(c.node, c.characterId, Guid.obj(c.playerObj)), EconomyTest.serverGuid(c, c.playerObj));
        msgs.set(arj, "aYI", keb);
        msgs.set(arj, "aYJ", new boolean[6]);
        EconomyTest.send(c, arj);
        log(st(c).tag + ": 11010 arj PostureMode " + posture);
    }

    /** View quaternion: yaw about +y (0 = +z), then pitch (down +) about x: forward (sin y cos p, -sin p, cos y cos p). */
    static Object view(float yawDeg, float pitchDownDeg) throws Exception {
        double y = Math.toRadians(yawDeg) / 2, p = Math.toRadians(pitchDownDeg) / 2;
        float sy = (float) Math.sin(y), cy = (float) Math.cos(y), sx = (float) Math.sin(p), cx = (float) Math.cos(p);
        Class<?> jei = Class.forName("jei");
        java.lang.reflect.Constructor<?> jc = jei.getDeclaredConstructor(float.class, float.class, float.class, float.class);
        jc.setAccessible(true);
        return jc.newInstance(cy * sx, sy * cx, -sy * sx, cy * cx);
    }

    static void summon(C c, String rest) throws Exception {
        S s = st(c);
        String[] w = words(rest);
        float pitch = f(w[w.length - 1]), yaw = f(w[w.length - 2]);
        String fig = rest.substring(0, rest.lastIndexOf(w[w.length - 2])).trim();
        int figRes = EconomyTest.res(fig);
        Obj item = null;
        for (Obj o : c.objs.values()) if (o.res == figRes && o.type == 30 && Guid.os(o.guid) == c.characterId) item = o;
        if (item == null) { result(false, s.tag + " has no " + fig); return; }
        java.util.Set<Long> before = new java.util.HashSet<Long>(c.objs.keySet());
        int id = EconomyTest.skillIds.get("s_Use Item");
        Object cgs = msgs.create(P_CGS, EconomyTest.src(c, id), EconomyTest.serverGuid(c, c.playerObj));
        msgs.set(cgs, "ConfigType", 4 | 0x20);
        msgs.set(cgs, "hQ", ++c.hq);
        msgs.set(cgs, "SkillType", id);
        msgs.set(cgs, "TargetObjectGUID", item.guid);
        msgs.set(cgs, "TargetResourceType", item.res);
        msgs.set(cgs, "Position", new spenefett.util.SFVector3(c.x, c.y + 1.7f, c.z));
        msgs.set(cgs, "Rotation", view(yaw, pitch));
        msgs.set(cgs, "hT", Double.valueOf(0.5));
        EconomyTest.send(c, cgs);
        log(s.tag + " SUMMON " + fig + " looking " + yaw + " deg, " + pitch + " deg down");
        long until = System.currentTimeMillis() + 20000;
        Obj hull = null;
        while (hull == null && System.currentTimeMillis() < until) {
            pump(500);
            for (Obj o : c.objs.values()) if (!before.contains(o.guid) && isHull(o) && o.type != 13) hull = o;
        }
        pump(3000);
        int n = 0;
        for (Obj o : c.objs.values()) if (!before.contains(o.guid)) { n++; out.println("   NEW " + o.label()); }
        if (hull != null) {
            s.myShip = hull.guid;
            float[] e = pose(c, meshFor(c, hull));
            if (e != null) { s.sx = e[0]; s.sy = e[1]; s.sz = e[2]; s.syaw = e[3]; s.shipKnown = true; }
        }
        result(hull != null, s.tag + " launched " + EconomyTest.lab(hull) + " (" + n + " new objects)" + (s.shipKnown ? String.format(", hull stream at [%.1f,%.1f,%.1f] yaw %.0f", s.sx, s.sy, s.sz, Math.toDegrees(s.syaw)) : ", no hull position seen yet"));
    }

    static void objs(C c, String filter) {
        for (Obj o : c.objs.values()) {
            if (filter.length() > 0 && !EconomyTest.rn(o.res).toLowerCase().contains(filter.toLowerCase())) continue;
            float[] e = st(c).jwu.get(o.guid);
            out.println("   OBJ " + o.label() + (e != null ? String.format(" jwu [%.1f,%.1f,%.1f] x%d", e[0], e[1], e[2], (int) e[7]) : "") + " attrs " + o.attrs);
        }
    }

    /** the object whose resource name contains filter: the nearest to the client (by part position), else the newest */
    static Obj pick(C c, String filter) {
        Obj best = null; float bd = Float.MAX_VALUE;
        for (Obj o : c.objs.values()) {
            if (o.type == 5 || o.type == 13 || o.type == 37 || !EconomyTest.rn(o.res).toLowerCase().contains(filter.toLowerCase())) continue;
            float[] p = partWorld(c, o);
            float d = p == null ? Float.MAX_VALUE / 2 : dist(p[0], p[1], p[2], c.x, c.y, c.z);
            if (best == null || d <= bd) { best = o; bd = d; }
        }
        return best;
    }

    /** s_Use Object on a part: the client first stands next to it (GM teleport onto the deck, as a player walks up), then uses it */
    static boolean usePart(C c, Obj o, boolean walkUp) throws Exception {
        S s = st(c);
        Obj mesh = meshFor(c, o);
        float[] p = partWorld(c, o);
        if (p == null) { log(s.tag + ": no position for " + o.label()); p = new float[] { c.x, c.y, c.z }; }
        log(s.tag + String.format(" USE %s (mesh %s) at [%.1f,%.1f,%.1f], %.1f m away", o.label(), EconomyTest.lab(mesh), p[0], p[1], p[2], dist(p[0], p[1], p[2], c.x, c.y, c.z)));
        if (walkUp && dist(p[0], p[1], p[2], c.x, c.y, c.z) > 2.5f) {
            float[] h = s.rideOn != null ? shipPose(c, s.rideOn) : null;
            teleport(c, p[0] + 1.2f, p[1], p[2]);
            if (h != null) { float cs = (float) Math.cos(h[3]), sn = (float) Math.sin(h[3]); float dx = c.x - h[0], dz = c.z - h[2]; s.lx = cs * dx - sn * dz; s.lz = sn * dx + cs * dz; s.ly = c.y - h[1]; }
        }
        EconomyTest.useObject(c, o.guid, mesh == null ? o.guid : mesh.guid, o.res, p);
        return true;
    }

    static void use(C c, String filter) throws Exception {
        Obj o = pick(c, filter);
        if (o == null) { result(false, st(c).tag + ": no object like '" + filter + "'"); return; }
        int fw0 = st(c).fw;
        usePart(c, o, true);
        long until = System.currentTimeMillis() + 8000;
        while (st(c).fw == fw0 && System.currentTimeMillis() < until) pump(300);
        pump(1000);
        log(st(c).tag + " after the use: fw " + st(c).fw + " external " + Guid.str(st(c).external));
    }

    static void helm(C c, String filter) throws Exception {
        S s = st(c);
        Obj wheel = pick(c, filter);
        if (wheel == null) { result(false, s.tag + ": no steering wheel ('" + filter + "') in view"); return; }
        usePart(c, wheel, true);
        long until = System.currentTimeMillis() + 10000;
        while (s.fw == 0 && System.currentTimeMillis() < until) pump(300);
        pump(1500);
        result(s.fw == 1, s.tag + " at the helm (fw " + s.fw + ", external " + Guid.str(s.external) + ")");
        if (s.fw == 1 && s.myShip == 0) s.myShip = s.external;
        if (s.fw == 1) {
            Obj hull = c.objs.get(s.external);
            float[] h = hull == null ? null : pose(c, meshFor(c, hull));
            if (h != null) { s.sx = h[0]; s.sy = h[1]; s.sz = h[2]; s.syaw = h[3]; s.shipKnown = true; s.myShip = hull.guid; }
        }
        if (!s.shipKnown) log(s.tag + ": WARNING no hull position known - the gbk stream cannot start");
    }

    /** captain: the hull moves by (dx, dz) and turns by turnDeg over secs (gbk at 10 Hz); the captain's own body is the server's (bkw sets it). */
    static void sail(C c, float dx, float dz, float turnDeg, float secs) throws Exception {
        S s = st(c);
        if (s.fw != 1 || !s.shipKnown) { result(false, s.tag + " cannot sail: fw " + s.fw + ", hull known " + s.shipKnown); return; }
        float x0 = s.sx, z0 = s.sz, y0 = s.syaw;
        float y1 = (dx != 0 || dz != 0) ? (float) Math.atan2(dx, dz) : y0 + (float) Math.toRadians(turnDeg);
        int n = Math.max(1, (int) (secs * 10));
        log(s.tag + String.format(" SAIL from [%.1f,%.1f] yaw %.0f by (%.1f, %.1f) to yaw %.0f over %.0f s", x0, z0, Math.toDegrees(y0), dx, dz, Math.toDegrees(y1), secs));
        long t = System.currentTimeMillis();
        for (int i = 1; i <= n && !c.closed; i++) {
            s.sx = x0 + dx * i / n; s.sz = z0 + dz * i / n;
            s.syaw = y0 + (y1 - y0) * Math.min(1f, 3f * i / n);
            long end = t + i * 100L;
            pump(Math.max(1, end - System.currentTimeMillis()));
        }
        c.x = s.sx; c.z = s.sz;
        log(s.tag + String.format(" SAIL done: hull at [%.1f,%.1f,%.1f] yaw %.0f", s.sx, s.sy, s.sz, Math.toDegrees(s.syaw)));
    }

    static void board(C c, C cap, float lx, float ly, float lz) throws Exception {
        S s = st(c), cs = st(cap);
        s.lx = lx; s.ly = ly; s.lz = lz;
        float yaw = cs.syaw;
        float x = cs.sx + (float) Math.cos(yaw) * lx + (float) Math.sin(yaw) * lz, z = cs.sz - (float) Math.sin(yaw) * lx + (float) Math.cos(yaw) * lz;
        teleport(c, x, cs.sy + ly, z);
        s.rideOn = cap;
        log(s.tag + " is on " + cs.tag + "'s deck at local (" + lx + ", " + ly + ", " + lz + ") = " + pos(c));
    }

    static void deck(C c, float dx, float dz, float secs) throws Exception {
        S s = st(c);
        float x0 = s.lx, z0 = s.lz;
        int n = Math.max(1, (int) (secs * 10));
        for (int i = 1; i <= n; i++) { s.lx = x0 + dx * i / n; s.lz = z0 + dz * i / n; pump(100); }
        log(s.tag + " walked the deck to local (" + s.lx + ", " + s.ly + ", " + s.lz + ") = " + pos(c));
    }

    static final boolean JQS = !"false".equals(System.getProperty("ship.jqs"));

    static void fire(C c, float yawDeg, float pitchUpDeg, int count, float gap) throws Exception {
        S s = st(c);
        Integer id = EconomyTest.skillIds.get("s_Fire Cannon");
        if (id == null) { result(false, "no s_Fire Cannon skill"); return; }
        Obj gun = c.objs.get(s.external);
        float[] g = gun == null ? null : partWorld(c, gun);
        for (int i = 0; i < count && !c.closed; i++) {
            Object cgs = msgs.create(P_CGS, EconomyTest.src(c, id), EconomyTest.serverGuid(c, c.playerObj));
            msgs.set(cgs, "ConfigType", 0x20);
            msgs.set(cgs, "hQ", ++c.hq);
            msgs.set(cgs, "SkillType", id);
            spenefett.util.SFVector3 muzzle = g != null ? new spenefett.util.SFVector3(g[0], g[1] + 1f, g[2]) : new spenefett.util.SFVector3(c.x, c.y + 1.5f, c.z);
            msgs.set(cgs, "Position", muzzle);
            msgs.set(cgs, "Rotation", view(yawDeg, -pitchUpDeg));
            msgs.set(cgs, "hT", Double.valueOf(0.5));
            EconomyTest.send(c, cgs);
            // the shot itself: the server's s_Fire Cannon is an "Empty Function" SFServerSkill (no SFFireGunSkill in the data); the
            // client gun object (lem.java:246-258) sends 8452 jqs {Position, Rotation} to the server gun (aje.java:420: reload hGo, then g())
            if (JQS && s.fw == 3 && s.external != 0) {
                Object jqs = msgs.create(584, s.external, EconomyTest.serverGuid(c, s.external));
                msgs.set(jqs, "Position", muzzle);
                msgs.set(jqs, "Rotation", view(yawDeg, -pitchUpDeg));
                EconomyTest.send(c, jqs);
            }
            s.fires++;
            log(s.tag + String.format(" FIRE s_Fire Cannon #%d from [%.1f,%.1f,%.1f] yaw %.0f pitch %.1f up (fw %d, gun %s)", s.fires, muzzle.x, muzzle.y, muzzle.z, yawDeg, pitchUpDeg, s.fw, Guid.str(s.external)));
            pump((long) (gap * 1000));
        }
    }

    /** a chat line in the area channel (2316 cmt to the chat server), e.g. !ocean clearships 400 */
    static void say(C c, String text) throws Exception {
        java.lang.reflect.Constructor<?> k = Class.forName("cmt").getDeclaredConstructor();
        k.setAccessible(true);
        Object cmt = msgs.create(msgs.codec().classOf(k.newInstance()).id, Guid.make(c.node, 21, 6), Guid.make(101, 8, 6));
        msgs.set(cmt, "dNi", 1);
        msgs.set(cmt, "dNk", text);
        EconomyTest.send(c, cmt);
        log(st(c).tag + " SAYS '" + text + "'");
        pump(2000);
    }

    /** gunner: aim at OTHER's hull (ballistic pitch for muzzle speed v, as DfPirateShips aims) and fire */
    static void fireAt(C c, C other, int count, float gap, float v) throws Exception {
        S s = st(c);
        Obj gun = c.objs.get(s.external);
        float[] g = gun == null ? null : partWorld(c, gun), h = shipPose(c, other);
        if (g == null || h == null) { result(false, s.tag + " cannot aim: gun " + (g != null) + ", target hull " + (h != null)); return; }
        float dx = h[0] - g[0], dz = h[2] - g[2], d = (float) Math.hypot(dx, dz), dy = h[1] + 2f - g[1];
        // the server drops the ball g * SFMass * t^2 (ShooterService): range formula with 2 g; m_SmallCannon_Missile_01 = 180 m/s, mass 1
        float pitch = (float) Math.toDegrees(0.5 * Math.asin(Math.min(1.0, 2 * 9.81 * d / (v * v))) + Math.atan2(dy, d));
        float yaw = (float) Math.toDegrees(Math.atan2(dx, dz));
        log(s.tag + String.format(" AIM at %s's hull %.0f m away: yaw %.1f, pitch %.2f up", st(other).tag, d, yaw, pitch));
        fire(c, yaw, pitch, count, gap);
    }

    static float now() { return (float) ((System.currentTimeMillis() - EconomyTest.t0) / 1000.0); }

    static void swimming(C c, float r) {
        S s = st(c);
        float d = Math.abs(c.y - (SEA - SWIM_DEPTH));
        result(s.inWater && s.rideOn == null && s.fw == 0 && d <= r, s.tag + String.format(" in the sea: inWater %b, riding %s, fw %d, y %.2f (swim depth %.2f, sea %.2f)%s",
                s.inWater, s.rideOn == null ? "-" : st(s.rideOn).tag, s.fw, c.y, SEA - SWIM_DEPTH, SEA,
                s.sinkT < 0 ? "" : String.format(", hull removed at %.1f s, server detach %s", s.sinkT, s.detachT < 0 ? "none" : String.format("%.1f s", s.detachT))));
    }

    /** Swim to CAPTAIN's net ladder (r_Ship Fishnet*: PhysicsObjectType Ladder, climbed by the client's physics, no server use), climb
     *  it to the deck and ride the ship from there. */
    static void ladder(C c, C cap, float secs) throws Exception {
        S s = st(c), cs = st(cap);
        Obj net = null; float[] np = null; float best = Float.MAX_VALUE;
        float[] hp = shipPose(c, cap);
        for (Obj o : c.objs.values()) {
            if (o.type == 5 || o.type == 13 || o.type == 37 || !EconomyTest.rn(o.res).toLowerCase().contains("fishnet")) continue;
            float[] p = partWorld(c, o);
            if (p == null || hp == null) continue;
            float d = dist(p[0], 0, p[2], hp[0], 0, hp[2]);
            if (d < 40f && d < best) { best = d; net = o; np = p; }
        }
        if (net == null) { result(false, s.tag + ": no net ladder (r_Ship Fishnet*) of " + cs.tag + "'s ship in view" + (hp == null ? " (hull not seen)" : "")); return; }
        log(s.tag + String.format(" LADDER %s at [%.1f,%.1f,%.1f], %.1f m from the hull origin", net.label(), np[0], np[1], np[2], best));
        // swim there (2 m/s, at the swim depth); the net hangs on the hull side: approach from outside (away from the hull centre)
        float ox = np[0] - hp[0], oz = np[2] - hp[2], on = (float) Math.max(0.01, Math.hypot(ox, oz));
        float tx = np[0] + ox / on * 0.8f, tz = np[2] + oz / on * 0.8f;
        float sx = c.x, sz = c.z, sd = dist(sx, 0, sz, tx, 0, tz);
        int n = Math.max(1, (int) (sd / 2f * 10));
        s.inWater = false; s.rideOn = null;
        for (int i = 1; i <= n; i++) { c.x = sx + (tx - sx) * i / n; c.z = sz + (tz - sz) * i / n; c.y = SEA - SWIM_DEPTH; pump(100); }
        log(s.tag + " reached the net ladder at " + pos(c));
        // climb: from the swim depth to the deck (hull y + 5.4, the deck height of the warship) over secs, then step inboard
        float deckY = hp[1] + 5.4f, y0 = c.y;
        n = Math.max(1, (int) (secs * 10));
        for (int i = 1; i <= n; i++) { float[] h = shipPose(c, cap); if (h != null) hp = h; c.y = y0 + (deckY - y0) * i / n; pump(100); }
        float ix = np[0] - ox / on * 1.5f, iz = np[2] - oz / on * 1.5f;
        float cs0 = (float) Math.cos(hp[3]), sn = (float) Math.sin(hp[3]);
        float dx = ix - hp[0], dz = iz - hp[2];
        s.lx = cs0 * dx - sn * dz; s.lz = sn * dx + cs0 * dz; s.ly = deckY - hp[1];
        s.rideOn = cap;
        pump(1500);
        log(s.tag + String.format(" climbed aboard %s's ship: deck local (%.1f, %.1f, %.1f) = %s", cs.tag, s.lx, s.ly, s.lz, pos(c)));
    }

    static void me(C c) {
        S s = st(c);
        log(s.tag + ": pos " + pos(c) + " fw " + s.fw + " external " + Guid.str(s.external) + " riding " + (s.rideOn == null ? "-" : st(s.rideOn).tag)
                + (s.shipKnown ? String.format(" hull [%.1f,%.1f,%.1f] yaw %.0f", s.sx, s.sy, s.sz, Math.toDegrees(s.syaw)) : "") + " objs " + c.objs.size() + " closed " + c.closed);
    }

    static void seen(C c, C other, float r) {
        S s = st(c);
        float[] best = null;
        for (Map.Entry<Long, float[]> e : s.jwu.entrySet()) if (Guid.os(e.getKey()) == other.characterId && (best == null || e.getValue()[8] > best[8])) best = e.getValue();
        if (best == null) { result(false, s.tag + " never received a position of " + st(other).tag); return; }
        float d = dist(best[0], best[1], best[2], other.x, other.y, other.z);
        result(d <= r, String.format("%s sees %s at [%.1f,%.1f,%.1f] (%d updates, last at %.1f s); %s is at %s: %.1f m apart (max %.0f)", s.tag, st(other).tag, best[0], best[1], best[2], (int) best[7], best[8], st(other).tag, pos(other), d, r));
    }

    static void hull(C c, C other) {
        S s = st(c), os = st(other);
        if (os.myShip == 0) { log(s.tag + ": " + os.tag + " has no ship"); return; }
        Obj h = c.objs.get(Guid.make(c.node, Guid.os(os.myShip), Guid.obj(os.myShip)));
        String hp = "?";
        if (h != null) for (Map.Entry<String, String> e : h.attrs.entrySet()) if (e.getKey().endsWith("#352")) hp = String.valueOf(firstFloat(e.getValue()));
        log(s.tag + " sees " + os.tag + "'s hull " + (h == null ? "GONE (not in view / removed)" : h.label() + " health " + hp));
    }
}
