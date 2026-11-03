/*
 * [portal network 2026-11-01, Research/Notes/PORTAL_NETWORK_DESIGN.md] The PORTAL NETWORK (GameLogic, default package, game
 * classes). Separate from the clan teleportation chambers (r_Portal Shard) and from the dungeon portals (DfPortal).
 *
 * A Portal Chamber stands in EVERY racial city (the 43 greater bindstones of zones/dynamic_objects_bindstones.xml, the 6 capitals
 * marked) and at 8 world portals (the owner's marks on the world map). Any chamber reaches any other one. Each chamber is a game
 * VENDOR object placed through the game's own vendor manager exactly like the Auction House stand (DfAuction.spawn: a template
 * df_portal_<id>.xml in xml-files/server/vendor/vendors, 20225 lnk -> jwe); its body is the resource chamberResource
 * ("r_Portal Chamber", made by the model agent) when the resource tree has it, else placeholderResource (an NPC body). F on it
 * (dgy SFUseObjectFO vendor branch -> DfAuction.onVendorUse -> onVendorUse here) opens the client's portal window ("[pnet] open").
 *
 * Travel: the window sends "!pnet go <id>"; the server checks the player is within useRange of a live chamber, then runs a CHANNEL
 * of channelSeconds (30) - the dungeon portal's rules (DfPortal.blocker / health): moving more than moveTolerance m, losing health
 * (any hit / damage), drawing a weapon or spell, dying, mounting, swimming or leaving the world interrupts it with a message.
 * Server-authoritative, checked every game tick. On completion: the cost hook (costGold / cost.<id>, 0 = free: nothing is taken),
 * then 11052 bts TELEPORTING to the player's session (the path DfPortal / DfRecall use) with the spot arriveDistance (6.5) m in
 * front of the destination chamber's steps made safe by DfSafeArrival.teleport (players never arrive inside each other or inside objects).
 *
 * Lines to the client (chat notification NOTIFICATION_GENERIC, hidden by the client):
 *   [pnet] open <here id>|<here name>|<channel s>|<cost>        [pnet] dest <id>|<city|world>|<race>|<capital 0/1>|<name>|<region>|<tile>|<metres>|<cost>
 *   [pnet] end                                                  [pnet] start <s>|<dest name>    [pnet] cancel <reason code>|<words>
 *   [pnet] done <dest name>     [pnet] close     [pnet] error <text>
 * plus "[portal] start|cancel|done ..." for the centre-screen channel bar of the dungeon portals (DfUiPortalBar).
 * Requests: !pnet open | go <id> | cancel | bye.   GM (!portalgm): list | move <id> here [turn deg] | tp <id> | respawn [id] | reset <id> | status
 *
 * Config + positions: <dir>/portal_network.properties (dir = -Ddfhost.portalnet.dir, else "portalnet" next to the auction folder),
 * written with the defaults below on the first start, re-read every 10 s; "!portalgm move" rewrites it. Logs: "[pnet]" host lines.
 * Hooks (to keep the shared files untouched): DfAuction.register -> register, DfAuction.tick -> tick, DfAuction.onVendorUse ->
 * onVendorUse.
 */
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import spenefett.gamelogic.framework.clientcontrol.SFSessionObjectPlayer$LimboStates;
import spenefett.gamelogic.framework.object.chat.SFChatConstants$ChatNotificationType;
import spenefett.gamelogic.framework.objectspace.SFObjectSpaceManager;
import spenefett.util.SFGUID;
import spenefett.util.SFVector3;

public final class DfPortalNet {
    private DfPortalNet() {
    }

    static final String PREFIX = "Portal Chamber of ";

    static final String[] DETAILS = {
        "The Portal Network: a Portal Chamber stands in every racial city and at 8 world portals. Press F at a chamber, pick a",
        "destination, then Teleport: stand still for the channel (moving, a hit or damage interrupts it). The window sends these lines."};
    static final String[] GM_DETAILS = {
        "!portalgm list | status | tp <id> | respawn [id] | reset <id> (back to the default spot)",
        "!portalgm move <id> here [turn degrees]: that chamber stands where you stand, facing where you look; saved to portal_network.properties"};

    /** id|city or world|race|capital 0/1|name|region|x|y|z|rot (the steps = the model's front = local -Z = (-sin rot, -cos rot); city
     *  chambers face their bindstone, world portals face north). Chosen offline 2026-11-01: the flattest dry spot 17+ m from the city's greater bindstone with no level object within
     *  5.5 m (city; the r_Portal Chamber platform is 9.5 m across), or near the owner's world-map mark (world) - Research/Notes/PORTAL_NETWORK_DESIGN.md. Only the FIRST start uses
     *  them (they are written into portal_network.properties). */
    static final String[] DEFAULTS = {
        "sanguine|city|human|1|Sanguine|Sanguine|4793.5|232.83|-2634.3|1.496",
        "chilbourne|city|human|0|Chilbourne|Chilbourne|2401.5|227.31|-4214.2|0.066",
        "copperdale|city|human|0|Copperdale|Copperdale|4910.7|225.87|-1438.9|1.795",
        "eastsandbrook|city|human|0|East Sandbrook|Sandbrook|4806.6|221.39|-3693.3|-0.598",
        "heartofeanna|city|human|0|Heart of Eanna|Heart of Eanna|5385.3|216.91|-2515.7|-0.000",
        "hildershall|city|human|0|Hildershall|Hildershall|4661.3|283.92|-4820.5|1.646",
        "monkfield|city|human|0|Monkfield|Monkfield|3683.1|229.09|-2677.2|-2.094",
        "ymirstear|city|dwarf|1|Ymir's Tear|Ymir's Tear|-504.0|349.62|7338.2|0.748",
        "easternidawoll|city|dwarf|0|Eastern Idawoll|Idawoll|190.5|228.04|6550.6|-0.000",
        "maghnir|city|dwarf|0|Maghnir|Maghnir|-489.4|403.74|5516.1|1.047",
        "ringfain|city|dwarf|0|Ringfain|Ringfain|421.3|224.38|9395.9|2.394",
        "southwesternringfain|city|dwarf|0|Southwestern Ringfain|Gulgrumir|-225.3|244.50|8501.3|-2.094",
        "thorsland|city|dwarf|0|Thorsland|Thorsland|-2555.8|442.11|7850.2|0.598",
        "westernheimdalplains|city|dwarf|0|Western Heimdal Plains|Heimdal|-1050.7|339.05|7682.2|2.693",
        "shoal|city|alfar|1|Shoal|Shoal|-2551.9|220.78|-6965.8|-0.299",
        "belmelek|city|alfar|0|Bel-Melek|Bel Melek|-3725.0|282.19|-7068.9|-2.244",
        "deepyishku|city|alfar|0|Deep Yishku|Deep Yishku|-2895.6|229.60|-6010.4|-0.000",
        "dulguna|city|alfar|0|Dulguna|Dulguna|-3686.3|304.82|-4510.6|2.543",
        "dunamsharra|city|alfar|0|Dun Amsharra|Dun Amsharra|-4392.2|217.89|-7769.0|1.047",
        "niasha|city|alfar|0|Niasha|Niasha|-888.4|220.30|-8895.0|-0.000",
        "northernsorgom|city|alfar|0|Northern Sorgom|Akathos|-1445.4|261.30|-6368.0|1.496",
        "sorgom|city|alfar|0|Sorgom|Sorgom|-815.4|340.64|-7425.6|1.496",
        "redmoon|city|mahirim|1|Red Moon|Red Moon|-6410.4|222.86|4904.0|-1.496",
        "amurranyr|city|mahirim|0|Amurranyr|Amurranyr|-8783.8|308.41|2658.7|-0.519",
        "innerormhold|city|mahirim|0|Inner Ormhold|Inner Ormhold|-6726.0|225.36|5681.5|-2.244",
        "moonclaw|city|mahirim|0|Moonclaw|Moonclaw|-8994.5|234.12|4360.5|1.795",
        "nightspire|city|mahirim|0|Nightspire|Nightspire|-4262.0|233.21|2194.1|0.150",
        "northernsarthain|city|mahirim|0|Northern Sarthain|Sarthain|-7488.1|217.27|4841.3|0.748",
        "southernwhiteclaw|city|mahirim|0|Southern Whiteclaw|Whiteclaw|-6049.6|258.92|4625.9|0.748",
        "charybdis|city|mirdain|1|Charybdis|Charybdis|-8460.6|299.92|-1487.0|2.244",
        "imathir|city|mirdain|0|Imathir|Imathir|-10563.1|236.94|-3703.5|-3.023",
        "iriendir|city|mirdain|0|Iriendir|Iriendir|-9872.1|478.54|-790.6|-1.795",
        "krisathel|city|mirdain|0|Krisathel|Krisathel|-6711.5|290.79|-2702.3|2.394",
        "northernvalahir|city|mirdain|0|Northern Valahir|Loriedain|-8007.1|296.14|-1280.1|1.795",
        "southerniriendir|city|mirdain|0|Southern Iriendir|Mir Bellith|-9613.6|228.88|-1243.3|-2.394",
        "westernvalahir|city|mirdain|0|Western Valahir|Adianthel|-8456.4|227.74|-2768.0|-2.842",
        "flamingskull|city|ork|1|Flaming Skull|Flaming Skull|5958.3|222.50|3651.3|0.449",
        "dragrenoth|city|ork|0|Dragrenoth|Dragrenoth|6278.9|216.56|4499.8|3.093",
        "firerun|city|ork|0|Fire Run|Fire Run|5844.0|247.26|2874.8|-2.543",
        "lesserfaukul|city|ork|0|Lesser Faukul|Lesser Faukul|4275.6|316.81|3185.2|-0.299",
        "naergur|city|ork|0|Naergur|Naergur|3822.3|311.49|4494.1|-0.000",
        "ondmark|city|ork|0|Ondmark|Ondmark|4740.6|223.14|1414.9|2.842",
        "westernspiderfang|city|ork|0|Western Spiderfang|Nerzok|6447.2|225.39|3241.9|0.748",
        "niflheim|world|-|0|Niflheim Coast|Qiqatak|-7233.0|409.46|10755.9|3.142",
        "caxtla|world|-|0|Caxtla Shore|Caxtla|6663.3|222.86|9838.2|3.142",
        "valley|world|-|0|Valley of the Kings|Valley of the Kings|562.4|240.00|2054.0|3.142",
        "fanglake|world|-|0|Fang Lake|Fang Lake|-3474.2|225.88|1722.8|3.142",
        "taus|world|-|0|Taus|Taus|-4407.9|256.96|-1976.9|3.142",
        "thorndale|world|-|0|Thorndale|Thorndale|1077.2|225.99|-2139.0|3.142",
        "simiran|world|-|0|Simiran|Simiran|8735.5|220.82|-8944.2|3.142",
        "hurat|world|-|0|Hurat|Hurat|-10475.0|228.15|-11858.0|3.142"};

    // ------------------------------------------------------------------ configuration

    static volatile boolean enabled = true, placeOn = true;
    static double channelSeconds = 30, moveTolerance = 1.0;
    static float useRange = 12f, arriveDistance = 6.5f;
    static long costGold = 0;
    static String chamberRes = "r_Portal Chamber", placeholderRes = "r_NPC Human Elder Male", placeholderLook = "NPC Robe Wearing 02";
    static String usedRes = null;   // the body actually placed (decided once per start)
    static long fileStamp = -1, nextFileCheck = 0;

    static final class Chamber {
        String id, kind, race, name, region;
        boolean capital, spawned;
        float x, y, z, rot;
        long cost = -1;   // cost.<id> override, -1 = costGold

        boolean world() {
            return "world".equals(kind);
        }

        String vendorName() {
            return PREFIX + name;
        }

        String line() {
            return kind + "|" + race + "|" + (capital ? 1 : 0) + "|" + name + "|" + region + "|" + String.format(Locale.ROOT, "%.2f|%.2f|%.2f|%.3f", x, y, z, rot);
        }
    }

    static final Map<String, Chamber> chambers = new LinkedHashMap<String, Chamber>();

    static File dir() {
        String d = System.getProperty("dfhost.portalnet.dir");
        if (d != null && d.trim().length() > 0) return new File(d.trim());
        File a = new File(System.getProperty("dfhost.auction.dir", "../auction")).getAbsoluteFile();
        return new File(a.getParentFile(), "portalnet");
    }

    static File file() {
        return new File(dir(), "portal_network.properties");
    }

    static Chamber parse(String id, String v) {
        String[] f = v.split("\\|", -1);
        if (f.length < 9) return null;
        Chamber c = new Chamber();
        c.id = id;
        c.kind = f[0].trim().equalsIgnoreCase("world") ? "world" : "city";
        c.race = f[1].trim();
        c.capital = f[2].trim().equals("1");
        c.name = f[3].trim();
        c.region = f[4].trim();
        try {
            c.x = Float.parseFloat(f[5].trim());
            c.y = Float.parseFloat(f[6].trim());
            c.z = Float.parseFloat(f[7].trim());
            c.rot = Float.parseFloat(f[8].trim());
        } catch (NumberFormatException e) {
            return null;
        }
        return c.name.length() > 0 ? c : null;
    }

    static void readConfig() {
        File f = file();
        if (!f.exists()) writeConfig(true);
        long st = f.exists() ? f.lastModified() : 0;
        if (st == fileStamp) return;
        fileStamp = st;
        Properties p = new Properties();
        try {
            FileInputStream in = new FileInputStream(f);
            try {
                p.load(new java.io.InputStreamReader(in, "UTF-8"));
            } finally {
                in.close();
            }
        } catch (IOException e) {
            log("config " + f + ": " + e);
        }
        enabled = !"false".equalsIgnoreCase(p.getProperty("enabled", "true").trim());
        placeOn = !"false".equalsIgnoreCase(p.getProperty("place", "true").trim());
        channelSeconds = dbl(p, "channelSeconds", 30, 0, 600);
        moveTolerance = dbl(p, "moveToleranceMeters", 1.0, 0.2, 10);
        useRange = (float) dbl(p, "useRangeMeters", 12, 3, 50);
        arriveDistance = (float) dbl(p, "arriveDistanceMeters", 6.5, 0, 30);
        costGold = (long) dbl(p, "costGold", 0, 0, 1e9);
        chamberRes = p.getProperty("chamberResource", "r_Portal Chamber").trim();
        placeholderRes = p.getProperty("placeholderResource", "r_NPC Human Elder Male").trim();
        placeholderLook = p.getProperty("placeholderLook", "NPC Robe Wearing 02").trim();
        Map<String, Chamber> got = new LinkedHashMap<String, Chamber>();
        List<String> keys = new ArrayList<String>();
        for (String d : DEFAULTS) keys.add(d.substring(0, d.indexOf('|')));   // file order = defaults first, then added ones
        for (Object k : p.keySet()) {
            String s = String.valueOf(k);
            if (s.startsWith("chamber.") && !keys.contains(s.substring(8))) keys.add(s.substring(8));
        }
        for (String id : keys) {
            String v = p.getProperty("chamber." + id);
            if (v == null) continue;
            Chamber c = parse(id, v);
            if (c == null) {
                log("config: bad chamber." + id + " = " + v);
                continue;
            }
            String cs = p.getProperty("cost." + id);
            if (cs != null) {
                try {
                    c.cost = Math.max(0, Long.parseLong(cs.trim()));
                } catch (NumberFormatException e) {
                    log("config: bad cost." + id);
                }
            }
            Chamber old = chambers.get(id);
            if (old != null) {
                c.spawned = old.spawned;
                if (old.spawned && (old.x != c.x || old.y != c.y || old.z != c.z || old.rot != c.rot || !old.name.equals(c.name))) {
                    respawnWanted.add(id);   // moved / renamed in the file: placed again (tick)
                }
            }
            got.put(id, c);
        }
        for (String id : chambers.keySet()) if (!got.containsKey(id) && chambers.get(id).spawned) removeWanted.add(chambers.get(id));
        chambers.clear();
        chambers.putAll(got);
        log("config: enabled=" + enabled + " chambers=" + chambers.size() + " channel=" + channelSeconds + " s cost=" + costGold + " range=" + useRange
                + " body=" + chamberRes + " (placeholder " + placeholderRes + ")");
    }

    static final List<String> respawnWanted = new ArrayList<String>();
    static final List<Chamber> removeWanted = new ArrayList<Chamber>();

    /** writes portal_network.properties: settings + every chamber (first start: the defaults) */
    static synchronized void writeConfig(boolean defaults) {
        File f = file();
        try {
            f.getParentFile().mkdirs();
            StringBuilder b = new StringBuilder();
            b.append("# Portal Network (DfPortalNet, Research/Notes/PORTAL_NETWORK_DESIGN.md). Re-read every 10 s; \"!portalgm move <id> here\" rewrites this file.\n");
            b.append("# chamber.<id> = city|world | race | capital 0/1 | name | region | x | y | z | rot (radians; the steps = local -Z = (-sin rot, -cos rot))\n");
            b.append("# cost.<id> = gold for travelling TO that chamber (overrides costGold; 0 = free). costGold is paid from the backpack first, then the bank.\n");
            b.append("enabled=").append(enabled).append('\n');
            b.append("place=").append(placeOn).append('\n');
            b.append("channelSeconds=").append(fmt(channelSeconds)).append('\n');
            b.append("moveToleranceMeters=").append(fmt(moveTolerance)).append('\n');
            b.append("useRangeMeters=").append(fmt(useRange)).append('\n');
            b.append("arriveDistanceMeters=").append(fmt(arriveDistance)).append('\n');
            b.append("costGold=").append(costGold).append('\n');
            b.append("chamberResource=").append(chamberRes).append('\n');
            b.append("placeholderResource=").append(placeholderRes).append('\n');
            b.append("placeholderLook=").append(placeholderLook).append('\n');
            if (defaults) {
                for (String d : DEFAULTS) {
                    int k = d.indexOf('|');
                    b.append("chamber.").append(d.substring(0, k)).append('=').append(esc(d.substring(k + 1))).append('\n');
                }
            } else {
                for (Chamber c : chambers.values()) {
                    b.append("chamber.").append(c.id).append('=').append(esc(c.line())).append('\n');
                    if (c.cost >= 0) b.append("cost.").append(c.id).append('=').append(c.cost).append('\n');
                }
            }
            File tmp = new File(f.getPath() + ".tmp");
            Writer w = new OutputStreamWriter(new FileOutputStream(tmp), "UTF-8");
            try {
                w.write(b.toString());
            } finally {
                w.close();
            }
            if (f.exists() && !f.delete()) throw new IOException("cannot replace " + f);
            if (!tmp.renameTo(f)) throw new IOException("cannot rename " + tmp);
            log("config written: " + f.getAbsolutePath() + (defaults ? " (defaults)" : ""));
        } catch (IOException e) {
            log("config write " + f + ": " + e);
        }
    }

    static String esc(String s) {
        return s.replace("\\", "\\\\").replace(":", "\\:").replace("=", "\\=");
    }

    static String fmt(double d) {
        return d == Math.rint(d) ? String.valueOf((long) d) : String.valueOf(d);
    }

    static double dbl(Properties p, String k, double def, double lo, double hi) {
        try {
            String v = p.getProperty(k);
            return v == null ? def : Math.max(lo, Math.min(hi, Double.parseDouble(v.trim())));
        } catch (Throwable t) {
            return def;
        }
    }

    static long costTo(Chamber to) {
        return to.cost >= 0 ? to.cost : costGold;
    }

    static Chamber byId(String id) {
        if (id == null) return null;
        Chamber c = chambers.get(id.toLowerCase(Locale.ROOT));
        if (c != null) return c;
        for (Chamber k : chambers.values()) if (k.name.equalsIgnoreCase(id)) return k;
        return null;
    }

    static Chamber byName(String n) {
        for (Chamber k : chambers.values()) if (k.name.equalsIgnoreCase(n)) return k;
        return null;
    }

    // ------------------------------------------------------------------ registration + tick (hooked from DfAuction)

    static boolean registered;
    static long firstTick = 0, placeAt = 0;
    static int used, started, done, cancelled, refused, gmMoves;

    public static synchronized void register() {
        if (registered) return;
        registered = true;
        DfChatCommands.register("pnet", "[open | go <id> | cancel | bye]", "the Portal Network (the portal window sends these)", DETAILS, DfChatCommands.PLAYER,
                new DfChatCommands.Handler() {
                    public void run(DfChatCommands.Ctx c) throws Exception {
                        command(c);
                    }
                });
        DfChatCommands.register("portalgm", "list | status | move <id> here [turn] | tp <id> | respawn [id] | reset <id>", "Portal Network staff tools: chamber list, placement, teleport",
                GM_DETAILS, DfChatCommands.GM, new DfChatCommands.Handler() {
                    public void run(DfChatCommands.Ctx c) throws Exception {
                        gm(c);
                    }
                });
    }

    static boolean broken;

    /** every GameLogic tick (DfAuction.tick) */
    public static void tick() {
        if (broken) return;
        try {
            tick0();
        } catch (Throwable t) {
            log("tick: " + t);
            errors++;
            if (errors > 50) {
                broken = true;
                log("PORTAL NETWORK STOPPED after 50 tick errors");
            }
        }
    }

    static int errors;

    static void tick0() {
        long now = System.currentTimeMillis();
        if (firstTick == 0) firstTick = now;
        if (now >= nextFileCheck) {
            nextFileCheck = now + 10000;
            readConfig();
        }
        if (!channels.isEmpty()) tickChannels(now);
        if (!removeWanted.isEmpty() || !respawnWanted.isEmpty()) {
            for (Chamber c : new ArrayList<Chamber>(removeWanted)) despawn(c);
            removeWanted.clear();
            for (String id : new ArrayList<String>(respawnWanted)) {
                Chamber c = chambers.get(id);
                if (c == null) continue;
                despawn(c);
                c.spawned = false;
            }
            respawnWanted.clear();
            placeAt = 0;
        }
        if (placeOn && enabled && now - firstTick > 20000 && now >= placeAt) {
            placeAt = now + 30000;
            place();
        }
        if (now >= walkCheck) {
            walkCheck = now + 1000;
            walkAway();
        }
    }

    static long walkCheck = 0;

    // ------------------------------------------------------------------ the chambers (vendor objects, as DfAuction's stand)

    static String body() {
        if (usedRes != null) return usedRes;
        int t = -1;
        try {
            t = hsj.bvJ().getType(chamberRes);
        } catch (Throwable e) {
            t = -1;
        }
        usedRes = t > 0 ? chamberRes : placeholderRes;
        log("chamber body: " + usedRes + (t > 0 ? "" : " (placeholder: " + chamberRes + " is not in the resource tree yet)"));
        return usedRes;
    }

    static void place() {
        boolean all = true;
        for (Chamber c : chambers.values()) if (!c.spawned) all = false;
        if (all) return;
        Object vm;
        try {
            vm = jej.gcl == null ? null : jej.gcl.br(bvd.cWF);
        } catch (Throwable t) {
            vm = null;
        }
        if (!(vm instanceof esw)) return;
        File vdir = DfAuction.vendorDir();
        int n = 0;
        for (Chamber c : chambers.values()) {
            if (c.spawned) continue;
            c.spawned = true;
            try {
                writeVendorFile(vdir, c);
                spawn((esw) vm, c);
                n++;
            } catch (Throwable t) {
                log("chamber " + c.id + " not placed: " + t);
            }
        }
        if (n > 0) {
            log(n + " portal chamber(s) placed (" + body() + ")");
            scanAt = 0;
        }
    }

    static String vendorFile(Chamber c) {
        return "df_portal_" + c.id + ".xml";
    }

    static void writeVendorFile(File vdir, Chamber c) throws IOException {
        boolean real = !body().equals(placeholderRes);
        String x = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"no\"?>\n<SFInteractionTemplate>\n"
                + "  <VersionInformation Incremental=\"0\" Major=\"0\" Minor=\"3\"/>\n  <SFInteraction>\n"
                + "    <InteractionResourceFile>\n      <SFString Value=\"" + body() + "\"/>\n    </InteractionResourceFile>\n"
                + "    <InteractionName>\n      <SFString Value=\"" + c.vendorName().replace("&", "&amp;").replace("'", "&apos;").replace("\"", "&quot;") + "\"/>\n    </InteractionName>\n"
                + "    <NPCTypeName>\n      <SFString Value=\"" + (real ? "NPC None" : placeholderLook) + "\"/>\n    </NPCTypeName>\n"
                + "    <InteractionSellAdjustValue>\n      <SFFloat Value=\"1.0\"/>\n    </InteractionSellAdjustValue>\n"
                + "    <InteractionBuyAdjustValue>\n      <SFFloat Value=\"1.0\"/>\n    </InteractionBuyAdjustValue>\n"
                + "    <VendorBehaviorList/>\n    <InteractionBuySellInventoryList/>\n    <TrainingList/>\n    <RepairingList/>\n    <InteractionQuestList/>\n"
                + "    <InteractionType>\n      <SFInteger Value=\"4\"/>\n    </InteractionType>\n  </SFInteraction>\n</SFInteractionTemplate>\n";
        File f = new File(vdir, vendorFile(c));
        byte[] want = x.getBytes("UTF-8");
        if (f.exists() && f.length() == want.length) {
            byte[] have = new byte[want.length];
            FileInputStream in = new FileInputStream(f);
            try {
                int o = 0;
                while (o < have.length) {
                    int k = in.read(have, o, have.length - o);
                    if (k < 0) break;
                    o += k;
                }
            } finally {
                in.close();
            }
            if (java.util.Arrays.equals(have, want)) return;
        }
        if (!vdir.isDirectory()) throw new IOException("no vendor folder " + vdir.getAbsolutePath());
        FileOutputStream o = new FileOutputStream(f);
        try {
            o.write(want);
        } finally {
            o.close();
        }
    }

    /** the game's own vendor creation (as DfAuction.spawn) */
    static void spawn(esw vm, Chamber c) {
        exv md = vm.getMessageDelegator();
        lnk l = (lnk) md.a(20225, bvd.cWF, bvd.cWF);
        l.rR(vendorFile(c));
        l.setPosition(new SFVector3(c.x, c.y, c.z));
        l.setRotation(new jei(new SFVector3(0f, c.rot, 0f)));
        l.pa(true);
        md.w(l);
    }

    /** removes the placed object(s) of one chamber through the game's vendor removal (as DfAuction.despawn) */
    static int despawn(Chamber c) {
        Object vm;
        try {
            vm = jej.gcl == null ? null : jej.gcl.br(bvd.cWF);
        } catch (Throwable t) {
            vm = null;
        }
        if (!(vm instanceof esw)) return 0;
        scan();
        List<SFGUID> gone = new ArrayList<SFGUID>();
        synchronized (live) {
            for (Map.Entry<SFGUID, String> e : live.entrySet()) if (c.id.equals(e.getValue())) gone.add(e.getKey());
            for (SFGUID g : gone) live.remove(g);
        }
        exv md = ((esw) vm).getMessageDelegator();
        for (SFGUID g : gone) {
            try {
                for (int k = 0; k < 2; k++) {
                    bzv b = (bzv) md.a(20227, bvd.cWF, bvd.cWF);
                    b.dY(k == 1);
                    b.dW(g);
                    md.w(b);
                }
            } catch (Throwable t) {
                log("chamber " + c.id + " not removed: " + t);
            }
        }
        return gone.size();
    }

    // the live chamber objects (found by name in the object spaces) -> chamber id; the range checks use THEM, never the config
    static final Map<SFGUID, String> live = new HashMap<SFGUID, String>();
    static long scanAt = 0, scannedAt = 0;

    static void scan() {
        scannedAt = System.currentTimeMillis();
        scanAt = scannedAt + 60000;
        Map<SFGUID, String> found = new HashMap<SFGUID, String>();
        try {
            java.lang.reflect.Field f = SFObjectSpaceManager.class.getDeclaredField("aFw");
            f.setAccessible(true);
            Object[] spaces = ((List) f.get(jej.gcl)).toArray();
            for (Object sp : spaces) {
                if (!(sp instanceof guv)) continue;
                Object[] objs;
                try {
                    objs = ((guv) sp).bky().toArray();
                } catch (Throwable t) {
                    continue;
                }
                for (Object o : objs) {
                    if (!(o instanceof jlu)) continue;
                    String n = ((gcu) o).bbj();
                    if (n == null || !n.startsWith(PREFIX)) continue;
                    Chamber c = byName(n.substring(PREFIX.length()));
                    SFGUID g = ((gcu) o).getGUID();
                    if (c != null && g != null) found.put(g, c.id);
                }
            }
        } catch (Throwable t) {
            log("chamber scan: " + t);
            return;
        }
        synchronized (live) {
            live.clear();
            live.putAll(found);
        }
    }

    static SFVector3 objPos(gcu o) {
        try {
            bdf b = o.bu();
            return b == null ? null : b.getPosition();
        } catch (Throwable t) {
            return null;
        }
    }

    /** the nearest live chamber within useRange: {Chamber, Float metres}, null = none */
    static Object[] near(beo body) {
        SFVector3 p = DfAuction.pos(body);
        if (p == null || jej.gcl == null) return null;
        long now = System.currentTimeMillis();
        if (now >= scanAt) scan();
        Object[] r = near0(p);
        if (r == null && now - scannedAt > 3000) {
            scan();
            r = near0(p);
        }
        return r;
    }

    static Object[] near0(SFVector3 p) {
        Map<SFGUID, String> m;
        synchronized (live) {
            m = new HashMap<SFGUID, String>(live);
        }
        Chamber best = null;
        float bd = Float.MAX_VALUE;
        for (Map.Entry<SFGUID, String> e : m.entrySet()) {
            Object o;
            try {
                o = jej.gcl.br(e.getKey());
            } catch (Throwable t) {
                o = null;
            }
            if (!(o instanceof gcu)) {
                synchronized (live) {
                    live.remove(e.getKey());
                }
                continue;
            }
            SFVector3 at = objPos((gcu) o);
            if (at == null) continue;
            float d = DfAuction.dist(p, at);
            if (d < bd) {
                bd = d;
                best = chambers.get(e.getValue());
            }
        }
        return best != null && bd <= useRange ? new Object[]{best, Float.valueOf(bd)} : null;
    }

    // ------------------------------------------------------------------ use (F) + the window

    static final Map<Integer, String> openAt = new HashMap<Integer, String>();   // M -> chamber id of his open window

    /** DfAuction.onVendorUse (dgy vendor branch): true = it is a portal chamber, the window was opened instead of a shop */
    public static boolean onVendorUse(SFGUID player, Object vendor) {
        try {
            if (!(vendor instanceof gcu)) return false;
            String n = ((gcu) vendor).bbj();
            if (n == null || !n.startsWith(PREFIX)) return false;
            used++;
            Chamber c = byName(n.substring(PREFIX.length()));
            jis pso = DfChatCommands.pso(player);
            beo body = DfChatCommands.body(pso);
            if (pso == null || body == null) return true;
            if (c != null && ((gcu) vendor).getGUID() != null) synchronized (live) {
                live.put(((gcu) vendor).getGUID(), c.id);
            }
            SFVector3 at = objPos((gcu) vendor), p = DfAuction.pos(body);
            if (!enabled || c == null) {
                DfChatCommands.say(pso, "The Portal Network is closed right now.", true);
                return true;
            }
            if (at == null || p == null || DfAuction.dist(p, at) > useRange) {
                DfChatCommands.say(pso, "You need to be within " + Math.round(useRange) + " m of a Portal Chamber to use it.", true);
                machine(pso, "close");
                return true;
            }
            open(pso, body, c);
            return true;
        } catch (Throwable t) {
            log("vendor use: " + t);
            return false;
        }
    }

    static void open(jis pso, beo body, Chamber here) {
        int m = DfPortal.m(body);
        openAt.put(Integer.valueOf(m), here.id);
        machine(pso, "open " + here.id + "|" + here.name + "|" + Math.round(channelSeconds) + "|" + costGold);
        for (Chamber d : chambers.values()) {
            float dx = d.x - here.x, dz = d.z - here.z;
            int metres = (int) Math.round(Math.sqrt(dx * dx + dz * dz));
            machine(pso, "dest " + d.id + "|" + d.kind + "|" + d.race + "|" + (d.capital ? 1 : 0) + "|" + d.name + "|" + d.region + "|" + tile(d.x, d.z) + "|"
                    + metres + "|" + costTo(d));
        }
        machine(pso, "end");
        Channel ch = channels.get(Integer.valueOf(m));
        if (ch != null) machine(pso, "start " + Math.max(0, Math.round(channelSeconds - (System.currentTimeMillis() - ch.start) / 1000.0)) + "|" + ch.to.name);
        log("window: " + DfAuction.who(body) + " at the chamber of " + here.name);
    }

    /** the terrain tile name (1024 m tiles, column letter + row: s18 = X 2048..3072, Z -2048..-1024; dfhost.terrain.Tiles) */
    static String tile(float x, float z) {
        int c = (int) Math.floor(x / 1024f) + 16, r = 16 - (int) Math.floor(z / 1024f);
        return (c >= 0 && c < 26 ? String.valueOf((char) ('A' + c)) : "?") + r;
    }

    static void walkAway() {
        if (openAt.isEmpty()) return;
        Map<Integer, beo> on = DfAuction.bodies();
        for (Iterator<Map.Entry<Integer, String>> it = openAt.entrySet().iterator(); it.hasNext();) {
            Map.Entry<Integer, String> e = it.next();
            beo body = on.get(e.getKey());
            if (body == null) {
                it.remove();
                continue;
            }
            if (channels.containsKey(e.getKey()) || near(body) != null) continue;
            it.remove();
            jis p = DfAuction.pso(body);
            if (p != null) machine(p, "close");
        }
    }

    static void command(DfChatCommands.Ctx c) throws Exception {
        beo body = DfChatCommands.body(c.pso);
        if (body == null) return;
        if (fileStamp < 0) readConfig();
        String sub = c.args.length == 0 ? "open" : c.args[0].toLowerCase(Locale.ROOT);
        int m = DfPortal.m(body);
        if (sub.equals("bye")) {
            openAt.remove(Integer.valueOf(m));
            return;
        }
        if (sub.equals("cancel")) {
            Channel ch = channels.get(Integer.valueOf(m));
            if (ch != null) finish(ch, "cancelled", true);
            return;
        }
        if (!enabled) {
            err(c.pso, "The Portal Network is closed right now.");
            return;
        }
        Object[] nr = near(body);
        if (nr == null) {
            err(c.pso, "You need to be within " + Math.round(useRange) + " m of a Portal Chamber.");
            machine(c.pso, "close");
            return;
        }
        Chamber here = (Chamber) nr[0];
        if (sub.equals("open")) {
            open(c.pso, body, here);
        } else if (sub.equals("go")) {
            Chamber to = c.args.length > 1 ? byId(c.rest(1)) : null;
            if (to == null) {
                err(c.pso, "No such destination.");
                return;
            }
            go(c.pso, body, here, to);
        } else err(c.pso, "Usage: !pnet open | go <id> | cancel");
    }

    // ------------------------------------------------------------------ the channel (DfPortal's rules)

    static final class Channel {
        beo player;
        jis pso;
        int m;
        Chamber from, to;
        SFVector3 start0;
        float health;
        long start;
    }

    static final Map<Integer, Channel> channels = new HashMap<Integer, Channel>();

    static void go(jis pso, beo body, Chamber here, Chamber to) {
        int m = DfPortal.m(body);
        if (to == here) {
            err(pso, "You are at the " + here.name + " chamber already.");
            return;
        }
        if (channels.containsKey(Integer.valueOf(m))) {
            err(pso, "You are already travelling - cancel first.");
            return;
        }
        String bad = DfPortal.blocker(body);
        if (bad != null) {
            refused++;
            err(pso, "You cannot use the portal: " + DfPortal.words(bad) + ".");
            machine(pso, "cancel " + bad + "|" + DfPortal.words(bad));
            return;
        }
        long cost = costTo(to);
        if (cost > 0) {
            long have = DfAuction.totalGold(body);
            if (have < cost) {
                refused++;
                err(pso, "Travelling to " + to.name + " costs " + cost + " gold; you carry and bank " + have + ".");
                return;
            }
        }
        Channel ch = new Channel();
        ch.player = body;
        ch.pso = pso;
        ch.m = m;
        ch.from = here;
        ch.to = to;
        ch.start0 = new SFVector3(body.bu().getPosition());
        ch.health = DfPortal.health(body);
        ch.start = System.currentTimeMillis();
        int secs = (int) Math.round(channelSeconds);
        if (secs <= 0) {
            teleport(ch);
            return;
        }
        channels.put(Integer.valueOf(m), ch);
        started++;
        machine(pso, "start " + secs + "|" + to.name);
        portalBar(pso, "start " + secs + " the Portal Network");
        DfChatCommands.say(pso, "Travelling to " + to.name + " in " + secs + " s - stand still; moving, a hit or damage interrupts it.", false);
        log(DfAuction.who(body) + " channels " + here.name + " -> " + to.name + " for " + secs + " s from " + ch.start0 + " (health " + ch.health + ")");
    }

    static void tickChannels(long now) {
        for (Iterator<Channel> it = new ArrayList<Channel>(channels.values()).iterator(); it.hasNext();) {
            Channel c = it.next();
            try {
                String bad = c.player.bu() == null || c.player.Kw() == null ? "gone" : DfPortal.blocker(c.player);
                if (bad == null) {
                    SFVector3 p = c.player.bu().getPosition();
                    float dx = p.x - c.start0.x, dy = p.y - c.start0.y, dz = p.z - c.start0.z;
                    if (Math.sqrt(dx * dx + dy * dy + dz * dz) > moveTolerance) bad = "moved";
                }
                if (bad == null) {
                    float h = DfPortal.health(c.player);
                    if (h < c.health - 0.01f) bad = "damage";
                    else if (h > c.health) c.health = h;   // regeneration / healing does not count
                }
                if (bad != null) {
                    finish(c, bad, true);
                    continue;
                }
                if (now - c.start >= (long) (channelSeconds * 1000)) {
                    channels.remove(Integer.valueOf(c.m));
                    teleport(c);
                }
            } catch (Throwable e) {
                channels.remove(Integer.valueOf(c.m));
                log(c.m + " channel failed: " + e);
                try {
                    machine(c.pso, "cancel gone|the portal failed - try again");
                    portalBar(c.pso, "cancel gone");
                } catch (Throwable ignored) {
                }
            }
        }
    }

    static String why(String code) {
        if (code.equals("cancelled")) return "you cancelled";
        return DfPortal.words(code);
    }

    static void finish(Channel c, String code, boolean tell) {
        if (channels.remove(Integer.valueOf(c.m)) == null) return;
        cancelled++;
        if (tell) {
            machine(c.pso, "cancel " + code + "|" + why(code));
            portalBar(c.pso, "cancel " + (code.equals("cancelled") ? "gone" : code));
            DfChatCommands.say(c.pso, "Portal travel interrupted: " + why(code) + ".", !code.equals("cancelled"));
        }
        log(c.m + " channel " + c.from.name + " -> " + c.to.name + " interrupted: " + code);
    }

    /** cost hook, then 11052 bts TELEPORTING to the session (the path of DfPortal.teleport) with a safe arrival spot */
    static void teleport(Channel c) {
        arw session = c.player.yg();
        if (session == null) {
            machine(c.pso, "cancel gone|no session");
            return;
        }
        long cost = costTo(c.to);
        if (cost > 0) {
            String paid = charge(c.player, cost);
            if (paid != null) {
                machine(c.pso, "cancel cost|" + paid);
                portalBar(c.pso, "cancel gone");
                err(c.pso, paid);
                return;
            }
        }
        SFVector3 spot = arrival(c.to, c.m, "portal network " + c.from.id + " -> " + c.to.id + " of " + c.m);
        bts b = (bts) c.player.getMessageDelegator().a(11052, c.player.getGUID(), session.getGUID());
        b.a(SFSessionObjectPlayer$LimboStates.TELEPORTING);
        b.Position = spot;
        done++;
        machine(c.pso, "done " + c.to.name);
        portalBar(c.pso, "done the Portal Network");
        openAt.remove(Integer.valueOf(c.m));
        log(c.m + " teleport " + c.from.name + " -> " + c.to.name + " at " + spot + (cost > 0 ? " (paid " + cost + " gold)" : "") + " after "
                + (System.currentTimeMillis() - c.start) / 1000.0 + " s");
        ((esw) session).receiveMessage(b);
    }

    /** the spot arriveDistance m in front of the chamber's steps (front = local -Z = (-sin rot, -cos rot); 0 = the walkable centre of
     *  the platform), made free by the shared safe-arrival rule */
    static SFVector3 arrival(Chamber to, int m, String why) {
        SFVector3 t = new SFVector3(to.x - arriveDistance * (float) Math.sin(to.rot), to.y + 0.3f, to.z - arriveDistance * (float) Math.cos(to.rot));
        try {
            SFVector3 s = DfSafeArrival.teleport(t, m, why);
            return s != null ? s : t;
        } catch (Throwable e) {
            log("safe arrival failed (" + e + ") - the plain spot");
            return t;
        }
    }

    /** [cost hook] gold from the backpack first, then the bank (DfCraftPrepare.pay), saved at once; null = paid, else the reason */
    static String charge(beo body, long cost) {
        gxu pack = DfAuction.pack(body), bank = DfAuction.bank(body);
        if (pack == null || bank == null) return "Your gold could not be reached - travel cancelled.";
        long[] paid = DfCraftPrepare.pay(pack, bank, cost, null);
        if (paid == null) return "Travelling costs " + cost + " gold - you do not have enough.";
        try {
            DfBank.saveSoon(body);
        } catch (Throwable e) {
            log("save after the portal fee: " + e);
        }
        log("fee " + cost + " gold from " + DfAuction.who(body) + " (backpack " + paid[0] + ", bank " + paid[1] + ")");
        return null;
    }

    // ------------------------------------------------------------------ GM

    static void gm(DfChatCommands.Ctx c) throws Exception {
        if (fileStamp < 0) readConfig();
        String sub = c.args.length == 0 ? "status" : c.args[0].toLowerCase(Locale.ROOT);
        beo body = DfChatCommands.body(c.pso);
        if (sub.equals("status")) {
            c.say(report());
            c.say("  file " + file().getAbsolutePath() + ", body " + body());
        } else if (sub.equals("list")) {
            SFVector3 p = body == null ? null : DfAuction.pos(body);
            for (Chamber k : chambers.values()) {
                String d = p == null ? "" : String.format(Locale.ROOT, ", %.0f m away", Math.hypot(k.x - p.x, k.z - p.z));
                c.say(String.format(Locale.ROOT, "%s: %s%s (%s, %s) [%.1f, %.1f, %.1f] %s rot %.2f%s%s", k.id, k.name, k.capital ? " (capital)" : "",
                        k.world() ? "world portal" : k.race, k.region, k.x, k.y, k.z, tile(k.x, k.z), k.rot, k.spawned ? "" : " NOT PLACED", d));
            }
        } else if (sub.equals("tp")) {
            Chamber k = c.args.length > 1 ? byId(c.rest(1)) : null;
            if (k == null || body == null) {
                c.error("Usage: !portalgm tp <id> (see !portalgm list)");
                return;
            }
            arw session = body.yg();
            if (session == null) return;
            bts b = (bts) body.getMessageDelegator().a(11052, body.getGUID(), session.getGUID());
            b.a(SFSessionObjectPlayer$LimboStates.TELEPORTING);
            b.Position = arrival(k, DfPortal.m(body), "portalgm tp " + k.id);
            c.say("Teleporting to the " + k.name + " chamber.");
            ((esw) session).receiveMessage(b);
        } else if (sub.equals("move")) {
            Chamber k = c.args.length > 1 ? byId(c.args[1]) : null;
            SFVector3 p = body == null ? null : DfAuction.pos(body);
            if (k == null || c.args.length < 3 || !c.args[2].equalsIgnoreCase("here") || p == null) {
                c.error("Usage: !portalgm move <id> here [turn degrees] (see !portalgm list)");
                return;
            }
            float yaw = k.rot;
            try {
                yaw = body.bu().getRotation().bPc() + (float) Math.PI;   // the steps (local -Z) face where the GM looks
            } catch (Throwable t) {
                log("GM facing: " + t);
            }
            if (c.args.length > 3) {
                try {
                    yaw += (float) Math.toRadians(Double.parseDouble(c.args[3]));
                } catch (NumberFormatException e) {
                    c.error("turn degrees must be a number, e.g. !portalgm move " + k.id + " here 180");
                    return;
                }
            }
            yaw = (float) Math.atan2(Math.sin(yaw), Math.cos(yaw));
            int removed = despawn(k);
            k.x = p.x;
            k.y = p.y;
            k.z = p.z;
            k.rot = yaw;
            writeConfig(false);
            fileStamp = file().lastModified();   // our own write: no re-read / respawn round
            Object vm = jej.gcl.br(bvd.cWF);
            if (vm instanceof esw) {
                writeVendorFile(DfAuction.vendorDir(), k);
                spawn((esw) vm, k);
            }
            k.spawned = true;
            scanAt = System.currentTimeMillis() + 3000;
            gmMoves++;
            log("GM " + c.pso.kQ() + " moved the " + k.name + " chamber to " + String.format(Locale.ROOT, "[%.1f, %.1f, %.1f] rot %.2f", p.x, p.y, p.z, yaw));
            c.say("Saved. The " + k.name + " Portal Chamber stands here now, facing where you look" + (removed > 0 ? " (the old one was removed)." : "."));
        } else if (sub.equals("reset")) {
            Chamber k = c.args.length > 1 ? byId(c.args[1]) : null;
            Chamber d = null;
            for (String line : DEFAULTS) if (k != null && line.startsWith(k.id + "|")) d = parse(k.id, line.substring(line.indexOf('|') + 1));
            if (k == null || d == null) {
                c.error("Usage: !portalgm reset <id> (a chamber of the default list)");
                return;
            }
            despawn(k);
            k.x = d.x;
            k.y = d.y;
            k.z = d.z;
            k.rot = d.rot;
            k.spawned = false;
            writeConfig(false);
            fileStamp = file().lastModified();
            placeAt = 0;
            log("GM " + c.pso.kQ() + " reset the " + k.name + " chamber to its default spot");
            c.say("The " + k.name + " chamber goes back to its default spot.");
        } else if (sub.equals("respawn")) {
            int n = 0;
            for (Chamber k : chambers.values()) {
                if (c.args.length > 1 && !k.id.equalsIgnoreCase(c.args[1])) continue;
                despawn(k);
                k.spawned = false;
                n++;
            }
            usedRes = null;
            placeAt = 0;
            firstTick = System.currentTimeMillis() - 20000;
            c.say(n + " chamber(s) will be placed again within a few seconds.");
        } else c.error("Usage: " + GM_DETAILS[0]);
    }

    // ------------------------------------------------------------------ lines + log

    static void machine(jis pso, String s) {
        try {
            pso.g(SFChatConstants$ChatNotificationType.NOTIFICATION_GENERIC, new hbe[]{new lns("[pnet] " + s)});
        } catch (Throwable t) {
            log("machine line: " + t);
        }
    }

    /** the dungeon portals' centre-screen channel bar (DfUiPortalBar): "[portal] start <s> <name>" / cancel <code> / done */
    static void portalBar(jis pso, String s) {
        try {
            pso.g(SFChatConstants$ChatNotificationType.NOTIFICATION_GENERIC, new hbe[]{new lns("[portal] " + s)});
        } catch (Throwable t) {
            log("bar line: " + t);
        }
    }

    static void err(jis pso, String text) {
        DfChatCommands.say(pso, text, true);
        machine(pso, "error " + text);
    }

    static void log(String s) {
        try {
            dfhost.HostBridge.hostLog("[pnet] " + s);
        } catch (Throwable e) {
            dkh.c(3, "DfPortalNet", s);
        }
    }

    public static String report() {
        int placed = 0;
        for (Chamber c : chambers.values()) if (c.spawned) placed++;
        return "portal network: " + (enabled ? "" : "CLOSED ") + chambers.size() + " chambers (" + placed + " placed, body " + (usedRes == null ? "?" : usedRes) + "), channel "
                + channelSeconds + " s, cost " + costGold + "; uses " + used + ", started " + started + ", done " + done + ", interrupted " + cancelled + ", refused "
                + refused + ", channelling " + channels.size() + ", GM moves " + gmMoves;
    }
}
