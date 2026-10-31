package dfadmin;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.util.ArrayList;
import java.util.List;

/**
 * Admin window v4 (2026-10-23): what a GM keeps between sessions - pinned tasks / commands (Home), saved teleport
 * spots and the recent command lines - in one small text file next to the client (dfadmin_prefs.txt in the working
 * folder, never shipped, never sent anywhere). Format, one entry per line, tab separated:
 *   pin    <id>                     task:<id> or cmd:<word>
 *   spot   <name> <x> <y> <z>
 *   player <First Last> <tier index or empty>
 *   recent <line>
 * Pure Java; parse()/format() are what the simulator checks.
 */
public final class AdminPrefs {
    private AdminPrefs() {}

    public static final int SPOTS_MAX = 60;
    public static final List PINS = new ArrayList();     // String
    public static final List SPOTS = new ArrayList();    // String[] {name, x, y, z}
    public static final List PLAYERS = new ArrayList();  // String[] {name, tier index or ""} - the player list, newest first
    public static final int PLAYERS_MAX = 40;
    private static boolean loaded;

    public static File file() {
        return new File(System.getProperty("user.dir", "."), "dfadmin_prefs.txt");
    }

    public static synchronized void load() {
        if (loaded) return;
        loaded = true;
        File f = file();
        if (!f.isFile()) return;
        try {
            BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(f), "UTF-8"));
            try {
                StringBuilder sb = new StringBuilder();
                String l;
                while ((l = r.readLine()) != null) sb.append(l).append('\n');
                parse(sb.toString());
            } finally {
                r.close();
            }
        } catch (Exception e) {
            LogTap.note("could not read " + f + ": " + e);
        }
    }

    public static synchronized void save() {
        File f = file();
        try {
            Writer w = new OutputStreamWriter(new FileOutputStream(f), "UTF-8");
            try {
                w.write(format());
            } finally {
                w.close();
            }
        } catch (Exception e) {
            LogTap.note("could not write " + f + ": " + e);
        }
    }

    /** replaces the pins and spots; recent lines go to FieldMemory (oldest last in the file, so added in reverse) */
    public static synchronized void parse(String text) {
        PINS.clear();
        SPOTS.clear();
        PLAYERS.clear();
        List recent = new ArrayList();
        String[] lines = text.split("\n");
        for (int i = 0; i < lines.length; i++) {
            String[] p = lines[i].replace("\r", "").split("\t");
            if (p.length >= 2 && p[0].equals("pin") && p[1].length() > 0 && !PINS.contains(p[1])) PINS.add(p[1]);
            else if (p.length >= 5 && p[0].equals("spot") && TaskLines.parsePos(p[2] + "," + p[3] + "," + p[4]) != null && SPOTS.size() < SPOTS_MAX)
                SPOTS.add(new String[]{p[1], p[2], p[3], p[4]});
            else if (p.length >= 2 && p[0].equals("recent") && p[1].trim().length() > 0) recent.add(p[1]);
            else if (p.length >= 2 && p[0].equals("player") && p[1].trim().length() > 0 && PLAYERS.size() < PLAYERS_MAX)
                PLAYERS.add(new String[]{p[1].trim(), p.length >= 3 ? p[2].trim() : ""});
        }
        for (int i = recent.size() - 1; i >= 0; i--) FieldMemory.addRecent((String) recent.get(i));
    }

    public static synchronized String format() {
        StringBuilder sb = new StringBuilder("# Darkfall Infinite admin window: pinned tasks, saved spots, recent commands (tab separated)\n");
        for (int i = 0; i < PINS.size(); i++) sb.append("pin\t").append(clean((String) PINS.get(i))).append('\n');
        for (int i = 0; i < SPOTS.size(); i++) {
            String[] s = (String[]) SPOTS.get(i);
            sb.append("spot\t").append(clean(s[0])).append('\t').append(s[1]).append('\t').append(s[2]).append('\t').append(s[3]).append('\n');
        }
        for (int i = 0; i < PLAYERS.size(); i++) {
            String[] pl = (String[]) PLAYERS.get(i);
            sb.append("player\t").append(clean(pl[0])).append('\t').append(pl[1]).append('\n');
        }
        List r = FieldMemory.recent();
        for (int i = 0; i < r.size(); i++) sb.append("recent\t").append(clean((String) r.get(i))).append('\n');
        return sb.toString();
    }

    static String clean(String s) {
        return s == null ? "" : s.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ');
    }

    public static synchronized boolean pinned(String id) {
        return PINS.contains(id);
    }

    /** pin / unpin; returns the new state */
    public static synchronized boolean togglePin(String id) {
        boolean on;
        if (PINS.remove(id)) on = false;
        else {
            PINS.add(id);
            on = true;
        }
        save();
        return on;
    }

    public static synchronized void addSpot(String name, float x, float y, float z) {
        String n = name == null || name.trim().length() == 0 ? "Spot " + (SPOTS.size() + 1) : name.trim();
        for (int i = SPOTS.size() - 1; i >= 0; i--) if (((String[]) SPOTS.get(i))[0].equalsIgnoreCase(n)) SPOTS.remove(i);
        SPOTS.add(0, new String[]{n, TaskLines.one(x), TaskLines.one(y), TaskLines.one(z)});
        while (SPOTS.size() > SPOTS_MAX) SPOTS.remove(SPOTS.size() - 1);
        save();
    }

    public static synchronized void removeSpot(int i) {
        if (i >= 0 && i < SPOTS.size()) SPOTS.remove(i);
        save();
    }

    /** put a player on top of the list (tier "" = unknown / keep the known one); returns the entry */
    public static synchronized String[] notePlayer(String name, String tier) {
        String n = name == null ? "" : name.trim();
        if (n.length() == 0) return null;
        String keep = tier == null ? "" : tier;
        for (int i = PLAYERS.size() - 1; i >= 0; i--) {
            String[] p = (String[]) PLAYERS.get(i);
            if (p[0].equalsIgnoreCase(n)) {
                if (keep.length() == 0) keep = p[1];
                PLAYERS.remove(i);
            }
        }
        String[] e = new String[]{n, keep};
        PLAYERS.add(0, e);
        while (PLAYERS.size() > PLAYERS_MAX) PLAYERS.remove(PLAYERS.size() - 1);
        save();
        return e;
    }

    public static synchronized void forgetPlayer(String name) {
        for (int i = PLAYERS.size() - 1; i >= 0; i--) if (((String[]) PLAYERS.get(i))[0].equalsIgnoreCase(name)) PLAYERS.remove(i);
        save();
    }
}
