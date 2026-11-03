package dfadmin;

/**
 * Our server's own commands as the admin window sends them - in ONE table, because they are moving from the "!" chat
 * form to slash commands (Source/notes/chat_commands.md; the !commands agent). A name starting with "/" is sent as a
 * chat command (the slash-less line), anything else as a chat line (say '...'), exactly as a typed line would go.
 * Switch a form by editing the string here; nothing else in the window names these commands.
 */
public final class ServerCommands {
    private ServerCommands() {}

    /** all seven attributes: <value> | max | min | show, then optionally "First Last" (another player) */
    public static String ATTRIBUTES = "/attributes";
    /** the list of the server's own commands */
    public static String HELP = "/gmhelp";
    /** give an item to another player: /give <item[:qty]> <First Last>  (item in quotes if it has spaces; --all allows category names) */
    public static String GIVE = "/give";
    /** unstick another player (Support and above): /unstuck <First Last>; without a name it is the player's own */
    public static String UNSTUCK = "/unstuck";
    /** [staff badge 2026-11-01] your own staff shield badge: /badge [on|off] (GM and Admin characters; no argument = the current state) */
    public static String BADGE = "/badge";
    /** staff tool: another clan's city building rule: /gmcitybuild rank <rank> clan <Clan Name> (clan players use /citybuild) */
    public static String CITYBUILD_STAFF = "/gmcitybuild";

    /** the line to hand to DfAdminHook.send for name + args */
    public static String line(String name, String args) {
        String a = args == null ? "" : args.trim();
        String full = a.length() == 0 ? name : name + " " + a;
        if (name.startsWith("/")) return full.substring(1);
        return TaskLines.chat(full);
    }
}
