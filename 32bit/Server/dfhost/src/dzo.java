/*
 * Server override of the jar's dzo (chat notification helper), from the CFR decompile (Source/java_1048debug/dzo.java).
 *
 * [no monster chatter, 2026-10-21] The owner removed monster chat from the game: monsters no longer taunt, greet,
 * gloat, flee or idle-talk in the "Monsters" chat tab ("it has no legitimate use nor does it add any gameplay value").
 * The AI node (lzi) sends those lines as NOTIFICATION_AI_TALK_* through this helper; the texts live in the client's
 * xml-files/client/chat/chatlogconfig.xml. Every AI_TALK_* type is now dropped here, so nothing is sent at all.
 * Kept: NOTIFICATION_AI_ONSCREEN_LARGE / _SMALL (on-screen AI announcements) and every non-AI notification.
 * Set -Ddfhost.monsterChatter=true to bring the chatter back without a rebuild.
 */
import java.util.Collection;
import spenefett.gamelogic.framework.object.chat.SFChatConstants$ChatNotificationType;
import spenefett.util.SFGUID;

public class dzo {
    private static final int SYSTEM = -1;
    private static final boolean MONSTER_CHATTER = Boolean.getBoolean("dfhost.monsterChatter");

    /** true for the monster talk types the owner removed */
    private static boolean dropped(SFChatConstants$ChatNotificationType t) {
        if (MONSTER_CHATTER || t == null) {
            return false;
        }
        return t.name().startsWith("NOTIFICATION_AI_TALK");
    }

    public static void a(SFChatConstants$ChatNotificationType sFChatConstants$ChatNotificationType, kfz kfz2, exv exv2, SFGUID sFGUID, int n2, String ... stringArray) {
        if (dropped(sFChatConstants$ChatNotificationType)) {
            return;
        }
        if (kfz2 == null) {
            return;
        }
        if (kfz2.yc() == null) {
            return;
        }
        heu heu2 = (heu)exv2.a(2305, sFGUID, kfz2.yc());
        heu2.a(sFChatConstants$ChatNotificationType);
        heu2.aKN = n2;
        heu2.aKO = dzo.p(stringArray);
        exv2.w(heu2);
    }

    public static void a(SFChatConstants$ChatNotificationType sFChatConstants$ChatNotificationType, Collection collection, exv exv2, SFGUID sFGUID, int n2, String ... stringArray) {
        if (dropped(sFChatConstants$ChatNotificationType)) {
            return;
        }
        heu heu2 = (heu)exv2.a(2305, sFGUID, null);
        heu2.a(sFChatConstants$ChatNotificationType);
        String name = sFChatConstants$ChatNotificationType.name();
        if (name.equals("NOTIFICATION_AI_ONSCREEN_LARGE") || name.equals("NOTIFICATION_AI_ONSCREEN_SMALL")
                || name.equals("NOTIFICATION_AI_TALK_SYSTEM")) {
            heu2.aKN = -1;
        } else {
            heu2.aKN = n2;
        }
        heu2.aKO = dzo.p(stringArray);
        dzo.a(heu2, collection, exv2);
    }

    private static hbe[] p(String[] stringArray) {
        hbe[] hbeArray = new lns[stringArray.length];
        for (int i2 = 0; i2 < hbeArray.length; ++i2) {
            hbeArray[i2] = new lns(stringArray[i2] == null ? "" : stringArray[i2]);
        }
        return hbeArray;
    }

    private static void a(heu heu2, Collection collection, exv exv2) {
        for (Object o : collection) {
            kfz kfz2 = (kfz)o;
            heu heu3 = (heu)heu2.clone();
            heu3.hD(kfz2.yc());
            exv2.w(heu3);
        }
    }

    private dzo() {
    }

    public static String pE(int n2) {
        if (n2 == -1) {
            return null;
        }
        String string = hsj.bvJ().getName(n2);
        if (string != null) {
            return string.toLowerCase();
        }
        return null;
    }

    public static String pF(int n2) {
        if (n2 == -1) {
            return null;
        }
        String string = hsj.bvJ().getName(hsj.bvJ().ph(n2));
        if (string != null) {
            return string.toLowerCase();
        }
        return null;
    }
}
