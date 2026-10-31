/**
 * x64 policy: combat notifications (damage / drain / heal / boost / death / gank, received, dealt or self-inflicted) are
 * never shown by the on-screen scrollers (OnScreenSmall / Medium / Large); they stay in the System chat tab, which is a
 * separate display target in em.a(boolean, avz). Everything else keeps its on-screen route.
 */
public final class DfChatOnScreen {
    private static final String PREFIX = "NOTIFICATION_EVENT_";
    private static final String[] COMBAT = {"DAMAGE_", "DRAIN_", "HEAL_", "BOOST_", "DEATH_", "GANK_"};

    private DfChatOnScreen() {}

    /** @param type the message's ChatNotificationType (avz.blZ), or null for plain chat text; true = may go on screen. */
    public static boolean allow(Object type) {
        if (type == null) return true;
        return !isCombat(type.toString());
    }

    public static boolean isCombat(String name) {
        if (name == null || !name.startsWith(PREFIX)) return false;
        String rest = name.substring(PREFIX.length());
        for (int i = 0; i < COMBAT.length; i++) if (rest.startsWith(COMBAT[i])) return true;
        return false;
    }
}
