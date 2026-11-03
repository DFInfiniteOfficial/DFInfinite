package dfhost.frontend;

import java.io.PrintStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import dfhost.frontend.EconomyTest.C;
import dfhost.frontend.EconomyTest.Obj;
import dfhost.net.Record;
import dfhost.proxy.ProxyCodec;
import dfhost.proxy.ProxyTable;

/**
 * [death/mount test 2026-10-21, notes/death_mount_test.md] One (or two) transport-level simulated clients that exercise
 * death, respawn, bindstones, mounts and logout edge cases on a private stack (Source/server_host/tools/deathtest_stack.sh,
 * Frontend client port 21800, accounts at access level 16). Test only; no shared class is edited. Re-uses the login,
 * GM-command and inventory model of {@link EconomyTest} (same package) and adds its own receive loop, which answers
 * the respawn / teleport world-entry handshake (11035 ibs -> 414, 11027 dfu -> 416) the way the real client does
 * (cgk.java), switches the position stream to 20482 gbk while mounted (ltk.java:102-118) and prints the death / mount
 * messages.
 *
 * <pre>
 * java -cp &lt;scratch&gt;;shadow;test1048.jar dfhost.frontend.DeathMountTest --port 21800 [--account NAME] [--character M]
 *      --steps "gm,cfg:11:true,act:1,release,respawn,corpse,loot,..."
 * </pre>
 * Steps (comma separated): {@code gm} (/skill_set_level_for_all 100 + /equip --equip), {@code equip:<list>},
 * {@code tp:x,y,z}, {@code walk:x,y,z}, {@code wait:s}, {@code inv}, {@code objs[:type]}, {@code cfg:N:bool} (16648 fff,
 * the /config_* GM switches: 10 enter death, 11 enter gankmode, 23 short corpse timer, 24 short gankmode timer, 13 override
 * recall timers), {@code act:N} (16641 lgn = /action_*: 1 commit suicide, 4 gank, 7 invulnerability, 10 revive),
 * {@code release[:s]} (the knocked-down player's "die" choice: 11042 ary, cgk.KI, s seconds after the knockdown;
 * default = when the server's own 11041 hui allows it, as the client does), {@code downwait[:s]} (stay down and wait for the
 * automatic death; logs the measured time), {@code respawn[:s]} (wait for the respawn
 * world entry), {@code corpse} (use the own corpse), {@code loot} (take everything out of the open corpse),
 * {@code bind[:x,y,z]} (use the nearest bindstone object), {@code setbind:x/y/z} (/action_set_bindposition),
 * {@code recall[:s]} (/bindstone_recall), {@code summon} (use the mount figurine), {@code mount}, {@code dismount},
 * {@code ride:dx/dz/s} (stream 20482 gbk while mounted), {@code quit}, {@code relog[:s]} (wait s, log in again),
 * {@code relogfast} (log in again at once: expect a refusal), {@code dump} (storage object of the character).
 */
public final class DeathMountTest {
    static final int P_BRV = 368, P_IBS = 411, P_EAC = 412, P_FXC = 414, P_FFX = 416, P_GMW = 418, P_ARY = 419, P_DFU = 50,
            P_LGN = 592, P_FFF = 579, P_FPR = 489, P_ZM = 588, P_GBK = 798, P_EXX = 799, P_FJO = 234, P_HEU = 356, P_AOW = 472,
            P_IKW = 1184, P_CMX = 675, P_HQM = 388, P_CGS = 471, P_DJH = 513, P_CZB = 1045, P_CTC = 389, P_JEP = 46, P_WR = 47, P_BTE = 664, P_ARJ = 38, P_WF = 659,
            P_GIV = 738, P_HZT = 749, P_ES = 474, P_WRL = 47, P_JEPL = 46;   // [revive fix 2026-10-23]
    static final int S_USE_ITEM = 0, S_USE_OBJECT = 203527855;

    static PrintStream out = System.out;
    static Msgs msgs;
    static ProxyTable table;
    static String dbDir = dfhost.Home.path("Source/server_host/dbgate_deathtest");

    /** Per-client test state beside EconomyTest.C. */
    static final class S {
        boolean streamOn = true, mounted;
        int deaths, respawns, entries;          // eac faw 1, dfu after a death, ibs seen after the first entry
        long mountObj, mountMesh;               // client GUIDs (fpr fv / cBh mapped to the client node)
        double gankUntil = -1;                  // local time (ms) when the release becomes possible (gmw hui - huh)
        long knockAt = -1;                      // local time (ms) of the last 11041 gmw (knockdown) [gank timer 2026-10-22]
        double gankLen = -1, releaseLen = -1;   // seconds, derived from the 11041 (see P_GMW)
        long lastIbsAt, lastDfuAt;
        float[] lastIbsPos;
        final List<String> events = new ArrayList<String>();
        final Map<Long, Map<String, String>> watched = new LinkedHashMap<Long, Map<String, String>>();
        float health = Float.NaN;
        int dialogs; long logoutAnswer;   // [revive fix]
    }

    static final Map<C, S> state = new LinkedHashMap<C, S>();

    static S st(C c) { S s = state.get(c); if (s == null) { s = new S(); state.put(c, s); } return s; }
    static String ts() { return EconomyTest.ts(); }

    public static void main(String[] args) throws Exception {
        String account = "death" + (System.currentTimeMillis() % 100000), steps = "gm,inv";
        String equip = "r_Figurine Bluetail Runner:1;r_Gold:500;r_Iron Ingot:10;r_Leather:5";
        int character = 0;
        for (int i = 0; i < args.length; i++) {
            if (args[i].equals("--port")) EconomyTest.port = Integer.parseInt(args[++i]);
            else if (args[i].equals("--account")) account = args[++i];
            else if (args[i].equals("--character")) character = Integer.parseInt(args[++i]);
            else if (args[i].equals("--steps")) steps = args[++i];
            else if (args[i].equals("--equip")) equip = args[++i];
            else if (args[i].equals("--db")) dbDir = args[++i];
            else if (args[i].equals("--password-file")) EconomyTest.password = dfhost.webgate.AccountWeb.Options.readSecret(new java.io.File(args[++i]));   // [drawn weapon 2026-11-01]
        }
        EconomyTest.loadResourceTree();
        table = ProxyTable.loadDefault();
        msgs = new Msgs(new ProxyCodec(table));
        EconomyTest.table = table;
        EconomyTest.msgs = msgs;
        EconomyTest.t0 = System.currentTimeMillis();
        EconomyTest.LOGGED.add(P_IKW);
        C c = new C();
        c.account = account; c.lobbyM = character;
        if (!enter(c)) return;
        for (String stp : EconomyTest.splitSteps(steps)) {
            out.println();
            out.println(ts() + " ===== step " + stp);
            String arg = stp.indexOf(':') > 0 ? stp.substring(stp.indexOf(':') + 1) : "";
            String name = stp.indexOf(':') > 0 ? stp.substring(0, stp.indexOf(':')) : stp;
            if (name.equals("gm")) { EconomyTest.skillSetAll(c, 100f); hold(c, 2000); EconomyTest.equip(c, equip); hold(c, 4000); EconomyTest.printInv(c); }
            else if (name.equals("equip")) { EconomyTest.equip(c, arg); hold(c, 4000); EconomyTest.printInv(c); }
            else if (name.equals("skilladd")) { EconomyTest.skillAdd(c, arg, 100f); hold(c, 3000); }
            else if (name.equals("tp")) { float[] p = EconomyTest.vec(arg); teleport(c, p); }
            else if (name.equals("walk")) { float[] p = EconomyTest.vec(arg); c.x = p[0]; c.y = p[1]; c.z = p[2]; hold(c, 3000); }
            else if (name.equals("wait")) hold(c, (long) (Float.parseFloat(arg) * 1000));
            else if (name.equals("inv")) EconomyTest.printInv(c);
            else if (name.equals("objs")) EconomyTest.dumpObjs(c, arg.length() == 0 ? -1 : Integer.parseInt(arg));
            else if (name.equals("me")) printMe(c);
            else if (name.equals("cfg")) { String[] p = arg.split(":"); config(c, Integer.parseInt(p[0]), Boolean.parseBoolean(p[1])); hold(c, 1500); }
            else if (name.equals("act")) { action(c, Integer.parseInt(arg)); hold(c, 3000); printMe(c); }
            else if (name.equals("release")) release(c, arg.length() == 0 ? -1 : Double.parseDouble(arg));
            else if (name.equals("downwait")) downWait(c, arg.length() == 0 ? 180 : Integer.parseInt(arg));
            else if (name.equals("say")) say(c, arg);   // [gank 2] a chat line, e.g. say:!recall release (the New UI's release request)
            else if (name.equals("respawn")) waitRespawn(c, arg.length() == 0 ? 60 : Integer.parseInt(arg));
            else if (name.equals("corpse")) openCorpse(c);
            else if (name.equals("loot")) loot(c);
            else if (name.equals("bind")) bind(c, arg);
            else if (name.equals("setbind")) setBind(c, EconomyTest.vec(arg.replace('/', ',')));
            else if (name.equals("recall")) recall(c, arg.length() == 0 ? 60 : Integer.parseInt(arg));
            else if (name.equals("summon")) summon(c);
            else if (name.equals("use")) useItem(c, arg);   // [deployables 2026-11-01] use:r_Camp Fire Item
            else if (name.equals("mount")) mount(c, true);
            else if (name.equals("dismount")) mount(c, false);
            else if (name.equals("ride")) { String[] p = arg.split("/"); ride(c, Float.parseFloat(p[0]), Float.parseFloat(p[1]), Float.parseFloat(p[2])); }
            else if (name.equals("quit")) { out.println(ts() + " closing the socket (disconnect without logout)"); c.login.c.close(); c.closed = true; }
            else if (name.equals("relog")) c = relog(c, arg.length() == 0 ? 70 : Integer.parseInt(arg), false);
            else if (name.equals("relogfast")) c = relog(c, arg.length() == 0 ? 5 : Integer.parseInt(arg), true);
            else if (name.equals("dump")) dump(c);
            // [inventory clear 2026-10-22, notes/inventory_clear_fix.md] big backpacks and the GM clear commands
            else if (name.equals("equipn")) { int k = arg.indexOf(':'); int n = Integer.parseInt(arg.substring(0, k)); String one = arg.substring(k + 1);
                StringBuilder l = new StringBuilder(); for (int i = 0; i < n; i++) l.append(i == 0 ? "" : ";").append(one);
                EconomyTest.equip(c, l.toString()); hold(c, 15000); invCount(c, "after equipn " + n + " x " + one); }
            else if (name.equals("invcount")) invCount(c, arg);
            else if (name.equals("wear")) wear(c, arg);
            else if (name.equals("bpclear")) { inventoryOp(c, 1); hold(c, 8000); invCount(c, "after /inventory_backpack_clear"); }
            else if (name.equals("invclear")) { inventoryOp(c, 2); hold(c, 8000); invCount(c, "after /inventory_clear"); }
            else if (name.equals("gmclear")) { gmClearItems(c, arg); hold(c, 10000); invCount(c, "after /gm_clearitems " + arg); }
            // [revive fix 2026-10-23, notes/revive_fix.md] revive another (knocked-down) player, logout with the 11023 / 11024 handshake
            else if (name.equals("revive")) revive(c, arg.length() == 0 ? 40 : Integer.parseInt(arg));
            else if (name.equals("logout")) logout(c, arg.length() == 0 ? 30 : Integer.parseInt(arg));
            else if (name.equals("waitlife")) waitLife(c, arg);
            // [drawn weapon 2026-11-01] draw the backpack / paperdoll r_Leafblade, swing (s_Swords) and say whether the server took it
            else if (name.equals("wield")) wield(c);
            else if (name.equals("draw")) skill(c, "s_Unsheathe Object");
            else if (name.equals("swing")) swing(c, arg.length() == 0 ? "s_Swords" : arg);
            else out.println("unknown step " + stp);
        }
        out.println();
        out.println(ts() + " ===== end; received " + c.got);
        out.println(ts() + " events: ");
        for (S s : state.values()) for (String e : s.events) out.println("   " + e);
        if (!c.closed) c.login.c.close();
    }

    // ================================================================== [drawn weapon 2026-11-01] wield / draw / swing

    static int swingsAccepted, swingsRefused;

    /** 4617 cgs (ConfigType 0) of a named skill from the client's skill object to the player object, as a key press. */
    static void skill(C c, String name) throws Exception {
        Integer id = EconomyTest.skillIds.get(name);
        if (id == null) { out.println(ts() + " unknown skill " + name); return; }
        Object cgs = msgs.create(P_CGS, EconomyTest.src(c, id), EconomyTest.serverGuid(c, c.playerObj));
        msgs.set(cgs, "ConfigType", 0);
        msgs.set(cgs, "hQ", ++c.hq);
        msgs.set(cgs, "SkillType", id);
        EconomyTest.send(c, cgs);
        event(c, "SKILL " + name + " -> 4617 cgs to the player object");
        hold(c, 2500);
    }

    /** The character's r_Leafblade (added by /equip when there is none) into the weapon hand, then s_Unsheathe Object. */
    static void wield(C c) throws Exception {
        Obj blade = null;
        for (Obj o : c.objs.values()) if (Guid.os(o.guid) == c.characterId && o.type == 30 && o.res == EconomyTest.res("r_Leafblade")) blade = o;
        if (blade == null) { EconomyTest.equip(c, "r_Leafblade:1"); hold(c, 4000); }
        for (Obj o : c.objs.values()) if (Guid.os(o.guid) == c.characterId && o.type == 30 && o.res == EconomyTest.res("r_Leafblade")) blade = o;
        if (blade == null) { event(c, "wield: no r_Leafblade"); return; }
        Obj inv = EconomyTest.first(c, 55, c.characterId);   // RecallTest.wield: the blade's container and the paperdoll from the inventory
        if (inv == null) { event(c, "wield: no inventory object"); return; }
        long paperdoll = 0;
        for (Map.Entry<String, String> e : inv.attrs.entrySet())
            if (e.getKey().startsWith("cdp#") && e.getValue().contains("dzG=3,")) { List<Long> g = EconomyTest.guidsIn(e.getValue()); paperdoll = Guid.make(c.node, Guid.os(g.get(0)), Guid.obj(g.get(0))); }
        EconomyTest.moveItem(c, EconomyTest.serverGuid(c, c.playerObj), blade, EconomyTest.rootContainer(c, inv), paperdoll, inv.guid, 0);
        hold(c, 2500);
        skill(c, "s_Unsheathe Object");
    }

    /** A swing as the real client sends it (cgs + es hR=5, TwoPlayerTest.swingAt); REFUSED when the server answers with a 4628
     *  ikw for that skill (startSkill "... is disabled" on the GameLogic), ACCEPTED otherwise. */
    static void swing(C c, String name) throws Exception {
        Integer id = EconomyTest.skillIds.get(name);
        if (id == null) { out.println(ts() + " unknown skill " + name); return; }
        EconomyTest.LOGGED.add(P_ES);
        int a0 = c.answers.size();
        long src = EconomyTest.src(c, id), dst = EconomyTest.serverGuid(c, c.playerObj);
        int hq = ++c.hq;
        Object cgs = msgs.create(P_CGS, src, dst);
        msgs.set(cgs, "ConfigType", 0); msgs.set(cgs, "hQ", hq); msgs.set(cgs, "SkillType", id);
        EconomyTest.send(c, cgs);
        hold(c, 500);
        Object es = msgs.create(P_ES, src, dst);
        msgs.set(es, "hQ", hq); msgs.set(es, "hR", 5); msgs.set(es, "SkillType", id); msgs.set(es, "hS", Boolean.TRUE);
        msgs.set(es, "Position", new spenefett.util.SFVector3(c.x, c.y + 1.0f, c.z));
        java.lang.reflect.Constructor<?> jc = Class.forName("jei").getDeclaredConstructor(float.class, float.class, float.class, float.class);
        jc.setAccessible(true);
        msgs.set(es, "Rotation", jc.newInstance(0f, 0f, 0f, 1f));
        msgs.set(es, "hT", Double.valueOf(0.5));
        EconomyTest.send(c, es);
        hold(c, 2500);
        int states = 0, refusals = 0;
        for (int i = a0; i < c.answers.size(); i++) {
            Object a = c.answers.get(i);
            int t = msgs.codec().classOf(a).id;
            String d = msgs.describe(a);
            if (!d.contains(String.valueOf(id))) continue;
            if (t == P_ES) states++;
            if (t == P_IKW) refusals++;
        }
        boolean ok = refusals == 0;   // a refused start answers 4628 ikw at once (startSkill "... is disabled"); a taken melee swing need not answer with es
        if (ok) swingsAccepted++; else swingsRefused++;
        event(c, "RESULT swing " + name + " hQ " + hq + ": " + states + " es state(s), " + refusals + " ikw -> " + (ok ? "ACCEPTED" : "REFUSED")
                + " (accepted " + swingsAccepted + ", refused " + swingsRefused + ")");
    }

    static boolean enter(C c) throws Exception {
        boolean ok = EconomyTest.enter(c);
        if (ok) { S s = st(c); s.streamOn = true; event(c, "entered world M=" + c.characterId + String.format(" at [%.1f,%.1f,%.1f]", c.x, c.y, c.z)); watch(c, c.playerObj); printMe(c); }
        return ok;
    }

    static void event(C c, String e) { String l = ts() + " [" + c.account + "] " + e; st(c).events.add(l); out.println(l + "   <== EVENT"); }

    // ================================================================== receive loop

    /** [gank 2, 2026-10-23] a chat line in the area channel (2316 cmt to the chat server (101,8,6)), as ChatCmdTest.say; the
     *  answers arrive through this simulator's own receive loop (hold). */
    static void say(C c, String text) throws Exception {
        java.lang.reflect.Constructor<?> k = Class.forName("cmt").getDeclaredConstructor();
        k.setAccessible(true);
        Object cmt = msgs.create(msgs.codec().classOf(k.newInstance()).id, Guid.make(c.node, 21, 6), Guid.make(101, 8, 6));
        msgs.set(cmt, "dNi", 1);
        msgs.set(cmt, "dNk", text);
        EconomyTest.send(c, cmt);
        event(c, "SAY '" + text + "' -> 2316 cmt to the chat server (101,8,6)");
        hold(c, 1500);
    }

    static void hold(C c, long ms) throws Exception {
        long end = System.currentTimeMillis() + ms, next = 0;
        while (System.currentTimeMillis() < end && !c.closed) {
            long now = System.currentTimeMillis();
            if (now >= next) { next = now + 100; sendPos(c); }
            drain(c, 10);
        }
        diffWatched(c);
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
            if (!c.closed) { out.println(ts() + " server closed the connection"); c.closed = true; }
        } catch (java.net.SocketException e) {
            if (!c.closed) { out.println(ts() + " socket: " + e); c.closed = true; }
        }
    }

    static void mine(C c, Record r) throws Exception {
        S s = st(c);
        switch (r.type) {
            case P_IBS: {
                Object m = msgs.decode(r.type, r.payload, r.src, r.dst);
                spenefett.util.SFVector3 p = (spenefett.util.SFVector3) msgs.get(m, "aCl");
                s.entries++;
                s.lastIbsAt = System.currentTimeMillis();
                s.lastIbsPos = new float[] { p.x, p.y, p.z };
                c.session = r.src;
                c.x = p.x; c.y = p.y; c.z = p.z;
                event(c, String.format("11035 ibs %s -> %s new position [%.1f,%.1f,%.1f] iIT=%s; answering 414 fxc", Guid.str(r.src), Guid.str(r.dst), p.x, p.y, p.z, msgs.get(m, "iIT")));
                EconomyTest.send(c, msgs.create(P_FXC, c.systemOs, c.session));
                break;
            }
            case P_DFU: {
                s.lastDfuAt = System.currentTimeMillis();
                event(c, "11027 dfu from " + Guid.str(r.src) + "; answering 416 ffx");
                EconomyTest.send(c, msgs.create(P_FFX, c.systemOs, r.src));
                s.streamOn = true;
                if (s.deaths > s.respawns) s.respawns++;
                break;
            }
            case P_EAC: {
                Object m = msgs.decode(r.type, r.payload, r.src, r.dst);
                int faw = msgs.getInt(m, "faw");
                if (faw == 1) {
                    s.deaths++; s.streamOn = false;
                    if (s.knockAt > 0) event(c, String.format("DEATH %.1f s after the knockdown", (System.currentTimeMillis() - s.knockAt) / 1000.0));
                }
                event(c, "11037 eac faw=" + faw + (faw == 1 ? " (died: death screen, cgk bPZ)" : faw == 2 ? " (left monster play)" : faw == 3 ? " (back in the world, cgk bQa)" : ""));
                break;
            }
            case P_GMW: {
                Object m = msgs.decode(r.type, r.payload, r.src, r.dst);
                double huh = ((Number) msgs.get(m, "huh")).doubleValue(), hui = ((Number) msgs.get(m, "hui")).doubleValue();
                // hnd.D(d2): huh = now + gank duration (the automatic death), hui = now + release delay (the earliest "die"
                // key, jhk.java:635; game 30 s, DfGank -Ddfhost.gank.releaseSeconds). The simulator does not know the server
                // clock, so the delay comes from -Ddeath.releaseSeconds (default 3, the DfGank default) and the duration from
                // huh - hui + that delay.
                double rel = Double.parseDouble(System.getProperty("death.releaseSeconds", "3"));
                s.knockAt = System.currentTimeMillis();
                s.releaseLen = rel;
                s.gankLen = huh - hui + rel;
                s.gankUntil = s.knockAt + rel * 1000 + 500;
                event(c, String.format("11041 gmw knocked down (gank mode): huh=%.1f (gank mode ends, automatic death) hui=%.1f (release allowed); huh-hui=%.1f s -> down %.1f s, release after %.1f s (assumed)", huh, hui, huh - hui, s.gankLen, rel));
                break;
            }
            case P_FPR: {
                Object m = msgs.decode(r.type, r.payload, r.src, r.dst);
                int cpo = msgs.getInt(m, "cPO");
                long fv = msgs.getGuid(m, "fv"), cbh = msgs.getGuid(m, "cBh");
                if (cpo == 8) { s.mounted = true; s.mountObj = clientGuid(c, fv); s.mountMesh = clientGuid(c, cbh); }
                if (cpo == 9) s.mounted = false;
                event(c, "5121 fpr " + msgs.describe(m) + (cpo == 8 ? " (attached: mounted)" : cpo == 9 ? " (detached: dismounted)" : ""));
                // the client's controller manager confirms every controller change (ltk.LN, ltk.java:537-542); until it does, the
                // server's bkw keeps cBk set and queues the next change (bkw.java:237-245) - without this the dismount never arrives
                Object bte = msgs.create(P_BTE, r.dst, EconomyTest.serverGuid(c, c.playerObj));
                msgs.set(bte, "cPN", Boolean.TRUE);
                msgs.set(bte, "cPO", cpo);
                EconomyTest.send(c, bte);
                // the client owns its object state: on a mount it switches its posture to "PostureMode Mounted" and reports it with
                // 11010 arj (drx.b(keb,true), drx.java:1056-1070); bkw ignores every 20482 gbk while the rider's posture is neither
                // Attached nor Mounted (keb.QI, bkw.java:377-383). Off with -Ddeath.posture=false to reproduce the stuck mount.
                if (POSTURE && (cpo == 8 || cpo == 9)) posture(c, cpo == 8 ? 4 : 6);
                break;
            }
            case P_GIV: {   // [revive fix] confirmation dialog (18179): log it; revive dialogs answered per -Ddeath.dialog=accept|decline|none
                Object m = msgs.decode(r.type, r.payload, r.src, r.dst);
                Object hpu = msgs.get(m, "hpu");
                String caption = "?", buttons = "?";
                spenefett.util.SFGUID abu = null;
                try {
                    java.lang.reflect.Field f = hpu.getClass().getField("Caption"); caption = String.valueOf(f.get(hpu));
                    f = hpu.getClass().getField("bng"); buttons = java.util.Arrays.toString((String[]) f.get(hpu));
                    java.lang.reflect.Field fa = hpu.getClass().getSuperclass().getField("abu");
                    abu = (spenefett.util.SFGUID) fa.get(hpu);
                } catch (Exception e) { caption = "(" + e + ")"; }
                s.dialogs++;
                event(c, "18179 giv DIALOG '" + caption + "' buttons " + buttons + " from " + Guid.str(r.src) + " to " + Guid.str(r.dst));
                String how = System.getProperty("death.dialog", "accept");
                if (how.equals("none") || !caption.contains("revival")) break;
                int button = how.equals("decline") ? 1 : 0;
                Object hzt = msgs.create(P_HZT, r.dst, r.src);
                Class<?> dyzc = Class.forName("dyz");
                Object dyz = dyzc.getConstructor(spenefett.util.SFGUID.class, int.class).newInstance(abu, button);
                msgs.set(hzt, "dAn", dyz);
                EconomyTest.send(c, hzt);
                event(c, "18180 hzt answered " + (button == 0 ? "ACCEPT" : "DECLINE") + " -> " + Guid.str(r.src));
                break;
            }
            case P_ES: case P_AOW: {   // [revive fix] skill state / skill answer of the revive skill
                Object m = msgs.decode(r.type, r.payload, r.src, r.dst);
                Integer rid = EconomyTest.skillIds.get("s_Revive");
                if (rid != null && msgs.getInt(m, "SkillType") == rid) event(c, (r.type == P_ES ? "4620 es " : "4618 aow ") + msgs.describe(m) + (r.type == P_ES && msgs.getInt(m, "hR") == 0 ? " = skill state IDLE: the revive skill ended, reviver free" : ""));
                break;
            }
            case P_WRL: {   // [revive fix] logout answer 11024 wr
                Object m = msgs.decode(r.type, r.payload, r.src, r.dst);
                s.logoutAnswer = System.currentTimeMillis();
                event(c, "11024 wr (logout answer) Vv=" + msgs.get(m, "Vv") + " from " + Guid.str(r.src));
                break;
            }
            case P_FJO: {
                Object m = msgs.decode(r.type, r.payload, r.src, r.dst);
                event(c, "265 fjo (login refused) " + msgs.describe(m));
                break;
            }
            case P_CZB: {
                Object m = msgs.decode(r.type, r.payload, r.src, r.dst);
                event(c, "17410 czb (bindstone answer) " + msgs.describe(m));
                break;
            }
            case P_BRV: {
                Object m = msgs.decode(r.type, r.payload, r.src, r.dst);
                int act = msgs.getInt(m, "aGI");
                long bT = msgs.getGuid(m, "bT");
                if (act == 1) {
                    int type = msgs.getInt(m, "ObjectType"), res = msgs.getInt(m, "aJE");
                    String rn = EconomyTest.rn(res);
                    if (rn.toLowerCase().contains("corpse") || rn.toLowerCase().contains("bluetail") || rn.toLowerCase().contains("gankable")
                            || rn.toLowerCase().contains("bindstone") || type == 114 && Guid.os(bT) == c.characterId)
                        event(c, "brv CREATE " + Guid.str(bT) + " ObjectType " + type + " " + rn);
                    if (Guid.os(bT) == c.characterId && type == 13 && (c.meshObj == 0 || !c.objs.containsKey(c.meshObj) || c.meshObj == bT)) {
                        if (c.meshObj != bT) event(c, "own mesh is now " + Guid.str(bT) + " (was " + Guid.str(c.meshObj) + ")");
                        c.meshObj = bT;
                    }
                } else if (act == 2) {
                    long k = Guid.node(bT) != c.node ? Guid.make(c.node, Guid.os(bT), Guid.obj(bT)) : bT;
                    if (k == c.meshObj) event(c, "own mesh " + Guid.str(k) + " removed");
                    if (k == c.playerObj) event(c, "own player object removed");
                    if (k == s.mountObj || k == s.mountMesh) event(c, "mount object " + Guid.str(k) + " removed");
                }
                break;
            }
            default:
                break;
        }
    }

    static final boolean POSTURE = !"false".equals(System.getProperty("death.posture"));

    /** 11010 arj{aYI keb (default state with PostureMode = posture: 4 Mounted, 6 Standing), aYJ 6 direction flags} to the player object. */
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
        out.println(ts() + " STATE: 11010 arj PostureMode " + (posture == 4 ? "Mounted" : posture == 6 ? "Standing" : String.valueOf(posture)));
    }

    static long clientGuid(C c, long g) { return g == 0 ? 0 : Guid.make(c.node, Guid.os(g), Guid.obj(g)); }

    static void watch(C c, long g) {
        if (g == 0) return;
        Obj o = c.objs.get(g);
        st(c).watched.put(g, o == null ? new TreeMap<String, String>() : new TreeMap<String, String>(o.attrs));
    }

    /** Prints attribute changes of the watched objects (own player object, mount, corpse) since the last call. */
    static void diffWatched(C c) {
        S s = st(c);
        for (Map.Entry<Long, Map<String, String>> e : s.watched.entrySet()) {
            Obj o = c.objs.get(e.getKey());
            if (o == null) continue;
            Map<String, String> prev = e.getValue();
            for (Map.Entry<String, String> a : o.attrs.entrySet()) {
                String old = prev.get(a.getKey());
                if (a.getValue().equals(old)) continue;
                String k = a.getKey();
                if (k.endsWith("#352")) {
                    float h = firstFloat(a.getValue());
                    if (!Float.isNaN(h) && !Float.isNaN(s.health) && Math.abs(h - s.health) < 1f && h > 0) continue;   // regeneration noise
                    out.println(ts() + "   HEALTH " + (Float.isNaN(s.health) ? "?" : String.valueOf(s.health)) + " -> " + h + " (" + Guid.str(o.guid) + ")");
                    s.health = h;
                } else if (k.endsWith("#400") || k.endsWith("#384") || k.endsWith("#1504")) {
                    // stamina / mana / ... changes: too chatty
                } else {
                    String v = a.getValue();
                    out.println(ts() + "   ATTR " + Guid.str(o.guid) + " type " + o.type + " " + k + " = " + (v.length() > 220 ? v.substring(0, 220) + "..." : v));
                }
                prev.put(k, a.getValue());
            }
        }
    }

    static float firstFloat(String s) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("=(-?\\d+\\.\\d+(E-?\\d+)?)").matcher(s);
        return m.find() ? Float.parseFloat(m.group(1)) : Float.NaN;
    }

    static void printMe(C c) {
        Obj p = c.objs.get(c.playerObj), m = c.objs.get(c.meshObj);
        out.println(ts() + " ME: player " + (p == null ? "-" : p.label()) + ", mesh " + (m == null ? "- " + Guid.str(c.meshObj) : m.label())
                + String.format(", pos [%.1f,%.1f,%.1f], health %s, mounted %s", c.x, c.y, c.z, st(c).health, st(c).mounted));
    }

    /** Position stream: 20483 exx normally, 20482 gbk while mounted (ltk.java:102-118, 196-205), both to the player object. */
    static void sendPos(C c) throws Exception {
        S s = st(c);
        if (c.closed || c.playerObj == 0 || !s.streamOn) return;
        long dst = EconomyTest.serverGuid(c, c.playerObj);
        long src = Guid.make(c.node, c.characterId, 1000004);
        Object pm = msgs.create(s.mounted ? P_GBK : P_EXX, src, dst);
        Class<?> mqClass = Class.forName("mq");
        java.lang.reflect.Constructor<?> ctor = mqClass.getDeclaredConstructor(int.class, int.class, int.class, int.class, float.class, float.class, float.class, float.class, boolean.class);
        ctor.setAccessible(true);
        float half = c.yaw / 2;
        Object mq = ctor.newInstance(c.step++, (int) (c.x * 65536f), (int) (c.y * 65536f), (int) (c.z * 65536f), 0f, (float) Math.sin(half), 0f, (float) Math.cos(half), false);
        msgs.set(pm, "aQa", mq);
        EconomyTest.send(c, pm);
    }

    // ================================================================== GM commands

    static void teleport(C c, float[] p) throws Exception {
        Object gnw = msgs.create(1352, EconomyTest.proxyGuid(c), EconomyTest.serverGuid(c, c.playerObj));
        msgs.set(gnw, "FO", 6);
        msgs.set(gnw, "hwl", Boolean.TRUE);
        msgs.set(gnw, "Position", new spenefett.util.SFVector3(p[0], p[1], p[2]));
        EconomyTest.send(c, gnw);
        out.println(ts() + String.format(" GM /gm_quick_teleport_to_position \"[%.1f, %.1f, %.1f]\" -> 16645 gnw FO 6", p[0], p[1], p[2]));
        c.x = p[0]; c.y = p[1]; c.z = p[2];
        hold(c, 4000);
    }

    /** /config_* (hba.a(int, Object[]), hba.java:1025-1040): 16648 fff{ConfigType, aS} to the player object. */
    static void config(C c, int type, boolean v) throws Exception {
        Object fff = msgs.create(P_FFF, EconomyTest.proxyGuid(c), EconomyTest.serverGuid(c, c.playerObj));
        msgs.set(fff, "ConfigType", type);
        msgs.set(fff, "aS", v);
        EconomyTest.send(c, fff);
        out.println(ts() + " GM /config (16648 fff ConfigType " + type + " = " + v + ")");
    }

    /** /action_* (hba.b(int, Object[]), hba.java:1746-1760): 16641 lgn{mL} to the player object (beo.a(lgn), beo.java:1485+). */
    static void action(C c, int ml) throws Exception {
        Object lgn = msgs.create(P_LGN, EconomyTest.proxyGuid(c), EconomyTest.serverGuid(c, c.playerObj));
        msgs.set(lgn, "mL", ml);
        EconomyTest.send(c, lgn);
        out.println(ts() + " GM /action (16641 lgn mL " + ml + (ml == 1 ? " commit suicide" : ml == 4 ? " gank" : ml == 10 ? " revive" : "") + ")");
    }

    // ================================================================== inventory clear [inventory clear 2026-10-22]

    /** /inventory_backpack_clear (op 1) and /inventory_clear (op 2): dra.asT / asU -> 11078 bc{bJ = 7976 wf{FO op, bu -1}} to Ix. */
    static void inventoryOp(C c, int op) throws Exception {
        Object wf = msgs.create(P_WF, EconomyTest.proxyGuid(c), EconomyTest.serverGuid(c, c.playerObj));
        msgs.set(wf, "FO", op);
        msgs.set(wf, "bu", -1);
        Object bc = msgs.create(EconomyTest.P_BC, EconomyTest.proxyGuid(c), EconomyTest.serverGuid(c, c.playerObj));
        msgs.set(bc, "bJ", wf);
        EconomyTest.send(c, bc);
        out.println(ts() + " GM " + (op == 1 ? "/inventory_backpack_clear" : op == 2 ? "/inventory_clear" : "inventory op " + op) + " -> 11078 bc{7976 wf FO " + op + "}");
    }

    /** /gm_clearitems First Last: hba.aN (hba.java:1668-1673) -> 16645 gnw{FO 24, cV "First Last"} to Ix. */
    static void gmClearItems(C c, String name) throws Exception {
        Object gnw = msgs.create(EconomyTest.P_GNW, EconomyTest.proxyGuid(c), EconomyTest.serverGuid(c, c.playerObj));
        msgs.set(gnw, "FO", 24);
        msgs.set(gnw, "cV", name.trim());
        EconomyTest.send(c, gnw);
        out.println(ts() + " GM /gm_clearitems " + name + " -> 16645 gnw FO 24");
    }

    /** Moves the first backpack item of a resource into the paperdoll container (as EconomyTest.harvest equips its axe). */
    static void wear(C c, String resName) throws Exception {
        Obj item = null;
        for (Obj o : c.objs.values()) if (Guid.os(o.guid) == c.characterId && o.type == 30 && o.res == EconomyTest.res(resName.trim())) { item = o; break; }
        if (item == null) { out.println(ts() + " WEAR: no " + resName + " in the backpack"); return; }
        Obj inv = EconomyTest.first(c, 55, c.characterId);
        long paperdoll = 0;
        for (Map.Entry<String, String> e : inv.attrs.entrySet()) if (e.getKey().startsWith("cdp#") && e.getValue().contains("dzG=3,")) { List<Long> g = EconomyTest.guidsIn(e.getValue()); paperdoll = Guid.make(c.node, Guid.os(g.get(0)), Guid.obj(g.get(0))); }
        EconomyTest.moveItem(c, EconomyTest.serverGuid(c, c.playerObj), item, EconomyTest.rootContainer(c, inv), paperdoll, inv.guid, 0);
        Object hqm = EconomyTest.awaitAnswer(c, P_HQM, 5000);
        hold(c, 1500);
        out.println(ts() + " WEAR " + item.label() + " -> paperdoll " + Guid.str(paperdoll) + ": " + (hqm == null ? "NO ANSWER" : msgs.describe(hqm)) + " parent now " + item.attrs.get("parent"));
    }

    /** Items of the character's space in view (type 30), not in the bank and not in the corpse, counted by resource. */
    static void invCount(C c, String why) {
        java.util.Set<Long> inCorpse = new java.util.HashSet<Long>();
        for (Obj o : corpseItems(c)) inCorpse.add(o.guid);
        Map<String, int[]> n = new java.util.TreeMap<String, int[]>();
        int total = 0;
        for (Obj o : c.objs.values()) {
            if (Guid.os(o.guid) != c.characterId || o.type != 30 || EconomyTest.inBank(c, o) || inCorpse.contains(o.guid)) continue;
            String k = EconomyTest.rn(o.res);
            int[] v = n.get(k); if (v == null) { v = new int[2]; n.put(k, v); }
            v[0]++; v[1] += Math.max(o.qty, 0); total++;
        }
        StringBuilder sb = new StringBuilder(ts() + " INVCOUNT " + why + ": " + total + " item object(s)");
        for (Map.Entry<String, int[]> e : n.entrySet()) sb.append("\n     ").append(e.getKey()).append(": ").append(e.getValue()[0]).append(" item(s), quantity ").append(e.getValue()[1]);
        out.println(sb);
    }

    // ================================================================== death

    /** The knocked-down player's "die" key once the gank timer allows it: 11042 ary from the client system space to the session (cgk.KI, jhk.java:635-640). */
    static void release(C c, double afterSeconds) throws Exception {
        S s = st(c);
        long until = System.currentTimeMillis() + 45000;
        while (s.gankUntil < 0 && System.currentTimeMillis() < until) hold(c, 500);
        if (s.gankUntil >= 0 && afterSeconds >= 0) s.gankUntil = s.knockAt + afterSeconds * 1000;
        if (s.gankUntil < 0) { out.println(ts() + " RELEASE: never knocked down (no 11041 gmw) - sending 11042 anyway"); }
        else if (System.currentTimeMillis() < s.gankUntil) { out.println(ts() + String.format(" RELEASE: waiting %.1f s for the gank timer", (s.gankUntil - System.currentTimeMillis()) / 1000.0)); hold(c, (long) (s.gankUntil - System.currentTimeMillis())); }
        Object ary = msgs.create(P_ARY, c.systemOs, c.session);
        EconomyTest.send(c, ary);
        event(c, "RELEASE: 11042 ary " + Guid.str(c.systemOs) + " -> " + Guid.str(c.session));
        hold(c, 3000);
    }

    /** [gank timer 2026-10-22] stay knocked down and wait (max secs) for the automatic death (11037 eac faw 1) */
    static void downWait(C c, int secs) throws Exception {
        S s = st(c);
        long until = System.currentTimeMillis() + 45000;
        while (s.knockAt < 0 && System.currentTimeMillis() < until) hold(c, 500);
        int deaths = s.deaths;
        until = System.currentTimeMillis() + secs * 1000L;
        while (s.deaths == deaths && System.currentTimeMillis() < until) hold(c, 250);
        double took = (System.currentTimeMillis() - s.knockAt) / 1000.0;
        out.println(ts() + String.format(" DOWNWAIT: %s %.1f s after the knockdown (11041 said %.1f s)", s.deaths > deaths ? "died" : "STILL DOWN", took, s.gankLen));
        event(c, String.format("DOWNWAIT %s after %.1f s (expected %.1f s)", s.deaths > deaths ? "PASS automatic death" : "FAIL no death", took, s.gankLen));
    }

    static void waitRespawn(C c, int secs) throws Exception {
        S s = st(c);
        long until = System.currentTimeMillis() + secs * 1000L;
        while (s.respawns < s.deaths && System.currentTimeMillis() < until) hold(c, 500);
        hold(c, 3000);
        out.println(ts() + " RESPAWN: deaths " + s.deaths + ", respawns " + s.respawns + String.format(", position [%.1f,%.1f,%.1f]", c.x, c.y, c.z) + " -> " + (s.deaths > 0 && s.respawns == s.deaths ? "PASS" : "FAIL"));
        printMe(c);
    }

    static Obj corpseOf(C c) {
        Obj best = null;
        for (Obj o : c.objs.values()) for (String v : o.attrs.values()) if (v.contains("rests in peace")) { if (best == null || o.guid > best.guid) best = o; break; }
        return best;
    }

    static Obj corpse;

    /** Items whose container (gpo Mc on an inventory object) lies in the corpse's object space: the item GUIDs keep the character's space. */
    static List<Obj> corpseItems(C c) {
        List<Obj> r = new ArrayList<Obj>();
        if (corpse == null) return r;
        // the corpse inventory (ObjectType 95 in the corpse's space) lists its items as gpo rows {GUID item, Mc container}
        java.util.Set<Long> listed = new java.util.HashSet<Long>();
        for (Obj inv : c.objs.values()) {
            if (inv.type != 95 || Guid.os(inv.guid) != Guid.os(corpse.guid)) continue;
            for (Map.Entry<String, String> e : inv.attrs.entrySet()) {
                if (!e.getKey().startsWith("gpo#")) continue;
                java.util.regex.Matcher m = java.util.regex.Pattern.compile("GUID=\\((\\d+),(\\d+),(\\d+)\\)").matcher(e.getValue());
                if (m.find()) listed.add(Guid.make(c.node, Integer.parseInt(m.group(2)), Integer.parseInt(m.group(3))));
            }
        }
        for (Obj o : c.objs.values()) {
            if (o.type != 30) continue;
            if (listed.contains(o.guid)) { r.add(o); if (!o.attrs.containsKey("parent")) o.attrs.put("parent", "corpse " + Guid.str(corpse.guid)); continue; }
            String p = o.attrs.get("parent");
            if (p == null) continue;
            List<Long> g = EconomyTest.guidsIn(p);
            if (!g.isEmpty() && Guid.os(g.get(0)) == Guid.os(corpse.guid)) r.add(o);
        }
        return r;
    }

    /** Use the corpse: s_Use Object on it (dgy.nM r_Corpses branch -> 4870 dnz -> the corpse storage session). */
    static void openCorpse(C c) throws Exception {
        corpse = corpseOf(c);
        if (corpse == null) { out.println(ts() + " CORPSE: no corpse object (display name '... rests in peace') in view - FAIL"); EconomyTest.dumpObjs(c, -1); return; }
        Obj mesh = EconomyTest.meshOf(c, corpse);
        if (mesh == null) for (Obj o : c.objs.values()) if (o.type == 13 && Guid.os(o.guid) == Guid.os(corpse.guid) && o != corpse) mesh = o;
        out.println(ts() + " CORPSE: " + corpse.label() + " mesh " + (mesh == null ? "?" : mesh.label()) + " attrs " + corpse.attrs);
        watch(c, corpse.guid);
        EconomyTest.useObject(c, corpse.guid, mesh == null ? corpse.guid : mesh.guid, corpse.res, new float[] { c.x, c.y, c.z });
        Object cmx = EconomyTest.awaitAnswer(c, P_CMX, 6000);
        hold(c, 3000);
        out.println(ts() + " CORPSE: session " + (cmx == null ? "NONE (no 4865 cmx)" : msgs.describe(cmx)));
        for (Obj o : c.objs.values()) if (Guid.os(o.guid) == Guid.os(corpse.guid)) out.println("     corpse-space object " + o.label() + " attrs " + o.attrs);
        List<Obj> items = corpseItems(c);
        if (items.size() <= 30) for (Obj o : items) out.println("     in the corpse: " + o.label() + " parent " + o.attrs.get("parent"));
        else {   // [inventory clear 2026-10-22] big corpses: a count per resource
            Map<String, int[]> n = new java.util.TreeMap<String, int[]>();
            for (Obj o : items) { String k = EconomyTest.rn(o.res); int[] v = n.get(k); if (v == null) { v = new int[2]; n.put(k, v); } v[0]++; v[1] += Math.max(o.qty, 0); }
            for (Map.Entry<String, int[]> e : n.entrySet()) out.println("     in the corpse: " + e.getKey() + " " + e.getValue()[0] + " item(s), quantity " + e.getValue()[1]);
        }
        out.println(ts() + " CORPSE: " + items.size() + " item(s) in the corpse -> " + (items.size() > 0 ? "PASS" : "FAIL"));
    }

    /** Takes every item of the open corpse into the backpack root: 7960 ctc to the corpse object (as the bank withdraw goes to the bank object). */
    static void loot(C c) throws Exception {
        if (corpse == null) corpse = corpseOf(c);
        if (corpse == null) { out.println(ts() + " LOOT: no corpse"); return; }
        int cos = Guid.os(corpse.guid);
        Obj cinv = null;
        for (Obj o : c.objs.values()) if (Guid.os(o.guid) == cos && o.type == 95) cinv = o;
        long croot = cinv == null ? 0 : EconomyTest.rootContainer(c, cinv);
        Obj inv = EconomyTest.first(c, 55, c.characterId);
        long invRoot = EconomyTest.rootContainer(c, inv);
        out.println(ts() + " LOOT: corpse inventory " + EconomyTest.lab(cinv) + " root " + Guid.str(croot) + "; backpack root " + Guid.str(invRoot));
        int ok = 0, tried = 0;
        for (Obj o : corpseItems(c)) {
            tried++;
            String parent = o.attrs.get("parent");
            long src = croot;
            if (parent != null) { List<Long> g = EconomyTest.guidsIn(parent); if (!g.isEmpty()) src = clientGuid(c, g.get(0)); }
            EconomyTest.moveItem(c, EconomyTest.serverGuid(c, corpse.guid), o, src, invRoot, inv.guid, 0);
            Object hqm = EconomyTest.awaitAnswer(c, P_HQM, 5000);
            hold(c, 800);
            boolean good = hqm != null && Boolean.TRUE.equals(msgs.get(hqm, "eAN"));
            if (good) ok++;
            out.println(ts() + " LOOT " + o.label() + ": " + (hqm == null ? "NO 7961 ANSWER" : msgs.describe(hqm)) + " -> " + (good ? "PASS" : "FAIL"));
        }
        out.println(ts() + " LOOT: " + ok + "/" + tried + " items taken");
        EconomyTest.printInv(c);
    }

    // ================================================================== bindstones

    static Obj nearestNamed(C c, String needle) {
        Obj best = null;
        for (Obj o : c.objs.values()) {
            String rn = EconomyTest.rn(o.res).toLowerCase();
            boolean hit = rn.contains(needle);
            if (!hit) for (String v : o.attrs.values()) if (v.toLowerCase().contains(needle)) { hit = true; break; }
            if (hit && best == null) best = o;
        }
        return best;
    }

    static void bind(C c, String arg) throws Exception {
        Obj bs = null;
        // ObjectType 100 SFClanStone, 101 SFChaosStone, 102 SFGreaterStone, 123 SFBindStone (kiv.kxa)
        for (Obj o : c.objs.values()) if (o.type == 100 || o.type == 101 || o.type == 102 || o.type == 123) bs = o;
        if (bs == null) { out.println(ts() + " BIND: no bindstone object in view"); return; }
        Obj mesh = EconomyTest.meshOf(c, bs);
        out.println(ts() + " BIND: " + bs.label() + " mesh " + EconomyTest.lab(mesh) + " attrs " + bs.attrs);
        EconomyTest.useObject(c, bs.guid, mesh == null ? bs.guid : mesh.guid, bs.res, new float[] { c.x, c.y, c.z });
        hold(c, 5000);
    }

    /** /action_set_bindposition "x, y, z" (hba.ak, hba.java:965-974): 1028 djh{Position} from the chat proxy to bvd.cUM. */
    static void setBind(C c, float[] p) throws Exception {
        Object djh = msgs.create(P_DJH, EconomyTest.proxyGuid(c), Guid.make(c.serverNode, 15050, 0));
        msgs.set(djh, "Position", new spenefett.util.SFVector3(p[0], p[1], p[2]));
        msgs.set(djh, "Rotation", EconomyTest.rot(0));
        EconomyTest.send(c, djh);
        out.println(ts() + String.format(" GM /action_set_bindposition \"%.1f, %.1f, %.1f\" -> 1028 djh", p[0], p[1], p[2]));
        hold(c, 3000);
    }

    /** /bindstone_recall (hba.yB(arc.aQB), hba.java:1378-1383): 4617 cgs{SkillType s_Bindstone Recall} to the player object. */
    static void recall(C c, int secs) throws Exception {
        S s = st(c);
        Integer id = EconomyTest.skillIds.get("s_Bindstone Recall");
        int entries0 = s.entries;
        Object cgs = msgs.create(P_CGS, EconomyTest.src(c, id), EconomyTest.serverGuid(c, c.playerObj));
        msgs.set(cgs, "SkillType", id);
        msgs.set(cgs, "hQ", ++c.hq);
        EconomyTest.send(c, cgs);
        float[] from = { c.x, c.y, c.z };
        out.println(ts() + " RECALL: 4617 cgs{s_Bindstone Recall " + id + "} from " + Guid.str(EconomyTest.src(c, id)));
        long until = System.currentTimeMillis() + secs * 1000L;
        while (s.entries == entries0 && System.currentTimeMillis() < until) hold(c, 500);
        hold(c, 4000);
        out.println(ts() + String.format(" RECALL: [%.1f,%.1f,%.1f] -> [%.1f,%.1f,%.1f] -> %s", from[0], from[1], from[2], c.x, c.y, c.z, s.entries > entries0 ? "PASS (11035 seen)" : "FAIL (no 11035)"));
    }

    // ================================================================== mounts

    static Obj figurine(C c) {
        for (Obj o : c.objs.values()) if (Guid.os(o.guid) == c.characterId && o.type == 30 && EconomyTest.rn(o.res).startsWith("r_Figurine")) return o;
        return null;
    }

    static int mountPick = Integer.getInteger("death.mount", 0);   // object id of the mount to use when several are in view

    static Obj mountObject(C c) {
        Obj best = null;
        int r = EconomyTest.res("r_Bluetail Runner");
        for (Obj o : c.objs.values()) if (o.res == r && o.type != 13 && o.type != 37 && (mountPick == 0 || Guid.obj(o.guid) == mountPick)) best = o;
        return best;
    }

    /** [deployables 2026-11-01] Use an inventory item by resource name (camp fire / strongbox / flag items), the same 4617 cgs
     *  s_Use Item as {@link #summon}; PASS when an object of the placed type (the name without " Item") appears. */
    static void useItem(C c, String item) throws Exception {
        Obj it = null;
        for (Obj o : c.objs.values()) if (Guid.os(o.guid) == c.characterId && o.type == 30 && EconomyTest.rn(o.res).toLowerCase().startsWith(item.toLowerCase() + "(")) it = o;
        if (it == null) { out.println(ts() + " USE: no " + item + " in the inventory - FAIL"); EconomyTest.printInv(c); return; }
        String placed = item.replaceAll("(?i) item$", "");
        int pr = EconomyTest.res(placed);
        int id = EconomyTest.skillIds.get("s_Use Item");
        Object cgs = msgs.create(P_CGS, EconomyTest.src(c, id), EconomyTest.serverGuid(c, c.playerObj));
        msgs.set(cgs, "ConfigType", 4 | 0x20);
        msgs.set(cgs, "hQ", ++c.hq);
        msgs.set(cgs, "SkillType", id);
        msgs.set(cgs, "TargetObjectGUID", it.guid);
        msgs.set(cgs, "TargetResourceType", it.res);
        msgs.set(cgs, "Position", new spenefett.util.SFVector3(c.x + 2f, c.y, c.z));
        msgs.set(cgs, "Rotation", EconomyTest.rot(c.yaw));
        msgs.set(cgs, "hT", Double.valueOf(0.5));
        EconomyTest.send(c, cgs);
        out.println(ts() + " USE: 4617 cgs{s_Use Item " + id + ", target " + it.label() + "}, expecting " + placed + " (" + pr + ")");
        Obj got = null;
        long until = System.currentTimeMillis() + 20000;
        while (got == null && System.currentTimeMillis() < until) {
            hold(c, 500);
            for (Obj o : c.objs.values()) if (o.res == pr) got = o;
        }
        out.println(ts() + " USE: placed " + EconomyTest.lab(got) + " -> " + (got != null ? "PASS" : "FAIL"));
    }

    /** Use the figurine: 4617 cgs s_Use Item {ConfigType 4|0x20: TargetObjectGUID = the figurine, Position, Rotation, hT} (cnt.java:247-262, ldl, yr.cH -> SFMountManagerServer). */
    static void summon(C c) throws Exception {
        Obj fig = figurine(c);
        if (fig == null) { out.println(ts() + " SUMMON: no figurine in the inventory - FAIL"); EconomyTest.printInv(c); return; }
        int id = EconomyTest.skillIds.get("s_Use Item");
        Object cgs = msgs.create(P_CGS, EconomyTest.src(c, id), EconomyTest.serverGuid(c, c.playerObj));
        msgs.set(cgs, "ConfigType", 4 | 0x20);
        msgs.set(cgs, "hQ", ++c.hq);
        msgs.set(cgs, "SkillType", id);
        msgs.set(cgs, "TargetObjectGUID", fig.guid);
        msgs.set(cgs, "TargetResourceType", fig.res);
        msgs.set(cgs, "Position", new spenefett.util.SFVector3(c.x + 2f, c.y, c.z));
        msgs.set(cgs, "Rotation", EconomyTest.rot(c.yaw));
        msgs.set(cgs, "hT", Double.valueOf(0.5));
        EconomyTest.send(c, cgs);
        out.println(ts() + " SUMMON: 4617 cgs{s_Use Item " + id + ", ConfigType 0x24, target " + fig.label() + "} from " + Guid.str(EconomyTest.src(c, id)));
        long until = System.currentTimeMillis() + 20000;
        while (mountObject(c) == null && System.currentTimeMillis() < until) hold(c, 500);
        hold(c, 3000);
        Obj m = mountObject(c);
        if (m != null) watch(c, m.guid);
        out.println(ts() + " SUMMON: mount " + EconomyTest.lab(m) + (m == null ? "" : " attrs " + m.attrs) + "; figurine now " + EconomyTest.lab(figurine(c)) + " -> " + (m != null ? "PASS" : "FAIL"));
    }

    /** Use the mount (s_Use Object; dgy r_Mounts branch -> 16900 zm{fw 3} -> the PSO attaches: khe 782 lcu + 5121 fpr cPO 8); the same use again detaches. */
    static void mount(C c, boolean on) throws Exception {
        S s = st(c);
        Obj m = mountObject(c);
        if (m == null) { out.println(ts() + " MOUNT: no mount object in view - FAIL"); return; }
        Obj mesh = EconomyTest.meshOf(c, m);
        if (mesh == null) for (Obj o : c.objs.values()) if (o.type == 13 && Guid.os(o.guid) == Guid.os(m.guid)) mesh = o;
        out.println(ts() + " MOUNT: " + m.label() + " mesh " + EconomyTest.lab(mesh) + (on ? " - mounting" : " - dismounting"));
        EconomyTest.useObject(c, m.guid, mesh == null ? m.guid : mesh.guid, m.res, new float[] { c.x + 2f, c.y, c.z });
        long until = System.currentTimeMillis() + 10000;
        while (s.mounted != on && System.currentTimeMillis() < until) hold(c, 300);
        hold(c, 2000);
        out.println(ts() + " MOUNT: mounted=" + s.mounted + " -> " + (s.mounted == on ? "PASS" : "FAIL"));
    }

    /** Ride: move dx, dz over s seconds while streaming 20482 gbk (or exx when not mounted). */
    static void ride(C c, float dx, float dz, float secs) throws Exception {
        S s = st(c);
        float x0 = c.x, z0 = c.z;
        int n = (int) (secs * 10);
        c.yaw = (float) Math.atan2(dx, dz);
        out.println(ts() + String.format(" RIDE: %s from [%.1f,%.1f] by (%.1f, %.1f) over %.0f s", s.mounted ? "mounted (20482 gbk)" : "on foot (20483 exx)", x0, z0, dx, dz, secs));
        for (int i = 1; i <= n && !c.closed; i++) {
            c.x = x0 + dx * i / n; c.z = z0 + dz * i / n;
            sendPos(c);
            long end = System.currentTimeMillis() + 100;
            while (System.currentTimeMillis() < end) drain(c, 10);
        }
        diffWatched(c);
        out.println(ts() + String.format(" RIDE: now at [%.1f,%.1f,%.1f]", c.x, c.y, c.z));
    }

    // ================================================================== revive [revive fix 2026-10-23, notes/revive_fix.md]

    /** The nearest other player (ObjectType 114) in view, preferring one whose mesh (type 13, same object space) is known. */
    static Obj otherPlayer(C c) {
        Obj best = null;
        for (Obj o : c.objs.values()) {
            if (o.type != 114 || Guid.os(o.guid) == c.characterId) continue;
            boolean hasMesh = false;
            for (Obj m : c.objs.values()) if (m.type == 13 && Guid.os(m.guid) == Guid.os(o.guid)) hasMesh = true;
            if (best == null || hasMesh) best = o;
            if (hasMesh) break;
        }
        return best;
    }

    static String lifeMode(Obj o) {
        if (o == null) return "?";
        for (String v : o.attrs.values()) {
            int i = v.indexOf("LifeMode='");
            if (i >= 0) { int e = v.indexOf('\'', i + 10); return e > i ? v.substring(i + 10, e) : v.substring(i + 10); }
        }
        return "?";
    }

    /** s_Revive on the nearest other player (4617 cgs, ConfigType 0x0C: TargetObjectGUID = its mesh, IU = its player object, as the
     *  real client sent it on 2026-10-23 00:04:28), then watch for secs: the target's LifeMode, the revive skill's 4618 / 4620. */
    static void revive(C c, int secs) throws Exception {
        long wait = System.currentTimeMillis() + 90000;
        Obj t = otherPlayer(c);
        while ((t == null || !lifeMode(t).contains("Gank")) && System.currentTimeMillis() < wait && !c.closed) { hold(c, 250); t = otherPlayer(c); }
        if (t == null) { out.println(ts() + " REVIVE: no other player in view - FAIL"); EconomyTest.dumpObjs(c, 114); return; }
        hold(c, Long.getLong("death.reviveDelayMs", 1500L));
        Obj mesh = null;
        for (Obj m : c.objs.values()) if (m.type == 13 && Guid.os(m.guid) == Guid.os(t.guid)) mesh = m;
        watch(c, t.guid);
        Integer id = EconomyTest.skillIds.get("s_Revive");
        Object cgs = msgs.create(P_CGS, EconomyTest.src(c, id), EconomyTest.serverGuid(c, c.playerObj));
        msgs.set(cgs, "ConfigType", 0x0C);
        msgs.set(cgs, "hQ", ++c.hq);
        msgs.set(cgs, "SkillType", id);
        msgs.set(cgs, "TargetObjectGUID", EconomyTest.serverGuid(c, mesh != null ? mesh.guid : t.guid));
        msgs.set(cgs, "IU", EconomyTest.serverGuid(c, t.guid));
        msgs.set(cgs, "hT", Double.valueOf(0.5));
        EconomyTest.send(c, cgs);
        event(c, "REVIVE: 4617 cgs{s_Revive " + id + ", ConfigType 0x0C, target " + t.label() + " mesh " + EconomyTest.lab(mesh) + "} target LifeMode " + lifeMode(t));
        long until = System.currentTimeMillis() + secs * 1000L;
        String last = lifeMode(t);
        while (System.currentTimeMillis() < until && !c.closed) {
            hold(c, 500);
            String now = lifeMode(c.objs.get(t.guid));
            if (!now.equals(last)) { event(c, "REVIVE: target LifeMode " + last + " -> " + now); last = now; }
        }
        event(c, "REVIVE: done watching, target LifeMode " + last);
    }

    /** waitlife:<text>[/secs]: wait until the own player object's LifeMode contains text (e.g. Alive). */
    static void waitLife(C c, String arg) throws Exception {
        String want = arg.contains("/") ? arg.substring(0, arg.indexOf('/')) : arg;
        int secs = arg.contains("/") ? Integer.parseInt(arg.substring(arg.indexOf('/') + 1)) : 60;
        long t0 = System.currentTimeMillis(), until = t0 + secs * 1000L;
        while (System.currentTimeMillis() < until && !c.closed && !lifeMode(c.objs.get(c.playerObj)).contains(want)) hold(c, 250);
        String lm = lifeMode(c.objs.get(c.playerObj));
        event(c, String.format("WAITLIFE %s: %s after %.1f s (want %s)", lm.contains(want) ? "PASS" : "FAIL", lm, (System.currentTimeMillis() - t0) / 1000.0, want));
        printMe(c);
    }

    /** The client's Logout: 11023 jep{ino = system space} to the LoginManager (S,8,1) (amh / lww -> cgk.adI), then wait for 11024 wr. */
    static void logout(C c, int secs) throws Exception {
        S s = st(c);
        s.logoutAnswer = 0;
        long dst = Guid.make(c.serverNode, 8, 1);
        Object jep = msgs.create(P_JEPL, c.systemOs, dst);
        msgs.set(jep, "ino", c.systemOs);
        EconomyTest.send(c, jep);
        long t0 = System.currentTimeMillis(), until = t0 + secs * 1000L;
        event(c, "LOGOUT: 11023 jep " + Guid.str(c.systemOs) + " -> " + Guid.str(dst));
        while (s.logoutAnswer == 0 && System.currentTimeMillis() < until && !c.closed) hold(c, 200);
        event(c, s.logoutAnswer > 0 ? String.format("LOGOUT PASS: 11024 wr after %.1f s", (s.logoutAnswer - t0) / 1000.0) : "LOGOUT FAIL: no 11024 wr in " + secs + " s");
        hold(c, 500);
        if (!c.closed) { c.login.c.close(); c.closed = true; }
    }

    // ================================================================== logout / relog

    static C relog(C c, int waitS, boolean expectRefusal) throws Exception {
        if (!c.closed) { out.println(ts() + " closing the socket (disconnect without logout)"); c.login.c.close(); c.closed = true; }
        float[] pos = { c.x, c.y, c.z };
        out.println(ts() + " waiting " + waitS + " s, then logging in again as M=" + c.characterId + String.format(" (last position [%.1f,%.1f,%.1f])", pos[0], pos[1], pos[2]));
        Thread.sleep(waitS * 1000L);
        C n = new C(); n.account = c.account; n.lobbyM = c.characterId;
        state.put(n, st(c));
        st(n).streamOn = true; st(n).mounted = false;
        boolean ok;
        try { ok = enter(n); } catch (Exception e) { out.println(ts() + " relog threw " + e); ok = false; }
        if (!ok) {
            event(n, "relog after " + waitS + " s REFUSED / failed (got " + n.got + ")" + (expectRefusal ? " -> PASS (expected inside the 40 s logout timer)" : " -> FAIL"));
            if (n.login != null && n.login.c != null) try { n.login.c.close(); } catch (Exception ignored) { }
            n.closed = true;
            n.x = pos[0]; n.y = pos[1]; n.z = pos[2]; n.characterId = c.characterId;
            return n;
        }
        float d = (float) Math.sqrt((n.x - pos[0]) * (n.x - pos[0]) + (n.z - pos[2]) * (n.z - pos[2]));
        event(n, String.format("relog after %d s OK at [%.1f,%.1f,%.1f], %.1f m from the last position", waitS, n.x, n.y, n.z, d) + (expectRefusal ? " -> (refusal expected, login accepted)" : ""));
        EconomyTest.printInv(n);
        return n;
    }

    static void dump(C c) throws Exception {
        PrintStream o = EconomyTest.out;
        EconomyTest.out = out;
        try { EconomyTest.dump(dbDir, c.characterId); } finally { EconomyTest.out = o; EconomyTest.table = table; EconomyTest.msgs = msgs; }
    }
}
