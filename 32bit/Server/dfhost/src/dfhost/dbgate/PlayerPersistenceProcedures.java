package dfhost.dbgate;

import java.util.List;

/**
 * [persistence audit 2026-10-22, notes/persistence_audit.md] {@code Call loadPlayerDBPersistence(G, W, M)}, sent by the GL's
 * {@code fnt} LOAD_PLAYER_DB_PERSISTENCE on every PSO load (fnt.java:65-160). It was registered as an empty procedure, so the
 * meditation state the game WRITES (eyz.java:425 {@code Insert Into meditation_player ... On Duplicate Key Update}) and the
 * prayer timer it writes with every character save (zy.java:43 {@code player_info.LastTimePrayed}) were never read back: every
 * login reset meditation points / skill progress list / the two meditation flags to defaults and the prayer cooldown to 0.
 *
 * The answer the game expects (fnt.java:94-150): 0 rows = defaults, or 1 row of 5 fields:
 * {@code CurrentMeditationPoints (float), SkillProgressList ("name:rate:flag|..."), OfflineSkillingEnabled ("1"),
 * ContinueSkilling ("1"), LastTimePrayed (long ms)}. Field 4 is parsed with Long.valueOf, so it is returned as BIGINT
 * (the table stores it as DOUBLE).
 *
 * meditation_player had no declared key, so the game's "On Duplicate Key Update" appended a row at every write. This procedure
 * takes the LAST row (the newest) and, when there are several, collapses them into that one (one-time cleanup per character);
 * with {@code key=GameID,WorldID,CharacterID} declared in schema.txt (deploy step) the game's upsert then updates it in place.
 */
public final class PlayerPersistenceProcedures {
    private PlayerPersistenceProcedures() { }

    private static final String[] MED_COLS = {"GameID", "WorldID", "CharacterID", "CurrentMeditationPoints", "SkillProgressList",
            "OfflineSkillingEnabled", "ContinueSkilling"};
    private static final String[] KEY = {"GameID", "WorldID", "CharacterID"};

    public static void register(SqlEngine sql) {
        sql.register("loadPlayerDBPersistence", new SqlEngine.Procedure() {
            public SqlEngine.Result call(SqlEngine e, List<Object> a) {
                return load(e, a);
            }
        });
        // [parity dbhandlers 2026-10-29, notes/parity_dbhandlers.md]
        sql.declare("meditation_poll GameID:INT WorldID:INT CharacterID:INT Points:INT key=GameID,WorldID,CharacterID");
        sql.register("scanMeditationPollTable", new SqlEngine.Procedure() {
            public SqlEngine.Result call(SqlEngine e, List<Object> a) {
                return poll(e, a);
            }
        });
        sql.register("updatePlayerName", new SqlEngine.Procedure() {
            public SqlEngine.Result call(SqlEngine e, List<Object> a) {
                return rename(e, a);
            }
        });
    }

    /**
     * {@code Call scanMeditationPollTable(G, W)}: the gld's MEDITATION_SCAN worker (mbw.java:25, every few minutes) reads rows of
     * (CharacterID INT, Points INT) and sends each character 27395 crt {ia=4 "PointsEarned", dYh=Points} (eyz.java:628: added to
     * the meditation points if 0 &lt; Points and the total stays &lt;= 100000, else dropped). The producer of those rows was outside
     * the jar (the original web / account side); here an operator can grant points with
     * {@code INSERT INTO meditation_poll(GameID, WorldID, CharacterID, Points) VALUES(0, 0, M, P)}. Rows are handed out once
     * (deleted when returned); several rows of one character are summed (mbw keeps one value per character).
     */
    static SqlEngine.Result poll(SqlEngine e, List<Object> a) {
        SqlEngine.Result out = new SqlEngine.Result();
        out.names = new String[] {"CharacterID", "Points"};
        out.types = new SqlEngine.Type[] {SqlEngine.Type.INT, SqlEngine.Type.INT};
        if (a == null || a.size() < 2) return out;
        String where = " WHERE GameID=" + num(a.get(0)) + " AND WorldID=" + num(a.get(1));
        SqlEngine.Result r = e.execute("SELECT CharacterID, Points FROM meditation_poll" + where);
        if (r.rows.isEmpty()) {
            out.summary = "scanMeditationPollTable: nothing pending";
            return out;
        }
        java.util.Map<Long, Long> sum = new java.util.LinkedHashMap<Long, Long>();
        for (Object[] row : r.rows) {
            long m = num(row[0]), p = num(row[1]);
            if (m <= 0 || p <= 0) continue;
            Long had = sum.get(m);
            sum.put(m, Math.min(100000L, (had == null ? 0L : had) + p));
        }
        e.execute("DELETE FROM meditation_poll" + where);
        for (java.util.Map.Entry<Long, Long> en : sum.entrySet()) {
            out.rows.add(new Object[] {en.getKey(), en.getValue()});
        }
        out.summary = "scanMeditationPollTable: " + out.rows.size() + " character(s) get meditation points";
        return out;
    }

    /**
     * {@code Call updatePlayerName(G, W, M, CharacterGUID, 'First', 'Last')} from the GM rename (ewj.java:564). The GL renames the
     * character in memory only when ErrorCode is 0 (ewj.java:685-700), so the stored name in login_characters (character list,
     * name lookups) must change with it; an unknown character answers 1105 ("Player name change failed due to database failure").
     */
    static SqlEngine.Result rename(SqlEngine e, List<Object> a) {
        SqlEngine.Result out = new SqlEngine.Result();
        if (a == null || a.size() < 6) {
            throw new SqlEngine.Unsupported("procedure expects 6 arguments, got " + (a == null ? 0 : a.size()));
        }
        long m = num(a.get(2));
        SqlEngine.Result r = e.execute("UPDATE login_characters SET FirstName=" + ClanProcedures.str(a, 4) + ", LastName=" + ClanProcedures.str(a, 5)
                + " WHERE GameID=" + num(a.get(0)) + " AND WorldID=" + num(a.get(1)) + " AND CharacterID=" + m);
        out.rowsAffected = r.rowsAffected;
        out.errorCode = r.errorCode != 0 ? r.errorCode : r.rowsAffected == 0 ? 1105 : 0;
        out.summary = "updatePlayerName " + m + " -> " + a.get(4) + " " + a.get(5) + ": " + r.rowsAffected + " row(s)";
        return out;
    }

    private static long num(Object o) {
        if (o instanceof Number) return ((Number) o).longValue();
        try { return (long) Double.parseDouble(String.valueOf(o).trim()); } catch (Exception x) { return 0L; }
    }

    static SqlEngine.Result load(SqlEngine e, List<Object> a) {
        SqlEngine.Result out = new SqlEngine.Result();
        if (a == null || a.size() < 3) {
            return out;
        }
        long g = num(a.get(0)), w = num(a.get(1)), m = num(a.get(2));
        String where = " WHERE GameID=" + g + " AND WorldID=" + w + " AND CharacterID=" + m;
        SqlEngine.Result med = e.execute("SELECT CurrentMeditationPoints, SkillProgressList, OfflineSkillingEnabled, ContinueSkilling FROM meditation_player" + where);
        SqlEngine.Result info = e.execute("SELECT LastTimePrayed FROM player_info" + where);
        Object[] last = med.rows.isEmpty() ? null : med.rows.get(med.rows.size() - 1);
        Object prayed = info.rows.isEmpty() ? null : info.rows.get(0)[0];
        if (last == null && prayed == null) {
            return out;   // nothing stored: the game's defaults (as before)
        }
        if (med.rows.size() > 1) {   // collapse the appended duplicates into the newest row
            e.execute("DELETE FROM meditation_player" + where);
            e.upsertRow("meditation_player", MED_COLS, new Object[] {g, w, m, last[0], last[1], last[2], last[3]}, KEY, true);
        }
        out.names = new String[] {"CurrentMeditationPoints", "SkillProgressList", "OfflineSkillingEnabled", "ContinueSkilling", "LastTimePrayed"};
        out.types = new SqlEngine.Type[] {SqlEngine.Type.DOUBLE, SqlEngine.Type.STRING, SqlEngine.Type.INT, SqlEngine.Type.INT, SqlEngine.Type.BIGINT};
        out.rows.add(new Object[] {
                last == null ? null : last[0],
                last == null ? null : last[1],
                last == null ? null : last[2],
                last == null ? null : last[3],
                Long.valueOf(prayed == null ? 0L : num(prayed))});
        out.summary = "loadPlayerDBPersistence " + m + ": " + (last == null ? "no meditation row" : med.rows.size() + " meditation row(s)")
                + ", LastTimePrayed " + (prayed == null ? "-" : String.valueOf(num(prayed)));
        return out;
    }
}
