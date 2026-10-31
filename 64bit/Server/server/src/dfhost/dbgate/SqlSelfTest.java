package dfhost.dbgate;

import java.io.File;
import java.util.Arrays;

/**
 * Offline checks of {@link SqlEngine} against the statement shapes the game sends (no network).
 * Run: java -cp classes dfhost.dbgate.SqlSelfTest [scratchDir]
 */
public final class SqlSelfTest {
    private static int fails = 0;

    public static void main(String[] args) throws Exception {
        File d = new File(args.length > 0 ? args[0] : System.getProperty("java.io.tmpdir") + "/dbgate_selftest");
        if (d.isDirectory()) {
            for (File f : d.listFiles()) {
                f.delete();
            }
        }
        SqlEngine e = new SqlEngine(d);
        e.loadSchemaFile(new File(dfhost.Home.path("Source/server_host/dbgate/schema.txt")));
        e.register("loadPlayerDBPersistence", new SqlEngine.Procedure() {
            public SqlEngine.Result call(SqlEngine en, java.util.List<Object> a) {
                return new SqlEngine.Result();
            }
        });

        SqlEngine.Result r = e.execute("SELECT MAX(CharacterID) FROM historic_characters");
        check("max over empty: one NULL row of INT", r.rows.size() == 1 && r.rows.get(0)[0] == null && r.types[0] == SqlEngine.Type.INT);

        r = e.execute("SELECT COUNT(*) FROM login_characters where GameID=1 AND WorldID=1 AND AccountID=7 AND Enabled=1");
        check("count empty = 0 BIGINT", r.rows.size() == 1 && Long.valueOf(0).equals(r.rows.get(0)[0]) && r.types[0] == SqlEngine.Type.BIGINT);

        r = e.execute("SELECT * from login_characters WHERE GameID=1 AND WorldID=1 AND ( (CharacterID=50001) OR (FirstName='Testa' AND LastName='Probe'))");
        check("dup check empty", r.rows.isEmpty());

        r = e.execute("INSERT INTO login_characters(AccountID, GameID, WorldID, CharacterID, FirstName, LastName, Race, Gender, LastUpdate, Enabled) VALUES(7, 1, 1, 50001, 'Testa', 'Probe', 1, 1, NOW(), 1)");
        check("insert 1", r.rowsAffected == 1 && r.errorCode == 0);

        r = e.execute("SELECT * from login_characters WHERE GameID=1 AND WorldID=1 AND ( (CharacterID=50001) OR (FirstName='testa' AND LastName='PROBE'))");
        check("dup check finds 1 (case-insensitive)", r.rows.size() == 1);

        r = e.execute("SELECT COUNT(*) FROM login_characters where GameID=1 AND WorldID=1 AND AccountID=7 AND Enabled=1");
        check("count = 1", Long.valueOf(1).equals(r.rows.get(0)[0]));

        e.upsertRow("login_accounts", new String[] {"AccountID", "Username"}, new Object[] {7L, "tester"}, new String[] {"AccountID"}, true);
        r = e.execute("SELECT login_characters.AccountID, login_accounts.Username from login_characters, login_accounts where login_characters.AccountID=login_accounts.AccountID and login_characters.CharacterID=50001 and login_characters.GameID=1 and login_characters.WorldID=1");
        check("join account info", r.rows.size() == 1 && r.types[0] == SqlEngine.Type.INT && r.types[1] == SqlEngine.Type.STRING
                && "tester".equals(r.rows.get(0)[1]));

        r = e.execute("SELECT AccountID, CharacterID, FirstName, LastName, Race, Gender, unix_timestamp(LastUpdate), Enabled FROM login_characters WHERE GameID=1 AND WorldID=1 AND AccountID=7 LIMIT 100");
        check("character list", r.rows.size() == 1 && r.types[6] == SqlEngine.Type.BIGINT && ((Long) r.rows.get(0)[6]) > 1000000000L);

        r = e.execute("Call loadPlayerDBPersistence(1, 1, 50001)");
        check("call -> empty", r.rows.isEmpty());

        r = e.execute("DELETE FROM player_ignore_list WHERE GameID=1 AND WorldID=1 AND CharacterID=50001");
        check("delete none", r.rowsAffected == 0 && r.errorCode == 0);
        r = e.execute("INSERT INTO player_ignore_list(`GameID`,`WorldID`,`CharacterID`,`TargetCharacterID`) VALUES (1,1,50001,50002),(1,1,50001,50003)");
        check("multi-row insert", r.rowsAffected == 2);
        r = e.execute("Replace Into player_ignore_list (`GameID`,`WorldID`,`CharacterID`,`TargetCharacterID`) Values(1,1,50001,50002)");
        check("replace", r.rowsAffected == 2 && e.rowCount("player_ignore_list") == 2);

        r = e.execute("Insert INTO login_character_state (`GameID` , `WorldID` , `CharacterID` , `State` , `Time_Change_State` ) VALUES ('1', '1','50001', '1',NOW()) On Duplicate Key Update State=1,Time_Change_State=NOW()");
        r = e.execute("Insert INTO login_character_state (`GameID` , `WorldID` , `CharacterID` , `State` , `Time_Change_State` ) VALUES ('1', '1','50001', '2',NOW()) On Duplicate Key Update State=2,Time_Change_State=NOW()");
        r = e.execute("SELECT State FROM login_character_state WHERE CharacterID=50001");
        check("on duplicate key update", r.rows.size() == 1 && Long.valueOf(2).equals(r.rows.get(0)[0]));

        r = e.execute("DELETE FROM login_characters WHERE GameID=1 AND WorldID=1 AND CharacterID=50001 LIMIT 1");
        check("delete limit 1", r.rowsAffected == 1);

        r = e.execute("Select cast(sum(Kills) As Unsigned) as Kills,cast(sum(Deaths) As Unsigned) as Deaths From player_pve_overview Where GameID=1 And WorldID=1 And CharacterID=50001");
        check("sum over unknown table -> one NULL row BIGINT", r.rows.size() == 1 && r.rows.get(0)[0] == null && r.types[0] == SqlEngine.Type.BIGINT
                && "Kills".equals(r.names[0]));

        r = e.execute("SELECT x FROM (SELECT 1 AS x) t");
        check("derived table (was unsupported before the clan work)", r.rows.size() == 1 && Long.valueOf(1).equals(r.rows.get(0)[0]));
        try {
            e.execute("SELECT x FROM a RIGHT JOIN b ON a.x=b.x");
            check("right join unsupported", false);
        } catch (SqlEngine.Unsupported u) {
            check("right join unsupported: " + u.getMessage(), true);
        }

        r = e.execute("SELECT a.CharacterID, b.Username FROM login_characters a LEFT JOIN login_accounts b ON a.AccountID = b.AccountID ORDER BY a.CharacterID DESC");
        check("left join on empty left", r.rows.isEmpty() && r.names.length == 2);

        r = e.execute("UPDATE User set FirstCharacterTS=UNIX_TIMESTAMP() WHERE AccountID=7 AND FirstCharacterTS=0");
        check("update where null=0 -> 0 rows", r.rowsAffected == 0);

        r = e.execute("SELECT 1+2, 'a' AS s, NOW() IS NOT NULL");
        check("select without from", r.rows.size() == 1 && Long.valueOf(3).equals(r.rows.get(0)[0]) && "s".equals(r.names[1]));

        e.execute("INSERT INTO login_characters(AccountID, GameID, WorldID, CharacterID, FirstName, LastName, Race, Gender, LastUpdate, Enabled) VALUES(7, 1, 1, 50002, 'Old', 'Timer', 1, 1, '2020-01-01 00:00:00', 2)");
        r = e.execute("SELECT CharacterID from login_characters WHERE GameID=1 AND WorldID=1 AND Enabled=2 AND ((LastUpdate is null) OR (LastUpdate < DATE_SUB(NOW(), INTERVAL 7 DAY)))  ORDER BY LastUpdate ASC LIMIT 100");
        check("DATE_SUB(NOW(), INTERVAL 7 DAY)", r.rows.size() == 1 && Long.valueOf(50002).equals(r.rows.get(0)[0]));
        r = e.execute("SELECT CharacterID from darkfall.login_characters, login_accounts WHERE login_characters.GameID=1 AND login_characters.Enabled=2 AND login_characters.AccountID = login_accounts.AccountID AND login_accounts.AccountID & 1 = 1 AND NOW() - INTERVAL 1 HOUR < NOW()");
        check("bitwise & and NOW() - INTERVAL", r.rows.size() == 1);

        // ---- clan system (notes/clans_impl.md): procedures and the sub-query / UNION statement shapes
        ClanProcedures.register(e);
        r = e.execute("SELECT ClanName FROM clan_names WHERE GameID=0 AND   WorldID=0 AND   ClanName=\"Iron Wolves\"");   // job.java:104
        check("clan name lookup empty", r.rows.isEmpty() && r.errorCode == 0);
        r = e.execute("call createClan(0,0,-6917529027641081855,\"clan_banner_default.jpg\",\"Motto not set\",\"Iron Wolves\",\"Here you can add info for your mighty clan\",1,1,'3:1',0,1)");
        check("createClan inserts (no rows back)", r.rows.isEmpty() && r.errorCode == 0);
        r = e.execute("call createClan(0,0,-6917529027641081800,\"x.jpg\",\"m\",\"iron WOLVES\",\"c\",1,-1,'2',0,1)");
        check("createClan duplicate name -> 1 row", r.rows.size() == 1 && r.errorCode == 0);
        r = e.execute("call updateClanGUID(0,0,-6917529027641081000,-6917529027641081855,1,1,1)");
        check("updateClanGUID ok", r.errorCode == 0);
        r = e.execute("SELECT ClanGUID FROM clan_names WHERE ClanName = 'Iron Wolves' AND GameID = 0 AND WorldID = 0");   // beo.java:2523
        check("clan_names carries the final GUID (BIGINT)", r.rows.size() == 1 && Long.valueOf(-6917529027641081000L).equals(r.rows.get(0)[0])
                && r.types[0] == SqlEngine.Type.BIGINT);
        r = e.execute("Select PublicID,PrivateID,ManagementID From clan_info Where GameID=0 And WorldID=0 And ClanGUID =-6917529027641081000");   // asd.java:178
        check("clan_info forum ids INT", r.rows.size() == 1 && Long.valueOf(1).equals(r.rows.get(0)[0]) && r.types[0] == SqlEngine.Type.INT);
        r = e.execute("SELECT AcceptMembers,AllowedRaces,AllowedAlignments,ClanName FROM clan_info WHERE ClanGUID=-6917529027641081000 AND WorldID=0 AND GameID=0");
        check("clan_info config columns", r.rows.size() == 1 && "3:1".equals(r.rows.get(0)[1]) && "1".equals(r.rows.get(0)[2]));
        // hgx.java:41 browse clans: scalar sub-query AS ROWS, correlated nothing, LIMIT
        r = e.execute("SELECT ClanGUID,(SELECT COUNT(*) FROM clan_info WHERE GameID=0 AND WorldID=0 AND ScheduledForRemoval=0 AND Counter>0) AS ROWS FROM clan_info WHERE GameID=0 AND WorldID=0 AND ScheduledForRemoval=0 AND Counter>0 ORDER BY ClanName LIMIT 0,20");
        check("scalar sub-query AS ROWS", r.rows.size() == 1 && Long.valueOf(1).equals(r.rows.get(0)[1]) && r.types[1] == SqlEngine.Type.BIGINT);
        // correlated scalar sub-query (clan_city_structure_history shape, dn.java:81)
        e.execute("INSERT INTO clan_application_list(GameID, WorldID, ClanGUID, CharacterID, TimeStamp) VALUES(0,0,-6917529027641081000,50000,NOW()),(0,0,-6917529027641081000,50001,NOW()),(0,0,7,50002,NOW())");
        r = e.execute("SELECT c.ClanGUID, ClanName, (SELECT COUNT(*) FROM clan_application_list a WHERE a.ClanGUID=c.ClanGUID) AS Applications FROM clan_info c WHERE GameID=0");
        check("correlated sub-query", r.rows.size() == 1 && Long.valueOf(2).equals(r.rows.get(0)[2]));
        // guy.java:61 recruits page: sub-query + join
        r = e.execute("SELECT clan_application_list.CharacterID,LastName,FirstName,Race,Gender,(SELECT COUNT(*) FROM clan_application_list WHERE clan_application_list.GameID=0 AND clan_application_list.WorldID=0 AND ClanGUID=-6917529027641081000) AS ROWS FROM clan_application_list, login_characters WHERE clan_application_list.GameID=0 AND clan_application_list.WorldID=0 AND ClanGUID=-6917529027641081000 AND login_characters.CharacterID=clan_application_list.CharacterID ORDER BY LastName LIMIT 0,20");
        check("recruits join + sub-query (no matching characters -> 0 rows, no error)", r.rows.isEmpty() && r.errorCode == 0);
        r = e.execute("SELECT CharacterID FROM clan_application_list WHERE ClanGUID IN (SELECT ClanGUID FROM clan_names WHERE ClanName='Iron Wolves')");
        check("IN (sub-query)", r.rows.size() == 2);
        // derived table
        r = e.execute("SELECT ResourceName, SUM(Q) AS Total FROM (SELECT ResourceName, Quantity AS Q FROM clan_vault WHERE ClanGUID=1) t GROUP BY ResourceName");
        check("derived table over empty source", r.rows.isEmpty() && r.errorCode == 0);
        // friend requests UNION (was 'unsupported' in the live log)
        r = e.execute("Select Count(CharacterID) As OtherPendingRequests From player_friend_requests Where GameID=0 And   WorldID=0 And   CharacterID=50000 Union Select Count(SenderCharacterID) As PlayerPendingRequests From player_friend_requests Where GameID=0 And   WorldID=0 And   SenderCharacterID=50000");
        check("UNION of two counts -> 1 distinct row (0)", r.rows.size() == 1 && Long.valueOf(0).equals(r.rows.get(0)[0]) && r.types[0] == SqlEngine.Type.BIGINT);
        e.execute("INSERT INTO player_friend_requests(GameID, WorldID, CharacterID, SenderCharacterID, TimeStamp) VALUES(0,0,50000,50001,NOW())");
        r = e.execute("Select Count(CharacterID) As OtherPendingRequests From player_friend_requests Where GameID=0 And WorldID=0 And CharacterID=50000 Union ALL Select Count(SenderCharacterID) As PlayerPendingRequests From player_friend_requests Where GameID=0 And WorldID=0 And SenderCharacterID=50000");
        check("UNION ALL keeps both rows (1, 0)", r.rows.size() == 2 && Long.valueOf(1).equals(r.rows.get(0)[0]) && Long.valueOf(0).equals(r.rows.get(1)[0]));
        // kill counters (jis.java:1792) and the roster harvester shape (fkq.java:68)
        r = e.execute("call updateClanMemberKillTables (0,0,'2026-10-21 12:00:00',-6917529027641081000,50000,7,50002)");
        r = e.execute("call updateClanMemberKillTables (0,0,'2026-10-21 12:01:00',-6917529027641081000,50000,7,50003)");
        check("kill counter ok", r.errorCode == 0);
        r = e.execute("Select Timestamp,clan_war_player_kill_counter_overview.CharacterID,if(clan_war_player_kill_counter_overview.CharacterID<10000000,concat(login_characters.FirstName,' ',login_characters.LastName),concat(historic_characters.FirstName,' ',historic_characters.LastName)) As PlayerName,if(clan_war_player_kill_counter_overview.CharacterID<10000000,player_info.ClanGUID,111111) As ClanGUID,if(clan_war_player_kill_counter_overview.CharacterID<10000000,player_info.Rank,-1) As Rank,Counter, (Select Count(*) From clan_war_player_kill_counter_overview Where GameID=0 And WorldID=0 And ClanGUID=-6917529027641081000) As TotalRows From clan_war_player_kill_counter_overview Left join login_characters on login_characters.CharacterID = clan_war_player_kill_counter_overview.CharacterID And login_characters.GameID = clan_war_player_kill_counter_overview.GameID And login_characters.WorldID = clan_war_player_kill_counter_overview.WorldID Left join historic_characters on historic_characters.CharacterID = clan_war_player_kill_counter_overview.CharacterID And historic_characters.GameID = clan_war_player_kill_counter_overview.GameID And historic_characters.WorldID = clan_war_player_kill_counter_overview.WorldID Left join player_info on player_info.CharacterID = clan_war_player_kill_counter_overview.CharacterID And player_info.GameID = clan_war_player_kill_counter_overview.GameID And player_info.WorldID = clan_war_player_kill_counter_overview.WorldID Where clan_war_player_kill_counter_overview.GameID=0 And clan_war_player_kill_counter_overview.WorldID=0 And clan_war_player_kill_counter_overview.ClanGUID=-6917529027641081000 Order By if(clan_war_player_kill_counter_overview.CharacterID<10000000,login_characters.FirstName,historic_characters.FirstName) LIMIT 0,20");
        check("roster fighting harvester: 1 member, Counter 2, TotalRows 1", r.rows.size() == 1 && Long.valueOf(2).equals(r.rows.get(0)[5]) && Long.valueOf(1).equals(r.rows.get(0)[6]));
        r = e.execute("call updateClanVaultTables(0,0,'2026-10-21 12:00:00',-6917529027641081000,50000,'r_Gold',250.0,'Iron Wolves',0,0)");
        r = e.execute("Select ResourceName,SUM(Quantity) As Quantity,(SELECT COUNT(DISTINCT ResourceName) FROM clan_vault_transactions WHERE WorldID=0 AND GameID=0 AND ClanGUID=-6917529027641081000) AS ROWS FROM clan_vault_transactions WHERE WorldID=0 AND GameID=0 AND ClanGUID=-6917529027641081000 GROUP BY ResourceName ORDER BY ResourceName LIMIT 0,20");
        check("vault statistics shape", r.rows.size() == 1 && "r_Gold".equals(r.rows.get(0)[0]) && Long.valueOf(1).equals(r.rows.get(0)[2]));
        r = e.execute("CALL deleteClan(0, 0, -6917529027641081000, 'Iron Wolves')");
        r = e.execute("SELECT ClanName,ClanGUID FROM clan_info WHERE ClanGUID IN(-6917529027641081000) AND WorldID=0 AND GameID=0");   // ioi.java:133
        check("deleteClan removed the clan", r.rows.isEmpty());
        // [parity dbhandlers 2026-10-30] startHighscoreManagement is a StatsProcedures procedure now (it was a ClanProcedures no-op):
        // it answers ErrorCode 0, no rows, and marks the derived highscore tables for a rebuild at their next read
        StatsProcedures.register(e);
        r = e.execute("Call startHighscoreManagement(0,0)");
        check("startHighscoreManagement (StatsProcedures): ErrorCode 0, no rows", r.errorCode == 0 && r.rows.isEmpty());

        System.out.println(fails == 0 ? "ALL OK" : fails + " FAILURE(S)");
        System.exit(fails == 0 ? 0 : 1);
    }

    private static void check(String what, boolean ok) {
        System.out.println((ok ? "ok   " : "FAIL ") + what);
        if (!ok) {
            fails++;
        }
    }

    static String dump(SqlEngine.Result r) {
        StringBuilder sb = new StringBuilder(Arrays.toString(r.names) + Arrays.toString(r.types));
        for (Object[] o : r.rows) {
            sb.append(' ').append(Arrays.toString(o));
        }
        return sb.toString();
    }
}
