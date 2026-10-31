package dfhost.frontend;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import dfhost.proxy.ProxyTable;

/**
 * [audit3 W0-A 2026-10-27, closes L1-02, L1-05, L1-06 and the gld half of L1-03] What a CLIENT may send into the cluster.
 *
 * The original Frontend sat in front of a trusted cluster: the GameLogic / gld / AI nodes believe every src GUID and every
 * middleware message (a client-built 11059 ljo or 258 cmq logs the sender in as any character at the access level written in
 * the message, euz.a(cyr) / ewj.d(cyr)). FrontendHost.onRecord asks {@link #check} for every client record BEFORE it is
 * forwarded anywhere; a non-null answer is the refusal reason.
 *
 * Stage A (rules no real client trips; checked against every client record type in the 2026-10-20..24 frontend logs):
 * <ol>
 * <li>src must be on the client's own node (src 0 is refused too: no real client record has it;
 *     -Ddfhost.ingress.allowZeroSrc=true restores the old exemption);</li>
 * <li>no record type of the deny list (data/ingress_deny.txt, built-in copy when the file is missing), to ANY destination;</li>
 * <li>no 65534 broadcast, no multicast group (65529; no client ever multicasts - movement goes to its GameLogic;
 *     -Ddfhost.ingress.allowClientMulticast=true re-opens it), no other client node;</li>
 * <li>no node of dfhost.ingress.denyNodes (default 400 AI, 103/104 DB/storage, 105 WebGate);</li>
 * <li>11023 jep (logout, proxy 46): its ino (the SystemOSGUID to log out) must be on the client's own node - a jep naming
 *     another client's system object space logged THAT player out (euz.a(jep) -> gt(ino)). The client's own jep passes.</li>
 * </ol>
 * Node 101 (gld: the chat server, 2316 cmt; 7684 khi; 14343 dib), 102 (stats) and the GameLogic nodes stay open.
 * Stage B (scaffold): data/ingress_allow.txt "dest: type, type, ..." lines (dest = gl | gld | stats | own | multicast | node&lt;N&gt;);
 * a destination class with a line only accepts the listed types. Missing or empty file = stage A only.
 *
 * Mode: -Ddfhost.ingress.mode = off | log | enforce (default enforce); log = count and log, forward anyway. A "mode=..." line in
 * the deny file overrides the property; both files are re-read within 5 s of a change (no restart needed for a rollback to
 * mode=off or for an edited list).
 */
public final class IngressPolicy {
    public enum Mode { OFF, LOG, ENFORCE }

    /** Built-in deny list (= the shipped data/ingress_deny.txt): proxy id -> comment. Never sent by a real client. */
    static final Object[][] DEFAULT_DENY = {
        {66, "cmq 258 account connect/disconnect (Frontend -> gld only): forged login as any character at any access (L1-02)"},
        {836, "ljo 11059 client login to the GL LoginManager (gld -> GL only): forged login as any character (L1-02)"},
        {68, "koe 257 cluster node list"},
        {423, "bck 259 SQL query"},
        {433, "ekn 260 SQL result"},
        {434, "khw 261 WebGate XML request/response"},
        {484, "akj 263 character created (gld -> client)"},
        {234, "fjo 265 login failure / kick (server -> client)"},
        {327, "fjm 267 connection-statistics subscribe result"},
        {171, "dgc 268 connection-statistics sample"},
        {329, "gxb 269 server-node query (Frontend <-> gld)"},
        {349, "dky 270 undeliverable bounce"},
        {351, "dke 271 external admin command in"},
        {358, "daf 272 external admin command response"},
        {350, "dsw 273 admin command to native nodes"},
        {393, "dpc 274 admin command result"},
        {394, "ahd 275 network-statistics subscribe"},
        {395, "dfj 276 network-statistics subscribe result"},
        {396, "jiu 277 network-statistics sample"},
        {436, "jlr 278 audit / event log line"},
        {181, "lro 279 per-node parameter set"},
        {232, "kvj 280 per-node parameter set"},
        {440, "htd 281 multicast group management"},
        {498, "ckf 513 storage operations"},
        {499, "gks 514 storage results"},
        {496, "lgj 515 storage GUID-range query"},
        {497, "ewn 516 storage GUID-range result"},
        {1220, "kp 512 storage base"},
        {41, "sp 11018 subscriber add/remove (GL -> SubscriberManager)"},
        {1233, "lyn 11066 subscriber table update (GL broadcast)"},
        {1322, "ok 11067 subscriber table update (GL broadcast)"},
        {1283, "yf 11068 subscriber table update (GL broadcast)"},
        {367, "cvq 11015 monster spawn request (AI / GL dcg only): GM spawn from any client (L1-05)"},
        {47, "wr 11024 logout answer (GL -> client): forced logout screen of another client (L1-06)"},
    };

    /** 11023 jep (logout request). */
    static final int P_JEP = 46;

    private final Msgs msgs;
    private final ProxyTable table;
    private final int gldNode;
    private final File denyFile, allowFile;
    private final Mode propertyMode;
    final boolean allowZeroSrc, allowClientMulticast;
    final int closeAfter;
    private final BitSet denyNodes = new BitSet(65536);

    private volatile Mode mode;
    private volatile BitSet deny;
    private volatile Map<String, BitSet> allow = new HashMap<String, BitSet>();
    private volatile long nextCheck;
    private long denyStamp = Long.MIN_VALUE, allowStamp = Long.MIN_VALUE;
    private final List<String> messages = new ArrayList<String>();

    IngressPolicy(Msgs msgs, int gldNode) {
        this.msgs = msgs;
        this.table = msgs == null ? null : msgs.codec().table();
        this.gldNode = gldNode;
        this.propertyMode = parseMode(System.getProperty("dfhost.ingress.mode", "enforce"), Mode.ENFORCE);
        this.mode = propertyMode;
        this.allowZeroSrc = Boolean.parseBoolean(System.getProperty("dfhost.ingress.allowZeroSrc", "false"));
        this.allowClientMulticast = Boolean.parseBoolean(System.getProperty("dfhost.ingress.allowClientMulticast", "false"));
        this.closeAfter = Integer.getInteger("dfhost.ingress.closeAfter", 20).intValue();
        this.denyFile = new File(System.getProperty("dfhost.ingress.denyFile", "data/ingress_deny.txt"));
        this.allowFile = new File(System.getProperty("dfhost.ingress.allowFile", "data/ingress_allow.txt"));
        for (String p : System.getProperty("dfhost.ingress.denyNodes", "400,103,104,105").split(",")) {
            if (p.trim().length() > 0) denyNodes.set(Integer.parseInt(p.trim()) & 0xffff);
        }
        BitSet d = new BitSet(65536);
        for (Object[] e : DEFAULT_DENY) d.set((Integer) e[0]);
        this.deny = d;
        reload(true);
    }

    static Mode parseMode(String s, Mode def) {
        if (s == null) return def;
        s = s.trim().toLowerCase(java.util.Locale.ROOT);
        return s.equals("off") ? Mode.OFF : s.equals("log") ? Mode.LOG : s.equals("enforce") ? Mode.ENFORCE : def;
    }

    public Mode mode() {
        reloadIfDue();
        return mode;
    }

    public boolean denies(int type) {
        return deny.get(type & 0xffff);
    }

    /** Lines to log (reloads, bad entries); the caller drains them into its log. */
    synchronized List<String> drainMessages() {
        List<String> l = new ArrayList<String>(messages);
        messages.clear();
        return l;
    }

    private synchronized void note(String s) {
        messages.add(s);
    }

    public String describe() {
        return "ingress filter mode " + mode + ", " + deny.cardinality() + " denied record types (" + (denyFile.isFile() ? denyFile.getPath()
                : "built-in list, " + denyFile.getPath() + " not found") + "), denied nodes " + denyNodes + ", client multicast "
                + (allowClientMulticast ? "allowed" : "refused") + ", src 0 " + (allowZeroSrc ? "allowed" : "refused") + ", close after "
                + closeAfter + " refusals" + (allow.isEmpty() ? ", no allow list (stage A)" : ", allow list for " + allow.keySet());
    }

    // ------------------------------------------------------------------ the rules

    /**
     * Null when the client record may be forwarded, else the reason. {@code ownNode} = the client's node C. Called on the
     * connection's reader thread for every record, so the common path is a few comparisons.
     */
    public String check(int ownNode, int type, long src, long dst, byte[] payload) {
        reloadIfDue();
        if (mode == Mode.OFF) return null;
        long ino = 0;
        if (type == P_JEP && msgs != null) {
            try {
                synchronized (msgs) {   // one codec instance for every connection thread (jep is rare)
                    ino = msgs.getGuid(msgs.decode(type, payload, src, dst), "ino");
                }
            } catch (Exception e) {
                return "undecodable 11023 jep: " + e;
            }
        }
        return rule(ownNode, type, src, dst, ino);
    }

    /**
     * The decision itself, on header values only (unit-tested by IngressPolicyTest): {@code jepTarget} = the ino of an 11023 jep
     * (0 = none / not a jep). Null = forward. Mode is not looked at here (check() handles off; log is the caller's business).
     */
    String rule(int ownNode, int type, long src, long dst, long jepTarget) {
        if (src == 0) {
            if (!allowZeroSrc) return "src 0";
        } else if (Guid.node(src) != ownNode) {
            return "src " + Guid.str(src) + " is not on client node" + ownNode;
        }
        if (deny.get(type & 0xffff)) return "record type never sent by a client";
        int dn = Guid.node(dst);
        if (dn == FrontendHost.BROADCAST_NODE) return "65534 broadcast";
        if (dn == MulticastGroups.GROUP_NODE && !allowClientMulticast) return "multicast group";
        if (dn != ownNode && Guid.isClientNode(dn)) return "another client node";
        if (denyNodes.get(dn)) return "node" + dn + " is closed to clients";
        if (type == P_JEP && jepTarget != 0 && jepTarget != -1L && Guid.node(jepTarget) != ownNode) {
            return "11023 jep logs out " + Guid.str(jepTarget) + " (not this client)";
        }
        Map<String, BitSet> a = allow;
        if (!a.isEmpty()) {
            String cls = destClass(ownNode, dn);
            BitSet set = a.get(cls);
            if (set == null && dn >= 300 && dn <= 399) set = a.get("node" + dn);
            if (set != null && !set.get(type & 0xffff)) return "type not on the " + cls + " allow list";
        }
        return null;
    }

    /** Re-reads the files now (tests; the live path checks every 5 s). */
    void reloadNow() {
        nextCheck = 0;
        reloadIfDue();
    }

    String destClass(int ownNode, int dn) {
        if (dn == ownNode) return "own";
        if (dn == gldNode) return "gld";
        if (dn == 102) return "stats";
        if (dn >= 300 && dn <= 399) return "gl";
        if (dn == MulticastGroups.GROUP_NODE) return "multicast";
        return "node" + dn;
    }

    // ------------------------------------------------------------------ files

    private void reloadIfDue() {
        long now = System.currentTimeMillis();
        if (now < nextCheck) return;
        nextCheck = now + 5000;
        reload(false);
    }

    private synchronized void reload(boolean first) {
        long ds = stamp(denyFile), as = stamp(allowFile);
        if (ds != denyStamp) {
            denyStamp = ds;
            Mode fileMode = null;
            BitSet d = new BitSet(65536);
            if (ds == 0) {
                for (Object[] e : DEFAULT_DENY) d.set((Integer) e[0]);
                if (!first) note("ingress: " + denyFile + " is gone - built-in deny list (" + d.cardinality() + " types)");
            } else {
                try {
                    for (String line : readLines(denyFile)) {
                        String t = line.trim();
                        if (t.startsWith("mode=")) {
                            fileMode = parseMode(t.substring(5), null);
                            if (fileMode == null) note("ingress: bad line '" + t + "' in " + denyFile);
                            continue;
                        }
                        int id = typeId(t);
                        if (id >= 0) d.set(id);
                        else note("ingress: unknown record type '" + t + "' in " + denyFile + " (ignored)");
                    }
                } catch (Exception e) {
                    note("ingress: " + denyFile + " unreadable (" + e + ") - keeping the previous list");
                    return;
                }
                note("ingress: deny list " + denyFile + " loaded: " + d.cardinality() + " record types" + (fileMode == null ? "" : ", mode=" + fileMode));
            }
            deny = d;
            mode = fileMode != null ? fileMode : propertyMode;
        }
        if (as != allowStamp) {
            allowStamp = as;
            Map<String, BitSet> m = new HashMap<String, BitSet>();
            if (as != 0) {
                try {
                    for (String line : readLines(allowFile)) {
                        int c = line.indexOf(':');
                        if (c <= 0) { note("ingress: bad allow line '" + line.trim() + "' in " + allowFile); continue; }
                        String cls = line.substring(0, c).trim().toLowerCase(java.util.Locale.ROOT);
                        BitSet set = m.get(cls);
                        if (set == null) { set = new BitSet(65536); m.put(cls, set); }
                        for (String tok : line.substring(c + 1).split("[,\\s]+")) {
                            if (tok.length() == 0) continue;
                            int id = typeId(tok);
                            if (id >= 0) set.set(id); else note("ingress: unknown record type '" + tok + "' in " + allowFile + " (ignored)");
                        }
                    }
                } catch (Exception e) {
                    note("ingress: " + allowFile + " unreadable (" + e + ") - keeping the previous allow list");
                    return;
                }
                note("ingress: allow list " + allowFile + " loaded for " + m.keySet() + (m.isEmpty() ? " (empty = stage A only)" : ""));
            }
            allow = m;
        }
    }

    /** "66", "66 cmq ...", "cmq" -> proxy id; -1 when unknown. */
    int typeId(String t) {
        String tok = t.split("\\s+")[0];
        try {
            int id = Integer.parseInt(tok);
            return id >= 0 && id < 65536 ? id : -1;
        } catch (NumberFormatException e) {
            if (table == null) return -1;
            ProxyTable.ProxyClass pc = table.byName(tok);
            return pc == null ? -1 : pc.id;
        }
    }

    private static long stamp(File f) {
        return f.isFile() ? f.lastModified() * 31 + f.length() : 0;
    }

    /** Non-empty lines without # comments. */
    static List<String> readLines(File f) throws java.io.IOException {
        List<String> l = new ArrayList<String>();
        BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(f), "UTF-8"));
        try {
            String s;
            while ((s = r.readLine()) != null) {
                int h = s.indexOf('#');
                if (h >= 0) s = s.substring(0, h);
                if (s.startsWith("﻿")) s = s.substring(1);
                if (s.trim().length() > 0) l.add(s);
            }
        } finally {
            r.close();
        }
        return l;
    }
}
