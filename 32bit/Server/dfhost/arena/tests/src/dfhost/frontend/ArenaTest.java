package dfhost.frontend;

import java.io.BufferedReader;
import java.io.FileReader;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import dfhost.proxy.ProxyCodec;
import dfhost.proxy.ProxyTable;

/**
 * [arena mode 2026-10-23, map lab notes, ARENA_MODE.md] TEST ONLY. Several transport-level clients in one JVM against the map-lab
 * stack (Frontend 21500), driven by a script (one step per line, '#' comments):
 * <pre>
 *   login A account [M]        log in (new character when M is missing or 0)
 *   wait S                     pump every client for S seconds (positions streamed, teleports answered)
 *   A say TEXT                 a chat line (2316 cmt), e.g. A say !arena join blue
 *   A use X Y Z                F on the stone (bindstone object) nearest to X Y Z
 *   A use @KEY                 F on the stone at the config's object.KEY (arena rev 2: lobbystone, redstone, bluestone)
 *   A buy VENDOR|ITEM          use the vendor (name) and buy one ITEM
 *   A has ITEM N               PASS when A's own objects hold at least N items of that resource
 *   A expect TEXT              PASS when a server line containing TEXT reached A since A's last expect
 *   A expectno TEXT            PASS when no such line arrived since A's last expect (does not move the mark)
 *   A at lobby|blue|red|ring   PASS when A stands there (client position, after the server's moves)
 *   A walk X Y Z               A's position stream jumps to X Y Z (what walking there looks like to the server)
 *   A suicide | A release      /action_commit_suicide (GM) | the knocked-down player's release (11042)
 *   A gm                       GM: every skill 100, always succeed, no skill check rules, spells added (fireball)
 *   A equip LIST               GM /equip into the backpack (r_X:qty;r_Y)
 *   A wield ITEM               move ITEM from the backpack to the hand container and unsheathe it
 *   A cast SKILL B             cast / fire SKILL (s_Fireball, s_Archery ...) at B's chest (cgs, es 4, es 5)
 *   A health                   print A's last known own health
 *   note TEXT                  print a marker line
 *   restoreconfig              write the --config file back as it was at the start (GM place / bounds steps change it; then !arena reload)
 * </pre>
 * java -cp classes;shadow;test1048.jar dfhost.frontend.ArenaTest --port 21500 --script file
 */
public final class ArenaTest {
    static final int P_CGS = 471, P_ES = 474, P_LGN = 592, P_ARY = 419, P_AFN = 706, P_HHH = 641, P_BC = 1376;
    static final Map<String, EconomyTest.C> clients = new LinkedHashMap<String, EconomyTest.C>();
    static final Map<EconomyTest.C, Integer> seen = new java.util.HashMap<EconomyTest.C, Integer>();
    static final Map<EconomyTest.C, List<String>> lines = new java.util.HashMap<EconomyTest.C, List<String>>();
    static final Map<EconomyTest.C, Integer> mark = new java.util.HashMap<EconomyTest.C, Integer>();
    static final Map<EconomyTest.C, String> label = new java.util.HashMap<EconomyTest.C, String>();
    static int passes = 0, fails = 0, ahlId = -1;
    static java.util.Properties cfg = new java.util.Properties();
    static String cfgPath;
    static byte[] cfgOriginal;

    static void log(String s) { EconomyTest.out.println(EconomyTest.ts() + " " + s); }

    static void result(boolean ok, String what) {
        if (ok) passes++; else fails++;
        log((ok ? "PASS " : "FAIL ") + what);
    }

    public static void main(String[] args) throws Exception {
        String script = null;
        for (int i = 0; i < args.length; i++) {
            if (args[i].equals("--port")) EconomyTest.port = Integer.parseInt(args[++i]);
            else if (args[i].equals("--script")) script = args[++i];
            else if (args[i].equals("--config")) {
                cfgPath = args[++i];
                cfg.load(new java.io.FileInputStream(cfgPath));
                cfgOriginal = java.nio.file.Files.readAllBytes(new java.io.File(cfgPath).toPath());   // [arena rev 2] restoreconfig
            }
        }
        EconomyTest.loadResourceTree();
        EconomyTest.table = ProxyTable.loadDefault();
        EconomyTest.msgs = new Msgs(new ProxyCodec(EconomyTest.table));
        EconomyTest.t0 = System.currentTimeMillis();
        EconomyTest.LOGGED.add(EconomyTest.P_IBS);
        EconomyTest.LOGGED.add(50);
        try {
            java.lang.reflect.Constructor<?> k = Class.forName("ahl").getDeclaredConstructor();
            k.setAccessible(true);
            ahlId = EconomyTest.msgs.codec().classOf(k.newInstance()).id;
            EconomyTest.LOGGED.add(ahlId);
        } catch (Throwable t) {
            log("no ahl proxy id: " + t);
        }
        BufferedReader r = new BufferedReader(new FileReader(script));
        String l;
        while ((l = r.readLine()) != null) {
            l = l.trim();
            if (l.length() == 0 || l.startsWith("#")) continue;
            EconomyTest.out.println();
            log("===== " + l);
            try {
                step(l);
            } catch (Throwable t) {
                result(false, "step '" + l + "' threw " + t);
                t.printStackTrace(EconomyTest.out);
            }
        }
        EconomyTest.out.println();
        log("==== SUMMARY: " + passes + " PASS, " + fails + " FAIL");
        for (EconomyTest.C c : clients.values()) try { c.login.c.close(); } catch (Throwable t) { }
        System.exit(fails == 0 ? 0 : 1);
    }

    static void step(String l) throws Exception {
        String[] w = l.split("\\s+", 3);
        if (w[0].equals("login")) {
            String[] a = l.split("\\s+");
            EconomyTest.C c = new EconomyTest.C();
            c.account = a[2];
            c.lobbyM = a.length > 3 ? (a[3].equals("last") ? lastCharacter(a[2]) : Integer.parseInt(a[3])) : 0;
            if (!HoldingsTest.enter(c)) { result(false, "login " + a[1]); return; }
            clients.put(a[1], c);
            label.put(c, a[1]);
            int first = 0;   // the login's own 11035 / 11027 were answered by enter(): never twice; anything after them (a move at login) is ours
            for (int i = 0; i < c.answers.size(); i++) if (c.answers.get(i).getClass().getName().equals("dfu")) { first = i + 1; break; }
            seen.put(c, first);
            lines.put(c, new ArrayList<String>());
            mark.put(c, 0);
            log(String.format("LOGIN %s = %s M=%d at [%.1f,%.1f,%.1f]", a[1], c.account, c.characterId, c.x, c.y, c.z));
            pump(1000);
            return;
        }
        if (w[0].equals("wait")) { pump((long) (Float.parseFloat(w[1]) * 1000)); return; }
        if (w[0].equals("note")) { log("NOTE " + l.substring(5)); return; }
        if (w[0].equals("restoreconfig")) {   // [arena rev 2] put the server's config back as it was when the run began (then: X say !arena reload)
            if (cfgOriginal == null) { result(false, "restoreconfig: no --config"); return; }
            java.nio.file.Files.write(new java.io.File(cfgPath).toPath(), cfgOriginal);
            result(true, "config restored: " + cfgPath + " (" + cfgOriginal.length + " bytes)");
            return;
        }
        EconomyTest.C c = clients.get(w[0]);
        if (c == null) { result(false, "no client " + w[0]); return; }
        String verb = w[1], arg = w.length > 2 ? w[2] : "";
        if (verb.equals("say")) {
            Object cmt = EconomyTest.msgs.create(EconomyTest.msgs.codec().classOf(RecallTest.newCmt()).id, Guid.make(c.node, 21, 6), Guid.make(101, 8, 6));
            EconomyTest.msgs.set(cmt, "dNi", 1);
            EconomyTest.msgs.set(cmt, "dNk", arg);
            EconomyTest.send(c, cmt);
            pump(2500);
        } else if (verb.equals("use")) {
            if (arg.startsWith("@")) {   // [arena rev 2] @<key> = the config's object.<key> (x,y,z,yaw)
                String v = cfg.getProperty("object." + arg.substring(1));
                if (v == null) { result(false, "no object." + arg.substring(1) + " in the config"); return; }
                String[] q = v.split(",");
                use(c, new float[] {Float.parseFloat(q[0].trim()), Float.parseFloat(q[1].trim()), Float.parseFloat(q[2].trim())});
            } else use(c, EconomyTest.vec(arg.replace(' ', ',')));
            pump(2500);
        } else if (verb.equals("buy")) {
            String[] p = arg.split("\\|");
            buy(c, p[0].trim(), p[1].trim());
        } else if (verb.equals("has")) {
            int sp = arg.lastIndexOf(' ');
            String item = arg.substring(0, sp).trim();
            int n = Integer.parseInt(arg.substring(sp + 1).trim());
            int have = own(c, EconomyTest.res(item));
            result(have >= n, label.get(c) + " has " + have + " x " + item + " (want >= " + n + ")");
        } else if (verb.equals("expect") || verb.equals("expectno")) {
            List<String> ls = lines.get(c);
            int from = mark.get(c), hit = -1;
            for (int i = from; i < ls.size() && hit < 0; i++) if (ls.get(i).indexOf(arg) >= 0) hit = i;
            if (verb.equals("expect")) {
                result(hit >= 0, label.get(c) + " got '" + arg + "'" + (hit >= 0 ? ": " + ls.get(hit) : ""));
                if (hit >= 0) mark.put(c, hit + 1);
            } else result(hit < 0, label.get(c) + " did not get '" + arg + "'" + (hit >= 0 ? " (but: " + ls.get(hit) + ")" : ""));
        } else if (verb.equals("at")) {
            result(where(c).equals(arg), String.format("%s at %s (is %s, [%.1f,%.1f,%.1f])", label.get(c), arg, where(c), c.x, c.y, c.z));
        } else if (verb.equals("walk")) {
            float[] p = EconomyTest.vec(arg.replace(' ', ','));
            c.x = p[0]; c.y = p[1]; c.z = p[2];
            log(String.format("WALK %s -> [%.1f,%.1f,%.1f]", label.get(c), c.x, c.y, c.z));
            pump(500);
        } else if (verb.equals("suicide")) {
            Object lgn = EconomyTest.msgs.create(P_LGN, EconomyTest.proxyGuid(c), EconomyTest.serverGuid(c, c.playerObj));
            EconomyTest.msgs.set(lgn, "mL", 1);
            EconomyTest.send(c, lgn);
            log("SUICIDE " + label.get(c) + " (16641 lgn mL 1)");
            pump(2000);
        } else if (verb.equals("release")) {
            Object ary = EconomyTest.msgs.create(P_ARY, c.systemOs, c.session);
            EconomyTest.send(c, ary);
            log("RELEASE " + label.get(c) + " (11042 ary)");
            pump(2000);
        } else if (verb.equals("gm")) {
            gm(c);
        } else if (verb.equals("equip")) {
            EconomyTest.equip(c, arg);
            pump(3000);
        } else if (verb.equals("wield")) {
            wield(c, arg);
        } else if (verb.equals("cast")) {
            int sp = arg.trim().lastIndexOf(' ');   // the skill name may contain spaces: the target is the last word
            cast(c, arg.trim().substring(0, sp).trim(), clients.get(arg.trim().substring(sp + 1)));
        } else if (verb.equals("shoot")) {    // [bow draw 2026-10-24] shoot <release ms after the start> <skill> <target>: es hR 4 at that moment
            String[] q = arg.trim().split(" +", 2);
            int sp = q[1].lastIndexOf(' ');
            cast(c, q[1].substring(0, sp).trim(), clients.get(q[1].substring(sp + 1)), Long.parseLong(q[0]));
        } else if (verb.equals("jumpshoot")) {    // [jump while casting 2026-10-24] jumpshoot <jump ms> <release ms> <skill> <target>: s_Jump start <jump ms> after the cast start
            String[] q = arg.trim().split(" +", 3);
            int sp = q[2].lastIndexOf(' ');
            cast(c, q[2].substring(0, sp).trim(), clients.get(q[2].substring(sp + 1)), Long.parseLong(q[1]), Long.parseLong(q[0]));
        } else if (verb.equals("skill")) {
            skill(c, arg);
            pump(2500);
        } else if (verb.equals("parry")) {   // [parry debuff 2026-10-24] s_Parry start as the client forwards it (ConfigType 12, like ParryTest)
            parry(c);
            pump(1500);
        } else if (verb.equals("near")) {     // stand 1.3 m from another client (then "cast <melee skill> <target>" faces it)
            EconomyTest.C o = clients.get(arg.trim());
            c.x = o.x + 1.3f; c.y = o.y; c.z = o.z;
            log(String.format("NEAR %s -> [%.1f,%.1f,%.1f] (by %s)", label.get(c), c.x, c.y, c.z, arg.trim()));
            pump(800);
        } else if (verb.equals("attr")) {     // log one replicated attribute of the own player object
            EconomyTest.Obj p = c.objs.get(c.playerObj);
            String v = null;
            if (p != null) for (Map.Entry<String, String> e : p.attrs.entrySet()) if (e.getKey().endsWith("#" + arg.trim())) v = e.getKey() + "=" + e.getValue();
            log(label.get(c) + " ATTR " + arg.trim() + " " + v);
        } else if (verb.equals("aimuse")) {   // [figurine placement 2026-10-24] aimuse <yawDeg> <pitchDeg (+ = down)> <figurine resource>
            String[] q = arg.trim().split(" +", 3);
            aimUse(c, Float.parseFloat(q[0]), Float.parseFloat(q[1]), q[2].trim());
        } else if (verb.equals("count")) {    // count <objectType> <min>: objects of that type the client was told about
            String[] q = arg.trim().split(" +");
            int t = Integer.parseInt(q[0]), n = 0;
            for (EconomyTest.Obj o : c.objs.values()) if (o.type == t) n++;
            result(n >= Integer.parseInt(q[1]), label.get(c) + " sees " + n + " objects of type " + t + " (want >= " + q[1] + ")");
        } else if (verb.equals("health")) {
            log(label.get(c) + " health " + health(c));
        } else result(false, "unknown step " + l);
    }

    // ------------------------------------------------------------------ the pump (every client)

    static void pump(long ms) throws Exception {
        long end = System.currentTimeMillis() + ms, next = 0;
        while (System.currentTimeMillis() < end) {
            long now = System.currentTimeMillis();
            boolean send = now >= next;
            if (send) next = now + 100;
            for (EconomyTest.C c : clients.values()) {
                if (c.closed) continue;
                if (send) EconomyTest.sendExx(c);
                EconomyTest.drain(c, 3);
                process(c);
            }
        }
    }

    static void process(EconomyTest.C c) throws Exception {
        int s = seen.get(c);
        for (; s < c.answers.size(); s++) {
            Object a = c.answers.get(s);
            String cls = a.getClass().getName();
            if (cls.equals("ibs")) {
                spenefett.util.SFVector3 p = (spenefett.util.SFVector3) EconomyTest.msgs.get(a, "aCl");
                c.x = p.x; c.y = p.y; c.z = p.z;
                c.session = EconomyTest.msgs.headerGuid(a, 0);
                EconomyTest.send(c, EconomyTest.msgs.create(414, c.systemOs, c.session));
                log(String.format("%s TELEPORTED (11035) -> [%.1f, %.1f, %.1f]", label.get(c), p.x, p.y, p.z));
                continue;
            }
            if (cls.equals("dfu")) {
                EconomyTest.send(c, EconomyTest.msgs.create(416, c.systemOs, EconomyTest.msgs.headerGuid(a, 0)));
                c.playerObj = 0; c.meshObj = 0;   // a new world entry: the player object is announced again
                continue;
            }
            if (cls.equals("ahl")) {
                spenefett.util.SFVector3 p = (spenefett.util.SFVector3) EconomyTest.msgs.get(a, "Position");
                if (p != null) { c.x = p.x; c.y = p.y; c.z = p.z; }
                log(String.format("%s QUICK MOVE (26636 ahl) -> [%.1f, %.1f, %.1f]", label.get(c), c.x, c.y, c.z));
                continue;
            }
            String d = EconomyTest.msgs.describe(a);
            if (d.indexOf("lns@") >= 0 || d.indexOf("NOTIFICATION") >= 0 || cls.equals("heu")) {
                String t = texts(a);
                lines.get(c).add(t);
                if (t.indexOf("[arena]") >= 0 || t.indexOf("[mode]") >= 0 || t.indexOf("arena") >= 0 || t.indexOf("Arena") >= 0 || t.indexOf("match") >= 0 || t.indexOf("Match") >= 0 || t.length() < 160)
                    log(label.get(c) + " LINE " + t);
            }
        }
        seen.put(c, s);
        if (c.playerObj == 0) for (EconomyTest.Obj o : c.objs.values()) if (Guid.os(o.guid) == c.characterId && o.type == 114) c.playerObj = o.guid;
    }

    /** the text parameters of a chat notification (heu aKO = lns[]) plus its type */
    static String texts(Object heu) {
        StringBuilder b = new StringBuilder();
        try {
            Object k = EconomyTest.getF(heu, "aKM");
            b.append(k).append(": ");
            Object arr = EconomyTest.getF(heu, "aKO");
            if (arr != null) for (int i = 0; i < java.lang.reflect.Array.getLength(arr); i++) {
                Object p = java.lang.reflect.Array.get(arr, i);
                Object v = p == null ? null : EconomyTest.getF(p, "kU");
                if (v == null && p != null) for (java.lang.reflect.Field f : p.getClass().getDeclaredFields()) if (f.getType() == String.class) { f.setAccessible(true); v = f.get(p); }
                b.append(i > 0 ? " | " : "").append(v);
            }
        } catch (Throwable t) {
            b.append(EconomyTest.msgs.describe(heu));
        }
        return b.toString();
    }

    /** [arena rev 2] "login A account last": the account's newest character (accounts.properties, -Darenatest.accounts), or 0 =
     *  a new one. Keeps test runs under the 4-characters-per-account limit. */
    static int lastCharacter(String account) {
        try {
            java.util.Properties p = new java.util.Properties();
            java.io.FileInputStream in = new java.io.FileInputStream(System.getProperty("arenatest.accounts", "accounts.properties"));
            try { p.load(in); } finally { in.close(); }
            String v = p.getProperty("account." + account + ".characters", "").trim();
            if (v.length() == 0) return 0;
            String[] ids = v.split(",");
            return Integer.parseInt(ids[ids.length - 1].trim());
        } catch (Throwable t) {
            log("no character list for " + account + ": " + t);
            return 0;
        }
    }

    static String where(EconomyTest.C c) {
        for (String n : new String[] {"lobby", "blue", "red"}) {
            String v = cfg.getProperty("platform." + n);
            if (v == null) continue;
            String[] p = v.split(",");
            if (c.x >= Float.parseFloat(p[0]) - 1.5 && c.x <= Float.parseFloat(p[1]) + 1.5 && c.z >= Float.parseFloat(p[2]) - 1.5 && c.z <= Float.parseFloat(p[3]) + 1.5
                    && Math.abs(c.y - Float.parseFloat(p[4])) < 4) return n;
        }
        double dx = c.x - Double.parseDouble(cfg.getProperty("centre.x", "7680")), dz = c.z - Double.parseDouble(cfg.getProperty("centre.z", "-10752"));
        if (Math.sqrt(dx * dx + dz * dz) < 47 && c.y < 226) return "ring";
        return "elsewhere";
    }

    // ------------------------------------------------------------------ actions

    static void use(EconomyTest.C c, float[] at) throws Exception {
        EconomyTest.Obj best = null, bestMesh = null;
        float bd = 1e9f;
        for (EconomyTest.Obj o : c.objs.values()) {
            if (o.type != 101) continue;
            EconomyTest.Obj m = PortalTest.meshOfPortal(c, o);
            float[] mp = PortalTest.meshPos(m);
            if (mp == null) continue;
            float dx = mp[0] - at[0], dy = mp[1] - at[1], dz = mp[2] - at[2], d = dx * dx + dy * dy + dz * dz;
            if (d < bd) { bd = d; best = o; bestMesh = m; }
        }
        if (best == null || bd > 100f) {
            int n = 0;
            for (EconomyTest.Obj o : c.objs.values()) if (o.type == 101) { n++; log("  stone " + o.label() + " mesh " + PortalTest.v(PortalTest.meshPos(PortalTest.meshOfPortal(c, o)))); }
            result(false, label.get(c) + " use: no stone within 10 m of " + at[0] + "," + at[1] + "," + at[2] + " (" + n + " stones known, nearest " + Math.sqrt(bd) + " m)");
            return;
        }
        float[] mp = PortalTest.meshPos(bestMesh);
        float dx = c.x - mp[0], dz = c.z - mp[2], d = (float) Math.sqrt(dx * dx + dz * dz);
        if (d > 3.5f) {   // walk up to the stone first, as a player does (the game's use range is measured from the player)
            c.x = mp[0] + dx / d * 3f; c.z = mp[2] + dz / d * 3f;
            log(String.format("%s walks to the stone at [%.1f, %.1f, %.1f]", label.get(c), mp[0], mp[1], mp[2]));
            pump(1200);
        }
        EconomyTest.useObject(c, best.guid, bestMesh.guid, bestMesh.res, new float[] {mp[0], mp[1] + 1.0f, mp[2]});
    }

    static int own(EconomyTest.C c, int res) {
        int n = 0;
        for (EconomyTest.Obj o : c.objs.values()) if (Guid.os(o.guid) == c.characterId && o.type == 30 && o.res == res) n += Math.max(1, o.qty);
        return n;
    }

    static void buy(EconomyTest.C c, String vendorName, String item) throws Exception {
        EconomyTest.Obj vendor = null;
        for (EconomyTest.Obj o : c.objs.values()) if (o.type == 96 && String.valueOf(o.attrs.get("del#1328")).contains("'" + vendorName + "'")) vendor = o;
        if (vendor == null) {
            for (EconomyTest.Obj o : c.objs.values()) if (o.type == 96) log("  vendor " + o.label() + " " + o.attrs);
            result(false, label.get(c) + " buy: no vendor '" + vendorName + "' in view");
            return;
        }
        EconomyTest.Obj mesh = EconomyTest.meshOf(c, vendor);
        float[] vp = PortalTest.meshPos(mesh);
        if (vp != null) {   // walk up to the stall (the game ends an interaction beyond a few metres)
            float dx = c.x - vp[0], dz = c.z - vp[2], d = (float) Math.sqrt(dx * dx + dz * dz);
            if (d > 2.5f) { c.x = vp[0] + dx / d * 2f; c.z = vp[2] + dz / d * 2f; }
            log(String.format("%s walks to %s at [%.1f, %.1f, %.1f]", label.get(c), vendorName, vp[0], vp[1], vp[2]));
            pump(1500);
        }
        c.shop.clear();
        EconomyTest.useObject(c, vendor.guid, mesh == null ? vendor.guid : mesh.guid, mesh == null ? vendor.res : mesh.res, new float[] {c.x, c.y, c.z});
        pump(4000);
        EconomyTest.Obj l67 = EconomyTest.first(c, 67), invObj = EconomyTest.first(c, 55, c.characterId);
        log(label.get(c) + " SHOP " + vendorName + ": " + c.shop.size() + " rows");
        EconomyTest.Row want = null;
        int res = EconomyTest.res(item);
        for (EconomyTest.Row r : c.shop.values()) if (r.res == res) want = r;
        if (want == null || l67 == null) { result(false, label.get(c) + " buy: no row for " + item + " (" + c.shop.size() + " rows)"); return; }
        int before = own(c, res), gold = EconomyTest.gold(c);
        Object ggz = EconomyTest.msgs.create(EconomyTest.P_GGZ, Guid.make(c.node, Guid.os(l67.guid), Guid.obj(l67.guid)), EconomyTest.serverGuid(c, l67.guid));
        EconomyTest.msgs.set(ggz, "hnB", 0);
        EconomyTest.msgs.set(ggz, "bu", ++c.tag);
        EconomyTest.msgs.set(ggz, "gce", invObj == null ? 0L : invObj.guid);
        EconomyTest.msgs.set(ggz, "Mb", EconomyTest.serverGuid(c, want.guid));
        EconomyTest.msgs.set(ggz, "hnD", 1);
        EconomyTest.msgs.set(ggz, "hnE", want.price);
        EconomyTest.msgs.set(ggz, "Uk", Guid.make(c.serverNode, c.characterId, 50));
        EconomyTest.send(c, ggz);
        log(label.get(c) + " BUY " + item + " price " + want.price + " (gold " + gold + ")");
        pump(4000);
        result(want.price == 0f, label.get(c) + " price of " + item + " is " + want.price);
        log(label.get(c) + " " + item + " count " + before + " -> " + own(c, res) + ", gold " + gold + " -> " + EconomyTest.gold(c));
    }

    static void wrap(EconomyTest.C c, Object inner) throws Exception {
        Object bc = EconomyTest.msgs.create(P_BC, Guid.make(c.node, c.characterId, 1000004), EconomyTest.serverGuid(c, c.playerObj));
        EconomyTest.msgs.set(bc, "bJ", inner);
        EconomyTest.send(c, bc);
    }

    static void hhh(EconomyTest.C c, int config, float level) throws Exception {
        Object m = EconomyTest.msgs.create(P_HHH, Guid.make(c.node, c.characterId, 1000004), EconomyTest.serverGuid(c, c.playerObj));
        EconomyTest.msgs.set(m, "ConfigType", config);
        EconomyTest.msgs.set(m, "SkillLevel", level);
        EconomyTest.msgs.set(m, "SkillType", 0);
        wrap(c, m);
    }

    static void gm(EconomyTest.C c) throws Exception {
        String[] add = {"s_Fire Magic", "s_Fireball", "s_Archery", "s_Bows", "s_Lesser Magic", "s_Greater Magic"};
        Class<?> amgC = Class.forName("amg");
        List<Object> list = new ArrayList<Object>();
        for (String n : add) {
            Integer id = EconomyTest.skillIds.get(n);
            if (id == null) { log("gm: no skill " + n); continue; }
            java.lang.reflect.Constructor<?> k = amgC.getDeclaredConstructor(); k.setAccessible(true);
            Object m = k.newInstance();
            EconomyTest.setF(m, "SkillType", id);
            EconomyTest.setF(m, "SkillLevel", 100f);
            list.add(m);
        }
        Object amgs = java.lang.reflect.Array.newInstance(amgC, list.size());
        for (int i = 0; i < list.size(); i++) java.lang.reflect.Array.set(amgs, i, list.get(i));
        long player = EconomyTest.serverGuid(c, c.playerObj);
        Object afn = EconomyTest.msgs.create(P_AFN, Guid.make(c.node, c.characterId, 1000004), Guid.make(c.serverNode, Guid.os(c.playerObj), 0));
        EconomyTest.msgs.set(afn, "bt", 134);
        EconomyTest.msgs.set(afn, "SourceObjectGUID", player);
        EconomyTest.msgs.set(afn, "TargetObjectGUID", player);
        EconomyTest.msgs.set(afn, "apl", amgs);
        EconomyTest.msgs.set(afn, "apm", Boolean.TRUE);
        wrap(c, afn);
        pump(5000);
        hhh(c, 9, 100f); pump(1500);
        hhh(c, 7, 0f); pump(1000);
        hhh(c, 3, 0f); pump(1000);
        log(label.get(c) + " GM: skills added + level 100 + always succeed + no check rules");
    }

    static void wield(EconomyTest.C c, String item) throws Exception {
        int res = EconomyTest.res(item);
        EconomyTest.Obj it = null;
        for (EconomyTest.Obj o : c.objs.values()) if (Guid.os(o.guid) == c.characterId && o.type == 30 && o.res == res) it = o;
        if (it == null) { result(false, label.get(c) + " wield: no " + item); return; }
        EconomyTest.Obj inv = EconomyTest.first(c, 55, c.characterId);
        long paperdoll = 0;
        if (inv != null) for (Map.Entry<String, String> e : inv.attrs.entrySet())
            if (e.getKey().startsWith("cdp#") && e.getValue().contains("dzG=3,")) { List<Long> g = EconomyTest.guidsIn(e.getValue()); paperdoll = Guid.make(c.node, Guid.os(g.get(0)), Guid.obj(g.get(0))); }
        if (inv == null || paperdoll == 0) { result(false, label.get(c) + " wield: no inventory / weapon slot"); return; }
        EconomyTest.moveItem(c, EconomyTest.serverGuid(c, c.playerObj), it, EconomyTest.rootContainer(c, inv), paperdoll, inv.guid, 0);
        log(label.get(c) + " " + item + " -> hand");
        pump(2500);
        skill(c, "s_Unsheathe Object");
        pump(2500);
    }

    static void parry(EconomyTest.C c) throws Exception {
        Integer id = EconomyTest.skillIds.get("s_Parry");
        long dst = EconomyTest.serverGuid(c, c.playerObj);
        EconomyTest.Obj player = c.objs.get(c.playerObj);
        Object cgs = EconomyTest.msgs.create(P_CGS, EconomyTest.src(c, id), dst);
        EconomyTest.msgs.set(cgs, "ConfigType", 12);
        EconomyTest.msgs.set(cgs, "hQ", ++c.hq);
        EconomyTest.msgs.set(cgs, "SkillType", id);
        EconomyTest.msgs.set(cgs, "TargetObjectGUID", dst);
        EconomyTest.msgs.set(cgs, "IU", dst);
        EconomyTest.msgs.set(cgs, "TargetResourceType", player == null ? 0 : player.res);
        EconomyTest.msgs.set(cgs, "TargetPosition", new spenefett.util.SFVector3(c.x, c.y, c.z));
        EconomyTest.send(c, cgs);
        log(label.get(c) + " PARRY start (cgs s_Parry ConfigType 12)");
    }

    /** s_Use Item as the client sends it (View_Data: ConfigType 4|0x20, Position = eye, Rotation = camera yaw + pitch). */
    static void aimUse(EconomyTest.C c, float yawDeg, float pitchDeg, String item) throws Exception {
        int res = EconomyTest.res(item);
        EconomyTest.Obj fig = null;
        for (EconomyTest.Obj o : c.objs.values()) if (Guid.os(o.guid) == c.characterId && o.type == 30 && o.res == res) fig = o;
        if (fig == null) { result(false, "aimuse: no " + item + " in the backpack"); return; }
        Integer id = EconomyTest.skillIds.get("s_Use Item");
        double hy = Math.toRadians(yawDeg) / 2, hp = Math.toRadians(pitchDeg) / 2;
        float sy = (float) Math.sin(hy), cy = (float) Math.cos(hy), sx = (float) Math.sin(hp), cx = (float) Math.cos(hp);
        Class<?> jei = Class.forName("jei");
        java.lang.reflect.Constructor<?> jc = jei.getDeclaredConstructor(float.class, float.class, float.class, float.class);
        jc.setAccessible(true);
        Object rot = jc.newInstance(cy * sx, cx * sy, -sy * sx, cy * cx);
        Object cgs = EconomyTest.msgs.create(P_CGS, EconomyTest.src(c, id), EconomyTest.serverGuid(c, c.playerObj));
        EconomyTest.msgs.set(cgs, "ConfigType", 4 | 0x20);
        EconomyTest.msgs.set(cgs, "hQ", ++c.hq);
        EconomyTest.msgs.set(cgs, "SkillType", id);
        EconomyTest.msgs.set(cgs, "TargetObjectGUID", fig.guid);
        EconomyTest.msgs.set(cgs, "TargetResourceType", fig.res);
        EconomyTest.msgs.set(cgs, "Position", new spenefett.util.SFVector3(c.x, c.y + 1.7f, c.z));
        EconomyTest.msgs.set(cgs, "Rotation", rot);
        EconomyTest.msgs.set(cgs, "hT", Double.valueOf(0.5));
        EconomyTest.send(c, cgs);
        log(String.format("%s AIMUSE %s yaw %.0f pitch %.0f from eye [%.1f,%.1f,%.1f]", label.get(c), item, yawDeg, pitchDeg, c.x, c.y + 1.7f, c.z));
        pump(4000);
    }

    static void skill(EconomyTest.C c, String name) throws Exception {
        Integer id = EconomyTest.skillIds.get(name);
        Object cgs = EconomyTest.msgs.create(P_CGS, EconomyTest.src(c, id), EconomyTest.serverGuid(c, c.playerObj));
        EconomyTest.msgs.set(cgs, "ConfigType", 0);
        EconomyTest.msgs.set(cgs, "hQ", ++c.hq);
        EconomyTest.msgs.set(cgs, "SkillType", id);
        EconomyTest.send(c, cgs);
        log(label.get(c) + " SKILL " + name);
    }

    static void cast(EconomyTest.C c, String name, EconomyTest.C target) throws Exception {
        cast(c, name, target, 1600L);
    }

    static void cast(EconomyTest.C c, String name, EconomyTest.C target, long releaseMs) throws Exception {
        cast(c, name, target, releaseMs, -1L);
    }

    static void cast(EconomyTest.C c, String name, EconomyTest.C target, long releaseMs, long jumpMs) throws Exception {
        Integer skill = EconomyTest.skillIds.get(name);
        if (skill == null || target == null) { result(false, "cast: unknown skill / target " + name); return; }
        long src = EconomyTest.src(c, skill), dst = EconomyTest.serverGuid(c, c.playerObj);
        float[] from = {c.x, c.y + 1.6f, c.z}, to = {target.x, target.y + 1.2f, target.z};
        float dx = to[0] - from[0], dy = to[1] - from[1], dz = to[2] - from[2];
        float yaw = (float) Math.atan2(dx, dz), el = (float) Math.atan2(dy, Math.sqrt(dx * dx + dz * dz));
        c.yaw = yaw;
        int hq = ++c.hq;
        Object cgs = EconomyTest.msgs.create(P_CGS, src, dst);
        EconomyTest.msgs.set(cgs, "ConfigType", 0);
        EconomyTest.msgs.set(cgs, "hQ", hq);
        EconomyTest.msgs.set(cgs, "SkillType", skill);
        EconomyTest.send(c, cgs);
        long t0 = System.currentTimeMillis();
        if (jumpMs >= 0 && jumpMs < releaseMs) {
            pump(jumpMs);
            skill(c, "s_Jump");
            log(String.format("%s JUMP during %s at +%d ms", label.get(c), name, System.currentTimeMillis() - t0));
            pump(releaseMs - (System.currentTimeMillis() - t0));
        } else pump(releaseMs);
        log(String.format("%s RELEASE es hR 4 at +%d ms (asked %d)", label.get(c), System.currentTimeMillis() - t0, releaseMs));
        Object es4 = EconomyTest.msgs.create(P_ES, src, dst);
        EconomyTest.msgs.set(es4, "hQ", hq);
        EconomyTest.msgs.set(es4, "hR", 4);
        EconomyTest.msgs.set(es4, "SkillType", skill);
        EconomyTest.msgs.set(es4, "hS", Boolean.FALSE);
        EconomyTest.send(c, es4);
        pump(150);
        float sy = (float) Math.sin(yaw / 2), cy = (float) Math.cos(yaw / 2), sx = (float) Math.sin(-el / 2), cx = (float) Math.cos(-el / 2);
        java.lang.reflect.Constructor<?> jc = Class.forName("jei").getDeclaredConstructor(float.class, float.class, float.class, float.class);
        jc.setAccessible(true);
        Object es = EconomyTest.msgs.create(P_ES, src, dst);
        EconomyTest.msgs.set(es, "hQ", hq);
        EconomyTest.msgs.set(es, "hR", 5);
        EconomyTest.msgs.set(es, "SkillType", skill);
        EconomyTest.msgs.set(es, "hS", Boolean.TRUE);
        EconomyTest.msgs.set(es, "Position", new spenefett.util.SFVector3(from[0], from[1], from[2]));
        EconomyTest.msgs.set(es, "Rotation", jc.newInstance(cy * sx, cx * sy, -sy * sx, cy * cx));
        EconomyTest.msgs.set(es, "hT", Double.valueOf(0.5));
        EconomyTest.send(c, es);
        log(String.format("%s CAST %s at %s (%.1f m)", label.get(c), name, label.get(target), Math.sqrt(dx * dx + dy * dy + dz * dz)));
        if (jumpMs >= releaseMs) {   // a jump after the release (fired spell / shot still in its attack time)
            pump(jumpMs - releaseMs);
            skill(c, "s_Jump");
            log(String.format("%s JUMP after the release of %s at +%d ms", label.get(c), name, System.currentTimeMillis() - t0));
        }
        pump(3000);
    }

    static String health(EconomyTest.C c) {
        EconomyTest.Obj p = c.objs.get(c.playerObj);
        if (p == null) return "?";
        for (Map.Entry<String, String> e : p.attrs.entrySet()) if (e.getKey().endsWith("#352") || e.getKey().indexOf("352") >= 0) return e.getKey() + "=" + e.getValue();
        return "? (" + p.attrs.keySet() + ")";
    }
}
