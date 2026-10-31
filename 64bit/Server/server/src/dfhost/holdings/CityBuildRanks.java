package dfhost.holdings;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.RandomAccessFile;
import java.io.Writer;
import java.nio.channels.FileLock;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Iterator;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.TreeMap;

/**
 * [city build rights 2026-10-23, notes/holdings_impl.md 9, notes/clans_impl.md 10] The per-clan "minimum clan rank that may
 * build / upgrade in the clan's cities and hamlets". Pure Java (no game classes), shared by the GameLogic (DfCityRights, the
 * check behind the patched kfi.a) and the clan web host (ClanWebHost, the "City building" page).
 *
 * The original game has no such setting: SFClanAccessLevelType.canPerformCityOperation() is a fixed General (9) and above,
 * plus the city's mayors. Here the leader (Supreme General) chooses the rank; without an entry the default is the game's own
 * officer rank (SFClanAccessLevelType.getRequiredRankForOfficer() = Lieutenant, 5). The leader can always build.
 *
 * Storage: a properties file (default data/clan_build_ranks.properties; GL: -Ddfhost.cityRights.file, its cwd is data/dev;
 * clan web: option cityRights=, default next to its log). Key = the clan name in lower case, value = "rank|Clan Name|by|time".
 * Every read re-loads the file when its modification time changed (checked at most once a second), every write takes an
 * exclusive lock on "<file>.lock", re-reads, changes one entry and replaces the file through a temp file - two processes
 * (GL and clan web) write it. Clan names are unique in the game (clan_names), and there is no rename.
 */
public final class CityBuildRanks {
    public static final int RECRUIT = 1, LIEUTENANT = 5, GENERAL = 9, SUPREME_GENERAL = 10;
    public static final int DEFAULT_RANK = LIEUTENANT;
    /** SFClanAccessLevelType ordinal -> the game's display name (getAccessLevelName) */
    public static final String[] NAMES = {"No Member", "Recruit", "Private", "Corporal", "Sergeant", "Lieutenant", "Captain", "Major",
            "Colonel", "General", "Supreme General"};

    private final File file;
    private final Map<String, Integer> ranks = new TreeMap<String, Integer>();
    private final Map<String, String> raw = new TreeMap<String, String>();
    private long loadedStamp = Long.MIN_VALUE, nextCheck = 0;

    public CityBuildRanks(File file) {
        this.file = file;
    }

    public File file() {
        return file;
    }

    public static String key(String clanName) {
        return clanName == null ? "" : clanName.trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
    }

    public static String name(int rank) {
        return rank >= 0 && rank < NAMES.length ? NAMES[rank] : "rank " + rank;
    }

    /** "Lieutenant and above" / "only the leader" */
    public static String describe(int rank) {
        return rank >= SUPREME_GENERAL ? "only the leader (Supreme General)" : name(rank) + " and above";
    }

    /**
     * A rank typed by a player or sent by a form: 1..10, a rank name with or without spaces ("supreme general",
     * "SupremeGeneral"), "officer(s)" = Lieutenant, "leader" = Supreme General, "all" / "everyone" / "members" = Recruit.
     * -1 when not understood. NoMember (0) is never a valid choice.
     */
    public static int parse(String s) {
        if (s == null) return -1;
        String t = s.trim().toLowerCase(Locale.ROOT).replaceAll("[\\s_+-]+", "");
        if (t.length() == 0) return -1;
        if (t.matches("\\d{1,2}")) {
            int n = Integer.parseInt(t);
            return n >= RECRUIT && n <= SUPREME_GENERAL ? n : -1;
        }
        if (t.equals("officer") || t.equals("officers")) return LIEUTENANT;
        if (t.equals("leader") || t.equals("leaderonly")) return SUPREME_GENERAL;
        if (t.equals("all") || t.equals("everyone") || t.equals("members") || t.equals("allmembers")) return RECRUIT;
        for (int i = RECRUIT; i < NAMES.length; i++) if (NAMES[i].toLowerCase(Locale.ROOT).replace(" ", "").equals(t)) return i;
        return -1;
    }

    /** The minimum rank of this clan (DEFAULT_RANK when the leader never chose one). */
    public synchronized int minRank(String clanName) {
        reload(false);
        Integer v = ranks.get(key(clanName));
        return v == null ? DEFAULT_RANK : v.intValue();
    }

    /** true when the clan has an explicit entry */
    public synchronized boolean isSet(String clanName) {
        reload(false);
        return ranks.containsKey(key(clanName));
    }

    /** May a member of this rank build? The leader always may. */
    public boolean canBuild(String clanName, int rank) {
        return rank >= SUPREME_GENERAL || (rank >= RECRUIT && rank >= minRank(clanName));
    }

    /** Store a new minimum rank (1..10). Returns the previous value. */
    public synchronized int set(String clanName, int rank, String by) throws IOException {
        if (rank < RECRUIT || rank > SUPREME_GENERAL) throw new IllegalArgumentException("rank " + rank);
        if (clanName == null || key(clanName).length() == 0) throw new IllegalArgumentException("no clan name");
        File dir = file.getAbsoluteFile().getParentFile();
        if (dir != null) dir.mkdirs();
        RandomAccessFile lockFile = new RandomAccessFile(new File(file.getPath() + ".lock"), "rw");
        try {
            FileLock lock = lockFile.getChannel().lock();
            try {
                reload(true);
                Integer old = ranks.get(key(clanName));
                String stamp = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT).format(new Date());
                raw.put(key(clanName), rank + "|" + clean(clanName.trim()) + "|" + clean(by == null ? "?" : by) + "|" + stamp);
                ranks.put(key(clanName), Integer.valueOf(rank));
                write();
                return old == null ? DEFAULT_RANK : old.intValue();
            } finally {
                lock.release();
            }
        } finally {
            lockFile.close();
        }
    }

    /** All explicit entries (key -> raw value), for reports. */
    public synchronized Map<String, String> entries() {
        reload(false);
        return new TreeMap<String, String>(raw);
    }

    private static String clean(String s) {
        return s.replace('|', '/').replace('\n', ' ').replace('\r', ' ');
    }

    private void reload(boolean force) {
        long now = System.currentTimeMillis();
        if (!force && now < nextCheck) return;
        nextCheck = now + 1000;
        long stamp = file.isFile() ? file.lastModified() ^ (file.length() << 40) : -1;
        if (!force && stamp == loadedStamp) return;
        loadedStamp = stamp;
        ranks.clear();
        raw.clear();
        if (stamp == -1) return;
        Properties p = new Properties();
        try {
            InputStreamReader in = new InputStreamReader(new FileInputStream(file), "UTF-8");
            try {
                p.load(in);
            } finally {
                in.close();
            }
        } catch (IOException e) {
            nextCheck = 0;   // try again on the next call (a half-written file cannot happen: we replace it)
            return;
        }
        for (Iterator<Map.Entry<Object, Object>> it = p.entrySet().iterator(); it.hasNext();) {
            Map.Entry<Object, Object> e = it.next();
            String k = key(String.valueOf(e.getKey())), v = String.valueOf(e.getValue()).trim();
            int bar = v.indexOf('|');
            int r = parse(bar < 0 ? v : v.substring(0, bar));
            if (k.length() == 0 || r < 0) continue;
            ranks.put(k, Integer.valueOf(r));
            raw.put(k, v);
        }
    }

    private void write() throws IOException {
        File tmp = new File(file.getPath() + ".tmp");
        Properties p = new Properties();
        for (Map.Entry<String, String> e : raw.entrySet()) p.setProperty(e.getKey(), e.getValue());
        FileOutputStream fo = new FileOutputStream(tmp);
        try {
            Writer w = new OutputStreamWriter(fo, "UTF-8");
            p.store(w, " Darkfall Infinite: minimum clan rank that may build in the clan's cities (notes/holdings_impl.md 9).\n"
                    + " clan name (lower case) = rank|Clan Name|set by|time ; rank 1 Recruit .. 5 Lieutenant .. 9 General .. 10 Supreme General\n"
                    + " Without an entry: 5 (Lieutenant and above). The leader can always build. Written by the GL and the clan web host.");
            w.flush();
            try {
                fo.getFD().sync();
            } catch (IOException ignored) {
            }
        } finally {
            fo.close();
        }
        dfhost.dbgate.AtomicFiles.replace(tmp, file);
        loadedStamp = file.lastModified() ^ (file.length() << 40);
    }

    /** java dfhost.holdings.CityBuildRanks <file> [clan rank]   prints / sets (offline helper and self-test with "selftest") */
    public static void main(String[] a) throws Exception {
        if (a.length == 1 && a[0].equals("selftest")) {
            File f = File.createTempFile("cbr", ".properties");
            f.delete();
            CityBuildRanks s = new CityBuildRanks(f), t = new CityBuildRanks(f);
            int fails = 0;
            fails += expect("default", s.minRank("Iron Wolves"), DEFAULT_RANK);
            fails += expect("parse officer", parse("officers"), 5);
            fails += expect("parse supreme general", parse("Supreme General"), 10);
            fails += expect("parse SupremeGeneral", parse("SupremeGeneral"), 10);
            fails += expect("parse 3", parse("3"), 3);
            fails += expect("parse 0", parse("0"), -1);
            fails += expect("parse nonsense", parse("king"), -1);
            fails += expect("parse all", parse("all"), 1);
            s.set("Iron  Wolves", 4, "test");
            Thread.sleep(1100);
            fails += expect("other instance sees the change", t.minRank("iron wolves"), 4);
            fails += expect("sergeant can", t.canBuild("Iron Wolves", 4) ? 1 : 0, 1);
            fails += expect("corporal cannot", t.canBuild("Iron Wolves", 3) ? 1 : 0, 0);
            fails += expect("leader always", t.canBuild("Iron Wolves", 10) ? 1 : 0, 1);
            t.set("Stone Wardens", 10, "test2");
            fails += expect("first entry kept", s.minRank("Iron Wolves"), 4);
            Thread.sleep(1100);
            fails += expect("second entry seen", s.minRank("STONE WARDENS"), 10);
            fails += expect("general cannot when leader only", s.canBuild("Stone Wardens", 9) ? 1 : 0, 0);
            System.out.println(fails == 0 ? "CityBuildRanks selftest ALL OK" : "CityBuildRanks selftest " + fails + " FAILED");
            f.delete();
            new File(f.getPath() + ".lock").delete();
            System.exit(fails == 0 ? 0 : 1);
        }
        CityBuildRanks s = new CityBuildRanks(new File(a.length > 0 ? a[0] : "data/clan_build_ranks.properties"));
        if (a.length >= 3) {
            int r = parse(a[a.length - 1]);
            StringBuilder clan = new StringBuilder();
            for (int i = 1; i < a.length - 1; i++) clan.append(i > 1 ? " " : "").append(a[i]);
            int old = s.set(clan.toString(), r, "console");
            System.out.println(clan + ": " + describe(old) + " -> " + describe(r));
        }
        for (Map.Entry<String, String> e : s.entries().entrySet()) System.out.println(e.getKey() + " = " + e.getValue());
        System.out.println("(default for clans without an entry: " + describe(DEFAULT_RANK) + ")");
    }

    private static int expect(String what, int got, int want) {
        System.out.println((got == want ? "ok   " : "FAIL ") + what + ": " + got + (got == want ? "" : " (want " + want + ")"));
        return got == want ? 0 : 1;
    }
}
