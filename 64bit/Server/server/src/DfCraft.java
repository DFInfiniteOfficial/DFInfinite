/*
 * [crafting window 2026-10-31, Research/Notes/CRAFTING_UI_DESIGN.md] The server side of the new crafting window (GameLogic, default
 * package, game classes). Crafting itself is unchanged: the window sends the game's own perform request (cgs, ConfigType 16,
 * recipe + repeat count) and the game's crafting skill (lzt) checks the station, the tool, the skill and the materials ON THE
 * PERSON as before. This class only answers what the client cannot know or must not decide:
 *   !craft open <skill>,..       the station's city, the character's favourites / recent recipes, and how much of every crafting
 *                                material / tool type the BANK holds (all tabs);
 *   !craft fav <res> <0|1>       favourite on / off (per character, state <dir>/chars/<M>.txt);
 *   !craft recent <res>          a recipe was crafted (the window's Recent list);
 *   !craft stop <skill>          the running crafting series stops after the current item (the game's repeat count set to 0;
 *                                nothing is lost: the current item finishes as the game decides);
 *   !craft quote <skill> <res> <qty>              Prepare bag: what it would pack, the shortfall, the prices, the total;
 *   !craft prepare <skill> <res> <qty> <deliver 0|1> <total>   Prepare bag: build it (DfCraftPrepare);
 *   !craft deliver               the bag prepared last into the backpack (the window's follow-up question).
 * Answers are "[craft] ..." machine lines (NOTIFICATION_GENERIC; the client's em hides them):
 *   [craft] open <city>|<fav,..>|<recent,..>|<prepare 0|1>|<fee>|<delivery fee>
 *   [craft] bank <res>:<qty>,...   (several lines)      [craft] bankend <types>
 *   [craft] lists <fav,..>|<recent,..>                   [craft] notice <text>      [craft] error <text>
 *   [craft] stopped <skill>
 *   [craft] quote ...  /  [craft] done ...  /  [craft] delivered ...  (DfCraftPrepare)
 * Config: <dir>/craft.properties (re-read every 10 s; template 64bit/Server/server/craft.properties.template).
 */
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import spenefett.gamelogic.framework.object.chat.SFChatConstants$ChatNotificationType;
import spenefett.gamelogic.framework.object.session.SFSessionConstants$SessionTypes;
import spenefett.util.SFVector3;

public final class DfCraft {
    private DfCraft() {
    }

    static final String[] DETAILS = {
        "Crafting window helper (the crafting window of a workstation uses it): bank counts, favourites, recent recipes, stop a series,",
        "and Prepare bag: !craft quote <skill> <res> <qty> / !craft prepare <skill> <res> <qty> <deliver 0|1> <total>.",
        "Crafting itself is the game's: materials and tool must be in your backpack."};

    static final String DIR = System.getProperty("dfhost.craft.dir", "../craft");
    static final int MAX_RECENT = 12, MAX_FAV = 60;

    // config (craft.properties)
    static volatile boolean prepareOn = true;
    static volatile long fee = 1000, deliveryFee = 2000;
    static volatile double vendorFactor = 1.0;
    static volatile String bagType = "r_Bag";
    static long fileStamp = -1, nextFileCheck = 0;
    static boolean registered;
    static int opens, favs, stops, quotes, prepared, refused;

    // ------------------------------------------------------------------ hooks (dfhost.ChatCommandRelay)

    public static synchronized void register() {
        if (registered) return;
        registered = true;
        DfChatCommands.register("craft", "[open | fav <res> <0|1> | stop <skill> | quote ... | prepare ... | deliver]", "crafting window helper (bank counts, favourites, Prepare bag)",
                DETAILS, DfChatCommands.PLAYER, new DfChatCommands.Handler() {
                    public void run(DfChatCommands.Ctx c) throws Exception {
                        command(c);
                    }
                });
    }

    /** GameLogic game thread, every tick */
    public static void tick() {
        long now = System.currentTimeMillis();
        try {
            DfCraftPrepare.tick();
        } catch (Throwable e) {
            log("prepare tick: " + e);
        }
        if (now < nextFileCheck) return;
        nextFileCheck = now + 10000;
        try {
            readConfig();
        } catch (Throwable e) {
            log("config: " + e);
        }
    }

    static File dir() {
        File d = new File(DIR);
        if (!d.exists()) d.mkdirs();
        return d;
    }

    static void readConfig() {
        File f = new File(dir(), "craft.properties");
        long st = f.exists() ? f.lastModified() : 0;
        if (st == fileStamp) return;
        fileStamp = st;
        Properties p = new Properties();
        if (st != 0) {
            try {
                FileInputStream in = new FileInputStream(f);
                try {
                    p.load(in);
                } finally {
                    in.close();
                }
            } catch (IOException e) {
                log("config " + f + ": " + e);
            }
        }
        prepareOn = !"false".equalsIgnoreCase(p.getProperty("prepare.enabled", "true").trim());
        fee = pl(p, "prepare.fee", 1000);
        deliveryFee = pl(p, "prepare.deliveryFee", 2000);
        try {
            vendorFactor = Math.max(0.0, Double.parseDouble(p.getProperty("prepare.vendorPriceFactor", "1.0").trim()));
        } catch (NumberFormatException e) {
            vendorFactor = 1.0;
        }
        bagType = p.getProperty("prepare.bagType", "r_Bag").trim();
        log("config: prepare.enabled=" + prepareOn + " prepare.fee=" + fee + " prepare.deliveryFee=" + deliveryFee + " prepare.vendorPriceFactor="
                + vendorFactor + " prepare.bagType=" + bagType);
    }

    static long pl(Properties p, String k, long def) {
        try {
            return Math.max(0, Long.parseLong(p.getProperty(k, String.valueOf(def)).trim()));
        } catch (NumberFormatException e) {
            return def;
        }
    }

    // ------------------------------------------------------------------ per character lists (favourites, recent)

    static final class Lists {
        final LinkedHashSet<Integer> fav = new LinkedHashSet<Integer>();
        final List<Integer> recent = new ArrayList<Integer>();
    }

    static final Map<Integer, Lists> lists = new HashMap<Integer, Lists>();

    static File charFile(int m) {
        File d = new File(dir(), "chars");
        if (!d.exists()) d.mkdirs();
        return new File(d, m + ".txt");
    }

    static Lists lists(int m) {
        Lists l = lists.get(Integer.valueOf(m));
        if (l != null) return l;
        l = new Lists();
        File f = charFile(m);
        if (f.exists()) {
            Properties p = new Properties();
            try {
                FileInputStream in = new FileInputStream(f);
                try {
                    p.load(in);
                } finally {
                    in.close();
                }
            } catch (IOException e) {
                log("read " + f + ": " + e);
            }
            for (int r : ints(p.getProperty("fav", ""))) l.fav.add(Integer.valueOf(r));
            for (int r : ints(p.getProperty("recent", ""))) l.recent.add(Integer.valueOf(r));
        }
        lists.put(Integer.valueOf(m), l);
        return l;
    }

    static void write(int m, Lists l) {
        File f = charFile(m), tmp = new File(f.getPath() + ".tmp");
        try {
            FileOutputStream o = new FileOutputStream(tmp);
            try {
                Writer w = new OutputStreamWriter(o, "UTF-8");
                w.write("fav=" + csv(l.fav) + "\nrecent=" + csv(l.recent) + "\n");
                w.flush();
                o.getFD().sync();
            } finally {
                o.close();
            }
            if (f.exists() && !f.delete()) throw new IOException("cannot replace " + f);
            if (!tmp.renameTo(f)) throw new IOException("cannot rename " + tmp);
        } catch (IOException e) {
            log("write " + f + ": " + e);
        }
    }

    static List<Integer> ints(String s) {
        List<Integer> r = new ArrayList<Integer>();
        for (String x : s.split(",")) {
            try {
                if (x.trim().length() > 0) r.add(Integer.valueOf(Integer.parseInt(x.trim())));
            } catch (NumberFormatException e) {
                // skip
            }
        }
        return r;
    }

    static String csv(Collection<Integer> c) {
        StringBuilder b = new StringBuilder();
        for (Integer i : c) b.append(b.length() > 0 ? "," : "").append(i);
        return b.toString();
    }

    // ------------------------------------------------------------------ commands

    static void command(DfChatCommands.Ctx c) throws Exception {
        beo body = DfChatCommands.body(c.pso);
        if (body == null) {
            c.error("Crafting: your character is not in the world.");
            return;
        }
        int m = body.getGUID().getObjectSpaceGUID();
        String sub = c.args.length == 0 ? "" : c.args[0].toLowerCase();
        if (sub.equals("open")) {
            opens++;
            open(c.pso, body, c.args.length > 1 ? ints(c.args[1]) : new ArrayList<Integer>());
        } else if (sub.equals("fav") && c.args.length >= 3) {
            int res = ip(c.args[1]);
            Lists l = lists(m);
            if (res > 0 && hsj.bvJ().getName(res) != null) {
                if (c.args[2].equals("1")) {
                    if (l.fav.size() < MAX_FAV) l.fav.add(Integer.valueOf(res));
                } else l.fav.remove(Integer.valueOf(res));
                favs++;
                write(m, l);
            }
            machine(c.pso, "lists " + csv(l.fav) + "|" + csv(l.recent));
        } else if (sub.equals("recent") && c.args.length >= 2) {
            int res = ip(c.args[1]);
            Lists l = lists(m);
            if (res > 0 && hsj.bvJ().getName(res) != null) {
                l.recent.remove(Integer.valueOf(res));
                l.recent.add(0, Integer.valueOf(res));
                while (l.recent.size() > MAX_RECENT) l.recent.remove(l.recent.size() - 1);
                write(m, l);
            }
            machine(c.pso, "lists " + csv(l.fav) + "|" + csv(l.recent));
        } else if (sub.equals("stop") && c.args.length >= 2) {
            stop(c.pso, body, ip(c.args[1]));
        } else if (sub.equals("quote") && c.args.length >= 4) {
            quotes++;
            DfCraftPrepare.quote(c.pso, body, DfCraftPrepare.recipeKit(body, ip(c.args[1]), ip(c.args[2]), ip(c.args[3])));
        } else if (sub.equals("prepare") && c.args.length >= 6) {
            DfCraftPrepare.prepare(c.pso, body, DfCraftPrepare.recipeKit(body, ip(c.args[1]), ip(c.args[2]), ip(c.args[3])), c.args[4].equals("1"), lp(c.args[5]));
        } else if (sub.equals("deliver")) {
            DfCraftPrepare.deliver(c.pso, body, "craft");
        } else {
            c.error("Usage: !craft open | fav <res> <0|1> | stop <skill> | quote <skill> <res> <qty> | prepare <skill> <res> <qty> <deliver 0|1> <total>");
        }
    }

    static int ip(String s) {
        try {
            return Integer.parseInt(s.trim());
        } catch (Throwable e) {
            return -1;
        }
    }

    static long lp(String s) {
        try {
            return Long.parseLong(s.trim());
        } catch (Throwable e) {
            return -1;
        }
    }

    /** !craft open: city, lists, the prepare settings, then the bank's counts of every crafting material and tool type */
    static void open(jis pso, beo body, List<Integer> skills) {
        Lists l = lists(body.getGUID().getObjectSpaceGUID());
        machine(pso, "open " + city(body) + "|" + csv(l.fav) + "|" + csv(l.recent) + "|" + (prepareOn ? 1 : 0) + "|" + fee + "|" + deliveryFee);
        Set<Integer> types = materialTypes(body, skills);
        Map<Integer, Integer> have = bankCounts(body, types);
        StringBuilder line = new StringBuilder();
        for (Map.Entry<Integer, Integer> e : have.entrySet()) {
            if (e.getValue().intValue() <= 0) continue;
            String one = e.getKey() + ":" + e.getValue();
            if (line.length() + one.length() > 1400) {
                machine(pso, "bank " + line);
                line.setLength(0);
            }
            line.append(line.length() > 0 ? "," : "").append(one);
        }
        if (line.length() > 0) machine(pso, "bank " + line);
        machine(pso, "bankend " + have.size());
    }

    /** every ingredient type of the game's crafting recipes, plus the tool type of each given crafting skill */
    static Set<Integer> materialTypes(beo body, List<Integer> skills) {
        Set<Integer> r = new HashSet<Integer>();
        int[] maps = euj.aIm();
        for (int k = 0; k < maps.length; k++) {
            Map map = euj.ry(maps[k]);
            if (map == null) continue;
            for (Object o : map.values()) {
                if (!(o instanceof aax) || ((aax) o).Ingredients == null) continue;
                for (hou h : ((aax) o).Ingredients) if (h != null && h.ResourceType > 0) r.add(Integer.valueOf(h.ResourceType));
            }
        }
        for (Integer s : skills) {
            int tool = toolType(body, s.intValue());
            if (tool > 0) r.add(Integer.valueOf(tool));
        }
        return r;
    }

    /** the crafting tool type of a skill (euj.n's first ingredient: the skill's tool constraint), or 0 */
    static int toolType(beo body, int skill) {
        try {
            kor k = body.aty().jm(skill);
            if (!(k instanceof loa)) return 0;
            Map map = euj.rA(skill);
            if (map == null) return 0;
            for (Object o : map.values()) {
                if (!(o instanceof aax)) continue;
                hou[] all = euj.n(k, (aax) o);
                return all != null && all.length > 0 && all[0] != null ? all[0].ResourceType : 0;
            }
        } catch (Throwable e) {
            log("toolType " + skill + ": " + e);
        }
        return 0;
    }

    /** type t counts for the wanted type w: the same type or a type under it in the resource tree */
    static boolean counts(int t, int w) {
        return t == w || hsj.bvJ().isDescendant(t, w);
    }

    /** a bank item that lies loose at the top level of a tab (not inside a bag: bags in the bank, prepared ones too, are kept whole) */
    static boolean loose(gxu bank, DfBank.Hit h) {
        if (!h.live) return !h.inside;
        try {
            aji n = bank == null || h.item == null ? null : bank.ccW().fp(h.item.getGUID());
            return n != null && n.xy() == bank.ccW().api();
        } catch (Throwable e) {
            return false;
        }
    }

    /** how much of each wanted type lies loose in the bank (every tab; items inside bags are not counted) */
    static Map<Integer, Integer> bankCounts(beo body, Set<Integer> wanted) {
        Map<Integer, Integer> r = new HashMap<Integer, Integer>();
        for (Integer w : wanted) r.put(w, Integer.valueOf(0));
        gxu bank = DfAuction.bank(body);
        List<DfBank.Hit> hits = DfBank.find(body, 0);
        for (DfBank.Hit h : hits) {
            if (h.res <= 0 || h.res == DfAuction.gold() || !loose(bank, h)) continue;
            for (Integer w : wanted) {
                if (counts(h.res, w.intValue())) r.put(w, Integer.valueOf(r.get(w).intValue() + h.qty));
            }
        }
        return r;
    }

    /** the capital whose bank is nearest (within 1.5 km), or "" */
    static String city(beo body) {
        try {
            SFVector3 p = DfAuction.pos(body);
            if (p == null) return "";
            String best = "";
            float bd = 1500f;
            for (DfAuction.City c : DfAuction.cities) {
                float dx = p.x - c.x, dz = p.z - c.z;
                float d = (float) Math.sqrt(dx * dx + dz * dz);
                if (d < bd) {
                    bd = d;
                    best = c.name;
                }
            }
            return best.replace('|', ' ');
        } catch (Throwable e) {
            return "";
        }
    }

    /** !craft stop <skill>: the running series of that crafting skill ends after the current item */
    static void stop(jis pso, beo body, int skill) {
        try {
            kor k = skill > 0 ? body.aty().jm(skill) : null;
            if (!(k instanceof loa)) {
                notice(pso, "That is not one of your crafting skills.");
                return;
            }
            lca r = ((loa) k).cnW();
            if (r.dBD > 0 && r.dBE > 0) {
                log(who(body) + " stopped a series of " + DfAuction.name(r.dBD) + " (" + r.dBE + " left) on " + hsj.bvK().getName(skill));
                r.dBE = 0;
                stops++;
            }
            machine(pso, "stopped " + skill);
        } catch (Throwable e) {
            log("stop: " + e);
            notice(pso, "Could not stop the series.");
        }
    }

    // ------------------------------------------------------------------ the crafting session (station)

    /** the character's open crafting session: the workstation type, or 0 when he is not at a station */
    static int station(beo body) {
        try {
            cbg h = body.Kv().c(SFSessionConstants$SessionTypes.SESSION_CRAFTING);
            return h instanceof cgf ? ((cgf) h).adp() : 0;
        } catch (Throwable e) {
            return 0;
        }
    }

    /** the crafting skills the open session offers (cgf.akk), or null */
    static int[] stationSkills(beo body) {
        try {
            cbg h = body.Kv().c(SFSessionConstants$SessionTypes.SESSION_CRAFTING);
            if (!(h instanceof cgf) || ((cgf) h).adp() <= 0) return null;
            java.lang.reflect.Field f = cgf.class.getDeclaredField("akk");
            f.setAccessible(true);
            return (int[]) f.get(h);
        } catch (Throwable e) {
            log("stationSkills: " + e);
            return null;
        }
    }

    // ------------------------------------------------------------------ lines, log

    static void machine(jis pso, String m) {
        machine(pso, "craft", m);
    }

    /** a "[prefix] ..." machine line (Prepare bag users other than the crafting window pass their own prefix) */
    static void machine(jis pso, String prefix, String m) {
        try {
            pso.g(SFChatConstants$ChatNotificationType.NOTIFICATION_GENERIC, new hbe[]{new lns("[" + prefix + "] " + m)});
        } catch (Throwable e) {
            log("send failed: " + e);
        }
    }

    static void notice(jis pso, String text) {
        machine(pso, "notice " + text);
    }

    static String who(beo body) {
        return DfSkillExt.who(body) + " (M=" + body.getGUID().getObjectSpaceGUID() + ")";
    }

    static void audit(String s) {
        String line = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT).format(new Date()) + " " + s + "\n";
        try {
            FileOutputStream o = new FileOutputStream(new File(dir(), "audit.log"), true);
            try {
                o.write(line.getBytes("UTF-8"));
                o.getFD().sync();
            } finally {
                o.close();
            }
        } catch (IOException e) {
            log("audit: " + e + " - " + s);
        }
        log(s);
    }

    static void log(String s) {
        try {
            dfhost.HostBridge.hostLog("[craft] " + s);
        } catch (Throwable e) {
            dkh.c(3, "DfCraft", s);
        }
    }

    public static String report() {
        return "craft: opens=" + opens + " favs=" + favs + " stops=" + stops + " quotes=" + quotes + " prepared=" + prepared + " refused=" + refused
                + " prepare=" + (prepareOn ? "on" : "off") + " fee=" + fee + " delivery=" + deliveryFee;
    }
}
