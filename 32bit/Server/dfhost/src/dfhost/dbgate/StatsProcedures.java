package dfhost.dbgate;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * [parity dbhandlers 2026-10-29, notes/parity_dbhandlers.md] The statistics procedures of the stats module (node 102: lyg
 * SFStatsKillsAndDeaths..., jio SFStatsModule) re-created from their callers and the journal / highscore harvesters that read
 * the tables (the MySQL bodies are not in the jar). Before this they answered an empty result and every journal combat /
 * PvE / destruction / enchanting / highscore page was empty.
 *
 * <pre>
 * updatePvPTables(G, W, 'ts', KillerID, KillerRace, KillerGender, 'KillerClan', 'Skill', VictimID, VictimRace, VictimGender,
 *                 'VictimClan', x, y, z, 'Tile')                                      lyg.java:106 (killer = brd, the jis that killed)
 * updatePlayerKilledMonsterTable(G, W, 'ts', CharacterID, 'Skill', 'Monster', x, y, z, 'Tile', MonsterValue)   lyg.java:60
 * updateMonsterKilledPlayerTable(G, W, 'ts', MonsterGUID, 'Monster', 'Skill', CharacterID, ClanGUID|null, x, y, z, 'Tile')  lyg.java:130
 * updatePlayerGankReviveTables(G, W, 'ts', ActorID, 'ActorClan'|null, TargetID, 'TargetClan', x, y, z, IsGanked, 'Tile')   lyg.java:151
 * updateDestroyedResourcesTable(G, W, 'ts', CharacterID, 'Skill', 'ParentResource', 'Resource', 'DisplayName', x, y, z, 'Tile', Value)  lyg.java:213
 * updateEnchantingTable(G, W, 'ts', CharacterID, x, y, z, 'Original', 'Enchantment'|'Transmutation', 'Result', Level, Kf, Value, 'Tile')  jio.java:196
 * startHighscoreManagement(G, W)                                                      jio.java:373 (stats module start)
 *
 * readers (journal fvh factory): flk (player_pvp_history, player_pvp_overview_counter), chs (player_pvp_overview pair row,
 * player_pvp_{gender,race,skill,tile,clan}_overview), lhd (player_gank_revive_history), aab / gev / fbb (player_pve_overview,
 * player_pve_monster_{skill,tile}_overview, player_pve_history, monster_killed_player_history), jjg / acl
 * (player_destroyed_resource_history), lhg (player_enchanting_history), jpq (player_{pve,crafting,enchanting,destroyed_resource}
 * _highscore_{day,week,month,all_time}: TotalValue, Counter), epr (player_pvp_highscore_{day,week,month}: Race, TargetRace,
 * Counter; all-time = player_pvp_race_overview.Kills).
 * </pre>
 * TileID is stored lower-case ('u19'), the key of tileids_names, like CraftingProcedures. player_pvp_overview keeps ONE row per
 * pair with CharacterID = the lower id (chs.java:52 swaps Kills / Deaths when the reader is the higher id).
 *
 * <p>Highscores: the {@code _highscore_} tables are derived, not stored: declared {@code virtual} (never written to disk) and
 * rebuilt from the history tables when a statement touches one of them and its source changed or the day rolled over
 * ({@link #beforeUse}, called from the gate's table hook). Day / week (Monday) / month start in the gate's local time zone,
 * the zone of the GL timestamps on the same machine. TotalValue: PvE = sum of the monster value (lft.Js), crafting = items
 * made (Quantity), enchanting = the enchant value (aok.a), destruction = the resource value (aok.eD); Counter = events.
 * The originals' weighting is not in the jar, so these sums are a reconstruction.
 */
public final class StatsProcedures {
    private StatsProcedures() { }

    static final String[] PERIODS = {"day", "week", "month", "all_time"};

    /** Table declarations (persisted ones keyed for ON DUPLICATE KEY UPDATE; highscores virtual). */
    static final String[] DECLARE = {
        "player_pvp_history GameID:INT WorldID:INT TimeStamp:DATETIME SkillName:VARCHAR CharacterID:INT Race:INT Gender:INT ClanName:VARCHAR"
            + " TargetCharacterID:INT TargetRace:INT TargetGender:INT TargetClanName:VARCHAR TileID:VARCHAR PositionX:FLOAT PositionY:FLOAT PositionZ:FLOAT",
        "player_pvp_overview_counter GameID:INT WorldID:INT CharacterID:INT Kills:INT Deaths:INT key=GameID,WorldID,CharacterID",
        "player_pvp_overview GameID:INT WorldID:INT CharacterID:INT TargetCharacterID:INT Kills:INT Deaths:INT key=GameID,WorldID,CharacterID,TargetCharacterID",
        "player_pvp_gender_overview GameID:INT WorldID:INT CharacterID:INT Gender:INT Kills:INT Deaths:INT key=GameID,WorldID,CharacterID,Gender",
        "player_pvp_race_overview GameID:INT WorldID:INT CharacterID:INT Race:INT TargetRace:INT Kills:INT Deaths:INT key=GameID,WorldID,CharacterID,TargetRace",
        "player_pvp_skill_overview GameID:INT WorldID:INT CharacterID:INT SkillName:VARCHAR Kills:INT Deaths:INT key=GameID,WorldID,CharacterID,SkillName",
        "player_pvp_tile_overview GameID:INT WorldID:INT CharacterID:INT TileID:VARCHAR Kills:INT Deaths:INT key=GameID,WorldID,CharacterID,TileID",
        "player_pvp_clan_overview GameID:INT WorldID:INT CharacterID:INT ClanName:VARCHAR Kills:INT Deaths:INT key=GameID,WorldID,CharacterID,ClanName",
        "player_pve_history GameID:INT WorldID:INT CharacterID:INT TimeStamp:DATETIME SkillName:VARCHAR ResourceName:VARCHAR TileID:VARCHAR"
            + " PositionX:FLOAT PositionY:FLOAT PositionZ:FLOAT MonsterValue:FLOAT",
        "monster_killed_player_history GameID:INT WorldID:INT CharacterID:INT TimeStamp:DATETIME SkillName:VARCHAR ResourceName:VARCHAR TileID:VARCHAR"
            + " MonsterGUID:BIGINT ClanGUID:BIGINT PositionX:FLOAT PositionY:FLOAT PositionZ:FLOAT",
        "player_pve_overview GameID:INT WorldID:INT CharacterID:INT ResourceName:VARCHAR Kills:INT Deaths:INT key=GameID,WorldID,CharacterID,ResourceName",
        "player_pve_monster_skill_overview GameID:INT WorldID:INT CharacterID:INT SkillName:VARCHAR Kills:INT Deaths:INT key=GameID,WorldID,CharacterID,SkillName",
        "player_pve_monster_tile_overview GameID:INT WorldID:INT CharacterID:INT TileID:VARCHAR Kills:INT Deaths:INT key=GameID,WorldID,CharacterID,TileID",
        "player_gank_revive_history GameID:INT WorldID:INT TimeStamp:DATETIME CharacterID:INT ClanName:VARCHAR TargetCharacterID:INT TargetClanName:VARCHAR"
            + " TileID:VARCHAR PositionX:FLOAT PositionY:FLOAT PositionZ:FLOAT IsGanked:INT",
        "player_destroyed_resource_history GameID:INT WorldID:INT CharacterID:INT TimeStamp:DATETIME SkillName:VARCHAR ParentResourceName:VARCHAR"
            + " ResourceName:VARCHAR DisplayName:VARCHAR TileID:VARCHAR PositionX:FLOAT PositionY:FLOAT PositionZ:FLOAT Value:FLOAT",
        "player_enchanting_history GameID:INT WorldID:INT CharacterID:INT TimeStamp:DATETIME OriginalResource:VARCHAR ResourceName:VARCHAR"
            + " ResultResource:VARCHAR TileID:VARCHAR PositionX:FLOAT PositionY:FLOAT PositionZ:FLOAT EnchantLevel:INT EnchantFactor:FLOAT Value:FLOAT",
    };

    public static void register(SqlEngine sql) {
        for (String d : DECLARE) sql.declare(d);
        for (Family f : FAMILIES.values()) {
            for (String p : f.periods) {
                sql.declare(f.prefix + p + " GameID:INT WorldID:INT CharacterID:INT " + f.extraDecl + f.valueDecl + " virtual");
            }
        }
        sql.register("updatePvPTables", new SqlEngine.Procedure() {
            public SqlEngine.Result call(SqlEngine e, List<Object> a) { return pvp(e, a); }
        });
        sql.register("updatePlayerKilledMonsterTable", new SqlEngine.Procedure() {
            public SqlEngine.Result call(SqlEngine e, List<Object> a) { return playerKilledMonster(e, a); }
        });
        sql.register("updateMonsterKilledPlayerTable", new SqlEngine.Procedure() {
            public SqlEngine.Result call(SqlEngine e, List<Object> a) { return monsterKilledPlayer(e, a); }
        });
        sql.register("updatePlayerGankReviveTables", new SqlEngine.Procedure() {
            public SqlEngine.Result call(SqlEngine e, List<Object> a) { return gankRevive(e, a); }
        });
        sql.register("updateDestroyedResourcesTable", new SqlEngine.Procedure() {
            public SqlEngine.Result call(SqlEngine e, List<Object> a) { return destroyed(e, a); }
        });
        sql.register("updateEnchantingTable", new SqlEngine.Procedure() {
            public SqlEngine.Result call(SqlEngine e, List<Object> a) { return enchanting(e, a); }
        });
        sql.register("startHighscoreManagement", new SqlEngine.Procedure() {
            public SqlEngine.Result call(SqlEngine e, List<Object> a) {
                SIGNATURE.clear();   // rebuilt at the next read
                return done(new SqlEngine.Result(), "startHighscoreManagement: highscores are derived from the history tables at read time");
            }
        });
    }

    // ------------------------------------------------------------------ writers

    static SqlEngine.Result pvp(SqlEngine e, List<Object> a) {
        need(a, 16);
        String g = n(a, 0), w = n(a, 1), ts = s(a, 2);
        String killer = n(a, 3), kRace = n(a, 4), kGender = n(a, 5), kClan = s(a, 6), skill = s(a, 7);
        String victim = n(a, 8), vRace = n(a, 9), vGender = n(a, 10), vClan = s(a, 11), tile = tile(a, 15);
        SqlEngine.Result r = e.execute("INSERT INTO player_pvp_history(GameID, WorldID, TimeStamp, SkillName, CharacterID, Race, Gender, ClanName,"
                + " TargetCharacterID, TargetRace, TargetGender, TargetClanName, TileID, PositionX, PositionY, PositionZ) VALUES(" + g + "," + w + "," + ts + ","
                + skill + "," + killer + "," + kRace + "," + kGender + "," + kClan + "," + victim + "," + vRace + "," + vGender + "," + vClan + "," + tile + ","
                + n(a, 12) + "," + n(a, 13) + "," + n(a, 14) + ")");
        String gw = g + "," + w + ",";
        // per character: kills / deaths
        bump(e, "player_pvp_overview_counter", "GameID, WorldID, CharacterID", gw + killer, true);
        bump(e, "player_pvp_overview_counter", "GameID, WorldID, CharacterID", gw + victim, false);
        // the pair row: CharacterID = the lower id (chs.java:52)
        boolean killerLow = toDouble(killer) < toDouble(victim);
        String lo = killerLow ? killer : victim, hi = killerLow ? victim : killer;
        bump(e, "player_pvp_overview", "GameID, WorldID, CharacterID, TargetCharacterID", gw + lo + "," + hi, killerLow);
        // by the other side's gender / race, the killer's skill, the tile, the other side's clan
        bump(e, "player_pvp_gender_overview", "GameID, WorldID, CharacterID, Gender", gw + killer + "," + vGender, true);
        bump(e, "player_pvp_gender_overview", "GameID, WorldID, CharacterID, Gender", gw + victim + "," + kGender, false);
        bump(e, "player_pvp_race_overview", "GameID, WorldID, CharacterID, Race, TargetRace", gw + killer + "," + kRace + "," + vRace, true);
        bump(e, "player_pvp_race_overview", "GameID, WorldID, CharacterID, Race, TargetRace", gw + victim + "," + vRace + "," + kRace, false);
        bump(e, "player_pvp_skill_overview", "GameID, WorldID, CharacterID, SkillName", gw + killer + "," + skill, true);
        bump(e, "player_pvp_skill_overview", "GameID, WorldID, CharacterID, SkillName", gw + victim + "," + skill, false);
        bump(e, "player_pvp_tile_overview", "GameID, WorldID, CharacterID, TileID", gw + killer + "," + tile, true);
        bump(e, "player_pvp_tile_overview", "GameID, WorldID, CharacterID, TileID", gw + victim + "," + tile, false);
        if (!empty(vClan)) bump(e, "player_pvp_clan_overview", "GameID, WorldID, CharacterID, ClanName", gw + killer + "," + vClan, true);
        if (!empty(kClan)) bump(e, "player_pvp_clan_overview", "GameID, WorldID, CharacterID, ClanName", gw + victim + "," + kClan, false);
        return done(r, "updatePvPTables: " + killer + " killed " + victim + " (" + skill + ")");
    }

    static SqlEngine.Result playerKilledMonster(SqlEngine e, List<Object> a) {
        need(a, 11);
        String g = n(a, 0), w = n(a, 1), ch = n(a, 3), skill = s(a, 4), monster = s(a, 5), tile = tile(a, 9);
        SqlEngine.Result r = e.execute("INSERT INTO player_pve_history(GameID, WorldID, CharacterID, TimeStamp, SkillName, ResourceName, TileID,"
                + " PositionX, PositionY, PositionZ, MonsterValue) VALUES(" + g + "," + w + "," + ch + "," + s(a, 2) + "," + skill + "," + monster + ","
                + tile + "," + n(a, 6) + "," + n(a, 7) + "," + n(a, 8) + "," + n(a, 10) + ")");
        pveOverviews(e, g + "," + w + "," + ch + ",", monster, skill, tile, true);
        return done(r, "updatePlayerKilledMonsterTable: " + ch + " killed " + monster);
    }

    static SqlEngine.Result monsterKilledPlayer(SqlEngine e, List<Object> a) {
        need(a, 12);
        String g = n(a, 0), w = n(a, 1), monster = s(a, 4), skill = s(a, 5), ch = n(a, 6), tile = tile(a, 11);
        SqlEngine.Result r = e.execute("INSERT INTO monster_killed_player_history(GameID, WorldID, CharacterID, TimeStamp, SkillName, ResourceName,"
                + " TileID, MonsterGUID, ClanGUID, PositionX, PositionY, PositionZ) VALUES(" + g + "," + w + "," + ch + "," + s(a, 2) + "," + skill + ","
                + monster + "," + tile + "," + n(a, 3) + "," + n(a, 7) + "," + n(a, 8) + "," + n(a, 9) + "," + n(a, 10) + ")");
        pveOverviews(e, g + "," + w + "," + ch + ",", monster, skill, tile, false);
        return done(r, "updateMonsterKilledPlayerTable: " + monster + " killed " + ch);
    }

    private static void pveOverviews(SqlEngine e, String gwc, String monster, String skill, String tile, boolean kill) {
        bump(e, "player_pve_overview", "GameID, WorldID, CharacterID, ResourceName", gwc + monster, kill);
        bump(e, "player_pve_monster_skill_overview", "GameID, WorldID, CharacterID, SkillName", gwc + skill, kill);
        bump(e, "player_pve_monster_tile_overview", "GameID, WorldID, CharacterID, TileID", gwc + tile, kill);
    }

    static SqlEngine.Result gankRevive(SqlEngine e, List<Object> a) {
        need(a, 12);
        SqlEngine.Result r = e.execute("INSERT INTO player_gank_revive_history(GameID, WorldID, TimeStamp, CharacterID, ClanName, TargetCharacterID,"
                + " TargetClanName, TileID, PositionX, PositionY, PositionZ, IsGanked) VALUES(" + n(a, 0) + "," + n(a, 1) + "," + s(a, 2) + "," + n(a, 3)
                + "," + s(a, 4) + "," + n(a, 5) + "," + s(a, 6) + "," + tile(a, 11) + "," + n(a, 7) + "," + n(a, 8) + "," + n(a, 9) + "," + n(a, 10) + ")");
        return done(r, "updatePlayerGankReviveTables: " + n(a, 3) + (n(a, 10).equals("1") ? " ganked " : " revived ") + n(a, 5));
    }

    static SqlEngine.Result destroyed(SqlEngine e, List<Object> a) {
        need(a, 13);
        SqlEngine.Result r = e.execute("INSERT INTO player_destroyed_resource_history(GameID, WorldID, CharacterID, TimeStamp, SkillName,"
                + " ParentResourceName, ResourceName, DisplayName, TileID, PositionX, PositionY, PositionZ, Value) VALUES(" + n(a, 0) + "," + n(a, 1) + ","
                + n(a, 3) + "," + s(a, 2) + "," + s(a, 4) + "," + s(a, 5) + "," + s(a, 6) + "," + s(a, 7) + "," + tile(a, 11) + "," + n(a, 8) + ","
                + n(a, 9) + "," + n(a, 10) + "," + n(a, 12) + ")");
        return done(r, "updateDestroyedResourcesTable: " + n(a, 3) + " destroyed " + s(a, 6));
    }

    static SqlEngine.Result enchanting(SqlEngine e, List<Object> a) {
        need(a, 14);
        SqlEngine.Result r = e.execute("INSERT INTO player_enchanting_history(GameID, WorldID, CharacterID, TimeStamp, OriginalResource, ResourceName,"
                + " ResultResource, TileID, PositionX, PositionY, PositionZ, EnchantLevel, EnchantFactor, Value) VALUES(" + n(a, 0) + "," + n(a, 1) + ","
                + n(a, 3) + "," + s(a, 2) + "," + s(a, 7) + "," + s(a, 8) + "," + s(a, 9) + "," + tile(a, 13) + "," + n(a, 4) + "," + n(a, 5) + ","
                + n(a, 6) + "," + n(a, 10) + "," + n(a, 11) + "," + n(a, 12) + ")");
        return done(r, "updateEnchantingTable: " + n(a, 3) + " " + s(a, 8) + " on " + s(a, 7));
    }

    /** +1 Kills (kill) or +1 Deaths on the keyed row (the key columns are the listed ones). */
    private static void bump(SqlEngine e, String table, String cols, String vals, boolean kill) {
        e.execute("INSERT INTO " + table + "(" + cols + ", Kills, Deaths) VALUES(" + vals + "," + (kill ? "1,0" : "0,1") + ") ON DUPLICATE KEY UPDATE "
                + (kill ? "Kills=Kills+1" : "Deaths=Deaths+1"));
    }

    // ------------------------------------------------------------------ highscores (derived)

    /** One highscore family: prefix + period tables, built from source rows. */
    static final class Family {
        final String prefix, source, valueCol, extraCol, extraDecl, valueDecl;
        final String[] periods;
        final String where;   // extra filter on the source rows (SQL), or ""

        Family(String prefix, String source, String valueCol, String extraCol, String[] periods, String where, boolean pvp) {
            this.prefix = prefix;
            this.source = source;
            this.valueCol = valueCol;
            this.extraCol = extraCol;
            this.periods = periods;
            this.where = where;
            this.extraDecl = pvp ? "Race:INT TargetRace:INT " : extraCol == null ? "" : extraCol + ":VARCHAR ";
            this.valueDecl = pvp ? "Counter:INT" : "TotalValue:DOUBLE Counter:INT";
        }

        boolean pvp() {
            return valueCol == null;
        }
    }

    static final Map<String, Family> FAMILIES = new LinkedHashMap<String, Family>();
    static {
        add(new Family("player_pve_highscore_", "player_pve_history", "MonsterValue", null, PERIODS, "", false));
        add(new Family("player_crafting_highscore_", "player_crafting_history", "Quantity", null, PERIODS, "", false));
        add(new Family("player_enchanting_highscore_", "player_enchanting_history", "Value", null, PERIODS, "", false));
        add(new Family("player_destroyed_resource_highscore_", "player_destroyed_resource_history", "Value", "ParentResourceName", PERIODS, "", false));
        add(new Family("player_pvp_highscore_", "player_pvp_history", null, null, new String[] {"day", "week", "month"}, "", true));
    }

    private static void add(Family f) {
        FAMILIES.put(f.prefix, f);
    }

    /** Last build per family: source row count + day key. */
    static final Map<String, String> SIGNATURE = new HashMap<String, String>();
    private static boolean building;

    /** Table hook: a statement is about to use {@code lowerName}. Rebuilds the family's highscore tables when stale. */
    public static void beforeUse(SqlEngine e, String lowerName) {
        if (building || !lowerName.startsWith("player_") || lowerName.indexOf("_highscore_") < 0) return;
        for (Family f : FAMILIES.values()) {
            if (!lowerName.startsWith(f.prefix)) continue;
            String[] starts = periodStarts(System.currentTimeMillis());
            String sig = e.rowCount(f.source) + "|" + starts[0];
            if (sig.equals(SIGNATURE.get(f.prefix))) return;
            building = true;
            try {
                rebuild(e, f, starts);
                SIGNATURE.put(f.prefix, sig);
            } catch (RuntimeException x) {
                System.err.println("dbgate: highscore rebuild " + f.prefix + " failed: " + x);
            } finally {
                building = false;
            }
            return;
        }
    }

    /** Period starts as 'yyyy-MM-dd HH:mm:ss' local time: day, week (Monday), month, all time (""). */
    static String[] periodStarts(long now) {
        SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT);
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(now);
        c.set(Calendar.HOUR_OF_DAY, 0);
        c.set(Calendar.MINUTE, 0);
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
        String day = fmt.format(c.getTime());
        Calendar wk = (Calendar) c.clone();
        int back = (wk.get(Calendar.DAY_OF_WEEK) + 5) % 7;   // Monday = 0
        wk.add(Calendar.DAY_OF_MONTH, -back);
        Calendar mo = (Calendar) c.clone();
        mo.set(Calendar.DAY_OF_MONTH, 1);
        return new String[] {day, fmt.format(wk.getTime()), fmt.format(mo.getTime()), ""};
    }

    static void rebuild(SqlEngine e, Family f, String[] starts) {
        String cols = "GameID, WorldID, CharacterID, TimeStamp" + (f.pvp() ? ", Race, TargetRace, TargetCharacterID" : ", " + f.valueCol)
                + (f.extraCol != null ? ", " + f.extraCol : "");
        SqlEngine.Result src = e.execute("SELECT " + cols + " FROM " + f.source);
        for (int p = 0; p < f.periods.length; p++) {
            String table = f.prefix + f.periods[p];
            String from = starts[indexOf(PERIODS, f.periods[p])];
            Map<String, double[]> agg = new LinkedHashMap<String, double[]>();
            Map<String, String> keyVals = new HashMap<String, String>();
            for (Object[] r : src.rows) {
                String ts = r[3] == null ? "" : r[3].toString();
                if (ts.compareTo(from) < 0) continue;
                if (f.pvp() && String.valueOf(r[2]).equals(String.valueOf(r[6]))) continue;   // not a suicide
                String key, vals;
                if (f.pvp()) {
                    key = r[0] + "," + r[1] + "," + r[2] + "," + r[4] + "," + r[5];
                    vals = lit(r[0]) + "," + lit(r[1]) + "," + lit(r[2]) + "," + lit(r[4]) + "," + lit(r[5]);
                } else {
                    Object extra = f.extraCol != null ? r[5] : null;
                    key = r[0] + "," + r[1] + "," + r[2] + (f.extraCol != null ? "," + extra : "");
                    vals = lit(r[0]) + "," + lit(r[1]) + "," + lit(r[2]) + (f.extraCol != null ? "," + lit(extra) : "");
                }
                double[] v = agg.get(key);
                if (v == null) {
                    v = new double[2];
                    agg.put(key, v);
                    keyVals.put(key, vals);
                }
                if (!f.pvp()) v[0] += toDouble(r[4]);
                v[1] += 1;
            }
            e.execute("DELETE FROM " + table);
            String head = "INSERT INTO " + table + "(GameID, WorldID, CharacterID" + (f.pvp() ? ", Race, TargetRace, Counter" : (f.extraCol != null ? ", "
                    + f.extraCol : "") + ", TotalValue, Counter") + ") VALUES";
            StringBuilder b = new StringBuilder();
            int n = 0;
            for (Map.Entry<String, double[]> en : agg.entrySet()) {
                double[] v = en.getValue();
                b.append(n == 0 ? "" : ",").append('(').append(keyVals.get(en.getKey())).append(',')
                        .append(f.pvp() ? "" : fmtNum(v[0]) + ",").append((long) v[1]).append(')');
                if (++n == 200) {
                    e.execute(head + b);
                    b.setLength(0);
                    n = 0;
                }
            }
            if (n > 0) e.execute(head + b);
        }
    }

    private static int indexOf(String[] a, String s) {
        for (int i = 0; i < a.length; i++) if (a[i].equals(s)) return i;
        return a.length - 1;
    }

    private static String lit(Object o) {
        if (o == null) return "NULL";
        if (o instanceof Number) return fmtNum(((Number) o).doubleValue());
        return "'" + o.toString().replace("\\", "\\\\").replace("'", "\\'") + "'";
    }

    private static String fmtNum(double d) {
        return d == Math.rint(d) && Math.abs(d) < 1e15 ? String.valueOf((long) d) : String.valueOf(d);
    }

    private static double toDouble(Object o) {
        if (o instanceof Number) return ((Number) o).doubleValue();
        try { return o == null ? 0 : Double.parseDouble(o.toString().trim()); } catch (NumberFormatException x) { return 0; }
    }

    // ------------------------------------------------------------------ helpers

    private static void need(List<Object> a, int n) {
        if (a.size() < n) throw new SqlEngine.Unsupported("procedure expects " + n + " arguments, got " + a.size());
    }

    private static String n(List<Object> a, int i) {
        return ClanProcedures.num(a, i);
    }

    /** String argument as a literal; a bare {@code null} (lyg passes unquoted null for "no clan") stays NULL. */
    private static String s(List<Object> a, int i) {
        Object v = a.get(i);
        if (v == null || (v instanceof String && ((String) v).equalsIgnoreCase("null"))) return "NULL";
        return ClanProcedures.str(a, i);
    }

    private static boolean empty(String lit) {
        return lit.equals("NULL") || lit.equals("''");
    }

    /** hip.ca tile ('U19', or 'Invalid Position') as the lower-case key of tileids_names. */
    private static String tile(List<Object> a, int i) {
        Object v = a.get(i);
        return v == null ? "''" : "'" + v.toString().toLowerCase(Locale.ROOT).replace("'", "").replace("\\", "") + "'";
    }

    private static SqlEngine.Result done(SqlEngine.Result r, String s) {
        SqlEngine.Result out = new SqlEngine.Result();
        out.rowsAffected = r.rowsAffected;
        out.errorCode = r.errorCode;
        out.summary = s;
        return out;
    }

    static String today() {
        return new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(new Date());
    }
}
