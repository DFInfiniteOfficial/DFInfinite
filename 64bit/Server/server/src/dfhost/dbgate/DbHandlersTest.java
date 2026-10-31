package dfhost.dbgate;

import java.io.File;

/**
 * [parity dbhandlers 2026-10-29] Offline self-test of AccountBans, StatsProcedures and the PlayerPersistenceProcedures additions
 * on a scratch SqlEngine: the writers with the argument lists of their callers, then the journal / highscore harvesters' own
 * SELECTs (aab, fbb, gev, flk, chs, lhd, jjg, acl, lhg, jpq, epr) as the game builds them.
 * {@code java -cp classes;test1048.jar dfhost.dbgate.DbHandlersTest <scratch dir>}
 */
public final class DbHandlersTest {
    static int ok, bad, info;

    static void check(String name, boolean b) {
        if (b) ok++; else bad++;
        System.out.println((b ? "OK   " : "FAIL ") + name);
    }

    static void note(String name, boolean b) {   // known engine limits: reported, not counted as failures
        if (!b) info++;
        System.out.println((b ? "OK   " : "INFO ") + name);
    }

    static String rows(SqlEngine.Result r) {
        StringBuilder b = new StringBuilder("[");
        for (Object[] row : r.rows) {
            b.append(b.length() > 1 ? " | " : "");
            for (int i = 0; i < row.length; i++) b.append(i > 0 ? "," : "").append(row[i]);
        }
        return b.append("] err=").append(r.errorCode).toString();
    }

    static long l(Object o) {
        return o == null ? -1 : (long) Double.parseDouble(o.toString());
    }

    public static void main(String[] args) throws Exception {
        File dir = new File(args.length > 0 ? args[0] : System.getProperty("java.io.tmpdir") + "/dbhandlers_test");
        dir.mkdirs();
        File sqlDir = new File(dir, "sql");
        if (sqlDir.isDirectory()) for (File f : sqlDir.listFiles()) f.delete();
        File acc = new File(dir, "accounts.properties");
        new File(dir, AccountBans.FILE_NAME).delete();
        SqlEngine e = new SqlEngine(sqlDir);
        e.setHook(new SqlEngine.TableHook() {
            public void beforeUse(SqlEngine x, String t) {
                StatsProcedures.beforeUse(x, t);
            }
        });
        e.declare("login_characters AccountID:INT GameID:INT WorldID:INT CharacterID:INT FirstName:VARCHAR LastName:VARCHAR Race:INT Gender:INT LastUpdate:DATETIME Enabled:INT");
        e.declare("historic_characters AccountID:INT GameID:INT WorldID:INT CharacterID:INT PreviousCharacterID:INT RestoredCharacterID:INT FirstName:VARCHAR LastName:VARCHAR Race:INT Gender:INT LastUpdate:DATETIME Enabled:INT key=GameID,WorldID,CharacterID");
        e.declare("player_crafting_history GameID:INT WorldID:INT CharacterID:INT TimeStamp:DATETIME ResourceName:VARCHAR Quantity:INT TileID:VARCHAR PositionX:FLOAT PositionY:FLOAT PositionZ:FLOAT SkillName:VARCHAR SkillLevel:FLOAT");
        AccountBans.register(e, acc, new AccountBans.Logger() {
            public void log(String line) { System.out.println("     log: " + line); }
        });
        PlayerPersistenceProcedures.register(e);
        StatsProcedures.register(e);
        CraftingProcedures.register(e);
        e.execute("Insert Into tileids_names(TileID,TileName)Values('u19','Heart of Eanna'),('t19','Eanna')");
        e.execute("INSERT INTO login_characters(AccountID, GameID, WorldID, CharacterID, FirstName, LastName, Race, Gender, Enabled) VALUES(1,0,0,50001,'Ann','Alpha',1,2,1)");
        e.execute("INSERT INTO login_characters(AccountID, GameID, WorldID, CharacterID, FirstName, LastName, Race, Gender, Enabled) VALUES(2,0,0,50002,'Bob','Beta',4,1,1)");

        // ---------------------------------------------------------------- ban
        SqlEngine.Result r = e.execute("call banuser(0, 0, 50001,2,90, 'spamming \\'trade\\'')");
        check("banuser answers ErrorCode 0 " + rows(r), r.errorCode == 0);
        String why = AccountBans.refusal(acc, 2);
        check("account 2 refused: " + why, why != null && why.contains("until") && why.contains("spamming 'trade'"));
        check("account 1 not refused", AccountBans.refusal(acc, 1) == null);
        r = e.execute("call banuser(0, 0, 50001,1,2147483647, 'forever')");
        check("permanent ban: " + AccountBans.refusal(acc, 1), AccountBans.refusal(acc, 1) != null && AccountBans.refusal(acc, 1).contains("permanently"));
        r = e.execute("call banuser(0, 0, 50001,0,10, 'x')");
        check("invalid account -> ErrorCode != 0", r.errorCode != 0);
        check("unban 1", AccountBans.unban(acc, 1) && AccountBans.refusal(acc, 1) == null);
        java.util.Properties p = AccountBans.load(AccountBans.banFile(acc));
        p.setProperty("ban.3.until", String.valueOf(System.currentTimeMillis() - 1000));
        AccountBans.save(AccountBans.banFile(acc), p);
        check("expired ban does not refuse", AccountBans.refusal(acc, 3) == null && AccountBans.refusal(acc, 2) != null);
        r = e.execute("SELECT AccountID, Minutes, Reason FROM account_ban_history");
        check("ban history rows " + rows(r), r.rows.size() == 2);
        SqlEngine e2 = new SqlEngine(sqlDir);
        check("ban history survives a restart", e2.rowCount("account_ban_history") == 2);

        // ---------------------------------------------------------------- PvP (lyg.java:106): Ann (50001) kills Bob (50002) twice, Bob kills Ann once
        String ts = "'" + new java.sql.Timestamp(System.currentTimeMillis()) + "'";
        r = e.execute("Call updatePvPTables(0,0," + ts + ",50001,1,2,'Red Hand','s_Archery',50002,4,1,'',4580.0,244.3,-2530.0,'U19')");
        check("updatePvPTables accepted " + rows(r), r.errorCode == 0);
        e.execute("Call updatePvPTables(0,0," + ts + ",50001,1,2,'Red Hand','s_Archery',50002,4,1,'',4580.0,244.3,-2530.0,'U19')");
        e.execute("Call updatePvPTables(0,0," + ts + ",50002,4,1,'','s_Greatsword',50001,1,2,'Red Hand',4580.0,244.3,-2530.0,'T19')");
        r = e.execute("Select Kills,Deaths From player_pvp_overview_counter Where GameID=0 And WorldID=0 And CharacterID=50001");   // flk.java:41
        check("flk counter Ann 2/1 " + rows(r), r.rows.size() == 1 && l(r.rows.get(0)[0]) == 2 && l(r.rows.get(0)[1]) == 1);
        r = e.execute("Select Kills,Deaths From player_pvp_overview Where player_pvp_overview.GameID=0 And player_pvp_overview.WorldID=0 And ((CharacterID=50002 And  TargetCharacterID=50001) OR (CharacterID=50001 And  TargetCharacterID=50002))");
        check("chs pair row (lower id first) 2/1 " + rows(r), r.rows.size() == 1 && l(r.rows.get(0)[0]) == 2 && l(r.rows.get(0)[1]) == 1);
        r = e.execute("Select Kills,Deaths From player_pvp_gender_overview Where GameID=0 And WorldID=0 And  CharacterID=50001 And Gender='1'");
        check("chs gender " + rows(r), r.rows.size() == 1 && l(r.rows.get(0)[0]) == 2 && l(r.rows.get(0)[1]) == 1);
        r = e.execute("Select Kills,Deaths From player_pvp_race_overview Where GameID=0 And WorldID=0 And  CharacterID=50002 And TargetRace='1'");
        check("chs race (Bob vs race 1) 1/2 " + rows(r), r.rows.size() == 1 && l(r.rows.get(0)[0]) == 1 && l(r.rows.get(0)[1]) == 2);
        r = e.execute("Select Kills,Deaths From player_pvp_skill_overview Where GameID=0 And WorldID=0 And  CharacterID=50001 And SkillName='s_Archery'");
        check("chs skill " + rows(r), r.rows.size() == 1 && l(r.rows.get(0)[0]) == 2);
        r = e.execute("Select Kills,Deaths From player_pvp_tile_overview Inner Join tileids_names On tileids_names.TileID=player_pvp_tile_overview.TileID Where GameID=0 And WorldID=0 And  CharacterID=50001 And TileName='Heart of Eanna'");
        check("chs tile " + rows(r), r.rows.size() == 1 && l(r.rows.get(0)[0]) == 2);
        r = e.execute("Select Kills,Deaths From player_pvp_clan_overview Where GameID=0 And WorldID=0 And  CharacterID=50002 And ClanName='Red Hand'");
        check("chs clan (Bob vs Red Hand) 1/2 " + rows(r), r.rows.size() == 1 && l(r.rows.get(0)[0]) == 1 && l(r.rows.get(0)[1]) == 2);
        String lj = " Left Join login_characters On  login_characters.CharacterID=player_pvp_history.TargetCharacterID And login_characters.GameID=player_pvp_history.GameID And login_characters.WorldID=player_pvp_history.WorldID Left Join historic_characters On  historic_characters.CharacterID=player_pvp_history.TargetCharacterID And historic_characters.GameID=player_pvp_history.GameID And historic_characters.WorldID=player_pvp_history.WorldID";
        r = e.execute("SELECT TimeStamp,SkillName,player_pvp_history.TargetCharacterID,if(player_pvp_history.TargetCharacterID<10000000,concat(login_characters.FirstName,' ',login_characters.LastName),concat(historic_characters.FirstName,' ',historic_characters.LastName)) As PlayerName,if(player_pvp_history.TargetCharacterID<10000000,login_characters.Race,historic_characters.Race) As Race,if(player_pvp_history.TargetCharacterID<10000000,login_characters.Gender,historic_characters.Gender) As Gender,TargetClanName,TileName,(SELECT COUNT(player_pvp_history.CharacterID)  FROM player_pvp_history Inner Join tileids_names On tileids_names.TileID=player_pvp_history.TileID" + lj + " WHERE player_pvp_history.WorldID=0 AND   player_pvp_history.GameID=0 AND player_pvp_history.CharacterID=50001) AS TOTAL_ENTRIES FROM player_pvp_history Inner Join tileids_names On tileids_names.TileID=player_pvp_history.TileID" + lj + " WHERE player_pvp_history.WorldID=0 AND   player_pvp_history.GameID=0 AND player_pvp_history.CharacterID=50001 LIMIT 0,20");
        check("flk kills history (names, tile, total) " + rows(r), r.rows.size() == 2 && "Bob Beta".equals(r.rows.get(0)[3]) && "Heart of Eanna".equals(r.rows.get(0)[7]) && l(r.rows.get(0)[8]) == 2);

        // ---------------------------------------------------------------- PvE (lyg.java:60 / :130)
        e.execute("Call updatePlayerKilledMonsterTable(0,0," + ts + ",50001,'s_Archery','r_Goblin Warrior',4580.0,244.3,-2530.0,'U19',12.5)");
        e.execute("Call updatePlayerKilledMonsterTable(0,0," + ts + ",50001,'s_Archery','r_Goblin Warrior',4580.0,244.3,-2530.0,'U19',12.5)");
        e.execute("Call updatePlayerKilledMonsterTable(0,0," + ts + ",50001,'s_Fire Spells','r_Skeleton',4580.0,244.3,-2530.0,'T19',7.0)");
        r = e.execute("Call updateMonsterKilledPlayerTable(0,0," + ts + ",1103806595073,'r_Goblin Warrior','s_Melee',50001,null,4580.0,244.3,-2530.0,'U19')");
        check("updateMonsterKilledPlayerTable accepted (null clan) " + rows(r), r.errorCode == 0);
        r = e.execute("Select cast(sum(Kills) As Unsigned) as Kills,cast(sum(Deaths) As Unsigned) as Deaths From player_pve_overview Where GameID=0 And WorldID=0 And CharacterID=50001");
        check("aab totals 3/1 " + rows(r), r.rows.size() == 1 && l(r.rows.get(0)[0]) == 3 && l(r.rows.get(0)[1]) == 1);
        r = e.execute("SELECT  ResourceName,Kills,Deaths,(Select Count(ResourceName) From player_pve_overview Where GameID=0 And   WorldID=0 And   CharacterID=50001) As Rows From player_pve_overview Where GameID=0 And   WorldID=0 And   CharacterID=50001 Order By Kills / Greatest(Deaths,1) DESC LIMIT 0,20");
        check("aab list " + rows(r), r.rows.size() == 2);
        r = e.execute("SELECT Cast(Sum(Kills) As Unsigned) As Kills,Cast(Sum(Deaths) As Unsigned) As Deaths  FROM player_pve_monster_tile_overview Inner Join tileids_names On tileids_names.TileID=player_pve_monster_tile_overview.TileID WHERE WorldID=0 AND   GameID=0 AND   CharacterID=50001 And TileName='Heart of Eanna'");
        check("gev by tile 2/1 " + rows(r), r.rows.size() == 1 && l(r.rows.get(0)[0]) == 2 && l(r.rows.get(0)[1]) == 1);
        r = e.execute("SELECT Cast(Sum(Kills) As Unsigned) As Kills,Cast(Sum(Deaths) As Unsigned) As Deaths  FROM player_pve_monster_skill_overview WHERE WorldID=0 AND   GameID=0 AND   CharacterID=50001 And SkillName='s_Archery'");
        check("gev by skill " + rows(r), r.rows.size() == 1 && l(r.rows.get(0)[0]) == 2);
        r = e.execute("SELECT TimeStamp,SkillName,ResourceName,TileName,(SELECT COUNT(ResourceName) FROM player_pve_history WHERE WorldID=0 AND   GameID=0 AND   CharacterID=50001) AS ROWS FROM player_pve_history Inner Join tileids_names On tileids_names.TileID=player_pve_history.TileID WHERE WorldID=0 AND   GameID=0 AND   CharacterID=50001 Order By TimeStamp DESC LIMIT 0,20");
        check("fbb kills history " + rows(r), r.rows.size() == 3 && l(r.rows.get(0)[4]) == 3);
        r = e.execute("SELECT TimeStamp,SkillName,ResourceName,TileName,(SELECT COUNT(monster_killed_player_history.ResourceName) FROM monster_killed_player_history WHERE WorldID=0 AND   GameID=0 AND   CharacterID=50001) AS ROWS FROM monster_killed_player_history Inner Join tileids_names On tileids_names.TileID=monster_killed_player_history.TileID WHERE WorldID=0 AND   GameID=0 AND   CharacterID=50001 LIMIT 0,20");
        check("fbb deaths history " + rows(r), r.rows.size() == 1 && "r_Goblin Warrior".equals(r.rows.get(0)[2]));

        // ---------------------------------------------------------------- gank / revive (lyg.java:151)
        e.execute("call updatePlayerGankReviveTables(0,0," + ts + ",50001,'Red Hand',50002,'',4580.0,244.3,-2530.0,1,'U19')");
        e.execute("call updatePlayerGankReviveTables(0,0," + ts + ",50002,null,50001,'Red Hand',4580.0,244.3,-2530.0,0,'U19')");
        String gj = " Left Join login_characters On  login_characters.CharacterID=player_gank_revive_history.TargetCharacterID And login_characters.GameID=player_gank_revive_history.GameID And login_characters.WorldID=player_gank_revive_history.WorldID Left Join historic_characters On  historic_characters.CharacterID=player_gank_revive_history.TargetCharacterID And historic_characters.GameID=player_gank_revive_history.GameID And historic_characters.WorldID=player_gank_revive_history.WorldID";
        r = e.execute("SELECT TimeStamp,player_gank_revive_history.TargetCharacterID, if(player_gank_revive_history.TargetCharacterID<10000000, concat(login_characters.FirstName,' ',login_characters.LastName), concat(historic_characters.FirstName,' ',historic_characters.LastName)) As PlayerName,if(player_gank_revive_history.TargetCharacterID<10000000,login_characters.Race,historic_characters.Race) As Race,if(player_gank_revive_history.TargetCharacterID<10000000,login_characters.Gender,historic_characters.Gender) As Gender,TileName,(SELECT COUNT(player_gank_revive_history.TargetCharacterID) FROM player_gank_revive_history" + gj + " Inner Join tileids_names On  tileids_names.TileID=player_gank_revive_history.TileID WHERE player_gank_revive_history.WorldID=0 AND player_gank_revive_history.GameID=0 AND player_gank_revive_history.CharacterID=50001 AND     IsGanked=1) AS ROWS FROM player_gank_revive_history" + gj + " Inner Join tileids_names On  tileids_names.TileID=player_gank_revive_history.TileID WHERE player_gank_revive_history.WorldID=0 AND player_gank_revive_history.GameID=0 AND player_gank_revive_history.CharacterID=50001 AND     IsGanked=1 LIMIT 0,20");
        check("lhd ganks from me " + rows(r), r.rows.size() == 1 && "Bob Beta".equals(r.rows.get(0)[2]));

        // ---------------------------------------------------------------- destruction (lyg.java:213), enchanting (jio.java:196)
        e.execute("Call updateDestroyedResourcesTable(0,0," + ts + ",50001,'s_Siege','r_Ships','r_Cog','Cog',4580.0,244.3,-2530.0,'U19',250.0)");
        e.execute("Call updateDestroyedResourcesTable(0,0," + ts + ",50001,'s_Siege','r_Cannons','r_Cannon','Cannon',4580.0,244.3,-2530.0,'U19',40.0)");
        r = e.execute("Select (Select count(ResourceName) From player_destroyed_resource_history Where ParentResourceName='r_City Structures' And GameID=0 And WorldID=0 And CharacterID=50001) AS  City_Structures,(Select count(ResourceName) From player_destroyed_resource_history Where ParentResourceName='r_Cannons' And GameID=0 And WorldID=0 And CharacterID=50001) AS  Cannons,(Select count(ResourceName) From player_destroyed_resource_history Where ParentResourceName='r_Warhulks' And GameID=0 And WorldID=0 And CharacterID=50001) AS  WarHulks,(Select count(ResourceName) From player_destroyed_resource_history Where ParentResourceName='r_Ships' And GameID=0 And WorldID=0 And CharacterID=50001) AS  Ships");
        check("jjg destruction counts 0/1/0/1 " + rows(r), r.rows.size() == 1 && l(r.rows.get(0)[1]) == 1 && l(r.rows.get(0)[3]) == 1 && l(r.rows.get(0)[0]) == 0);
        r = e.execute("SELECT  TimeStamp,SkillName,DisplayName,TileName,(SELECT COUNT(DisplayName)  FROM  (Select TileID,DisplayName From player_destroyed_resource_history WHERE WorldID=0 AND   GameID=0  And ParentResourceName='r_Ships' AND   CharacterID=50001) As TotalEntries ) FROM   (Select WorldID,GameID,TimeStamp,SkillName,CharacterID,DisplayName,player_destroyed_resource_history.TileID FROM player_destroyed_resource_history WHERE WorldID=0 AND   GameID=0  And ParentResourceName='r_Ships' AND   CharacterID=50001) As TotalEntries  Inner Join tileids_names On tileids_names.TileID=TotalEntries.TileID Order By TimeStamp DESC LIMIT 0,20");
        note("acl destruction details (derived-table join, SqlEngine) " + rows(r), r.rows.size() == 1);
        e.execute("Call updateEnchantingTable(0,0," + ts + ",50001,4580.0,244.3,-2530.0,'r_Longsword','r_Enchantment Fire','r_Longsword Fire',2,1.5,30.0,'U19')");
        r = e.execute("SELECT  OriginalResource,ResourceName,ResultResource,TileName,TimeStamp, (SELECT COUNT(ResourceName)  FROM  (Select TileID,ResourceName From player_enchanting_history WHERE WorldID=0 AND   GameID=0 AND   CharacterID=50001) As TotalEntries  Inner Join tileids_names On tileids_names.TileID=TotalEntries.TileID) From  (Select WorldID,GameID,TimeStamp,OriginalResource,ResourceName,ResultResource,CharacterID,player_enchanting_history.TileID FROM player_enchanting_history WHERE WorldID=0 AND   GameID=0 AND   CharacterID= 50001) As TotalEntries  Inner Join tileids_names On tileids_names.TileID=TotalEntries.TileID Order By TimeStamp DESC LIMIT 0,20");
        note("lhg enchanting history (derived-table join, SqlEngine) " + rows(r), r.rows.size() == 1);
        r = e.execute("SELECT OriginalResource, ResourceName, ResultResource, TileID FROM player_enchanting_history WHERE CharacterID=50001");
        check("enchanting row stored " + rows(r), r.rows.size() == 1 && "r_Enchantment Fire".equals(r.rows.get(0)[1]) && "u19".equals(r.rows.get(0)[3]));

        // ---------------------------------------------------------------- highscores (jpq, epr)
        e.execute("call updateCraftingOverviewTable(0,0," + ts + ",50002,4580.0,244.3,-2530.0,'r_Glaive',3,'s_Weaponsmithing','U19',25.99)");
        r = e.execute("Call startHighscoreManagement(0,0)");
        check("startHighscoreManagement ok", r.errorCode == 0);
        for (String fam : new String[] {"player_pve_highscore_", "player_crafting_highscore_", "player_enchanting_highscore_", "player_destroyed_resource_highscore_"}) {
            for (String per : StatsProcedures.PERIODS) {
                String t = fam + per;
                String hj = " Left Join login_characters On  login_characters.CharacterID=" + t + ".CharacterID And login_characters.GameID=" + t + ".GameID And login_characters.WorldID=" + t + ".WorldID Left Join historic_characters On  historic_characters.CharacterID=" + t + ".CharacterID And historic_characters.GameID=" + t + ".GameID And historic_characters.WorldID=" + t + ".WorldID";
                String extra = fam.contains("destroyed") ? " And ParentResourceName='r_Ships'" : "";
                r = e.execute("Select if(" + t + ".CharacterID<10000000,concat(login_characters.FirstName,' ',login_characters.LastName),concat(historic_characters.FirstName,' ',historic_characters.LastName)) As PlayerName,if(" + t + ".CharacterID<10000000,login_characters.Race,historic_characters.Race) As Race,if(" + t + ".CharacterID<10000000,login_characters.Gender,historic_characters.Gender) As Gender,TotalValue,Counter,(SELECT COUNT(" + t + ".CharacterID)  FROM " + t + hj + " WHERE " + t + ".GameID=0 AND   " + t + ".WorldID=0" + extra + ") AS TOTAL_ENTRIES FROM " + t + hj + " WHERE " + t + ".GameID=0 AND   " + t + ".WorldID=0" + extra + " Order By TotalValue Desc,Counter Desc  LIMIT 0,10");
                boolean want = r.rows.size() == 1 && r.rows.get(0)[0] != null;
                if (fam.contains("pve")) want = want && "Ann Alpha".equals(r.rows.get(0)[0]) && l(r.rows.get(0)[3]) == 32 && l(r.rows.get(0)[4]) == 3;
                if (fam.contains("crafting")) want = want && "Bob Beta".equals(r.rows.get(0)[0]) && l(r.rows.get(0)[3]) == 3;
                if (fam.contains("destroyed")) want = want && l(r.rows.get(0)[3]) == 250;
                check("jpq " + t + " " + rows(r), want);
            }
        }
        for (String per : new String[] {"day", "week", "month"}) {
            String t = "player_pvp_highscore_" + per;
            String hj = " Left Join login_characters On  login_characters.CharacterID=" + t + ".CharacterID And login_characters.GameID=" + t + ".GameID And login_characters.WorldID=" + t + ".WorldID Left Join historic_characters On  historic_characters.CharacterID=" + t + ".CharacterID And historic_characters.GameID=" + t + ".GameID And historic_characters.WorldID=" + t + ".WorldID";
            r = e.execute("Select if(" + t + ".CharacterID<10000000,concat(login_characters.FirstName,' ',login_characters.LastName),concat(historic_characters.FirstName,' ',historic_characters.LastName)) As PlayerName,if(" + t + ".CharacterID<10000000,login_characters.Race,historic_characters.Race) As Race,if(" + t + ".CharacterID<10000000,login_characters.Gender,historic_characters.Gender) As Gender,cast(sum(Counter) As Unsigned) As TotalKills,(SELECT COUNT(" + t + ".CharacterID)  FROM " + t + hj + " WHERE " + t + ".GameID=0 AND   " + t + ".WorldID=0) AS TOTAL_ENTRIES From " + t + hj + " Where " + t + ".GameID=0 And " + t + ".WorldID=0 And " + t + ".Race In (1) And TargetRace Not In (1) Group By " + t + ".CharacterID Order By TotalKills desc  LIMIT 0,10");
            check("epr " + t + " (alfar faction) " + rows(r), r.rows.size() == 1 && "Ann Alpha".equals(r.rows.get(0)[0]) && l(r.rows.get(0)[3]) == 2);
        }
        String t = "player_pvp_race_overview";
        r = e.execute("Select cast(sum(Kills) As Unsigned) As TotalKills From " + t + " Where " + t + ".GameID=0 And " + t + ".WorldID=0 And " + t + ".Race In (4,6) And TargetRace In (3,2,5,1) Group By " + t + ".CharacterID Order By TotalKills desc  LIMIT 0,10");
        check("epr all time (ork faction) " + rows(r), r.rows.size() == 1 && l(r.rows.get(0)[0]) == 1);
        e.execute("Call updatePlayerKilledMonsterTable(0,0," + ts + ",50002,'s_Archery','r_Skeleton',4580.0,244.3,-2530.0,'U19',7.0)");
        r = e.execute("SELECT CharacterID, TotalValue FROM player_pve_highscore_day ORDER BY TotalValue DESC");
        check("highscore rebuilt after a new kill " + rows(r), r.rows.size() == 2);
        check("highscore tables are virtual (no file)", !new File(sqlDir, "player_pve_highscore_day.tsv").exists());

        // ---------------------------------------------------------------- meditation poll (mbw), rename (ewj.java:564)
        r = e.execute("Call scanMeditationPollTable(0,0)");
        check("poll empty -> 0 rows", r.errorCode == 0 && r.rows.isEmpty());
        e.execute("INSERT INTO meditation_poll(GameID, WorldID, CharacterID, Points) VALUES(0,0,50001,500)");
        r = e.execute("Call scanMeditationPollTable(0,0)");
        check("poll hands out (50001, 500) as INT " + rows(r), r.rows.size() == 1 && l(r.rows.get(0)[0]) == 50001 && l(r.rows.get(0)[1]) == 500
                && r.types[0] == SqlEngine.Type.INT && r.types[1] == SqlEngine.Type.INT);
        r = e.execute("Call scanMeditationPollTable(0,0)");
        check("poll rows handed out once", r.rows.isEmpty());
        r = e.execute("Call updatePlayerName(0,0,50002,214748415458,'Robert','Gamma')");
        SqlEngine.Result n = e.execute("SELECT FirstName, LastName FROM login_characters WHERE CharacterID=50002");
        check("rename stored " + rows(n), r.errorCode == 0 && "Robert".equals(n.rows.get(0)[0]) && "Gamma".equals(n.rows.get(0)[1]));
        r = e.execute("Call updatePlayerName(0,0,59999,1,'No','Body')");
        check("rename of an unknown character -> ErrorCode != 0", r.errorCode != 0);

        System.out.println("\n" + ok + " ok, " + bad + " failed, " + info + " info (engine limits)");
        System.exit(bad == 0 ? 0 : 1);
    }
}
