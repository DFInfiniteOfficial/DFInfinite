import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
/** Cold-load/verify the actual compiled compatibility class without initializing the GUI/native engine. */
public final class ReleaseRouterClassTest {
    public static void main(String[] args) throws Exception {
        Class<?> router=Class.forName("gze",false,ReleaseRouterClassTest.class.getClassLoader());
        File actual=new File(router.getProtectionDomain().getCodeSource().getLocation().toURI()).getCanonicalFile();
        if(!actual.equals(new File(args[0]).getCanonicalFile()))throw new AssertionError("release router classpath priority");
        Field legacy=router.getDeclaredField("s");
        if(!legacy.isSynthetic()||!Modifier.isStatic(legacy.getModifiers())||!Modifier.isFinal(legacy.getModifiers()))throw new AssertionError("legacy callback assertion field");
        router.getDeclaredMethod("ym",int.class);
        router.getDeclaredMethod("c",Class.forName("ami",false,router.getClassLoader()));
        System.out.println("PASS actual GUI release router cold class verification and legacy callback schema");
    }
}
