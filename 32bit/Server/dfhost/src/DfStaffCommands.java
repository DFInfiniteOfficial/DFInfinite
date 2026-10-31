/*
 * [slash commands 2026-10-23, notes/chat_commands.md] Staff commands the game lacks, registered by DfChatCommands:
 *   /give <item[:qty][;item2[:qty]]> <First Last> [--all]   (GM)  creates items in ANOTHER player's backpack - the same item creation as the
 *        game's /equip (beo's own method behind the 16644 "equip" message, fve expands a name into items) but aimed at the target. Item names with
 *        spaces go in quotes. A CATEGORY (a resource-tree node with children, or "*name") is refused unless --all, so a typo cannot hand out a
 *        whole subtree; quantity 1..1000.
 *   /unstuck <First Last>                                   (Support) unsticks another player through fall rescue's unstuck path (DfFallRescue).
 *        The client sends it as the hidden line "!gmunstuck <name>"; "/unstuck" without a name is the player's own "!unstuck" (fall rescue's relay).
 */
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

final class DfStaffCommands {
    private DfStaffCommands() {
    }

    static final String[] GIVE_DETAILS = {
            "/give r_Hellraiser Jane Doe             one item into Jane Doe's backpack",
            "/give \"r_Figurine Bluetail Runner:2\" Jane Doe   quantity 2; quote names with spaces",
            "/give r_Gold:5000 Jane Doe              gold is an item with a quantity",
            "Category names (a group of many items) are refused unless you add --all. Quantity 1..1000."};

    static final String[] UNSTUCK_DETAILS = {
            "/unstuck First Last   moves a stuck / fallen player to a safe spot (fall rescue's unstuck; its cooldown applies)",
            "/unstuck              (no name) is the player's own command"};

    // ------------------------------------------------------------------ /give

    static void give(DfChatCommands.Ctx c) throws Exception {
        String rest = c.line.replaceFirst("^[!/]?[A-Za-z]+\\s*", "");
        boolean all = false;
        if (rest.matches(".*(^|\\s)--all(\\s|$).*")) {
            all = true;
            rest = rest.replaceAll("(^|\\s)--all(?=\\s|$)", " ").trim();
        }
        String spec, who;
        if (rest.length() > 0 && (rest.charAt(0) == '"' || rest.charAt(0) == '\'')) {
            int end = rest.indexOf(rest.charAt(0), 1);
            if (end < 0) {
                usage(c);
                return;
            }
            spec = rest.substring(1, end).trim();
            who = rest.substring(end + 1).trim();
        } else {
            int sp = rest.indexOf(' ');
            spec = sp < 0 ? rest : rest.substring(0, sp);
            who = sp < 0 ? "" : rest.substring(sp + 1).trim();
        }
        who = who.replaceAll("^[\"']+|[\"']+$", "").trim();
        if (spec.length() == 0 || who.length() == 0) {
            usage(c);
            return;
        }
        jis target = DfChatCommands.norm(who).equalsIgnoreCase(DfChatCommands.norm(c.pso.kQ())) ? c.pso : DfChatCommands.findPlayer(who);
        if (target == null) {
            c.error("No player '" + (who.length() > 40 ? who.substring(0, 40) : who) + "' is online on this server node (spell the name as First Last).");
            return;
        }
        beo body = DfChatCommands.body(target);
        if (body == null) {
            c.error(target.kQ() + " is not in the world right now.");
            return;
        }
        dux tree = hsj.bvJ();
        fve expander = new fve();
        List items = new ArrayList();
        StringBuilder done = new StringBuilder();
        String[] parts = spec.split(";");
        for (int i = 0; i < parts.length; i++) {
            String p = parts[i].trim();
            if (p.length() == 0) continue;
            int colon = p.lastIndexOf(':');
            int qty = 1;
            String name = p;
            if (colon > 0) {
                try {
                    qty = Integer.parseInt(p.substring(colon + 1).trim());
                    name = p.substring(0, colon).trim();
                } catch (NumberFormatException e) {
                    c.error("'" + p.substring(colon + 1) + "' is not a quantity (1..1000) in '" + p + "'.");
                    return;
                }
            }
            if (qty < 1 || qty > 1000) {
                c.error("Quantity must be 1..1000 (got " + qty + " for '" + name + "').");
                return;
            }
            if (name.startsWith("*")) {   // a partial name: every item whose name contains it
                if (!all) {
                    c.error("'" + name + "' is a whole group of items; add --all if you really mean it.");
                    return;
                }
                expander.b(name.substring(1), qty, items);
                done.append(done.length() > 0 ? ", " : "").append(qty).append(" x ").append(name).append(" (group)");
                continue;
            }
            int type = tree.getType(name);
            if (type <= 0) {
                c.error("There is no item called '" + name + "' (item names look like r_Hellraiser; quote names with spaces).");
                return;
            }
            fcv node = tree.pi(type);
            boolean category = node != null && tree.d(node) != null;
            if (category && !all) {
                c.error("'" + name + "' is a category (many items), not one item. Add --all to give the whole group, or name one item.");
                return;
            }
            expander.a(type, qty, false, items);
            done.append(done.length() > 0 ? ", " : "").append(qty).append(" x ").append(name).append(category ? " (category)" : "");
        }
        if (items.isEmpty()) {
            c.error("Nothing to give: '" + spec + "' produced no items.");
            return;
        }
        ft[] list = new ft[items.size()];
        items.toArray(list);
        Method m = createMethod(body);
        if (m == null) {
            c.error("Cannot find the game's item creation on this server (internal).");
            return;
        }
        m.setAccessible(true);
        m.invoke(body, new Object[] {body.getGUID(), list, Boolean.FALSE, Boolean.FALSE});
        c.say("Gave " + done + " to " + target.kQ() + " (" + list.length + " item stack" + (list.length == 1 ? "" : "s") + " in the backpack).");
        if (target != c.pso) DfChatCommands.say(target, c.pso.kQ() + " gave you " + done + ".", false);
        DfChatCommands.audit("/give " + spec + (all ? " --all" : "") + " by " + c.pso.kQ() + " (level " + c.level + ", M=" + c.pso.getGUID().getObjectSpaceGUID()
                + ") to " + target.kQ() + " (M=" + target.getGUID().getObjectSpaceGUID() + "): " + done);
    }

    /** beo's private method behind the 16644 equip message: (SFGUID container, ft[] items, boolean, boolean); container = the player object = backpack */
    static Method createMethod(beo body) {
        Method[] ms = beo.class.getDeclaredMethods();
        for (int i = 0; i < ms.length; i++) {
            Class[] pt = ms[i].getParameterTypes();
            if (pt.length == 4 && pt[0] == spenefett.util.SFGUID.class && pt[1] == ft[].class && pt[2] == boolean.class && pt[3] == boolean.class) return ms[i];
        }
        return null;
    }

    static void usage(DfChatCommands.Ctx c) {
        c.error("Usage: /give <item[:qty]> <First Last>   (quote an item name with spaces; see /gmhelp give)");
    }

    // ------------------------------------------------------------------ /unstuck <name> (hidden name: gmunstuck)

    static void unstuck(DfChatCommands.Ctx c) {
        String who = c.rest(0);
        if (who.length() == 0) {
            c.error("Usage: /unstuck <First Last>   (without a name it unsticks yourself)");
            return;
        }
        if (!DfChatCommands.exists("DfFallRescue")) {
            c.error("Unstick is not installed on this server.");
            return;
        }
        jis target = DfChatCommands.findPlayer(who);
        if (target == null) {
            c.error("No player '" + (who.length() > 40 ? who.substring(0, 40) : who) + "' is online on this server node (spell the name as First Last).");
            return;
        }
        beo body = DfChatCommands.body(target);
        if (body == null) {
            c.error(target.kQ() + " is not in the world right now.");
            return;
        }
        cgs g = (cgs) body.getMessageDelegator().a(4617, c.pso.getGUID(), body.getGUID());
        g.SkillType = DfFallRescue.CODE_UNSTUCK;
        String r = DfFallRescue.handle(g);
        c.say("Unstick requested for " + target.kQ() + ".");
        DfChatCommands.audit("/unstuck " + target.kQ() + " by " + c.pso.kQ() + " (level " + c.level + "): " + r);
    }
}
