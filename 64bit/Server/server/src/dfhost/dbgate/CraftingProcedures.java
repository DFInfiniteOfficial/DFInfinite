package dfhost.dbgate;

import java.io.File;
import java.util.List;
import java.util.Locale;

/**
 * [economy test 2026-10-21, notes/economy_test.md] The crafting statistics procedure the stats node (102, jio
 * SFStatsModule) calls after every successful craft, re-created from its caller and its readers (the MySQL body is not
 * in the jar). Before this the gate answered "UNSUPPORTED (procedure updateCraftingOverviewTable)" and the journal's
 * crafting pages had nothing to show.
 *
 * <pre>
 * updateCraftingOverviewTable(GameID, WorldID, 'Timestamp', CharacterID, x, y, z, 'ResourceName', Quantity, 'SkillName', 'TileName', SkillLevel)
 *      caller jio.java:155-170 (apb crafted-item stat: gkw result, position, skill, aok.v skill level); 'TileName' is hip.ca(pos), e.g. 'U19'
 * readers  dxz.java:36  SELECT ResourceName,Sum(Quantity) From player_crafting_overview Where GameID And WorldID And CharacterID Group By ResourceName
 *          gxy.java:26  Select SkillName,sum(Quantity) As CraftedItems From player_crafting_overview ... group by SkillName
 *          dnp.java:56  player_crafting_history(WorldID, GameID, TimeStamp, ResourceName, Quantity, CharacterID, TileID) Inner Join tileids_names
 * </pre>
 * One row per craft goes into each table (the readers sum); TileID is the lower-case tile ('u19'), the key of tileids_names.
 * Self-test: {@code java -cp classes;test1048.jar dfhost.dbgate.CraftingProcedures <scratch dir>}.
 */
public final class CraftingProcedures {

    private CraftingProcedures() {
    }

    public static void register(SqlEngine sql) {
        sql.register("updateCraftingOverviewTable", new SqlEngine.Procedure() {
            public SqlEngine.Result call(SqlEngine e, List<Object> a) {
                if (a.size() < 12) {
                    throw new SqlEngine.Unsupported("procedure expects 12 arguments, got " + a.size());
                }
                String game = ClanProcedures.num(a, 0), world = ClanProcedures.num(a, 1), ts = ClanProcedures.str(a, 2), ch = ClanProcedures.num(a, 3);
                String res = ClanProcedures.str(a, 7), qty = ClanProcedures.num(a, 8), skill = ClanProcedures.str(a, 9);
                Object tileArg = a.get(10);
                String tile = tileArg == null ? "''" : "'" + tileArg.toString().toLowerCase(Locale.ROOT).replace("'", "") + "'";
                e.execute("INSERT INTO player_crafting_overview(GameID, WorldID, CharacterID, ResourceName, SkillName, Quantity, Timestamp) VALUES("
                        + game + "," + world + "," + ch + "," + res + "," + skill + "," + qty + "," + ts + ")");
                SqlEngine.Result r = e.execute("INSERT INTO player_crafting_history(GameID, WorldID, CharacterID, TimeStamp, ResourceName, Quantity, TileID,"
                        + " PositionX, PositionY, PositionZ, SkillName, SkillLevel) VALUES(" + game + "," + world + "," + ch + "," + ts + "," + res + "," + qty
                        + "," + tile + "," + ClanProcedures.num(a, 4) + "," + ClanProcedures.num(a, 5) + "," + ClanProcedures.num(a, 6) + "," + skill + ","
                        + ClanProcedures.num(a, 11) + ")");
                SqlEngine.Result out = new SqlEngine.Result();
                out.rowsAffected = r.rowsAffected;
                out.errorCode = r.errorCode;
                out.summary = "updateCraftingOverviewTable: " + res + " x" + qty + " for character " + ch;
                return out;
            }
        });
    }

    // ------------------------------------------------------------------ self-test

    static int ok, bad;

    static void check(String name, boolean b) {
        if (b) ok++; else bad++;
        System.out.println((b ? "OK   " : "FAIL ") + name);
    }

    public static void main(String[] args) throws Exception {
        File dir = new File(args.length > 0 ? args[0] : System.getProperty("java.io.tmpdir") + "/crafting_proc_test");
        dir.mkdirs();
        for (File f : new File(dir, "sql").exists() ? new File(dir, "sql").listFiles() : new File[0]) f.delete();
        SqlEngine e = new SqlEngine(dir);
        register(e);
        SqlEngine.Result r = e.execute("call updateCraftingOverviewTable(0,0,'2026-10-21 13:58:12.92',50001,4580.0,244.3,-2530.0,'r_Glaive',1,'s_Weaponsmithing','U19',25.99)");
        check("call accepted (no error, no rows)", r.errorCode == 0 && r.rows.isEmpty());
        e.execute("call updateCraftingOverviewTable(0,0,'2026-10-21 14:00:00.0',50001,4580.0,244.3,-2530.0,'r_Glaive',1,'s_Weaponsmithing','U19',26.5)");
        e.execute("call updateCraftingOverviewTable(0,0,'2026-10-21 14:01:00.0',50001,4580.0,244.3,-2530.0,'r_Mace Simple',1,'s_Weaponsmithing','U19',27.0)");
        e.execute("call updateCraftingOverviewTable(0,0,'2026-10-21 14:01:00.0',50002,4580.0,244.3,-2530.0,'r_Glaive',1,'s_Weaponsmithing','U19',27.0)");
        r = e.execute("SELECT  ResourceName,Sum(Quantity) From player_crafting_overview Where GameID=0 And   WorldID=0 And   CharacterID=50001 Group By ResourceName");   // dxz.java:36
        boolean glaive2 = false;
        for (Object[] row : r.rows) if ("r_Glaive".equals(row[0]) && row[1] != null && ((Number) row[1]).intValue() == 2) glaive2 = true;
        check("journal overview (dxz) sums per resource: " + rowsText(r), r.rows.size() == 2 && glaive2);
        r = e.execute("Select SkillName,sum(Quantity) As CraftedItems From player_crafting_overview Where GameID=0 And   WorldID=0 And   CharacterID=50001 group by SkillName");   // gxy.java:26
        check("per-skill total (gxy) = 3: " + rowsText(r), r.rows.size() == 1 && ((Number) r.rows.get(0)[1]).intValue() == 3);
        r = e.execute("Select TileID,ResourceName From player_crafting_history WHERE WorldID=0 AND   GameID=0 AND   CharacterID=50001");
        check("history rows with TileID u19: " + rowsText(r), r.rows.size() == 3 && "u19".equals(r.rows.get(0)[0]));
        e.execute("INSERT INTO tileids_names(TileID, TileName) VALUES('u19', 'Heart of Eanna')");
        try {   // dnp.java:56 (journal crafting history page), informational: select-list sub-query + derived table + join
            r = e.execute("SELECT  ResourceName,Quantity,TileName,TimeStamp, (SELECT COUNT(ResourceName)  FROM  (Select TileID,ResourceName From player_crafting_history WHERE WorldID=0 AND   GameID=0 AND   CharacterID=50001) As TotalEntries  Inner Join tileids_names On tileids_names.TileID=TotalEntries.TileID) From  (Select WorldID,GameID,TimeStamp,ResourceName,Quantity,CharacterID,player_crafting_history.TileID FROM player_crafting_history WHERE WorldID=0 AND   GameID=0 AND   CharacterID= 50001) As TotalEntries  Inner Join tileids_names On tileids_names.TileID=TotalEntries.TileID LIMIT 0,20");
            System.out.println("INFO journal history page (dnp): " + r.rows.size() + " row(s) " + rowsText(r) + (r.summary == null ? "" : " / " + r.summary));
        } catch (RuntimeException x) {
            System.out.println("INFO journal history page (dnp): " + x);
        }
        System.out.println("CraftingProcedures self-test: " + ok + " ok, " + bad + " failed");
        if (bad > 0) System.exit(1);
    }

    static String rowsText(SqlEngine.Result r) {
        StringBuilder sb = new StringBuilder();
        for (Object[] row : r.rows) sb.append(java.util.Arrays.toString(row));
        return sb.toString();
    }
}
