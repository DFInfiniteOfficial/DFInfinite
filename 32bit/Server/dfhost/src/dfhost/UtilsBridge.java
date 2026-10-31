package dfhost;

import java.util.concurrent.atomic.AtomicInteger;

import spenefett.util.SFSize;

/** Pure-Java replacement for sfjniutils.dll (spenefett.util.jni.SFJNIUtils natives). */
public final class UtilsBridge {
    private UtilsBridge() {}
    private static final AtomicInteger mutexIds = new AtomicInteger(100);
    private static final long t0 = System.nanoTime();

    public static String getDFBasePath(Object self) { return System.getProperty("dfhost.basePath", dfhost.Home.win("data\\dev")); }
    public static String getDFRegistryValue(Object self, String key) { return null; }
    public static void sleep(Object self, int ms) { try { Thread.sleep(Math.max(0, ms)); } catch (InterruptedException ignored) { } }
    public static SFSize getSinglelineTextSize(Object self, String text, int a, int b, boolean c, String font) { return null; }
    public static SFSize getMultilineTextSize(Object self, String text, int a, int b, boolean c, String font, int d, int e) { return null; }
    public static String clipboardRead(Object self) { return ""; }
    public static boolean clipboardWrite(Object self, String s) { return true; }
    public static int getTickCount(Object self) { return (int) ((System.nanoTime() - t0) / 1000000L); }
    public static int globalMutexOpen(Object self, String name) { return mutexIds.incrementAndGet(); }
    public static boolean globalMutexClose(Object self, int id) { return true; }
    public static boolean globalMutexLock(Object self, int id, int timeoutMs) { return true; }
    public static boolean globalMutexUnlock(Object self, int id) { return true; }
}
