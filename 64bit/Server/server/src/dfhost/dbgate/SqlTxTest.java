package dfhost.dbgate;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * [savesafety 2026-10-29, notes/parity_savesafety.md] Proof of the request-scoped SQL transactions of {@link SqlEngine}
 * ({@code -Ddfhost.sql.transactions=true}). Works only on its own scratch folder (never a live database).
 *
 * <pre>
 *   java -cp classes dfhost.dbgate.SqlTxTest test &lt;empty scratch dir&gt;
 *   java -cp classes dfhost.dbgate.SqlTxTest perf &lt;COPY of a dbgate sql dir&gt; [characters=50] [rounds=20]
 * </pre>
 *
 * The money model: gold of owner X in table {@code inventory}, gold of owner Y in table {@code bank} (two owners, two table
 * files), and a {@code xfer_log} row per transfer. The procedure {@code xfer(from, to, amount, fail)} reads both balances,
 * writes the debit, optionally throws ("the server stopped between the two writes"), then writes the credit and the log row.
 * Invariant: SUM(inventory.gold) + SUM(bank.gold) never changes.
 */
public final class SqlTxTest {
    private static int fails;

    private static void check(String what, boolean ok) {
        System.out.println((ok ? "OK   " : "FAIL ") + what);
        if (!ok) {
            fails++;
        }
    }

    static long num(Object o) {
        return o == null ? 0 : o instanceof Number ? ((Number) o).longValue() : Long.parseLong(o.toString().trim());
    }

    static final int OWNERS = 10;
    static final long START = 1000;

    static SqlEngine open(File dir, boolean tx) throws Exception {
        SqlEngine e = new SqlEngine(dir);
        e.setLog(new SqlEngine.Log() {
            public void log(String line) {
                System.out.println("      [engine] " + line);
            }
        });
        e.transactions = tx;
        e.declare("inventory owner:INT gold:BIGINT key=owner");
        e.declare("bank owner:INT gold:BIGINT key=owner");
        e.declare("xfer_log id:INT src:INT dst:INT amt:BIGINT key=id auto=id");
        e.register("xfer", new SqlEngine.Procedure() {
            public SqlEngine.Result call(SqlEngine x, List<Object> a) {
                long from = num(a.get(0)), to = num(a.get(1)), amt = num(a.get(2));
                boolean fail = num(a.get(3)) == 1;
                boolean back = a.size() > 4 && num(a.get(4)) == 1;   // bank -> inventory instead of inventory -> bank
                String src = back ? "bank" : "inventory", dst = back ? "inventory" : "bank";
                long have = num(x.execute("SELECT gold FROM " + src + " WHERE owner=" + from).rows.get(0)[0]);
                long bank = num(x.execute("SELECT gold FROM " + dst + " WHERE owner=" + to).rows.get(0)[0]);
                SqlEngine.Result r = new SqlEngine.Result();
                if (have < amt) {
                    r.summary = "xfer: not enough gold";
                    return r;
                }
                // read-modify-write with literal values: the classic lost-update / duplication shape if requests interleaved
                x.execute("UPDATE " + src + " SET gold=" + (have - amt) + " WHERE owner=" + from);
                if (fail) {
                    throw new RuntimeException("forced failure between the two writes");
                }
                x.execute("UPDATE " + dst + " SET gold=" + (bank + amt) + " WHERE owner=" + to);
                x.execute("INSERT INTO xfer_log(src, dst, amt) VALUES(" + from + "," + to + "," + amt + ")");
                r.rowsAffected = 1;
                r.summary = "xfer " + amt + " from " + from + " to " + to;
                return r;
            }
        });
        e.register("seedfail", new SqlEngine.Procedure() {   // a procedure that seeds a row (upsertRow) and then fails
            public SqlEngine.Result call(SqlEngine x, List<Object> a) {
                x.upsertRow("bank", new String[] {"owner", "gold"}, new Object[] {Long.valueOf(99), Long.valueOf(5000)}, new String[] {"owner"}, true);
                throw new RuntimeException("forced failure after a seeded row");
            }
        });
        return e;
    }

    static void seed(SqlEngine e) {
        e.execute("DELETE FROM inventory");
        e.execute("DELETE FROM bank");
        e.execute("DELETE FROM xfer_log");
        for (int i = 1; i <= OWNERS; i++) {
            e.execute("INSERT INTO inventory(owner, gold) VALUES(" + i + "," + START + ")");
            e.execute("INSERT INTO bank(owner, gold) VALUES(" + i + "," + START + ")");
        }
    }

    static long total(SqlEngine e) {
        return num(e.execute("SELECT SUM(gold) FROM inventory").rows.get(0)[0]) + num(e.execute("SELECT SUM(gold) FROM bank").rows.get(0)[0]);
    }

    static long gold(SqlEngine e, String table, int owner) {
        return num(e.execute("SELECT gold FROM " + table + " WHERE owner=" + owner).rows.get(0)[0]);
    }

    static int txnLeftovers(File dir) {
        int n = 0;
        File[] fs = dir.listFiles();
        for (File f : fs == null ? new File[0] : fs) {
            if (f.getName().endsWith(".txn") || f.getName().startsWith(SqlEngine.TXN_MARK)) {
                n++;
            }
        }
        return n;
    }

    static void wipe(File dir) {
        File[] fs = dir.listFiles();
        for (File f : fs == null ? new File[0] : fs) {
            f.delete();
        }
        dir.mkdirs();
    }

    public static void main(String[] args) throws Exception {
        if (args.length >= 2 && args[0].equals("perf")) {
            perf(new File(args[1]), args.length > 2 ? Integer.parseInt(args[2]) : 50, args.length > 3 ? Integer.parseInt(args[3]) : 20);
            return;
        }
        if (args.length < 2 || !args[0].equals("test")) {
            System.out.println("usage: SqlTxTest test <empty scratch dir> | perf <COPY of a dbgate sql dir> [characters] [rounds]");
            System.exit(2);
        }
        File dir = new File(args[1]);
        if (dir.isDirectory() && new File(dir, "login_characters.tsv").isFile()) {
            System.out.println("refusing: " + dir + " looks like a real database");
            System.exit(2);
        }
        wipe(dir);
        final long T = 2 * OWNERS * START;

        // ---- T1 explicit BEGIN .. COMMIT with a failing statement between the two writes
        SqlEngine e = open(dir, true);
        seed(e);
        SqlEngine.Result r = e.execute("BEGIN; UPDATE inventory SET gold=gold-100 WHERE owner=1; INSERT INTO inventory(owner, gold) VALUES(1, 5);"
                + " UPDATE bank SET gold=gold+100 WHERE owner=2; COMMIT");
        check("T1 explicit tx, failure between the writes -> error (" + r.errorCode + ": " + r.summary + ")", r.errorCode != 0);
        check("T1 memory rolled back (inventory[1]=" + gold(e, "inventory", 1) + ", total " + total(e) + ")", gold(e, "inventory", 1) == START && total(e) == T);
        SqlEngine d = open(dir, true);
        check("T1 disk unchanged after reopen (total " + total(d) + ")", total(d) == T && gold(d, "inventory", 1) == START);
        r = e.execute("BEGIN; UPDATE inventory SET gold=gold-100 WHERE owner=1; UPDATE bank SET gold=gold+100 WHERE owner=2; COMMIT");
        d = open(dir, true);
        check("T1b explicit tx without failure commits both tables (" + r.summary + "; disk inv1=" + gold(d, "inventory", 1) + " bank2="
                + gold(d, "bank", 2) + ")", r.errorCode == 0 && gold(d, "inventory", 1) == START - 100 && gold(d, "bank", 2) == START + 100
                && total(d) == T && txnLeftovers(dir) == 0);
        r = e.execute("START TRANSACTION; UPDATE inventory SET gold=0 WHERE owner=3; ROLLBACK");
        check("T1c START TRANSACTION .. ROLLBACK restores (" + r.summary + ")", gold(e, "inventory", 3) == START && gold(open(dir, true), "inventory", 3) == START);
        r = e.execute("BEGIN; UPDATE inventory SET gold=gold-1 WHERE owner=4; UPDATE bank SET gold=gold+1 WHERE owner=4");
        check("T1d BEGIN without COMMIT in one request: committed at the request's end (" + r.summary + ")",
                gold(open(dir, true), "bank", 4) == START + 1 && total(e) == T);

        // ---- T2 CALL with a forced failure between the debit and the credit: tx ON vs OFF
        seed(e);
        r = e.execute("CALL xfer(1, 2, 300, 1)");
        check("T2 tx ON: CALL with forced failure -> error " + r.errorCode + " (" + r.summary + ")", r.errorCode != 0);
        check("T2 tx ON: nothing applied (inv1=" + gold(e, "inventory", 1) + ", total " + total(e) + ")", gold(e, "inventory", 1) == START && total(e) == T);
        check("T2 tx ON: disk unchanged (total " + total(open(dir, true)) + ")", total(open(dir, true)) == T);
        e.transactions = false;
        r = e.execute("CALL xfer(1, 2, 300, 1)");
        long lost = T - total(e);
        check("T2 tx OFF (old behaviour, for contrast): the debit stays, " + lost + " gold vanished (error " + r.errorCode + ")", lost == 300);
        check("T2 tx OFF: the loss is on disk too (total " + total(open(dir, false)) + ")", total(open(dir, false)) == T - 300);
        e.transactions = true;

        // ---- T3 the disk refuses the group commit (full disk while writing the .txn files)
        seed(e);
        e.faultSaves = 1;
        r = e.execute("CALL xfer(1, 2, 300, 0)");
        check("T3 full disk during the commit -> error 1030 (" + r.summary + ")", r.errorCode == 1030);
        check("T3 memory rolled back (total " + total(e) + ", inv1 " + gold(e, "inventory", 1) + ")", total(e) == T && gold(e, "inventory", 1) == START);
        check("T3 disk unchanged, no .txn left (" + txnLeftovers(dir) + ")", total(open(dir, true)) == T && txnLeftovers(dir) == 0);
        r = e.execute("CALL xfer(1, 2, 300, 0)");
        check("T3b the next transfer works (" + r.summary + ", disk inv1 " + gold(open(dir, true), "inventory", 1) + ")", r.errorCode == 0
                && gold(open(dir, true), "inventory", 1) == START - 300 && total(open(dir, true)) == T);

        // ---- T4 crash after the .txn files, before the commit marker -> old state at the next start
        seed(e);
        e.crashTxAt = 1;
        boolean died = false;
        try {
            e.execute("CALL xfer(1, 2, 300, 0)");
        } catch (SqlEngine.SimulatedCrash c) {
            died = true;
        }
        check("T4 simulated crash before the commit point (" + txnLeftovers(dir) + " .txn file(s) on disk)", died && txnLeftovers(dir) == 3);
        d = open(dir, true);
        check("T4 restart: old balances (inv1 " + gold(d, "inventory", 1) + ", bank2 " + gold(d, "bank", 2) + ", total " + total(d)
                + "), .txn dropped, notes " + d.recoveryNotes, gold(d, "inventory", 1) == START && gold(d, "bank", 2) == START && total(d) == T
                && txnLeftovers(dir) == 0);

        // ---- T5 crash after the commit marker and the first move -> rolled forward at the next start
        e = d;
        e.crashTxAt = 2;
        died = false;
        try {
            e.execute("CALL xfer(1, 2, 300, 0)");
        } catch (SqlEngine.SimulatedCrash c) {
            died = true;
        }
        check("T5 simulated crash after the commit point (marker + " + (txnLeftovers(dir) - 1) + " .txn left)", died && new File(dir, SqlEngine.TXN_MARK).isFile());
        d = open(dir, true);
        check("T5 restart: rolled forward (inv1 " + gold(d, "inventory", 1) + ", bank2 " + gold(d, "bank", 2) + ", total " + total(d)
                + "), notes " + d.recoveryNotes, gold(d, "inventory", 1) == START - 300 && gold(d, "bank", 2) == START + 300 && total(d) == T
                && txnLeftovers(dir) == 0);

        // ---- T6 upsertRow inside a failing CALL joins the transaction
        e = d;
        r = e.execute("CALL seedfail()");
        check("T6 seeded row of a failing CALL rolled back (" + r.summary + ")", r.errorCode != 0
                && e.execute("SELECT gold FROM bank WHERE owner=99").rows.isEmpty()
                && open(dir, true).execute("SELECT gold FROM bank WHERE owner=99").rows.isEmpty());

        // ---- T7 transactions OFF: the old no-op behaviour
        e.transactions = false;
        r = e.execute("BEGIN");
        check("T7 tx OFF: BEGIN is the old no-op (" + r.summary + ")", r.summary.equals("no-op BEGIN"));
        e.transactions = true;

        // ---- T9 derived-table joins of the journal history pages (dnp.java:56, lhg.java:62, acl.java:71), their own SELECTs
        derivedJoins();

        // ---- T8 concurrent transfers (8 threads), 10 % forced failures, tx ON: no gold created or destroyed
        for (int pass = 0; pass < 2; pass++) {
            final boolean on = pass == 0;
            wipe(dir);
            final SqlEngine c = open(dir, on);
            seed(c);
            final AtomicInteger ok = new AtomicInteger(), failed = new AtomicInteger(), moved = new AtomicInteger();
            List<Thread> ts = new ArrayList<Thread>();
            long t0 = System.nanoTime();
            for (int th = 0; th < 8; th++) {
                final int seedN = th;
                Thread t = new Thread(new Runnable() {
                    public void run() {
                        Random rnd = new Random(seedN);
                        for (int i = 0; i < 250; i++) {
                            int a = 1 + rnd.nextInt(OWNERS), b = 1 + rnd.nextInt(OWNERS);
                            SqlEngine.Result x = c.execute("CALL xfer(" + a + "," + b + "," + (1 + rnd.nextInt(200)) + "," + (rnd.nextInt(10) == 0 ? 1 : 0) + "," + rnd.nextInt(2) + ")");
                            (x.errorCode == 0 ? ok : failed).incrementAndGet();
                            if (x.errorCode == 0 && x.rowsAffected == 1) {
                                moved.incrementAndGet();
                            }
                        }
                    }
                });
                ts.add(t);
                t.start();
            }
            for (Thread t : ts) {
                t.join();
            }
            long ms = (System.nanoTime() - t0) / 1000000;
            long mem = total(c), disk = total(open(dir, on));
            long logRows = c.rowCount("xfer_log");
            long neg = num(c.execute("SELECT COUNT(*) FROM inventory WHERE gold < 0").rows.get(0)[0]);
            if (on) {
                check("T8 tx ON: 2000 concurrent transfers (" + ok + " ok, " + failed + " forced failures, " + moved + " moved gold, " + logRows + " log rows, " + ms
                        + " ms): total memory " + mem + " disk " + disk + " (expected " + T + "), negative balances " + neg + ", final rows: inventory " + c.execute("SELECT GROUP_CONCAT(gold) FROM inventory").rows.get(0)[0],
                        mem == T && disk == T && neg == 0 && logRows == moved.get() && failed.get() > 0);
            } else {
                System.out.println("INFO T8 tx OFF (old behaviour, for contrast): " + ok + " ok, " + failed + " forced failures -> total memory "
                        + mem + " disk " + disk + " (" + (T - mem) + " gold destroyed by failures between the two writes), " + ms + " ms");
            }
        }
        wipe(dir);
        System.out.println(fails == 0 ? "ALL OK" : fails + " FAILED");
        System.exit(fails == 0 ? 0 : 1);
    }

    /** [savesafety 2026-10-29] the journal's crafting / enchanting / destruction history SELECTs, as the decompile builds them. */
    static void derivedJoins() throws Exception {
        SqlEngine e = new SqlEngine(null);
        e.declare("tileids_names TileID:VARCHAR TileName:VARCHAR");
        e.declare("player_crafting_history GameID:INT WorldID:INT CharacterID:INT TimeStamp:VARCHAR ResourceName:VARCHAR Quantity:INT TileID:VARCHAR"
                + " PositionX:DOUBLE PositionY:DOUBLE PositionZ:INT SkillName:VARCHAR SkillLevel:DOUBLE");
        e.declare("player_enchanting_history GameID:INT WorldID:INT CharacterID:INT TimeStamp:VARCHAR OriginalResource:VARCHAR ResourceName:VARCHAR"
                + " ResultResource:VARCHAR TileID:VARCHAR");
        e.declare("player_destroyed_resource_history GameID:INT WorldID:INT CharacterID:INT TimeStamp:VARCHAR SkillName:VARCHAR DisplayName:VARCHAR"
                + " TileID:VARCHAR ParentResourceName:VARCHAR");
        e.execute("INSERT INTO tileids_names(TileID, TileName) VALUES('x27','The Black Ring'),('z07','Ochtli')");
        e.execute("INSERT INTO player_crafting_history(GameID,WorldID,CharacterID,TimeStamp,ResourceName,Quantity,TileID,PositionX,PositionY,PositionZ,"
                + "SkillName,SkillLevel) VALUES(0,0,50023,'2026-10-29 23:51:45.493','r_Glaive',1,'x27',7682.5,236.6,-10822,'s_Weaponsmithing',25.99)");
        e.execute("INSERT INTO player_enchanting_history(GameID,WorldID,CharacterID,TimeStamp,OriginalResource,ResourceName,ResultResource,TileID)"
                + " VALUES(0,0,50023,'2026-10-29 23:52:00.0','r_Glaive','r_Ench','r_Glaive +1','x27')");
        e.execute("INSERT INTO player_destroyed_resource_history(GameID,WorldID,CharacterID,TimeStamp,SkillName,DisplayName,TileID,ParentResourceName)"
                + " VALUES(0,0,50023,'2026-10-29 23:53:00.0','s_Mining','Iron Ore','x27','')");
        String bbb = "0", bba = "0", n3 = "50023", string3 = "", string4 = "", string = " LIMIT 0,20", string5 = "";
        String[] q = {
            // dnp.java:56 SFPlayerJournalCraftingDetailsHarvester
            "SELECT  ResourceName,Quantity,TileName,TimeStamp, (SELECT COUNT(ResourceName)  FROM  (Select TileID,ResourceName From player_crafting_history WHERE WorldID=" + bbb + " AND   GameID=" + bba + " AND   CharacterID=" + n3 + string3 + ") As TotalEntries " + " Inner Join tileids_names On tileids_names.TileID=TotalEntries.TileID" + ") From " + " (Select WorldID,GameID,TimeStamp,ResourceName,Quantity,CharacterID," + "player_crafting_history" + ".TileID FROM " + "player_crafting_history" + " WHERE WorldID=" + bbb + " AND   GameID=" + bba + " AND   CharacterID= " + n3 + string3 + ") As TotalEntries " + " Inner Join tileids_names On tileids_names.TileID=TotalEntries.TileID" + string4 + string,
            // lhg.java:62 enchanting history
            "SELECT  OriginalResource,ResourceName,ResultResource,TileName,TimeStamp, (SELECT COUNT(ResourceName)  FROM  (Select TileID,ResourceName From player_enchanting_history WHERE WorldID=" + bbb + " AND   GameID=" + bba + " AND   CharacterID=" + n3 + string3 + ") As TotalEntries " + " Inner Join tileids_names On tileids_names.TileID=TotalEntries.TileID" + ") From " + " (Select WorldID,GameID,TimeStamp,OriginalResource,ResourceName,ResultResource,CharacterID," + "player_enchanting_history" + ".TileID FROM " + "player_enchanting_history" + " WHERE WorldID=" + bbb + " AND   GameID=" + bba + " AND   CharacterID= " + n3 + string3 + ") As TotalEntries " + " Inner Join tileids_names On tileids_names.TileID=TotalEntries.TileID" + string4 + string,
            // acl.java:71 destruction details
            "SELECT  TimeStamp,SkillName,DisplayName,TileName,(SELECT COUNT(DisplayName)  FROM  (Select TileID,DisplayName From player_destroyed_resource_history WHERE WorldID=" + bbb + " AND   GameID=" + bba + string3 + " AND   CharacterID=" + n3 + string5 + ") As TotalEntries " + ")" + " FROM   (Select WorldID,GameID,TimeStamp,SkillName,CharacterID,DisplayName,player_destroyed_resource_history.TileID FROM " + "player_destroyed_resource_history" + " WHERE WorldID=" + bbb + " AND   GameID=" + bba + string3 + " AND   CharacterID=" + n3 + string5 + ") As TotalEntries " + " Inner Join tileids_names On tileids_names.TileID=TotalEntries.TileID" + string4 + string};
        String[] who = {"dnp crafting history", "lhg enchanting history", "acl destruction details"};
        int[] tileCol = {2, 3, 3};
        for (int i = 0; i < q.length; i++) {
            SqlEngine.Result r = e.execute(q[i]);
            Object[] row = r.rows.isEmpty() ? null : r.rows.get(0);
            check("T9 " + who[i] + ": " + r.rows.size() + " row(s)" + (row == null ? "" : ", TileName " + row[tileCol[i]] + ", TotalRows "
                    + row[row.length - 1]), r.errorCode == 0 && r.rows.size() == 1 && "The Black Ring".equals(row[tileCol[i]])
                    && num(row[row.length - 1]) == 1);
        }
        SqlEngine.Result r = e.execute("SELECT player_crafting_history.TileID, tileids_names.TileName FROM player_crafting_history, tileids_names"
                + " WHERE tileids_names.TileID = player_crafting_history.TileID");
        check("T9 unaliased t.col is labelled col, as MySQL (" + java.util.Arrays.toString(r.names) + ")", r.names.length == 2
                && "TileID".equals(r.names[0]) && "TileName".equals(r.names[1]));
    }

    /**
     * The SQL side of a save-all, replayed on a COPY of a real sql folder: per character the statements the game sends
     * (dbgate.log: player_info and meditation_player upserts, the player_active_quests clean-up), plus the two multi-table
     * procedures the game calls (loadPlayerDBPersistence at login, updateCraftingOverviewTable per craft). Off vs on.
     */
    static void perf(File dir, int chars, int rounds) throws Exception {
        if (!dir.isDirectory()) {
            System.out.println("no dir " + dir);
            System.exit(2);
        }
        for (int pass = 0; pass < 3; pass++) {
            boolean on = pass % 2 == 1;   // off, on, off (the first off pass also warms the JIT)
            SqlEngine e = new SqlEngine(dir);
            e.transactions = on;
            PlayerPersistenceProcedures.register(e);
            CraftingProcedures.register(e);
            long t0 = System.nanoTime();
            for (int round = 0; round < rounds; round++) {
                for (int c = 0; c < chars; c++) {
                    int id = 60000 + c;
                    e.execute("INSERT INTO player_info(GameID, WorldID, CharacterID, Alignment, ClanGUID, ClanName, Rank, LastTimePrayed) VALUES(0, 0, "
                            + id + ", 10, 0, '', 0," + round + ".0) ON DUPLICATE KEY UPDATE ClanGUID=0, ClanName = '', Alignment=10, Rank=0, LastTimePrayed="
                            + round + ".0");
                    e.execute("Insert Into meditation_player(GameID,WorldID,CharacterID,CurrentMeditationPoints,SkillProgressList,OfflineSkillingEnabled,"
                            + "ContinueSkilling) VALUES(0,0," + id + "," + round + ".0,'',0,0) On Duplicate Key Update CurrentMeditationPoints=" + round
                            + ".0,SkillProgressList='',OfflineSkillingEnabled=0,ContinueSkilling=0");
                    e.execute("DELETE FROM player_active_quests WHERE GameID=0 AND WorldID=0 AND CharacterID=" + id + " AND ScheduledForRemoval=1");
                }
            }
            long saveAll = System.nanoTime() - t0;
            t0 = System.nanoTime();
            int calls = Math.max(1, rounds * chars / 10);
            for (int i = 0; i < calls; i++) {
                e.execute("call updateCraftingOverviewTable(0,0,'2026-10-29 12:00:00.0'," + (60000 + i % chars)
                        + ",4580.0,244.3,-2530.0,'r_Glaive',1,'s_Weaponsmithing','U19',25.99)");
                e.execute("Call loadPlayerDBPersistence(0, 0, " + (60000 + i % chars) + ")");
            }
            long proc = System.nanoTime() - t0;
            System.out.println(String.format("PERF tx %-3s: save-all SQL of %d characters x %d rounds = %d statements: %.1f ms per save-all"
                    + " (%.3f ms per statement) | %d x (crafting CALL 2 tables + login CALL): %.3f ms per crafting+login pair | commits %d,"
                    + " group commits %d, rollbacks %d",
                    on ? "ON" : "OFF", chars, rounds, rounds * chars * 3, saveAll / 1e6 / rounds, saveAll / 1e6 / (rounds * chars * 3), calls,
                    proc / 1e6 / calls, e.txCommits, e.txGroupCommits, e.txRollbacks));
        }
    }
}
