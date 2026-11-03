package dfhost.dbgate;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.lang.reflect.Array;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.Arrays;
import java.util.Properties;

import dfhost.cluster.NodeLink;
import dfhost.frontend.Guid;
import dfhost.frontend.Msgs;
import dfhost.proxy.ProxyCodec;
import dfhost.proxy.ProxyTable;

/**
 * [persistence audit 2026-10-22, notes/persistence_audit.md] Offline checks of the DB gate's crash handling: torn and garbage
 * journal tails, a compaction / table rewrite interrupted between delete and rename, stale temp files, online compaction.
 *
 * <pre>
 * java -Ddbgate.compactMinBytes=4096 -cp classes;Build/All/test1048.jar dfhost.dbgate.CrashSafetyTest &lt;scratch dir&gt; [gate port]
 * </pre>
 * Prints one line per check and "ALL OK" / "FAILED n".
 *
 * [audit-3 W1-A] checks 10-19: disk full in the middle of a journal commit (batch undone, partial bytes cut), a store that
 * cannot cut back (latched, refuses, heals), the pre-W1-A in-journal tear (later records kept), a failing online compaction
 * (backs off, batch still stored), MAX_RECORD, failed table saves (error 1030, statement undone), unsupported / failed writes
 * (non-zero codes), UPDATE / multi-row INSERT / multi-statement atomicity, the player_active_quests columns, and (T12) a real
 * gate on a loopback port: a failing commit and a throwing op inside a 513 batch still get their 514 (needs test1048.jar on the
 * class path; the port defaults to 47104).
 */
public final class CrashSafetyTest {
    private static int failed = 0, passed = 0;

    private static void check(String what, boolean ok) {
        System.out.println((ok ? "ok   " : "FAIL ") + what);
        if (ok) passed++; else failed++;
    }

    private static byte[] bytes(int n, int seed) {
        byte[] b = new byte[n];
        for (int i = 0; i < n; i++) b[i] = (byte) (seed + i);
        return b;
    }

    private static void append(File f, byte[] b) throws IOException {
        FileOutputStream o = new FileOutputStream(f, true);
        try { o.write(b); } finally { o.close(); }
    }

    private static void wipe(File d) {
        File[] fs = d.listFiles();
        if (fs != null) for (File f : fs) { if (f.isDirectory()) wipe(f); f.delete(); }
    }

    /** Journal records "put guid data" (the on-disk format). */
    private static byte[] recs(long[] g, byte[][] d) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        DataOutputStream o = new DataOutputStream(b);
        for (int i = 0; i < g.length; i++) {
            o.writeByte(1); o.writeLong(g[i]); o.writeInt(d[i].length); o.write(d[i]);
        }
        o.flush();
        return b.toByteArray();
    }

    private static boolean threw(Runnable r) {
        try { r.run(); return false; } catch (RuntimeException e) { return true; }
    }

    private static int count(File dir, String prefix) {
        int n = 0;
        File[] fs = dir.listFiles();
        if (fs != null) for (File f : fs) if (f.getName().startsWith(prefix)) n++;
        return n;
    }

    public static void main(String[] args) throws Exception {
        File root = new File(args.length > 0 ? args[0] : System.getProperty("java.io.tmpdir") + "/dbgate_crashtest");
        root.mkdirs();
        wipe(root);

        // ---- 1. torn tail record (kill / power cut in the middle of an append)
        File sd = new File(root, "storage"); sd.mkdirs();
        File f = new File(sd, "objects.dat");
        ObjectStore s = new ObjectStore(f);
        s.put(1L, bytes(100, 1)); s.put(2L, bytes(200, 2)); s.flush(); s.close();
        long goodLen = f.length();
        // header of a 1000-byte put, then only 10 body bytes
        byte[] torn = new byte[13 + 10];
        torn[0] = 1; torn[8] = 3; torn[9] = 0; torn[10] = 0; torn[11] = 0x03; torn[12] = (byte) 0xE8;
        append(f, torn);
        s = new ObjectStore(f);
        check("torn tail: both good objects back", s.size() == 2 && Arrays.equals(s.get(2L), bytes(200, 2)));
        check("torn tail: reported", s.startupNotes().size() == 1 && s.startupNotes().get(0).indexOf("incomplete") >= 0);
        check("torn tail: file truncated to the last good record", f.length() == goodLen);
        check("torn tail: cut bytes kept aside", count(sd, "objects.dat.torn-") == 1);
        s.put(3L, bytes(50, 3)); s.flush(); s.close();
        s = new ObjectStore(f);
        check("append after repair: 3 objects, clean open (before the fix the new record was mis-parsed)",
                s.size() == 3 && Arrays.equals(s.get(3L), bytes(50, 3)) && s.startupNotes().isEmpty());
        s.close();

        // ---- 2. garbage tail (zeros after a power cut)
        append(f, new byte[64]);
        s = new ObjectStore(f);
        check("zero tail: invalid record detected, 3 objects kept", s.size() == 3 && s.startupNotes().size() == 1
                && s.startupNotes().get(0).indexOf("invalid record") >= 0);
        s.close();

        // ---- 3. compaction interrupted after delete, before rename (old code): journal missing, complete tmp present
        File tmp = new File(f.getPath() + ".tmp");
        if (!f.renameTo(tmp)) throw new IOException("setup");
        s = new ObjectStore(f);
        check("missing journal + complete tmp: recovered, 3 objects", s.size() == 3 && f.isFile() && !tmp.exists()
                && s.startupNotes().get(0).indexOf("recovered") >= 0);
        s.close();

        // ---- 4. crash while the tmp was being written: tmp is partial, journal valid
        append(tmp, bytes(37, 9));
        s = new ObjectStore(f);
        check("stale tmp beside a valid journal: journal used, tmp set aside", s.size() == 3 && !tmp.exists()
                && count(sd, "objects.dat.tmp.stale-") == 1);
        s.close();

        // ---- 5. online compaction (run with -Ddbgate.compactMinBytes=4096)
        s = new ObjectStore(f);
        for (int i = 0; i < 300; i++) { s.put(7L, bytes(100, i)); s.flush(); }
        long after = f.length();
        check("online compaction keeps the journal small (" + after + " bytes, min " + ObjectStore.ONLINE_COMPACT_MIN_BYTES + ")",
                ObjectStore.ONLINE_COMPACT_MIN_BYTES > 100000 || after < 20000);
        s.put(8L, bytes(10, 8)); s.flush(); s.close();
        s = new ObjectStore(f);
        check("after online compaction: latest value of 7 + new 8 + old 1..3", s.size() == 5 && Arrays.equals(s.get(7L), bytes(100, 299))
                && Arrays.equals(s.get(8L), bytes(10, 8)) && Arrays.equals(s.get(1L), bytes(100, 1)));
        s.close();

        // ---- 6. SQL table rewrite interrupted between delete and rename
        File qd = new File(root, "sql"); qd.mkdirs();
        SqlEngine e = new SqlEngine(qd);
        e.execute("INSERT INTO login_characters(AccountID, GameID, WorldID, CharacterID, FirstName, LastName, Race, Gender, LastUpdate, Enabled) VALUES(7, 0, 0, 50001, 'Testa', 'Probe', 1, 1, NOW(), 1)");
        File tsv = new File(qd, "login_characters.tsv"), ttmp = new File(qd, "login_characters.tsv.tmp");
        check("table written, no tmp left", tsv.isFile() && !ttmp.exists());
        if (!tsv.renameTo(ttmp)) throw new IOException("setup");
        e = new SqlEngine(qd);
        SqlEngine.Result r = e.execute("SELECT FirstName FROM login_characters WHERE CharacterID=50001"), r2;
        check("missing table + complete tmp: recovered (before: table empty = every character orphaned)",
                r.rows.size() == 1 && "Testa".equals(r.rows.get(0)[0]) && e.recoveryNotes.size() == 1);
        // ---- 7. half-written tmp beside a valid table
        FileOutputStream o = new FileOutputStream(ttmp);
        o.write("#table\tlogin_characters\n#cols\tAcc".getBytes("UTF-8"));
        o.close();
        e = new SqlEngine(qd);
        r = e.execute("SELECT FirstName FROM login_characters WHERE CharacterID=50001");
        check("half-written tmp ignored, valid table used", r.rows.size() == 1 && !ttmp.exists());
        // ---- 8. replace() really replaces (and leaves no tmp)
        e.execute("UPDATE login_characters SET FirstName='Testb' WHERE CharacterID=50001");
        e = new SqlEngine(qd);
        r = e.execute("SELECT FirstName FROM login_characters WHERE CharacterID=50001");
        check("update survives a reopen", r.rows.size() == 1 && "Testb".equals(r.rows.get(0)[0]) && !ttmp.exists());

        // ---- 9. loadPlayerDBPersistence reads back what the game wrote (was an empty procedure)
        File pd = new File(root, "proc"); pd.mkdirs();
        e = new SqlEngine(pd);
        PlayerPersistenceProcedures.register(e);
        r = e.execute("Call loadPlayerDBPersistence(0, 0, 50009)");
        check("nothing stored: 0 rows (game defaults)", r.rows.isEmpty() && r.errorCode == 0);
        e.execute("Insert Into meditation_player(GameID,WorldID,CharacterID,CurrentMeditationPoints,SkillProgressList,OfflineSkillingEnabled,ContinueSkilling) VALUES(0,0,50009,1.5,'s_Old:1.0:0',0,0) On Duplicate Key Update CurrentMeditationPoints=1.5");
        e.execute("Insert Into meditation_player(GameID,WorldID,CharacterID,CurrentMeditationPoints,SkillProgressList,OfflineSkillingEnabled,ContinueSkilling) VALUES(0,0,50009,42.25,'s_Archery:0.5:1',1,0) On Duplicate Key Update CurrentMeditationPoints=42.25");
        e.execute("INSERT INTO player_info(GameID, WorldID, CharacterID, Alignment, ClanGUID, ClanName, Rank, LastTimePrayed) VALUES(0, 0, 50009, 10, 0, '', 0, 1.7926541E12)");
        r = e.execute("Call loadPlayerDBPersistence(0, 0, 50009)");
        check("newest meditation row + prayer time as BIGINT", r.rows.size() == 1 && r.rows.get(0).length == 5
                && "42.25".equals(String.valueOf(r.rows.get(0)[0])) && "s_Archery:0.5:1".equals(r.rows.get(0)[1])
                && "1".equals(String.valueOf(r.rows.get(0)[2])) && Long.valueOf(1792654100000L).equals(r.rows.get(0)[4])
                && r.types[4] == SqlEngine.Type.BIGINT);
        r = e.execute("SELECT COUNT(*) FROM meditation_player WHERE CharacterID=50009");
        check("duplicate meditation rows collapsed to one", Long.valueOf(1).equals(r.rows.get(0)[0]));
        r = e.execute("Call loadPlayerDBPersistence(0, 0, 50009)");
        check("second load same answer", r.rows.size() == 1 && "42.25".equals(String.valueOf(r.rows.get(0)[0])));

        // ================================================================== [audit-3 W1-A]
        // ---- 10. disk full in the middle of a journal commit (L1-17): batch undone, the partial bytes cut off
        File wd = new File(root, "w1a"); wd.mkdirs();
        File wf = new File(wd, "objects.dat");
        s = new ObjectStore(wf);
        s.put(1L, bytes(100, 1)); s.put(2L, bytes(200, 2)); s.flush();
        long committed = wf.length();
        s.put(1L, bytes(150, 7)); s.put(3L, bytes(300, 3)); s.delete(2L);
        s.injectFault(40);
        boolean thrown = false;
        try { s.flush(); } catch (IOException x) { thrown = true; }
        check("ENOSPC mid-commit: flush reports the failure", thrown);
        check("ENOSPC: whole batch undone in memory (1 old value, 2 back, 3 absent)", Arrays.equals(s.get(1L), bytes(100, 1))
                && Arrays.equals(s.get(2L), bytes(200, 2)) && s.get(3L) == null && s.size() == 2 && s.stagedOps() == 0);
        check("ENOSPC: partial record cut, journal = last committed length, store usable", wf.length() == committed && s.failure() == null);
        s.injectFault(-1);
        s.put(4L, bytes(64, 4)); s.flush(); s.close();
        s = new ObjectStore(wf);
        check("after ENOSPC: clean reopen with 1, 2, 4 (nothing torn, nothing set aside)", s.size() == 3 && s.startupNotes().isEmpty()
                && Arrays.equals(s.get(4L), bytes(64, 4)) && Arrays.equals(s.get(1L), bytes(100, 1)) && count(wd, "objects.dat.torn-") == 0);

        // ---- 11. the cut back itself fails (read-only journal): latched, writes refused, heals when the file is writable again
        s.put(5L, bytes(10, 5)); s.injectFault(5);
        boolean ro = wf.setReadOnly();   // the open append handle still writes 5 bytes; the truncation cannot open the file
        thrown = false;
        try { s.flush(); } catch (IOException x) { thrown = true; }
        boolean latched = s.failure() != null, refused = false;
        try { s.put(6L, bytes(10, 6)); } catch (IOException x) { refused = true; }
        check("cut back impossible: latched, next write refused, nothing applied (ro=" + ro + ")", thrown && latched && refused
                && s.get(6L) == null && s.get(5L) == null);
        wf.setWritable(true);
        s.injectFault(-1);
        s.put(6L, bytes(10, 6)); s.flush();
        check("writable again: store healed (stray bytes cut), write stored", s.failure() == null && s.heals == 1
                && Arrays.equals(s.get(6L), bytes(10, 6)));
        s.close();
        s = new ObjectStore(wf);
        check("after the heal: clean reopen with 1, 2, 4, 6", s.size() == 4 && s.startupNotes().isEmpty() && s.get(5L) == null);
        s.close();

        // ---- 12. pre-W1-A disk-full damage IN the journal: [good][partial copy of a buffer][the full buffer][later records]
        File ld = new File(root, "legacy"); ld.mkdirs();
        File lf = new File(ld, "objects.dat");
        s = new ObjectStore(lf); s.put(1L, bytes(100, 1)); s.flush(); s.close();
        byte[] buf = recs(new long[] {2L, 3L}, new byte[][] {bytes(500, 2), bytes(600, 3)});
        append(lf, Arrays.copyOf(buf, 300));
        append(lf, buf);
        append(lf, recs(new long[] {4L}, new byte[][] {bytes(70, 4)}));
        s = new ObjectStore(lf);
        check("in-journal tear: the later records are kept (1..4, 2 is the good copy)", s.size() == 4 && Arrays.equals(s.get(1L), bytes(100, 1))
                && Arrays.equals(s.get(2L), bytes(500, 2)) && Arrays.equals(s.get(3L), bytes(600, 3)) && Arrays.equals(s.get(4L), bytes(70, 4)));
        check("in-journal tear: reported as re-synchronised, damaged bytes set aside", s.startupNotes().size() == 1
                && s.startupNotes().get(0).indexOf("re-synchronised") >= 0 && count(ld, "objects.dat.torn-") == 1);
        s.put(5L, bytes(10, 5)); s.flush(); s.close();
        s = new ObjectStore(lf);
        check("in-journal tear: journal was rewritten, clean reopen with 5 objects", s.size() == 5 && s.startupNotes().isEmpty());
        s.close();

        // ---- 13. online compaction fails (tmp path blocked): batch still stored, back-off, no retry storm
        File cd = new File(root, "compactfail"); cd.mkdirs();
        File cf = new File(cd, "objects.dat");
        s = new ObjectStore(cf);
        File blocker = new File(cd, "objects.dat.tmp");
        blocker.mkdirs();   // a DIRECTORY where the compaction writes its temp file
        boolean allStored = true;
        for (int i = 0; i < 300; i++) {
            try { s.put(7L, bytes(100, i)); s.flush(); } catch (IOException x) { allStored = false; }
        }
        check("compaction failing: every batch still stored (" + s.compactFailures + " failure(s), backed off)",
                ObjectStore.ONLINE_COMPACT_MIN_BYTES > 100000 || (allStored && s.compactFailures >= 1 && s.compactFailures <= 2
                && Arrays.equals(s.get(7L), bytes(100, 299)) && s.failure() == null));
        blocker.delete();
        s.close();
        s = new ObjectStore(cf);
        check("after failed compactions: journal intact (latest value of 7)", s.size() == 1 && Arrays.equals(s.get(7L), bytes(100, 299)));

        // ---- 14. MAX_RECORD: refused in put (replay would stop there and drop every later record)
        thrown = false;
        try { s.put(9L, new byte[ObjectStore.MAX_RECORD + 1]); } catch (IOException x) { thrown = true; }
        check("record over MAX_RECORD refused, nothing staged", thrown && s.get(9L) == null && s.stagedOps() == 0);
        s.close();

        // ---- 15. a failed table save (L1-18): error 1030, the statement is undone, a later write works
        File sd2 = new File(root, "sqlfail"); sd2.mkdirs();
        e = new SqlEngine(sd2);
        e.declare("player_info GameID:INT WorldID:INT CharacterID:INT key=GameID,WorldID,CharacterID");
        e.execute("INSERT INTO player_info(GameID, WorldID, CharacterID) VALUES(0, 0, 1)");
        e.faultSaves = 1;
        r = e.execute("INSERT INTO player_info(GameID, WorldID, CharacterID) VALUES(0, 0, 2)");
        check("save fails: INSERT answers 1030 (was 0)", r.errorCode == 1030 && r.failure != null);
        check("save fails: row not kept in memory", Long.valueOf(1).equals(e.execute("SELECT COUNT(*) FROM player_info").rows.get(0)[0]));
        e.faultSaves = 1;
        r = e.execute("UPDATE player_info SET CharacterID=5 WHERE CharacterID=1");
        check("save fails: UPDATE answers 1030, row unchanged", r.errorCode == 1030
                && e.execute("SELECT CharacterID FROM player_info WHERE CharacterID=1").rows.size() == 1);
        e.faultSaves = 1;
        r = e.execute("DELETE FROM player_info WHERE CharacterID=1");
        check("save fails: DELETE answers 1030, row still there", r.errorCode == 1030
                && e.execute("SELECT CharacterID FROM player_info WHERE CharacterID=1").rows.size() == 1);
        r = e.execute("INSERT INTO player_info(GameID, WorldID, CharacterID) VALUES(0, 0, 3)");
        e = new SqlEngine(sd2);
        check("after the failures: disk = memory (rows 1, 3)", r.errorCode == 0
                && Long.valueOf(2).equals(e.execute("SELECT COUNT(*) FROM player_info").rows.get(0)[0])
                && e.execute("SELECT CharacterID FROM player_info WHERE CharacterID=2").rows.isEmpty());
        e.faultSaves = 1;
        e.upsertRow("login_accounts", new String[] {"AccountID", "Username"}, new Object[] {7L, "seed"}, new String[] {"AccountID"}, true);
        check("failed seeding save: table queued for retry", e.dirtyCount() == 1);
        check("retry stores it", e.retryDirty() == 0 && new SqlEngine(sd2).rowCount("login_accounts") == 1);

        // ---- 16. writes that cannot run answer non-zero (L1-19); a lone unsupported read keeps its old answer
        r = e.execute("Insert Into nosuchtable Values(1, 2)");
        check("INSERT without columns into an unknown table: 1146 (was 0)", r.errorCode == 1146 && r.failure != null);
        r = e.execute("Call noSuchProcedure(1, 2)");
        check("unknown procedure: 1305 (was 0)", r.errorCode == 1305);
        r = e.execute("UPDATE player_info SET CharacterID=NOSUCHFN(1) WHERE CharacterID=1");
        check("UPDATE with an unsupported function: 1064, row unchanged", r.errorCode == 1064
                && e.execute("SELECT CharacterID FROM player_info WHERE CharacterID=1").rows.size() == 1);
        final SqlEngine fe = e;
        check("lone unsupported SELECT still throws (the gate answers it empty, as before)", threw(new Runnable() {
            public void run() { fe.execute("SELECT NOSUCHFN(1) FROM player_info"); }
        }));

        // ---- 17. UPDATE / multi-row INSERT / ';' statements (L1-20)
        e.execute("INSERT INTO uptest(a, b) VALUES(1, 10), (2, 20), (3, 30)");
        r = e.execute("UPDATE uptest SET b = CASE WHEN a = 2 THEN NOSUCHFN(1) ELSE 99 END");
        r2 = e.execute("SELECT b FROM uptest ORDER BY a");
        check("UPDATE failing on row 2: error, row 1 NOT changed (was: changed in memory, unsaved)", r.errorCode != 0
                && "10".equals(String.valueOf(r2.rows.get(0)[0])) && "20".equals(String.valueOf(r2.rows.get(1)[0])));
        r = e.execute("INSERT INTO uptest(a, b) VALUES(4, 40), (5)");
        check("multi-row INSERT with a bad 2nd row: 1136, row 4 not kept", r.errorCode == 1136
                && e.execute("SELECT a FROM uptest WHERE a = 4").rows.isEmpty());
        e.declare("kt k:INT v:INT key=k");
        e.execute("INSERT INTO kt(k, v) VALUES(1, 1)");
        r = e.execute("INSERT INTO kt(k, v) VALUES(2, 2), (1, 9)");
        check("multi-row INSERT hitting a duplicate: 1062, row 2 not kept", r.errorCode == 1062
                && e.execute("SELECT k FROM kt WHERE k = 2").rows.isEmpty());
        r = e.execute("INSERT INTO kt(k, v) VALUES(3, 3); Insert Into nosuchtable2 Values(1); INSERT INTO kt(k, v) VALUES(4, 4)");
        check("';' statements: stop at the failing one and answer its error (was: ran on, answered 0)", r.errorCode == 1146
                && e.execute("SELECT k FROM kt WHERE k = 3").rows.size() == 1 && e.execute("SELECT k FROM kt WHERE k = 4").rows.isEmpty());
        e = new SqlEngine(sd2);
        check("after the failed statements: disk holds only what succeeded", e.execute("SELECT a FROM uptest").rows.size() == 3
                && e.execute("SELECT k FROM kt").rows.size() == 2);

        // ---- 18. player_active_quests: the game's 8-value INSERT now fits; an old 4-column declaration of an empty table reorders
        File qd2 = new File(root, "quests"); qd2.mkdirs();
        e = new SqlEngine(qd2);
        e.declare("player_active_quests GameID:INT WorldID:INT CharacterID:INT ScheduledForRemoval:INT");
        e.declare("player_active_quests GameID:INT WorldID:INT CharacterID:INT QuestID:INT CurrentSubQuest:INT ComplexQuestStartText:TEXT QuestGiverName:VARCHAR ScheduledForRemoval:INT key=GameID,WorldID,CharacterID,QuestID");
        r = e.execute("Insert Into player_active_quests Values(0,0,50001,12,0,'Kill 5 rats','Bob',0) On Duplicate Key Update ScheduledForRemoval=0");
        r2 = e.execute("Select ComplexQuestStartText, ScheduledForRemoval From player_active_quests Where GameID=0 And WorldID=0 And CharacterID=50001 And QuestID=12");
        check("hhp quest INSERT stored in the right columns (was error 1136)", r.errorCode == 0 && r2.rows.size() == 1
                && "Kill 5 rats".equals(r2.rows.get(0)[0]) && "0".equals(String.valueOf(r2.rows.get(0)[1])));
        e.execute("Update player_active_quests Set   ScheduledForRemoval=1 Where GameID=0 And   WorldID=0 And   CharacterID=50001 And   QuestID=12");
        r = e.execute("Insert Into player_active_quests Values(0,0,50001,12,0,'Kill 5 rats','Bob',0) On Duplicate Key Update ScheduledForRemoval=0");
        check("re-taken quest: duplicate key updates, one row", r.errorCode == 0
                && e.execute("SELECT COUNT(*) FROM player_active_quests").rows.get(0)[0].equals(Long.valueOf(1)));

        // ---- 19. T12 (L1-07): a real gate - a throwing op and a failing commit inside a 513 batch still get their 514
        gateTest(new File(root, "gate"), args.length > 1 ? Integer.parseInt(args[1]) : 47104);

        System.out.println(failed == 0 ? "ALL OK (" + passed + " checks)" : "FAILED " + failed + " of " + (passed + failed));
        System.exit(failed == 0 ? 0 : 1);
    }

    // ------------------------------------------------------------------ T12: in-process gate on a loopback port

    private static final int P_BRO = 493, P_CKF = 498, P_GKS = 499;
    private static final long SRC = Guid.make(990, 8, 1), STORAGE = Guid.make(103, 1800, 1);

    private static void gateTest(File gd, int port) throws Exception {
        try {
            Class.forName("iyj");
        } catch (ClassNotFoundException x) {
            System.out.println("skip T12 gate checks (test1048.jar not on the class path)");
            return;
        }
        gd.mkdirs();
        wipe(gd);
        File acc = new File(gd, "accounts.properties");
        FileOutputStream ao = new FileOutputStream(acc);
        ao.write("nextAccountId=1\n".getBytes("UTF-8"));
        ao.close();
        Properties p = new Properties();
        p.setProperty("dbgate.dir", gd.getPath());
        p.setProperty("dbgate.log", new File(gd, "dbgate_test.log").getPath());
        p.setProperty("dbgate.accounts", acc.getPath());
        p.setProperty("dbgate.listen", String.valueOf(port));
        p.setProperty("dbgate.verbose", "false");
        DbGateHost h = new DbGateHost(p);
        h.listen();
        ProxyCodec codec = new ProxyCodec(ProxyTable.loadDefault());
        ProxyTable table = codec.table();
        Msgs msgs = new Msgs(codec);
        Object iyj = Class.forName("iyj").newInstance();
        java.lang.reflect.Field fl = iyj.getClass().getField("jlY");
        fl.set(iyj, Array.newInstance(fl.getType().getComponentType(), 0));
        Socket so = new Socket();
        so.connect(new InetSocketAddress("127.0.0.1", port), 5000);
        so.setSoTimeout(10000);
        DataOutputStream out = new DataOutputStream(new BufferedOutputStream(so.getOutputStream()));
        DataInputStream in = new DataInputStream(new BufferedInputStream(so.getInputStream()));
        try {
            int[] cw = batch(msgs, table, out, in, 1, new int[] {2, 2}, new long[] {1001L, 1002L}, new Object[] {iyj, iyj});
            check("T12 gate: normal 513 batch -> 514, both writes ok", cw != null && cw[0] == 0 && cw[1] == 0);
            h.objectStore().injectFault(10);
            cw = batch(msgs, table, out, in, 2, new int[] {2, 1}, new long[] {1003L, 1001L}, new Object[] {iyj, null});
            check("T12 gate: journal commit fails inside the batch -> 514 STILL sent, write cW=1, read cW=0 (before: no 514, saves wedged)",
                    cw != null && cw[0] == 1 && cw[1] == 0);
            check("T12 gate: the failed write is not in the store", h.objectStore().get(1003L) == null && h.objectStore().failure() == null);
            h.objectStore().injectFault(-1);
            h.objectStore().put(1004L, new byte[] {9, 9, 9});   // bytes the codec cannot decode
            h.objectStore().flush();
            cw = batch(msgs, table, out, in, 3, new int[] {1, 2}, new long[] {1004L, 1005L}, new Object[] {null, iyj});
            check("T12 gate: an op that throws (undecodable object) -> 514, that op cW=1, the other write ok", cw != null && cw[0] == 1 && cw[1] == 0);
            cw = batch(msgs, table, out, in, 4, new int[] {2, 3}, new long[] {1006L, 1002L}, new Object[] {iyj, null});
            check("T12 gate: next batch after the failures works (no wedge)", cw != null && cw[0] == 0 && cw[1] == 0
                    && h.objectStore().get(1006L) != null && h.objectStore().get(1002L) == null);
            // [security pass 2 2026-11-01, SEC-07] a batch that MIXES deletes and writes (DfConsumeWrite: consumed pending records + the
            // character they were merged into) is all-or-nothing: the write fails (no data) -> the delete is undone too
            cw = batch(msgs, table, out, in, 5, new int[] {3, 2}, new long[] {1006L, 1007L}, new Object[] {null, null});
            check("T12 gate (SEC-07): mixed delete + failing write -> both cW=1, the deleted record is still there",
                    cw != null && cw[0] == 1 && cw[1] == 1 && h.objectStore().get(1006L) != null && h.objectStore().get(1007L) == null);
            cw = batch(msgs, table, out, in, 6, new int[] {3, 3, 2}, new long[] {1006L, 1999L, 1007L}, new Object[] {null, null, iyj});
            check("T12 gate (SEC-07): mixed deletes + write ok -> deleted (missing one = 2) and written in one commit",
                    cw != null && cw[0] == 0 && cw[1] == 2 && cw[2] == 0 && h.objectStore().get(1006L) == null && h.objectStore().get(1007L) != null);
        } finally {
            so.close();
        }
    }

    /** Sends one 513 and waits for its 514; returns the cW codes (null = no answer within the socket timeout). */
    private static int[] batch(Msgs msgs, ProxyTable table, DataOutputStream out, DataInputStream in, int ctx, int[] type, long[] guid,
            Object[] data) throws Exception {
        Class<?> broCls = table.byId(P_BRO).javaClass();
        Object arr = Array.newInstance(broCls, type.length);
        for (int i = 0; i < type.length; i++) {
            Object bro = table.byId(P_BRO).newInstance();
            msgs.set(bro, "FO", type[i]);
            msgs.set(bro, "bT", table.newGuid(guid[i]));
            if (data[i] != null) msgs.set(bro, "cNM", data[i]);
            Array.set(arr, i, bro);
        }
        Object q = msgs.create(P_CKF, SRC, STORAGE);
        msgs.set(q, "bxN", ctx);
        msgs.set(q, "dHo", arr);
        msgs.set(q, "awP", Boolean.TRUE);
        NodeLink.Frame f = msgs.toFrame(q);
        out.writeShort(f.proxyId); out.writeByte(f.flags); out.writeLong(f.src); out.writeLong(f.dst);
        out.writeInt(f.payload.length); out.write(f.payload); out.flush();
        try {
            while (true) {
                int pid = in.readUnsignedShort();
                in.readUnsignedByte();
                long src = in.readLong(), dst = in.readLong();
                byte[] pl = new byte[in.readInt()];
                in.readFully(pl);
                if (pid != P_GKS) continue;
                Object rep = msgs.decode(pid, pl, src, dst);
                if (msgs.getInt(rep, "bxN") != ctx) continue;
                Object res = msgs.get(rep, "hqH");
                int[] cw = new int[Array.getLength(res)];
                for (int i = 0; i < cw.length; i++) cw[i] = msgs.getInt(Array.get(res, i), "cW");
                return cw;
            }
        } catch (java.net.SocketTimeoutException x) {
            return null;
        }
    }
}
