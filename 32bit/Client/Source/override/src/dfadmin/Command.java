package dfadmin;

/** One chat command as the proxy registers it (see CommandTable, generated). Java 6 source level. */
public final class Command {
    public final String word;        // what the player types after the slash, e.g. "spawn_monster"
    public final String category;    // window tab
    public final String level;       // SFPlayerAccessLevelType constant name the proxy gates on
    public final String proxy;       // obfuscated proxy class (hba, dra, ...)
    public final String proxyName;   // original proxy class name where known
    public final String desc;
    public final Param[] params;

    public Command(String word, String category, String level, String proxy, String proxyName, String desc, Param[] params) {
        this.word = word;
        this.category = category;
        this.level = level;
        this.proxy = proxy;
        this.proxyName = proxyName;
        this.desc = desc;
        this.params = params;
    }

    /** ordinal of the gate level in SFPlayerAccessLevelType (PLAYER=0 ... ADMIN=16, TRAINEE=17 ... MASTER=22). */
    public int levelOrdinal() {
        return AccessLevels.ordinal(level);
    }

    public String toString() {
        return word;
    }
}
