package dfhost.dbgate;

import java.io.File;
import java.io.FileOutputStream;
import java.util.Properties;

/**
 * Offline check of the new-account safety net in {@link DbGateHost}: a character whose account is missing from the accounts
 * file still gets a login_accounts row, so the GL's account lookup (kys) returns one row.
 * Run: java -cp classes dfhost.dbgate.AccountSyncTest [scratchDir]
 */
public final class AccountSyncTest {
    private static int fails = 0;

    public static void main(String[] args) throws Exception {
        File d = new File(args.length > 0 ? args[0] : System.getProperty("java.io.tmpdir") + "/dbgate_accsync");
        if (d.isDirectory()) {
            File[] l = d.listFiles();
            for (File f : l) {
                if (f.isDirectory()) {
                    File[] sub = f.listFiles();
                    if (sub != null) {
                        for (File g : sub) {
                            g.delete();
                        }
                    }
                }
                f.delete();
            }
        }
        d.mkdirs();
        File schema = new File(d, "schema.txt");
        java.io.FileInputStream in = new java.io.FileInputStream(dfhost.Home.path("Source/server_host/dbgate/schema.txt"));
        FileOutputStream out = new FileOutputStream(schema);
        byte[] b = new byte[8192];
        int n;
        while ((n = in.read(b)) > 0) {
            out.write(b, 0, n);
        }
        in.close();
        out.close();
        File acc = new File(d, "accounts.properties");
        writeAccounts(acc, "account.tester.id=1\n");
        Properties p = new Properties();
        p.setProperty("dbgate.dir", d.getPath());
        p.setProperty("dbgate.log", new File(d, "dbgate.log").getPath());
        p.setProperty("dbgate.accounts", acc.getPath());
        DbGateHost h = new DbGateHost(p);
        SqlEngine e = h.sqlEngine();
        String q = "SELECT login_characters.AccountID, login_accounts.Username from login_characters, login_accounts where login_characters.AccountID=login_accounts.AccountID and login_characters.CharacterID=%d and login_characters.GameID=1 and login_characters.WorldID=1";
        e.execute("INSERT INTO login_characters(AccountID, GameID, WorldID, CharacterID, FirstName, LastName, Race, Gender, LastUpdate, Enabled) VALUES(1, 1, 1, 50000, 'A', 'One', 1, 1, NOW(), 1)");
        e.execute("INSERT INTO login_characters(AccountID, GameID, WorldID, CharacterID, FirstName, LastName, Race, Gender, LastUpdate, Enabled) VALUES(2, 1, 1, 50001, 'B', 'Two', 1, 1, NOW(), 1)");
        SqlEngine.Result r = e.execute(String.format(q, 50000));
        check("listed account joins", r.rows.size() == 1 && "tester".equals(r.rows.get(0)[1]));
        r = e.execute(String.format(q, 50001));
        check("unlisted account 2 gets a row (1 row, 2 cols, INT + STRING)", r.rows.size() == 1 && r.names.length == 2
                && r.types[0] == SqlEngine.Type.INT && r.types[1] == SqlEngine.Type.STRING && "account2".equals(r.rows.get(0)[1]));
        check("User row too", e.execute("SELECT login FROM User WHERE AccountID=2").rows.size() == 1);
        // the Frontend writes the real name later: the placeholder is replaced
        Thread.sleep(50);
        writeAccounts(acc, "account.tester.id=1\naccount.bob.id=2\n");
        r = e.execute(String.format(q, 50001));
        check("real name replaces the placeholder", r.rows.size() == 1 && "bob".equals(r.rows.get(0)[1]));
        check("no duplicate rows", e.execute("SELECT AccountID FROM login_accounts").rows.size() == 2);
        System.out.println(fails == 0 ? "ALL PASSED" : fails + " FAILED");
        System.exit(fails == 0 ? 0 : 1);
    }

    private static void writeAccounts(File f, String text) throws Exception {
        FileOutputStream o = new FileOutputStream(f);
        o.write(text.getBytes("UTF-8"));
        o.close();
    }

    private static void check(String what, boolean ok) {
        System.out.println((ok ? "ok   " : "FAIL ") + what);
        if (!ok) {
            fails++;
        }
    }
}
