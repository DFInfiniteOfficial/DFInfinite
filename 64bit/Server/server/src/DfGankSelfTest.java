import java.io.File;
import java.lang.reflect.Method;

/*
 * [gank timer 2026-10-22, notes/gank_mode.md] Unit test of the knocked-down timers (test only, no game running):
 *   1. DfGank defaults / clamping (release always before the automatic death, never <= 0)
 *   2. gdt (the server override) returns DfGank's durations for functions 3 (long) and 4 (short timer)
 *   3. GankPatch turns the jar's hnd into the patched hnd (exactly one site), is idempotent, and the patched class
 *      passes the JVM verifier (loaded + linked through its own class loader in front of the jar)
 *   java -cp "classes;test1048.jar" [-Ddfhost.gank.seconds=..] DfGankSelfTest <test1048.jar>
 */
public final class DfGankSelfTest {
    static int pass, fail;

    static void check(boolean ok, String what) {
        if (ok) pass++; else fail++;
        System.out.println((ok ? "  ok   " : "  FAIL ") + what);
    }

    public static void main(String[] args) throws Exception {
        String jar = args.length > 0 ? args[0] : dfhost.Home.path("Build/All/test1048.jar");
        boolean defaults = System.getProperty("dfhost.gank.seconds") == null && System.getProperty("dfhost.gank.releaseSeconds") == null;
        System.out.println("1. DfGank");
        if (defaults) {
            check(DfGank.SECONDS == 300.0, "default duration 300 s (was " + DfGank.SECONDS + ")");
            check(DfGank.SHORT_SECONDS == 15.0, "default short-timer duration 15 s");
            check(DfGank.RELEASE_SECONDS == 3.0, "default release delay 3 s");
            check(DfGank.releaseAt(1000.0, 300.0) == 1003.0, "releaseAt(1000, 300) = 1003");
        } else {
            System.out.println("  (properties set: " + DfGank.SECONDS + " / " + DfGank.RELEASE_SECONDS + ")");
        }
        check(DfGank.releaseDelay(3.0, 30.0) == 3.0, "3 s release with a 30 s timer stays 3 s");
        check(DfGank.releaseDelay(30.0, 15.0) == 14.5, "30 s release with a 15 s timer -> 14.5 s (before the death)");
        check(DfGank.releaseDelay(30.0, 0.8) == 0.4, "duration 0.8 s -> release at half (0.4 s)");
        check(DfGank.releaseDelay(0.0, 30.0) == 0.1, "0 s release -> 0.1 s (client asserts hui > 0)");
        check(DfGank.releaseDelay(30.0, 120.0) == 30.0, "game values 30 / 120 unchanged");
        check(DfGank.dbl("dfhost.gank.nonexistent", 7.0, 1.0, 9.0) == 7.0, "missing property -> default");
        System.setProperty("dfhost.gank.testbad", "abc");
        check(DfGank.dbl("dfhost.gank.testbad", 7.0, 1.0, 9.0) == 7.0, "garbage property -> default");
        System.setProperty("dfhost.gank.testbad", "99");
        check(DfGank.dbl("dfhost.gank.testbad", 7.0, 1.0, 9.0) == 7.0, "out-of-range property -> default");

        System.out.println("2. gdt override");
        try {
            check(gdt.vF(3) == (float)DfGank.SECONDS, "gdt.vF(3) (gank timer) = " + gdt.vF(3));
            check(gdt.vF(4) == (float)DfGank.SHORT_SECONDS, "gdt.vF(4) (short gank timer) = " + gdt.vF(4));
            check(gdt.vF(1) == 10.0f, "gdt.vF(1) unchanged = 10");
            check(gdt.class.getProtectionDomain().getCodeSource().getLocation().toString().indexOf("test1048") < 0,
                "gdt comes from our classes, not the jar (" + gdt.class.getProtectionDomain().getCodeSource().getLocation() + ")");
        } catch (Throwable t) {
            check(false, "gdt: " + t);
        }

        System.out.println("3. GankPatch on hnd");
        Class<?> gp = Class.forName("dfhost.tools.GankPatch");
        Method read = gp.getDeclaredMethod("readFromJar", File.class, String.class);
        read.setAccessible(true);
        Method patch = gp.getDeclaredMethod("patch", byte[].class);
        patch.setAccessible(true);
        Method analyse = gp.getDeclaredMethod("analyse", byte[].class);
        analyse.setAccessible(true);
        byte[] orig = (byte[])read.invoke(null, new File(jar), "hnd.class");
        Object r0 = analyse.invoke(null, orig);
        check("original".equals(state(r0)), "jar hnd.D(D)V has the original 30.0 site (" + state(r0) + ")");
        final byte[] out = (byte[])patch.invoke(null, orig);
        Object r1 = analyse.invoke(null, out);
        check("patched".equals(state(r1)), "patched hnd: " + state(r1));
        check(out.length == orig.length + 42, "the class grew only by the 6 new constants, 42 bytes (" + orig.length + " -> " + out.length + ")");
        byte[] again = (byte[])patch.invoke(null, out);
        check(again == out, "patching a patched class is a no-op");
        int diff = 0;
        // the code bytes differ in exactly the 4 bytes of the site (after the inserted constants)
        int add = out.length - orig.length;
        int cpEnd = ((Integer)field(r0, "cpEnd")).intValue();
        for (int i = 0; i < orig.length; i++) {
            int j = i < cpEnd ? i : i + add;
            if (i == 8 || i == 9) continue;
            if (orig[i] != out[j]) diff++;
        }
        check(diff == 4, "exactly 4 bytes changed outside the constant pool count (" + diff + ")");
        // verify: define the patched hnd in a loader that asks the normal class path for everything else
        try {
            ClassLoader app = DfGankSelfTest.class.getClassLoader();
            ClassLoader l = new ClassLoader(app) {
                protected synchronized Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
                    if (name.equals("hnd")) {
                        Class<?> c = findLoadedClass(name);
                        if (c == null) c = defineClass(name, out, 0, out.length);
                        if (resolve) resolveClass(c);
                        return c;
                    }
                    return super.loadClass(name, resolve);
                }
            };
            Class<?> h = Class.forName("hnd", false, l);
            Method m = h.getDeclaredMethod("D", double.class);
            check(m != null && h.getClassLoader() == l, "patched hnd defined; D(double) present");
            try {
                Class.forName("hnd", true, l);   // links (verifies) and runs the static initializer
                check(true, "patched hnd passed the verifier and initialised");
            } catch (VerifyError e) {
                check(false, "VerifyError: " + e);
            } catch (Throwable t) {
                // anything other than a VerifyError happens after verification (static init needs a game)
                check(!(t instanceof LinkageError) || t instanceof ExceptionInInitializerError || t instanceof NoClassDefFoundError,
                    "patched hnd passed the verifier (static init: " + t + ")");
            }
        } catch (Throwable t) {
            check(false, "loading the patched hnd: " + t);
        }
        System.out.println("DfGankSelfTest: " + pass + " passed, " + fail + " failed");
        System.exit(fail == 0 ? 0 : 1);
    }

    static String state(Object r) throws Exception {
        return (String)field(r, "state");
    }

    static Object field(Object r, String n) throws Exception {
        java.lang.reflect.Field f = r.getClass().getDeclaredField(n);
        f.setAccessible(true);
        return f.get(r);
    }
}
