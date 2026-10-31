package dfhost;

/** Replacement for the two natives of class grr (build/version probes). */
public final class MiscBridge {
    private MiscBridge() {}
    public static int biV(Object self) { return 1048; }
    public static String biW(Object self) { return "dfhost"; }
}
