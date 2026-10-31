package dfhost;

import java.util.ArrayList;
import java.util.List;

import spenefett.gamelogic.message.SFMessageBase;
import spenefett.util.SFGUID;

/**
 * [recalls 2026-10-22, notes/recalls.md] Player recalls on a GameLogic node (mode 9).
 *
 * The chat server (ccs at (101,8,6)) runs on the gld, so a "!recall ..." line is taken there (mode 10) and DfRecall.forward
 * turns it into a 4617 cgs with a request code to the player's object on the GameLogic; the UI may send that cgs directly.
 * {@link #offer} runs on the router thread inside HostBridge.deliverFromRemote for every message from another host. From a
 * client node (>= 1024) it takes off the delivery path (a) a chat line 2316 cmt whose text starts with "!recall" (any
 * channel; it is never broadcast) and (b) a 4617 cgs whose SkillType is s_Bindstone Recall / s_House Recall (the game's
 * own /bindstone_recall and /house_recall, whose server skill has an empty function in 1.0). Any other client cgs is
 * delivered as usual and also queued as an "action" (an attack or spell cancels a channelling recall). {@link #drain},
 * called by the run loop between two ticks on the game thread, hands everything to the default-package DfRecall
 * (reflection: the game classes live in the unnamed package) and ticks it. -Ddfhost.recall=false disables everything.
 */
public final class RecallRelay {
    private RecallRelay() { }

    private static final boolean ENABLED = !"false".equalsIgnoreCase(System.getProperty("dfhost.recall", "true"));
    private static final List<Object> requests = new ArrayList<Object>();
    private static final List<Object> actions = new ArrayList<Object>();
    private static int recallSkill = 0, houseSkill = 0;
    private static java.lang.reflect.Method handle, action, tick, report, isCode, forward;
    private static boolean broken = false;
    private static int taken = 0;

    private static void resolve() throws Exception {
        if (handle != null) return;
        Class<?> arc = Class.forName("arc");
        recallSkill = arc.getField("aQB").getInt(null);
        houseSkill = arc.getField("aQE").getInt(null);
        Class<?> r = Class.forName("DfRecall");
        handle = r.getMethod("handle", Object.class);
        forward = r.getMethod("forward", Object.class);
        isCode = r.getMethod("isRequestCode", int.class);
        action = r.getMethod("action", Object.class);
        tick = r.getMethod("tick");
        report = r.getMethod("report");
    }

    private static Object field(Object o, String name) throws Exception {
        for (Class<?> k = o.getClass(); k != null; k = k.getSuperclass()) {
            try { java.lang.reflect.Field f = k.getDeclaredField(name); f.setAccessible(true); return f.get(o); } catch (NoSuchFieldException ignored) { }
        }
        throw new NoSuchFieldException(name);
    }

    /** Router thread: true when the object was a recall request for this GameLogic node and has been queued. */
    public static boolean offer(Object o, int runMode, int ownNode) {
        if (CityRightsRelay.offer(o, runMode)) return true;   // [city build rights 2026-10-23] "!citybuild ..." chat line (notes/holdings_impl.md 9)
        if (chatCmdOffer(o, runMode)) return true;   // [chat commands 2026-10-23] registered "!" chat commands, e.g. "!attributes" (notes/chat_commands.md)
        if (fallRescueOffer(o, runMode)) return true;   // [fall rescue 2026-10-23] "!unstuck" chat line / the game's /stuck (notes/fall_rescue.md)
        if (mapShareOffer(o, runMode)) return true;   // [map sharing 2026-10-23] "!mapshare on|off" chat line (notes/map_sharing.md)
        if (voiceOffer(o, runMode)) return true;   // [proximity voice 2026-10-24] "!voice hello|status" chat line (notes/voice_chat.md)
        if (!ENABLED || broken || (runMode != 9 && runMode != 10) || !(o instanceof SFMessageBase)) return false;
        String cls = o.getClass().getName();
        if (!cls.equals("cmt") && !cls.equals("cgs")) return false;
        SFGUID from = ((SFMessageBase) o).cC();
        if (from == null || from.getNodeID() < 1024) return false;
        try {
            if (cls.equals("cmt")) {
                Object text = field(o, "dNk");
                if (!(text instanceof String) || !((String) text).trim().toLowerCase().startsWith("!recall")) return false;
                synchronized (requests) { requests.add(o); taken++; }
                return true;
            }
            if (runMode != 9) return false;
            resolve();
            int skill = ((Number) field(o, "SkillType")).intValue();
            if (Boolean.TRUE.equals(isCode.invoke(null, Integer.valueOf(skill)))) {
                synchronized (requests) { requests.add(o); taken++; }
                return true;
            }
            synchronized (requests) { actions.add(o); }
            return false;
        } catch (Throwable e) {
            broken = true;
            HostBridge.hostLog("recall: disabled after " + e);
            return false;
        }
    }

    /** Game thread, between ticks. */
    public static void drain(int mode) {
        CityRightsRelay.drain(mode);   // [city build rights 2026-10-23] on the game thread, independent of the recall switch
        chatCmdDrain(mode);   // [chat commands 2026-10-23] on the game thread, independent of the recall switch
        fallRescueDrain(mode);   // [fall rescue 2026-10-23] below-the-world detector + unstuck, independent of the recall switch (notes/fall_rescue.md)
        mapShareDrain(mode);   // [map sharing 2026-10-23] clan / party map dots feed + toggle, independent of the recall switch (notes/map_sharing.md)
        voiceDrain(mode);   // [proximity voice 2026-10-24] voice relay positions + "!voice" requests, independent of the recall switch (notes/voice_chat.md)
        if (!ENABLED || broken) return;
        Object[] req, act;
        synchronized (requests) {
            req = requests.isEmpty() ? null : requests.toArray();
            act = actions.isEmpty() ? null : actions.toArray();
            requests.clear();
            actions.clear();
        }
        try {
            resolve();
            if (act != null) for (Object o : act) action.invoke(null, o);
            if (req != null) for (Object o : req) HostBridge.hostLog(String.valueOf((mode == 10 ? forward : handle).invoke(null, o)));
            if (mode == 9) tick.invoke(null);
        } catch (Throwable e) {
            Throwable c = e instanceof java.lang.reflect.InvocationTargetException && e.getCause() != null ? e.getCause() : e;
            broken = true;   // never spam the log every tick; the host log has the cause
            HostBridge.hostLog("recall: FAILED, recalls disabled until the next restart: " + c);
            java.io.StringWriter sw = new java.io.StringWriter();
            c.printStackTrace(new java.io.PrintWriter(sw));
            HostBridge.hostLog(sw.toString());
        }
    }

    public static String report() {
        return recallReport() + " | " + RelayOwnership.report() + " | " + CityRightsRelay.report() + " | " + fallRescueReport() + " | " + chatCmdReport() + " | " + mapShareReport() + " | " + voiceReport();   // [city build rights 2026-10-23] [fall rescue 2026-10-23] [chat commands 2026-10-23] [map sharing 2026-10-23]
    }

    // [proximity voice 2026-10-24] VoiceRelay (notes/voice_chat.md), guarded: a server without its classes goes on without it
    private static boolean voiceOffer(Object o, int runMode) {
        try { return VoiceRelay.offer(o, runMode); } catch (Throwable t) { return false; }
    }

    private static void voiceDrain(int mode) {
        try { VoiceRelay.drain(mode); } catch (Throwable t) { }
    }

    private static String voiceReport() {
        try { return VoiceRelay.report(); } catch (Throwable t) { return "voice: not installed"; }
    }

    // [map sharing 2026-10-23] MapShareRelay (notes/map_sharing.md), guarded: a server without its classes goes on without it
    private static boolean mapShareOffer(Object o, int runMode) {
        try { return MapShareRelay.offer(o, runMode); } catch (Throwable t) { return false; }
    }

    private static void mapShareDrain(int mode) {
        try { MapShareRelay.drain(mode); } catch (Throwable t) { }
    }

    private static String mapShareReport() {
        try { return MapShareRelay.report(); } catch (Throwable t) { return "mapshare: not installed"; }
    }

    private static String recallReport() {
        try {
            if (handle == null) return "recall: requests=" + taken;
            return "recall: requests=" + taken + " | " + report.invoke(null);
        } catch (Throwable e) {
            return "recall: " + e;
        }
    }

    // [chat commands 2026-10-23] ChatCommandRelay (notes/chat_commands.md), guarded: if its class is missing on a server the host goes on without it
    private static boolean chatCmdOffer(Object o, int runMode) {
        try { return ChatCommandRelay.offer(o, runMode); } catch (Throwable t) { return false; }
    }

    private static void chatCmdDrain(int mode) {
        try { ChatCommandRelay.drain(mode); } catch (Throwable t) { }
    }

    private static String chatCmdReport() {
        try { return ChatCommandRelay.report(); } catch (Throwable t) { return "chatcmd: not installed"; }
    }

    // [fall rescue 2026-10-23] FallRescueRelay (notes/fall_rescue.md), guarded: a server without its classes goes on without it
    private static boolean fallRescueOffer(Object o, int runMode) {
        try { return FallRescueRelay.offer(o, runMode); } catch (Throwable t) { return false; }
    }

    private static void fallRescueDrain(int mode) {
        try { FallRescueRelay.drain(mode); } catch (Throwable t) { }
    }

    private static String fallRescueReport() {
        try { return FallRescueRelay.report(); } catch (Throwable t) { return "fallrescue: not installed"; }
    }
}
