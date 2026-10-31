package dfhost.dbgate;

import java.util.List;
import java.util.Locale;

/**
 * Stored procedures of the clan system, re-created from their callers in the decompiled Java (the MySQL bodies are not
 * in the jar). Each one is registered on the {@link SqlEngine} by {@link #register(SqlEngine)}.
 *
 * <pre>
 * createClan(GameID, WorldID, ClanGUID, Banner, Motto, Name, Charter, AcceptMembers, Alignment, Races, Removed, Counter)
 *      job.java:154 (SFPlayerClanCreateClanActionNew). ClanGUID is a TEMPORARY GUID; updateClanGUID replaces it.
 *      Caller: ErrorCode != 0 -> "db failure"; any ROW returned -> "another clan with this name exists"; empty -> ok.
 * updateClanGUID(GameID, WorldID, ClanGUID, TemporaryGUID, PublicID, PrivateID, ManagementID)   job.java:217
 * updateClanLookup(ClanGUID, CharacterGUID)              job.java:261, connection Boards, only when UseBoardManager
 * deleteClan(GameID, WorldID, ClanGUID, 'Name')          lcg.java:104 (SFPersistenceWorkerDeleteOneClan)
 * updateClanMemberKillTables(GameID, WorldID, 'ts', ClanGUID, CharacterID, VictimClanGUID, VictimCharacterID)  jis.java:1792
 * updateClanMemberGankTables(same)                       jis.java:1792
 * updateClanMemberReviveTables(GameID, WorldID, 'ts', ClanGUID, CharacterID, RevivedCharacterID)   lyg.java:156
 * updateClanVaultTables(GameID, WorldID, 'ts', ClanGUID, CharacterID, 'Resource', Quantity, 'SourceName', Type, SourceGUID)  jom.java:70
 * updateClanControlPointsTables(GameID, WorldID, ClanGUID, 'ClanName', 'Point', CharacterID, x, y, z, 'PosName', 'ts')  fdc.java:123
 * </pre>
 *
 * startHighscoreManagement, updatePlayerKilledMonsterTable and updatePlayerGankReviveTables, no-ops here before, are real
 * procedures in {@link StatsProcedures} since 2026-10-29 (parity dbhandlers).
 */
public final class ClanProcedures {

    private ClanProcedures() {
    }

    public static void register(SqlEngine sql) {
        sql.register("createClan", new SqlEngine.Procedure() {
            public SqlEngine.Result call(SqlEngine e, List<Object> a) {
                return createClan(e, a);
            }
        });
        sql.register("updateClanGUID", new SqlEngine.Procedure() {
            public SqlEngine.Result call(SqlEngine e, List<Object> a) {
                need(a, 7);
                String w = " WHERE GameID=" + num(a, 0) + " AND WorldID=" + num(a, 1) + " AND ClanGUID=" + num(a, 3);
                e.execute("UPDATE clan_info SET ClanGUID=" + num(a, 2) + ", PublicID=" + num(a, 4) + ", PrivateID=" + num(a, 5)
                        + ", ManagementID=" + num(a, 6) + w);
                SqlEngine.Result r = e.execute("UPDATE clan_names SET ClanGUID=" + num(a, 2) + w);
                return summary(r, "updateClanGUID " + num(a, 3) + " -> " + num(a, 2) + ": " + r.rowsAffected + " row(s)");
            }
        });
        sql.register("updateClanLookup", new SqlEngine.Procedure() {
            public SqlEngine.Result call(SqlEngine e, List<Object> a) {
                return summary(new SqlEngine.Result(), "updateClanLookup: no forum here, no-op");
            }
        });
        sql.register("deleteClan", new SqlEngine.Procedure() {
            public SqlEngine.Result call(SqlEngine e, List<Object> a) {
                need(a, 3);
                String w = " WHERE GameID=" + num(a, 0) + " AND WorldID=" + num(a, 1) + " AND ClanGUID=" + num(a, 2);
                int n = 0;
                n += e.execute("DELETE FROM clan_info" + w).rowsAffected;
                n += e.execute("DELETE FROM clan_names" + w).rowsAffected;
                n += e.execute("DELETE FROM clan_application_list" + w).rowsAffected;
                n += e.execute("DELETE FROM clan_banned_list" + w).rowsAffected;
                n += e.execute("DELETE FROM clan_vault" + w).rowsAffected;
                n += e.execute("DELETE FROM clan_wager WHERE GameID=" + num(a, 0) + " AND WorldID=" + num(a, 1) + " AND ClanID=" + num(a, 2)).rowsAffected;
                return summary(new SqlEngine.Result(), "deleteClan " + num(a, 2) + ": " + n + " row(s) removed");
            }
        });
        sql.register("updateClanMemberKillTables", counter("clan_war_player_kill_counter", "VictimClanGUID", "VictimCharacterID"));
        sql.register("updateClanMemberGankTables", counter("clan_war_player_gank_counter", "VictimClanGUID", "VictimCharacterID"));
        sql.register("updateClanMemberReviveTables", counter("clan_member_revive_counter", null, "RevivedCharacterID"));
        sql.register("updateClanVaultTables", new SqlEngine.Procedure() {
            public SqlEngine.Result call(SqlEngine e, List<Object> a) {
                need(a, 10);
                SqlEngine.Result r = e.execute("INSERT INTO clan_vault_transactions(GameID, WorldID, Timestamp, ClanGUID, CharacterID, ResourceName,"
                        + " Quantity, SourceName, Type, SourceGUID) VALUES(" + num(a, 0) + "," + num(a, 1) + "," + str(a, 2) + "," + num(a, 3) + ","
                        + num(a, 4) + "," + str(a, 5) + "," + num(a, 6) + "," + str(a, 7) + "," + num(a, 8) + "," + num(a, 9) + ")");
                return summary(r, "updateClanVaultTables: logged");
            }
        });
        sql.register("updateClanControlPointsTables", new SqlEngine.Procedure() {
            public SqlEngine.Result call(SqlEngine e, List<Object> a) {
                need(a, 11);
                SqlEngine.Result r = e.execute("INSERT INTO clan_control_points_history(GameID, WorldID, ClanGUID, ClanName, ControlPointName,"
                        + " CharacterID, PositionX, PositionY, PositionZ, PositionName, Timestamp) VALUES(" + num(a, 0) + "," + num(a, 1) + ","
                        + num(a, 2) + "," + str(a, 3) + "," + str(a, 4) + "," + num(a, 5) + "," + num(a, 6) + "," + num(a, 7) + "," + num(a, 8) + ","
                        + str(a, 9) + "," + str(a, 10) + ")");
                return summary(r, "updateClanControlPointsTables: logged");
            }
        });
        // [city build rights 2026-10-23] the clan application ("Apply" on Browse clans, egw / jln): was an unknown procedure,
        // so every application failed with "Operation Unsuccessful" and nobody could join a clan through the clan pages.
        // Call insertPlayerApplication(GameID, WorldID, ClanGUID, CharacterID); egw.f expects ONE row of TWO columns, the
        // first 1 = already applied (no new row), else the application row is inserted (Recruits page guy, accepted by lat).
        sql.register("insertPlayerApplication", new SqlEngine.Procedure() {
            public SqlEngine.Result call(SqlEngine e, List<Object> a) {
                need(a, 4);
                String w = " WHERE GameID=" + num(a, 0) + " AND WorldID=" + num(a, 1) + " AND ClanGUID=" + num(a, 2) + " AND CharacterID=" + num(a, 3);
                boolean already = !e.execute("SELECT CharacterID FROM clan_application_list" + w).rows.isEmpty();
                if (!already) {
                    e.execute("INSERT INTO clan_application_list(GameID, WorldID, ClanGUID, CharacterID, TimeStamp) VALUES(" + num(a, 0) + ","
                            + num(a, 1) + "," + num(a, 2) + "," + num(a, 3) + ", NOW())");
                }
                SqlEngine.Result r = new SqlEngine.Result();
                r.names = new String[]{"AlreadyApplied", "Applied"};
                r.types = new SqlEngine.Type[]{SqlEngine.Type.INT, SqlEngine.Type.INT};
                r.rows.add(new Object[]{Long.valueOf(already ? 1 : 0), Long.valueOf(already ? 0 : 1)});
                r.rowsAffected = already ? 0 : 1;
                r.summary = "insertPlayerApplication clan " + num(a, 2) + " character " + num(a, 3) + (already ? ": already applied" : ": inserted");
                return r;
            }
        });
    }

    /** createClan: refuse a duplicate name (case-insensitive, like MySQL) with one row, else insert into both tables. */
    static SqlEngine.Result createClan(SqlEngine e, List<Object> a) {
        need(a, 12);
        String game = num(a, 0), world = num(a, 1), guid = num(a, 2), name = str(a, 5);
        SqlEngine.Result dup = e.execute("SELECT ClanGUID, ClanName FROM clan_names WHERE GameID=" + game + " AND WorldID=" + world + " AND ClanName=" + name);
        if (!dup.rows.isEmpty()) {
            dup.summary = "createClan: name " + name + " already exists -> 1 row";
            return dup;
        }
        e.execute("INSERT INTO clan_info(GameID, WorldID, ClanGUID, ClanBanner, ClanMotto, ClanName, CharterText, AcceptMembers, AllowedAlignments,"
                + " AllowedRaces, ScheduledForRemoval, Counter, BankPolicy, PublicID, PrivateID, ManagementID, CreatedTS) VALUES(" + game + "," + world + ","
                + guid + "," + str(a, 3) + "," + str(a, 4) + "," + name + "," + str(a, 6) + "," + num(a, 7) + "," + str(a, 8) + "," + str(a, 9) + ","
                + num(a, 10) + "," + num(a, 11) + ", 0, 0, 0, 0, NOW())");
        e.execute("INSERT INTO clan_names(GameID, WorldID, ClanGUID, ClanName) VALUES(" + game + "," + world + "," + guid + "," + name + ")");
        return summary(new SqlEngine.Result(), "createClan " + name + " guid " + guid + ": inserted");
    }

    /** Appends one event row to table and bumps Counter in table_overview for (clan, character). */
    private static SqlEngine.Procedure counter(final String table, final String col6, final String col7) {
        return new SqlEngine.Procedure() {
            public SqlEngine.Result call(SqlEngine e, List<Object> a) {
                need(a, col6 == null ? 6 : 7);
                String game = num(a, 0), world = num(a, 1), ts = str(a, 2), clan = num(a, 3), ch = num(a, 4);
                if (col6 == null) {
                    e.execute("INSERT INTO " + table + "(GameID, WorldID, Timestamp, ClanGUID, CharacterID, " + col7 + ") VALUES(" + game + "," + world + ","
                            + ts + "," + clan + "," + ch + "," + num(a, 5) + ")");
                } else {
                    e.execute("INSERT INTO " + table + "(GameID, WorldID, Timestamp, ClanGUID, CharacterID, " + col6 + ", " + col7 + ") VALUES(" + game + ","
                            + world + "," + ts + "," + clan + "," + ch + "," + num(a, 5) + "," + num(a, 6) + ")");
                }
                SqlEngine.Result r = e.execute("INSERT INTO " + table + "_overview(GameID, WorldID, ClanGUID, CharacterID, Timestamp, Counter) VALUES(" + game
                        + "," + world + "," + clan + "," + ch + "," + ts + ", 1) ON DUPLICATE KEY UPDATE Counter=Counter+1, Timestamp=" + ts);
                return summary(r, table + ": +1 for character " + ch);
            }
        };
    }

    private static void need(List<Object> a, int n) {
        if (a.size() < n) {
            throw new SqlEngine.Unsupported("procedure expects " + n + " arguments, got " + a.size());
        }
    }

    private static SqlEngine.Result summary(SqlEngine.Result r, String s) {
        SqlEngine.Result out = new SqlEngine.Result();
        out.rowsAffected = r.rowsAffected;
        out.errorCode = r.errorCode;
        out.summary = s;
        return out;
    }

    /** Number argument as SQL text (strings that hold numbers pass through; anything else becomes 0). */
    static String num(List<Object> a, int i) {
        Object v = a.get(i);
        if (v == null) {
            return "NULL";
        }
        if (v instanceof Number) {
            String s = v.toString();
            return s.endsWith(".0") ? s.substring(0, s.length() - 2) : s;
        }
        String s = v.toString().trim();
        try {
            return String.valueOf(Long.parseLong(s));
        } catch (NumberFormatException e) {
            try {
                return String.valueOf(Double.parseDouble(s));
            } catch (NumberFormatException e2) {
                return "0";
            }
        }
    }

    /** Argument as a quoted SQL string literal. */
    static String str(List<Object> a, int i) {
        Object v = a.get(i);
        if (v == null) {
            return "NULL";
        }
        return "'" + v.toString().replace("\\", "\\\\").replace("'", "\\'") + "'";
    }

    static String lower(String s) {
        return s.toLowerCase(Locale.ROOT);
    }
}
