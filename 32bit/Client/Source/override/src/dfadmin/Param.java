package dfadmin;

/** One command parameter (aan in the jar): name, SFChatCommandParameter$TYPE name, optional flag, description. */
public final class Param {
    public static final String BOOLEAN = "BOOLEAN";
    public static final String INTEGER = "INTEGER";
    public static final String DOUBLE = "DOUBLE";
    public static final String FLOAT = "FLOAT";
    public static final String STRING = "STRING";
    public static final String SINGLE_STRING = "SINGLE_STRING";

    public final String name;
    public final String type;
    public final boolean optional;
    public final String desc;

    public Param(String name, String type, boolean optional, String desc) {
        this.name = name;
        this.type = type;
        this.optional = optional;
        this.desc = desc;
    }

    public boolean isBoolean() {
        return BOOLEAN.equals(type);
    }

    public boolean isNumeric() {
        return INTEGER.equals(type) || FLOAT.equals(type) || DOUBLE.equals(type);
    }

    /** Which resource picker fits this parameter: "monster", "resource", "skill" or null. */
    public String pickerKind() {
        String n = name.toLowerCase();
        if (n.indexOf("monster") >= 0) return "monster";
        if (n.indexOf("skill_name") >= 0 || n.equals("skill")) return "skill";
        if (n.indexOf("resource") >= 0 || n.indexOf("item_name") >= 0 || n.equals("item") || n.indexOf("equipment") >= 0) return "resource";
        return null;
    }

    /** A pre-filled value for the edit field / check box. */
    public String defaultValue() {
        String n = name.toLowerCase();
        if (isBoolean()) {
            if (n.equals("config_value") || n.equals("godmode") || n.equals("invisible") || n.equals("enabled")
                    || n.equals("value") || n.equals("enable") || n.equals("on")) return "true";
            return "false";
        }
        if (n.indexOf("monster") >= 0) return "r_Goblin Scout";
        if (n.equals("skill_level")) return "100";
        if (n.equals("duration")) return "10";
        if (n.equals("magnitude")) return "1";
        if (n.equals("quantity") || n.equals("amount") || n.equals("count")) return "1";
        if (isNumeric() && !optional) return "1";
        return "";
    }
}
