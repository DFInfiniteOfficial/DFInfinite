// override_ui (game mode protocol v1 + v1.1, 2026-10-24, Source/notes/game_mode_protocol.md 5 + 9): the layout of the game-mode
// windows, pure (no game classes): DfUiModeWindow turns the Sink calls into New UI components in the /admin skin (DfAdminSkin),
// Source/tools/mode_sim records them and Source/tools/mode_render.py draws them headless (text measured with the game's real
// metrics, newui_metrics.py). Everything shown comes from DfUiMode (the server's lines); nothing here knows "arena" - teams,
// colours, labels, match types, modifiers and window names are what the server announced.
//   teampick           the lobby bindstone: "Choose a team", a card per team (colour, size, roster + READY, Join / Leave)
//   teamstone <team>   a team stone: the match card, the rosters (READY / vote / DOWN / OUT / WIN tags, your own row), the YOU
//                      row (ready toggle, last result, leave), the vote for the match type (the server's "type" list with
//                      tallies and hints) and the combinable modifiers (want / ready, ON next match)
//   result             the end-of-match board from "score" (headline, takedowns, ganks, winners)
// compact = true for small screens (fewer roster rows, no hint lines): every window fits 1280 x 720.
import java.util.List;

public final class DfUiModeLayout {
    private DfUiModeLayout() {
    }

    public interface Sink {
        /** a card (P_CARD), a darker pane (P_PANE) or an accent outline (P_HILITE) */
        void panel(int x, int y, int w, int h, int style);

        /** a solid rectangle in a colour (team strips, tags) */
        void fill(int x, int y, int w, int h, int rgb);

        /** a text; rgb >= 0 overrides the style's colour; id >= 0 = a live label the window updates every second */
        void text(int x, int y, int w, int h, int style, int rgb, String s, int id);

        void button(int x, int y, int w, int h, int style, String s, int act, String arg);

        /** an item icon: by resource name (the game's own icon art), else a tile for its category; id = the catalog id */
        void icon(int x, int y, int size, String resource, String category, int id);

        /** a one-line text field (id: DfUiLoadoutLayout.E_*) */
        void edit(int x, int y, int w, int h, int id, String text);
    }

    public static final int W_PICK = 700, W_STONE = 780, W_RESULT = 640, G = 16, ROWS = 8, ROW_H = 26;
    public static final int T_TITLE = 0, T_SUB = 1, T_BODY = 2, T_BOLD = 3, T_SMALL = 4, T_LABEL = 5, T_OK = 6, T_WARN = 7,
            T_MUTED = 8, T_TEAM = 9, T_TAG = 10, T_WRAP = 11, T_CAPTION = 12;   // T_CAPTION: 12 px, dim, centred (item slot labels)
    public static final int P_CARD = 0, P_PANE = 1, P_HILITE = 2;
    public static final int B_PRIMARY = 0, B_SECONDARY = 1, B_DANGER = 2;
    public static final int A_CLOSE = 0, A_JOIN = 1, A_LEAVE = 2, A_READY = 3, A_VOTE = 4, A_MOD = 5, A_RESULT = 6, A_SPECTATE = 7;
    public static final int ID_PHASE = 1, ID_STATUS = 2, ID_START = 3, ID_NOTICE = 4;
    public static final int RGB_OK = 0x22C55E, RGB_TAG = 0x3A4150, RGB_TEXT = 0xE8ECF1, RGB_DIM = 0x9AA4B1, RGB_STRIPE = 0x30353E,
            RGB_WARN = 0xF59E0B, RGB_GOLD = 0xFACC15, RGB_ME = 0x9CC3FF;
    public static final String TEAMPICK = "teampick", TEAMSTONE = "teamstone", RESULT = "result", LOADOUTS = "loadouts";

    /** the window title */
    public static String title(String window, String arg) {
        if (window.equals(TEAMPICK)) return "Choose a team";
        if (window.equals(RESULT)) return "Match result";
        if (window.equals(LOADOUTS)) return DfUiLoadoutLayout.title();
        DfUiMode.Team t = DfUiMode.team(arg);
        return t != null ? t.label + " stone" : "Team stone";
    }

    /** the small text after the title (the mode's own title, e.g. "The Black Ring") */
    public static String subtitle() {
        return DfUiMode.title;
    }

    public static int width(String window) {
        return window.equals(TEAMPICK) ? W_PICK : window.equals(RESULT) ? W_RESULT : window.equals(LOADOUTS) ? DfUiLoadoutLayout.W : W_STONE;
    }

    /** the button style nearest to a team's colour (the skin has accent blue and danger red buttons) */
    static int buttonFor(int rgb) {
        int r = (rgb >> 16) & 255, g = (rgb >> 8) & 255, b = rgb & 255;
        return r > b + 40 && r > g ? B_DANGER : B_PRIMARY;
    }

    /** a text cut with "..." when it would not fit w pixels at size px (estimate: Segoe UI averages ~0.4 of the drawn size) */
    public static String clip(String s, int w, int px) {
        int max = Math.max(4, (int)(w / (px * 4.0 / 3.0 * 0.40)));
        return s.length() <= max ? s : s.substring(0, max - 3).trim() + "...";
    }

    /** lays the window out at client width w; returns the client height it needs */
    public static int build(Sink s, String window, String arg, int w, long now, boolean compact) {
        if (window.equals(TEAMPICK)) return teampick(s, w, now, compact);
        if (window.equals(RESULT)) return result(s, w, compact);
        if (window.equals(LOADOUTS)) return DfUiLoadoutLayout.build(s, w, now, compact);
        return teamstone(s, arg, w, now, compact);
    }

    public static int build(Sink s, String window, String arg, int w, long now) {
        return build(s, window, arg, w, now, false);
    }

    // ---- teampick -----------------------------------------------------------------------------------------------------------

    static int teampick(Sink s, int w, long now, boolean compact) {
        int y = G;
        boolean canWatch = DfUiMode.myTeam().equals("none");      // spec 9.7: spectate from the Lobby without a team
        int iw = w - 2 * G - (canWatch ? 170 : 0);
        s.text(G, y, iw, 36, T_WRAP, -1,
                "Pick a side. You are moved to your team's platform - press F on your team stone there to get ready and vote for the next match.", -1);
        if (canWatch) s.button(w - G - 156, y, 156, 36, B_SECONDARY, "Spectate", A_SPECTATE, "on");
        y += 44;
        List teams = DfUiMode.teams;
        int n = Math.max(1, teams.size());
        int cw = (w - 2 * G - (n - 1) * G) / n;
        int rows = compact ? 5 : ROWS;
        int ch = 70 + rows * ROW_H + 56;
        String mine = DfUiMode.myTeam();
        for (int i = 0; i < teams.size(); i++) {
            DfUiMode.Team t = (DfUiMode.Team)teams.get(i);
            int x = G + i * (cw + G);
            boolean my = t.id.equals(mine);
            rosterCard(s, x, y, cw, ch, t, my, false, rows);
            int by = y + ch - 48;
            if (my) {
                s.text(x + G, by, cw - 2 * G - 120, 36, T_OK, -1, "You are on this team", -1);
                s.button(x + cw - G - 112, by + 2, 112, 32, B_SECONDARY, "Leave", A_LEAVE, "");
            } else {
                s.button(x + G, by, cw - 2 * G, 36, buttonFor(t.rgb), "Join " + t.label, A_JOIN, t.id);
            }
        }
        if (teams.isEmpty()) s.text(G, y, w - 2 * G, 24, T_MUTED, -1, "Waiting for the server's team list...", -1);
        y += ch + G;
        y = matchCard(s, y, w, now, false);
        return notice(s, y, w, now);
    }

    static void rosterCard(Sink s, int x, int y, int cw, int ch, DfUiMode.Team t, boolean mine, boolean votes) {
        rosterCard(s, x, y, cw, ch, t, mine, votes, ROWS);
    }

    /** a team card: colour strip, label, "n players - r ready", the roster (status + vote tags, own row) */
    static void rosterCard(Sink s, int x, int y, int cw, int ch, DfUiMode.Team t, boolean mine, boolean votes, int rows) {
        s.panel(x, y, cw, ch, P_CARD);
        s.fill(x + 1, y + 1, cw - 2, mine ? 6 : 4, t.rgb);
        List r = DfUiMode.roster(t.id);
        int ready = DfUiMode.readyCount(t.id);
        s.text(x + G, y + 14, cw - 2 * G - 90, 26, T_TEAM, t.rgb, t.label, -1);
        if (mine) {
            s.fill(x + cw - G - 84, y + 17, 84, 20, t.rgb);
            s.text(x + cw - G - 84, y + 17, 84, 20, T_TAG, 0xFFFFFF, "YOUR TEAM", -1);
        }
        boolean fight = DfUiMode.phase().equals("fight") || DfUiMode.phase().equals("countdown");
        int dn = DfUiMode.downedCount(t.id);
        s.text(x + G, y + 40, cw - 2 * G, 18, T_SMALL, -1, fight
                ? r.size() + (r.size() == 1 ? " player" : " players") + " - " + DfUiMode.aliveCount(t.id) + " standing" + (dn > 0 ? ", " + dn + " downed" : "")
                : r.size() + (r.size() == 1 ? " player" : " players") + " - " + ready + " ready", -1);
        int ry = y + 66;
        if (r.isEmpty()) {
            s.text(x + G, ry, cw - 2 * G, ROW_H, T_MUTED, -1, "No one yet - be the first.", -1);
            return;
        }
        String myName = DfUiMode.str(DfUiMode.me, "name", "");
        int shown = r.size() > rows ? rows - 1 : r.size();
        for (int i = 0; i < shown; i++) {
            DfUiMode.Member m = (DfUiMode.Member)r.get(i);
            int yy = ry + i * ROW_H;
            if (i % 2 == 1) s.fill(x + 6, yy, cw - 12, ROW_H, RGB_STRIPE);
            int tx = x + cw - G;
            // status tag: OUT / DOWN / WIN / READY (one), then the vote tag
            String st = null;
            int sbg = 0, sfg = 0x0B1A10;
            if (m.has('O')) { st = "OUT"; sbg = RGB_TAG; sfg = RGB_DIM; }
            else if (m.has('K')) { st = "DOWN"; sbg = RGB_WARN; sfg = 0x1A1203; }
            else if (m.has('W')) { st = "WIN"; sbg = RGB_GOLD; sfg = 0x1A1603; }
            else if (m.has('R')) { st = "READY"; sbg = RGB_OK; }
            if (st != null) {
                tx -= 58;
                s.fill(tx, yy + 4, 58, ROW_H - 8, sbg);
                s.text(tx, yy + 4, 58, ROW_H - 8, T_TAG, sfg, st, -1);
            }
            String vt = DfUiMode.flagTypeShort(m);
            if (votes && vt != null) {
                tx -= 52;
                s.fill(tx, yy + 4, 46, ROW_H - 8, RGB_TAG);
                s.text(tx, yy + 4, 46, ROW_H - 8, T_TAG, RGB_TEXT, vt, -1);
            }
            boolean me = myName.length() > 0 && m.name.equals(myName);
            String extra = (me ? "  (you)" : "") + (!m.has('O') && !m.has('K') && !m.has('D') && m.has('M') ? "  (fighting)" : "");
            int nw = tx - x - G - 6;
            int col = m.has('O') || (m.has('D') && !m.has('K')) ? RGB_DIM : me ? RGB_ME : -1;
            s.text(x + G, yy, nw, ROW_H, me ? T_BOLD : T_BODY, col, clip(m.name + extra, nw, 14), -1);
        }
        if (shown < r.size()) s.text(x + G, ry + shown * ROW_H, cw - 2 * G, ROW_H, T_MUTED, -1, "+ " + (r.size() - shown) + " more", -1);
    }

    /** the match card: phase (big), status line, what starts it; live labels */
    static int matchCard(Sink s, int y, int w, long now, boolean top) {
        int h = 88;
        s.panel(G, y, w - 2 * G, h, P_CARD);
        s.text(2 * G, y + 10, 200, 18, T_LABEL, -1, top ? "MATCH" : "MATCH STATUS", -1);
        s.text(2 * G, y + 28, w - 4 * G, 26, T_SUB, -1, DfUiMode.phaseTitle(now), ID_PHASE);
        s.text(2 * G, y + 54, w - 4 * G, 16, T_SMALL, -1, DfUiMode.statusLine(now), ID_STATUS);
        s.text(2 * G, y + 70, w - 4 * G, 16, T_SMALL, -1, DfUiMode.startLine(now), ID_START);
        return y + h + G;
    }

    static int notice(Sink s, int y, int w, long now) {
        s.text(G, y - 6, w - 2 * G, 20, T_WARN, -1, DfUiMode.noticeText(now), ID_NOTICE);
        return y + 18;
    }

    // ---- teamstone ----------------------------------------------------------------------------------------------------------

    static int teamstone(Sink s, String arg, int w, long now, boolean compact) {
        DfUiMode.Team stone = DfUiMode.team(arg);
        String mine = DfUiMode.myTeam();
        if (stone == null) stone = DfUiMode.team(mine);
        if (stone == null && !DfUiMode.teams.isEmpty()) stone = (DfUiMode.Team)DfUiMode.teams.get(0);
        int y = matchCard(s, G, w, now, true);
        if (stone == null) {
            s.text(G, y, w - 2 * G, 24, T_MUTED, -1, "Waiting for the server's team list...", -1);
            return y + 40;
        }
        List teams = DfUiMode.teams;
        int n = Math.max(1, teams.size());
        int cw = (w - 2 * G - (n - 1) * G) / n;
        int rows = compact ? 3 : 6;
        int ch = 70 + rows * ROW_H + 8;
        rosterCard(s, G, y, cw, ch, stone, stone.id.equals(mine), true, rows);
        int col = 1;
        for (int i = 0; i < teams.size(); i++) {
            DfUiMode.Team t = (DfUiMode.Team)teams.get(i);
            if (t == stone) continue;
            rosterCard(s, G + col * (cw + G), y, cw, ch, t, t.id.equals(mine), true, rows);
            col++;
        }
        y += ch + G;
        if (!stone.id.equals(mine)) {
            int ah = 96;
            s.panel(G, y, w - 2 * G, ah, P_CARD);
            String txt = mine.equals("none") ? "You are not on a team yet." : "You are on the " + DfUiMode.team(mine).label + ".";
            s.text(2 * G, y + 14, w - 4 * G - 220, 22, T_BOLD, -1, "This is the " + stone.label + "'s stone.", -1);
            s.text(2 * G, y + 38, w - 4 * G - 220, 18, T_SMALL, -1, txt + " Joining moves you to their platform.", -1);
            s.button(w - 2 * G - 200, y + (ah - 40) / 2, 200, 40, buttonFor(stone.rgb), "Join " + stone.label, A_JOIN, stone.id);
            y += ah + G;
            return notice(s, y, w, now);
        }
        // YOU: ready toggle, last result, leave
        boolean ready = DfUiMode.meReady();
        int h1 = 64;
        s.panel(G, y, w - 2 * G, h1, P_CARD);
        if (ready) s.button(2 * G, y + 12, 180, 40, B_SECONDARY, "Not ready", A_READY, "off");
        else s.button(2 * G, y + 12, 180, 40, B_PRIMARY, "I'm ready", A_READY, "on");
        boolean hasScore = !DfUiMode.score.isEmpty();
        int rightW = 132 + (hasScore ? 140 + 12 : 0);
        int tw = w - 4 * G - 196 - rightW - 12;
        s.text(2 * G + 196, y + 12, tw, 20, ready ? T_OK : T_BOLD, -1, ready ? "You are READY" : "Not ready yet", -1);
        s.text(2 * G + 196, y + 32, tw, 18, T_SMALL, -1, clip("Ready = you fight in the next match.", tw, 12), -1);
        if (hasScore) s.button(w - 2 * G - 132 - 12 - 140, y + 12, 140, 40, B_SECONDARY, "Last result", A_RESULT, "");
        s.button(w - 2 * G - 132, y + 12, 132, 40, B_SECONDARY, "Leave team", A_LEAVE, "");
        y += h1 + G;
        // the vote: match types (+ modifiers)
        List types = DfUiMode.voteTypes();
        List mods = DfUiMode.mods;
        int hint = compact ? 0 : 34;                            // full layout: the server's hints, up to 2 lines
        int h2 = 96 + hint + (mods.isEmpty() ? 0 : 82 + (compact ? 0 : 16));
        s.panel(G, y, w - 2 * G, h2, P_CARD);
        s.text(2 * G, y + 10, 400, 18, T_LABEL, -1, "VOTE: NEXT MATCH TYPE", -1);
        String vote = DfUiMode.myVote();
        int nt = Math.max(1, types.size()), bw = (w - 4 * G - (nt - 1) * 12) / nt;
        for (int i = 0; i < types.size(); i++) {
            DfUiMode.Choice c = (DfUiMode.Choice)types.get(i);
            int bx = 2 * G + i * (bw + 12);
            boolean sel = vote.equals(c.id);
            if (sel) s.panel(bx - 3, y + 29, bw + 6, 46, P_HILITE);
            s.button(bx, y + 32, bw, 40, sel ? B_PRIMARY : B_SECONDARY, clip(c.label, bw - 24, 14), A_VOTE, sel ? "none" : c.id);
            int v = DfUiMode.votes(c.id);
            s.text(bx, y + 74, bw, 16, sel ? T_OK : T_SMALL, -1, v + (v == 1 ? " vote" : " votes") + (sel ? " - yours" : ""), -1);
            if (hint > 0 && c.hint.length() > 0) s.text(bx, y + 90, bw, 34, T_WRAP, -1, clip(c.hint, bw * 2 - 20, 12), -1);
        }
        if (!mods.isEmpty()) {
            int my = y + 96 + hint;
            s.text(2 * G, my, 600, 18, T_LABEL, -1, "MODIFIERS - any combination; most of the ready players switch one on", -1);
            int nm = mods.size(), mw = (w - 4 * G - (nm - 1) * 12) / nm;
            for (int i = 0; i < nm; i++) {
                DfUiMode.Choice c = (DfUiMode.Choice)mods.get(i);
                int bx = 2 * G + i * (mw + 12);
                boolean on = DfUiMode.myMod(c.id);
                int[] ms = DfUiMode.modState(c.id);
                if (on) s.panel(bx - 3, my + 19, mw + 6, 40, P_HILITE);
                s.button(bx, my + 22, mw, 34, on ? B_PRIMARY : B_SECONDARY, clip((on ? "On: " : "Off: ") + c.label, mw - 24, 14), A_MOD, c.id + (on ? " off" : " on"));
                String line = (ms[1] > 0 ? ms[0] + " of " + ms[1] + " ready want it" : ms[0] + " want it") + (ms[2] == 1 ? " - ON next match" : "");
                s.text(bx, my + 58, mw, 16, ms[2] == 1 ? T_OK : T_SMALL, -1, clip(line, mw, 12), -1);
                if (!compact && c.hint.length() > 0) s.text(bx, my + 74, mw, 16, T_MUTED, -1, clip(c.hint, mw, 12), -1);
            }
        }
        y += h2 + G;
        return notice(s, y, w, now);
    }

    // ---- result -------------------------------------------------------------------------------------------------------------

    static int result(Sink s, int w, boolean compact) {
        int y = G;
        List rows = DfUiMode.scoreSorted();
        s.panel(G, y, w - 2 * G, 64, P_CARD);
        String head = DfUiMode.resultTitle();
        int hc = -1;
        if (head.endsWith(" wins")) {
            for (int i = 0; i < DfUiMode.teams.size(); i++) {
                DfUiMode.Team t = (DfUiMode.Team)DfUiMode.teams.get(i);
                if (head.equals(t.label + " wins")) hc = t.rgb;
            }
        }
        s.text(2 * G, y + 10, w - 4 * G, 26, T_TEAM, hc >= 0 ? hc : head.startsWith("Defeat") ? 0xEF4444 : RGB_GOLD, head, -1);
        String type = DfUiMode.str(DfUiMode.state, "type", "none");
        if (type.equals("none")) type = DfUiMode.str(DfUiMode.state, "last", "none");
        s.text(2 * G, y + 38, w - 4 * G, 18, T_SMALL, -1, DfUiMode.typeName(type) + " - " + rows.size() + (rows.size() == 1 ? " player" : " players"), -1);
        y += 64 + G;
        int max = compact ? 8 : 12;
        int th = 34 + Math.min(rows.size(), max) * ROW_H + 8;
        s.panel(G, y, w - 2 * G, th, P_CARD);
        int cx0 = 2 * G, cTeam = w - 2 * G - 330, cTd = w - 2 * G - 230, cGk = w - 2 * G - 140, cRes = w - 2 * G - 64;
        s.text(cx0, y + 8, 200, 18, T_LABEL, -1, "PLAYER", -1);
        s.text(cTeam, y + 8, 90, 18, T_LABEL, -1, "TEAM", -1);
        s.text(cTd, y + 8, 90, 18, T_LABEL, -1, "TAKEDOWNS", -1);
        s.text(cGk, y + 8, 70, 18, T_LABEL, -1, "GANKS", -1);
        String myName = DfUiMode.str(DfUiMode.me, "name", "");
        int ry = y + 34;
        int shown = rows.size() > max ? max - 1 : rows.size();
        for (int i = 0; i < shown; i++) {
            String[] e = (String[])rows.get(i);
            int yy = ry + i * ROW_H;
            if (i % 2 == 1) s.fill(G + 6, yy, w - 2 * G - 12, ROW_H, RGB_STRIPE);
            boolean me = e[0].equals(myName);
            s.text(cx0, yy, cTeam - cx0 - 8, ROW_H, me ? T_BOLD : T_BODY, me ? RGB_ME : -1, clip(e[0] + (me ? "  (you)" : ""), cTeam - cx0 - 8, 14), -1);
            DfUiMode.Team t = DfUiMode.team(e[1]);
            if (t != null) s.fill(cTeam, yy + 9, 8, 8, t.rgb);
            s.text(cTeam + 14, yy, 80, ROW_H, T_SMALL, -1, clip(t != null ? t.label : e[1], 80, 12), -1);
            s.text(cTd, yy, 60, ROW_H, T_BOLD, -1, e[2], -1);
            s.text(cGk, yy, 50, ROW_H, T_BODY, -1, e[3], -1);
            if (e[4].indexOf('W') >= 0) {
                s.fill(cRes, yy + 4, 48, ROW_H - 8, RGB_GOLD);
                s.text(cRes, yy + 4, 48, ROW_H - 8, T_TAG, 0x1A1603, "WIN", -1);
            } else if (e[4].indexOf('O') >= 0) {
                s.fill(cRes, yy + 4, 48, ROW_H - 8, RGB_TAG);
                s.text(cRes, yy + 4, 48, ROW_H - 8, T_TAG, RGB_DIM, "OUT", -1);
            }
        }
        if (rows.isEmpty()) s.text(cx0, ry, 400, ROW_H, T_MUTED, -1, "No score from the server.", -1);
        if (shown < rows.size()) s.text(cx0, ry + shown * ROW_H, 300, ROW_H, T_MUTED, -1, "+ " + (rows.size() - shown) + " more", -1);
        y += th + G;
        s.text(G, y - 6, w - 2 * G, 18, T_SMALL, -1, "Takedowns = knockdowns you caused. Closes by itself; the team stone shows it again (Last result).", -1);
        return y + 18;
    }
}
