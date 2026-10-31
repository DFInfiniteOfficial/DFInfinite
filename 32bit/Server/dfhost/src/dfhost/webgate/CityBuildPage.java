package dfhost.webgate;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import dfhost.holdings.CityBuildRanks;

/**
 * [city build rights 2026-10-23, notes/clans_impl.md 10, notes/holdings_impl.md 9] The clan page "City building"
 * (Territory group, local request WebGateRequest=901, answered by ClanWebHost itself - the game's WebGate has no such
 * page): who may build / upgrade in the clan's cities and hamlets, and for the leader a form to change the minimum rank.
 *
 * Authority comes from the game's own WebGate handlers, asked with the viewer's session key (the same 261 path as every
 * page), never from the browser:
 *   13 Members  (lrt: refuses unless ClanID is the viewer's own clan)  -> membership + every member's rank
 *   37 Overview (cpr)                                                   -> the clan name (the store key)
 *   15 Ranks    (dce: RanksNode lists the ranks the viewer may assign; only a Supreme General's list contains rank 10)
 *                                                                       -> is the viewer the leader
 * fin drops a request that follows the previous one of the same address within 0.1 s, so the three are spaced.
 * The setting itself: dfhost.holdings.CityBuildRanks (the same file the GameLogic reads; the GL sees a change within ~1 s).
 */
final class CityBuildPage {
    static final int REQ = 901;
    static final long GAP_MS = 250;

    private CityBuildPage() {
    }

    static final class Info {
        boolean member, leader, answered = true;
        String clanName, leaderName, error;
        final List<String[]> members = new ArrayList<String[]>();   // {name, rank name, rank index}
    }

    static String render(ClanWebHost h, CityBuildRanks store, String remote, String path, Map<String, String> params) throws Exception {
        Map<String, String> ctx = new LinkedHashMap<String, String>(params);
        String clanId = ctx.get("ClanID");
        String msg = null, tone = "info";
        Info in = clanId == null ? null : ask(h, remote, path, ctx, clanId);
        String want = ctx.get("BuildRank");
        if (in != null && in.answered && in.member && want != null) {
            int r = CityBuildRanks.parse(want);
            if (!in.leader) {
                msg = "Only the clan leader (Supreme General) can change who may build.";
                tone = "err";
            } else if (r < 0) {
                msg = "Unknown rank '" + want + "'.";
                tone = "err";
            } else if (in.clanName == null) {
                msg = "The clan's name could not be read - nothing was changed.";
                tone = "err";
            } else {
                int old = store.set(in.clanName, r, (in.leaderName == null ? "leader" : in.leaderName) + " (web)");
                msg = "Saved: " + CityBuildRanks.describe(r) + " may now build and upgrade in " + in.clanName + "'s cities (was: "
                        + CityBuildRanks.describe(old) + ").";
                tone = "ok";
                h.log("clanweb: city building rank of '" + in.clanName + "' " + CityBuildRanks.name(old) + " -> " + CityBuildRanks.name(r) + " by "
                        + in.leaderName + " from " + remote);
            }
        }
        return html(ctx, clanId, in, store, msg, tone);
    }

    static Info ask(ClanWebHost h, String remote, String path, Map<String, String> ctx, String clanId) throws Exception {
        Info in = new Info();
        Document members = sub(h, remote, path, ctx, clanId, 13);
        Document overview = members == null ? null : sub(h, remote, path, ctx, clanId, 37);
        Document ranks = overview == null ? null : sub(h, remote, path, ctx, clanId, 15);
        if (members == null || overview == null || ranks == null) {
            in.answered = false;
            in.error = "The clan server did not answer.";
            return in;
        }
        for (Element p : all(members.getDocumentElement(), "Player")) {
            String name = text(p, "FullName"), rank = text(p, "RankName");
            if (name == null) continue;
            int idx = CityBuildRanks.parse(rank);
            in.members.add(new String[]{name, rank == null ? "?" : rank, String.valueOf(idx)});
        }
        in.member = !in.members.isEmpty();
        if (!in.member) {
            Element res = first(members.getDocumentElement(), "Message");
            in.error = res != null ? res.getTextContent().trim() : "You are not a member of this clan.";
        }
        Element node = first(overview.getDocumentElement(), "OverviewNode");
        if (node != null) {
            in.clanName = text(node, "ClanName");
            Element p = first(node, "Player");
            if (p != null) in.leaderName = text(p, "FullName");
        }
        Element rn = first(ranks.getDocumentElement(), "RanksNode");
        if (rn != null) {
            for (Element r : all(rn, "RankIndex")) {
                if (String.valueOf(CityBuildRanks.SUPREME_GENERAL).equals(r.getTextContent().trim())) in.leader = true;
            }
        }
        return in;
    }

    static Document sub(ClanWebHost h, String remote, String path, Map<String, String> ctx, String clanId, int req) throws Exception {
        Map<String, String> q = new LinkedHashMap<String, String>();
        q.put("CharacterKey", ctx.get("CharacterKey"));
        q.put("RequestOwner", "QETUO");
        q.put("WebGateRequest", String.valueOf(req));
        q.put("ClanID", clanId);
        Thread.sleep(GAP_MS);
        String reply = h.ask(remote, path, q);
        String xml = ClanWebHost.unwrap(reply);
        h.log("clanweb: " + remote + " city building page: request " + req + " -> " + (reply == null ? "TIMEOUT" : xml.length() + " chars"));
        return xml == null ? null : ClanWebHost.parse(xml);
    }

    static String html(Map<String, String> ctx, String clanId, Info in, CityBuildRanks store, String msg, String tone) {
        StringBuilder b = new StringBuilder(8192);
        b.append(ClanHtml.head("Clans - City building", null)).append(ClanHtml.header("CLANS")).append(ClanHtml.nav(ctx, clanId, REQ));
        b.append("<div id='main'>").append(ClanHtml.pageHead(ClanHtml.crumb(ctx, REQ), "City building"));
        if (msg != null) b.append(ClanHtml.banner(tone, msg));
        if (clanId == null) {
            b.append(ClanHtml.banner("info", "Open this page from your clan's pages (Clans > Territory > City building)."));
            return b.append("</div>").append(ClanHtml.foot()).toString();
        }
        if (!in.answered || !in.member) {
            b.append(ClanHtml.banner("err", in.error == null ? "Only members of this clan can see its building rule." : in.error));
            return b.append("</div>").append(ClanHtml.foot()).toString();
        }
        String clan = in.clanName == null ? "your clan" : in.clanName;
        int min = store.minRank(in.clanName);
        boolean dflt = !store.isSet(in.clanName);
        StringBuilder rule = new StringBuilder();
        rule.append("<p>In <b>").append(ClanHtml.h(clan)).append("</b>, <b>").append(ClanHtml.h(CityBuildRanks.describe(min)))
                .append("</b> may build, upgrade, downgrade and destroy structures in the clan's cities and hamlets (the City Builder at the clan stone).")
                .append(" The leader can always build, and so can a city's mayor.</p>");
        rule.append("<p>Every other member can open the City Builder and look, but not build.</p>");
        if (dflt) rule.append("<p class='hint'>This is the default: the game's officer rank (Lieutenant). In the original game only Generals could build.</p>");
        b.append(ClanHtml.card("Who can build", rule.toString(), dflt ? "default" : null));
        if (in.leader) {
            StringBuilder f = new StringBuilder();
            f.append(ClanHtml.formOpen(ctx, REQ, clanId));
            StringBuilder sel = new StringBuilder("<select name='BuildRank'>");
            for (int r = CityBuildRanks.RECRUIT; r <= CityBuildRanks.SUPREME_GENERAL; r++) {
                sel.append("<option value='").append(r).append("'").append(r == min ? " selected='selected'" : "").append(">")
                        .append(ClanHtml.h(r == CityBuildRanks.SUPREME_GENERAL ? "Only the leader" : CityBuildRanks.name(r) + " and above"))
                        .append("</option>");
            }
            sel.append("</select>");
            f.append(ClanHtml.field("Minimum rank to build", sel.toString()));
            f.append("<input type='submit' class='btn' value='Save'/></form>");
            f.append("<p class='hint'>Takes effect at once (a member with the City Builder open sees it when he opens it again). In game: <code>!citybuild rank Sergeant</code> in any chat; <code>!citybuild</code> shows the rule. Promote members on the Ranks page.</p>");
            b.append(ClanHtml.card("Change it (leader)", f.toString(), null));
        } else {
            b.append(ClanHtml.card("Change it", "<p>Only the clan leader (Supreme General) can change this. Ask the leader to promote you on the Ranks page, or to lower the rank here.</p>", null));
        }
        StringBuilder t = new StringBuilder(ClanHtml.tableOpen(new String[]{"Member", "Rank", "Can build"}, new boolean[]{false, false, false}));
        int i = 0;
        for (String[] m : in.members) {
            int r = Integer.parseInt(m[2]);
            boolean can = store.canBuild(in.clanName, r);
            t.append(ClanHtml.tr(i, in.members.size())).append("<td>").append(ClanHtml.h(m[0])).append("</td><td>").append(ClanHtml.h(m[1]))
                    .append("</td><td>").append(can ? "<span class='tag yes'>Yes</span>" : "<span class='tag no'>View only</span>").append("</td></tr>");
            i++;
        }
        t.append("</table>");
        b.append(ClanHtml.card("Members", t.toString(), String.valueOf(in.members.size()), true));
        return b.append("</div>").append(ClanHtml.foot()).toString();
    }

    // ------------------------------------------------------------------ tiny DOM helpers

    static List<Element> all(Element root, String name) {
        List<Element> out = new ArrayList<Element>();
        if (root == null) return out;
        NodeList l = root.getElementsByTagName(name);
        for (int i = 0; i < l.getLength(); i++) out.add((Element) l.item(i));
        return out;
    }

    static Element first(Element root, String name) {
        List<Element> l = all(root, name);
        return l.isEmpty() ? null : l.get(0);
    }

    static String text(Element e, String child) {
        for (Node n = e.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element && n.getNodeName().equals(child)) return n.getTextContent().trim();
        }
        Element d = first(e, child);
        return d == null ? null : d.getTextContent().trim();
    }
}
