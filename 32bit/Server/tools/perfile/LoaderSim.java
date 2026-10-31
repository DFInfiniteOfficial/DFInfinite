// Headless simulation of the standalone client's inner-JVM class loading, to decide how an override class
// can reach the game WITHOUT starting the game. SimNativeLoader copies com.aventurine.loader.NativeClassLoader
// (Source/java_loader) line for line, except that the native loadClassBytes(name) - which decrypts
// data/dev/dfdata/classes/<name>.class - is replaced by reading the same class from test1048.jar (the jar is
// byte-identical to the decrypted classes, see notes/content_layout.md).
//
// Run as the system class loader, exactly like the game:
//   java -Djava.system.class.loader=SimNativeLoader -Dsim.jar=<test1048.jar> [-Dsim.disabled=euz,..]
//        [-Dsim.disableAll=true] [-Dsim.overrideDir=<dir>] -cp <this dir>;<inner class path...> LoaderSim euz
// Prints where the class and its superclass came from and whether the game's view of the superclass is the
// same Class object (if not, the game would fail with a LinkageError / ClassCastException).
import java.io.*;
import java.util.*;
import java.util.zip.*;

public class LoaderSim {
    public static void main(String[] a) throws Exception {
        ClassLoader sys = ClassLoader.getSystemClassLoader();
        System.out.println("system loader = " + sys.getClass().getName());
        String name = a[0];
        try {
            Class<?> c = Class.forName(name, false, sys);
            Class<?> sup = c.getSuperclass();
            Class<?> gameSup = Class.forName(sup.getName(), false, sys);
            System.out.println(name + " defined by " + c.getClassLoader().getClass().getSimpleName() + " from " + where(c));
            System.out.println("superclass " + sup.getName() + " defined by " + sup.getClassLoader().getClass().getSimpleName());
            System.out.println("game sees  " + gameSup.getName() + " defined by " + gameSup.getClassLoader().getClass().getSimpleName());
            System.out.println(sup == gameSup ? "RESULT: consistent - the override joins the game's class namespace"
                                              : "RESULT: SPLIT - two copies of " + sup.getName() + "; the game would hit a LinkageError/ClassCastException");
        } catch (Throwable e) {
            System.out.println("RESULT: FAILED to load " + name + ": " + e);
        }
    }

    static String where(Class<?> c) {
        java.security.CodeSource cs = c.getProtectionDomain().getCodeSource();
        return cs == null ? "(defined from bytes)" : String.valueOf(cs.getLocation());
    }
}
