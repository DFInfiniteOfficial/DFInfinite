package dfhost.services;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import spenefett.util.SFGUID;
import spenefett.util.SFVector3;

/**
 * Native relation request manager stand-in (SFRequestBase family 768, ".\Scenegraph\Manager\RQManager\
 * SFRelationRequestManager.cpp", dispatcher FUN_013071a0 "Unknown Relation Request: ").
 *
 * What the native did (Source/notes/relation_service_impl.md has the addresses): a switch on the request's proxy id
 * creates / modifies / deletes a positional relation between two ENGINE objects (parent = amv, child = amw) and
 * keeps the child's scene-graph transform = parent transform (+) (DeltaPos, DeltaRot) (FUN_013078f0 ->
 * FUN_013d9730 / FUN_012e5780); the receipt (FUN_013070a0) is the family base response 221 gbx {ada, ckF = the
 * relation GUID the manager created or touched (manager+0x28), pt = request GUID, cW = result}, sent when Receipt
 * (awP) is set, or ConditionalReceipt (jse) is set and the result is not 0.
 *
 * Per proxy (request id):
 *   782 lcu  create (proxy 0x3b2, FUN_013078f0): -5 (SF_NOT_FOUND) when parent or child are unknown engine objects
 *   778 clc  modify / delete by RelationGUID (proxy 0x90, FUN_01307560): dIO bit 1 = delete, bit 2 = set flags
 *            (4 / 8 / 0x10 / 0x20 / 0x40 with DeltaPos for 0x10 and 0x40, DeltaRot for 0x20), 0x80 = DeltaPos,
 *            0x100 = DeltaRot (normalised); -5 when the relation is unknown
 *   769 cmv, 771 gkv  receipt with result 0, no state change (dispatcher cases 0x8e / 0x8d)
 *   770 gqd  not in the native switch ("Unknown Relation Request") -> consumed, counted, no receipt
 *   783 erk  case 0x52f: no action and no receipt
 *   772 lln, 773 bxk, 774 kyl, 775 hgf, 776 ixf, 777 fqy, 779 coi, 780 lkx, 781 kun  client-side engine relations
 *            (camera, first person, bone attach points, tracers, special effects); the server never sends them in
 *            our runs. Recorded as a relation (RelationGUID, amv -> amw) with a receipt, so a server sender that
 *            does appear gets the same bookkeeping.
 *
 * The GameLogic uses it for mounts (aje: 782 at mount, 778 dIO=1 at dismount, 778 dIO=256 rotation updates; the
 * receipt's ckF becomes aje.vv, the handle the dismount passes back), boats (feg) and movable storage (th). The
 * vendor interaction relations (769 das messages, RelationType 1027..1033) are NOT native: they are consumed by the
 * Java object space's SFRelationManagerContainer (ato) - see the note; this class only offers the diagnostic below.
 *
 * Child-follows-parent: SensorService calls parentMoved() from its move()/rotate() (one hook); every child relation
 * puts the child at parent (+) delta in the index, recursively (depth-limited), so mount riders, towed boats and
 * attached objects keep sensible indexed positions for the AOI / melee / parking answers.
 *
 * Switches: dfhost.services.relationStrict=true   native -5 for unknown objects (default: create anyway; the index
 *                                                  may not hold an object created on another host)
 *           dfhost.services.relationDiag=true     every 60 s (and at the first request) walk the GameLogic's object
 *                                                  spaces by reflection and log the relation / state-object tables
 *                                                  of the spaces that hold an interaction manager (ObjectType 65)
 */
final class RelationService {
    static final boolean STRICT = Boolean.getBoolean("dfhost.services.relationStrict");
    static final boolean DIAG = Boolean.getBoolean("dfhost.services.relationDiag");
    static final int DIAG_INTERVAL_MS = Integer.getInteger("dfhost.services.relationDiagMs", 60000);
    /** Object space of relation GUIDs this host assigns (the sensor space is 0xFFFFFF1). */
    static final int RELATION_SPACE = 0xFFFFFF2;
    static final int MAX_FOLLOW_DEPTH = 4;
    static final int LOG_FIRST = Integer.getInteger("dfhost.services.logRelations", 40);

    // dIO flag bits (clc / lcu dIO, same names as kgi.ddR..dea)
    static final int F_DELETE = 1, F_MODIFY = 2, F_FLAG4 = 4, F_FLAG8 = 8, F_FLAG16 = 16, F_FLAG32 = 32, F_FLAG64 = 64, F_DELTAPOS = 128, F_DELTAROT = 256, F_512 = 512;

    static final class Rel {
        final SFGUID guid;
        final int requestType;      // jsf of the creating request (782, 775, ...)
        SFGUID parent, child;       // amv, amw (engine GUIDs)
        SFGUID requester;           // ada
        int flags;                  // native relation flags (iVar4+0x34): 1 | 2 | 4 | 8 | 0x10 from dIO 4/8/0x10/0x20/0x40
        boolean collider;           // fWp
        float dx, dy, dz;           // DeltaPos
        float qx, qy, qz, qw = 1f;  // DeltaRot
        boolean hasDelta;
        long createdMs = System.currentTimeMillis();
        Rel(SFGUID guid, int requestType) { this.guid = guid; this.requestType = requestType; }
        public String toString() {
            return "rel{" + guid + " type=" + requestType + " parent=" + parent + " child=" + child + " flags=" + flags + (collider ? " collider" : "")
                    + (hasDelta ? " dPos=[" + dx + "," + dy + "," + dz + "] dRot=[" + qx + "," + qy + "," + qz + "," + qw + "]" : "") + "}";
        }
    }

    private final NativeServices s;
    private final Map<Long, Rel> byGuid = new HashMap<Long, Rel>();
    private final Map<Long, List<Rel>> byParent = new HashMap<Long, List<Rel>>();
    private final Map<Long, List<Rel>> byChild = new HashMap<Long, List<Rel>>();
    private int seq = 0;
    private int logged = 0;
    long created = 0, deleted = 0, modified = 0, notFound = 0, receipts = 0, noReceipt = 0, unknownType = 0, followed = 0, strictRejected = 0;
    /** [parity requests 2026-10-29] creates accepted although parent / child is not in this host's index (lenient default; the
     *  native answered -5). Seen live only for 775 hgf attach points on the AI node (parent = a monster engine object). */
    long acceptedUnknownParent = 0, acceptedUnknownChild = 0;
    private final java.util.Set<Integer> lenientLoggedTypes = new java.util.HashSet<Integer>();
    private final Map<Integer, Integer> perType = new TreeMap<Integer, Integer>();
    private long lastDiagMs = 0;
    private boolean inFollow = false;

    RelationService(NativeServices s) { this.s = s; }

    // ------------------------------------------------------------------ requests
    boolean handle(Object req, NativeServices.Stat st) {
        int type = Refl.getInt(req, "jsf");
        Integer n = perType.get(type);
        perType.put(type, n == null ? 1 : n + 1);
        if (DIAG) maybeDiag();
        int result = NativeServices.SF_OK;
        SFGUID touched = null;       // manager+0x28: the relation GUID the handler created or touched
        boolean receiptAllowed = true;
        switch (type) {
            case 782: {              // lcu: create
                Rel r = create(req, type);
                if (r == null) { result = NativeServices.SF_NOT_FOUND; touched = fallbackGuid(req); }
                else touched = r.guid;
                break;
            }
            case 778: {              // clc: modify / delete
                SFGUID rg = (SFGUID) Refl.getOr(req, "RelationGUID", null);
                Rel r = rg == null ? null : byGuid.get(rg.getGUID());
                if (r == null) {
                    // [dismount fix 2026-10-20 kept] the mount code passes the receipt's ckF back as RelationGUID; a
                    // relation we never saw (created before a restart) still gets an OK-looking receipt handle
                    result = NativeServices.SF_NOT_FOUND; notFound++; touched = fallbackGuid(req);
                    if (logged < LOG_FIRST) { logged++; NativeServices.log("relations: 778 clc for unknown relation " + rg + " dIO=" + Refl.getInt(req, "dIO") + " from " + Refl.getOr(req, "ada", null)); }
                    break;
                }
                int dIO = Refl.getInt(req, "dIO");
                touched = r.guid;
                if ((dIO & F_DELETE) != 0) { remove(r); deleted++; if (logged < LOG_FIRST) { logged++; NativeServices.log("relations: deleted " + r); } break; }
                if ((dIO & F_MODIFY) != 0) {
                    r.flags = 0;
                    if ((dIO & F_FLAG4) != 0) r.flags = 1;
                    if ((dIO & F_FLAG8) != 0) r.flags |= 2;
                    if ((dIO & F_FLAG16) != 0) { r.flags |= 4; readDeltaPos(req, r); }
                    if ((dIO & F_FLAG32) != 0) { r.flags |= 8; readDeltaRot(req, r); }
                    if ((dIO & F_FLAG64) != 0) { r.flags |= 0x10; readDeltaPos(req, r); }
                }
                if ((dIO & F_DELTAPOS) != 0) readDeltaPos(req, r);
                if ((dIO & F_DELTAROT) != 0) readDeltaRot(req, r);
                modified++;
                follow(r, 0);
                break;
            }
            case 769: case 771:      // cmv, gkv: receipt only (dispatcher cases 0x8e / 0x8d call the tail with result 0)
                touched = fallbackGuid(req);
                break;
            case 770:                // gqd: not in the native switch -> "Unknown Relation Request", no receipt
                unknownType++; receiptAllowed = false;
                s.unknown(req, "770 gqd is not handled by the native relation manager either");
                break;
            case 783:                // erk: case 0x52f, nothing at all
                receiptAllowed = false;
                break;
            case 772: case 773: case 774: case 775: case 776: case 777: case 779: case 780: case 781: {
                // client-side engine relations; keep a record so a receipt handle exists
                Rel r = create(req, type);
                touched = r != null ? r.guid : fallbackGuid(req);
                break;
            }
            default:
                unknownType++; receiptAllowed = false;
                s.unknown(req, "relation request type " + type + " has no native handler (Unknown Relation Request)");
                break;
        }
        boolean awP = Refl.getBool(req, "awP"), jse = Refl.getBool(req, "jse");
        if (receiptAllowed && (awP || (jse && result != 0))) {
            Object r = Refl.newInstance("gbx");
            Refl.set(r, "ada", Refl.getOr(req, "ada", null));
            Refl.set(r, "pt", Refl.getOr(req, "GUID", null));
            Refl.set(r, "ckF", touched);
            Refl.set(r, "cW", Integer.valueOf(result));
            receipts++;
            s.requests.receipts++;
            if (result != 0) st.failed++;
            st.answered++;
            s.sendResponse(r);
        } else {
            noReceipt++;
            st.ignored++;
        }
        return true;
    }

    /** lcu / attach-point creates: parent = amv, child = amw; relation GUID = the request's RelationGUID when it is a real GUID, else allocated. */
    private Rel create(Object req, int type) {
        SFGUID parent = (SFGUID) Refl.getOr(req, "amv", null);
        SFGUID child = (SFGUID) Refl.getOr(req, "amw", null);
        SFGUID requester = (SFGUID) Refl.getOr(req, "ada", null);
        boolean parentKnown = parent != null && s.sensors.find(parent) != null;
        boolean childKnown = child != null && s.sensors.find(child) != null;
        if (parent == null || child == null || (STRICT && !(parentKnown && childKnown))) {
            strictRejected++;
            if (logged < LOG_FIRST) { logged++; NativeServices.log("relations: " + type + " create rejected (parent " + parent + (parentKnown ? "" : " unknown") + ", child " + child + (childKnown ? "" : " unknown") + ")"); }
            return null;
        }
        if (!parentKnown || !childKnown) {
            if (!parentKnown) acceptedUnknownParent++;
            if (!childKnown) acceptedUnknownChild++;
            if (lenientLoggedTypes.add(type)) NativeServices.log("relations: " + type + " create ACCEPTED with an endpoint not in the index (parent " + parent
                    + (parentKnown ? "" : " unknown") + ", child " + child + (childKnown ? "" : " unknown") + "; native answered -5, -Ddfhost.services.relationStrict=true"
                    + " does; counted as acceptedUnknownParent / acceptedUnknownChild in the report, logged once per type)");
        }
        SFGUID rg = (SFGUID) Refl.getOr(req, "RelationGUID", null);
        if (!realGuid(rg)) rg = new SFGUID(NativeServices.OWN_NODE, RELATION_SPACE, ++seq);
        Rel old = byGuid.get(rg.getGUID());
        if (old != null) remove(old);      // same handle re-used (a mount re-attach): replace
        Rel r = new Rel(rg, type);
        r.parent = parent; r.child = child; r.requester = requester;
        r.collider = Refl.has(req, "fWp") && Refl.getBool(req, "fWp");
        int dIO = Refl.has(req, "dIO") ? Refl.getInt(req, "dIO") : 0;
        if ((dIO & F_FLAG4) != 0) r.flags = 1;
        if ((dIO & F_FLAG8) != 0) r.flags |= 2;
        if ((dIO & F_FLAG16) != 0) r.flags |= 4;
        if ((dIO & F_FLAG32) != 0) r.flags |= 8;
        if ((dIO & F_FLAG64) != 0) r.flags |= 0x10;
        readDeltaPos(req, r);
        readDeltaRot(req, r);
        byGuid.put(rg.getGUID(), r);
        index(byParent, parent, r);
        index(byChild, child, r);
        created++;
        if (logged < LOG_FIRST) { logged++; NativeServices.log("relations: created " + r + (parentKnown ? "" : " (parent not in the index)") + (childKnown ? "" : " (child not in the index)")); }
        follow(r, 0);
        return r;
    }

    private void remove(Rel r) {
        byGuid.remove(r.guid.getGUID());
        unindex(byParent, r.parent, r);
        unindex(byChild, r.child, r);
    }

    private static void index(Map<Long, List<Rel>> m, SFGUID k, Rel r) {
        if (k == null) return;
        List<Rel> l = m.get(k.getGUID());
        if (l == null) { l = new ArrayList<Rel>(2); m.put(k.getGUID(), l); }
        l.add(r);
    }

    private static void unindex(Map<Long, List<Rel>> m, SFGUID k, Rel r) {
        if (k == null) return;
        List<Rel> l = m.get(k.getGUID());
        if (l == null) return;
        l.remove(r);
        if (l.isEmpty()) m.remove(k.getGUID());
    }

    private static void readDeltaPos(Object req, Rel r) {
        Object p = Refl.getOr(req, "DeltaPos", null);
        if (!(p instanceof SFVector3)) return;
        SFVector3 v = (SFVector3) p;
        // native: a component outside [-32768, 32768] resets the delta to 0 (FUN_013078f0)
        if (Math.abs(v.x) > 32768f || Math.abs(v.y) > 32768f || Math.abs(v.z) > 32768f) { r.dx = r.dy = r.dz = 0; }
        else { r.dx = v.x; r.dy = v.y; r.dz = v.z; }
        r.hasDelta = true;
    }

    private static void readDeltaRot(Object req, Rel r) {
        Object q = Refl.getOr(req, "DeltaRot", null);
        if (q == null) return;
        float x = Refl.getFloat(q, "x"), y = Refl.getFloat(q, "y"), z = Refl.getFloat(q, "z"), w = Refl.getFloat(q, "jxk");
        float n = (float) Math.sqrt(x * x + y * y + z * z + w * w);
        if (n < 1e-6f || Float.isNaN(n)) { r.qx = r.qy = r.qz = 0; r.qw = 1; }
        else { r.qx = x / n; r.qy = y / n; r.qz = z / n; r.qw = w / n; }   // native normalises (D3DXQuaternionNormalize)
        r.hasDelta = true;
    }

    /** The GUID a receipt carries when no relation was created: the request's RelationGUID, else amv (the pre-existing dismount-fix rule). */
    private static SFGUID fallbackGuid(Object req) {
        Object g = Refl.getOr(req, "RelationGUID", null);
        if (!(g instanceof SFGUID)) g = Refl.getOr(req, "amv", null);
        return g instanceof SFGUID ? (SFGUID) g : null;
    }

    static boolean realGuid(SFGUID g) {
        if (g == null || g.getGUID() == 0 || g.getGUID() == -1L) return false;
        if (g.equals(SFGUID.DUMMY_GUID)) return false;
        try { if (g.equals(SFGUID.RESERVED_GUID)) return false; } catch (Throwable ignored) { }
        return true;
    }

    // ------------------------------------------------------------------ child follows parent
    /** SensorService hook: an indexed object moved or rotated; place every child relation's object at parent (+) delta. */
    void parentMoved(SFGUID parent) {
        if (parent == null || byParent.isEmpty()) return;
        List<Rel> l = byParent.get(parent.getGUID());
        if (l == null) return;
        if (inFollow) return;          // a follow move re-enters move(): the recursion below already handles depth
        inFollow = true;
        try {
            for (Rel r : new ArrayList<Rel>(l)) follow(r, 0);
        } finally { inFollow = false; }
    }

    private void follow(Rel r, int depth) {
        if (depth > MAX_FOLLOW_DEPTH || r.parent == null || r.child == null || r.parent.equals(r.child)) return;
        SensorService.Obj p = s.sensors.find(r.parent);
        if (p == null) return;
        float[] d = rotate(p.qx, p.qy, p.qz, p.qw, r.dx, r.dy, r.dz);
        float x = p.x + d[0], y = p.y + d[1], z = p.z + d[2];
        float[] q = mul(p.qx, p.qy, p.qz, p.qw, r.qx, r.qy, r.qz, r.qw);
        boolean was = inFollow;
        inFollow = true;
        try {
            if (s.sensors.find(r.child) != null) { s.sensors.objectMoved(r.child, x, y, z, q[0], q[1], q[2], q[3]); followed++; }
        } finally { inFollow = was; }
        List<Rel> grand = byParent.get(r.child.getGUID());
        if (grand != null) for (Rel g : new ArrayList<Rel>(grand)) follow(g, depth + 1);
    }

    /** v rotated by the unit quaternion q (x,y,z,w). */
    static float[] rotate(float qx, float qy, float qz, float qw, float x, float y, float z) {
        float n = qx * qx + qy * qy + qz * qz + qw * qw;
        if (n < 1e-6f || Math.abs(n - 1f) > 0.5f) return new float[] {x, y, z};
        float cx = qy * z - qz * y, cy = qz * x - qx * z, cz = qx * y - qy * x;
        float dx = qy * cz - qz * cy, dy = qz * cx - qx * cz, dz = qx * cy - qy * cx;
        return new float[] {x + 2 * (qw * cx + dx), y + 2 * (qw * cy + dy), z + 2 * (qw * cz + dz)};
    }

    /** Quaternion product a * b (apply b, then a). */
    static float[] mul(float ax, float ay, float az, float aw, float bx, float by, float bz, float bw) {
        return new float[] {
            aw * bx + ax * bw + ay * bz - az * by,
            aw * by - ax * bz + ay * bw + az * bx,
            aw * bz + ax * by - ay * bx + az * bw,
            aw * bw - ax * bx - ay * by - az * bz };
    }

    // ------------------------------------------------------------------ queries (tests, report)
    synchronized Rel relation(SFGUID g) { return g == null ? null : byGuid.get(g.getGUID()); }
    synchronized List<Rel> childrenOf(SFGUID parent) { List<Rel> l = parent == null ? null : byParent.get(parent.getGUID()); return l == null ? new ArrayList<Rel>() : new ArrayList<Rel>(l); }
    synchronized List<Rel> parentsOf(SFGUID child) { List<Rel> l = child == null ? null : byChild.get(child.getGUID()); return l == null ? new ArrayList<Rel>() : new ArrayList<Rel>(l); }
    synchronized int count() { return byGuid.size(); }

    String report() {
        return "relations: live=" + byGuid.size() + " created=" + created + " deleted=" + deleted + " modified=" + modified + " notFound=" + notFound
                + " rejected=" + strictRejected + " acceptedUnknownParent=" + acceptedUnknownParent + " acceptedUnknownChild=" + acceptedUnknownChild + " receipts=" + receipts + " noReceipt=" + noReceipt + " unknownType=" + unknownType + " follows=" + followed
                + " perType=" + perType + (STRICT ? " strict" : "");
    }

    // ------------------------------------------------------------------ diagnostic: the Java relation tables
    private void maybeDiag() {
        long now = System.currentTimeMillis();
        if (now - lastDiagMs < DIAG_INTERVAL_MS) return;
        lastDiagMs = now;
        try { NativeServices.log(diag(3)); } catch (Throwable e) { NativeServices.log("relations: diag failed: " + e); }
    }

    /** Static entry (periodic report / tests): see diag(int). */
    static String diagnose(int maxSpaces) {
        try { return diag(maxSpaces); } catch (Throwable e) { return "relations diag: failed " + e; }
    }

    /**
     * Walks jtq.bUz().jQB[jtq.jQv] (the SFObjectSpaceManager module) -> aFv (object spaces) and, for every space that
     * holds an interaction manager (ObjectType 65) or a vendor object (96), reports: objects by type (guv.hJm), the
     * SFRelationManagerContainer's relations (ato.bhf = bsz.cOY by RelationType, pending ato.bhg), the world state
     * manager's pending registrations (kez.kob) and its state objects / relation state objects (aye.bpt / bpu), and,
     * per 1033 relation, whether both endpoints have a state object. This is the table the subscription logic (kw.g /
     * kw.e via kez.cu / kez.cr) reads when a client gets the vendor, so an empty line here is the vendor blocker.
     */
    static String diag(int maxSpaces) throws Exception {
        StringBuilder sb = new StringBuilder("relations diag:");
        Object mgrs = Class.forName("jtq").getMethod("bUz").invoke(null);
        Map<?, ?> modules = (Map<?, ?>) Refl.get(mgrs, "jQB");
        // the SFObjectSpaceManager is not a module of its own: SFObjectLogicModuleManager.gcl holds it (SFObjectLogicModuleManager.java:209/240)
        Object osm = modules.get(Refl.getStatic("jtq", "jQv"));
        if (osm == null) {
            Object olm = modules.get(Refl.getStatic("jtq", "jQs"));
            if (olm != null) osm = Refl.getOr(olm, "gcl", null);
        }
        if (osm == null) return sb.append(" no SFObjectSpaceManager (modules=" + modules.keySet() + ")").toString();
        Map<?, ?> spaces = (Map<?, ?>) Refl.get(osm, "aFv");
        sb.append(" object spaces=" + spaces.size());
        int shown = 0, spacesWith65 = 0, total65 = 0, total68 = 0, totalRel = 0, totalRelSO = 0, totalSO = 0, pendingKob = 0;
        List<Object> guvs = new ArrayList<Object>(spaces.values());
        Object kezAny = null;
        for (Object guv : guvs) {
            Map<?, ?> objs = (Map<?, ?>) Refl.get(guv, "hJm");
            int n65 = 0, n68 = 0, n96 = 0;
            Map<Integer, Integer> byType = new TreeMap<Integer, Integer>();
            for (Object kof : new ArrayList<Object>(objs.values())) {
                int t = ((Integer) kof.getClass().getMethod("getObjectType").invoke(kof)).intValue();
                Integer c = byType.get(t); byType.put(t, c == null ? 1 : c + 1);
                if (t == 65) n65++; else if (t == 68) n68++; else if (t == 96) n96++;
            }
            total65 += n65; total68 += n68;
            Object ato = Refl.getOr(guv, "hJy", null), kez = Refl.getOr(guv, "hJz", null);
            if (kez != null) kezAny = kez;
            if (n65 == 0 && n96 == 0) continue;
            spacesWith65++;
            if (shown++ >= maxSpaces) continue;
            Object guid = guv.getClass().getMethod("getGUID").invoke(guv);
            sb.append("\n   space " + guid + ": objects=" + objs.size() + " (65 inn=" + n65 + ", 68 quest=" + n68 + ", 96 vendor=" + n96 + ") byType=" + byType);
            sb.append("\n      filters: ato=" + (ato != null) + " kez=" + (kez != null));
            Map<Object, Object> relByGuid = new HashMap<Object, Object>();
            if (ato != null) {
                Object bhf = Refl.get(ato, "bhf");
                Map<?, ?> cOY = (Map<?, ?>) Refl.get(bhf, "cOY");
                List<?> pending = (List<?>) Refl.get(ato, "bhg");
                Map<Integer, Integer> relTypes = new TreeMap<Integer, Integer>();
                for (Object abg : new ArrayList<Object>(cOY.values())) {
                    int rt = ((Integer) abg.getClass().getMethod("getRelationType").invoke(abg)).intValue();
                    Integer c = relTypes.get(rt); relTypes.put(rt, c == null ? 1 : c + 1);
                    relByGuid.put(abg.getClass().getMethod("getGUID").invoke(abg), abg);
                }
                sb.append("\n      ato relations (bsz.cOY)=" + cOY.size() + " byRelationType=" + relTypes + " pending(bhg)=" + pending.size());
                if (!pending.isEmpty()) {
                    int k = 0;
                    for (Object abg : new ArrayList<Object>(pending)) {
                        if (k++ >= 6) break;
                        Object rg = abg.getClass().getMethod("rG").invoke(abg), rh = abg.getClass().getMethod("rH").invoke(abg);
                        Object start = guv.getClass().getMethod("br", SFGUID.class).invoke(guv, rg), end = guv.getClass().getMethod("br", SFGUID.class).invoke(guv, rh);
                        sb.append("\n         pending " + abg + " start=" + (start == null ? "MISSING" : start.getClass().getName()) + " end=" + (end == null ? "MISSING" : end.getClass().getName()));
                    }
                }
            }
            if (kez != null) {
                List<?> kob = (List<?>) Refl.get(kez, "kob");
                Object aye = Refl.get(kez, "knX");
                Map<?, ?> bpt = (Map<?, ?>) Refl.get(aye, "bpt");
                Map<?, ?> bpu = (Map<?, ?>) Refl.get(aye, "bpu");
                Map<?, ?> so = (Map<?, ?>) bpt.get(guid);
                Map<?, ?> rso = (Map<?, ?>) bpu.get(guid);
                Map<Integer, Integer> soTypes = new TreeMap<Integer, Integer>();
                if (so != null) for (Object gct : new ArrayList<Object>(so.values())) {
                    int t = ((Integer) gct.getClass().getMethod("getObjectType").invoke(gct)).intValue();
                    Integer c = soTypes.get(t); soTypes.put(t, c == null ? 1 : c + 1);
                }
                int pendingHere = 0;
                for (Object kof : new ArrayList<Object>(kob)) {
                    SFGUID g = (SFGUID) kof.getClass().getMethod("getGUID").invoke(kof);
                    if (g != null && g.getOSGUID().equals(guid)) pendingHere++;
                }
                sb.append("\n      kez: pending registrations (kob) here=" + pendingHere + " of " + kob.size() + " | state objects (aye.bpt)=" + (so == null ? 0 : so.size()) + " byType=" + soTypes
                        + " | relation state objects (aye.bpu)=" + (rso == null ? 0 : rso.size()));
                // every ato relation whose endpoints involve a 65: is it a relation state object, do both ends have state objects?
                int k = 0;
                for (Object abg : relByGuid.values()) {
                    int rt = ((Integer) abg.getClass().getMethod("getRelationType").invoke(abg)).intValue();
                    if (rt != 1033 && rt != 1029 && rt != 1030) continue;
                    if (k++ >= 8) break;
                    SFGUID rg = (SFGUID) abg.getClass().getMethod("rG").invoke(abg), rh = (SFGUID) abg.getClass().getMethod("rH").invoke(abg), ag = (SFGUID) abg.getClass().getMethod("getGUID").invoke(abg);
                    Object relSO = aye.getClass().getMethod("cs", SFGUID.class).invoke(aye, ag);
                    Object startSO = aye.getClass().getMethod("cn", SFGUID.class).invoke(aye, rg);
                    Object endSO = aye.getClass().getMethod("cn", SFGUID.class).invoke(aye, rh);
                    Object startObj = guv.getClass().getMethod("br", SFGUID.class).invoke(guv, rg), endObj = guv.getClass().getMethod("br", SFGUID.class).invoke(guv, rh);
                    sb.append("\n         rel " + rt + " " + ag + " " + rg + " -> " + rh + ": relationSO=" + (relSO != null) + " startSO=" + (startSO == null ? "none" : startSO.getClass().getName())
                            + " endSO=" + (endSO == null ? "none" : endSO.getClass().getName()) + " startObj=" + (startObj == null ? "none" : startObj.getClass().getName()) + " endObj=" + (endObj == null ? "none" : endObj.getClass().getName()));
                }
            }
        }
        if (kezAny != null) {
            Object aye = Refl.get(kezAny, "knX");
            Map<?, ?> bpt = (Map<?, ?>) Refl.get(aye, "bpt");
            Map<?, ?> bpu = (Map<?, ?>) Refl.get(aye, "bpu");
            for (Object m : bpt.values()) totalSO += ((Map<?, ?>) m).size();
            for (Object m : bpu.values()) totalRelSO += ((Map<?, ?>) m).size();
            pendingKob = ((List<?>) Refl.get(kezAny, "kob")).size();
        }
        sb.append("\n   totals: spaces with 65/96=" + spacesWith65 + " objects 65=" + total65 + " 68=" + total68 + " | kez state objects=" + totalSO + " relation state objects=" + totalRelSO + " pending kob=" + pendingKob);
        return sb.toString();
    }
}
