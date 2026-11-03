/*
 * [modern ocean 2026-10-28, Research\Reports64\MODERN_OCEAN_2026-10-28.md] The player command "!ocean" (default package,
 * game classes; registered through dfhost.ChatCommandRelay like DfSkillExt): tells a client what this server's ocean is.
 *   "!ocean hello"  (sent by the 64-bit client's DfUiOcean once it is in the world, and every 60 s)
 *                   -> machine line "[ocean] mode=normal" or "[ocean] mode=modern seed=<u32> scale=<f> utc=<server utc ms>"
 *                      (NOTIFICATION_GENERIC, hidden by the 64-bit client, forwarded to its native physics / water / mirror)
 *   "!ocean"        (typed) -> a readable line for the player.
 * The setting itself lives in dfhost.OceanWaves (-Ddfhost.ocean=normal|modern, -Ddfhost.ocean.seed/.scale, or the properties
 * file -Ddfhost.ocean.file re-read every 10 s by tick()). On a normal server nothing else happens.
 * [storm swells 2026-10-28] SEA STATE: the server's weather at sea drives the wave scale (OceanWaves.updateSeaState, every 1 s):
 *   "!ocean weather calm|rain|storm|auto|<0..1>|file" (GM) sets it (file = back to the ocean.properties weather= key);
 *   every change starts a time-stamped ramp that is pushed at once to every 64-bit client that said hello in the last 3 minutes
 *   (they re-ask every 60 s anyway), so all clients and the server walk the same ramp.
 */
import spenefett.gamelogic.framework.object.chat.SFChatConstants$ChatNotificationType;

public final class DfOcean {
    private DfOcean() {
    }

    static final String[] DETAILS = {
        "The ocean of this server: normal = flat water (every client), modern = real waves (64-bit clients only;",
        "ships heave, pitch and roll, swimmers ride the swell, arrows and spells hit the wave surface).",
        "!ocean = what this server runs. The 64-bit client asks '!ocean hello' by itself after login."};

    static boolean registered = false;
    static long nextFileCheck = 0;
    static int hellos = 0;
    static int pushes = 0;
    static long nextSeaCheck = 0;
    /** pso -> last hello (ms): the clients that get a pushed line when the sea state changes */
    static final java.util.IdentityHashMap<jis, Long> listeners = new java.util.IdentityHashMap<jis, Long>();

    public static synchronized void register() {
        if (registered) return;
        registered = true;
        dfhost.OceanWaves.onChange(new Runnable() { public void run() { push(); } });
        DfChatCommands.register("ocean", "[hello | clearships [radius] | sinkship [radius] | hullhp <health> [radius] | weather calm|rain|storm|auto|0..1|file]", "this server's ocean (normal = flat, modern = real waves); GM: !ocean clearships, !ocean sinkship, !ocean hullhp, !ocean weather", DETAILS, DfChatCommands.PLAYER,
                new DfChatCommands.Handler() {
                    public void run(DfChatCommands.Ctx c) throws Exception {
                        command(c);
                    }
                });
    }

    /** GameLogic game thread, every tick */
    public static void tick() {
        long now = System.currentTimeMillis();
        if (now >= nextSeaCheck) {   // the sea state (auto weather cycle, GM / file changes) - a change pushes the new ramp
            nextSeaCheck = now + 1000;
            try { if (dfhost.OceanWaves.modern()) dfhost.OceanWaves.updateSeaState(); } catch (Throwable e) { log("sea state: " + e); }
        }
        if (now < nextFileCheck) return;
        nextFileCheck = now + 10000;
        try {
            dfhost.OceanWaves.readConfig();
        } catch (Throwable e) {
            log("tick: " + e);
        }
    }

    /** every tick (ChatCommandRelay): the idle ships */
    public static void tickFast() {
        try { DfOceanShips.tick(); } catch (Throwable e) { }
    }

    static void command(DfChatCommands.Ctx c) {
        boolean hello = c.args.length > 0 && c.args[0].equalsIgnoreCase("hello");   // args = the words after "!ocean"
        if (c.args.length > 0 && c.args[0].equalsIgnoreCase("clearships")) {   // [round 6] GM: test-ship cleanup through the game's own removal queue
            if (DfChatCommands.tierOf(c.level) < DfChatCommands.GM) { DfChatCommands.say(c.pso, "clearships is a GM command.", true); return; }
            float radius = 600f;
            try { if (c.args.length > 1) radius = Float.parseFloat(c.args[1]); } catch (NumberFormatException e) { }
            int n = DfOceanShips.clearShips(c.pso, radius);
            DfChatCommands.say(c.pso, "clearships: " + n + " ship(s) within " + (int) radius + " m queued for the game's removal (figurines are returned where they float).", false);
            return;
        }
        if (c.args.length > 0 && c.args[0].equalsIgnoreCase("sinkship")) {   // [ships 2026-11-01] GM test: sink the nearest player ship
            if (DfChatCommands.tierOf(c.level) < DfChatCommands.GM) { DfChatCommands.say(c.pso, "sinkship is a GM command.", true); return; }
            float radius = 60f;
            try { if (c.args.length > 1) radius = Float.parseFloat(c.args[1]); } catch (NumberFormatException e) { }
            String r = DfOceanShips.sinkNearest(c.pso, radius);
            DfChatCommands.say(c.pso, "sinkship: " + r, false);
            return;
        }
        if (c.args.length > 1 && c.args[0].equalsIgnoreCase("hullhp")) {   // [ships 2026-11-01] GM test: set the nearest ship's hull health
            if (DfChatCommands.tierOf(c.level) < DfChatCommands.GM) { DfChatCommands.say(c.pso, "hullhp is a GM command.", true); return; }
            float hp, radius = 60f;
            try { hp = Float.parseFloat(c.args[1]); if (c.args.length > 2) radius = Float.parseFloat(c.args[2]); }
            catch (NumberFormatException e) { DfChatCommands.say(c.pso, "usage: !ocean hullhp <health> [radius]", true); return; }
            if (!(hp > 0f)) { DfChatCommands.say(c.pso, "hullhp: health must be above 0 (!ocean sinkship sinks)", true); return; }
            DfChatCommands.say(c.pso, "hullhp: " + DfOceanShips.sinkNearest(c.pso, radius, hp), false);
            return;
        }
        if (c.args.length > 0 && c.args[0].equalsIgnoreCase("weather")) {   // [storm swells] GM: the weather at sea (wave scale follows)
            if (c.args.length < 2) {
                DfChatCommands.say(c.pso, "Sea weather: " + dfhost.OceanWaves.weather() + ", storm " + Math.round(dfhost.OceanWaves.stormAt(System.currentTimeMillis()) * 100) + "%, wave scale "
                        + String.format(java.util.Locale.ROOT, "%.2f", dfhost.OceanWaves.scaleNow()) + ". GM: !ocean weather calm|rain|storm|auto|0..1|file", false);
                return;
            }
            if (DfChatCommands.tierOf(c.level) < DfChatCommands.GM) { DfChatCommands.say(c.pso, "!ocean weather <...> is a GM command.", true); return; }
            if (!dfhost.OceanWaves.modern()) { DfChatCommands.say(c.pso, "This server runs the normal ocean (flat water): no sea weather.", true); return; }
            if (!dfhost.OceanWaves.setWeatherOverride(c.args[1])) { DfChatCommands.say(c.pso, "weather: calm, rain, storm, auto, a number 0..1, or file.", true); return; }
            log("weather " + c.args[1] + " by a GM");
            DfChatCommands.say(c.pso, "Sea weather now " + dfhost.OceanWaves.weather() + ": the swell changes over the next ramp (all clients follow).", false);
            return;
        }
        if (hello) {
            hellos++;
            synchronized (listeners) {
                listeners.put(c.pso, System.currentTimeMillis());
            }
            machine(c.pso, dfhost.OceanWaves.line());
            return;
        }
        if (dfhost.OceanWaves.modern()) {
            DfChatCommands.say(c.pso, "This server runs the MODERN ocean: real waves (seed " + (dfhost.OceanWaves.seed() & 0xFFFFFFFFL) + ", scale "
                    + String.format(java.util.Locale.ROOT, "%.2f", dfhost.OceanWaves.scaleNow()) + ", sea weather " + dfhost.OceanWaves.weather() + "). 64-bit clients only.", false);
        } else {
            DfChatCommands.say(c.pso, "This server runs the normal ocean (flat water).", false);
        }
    }

    static void machine(jis pso, String m) {
        try {
            pso.g(SFChatConstants$ChatNotificationType.NOTIFICATION_GENERIC, new hbe[]{new lns("[ocean] " + m)});
        } catch (Throwable e) {
            log("send failed: " + e);
        }
    }

    /** the new sea-state line to every client that said hello in the last 3 minutes (stale / failing ones are dropped) */
    static void push() {
        String line = dfhost.OceanWaves.line();
        java.util.List<jis> to = new java.util.ArrayList<jis>();
        long now = System.currentTimeMillis();
        synchronized (listeners) {
            for (java.util.Iterator<java.util.Map.Entry<jis, Long>> it = listeners.entrySet().iterator(); it.hasNext(); ) {
                java.util.Map.Entry<jis, Long> e = it.next();
                if (now - e.getValue() > 180000L) it.remove(); else to.add(e.getKey());
            }
        }
        for (jis pso : to) {
            try {
                pso.g(SFChatConstants$ChatNotificationType.NOTIFICATION_GENERIC, new hbe[]{new lns("[ocean] " + line)});
                pushes++;
            } catch (Throwable e) {
                synchronized (listeners) { listeners.remove(pso); }
            }
        }
        log("sea state pushed to " + to.size() + " client(s): " + line);
    }

    public static String report() {
        return "ocean: " + dfhost.OceanWaves.mode() + " hellos=" + hellos + " pushes=" + pushes + " weather=" + dfhost.OceanWaves.weather() + " | " + DfOceanShips.report();
    }

    static void log(String s) {
        dfhost.HostBridge.hostLog("ocean: " + s);
    }
}
