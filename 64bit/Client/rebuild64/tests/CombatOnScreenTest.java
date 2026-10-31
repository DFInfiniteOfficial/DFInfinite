import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;

/**
 * x64 "no floating combat text": the patched chat manager (em, java_ui_patches/em) asks DfChatOnScreen.allow(avz.blZ)
 * before every OnScreenSmall/Medium/Large scroller call. Uses the real ChatNotificationType enum from the game JAR.
 * Routing model = em.a(): on-screen targets are gated by allow(); the System target is not gated at all.
 */
public final class CombatOnScreenTest {
    static int onScreenCalls, systemCalls;
    /** Same decision structure as em.a(boolean, avz) for one display target. */
    static void route(String target, Object type) {
        if (target.startsWith("OnScreen")) { if (DfChatOnScreen.allow(type)) onScreenCalls++; }
        else systemCalls++;
    }
    static Object notif(String name) throws Exception {
        Class<?> c = Class.forName("spenefett.gamelogic.framework.object.chat.SFChatConstants$ChatNotificationType");
        return c.getMethod("valueOf", String.class).invoke(null, name);
    }
    static void check(boolean ok, String msg) { if (!ok) throw new AssertionError(msg); }
    public static void main(String[] args) throws Exception {
        ClassLoader l = CombatOnScreenTest.class.getClassLoader();
        File helper = new File(Class.forName("DfChatOnScreen", false, l).getProtectionDomain().getCodeSource().getLocation().toURI()).getCanonicalFile();
        File em = new File(Class.forName("em", false, l).getProtectionDomain().getCodeSource().getLocation().toURI()).getCanonicalFile();
        File want = new File(args[0]).getCanonicalFile();
        check(helper.equals(want) && em.equals(want), "patched em/DfChatOnScreen must load from " + want + " (got " + em + ", " + helper + ")");
        InputStream in = l.getResourceAsStream("em.class"); ByteArrayOutputStream b = new ByteArrayOutputStream();
        byte[] buf = new byte[8192]; int n; while ((n = in.read(buf)) > 0) b.write(buf, 0, n);
        check(new String(b.toByteArray(), "ISO-8859-1").contains("DfChatOnScreen"), "em.class does not call DfChatOnScreen");

        String[] combat = {"NOTIFICATION_EVENT_DAMAGE_RECEIVED_FROM_MONSTER", "NOTIFICATION_EVENT_DAMAGE_PRODUCED_TO_PLAYER",
            "NOTIFICATION_EVENT_DAMAGE_SELF_INFLICTED", "NOTIFICATION_EVENT_DRAIN_RECEIVED", "NOTIFICATION_EVENT_DRAIN_PRODUCED",
            "NOTIFICATION_EVENT_HEAL_RECEIVED", "NOTIFICATION_EVENT_HEAL_PRODUCED", "NOTIFICATION_EVENT_BOOST_RECEIVED",
            "NOTIFICATION_EVENT_DEATH_RECEIVED_FROM_PLAYER", "NOTIFICATION_EVENT_DEATH_PRODUCED_TO_MONSTER", "NOTIFICATION_EVENT_GANK_PRODUCED"};
        for (String c : combat) {
            onScreenCalls = systemCalls = 0;
            Object t = notif(c);
            for (String target : new String[]{"OnScreenSmall", "OnScreenMedium", "OnScreenLarge", "System"}) route(target, t);
            check(onScreenCalls == 0, c + " reached an on-screen scroller");
            check(systemCalls == 1, c + " System target not called");
        }
        String[] shown = {"NOTIFICATION_AREA_ALIGNMENT_IN_LAWFUL_AREA", "NOTIFICATION_AREA_ALIGNMENT_ENTERING_LAWLESS_AREA",
            "NOTIFICATION_SKILL_POINT_UP", "NOTIFICATION_EVENT_ALIGNMENT_GOOD_CHANGE", "NOTIFICATION_SOCIAL_FRIEND_ONLINE"};
        for (String s : shown) {
            onScreenCalls = 0; route("OnScreenMedium", notif(s));
            check(onScreenCalls == 1, s + " must still go on screen");
        }
        onScreenCalls = 0; route("OnScreenSmall", null); check(onScreenCalls == 1, "plain text (no notification type) must still go on screen");
        System.out.println("PASS combat notifications skip OnScreenSmall/Medium/Large and keep System; non-combat on-screen notices unchanged");
    }
}
