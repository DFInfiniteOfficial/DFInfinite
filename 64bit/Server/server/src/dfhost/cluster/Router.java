package dfhost.cluster;

import java.util.HashMap;
import java.util.Map;

import dfhost.HostBridge;
import dfhost.proxy.ProxyCodec;
import dfhost.proxy.ProxyTable;
import spenefett.gamelogic.message.SFMessageBase;
import spenefett.middlewaremessage.SFMiddlewareMessage;
import spenefett.util.SFGUID;

/**
 * Routes game messages between our node hosts by destination NodeID (the top 16 bits of the SFGUID).
 * Own node -> local receive queues (HostBridge); known peer -> its NodeLink (encoded with ProxyCodec);
 * unknown -> counted and dropped. Incoming frames are decoded and handed to HostBridge's queues.
 *
 * Configuration (system properties):
 *   dfhost.nodeId            own node id (already used by HostBridge)
 *   dfhost.listenPort        accept one incoming link on this port (e.g. the GameLogic host listens)
 *   dfhost.peers             "300=127.0.0.1:31300,104=127.0.0.1:31104" -> node id to address, we connect out
 *   dfhost.proxyTable        path of proxy_wire_fields.csv (default Source/catalog/proxy_wire_fields.csv)
 */
public final class Router implements NodeLink.Listener {
    private static Router instance;
    public static synchronized Router get() { if (instance == null) instance = new Router(); return instance; }

    private final int ownNode = Integer.getInteger("dfhost.nodeId", 300);
    private final Map<Integer, NodeLink> linksByNode = new java.util.concurrent.ConcurrentHashMap<Integer, NodeLink>();
    private final Map<NodeLink, Integer> nodeByLink = new java.util.concurrent.ConcurrentHashMap<NodeLink, Integer>();
    private NodeLink inbound;           // the first link we accepted (peer node id learned from its frames' src GUIDs)
    private final java.util.List<NodeLink> inboundLinks = new java.util.ArrayList<NodeLink>();
    private ProxyCodec codec;
    private final Map<String, Integer> dropped = new HashMap<String, Integer>();
    public volatile long routedLocal = 0, routedRemote = 0, received = 0, decodeErrors = 0, encodeErrors = 0;

    // [frontend addition 2026-10-20] Client nodes (1024..65500) and the native pseudo-nodes (65529..65534,
    // e.g. 65533 = "all Frontends") have no link of their own: the Frontend host (dfhost.frontend.FrontendHost)
    // owns the client sockets, so their messages go over the link to the Frontend's node id
    // (-Ddfhost.frontendNode, default 1, as frontend1.xml). Give a node host that must reach clients a
    // peer entry "1=host:port" (or let the Frontend connect in). Nothing changes when no such link exists.
    private final int frontendNode = Integer.getInteger("dfhost.frontendNode", 1);

    // [ai-node addition 2026-10-20, notes/ai_node_impl.md] A listening host only learns a connecting peer's node id
    // from the first frame's source GUID. A GameLogic must be able to address an AI node (11019 bth to (400,50,0))
    // before the AI node has sent it anything, so a connecting link can introduce itself with a hello frame:
    // proxyId 0 (no proxy class has id 0; ids are 2..1868), flags 1, src = (own,0,0), dst = (peer,0,0), no payload.
    //   dfhost.linkHello = "all" | comma list of peer node ids to greet (default: none; nothing changes for old stacks).
    // Only send it to dfhost.Main hosts (this class); the DB gate and Frontend hosts have their own frame readers.
    private final java.util.Set<Integer> helloNodes = new java.util.HashSet<Integer>();
    private boolean helloAll = false;
    // per-direction counters: "node300 <- 39 hkb" (sent to node 300) / "node300 -> 364 bth" (received from node 300)
    private final Map<String, Long> sentByNodeProxy = new java.util.TreeMap<String, Long>();
    private final Map<String, Long> recvByNodeProxy = new java.util.TreeMap<String, Long>();
    private final java.util.Set<String> firstSeen = new java.util.HashSet<String>();
    private long hellosOut = 0, hellosIn = 0, snapSent = 0, snapRecv = 0;

    /** [frontend addition] true for node ids served by the Frontend host (client range and pseudo-nodes). */
    public static boolean isFrontendServed(int node) {
        return (node >= 1024 && node <= 65500) || (node >= 65529 && node <= 65534);
    }

    private Router() {
        try {
            codec = new ProxyCodec(ProxyTable.loadDefault());   // catalog dir from -Ddfhost.proxy.catalogDir (default Source/catalog)
            HostBridge.hostLog("router: proxy codec loaded");
        } catch (Throwable e) {
            HostBridge.hostLog("router: proxy codec unavailable (" + e + ") - remote routing disabled");
        }
        // one or more inbound link ports ("31300" or "31102,31103"); each accepts one peer, identified by its frames' source node
        String listenList = System.getProperty("dfhost.listenPort", "");
        for (String lp : listenList.split(",")) {
            lp = lp.trim(); if (lp.length() == 0) continue;
            int listen = Integer.parseInt(lp);
            NodeLink l = NodeLink.listen("in:" + listen, listen, this);
            if (inbound == null) inbound = l;
            inboundLinks.add(l);
        }
        String hello = System.getProperty("dfhost.linkHello", "").trim();
        if (hello.equalsIgnoreCase("all")) helloAll = true;
        else for (String h : hello.split(",")) { h = h.trim(); if (h.length() > 0) helloNodes.add(Integer.valueOf(Integer.parseInt(h))); }
        String peers = System.getProperty("dfhost.peers", "");
        for (String p : peers.split(",")) {
            p = p.trim(); if (p.length() == 0) continue;
            String[] kv = p.split("="); String[] hp = kv[1].split(":");
            int node = Integer.parseInt(kv[0].trim());
            NodeLink l = NodeLink.connect("node" + node, hp[0].trim(), Integer.parseInt(hp[1].trim()), this);
            linksByNode.put(node, l); nodeByLink.put(l, node);
        }
        if (helloAll || !helloNodes.isEmpty()) HostBridge.hostLog("router: link hello enabled for " + (helloAll ? "all peers" : helloNodes.toString()));
    }

    private static long guid(int node, int os, int obj) { return new SFGUID(node, os, obj).getGUID(); }

    private synchronized void count(Map<String, Long> m, String key) {
        Long n = m.get(key); m.put(key, Long.valueOf(n == null ? 1L : n.longValue() + 1L));
    }

    private void noteFirst(String key, String detail) {
        boolean isNew;
        synchronized (this) { isNew = firstSeen.add(key); }
        if (isNew) HostBridge.hostLog("router: first " + key + " " + detail);
    }

    /** Frames out / in since the previous call, for the periodic alive line. */
    public synchronized String snapshot() {
        long s = routedRemote - snapSent, r = received - snapRecv;
        snapSent = routedRemote; snapRecv = received;
        return "link frames out +" + s + " in +" + r + " (total out=" + routedRemote + " in=" + received + ")";
    }

    public boolean hasRemotes() { return inbound != null || !linksByNode.isEmpty(); }

    /** Called by HostBridge.send for every object. Returns true if the object was taken (local or remote). */
    public boolean route(Object o) {
        SFGUID to = null;
        if (o instanceof SFMessageBase) to = ((SFMessageBase) o).alC();
        else if (o instanceof SFMiddlewareMessage) to = ((SFMiddlewareMessage) o).alC();
        if (to == null) return false;                      // not addressed: let HostBridge keep it local
        int node = to.getNodeID();
        // [frontend addition] 281 htd to the own node's native multicast manager (own,1800,6) has no Java receiver
        // here; when a Frontend link exists, hand it to the Frontend (it owns the client sockets / groups).
        if (node == ownNode && to.getObjectSpaceGUID() == 1800 && to.getObjectGUID() == 6 && linksByNode.containsKey(frontendNode)) {
            node = frontendNode;
        }
        if (node == ownNode || node == 0) return false;    // local delivery by HostBridge
        NodeLink link = linksByNode.get(node);
        if (link == null && inbound != null && nodeByLink.containsKey(inbound) && nodeByLink.get(inbound) == node) link = inbound;
        if (link == null && isFrontendServed(node)) link = linksByNode.get(frontendNode);   // [frontend addition]
        if (link == null || codec == null) { drop("node" + node + " <- " + o.getClass().getName()); return true; }
        try {
            ProxyCodec.Encoded e = codec.encode(o);
            link.send(new NodeLink.Frame(e.proxyId, 0, e.src(), e.dst(), e.payload));
            routedRemote++;
            String key = "node" + node + " <- " + e.proxyId + " " + o.getClass().getName();
            count(sentByNodeProxy, key);
            noteFirst(key, "sent " + new SFGUID(e.src()) + " -> " + to);
        } catch (Throwable ex) {
            encodeErrors++;
            if (encodeErrors <= 10) HostBridge.hostLog("router: encode failed for " + o.getClass().getName() + ": " + ex);
        }
        return true;
    }

    /**
     * [positions 2026-10-21, notes/position_replication.md] Sends a record that is not a proxy message - the native
     * PosData (type 1) the GameLogic's sendMCPosUpdates produced - to the link that serves the destination node (the
     * Frontend link for client nodes and multicast groups, a node link for an AI node). Returns false when no link
     * exists (counted like a dropped message, first occurrence logged).
     */
    public boolean sendFrame(int type, long src, long dst, byte[] payload) {
        int node = new SFGUID(dst).getNodeID();
        if (node == ownNode || node == 0) { drop("node" + node + " <- type " + type + " (own node, no local receiver)"); return false; }
        NodeLink link = linksByNode.get(node);
        if (link == null && inbound != null && nodeByLink.containsKey(inbound) && nodeByLink.get(inbound) == node) link = inbound;
        if (link == null && isFrontendServed(node)) link = linksByNode.get(frontendNode);
        if (link == null) { drop("node" + node + " <- type " + type); return false; }
        link.send(new NodeLink.Frame(type, 0, src, dst, payload));
        routedRemote++;
        String key = "node" + node + " <- " + type + (type == PosData.TYPE ? " PosData" : type == ObjectMove.TYPE ? " ObjectMove" : type == 0x7F03 ? " PirateDeck" : " frame");
        count(sentByNodeProxy, key);
        noteFirst(key, "sent " + new SFGUID(src) + " -> " + new SFGUID(dst));
        return true;
    }

    /**
     * [positions pass 2] Node hosts that should receive this host's engine-object moves (ObjectMove frames): every
     * linked GameLogic (300..399) or AI (400..499) node except our own. -Ddfhost.moveFeedNodes=300,400 overrides.
     */
    public synchronized java.util.List<Integer> feedNodes() {
        java.util.List<Integer> out = new java.util.ArrayList<Integer>();
        // Stats loads a duplicate scene for bookkeeping, but does not own simulation transforms.
        // Feeding those copies makes GL/AI repeatedly replace each other's remote replicas.
        if (ownNode < 300 || ownNode >= 500) return out;
        String cfg = System.getProperty("dfhost.moveFeedNodes");
        if (cfg != null) {
            for (String n : cfg.split(",")) {
                n = n.trim(); if (n.length() == 0) continue;
                Integer id = Integer.valueOf(Integer.parseInt(n)); NodeLink link = linksByNode.get(id);
                if (id.intValue() != ownNode && link != null && link.isConnected()) out.add(id);
            }
            return out;
        }
        for (Integer n : linksByNode.keySet()) {
            int v = n.intValue();
            if (v != ownNode && v >= 300 && v <= 499 && linksByNode.get(n).isConnected()) out.add(n);
        }
        return out;
    }

    private synchronized void drop(String key) {
        Integer n = dropped.get(key); dropped.put(key, n == null ? 1 : n + 1);
        if (n == null) HostBridge.hostLog("router: no link for " + key + " (dropping; further drops counted)");
    }

    public void onFrame(NodeLink link, NodeLink.Frame f) {
        if (f.proxyId == 0) {                              // [ai-node addition] link hello: identification only
            synchronized (this) { hellosIn++; }
            int src = new SFGUID(f.src).getNodeID();
            if (!nodeByLink.containsKey(link)) {
                nodeByLink.put(link, src); linksByNode.put(src, link);
                HostBridge.hostLog("router: inbound link identified as node" + src + " (hello frame)");
            } else if (nodeByLink.get(link) != src) {
                HostBridge.hostLog("router: hello from node" + src + " on a link already identified as node" + nodeByLink.get(link) + " (ignored)");
            }
            return;
        }
        received++;
        if (!nodeByLink.containsKey(link)) {               // learn the inbound peer's node id from its source GUID
            int src = new SFGUID(f.src).getNodeID();
            // [frontend addition] a Frontend forwards client-originated records (src node 1024..): that link is the Frontend's
            if (isFrontendServed(src)) src = frontendNode;
            nodeByLink.put(link, src); linksByNode.put(src, link);
            HostBridge.hostLog("router: inbound link identified as node" + src);
        }
        if (f.proxyId == ObjectState.TYPE) {
            try { HostBridge.deliverRemoteState(f.src, f.payload); }
            catch (RuntimeException e) { HostBridge.hostLog("router: invalid ObjectState: " + e); }
            return;
        }
        if (f.proxyId == ObjectMove.TYPE) {           // [positions pass 2] another host's engine-object move: sensor index only
            Integer from = nodeByLink.get(link);
            count(recvByNodeProxy, "node" + from + " -> " + f.proxyId + " ObjectMove");
            HostBridge.deliverRemoteMove(f.src, f.payload);
            return;
        }
        if (f.proxyId == 0x7F03) {                    // [pirate ships 2026-10-28] GameLogic -> AI pirate hull pose (dfhost.services.PirateDecks)
            Integer from = nodeByLink.get(link);
            count(recvByNodeProxy, "node" + from + " -> " + f.proxyId + " PirateDeck");
            try { dfhost.services.PirateDecks.onFrame(f.payload); } catch (Throwable ignored) { }
            return;
        }
        if (codec == null) return;
        // [security pass 2026-11-01, dfhost.ClientTrust] a CLIENT record (src node 0 / 1024..) that came over the Frontend link: server-only
        // records (persistence family: 7186 jkm save replies ...) are dropped, and a staff record is only believed when the Frontend checked
        // the SENDER's account level (frame flag FLAG_STAFF_OK) - the game's own gates look at the receiving body, not at the sender.
        boolean vouched = false;
        Integer viaNode = nodeByLink.get(link);
        if (viaNode != null && viaNode.intValue() == frontendNode && dfhost.ClientTrust.isClientNode(new SFGUID(f.src).getNodeID())) {
            if (dfhost.ClientTrust.isServerOnly(f.proxyId)) {
                refuseClient("server-only proxy " + f.proxyId, f);
                return;
            }
            if (dfhost.ClientTrust.isStaffType(f.proxyId)) {
                vouched = (f.flags & dfhost.ClientTrust.FLAG_STAFF_OK) != 0;
                if (!vouched && REQUIRE_STAFF_FLAG) {
                    refuseClient("staff proxy " + f.proxyId + " not checked by the Frontend", f);
                    return;
                }
            }
        }
        try {
            Object o;
            if (f.proxyId == PosData.TYPE) {
                // [positions] native PosData from a GameLogic's sendMCPosUpdates: the receiving node's native turned it into
                // the Java message 11079 jwu addressed to the destination (client's FUN_00a76a20 -> FUN_00a784d0); do the same
                o = PosData.toJwu(codec, f.payload, f.src, f.dst);
            } else {
                o = codec.decode(f.proxyId, f.payload, 0, f.payload.length, f.src, f.dst);
            }
            Integer from = nodeByLink.get(link);
            String key = "node" + from + " -> " + f.proxyId + " " + o.getClass().getName();
            count(recvByNodeProxy, key);
            noteFirst(key, "received " + new SFGUID(f.src) + " -> " + new SFGUID(f.dst));
            if (vouched) dfhost.ClientTrust.setVouched(true);
            try {
                HostBridge.deliverFromRemote(o);
            } finally {
                if (vouched) dfhost.ClientTrust.setVouched(false);
            }
        } catch (Throwable ex) {
            decodeErrors++;
            if (decodeErrors <= 10) HostBridge.hostLog("router: decode failed for proxy " + f.proxyId + ": " + ex);
        }
    }

    /** -Ddfhost.router.requireStaffFlag=false: believe client staff records without the Frontend's check (old Frontend; NOT for a public server). */
    static final boolean REQUIRE_STAFF_FLAG = !"false".equalsIgnoreCase(System.getProperty("dfhost.router.requireStaffFlag", "true"));
    private long clientRefused;

    private void refuseClient(String what, NodeLink.Frame f) {
        long n;
        synchronized (this) { n = ++clientRefused; }
        count(recvByNodeProxy, "REFUSED client " + what);
        if (n <= 20 || n % 100 == 0) HostBridge.hostLog("router: REFUSED client record (" + what + ") " + new SFGUID(f.src) + " -> " + new SFGUID(f.dst) + " (#" + n + ")");
    }

    public void onState(NodeLink link, String state) {
        HostBridge.hostLog("router: link " + link.name() + " " + state);
        // [ai-node addition] introduce ourselves on an outbound link we were told to greet (see helloNodes)
        Integer peer = nodeByLink.get(link);
        if (state.startsWith("connected") && peer != null && (helloAll || helloNodes.contains(peer))) {
            link.send(new NodeLink.Frame(0, 1, guid(ownNode, 0, 0), guid(peer.intValue(), 0, 0), new byte[0]));
            synchronized (this) { hellosOut++; }
            HostBridge.hostLog("router: sent hello (proxy 0) to node" + peer + " as node" + ownNode);
        }
    }

    public synchronized String report() {
        StringBuilder sb = new StringBuilder("router: local=" + routedLocal + " remote=" + routedRemote + " received=" + received
                + " encodeErr=" + encodeErrors + " decodeErr=" + decodeErrors + " hellosOut=" + hellosOut + " hellosIn=" + hellosIn
                + " links=" + linksByNode.keySet());
        for (Map.Entry<String, Integer> e : dropped.entrySet()) sb.append("\n   dropped ").append(e.getValue()).append("  ").append(e.getKey());
        sb.append("\n   frames sent by destination node and proxy id (" + sentByNodeProxy.size() + " distinct):");
        for (Map.Entry<String, Long> e : sentByNodeProxy.entrySet()) sb.append("\n      ").append(e.getValue()).append("  ").append(e.getKey());
        sb.append("\n   frames received by source node and proxy id (" + recvByNodeProxy.size() + " distinct):");
        for (Map.Entry<String, Long> e : recvByNodeProxy.entrySet()) sb.append("\n      ").append(e.getValue()).append("  ").append(e.getKey());
        return sb.toString();
    }
}
