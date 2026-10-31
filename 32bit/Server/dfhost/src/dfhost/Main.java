package dfhost;

/**
 * Entry point of the Darkfall 1.0 server host (Milestone 1: headless boot of the jar's server logic).
 *
 * Run from 32bit\Client\Game\data\dev (the Java uses "./dfdata/" relative paths) with our classes
 * BEFORE test1048.jar on the class path so the generated SFJNStub/SFJNIUtils/grr shadow the jar's.
 *
 *   java -Ddfhost.mode=9 -Ddfhost.nodeId=300 -Ddfhost.javaConfig=configuration_server_local.xml
 *        -cp "Source\server_host\classes;Build\All\test1048.jar;Build\All\Bin\*" dfhost.Main
 */
public final class Main {
    public static void main(String[] args) {
        xstreamVendorFix();
        int mode = Integer.getInteger("dfhost.mode", 9); // 9 = atGameLogic, 10 = distributor, 11 = AI, 12 = webgate
        HostBridge.hostLog("dfhost starting: mode=" + mode + " cwd=" + System.getProperty("user.dir")
                + " java=" + System.getProperty("java.version"));
        int rc;
        try {
            // same path the real mains take: cze.ams().run(mode) -> SFJNStub.be_run -> HostBridge.run
            // (cze lives in the default package, so it is reached by reflection from this named package)
            Class<?> cze = Class.forName("cze");
            Object singleton = cze.getMethod("ams").invoke(null);
            rc = (Integer) cze.getMethod("run", int.class).invoke(singleton, mode);
        } catch (Throwable t) {
            HostBridge.hostLog("FATAL: " + t);
            t.printStackTrace();
            rc = 9;
        }
        HostBridge.hostLog("dfhost exiting rc=" + rc);
        System.exit(rc);
    }

    /**
     * [quest chains 2026-10-22] The game's XStream 1.2.2 builds the quest files' inner classes (SFQuestDefinition$SFRewards,
     * $SFResourceAndQuantity: no no-arg constructor) only with its Sun14ReflectionProvider, which it enables only when
     * java.vm.vendor names Sun/Apple/IBM/... On Temurin every simple quest with rewards or targets failed to parse
     * (796 of 797), so each complex quest logged "Sub quest N not valid for complex quest X" (534 lines before a
     * HighScoreRecording quest without its sub quest made fbr.a throw a NullPointerException and the GL died).
     * Until now only hosts started with the shadow JVM class on the class path (stack.ps1, linux/stack.sh and some
     * test scripts) had the fix; doing it here covers every launcher of dfhost.Main. XStream reads the property
     * lazily, so setting it before the first XStream is created is enough (same as dfhost.quests.QuestMain).
     * -Ddfhost.xstreamVendorFix=false disables it.
     */
    static void xstreamVendorFix() {
        if ("false".equalsIgnoreCase(System.getProperty("dfhost.xstreamVendorFix", "true"))) {
            return;
        }
        String vendor = System.getProperty("java.vm.vendor", "");
        if (vendor.indexOf("Sun") < 0 && vendor.indexOf("IBM") < 0 && vendor.indexOf("Apple") < 0) {
            System.setProperty("java.vm.vendor", "Sun Microsystems Inc. (" + vendor + ")");
            HostBridge.hostLog("java.vm.vendor '" + vendor + "' -> '" + System.getProperty("java.vm.vendor")
                    + "' (XStream 1.2.2 Sun14ReflectionProvider for the quest files)");
        }
    }
}
