import java.awt.Frame;
import java.io.File;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import javax.swing.SwingUtilities;
import spenefett.gamelogic.framework.objectspace.SFObjectSpaceManager;
import spenefett.util.SFGUID;
import spenefett.util.SFVector3;

/**
 * Test driver for the worldbuilder: starts spenefett.SFMainWorldbuilder and, once the editor frame (frh) is up,
 * loads objectspace files exactly like Interactive Map > Load does (jyb.loadLevels: message 4097 gky, op 1,
 * from bvd.cVT to bvd.cUO), optionally applies scripted edits, and optionally runs File > Save Worlddata (frh.aVB).
 *
 *   java ... WbAutoLoad -autoload C:\...\s18_lvl.xml[;more.xml] [-move os guid dx dy dz]... [-add os xml/rel.xml x y z ry]...
 *            [-autosave] [-autoquit] [-delay 20] <SFMainWorldbuilder args>
 *
 * -move: shifts the loaded object (objectspace os, object guid) in the editor's Java object model (izh.setPosition on
 *        the object SFObjectSpaceManager.br returns - the model File > Save writes). The render view is not refreshed.
 * -add : places a new object from a definition (path relative to dfdata, e.g. xml/prop/all/all_hay_pile001.xml) at
 *        x y z with yaw ry, through the same message 4097 op 1 the palette / undo "add object" sends (anz.mm), with a
 *        fresh guid of objectspace os from the editor's allocator (lp.hR().aO(os).DT()).
 * Edits run after the loads and one -delay; every result line starts with [WbAutoLoad].
 *
 * Used to verify loading/saving/level rebuilds without clicking (Source/notes/worldbuilder.md). Compiled against
 * test1048.jar into Source/tools/wb_autoload/classes (default package, so it may call the package-private game classes).
 */
public class WbAutoLoad {
    static final List<String[]> moves = new ArrayList<String[]>();
    static final List<String[]> adds = new ArrayList<String[]>();
    static int startWait = 30;

    public static void main(String[] args) throws Exception {
        final List<String> files = new ArrayList<String>();
        List<String> rest = new ArrayList<String>();
        boolean save = false, quit = false;
        int delay = 20;
        for (int i = 0; i < args.length; i++) {
            if (args[i].equals("-autoload")) { for (String s : args[++i].split(";")) if (s.length() > 0) files.add(s); }
            else if (args[i].equals("-autosave")) save = true;
            else if (args[i].equals("-autoquit")) quit = true;
            else if (args[i].equals("-delay")) delay = Integer.parseInt(args[++i]);
            else if (args[i].equals("-startwait")) startWait = Integer.parseInt(args[++i]);
            else if (args[i].equals("-move")) { moves.add(new String[] { args[i + 1], args[i + 2], args[i + 3], args[i + 4], args[i + 5] }); i += 5; }
            else if (args[i].equals("-add")) { adds.add(new String[] { args[i + 1], args[i + 2], args[i + 3], args[i + 4], args[i + 5], args[i + 6] }); i += 6; }
            else rest.add(args[i]);
        }
        final boolean doSave = save, doQuit = quit;
        final int wait = delay;
        Thread t = new Thread("WbAutoLoad") {
            public void run() {
                try {
                    // Stay away from AWT until the engine has started (-startwait, default 30 s). The start-up crash of
                    // 2026-10-21 afternoon (SFRenderModule access violation after failed .teq shader loads) happens with
                    // and without this wait - see Source/notes/worldbuilder.md 9.7; retry until a start succeeds.
                    Thread.sleep(startWait * 1000L);
                    frh f = null;
                    for (int i = 0; i < 600 && f == null; i++) {
                        for (Frame fr : Frame.getFrames()) if (fr instanceof frh && fr.isShowing()) f = (frh) fr;
                        if (f == null) Thread.sleep(500);
                    }
                    if (f == null) { System.out.println("[WbAutoLoad] editor frame never appeared"); return; }
                    System.out.println("[WbAutoLoad] editor frame up: " + f.getTitle());
                    Thread.sleep(wait * 1000L);
                    final frh ff = f;
                    for (final String name : files) {
                        SwingUtilities.invokeAndWait(new Runnable() { public void run() {
                            gky m = (gky) ff.g(4097);
                            m.hD(bvd.cVT);
                            m.l(bvd.cUO);
                            m.wu(1);
                            m.setFileName(new File(name).getAbsolutePath().toLowerCase());
                            ff.a(m);
                        }});
                        System.out.println("[WbAutoLoad] load requested: " + name);
                    }
                    if (!moves.isEmpty() || !adds.isEmpty()) {
                        Thread.sleep(wait * 1000L);
                        edits(ff);
                        Thread.sleep(wait * 1000L);
                        report();
                    }
                    if (doSave) {
                        Thread.sleep(wait * 1000L);
                        SwingUtilities.invokeAndWait(new Runnable() { public void run() { ff.aVB(); } });
                        System.out.println("[WbAutoLoad] Save Worlddata requested");
                    }
                    if (doQuit) {
                        Thread.sleep(wait * 1000L);
                        act.agZ = false;
                        System.out.println("[WbAutoLoad] quit requested");
                        Thread.sleep(30000L);
                        System.out.println("[WbAutoLoad] still running 30 s after the quit request - System.exit(0)");
                        System.exit(0);
                    }
                } catch (Throwable e) {
                    System.out.println("[WbAutoLoad] failed: " + e);
                    e.printStackTrace(System.out);
                }
            }
        };
        t.setDaemon(true);
        t.start();
        spenefett.SFMainWorldbuilder.main(rest.toArray(new String[0]));
    }

    static final List<SFGUID> added = new ArrayList<SFGUID>();

    /** The worldbuilder logic module's object space manager (cxf.gcl), found in the module registry jtq. */
    static SFObjectSpaceManager objects() throws Exception {
        Field reg = jtq.class.getDeclaredField("jQB");
        reg.setAccessible(true);
        for (Object m : ((Map<?, ?>) reg.get(jtq.bUz())).values()) {
            if (!(m instanceof cxf)) continue;
            Field g = spenefett.gamelogic.SFObjectLogicModuleManager.class.getDeclaredField("gcl");
            g.setAccessible(true);
            return (SFObjectSpaceManager) g.get(m);
        }
        throw new IllegalStateException("no cxf module registered");
    }

    /** Object by objectspace + object guid, any node id (loaded tile objects carry node 3: [3,50662,1190]). */
    static kof find(SFObjectSpaceManager om, int os, int obj) {
        for (Object v : om.yw().values()) {
            if (!(v instanceof guv)) continue;
            for (Object x : ((guv) v).bky()) {
                if (!(x instanceof kof)) continue;
                SFGUID g = ((kof) x).getGUID();
                if (g != null && g.getObjectSpaceGUID() == os && g.getObjectGUID() == obj) return (kof) x;
            }
        }
        return null;
    }

    static void edits(final frh ff) throws Exception {
        SFObjectSpaceManager om = objects();
        for (String[] mv : moves) {
            kof o = find(om, Integer.parseInt(mv[0]), Integer.parseInt(mv[1]));
            if (!(o instanceof izh)) { System.out.println("[WbAutoLoad] move: object " + mv[0] + ":" + mv[1] + " not found (" + o + ")"); continue; }
            izh z = (izh) o;
            SFVector3 p = z.getPosition();
            SFVector3 q = new SFVector3(p.x + Float.parseFloat(mv[2]), p.y + Float.parseFloat(mv[3]), p.z + Float.parseFloat(mv[4]));
            z.setPosition(q);
            System.out.println("[WbAutoLoad] moved " + mv[0] + ":" + mv[1] + " " + z.getObjectDescriptionFilename() + " from " + p.x + "," + p.y + "," + p.z + " to " + q.x + "," + q.y + "," + q.z);
        }
        for (final String[] ad : adds) {
            final SFGUID id = lp.hR().aO(Integer.parseInt(ad[0])).DT();
            SwingUtilities.invokeAndWait(new Runnable() { public void run() {
                gky m = (gky) ff.g(4097);
                m.hD(bvd.cVT);
                m.l(bvd.cUO);
                m.wu(1);
                m.setFileName(hip.igT + ad[1]);
                m.c(id);
                m.setPosition(new SFVector3(Float.parseFloat(ad[2]), Float.parseFloat(ad[3]), Float.parseFloat(ad[4])));
                m.setRotation(new SFVector3(0f, Float.parseFloat(ad[5]), 0f));
                ff.a(m);
            }});
            added.add(id);
            System.out.println("[WbAutoLoad] add requested: " + ad[1] + " guid os " + id.getObjectSpaceGUID() + " obj " + id.getObjectGUID());
        }
    }

    static void report() throws Exception {
        SFObjectSpaceManager om = objects();
        for (SFGUID id : added) {
            kof o = find(om, id.getObjectSpaceGUID(), id.getObjectGUID());
            if (o instanceof izh) {
                izh z = (izh) o;
                SFVector3 p = z.getPosition();
                System.out.println("[WbAutoLoad] added object present: " + id.getObjectSpaceGUID() + ":" + id.getObjectGUID() + " " + z.getObjectDescriptionFilename() + " at " + p.x + "," + p.y + "," + p.z);
            } else {
                System.out.println("[WbAutoLoad] added object NOT in the model: " + id.getObjectSpaceGUID() + ":" + id.getObjectGUID() + " (" + o + ")");
            }
        }
    }
}
