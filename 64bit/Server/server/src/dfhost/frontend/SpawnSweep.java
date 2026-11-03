package dfhost.frontend;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import dfhost.proxy.ProxyCodec;
import dfhost.proxy.ProxyTable;

/**
 * [spawn health 2026-10-23, notes/spawn_health.md] Headless spawn sweep: K test characters visit spawnpoints of the spawn table
 * and record, per spawnpoint, whether it produced monsters and, when not, why (the AI node's spawn-health snapshot,
 * DfSpawnHealth, says the state and cause). PRIVATE STACK ONLY (tools/spawnhealth_stack.sh, client port 21970); never the
 * live stack.
 *
 * Per visit: GM quick teleport to the spawnpoint's table position (+1.5 m), hold (position stream), poll the snapshot every
 * 2 s; SPAWNED as soon as the snapshot shows a live monster (body created) of that spawnpoint, NOT_SPAWNED after
 * --wait seconds (state / detail / cause from the snapshot at that moment). Two visits never run at the same time in one
 * linked group or within --spacing metres of each other (a neighbour's sensor would blur the attribution). Characters run in
 * god mode (gnw FO 2) so the monsters they wake do not end the sweep.
 *
 * java -cp ... dfhost.frontend.SpawnSweep --port 21970 --snapshot data/spawnhealth_private.tsv --out results.tsv
 *      [--clients 6] [--wait 200] [--spacing 450] [--names a,b,...] [--sample N] [--seed S] [--all] [--account sweep]
 * Exit code 0 when every visited spawnpoint spawned, 1 when some did not (the report says which and why), 2 on setup errors.
 */
public final class SpawnSweep {
    static final String R = dfhost.Home.path("data/dev/dfdata/xml-files/");

    static final class Sp {
        String name, level, resources = "";
        float x, y, z, radius;
        int group = -1;
        String result, state = "", detail = "", cause = "";
        double seconds;
    }

    static final class Visit {
        EconomyTest.C c;
        Sp sp;
        long startMs;
        int createdAtStart = -1;
    }

    /** --same-group: visit members of one linked group at the same time (players at two members must both see monsters). */
    static boolean sameGroup = false;
    static long holdMs = 0;
    static boolean god = true;

    static void log(String s) { EconomyTest.out.println(EconomyTest.ts() + " " + s); EconomyTest.out.flush(); }

    public static void main(String[] args) throws Exception {
        int clients = 6, sample = 0;
        long waitMs = 200000, seed = 23;
        float spacing = 450f;
        String names = null, snapshot = dfhost.Home.path("data/spawnhealth_private.tsv"), outPath = dfhost.Home.path("data/spawnsweep_results.tsv"), account = "sweep";
        boolean all = false, despawnCheck = true;
        for (int i = 0; i < args.length; i++) {
            if (args[i].equals("--port")) EconomyTest.port = Integer.parseInt(args[++i]);
            else if (args[i].equals("--clients")) clients = Integer.parseInt(args[++i]);
            else if (args[i].equals("--wait")) waitMs = (long) (Float.parseFloat(args[++i]) * 1000);
            else if (args[i].equals("--spacing")) spacing = Float.parseFloat(args[++i]);
            else if (args[i].equals("--names")) names = args[++i];
            else if (args[i].equals("--sample")) sample = Integer.parseInt(args[++i]);
            else if (args[i].equals("--seed")) seed = Long.parseLong(args[++i]);
            else if (args[i].equals("--all")) all = true;
            else if (args[i].equals("--no-despawn-check")) despawnCheck = false;
            else if (args[i].equals("--same-group")) sameGroup = true;
            else if (args[i].equals("--snapshot")) snapshot = args[++i];
            else if (args[i].equals("--out")) outPath = args[++i];
            else if (args[i].equals("--account")) account = args[++i];
            else if (args[i].equals("--hold")) holdMs = (long) (Float.parseFloat(args[++i]) * 1000);   // [dragon flight 2026-11-01] stay at the last spawnpoints
            else if (args[i].equals("--no-god")) god = false;                                          // [dragon flight 2026-11-01] monsters may hurt the probes
        }
        Map<String, Sp> table = loadTable();
        log("spawn table: " + table.size() + " spawnpoints in full_agon levels");
        List<Sp> todo = new ArrayList<Sp>();
        if (names != null) for (String n : names.split(",")) { Sp s = table.get(n.trim().toLowerCase()); if (s != null) todo.add(s); else log("unknown spawnpoint " + n); }
        if (all) { todo.clear(); todo.addAll(table.values()); }
        else if (sample > 0) {
            List<Sp> rest = new ArrayList<Sp>(table.values());
            rest.removeAll(todo);
            Collections.shuffle(rest, new Random(seed));
            for (int i = 0; i < rest.size() && todo.size() < sample + (names == null ? 0 : names.split(",").length); i++) todo.add(rest.get(i));
        }
        if (todo.isEmpty()) { log("nothing to visit"); System.exit(2); }
        log("visiting " + todo.size() + " spawnpoints with " + clients + " characters, wait " + waitMs / 1000 + " s, spacing " + spacing + " m");

        EconomyTest.loadResourceTree();
        EconomyTest.table = ProxyTable.loadDefault();
        EconomyTest.msgs = new Msgs(new ProxyCodec(EconomyTest.table));
        EconomyTest.t0 = System.currentTimeMillis();
        List<EconomyTest.C> cs = new ArrayList<EconomyTest.C>();
        for (int i = 1; i <= clients; i++) {
            EconomyTest.C c = new EconomyTest.C();
            c.account = account + i;
            if (!HoldingsTest.enter(c)) { log("FAIL login " + c.account); System.exit(2); }
            if (god) godMode(c);
            cs.add(c);
        }
        log("logged in " + cs.size() + "; waiting 30 s for the AI node's first snapshot");
        tickAll(cs, 30000);

        List<Sp> queue = new ArrayList<Sp>(todo);
        Map<EconomyTest.C, Visit> running = new LinkedHashMap<EconomyTest.C, Visit>();
        List<Sp> done = new ArrayList<Sp>();
        long lastPoll = 0;
        Map<String, String[]> snap = new HashMap<String, String[]>();
        while (!queue.isEmpty() || !running.isEmpty()) {
            for (EconomyTest.C c : cs) {
                if (running.containsKey(c) || c.closed) continue;
                Sp next = pick(queue, running, spacing);
                if (next == null) break;
                queue.remove(next);
                Visit v = new Visit();
                v.c = c; v.sp = next; v.startMs = System.currentTimeMillis();
                String[] row = snap.get(next.name);
                v.createdAtStart = row == null ? 0 : Integer.parseInt(row[10]);
                running.put(c, v);
                teleport(c, next);
                log("visit " + next.name + " (" + Math.round(next.x) + ", " + Math.round(next.y) + ", " + Math.round(next.z) + ") r=" + Math.round(next.radius)
                        + (next.group >= 0 ? " linked group " + next.group : "") + " by " + c.account + "; created so far " + v.createdAtStart);
            }
            tickAll(cs, 500);
            long now = System.currentTimeMillis();
            if (now - lastPoll >= 2000) {
                lastPoll = now;
                snap = readSnapshot(snapshot);
                for (Visit v : new ArrayList<Visit>(running.values())) {
                    String[] row = snap.get(v.sp.name);
                    boolean spawned = false;
                    if (row != null) {
                        int created = Integer.parseInt(row[10]), alive = Integer.parseInt(row[8]);
                        spawned = alive > 0;   // a monster body exists (the GameLogic created it); a creation alone (pending) is not enough
                        v.sp.state = row[5]; v.sp.detail = row[6]; v.sp.cause = row[14];
                    } else {
                        v.sp.state = "absent"; v.sp.detail = "not in the AI node's snapshot (never created or self-destructed)"; v.sp.cause = "absent";
                    }
                    boolean timeout = now - v.startMs >= waitMs || v.c.closed || (row == null && now - v.startMs > 20000);
                    if (spawned || timeout) {
                        v.sp.result = spawned ? "SPAWNED" : "NOT_SPAWNED";
                        v.sp.seconds = (now - v.startMs) / 1000.0;
                        if (!spawned && v.sp.cause.length() == 0) v.sp.cause = "state:" + key(v.sp.state);
                        log(v.sp.result + " " + v.sp.name + " after " + Math.round(v.sp.seconds) + " s: " + v.sp.state + (v.sp.detail.length() > 0 ? " (" + v.sp.detail + ")" : "")
                                + (spawned ? "" : " cause " + v.sp.cause));
                        running.remove(v.c);
                        done.add(v.sp);
                    }
                }
            }
        }
        if (holdMs > 0) { log("holding the characters at their last spawnpoints for " + holdMs / 1000 + " s"); tickAll(cs, holdMs); }
        if (despawnCheck) despawn(cs, done, table, snapshot);
        report(done, outPath);
        for (EconomyTest.C c : cs) { try { c.login.c.close(); } catch (Throwable ignored) { } }
        int bad = 0;
        for (Sp s : done) if (!"SPAWNED".equals(s.result)) bad++;
        System.exit(bad == 0 ? 0 : 1);
    }

    /**
     * The other half of the rule: when the players leave, the monsters go. All characters move to a spot with no spawnpoint
     * within 600 m, then after 170 s (the original hold is 90-150 s, eal.fbP, then eal.a(NOPLAYERS) ends the monsters) every
     * visited spawnpoint must have no live monster left; one that still has some is marked DESPAWN_FAIL.
     */
    static void despawn(List<EconomyTest.C> cs, List<Sp> done, Map<String, Sp> table, String snapshot) throws Exception {
        Sp park = null;
        outer:
        for (int gx = -14000; gx <= 14000 && park == null; gx += 500) {
            for (int gz = -14000; gz <= 14000; gz += 500) {
                boolean free = true;
                for (Sp s : table.values()) { float dx = s.x - gx, dz = s.z - gz; if (dx * dx + dz * dz < 600f * 600f) { free = false; break; } }
                if (free) { park = new Sp(); park.name = "park"; park.x = gx; park.y = 400f; park.z = gz; break outer; }
            }
        }
        if (park == null) { log("despawn check: no free parking spot"); return; }
        for (EconomyTest.C c : cs) teleport(c, park);
        log("despawn check: all characters parked at (" + park.x + ", " + park.z + "); waiting 170 s");
        tickAll(cs, 170000);
        Map<String, String[]> snap = readSnapshot(snapshot);
        int bad = 0;
        for (Sp s : done) {
            String[] row = snap.get(s.name);
            if (row == null) continue;
            int alive = Integer.parseInt(row[8]);
            if (alive > 0) { bad++; s.result = "DESPAWN_FAIL"; s.cause = "despawn: " + alive + " monster(s) left, state " + row[5]; log("DESPAWN_FAIL " + s.name + ": " + alive + " alive, " + row[5]); }
        }
        log("despawn check: " + (done.size() - bad) + " of " + done.size() + " visited spawnpoints have no monster left after the players went away");
    }

    static String key(String state) { int i = state.indexOf(' '); return i > 0 ? state.substring(0, i) : state; }

    static Sp pick(List<Sp> queue, Map<EconomyTest.C, Visit> running, float spacing) {
        for (Sp s : queue) {
            boolean ok = true;
            for (Visit v : running.values()) {
                if (s.group >= 0 && s.group == v.sp.group && !sameGroup) { ok = false; break; }
                float dx = s.x - v.sp.x, dz = s.z - v.sp.z;
                if (dx * dx + dz * dz < spacing * spacing && !(sameGroup && s.group >= 0 && s.group == v.sp.group)) { ok = false; break; }
            }
            if (ok) return s;
        }
        return null;
    }

    static void tickAll(List<EconomyTest.C> cs, long ms) throws Exception {
        long end = System.currentTimeMillis() + ms, next = 0;
        while (System.currentTimeMillis() < end) {
            long now = System.currentTimeMillis();
            boolean send = now >= next;
            if (send) next = now + 100;
            for (EconomyTest.C c : cs) {
                if (c.closed) continue;
                if (send) EconomyTest.sendExx(c);
                EconomyTest.drain(c, 2);
            }
        }
    }

    static void godMode(EconomyTest.C c) throws Exception {
        Object gnw = EconomyTest.msgs.create(EconomyTest.P_GNW, EconomyTest.proxyGuid(c), EconomyTest.serverGuid(c, c.playerObj));
        EconomyTest.msgs.set(gnw, "FO", 2);
        EconomyTest.msgs.set(gnw, "hwl", Boolean.TRUE);
        EconomyTest.send(c, gnw);
    }

    static void teleport(EconomyTest.C c, Sp s) throws Exception {
        Object gnw = EconomyTest.msgs.create(EconomyTest.P_GNW, EconomyTest.proxyGuid(c), EconomyTest.serverGuid(c, c.playerObj));
        EconomyTest.msgs.set(gnw, "FO", 6);
        EconomyTest.msgs.set(gnw, "hwl", Boolean.TRUE);
        EconomyTest.msgs.set(gnw, "Position", new spenefett.util.SFVector3(s.x, s.y + 1.5f, s.z));
        EconomyTest.send(c, gnw);
        c.x = s.x; c.y = s.y + 1.5f; c.z = s.z;
    }

    static Map<String, String[]> readSnapshot(String path) {
        Map<String, String[]> m = new HashMap<String, String[]>();
        try {
            BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(path), "UTF-8"));
            try {
                String line;
                while ((line = r.readLine()) != null) {
                    if (line.startsWith("#") || line.startsWith("name\t")) continue;
                    String[] t = line.split("\t", -1);
                    if (t.length >= 17) m.put(t[0], t);
                }
            } finally {
                r.close();
            }
        } catch (Exception e) {
            // the AI node renames the file every few seconds; the next poll reads it
        }
        return m;
    }

    static String read(String p) throws Exception {
        // [audit3 r1 2026-10-27] Java 6 API (every host build uses the Java 6 rt.jar; java.nio.file did not compile there)
        FileInputStream in = new FileInputStream(new File(p));
        try {
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[65536];
            for (int n; (n = in.read(buf)) > 0;) out.write(buf, 0, n);
            return new String(out.toByteArray(), "UTF-8");
        } finally {
            in.close();
        }
    }

    static Map<String, Sp> loadTable() throws Exception {
        Map<String, Sp> out = new TreeMap<String, Sp>();
        String t = read(R + "zones/dynamic_objects_spawnpoints.xml");
        Matcher lv = Pattern.compile("<Level>\\s*<Guid>\\s*<SFInteger Value=\"(\\d+)\"/>(.*?)</Level>", Pattern.DOTALL).matcher(t);
        Pattern e = Pattern.compile("X=\"([-\\d.]+)\" Y=\"([-\\d.]+)\" Z=\"([-\\d.]+)\".*?<SFString Value=\"([^\"]+)\\.xml\"/>", Pattern.DOTALL);
        while (lv.find()) {
            String level = lv.group(1);
            if (level.equals("1502") || level.equals("1504") || level.equals("1505") || level.equals("1508")) continue;   // test levels, not in full_agon
            Matcher m = e.matcher(lv.group(2));
            while (m.find()) {
                Sp s = new Sp();
                s.name = m.group(4).toLowerCase(); s.level = level;
                s.x = Float.parseFloat(m.group(1)); s.y = Float.parseFloat(m.group(2)); s.z = Float.parseFloat(m.group(3));
                File d = new File(R + "object/spawnpoint/" + m.group(4) + ".xml");
                if (d.isFile()) {
                    String x = read(d.getPath());
                    Matcher r = Pattern.compile("<Radius>\\s*<SFFloat Value=\"([\\d.]+)\"").matcher(x);
                    if (r.find()) s.radius = Float.parseFloat(r.group(1));
                    Matcher res = Pattern.compile("<SFResourceName>\\s*<SFString Value=\"([^\"]+)\"").matcher(x);
                    while (res.find()) s.resources += (s.resources.length() > 0 ? ";" : "") + res.group(1);
                }
                if (!out.containsKey(s.name)) out.put(s.name, s);
            }
        }
        String g = read(R + "object/spawnpoint/links/spawnlinkedgroups.xml");
        Matcher gm = Pattern.compile("<LinkedGroup Value=\"\\w+\">(.*?)</LinkedGroup>", Pattern.DOTALL).matcher(g);
        int gi = 0;
        while (gm.find()) {
            Matcher n = Pattern.compile("Value=\"([^\"]+)\\.xml\"").matcher(gm.group(1));
            while (n.find()) { Sp s = out.get(n.group(1).toLowerCase()); if (s != null) s.group = gi; }
            gi++;
        }
        return out;
    }

    static void report(List<Sp> done, String outPath) throws Exception {
        Map<String, Integer> byCause = new TreeMap<String, Integer>();
        int ok = 0;
        double okSecs = 0;
        PrintWriter w = new PrintWriter(outPath, "UTF-8");
        try {
            w.println("name\tlevel\tx\ty\tz\tradius\tgroup\tresources\tresult\tseconds\tstate\tdetail\tcause");
            for (Sp s : done) {
                w.println(s.name + "\t" + s.level + "\t" + s.x + "\t" + s.y + "\t" + s.z + "\t" + s.radius + "\t" + s.group + "\t" + s.resources + "\t" + s.result + "\t"
                        + Math.round(s.seconds) + "\t" + s.state + "\t" + s.detail + "\t" + s.cause);
                if ("SPAWNED".equals(s.result)) { ok++; okSecs += s.seconds; }
                else { Integer n = byCause.get(s.cause); byCause.put(s.cause, n == null ? 1 : n + 1); }
            }
        } finally {
            w.close();
        }
        log("SWEEP RESULT: visited " + done.size() + ", spawned " + ok + (ok > 0 ? " (mean " + Math.round(okSecs / ok) + " s to the first monster)" : "")
                + ", not spawned " + (done.size() - ok) + " by cause " + byCause + "; per spawnpoint: " + outPath);
    }
}
