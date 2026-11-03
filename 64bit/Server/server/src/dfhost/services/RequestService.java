package dfhost.services;

import java.util.HashMap;
import java.util.Map;

import spenefett.util.SFGUID;
import spenefett.util.SFVector3;

/**
 * SFRequestBase (jad) family: scene-graph / object / sensor / physics / timer / relation / containment / 2D
 * requests that the Java sends to the native request managers ("Unknown Object Request: ", "Unknown Sensor
 * Request: ", ... in the native strings). Request type = jad.jsf; the high byte is the family
 * (256 2D, 512 system/sensor, 768, 1024 object, 1280, 1536, 1792, 2048, 2304, 2560, 2816, 3072, 3328, 3584,
 * 3840, 4096), the factory per family is SFObjectSpaceManager.ef(int).
 *
 * Responses are SFResponseBase subclasses with fdI = response type. Where a typed response exists its id equals
 * the request id (38 pairs, e.g. 524 pd -> 524 jna, 1026 dyu -> 1026 bdj); each family also has a base
 * response class with fdI = family id (512 fwe, 1024 agy, ...). The native "ReceiptResponse" carries exactly the
 * SFResponseBase fields: RequestingObjectGUID (ada), EngineGUID (ckF), RequestGUID (pt), Result (cW).
 *
 * Emulation: a request with Receipt (awP) set gets a receipt = the family base response with ada / pt / ckF
 * copied and cW = 0; a ConditionalReceipt (jse) is only sent by the native side on failure, and we do not fail,
 * so it gets nothing; requests without either flag are fire-and-forget (consumed, no response). Typed data
 * responses (sensor contents, physics results, ...) are not emulated: they need a scene/physics model.
 */
final class RequestService {
    private final NativeServices s;
    /** family id -> base response class (fdI == family id), from the decompiled SFResponseBase subclasses. */
    static final Map<Integer, String> FAMILY_RECEIPT = new HashMap<Integer, String>();
    static {
        FAMILY_RECEIPT.put(256, "ny");
        FAMILY_RECEIPT.put(512, "fwe");
        FAMILY_RECEIPT.put(768, "gbx");
        FAMILY_RECEIPT.put(1024, "agy");
        FAMILY_RECEIPT.put(1280, "eht");
        FAMILY_RECEIPT.put(1536, "jng");
        FAMILY_RECEIPT.put(1792, "aig");
        FAMILY_RECEIPT.put(2304, "djr");
        FAMILY_RECEIPT.put(2560, "ii");
    }
    int receipts = 0, fireAndForget = 0, conditional = 0, parking = 0, rayCasts = 0, discQueries = 0, discHits = 0, lineQueries = 0, lineHits = 0;
    // [static occlusion 2026-10-21] see notes/static_occlusion.md
    static final float LINE_EYE = Float.parseFloat(System.getProperty("dfhost.staticWorld.lineEye", "1.0"));
    /** [housing 2026-10-23] vertical tolerance of a house / plot for 2818 line queries (base meshes are ~6 m, houses ~12 m). */
    static final float HOUSE_HALF_HEIGHT = 8f;

    /** [housing 2026-10-23] footprint radius (m, from the meshes' BoundingBox) of the player house plots r_House_0N_Base and
     *  houses r_House_0N (resourcetree ids), 0 for everything else. */
    static float houseRadius(int type) {
        switch (type) {
            case 103187: case 103182: return 8.2f;    // cottage   playerhouse_base_01 / house_01
            case 103188: case 103183: return 10.5f;   // house     _02
            case 103189: case 103184: return 11.6f;   // villa     _03
            case 103190: case 103185: return 13.4f;   // large villa _04
            case 103493: case 103494: return 16.2f;   // keep      _05
            default: return 0f;
        }
    }
    static final long PROBE_WAIT_MS = Long.getLong("dfhost.staticWorld.probeWaitMs",
            NativeServices.OWN_NODE >= 300 && NativeServices.OWN_NODE < 400 ? 1000L : 0L).longValue();   // blocking only on a GL (rare player teleports)
    int lineOccluded = 0, probeStatic = 0, losOccluded = 0, hullOccluded = 0, hullReach = 0;
    private int typedLogged = 0;
    static final int TYPED_LOG = Integer.getInteger("dfhost.services.typedLog", 60).intValue();   // [area spells 2026-10-22] how many typed answers are logged
    private void typedLog(String what) { if (typedLogged < TYPED_LOG) { typedLogged++; NativeServices.log("services: typed answer " + what); } }
    String typedReport() { return "typed answers: parking=" + parking + " rayCasts=" + rayCasts + " discQueries=" + discQueries + " (with hits " + discHits + (DISC_VERBOSE ? ", sector " + discSector + ", rayFan " + discRayFan : "") + ") lineQueries=" + lineQueries + " (stopped by static " + lineOccluded + ") groundProbesOnStatic=" + probeStatic + " losBlockedByStatic=" + losOccluded + " pirateHull(lines " + hullOccluded + ", reach " + hullReach + ")" + " receipts=" + receipts + " fireAndForget=" + fireAndForget + (MELEE_FAITHFUL ? " collisionSwaps=" + collisionSwaps : "") + " | " + areaReport() + (los != null ? " | " + los.report() : "") + (disc != null ? " | " + disc.report() : ""); }

    // [audit3 W2-C 2026-10-27, closes L4-04] melee disc (2821) answer path, chosen per JVM:
    //   -Ddfhost.disc.rayFan=false (default): the 32-bit server's sensor-index sector test, restored verbatim from main's
    //                                         RequestService (reach + 0.5 m, 3 m vertical slack, lpy facing) = what the VPS runs
    //   -Ddfhost.disc.rayFan=true            : the private 3D ray fan (DiscService, commit 0132f570) for A/B comparison
    // -Ddfhost.disc.log=N (default 0; the private x64 stack passes 400): the first N disc answers are logged as
    //   "disc[sector|rayFan] ... -> k target(s)". [W2-D] With rayFan=false and disc.log=0 (the main / arena servers) nothing is
    //   logged or reported beyond what main logged before the upstream.
    // [faithful melee 2026-10-29, reports\MELEE_DEEP_RESEARCH_2026-10-29.md] ONE switch for the original hit rules:
    //   -Ddfhost.melee.faithful=true : the ray fan (implies dfhost.disc.rayFan, with structures and fallback bodies, DiscService),
    //                                  and front/back hit locations on the 2818 line answers (power attack, disabling blow,
    //                                  knockback, seize, line spells) and the 2819 sphere answers (whirlwind, mount attack, area
    //                                  splash) by 012efac0's 1.3708 / 1.7708 rule, and on missile hits by 012efbe0 (ShooterService).
    //   default false = exactly the current live behaviour (sector test, every line / sphere / missile location as before).
    static final boolean MELEE_FAITHFUL = Boolean.getBoolean("dfhost.melee.faithful");
    static final boolean DISC_RAY_FAN = Boolean.getBoolean("dfhost.disc.rayFan") || MELEE_FAITHFUL;
    static final int DISC_LOG = Integer.getInteger("dfhost.disc.log", 0).intValue();
    static final boolean DISC_VERBOSE = DISC_RAY_FAN || DISC_LOG > 0;
    private int discLogged = 0;
    int discSector = 0, discRayFan = 0;
    private void discLog(String what) { if (discLogged < DISC_LOG) { discLogged++; NativeServices.log("services: " + what); } }
    private final DiscService disc;
    RequestService(NativeServices s) {
        this.s = s;
        this.disc = DISC_RAY_FAN ? new DiscService(s) : null;
        if (DISC_VERBOSE) NativeServices.log("services: melee disc 2821 answered by " + (DISC_RAY_FAN ? "the 3D ray fan (DiscService, dfhost.disc.rayFan=true)"
                : "the 32-bit sector test (main RequestService, dfhost.disc.rayFan=false)"));
        if (MELEE_FAITHFUL) NativeServices.log("services: melee faithful mode ON (dfhost.melee.faithful=true): ray fan + structures + fallback bodies, front/back on line / sphere / missile hits");
        if (disc != null) disc.loaded();   // log "disc collision: loaded N authored body schemes" at start, not at the first swing
    }
    LosService los;   // [ai review LOS 2026-10-23]
    /** [archery faithful 2026-10-29] the melee body shapes, shared with the missile test (ShooterService); null without the switch. */
    DiscService disc() { return disc; }
    int collisionSwaps = 0;

    boolean handle(Object req, NativeServices.Stat st) {
        int type = Refl.getInt(req, "jsf");
        boolean receipt = Refl.getBool(req, "awP");
        boolean conditionalReceipt = Refl.getBool(req, "jse");
        // [archery faithful 2026-10-29] 3353 hal = SFSwapCollisionSchemeRequest (gop / kso .L: the static + dynamic scheme of the
        // node bT after a posture / life mode change: crouching, resting, downed). The game's scheme manager waits for the typed
        // 5385 oc (IS = swapped) before it sends the next swap; with no answer every body kept its spawn scheme forever and the
        // server never learned that a player crouched. With the faithful switch: remember the scheme for the missile test and
        // answer IS=true as the native did. Without the switch: unchanged (fire-and-forget receipt below).
        if (type == 3353 && MELEE_FAITHFUL && disc != null && Refl.cls("oc") != null) {
            SFGUID bT = (SFGUID) Refl.getOr(req, "bT", null);
            Object scheme = Refl.getOr(req, "hQn", null);
            disc.posture(bT, scheme instanceof String ? (String) scheme : null, bT == null ? null : s.sensors.objectByEngine(bT));
            Object r = Refl.newInstance("oc");
            Refl.set(r, "ada", Refl.getOr(req, "ada", null));
            Refl.set(r, "pt", Refl.getOr(req, "GUID", null));
            Refl.set(r, "cW", NativeServices.SF_OK);
            Refl.set(r, "IS", Boolean.TRUE);
            collisionSwaps++; typedLog("3353 collision scheme " + scheme + " for " + bT + " -> 5385 oc IS=true");
            st.answered++;
            s.sendResponse(r);
            return true;
        }
        // [logout fix 2026-10-20] 1040 bym = SFObjectMoveToValidParkingPositionRequest (native strings "ParkingPos",
        // "FoundValidParkingPosition", "failed to find parking place"). The session object (jis.kT) sets its
        // parking-pending flag and only clears it in jis.a(avr): the typed 1029 avr response, not the family receipt.
        // Without it "Logout timer has timed out. Awaiting parking response" repeats forever and the character is
        // never saved. We have no terrain, so answer "no better place found" (blj=false): kpe.hy(false) makes
        // kpe.cdV() return the character's current position (fvQ), which is what the save uses.
        if (type == 1040 && Refl.cls("avr") != null) {
            Object r = Refl.newInstance("avr");
            Refl.set(r, "ada", Refl.getOr(req, "ada", null));
            Refl.set(r, "pt", Refl.getOr(req, "GUID", null));
            Refl.set(r, "ckF", engineGuid(req));
            Refl.set(r, "cW", NativeServices.SF_OK);
            // [logout position 2026-10-21] the native answered with the character's CURRENT position as the parking
            // place (kpe.aS -> fvR, returned by cdV() for the save). blj=false made the save use fvQ = the position
            // from the login/respawn message, so every logout put the character back at the login spot. The index
            // tracks the player's engine object (bT) from the client position stream: hand that position back.
            SensorService.Obj me = s.sensors.objectByEngine(engineGuid(req));
            if (me != null) {
                Refl.set(r, "blj", Boolean.TRUE);
                Refl.set(r, "blk", new SFVector3(me.x, me.y, me.z));
                Refl.set(r, "bll", Refl.newInstance("jei"));
                Refl.set(r, "blm", Boolean.FALSE);
            } else {
                Refl.set(r, "blj", Boolean.FALSE);
            }
            parking++; typedLog("1040 parking for " + Refl.getOr(req, "ada", null) + " -> " + Refl.getOr(r, "blk", "keep stored position"));
            st.answered++;
            s.sendResponse(r);
            return true;
        }
        // [teleport fix 2026-10-20] 2818 dho = SFLineContainmentRequest (ray cast). Teleports (beo.S) and jumps
        // (beo.a) wait for the typed 4866 bpi; the family has no base receipt class, so without this answer every
        // GM teleport hung silently. Ground from the navmeshes / terrain (Ground); no hit -> empty bpi, and the
        // game tells the player "Could not find ground level for wanted position".
        if (type == 2818 && Refl.cls("bpi") != null) {
            Object r = Refl.newInstance("bpi");
            Refl.set(r, "ada", Refl.getOr(req, "ada", null));
            Refl.set(r, "pt", Refl.getOr(req, "GUID", null));
            Refl.set(r, "cW", NativeServices.SF_OK);
            Object gs = Refl.getOr(req, "GS", null);
            Object dir = Refl.getOr(req, "Direction", null);
            float len = Refl.getFloat(req, "Length");
            int rayKind = Refl.getInt(req, "erM");   // 1 = ground probe (beo.S teleport), 2 = line vs objects (bpl/fhk ranged harvesters, beo jump)
            // [ranged 2026-10-21] erM 2: the line harvesters (bpl, fhk: nR(2), nS(4), start = character position,
            // Direction = a local-space axis + Rotation) want the OBJECTS the segment passes through, nearest first,
            // with every array filled (a null array makes the harvester bail = no shot). Answered from the sensor
            // index: objects within 1.2 m of the segment, own object space excluded. No terrain occlusion yet.
            if (rayKind == 2 && gs instanceof SFVector3 && dir instanceof SFVector3 && len > 0) {
                SFVector3 o = (SFVector3) gs;
                float[] d = rotate((SFVector3) dir, Refl.getOr(req, "Rotation", null));
                float mx = o.x + d[0] * len * 0.5f, my = o.y + d[1] * len * 0.5f, mz = o.z + d[2] * len * 0.5f;
                SFGUID ada = (SFGUID) Refl.getOr(req, "ada", null);
                // [static occlusion 2026-10-21] the line stops at the first face of placed level geometry: objects beyond
                // a wall are not returned. Tested LINE_EYE m above the start (the start is the character's feet; a
                // horizontal line at foot height would catch every curb and stair riser).
                float wallT = len;
                dfhost.terrain.StaticWorld.Hit wall = Ground.STATIC ? Ground.staticRay(o.x, o.y + LINE_EYE, o.z, d[0], d[1], d[2], len, 0L) : null;
                if (wall != null) { wallT = wall.t; lineOccluded++; }
                // [on-ship mobs 2026-11-01] a pirate hull's decks / walls cut the target line like a wall (spells and target harvesters
                // of players and monsters alike: nobody targets through the hull or the deck between two levels); upward / downward
                // placement probes are left alone
                if (d[1] > -0.5f && d[1] < 0.9f) {
                    float hh = PirateDecks.hullHit(o.x, o.y + LINE_EYE, o.z, o.x + d[0] * len, o.y + LINE_EYE + d[1] * len, o.z + d[2] * len, 0.3f);
                    if (!Float.isNaN(hh) && hh < wallT) { wallT = hh; lineOccluded++; hullOccluded++; }
                }
                // [area spells 2026-10-22] the target harvesters (bpl multi / fhk single, erN = 4) also take the WORLD as a
                // target: gea.e accepts an entry whose owner is bvd.cVR (= RESERVED_GUID) with a ResourceType > 0, and the
                // harvester then targets the point (aau = cZl). Ground-target spells (Volcano, Ice Storm, Death Fog, Impale,
                // Wall of Fire ...: TargetInfo_Line + tg_Resources + an area subskill) place their area there; before, a
                // line that met no body returned nothing and the spell fizzled. The world entry is the first of the
                // terrain crossing (sampled from the request's start, which is ~1.1-1.5 m above the mesh position) and the
                // static face; bodies beyond it are cut. The jump (beo, erN = 2) is unchanged.
                float groundT = Float.MAX_VALUE;
                boolean worldTarget = Refl.getInt(req, "erN") == 4;
                if (worldTarget) {
                    groundT = terrainCrossing(o.x, o.y, o.z, d[0], d[1], d[2], len);
                    if (wall != null && wall.t < groundT) groundT = wall.t;
                    if (groundT < wallT) wallT = groundT;
                }
                java.util.List<Object[]> hits = new java.util.ArrayList<Object[]>();
                // [deployables 2026-11-01] the second placement probe (gun: 3 m straight up from the chosen spot + 0.25 m) cancels
                // silently on an EMPTY answer and accepts only r_Fauna entries: natively the deploying character's own body is on
                // that line. Keep the own object space for short upward lines so the character is returned.
                // [city conquest 2026-11-01] the siege stone placement (jul.handleLineContainmentResponse: 10 m straight up from the
                // ground spot + 0.25 m) is the same kind of probe: it accepts only r_Fauna / r_Dynamic Clan Bindstones entries and says
                // "no suitable placement found" on an empty answer, so it gets the character too (exact length, jul.jRE = 10).
                boolean upClear = d[1] > 0.9f && (len <= PLACE_MAX_LEN || Math.abs(len - SIEGE_UP_LEN) < 0.01f);
                for (SensorService.Obj ob : s.sensors.objectsWithin(mx, my, mz, len * 0.5f + 2.0f)) {
                    if (!upClear && ada != null && ob.owner != null && ada.getObjectSpaceGUID() == ob.owner.getObjectSpaceGUID() && ada.getNodeID() == ob.owner.getNodeID()) continue;
                    float vx = ob.x - o.x, vy = ob.y - o.y, vz = ob.z - o.z;
                    float t = vx * d[0] + vy * d[1] + vz * d[2];
                    if (upClear && t < 0 && t > -2.0f) t = 0;   // [deployables] a ~2 m body standing on the line's start
                    if (t < 0 || t > len || t > wallT) continue;
                    float px = o.x + d[0] * t, py = o.y + d[1] * t, pz = o.z + d[2] * t;
                    float ex = ob.x - px, ey = ob.y - py, ez = ob.z - pz;
                    // [housing 2026-10-23] player house plots / houses are 16-32 m buildings, not 2 m bodies: the deed's claim
                    // ray (icm.t: 20 m from the eye along the view) must hit the foundation it crosses (notes/housing_impl.md)
                    float hr = houseRadius(ob.type);
                    if (hr > 0) {
                        float hy = Math.max(0, Math.abs(ey) - HOUSE_HALF_HEIGHT);
                        if (ex * ex + ez * ez > hr * hr || hy > 0) continue;
                        hits.add(new Object[] {Float.valueOf(t), ob, new SFVector3(px, py, pz)});
                        continue;
                    }
                    float perp2 = ex * ex + ez * ez + Math.max(0, Math.abs(ey) - 1.0f) * Math.max(0, Math.abs(ey) - 1.0f);   // bodies are ~2 m tall
                    if (perp2 > 1.2f * 1.2f) continue;
                    hits.add(new Object[] {Float.valueOf(t), ob, new SFVector3(px, py, pz)});
                }
                java.util.Collections.sort(hits, new java.util.Comparator<Object[]>() {
                    public int compare(Object[] a, Object[] b) { return Float.compare((Float) a[0], (Float) b[0]); }
                });
                boolean world = worldTarget && groundT <= len;
                if (world) { lineGround++; hits.add(new Object[] {Float.valueOf(groundT), null, new SFVector3(o.x + d[0] * groundT, o.y + d[1] * groundT, o.z + d[2] * groundT)}); }
                // [deployables 2026-11-01] the placement probe (axc.O: track flags, camp fire, strongboxes - erM 2 / erN 2, start =
                // feet + 0.5 m, straight down, 0.75 m) picks the nearest r_Terrain entry (lft.laC) as the spot; without a world
                // entry every placement said "could not find suitable placement". Short downward lines now also get the ground
                // (navmesh / terrain / static floors, like the teleport probe) when it lies on the line, with PLACE_SLACK under it
                // for terrain / mesh height differences.
                if (!world && d[1] < -0.9f && len <= PLACE_MAX_LEN) {
                    float hy = Ground.heightAt(o.x, o.z, o.y, len + PLACE_SLACK, Ground.STATIC ? o.y : Float.NaN);
                    if (!Float.isNaN(hy) && hy <= o.y && hy >= o.y - len - PLACE_SLACK) {
                        float t = Math.min(len, o.y - hy);
                        lineGround++; placeProbes++;
                        hits.add(new Object[] {Float.valueOf(t), null, new SFVector3(o.x, hy, o.z)});
                    }
                }
                int k = hits.size();
                SFGUID[] eng = new SFGUID[k], own = new SFGUID[k];
                SFVector3[] pos = new SFVector3[k];
                float[] dist = new float[k], ck = new float[k];
                int[] rt = new int[k], hl = new int[k], cu = new int[k];
                for (int i = 0; i < k; i++) {
                    SensorService.Obj ob = (SensorService.Obj) hits.get(i)[1];
                    pos[i] = (SFVector3) hits.get(i)[2];
                    dist[i] = (Float) hits.get(i)[0];
                    if (ob == null) { eng[i] = SFGUID.RESERVED_GUID; own[i] = SFGUID.RESERVED_GUID; rt[i] = GROUND_RESOURCE_TYPE; hl[i] = -1; continue; }
                    eng[i] = ob.engine; own[i] = ob.owner != null ? ob.owner : ob.engine;
                    rt[i] = ob.type;
                    if (MELEE_FAITHFUL) hl[i] = lineHitLocation(ob, o, d, dist[i]);   // [faithful melee] 0132ddc0 -> 012efac0 at the hit point
                }
                Refl.set(r, "cKp", eng); Refl.set(r, "cKq", own); Refl.set(r, "cKs", pos); Refl.set(r, "cKr", dist);
                Refl.set(r, "cKt", ck); Refl.set(r, "ResourceTypes", rt); Refl.set(r, "cKu", hl); Refl.set(r, "cKv", cu);
                lineQueries++; if (k > 0) lineHits++;
                if (MELEE_FAITHFUL && k > 0) discLog("line[faithful] from " + o + " len " + len + " -> " + k + " object(s) " + locations(rt, hl));
                typedLog("2818 line query from " + o + " dir [" + d[0] + "," + d[1] + "," + d[2] + "] len " + len + " -> " + k + " object(s)" + (k > 0 ? " first " + eng[0] + " type " + rt[0] + " at " + dist[0] + " m" : "")
                        + (wall != null ? " (stopped by " + wall.object + " at " + wall.t + " m)" : ""));
                st.answered++;
                s.sendResponse(r);
                return true;
            }
            if (gs instanceof SFVector3 && dir instanceof SFVector3 && ((SFVector3) dir).y < -0.5f) {
                SFVector3 o = (SFVector3) gs;
                float hy = Ground.heightAt(o.x, o.z, o.y, len, Float.NaN);
                // [static occlusion 2026-10-21] the ground probe (teleport landing) takes the highest of terrain / navmesh
                // and the static floors (roofs, bridges, stairs) on the line, waiting up to PROBE_WAIT_MS for levels
                // that are not loaded yet (GL only, 1 s: GM / recall teleports are rare; the stats node never waits)
                if (Ground.STATIC) {
                    float sf = Ground.staticFloor(o.x, o.z, o.y, o.y - len, PROBE_WAIT_MS);
                    if (!Float.isNaN(sf) && (Float.isNaN(hy) || sf > hy)) { hy = sf; probeStatic++; }
                }
                if (!Float.isNaN(hy)) {
                    SFVector3 hit = new SFVector3(o.x, hy, o.z);
                    SFGUID none = new SFGUID(0, 0, 0);
                    Refl.set(r, "cKs", new SFVector3[] {hit});
                    Refl.set(r, "cKq", new SFGUID[] {none});
                    Refl.set(r, "cKp", new SFGUID[] {none});
                    Refl.set(r, "cKr", new float[] {o.y - hy});
                    Refl.set(r, "cKt", new float[] {0f});
                    Refl.set(r, "ResourceTypes", new int[] {0});
                    Refl.set(r, "cKu", new int[] {0});
                    Refl.set(r, "cKv", new int[] {0});
                }
            }
            rayCasts++; typedLog("2818 ray cast from " + gs + " -> " + java.util.Arrays.toString((Object[]) Refl.getOr(r, "cKs", new Object[0])));
            st.answered++;
            s.sendResponse(r);
            return true;
        }
        // [combat fix 2026-10-20] 2821 lou = disc containment (melee swing arc): SFTargetHarvesterDisc (ksp) sends it
        // with lpx = position, dvV = facing, dpc = reach, liF = arc angle (radians), lpz = max targets, eiK = the
        // attacker's own engine GUIDs, and waits for the typed 4865 cfi (ObjectGUIDs cKp, OwnerObjectGUIDs cKq,
        // Positions cKs, ResourceTypes, HitLocations cKu) - a missing answer jams the skill target session
        // ("Skill 's_Swords' already has a targetsession running") and nothing is ever hittable. Answered from the
        // sensor index: objects within reach whose direction lies inside the arc, own objects excluded.
        // [audit3 W2-C] both paths below; DISC_RAY_FAN picks one (default false = this sector test, as on the 32-bit server).
        if (type == 2821 && Refl.cls("cfi") != null) {
            Object r = Refl.newInstance("cfi");
            Refl.set(r, "ada", Refl.getOr(req, "ada", null));
            Refl.set(r, "pt", Refl.getOr(req, "GUID", null));
            Refl.set(r, "cW", NativeServices.SF_OK);
            if (DISC_RAY_FAN) {
                // 0132f570: original 3D ray fan against authored body schemes and world collision.
                // lpz is NumRayTests, liF is the full angle; no horizontal/vertical range slack.
                java.util.List<DiscService.Hit> hits = disc.cast(req);
                int k = hits.size(); SFGUID[] eng = new SFGUID[k], own = new SFGUID[k];
                SFVector3[] pos = new SFVector3[k]; int[] types = new int[k], locations = new int[k];
                for (int i = 0; i < k; i++) { DiscService.Hit h = hits.get(i); eng[i] = h.engine; own[i] = h.owner;
                    pos[i] = h.position; types[i] = h.type; locations[i] = h.location; }
                Refl.set(r, "cKp", eng); Refl.set(r, "cKq", own); Refl.set(r, "cKs", pos);
                Refl.set(r, "ResourceTypes", types); Refl.set(r, "cKu", locations);
                discQueries++; if (k > 0) discHits++; discRayFan++;
                typedLog("2821 disc ray fan at " + Refl.getOr(req, "lpx", null) + " reach " + Refl.getFloat(req, "dpc")
                    + " -> " + k + " target(s)" + (k > 0 ? " first " + eng[0] + " type " + types[0] : ""));
                if (discLogged < DISC_LOG) {
                    StringBuilder sb = new StringBuilder();
                    for (DiscService.Hit h : hits) sb.append(' ').append(h.type).append('/').append(h.kind).append('@').append(String.format(java.util.Locale.ROOT, "%.2f", h.distance))
                        .append('/').append(h.location == 0 ? "FRONT" : h.location == 1 ? "BACK" : "none");
                    Object ax = Refl.getOr(req, "dvV", null);
                    discLog("disc[rayFan] at " + Refl.getOr(req, "lpx", null) + " fwd " + Refl.getOr(req, "lpy", null) + " normal " + ax
                        + (ax instanceof SFVector3 && Math.abs(((SFVector3) ax).y) < 0.5f ? " (vertical swing)" : "")
                        + " reach " + Refl.getFloat(req, "dpc") + String.format(java.util.Locale.ROOT, " arc %.1f deg", Math.toDegrees(Refl.getFloat(req, "liF")))
                        + " rays " + Refl.getInt(req, "lpz") + " mask " + Refl.getInt(req, "glW") + " -> " + k + " target(s)" + sb);
                }
                st.answered++; s.sendResponse(r); return true;
            }
            java.util.List<SFGUID> eng = new java.util.ArrayList<SFGUID>();
            java.util.List<SFGUID> own = new java.util.ArrayList<SFGUID>();
            java.util.List<SFVector3> pos = new java.util.ArrayList<SFVector3>();
            java.util.List<Integer> types = new java.util.ArrayList<Integer>();
            Object p = Refl.getOr(req, "lpx", null);
            // [two-player test 2026-10-21] the facing is lpy = rotation*(0,0,1); dvV = rotation*(0,1,0) is the disc's normal
            // (ksp.aEU). Using dvV made a player's level swing fall back to world +Z (its horizontal part is ~0) and a swing
            // while looking up face backwards (notes/two_player_test.md 3).
            // [monster combat polish 2026-10-21] the same for MONSTERS (notes/monster_combat_polish.md 1): a monster's skill
            // rotation is the AI's aim quaternion (evf.java:393 len.mB = the view direction lzi stores with
            // len.c(bmu, jei.cy(aim)), lzi.java:1625/1638/1678), and jei.cy (jei.java:385) builds it so that rotation*(0,0,1)
            // = the aim vector. lpy is therefore the swing direction for every attacker; dvV (rotation*(0,1,0)) of a monster
            // aiming up at a player's chest points BACKWARDS horizontally (live: lpy=[0.22,0.39,0.89] dvV=[-0.09,0.92,-0.38]).
            // dvV stays the fallback for a request without a usable lpy.
            Object d = Refl.getOr(req, "dvV", null);
            Object fwd = Refl.getOr(req, "lpy", null);
            if (fwd instanceof SFVector3
                    && Math.abs(((SFVector3) fwd).x) + Math.abs(((SFVector3) fwd).z) > 1e-3f) d = fwd;
            float reach = Refl.getFloat(req, "dpc");
            float arc = Refl.getFloat(req, "liF");
            int max = Refl.getInt(req, "lpz");
            Object own0 = Refl.getOr(req, "eiK", null);
            if (p instanceof SFVector3 && reach > 0) {
                SFVector3 o = (SFVector3) p;
                float dx = 0, dy = 0, dz = 1;
                if (d instanceof SFVector3) {
                    SFVector3 v = (SFVector3) d; float n = (float) Math.sqrt(v.x * v.x + v.y * v.y + v.z * v.z);
                    if (n > 1e-6f) { dx = v.x / n; dy = v.y / n; dz = v.z / n; }
                }
                float cosArc = (float) Math.cos(arc > 0 ? arc : Math.PI / 3);
                // disc containment = a horizontal sector: distance and arc in the XZ plane, 3 m of vertical slack
                // (the index holds mesh-height monster positions, the player's point is ~2 m higher)
                for (SensorService.Obj ob : s.sensors.objectsWithin(o.x, o.y, o.z, reach + 4.0f)) {
                    boolean self = false;
                    if (own0 instanceof SFGUID[]) for (SFGUID g : (SFGUID[]) own0) if (g != null && (g.equals(ob.engine) || g.equals(ob.owner))) self = true;
                    if (self) continue;
                    SFGUID ada = (SFGUID) Refl.getOr(req, "ada", null);
                    if (ada != null && ob.owner != null && ada.getObjectSpaceGUID() == ob.owner.getObjectSpaceGUID() && ada.getNodeID() == ob.owner.getNodeID()) continue;   // the attacker's own object space
                    float vx = ob.x - o.x, vy = ob.y - o.y, vz = ob.z - o.z;
                    if (Math.abs(vy) > 3.0f) continue;
                    float n = (float) Math.sqrt(vx * vx + vz * vz);
                    if (n > reach + 0.5f) continue;
                    float hn = (float) Math.sqrt(dx * dx + dz * dz);
                    float hx = hn > 1e-6f ? dx / hn : 0, hz = hn > 1e-6f ? dz / hn : 1;
                    if (n > 1e-3f && (vx * hx + vz * hz) / n < cosArc) continue;
                    if (PirateDecks.bodiesBlocked(o.x, o.y, o.z, ob.x, ob.y, ob.z)) { hullReach++; continue; }   // [on-ship mobs] melee never through a deck / hull wall
                    eng.add(ob.engine); own.add(ob.owner != null ? ob.owner : ob.engine); pos.add(ob.pos()); types.add(ob.type);
                    if (max > 0 && eng.size() >= max) break;
                }
            }
            int k = eng.size();
            int[] rt = new int[k], hl = new int[k];
            for (int i = 0; i < k; i++) { rt[i] = types.get(i); hl[i] = 0; }
            Refl.set(r, "cKp", eng.toArray(new SFGUID[k]));
            Refl.set(r, "cKq", own.toArray(new SFGUID[k]));
            Refl.set(r, "cKs", pos.toArray(new SFVector3[k]));
            Refl.set(r, "ResourceTypes", rt);
            Refl.set(r, "cKu", hl);
            discQueries++; if (k > 0) discHits++; typedLog("2821 disc query at " + p + " reach " + reach + " -> " + k + " target(s)" + (k > 0 ? " first " + eng.get(0) + " type " + rt[0] : ""));
            discSector++; discLog("disc[sector] at " + p + " reach " + reach + " -> " + k + " target(s)" + (k > 0 ? " first " + eng.get(0) + " type " + rt[0] : "") + (k > 1 ? " types " + java.util.Arrays.toString(rt) : ""));
            st.answered++;
            s.sendResponse(r);
            return true;
        }
        // [area spells 2026-10-22] 2819 czo = SFSphereContainmentRequest (native field names: SphereCenter eiH, SphereRadius,
        // ReachableFromCenter dzf, NumRayObjectTests eiI, UseObjectType eiJ, ObjectType, IgnoreObjects eiK, IgnoreInvisible eiL).
        // Senders: the area function objects (bap SFAreaInstantEffectFO and the timed / duration / infinite variants) that
        // every SFAreaModificationSkill / SFMissileModificationSkill creates through 9224 jic - i.e. the DAMAGE of nearly
        // every missile spell (s_Fireball_Area, s_Firebolt_area, s_Cursed Bolt_1 ...), arrows (s_Archery_1), ground-target
        // spells (Volcano, Ice Storm ...), self-centred areas (Earthquake, Explosion) - and the sphere harvesters (kr:
        // TargetInfo_Sphere spells such as Acid Explosion / Tornado, cbb whirlwinds, mcg boats). They wait for the typed 4867
        // gtz (cKp object GUIDs, cKq owner GUIDs, cKs positions, ResourceTypes, cKu hit locations); before this nothing
        // answered (family 2816 has no receipt, awP false) so none of them ever applied anything (live GL: czo seen=37
        // answered=0). Answered from the sensor index (players + creatures, as the shooter): bodies whose cylinder lies
        // within the sphere, minus eiK and remote replicas, one entry per owner; with ReachableFromCenter the body must be
        // visible from the centre past placed level geometry and the terrain (notes/area_spells.md).
        if (type == 2819 && Refl.cls("gtz") != null) {
            Object r = Refl.newInstance("gtz");
            Refl.set(r, "ada", Refl.getOr(req, "ada", null));
            Refl.set(r, "pt", Refl.getOr(req, "GUID", null));
            Refl.set(r, "cW", NativeServices.SF_OK);
            Object c = Refl.getOr(req, "eiH", null);
            float radius = Refl.getFloat(req, "SphereRadius");
            boolean reach = Refl.getBool(req, "dzf");
            boolean useType = Refl.getBool(req, "eiJ");
            int objType = Refl.getInt(req, "ObjectType");
            Object ign = Refl.getOr(req, "eiK", null);
            java.util.List<SensorService.Obj> found = new java.util.ArrayList<SensorService.Obj>();
            int blocked = 0;
            if (c instanceof SFVector3 && radius >= 0f) {
                SFVector3 o = (SFVector3) c;
                java.util.Set<Long> owners = new java.util.HashSet<Long>();
                for (SensorService.Obj ob : s.sensors.objectsWithin(o.x, o.y, o.z, radius + 3.0f)) {
                    if (ob.remoteReplica) continue;
                    if (useType && objType != 0 && ob.type != objType) continue;
                    boolean skip = false;
                    if (ign instanceof SFGUID[]) for (SFGUID g : (SFGUID[]) ign) if (g != null && (sameObject(g, ob.engine) || sameObject(g, ob.owner))) skip = true;
                    if (skip) continue;
                    if (bodyDistance(o.x, o.y, o.z, ob) > radius) continue;
                    SFGUID own = ob.owner != null ? ob.owner : ob.engine;
                    long key = ((long) own.getObjectSpaceGUID() << 32) ^ (own.getObjectGUID() & 0xffffffffL);
                    if (owners.contains(key)) continue;
                    if (reach && !reachable(o.x, o.y, o.z, ob)) { blocked++; continue; }
                    if (PirateDecks.bodiesBlocked(o.x, o.y, o.z, ob.x, ob.y, ob.z)) { blocked++; hullReach++; continue; }   // [on-ship mobs] not through a deck / hull wall
                    owners.add(key);
                    found.add(ob);
                }
            }
            int k = found.size();
            SFGUID[] eng = new SFGUID[k], own = new SFGUID[k];
            SFVector3[] pos = new SFVector3[k];
            int[] rt = new int[k], hl = new int[k];
            for (int i = 0; i < k; i++) {
                SensorService.Obj ob = found.get(i);
                eng[i] = ob.engine; own[i] = ob.owner != null ? ob.owner : ob.engine; pos[i] = ob.pos(); rt[i] = ob.type; hl[i] = 0;
                // [faithful melee] 0132d100 -> 012efac0 with the sphere centre (whirlwind / mount attack = the attacker, splash = the impact)
                if (MELEE_FAITHFUL && c instanceof SFVector3) { SFVector3 sc = (SFVector3) c; hl[i] = disc.lineLocation(ob, sc.x, sc.y, sc.z); }
            }
            Refl.set(r, "cKp", eng); Refl.set(r, "cKq", own); Refl.set(r, "cKs", pos);
            Refl.set(r, "ResourceTypes", rt); Refl.set(r, "cKu", hl);
            sphereQueries++; if (k > 0) sphereHits++; sphereBlocked += blocked;
            typedLog("2819 sphere query at " + c + " radius " + radius + (reach ? " (reachable from centre)" : "") + " -> " + k + " target(s)"
                    + (k > 0 ? " first " + own[0] + " type " + rt[0] : "") + (blocked > 0 ? ", " + blocked + " behind cover" : ""));
            if (MELEE_FAITHFUL && k > 0) discLog("sphere[faithful] at " + c + " radius " + radius + " -> " + k + " target(s) " + locations(rt, hl));
            st.answered++;
            s.sendResponse(r);
            return true;
        }
        // AI visibility/ground probes (fzn/eip) require cjl even though awP is false.
        // The available scene supports terrain/navmesh intersection, not building triangle occlusion.
        if (type == 2823 && LosService.NATIVE) {   // [ai review LOS 2026-10-23] the native rules (LosService)
            if (los == null) los = new LosService(s.sensors);
            Object r = los.answer(req);
            st.answered++; s.sendResponse(r);
            if (CombatTap.ON) CombatTap.probe(Refl.getOr(req, "hsC", null), los.lastHits, los.lastKinds);   // TEST ONLY diagnostic
            return true;
        }
        if (type == 2823) {
            Object lines = Refl.getOr(req, "hsC", null);
            java.util.List<Object> hits = new java.util.ArrayList<Object>();
            int count = lines == null ? 0 : java.lang.reflect.Array.getLength(lines);
            for (int i = 0; i < count; i++) {
                Object line = java.lang.reflect.Array.get(lines, i);
                SFVector3 from = (SFVector3)Refl.getOr(line, "GS", null), dir = (SFVector3)Refl.getOr(line, "Direction", null);
                float length = Refl.getFloat(line, "Length");
                if (from == null || dir == null || length <= 0 || Float.isInfinite(length) || Float.isNaN(length)) continue;
                // [static occlusion 2026-10-21] the first face of placed level geometry on the line (walls, houses, rocks)
                // is a hit like the ground: the AI's eye -> target line of sight no longer sees through buildings
                float dirLen = (float) Math.sqrt(dir.x * dir.x + dir.y * dir.y + dir.z * dir.z);
                dfhost.terrain.StaticWorld.Hit wall = Ground.STATIC && dirLen > 1e-6f ? Ground.staticRay(from.x, from.y, from.z, dir.x, dir.y, dir.z, length * dirLen, 0L) : null;
                float wallD = wall == null ? Float.MAX_VALUE : wall.t / dirLen;
                int samples = Math.min(512, Math.max(1, (int)Math.ceil(length / 2f)));
                boolean found = false;
                for (int j = 1; j <= samples; j++) {
                    float d = length * j / samples;
                    if (d > wallD) break;
                    float x = from.x + dir.x * d, y = from.y + dir.y * d, z = from.z + dir.z * d;
                    float ground = Ground.heightAt(x, z, Math.max(from.y, y) + 2f, Math.abs(from.y - y) + 4f, Float.NaN);
                    if (Float.isNaN(ground) || y > ground) continue;
                    found = true;
                    Object hit = Refl.newInstance("dum");
                    Refl.set(hit, "eGh", i); Refl.set(hit, "bT", new SFGUID(0,0,0)); Refl.set(hit, "mF", new SFGUID(0,0,0));
                    Refl.set(hit, "lB", d); Refl.set(hit, "WorldPosition", new SFVector3(x,ground,z));
                    Refl.set(hit, "eGi", new SFVector3(0,1,0)); Refl.set(hit, "ResourceType", 0);
                    hits.add(hit); break;
                }
                if (!found && wall != null) {   // [static occlusion 2026-10-21] the wall came before any ground crossing
                    Object hit = Refl.newInstance("dum");
                    Refl.set(hit, "eGh", i); Refl.set(hit, "bT", new SFGUID(0,0,0)); Refl.set(hit, "mF", new SFGUID(0,0,0));
                    Refl.set(hit, "lB", wallD); Refl.set(hit, "WorldPosition", new SFVector3(wall.x, wall.y, wall.z));
                    Refl.set(hit, "eGi", new SFVector3(wall.nx, wall.ny, wall.nz)); Refl.set(hit, "ResourceType", 0);
                    hits.add(hit); losOccluded++;
                }
            }
            Object r = Refl.newInstance("cjl");
            Refl.set(r, "ada", Refl.getOr(req, "ada", null)); Refl.set(r, "pt", Refl.getOr(req, "GUID", null));
            Refl.set(r, "cW", NativeServices.SF_OK);
            Object array = java.lang.reflect.Array.newInstance(Refl.cls("dum"), hits.size());
            for (int i = 0; i < hits.size(); i++) java.lang.reflect.Array.set(array, i, hits.get(i));
            Refl.set(r, "dGO", array); st.answered++; s.sendResponse(r);
            if (CombatTap.ON) CombatTap.probe(lines, hits, null);   // TEST ONLY diagnostic
            return true;
        }
        // generic path: only requests that asked for a receipt get one (typed answers above run regardless)
        if (!receipt) {
            if (conditionalReceipt) conditional++; else fireAndForget++;
            catchAllOnce(type, conditionalReceipt ? 1 : 0, req, conditionalReceipt
                    ? "consumed without a response (ConditionalReceipt only: the native answered only a failure)"
                    : "consumed without a response (fire-and-forget, no Receipt flag)");
            st.ignored++;
            return true;
        }
        String cls = FAMILY_RECEIPT.get(type & 0xFF00);
        if (cls == null || Refl.cls(cls) == null) {
            st.unknown++;
            s.unknown(req, "receipt requested for SFRequestBase type " + type + " (family " + (type & 0xFF00) + ") and no response class is known");
            return true;
        }
        Object r = Refl.newInstance(cls);
        Refl.set(r, "ada", Refl.getOr(req, "ada", null));
        Refl.set(r, "pt", Refl.getOr(req, "GUID", null));
        Refl.set(r, "ckF", engineGuid(req));
        Refl.set(r, "cW", NativeServices.SF_OK);
        receipts++;
        catchAllOnce(type, 2, req, "answered with the generic family receipt " + cls + " cW=SF_OK, but NOTHING was done: no typed answer"
                + " and no native model behind this request type (SERVER_PARITY_REPORT #8)");
        st.answered++;
        s.sendResponse(r);
        return true;
    }

    // [parity requests 2026-10-29, Source/notes/parity_requests.md] the catch-all paths above log ONCE per request type and path
    // (0 fire-and-forget, 1 conditional, 2 false SF_OK receipt), so a new request type reaching them is visible in the host log.
    private final java.util.Set<Integer> catchAllLogged = new java.util.HashSet<Integer>();
    private void catchAllOnce(int type, int path, Object req, String what) {
        synchronized (catchAllLogged) { if (catchAllLogged.size() >= 512 || !catchAllLogged.add(type * 4 + path)) return; }
        NativeServices.log("services: catch-all request type " + type + " (" + req.getClass().getName() + ", family " + (type & 0xFF00)
                + ") " + what + "; first one from " + Refl.getOr(req, "ada", null) + " (logged once per type)");
    }

    // [area spells 2026-10-22] ---------------------------------------------------------------------------------------
    /** Resource type answered for a terrain / static-geometry hit (r_Terrain in resourcetree.xml). The Java rejects a hit
     *  with ResourceType <= 0 ("notifyTargetObjectsFound() ResourceType 0 is invalid") and filters by target group. */
    static final int GROUND_RESOURCE_TYPE = Integer.getInteger("dfhost.groundResourceType", 103404).intValue();
    int sphereQueries = 0, sphereHits = 0, sphereBlocked = 0, lineGround = 0, placeProbes = 0;
    /** [deployables 2026-11-01] downward placement probes: longest line treated as one, and how far below its end the ground may be. */
    static final float PLACE_MAX_LEN = 5f, PLACE_SLACK = 1.5f;
    /** [city conquest 2026-11-01] length of the siege stone's upward clearance probe (jul.jRE). */
    static final float SIEGE_UP_LEN = 10f;

    /** [faithful melee] hit location of a 2818 line answer: the entry point on the body (the line's closest point to the body, moved back
     *  along the line by the body radius) seen from the target (0132ddc0 calls 012efac0 with the scheme hit point). */
    int lineHitLocation(SensorService.Obj ob, SFVector3 o, float[] d, float t) {
        if (disc == null) return 0;
        float px = o.x + d[0] * t, py = o.y + d[1] * t, pz = o.z + d[2] * t;
        float ex = ob.x - px, ez = ob.z - pz, r = LosService.bodyDims(ob.type)[0], perp2 = ex * ex + ez * ez;
        float back = (float) Math.sqrt(Math.max(0f, r * r - perp2));
        return disc.lineLocation(ob, px - d[0] * back, py - d[1] * back, pz - d[2] * back);
    }

    static String locations(int[] rt, int[] hl) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < rt.length; i++) sb.append(i == 0 ? "" : " ").append(rt[i]).append('/').append(hl[i] == 0 ? "FRONT" : hl[i] == 1 ? "BACK" : "none");
        return sb.append(']').toString();
    }

    static boolean sameObject(SFGUID a, SFGUID b) {
        return a != null && b != null && a.getObjectSpaceGUID() == b.getObjectSpaceGUID() && a.getObjectGUID() == b.getObjectGUID();
    }

    /** Distance from a point to an indexed body (the shooter's vertical cylinder: radius BODY_RADIUS, y+BODY_LOW..y+BODY_HIGH). */
    static float bodyDistance(float x, float y, float z, SensorService.Obj ob) {
        float hx = x - ob.x, hz = z - ob.z;
        float h = (float) Math.sqrt(hx * hx + hz * hz) - ShooterService.BODY_RADIUS;
        if (h < 0f) h = 0f;
        float lo = ob.y + ShooterService.BODY_LOW, hi = ob.y + ShooterService.BODY_HIGH;
        float v = y < lo ? lo - y : y > hi ? y - hi : 0f;
        return (float) Math.sqrt(h * h + v * v);
    }

    /** ReachableFromCenter: a line from 0.5 m above the centre to the body (chest, waist, knees) that no static face and no
     *  terrain cuts. Levels that are not loaded count as open (never blocks the request). */
    static boolean reachable(float cx, float cy, float cz, SensorService.Obj ob) {
        float sy = cy + 0.5f;
        float[] hs = {1.5f, 0.9f, 0.3f};
        for (float h : hs) {
            float tx = ob.x, ty = ob.y + h, tz = ob.z;
            float dx = tx - cx, dy = ty - sy, dz = tz - cz;
            float len = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
            if (len < 0.3f) return true;
            float ux = dx / len, uy = dy / len, uz = dz / len;
            float probe = Math.max(0f, len - 0.4f);   // stop short of the body itself
            if (Ground.STATIC) {
                dfhost.terrain.StaticWorld.Hit w = Ground.staticRay(cx, sy, cz, ux, uy, uz, probe, 0L);
                if (w != null) continue;
            }
            if (terrainCrossing(cx, sy, cz, ux, uy, uz, probe) < Float.MAX_VALUE) continue;
            return true;
        }
        return false;
    }

    /** First point (metres along the unit direction) where the segment goes under the raw terrain surface, sampled every
     *  metre; a start inside a slope's ground sample gets the shooter's allowance (start depth + 0.25 m); a start deeper
     *  than 4 m (dungeon, cave) is not tested. Float.MAX_VALUE = no crossing. */
    static float terrainCrossing(float ox, float oy, float oz, float dx, float dy, float dz, float len) {
        float g0 = Ground.terrainHeight(ox, oz);
        float allowance = 0f;
        if (!Float.isNaN(g0)) {
            float d0 = g0 - oy;
            if (d0 > ShooterService.UNDERGROUND) return Float.MAX_VALUE;
            allowance = Math.max(0f, d0) + ShooterService.START_SLACK;
        }
        boolean above = !Float.isNaN(g0) && g0 - oy <= 0f;
        int n = Math.max(1, (int) Math.ceil(len / 1.0f));
        float prevT = 0f, prevDepth = Float.isNaN(g0) ? Float.NaN : g0 - oy;
        for (int k = 1; k <= n; k++) {
            float t = len * k / n;
            float px = ox + dx * t, py = oy + dy * t, pz = oz + dz * t;
            float g = Ground.terrainHeight(px, pz);
            if (Float.isNaN(g)) { prevT = t; continue; }
            float depth = g - py, limit = above ? 0f : allowance;
            if (depth > limit) {
                float frac = 1f;
                if (!Float.isNaN(prevDepth) && prevDepth <= limit && depth - prevDepth > 1e-6f) frac = (limit - prevDepth) / (depth - prevDepth);
                return prevT + (t - prevT) * frac;
            }
            if (depth <= 0f) above = true;
            prevDepth = depth; prevT = t;
        }
        return Float.MAX_VALUE;
    }

    String areaReport() {
        return "area spells: sphereQueries=" + sphereQueries + " (with targets " + sphereHits + ", bodies behind cover " + sphereBlocked + ") lineGroundHits=" + lineGround + " groundResourceType=" + GROUND_RESOURCE_TYPE;
    }

    /** Unit direction after the request's rotation (jei quaternion x,y,z,jxk=w); identity when absent. */
    static float[] rotate(SFVector3 v, Object q) {
        float x = v.x, y = v.y, z = v.z;
        if (q != null) {
            float qx = Refl.getFloat(q, "x"), qy = Refl.getFloat(q, "y"), qz = Refl.getFloat(q, "z"), qw = Refl.getFloat(q, "jxk");
            float n = qx * qx + qy * qy + qz * qz + qw * qw;
            if (n > 1e-6f && Math.abs(n - 1f) < 0.5f) {
                // v' = v + 2w(q x v) + 2 q x (q x v)
                float cx = qy * z - qz * y, cy = qz * x - qx * z, cz = qx * y - qy * x;
                float dx = qy * cz - qz * cy, dy = qz * cx - qx * cz, dz = qx * cy - qy * cx;
                x = x + 2 * (qw * cx + dx); y = y + 2 * (qw * cy + dy); z = z + 2 * (qw * cz + dz);
            }
        }
        float l = (float) Math.sqrt(x * x + y * y + z * z);
        if (l < 1e-6f) return new float[] {0, 0, 1};
        return new float[] {x / l, y / l, z / l};
    }

    /** The engine object the request targets: bT (zc / cxd families: SFGUID bT), else ab (sensor family). */
    static SFGUID engineGuid(Object req) {
        Object g = Refl.getOr(req, "bT", null);
        if (!(g instanceof SFGUID)) g = Refl.getOr(req, "ab", null);
        // [dismount fix 2026-10-20] relation requests (family 768, e.g. 782 lcu "attach rider to mount", clc fields)
        // carry no bT/ab; the mount code stores the receipt's EngineGUID as the relation handle
        // (aje.receiveResponse: vv = gbx.Jr()) and the DISMOUNT (aje.xj) returns at once when it is null - the
        // rider stayed glued to the mount with a dead controller. The native engine answers with the relation's
        // GUID; we hand back the request's RelationGUID (else amv), which the later 778 detach passes straight back.
        if (!(g instanceof SFGUID)) g = Refl.getOr(req, "RelationGUID", null);
        if (!(g instanceof SFGUID)) g = Refl.getOr(req, "amv", null);
        return g instanceof SFGUID ? (SFGUID) g : null;
    }
}
