package dfhost.webgate;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

/**
 * Renders the WebGate clan / journal XML (RootNode ...) as HTML for the game's embedded browser (the 2009 WebKit of the
 * SFBrowser helper). The page layout of the original web application (XSL + the obfuscated gamebrowserobjects templates)
 * is not available, so every page is built here in the Darkfall Infinite look:
 * a header bar (brand mark + wordmark + window name), a two-level navigation (groups as pills, the group's pages as tabs),
 * the page title, the handler's result message as a coloured banner, the request-specific action forms (parameter names
 * from the handlers: job, efb, cny, lat, azp, dg, dil, egw, ejx, hdn, mbk, iiq, bjo; journal ack, gid, mbu) and a card
 * rendering of the remaining XML (repeated elements become zebra tables, using the column titles of the page's own
 * gamebrowserobjects template when the reply carries it; quests become quest cards). ?raw=true appends the XML.
 *
 * Every link and form carries CharacterKey (the session key from the client's URL; uc.a() finds the internal session
 * by it), RequestOwner (QETUO clans, WRYIP journal) and the ClanID the page was about, when it had one.
 *
 * Re-theming: all colours / sizes are in {@link #CSS} (served as /style.css by ClanWebHost, inlined into saved samples);
 * the navigation groups are {@link #JOURNAL_GROUPS}, {@link #CLAN_HOME}, {@link #CLAN_GROUPS}; empty-state texts {@link #EMPTY}.
 */
public final class ClanHtml {

    private ClanHtml() {
    }

    /** SFWebGateClanRequest ordinals (spenefett.gamelogic.framework.webgate.clan.SFWebGateClanRequest). */
    static final String[] REQ = {"Root", "StartPageHarvester", "BannerHarvester", "MenuHarvester", "PoliticalMapStartPage", "PoliticalMapHarvester",
        "PoliticalMapCitiesHarvester", "PoliticalMapCitiesRelationsHarvester", "Administrators", "BankPolicyHarvester", "ClanVaultHarvester",
        "ClanManagementHarvester", "BannedPlayersHarvester", "Members", "MemberManagementAction", "RanksHarvester", "RankManagementAction",
        "RecruitsHarvester", "ApplicationsToClanManagementAction", "MottoHarvester", "UpdateMottoAction", "PoliticsHarvester",
        "GetClansForPoliticsHarvester", "ClanPoliticsActionHandler", "ConfigurationHarvester", "ConfigurationManagementAction", "CitiesHarvester",
        "CityPopulationHarvester", "CityBindStoneManagementAction", "Information", "CharterHarvester", "UpdateCharterAction", "DiplomacyHarvester",
        "KillOnSightHarvester", "GetAllPlayersInGame", "KillOnSightManagementAction", "GuardPolicyHarvester", "OverviewHarvester", "HoldingsHarvester",
        "HoldingsCityPopulationHarvester", "HoldingsCityBuildingsHarvester", "HoldingsMembersForMayorHarvester", "HoldingsCityMayorManagementAction",
        "FortressesHarvester", "FortresHistoryHarvester", "ControlPoints", "RostersHarvester", "RostersRosterHarvester", "RostersRosterFightingHarvester",
        "RostersRosterSupportHarvester", "RostersRosterGankingHarvester", "RostersRosterFightingMemberStatsHarvester",
        "RostersRosterGankingMemberStatsHarvester", "RostersRosterSupportMemberStatsHarvester", "NewsReelHarvester", "RecruitmentHarvester",
        "ApplyToClanAction", "Personal", "BrowseClansHarvester", "CreateClanStartHarvester", "CreateClanAction", "OptionsHarvester", "LeaveAction",
        "Boards", "PrivateBoard", "PublicBoard", "OfficerBoard", "Statistics", "ClanEmpireHarvester", "ClanEmpireChallengesHarvester",
        "ClanEmpireChallengesDetailsHarvester", "ClanEmpireChallengesDetailsDefenceHarvester", "ClanEmpireChallengesDetailsCitiesHarvester",
        "ClanEmpireChallengesCitiesHarvester", "ClanEmpireStructuresHarvester", "ClanEmpireStructuresDetailsHarvester", "ClanVaultStatisticsHarvester",
        "ClanVaultStatisticsOverviewHarvester", "ClanVaultStatisticsResourceOverviewHarvester", "ClanVaultStatisticsPlayerResourceOverviewHarvester",
        "ClanVaultItemsHarvester"};

    /** SFWebGateJournalRequest ordinals (spenefett.gamelogic.framework.webgate.journal). RequestOwner WRYIP = the Journal window. */
    static final String[] JREQ = {"Root", "StartPageHarvester", "MenuHarvester", "QuestsParent", "ActiveQuestDetailedTextHarvester", "CancelActiveQuestAction",
        "QuestsDiaryHarvester", "QuestsDiaryDetailsHarvester", "AchievementActionHandler", "AchievementsHarvester", "HouseParent", "HouseHarvester",
        "HouseManagementAction", "MeditationParent", "MeditationHarvester", "MeditationActionHandler", "NotesParent", "NotesHarvester", "NotesManagementAction",
        "FightsParent", "PlayersKillsDeathsHarvester", "PlayersKillsDeathsOverviewHarvester", "GanksHarvester", "RevivesHarvester", "PveParentHarvester",
        "PveDetailsHarvester", "PveDetailsRatioHarvester", "PveOverviewHarvester", "FriendsParent", "FriendsRegisteredHarvester", "FriendsRequestParent",
        "FriendsRequestsHarvester", "FriendsMyRequestsHarvester", "IgnoredPlayersHarvester", "FriendsRequestsActionManager", "FriendsRegisteredActionManager",
        "PlayerStatisticsParent", "DestructionHarvester", "DestructionDetaisHarvester", "CreationHarvester", "CreationOverviewHarvester", "CreationDetailsHarvester",
        "EnchantedHarvester", "TradeRoutesHarvester", "GlobalStatisticsParent", "HighScorePlayerCategoriesHarvester", "HighscoreCommon", "HighScoreMonsterHarvester",
        "HighScoreShipsHarvester", "HighScoreWarhulksHarvester", "HighScoreCannonsHarvester", "HighScoreCityElementsHarvester", "HighScoreCraftingHarvester",
        "HighScoreEnchantedHarvester", "HighScoreFactionCategoriesHarvester", "HighscoreFactionCommon", "HighScoreFactionHumanHarvester",
        "HighScoreFactionOrkHarvester", "HighScoreFactionAlfarHarvester", "HighscoreControlPoints", "GetAllPlayersInGame"};

    static final String CLAN = "QETUO", JOURNAL = "WRYIP";

    // ------------------------------------------------------------------ navigation model

    /** One navigation entry: label, request type, extra parameters (name, value, ...). */
    static final class Nav {
        final String label;
        final int req;
        final String[] kv;

        Nav(String label, int req, String... kv) {
            this.label = label;
            this.req = req;
            this.kv = kv;
        }
    }

    /** A navigation group: its pages, plus the other request types (sub pages, actions) that belong to it. */
    static final class Group {
        final String name;
        final Nav[] items;
        final int[] also;

        Group(String name, Nav[] items, int... also) {
            this.name = name;
            this.items = items;
            this.also = also;
        }

        boolean has(int req) {
            for (Nav n : items) {
                if (n.req == req) {
                    return true;
                }
            }
            for (int a : also) {
                if (a == req) {
                    return true;
                }
            }
            return false;
        }
    }

    static Nav n(String label, int req, String... kv) {
        return new Nav(label, req, kv);
    }

    /**
     * Journal navigation. The parent requests QuestsParent (3), FightsParent (19) and PlayerStatisticsParent (36) have no
     * harvester in the game's own factory (fvh.b), so they are not linked: "Active quests" / "Quest diary" are the quest
     * diary (6) with QuestFilter 0 (Active) / 1 (Solved), Filters$QuestFilters.
     */
    static final Group[] JOURNAL_GROUPS = {
        new Group("Home", new Nav[]{n("Start", 1), n("Menu", 2)}),
        new Group("Quests", new Nav[]{n("Active quests", 6, "QuestFilter", "0"), n("Quest diary", 6, "QuestFilter", "1"), n("Achievements", 9)}, 3, 4, 5, 7, 8),
        new Group("Character", new Nav[]{n("House", 11), n("Meditation", 14), n("Notes", 17)}, 10, 12, 13, 15, 16, 18),
        new Group("Combat", new Nav[]{n("Kills/deaths", 20), n("Ganks", 22), n("Revives", 23), n("PvE", 24), n("Destruction", 37)}, 19, 21, 25, 26, 27, 38),
        new Group("Social", new Nav[]{n("Friends", 29), n("Friend requests", 31), n("My requests", 32), n("Ignored", 33), n("Players in game", 60)}, 28, 30, 34, 35),
        new Group("World", new Nav[]{n("Creation", 39), n("Enchanted", 42), n("Trade routes", 43), n("Control points", 59)}, 40, 41),
        new Group("Rankings", new Nav[]{n("Highscores", 45), n("Faction highscores", 54)}, 36, 44, 46, 47, 48, 49, 50, 51, 52, 53, 55, 56, 57, 58)};

    /** Clan pages that need no clan. */
    static final Group CLAN_HOME = new Group("Home", new Nav[]{n("Start", 1), n("Browse clans", 58), n("Create clan", 59), n("Political map", 4)},
        2, 3, 5, 6, 7, 56, 60);
    /** Clan pages shown when the page knows a ClanID. */
    static final Group[] CLAN_GROUPS = {
        new Group("Clan", new Nav[]{n("Overview", 37), n("Members", 13), n("Ranks", 15), n("Recruits", 17), n("Rosters", 46), n("News", 54)},
            14, 16, 18, 29, 47, 48, 49, 50, 51, 52, 53),
        new Group("Profile", new Nav[]{n("Charter", 30), n("Motto", 19), n("Recruitment", 55), n("Configuration", 24), n("Options", 61)}, 20, 25, 31, 62),
        new Group("Politics", new Nav[]{n("Politics", 21), n("Diplomacy", 32), n("Kill on sight", 33), n("Banned", 12)}, 22, 23, 34, 35),
        new Group("Territory", new Nav[]{n("Holdings", 38), n("Cities", 26), n("City building", CityBuildPage.REQ), n("Guard policy", 36)}, 27, 28, 39, 40, 41, 42, 43, 44, 45, 68, 69, 70, 71, 72, 73, 74),
        new Group("Treasury", new Nav[]{n("Vault", 10), n("Vault items", 80), n("Vault stats", 76), n("Bank policy", 9)}, 77, 78, 79)};

    /** Friendly empty states: request type -> {title, hint}. */
    static final Map<String, String[]> EMPTY = new HashMap<String, String[]>();

    static void empty(String owner, int req, String title, String hint) {
        EMPTY.put(owner + req, new String[]{title, hint});
    }

    static {
        empty(JOURNAL, 6, "No quests here yet", "Talk to a quest giver in any city or village - accepted quests show up here, grouped by faction.");
        empty(JOURNAL, 7, "No quests for this faction", "Quests you take from this faction's quest givers are listed here.");
        empty(JOURNAL, 9, "No achievements yet", "Achievements unlock as you fight, craft and explore Agon.");
        empty(JOURNAL, 11, "You do not own a house", "Buy a house plot in a city to see its rooms and access list here.");
        empty(JOURNAL, 14, "Nothing to meditate on", "Meditation trains skills while you are offline. Pick a skill once it is available.");
        empty(JOURNAL, 17, "No notes yet", "Write your first note above - routes, prices, who owes you gold.");
        empty(JOURNAL, 20, "No kills or deaths recorded", "Your fights against other players are listed here.");
        empty(JOURNAL, 22, "No ganks recorded", "Fights where you were outnumbered (or outnumbered someone) show up here.");
        empty(JOURNAL, 23, "No revives recorded", "Players you revive, and those who revive you, are listed here.");
        empty(JOURNAL, 24, "No PvE records yet", "Monsters you defeat are counted here.");
        empty(JOURNAL, 29, "No friends yet", "Send a friend request to someone you trust.");
        empty(JOURNAL, 31, "No friend requests", "Requests other players send you appear here.");
        empty(JOURNAL, 32, "No open requests", "Friend requests you sent are listed until they are answered.");
        empty(JOURNAL, 33, "Nobody ignored", "Players you ignore are listed here.");
        empty(JOURNAL, 37, "Nothing destroyed yet", "Ships, siege engines and buildings you destroy are counted here.");
        empty(JOURNAL, 39, "Nothing crafted yet", "Items you craft are counted here.");
        empty(JOURNAL, 42, "Nothing enchanted yet", "Items you enchant are listed here.");
        empty(JOURNAL, 43, "No trade routes yet", "Trade runs between cities are listed here.");
        empty(JOURNAL, 45, "No highscores yet", "Rankings fill in as players fight and craft.");
        empty(JOURNAL, 54, "No faction highscores yet", "Faction rankings fill in as players fight and craft.");
        empty(JOURNAL, 59, "No control points held", "Captured control points are listed here.");
        empty(JOURNAL, 60, "Nobody else is online", "Players who are in the game right now are listed here.");
        empty(CLAN, 13, "No members", "Members appear here once they join.");
        empty(CLAN, 17, "No applications", "Players who apply to your clan are listed here.");
        empty(CLAN, 33, "Kill-on-sight list is empty", "Add players your clan should attack on sight.");
        empty(CLAN, 12, "Nobody is banned", "Players banned from the clan are listed here.");
        empty(CLAN, 38, "No holdings yet", "Cities and hamlets your clan controls are listed here.");
        empty(CLAN, 26, "No cities yet", "Cities your clan controls are listed here.");
        empty(CLAN, 54, "No news", "Clan events are listed here.");
        empty(CLAN, 58, "No clans yet", "Be the first: create a clan.");
    }

    static boolean isJournal(Map<String, String> ctx) {
        return JOURNAL.equals(ctx.get("RequestOwner"));
    }

    static String owner(Map<String, String> ctx) {
        String o = ctx.get("RequestOwner");
        return o == null || o.length() == 0 ? CLAN : o;
    }

    static final String[] POLITICS = {"Enemy", "Wary", "Neutral", "Friend", "Allied"};
    static final String[] BANK = {"Access to all", "Access to all but enemies", "Access to allies", "Access only to clan"};
    static final String[] RANKS = {"NoMember", "Recruit", "Private", "Corporal", "Sergeant", "Lieutenant", "Captain", "Major", "Colonel", "General",
        "SupremeGeneral"};
    static final String[] RACES = {"Unknown", "Human", "Dwarf", "Mirdain", "Alfar", "Mahirim", "Ork"};

    static String reqName(int n) {
        return n >= 0 && n < REQ.length ? REQ[n] : "Request" + n;
    }

    static String reqName(Map<String, String> ctx, int n) {
        if (isJournal(ctx)) {
            return n >= 0 && n < JREQ.length ? JREQ[n] : "Request" + n;
        }
        return reqName(n);
    }

    public static String describe(Map<String, String> p) {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> e : p.entrySet()) {
            if (e.getKey().equals("CharacterKey")) {
                continue;
            }
            sb.append(sb.length() == 0 ? "" : " ").append(e.getKey()).append('=').append(e.getValue().length() > 40 ? e.getValue().substring(0, 40) + ".." : e.getValue());
        }
        return sb.toString();
    }

    // ------------------------------------------------------------------ page rendering state

    /** What one render pass knows: request, links context, template column specs, elements already shown. */
    static final class R {
        final Map<String, String> ctx;
        final String clanId;
        final int wr;
        final boolean journal;
        final Set<Element> used = new HashSet<Element>();
        /** row element name ("Player") -> columns {label, field, align} from the page's template grid. */
        final Map<String, List<String[]>> specs = new HashMap<String, List<String[]>>();
        String prefixMsg;
        int shown;

        R(Map<String, String> ctx, String clanId, int wr) {
            this.ctx = ctx;
            this.clanId = clanId;
            this.wr = wr;
            this.journal = isJournal(ctx);
        }
    }

    // ------------------------------------------------------------------ pages

    public static String noKeyPage() {
        StringBuilder b = new StringBuilder();
        b.append(head("Darkfall Infinite", null)).append(header("WEB GATE"));
        b.append("<div id='main'><div class='hero'><img src='/static/wordmark_512.png' width='256' height='64' alt='Darkfall Infinite'/></div>");
        b.append(card("Clans and journal", "<p>This page needs the session key the game client adds to the address "
                + "(<code>?CharacterKey=...&amp;RequestOwner=QETUO</code> for the Clans window, <code>WRYIP</code> for the Journal).</p>"
                + "<p>Open it from the <b>Clans</b> or <b>Journal</b> button of the in-game menu bar.</p>"
                + "<p class='hint'>Sent here from the client? The key was lost: log out and in again (the key is made at login) and re-open the window.</p>", null));
        b.append("</div>").append(foot());
        return b.toString();
    }

    /**
     * [help window 2026-11-01] The in-game Help window (client bcs: HELP button) used to open the dead darkfallonline.com help page.
     * It now opens this page of the server's own web host (BrowserUrlBase + "help/index.html"): no session key needed, static text.
     */
    public static String helpPage() {
        StringBuilder b = new StringBuilder();
        b.append(head("Darkfall Infinite - Help", null)).append(header("HELP"));
        b.append("<div id='main'>").append(pageHead("Help", "Playing Darkfall Infinite"));
        b.append(card("Asking for help", "<p>Type <code>/gm_help your question</code> in the chat to send a help request to the staff who are online. "
                + "To report a player or a bug, type <code>/gm_report what happened</code>. The game answers with a short confirmation. "
                + "Staff who are online see these lines in their chat.</p>"
                + "<p>For the server's own website, Discord and rules, open this server's entry in the launcher's server list.</p>", null));
        b.append(card("Chat channels", "<p>Chat lines starting with <code>/</code> are commands. A line without one goes to the area channel (everyone near you).</p>"
                + "<ul><li><code>/say text</code> - area</li><li><code>/clan text</code> - your clan, <code>/officers text</code> - clan officers</li>"
                + "<li><code>/party text</code> - your party</li><li><code>/race text</code> - your race, <code>/alliance text</code> - allied races, "
                + "<code>/calliance text</code> - allied clans</li><li><code>/trade text</code> - trade</li>"
                + "<li><code>/tell First Last text</code> - a private message to one player (also <code>/msg</code>)</li>"
                + "<li><code>/ignore Name reason</code>, <code>/unignore Name</code>, <code>/ignorelist</code> - block players' chat</li>"
                + "<li><code>/roll</code>, <code>/roll_clan</code>, <code>/roll_party</code> - a dice roll shown to everyone near you / your clan / your party</li></ul>", null));
        b.append(card("Server commands", "<ul><li><code>/unstuck</code> - gets you out of a stuck spot or a fall through the world (not within 20 s of a fight)</li>"
                + "<li><code>/ext</code> - the skill extensions window (also key <b>K</b> or Options &gt; Skill Extensions)</li>"
                + "<li><code>/ah</code> - the Auction House</li><li><code>/citybuild</code> - your clan's city building rule (clan leaders)</li>"
                + "<li><code>/partykick Name</code>, <code>/partyleader Name</code> - party leader tools</li>"
                + "<li><code>/resetui</code> - put the windows back to their default places</li></ul>", null));
        b.append(card("Windows", "<p>The menu bar opens the game's windows: <b>Clans</b> and <b>Journal</b> are web pages served by this server "
                + "(they need you to be in the game), <b>Help</b> is this page.</p>", null));
        b.append("</div>").append(foot());
        return b.toString();
    }

    public static String errorPage(String msg, Map<String, String> p) {
        boolean j = isJournal(p);
        StringBuilder b = new StringBuilder();
        b.append(head((j ? "Journal" : "Clans") + " - error", null)).append(header(j ? "JOURNAL" : "CLANS"));
        b.append(nav(p, p.get("ClanID"), -1));
        b.append("<div id='main'>").append(pageHead(j ? "Journal" : "Clans", "Something went wrong"));
        b.append(banner("err", msg));
        b.append("<p>").append(a(p, 1, null, "Back to the start page", "btn", new String[0])).append("</p></div>").append(foot());
        return b.toString();
    }

    public static String render(String xml, Map<String, String> p, boolean raw) {
        Document d = ClanWebHost.parse(xml);
        int wr = intOf(p.get("WebGateRequest"), 1);
        boolean journal = isJournal(p);
        String title = (journal ? "Journal - " : "Clans - ") + reqName(p, wr);
        if (d == null) {
            return head(title, null) + header(journal ? "JOURNAL" : "CLANS") + nav(p, p.get("ClanID"), wr) + "<div id='main'>"
                    + banner("err", "The clan server answered with something that is not XML.") + "<pre class='raw'>" + h(xml) + "</pre></div>" + foot();
        }
        Element root = d.getDocumentElement();
        String clanId = textOfChild(root, "ClanID");
        if (clanId == null) {
            clanId = p.get("ClanID");
        }
        Map<String, String> ctx = new LinkedHashMap<String, String>(p);
        if (clanId != null) {
            ctx.put("ClanID", clanId);
        }
        R r = new R(ctx, clanId, wr);
        Element data = objectData(root);
        readTemplates(root, r);

        StringBuilder b = new StringBuilder(16384);
        b.append(head(title, null)).append(header(journal ? "JOURNAL" : "CLANS")).append(nav(ctx, clanId, wr));
        b.append("<div id='main'>");
        String objName = objectName(root);
        b.append(pageHead(crumb(ctx, wr), pageTitle(ctx, wr, objName)));

        // result message (wz.a(requestId, reload, message))
        Element result = child(child(root, "ResultNode"), "Result");
        if (result != null) {
            String msg = textOfChild(result, "Message");
            if (msg != null && msg.trim().length() > 0) {
                b.append(banner(tone(msg), msg));
            }
            if (textOfChild(root, "ReloadPage") != null) {
                b.append("<p>").append(a(ctx, 1, clanId, "Continue to the start page", "btn", new String[0])).append("</p>");
            }
            r.shown++;
        }
        // fin routed the request to the external manager (hfn): the CharacterKey is not a session key the WebGate knows
        Element od = child(root, "ObjectData");
        boolean logout = od != null && "true".equals(textOfChild(od, "Logout")) && "EXTBRM".equals(textOfChild(root, "RequestOwner"));
        if (logout) {
            b.append(banner("warn", "The game does not know this session (yet). The key is registered when you log in; if the web gate was restarted"
                    + " after your login, or this is an old window, close the window and open it again from the menu bar - or log out and in."));
            r.shown++;
        }
        // start pages: dashboards
        if (!logout && wr == 1 && journal) {
            b.append(journalDashboard(ctx));
            r.shown++;
        }
        if (!journal && textOfChild(root, "GetOverview") != null) {
            b.append(clanDashboard(ctx, clanId));
            r.shown++;
        }
        // menu (bfp / dvr): Menu/MenuItem(MenuItemID, MenuItemName)
        List<Element> items = new ArrayList<Element>();
        for (Element m : children(root, "Menu")) {
            items.addAll(children(m, "MenuItem"));
        }
        if (data != null) {
            items.addAll(children(data, "MenuItem"));
            for (Element m : children(data, "Menu")) {
                items.addAll(children(m, "MenuItem"));
            }
        }
        if (!items.isEmpty()) {
            StringBuilder m = new StringBuilder("<div class='chips'>");
            for (Element it : items) {
                r.used.add(it);
                String id = textOfChild(it, "MenuItemID"), name = textOfChild(it, "MenuItemName");
                if (id != null && name != null) {
                    m.append(a(ctx, intOf(id, 1), clanId, name, "chip", new String[0])).append(' ');
                }
            }
            b.append(card("Menu", m.append("</div>").toString(), null));
            r.shown++;
        }

        // filters (QuestsDiaryLiveFilter/QuestFilter, StatsGridLiveFilters/StatsGridLiveFilter: Index, Name, Selected)
        if (data != null) {
            b.append(filters(r, data));
        }

        // request specific forms
        if (journal) {
            journalForms(b, r, root, data);
        } else {
            int before = b.length();
            forms(b, r, root, data);
            if (b.length() > before) {
                r.shown++;
            }
        }

        // generic content (root level, then the page's ObjectData)
        StringBuilder g = new StringBuilder();
        List<Element> tops = new ArrayList<Element>();
        for (Element e : children(root, null)) {
            if (!skip(e) && !e.getNodeName().equals("ObjectData")) {
                tops.add(e);
            }
        }
        if (data != null && !logout) {
            for (Element e : children(data, null)) {
                if (!skip(e)) {
                    tops.add(e);
                }
            }
        }
        sections(g, r, tops);
        b.append(g);

        // follow-up harvester the original page loaded by script (PostData/PostLoad)
        String post = data == null ? null : textOfChild(child(data, "PostData"), "PostLoad");
        if (post != null && intOf(post, wr) != wr && !(journal && wr == 6)) {
            b.append("<p>").append(a(ctx, intOf(post, wr), clanId, "Show details", "btn btn2", keep(ctx))).append("</p>");
        }
        if (r.shown == 0 && !logout) {
            b.append(emptyState(r));
        }
        if (raw) {
            b.append(card("Raw XML", "<pre class='raw'>" + h(xml) + "</pre>", null));
        }
        b.append("</div>");
        b.append("<div id='ft'>").append(a(ctx, wr, clanId, "Reload", null, keep(ctx))).append(" &middot; ")
                .append("<a class='dev' href='").append(href(ctx, wr, clanId, true, keep(ctx))).append("'>Show XML</a>")
                .append("<span class='fr'>").append(h(reqName(ctx, wr))).append("</span></div>");
        return b.append(foot()).toString();
    }

    /** Parameters of the current request that its links keep (filters). */
    static String[] keep(Map<String, String> ctx) {
        List<String> kv = new ArrayList<String>();
        for (String k : new String[]{"QuestFilter", "FightFilter", "GankReviveFilter", "TimeFilter", "OwnerFilter", "RefID", "ComplexName"}) {
            if (ctx.get(k) != null) {
                kv.add(k);
                kv.add(ctx.get(k));
            }
        }
        return kv.toArray(new String[kv.size()]);
    }

    static boolean skip(Element e) {
        String n = e.getNodeName();
        return SKIP.contains(n) || isTemplate(n) || n.startsWith("Trigger") || n.startsWith("Grid") || n.endsWith("LiveFilter") || n.endsWith("LiveFilters");
    }

    static final Set<String> SKIP = new HashSet<String>(java.util.Arrays.asList("RequestID", "XSLName", "WebGateRequest", "RequestOwner", "RequestURI",
            "SessionKey", "ResultNode", "Data", "Menu", "MenuItem", "GetBanner", "GetMenu", "GetOverview", "PostData", "ClanID", "ReloadPage",
            "MemberActions", "VersionInformation", "ObjectName", "PluginCase", "Logout", "GameBrowserObject", "QuestFilter", "FightFilter",
            "GankReviveFilter", "TimeFilter", "OwnerFilter", "MeditationFilter"));

    /** Obfuscated template element names of the gamebrowserobjects files: "df" + digits. */
    static boolean isTemplate(String n) {
        if (n.length() < 4 || !n.startsWith("df")) {
            return false;
        }
        for (int i = 2; i < n.length(); i++) {
            if (!Character.isDigit(n.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    /** RootNode/ObjectData, or the ObjectData inside the page template (wz.oT() finds it anywhere). */
    static Element objectData(Element root) {
        Element od = child(root, "ObjectData");
        if (od != null && !(child(od, null) == null && "true".equals(textOfChild(od, "Logout")))) {
            return od;
        }
        for (Element e : children(root, null)) {
            if (isTemplate(e.getNodeName())) {
                Element f = findElement(e, "ObjectData");
                if (f != null) {
                    return f;
                }
            }
        }
        return od;
    }

    static Element findElement(Element e, String name) {
        for (Element c : children(e, null)) {
            if (c.getNodeName().equals(name)) {
                return c;
            }
            Element f = findElement(c, name);
            if (f != null) {
                return f;
            }
        }
        return null;
    }

    static String objectName(Element root) {
        Element on = child(root, "ObjectName");
        if (on == null) {
            return null;
        }
        Element s = child(on, "SFString");
        String v = s != null && s.hasAttribute("Value") ? s.getAttribute("Value") : on.getTextContent();
        return v == null || v.trim().length() == 0 ? null : v.trim();
    }

    /**
     * Reads the grid definitions of the page's template: config df1053203872 / df948661592[df3781504=key] (xml_Row "Players Player",
     * prefixmsg "revives"), columns df594802987 / df989823560 (display = header, df152191768/df96558173 displayContent = field).
     */
    static void readTemplates(Element root, R r) {
        for (Element e : children(root, null)) {
            if (isTemplate(e.getNodeName())) {
                scanGrids(e, r);
            }
        }
    }

    private static void scanGrids(Element e, R r) {
        Element cfg = child(e, "df1053203872");
        Element cols = child(e, "df594802987");
        if (cfg != null && cols != null) {
            String row = cfgValue(cfg, "xml_Row");
            if (r.prefixMsg == null) {
                r.prefixMsg = cfgValue(cfg, "prefixmsg");
            }
            if (row != null) {
                String[] parts = row.trim().split("\\s+");
                String rowName = parts[parts.length - 1];
                List<String[]> spec = new ArrayList<String[]>();
                for (Element c : children(cols, "df989823560")) {
                    String label = cfgValue(child(c, "df1053203872"), "display");
                    String field = null;
                    for (Element dc : children(child(c, "df152191768"), "df96558173")) {
                        if ("displayContent".equals(dc.getAttribute("df3781504"))) {
                            field = dc.getTextContent().trim();
                        }
                    }
                    if (label != null && field != null) {
                        spec.add(new String[]{label, field, cfgValue(child(c, "df1053203872"), "align")});
                    }
                }
                if (!spec.isEmpty() && !r.specs.containsKey(rowName)) {
                    r.specs.put(rowName, spec);
                }
            }
        }
        for (Element c : children(e, null)) {
            if (isTemplate(c.getNodeName())) {
                scanGrids(c, r);
            }
        }
    }

    static String cfgValue(Element cfg, String key) {
        for (Element v : children(cfg, "df948661592")) {
            if (key.equals(v.getAttribute("df3781504"))) {
                return v.getTextContent().trim();
            }
        }
        return null;
    }

    // ------------------------------------------------------------------ dashboards

    static String journalDashboard(Map<String, String> ctx) {
        StringBuilder b = new StringBuilder();
        b.append("<div class='welcome'><div class='wt'>Your journal</div><div class='ws'>Quests, fights, friends and rankings - everything Agon remembers about you.</div></div>");
        b.append("<div class='tiles cf'>");
        for (int i = 1; i < JOURNAL_GROUPS.length; i++) {
            Group g = JOURNAL_GROUPS[i];
            StringBuilder c = new StringBuilder();
            for (Nav nv : g.items) {
                c.append(a(ctx, nv.req, null, nv.label, "chip", nv.kv)).append(' ');
            }
            b.append(i % 2 == 1 ? "<div class='tile tl'>" : "<div class='tile'>").append(card(g.name.equals("World") ? "World & economy" : g.name, c.toString(), null)).append("</div>");
        }
        return b.append("</div>").toString();
    }

    static String clanDashboard(Map<String, String> ctx, String clanId) {
        StringBuilder b = new StringBuilder();
        if (clanId == null) {
            b.append("<div class='welcome'><div class='wt'>You are not in a clan</div><div class='ws'>Clans hold cities, run wars and share a vault."
                    + " Join one, or found your own for 2,000 gold.</div><div class='wa'>")
                    .append(a(ctx, 58, null, "Browse clans", "btn", new String[0])).append(' ')
                    .append(a(ctx, 59, null, "Create a clan", "btn btn2", new String[0])).append("</div></div>");
            return b.toString();
        }
        b.append("<div class='tiles cf'>");
        int i = 0;
        for (Group g : CLAN_GROUPS) {
            StringBuilder c = new StringBuilder();
            for (Nav nv : g.items) {
                c.append(a(ctx, nv.req, clanId, nv.label, "chip", nv.kv)).append(' ');
            }
            b.append(i++ % 2 == 0 ? "<div class='tile tl'>" : "<div class='tile'>").append(card(g.name, c.toString(), null)).append("</div>");
        }
        return b.append("</div>").toString();
    }

    // ------------------------------------------------------------------ filters

    static String filters(R r, Element data) {
        List<Element> fl = new ArrayList<Element>();
        collectFilters(data, fl, 0);
        if (fl.isEmpty()) {
            return "";
        }
        String param = filterParam(r, data, fl.get(0));
        if (param == null) {
            return "";
        }
        String cur = r.ctx.get(param);
        if (cur == null) {
            cur = textOfChild(data, param);
        }
        StringBuilder b = new StringBuilder("<div class='filters'>");
        for (Element f : fl) {
            String idx = textOfChild(f, "Index"), name = textOfChild(f, "Name");
            if (idx == null || name == null) {
                continue;
            }
            boolean on = cur != null ? cur.equals(idx) : "true".equals(textOfChild(f, "Selected"));
            Map<String, String> c2 = new LinkedHashMap<String, String>(r.ctx);
            c2.remove(param);
            b.append(a(c2, r.wr, r.clanId, pretty(name), on ? "pill on" : "pill", withKv(keep(c2), param, idx))).append(' ');
        }
        return b.append("</div>").toString();
    }

    private static void collectFilters(Element e, List<Element> out, int depth) {
        for (Element c : children(e, null)) {
            String n = c.getNodeName();
            if ((n.endsWith("LiveFilter") || n.equals("QuestFilter") || n.equals("MeditationFilter")) && child(c, "Index") != null && child(c, "Name") != null) {
                out.add(c);
            } else if (depth < 2 && (n.endsWith("LiveFilters") || n.endsWith("LiveFilter") || n.endsWith("Filters"))) {
                collectFilters(c, out, depth + 1);
            }
        }
    }

    static String filterParam(R r, Element data, Element sample) {
        String n = sample.getNodeName();
        if (n.equals("QuestFilter") || n.equals("MeditationFilter")) {
            return n;
        }
        if (r.journal) {
            if (r.wr == 20 || r.wr == 21 || r.wr == 25) {
                return "FightFilter";
            }
            if (r.wr == 22 || r.wr == 23) {
                return "GankReviveFilter";
            }
        }
        for (String p : new String[]{"FightFilter", "GankReviveFilter", "TimeFilter", "OwnerFilter"}) {
            if (child(data, p) != null) {
                return p;
            }
        }
        return null;
    }

    static String[] withKv(String[] kv, String k, String v) {
        String[] o = new String[kv.length + 2];
        System.arraycopy(kv, 0, o, 0, kv.length);
        o[kv.length] = k;
        o[kv.length + 1] = v;
        return o;
    }

    // ------------------------------------------------------------------ request specific forms (clans)

    private static void forms(StringBuilder b, R r, Element root, Element data) {
        Map<String, String> ctx = r.ctx;
        String clanId = r.clanId;
        switch (r.wr) {
            case 59:   // CreateClanStartHarvester (loe) -> CreateClanAction (job): ClanName
            case 60:
                if (r.wr == 59 || clanId == null) {
                    b.append(card("Found a clan", formOpen(ctx, 60, null) + field("Clan name", "<input class='in w100' name='ClanName' size='30' maxlength='30'/>")
                            + "<input class='btn' type='submit' value='Create clan'/><div class='hint'>3-30 letters, up to 3 spaces. Costs 2,000 gold from your backpack; one clan per day.</div></form>", null));
                    r.shown++;
                }
                break;
            case 13: {  // Members (lrt): Players/Player + MemberActions -> MemberManagementAction (efb)
                List<Element> players = children(child(root, "Players"), "Player");
                if (players.isEmpty()) {
                    players = allPlayers(root, data);
                }
                if (!players.isEmpty()) {
                    markUsed(r, players);
                    StringBuilder t = new StringBuilder(tableOpen(new String[]{"Member", "Rank", "Race", "Alignment", "State", ""}, new boolean[6]));
                    int i = 0;
                    for (Element pl : players) {
                        t.append(tr(i++, players.size())).append("<td><b>").append(h(textOfChild(pl, "FullName"))).append("</b><div class='sub'>").append(h(textOfChild(pl, "Gender")))
                                .append("</div></td><td>").append(tag(textOfChild(pl, "RankName"))).append("</td><td>").append(h(textOfChild(pl, "Race")))
                                .append("</td><td>").append(h(textOfChild(pl, "Alignment"))).append("</td><td class='nw'>").append(state(textOfChild(pl, "State"))).append("</td><td class='act'>");
                        for (Element act : children(child(pl, "MemberActions"), "MemberAction")) {
                            String an = textOfChild(act, "MemberActionName");
                            t.append(formOpen(ctx, 14, clanId)).append(hidden("OperationType", textOfChild(act, "MemberActionIndex")))
                                    .append(hidden("TargetsCharacterIDS", textOfChild(pl, "CharacterID"))).append(hidden("TargetsCharacterNameS", textOfChild(pl, "FullName")))
                                    .append("<input class='").append(btnClass(an)).append(" btn-s' type='submit' value='").append(h(an)).append("'/></form> ");
                        }
                        t.append("</td></tr>");
                    }
                    b.append(card("Members", t.append("</table>").toString(), String.valueOf(players.size()), true));
                    r.shown++;
                }
                break;
            }
            case 15: {  // RanksHarvester (dce): Players/Player(Rank, RankName) + RanksNode/Rank(RankIndex, RankName) -> RankManagementAction (cny)
                List<Element> players = children(child(root, "Players"), "Player");
                if (players.isEmpty()) {
                    players = allPlayers(root, data);
                }
                Element rn = child(root, "RanksNode");
                if (rn == null && data != null) {
                    rn = child(data, "RanksNode");
                }
                List<Element> ranks = children(rn, "Rank");
                if (rn != null) {
                    r.used.add(rn);
                }
                if (!players.isEmpty()) {
                    markUsed(r, players);
                    StringBuilder t = new StringBuilder(tableOpen(new String[]{"Member", "Rank", "New rank"}, new boolean[3]));
                    int i = 0;
                    for (Element pl : players) {
                        String cur = textOfChild(pl, "Rank");
                        t.append(tr(i++, players.size())).append("<td><b>").append(h(textOfChild(pl, "FullName"))).append("</b></td><td>").append(tag(textOfChild(pl, "RankName"))).append("</td><td class='act'>")
                                .append(formOpen(ctx, 16, clanId)).append(hidden("TargetsCharacterIDS", textOfChild(pl, "CharacterID")))
                                .append(hidden("TargetsCharacterNameS", textOfChild(pl, "FullName"))).append(hidden("TargetsCurrentRanks", cur))
                                .append("<select class='in' name='TargetsNewRanks'>");
                        if (ranks.isEmpty()) {
                            for (int k = 1; k < RANKS.length; k++) {
                                t.append("<option value='").append(k).append("'").append(String.valueOf(k).equals(cur) ? " selected='selected'" : "").append(">")
                                        .append(pretty(RANKS[k])).append("</option>");
                            }
                        } else {
                            for (Element rk : ranks) {
                                String idx = textOfChild(rk, "RankIndex");
                                t.append("<option value='").append(h(idx)).append("'").append(idx != null && idx.equals(cur) ? " selected='selected'" : "").append(">")
                                        .append(h(textOfChild(rk, "RankName"))).append("</option>");
                            }
                        }
                        t.append("</select> <input class='btn btn-s' type='submit' value='Set rank'/></form></td></tr>");
                    }
                    b.append(card("Ranks", t.append("</table>").toString(), String.valueOf(players.size()), true));
                    r.shown++;
                }
                break;
            }
            case 17: {  // RecruitsHarvester (guy): applicants -> ApplicationsToClanManagementAction (lat): ApplicationState per target
                List<Element> players = allPlayers(root, data);
                if (!players.isEmpty()) {
                    markUsed(r, players);
                    StringBuilder t = new StringBuilder(tableOpen(new String[]{"Applicant", "Race", "Gender", ""}, new boolean[4]));
                    int i = 0;
                    for (Element pl : players) {
                        String name = textOfChild(pl, "FullName");
                        if (name == null) {
                            name = (textOfChild(pl, "FirstName") + " " + textOfChild(pl, "LastName")).trim();
                        }
                        t.append(tr(i++, players.size())).append("<td><b>").append(h(name)).append("</b></td><td>").append(h(textOfChild(pl, "Race"))).append("</td><td>")
                                .append(h(textOfChild(pl, "Gender"))).append("</td><td class='act'>");
                        // [city build rights 2026-10-23] ApplicationState = SFClanMemberOperations ordinal (asd.a(lti)): 5 MemberJoin =
                        // accept, 7 ApplicationRejected = reject (was 1 / 0 = MemberKick / NO_OPERATION: "invalid operation", nobody could join)
                        for (int state = 5; state > 0; state = state == 5 ? 7 : 0) {
                            t.append(formOpen(ctx, 18, clanId)).append(hidden("TargetsCharacterIDS", textOfChild(pl, "CharacterID"))).append(hidden("TargetsCharacterNameS", name))
                                    .append(hidden("ApplicationState", String.valueOf(state))).append("<input class='").append(state == 5 ? "btn" : "btn btn-d")
                                    .append(" btn-s' type='submit' value='").append(state == 5 ? "Accept" : "Reject").append("'/></form> ");
                        }
                        t.append("</td></tr>");
                    }
                    b.append(card("Applications", t.append("</table>").toString(), String.valueOf(players.size()), true));
                    r.shown++;
                }
                break;
            }
            case 19:   // MottoHarvester (iue) -> UpdateMottoAction (azp): Text
                b.append(card("Clan motto", formOpen(ctx, 20, clanId) + "<input class='in w100' name='Text' size='60' value='" + h(firstText(root, "Motto", "ClanMotto"))
                        + "'/><div class='fa'><input class='btn' type='submit' value='Save motto'/></div></form>", null));
                markUsedNamed(r, data, "Motto", "ClanMotto");
                r.shown++;
                break;
            case 30:   // CharterHarvester (aos) -> UpdateCharterAction (dg): Text
                b.append(card("Clan charter", formOpen(ctx, 31, clanId) + "<textarea class='in w100' name='Text' rows='12' cols='60'>" + h(firstText(root, "Charter", "CharterText"))
                        + "</textarea><div class='fa'><input class='btn' type='submit' value='Save charter'/></div></form>", null));
                markUsedNamed(r, data, "Charter", "CharterText");
                r.shown++;
                break;
            case 24:   // ConfigurationHarvester (ikr) -> ConfigurationManagementAction (dil)
                b.append(card("Configuration", formOpen(ctx, 25, clanId)
                        + field("Accept new members", "<select class='in' name='ConfigurationsAcceptMembers'><option value='true'>Yes</option><option value='false'>No</option></select>")
                        + field("Allowed races", "<input class='in' name='ConfigurationsRace' size='20' value='1:2:3:4:5:6'/><div class='hint'>Race ids joined by ':' - 1 Human, 2 Dwarf, 3 Mirdain, 4 Alfar, 5 Mahirim, 6 Ork</div>")
                        + field("Allowed alignments", "<input class='in' name='ConfigurationsAlignments' size='10' value='1:-1'/><div class='hint'>Joined by ':' - 1 good, -1 evil</div>")
                        + "<input class='btn' type='submit' value='Save configuration'/></form>", null));
                r.shown++;
                break;
            case 58: {  // BrowseClansHarvester (hgx): Clans/Clan(ClanID, ClanName, MembersNumber, Races) -> overview / apply (egw)
                List<Element> clans = children(child(root, "Clans"), "Clan");
                if (clans.isEmpty() && data != null) {
                    clans = children(child(data, "Clans"), "Clan");
                }
                if (!clans.isEmpty()) {
                    markUsed(r, clans);
                    StringBuilder t = new StringBuilder(tableOpen(new String[]{"Clan", "Members", "Races", ""}, new boolean[]{false, true, false, false}));
                    int i = 0;
                    for (Element c : clans) {
                        String id = textOfChild(c, "ClanID");
                        t.append(tr(i++, clans.size())).append("<td><b>").append(a(ctx, 37, id, textOfChild(c, "ClanName"), null, new String[0])).append("</b><div class='sub'>")
                                .append(h(textOfChild(c, "FullName"))).append("</div></td><td class='num'>").append(h(textOfChild(c, "MembersNumber")))
                                .append("</td><td>").append(h(textOfChild(c, "Races"))).append("</td><td class='act'>")
                                .append(a(ctx, 56, id, "Apply", "btn btn-s", new String[0])).append("</td></tr>");
                    }
                    b.append(card("Clans", t.append("</table>").toString(), String.valueOf(clans.size()), true));
                    r.shown++;
                }
                break;
            }
            case 21:   // PoliticsHarvester (bcr) -> GetClansForPoliticsHarvester (lyv) -> ClanPoliticsActionHandler (ejx)
            case 22: {
                List<Element> clans = children(child(root, "Clans"), "Clan");
                if (clans.isEmpty()) {
                    clans = children(data, "Clan");
                }
                if (clans.isEmpty() && data != null) {
                    clans = children(child(data, "Clans"), "Clan");
                }
                StringBuilder t = new StringBuilder("<p>").append(a(ctx, 22, clanId, "List clans to set a relation", "btn btn2", new String[0])).append("</p>");
                if (!clans.isEmpty()) {
                    markUsed(r, clans);
                    t.append(tableOpen(new String[]{"Clan", "Relation"}, new boolean[2]));
                    int i = 0;
                    for (Element c : clans) {
                        String id = textOfChild(c, "ClanID"), name = textOfChild(c, "ClanName");
                        if (id == null) {
                            continue;
                        }
                        t.append(tr(i++, clans.size())).append("<td><b>").append(h(name)).append("</b></td><td class='act'>").append(formOpen(ctx, 23, clanId))
                                .append(hidden("TargetClanID", id)).append(hidden("ClanName", name)).append("<select class='in' name='PoliticAffiliationType'>");
                        for (int k = 0; k < POLITICS.length; k++) {
                            t.append("<option value='").append(k).append("'").append(k == 2 ? " selected='selected'" : "").append(">").append(POLITICS[k]).append("</option>");
                        }
                        t.append("</select> <input class='btn btn-s' type='submit' value='Set'/></form></td></tr>");
                    }
                    t.append("</table>");
                }
                b.append(card("Relations", t.toString(), clans.isEmpty() ? null : String.valueOf(clans.size()), !clans.isEmpty()));
                break;
            }
            case 9: {  // BankPolicyHarvester (mbk): OperationType 1 = set, ClanBankPolicy
                StringBuilder f = new StringBuilder(formOpen(ctx, 9, clanId)).append(hidden("OperationType", "1")).append("<select class='in' name='ClanBankPolicy'>");
                for (int k = 0; k < BANK.length; k++) {
                    f.append("<option value='").append(k).append("'>").append(BANK[k]).append("</option>");
                }
                f.append("</select> <input class='btn' type='submit' value='Set policy'/></form>");
                b.append(card("Vault access", f.toString(), null));
                break;
            }
            case 36: {  // GuardPolicyHarvester (iiq): OperationType 1 = set, GuardPolicy index from GuardPolicy/GuardPolicyIndex list
                List<Element> pols = children(root, "GuardPolicy");
                if (pols.isEmpty()) {
                    pols = children(data, "GuardPolicy");
                }
                markUsed(r, pols);
                StringBuilder f = new StringBuilder(formOpen(ctx, 36, clanId)).append(hidden("OperationType", "1")).append("<select class='in' name='GuardPolicy'>");
                for (Element gp : pols) {
                    f.append("<option value='").append(h(textOfChild(gp, "GuardPolicyIndex"))).append("'>").append(h(textOfChild(gp, "GuardPolicyName"))).append("</option>");
                }
                f.append("</select> <input class='btn' type='submit' value='Set'/></form>");
                b.append(card("Guard policy", f.toString(), null));
                break;
            }
            case 33:   // KillOnSightHarvester (amm) -> KillOnSightManagementAction (hdn): OperationType, TargetsCharacterIDS, TargetsCharacterNameS
            case 34: {
                List<Element> players = allPlayers(root, data);
                markUsed(r, players);
                StringBuilder t = new StringBuilder("<p>").append(a(ctx, 34, clanId, "List players in game to add", "btn btn2", new String[0])).append("</p>");
                if (!players.isEmpty()) {
                    t.append(tableOpen(new String[]{"Player", "Kill on sight"}, new boolean[2]));
                    int i = 0;
                    for (Element pl : players) {
                        String name = textOfChild(pl, "FullName");
                        t.append(tr(i++, players.size())).append("<td><b>").append(h(name)).append("</b></td><td class='act'>").append(formOpen(ctx, 35, clanId))
                                .append(hidden("TargetsCharacterIDS", textOfChild(pl, "CharacterID"))).append(hidden("TargetsCharacterNameS", name))
                                .append("<select class='in' name='OperationType'><option value='0'>Add to kill-on-sight</option><option value='1'>Remove</option></select> <input class='btn btn-s' type='submit' value='Go'/></form></td></tr>");
                    }
                    t.append("</table>");
                    r.shown++;
                }
                b.append(card("Kill on sight", t.toString(), players.isEmpty() ? null : String.valueOf(players.size()), !players.isEmpty()));
                break;
            }
            case 12: {  // BannedPlayersHarvester (zw): OperationType + targets (unban)
                List<Element> players = allPlayers(root, data);
                if (!players.isEmpty()) {
                    markUsed(r, players);
                    StringBuilder t = new StringBuilder(tableOpen(new String[]{"Player", ""}, new boolean[2]));
                    int i = 0;
                    for (Element pl : players) {
                        String name = textOfChild(pl, "FullName");
                        t.append(tr(i++, players.size())).append("<td><b>").append(h(name)).append("</b></td><td class='act'>").append(formOpen(ctx, 12, clanId)).append(hidden("OperationType", "1"))
                                .append(hidden("TargetsCharacterIDS", textOfChild(pl, "CharacterID"))).append(hidden("TargetsCharacterNameS", name))
                                .append("<input class='btn btn2 btn-s' type='submit' value='Unban'/></form></td></tr>");
                    }
                    b.append(card("Banned players", t.append("</table>").toString(), String.valueOf(players.size()), true));
                    r.shown++;
                }
                break;
            }
            case 61:   // OptionsHarvester (dyr): leave the clan (bjo) needs a deliberate click
                b.append(card("Leave the clan", "<p>Leaving is immediate - there is no confirmation after this click.</p>"
                        + a(ctx, 62, clanId, "Leave this clan", "btn btn-d", new String[0]), null));
                r.shown++;
                break;
            default:
                break;
        }
    }

    // ------------------------------------------------------------------ request specific forms (journal)

    /** Journal actions (handlers ack notes, gid cancel quest, mbu meditation; parameter names from huy/hdj). */
    private static void journalForms(StringBuilder b, R r, Element root, Element data) {
        Map<String, String> ctx = r.ctx;
        switch (r.wr) {
            case 17:   // NotesHarvester (bvt) -> NotesManagementAction (ack): OperationType 3 add, 0 update, 1 delete, 2 view; ID, Title, Text
            case 18: {
                b.append(card("New note", formOpen(ctx, 18, null) + hidden("OperationType", "3") + field("Title", "<input class='in w100' name='Title' size='40'/>")
                        + "<textarea class='in w100' name='Text' rows='4' cols='50'></textarea><div class='fa'><input class='btn' type='submit' value='Add note'/></div></form>", null));
                List<Element> notes = children(data, "Note");
                if (notes.isEmpty()) {
                    notes = children(child(data, "Notes"), "Note");
                }
                markUsed(r, notes);
                for (Element nt : notes) {
                    String id = textOfChild(nt, "NoteID");
                    if (id == null) {
                        id = textOfChild(nt, "ID");
                    }
                    if (id == null) {
                        continue;
                    }
                    r.shown++;
                    String when = textOfChild(nt, "TimeData");
                    if (when == null) {
                        when = textOfChild(nt, "TimeStamp");
                    }
                    String text = textOfChild(nt, "Text");
                    StringBuilder c = new StringBuilder();
                    if (text != null) {
                        // the note's text is known (view answer): editable
                        c.append(formOpen(ctx, 18, null)).append(hidden("OperationType", "0")).append(hidden("ID", id))
                                .append(field("Title", "<input class='in w100' name='Title' size='40' value='" + h(textOfChild(nt, "Title")) + "'/>"))
                                .append("<textarea class='in w100' name='Text' rows='4' cols='50'>").append(h(text)).append("</textarea>")
                                .append("<div class='fa'><input class='btn btn-s' type='submit' value='Save'/> ")
                                .append(a(ctx, 18, null, "Delete", "btn btn-d btn-s", new String[]{"OperationType", "1", "ID", id})).append("</div></form>");
                    } else {
                        // the list carries no text: open the note (OperationType 2 = view) to edit it, so a save never blanks the text
                        c.append("<div class='fa'>").append(a(ctx, 18, null, "Open", "btn btn-s", new String[]{"OperationType", "2", "ID", id})).append(' ')
                                .append(formOpen(ctx, 18, null)).append(hidden("OperationType", "1")).append(hidden("ID", id))
                                .append("<input class='btn btn-d btn-s' type='submit' value='Delete'/></form></div>");
                    }
                    String t = textOfChild(nt, "Title");
                    b.append(card((t == null || t.length() == 0 ? "Untitled note" : t), c.toString(), when, false, "note"));
                }
                break;
            }
            case 3:    // QuestsParent / active quests -> CancelActiveQuestAction (gid): ComplexName, Index (shown after the quest, below)
            case 4:
            case 5:
                break;
            case 14:   // MeditationHarvester (fhi) -> MeditationActionHandler (mbu): OperationType, SkillID, MeditationPoints, EnableMeditation, AutoMeditation
            case 15:
                b.append(card("Meditation settings", formOpen(ctx, 15, null) + "<table class='form'><tr><td>" + field("Operation", "<input class='in' name='OperationType' size='3' value='0'/>")
                        + "</td><td>" + field("Skill id", "<input class='in' name='SkillID' size='6'/>") + "</td><td>" + field("Points", "<input class='in' name='MeditationPoints' size='6'/>")
                        + "</td></tr><tr><td>" + field("Enabled", "<select class='in' name='EnableMeditation'><option>true</option><option>false</option></select>")
                        + "</td><td>" + field("Auto", "<select class='in' name='AutoMeditation'><option>false</option><option>true</option></select>")
                        + "</td><td class='bottom'><input class='btn' type='submit' value='Apply'/></td></tr></table>"
                        + "<div class='hint'>Operation codes are the handler's own (mbu); the result message tells when a value is refused.</div></form>", null));
                break;
            default:
                break;
        }
        // quests (iii: Quests/Quest + CompletedQuests/CompletedQuest; eoy: Quest with Rewards), factions (kcg / iii)
        if (data != null) {
            List<Element> factions = children(data, "Faction");
            if (factions.isEmpty()) {
                factions = children(child(data, "Factions"), "Faction");
            }
            if (!factions.isEmpty()) {
                markUsed(r, factions);
                Element fs = child(data, "Factions");
                if (fs != null) {
                    r.used.add(fs);
                }
                b.append(factionsCard(r, factions));
                r.shown++;
            }
            List<Element> quests = children(child(data, "Quests"), "Quest");
            quests.addAll(children(data, "Quest"));
            Element done = child(data, "CompletedQuests");
            if (done != null) {
                r.used.add(done);
            }
            if (child(data, "Quests") != null) {
                r.used.add(child(data, "Quests"));
            }
            if (!quests.isEmpty()) {
                markUsed(r, quests);
                StringBuilder q = new StringBuilder();
                for (Element e : quests) {
                    q.append(questCard(r, e, done));
                }
                b.append(card(r.wr == 4 ? "Quest" : "Quests", q.toString(), quests.size() > 1 ? String.valueOf(quests.size()) : null, true));
                r.shown++;
            }
        }
        if (r.wr == 3 || r.wr == 4 || r.wr == 5) {
            String name = ctx.get("ComplexName");
            if (name == null && data != null) {
                name = textOfChild(child(data, "Quest"), "ComplexName");
            }
            b.append(card("Cancel " + (r.wr == 4 ? "this" : "a") + " quest", formOpen(ctx, 5, null)
                    + field("Complex quest name", "<input class='in w100' name='ComplexName' size='40' value='" + h(name == null ? "" : name) + "'/>")
                    + field("Index", "<input class='in' name='Index' size='4' value='0'/>") + "<input class='btn btn-d' type='submit' value='Cancel quest'/>"
                    + "<div class='hint'>Cancelling drops the quest and its progress.</div></form>", null));
        }
    }

    static String factionsCard(R r, List<Element> factions) {
        String filter = r.ctx.get("QuestFilter");
        StringBuilder t = new StringBuilder(tableOpen(new String[]{"Faction", "Progress"}, new boolean[]{false, true}));
        int i = 0;
        for (Element f : factions) {
            String name = textOfChild(f, "FactionName");
            String counter = textOfChild(f, "Counter");
            String bar = textOfChild(f, "ProgressBar");
            String status = textOfChild(f, "ProgressStatus");
            t.append(tr(i++, factions.size())).append("<td><b>");
            if (r.wr == 6 && name != null) {
                t.append(a(r.ctx, 7, null, name, null, filter == null ? new String[]{"RefID", name} : new String[]{"RefID", name, "QuestFilter", filter}));
            } else {
                t.append(h(name));
            }
            t.append("</b></td><td class='num'>");
            if (bar != null) {
                t.append(progress(bar, status));
            } else if (counter != null) {
                t.append("<span class='count'>").append(h(counter)).append("</span> ").append(counter.equals("1") ? "quest" : "quests");
            }
            t.append("</td></tr>");
        }
        String hint = r.wr == 6 ? "<div class='cb hint'>Pick a faction to see its quests.</div>" : "";
        return card("Factions", t.append("</table>").toString() + hint, null, true);
    }

    static String questCard(R r, Element q, Element done) {
        String name = textOfChild(q, "ComplexName");
        String id = textOfChild(q, "QuestID");
        String idx = textOfChild(q, "Index");
        String prog = textOfChild(q, "Progress");
        StringBuilder b = new StringBuilder("<div class='quest'>");
        b.append("<div class='q-h'>");
        if (prog != null && prog.endsWith("%")) {
            b.append("<span class='q-p'>").append(h(roundPct(prog))).append("</span>");
        }
        b.append("<span class='q-t'>").append(h(name == null ? "Quest" : name)).append("</span></div>");
        String vendor = textOfChild(q, "VendorName"), tile = textOfChild(q, "TileName");
        if (nz(vendor) || nz(tile)) {
            b.append("<div class='q-m'>").append(h(nz(vendor) ? vendor : "")).append(nz(vendor) && nz(tile) ? " &middot; " : "").append(h(nz(tile) ? tile : "")).append("</div>");
        }
        if (prog != null && prog.endsWith("%")) {
            b.append(bar(prog, prog.startsWith("100")));
        }
        for (String f : new String[]{"SimpleDescription", "ComplexStartText", "Description"}) {
            String v = textOfChild(q, f);
            if (nz(v)) {
                b.append("<div class='q-d'>").append(text(v)).append("</div>");
            }
        }
        // steps: completed ones (CompletedQuest Index = this quest's id, ordered by Sort) and the current one (ProgressMsg)
        List<String[]> steps = new ArrayList<String[]>();
        if (done != null && id != null) {
            for (Element c : children(done, "CompletedQuest")) {
                if (id.equals(textOfChild(c, "Index"))) {
                    steps.add(new String[]{textOfChild(c, "Sort"), textOfChild(c, "Text")});
                }
            }
            java.util.Collections.sort(steps, new java.util.Comparator<String[]>() {
                public int compare(String[] x, String[] y) {
                    return intOf(x[0], 0) - intOf(y[0], 0);
                }
            });
        }
        List<Element> cur = children(child(q, "ProgressMsg"), "ProgressMsgNode");
        if (!steps.isEmpty() || !cur.isEmpty()) {
            b.append("<ul class='steps'>");
            for (String[] s : steps) {
                b.append("<li class='done'>").append(text(s[1])).append("</li>");
            }
            for (Element c : cur) {
                b.append("<li class='cur'>").append(text(c.getTextContent())).append("</li>");
            }
            b.append("</ul>");
        }
        List<Element> rewards = children(child(q, "Rewards"), "Reward");
        if (!rewards.isEmpty()) {
            b.append("<div class='rewards'><span class='rl'>Rewards</span> ");
            for (Element rw : rewards) {
                String rn = textOfChild(rw, "Name");
                b.append("<span class='reward'>").append(h(rn == null ? rw.getTextContent() : rn)).append("</span> ");
            }
            b.append("</div>");
        }
        // actions: details (eoy, ComplexName) and cancel (gid, ComplexName + Index) for active quests
        if (name != null && r.wr != 4) {
            b.append("<div class='q-a'>").append(a(r.ctx, 4, null, "Details", "btn btn2 btn-s", new String[]{"ComplexName", name}));
            if (idx != null && !"1".equals(r.ctx.get("QuestFilter"))) {
                b.append(' ').append(formOpen(r.ctx, 5, null)).append(hidden("ComplexName", name)).append(hidden("Index", idx))
                        .append("<input class='btn btn-d btn-s' type='submit' value='Cancel quest'/></form>");
            }
            b.append("</div>");
        }
        return b.append("</div>").toString();
    }

    private static List<Element> allPlayers(Element root, Element data) {
        List<Element> l = children(child(root, "Players"), "Player");
        if (l.isEmpty()) {
            l = children(data, "Player");
        }
        if (l.isEmpty()) {
            l = children(child(data, "Players"), "Player");
        }
        if (l.isEmpty()) {
            l = children(child(root, "ObjectData"), "Player");
        }
        if (l.isEmpty()) {
            l = children(child(child(root, "ObjectData"), "Players"), "Player");
        }
        return l;
    }

    private static void markUsed(R r, List<Element> l) {
        for (Element e : l) {
            r.used.add(e);
            Node p = e.getParentNode();
            if (p instanceof Element && !"ObjectData".equals(p.getNodeName()) && !"RootNode".equals(p.getNodeName())) {
                // the list container: used when all its element children are used
                boolean all = true;
                for (Element s : children((Element) p, null)) {
                    if (!l.contains(s)) {
                        all = false;
                        break;
                    }
                }
                if (all) {
                    r.used.add((Element) p);
                }
            }
        }
    }

    private static void markUsedNamed(R r, Element data, String... names) {
        if (data == null) {
            return;
        }
        for (String n : names) {
            Element e = child(data, n);
            if (e != null) {
                r.used.add(e);
            }
        }
    }

    // ------------------------------------------------------------------ generic XML rendering (cards)

    /** Top-level elements: leaves become one "Details" card, everything else a card of its own. */
    private static void sections(StringBuilder b, R r, List<Element> tops) {
        List<Element> leaves = new ArrayList<Element>();
        Map<String, List<Element>> groups = new LinkedHashMap<String, List<Element>>();
        for (Element e : tops) {
            if (r.used.contains(e)) {
                continue;
            }
            if (children(e, null).isEmpty()) {
                String v = value(e);
                if (v != null && v.trim().length() > 0) {
                    leaves.add(e);
                }
                continue;
            }
            List<Element> l = groups.get(e.getNodeName());
            if (l == null) {
                l = new ArrayList<Element>();
                groups.put(e.getNodeName(), l);
            }
            l.add(e);
        }
        if (!leaves.isEmpty()) {
            b.append(card("Details", kvTable(leaves), null, true));
            r.shown += leaves.size();
        }
        for (Map.Entry<String, List<Element>> g : groups.entrySet()) {
            List<Element> l = g.getValue();
            if (l.size() == 1 && isRowLike(l.get(0)) && !r.specs.containsKey(g.getKey())) {
                // one record (Clan, Player): a key/value card
                List<Element> fields = new ArrayList<Element>();
                for (Element f : children(l.get(0), null)) {
                    if (!skip(f) && !hiddenField(f.getNodeName()) && nz(value(f))) {
                        fields.add(f);
                    }
                }
                r.used.add(l.get(0));
                if (!fields.isEmpty()) {
                    b.append(card(label(g.getKey()), kvTable(fields, g.getKey()), null, true));
                    r.shown += fields.size();
                }
                continue;
            }
            if (l.size() >= 2 || isRowLike(l.get(0))) {
                // repeated rows at the top: one table
                String tbl = table(r, l, g.getKey());
                if (tbl != null) {
                    b.append(card(label(plural(g.getKey())), tbl, String.valueOf(l.size()), true));
                }
                continue;
            }
            Element e = l.get(0);
            List<Element> kids = unused(r, children(e, null));
            if (kids.isEmpty()) {
                continue;
            }
            if (sameName(kids)) {
                // a list container (Players/Player*)
                if (isRowLike(kids.get(0)) || kids.size() >= 2) {
                    String tbl = table(r, kids, kids.get(0).getNodeName());
                    if (tbl != null) {
                        b.append(card(label(e.getNodeName()), tbl, String.valueOf(kids.size()), true));
                    }
                    continue;
                }
            }
            StringBuilder body = new StringBuilder();
            body(body, r, kids, 1);
            if (body.length() > 0) {
                b.append(card(pretty(e.getNodeName()), body.toString(), null, false));
            }
        }
    }

    /** Inside a card: leaves as a key/value table, repeated groups as tables, nested elements as sub sections. */
    private static void body(StringBuilder b, R r, List<Element> kids, int depth) {
        List<Element> leaves = new ArrayList<Element>();
        Map<String, List<Element>> groups = new LinkedHashMap<String, List<Element>>();
        for (Element k : kids) {
            if (skip(k) || r.used.contains(k)) {
                continue;
            }
            if (children(k, null).isEmpty()) {
                if (nz(value(k)) && !hiddenField(k.getNodeName())) {
                    leaves.add(k);
                }
                continue;
            }
            List<Element> l = groups.get(k.getNodeName());
            if (l == null) {
                l = new ArrayList<Element>();
                groups.put(k.getNodeName(), l);
            }
            l.add(k);
        }
        if (!leaves.isEmpty()) {
            b.append(kvTable(leaves));
            r.shown += leaves.size();
        }
        for (Map.Entry<String, List<Element>> g : groups.entrySet()) {
            List<Element> rows = g.getValue();
            if (rows.size() >= 2 || isRowLike(rows.get(0))) {
                String tbl = table(r, rows, g.getKey());
                if (tbl != null) {
                    b.append("<div class='sh'>").append(h(pretty(plural(g.getKey())))).append("</div>").append(tbl);
                }
            } else {
                Element e = rows.get(0);
                List<Element> inner = unused(r, children(e, null));
                if (inner.isEmpty()) {
                    continue;
                }
                if (sameName(inner) && (inner.size() >= 2 || isRowLike(inner.get(0)))) {
                    String tbl = table(r, inner, inner.get(0).getNodeName());
                    if (tbl != null) {
                        b.append("<div class='sh'>").append(h(pretty(e.getNodeName()))).append("</div>").append(tbl);
                    }
                } else if (depth < 4) {
                    b.append("<div class='sh'>").append(h(pretty(e.getNodeName()))).append("</div><div class='sub-sec'>");
                    body(b, r, inner, depth + 1);
                    b.append("</div>");
                }
            }
        }
    }

    /** Rows -> zebra table; columns from the template grid when it names them, else every child element. Null when empty. */
    private static String table(R r, List<Element> rows, String rowName) {
        List<String[]> cols = new ArrayList<String[]>();
        List<String[]> spec = r.specs.get(rowName);
        if (spec != null) {
            for (String[] s : spec) {
                boolean present = false;
                for (Element row : rows) {
                    if (child(row, s[1]) != null) {
                        present = true;
                        break;
                    }
                }
                if (present && !hiddenField(s[1])) {
                    cols.add(new String[]{s[0], s[1]});
                }
            }
        }
        if (cols.isEmpty()) {
            Set<String> names = new LinkedHashSet<String>();
            for (Element row : rows) {
                for (Element c : children(row, null)) {
                    if (!skip(c) && !hiddenField(c.getNodeName())) {
                        names.add(c.getNodeName());
                    }
                }
            }
            for (String c : names) {
                cols.add(new String[]{label(c), c});
            }
        }
        if (cols.isEmpty()) {
            return null;
        }
        // numeric columns are right aligned
        boolean[] num = new boolean[cols.size()];
        String[] heads = new String[cols.size()];
        for (int i = 0; i < cols.size(); i++) {
            heads[i] = cols.get(i)[0];
            boolean all = true, any = false;
            for (Element row : rows) {
                String v = value(child(row, cols.get(i)[1]));
                if (nz(v)) {
                    any = true;
                    if (!isNumber(v)) {
                        all = false;
                    }
                }
            }
            num[i] = any && all;
        }
        StringBuilder b = new StringBuilder(tableOpen(heads, num));
        int n = 0;
        for (Element row : rows) {
            r.used.add(row);
            b.append(tr(n++, rows.size()));
            for (int i = 0; i < cols.size(); i++) {
                Element cell = child(row, cols.get(i)[1]);
                b.append(num[i] ? "<td class='num'>" : "<td>");
                if (cell == null) {
                    b.append("<span class='mute'>&ndash;</span>");
                } else if (children(cell, null).isEmpty()) {
                    String v = value(cell);
                    if (cols.get(i)[1].equals("ClanID") && nz(v)) {
                        b.append(a(r.ctx, 37, v, "clan " + v, null, new String[0]));
                    } else {
                        b.append(cellValue(v, i == 0));
                    }
                } else {
                    StringBuilder inner = new StringBuilder();
                    body(inner, r, children(cell, null), 3);
                    b.append(inner);
                }
                b.append("</td>");
            }
            b.append("</tr>");
        }
        r.shown += rows.size();
        return b.append("</table>").toString();
    }

    static String kvTable(List<Element> leaves) {
        return kvTable(leaves, null);
    }

    /** Key/value rows; in a clan record the player name is the leader. */
    static String kvTable(List<Element> leaves, String record) {
        StringBuilder b = new StringBuilder("<table class='kvt'>");
        for (Element e : leaves) {
            String k = "Clan".equals(record) && e.getNodeName().equals("FullName") ? "Leader" : label(e.getNodeName());
            b.append("<tr><td class='k'>").append(h(k)).append("</td><td class='v'>").append(cellValue(value(e), false)).append("</td></tr>");
        }
        return b.append("</table>").toString();
    }

    /** Reader-friendly names for the game's field names; anything else is split at its capitals. */
    static final Map<String, String> LABELS = new HashMap<String, String>();

    static {
        String[] l = {"FullName", "Player", "WeightValue", "Score", "TileName", "Location", "TimeData", "Time", "ClanName", "Clan", "MembersNumber", "Members",
            "RankName", "Rank", "StartCurrentUpdate", "Period start", "EndCurrentUpdate", "Period end", "NextUpdate", "Next update",
            "MeditationPointStatus", "Meditation points", "CurrentEnableMeditation", "Meditation on", "CurrentAutoMeditation", "Auto meditation",
            "AffiliationName", "Relation", "ResourceName", "Resource", "CityName", "City", "NoCities", "Cities", "NoHamlets", "Hamlets",
            "TotalFights", "Fights", "Loses", "Losses", "BankGold", "Gold in bank", "ComplexName", "Quest", "VendorName", "Quest giver",
            "CurrentAchieve", "Current achievement", "Achieve", "Achievement", "Achieves", "Achievements", "MenuItemName", "Page"};
        for (int i = 0; i + 1 < l.length; i += 2) {
            LABELS.put(l[i], l[i + 1]);
        }
    }

    static String label(String field) {
        String v = LABELS.get(field);
        return v != null ? v : pretty(field);
    }

    /** Columns that are internal ids / file names, not for the reader. */
    static boolean hiddenField(String n) {
        return n.equals("CharacterID") || n.equals("QuestID") || n.equals("IconFileName") || n.equals("Sort") || n.equals("NoteID") || n.equals("ID")
                || n.equals("Selected") || n.equals("CityID") || n.endsWith("Index") || n.equals("Index") || n.equals("RemoveName") || n.endsWith("ActionName");
    }

    static List<Element> unused(R r, List<Element> l) {
        List<Element> o = new ArrayList<Element>();
        for (Element e : l) {
            if (!r.used.contains(e) && !skip(e)) {
                o.add(e);
            }
        }
        return o;
    }

    static boolean sameName(List<Element> l) {
        for (Element e : l) {
            if (!e.getNodeName().equals(l.get(0).getNodeName())) {
                return false;
            }
        }
        return true;
    }

    private static boolean isRowLike(Element e) {
        List<Element> k = children(e, null);
        if (k.isEmpty()) {
            return false;
        }
        for (Element c : k) {
            if (!children(c, null).isEmpty()) {
                return false;
            }
        }
        return true;
    }

    static String emptyState(R r) {
        String[] e = EMPTY.get(owner(r.ctx) + r.wr);
        String title, hint;
        if (e != null) {
            title = e[0];
            hint = e[1];
        } else if (r.prefixMsg != null && r.prefixMsg.length() > 0) {
            title = "No " + r.prefixMsg + " yet";
            hint = "Nothing to show here right now.";
        } else {
            title = "Nothing here yet";
            hint = "This page has no entries right now.";
        }
        return "<div class='card'><div class='empty'><div class='ring'><div class='dot'></div></div><div class='et'>" + h(title) + "</div><div class='es'>" + h(hint) + "</div></div></div>";
    }

    // ------------------------------------------------------------------ html building blocks

    static String card(String title, String body, String badge) {
        return card(title, body, badge, false);
    }

    static String card(String title, String body, String badge, boolean flush) {
        return card(title, body, badge, flush, null);
    }

    static String card(String title, String body, String badge, boolean flush, String cls) {
        StringBuilder b = new StringBuilder("<div class='card").append(cls == null ? "" : " " + cls).append("'>");
        if (title != null) {
            b.append("<div class='ch'>");
            if (badge != null) {
                b.append("<span class='badge'>").append(h(badge)).append("</span>");
            }
            b.append(h(title)).append("</div>");
        }
        return b.append(flush ? "<div class='cb flush'>" : "<div class='cb'>").append(body).append("</div></div>").toString();
    }

    static String field(String label, String control) {
        return "<div class='field'><label>" + h(label) + "</label>" + control + "</div>";
    }

    static String banner(String tone, String msg) {
        return "<div class='banner b-" + tone + "'>" + h(msg) + "</div>";
    }

    /** Result message tone from the SFWebGateMessages texts. */
    static String tone(String msg) {
        String m = msg.toLowerCase();
        String[] bad = {"fail", "unsuccess", "error", "invalid", "missing", "not ", "n't", "cannot", "can not", "unaivalable", "unavailable", "already",
            "denied", "banned", "full", "no result", "wait", "insufficient", "sufficient"};
        for (String s : bad) {
            if (m.contains(s)) {
                return "err";
            }
        }
        String[] good = {"success", "saved", "accepted", "created", "added", "removed", "changed", "sent", "applied", "ally", "promoted", "demoted", "rejected"};
        for (String s : good) {
            if (m.contains(s)) {
                return "ok";
            }
        }
        return "info";
    }

    static String tableOpen(String[] heads, boolean[] num) {
        StringBuilder b = new StringBuilder("<table class='grid' cellspacing='0'><tr>");
        for (int i = 0; i < heads.length; i++) {
            b.append(num[i] ? "<th class='num'>" : "<th>").append(h(heads[i])).append("</th>");
        }
        return b.append("</tr>").toString();
    }

    static String tr(int i, int n) {
        String c = (i % 2 == 1 ? "z" : "") + (i == n - 1 ? (i % 2 == 1 ? " last" : "last") : "");
        return c.length() == 0 ? "<tr>" : "<tr class='" + c + "'>";
    }

    static String cellValue(String v, boolean first) {
        if (v == null) {
            return "";
        }
        String t = v.trim();
        if (t.matches("-?\\d+(\\.\\d+)?%")) {
            return progress(t, null);
        }
        if (t.equalsIgnoreCase("true") || t.equalsIgnoreCase("false")) {
            return t.equalsIgnoreCase("true") ? "<span class='tag yes'>Yes</span>" : "<span class='tag no'>No</span>";
        }
        if (isNumber(t)) {
            return h(groupDigits(t));
        }
        return first ? "<b>" + text(t) + "</b>" : text(t);
    }

    static String progress(String pct, String status) {
        String p = roundPct(pct);
        return "<span class='pbar'>" + bar(pct, p.startsWith("100")) + "</span> <span class='pct'>" + h(status != null ? status : p) + "</span>";
    }

    static String bar(String pct, boolean full) {
        double d;
        try {
            d = Double.parseDouble(pct.replace("%", "").trim());
        } catch (Exception e) {
            d = 0;
        }
        d = Math.max(0, Math.min(100, d));
        return "<div class='bar" + (full ? " full" : "") + "'><div style='width:" + (int) Math.round(d) + "%'></div></div>";
    }

    static String roundPct(String pct) {
        try {
            return Math.round(Double.parseDouble(pct.replace("%", "").trim())) + "%";
        } catch (Exception e) {
            return pct;
        }
    }

    static String tag(String v) {
        return nz(v) ? "<span class='tag'>" + h(pretty(v)) + "</span>" : "";
    }

    static String state(String v) {
        if (!nz(v)) {
            return "";
        }
        String l = v.toLowerCase();
        boolean on = l.contains("online") || l.equals("1") || l.equals("true");
        return "<span class='dotx " + (on ? "on" : "off") + "'></span>" + h(v);
    }

    static String btnClass(String action) {
        String l = action == null ? "" : action.toLowerCase();
        if (l.contains("kick") || l.contains("ban") && !l.contains("unban") || l.contains("reject") || l.contains("delete") || l.contains("remove")
                || l.contains("leave") || l.contains("cancel") || l.contains("demote")) {
            return "btn btn-d";
        }
        return "btn btn2";
    }

    static boolean isNumber(String v) {
        return v != null && v.trim().matches("-?[0-9][0-9,]*(\\.[0-9]+)?");
    }

    static String groupDigits(String v) {
        if (!v.matches("-?[0-9]{4,}")) {
            return v;
        }
        StringBuilder b = new StringBuilder();
        String s = v.startsWith("-") ? v.substring(1) : v;
        for (int i = 0; i < s.length(); i++) {
            if (i > 0 && (s.length() - i) % 3 == 0) {
                b.append(',');
            }
            b.append(s.charAt(i));
        }
        return (v.startsWith("-") ? "-" : "") + b;
    }

    /** Escaped text with line breaks kept. */
    static String text(String v) {
        return h(v == null ? "" : v.trim()).replace("\r\n", "\n").replace("\n", "<br/>");
    }

    static String value(Element e) {
        if (e == null) {
            return null;
        }
        return e.hasAttribute("Value") ? e.getAttribute("Value") : e.getTextContent();
    }

    static boolean nz(String s) {
        return s != null && s.trim().length() > 0;
    }

    static String plural(String n) {
        if (n.endsWith("s")) {
            return n;
        }
        if (n.endsWith("y") && !n.endsWith("ey")) {
            return n.substring(0, n.length() - 1) + "ies";
        }
        return n + "s";
    }

    static String pageHead(String crumb, String title) {
        return "<div class='ph'><div class='crumb'>" + h(crumb) + "</div><h1>" + h(title) + "</h1></div>";
    }

    static String crumb(Map<String, String> ctx, int wr) {
        boolean j = isJournal(ctx);
        Group g = groupOf(ctx, wr);
        return (j ? "Journal" : "Clans") + (g != null ? " / " + (g.name.equals("World") ? "World & economy" : g.name) : "");
    }

    static String pageTitle(Map<String, String> ctx, int wr, String objName) {
        if (isJournal(ctx)) {
            if (wr == 7 && nz(ctx.get("RefID"))) {
                return ctx.get("RefID") + ("1".equals(ctx.get("QuestFilter")) ? " - solved quests" : " quests");
            }
            if (wr == 4) {
                return "Quest details";
            }
            if (wr == 5) {
                return "Cancel quest";
            }
        }
        Nav cur = exactNav(ctx, wr);
        if (cur != null) {
            if (cur.req == 1) {
                return isJournal(ctx) ? "Journal" : "Clans";
            }
            return cur.label.substring(0, 1).toUpperCase() + cur.label.substring(1);
        }
        if (objName != null && !objName.contains("-") && objName.length() < 40) {
            return pretty(objName);
        }
        String n = pretty(reqName(ctx, wr));
        return n.replace(" Harvester", "").replace(" Action Handler", "").replace(" Action", "").replace(" Manager", "");
    }

    static Group groupOf(Map<String, String> ctx, int wr) {
        if (isJournal(ctx)) {
            for (Group g : JOURNAL_GROUPS) {
                if (g.has(wr)) {
                    return g;
                }
            }
            return null;
        }
        if (CLAN_HOME.has(wr)) {
            return CLAN_HOME;
        }
        for (Group g : CLAN_GROUPS) {
            if (g.has(wr)) {
                return g;
            }
        }
        return null;
    }

    /** Sub pages / actions -> the page whose tab they belong to (journal "J", clans "C" + request). */
    static final Map<String, Integer> PARENT = new HashMap<String, Integer>();

    static void parent(String owner, int parent, int... kids) {
        for (int k : kids) {
            PARENT.put(owner + k, parent);
        }
    }

    static {
        parent(JOURNAL, 6, 3, 4, 5, 7);
        parent(JOURNAL, 9, 8);
        parent(JOURNAL, 11, 10, 12);
        parent(JOURNAL, 14, 13, 15);
        parent(JOURNAL, 17, 16, 18);
        parent(JOURNAL, 20, 19, 21);
        parent(JOURNAL, 24, 25, 26, 27);
        parent(JOURNAL, 29, 28, 35);
        parent(JOURNAL, 31, 30, 34);
        parent(JOURNAL, 37, 36, 38);
        parent(JOURNAL, 39, 40, 41);
        parent(JOURNAL, 45, 44, 46, 47, 48, 49, 50, 51, 52, 53);
        parent(JOURNAL, 54, 55, 56, 57, 58);
        parent(CLAN, 13, 14);
        parent(CLAN, 15, 16);
        parent(CLAN, 17, 18);
        parent(CLAN, 19, 20);
        parent(CLAN, 21, 22, 23);
        parent(CLAN, 24, 25);
        parent(CLAN, 26, 27, 28);
        parent(CLAN, 30, 31);
        parent(CLAN, 33, 34, 35);
        parent(CLAN, 38, 39, 40, 41, 42, 43, 44, 45);
        parent(CLAN, 46, 47, 48, 49, 50, 51, 52, 53);
        parent(CLAN, 58, 56);
        parent(CLAN, 59, 60);
        parent(CLAN, 61, 62);
        parent(CLAN, 76, 77, 78, 79);
    }

    /** The navigation entry of this page (or of the page it belongs to): same request and the same extra parameters (QuestFilter defaults to 0). */
    static Nav currentNav(Map<String, String> ctx, int wr) {
        Nav n = exactNav(ctx, wr);
        Integer p = PARENT.get(owner(ctx) + wr);
        return n != null || p == null ? n : exactNav(ctx, p);
    }

    static Nav exactNav(Map<String, String> ctx, int wr) {
        Group g = groupOf(ctx, wr);
        if (g == null) {
            return null;
        }
        for (Nav nv : g.items) {
            if (nv.req != wr) {
                continue;
            }
            boolean match = true;
            for (int i = 0; i + 1 < nv.kv.length; i += 2) {
                String have = ctx.get(nv.kv[i]);
                if (have == null && nv.kv[i].equals("QuestFilter")) {
                    have = "0";
                }
                if (!nv.kv[i + 1].equals(have)) {
                    match = false;
                }
            }
            if (match) {
                return nv;
            }
        }
        return null;
    }

    // ------------------------------------------------------------------ page frame

    /** The stylesheet version (changes with the CSS, so the browser's cache never serves an old one). */
    static final String CSS_VERSION = Integer.toHexString(css().hashCode());

    static String head(String title, String unused) {
        return "<!DOCTYPE html>\n<html><head><title>" + h(title) + "</title><meta http-equiv='Content-Type' content='text/html; charset=UTF-8'/>"
                + "<link rel='stylesheet' type='text/css' href='/style.css?v=" + CSS_VERSION + "'/></head><body>";
    }

    static String header(String section) {
        return "<div id='hd'><table class='hd' cellspacing='0' cellpadding='0'><tr><td class='hd-mark'><img src='/static/mark_64.png' width='26' height='26' alt=''/></td>"
                + "<td class='hd-word'><div class='wm'>DARKFALL</div><div class='wm2'>INFINITE</div></td>"
                + "<td class='hd-sec'><span class='sec'>" + h(section) + "</span></td></tr></table></div>";
    }

    static String foot() {
        return "</body></html>";
    }

    /** Two-level navigation: groups as pills, the current group's pages as tabs. */
    static String nav(Map<String, String> ctx, String clanId, int wr) {
        StringBuilder b = new StringBuilder("<div id='nav'><div class='groups'>");
        Group cur = groupOf(ctx, wr);
        Nav on = currentNav(ctx, wr);
        Group[] groups;
        if (isJournal(ctx)) {
            groups = JOURNAL_GROUPS;
        } else if (clanId != null) {
            groups = new Group[CLAN_GROUPS.length + 1];
            groups[0] = CLAN_HOME;
            System.arraycopy(CLAN_GROUPS, 0, groups, 1, CLAN_GROUPS.length);
        } else {
            groups = new Group[]{CLAN_HOME};
        }
        if (groups.length == 1) {
            // clan window without a clan: the home pages are the only level
            for (Nav nv : CLAN_HOME.items) {
                b.append(a(ctx, nv.req, null, nv.label, nv == on ? "g on" : "g", nv.kv)).append(' ');
            }
            return b.append("</div></div>").toString();
        }
        for (Group g : groups) {
            Nav first = g.items[0];
            b.append(a(ctx, first.req, g == CLAN_HOME ? null : clanId, g.name, g == cur ? "g on" : "g", first.kv)).append(' ');
        }
        b.append("</div>");
        if (cur != null) {
            b.append("<div class='tabs'>");
            for (Nav nv : cur.items) {
                b.append(a(ctx, nv.req, cur == CLAN_HOME ? null : clanId, nv.label, nv == on ? "t on" : "t", nv.kv)).append(' ');
            }
            b.append("</div>");
        }
        return b.append("</div>").toString();
    }

    static String link(Map<String, String> ctx, int req, String clanId, String label) {
        return a(ctx, req, clanId, label, null, new String[0]);
    }

    static String linkRaw(Map<String, String> ctx, int req, String clanId, String label) {
        return "<a href='" + href(ctx, req, clanId, true) + "'>" + h(label) + "</a>";
    }

    /** A link with a CSS class and extra parameters (name, value, ...). */
    static String a(Map<String, String> ctx, int req, String clanId, String label, String cls, String[] kv) {
        return "<a" + (cls == null ? "" : " class='" + cls + "'") + " href='" + href(ctx, req, clanId, false, kv) + "'>" + h(label == null ? "" : label) + "</a>";
    }

    static String href(Map<String, String> ctx, int req, String clanId, boolean raw) {
        return href(ctx, req, clanId, raw, new String[0]);
    }

    static String href(Map<String, String> ctx, int req, String clanId, boolean raw, String[] kv) {
        StringBuilder b = new StringBuilder("/?WebGateRequest=").append(req).append("&amp;RequestOwner=").append(url(owner(ctx)));
        String key = ctx.get("CharacterKey");
        if (key != null) {
            b.append("&amp;CharacterKey=").append(url(key));
        }
        if (clanId != null) {
            b.append("&amp;ClanID=").append(url(clanId));
        }
        for (int i = 0; kv != null && i + 1 < kv.length; i += 2) {
            b.append("&amp;").append(url(kv[i])).append('=').append(url(kv[i + 1]));
        }
        if (raw) {
            b.append("&amp;raw=true");
        }
        return b.toString();
    }

    static String formOpen(Map<String, String> ctx, int req, String clanId) {
        StringBuilder b = new StringBuilder("<form method='get' action='/'>").append(hidden("WebGateRequest", String.valueOf(req))).append(hidden("RequestOwner", owner(ctx)));
        if (ctx.get("CharacterKey") != null) {
            b.append(hidden("CharacterKey", ctx.get("CharacterKey")));
        }
        if (clanId != null) {
            b.append(hidden("ClanID", clanId));
        }
        return b.toString();
    }

    static String hidden(String name, String value) {
        return "<input type='hidden' name='" + h(name) + "' value='" + h(value == null ? "" : value) + "'/>";
    }

    static String h(String s) {
        if (s == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder(s.length() + 8);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '&': sb.append("&amp;"); break;
                case '<': sb.append("&lt;"); break;
                case '>': sb.append("&gt;"); break;
                case '"': sb.append("&quot;"); break;
                case '\'': sb.append("&#39;"); break;
                default: sb.append(c);
            }
        }
        return sb.toString();
    }

    static String url(String s) {
        try {
            return java.net.URLEncoder.encode(s, "UTF-8");
        } catch (Exception e) {
            return s;
        }
    }

    /** "MembersNumber" -> "Members Number", "SupremeGeneral" -> "Supreme General" */
    static String pretty(String name) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (i > 0 && Character.isUpperCase(c) && Character.isLowerCase(name.charAt(i - 1))) {
                sb.append(' ');
            }
            sb.append(c);
        }
        return sb.toString();
    }

    // ------------------------------------------------------------------ the stylesheet (served as /style.css)

    /**
     * Darkfall Infinite palette (Source/override_ui/src/DfUiTheme.java): window #1e2126, rail #1a1d22, bar #272b32, card #2a2f37,
     * card border #3a414b, input #15181c / #434b57, accent #3b82f6 (dim #1f3a66, pressed #2563eb), text #e8ecf1 / accent text #9cc3ff /
     * dim #9aa4b1 / muted #6b7483, ok #22c55e, warn #f59e0b, danger #ef4444, scroll thumb #4b5563. Safari 4 era WebKit: no flexbox,
     * no variables; -webkit- prefixes for radius, shadow and gradients (old -webkit-gradient syntax); plain colour first as fallback.
     */
    static String css() {
        return ""
            + "html,body{margin:0;padding:0;}"
            + "body{background:#1a1d22;color:#e8ecf1;font-family:'Segoe UI',Tahoma,Verdana,Arial,sans-serif;font-size:12px;line-height:1.45;}"
            + "a{color:#9cc3ff;text-decoration:none;}a:hover{color:#fff;}"
            + "p{margin:0 0 8px 0;}code{font-family:Consolas,'Courier New',monospace;font-size:11px;color:#9cc3ff;background:#15181c;padding:1px 4px;-webkit-border-radius:3px;}"
            + "::-webkit-scrollbar{width:10px;height:10px;}::-webkit-scrollbar-track{background:#1a1d22;}"
            + "::-webkit-scrollbar-thumb{background:#4b5563;border:2px solid #1a1d22;-webkit-border-radius:6px;}::-webkit-scrollbar-thumb:hover{background:#64708a;}"
            + "::-webkit-scrollbar-corner{background:#1a1d22;}"
            // header
            + "#hd{background:#181b20;background:-webkit-gradient(linear,left top,left bottom,from(#242830),to(#16191d));border-bottom:1px solid #0f1114;"
            + "-webkit-box-shadow:0 1px 0 rgba(59,130,246,0.45);padding:7px 12px;}"
            + "table.hd{width:100%;border-collapse:collapse;}.hd td{padding:0;vertical-align:middle;}"
            + ".hd-mark{width:36px;}.hd-mark img{display:block;width:26px;height:26px;-webkit-border-radius:6px;-webkit-box-shadow:0 0 10px rgba(59,130,246,0.40);}"
            + ".wm{font-size:13px;font-weight:bold;letter-spacing:4px;color:#f1f4f8;line-height:14px;text-shadow:0 1px 0 #000;}"
            + ".wm2{font-size:8px;font-weight:bold;letter-spacing:6px;color:#3b82f6;line-height:10px;margin-top:2px;}"
            + ".hd-sec{text-align:right;}"
            + ".sec{display:inline-block;font-size:10px;font-weight:bold;letter-spacing:2px;color:#9cc3ff;background:#1f3a66;border:1px solid #2d5394;padding:2px 10px;-webkit-border-radius:10px;}"
            // navigation
            + "#nav{background:#1e2126;border-bottom:1px solid #2a2f37;padding:8px 10px 0 10px;}"
            + ".groups{padding-bottom:4px;}"
            + "a.g{display:inline-block;margin:0 2px 5px 0;padding:3px 10px;font-size:11px;font-weight:bold;color:#9aa4b1;background:#272b32;"
            + "background:-webkit-gradient(linear,left top,left bottom,from(#2c3038),to(#24282e));border:1px solid #3a414b;-webkit-border-radius:11px;}"
            + "a.g:hover{color:#e8ecf1;border-color:#4a5260;}"
            + "a.g.on{color:#fff;background:#3b82f6;background:-webkit-gradient(linear,left top,left bottom,from(#4c8ff8),to(#2f72e0));border-color:#2563eb;"
            + "-webkit-box-shadow:0 1px 5px rgba(59,130,246,0.45);text-shadow:0 -1px 0 rgba(0,0,0,0.25);}"
            + ".tabs{border-top:1px solid #2a2f37;}"
            + "a.t{display:inline-block;padding:6px 7px 5px 7px;margin-right:1px;font-size:11px;color:#9aa4b1;border-bottom:2px solid transparent;}"
            + "a.t:hover{color:#e8ecf1;border-bottom-color:#3a414b;}a.t.on{color:#fff;font-weight:bold;border-bottom-color:#3b82f6;}"
            // page
            + "#main{padding:12px 12px 4px 12px;}"
            + ".ph{margin:0 0 10px 0;}.crumb{font-size:10px;letter-spacing:1px;text-transform:uppercase;color:#6b7483;}"
            + "h1{margin:1px 0 0 0;font-size:19px;font-weight:normal;color:#fff;letter-spacing:0.3px;}"
            + ".hero{text-align:center;padding:14px 0 8px 0;}"
            // cards
            + ".card{background:#2a2f37;background:-webkit-gradient(linear,left top,left bottom,from(#2c3139),to(#262a31));border:1px solid #3a414b;"
            + "-webkit-border-radius:7px;-webkit-box-shadow:0 2px 8px rgba(0,0,0,0.35);margin:0 0 10px 0;overflow:hidden;}"
            + ".ch{padding:7px 10px;border-bottom:1px solid #353b44;font-size:10px;font-weight:bold;letter-spacing:1px;text-transform:uppercase;color:#9aa4b1;"
            + "background:rgba(255,255,255,0.025);}"
            + ".badge{float:right;font-size:10px;letter-spacing:0;color:#9cc3ff;background:#1f3a66;padding:0 7px;-webkit-border-radius:8px;text-transform:none;font-weight:normal;}"
            + ".note .badge{background:transparent;color:#6b7483;}.note .ch{text-transform:none;letter-spacing:0;font-size:12px;color:#e8ecf1;}"
            + ".cb{padding:10px;}.cb.flush{padding:0;}.cb.hint{padding:8px 10px;}"
            + ".sh{padding:8px 10px 4px 10px;font-size:10px;font-weight:bold;letter-spacing:1px;text-transform:uppercase;color:#6b7483;}"
            + ".cb > .sh:first-child{padding-top:0;}"
            + ".sub-sec{padding-left:8px;border-left:2px solid #353b44;margin:0 0 6px 2px;}"
            + ".cf:after{content:'';display:block;clear:both;}"
            // tables
            + "table.grid{width:100%;border-collapse:collapse;}"
            + ".grid th{text-align:left;font-size:10px;font-weight:bold;letter-spacing:0.5px;text-transform:uppercase;color:#6b7483;padding:6px 10px;"
            + "border-bottom:1px solid #353b44;background:#23272e;white-space:nowrap;}.grid th{padding:6px 8px;}"
            + ".grid td{padding:6px 8px;border-bottom:1px solid #30353d;vertical-align:middle;}.grid th:first-child,.grid td:first-child{padding-left:10px;}"
            + ".grid tr.z td{background:rgba(255,255,255,0.03);}.grid tr:hover td{background:rgba(59,130,246,0.09);}"
            + ".grid tr.last td{border-bottom:0;}.grid .num{text-align:right;white-space:nowrap;}"
            + ".grid td.act{text-align:right;white-space:nowrap;}.grid td.act form{display:inline;}"
            + ".sub{font-size:10px;color:#6b7483;}.mute{color:#4b5563;}.nw{white-space:nowrap;}"
            + ".kvt{width:100%;border-collapse:collapse;}.kvt td{padding:6px 10px;border-bottom:1px solid #30353d;}"
            + ".kvt tr:last-child td{border-bottom:0;}.kvt td.k{color:#9aa4b1;width:45%;}.kvt td.v{text-align:right;color:#e8ecf1;}"
            + ".cb .kvt td{padding:5px 0;}.cb.flush .kvt td{padding:6px 10px;}"
            // banners
            + ".banner{padding:8px 12px;margin:0 0 10px 0;border:1px solid;border-left-width:4px;-webkit-border-radius:6px;-webkit-box-shadow:0 2px 6px rgba(0,0,0,0.3);}"
            + ".b-ok{background:#15291c;border-color:#22c55e;color:#c3f2d3;}.b-err{background:#33191c;border-color:#ef4444;color:#ffd4d4;}"
            + ".b-info{background:#172640;border-color:#3b82f6;color:#d3e3ff;}.b-warn{background:#33280f;border-color:#f59e0b;color:#ffe4b5;}"
            // buttons and inputs
            + "form{margin:0;}"
            + ".btn,input.btn{display:inline-block;padding:4px 12px;font-family:'Segoe UI',Tahoma,Verdana,Arial,sans-serif;font-size:11px;font-weight:bold;"
            + "color:#fff;cursor:pointer;border:1px solid #2563eb;-webkit-border-radius:4px;background:#3b82f6;"
            + "background:-webkit-gradient(linear,left top,left bottom,from(#4c8ff8),to(#2f72e0));-webkit-box-shadow:0 1px 2px rgba(0,0,0,0.4);"
            + "text-shadow:0 -1px 0 rgba(0,0,0,0.25);margin:0;line-height:15px;}"
            + ".btn:hover,input.btn:hover{color:#fff;background:#4c8ff8;background:-webkit-gradient(linear,left top,left bottom,from(#5c9bfa),to(#3b82f6));}"
            + ".btn:active,input.btn:active{background:#2563eb;}"
            + ".btn2,input.btn2{color:#e8ecf1;border-color:#4b5563;background:#3a414b;background:-webkit-gradient(linear,left top,left bottom,from(#434b57),to(#353b44));}"
            + ".btn2:hover,input.btn2:hover{background:#4b5563;background:-webkit-gradient(linear,left top,left bottom,from(#4f5864),to(#404853));}"
            + ".btn-d,input.btn-d{color:#ffb4b4;border-color:#7f2a2a;background:#3a1c1f;background:-webkit-gradient(linear,left top,left bottom,from(#45211f),to(#331819));}"
            + ".btn-d:hover,input.btn-d:hover{color:#fff;border-color:#ef4444;background:#ef4444;background:-webkit-gradient(linear,left top,left bottom,from(#f05252),to(#d93636));}"
            + ".btn-s,input.btn-s{padding:2px 9px;font-size:10px;}"
            + "input,select,textarea{font-family:'Segoe UI',Tahoma,Verdana,Arial,sans-serif;font-size:12px;}"
            + ".in,input.in,select.in,textarea.in{background:#15181c;color:#e8ecf1;border:1px solid #434b57;-webkit-border-radius:4px;padding:4px 6px;"
            + "-webkit-box-shadow:inset 0 1px 2px rgba(0,0,0,0.35);}"
            + ".in:focus{outline:none;border-color:#3b82f6;-webkit-box-shadow:0 0 0 2px rgba(59,130,246,0.25);}"
            + "select.in{padding:3px 4px;}textarea.in{line-height:1.4;}"
            + ".w100{width:100%;-webkit-box-sizing:border-box;box-sizing:border-box;}"
            + ".field{margin:0 0 8px 0;}.field label{display:block;font-size:10px;font-weight:bold;letter-spacing:0.5px;text-transform:uppercase;color:#9aa4b1;margin:0 0 3px 0;}"
            + ".fa{margin-top:8px;}.fa form{display:inline;}"
            + ".hint{font-size:11px;color:#6b7483;margin-top:5px;}"
            + "table.form{border-collapse:collapse;}table.form td{padding:0 10px 0 0;vertical-align:top;}table.form td.bottom{vertical-align:bottom;padding-bottom:9px;}"
            // progress, tags, chips, pills
            + ".bar{height:6px;background:#15181c;border:1px solid #353b44;-webkit-border-radius:4px;overflow:hidden;}"
            + ".bar div{height:6px;background:#3b82f6;background:-webkit-gradient(linear,left top,right top,from(#2563eb),to(#60a5fa));-webkit-border-radius:3px;}"
            + ".bar.full div{background:#22c55e;background:-webkit-gradient(linear,left top,right top,from(#16a34a),to(#4ade80));}"
            + ".pbar{display:inline-block;width:70px;vertical-align:middle;}.pct{font-size:11px;color:#9aa4b1;vertical-align:middle;}"
            + ".tag{display:inline-block;white-space:nowrap;padding:0 7px;font-size:10px;line-height:16px;-webkit-border-radius:3px;background:#1f3a66;color:#9cc3ff;}"
            + ".tag.yes{background:#15291c;color:#4ade80;}.tag.no{background:#2a2f37;color:#6b7483;}"
            + ".dotx{display:inline-block;width:7px;height:7px;margin-right:5px;-webkit-border-radius:4px;background:#4b5563;}.dotx.on{background:#22c55e;-webkit-box-shadow:0 0 5px #22c55e;}"
            + ".count{font-weight:bold;color:#fff;}"
            + ".chips a.chip,a.chip{display:inline-block;margin:0 3px 5px 0;padding:3px 9px;font-size:11px;color:#cfd6df;background:#1f2329;border:1px solid #3a414b;-webkit-border-radius:11px;}"
            + "a.chip:hover{color:#fff;border-color:#3b82f6;background:#1f3a66;}"
            + ".filters{margin:0 0 10px 0;}"
            + "a.pill{display:inline-block;margin:0 3px 4px 0;padding:2px 10px;font-size:11px;color:#9aa4b1;border:1px solid #3a414b;-webkit-border-radius:10px;}"
            + "a.pill:hover{color:#fff;border-color:#4a5260;}a.pill.on{color:#fff;background:#1f3a66;border-color:#3b82f6;}"
            // dashboard
            + ".welcome{padding:12px 14px;margin:0 0 10px 0;border:1px solid #2d5394;-webkit-border-radius:7px;background:#1c2a42;"
            + "background:-webkit-gradient(linear,left top,right bottom,from(#1f3a66),to(#1e2126));-webkit-box-shadow:0 2px 8px rgba(0,0,0,0.35);}"
            + ".wt{font-size:15px;color:#fff;}.ws{color:#9aa4b1;margin-top:2px;}.wa{margin-top:10px;}"
            + ".tiles{margin:0 -5px;}.tile{float:left;width:50%;}.tile.tl{clear:left;}.tile .card{margin:0 5px 10px 5px;}.tile .cb{padding:9px 9px 4px 9px;}"
            // quests
            + ".quest{padding:10px;border-bottom:1px solid #30353d;}.quest:last-child{border-bottom:0;}"
            + ".q-t{font-size:13px;font-weight:bold;color:#fff;}.q-p{float:right;font-weight:bold;color:#9cc3ff;}"
            + ".q-m{font-size:11px;color:#6b7483;margin:1px 0 6px 0;}.q-d{color:#c5cdd8;margin:7px 0 0 0;}"
            + ".quest .bar{margin-top:4px;}"
            + "ul.steps{margin:7px 0 0 0;padding:0;list-style:none;}"
            + "ul.steps li{position:relative;padding:2px 0 2px 16px;color:#9aa4b1;}"
            + "ul.steps li:before{content:'';position:absolute;left:2px;top:7px;width:6px;height:6px;border:1px solid #4b5563;-webkit-border-radius:4px;}"
            + "ul.steps li.done{color:#6b7483;}ul.steps li.done:before{background:#22c55e;border-color:#22c55e;}"
            + "ul.steps li.cur{color:#e8ecf1;}ul.steps li.cur:before{background:#3b82f6;border-color:#3b82f6;-webkit-box-shadow:0 0 5px #3b82f6;}"
            + ".rewards{margin-top:7px;}.rl{font-size:10px;font-weight:bold;letter-spacing:1px;text-transform:uppercase;color:#6b7483;margin-right:4px;}"
            + ".reward{display:inline-block;margin:0 3px 3px 0;padding:1px 8px;font-size:11px;color:#d9c7a8;background:#2f2a22;border:1px solid #4a3f2c;-webkit-border-radius:10px;}"
            + ".q-a{margin-top:9px;}.q-a form{display:inline;}"
            // empty state
            + ".empty{text-align:center;padding:26px 16px 24px 16px;}"
            + ".ring{width:36px;height:36px;margin:0 auto 10px auto;border:2px solid #3a414b;-webkit-border-radius:20px;}"
            + ".ring .dot{width:10px;height:10px;margin:13px auto 0 auto;background:#3b82f6;-webkit-border-radius:6px;-webkit-box-shadow:0 0 10px #3b82f6;}"
            + ".et{font-size:14px;color:#e8ecf1;}.es{color:#9aa4b1;margin-top:3px;}"
            // footer and raw XML
            + "#ft{padding:6px 12px 12px 12px;font-size:10px;color:#4b5563;}#ft a{color:#6b7483;}#ft a:hover{color:#9cc3ff;}#ft a.dev{color:#4b5563;}"
            + ".fr{float:right;color:#3a414b;}"
            + "pre.raw{margin:0;padding:10px;font-family:Consolas,'Courier New',monospace;font-size:10px;color:#9aa4b1;white-space:pre-wrap;word-wrap:break-word;}";
    }

    // ------------------------------------------------------------------ dom helpers

    static Element child(Element e, String name) {
        if (e == null) {
            return null;
        }
        for (Node n = e.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element && (name == null || n.getNodeName().equals(name))) {
                return (Element) n;
            }
        }
        return null;
    }

    static List<Element> children(Element e, String name) {
        List<Element> l = new ArrayList<Element>();
        if (e == null) {
            return l;
        }
        for (Node n = e.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element && (name == null || n.getNodeName().equals(name))) {
                l.add((Element) n);
            }
        }
        return l;
    }

    static String textOfChild(Element e, String name) {
        Element c = child(e, name);
        if (c == null) {
            return null;
        }
        if (c.hasAttribute("Value")) {
            return c.getAttribute("Value");
        }
        return c.getTextContent();
    }

    /** First text found for any of the names, searching the whole tree. */
    static String firstText(Element root, String... names) {
        for (String n : names) {
            String v = findText(root, n);
            if (v != null) {
                return v;
            }
        }
        return "";
    }

    static String findText(Element e, String name) {
        if (e.getNodeName().equals(name) && children(e, null).isEmpty()) {
            return e.hasAttribute("Value") ? e.getAttribute("Value") : e.getTextContent();
        }
        for (Element c : children(e, null)) {
            if (isTemplate(c.getNodeName())) {
                Element od = findElement(c, "ObjectData");
                if (od != null) {
                    String v = findText(od, name);
                    if (v != null) {
                        return v;
                    }
                }
                continue;
            }
            String v = findText(c, name);
            if (v != null) {
                return v;
            }
        }
        return null;
    }

    static int intOf(String s, int d) {
        try {
            return Integer.parseInt(s.trim());
        } catch (Exception e) {
            return d;
        }
    }
}
