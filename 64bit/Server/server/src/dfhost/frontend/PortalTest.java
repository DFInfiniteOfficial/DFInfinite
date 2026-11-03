package dfhost.frontend;

import dfhost.proxy.ProxyCodec;
import dfhost.proxy.ProxyTable;

/**
 * [dungeon portals 2026-10-22, notes/dungeon_portals.md] Transport-level client for the dungeon entrances / exits
 * (SFPortal, r_Portal Vortex) on a private stack (Source/server_host/tools/portaltest_stack.sh, Frontend 21840).
 * Built on EconomyTest / RecallTest (same package). Steps (comma separated):
 *   tp:x,y,z       GM quick teleport (16645 gnw) - then holds 6 s so the area objects arrive
 *   wait:s         hold, streaming the position
 *   portals        list the portal objects the client was told about (resource under r_Portals) + their meshes
 *   use            the client's F on the nearest portal: 4617 cgs s_Use Object (TargetObjectGUID = portal, IU = its mesh)
 *   usestatic:x;y;z[;RES]  the same use with TargetObjectGUID RESERVED (what a client sends for a static level object)
 *   useterrain     F on the ground next to the player (RESERVED target, r_Terrain) - the press before a portal F in the owner's log
 *   expect:in | expect:out | expect:none    PASS when the last use teleported the player below y -1000 (in) / above (out) / not at all
 *   sweep:FILTER   for every portal of zones/dynamic_objects_portals.xml whose display name contains FILTER (all = every
 *                  portal; several filters separated by '/'): GM teleport next to it, find the announced portal object
 *                  and its mesh, use it the way the client does (TargetObjectGUID portal, IU mesh, TargetPosition on the
 *                  mesh), PASS when the server teleports the player to one of the portal's targets
 *   usefar         the same use with the hit point 40 m off the portal (the game's own range check)
 *   attacker       log in a second character, equip + draw its r_Leafblade, place it 1.5 m south of this one (facing it)
 *   hit            the attacker swings s_Swords at this character (4617 cgs + 4620 es, TwoPlayerTest.swingAt's way);
 *                  mind the game's 120 s spawn protection: wait:125 after login before a hit can do damage
 *   step:dx        move this character dx metres east (the position stream only)
 *   expectline:TEXT  PASS when a "[portal] ..." machine line containing TEXT arrived since the previous expectline
 *   count:N        PASS when exactly N teleports arrived since the last use / usefar / tp
 *   skill:NAME     start a skill by name on the player object (e.g. skill:s_Sheathe Object, what the client's sheathe-and-use sends first)
 *   wield          equip + unsheathe the starting r_Leafblade (RecallTest.wield): the game's use refuses an armed player
 *   pos
 * java -cp ... dfhost.frontend.PortalTest --port 21840 [--account A] [--character M] [--password-file FILE] --steps "..."
 */
public final class PortalTest {
    static final int P_CGS = 471;
    static int fails = 0;
    static float[] lastTeleport = null;
    static int teleports = 0;
    static EconomyTest.C current, processedFor;
    /** answers of processedFor already looked at (EconomyTest.hold also collects answers - a teleport during a GM tp's hold must count) */
    static int processed = 0;
    /** sweep: how long to wait for the teleport after F (the portal channel + margin), -Dportal.wait ms */
    static final long WAIT = Long.getLong("portal.wait", 30000L).longValue();
    /** a second client that hits the first (attacker step) */
    static EconomyTest.C attacker;
    static final java.util.List<String> portalLines = new java.util.ArrayList<String>();
    static int portalMark = 0;

    static void log(String s) { EconomyTest.out.println(EconomyTest.ts() + " " + s); }

    public static void main(String[] args) throws Exception {
        String account = "portal" + (System.currentTimeMillis() % 100000), steps = "portals";
        int character = 0;
        for (int i = 0; i < args.length; i++) {
            if (args[i].equals("--port")) EconomyTest.port = Integer.parseInt(args[++i]);
            else if (args[i].equals("--account")) account = args[++i];
            else if (args[i].equals("--character")) character = Integer.parseInt(args[++i]);
            else if (args[i].equals("--steps")) steps = args[++i];
            else if (args[i].equals("--password-file")) EconomyTest.password = dfhost.webgate.AccountWeb.Options.readSecret(new java.io.File(args[++i]));
        }
        EconomyTest.loadResourceTree();
        EconomyTest.table = ProxyTable.loadDefault();
        EconomyTest.msgs = new Msgs(new ProxyCodec(EconomyTest.table));
        EconomyTest.t0 = System.currentTimeMillis();
        EconomyTest.C c = new EconomyTest.C();
        c.account = account;
        c.lobbyM = character;
        if (!HoldingsTest.enter(c)) { log("FAIL login"); System.exit(2); }
        current = c;
        processedFor = c; processed = c.answers.size();   // the login's own 11035 / 11027 are not teleports
        EconomyTest.LOGGED.add(EconomyTest.P_IBS);
        EconomyTest.LOGGED.add(50);
        EconomyTest.LOGGED.add(1184);   // 4628 ikw "not started" (a refused use: DfInteractGuard / the use skill's start rules)
        for (String st : EconomyTest.splitSteps(steps)) {
            EconomyTest.out.println();
            log("===== step " + st);
            String arg = st.indexOf(':') > 0 ? st.substring(st.indexOf(':') + 1) : "";
            String name = st.indexOf(':') > 0 ? st.substring(0, st.indexOf(':')) : st;
            if (name.equals("tp")) { lastTeleport = null; teleports = 0; EconomyTest.teleport(c, EconomyTest.vec(arg)); hold(c, 6000); }
            else if (name.equals("wait")) hold(c, (long) (Float.parseFloat(arg) * 1000));
            else if (name.equals("portals")) portals(c, true);
            else if (name.equals("use")) use(c);
            else if (name.equals("usefar")) useFar(c);
            else if (name.equals("count")) count(arg);
            else if (name.equals("usestatic")) useStatic(c, arg);
            else if (name.equals("useterrain")) useTerrain(c);
            else if (name.equals("expect")) expect(c, arg);
            else if (name.equals("sweep")) { sweep(c, arg); c = current; }
            else if (name.equals("wield")) { RecallTest.wield(c); hold(c, 1500); }
            else if (name.equals("skill")) { RecallTest.skill(c, arg); hold(c, 1500); }
            else if (name.equals("attacker")) attacker(c);
            else if (name.equals("hit")) hit(c);
            else if (name.equals("step")) { c.x += Float.parseFloat(arg); hold(c, 1500); }
            else if (name.equals("expectline")) expectLine(arg);
            else if (name.equals("pos")) log(String.format("client position [%.1f, %.1f, %.1f]", c.x, c.y, c.z));
            else log("unknown step " + st);
        }
        EconomyTest.out.println();
        log("===== end; " + (fails == 0 ? "ALL PASS" : fails + " FAILURE(S)"));
        if (!c.closed) c.login.c.close();
        System.exit(fails == 0 ? 0 : 1);
    }

    static boolean isPortalRes(int res) {
        String n = EconomyTest.resNames.get(res);
        return n != null && n.toLowerCase().contains("portal");
    }

    /** The portal objects announced to this client (any object type whose resource name holds "portal"). */
    static java.util.List<EconomyTest.Obj> portals(EconomyTest.C c, boolean print) {
        java.util.List<EconomyTest.Obj> r = new java.util.ArrayList<EconomyTest.Obj>();
        for (EconomyTest.Obj o : c.objs.values()) if (isPortalRes(o.res)) r.add(o);
        if (print) {
            log(r.size() + " portal object(s) announced (" + c.objs.size() + " objects in all)");
            for (EconomyTest.Obj o : r) log("   " + o.label() + " " + o.attrs);
            java.util.Set<Integer> spaces = new java.util.TreeSet<Integer>();
            for (EconomyTest.Obj o : r) spaces.add(Guid.os(o.guid));
            for (EconomyTest.Obj o : c.objs.values())
                if (spaces.contains(Guid.os(o.guid)) && !r.contains(o)) log("   same objectspace: " + o.label() + " " + o.attrs);
        }
        return r;
    }

    static void hold(EconomyTest.C c, long ms) throws Exception {
        if (c != processedFor) { processedFor = c; processed = 0; }
        int seen = processed;
        long end = System.currentTimeMillis() + ms, next = 0;
        while (System.currentTimeMillis() < end) {
            long now = System.currentTimeMillis();
            if (now >= next) { next = now + 100; EconomyTest.sendExx(c); if (attacker != null) EconomyTest.sendExx(attacker); }
            EconomyTest.drain(c, 10);
            if (attacker != null) EconomyTest.drain(attacker, 1);
            for (; seen < c.answers.size(); seen++) {
                Object a = c.answers.get(seen);
                if (a.getClass().getName().equals("ibs")) {
                    spenefett.util.SFVector3 p = (spenefett.util.SFVector3) EconomyTest.msgs.get(a, "aCl");
                    c.x = p.x; c.y = p.y; c.z = p.z;
                    c.session = EconomyTest.msgs.headerGuid(a, 0);
                    EconomyTest.send(c, EconomyTest.msgs.create(414, c.systemOs, c.session));
                    lastTeleport = new float[] { p.x, p.y, p.z };
                    teleports++;
                    log(String.format("TELEPORTED: 11035 ibs aCl [%.1f, %.1f, %.1f] -> 11036 sent", p.x, p.y, p.z));
                    continue;
                }
                if (a.getClass().getName().equals("dfu")) {
                    EconomyTest.send(c, EconomyTest.msgs.create(416, c.systemOs, EconomyTest.msgs.headerGuid(a, 0)));
                    log("TELEPORTED: 11027 dfu -> 11028 sent");
                    continue;
                }
                String d = EconomyTest.msgs.describe(a);
                if (a.getClass().getName().equals("ikw")) { log("NOT STARTED (4628 ikw): " + d); continue; }
                int pi = d.indexOf("'[portal] ");
                if (pi >= 0) { String l = d.substring(pi + 10, d.indexOf('\'', pi + 1)); portalLines.add(l); log("PORTAL LINE " + l); continue; }
                if (d.indexOf("NOTIFICATION") >= 0 || d.indexOf("aKO=[lns@") >= 0) log("CHAT/NOTE " + d.substring(0, Math.min(d.length(), 300)));
            }
            processed = seen;
        }
    }

    /** The client's F on the nearest portal: TargetObjectGUID = portal, IU = its mesh, hit point on the mesh. */
    static void use(EconomyTest.C c) throws Exception {
        EconomyTest.Obj portal = null, mesh = null;
        float best = 1e9f, here[] = { c.x, c.y, c.z };
        for (EconomyTest.Obj o : c.objs.values()) {
            if (o.type != 124 || !isPortalRes(o.res)) continue;
            EconomyTest.Obj m = meshOfPortal(c, o);
            float[] mp = meshPos(m);
            if (mp == null) continue;
            float d = dist(mp, here);
            if (d < best) { best = d; portal = o; mesh = m; }
        }
        if (portal == null) { log("FAIL use: no portal object (with its mesh) was announced to the client"); fails++; return; }
        float[] mp = meshPos(mesh);
        log(String.format("use: nearest portal %s mesh %s at %s, %.1f m", Guid.str(portal.guid), Guid.str(mesh.guid), v(mp), best));
        lastTeleport = null;
        teleports = 0;
        EconomyTest.useObject(c, EconomyTest.serverGuid(c, portal.guid), EconomyTest.serverGuid(c, mesh.guid), portal.res, new float[] { mp[0], mp[1] + 2f, mp[2] });
        hold(c, 3000);   // the portal channel runs on: wait:N, then count / expect
    }

    /** usestatic:x;y;z[;resource]  (';' or ',' between the numbers; default resource r_Portal Vortex) */
    static void useStatic(EconomyTest.C c, String arg) throws Exception {
        String[] p = arg.split("[;,]");
        float[] at = { Float.parseFloat(p[0]), Float.parseFloat(p[1]), Float.parseFloat(p[2]) };
        lastTeleport = null;
        EconomyTest.useObject(c, -1L, -1L, EconomyTest.res(p.length > 3 ? p[3] : "r_Portal Vortex"), at);
        hold(c, 8000);
    }

    /** F on the ground 2 m east of the player (the x64 crosshair reports r_Terrain with the RESERVED owner): a static use the server refuses */
    static void useTerrain(EconomyTest.C c) throws Exception {
        EconomyTest.useObject(c, -1L, -1L, EconomyTest.res("r_Terrain"), new float[] { c.x + 2f, c.y, c.z });
        hold(c, 2000);
    }

    static void expect(EconomyTest.C c, String what) {
        boolean ok;
        if (what.equals("none")) ok = lastTeleport == null;
        else if (what.equals("in")) ok = lastTeleport != null && lastTeleport[1] < -1000;
        else ok = lastTeleport != null && lastTeleport[1] > -1000;
        log((ok ? "PASS" : "FAIL") + " expect " + what + " (last teleport " + (lastTeleport == null ? "none" : String.format("[%.1f, %.1f, %.1f]", lastTeleport[0], lastTeleport[1], lastTeleport[2])) + ")");
        if (!ok) fails++;
    }
    // ================================================================== sweep over the data file

    static final class P { String name; int level; float x, y, z; java.util.List<float[]> targets = new java.util.ArrayList<float[]>(); }

    static java.util.List<P> loadPortals() throws Exception {
        java.io.File f = new java.io.File(dfhost.Home.path("data/dev/dfdata/xml-files/zones/dynamic_objects_portals.xml"));
        byte[] b = new byte[(int) f.length()];
        java.io.FileInputStream in = new java.io.FileInputStream(f);
        try { int o = 0; while (o < b.length) { int n = in.read(b, o, b.length - o); if (n < 0) break; o += n; } } finally { in.close(); }
        String s = new String(b, "UTF-8");
        java.util.List<P> r = new java.util.ArrayList<P>();
        java.util.regex.Pattern vec = java.util.regex.Pattern.compile("<SFVector3 X=\"([-0-9.eE]+)\" Y=\"([-0-9.eE]+)\" Z=\"([-0-9.eE]+)\"");
        int lv = 0;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("<Level>\\s*<Guid>\\s*<SFInteger Value=\"(\\d+)\"|<SFLevelObjectPortal>(.*?)</SFLevelObjectPortal>", java.util.regex.Pattern.DOTALL).matcher(s);
        while (m.find()) {
            if (m.group(1) != null) { lv = Integer.parseInt(m.group(1)); continue; }
            String body = m.group(2);
            P p = new P();
            p.level = lv;
            java.util.regex.Matcher dn = java.util.regex.Pattern.compile("<DisplayName>\\s*<SFString Value=\"([^\"]*)\"").matcher(body);
            p.name = dn.find() ? dn.group(1) : "?";
            java.util.regex.Matcher v = vec.matcher(body);
            boolean first = true;
            int tgt = body.indexOf("<Targets>");
            while (v.find()) {
                float[] q = { Float.parseFloat(v.group(1)), Float.parseFloat(v.group(2)), Float.parseFloat(v.group(3)) };
                if (first) { p.x = q[0]; p.y = q[1]; p.z = q[2]; first = false; }
                else if (v.start() > tgt) p.targets.add(q);
            }
            r.add(p);
        }
        return r;
    }

    /**
     * A fresh session for the next sweep portal: -Dportal.relogin=true (default) logs the SAME account / character in again
     * (retrying while the old session is still logging out); false = a new account per portal (account_N, needs
     * auto-created accounts).
     */
    static EconomyTest.C relogin(EconomyTest.C old, int n) throws Exception {
        boolean same = !"false".equals(System.getProperty("portal.relogin", "true"));
        for (int i = 0; i < 30; i++) {
            EconomyTest.C fresh = new EconomyTest.C();
            fresh.account = same ? old.account : old.account.replaceAll("_\\d+$", "") + "_" + n;
            fresh.lobbyM = same ? old.lobbyM : 0;
            try { if (HoldingsTest.enter(fresh)) return fresh; } catch (java.io.IOException e) { log("relogin: " + e); }
            if (!same) return null;
            Thread.sleep(5000);
        }
        return null;
    }

    static float[] meshPos(EconomyTest.Obj mesh) {
        if (mesh == null) return null;
        String d = mesh.attrs.get("gne#2");
        if (d == null) return null;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("blw=\\[([-0-9.eE]+),([-0-9.eE]+),([-0-9.eE]+)\\]").matcher(d);
        return m.find() ? new float[] { Float.parseFloat(m.group(1)), Float.parseFloat(m.group(2)), Float.parseFloat(m.group(3)) } : null;
    }

    /** The mesh a 1027 relation (ObjectType 37, lxk tj 1 = object, tj 2 = mesh) links to the object. */
    static EconomyTest.Obj meshOfPortal(EconomyTest.C c, EconomyTest.Obj o) {
        for (EconomyTest.Obj r : c.objs.values()) {
            if (r.type != 37 || r.res != 1027) continue;
            String a = r.attrs.get("lxk#1"), b = r.attrs.get("lxk#2");
            if (a == null || b == null) continue;
            java.util.List<Long> ga = EconomyTest.guidsIn(a), gb = EconomyTest.guidsIn(b);
            if (ga.isEmpty() || gb.isEmpty() || !EconomyTest.sameObj(ga.get(0), o.guid)) continue;
            return c.objs.get(Guid.make(c.node, Guid.os(gb.get(0)), Guid.obj(gb.get(0))));
        }
        return null;
    }

    static float dist(float[] a, float[] b) { float dx = a[0] - b[0], dy = a[1] - b[1], dz = a[2] - b[2]; return (float) Math.sqrt(dx * dx + dy * dy + dz * dz); }
    static String v(float[] a) { return a == null ? "-" : String.format(java.util.Locale.ROOT, "[%.1f, %.1f, %.1f]", a[0], a[1], a[2]); }

    static final java.util.List<String> summary = new java.util.ArrayList<String>();

    static void sweep(EconomyTest.C c, String filter) throws Exception {
        java.util.List<P> all = loadPortals();
        String[] fs = filter.toLowerCase().split("/");
        int n = 0;
        for (P p : all) {
            boolean match = filter.equals("all");
            for (String f : fs) if (p.name.toLowerCase().contains(f)) match = true;
            if (!match) continue;
            n++;
            float[] at = { p.x, p.y, p.z };
            String kind = p.y < -1000 ? "EXIT" : "ENTRANCE";
            log(String.format("----- %s %s (level %d) at %s, %d target(s)", kind, p.name, p.level, v(at), p.targets.size()));
            if (n > 1) {
                // a fresh character per portal: after a system teleport the simulated client does not finish the
                // re-entry (no player mesh on the server, later GM teleports do nothing) - a test-client limit
                if (!c.closed) { c.login.c.close(); c.closed = true; }
                EconomyTest.C fresh = relogin(c, n);
                if (fresh == null) { String r = "FAIL login for " + p.name; log(r); summary.add(r); fails++; continue; }
                c = fresh;
                current = c;
                processedFor = c; processed = c.answers.size();
            }
            EconomyTest.teleport(c, new float[] { p.x + 1.5f, p.y + 0.5f, p.z + 1.5f });
            hold(c, 5000);
            EconomyTest.Obj portal = null, mesh = null;
            float best = 1e9f;
            for (EconomyTest.Obj o : c.objs.values()) {
                if (o.type != 124 || !isPortalRes(o.res)) continue;
                EconomyTest.Obj m = meshOfPortal(c, o);
                float[] mp = meshPos(m);
                if (mp == null) continue;
                float d = dist(mp, at);
                if (d < best) { best = d; portal = o; mesh = m; }
            }
            if (portal == null || best > 3f) {
                String r = String.format("FAIL %s %s %s: no portal object announced within 3 m (nearest %.1f m, %d portal objects known)", kind, p.name, v(at), best, portals(c, false).size());
                log(r); summary.add(r); fails++;
                continue;
            }
            float[] mp = meshPos(mesh);
            lastTeleport = null;
            EconomyTest.useObject(c, EconomyTest.serverGuid(c, portal.guid), EconomyTest.serverGuid(c, mesh.guid), portal.res, new float[] { mp[0], mp[1] + 2f, mp[2] });
            if (STOP_MS >= 0) { hold(c, STOP_MS); stopUse(c); }
            long end = System.currentTimeMillis() + WAIT;
            while (lastTeleport == null && System.currentTimeMillis() < end) hold(c, 250);
            if (lastTeleport == null) {
                String r = String.format("FAIL %s %s %s: used portal %s (mesh %s) - no teleport in " + WAIT / 1000 + " s", kind, p.name, v(at), Guid.str(portal.guid), Guid.str(mesh.guid));
                log(r); summary.add(r); fails++;
                continue;
            }
            float tb = 1e9f;
            for (float[] t : p.targets) tb = Math.min(tb, dist(t, lastTeleport));
            boolean ok = tb < 2f;
            String r = String.format("%s %s %s %s -> %s (%.1f m from the nearest data target)", ok ? "PASS" : "FAIL", kind, p.name, v(at), v(lastTeleport), tb);
            log(r); summary.add(r);
            if (!ok) fails++;
            hold(c, 5000);
            // a way back: the portal objects the client was told about at the arrival spot
            float nb = 1e9f;
            for (EconomyTest.Obj o : c.objs.values()) {
                if (o.type != 124 || !isPortalRes(o.res)) continue;
                float[] bp = meshPos(meshOfPortal(c, o));
                if (bp != null) nb = Math.min(nb, dist(bp, lastTeleport));
            }
            String w = nb < 1e8f ? String.format("WAY BACK %s: nearest portal object %.1f m from the arrival %s", p.name, nb, v(lastTeleport))
                    : "WAY BACK " + p.name + ": no portal object announced at the arrival " + v(lastTeleport);
            log(w); summary.add(w);
        }
        log("sweep '" + filter + "': " + n + " portal(s)");
        for (String s : summary) log("  " + s);
    }

    /**
     * -Dportal.stopMs=N: N ms after the use, send the 4618 aow skill stop for s_Use Object the way the real client does when
     * the F key comes up (hiv's use skill ends on the client: the owner's client log has one aow per F press next to the cgs).
     */
    static final long STOP_MS = Long.getLong("portal.stopMs", -1L).longValue();

    static void stopUse(EconomyTest.C c) throws Exception {
        long src = EconomyTest.src(c, EconomyTest.S_USE_OBJECT);
        Object aow = EconomyTest.msgs.create(472, src, EconomyTest.serverGuid(c, c.playerObj));
        EconomyTest.msgs.set(aow, "SkillType", EconomyTest.S_USE_OBJECT);
        EconomyTest.msgs.set(aow, "hQ", c.hq);
        EconomyTest.send(c, aow);
        log("STOP: 4618 aow{s_Use Object, hQ " + c.hq + "} (F released)");
    }

    static void useFar(EconomyTest.C c) throws Exception {
        java.util.List<EconomyTest.Obj> ps = portals(c, false);
        EconomyTest.Obj portal = null;
        for (EconomyTest.Obj o : ps) if (o.type == 124) portal = o;
        if (portal == null) { log("FAIL usefar: no portal object"); fails++; return; }
        EconomyTest.Obj mesh = meshOfPortal(c, portal);
        float[] mp = meshPos(mesh);
        if (mp == null) { log("FAIL usefar: no mesh position"); fails++; return; }
        lastTeleport = null;
        teleports = 0;
        EconomyTest.useObject(c, EconomyTest.serverGuid(c, portal.guid), EconomyTest.serverGuid(c, mesh.guid), portal.res, new float[] { mp[0] + 40f, mp[1], mp[2] });
        hold(c, 8000);
    }

    static void count(String n) {
        boolean ok = teleports == Integer.parseInt(n);
        log((ok ? "PASS" : "FAIL") + " expected " + n + " teleport(s), got " + teleports);
        if (!ok) fails++;
    }

    static void attacker(EconomyTest.C c) throws Exception {
        EconomyTest.C a = new EconomyTest.C();
        a.account = c.account + "_atk";
        if (!HoldingsTest.enter(a)) { log("FAIL attacker login"); fails++; return; }
        RecallTest.wield(a);
        EconomyTest.teleport(a, new float[] { c.x, c.y, c.z - 1.5f });
        a.yaw = 0f;   // facing +Z, i.e. the victim
        attacker = a;
        processedFor = c;   // EconomyTest calls above drained only the attacker
        hold(c, 3000);
        log(String.format("attacker %s at [%.1f, %.1f, %.1f] facing the victim", a.account, a.x, a.y, a.z));
    }

    static void hit(EconomyTest.C c) throws Exception {
        if (attacker == null) { log("FAIL hit: no attacker"); fails++; return; }
        EconomyTest.C a = attacker;
        Integer skill = EconomyTest.skillIds.get("s_Swords");
        long src = EconomyTest.src(a, skill);
        int hq = ++a.hq;
        Object cgs = EconomyTest.msgs.create(P_CGS, src, EconomyTest.serverGuid(a, a.playerObj));
        EconomyTest.msgs.set(cgs, "ConfigType", 0);
        EconomyTest.msgs.set(cgs, "hQ", hq);
        EconomyTest.msgs.set(cgs, "SkillType", skill);
        EconomyTest.send(a, cgs);
        hold(c, 500);
        Object es = EconomyTest.msgs.create(474, src, EconomyTest.serverGuid(a, a.playerObj));
        EconomyTest.msgs.set(es, "hQ", hq);
        EconomyTest.msgs.set(es, "hR", 5);
        EconomyTest.msgs.set(es, "SkillType", skill);
        EconomyTest.msgs.set(es, "hS", Boolean.TRUE);
        EconomyTest.msgs.set(es, "Position", new spenefett.util.SFVector3(a.x, a.y + 1.0f, a.z));
        EconomyTest.msgs.set(es, "Rotation", EconomyTest.rot(a.yaw));
        EconomyTest.msgs.set(es, "hT", Double.valueOf(0.5));
        EconomyTest.send(a, es);
        log("HIT: attacker swings s_Swords (cgs + es hR 5) at the victim");
        hold(c, 2500);
    }

    static void expectLine(String text) {
        boolean ok = false;
        for (int i = portalMark; i < portalLines.size(); i++) if (portalLines.get(i).contains(text)) ok = true;
        portalMark = portalLines.size();
        log((ok ? "PASS" : "FAIL") + " expected a [portal] line with '" + text + "'");
        if (!ok) fails++;
    }
}
