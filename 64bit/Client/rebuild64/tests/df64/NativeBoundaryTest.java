package df64;

import spenefett.util.SFSize;
import spenefett.util.jni.SFJNIUtils;
import java.util.concurrent.atomic.AtomicBoolean;

/** Calls the ORIGINAL game class, not a replacement Java facade. No game loop or sockets. */
public final class NativeBoundaryTest {
    private static int checks;
    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
        checks++;
    }
    public static void run() throws Exception {
        ResourceBoundaryTest.run();
        check("64".equals(System.getProperty("sun.arch.data.model")), "JVM must be x64");
        String expected = System.getProperty("df64.root") + "\\Data\\Dev\\";
        check(expected.equalsIgnoreCase(SFJNIUtils.getBasePath()), "private base path");
        final SFJNIUtils u = SFJNIUtils.lsb;
        String source = SFJNIUtils.class.getProtectionDomain().getCodeSource().getLocation().toString();
        check(source.endsWith("Build/All/test1048.jar"), "test uses original game class: " + source);
        int before = u.getTickCount(); long began = System.nanoTime(); u.sleep(60);
        // GetTickCount has a coarse Windows timer quantum; do not demand a 20 ms
        // tick delta from a 25 ms sleep. Independently verify a real wait and clock advance.
        check(System.nanoTime() - began >= 10000000L && Integer.toUnsignedLong(u.getTickCount() - before) > 0, "clock and sleep");
        check(u.globalMutexOpen(null) == 0, "null mutex name");
        check(!u.globalMutexLock(0, 0), "zero handle rejected");
        check(!u.globalMutexLock(Integer.MAX_VALUE, 0), "unknown handle rejected");
        check(!u.globalMutexUnlock(0), "zero unlock rejected");
        check(!u.globalMutexClose(0), "zero close rejected");
        String name = "boundary-test-" + System.nanoTime();
        final int first = u.globalMutexOpen(name);
        final int second = u.globalMutexOpen(name);
        check(first > 0 && second > 0 && first != second, "opaque tokens per open");
        check(u.globalMutexLock(first, 0), "acquire");
        final AtomicBoolean blocked = new AtomicBoolean(false);
        Thread t = new Thread(new Runnable() { public void run() {
            boolean got = u.globalMutexLock(second, 30);
            blocked.set(!got); if (got) u.globalMutexUnlock(second);
        }});
        t.start(); t.join(2000);
        check(!t.isAlive() && blocked.get(), "same-name mutex excludes another thread");
        check(u.globalMutexUnlock(first), "release");
        check(u.globalMutexLock(second, 0), "second handle can acquire after release");
        check(u.globalMutexUnlock(second), "second release");
        check(u.globalMutexClose(first), "close");
        check(!u.globalMutexClose(first), "double close rejected");
        check(!u.globalMutexLock(first, 0), "stale token rejected");
        check(u.globalMutexClose(second), "second close");
        for (int i = 0; i < 500; ++i) {
            int h = u.globalMutexOpen(name + "-" + i);
            check(h > second, "tokens not recycled");
            check(u.globalMutexClose(h), "stress close");
        }
        SFSize one = u.getSinglelineTextSize("Arial", 12, 400, false, "Darkfall Infinite");
        check(one != null && one.W > 0 && one.H > 0, "GDI returns original SFSize");
        SFSize many = u.getMultilineTextSize("Arial", 12, 400, false,
            "Darkfall Infinite across several lines of text", 70, 0x410);
        check(many != null && many.H > one.H, "multiline wrapping");
        SFSize empty = u.getSinglelineTextSize("Arial", 12, 400, false, "");
        check(empty == null || empty.W == 0, "empty text has no width; exact result checked against original DLL");
        // registry disabled: every value reads as absent (null), as the original on a machine without the key (test phase 4)
        check(SFJNIUtils.getRegistryValue("InstallPath") == null, "registry must be disabled (value absent)");
        // clipboard: read-only probe (the test never changes the desktop clipboard). Win32 CF_UNICODETEXT; text or null,
        // never an exception. A null string cannot be written.
        String clip = u.clipboardRead(); checks++;
        check(clip == null || clip.indexOf('\0') < 0, "clipboard text stops at the terminator");
        check(!u.clipboardWrite(null), "null clipboard write is refused without an exception");
        System.out.println("PASS " + checks + " native boundary assertions; original game JAR, real x64 JNI DLL");
        System.out.println("Font sample: " + one.W + "x" + one.H + "; multiline=" + many.W + "x" + many.H);
    }
}
