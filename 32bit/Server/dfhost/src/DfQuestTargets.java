/*
 * [quest targets 2026-10-23, notes/quest_chains_impl.md section 8] Places the objects that USE_SKILL_ON_OBJECT quests ask the
 * player to use / strike / cast at (chests, shrines, statues, tombs: resource tree group r_Quest Target Props, meshes
 * prop/all/quest_targets/*.xml) as server objects on a GameLogic node.
 *
 * Why: 61 complex quests (215 with the quests that need them as a prerequisite) could never be finished - their targets
 * were placed by the production built-tile object spaces, which this install does not have (no level file, no zone file
 * holds them). The game itself only needs an object of that resource type that the player can hit:
 *   s_Use Object  : client 4617 cgs -> kcn SFUseObjectSkill -> 1028 range check on the mesh -> 9240 lco -> dgy SFUseObjectFO,
 *                   branch r_Quest Target Props (lft.lfv): 10253 mf{skill, resource} to the player -> wd -> jis.c -> fiu.a
 *                   -> the quest server (kqj handleUseSkillOnObjectQuestVerify) completes the step.
 *   weapon / spell: SFContainerSkill (bib) reports every hit target's resource type the same way (jis.c).
 *
 * Source of truth: xml-files/zones/dynamic_objects_questtargets.xml (SFLevelInfoFile layout like the other
 * dynamic_objects_* files; written by Source/tools/quest_check/make_quest_targets.py; one SFLevelObjectQuestTarget per
 * object: ResourceName, DescriptionFilename (the client mesh description under xml/), DisplayName, Position, Rotation).
 *
 * How an object is built (the same steps hdl.E / the IO take for a resource object, with a fixed class template because
 * the quest-target resources have no server resource file of their own): keo.h() loads the class template
 * xml-files/server/resource/r_sea fortress invulnerable.xml (SFGenericPhysicalObject = frf, MESH_FOR_STRUCTURE, no
 * health) -> retyped to the quest resource, mesh description = DescriptionFilename, GUIDs for the object and its mesh
 * from the objectspace of the LSO manager (bvd.cWR, the objectspace player-placed objects live in), mesh (gcu.bbb())
 * placed at Position / Rotation, then guv.a() adds the object: initialize() adds the mesh with its 1027 relation and the
 * area of interest sends both to the clients near it (371 htc mesh create carries the XMLFileName).
 *
 * Nothing is stored: the objects are created again at every GameLogic start. The ticker re-creates one that vanished
 * (picked up, removed by a GM) every 30 s.
 *
 * Start-up without a line in HostBridge: the kjr override (quest message verification, one per vendor quest server)
 * calls bootstrap() from its constructor - on the GameLogic the vendors' quest servers are built while the game thread
 * dispatches the vendor creates, i.e. at a safe point, after the objectspaces exist. bootstrap() adds one Ticker (an
 * eyg = esw + lct, no mesh, never sent to a client) to the LSO manager's objectspace; its doTick (the game's own tick of
 * that objectspace) creates the objects dfhost.questTargets.delaySeconds (20) later and runs the 30 s check.
 * -Ddfhost.questTargets=false switches it off; only on a GameLogic (-Ddfhost.mode=9, the default of dfhost.Main).
 */
import java.util.ArrayList;
import java.util.List;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;
import spenefett.gamelogic.framework.objectspace.SFObjectSpaceManager;
import spenefett.util.SFGUID;
import spenefett.util.SFVector3;

public final class DfQuestTargets {
    static final String FILE = System.getProperty("dfhost.questTargets.file", "xml-files/zones/dynamic_objects_questtargets.xml");
    static final String TEMPLATE_DIR = "xml-files/server/resource";
    static final String TEMPLATE = System.getProperty("dfhost.questTargets.template", "r_sea fortress invulnerable.xml");
    static final int ATTR_DISPLAY_NAME = 1328;

    static final class Entry {
        String resource, description, display, level;
        int type;
        SFVector3 pos;
        SFVector3 rot;
        SFGUID guid, mesh;
        int created;
    }

    static final List entries = new ArrayList();
    static boolean loaded = false;
    static hdl factory;
    static int createdTotal = 0, recreated = 0, failed = 0;
    static String lastError = "";
    static String skippedNames = "";

    static final boolean ENABLED = !"false".equalsIgnoreCase(System.getProperty("dfhost.questTargets", "true"))
            && Integer.getInteger("dfhost.mode", 9).intValue() == 9;
    static final double DELAY = Double.parseDouble(System.getProperty("dfhost.questTargets.delaySeconds", "20"));
    static final double CHECK = 30.0;
    static boolean bootstrapped = false;
    static Ticker ticker;

    private DfQuestTargets() {
    }

    /** One game object that ticks: places the targets after the delay, then checks them every 30 s. */
    public static final class Ticker extends eyg {
        double clock = 0, nextCheck = 0;
        boolean started = false, gaveUp = false;
        int attempts = 0;

        public void doTick(spenefett.util.SFGameTime t) {
            if (gaveUp) return;
            clock += t.FrameTime;
            try {
                if (!started) {
                    if (clock < DELAY + attempts * 5.0) return;
                    attempts++;
                    String r = start();
                    if (r == null) {
                        if (attempts > 60) { gaveUp = true; log("quest targets: objectspaces never became ready - nothing placed"); }
                        return;
                    }
                    started = true;
                    nextCheck = clock + CHECK;
                    log(r);
                    return;
                }
                if (clock >= nextCheck) {
                    nextCheck = clock + CHECK;
                    String r = tick();
                    if (r != null) log(r);
                }
            } catch (Throwable e) {
                gaveUp = true;
                log("quest targets: switched off after an error: " + e);
            }
        }
    }

    /** Called by the kjr override's constructor (game thread, message dispatch). Cheap after the first call. */
    public static void bootstrap() {
        if (bootstrapped || !ENABLED) return;
        bootstrapped = true;
        try {
            SFObjectSpaceManager osm = jej.gcl;
            if (osm == null || bvd.cWR == null) { log("quest targets: no objectspace manager at bootstrap - nothing placed"); return; }
            SFGUID osg = bvd.cWR.getOSGUID();
            guv os = osm.bx(osg);
            fro ids = osm.bt(osg);
            if (os == null || ids == null) { log("quest targets: objectspace " + osg + " not found at bootstrap - nothing placed"); return; }
            Ticker tk = new Ticker();
            SFGUID g = ids.DT();
            ids.ho(g);
            tk.setGUID(g);
            os.a(tk);
            ticker = tk;
            log("quest targets: ticker " + g + " added to objectspace " + osg + "; placing in " + DELAY + " s");
            Runtime.getRuntime().addShutdownHook(new Thread("quest-targets-report") {
                public void run() { log(report()); }
            });
        } catch (Throwable t) {
            log("quest targets: bootstrap failed: " + t);
        }
    }

    static void log(String m) {
        dfhost.HostBridge.hostLog(m);
    }

    /** Loads the placement file and creates every object. Returns a one-line result for the host log; null = not ready yet. */
    public static String start() {
        SFObjectSpaceManager osm = jej.gcl;
        if (osm == null || bvd.cWR == null) return null;
        SFGUID osg = bvd.cWR.getOSGUID();
        if (osm.bx(osg) == null || osm.bt(osg) == null) return null;
        if (!loaded) {
            String r = load();
            loaded = true;
            if (r != null) return r;
        }
        int ok = 0;
        StringBuilder bad = new StringBuilder();
        for (int i = 0; i < entries.size(); i++) {
            Entry e = (Entry) entries.get(i);
            String err = create(e, osm, osg);
            if (err == null) ok++;
            else if (bad.length() < 600) bad.append(" | ").append(e.resource).append(": ").append(err);
        }
        if (Boolean.getBoolean("dfhost.questTargets.list")) {
            for (int i = 0; i < entries.size(); i++) {
                Entry e = (Entry) entries.get(i);
                log("quest-target: res=" + e.type + " guid=" + (e.guid == null ? "-" : Long.toString(e.guid.getGUID())) + " mesh="
                        + (e.mesh == null ? "-" : Long.toString(e.mesh.getGUID())) + " at=" + e.pos.x + "," + e.pos.y + "," + e.pos.z + " name='" + e.resource + "'");
            }
        }
        return "quest targets: " + ok + " of " + entries.size() + " objects placed from " + FILE + " (objectspace " + osg + ")"
                + (skippedNames.length() > 0 ? "; skipped (unknown resource / no position / no description):" + skippedNames : "") + bad;
    }

    /** Every ~30 s (the caller's clock): re-creates an object that is no longer in its objectspace. */
    public static String tick() {
        SFObjectSpaceManager osm = jej.gcl;
        if (osm == null || !loaded) return null;
        SFGUID osg = bvd.cWR.getOSGUID();
        StringBuilder sb = null;
        for (int i = 0; i < entries.size(); i++) {
            Entry e = (Entry) entries.get(i);
            if (e.guid != null && osm.br(e.guid) != null) continue;
            String err = create(e, osm, osg);
            recreated++;
            if (sb == null) sb = new StringBuilder("quest targets: re-created");
            sb.append(' ').append(e.resource).append(err == null ? "" : " FAILED " + err);
        }
        return sb == null ? null : sb.toString();
    }

    public static String report() {
        return "quest targets: " + entries.size() + " entries, " + createdTotal + " creations (" + recreated + " re-created), " + failed + " failed"
                + (lastError.length() > 0 ? ", last error: " + lastError : "");
    }

    // ------------------------------------------------------------------------------------------------------------------

    static String load() {
        if (!kqo.qG(FILE)) return "quest targets: " + FILE + " not found - nothing placed";
        Document doc;
        try {
            doc = jqv.pK(FILE);
        } catch (Throwable t) {
            return "quest targets: " + FILE + " unreadable: " + t;
        }
        dux tree = hsj.bvJ();
        NodeList levels = doc.getElementsByTagName("Level");
        StringBuilder skipped = new StringBuilder();
        for (int i = 0; i < levels.getLength(); i++) {
            Element lv = (Element) levels.item(i);
            String level = attr(first(lv, "Guid"), "SFInteger");
            NodeList objs = lv.getElementsByTagName("SFLevelObjectQuestTarget");
            for (int j = 0; j < objs.getLength(); j++) {
                Element o = (Element) objs.item(j);
                Entry e = new Entry();
                e.level = level;
                e.resource = attr(first(o, "ResourceName"), "SFString");
                e.description = attr(first(o, "DescriptionFilename"), "SFString");
                e.display = attr(first(o, "DisplayName"), "SFString");
                e.pos = vec(first(o, "Position"));
                e.rot = vec(first(o, "Rotation"));
                e.type = e.resource == null ? -1 : tree.getType(e.resource);
                if (e.type <= 0 || e.pos == null || e.description == null) {
                    skipped.append(' ').append(e.resource);
                    continue;
                }
                if (e.rot == null) e.rot = new SFVector3(0f, 0f, 0f);
                entries.add(e);
            }
        }
        skippedNames = skipped.toString();
        return null;
    }

    static String create(Entry e, SFObjectSpaceManager osm, SFGUID osg) {
        try {
            if (factory == null) factory = new hdl(true);
            gcu o = factory.boU().h(TEMPLATE_DIR, TEMPLATE, true);
            if (o == null || o.baX() == null) {
                failed++;
                return lastError = "template " + TEMPLATE + " gave no object with a mesh info";
            }
            o.S(e.type);
            fro ids = osm.bt(osg);
            SFGUID g = ids.DT();
            ids.ho(g);
            SFGUID mg = ids.DT();
            ids.ho(mg);
            o.setGUID(g);
            ljh info = o.baX();
            info.setGUID(mg);
            info.setFileName(e.description);
            info.setPosition(e.pos.createCopy());
            info.setRotation(new jei(e.rot.x, e.rot.y, e.rot.z));
            bdf mesh = o.bbb();
            if (mesh == null) {
                failed++;
                return lastError = "no mesh object for " + info.Jq();
            }
            mesh.setPosition(e.pos.createCopy());
            mesh.setRotation(new jei(e.rot.x, e.rot.y, e.rot.z));
            o.b(mesh);
            if (e.display != null && e.display.length() > 0) {
                try {
                    eme name = o.aup().lE(ATTR_DISPLAY_NAME);
                    if (name != null) name.ib(e.display);
                } catch (Throwable ignored) {
                    // the template has no display name attribute: the client shows the resource name
                }
            }
            guv os = osm.bx(osg);
            os.a(o);
            if (osm.br(g) == null) {
                failed++;
                return lastError = "objectspace refused " + g;
            }
            e.guid = g;
            e.mesh = mg;
            e.created++;
            createdTotal++;
            return null;
        } catch (Throwable t) {
            failed++;
            lastError = e.resource + ": " + t;
            return t.toString();
        }
    }

    /** For tests and the GM: the placed objects as "resource guid mesh x,y,z" lines. */
    public static String list() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < entries.size(); i++) {
            Entry e = (Entry) entries.get(i);
            sb.append(e.resource).append(" type=").append(e.type).append(" guid=").append(e.guid).append(" mesh=").append(e.mesh)
              .append(" at ").append(e.pos).append(" level ").append(e.level).append('\n');
        }
        return sb.toString();
    }

    static Element first(Element p, String tag) {
        NodeList l = p.getElementsByTagName(tag);
        return l.getLength() == 0 ? null : (Element) l.item(0);
    }

    static String attr(Element p, String tag) {
        if (p == null) return null;
        Element c = first(p, tag);
        return c == null ? null : c.getAttribute("Value");
    }

    static SFVector3 vec(Element p) {
        if (p == null) return null;
        Element v = first(p, "SFVector3");
        if (v == null) return null;
        try {
            return new SFVector3(Float.parseFloat(v.getAttribute("X")), Float.parseFloat(v.getAttribute("Y")), Float.parseFloat(v.getAttribute("Z")));
        } catch (NumberFormatException ex) {
            return null;
        }
    }
}
