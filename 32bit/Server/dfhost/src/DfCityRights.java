/*
 * [city build rights 2026-10-23, notes/holdings_impl.md 9] Who may build in a clan city / hamlet - server-authoritative, on the
 * GameLogic that runs the city (kfi SFCityServer).
 *
 * The game's rule (kfi.a(SFGUID clan, SFGUID player, SFClanAccessLevelType rank, int op), 1.0): the player's clan owns the city
 * AND (rank.canPerformCityOperation() = General (9) or above, OR the player is one of the city's mayors kfi.koJ). That one test
 * gated the clan stone menu (op 1 BUILD_CITY, op 2 BIND_TO_CITY), the structure list (18693 auh) and every build / upgrade /
 * downgrade / destroy (18690 ecj). There is no per-clan setting in 1.0 (SFClanAccessLevelType: every "required rank" is a
 * constant) - so a Recruit..Colonel never saw "Build" on the stone.
 *
 * Now (dfhost.tools.CityRightsPatch rewrites kfi.a to call check() below, and tags the call sites):
 *   op 1 BUILD (ecj: build, upgrade, downgrade, destroy) - owner clan AND (leader OR rank >= the clan's minimum build rank
 *        (dfhost.holdings.CityBuildRanks, default Lieutenant = the game's officer rank) OR mayor). A refusal is answered by the
 *        game as 18695 result 2 and here with a chat line that says why.
 *   op 2 BIND  (stone menu BIND_TO_CITY) - unchanged game rule (General+ or mayor).
 *   op 3 MENU  (stone menu BUILD_CITY, was op 1) - any member of the owner clan (Recruit+) or a mayor: everyone may OPEN the
 *        City Builder; members below the minimum see it read-only.
 *   op 4 LIST  (18693 auh structure list, was op 1) - like MENU, and the player gets the "[citybuild] status ..." machine line
 *        (New UI: read-only City Builder) when he may not build.
 * Chat (any channel, never broadcast; the gld forwards the line to the player's object here, dfhost.CityRightsRelay):
 *   !citybuild                      status: the clan's rule, your rank, whether you can build
 *   /citybuild rank <rank>          leader only: set the minimum rank (1..10, a rank name, "officers", "leader", "all")
 *   /citybuild rank <rank> clan <Clan Name>   game masters (account access level ADMIN): any clan
 * Replies: a readable NOTIFICATION_GENERIC line, then "[citybuild] status clan=<n> rank=<r> min=<m> can=<0|1> leader=<0|1>
 *   default=<0|1> name=<Clan Name>" (or "[citybuild] set ..." / "[citybuild] refused <code>").
 */
import java.io.File;
import spenefett.gamelogic.framework.clientcontrol.SFPlayerAccessLevelType;
import spenefett.gamelogic.framework.object.chat.SFChatConstants$ChatNotificationType;
import spenefett.gamelogic.framework.object.clan.SFClanAccessLevelType;
import spenefett.util.SFGUID;

import dfhost.holdings.CityBuildRanks;

public final class DfCityRights {
    public static final int OP_BUILD = 1, OP_BIND = 2, OP_MENU = 3, OP_LIST = 4;
    public static final CityBuildRanks STORE = new CityBuildRanks(new File(System.getProperty("dfhost.cityRights.file", "../clan_build_ranks.properties")));
    static int checks, allowed, refused, lists, chats, sets;
    /** set only while DfChatCommands runs the staff tool /gmcitybuild (clan features otherwise follow the clan rank only, never an access tier) */
    public static boolean gmTool = false;

    private DfCityRights() {
    }

    /** The body of the patched kfi.a(SFGUID, SFGUID, SFClanAccessLevelType, int) (game thread). */
    public static boolean check(kfi city, SFGUID clan, SFGUID player, SFClanAccessLevelType rank, int op) {
        checks++;
        try {
            SFGUID owner = city.aiv();
            if (owner == null || clan == null || !owner.equals(clan)) return false;
            boolean mayor = player != null && city.koJ != null && city.koJ.contains(player);
            int r = rank == null ? 0 : rank.ordinal();
            String clanName = city.aiw();
            switch (op) {
                case OP_BIND:
                    return (rank != null && rank.canPerformCityOperation()) || mayor;
                case OP_MENU:
                    return r >= CityBuildRanks.RECRUIT || mayor;
                case OP_LIST: {
                    lists++;
                    boolean can = mayor || STORE.canBuild(clanName, r);
                    jis pso = pso(player);
                    if (pso != null) {
                        if (!can) say(pso, "You can look around the City Builder of " + city.pe() + " but not build: in " + clanName + " "
                                + CityBuildRanks.describe(STORE.minRank(clanName)) + " may build. Your rank: " + CityBuildRanks.name(r) + ".", null);
                        say(pso, null, status(clanName, r, mayor, can));
                    }
                    return r >= CityBuildRanks.RECRUIT || mayor;
                }
                default: {
                    boolean can = mayor || STORE.canBuild(clanName, r);
                    if (can) {
                        allowed++;
                    } else {
                        refused++;
                        int min = STORE.minRank(clanName);
                        jis pso = pso(player);
                        String who = pso == null ? String.valueOf(player) : pso.kQ();
                        dfhost.HostBridge.hostLog("[cityrights] build REFUSED in " + city.pe() + " (" + clanName + "): " + who + " rank "
                                + CityBuildRanks.name(r) + " < " + CityBuildRanks.name(min));
                        if (pso != null) say(pso, "You cannot build in " + city.pe() + ": in " + clanName + " " + CityBuildRanks.describe(min)
                                + " may build or upgrade, your rank is " + CityBuildRanks.name(r) + ". Ask your clan leader.", "refused rank min=" + min + " rank=" + r);
                    }
                    return can;
                }
            }
        } catch (Throwable e) {
            dfhost.HostBridge.hostLog("[cityrights] check failed (" + e + "), using the game's rule");
            try {
                return city.aiv() != null && city.aiv().equals(clan) && ((rank != null && rank.canPerformCityOperation()) || city.koJ.contains(player));
            } catch (Throwable e2) {
                return false;
            }
        }
    }

    static String status(String clanName, int rank, boolean mayor, boolean can) {
        int min = STORE.minRank(clanName);
        return "status clan=" + (clanName == null ? 0 : 1) + " rank=" + rank + " min=" + min + " can=" + (can ? 1 : 0)
                + " leader=" + (rank >= CityBuildRanks.SUPREME_GENERAL ? 1 : 0) + " mayor=" + (mayor ? 1 : 0)
                + " default=" + (STORE.isSet(clanName) ? 0 : 1) + " name=" + (clanName == null ? "" : clanName);
    }

    static jis pso(SFGUID g) {
        if (g == null || jej.gcl == null) return null;
        kof o = jej.gcl.br(g);
        if (o instanceof jis) return (jis) o;
        if (o instanceof beo) return ((beo) o).Kw();
        return null;
    }

    // ------------------------------------------------------------------ chat (dfhost.CityRightsRelay, game thread)

    /**
     * On the gld (chat server ccs at (101,8,6)): the client's chat line "!citybuild ..." is sent on, in the client's name, as a
     * 2316 cmt to the player's object on his GameLogic (ffj.mu of the chat client record), where handle() answers it.
     */
    public static String forward(Object message) {
        if (!(message instanceof cmt)) return "cityrights: not a chat line: " + message;
        cmt c = (cmt) message;
        java.util.Map clients = DfRecall.chatClients();
        Object f = clients == null || c.cC() == null ? null : clients.get(bvd.i(bvd.cXO, c.cC().getNodeID()));
        if (!(f instanceof ffj) || ((ffj) f).mu == null) return "cityrights: no chat client record for " + c.cC();
        Object ccs = jej.gcl.br(bvd.cWb);
        exv md = ((esw) ccs).getMessageDelegator();
        cmt n = (cmt) md.a(2316, c.cC(), ((ffj) f).mu);
        n.dNi = c.dNi;
        n.dNj = c.dNj;
        n.dNk = c.dNk;
        n.dNl = c.dNl;
        n.dNm = c.dNm;
        n.dNn = c.dNn;
        md.w(n);
        return "cityrights: chat '" + c.dNk.trim() + "' from " + c.cC() + " -> 2316 to " + ((ffj) f).mu;
    }

    /** On the GameLogic: the forwarded chat line, addressed to the player object (or the PSO). */
    public static String handle(Object message) {
        if (!(message instanceof cmt)) return "cityrights: unexpected " + message;
        cmt c = (cmt) message;
        jis pso = pso(c.alC());
        if (pso == null) return "cityrights: chat line without a player target on this GameLogic: " + c.alC();
        chats++;
        String[] w = c.dNk.trim().split("\\s+");
        String verb = w.length > 1 ? w[1].toLowerCase() : "status";
        SFGUID clan = pso.nu();
        String clanName = clan == null || clan.equals(bvd.cVR) ? null : pso.oP();
        SFClanAccessLevelType rank = pso.aIp();
        int r = rank == null ? 0 : rank.ordinal();
        String who = pso.kQ();
        if (verb.equals("rank") || verb.equals("set") || verb.equals("min")) {
            int newRank = -1;
            String target = clanName;
            boolean gm = gmTool;   // never from the account's access level: the player command has no staff override
            StringBuilder rankWords = new StringBuilder();
            int i = 2;
            for (; i < w.length && !w[i].equalsIgnoreCase("clan"); i++) rankWords.append(rankWords.length() > 0 ? " " : "").append(w[i]);
            boolean named = i < w.length;
            if (named) {
                StringBuilder n = new StringBuilder();
                for (int j = i + 1; j < w.length; j++) n.append(n.length() > 0 ? " " : "").append(w[j]);
                target = n.toString().replaceAll("^\"|\"$", "");
            }
            newRank = CityBuildRanks.parse(rankWords.toString());
            if (newRank < 0) {
                say(pso, "Usage: /citybuild rank <Recruit|Private|Corporal|Sergeant|Lieutenant|Captain|Major|Colonel|General|Supreme General|1-10>"
                        + " - e.g. /citybuild rank Sergeant", "refused usage");
                return "cityrights: " + who + " usage '" + c.dNk.trim() + "'";
            }
            if (named && !gm) {
                say(pso, "You can only change your own clan's building rule (staff use /gmcitybuild for other clans).", "refused notgm");
                return "cityrights: " + who + " tried to set clan '" + target + "' without GM rights";
            }
            if (!named) {
                if (clanName == null) {
                    say(pso, "You are not in a clan.", "refused noclan");
                    return "cityrights: " + who + " not in a clan";
                }
                if (r < CityBuildRanks.SUPREME_GENERAL) {
                    say(pso, "Only the clan leader (Supreme General) can change who may build. In " + clanName + " "
                            + CityBuildRanks.describe(STORE.minRank(clanName)) + " may build; your rank is " + CityBuildRanks.name(r) + ".", "refused notleader");
                    return "cityrights: " + who + " (" + CityBuildRanks.name(r) + " of " + clanName + ") is not the leader";
                }
            }
            if (target == null || target.trim().length() == 0) {
                say(pso, "Name the clan: /citybuild rank <rank> clan <Clan Name>", "refused usage");
                return "cityrights: no clan";
            }
            int old;
            try {
                old = STORE.set(target, newRank, who + (named ? " (GM)" : ""));
            } catch (Exception e) {
                say(pso, "The building rule could not be saved (" + e.getMessage() + ").", "refused error");
                return "cityrights: save failed: " + e;
            }
            sets++;
            say(pso, "City building in " + target + ": " + CityBuildRanks.describe(newRank) + " may now build and upgrade (was: "
                    + CityBuildRanks.describe(old) + "). The leader can always build.", "set clan=" + target.replace(' ', '_') + " min=" + newRank + " old=" + old);
            if (!named || CityBuildRanks.key(target).equals(CityBuildRanks.key(clanName))) say(pso, null, status(clanName, r, false, STORE.canBuild(clanName, r)));
            return "cityrights: " + who + (named ? " (GM)" : " (leader)") + " set '" + target + "' min rank " + CityBuildRanks.name(old) + " -> "
                    + CityBuildRanks.name(newRank) + " in " + STORE.file();
        }
        // status / help
        if (clanName == null) {
            say(pso, "You are not in a clan, so there is no clan city to build in.", "status clan=0 rank=0 min=" + CityBuildRanks.DEFAULT_RANK
                    + " can=0 leader=0 mayor=0 default=1 name=");
            return "cityrights: status for " + who + " (no clan)";
        }
        boolean can = STORE.canBuild(clanName, r);
        say(pso, "City building in " + clanName + ": " + CityBuildRanks.describe(STORE.minRank(clanName))
                + (STORE.isSet(clanName) ? "" : " (default)") + " may build and upgrade; the leader always can. Your rank: "
                + CityBuildRanks.name(r) + " - " + (can ? "you can build." : "view only.")
                + (r >= CityBuildRanks.SUPREME_GENERAL ? " Change it with /citybuild rank <rank> or on the clan page City building." : ""),
                status(clanName, r, false, can));
        return "cityrights: status for " + who + " (" + clanName + ", " + CityBuildRanks.name(r) + ", can=" + can + ")";
    }

    /** text (may be null) as a readable line, then the machine line "[citybuild] <machine>" (may be null). */
    static void say(jis pso, String text, String machine) {
        try {
            if (text != null) pso.g(SFChatConstants$ChatNotificationType.NOTIFICATION_GENERIC, new hbe[]{new lns(text)});
            if (machine != null) pso.g(SFChatConstants$ChatNotificationType.NOTIFICATION_GENERIC, new hbe[]{new lns("[citybuild] " + machine)});
        } catch (Throwable e) {
            dkh.c(5, "DfCityRights", "say: " + e);
        }
    }

    public static String report() {
        return "cityrights: checks=" + checks + " build allowed=" + allowed + " refused=" + refused + " lists=" + lists + " chat=" + chats + " set=" + sets;
    }
}
