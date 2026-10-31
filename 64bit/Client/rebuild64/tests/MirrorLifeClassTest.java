// Cold class check for the mirror_life bridge (no game start): with -Xverify:all, the patched fr, the jar's mesh object
// classes that extend it (igg animated, biw assembled) and DfMirrorLife load, link and verify against test1048.jar; fr
// declares the doTick override; the bridge is off without DF64_UNITY_MIRROR=1. Arg: a substring of fr's expected location.
public class MirrorLifeClassTest {
    public static void main(String[] args) throws Exception {
        int failures = 0;
        ClassLoader l = MirrorLifeClassTest.class.getClassLoader();
        for (String n : new String[]{"fr", "DfMirrorLife", "biw", "igg"}) {
            Class<?> c = Class.forName(n, true, l);
            System.out.println("PASS loaded+verified " + n + " from " + c.getProtectionDomain().getCodeSource().getLocation());
        }
        Class<?> fr = Class.forName("fr", false, l);
        String where = fr.getProtectionDomain().getCodeSource().getLocation().toString().replace('\\', '/').toLowerCase();
        if (args.length > 0 && !where.contains(args[0].replace('\\', '/').toLowerCase())) { System.out.println("FAIL fr loaded from " + where); ++failures; }
        fr.getDeclaredMethod("doTick", spenefett.util.SFGameTime.class);
        System.out.println("PASS fr declares doTick(SFGameTime)");
        java.lang.reflect.Field on = Class.forName("DfMirrorLife").getDeclaredField("ON");
        on.setAccessible(true);
        boolean expected = "1".equals(System.getenv("DF64_UNITY_MIRROR"));
        if (on.getBoolean(null) != expected) { System.out.println("FAIL DfMirrorLife.ON " + on.getBoolean(null)); ++failures; } else System.out.println("PASS DfMirrorLife.ON == " + expected);
        System.out.println(failures == 0 ? "mirror life class test: all passed" : "mirror life class test: " + failures + " FAILED");
        System.exit(failures == 0 ? 0 : 1);
    }
}
