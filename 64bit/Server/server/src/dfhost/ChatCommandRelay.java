package dfhost;

import java.util.ArrayList;
import java.util.List;

import spenefett.gamelogic.message.SFMessageBase;
import spenefett.util.SFGUID;

/**
 * [chat commands 2026-10-23, notes/chat_commands.md] Hooks of DfChatCommands (default package, game classes): our "!" chat commands
 * (registry with help text; first command !attributes, plus !help). Called from RecallRelay's offer / drain / report inside a
 * try/catch (a missing class never breaks the host).
 * {@link #offer} (router thread, HostBridge.deliverFromRemote): a client's chat line 2316 cmt on the gld (mode 10) or the forwarded
 * line on a GameLogic (mode 9) whose first word is a command REGISTERED in DfChatCommands (and handled by it: !recall, !citybuild and
 * !unstuck have their own relays) is taken off the delivery path (never broadcast) and queued. {@link #drain} (game thread, between
 * ticks) hands them to DfChatCommands (gld: forward to the player's GameLogic, GL: handle) and ticks its delayed follow-ups.
 * -Ddfhost.chatcmd=false disables everything.
 */
public final class ChatCommandRelay {
    private ChatCommandRelay() { }

    private static final boolean ENABLED = !"false".equalsIgnoreCase(System.getProperty("dfhost.chatcmd", "true"));
    private static final List<Object> requests = new ArrayList<Object>();
    private static java.lang.reflect.Method handle, forward, isCommand, tick, report;
    private static boolean broken = false;
    private static int taken = 0;

    private static void resolve() throws Exception {
        if (handle != null) return;
        Class<?> r = Class.forName("DfChatCommands");
        handle = r.getMethod("handle", Object.class);
        forward = r.getMethod("forward", Object.class);
        isCommand = r.getMethod("isCommand", String.class);
        tick = r.getMethod("tick");
        report = r.getMethod("report");
        // [skill extensions 2026-10-24, notes/skill_extensions.md] optional command modules registering into DfChatCommands
        // (gld: so the line is routed, GameLogic: so it runs); a missing class is skipped
        try {
            ext = Class.forName("DfSkillExt");
            ext.getMethod("register").invoke(null);
            extTick = ext.getMethod("tick");
            HostBridge.hostLog("chatcmd: DfSkillExt registered (!ext)");
        } catch (Throwable e) {
            ext = null;
        }
        // [modern ocean 2026-10-28] "!ocean" (DfOcean): the server's ocean mode / wave set for the 64-bit clients; a missing class is skipped
        try {
            ocean = Class.forName("DfOcean");
            ocean.getMethod("register").invoke(null);
            oceanTick = ocean.getMethod("tick");
            try { oceanTickFast = ocean.getMethod("tickFast"); } catch (Throwable e) { oceanTickFast = null; }
            try { oceanShips = Class.forName("DfOceanShips").getMethod("offer", Object.class, int.class); } catch (Throwable e) { oceanShips = null; }
            HostBridge.hostLog("chatcmd: DfOcean registered (!ocean)" + (oceanShips != null ? " + DfOceanShips (ship pose check)" : ""));
        } catch (Throwable e) {
            ocean = null;
        }
        // [pirate ships 2026-10-28] "!pirates" + the pirate ship controller (DfPirateShips, off unless pirate_ships.properties enables it)
        try {
            pirates = Class.forName("DfPirateShips");
            pirates.getMethod("register").invoke(null);
            piratesTick = pirates.getMethod("tick");
            HostBridge.hostLog("chatcmd: DfPirateShips registered (!pirates)");
        } catch (Throwable e) {
            pirates = null;
        }
        // [auction house 2026-10-30, Research/Notes/AUCTION_HOUSE_DESIGN.md] "!ah" / "!ahgm" + the auction tick (DfAuction); a missing class is skipped
        try {
            auction = Class.forName("DfAuction");
            auction.getMethod("register").invoke(null);
            auctionTick = auction.getMethod("tick");
            HostBridge.hostLog("chatcmd: DfAuction registered (!ah, !ahgm)");
        } catch (Throwable e) {
            auction = null;
        }
        // [bank tabs 2026-10-31, Research/Notes/BANK_TABS_DESIGN.md] "!bank" / "!bankgm" + the bank tick (DfBank); a missing class is skipped
        try {
            bankTabs = Class.forName("DfBank");
            bankTabs.getMethod("register").invoke(null);
            bankTick = bankTabs.getMethod("tick");
            HostBridge.hostLog("chatcmd: DfBank registered (!bank, !bankgm)");
        } catch (Throwable e) {
            bankTabs = null;
        }
        try {
            tradeTick = Class.forName("DfTradeSave").getMethod("tick");
        } catch (Throwable e) {
            tradeTick = null;
        }
        // [crafting window 2026-10-31, Research/Notes/CRAFTING_UI_DESIGN.md] "!craft" (DfCraft: bank counts, favourites, stop, Prepare bag)
        try {
            craft = Class.forName("DfCraft");
            craft.getMethod("register").invoke(null);
            craftTick = craft.getMethod("tick");
            HostBridge.hostLog("chatcmd: DfCraft registered (!craft)");
        } catch (Throwable e) {
            craft = null;
        }
        // [enchanting window 2026-11-01, Research/Notes/ENCHANTING_SYSTEM.md] "!ench" (DfEnchant: bank counts, Prepare bag via DfCraftPrepare)
        try {
            Class.forName("DfEnchant").getMethod("register").invoke(null);
            HostBridge.hostLog("chatcmd: DfEnchant registered (!ench)");
        } catch (Throwable e) {
            HostBridge.hostLog("chatcmd: DfEnchant not registered: " + e);
        }
        // [city conquest 2026-11-01, Research/Notes/SIEGE_HOUSING_TEST_2026-11-01.md] "!conquest" (DfConquest: status, vault, test time skip)
        try {
            Class.forName("DfConquest").getMethod("register").invoke(null);
            HostBridge.hostLog("chatcmd: DfConquest registered (!conquest)");
        } catch (Throwable e) {
            HostBridge.hostLog("chatcmd: DfConquest not registered: " + e);
        }
    }

    private static Class<?> craft;
    private static java.lang.reflect.Method craftTick;

    private static Class<?> auction, bankTabs;
    private static java.lang.reflect.Method auctionTick, bankTick;
    /** [security 2026-11-01, SEC-04] DfTradeSave.tick: deferred trade / loot / clan-bank saves drained, unanswered saves asked again */
    private static java.lang.reflect.Method tradeTick;

    private static Class<?> pirates;
    private static java.lang.reflect.Method piratesTick;
    private static Class<?> ext, ocean;
    private static volatile java.lang.reflect.Method oceanShips;
    private static java.lang.reflect.Method extTick, oceanTick, oceanTickFast;

    /** Router thread: true when the message was a registered chat command and has been queued. */
    public static boolean offer(Object o, int runMode) {
        if (oceanShips != null && runMode == 9) { try { oceanShips.invoke(null, o, Integer.valueOf(runMode)); } catch (Throwable e) { oceanShips = null; } }   // [modern ocean round 2] ship pose check (never consumes)
        if (!ENABLED || broken || (runMode != 9 && runMode != 10) || !(o instanceof SFMessageBase)) return false;
        if (!o.getClass().getName().equals("cmt")) return false;
        SFGUID from = ((SFMessageBase) o).cC();
        if (from == null || from.getNodeID() < 1024) return false;
        try {
            java.lang.reflect.Field f = o.getClass().getDeclaredField("dNk");
            f.setAccessible(true);
            Object text = f.get(o);
            if (!(text instanceof String) || !((String) text).trim().startsWith("!")) return false;
            resolve();
            if (!Boolean.TRUE.equals(isCommand.invoke(null, text))) return false;
            synchronized (requests) { requests.add(o); taken++; }
            return true;
        } catch (Throwable e) {
            broken = true;
            HostBridge.hostLog("chatcmd: relay disabled after " + e);
            return false;
        }
    }

    /** Game thread, between ticks. */
    public static void drain(int mode) {
        if (!ENABLED || broken || (mode != 9 && mode != 10)) return;
        Object[] req;
        synchronized (requests) {
            req = requests.isEmpty() ? null : requests.toArray();
            requests.clear();
        }
        if (req != null) {
            for (Object o : req) {
                try {
                    resolve();
                    HostBridge.hostLog(String.valueOf((mode == 10 ? forward : handle).invoke(null, o)));
                } catch (Throwable e) {
                    Throwable c = e instanceof java.lang.reflect.InvocationTargetException && e.getCause() != null ? e.getCause() : e;
                    HostBridge.hostLog("chatcmd: request failed: " + c);   // one bad line never disables the commands
                }
            }
        }
        if (mode == 9) {
            try {
                resolve();   // [party leader 2026-10-23] tick from the start (the party watcher), not only after the first "!" line
                tick.invoke(null);
            } catch (Throwable e) {
                HostBridge.hostLog("chatcmd: tick failed: " + e);
                if (handle == null) broken = true;   // no DfChatCommands on this server: stop trying (and logging) every tick
            }
            if (extTick != null) {
                try {
                    extTick.invoke(null);   // [skill extensions] config file, normalizing online characters
                } catch (Throwable e) {
                    extTick = null;
                    HostBridge.hostLog("chatcmd: DfSkillExt tick failed, stopped: " + e);
                }
            }
            if (auctionTick != null) {
                try {
                    auctionTick.invoke(null);   // [auction house] save replies, deliveries, expiry, recovery at login, the auctioneer NPCs
                } catch (Throwable e) {
                    auctionTick = null;
                    HostBridge.hostLog("chatcmd: DfAuction tick failed, stopped: " + e);
                }
            }
            if (bankTick != null) {
                try {
                    bankTick.invoke(null);   // [bank tabs] config, purchase recovery at login, save retries
                } catch (Throwable e) {
                    bankTick = null;
                    HostBridge.hostLog("chatcmd: DfBank tick failed, stopped: " + e);
                }
            }
            if (tradeTick != null) {
                try {
                    tradeTick.invoke(null);   // [security 2026-11-01, SEC-04] deferred trade saves, save replies / retries
                } catch (Throwable e) {
                    tradeTick = null;
                    HostBridge.hostLog("chatcmd: DfTradeSave tick failed, stopped: " + e);
                }
            }
            if (craftTick != null) {
                try {
                    craftTick.invoke(null);   // [crafting window] craft.properties re-read
                } catch (Throwable e) {
                    craftTick = null;
                    HostBridge.hostLog("chatcmd: DfCraft tick failed, stopped: " + e);
                }
            }
            if (piratesTick != null) {
                try {
                    piratesTick.invoke(null);   // [pirate ships] the pirate ship controller (game thread)
                } catch (Throwable e) {
                    piratesTick = null;
                    HostBridge.hostLog("chatcmd: DfPirateShips tick failed, stopped: " + e);
                }
            }
            if (oceanTick != null) {
                try {
                    oceanTick.invoke(null);   // [modern ocean] the ocean.properties re-read
                    if (oceanTickFast != null) oceanTickFast.invoke(null);   // [round 2] idle ships bob
                } catch (Throwable e) {
                    oceanTick = null;
                    HostBridge.hostLog("chatcmd: DfOcean tick failed, stopped: " + e);
                }
            }
        }
    }

    public static String report() {
        try {
            if (handle == null) return "chatcmd: taken=" + taken + (broken ? " BROKEN" : "");
            String x = "";
            try { if (ext != null) x = " | " + ext.getMethod("report").invoke(null); } catch (Throwable e) { }
            try { if (ocean != null) x += " | " + ocean.getMethod("report").invoke(null); } catch (Throwable e) { }
            try { if (pirates != null) x += " | " + pirates.getMethod("report").invoke(null); } catch (Throwable e) { }
            try { if (auction != null) x += " | " + auction.getMethod("report").invoke(null); } catch (Throwable e) { }
            try { if (bankTabs != null) x += " | " + bankTabs.getMethod("report").invoke(null); } catch (Throwable e) { }
            try { if (craft != null) x += " | " + craft.getMethod("report").invoke(null); } catch (Throwable e) { }
            return "chatcmd: taken=" + taken + (broken ? " BROKEN" : "") + " | " + report.invoke(null) + x;
        } catch (Throwable e) {
            return "chatcmd: " + e;
        }
    }
}
