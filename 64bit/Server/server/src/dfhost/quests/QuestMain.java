package dfhost.quests;

/**
 * Drop-in main for dfhost.Main that makes the game's bundled XStream 1.2.2 use its Sun14ReflectionProvider on a
 * Temurin / OpenJDK JVM (notes/journal_quests_impl.md section 4).
 *
 * XStream 1.2.2 (com.thoughtworks.xstream.core.JVM.canUseSun14ReflectionProvider) only uses the Unsafe-based
 * provider when java.vm.vendor contains "Sun", "Apple", "IBM", ... On Temurin ("java.vm.vendor=Temurin") it falls
 * back to PureJavaReflectionProvider, which cannot instantiate classes without a no-arg constructor. The quest
 * files are XStream serialisations whose Reward / SFResourceAndQuantity elements are inner classes of
 * SFQuestDefinition with no such constructor, so EVERY simple quest with rewards or targets fails to parse
 * (bhy.MT swallows the exception), the complex quests lose their sub quests, SFQuestValidationSystem removes
 * them all, and a HighScoreRecording complex quest whose sub quest is missing throws a NullPointerException
 * inside hsj.aCj() that kills the GameLogic node at startup (fbr.a, SourceFile:110).
 *
 * The property cannot be overridden with -Djava.vm.vendor=... (HotSpot sets it after the command line), but a
 * System.setProperty before the first XStream is created works, because XStream reads it lazily. The original
 * vendor string is kept in brackets so logs still show the real JVM.
 *
 * Usage: replace "dfhost.Main" with "dfhost.quests.QuestMain" on the java command line; everything else is unchanged.
 * -Ddfhost.xstreamVendorFix=false disables the fix.
 */
public final class QuestMain {
    private QuestMain() {
    }

    public static void main(String[] args) throws Exception {
        if (!"false".equalsIgnoreCase(System.getProperty("dfhost.xstreamVendorFix", "true"))) {
            String vendor = System.getProperty("java.vm.vendor", "");
            if (vendor.indexOf("Sun") < 0 && vendor.indexOf("IBM") < 0 && vendor.indexOf("Apple") < 0) {
                System.setProperty("java.vm.vendor", "Sun Microsystems Inc. (" + vendor + ")");
                System.out.println("dfhost.quests.QuestMain: java.vm.vendor set to '" + System.getProperty("java.vm.vendor")
                        + "' so XStream 1.2.2 uses Sun14ReflectionProvider (quest files need it)");
            }
        }
        dfhost.Main.main(args);
    }
}
