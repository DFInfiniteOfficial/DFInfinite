package df64;

/**
 * rebuild64 launcher shim (not original code). The original client ran on the bundled Sun Java 6 VM. Its XStream 1.2.2
 * (com.thoughtworks.xstream.core.JVM.isSun) only enables Sun14ReflectionProvider when java.vm.vendor contains "Sun";
 * on the private Temurin 8 VM it falls back to PureJavaReflectionProvider, which cannot construct classes without a
 * no-args constructor (757 quest-definition errors). The VM property cannot be overridden with -D, so it is set here
 * before the original entry point runs. Usage: java df64.VendorCompatMain <original main class> [args...]
 */
public final class VendorCompatMain {
    private VendorCompatMain() {}

    public static void main(String[] args) throws Exception {
        if (args.length < 1) throw new IllegalArgumentException("main class required");
        System.setProperty("java.vm.vendor", "Sun Microsystems Inc.");
        String[] rest = new String[args.length - 1];
        System.arraycopy(args, 1, rest, 0, rest.length);
        Class.forName(args[0]).getMethod("main", String[].class).invoke(null, (Object) rest);
    }
}
