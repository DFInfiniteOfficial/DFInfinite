public class ArenaUiCheck {
    public static void main(String[] a) throws Exception {
        Class.forName("gty", true, ArenaUiCheck.class.getClassLoader());
        Class.forName("em", true, ArenaUiCheck.class.getClassLoader());
        Class<?> s = Class.forName("DfUiSlash");
        java.lang.reflect.Method bang = s.getDeclaredMethod("bang", String.class, int.class);
        bang.setAccessible(true);
        Object b0 = bang.invoke(null, "arena join blue", 0), r0 = bang.invoke(null, "ready", 0), u0 = bang.invoke(null, "unstuck", 0);
        Class<?> u = Class.forName("DfUiArena");
        boolean seen0 = u.getField("seen").getBoolean(null);
        u.getMethod("onLine", String.class).invoke(null, "out");
        boolean seen1 = u.getField("seen").getBoolean(null);
        u.getMethod("onLine", String.class).invoke(null, "in");
        boolean in1 = u.getField("in").getBoolean(null);
        u.getMethod("onLine", String.class).invoke(null, "out");
        boolean in2 = u.getField("in").getBoolean(null);
        Object b1 = bang.invoke(null, "arena join blue", 0), r1 = bang.invoke(null, "ready", 0);
        String m = (String) u.getMethod("machine", String.class).invoke(null, "[arena] result blue Blue team wins");
        Class.forName("DfUiArenaRules", true, ArenaUiCheck.class.getClassLoader());
        boolean ok = b0 == null && r0 == null && "!unstuck".equals(u0) && !seen0 && seen1 && in1 && !in2
                && "!arena join blue".equals(b1) && "!ready".equals(r1) && "result blue Blue team wins".equals(m);
        System.out.println((ok ? "UI CHECK OK" : "UI CHECK FAILED") + ": before an [arena] line /arena -> " + b0 + ", /ready -> " + r0
                + ", /unstuck -> " + u0 + "; seen " + seen0 + " -> " + seen1 + "; in " + in1 + " -> " + in2 + "; after: " + b1 + ", " + r1 + "; machine '" + m + "'");
        System.exit(ok ? 0 : 1);
    }
}
