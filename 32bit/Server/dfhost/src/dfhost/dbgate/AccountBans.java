package dfhost.dbgate;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import java.util.TimeZone;
import java.util.TreeSet;

/**
 * [parity dbhandlers 2026-10-29, notes/parity_dbhandlers.md] Account bans. The game's GM ban ({@code /gm_ban <name> <N>m|h|d|w
 * <reason>}, client hba.af -> 16645 gnw FO 7 hwl=true hwj=minutes hwi=reason) reaches SFGamelogicDistributor ewj.k/a(fgk), which
 * looks the character up (26884), sends {@code call banuser(GameID, WorldID, GMCharacterID, AccountID, Minutes, 'Reason')}
 * (ewj.java:611, connection Darkfall, only ErrorCode is read, ewj.java:705) and kicks the character if it is online (265 fjo to
 * its client node, ewj.java:615/922). The original stored the ban in the account database of the login service, outside the
 * jar; this class is that store.
 *
 * <p>Store: {@code bans.properties} next to the Frontend's accounts file (same directory; the dbgate knows it as
 * {@code dbgate.accounts}). One entry per AccountID, written atomically (tmp + rename):
 * <pre>
 * ban.&lt;AccountID&gt;.until=&lt;epoch ms&gt;   (-1 = permanent: the client sends Integer.MAX_VALUE minutes for the top GM levels)
 * ban.&lt;AccountID&gt;.reason=text
 * ban.&lt;AccountID&gt;.by=&lt;GM CharacterID&gt;
 * ban.&lt;AccountID&gt;.at=yyyy-MM-dd HH:mm:ss UTC
 * </pre>
 * Every ban is also appended to the SQL table {@code account_ban_history} (persisted, never read by the game).
 * The login check is {@link #refusal(File, int)}; the Frontend calls it with its accounts file before it accepts a login
 * (FrontendHost.beforeSetupResponse). An expired entry simply stops refusing. Unban / list by hand:
 * {@code java -cp classes dfhost.dbgate.AccountBans <accounts.properties> list | unban <AccountID> | ban <AccountID> <minutes> <reason>}.
 */
public final class AccountBans {
    private AccountBans() { }

    public static final String FILE_NAME = "bans.properties";

    public static File banFile(File accountsFile) {
        File dir = accountsFile.getAbsoluteFile().getParentFile();
        return new File(dir, FILE_NAME);
    }

    // ------------------------------------------------------------------ store

    private static final Object LOCK = new Object();

    static Properties load(File f) {
        Properties p = new Properties();
        if (!f.isFile()) return p;
        try {
            InputStream in = new FileInputStream(f);
            try { p.load(in); } finally { in.close(); }
        } catch (IOException e) {
            System.err.println("bans: cannot read " + f + ": " + e);
        }
        return p;
    }

    static void save(File f, Properties p) throws IOException {
        File tmp = new File(f.getPath() + ".tmp");
        FileOutputStream out = new FileOutputStream(tmp);
        try {
            Writer w = new OutputStreamWriter(out, "ISO-8859-1");
            StringBuilder b = new StringBuilder("# Account bans (dfhost.dbgate.AccountBans). until = epoch ms, -1 = permanent. Remove an entry to unban.\n");
            for (String k : new TreeSet<String>(p.stringPropertyNames())) {
                b.append(escape(k, true)).append('=').append(escape(p.getProperty(k), false)).append('\n');
            }
            w.write(b.toString());
            w.flush();
            AtomicFiles.sync(out);
        } finally {
            out.close();
        }
        AtomicFiles.replace(tmp, f);
    }

    /** Properties-file escaping (ISO-8859-1 with backslash-u for the rest), like Properties.store without the date line. */
    private static String escape(String s, boolean key) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '\\': b.append("\\\\"); break;
                case '\n': b.append("\\n"); break;
                case '\r': b.append("\\r"); break;
                case '\t': b.append("\\t"); break;
                case '=': case ':': case '#': case '!': b.append('\\').append(c); break;
                case ' ': b.append(key || i == 0 ? "\\ " : " "); break;
                default:
                    if (c < 0x20 || c > 0x7e) b.append(String.format("\\u%04x", (int) c));
                    else b.append(c);
            }
        }
        return b.toString();
    }

    /** Records a ban. minutes &lt;= 0 is refused (false); minutes &gt;= Integer.MAX_VALUE / 2 means permanent. */
    public static boolean ban(File accountsFile, int accountId, long minutes, String reason, int byCharacter) throws IOException {
        if (accountId <= 0 || minutes <= 0) return false;
        long until = minutes >= Integer.MAX_VALUE / 2 ? -1L : System.currentTimeMillis() + minutes * 60000L;
        File f = banFile(accountsFile);
        synchronized (LOCK) {
            Properties p = load(f);
            String k = "ban." + accountId + ".";
            p.setProperty(k + "until", String.valueOf(until));
            p.setProperty(k + "reason", reason == null ? "" : reason);
            p.setProperty(k + "by", String.valueOf(byCharacter));
            p.setProperty(k + "at", utc(System.currentTimeMillis()));
            save(f, p);
        }
        return true;
    }

    /** Removes a ban; true when there was one. */
    public static boolean unban(File accountsFile, int accountId) throws IOException {
        File f = banFile(accountsFile);
        synchronized (LOCK) {
            Properties p = load(f);
            String k = "ban." + accountId + ".";
            boolean had = false;
            for (String n : new ArrayList<String>(p.stringPropertyNames())) {
                if (n.startsWith(k)) { p.remove(n); had = true; }
            }
            if (had) save(f, p);
            return had;
        }
    }

    // ------------------------------------------------------------------ login check (Frontend)

    private static volatile File cachedFile;
    private static volatile long cachedStamp = Long.MIN_VALUE;
    private static volatile Properties cached = new Properties();

    /**
     * The refusal text for a login of this account, or null when it is not banned (no file, no entry, expired, unreadable).
     * Re-reads the file only when its mtime / length changed. Never throws.
     */
    public static String refusal(File accountsFile, int accountId) {
        try {
            File f = banFile(accountsFile);
            long stamp = f.isFile() ? f.lastModified() * 31 + f.length() : -1L;
            Properties p;
            synchronized (LOCK) {
                if (!f.equals(cachedFile) || stamp != cachedStamp) {
                    cached = stamp == -1L ? new Properties() : load(f);
                    cachedFile = f;
                    cachedStamp = stamp;
                }
                p = cached;
            }
            String until = p.getProperty("ban." + accountId + ".until");
            if (until == null) return null;
            long u = Long.parseLong(until.trim());
            if (u != -1L && u <= System.currentTimeMillis()) return null;
            String reason = p.getProperty("ban." + accountId + ".reason", "").trim();
            return "This account is banned " + (u == -1L ? "permanently" : "until " + utc(u)) + (reason.length() > 0 ? ". Reason: " + reason : ".");
        } catch (RuntimeException e) {
            return null;
        }
    }

    static String utc(long ms) {
        SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT);
        f.setTimeZone(TimeZone.getTimeZone("UTC"));
        return f.format(new Date(ms)) + " UTC";
    }

    // ------------------------------------------------------------------ procedure

    /**
     * banuser(GameID, WorldID, GMCharacterID, AccountID, Minutes, 'Reason'). ErrorCode 0 = stored; 1105 = could not store
     * (the GL then tells the GM "Kicking and banning ... failed, due to database error!", ewj.java:705-709).
     */
    public static void register(SqlEngine sql, final File accountsFile, final Logger log) {
        sql.declare("account_ban_history GameID:INT WorldID:INT AccountID:INT ByCharacterID:INT Minutes:BIGINT Reason:VARCHAR TimeStamp:DATETIME");
        sql.register("banuser", new SqlEngine.Procedure() {
            public SqlEngine.Result call(SqlEngine e, List<Object> a) {
                SqlEngine.Result out = new SqlEngine.Result();
                if (a.size() < 6) {
                    throw new SqlEngine.Unsupported("procedure expects 6 arguments, got " + a.size());
                }
                int by = (int) num(a.get(2)), account = (int) num(a.get(3));
                long minutes = num(a.get(4));
                String reason = a.get(5) == null ? "" : a.get(5).toString();
                boolean ok;
                try {
                    ok = ban(accountsFile, account, minutes, reason, by);
                } catch (IOException x) {
                    log.log("banuser: account " + account + " NOT banned, cannot write " + banFile(accountsFile) + ": " + x);
                    out.errorCode = 1105;
                    out.summary = "banuser " + account + ": store failed";
                    return out;
                }
                if (!ok) {
                    log.log("banuser: refused (account " + account + ", minutes " + minutes + ")");
                    out.errorCode = 1105;
                    out.summary = "banuser " + account + ": invalid account or duration";
                    return out;
                }
                e.execute("INSERT INTO account_ban_history(GameID, WorldID, AccountID, ByCharacterID, Minutes, Reason, TimeStamp) VALUES("
                        + ClanProcedures.num(a, 0) + "," + ClanProcedures.num(a, 1) + "," + account + "," + by + "," + minutes + ","
                        + ClanProcedures.str(a, 5) + ", NOW())");
                String text = refusal(accountsFile, account);
                log.log("banuser: account " + account + " banned by character " + by + " for " + minutes + " minute(s): " + text);
                out.summary = "banuser " + account + ": " + minutes + " minute(s)";
                return out;
            }
        });
    }

    /** Where the procedure reports (DbGateHost.log). */
    public interface Logger {
        void log(String line);
    }

    private static long num(Object o) {
        if (o instanceof Number) return ((Number) o).longValue();
        try { return (long) Double.parseDouble(String.valueOf(o).trim()); } catch (Exception x) { return 0L; }
    }

    // ------------------------------------------------------------------ CLI

    public static void main(String[] args) throws Exception {
        if (args.length < 2) {
            System.out.println("usage: AccountBans <accounts.properties> list | unban <AccountID> | ban <AccountID> <minutes> <reason...>");
            System.exit(2);
        }
        File acc = new File(args[0]);
        if (args[1].equals("list")) {
            Properties p = load(banFile(acc));
            for (String k : new TreeSet<String>(p.stringPropertyNames())) {
                if (!k.endsWith(".until")) continue;
                int id = Integer.parseInt(k.substring(4, k.length() - 6));
                String r = refusal(acc, id);
                System.out.println(id + "  " + (r == null ? "(expired) " + p.getProperty("ban." + id + ".reason", "") : r)
                        + "  [by " + p.getProperty("ban." + id + ".by") + " at " + p.getProperty("ban." + id + ".at") + "]");
            }
        } else if (args[1].equals("unban") && args.length >= 3) {
            System.out.println(unban(acc, Integer.parseInt(args[2])) ? "unbanned" : "no ban for " + args[2]);
        } else if (args[1].equals("ban") && args.length >= 4) {
            StringBuilder r = new StringBuilder();
            for (int i = 4; i < args.length; i++) r.append(i > 4 ? " " : "").append(args[i]);
            boolean ok = ban(acc, Integer.parseInt(args[2]), Long.parseLong(args[3]), r.toString(), 0);
            System.out.println(ok ? refusal(acc, Integer.parseInt(args[2])) : "refused");
        } else {
            System.out.println("unknown command");
            System.exit(2);
        }
    }
}
