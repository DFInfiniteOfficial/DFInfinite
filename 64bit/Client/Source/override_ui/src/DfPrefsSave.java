// override_ui (settings persistence 2026-10-23, Source/notes/settings_persistence.md): the player's settings are saved
// soon after they change, not only when the client shuts its GUI down cleanly.
//
// Before: gui_persistence.xml (windows, chat, FOV / aim / map options, the action bar window's switches) and
// gui_manager_persistence.xml (action bar slots, video / audio options) were written only at the GUI's shutdown
// (amh.ah), input_persistence.xml (key bindings) only at gze.cleanup - a crash, a killed client or a power cut lost every
// change of the session. (The action bar's own DfUiBarSave saves the two gui files after a bar change.)
//
// Now every store that loaded through fbp is registered here and checked on the GUI's frame tick:
//   * key bindings + gui_manager (small files): every 10 s;  gui_persistence: every 60 s;
//   * request() (any class, after the player changed something): every store within ~1.5 s (debounced).
// A check collects the tree the store would save (the same persistentPersist an exit save runs) and hashes it; only a
// changed tree is written (DfPrefsIO: per server, .bak rotation, read back). The chat history in gui_persistence is left
// out of the hash, so incoming chat alone never causes a write (it is still saved with any other change and at exit).
// A store is checked only while it is the live one (amh.aHw, its kns, a gze not yet cleaned up), so a store that is
// going away or a previous character's GUI is never written.
import java.util.ArrayList;
import java.util.List;

public final class DfPrefsSave {
    static final long DEBOUNCE_MS = 1500L;
    static final long LIGHT_MS = 10000L;
    static final long HEAVY_MS = 60000L;
    static final int MAX_FAILURES = 3;

    static final class Entry {
        final djv obj;
        final String file;
        final String root;
        final boolean wrap;
        final boolean heavy;
        long hash;
        long next;
        int failures;
        int writes;

        Entry(djv obj, String file, String root, boolean wrap, long hash) {
            this.obj = obj;
            this.file = file;
            this.root = root;
            this.wrap = wrap;
            this.heavy = file.startsWith("gui_persistence");
            this.hash = hash;
        }
    }

    private static final List entries = new ArrayList();
    private static kns hookedOn;
    private static long due;
    private static final hcz TICK = new hcz() {
        public void w() {
            DfPrefsSave.tick();
        }
    };

    private DfPrefsSave() {
    }

    /** the player changed a setting: save every changed store within ~1.5 s (debounced; call from any GUI code) */
    public static void request() {
        due = System.currentTimeMillis() + DEBOUNCE_MS;
    }

    /** save every live store that changed, now (GUI thread; writes only the files whose content changed) */
    public static void saveNow() {
        try {
            due = 0L;
            long now = System.currentTimeMillis();
            List snapshot;
            synchronized (entries) {
                snapshot = new ArrayList(entries);
            }
            for (int i = 0; i < snapshot.size(); i++) {
                Entry e = (Entry)snapshot.get(i);
                if (alive(e)) check(e, now);
            }
        } catch (Throwable t) {
            DfPrefsIO.log(4, "save now: " + t);
        }
    }

    /** fbp: a store finished loading */
    static void loaded(djv obj, String file, String root, boolean wrap, lkq tree) {
        if (!(obj instanceof amh) && !(obj instanceof kns) && !(obj instanceof gze)) return;
        try {
            Entry e = new Entry(obj, file, root, wrap, hash(tree));
            long now = System.currentTimeMillis();
            e.next = now + (e.heavy ? HEAVY_MS : LIGHT_MS + (obj instanceof gze ? LIGHT_MS / 2 : 0));
            synchronized (entries) {
                for (int i = entries.size() - 1; i >= 0; i--) {
                    if (((Entry)entries.get(i)).file.equals(file)) entries.remove(i);
                }
                entries.add(e);
            }
            if (obj instanceof kns) hook((kns)obj);
        } catch (Throwable t) {
            DfPrefsIO.log(4, "autosave: cannot register " + file + ": " + t);
        }
    }

    /** fbp: a store was saved by someone else (exit save, DfUiBarSave) */
    static void saved(djv obj, String file, lkq tree) {
        synchronized (entries) {
            for (int i = entries.size() - 1; i >= 0; i--) {
                Entry e = (Entry)entries.get(i);
                if (e.obj != obj || !e.file.equals(file)) continue;
                if (obj instanceof gze) {
                    entries.remove(i);          // gze saves only in cleanup(): it is going away
                } else {
                    try {
                        e.hash = hash(tree);
                    } catch (Throwable t) {
                        // keep the old hash: the next check writes once more
                    }
                }
            }
        }
    }

    private static void hook(kns k) {
        unhook();
        try {
            k.JP.aun().a(true, TICK);
            hookedOn = k;
        } catch (Throwable t) {
            DfPrefsIO.log(4, "autosave: cannot hook the frame tick: " + t);
        }
    }

    private static void unhook() {
        if (hookedOn == null) return;
        try {
            hookedOn.JP.aun().a(false, TICK);
        } catch (Throwable t) {
            // the GUI is going away
        }
        hookedOn = null;
    }

    static boolean alive(Entry e) {
        amh a = amh.aHw;
        if (a == null) return false;
        if (e.obj instanceof amh) return e.obj == a;
        if (e.obj instanceof kns) return a.zB() == e.obj;
        return true;                         // gze: until its cleanup save (saved() removes it)
    }

    static void tick() {
        try {
            if (hookedOn == null || amh.aHw == null || amh.aHw.zB() != hookedOn) {
                unhook();
                return;
            }
            long now = System.currentTimeMillis();
            boolean all = due != 0L && now >= due;
            if (all) due = 0L;
            Entry pick = null;
            List dueList = null;                    // perf: no per-frame copy of the list; only what has to be checked is collected
            synchronized (entries) {
                for (int i = 0; i < entries.size(); i++) {
                    Entry e = (Entry)entries.get(i);
                    if (!alive(e)) {
                        entries.remove(i--);
                        continue;
                    }
                    if (all) {
                        if (dueList == null) dueList = new ArrayList();
                        dueList.add(e);
                    } else if (pick == null && now >= e.next) {
                        pick = e;                   // one periodic check per frame at most
                    }
                }
            }
            if (dueList != null) {
                for (int i = 0; i < dueList.size(); i++) check((Entry)dueList.get(i), now);
            }
            if (pick != null) check(pick, now);
        } catch (Throwable t) {
            DfPrefsIO.log(4, "autosave tick: " + t);
        }
    }

    private static void check(Entry e, long now) {
        e.next = now + (e.heavy ? HEAVY_MS : LIGHT_MS);
        if (e.failures >= MAX_FAILURES) return;
        try {
            lkq tree = fbp.dfCollect(e.obj, e.wrap);
            long h = hash(tree);
            if (h == e.hash) return;
            if (fbp.dfWrite(tree, e.file, e.root)) {
                e.hash = h;
                e.writes++;
                e.failures = 0;
                DfPrefsIO.log(3, "autosave: " + e.file + " saved (" + e.writes + " this session)");
            } else {
                e.failures++;
            }
        } catch (Throwable t) {
            e.failures++;
            DfPrefsIO.log(4, "autosave: " + e.file + ": " + t + (e.failures >= MAX_FAILURES ? " (stopped for this session)" : ""));
        }
    }

    /** FNV-1a 64 over the tree's names and shape; Chat / History (the chat log) is left out */
    static long hash(lkq tree) {
        long[] h = {0xcbf29ce484222325L};
        mix(h, tree, null);
        return h[0];
    }

    private static void mix(long[] h, lkq node, String parent) {
        String name = node.bD;
        if ("History".equals(name) && "Chat".equals(parent)) return;
        mixStr(h, name == null ? "\u0000" : name);
        mixStr(h, "(");
        for (int i = 0; i < node.size(); i++) mix(h, (lkq)node.get(i), name);
        mixStr(h, ")");
    }

    private static void mixStr(long[] h, String s) {
        long x = h[0];
        for (int i = 0; i < s.length(); i++) {
            x ^= s.charAt(i);
            x *= 0x100000001b3L;
        }
        x ^= 0xff;
        x *= 0x100000001b3L;
        h[0] = x;
    }
}
