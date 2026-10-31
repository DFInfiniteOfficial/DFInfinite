package dfhost.quests;

import java.io.File;
import java.io.RandomAccessFile;
import java.lang.reflect.Method;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import dfhost.cluster.NodeLink;
import dfhost.frontend.Guid;
import dfhost.frontend.Msgs;
import dfhost.frontend.NodeLinks;
import dfhost.proxy.ProxyCodec;
import dfhost.proxy.ProxyTable;

/**
 * [quest chains 2026-10-22] Headless walk-through of quest chains (TEST ONLY; Source/notes/quest_chains_impl.md).
 * Plays the Frontend and the client's Java for one character like {@link QuestProbe}, then for each chain
 * {@code ID@x,y,z} (complex quest id @ the quest giver's position):
 * <ol>
 * <li>moves next to the giver, "uses" every vendor seen (11777 jeq) and waits for the 11788 bif offers;</li>
 * <li>logs the offer / refusal of quest ID (ctT ids + ctU verify results) and accepts it with 11785 ho;</li>
 * <li>follows the GL's own quest messages through the GL log lines of {@link QuestTapMain} and plays the world events
 *     the real client would cause: a kill of a registered target type is the 10249 ec the PSO sends after a kill
 *     (jis.a(List..) KILL_QUEST), a talk / turn-in is the client's 9222 zq "drop on target" to the player object that
 *     makes the PSO send 10246 csy (beo.a(zq) -> jis.kX), with the target the vendor registered (10243 kqp aaC);</li>
 * <li>stops when the quest leaves the active list and appears in the solved list (10264 dlt evw 2 / 1) and reports
 *     the sub-quest steps, the reward messages (7964 fuk items, 10247 gga glory, 10267 jvf titles) and the journal
 *     queries (evw 7 diary details before and after).</li>
 * </ol>
 * Sub quests of type GATHER / CREATE_OBJECT need items and are reported as "not walkable headless".
 * [quest targets 2026-10-23] USE_SKILL_ON_OBJECT steps with the skill s_Use Object are played like the real client's F:
 * the GL (QuestTapMain, -Ddfhost.questTargets.list=true) logs every placed quest target object ("quest-target: res=..
 * guid=.. mesh=.. at=x,y,z") and its use-skill registrations ("skill={skillType=res@cq}"); the walk moves next to the
 * object of the registered resource and sends 4617 cgs s_Use Object {ConfigType 0x2C, TargetObjectGUID = the object,
 * IU = its mesh, TargetResourceType, TargetPosition} to the player object (kcn -> 1028 range check -> dgy -> 10253).
 * <pre>
 * java -cp ...;classes;test1048.jar dfhost.quests.QuestChainWalk gld=127.0.0.1:48101 listen=300@48001,102@48002
 *      account=1 name=tester character=50000 clientNode=1024 gldLog=.. glLog=.. reqs=false
 *      chains=791@-10550,238,-3672;792@-10550,238,-3672
 * </pre>
 */
public final class QuestChainWalk implements NodeLinks.Sink {
    static final int P_IBS = 411, P_FXC = 414, P_DFU = 50, P_FFX = 416, P_DLT = 894, P_LHI = 895, P_BIF = 480, P_HO = 482;
    static final int P_BRV = 368, P_EXX = 799, P_MQ = 125, P_JEQ = 680, P_EC = 460, P_ZQ = 1204, P_CQB = 1205, P_CSY = 453;

    private final LinkedBlockingQueue<Object[]> inbox = new LinkedBlockingQueue<Object[]>();
    private Msgs msgs;
    private NodeLinks links;
    private long clientOs, sessionGuid, psoGuid, charObj;
    private int sessionNode, clientNode, character;
    private boolean sentFfx;
    private int tag = 100;
    private final List<Object[]> offers = new ArrayList<Object[]>();
    private final LinkedHashSet<Long> vendorObjects = new LinkedHashSet<Long>();
    private final LinkedHashSet<Long> usedVendors = new LinkedHashSet<Long>();
    private File glLog;
    private long glPos;
    private final List<String> summary = new ArrayList<String>();
    private Boolean lastDropAnswer;
    private int refusedAs = -1;
    /** extraKills=N: N more kill reports right after a kill step completed (an AoE / two kills in one tick). */
    private int extraKills;
    private final List<String> rewardLines = new ArrayList<String>();
    static final int S_USE_OBJECT = 203527855;
    /** placed quest target objects from the GL log: {res, guid, mesh, x, y, z} */
    private final List<long[]> qtargets = new ArrayList<long[]>();
    private final List<float[]> qtargetPos = new ArrayList<float[]>();
    private int hq = 1;

    public static void main(String[] args) throws Exception {
        Map<String, String> a = new HashMap<String, String>();
        for (String s : args) {
            int eq = s.indexOf('=');
            if (eq > 0) a.put(s.substring(0, eq), s.substring(eq + 1));
        }
        System.exit(new QuestChainWalk().run(a));
    }

    private static String opt(Map<String, String> a, String k, String d) { return a.containsKey(k) ? a.get(k) : d; }

    public void onNodeFrame(int fromNode, NodeLink link, NodeLink.Frame f) {
        Integer n = links == null ? null : links.nodeOf(link);
        inbox.offer(new Object[] {n == null ? fromNode : n, f});
    }

    public void log(String m) {
        System.out.println(new SimpleDateFormat("HH:mm:ss.SSS", Locale.ROOT).format(new Date()) + " chain-walk: " + m);
        System.out.flush();
    }

    private int run(Map<String, String> a) throws Exception {
        msgs = new Msgs(new ProxyCodec(ProxyTable.loadDefault()));
        int account = Integer.parseInt(opt(a, "account", "1"));
        String name = opt(a, "name", "tester");
        character = Integer.parseInt(opt(a, "character", "50000"));
        clientNode = Integer.parseInt(opt(a, "clientNode", "1024"));
        File gldLog = new File(opt(a, "gldLog", dfhost.Home.path("data/dfhost_gld_chaintest.log")));
        glLog = new File(opt(a, "glLog", dfhost.Home.path("data/dfhost_gl300_chaintest.log")));
        long gldGuid = Guid.make(101, 8, 8), feGuid = Guid.make(1, 1800, 1);

        long end = System.currentTimeMillis() + Long.parseLong(opt(a, "wait", "300")) * 1000L;
        while (System.currentTimeMillis() < end && !tail(gldLog, 0).contains("Load Completed: true")) Thread.sleep(1000);
        Thread.sleep(3000);
        links = new NodeLinks(1, "101=" + opt(a, "gld", "127.0.0.1:48101"), opt(a, "listen", "300@48001,102@48002"), this);
        if (!links.awaitConnected(101, 20000)) { log("no link to the gld"); return 2; }
        Thread.sleep(2500);
        Object q = msgs.create(Msgs.P_GXB, feGuid, gldGuid);
        msgs.set(q, "gP", account); msgs.set(q, "M", character); msgs.set(q, "NodeID", clientNode); msgs.set(q, "lf", 0);
        send(101, q);
        Object ans = await(Msgs.P_GXB, 15000);
        int lf = ans == null ? -1 : msgs.getInt(ans, "lf");
        if (lf <= 0) lf = Guid.homeNode(character);
        clientOs = Guid.make(clientNode, 50 + Guid.osOffset(lf), 0);
        send(101, cmq(feGuid, gldGuid, account, name, character, clientNode, true));
        long until = System.currentTimeMillis() + 60000;
        boolean gotIbs = false;
        while (System.currentTimeMillis() < until && !gotIbs) {
            Object[] e = inbox.poll(200, TimeUnit.MILLISECONDS);
            if (e != null) gotIbs = handle(e);
        }
        if (!gotIbs) { log("NO 11035 ibs: cannot continue"); links.close(); return 3; }
        drain(Long.parseLong(opt(a, "drain", "8")) * 1000L);
        log("world entry done: PSO " + Guid.str(psoGuid) + " character object " + Guid.str(charObj));
        if ("false".equals(opt(a, "reqs", "true"))) questInfo(6, "false", "requirement checks off (quest_set_quest_reqs_check false)");

        extraKills = Integer.parseInt(opt(a, "extraKills", "0"));
        readQuestTargets();
        // staticTargets=RES@x,y,z;...: targets the shipped level files hold (the client sends TargetObjectGUID RESERVED)
        for (String st : opt(a, "staticTargets", "").split(";")) {
            if (st.trim().isEmpty()) continue;
            String[] p = st.split("@"), c = p[1].split(",");
            qtargets.add(new long[] {Long.parseLong(p[0].trim()), -1L, Guid.make(1024, 1, 123)});
            qtargetPos.add(new float[] {Float.parseFloat(c[0]), Float.parseFloat(c[1]), Float.parseFloat(c[2])});
            log("static quest target " + p[0] + " at " + p[1] + " (used with TargetObjectGUID RESERVED)");
        }
        int failed = 0;
        for (String spec : opt(a, "chains", "791@-10550,238,-3672").split(";")) {
            if (spec.trim().isEmpty()) continue;
            String[] p = spec.split("@");
            boolean ok = walk(Integer.parseInt(p[0].trim()), p[1], Long.parseLong(opt(a, "chainTimeout", "150")) * 1000L);
            if (!ok) failed++;
        }
        log("SUMMARY");
        for (String s : summary) log("  " + s);
        send(101, cmq(feGuid, gldGuid, account, name, character, clientNode, false));
        Thread.sleep(1500);
        links.close();
        return failed == 0 ? 0 : 1;
    }

    // ------------------------------------------------------------------------------------------------ one chain
    private boolean walk(int questId, String where, long timeout) throws Exception {
        log("=============== quest " + questId + " at [" + where + "]");
        long def = Guid.make(0, 0, questId);
        moveTo(where);
        Object[] offer = null;
        for (int attempt = 0; attempt < 3 && offer == null; attempt++) {
            refusedAs = -1;
            useVendors(attempt > 0);
            offer = findOffer(def, questId);
            // already active (left over in the test DB): cancel it like the Journal's Cancel, then come back for a fresh offer
            if (offer == null && refusedAs == 7) cancel(questId);
            if (offer == null && attempt < 2) moveAwayAndBack(where);
        }
        if (offer == null) {
            summary.add(questId + ": FAIL - not offered (see the bif lines above for its verify result)");
            return false;
        }
        NodeLink.Frame bf = (NodeLink.Frame) offer[0];
        Object bif = offer[1];
        String qname = plain(str(call(offer[2], "aOu")));
        // a bif relayed by the subscription manager has src (300,8,15) and dst = the client copy of the quest server;
        // a bif the quest server sends itself has src = the quest server
        long questServer = Guid.os(bf.src) >= 15000 ? bf.src
                : Guid.os(bf.dst) >= 15000 && Guid.os(bf.dst) < 50000 ? Guid.make(Guid.node(bf.src), Guid.os(bf.dst), Guid.obj(bf.dst)) : bf.src;
        questInfo(7, null, "diary before the accept");
        glPos = glLog.length();
        Object ho = msgs.create(P_HO, Guid.make(clientNode, Guid.os(clientOs), 9), questServer);
        msgs.set(ho, "mt", Long.valueOf(def));
        msgs.set(ho, "mu", Long.valueOf(msgs.getGuid(bif, "mu")));
        msgs.set(ho, "mv", Long.valueOf(clientOs));
        msgs.set(ho, "mw", Boolean.FALSE); msgs.set(ho, "mx", Boolean.FALSE); msgs.set(ho, "mz", Integer.valueOf(-1));
        rewardLines.clear();
        log("ACCEPT '" + qname + "' (" + questId + ") at quest server " + Guid.str(questServer));
        send(Guid.node(bf.src), ho);

        long cq = 0;                                  // the active complex quest GUID (fiu.gew key, GL quest-state line)
        String lastState = "", lastTalk = "", lastKill = "";
        Map<Integer, Integer> killsSent = new HashMap<Integer, Integer>();
        Map<Integer, Integer> usesSent = new HashMap<Integer, Integer>();
        Map<Integer, Long> killVendor = new HashMap<Integer, Long>();
        java.util.Set<Integer> extraDone = new java.util.HashSet<Integer>();
        int registrations = 0, rewards = 0, talks = 0;
        List<String> events = new ArrayList<String>();
        long deadline = System.currentTimeMillis() + timeout, lastEvent = System.currentTimeMillis();
        boolean gone = false;
        String pso = Guid.str(psoGuid);
        while (System.currentTimeMillis() < deadline && !gone) {
            drain(400);
            String state = null;
            for (String line : newTapLines()) {
                if (line.contains("quest-state: pso=" + pso + " ")) state = line.substring(line.indexOf("quest-state:"));
                else if (line.contains("quest-tap: out 7964") || line.contains("quest-tap: out 10247") || line.contains("quest-tap: out 10267")) {
                    rewards++;
                    events.add("reward " + line.substring(line.indexOf("quest-tap:") + 11, Math.min(line.length(), line.indexOf("quest-tap:") + 260)));
                }
            }
            if (state == null) state = lastState;
            if (!state.equals(lastState)) { events.add("state " + state.substring(13)); lastState = state; lastEvent = System.currentTimeMillis(); }
            Map<String, String> active = section(state, "active"), talk = section(state, "talk"), kill = section(state, "kill"),
                    skill = section(state, "skill");
            if (cq == 0) {
                for (Map.Entry<String, String> e : active.entrySet()) if (e.getValue().equals(String.valueOf(questId))) cq = Guid.parse(e.getKey());
                if (cq != 0) events.add("accepted: active complex quest GUID " + Guid.str(cq));
            } else if (!active.containsKey(Guid.str(cq))) {
                gone = true;
                events.add("quest left the active list");
                break;
            }
            if (cq == 0) continue;
            String cqs = Guid.str(cq);
            String myTalk = "", myKill = "";
            for (Map.Entry<String, String> e : talk.entrySet()) if (e.getValue().startsWith(cqs + "@")) myTalk += e.getKey() + "=" + e.getValue() + " ";
            for (Map.Entry<String, String> e : kill.entrySet()) if (e.getValue().contains(cqs + "@")) myKill += e.getKey() + "=" + e.getValue() + " ";
            if (!myTalk.equals(lastTalk)) { if (myTalk.length() > 0) registrations++; lastTalk = myTalk; talks = 0; }
            if (!myKill.equals(lastKill)) { if (myKill.length() > 0) registrations++; lastKill = myKill; }
            // the world events the open registrations wait for: kills first (the turn-in target appears when they are done)
            for (Map.Entry<String, String> e : kill.entrySet()) {
                String v = e.getValue();
                int at = v.indexOf(cqs + "@");
                if (at < 0) continue;
                int type = Integer.parseInt(e.getKey());
                String vend = v.substring(at + cqs.length() + 1).split("\\|")[0];
                Integer n = killsSent.get(type);
                if (n == null) n = 0;
                if (n < 40) { kill(cq, Guid.parse(vend), type); killsSent.put(type, n + 1); killVendor.put(type, Guid.parse(vend)); }
            }
            // [quest targets] use-skill registrations of this quest: walk to the placed object and use it like the client's F
            for (Map.Entry<String, String> e : skill.entrySet()) {
                for (String reg : e.getValue().split("\\|")) {
                    int at = reg.indexOf("@" + cqs);
                    if (at < 0) continue;
                    int skillType = Integer.parseInt(e.getKey()), res = Integer.parseInt(reg.substring(0, at));
                    Integer n = usesSent.get(res);
                    if (n == null) n = 0;
                    if (n >= 3) continue;
                    usesSent.put(res, n + 1);
                    if (skillType != S_USE_OBJECT) {
                        events.add("use-skill step with skill " + skillType + " (not s_Use Object): not walkable headless");
                        usesSent.put(res, 99);
                        continue;
                    }
                    int k = findTarget(res);
                    if (k < 0) { events.add("use-skill step for resource " + res + ": no placed quest target object of that type"); usesSent.put(res, 99); continue; }
                    long[] t = qtargets.get(k);
                    float[] p = qtargetPos.get(k);
                    if (n == 0) moveTo((p[0] + 1.5f) + "," + p[1] + "," + p[2]);
                    useObject(t[1], t[2], res, p);
                    events.add("USE s_Use Object on quest target " + Guid.str(t[1]) + " (resource " + res + ") at " + p[0] + "," + p[1] + "," + p[2]);
                    drain(3000);
                }
            }
            for (Integer t : killsSent.keySet()) {
                if (!kill.containsKey(String.valueOf(t)) && !extraDone.contains(t) && extraKills > 0) {
                    extraDone.add(t);
                    long vend = killVendor.containsKey(t) ? killVendor.get(t) : 0L;
                    log("EXTRA: kill step for type " + t + " is done; " + extraKills + " more kill report(s) in flight (AoE case)");
                    for (int i = 0; i < extraKills; i++) kill(cq, vend, t);
                    events.add("extra kills sent for type " + t + " after the step completed");
                }
            }
            String mySkill = "";
            for (Map.Entry<String, String> e : skill.entrySet()) if (e.getValue().contains("@" + cqs)) mySkill += e.getKey() + "=" + e.getValue() + " ";
            if (myKill.length() == 0 && mySkill.length() == 0 && myTalk.length() > 0 && talks < 3) {
                String[] kv = myTalk.trim().split(" ")[0].split("=");
                long target = Guid.parse(kv[0]);
                long vend = Guid.parse(kv[1].substring(kv[1].indexOf('@') + 1));
                drop(target);
                drain(1500);
                if (!Boolean.TRUE.equals(lastDropAnswer)) talkCsy(cq, vend, target);
                talks++;
            }
            if (System.currentTimeMillis() - lastEvent > 25000) {
                log("no quest progress for 25 s: stalled (open registrations: talk=" + myTalk + " kill=" + myKill + ")");
                break;
            }
        }
        for (String e : events) log("  event: " + e);
        questInfo(2, null, "active after the walk");
        Object solvedAns = questInfo(1, null, "solved after the walk");
        questInfo(7, null, "diary after the walk");
        boolean inSolved = solvedAns != null && String.valueOf(msgs.describe(solvedAns)).contains(qname);
        String res = questId + " '" + qname + "': " + (gone && inSolved ? "OK" : "FAIL") + " - accepted" + (cq != 0 ? "" : " (never active)")
                + ", " + registrations + " step registration(s) played, left the active list " + gone + ", in solved list " + inSolved
                + ", rewards received " + rewardLines;
        summary.add(res);
        log(res);
        return gone && inSolved;
    }

    /** Leaves the vendor's area of interest and comes back: the new subscription makes the quest server send a fresh 11788 offer. */
    private void moveAwayAndBack(String where) throws Exception {
        String[] p = where.split(",");
        moveTo((Float.parseFloat(p[0]) + 600f) + "," + p[1] + "," + (Float.parseFloat(p[2]) + 600f));
        synchronized (vendorObjects) { vendorObjects.clear(); }
        usedVendors.clear();
        moveTo(where);
    }

    /** The Journal page's CancelActiveQuestAction (gid.java:61): 10244 cuu{type 3, quest id, sub index 0} to the PSO. */
    private void cancel(int questId) throws Exception {
        Object c = msgs.create(448, Guid.make(clientNode, Guid.os(clientOs), 7), psoGuid);
        msgs.set(c, "jse", Boolean.FALSE);
        msgs.set(c, "eat", Integer.valueOf(3));
        msgs.set(c, "rk", Integer.valueOf(questId));
        msgs.set(c, "eav", Integer.valueOf(0));
        log("CANCEL: quest " + questId + " is already active for this character - 10244 cuu{type 3} (Journal cancel) to the PSO");
        send(sessionNode, c);
        drain(3000);
        offers.clear();
    }

    /** "quest-state: pso=.. active={k=v;k=v} talk={..} kill={..}" -> the map of one section. */
    private static Map<String, String> section(String state, String name) {
        Map<String, String> m = new LinkedHashMap<String, String>();
        int i = state.indexOf(" " + name + "={");
        if (i < 0) return m;
        int j = state.indexOf('}', i);
        String body = state.substring(i + name.length() + 3, j);
        if (body.isEmpty()) return m;
        for (String kv : body.split(";")) {
            int eq = kv.indexOf('=');
            if (eq > 0) m.put(kv.substring(0, eq), kv.substring(eq + 1));
        }
        return m;
    }

    private void kill(long cq, long vendor, int type) throws Exception {
        Object ec = msgs.create(P_EC, psoGuid, vendor);
        msgs.set(ec, "jse", Boolean.FALSE);
        msgs.set(ec, "gQ", Long.valueOf(charObj));
        msgs.set(ec, "csy", Long.valueOf(cq));
        msgs.set(ec, "TargetResourceType", Integer.valueOf(type));
        send(Guid.node(vendor), ec);
    }

    /** "quest-target: res=T guid=G mesh=M at=x,y,z name='..'" lines of the GL log (DfQuestTargets with -Ddfhost.questTargets.list=true). */
    private void readQuestTargets() {
        Pattern p = Pattern.compile("quest-target: res=(\\d+) guid=(-?\\d+) mesh=(-?\\d+) at=([-0-9.E]+),([-0-9.E]+),([-0-9.E]+)");
        for (String l : tail(glLog, 0).split("\n")) {
            Matcher m = p.matcher(l);
            if (!m.find()) continue;
            qtargets.add(new long[] {Long.parseLong(m.group(1)), Long.parseLong(m.group(2)), Long.parseLong(m.group(3))});
            qtargetPos.add(new float[] {Float.parseFloat(m.group(4)), Float.parseFloat(m.group(5)), Float.parseFloat(m.group(6))});
        }
        log("quest targets placed on the GL (from its log): " + qtargets.size());
    }

    private int findTarget(int res) {
        for (int i = 0; i < qtargets.size(); i++) if (qtargets.get(i)[0] == res) return i;
        return -1;
    }

    /** The client's F on a world object: 4617 cgs s_Use Object, ConfigType 0x2C (EconomyTest.useObject, hiv.iY -> evf.a). */
    private void useObject(long target, long mesh, int res, float[] p) throws Exception {
        Object cgs = msgs.create(471, Guid.make(clientNode, Guid.os(clientOs), 12), charObj);
        msgs.set(cgs, "jse", Boolean.FALSE);
        msgs.set(cgs, "ConfigType", Integer.valueOf(0x2C));
        msgs.set(cgs, "hQ", Integer.valueOf(++hq));
        msgs.set(cgs, "SkillType", Integer.valueOf(S_USE_OBJECT));
        msgs.set(cgs, "TargetObjectGUID", Long.valueOf(target));
        msgs.set(cgs, "IU", Long.valueOf(mesh));
        msgs.set(cgs, "TargetResourceType", Integer.valueOf(res));
        msgs.set(cgs, "TargetPosition", new spenefett.util.SFVector3(p[0], p[1] + 1f, p[2]));
        msgs.set(cgs, "Position", new spenefett.util.SFVector3(p[0] + 1.5f, p[1] + 1.7f, p[2]));
        msgs.set(cgs, "Rotation", rot((float) Math.PI / 2));
        msgs.set(cgs, "hT", Double.valueOf(0.5));
        log("USE: 4617 cgs{s_Use Object, ConfigType 0x2C, target " + Guid.str(target) + ", IU " + Guid.str(mesh) + ", res " + res + "} to the player object");
        send(Guid.node(charObj), cgs);
    }

    static Object rot(float yaw) throws Exception {
        java.lang.reflect.Constructor<?> jc = Class.forName("jei").getDeclaredConstructor(float.class, float.class, float.class, float.class);
        jc.setAccessible(true);
        return jc.newInstance(0f, (float) Math.sin(yaw / 2), 0f, (float) Math.cos(yaw / 2));
    }

    private void drop(long target) throws Exception {
        lastDropAnswer = null;
        Object zq = msgs.create(P_ZQ, Guid.make(clientNode, Guid.os(clientOs), 11), charObj);
        msgs.set(zq, "jse", Boolean.FALSE);
        msgs.set(zq, "bu", Integer.valueOf(tag++));
        msgs.set(zq, "aaC", Long.valueOf(target));
        log("TALK: 9222 zq (drop on target " + Guid.str(target) + ") to the player object");
        send(Guid.node(charObj), zq);
    }

    private void talkCsy(long cq, long vendor, long target) throws Exception {
        Object c = msgs.create(P_CSY, psoGuid, vendor);
        msgs.set(c, "jse", Boolean.FALSE);
        msgs.set(c, "gQ", Long.valueOf(charObj));
        msgs.set(c, "csy", Long.valueOf(cq));
        msgs.set(c, "aaC", Long.valueOf(target));
        log("TALK: no zq answer, 10246 csy from the PSO (what jis.kX sends) to " + Guid.str(vendor));
        send(Guid.node(vendor), c);
    }

    private void moveTo(String where) throws Exception {
        String[] p = where.split(",");
        float mx = Float.parseFloat(p[0]), my = Float.parseFloat(p[1]), mz = Float.parseFloat(p[2]);
        long dst = charObj != 0 ? charObj : Guid.make(sessionNode, character, 10023);
        for (int i = 0; i < 3; i++) {
            Object mq = msgs.codec().table().byId(P_MQ).newInstance();
            msgs.set(mq, "vT", Boolean.valueOf(i == 2)); msgs.set(mq, "vS", Integer.valueOf(i + 1));
            msgs.set(mq, "vU", Integer.valueOf((int) (mx * 65536f))); msgs.set(mq, "vV", Integer.valueOf((int) (my * 65536f)));
            msgs.set(mq, "vW", Integer.valueOf((int) (mz * 65536f)));
            msgs.set(mq, "vX", Float.valueOf(0f)); msgs.set(mq, "vY", Float.valueOf(0f)); msgs.set(mq, "vZ", Float.valueOf(0f));
            msgs.set(mq, "wa", Float.valueOf(1f));
            Object exx = msgs.create(P_EXX, clientOs, dst);
            msgs.set(exx, "jse", Boolean.FALSE);
            msgs.set(exx, "aQa", mq);
            send(sessionNode, exx);
            Thread.sleep(400);
        }
        log("moved to [" + where + "]; waiting for the area of interest");
        drain(15000);
    }

    private void useVendors(boolean again) throws Exception {
        List<Long> vs;
        synchronized (vendorObjects) { vs = new ArrayList<Long>(vendorObjects); }
        long from = sessionGuid != 0 ? sessionGuid : Guid.make(sessionNode, character, 51);
        int n = 0;
        for (Long v : vs) {
            if (!again && usedVendors.contains(v)) continue;
            usedVendors.add(v);
            long vendor = Guid.make(sessionNode, Guid.os(v.longValue()), Guid.obj(v.longValue()));
            Object jeq = msgs.create(P_JEQ, from, vendor);
            msgs.set(jeq, "jse", Boolean.FALSE);
            msgs.set(jeq, "ano", Integer.valueOf(clientNode));
            send(sessionNode, jeq);
            n++;
        }
        log("USE: 11777 jeq to " + n + " vendor object(s)");
        drain(12000);
    }

    private Object[] findOffer(long def, int questId) throws Exception {
        for (int i = offers.size() - 1; i >= 0; i--) {
            Object[] of = offers.get(i);
            Object arr = msgs.get(of[1], "ctV");
            if (arr != null) for (Object en : (Object[]) arr) {
                if (en != null && msgs.codec().table().guidValue(call(en, "getGUID")) == def) return new Object[] {of[0], of[1], en};
            }
        }
        for (Object[] of : offers) {
            int[] ids = (int[]) msgs.get(of[1], "ctT"), res = (int[]) msgs.get(of[1], "ctU");
            if (ids != null) for (int i = 0; i < ids.length; i++) {
                if (ids[i] == questId) {
                    refusedAs = res != null && i < res.length ? res[i] : -1;
                    log("quest " + questId + " is known to the vendor but refused: verify result " + refusedAs);
                }
            }
        }
        return null;
    }

    // ------------------------------------------------------------------------------------------------ GL log tap
    private List<String> newTapLines() {
        List<String> out = new ArrayList<String>();
        String s = tail(glLog, glPos);
        int cut = s.lastIndexOf('\n');
        if (cut < 0) return out;
        glPos += utf8Len(s.substring(0, cut + 1));
        for (String l : s.substring(0, cut + 1).split("\n")) if (l.contains("quest-tap: out ") || l.contains("quest-state: ")) out.add(l.trim());
        return out;
    }

    private static final Pattern KV = Pattern.compile("(\\w+)=('[^']*'|\\S+)");

    private static Map<String, String> fields(String line) {
        Map<String, String> m = new HashMap<String, String>();
        int i = line.indexOf("quest-tap: out ");
        String rest = line.substring(i + 15);
        String[] head = rest.split(" ", 3);
        m.put("#id", head[0]);
        Matcher mt = KV.matcher(head.length > 2 ? head[2] : "");
        while (mt.find()) m.put(mt.group(1), mt.group(2));
        return m;
    }

    private static String brief(Map<String, String> f, String... keys) {
        StringBuilder sb = new StringBuilder();
        for (String k : keys) if (f.containsKey(k)) sb.append(k).append('=').append(f.get(k)).append(' ');
        return sb.toString().trim();
    }

    private static int utf8Len(String s) {
        try { return s.getBytes("UTF-8").length; } catch (Exception e) { return s.length(); }
    }

    private static String tail(File f, long from) {
        if (!f.isFile()) return "";
        try {
            RandomAccessFile r = new RandomAccessFile(f, "r");
            try {
                long len = r.length();
                if (from > len) from = 0;
                byte[] b = new byte[(int) (len - from)];
                r.seek(from);
                r.readFully(b);
                return new String(b, "UTF-8");
            } finally { r.close(); }
        } catch (Exception e) { return ""; }
    }

    // ------------------------------------------------------------------------------------------------ plumbing
    private Object cmq(long from, long to, int account, String name, int character, int clientNode, boolean connect) throws Exception {
        Object m = msgs.create(Msgs.P_CMQ, from, to);
        msgs.set(m, "gP", Integer.valueOf(account)); msgs.set(m, "gS", name); msgs.set(m, "dMT", ""); msgs.set(m, "dMS", Boolean.FALSE);
        msgs.set(m, "M", Integer.valueOf(character)); msgs.set(m, "OO", ""); msgs.set(m, "dMP", Boolean.valueOf(connect));
        msgs.set(m, "dMQ", Integer.valueOf(0)); msgs.set(m, "NodeID", Integer.valueOf(clientNode)); msgs.set(m, "dMR", Integer.valueOf(0));
        return m;
    }

    private Object questInfo(int method, String arg, String what) throws Exception {
        int t = tag++;
        Object d = msgs.create(P_DLT, Guid.make(Guid.node(clientOs), Guid.os(clientOs), 7), psoGuid);
        msgs.set(d, "evw", Integer.valueOf(method)); msgs.set(d, "bu", Integer.valueOf(t)); msgs.set(d, "evx", arg == null ? "" : arg);
        send(sessionNode, d);
        long end = System.currentTimeMillis() + 8000;
        while (System.currentTimeMillis() < end) {
            Object[] e = inbox.poll(200, TimeUnit.MILLISECONDS);
            if (e == null) continue;
            Object o = handleQuiet(e);
            NodeLink.Frame f = (NodeLink.Frame) e[1];
            if (f.proxyId == P_LHI && o != null && msgs.getInt(o, "bu") == t) {
                log("JOURNAL evw=" + method + " (" + what + "): " + msgs.describe(o));
                return o;
            }
        }
        log("JOURNAL evw=" + method + " (" + what + "): no answer within 8 s");
        return null;
    }

    private void drain(long ms) throws Exception {
        long dEnd = System.currentTimeMillis() + ms;
        while (System.currentTimeMillis() < dEnd) {
            Object[] e = inbox.poll(100, TimeUnit.MILLISECONDS);
            if (e != null) handle(e);
        }
    }

    private boolean handle(Object[] e) throws Exception {
        NodeLink.Frame f = (NodeLink.Frame) e[1];
        Object o = handleQuiet(e);
        if (o == null) return false;
        if (f.proxyId == P_IBS) {
            sessionGuid = msgs.getGuid(o, "acH");
            psoGuid = msgs.getGuid(o, "kT");
            sessionNode = Guid.node(f.src);
            Object fxc = msgs.create(P_FXC, f.dst, sessionGuid);
            msgs.set(fxc, "jse", Boolean.TRUE);
            send(sessionNode, fxc);
            return true;
        }
        if (f.proxyId == P_DFU && !sentFfx) {
            try { charObj = msgs.getGuid(o, "epV"); } catch (Exception x) { log("dfu without epV: " + x); }
            Object ffx = msgs.create(P_FFX, f.dst, sessionGuid != 0 ? sessionGuid : f.src);
            msgs.set(ffx, "jse", Boolean.TRUE);
            send(sessionNode != 0 ? sessionNode : Guid.node(f.src), ffx);
            sentFfx = true;
        }
        return false;
    }

    private Object handleQuiet(Object[] e) {
        NodeLink.Frame f = (NodeLink.Frame) e[1];
        Object o;
        try { o = msgs.decode(f.proxyId, f.payload, f.src, f.dst); } catch (Exception x) { return null; }
        try {
            if (f.proxyId == P_BIF) {
                offers.add(new Object[] {f, o});
                log("<< 11788 bif from " + Guid.str(f.src) + ": ctT(ids)=" + ints(msgs.get(o, "ctT")) + " ctU(results)=" + ints(msgs.get(o, "ctU"))
                        + " acceptable=" + offerNames(o));
            } else if (f.proxyId == P_BRV) {
                if (msgs.getInt(o, "ObjectType") == 96) synchronized (vendorObjects) { vendorObjects.add(Long.valueOf(msgs.getGuid(o, "bT"))); }
            } else if (f.proxyId == P_CQB) {
                lastDropAnswer = Boolean.valueOf(String.valueOf(msgs.get(o, "dTg")));
                log("<< 9223 cqb drop answer: is quest target = " + lastDropAnswer);
            } else if (f.proxyId == 356) {   // 2305 heu chat notification (quest tab texts)
                String d = msgs.describe(o);
                if (d.contains("aKN=138,")) rewardLines.add(d.substring(d.indexOf("aKO=")));   // 138 = item / gold received
                log("<< chat " + (d.length() > 300 ? d.substring(0, 300) + ".." : d));
            }
        } catch (Exception x) {
            log("decode detail failed: " + x);
        }
        return o;
    }

    private String offerNames(Object bif) throws Exception {
        Object arr = msgs.get(bif, "ctV");
        if (arr == null) return "[]";
        StringBuilder sb = new StringBuilder("[");
        for (Object en : (Object[]) arr) if (en != null) sb.append(Guid.obj(msgs.codec().table().guidValue(call(en, "getGUID")))).append(" '").append(call(en, "aOu")).append("' ");
        return sb.append(']').toString();
    }

    private void send(int node, Object msg) throws Exception {
        if (!links.send(node, msgs.toFrame(msg))) log(">> node" + node + " NO LINK for " + msgs.name(msgs.toFrame(msg).proxyId));
    }

    private Object await(int proxyId, long ms) throws Exception {
        long end = System.currentTimeMillis() + ms;
        while (System.currentTimeMillis() < end) {
            Object[] e = inbox.poll(200, TimeUnit.MILLISECONDS);
            if (e == null) continue;
            Object o = handleQuiet(e);
            if (((NodeLink.Frame) e[1]).proxyId == proxyId) return o;
        }
        return null;
    }

    private static Object call(Object o, String m) throws Exception {
        Method me = o.getClass().getMethod(m, new Class[0]);
        me.setAccessible(true);
        return me.invoke(o, new Object[0]);
    }

    private static String str(Object o) { return o == null ? "null" : String.valueOf(o); }

    /** The offer's name is a localized-string object printed as "lns@1234: 'Name'": keep the name. */
    private static String plain(String s) {
        int i = s.indexOf(": '");
        return i >= 0 && s.endsWith("'") ? s.substring(i + 3, s.length() - 1) : s;
    }

    private static String ints(Object o) {
        if (o == null) return "null";
        int[] a = (int[]) o;
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < a.length; i++) sb.append(i == 0 ? "" : ",").append(a[i]);
        return sb.append(']').toString();
    }
}
