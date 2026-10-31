/*
 * [spawn health 2026-10-23, notes/spawn_health.md] /spawninfo [radius] [all] (GM): the spawnpoints near the caller with their state
 * and the reason when nothing spawns. Runs on the GameLogic; the spawnpoints live on the AI node, which writes a snapshot of every
 * spawnpoint every 10 s (DfSpawnHealth, dfhost.spawnHealth.file, default ../spawnhealth_ai400.tsv from the hosts' common cwd
 * data/dev). The GameLogic reads the same file (-Ddfhost.spawnHealth.file on both when it differs).
 */
import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import spenefett.util.SFVector3;

public final class DfSpawnInfo {
    private DfSpawnInfo() { }

    static final String[] DETAILS = new String[]{
        "/spawninfo            spawnpoints within 400 m: name, distance, state, why nothing spawns",
        "/spawninfo <metres>   another radius (10-3000)",
        "/spawninfo <metres> all   also the idle ones far from you (default: the 12 nearest)",
        "States: active a/n (monsters up), spawning, cooldown <s> (respawn timer), idle (nobody in its sensor), idle:linked / waiting:linked",
        "(an EXCLUSIVE linked group runs one member at a time; 'active member' names the running one), waiting:sensor-* (sensor not ready),",
        "blocked:time-of-day / cap / gm-switch, dead:no-navmesh, gone. FAILED <cause> = a player has been inside its sensor for 3 min with no monster.",
        "The AI node writes the snapshot every 10 s; the summary line counts every spawnpoint of the world."};

    public static void run(DfChatCommands.Ctx c) throws Exception {
        float radius = 400f;
        boolean all = false;
        for (String a : c.args) {
            if (a.equalsIgnoreCase("all")) all = true;
            else try { radius = Math.max(10f, Math.min(3000f, Float.parseFloat(a))); } catch (NumberFormatException e) { c.error("Usage: /spawninfo [metres] [all]"); return; }
        }
        beo body = DfChatCommands.body(c.pso);
        if (body == null || body.bu() == null || body.bu().getPosition() == null) { c.error("spawninfo: your position is not known yet."); return; }
        SFVector3 me = body.bu().getPosition();
        File f = new File(DfSpawnHealth.file());
        if (!f.isFile()) { c.error("spawninfo: no snapshot from the AI node (" + f.getPath() + "); is the AI node running with spawn health?"); return; }
        List<String[]> rows = new ArrayList<String[]>();
        String head = null;
        BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(f), "UTF-8"));
        try {
            String line;
            while ((line = r.readLine()) != null) {
                if (line.startsWith("#spawnhealth")) { head = line; continue; }
                if (line.startsWith("name\t")) continue;
                String[] t = line.split("\t", -1);
                if (t.length < 17) continue;
                float dx = Float.parseFloat(t[1]) - me.x, dy = Float.parseFloat(t[2]) - me.y, dz = Float.parseFloat(t[3]) - me.z;
                float d = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
                if (d > radius) continue;
                String[] row = new String[t.length + 1];
                System.arraycopy(t, 0, row, 0, t.length);
                row[t.length] = String.valueOf(d);
                rows.add(row);
            }
        } finally {
            r.close();
        }
        Collections.sort(rows, new Comparator<String[]>() {
            public int compare(String[] a, String[] b) { return Float.compare(Float.parseFloat(a[a.length - 1]), Float.parseFloat(b[b.length - 1])); }
        });
        long age = -1;
        if (head != null) { try { age = (System.currentTimeMillis() - Long.parseLong(head.split("\t")[1])) / 1000; } catch (Exception e) { } }
        c.say("Spawnpoints within " + Math.round(radius) + " m of (" + Math.round(me.x) + ", " + Math.round(me.y) + ", " + Math.round(me.z) + "): " + rows.size()
                + " (AI snapshot " + (age < 0 ? "?" : age + " s") + " old)");
        int shown = 0;
        for (String[] t : rows) {
            if (!all && shown >= 12) { c.say("... " + (rows.size() - shown) + " more: /spawninfo " + Math.round(radius) + " all"); break; }
            shown++;
            float d = Float.parseFloat(t[t.length - 1]);
            float sensor = Float.parseFloat(t[4]) * 1.35f;
            boolean failing = "true".equals(t[13]);
            StringBuilder b = new StringBuilder();
            b.append(t[0]).append(" ").append(Math.round(d)).append(" m").append(d <= sensor ? " (in sensor " + Math.round(sensor) + " m)" : " (sensor " + Math.round(sensor) + " m)")
             .append(": ").append(failing ? "FAILED " + t[14] + " - " : "").append(t[5]);
            if (t[6].length() > 0) b.append(", ").append(t[6]);
            if (t[11].length() > 0) b.append(" [linked ").append(t[11]).append("]");
            if (!"0".equals(t[10])) b.append(", created ").append(t[10]);
            c.say(b.toString());
        }
        if (head != null) {
            String[] h = head.split("\t", 3);
            if (h.length > 2) c.say(h[2].replaceFirst("^spawnhealth: ", "World: "));
        }
    }
}
