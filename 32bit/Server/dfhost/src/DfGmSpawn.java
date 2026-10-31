/*
 * [gm-spawn 2026-10-21, notes/spawning_and_gm_spawn.md] AI-node side of the GM `/spawn_monster` routing.
 * dfhost.GmSpawnRelay hands over (on the game thread, between two ticks) the 11015 cvq that the GameLogic's dcg
 * override forwarded to this node's system objectspace: ecW = resource type, rH = display name, ecX = the player's
 * position, dD = the function object on the GameLogic (only logged). spawn() builds a DfGmSpawnpoint (a real eal)
 * in the spawnpoint objectspace bvd.cVt (OS 26 - the one lob.a(dhi) uses for template spawnpoints) with:
 *   name "gm_dungeon_<n>" (fbR -> no time-of-day gate), radius 25 m (sensor 33.75 m), one monster, the resource with
 *   probability 100, respawn 1e6 minutes, the navmesh that contains the position (nearest loaded one within
 *   dfhost.gmSpawnNavRange, default 300 m - the eal self-destructs without a navmesh and lzi paths on it).
 * The eal then does what every spawnpoint does: hbt navmesh load, 13318 krs + 534 fkv spawn sensor, a(gyh) ->
 * new lzi -> bem.initialize -> cvq to ipe -> 11016 hkb to the GameLogic -> character -> 13314 dbo -> monster AI.
 */
import java.util.HashMap;
import java.util.Map;
import spenefett.gamelogic.framework.object.ai.util.SFAINavMeshGenerator$SFAINavMeshType;
import spenefett.util.SFGUID;
import spenefett.util.SFVector3;

public final class DfGmSpawn {
    private static int seq = 0;
    /**
     * Spawnpoint radius (sensor = x1.35, eal.java:1428). eal.h() terminates a spawn whose mesh leaves the spawn sensor
     * ("Monster's out of sensor area", eal.java:1455-1457) and a monster wanders over random points of the borrowed
     * navmesh (world spawnpoints have 130 m meshes), so 25 m lost the goblin after ~67 s in the tests; 100 m (sensor
     * 135 m, below the 150 m NORMAL clamp hpf.c) keeps it. -Ddfhost.gmSpawnRadius overrides.
     */
    private static final float RADIUS = Float.parseFloat(System.getProperty("dfhost.gmSpawnRadius", "100"));
    private static final float NAV_RANGE = Float.parseFloat(System.getProperty("dfhost.gmSpawnNavRange", "300"));

    private DfGmSpawn() {
    }

    // ------------------------------------------------------------------ [audit3 W0-C 2026-10-27, L1-05] stamp of the GameLogic's dcg
    /*
     * Any 11015 cvq reaching the AI node used to spawn (the Frontend forwarded client records to node 400). Now (1) a cvq whose source
     * is a client node (>= 1024) or no node is refused, and (2) the GameLogic's dcg override stamps the cvq it forwards with an
     * HMAC-SHA256 over (resource type, position, display name) in ecZ / aKZ (two 24-bit values; on the wire whenever ecV is false, as
     * for every GM spawn; the AI's Java never sees the cvq, GmSpawnRelay takes it first) and spawn() verifies it. The key is SHA-256
     * of a label and the stack's secret file (-Ddfhost.gmSpawnKeyFile, default ../../Source/server_host/secrets/shared_password.txt
     * from the hosts' working folder data/dev, in a workspace $DFI_SECRETS_DIR or &lt;workspace&gt;/local/secrets; the GL and the
     * AI node of one install read the same file). No readable file = the
     * label alone (logged once): the stamp then only proves "made by this server build"; the source check stays.
     */
    private static byte[] key;

    private static synchronized byte[] key() {
        if (key != null) return key;
        String path = System.getProperty("dfhost.gmSpawnKeyFile");
        if (path == null) {
            path = "../../Source/server_host/secrets/shared_password.txt";
            if (!new java.io.File(path).isFile() && dfhost.Home.WORKSPACE != null) {
                String dir = System.getenv("DFI_SECRETS_DIR");
                path = (dir != null && dir.trim().length() > 0 ? dir.trim() : dfhost.Home.WORKSPACE + "/local/secrets") + "/shared_password.txt";
            }
        }
        byte[] secret = new byte[0];
        try {
            java.io.File f = new java.io.File(path);
            java.io.InputStream in = new java.io.FileInputStream(f);
            try {
                java.io.ByteArrayOutputStream b = new java.io.ByteArrayOutputStream();
                byte[] buf = new byte[4096];
                int n;
                while ((n = in.read(buf)) > 0 && b.size() < 65536) b.write(buf, 0, n);
                secret = new String(b.toByteArray(), "UTF-8").trim().getBytes("UTF-8");
            } finally {
                in.close();
            }
            dfhost.HostBridge.hostLog("gm-spawn: stamp key from " + f.getCanonicalPath());
        } catch (Throwable e) {
            dfhost.HostBridge.hostLog("gm-spawn: WARNING no stamp secret (" + e + "): GM spawn stamps use the build label only");
        }
        try {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
            md.update("dfi gm-spawn stamp v1|".getBytes("UTF-8"));
            md.update(secret);
            key = md.digest();
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256: " + e);
        }
        return key;
    }

    /** The two 24-bit MAC words of a GM-spawn cvq. */
    static int[] mac(cvq c) {
        SFVector3 p = c.ecX;
        return p == null ? macOf(c.ecW, false, 0, 0, 0, c.rH) : macOf(c.ecW, true, p.x, p.y, p.z, c.rH);
    }

    /** MAC words over (type, position, display name) with this install's key (unit-tested by DfGmSpawnStampTest). */
    static int[] macOf(int type, boolean hasPos, float x, float y, float z, String name) {
        try {
            String s = type + "|" + (!hasPos ? "-" : Float.floatToIntBits(x) + "," + Float.floatToIntBits(y) + "," + Float.floatToIntBits(z))
                    + "|" + (name == null ? "" : name);
            byte[] h = hmac(key(), s.getBytes("UTF-8"));
            return new int[] {((h[0] & 0xff) << 16) | ((h[1] & 0xff) << 8) | (h[2] & 0xff), ((h[3] & 0xff) << 16) | ((h[4] & 0xff) << 8) | (h[5] & 0xff)};
        } catch (Exception e) {
            throw new IllegalStateException("gm-spawn stamp: " + e);
        }
    }

    /** Does a received (ecV, ecZ, aKZ) carry the stamp for these values? (unit-tested) */
    static boolean stampMatches(boolean ecV, float ecZ, float aKZ, int[] w) {
        return !ecV && ecZ == (float) w[0] && aKZ == (float) w[1];
    }

    /** HMAC-SHA256 (RFC 2104) with MessageDigest only (no javax.crypto on the old boot class path). key is 32 bytes. */
    static byte[] hmac(byte[] k, byte[] data) throws Exception {
        byte[] ipad = new byte[64], opad = new byte[64];
        for (int i = 0; i < 64; i++) {
            byte b = i < k.length ? k[i] : 0;
            ipad[i] = (byte) (b ^ 0x36);
            opad[i] = (byte) (b ^ 0x5c);
        }
        java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
        md.update(ipad);
        md.update(data);
        byte[] inner = md.digest();
        md.update(opad);
        md.update(inner);
        return md.digest();
    }

    /** Access level a client needs to start a monster session (-Ddfhost.gmSpawnLevel, default 15 = GM tier). */
    static final int SPAWN_LEVEL = Integer.getInteger("dfhost.gmSpawnLevel", 15).intValue();

    /**
     * [audit3 W0-C] GameLogic (dcg, before anything is spawned): null when the 9237 jrk may start a monster session. A request that
     * came from a client node must name as SourceObjectGUID a player whose own client sent it (DfOwnership) and whose account level
     * is at least SPAWN_LEVEL. The game's payload gate (beo.a(bc) -> hasMessagePayloadAccess) checks the access of the player object
     * the bc was ADDRESSED to, not of the sender. Requests from server nodes (no client) pass as before.
     */
    public static String requesterProblem(spenefett.gamelogic.message.SFMessageBase jrk) {
        SFGUID from = jrk.cC();
        int srcNode = from == null ? 0 : from.getNodeID();
        if (srcNode != 0 && srcNode < 1024) return null;   // a server node's own session
        SFGUID source = jrk instanceof ayz ? ((ayz) jrk).SourceObjectGUID : null;
        jis pso = DfOwnership.psoOf(source);
        int owner = DfOwnership.clientNodeOf(pso);
        int level = -1;
        try {
            level = pso == null || pso.bRw() == null ? -1 : pso.bRw().ordinal();
        } catch (Throwable t) {
            // stays -1
        }
        return requesterAllowed(srcNode, owner, level) ? null : "request from " + from + " for " + source + " (client node " + owner
                + ", access level " + level + "; needs the requester's own client and level " + SPAWN_LEVEL + "+)";
    }

    /** The rule of requesterProblem on plain numbers (unit-tested). */
    static boolean requesterAllowed(int srcNode, int ownerClientNode, int level) {
        if (srcNode != 0 && srcNode < 1024) return true;
        return DfOwnership.owns(srcNode, ownerClientNode) && level >= SPAWN_LEVEL;
    }

    /** GameLogic (dcg): stamps a GM-spawn cvq before it goes to the AI node. ecV must stay false (ecZ / aKZ are sent only then). */
    public static void stamp(cvq c) {
        int[] w = mac(c);
        c.ecZ = (float) w[0];
        c.aKZ = (float) w[1];
    }

    /** AI node: true when the cvq carries the stamp of this install's dcg. */
    static boolean stamped(cvq c) {
        return stampMatches(c.ecV, c.ecZ, c.aKZ, mac(c));
    }

    /** Called by dfhost.GmSpawnRelay (reflection) with the decoded cvq. Returns a one-line result for the host log. */
    public static String spawn(Object message) {
        if (!(message instanceof cvq)) {
            return "not a cvq: " + message;
        }
        cvq cvq2 = (cvq)message;
        // [audit3 W0-C L1-05] only the GameLogic's dcg asks for GM spawns: never a client node, and only with its stamp
        SFGUID from = cvq2.cC();
        if (from == null || from.getNodeID() == 0 || from.getNodeID() >= 1024) {
            return "rejected: cvq from " + from + " (not a GameLogic node)";
        }
        if (!stamped(cvq2)) {
            return "rejected: cvq from " + from + " without the GameLogic's gm-spawn stamp (type " + cvq2.ecW + " at " + cvq2.ecX + ")";
        }
        int type = cvq2.ecW;
        SFVector3 pos = cvq2.ecX;
        String display = cvq2.rH;
        if (type <= 0 || pos == null) {
            return "rejected: type " + type + " position " + pos;
        }
        dux tree = hsj.bvJ();
        String resource = tree.getName(type);
        if (resource == null || resource.length() == 0) {
            return "rejected: unknown resource type " + type;
        }
        if (!tree.isDescendant(type, lft.kYd)) {
            return "rejected: '" + resource + "' is not a monster (not under r_Monsters)";
        }
        // [dragons 2026-10-30] flying (r_Flying Monsters: the air mover cco) and aquatic (r_Aquatic Monsters: the water mover bku)
        // monsters need an AIR / UNDERWATER spawnpoint: eal builds their height map (fbu = new eqw(navmesh), eal.java:1192) only
        // for those navmesh types. On this NORMAL GM spawnpoint their AI dereferenced the missing height map every tick
        // (bex.initialize / cco.b NullPointerException) and the AI node exited on the error storm (private 64-bit stack
        // 2026-10-30: r_Dragon Fire and r_Dragon Desert). World spawnpoints of these monsters are AIR / UNDERWATER and unaffected.
        if (tree.isDescendant(type, lft.kXX) || tree.isDescendant(type, lft.kXT)) {
            return "rejected: '" + resource + "' is a flying / aquatic monster; a GM spawn has no air / underwater navmesh for it (it would crash the AI node)";
        }
        if (!hsj.bwl().containsKey(type)) {
            try {
                keo.qg(resource);
            }
            catch (Throwable t) {
                return "rejected: monster info of '" + resource + "' could not be loaded: " + t;
            }
        }
        auo info = (auo)hsj.bwl().get(type);
        if (info == null || !info.isValid()) {
            return "rejected: monster info of '" + resource + "' missing or invalid";
        }
        if (display != null && display.startsWith("pirate|")) {   // [pirate ships 2026-10-28] crew / captain of a pirate hull (DfPirateShips on the GameLogic)
            return DfPirateSpawnpoint.spawn(display, resource, pos);
        }
        String nav = dfhost.services.GmSpawnSupport.navMeshAt(pos.x, pos.y, pos.z, NAV_RANGE);
        if (nav == null) {
            return "rejected: no loaded navmesh within " + NAV_RANGE + " m of " + pos + " (the spawnpoint would self-destruct; generate one or spawn nearer a spawn area)";
        }
        spenefett.gamelogic.framework.objectspace.SFObjectSpaceManager osm = jej.gcl;
        if (osm == null) {
            return "rejected: no objectspace manager";
        }
        guv os = osm.bx(bvd.cVt);
        fro guids = osm.bt(bvd.cVt);
        if (os == null || guids == null) {
            return "rejected: spawnpoint objectspace " + bvd.cVt + " not found (not an AI node?)";
        }
        int n = ++seq;
        String label = "gm_dungeon_" + n + " '" + resource + "'";
        SFVector3 at = pos.createCopy();
        // [walk bodies 2026-10-30] successive GM spawns at one GM position used to share ONE point (pos + 2.5 m x), so a GM crowd
        // started as bodies inside each other; with body separation on (nothing is ever pushed apart, as in 1.0) such a stack can
        // only part by walking. Each spawn now gets its own point on a golden-angle spiral around the GM (2.5 m .. ~7 m).
        double ang = n * 2.399963229728653, rad = 2.5 + 0.75 * Math.sqrt(n % 40);
        at.x += (float) (rad * Math.cos(ang));
        at.z += (float) (rad * Math.sin(ang));
        DfGmSpawnpoint sp = new DfGmSpawnpoint(at, label);
        SFGUID guid = guids.DT();
        guids.ho(guid);
        sp.setGUID(guid);
        sp.setName("gm_dungeon_" + n);
        sp.setObjectDescriptionFilename("gm_spawn_" + n);
        sp.setPosition(pos.createCopy());
        sp.setRadius(RADIUS);
        sp.fr(1000000.0f);
        sp.fq(1000000.0f);
        sp.an(0.1);
        sp.pI(1);
        sp.pH(1);
        Map list = new HashMap();
        list.put(resource, new Integer(100));
        sp.k(list);
        sp.hI(nav);
        sp.b(SFAINavMeshGenerator$SFAINavMeshType.NORMAL);
        os.a(sp);
        return "spawnpoint " + guid + " (" + label + ", display '" + display + "') at " + pos + " navmesh " + nav + " requested by " + cvq2.dD + "; monster appears when the navmesh and sensor are ready";
    }
}
