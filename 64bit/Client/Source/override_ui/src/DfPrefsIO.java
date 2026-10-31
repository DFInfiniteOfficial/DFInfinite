// override_ui (settings persistence 2026-10-23, Source/notes/settings_persistence.md): safe storage for the player's
// settings. Owner: "players spend a great deal of time setting this up and perfecting it ... this should always remain
// persistent for them". Generic - any class may use it:
//   * the game's per-character files (gui_persistence.xml, gui_manager_persistence.xml, input_persistence.xml; fbp uses
//     load / write): they live in %APPDATA%\Darkfall\Character\<n>\<character id>\ and only the native reader / writer
//     (cze.readConfigurationFile / writeConfigurationFile) knows that folder. The native writer truncates the file in
//     place (fopen "wb", fwrite, fclose; no temp file, no flush to disk), so a crash or a kill during a save leaves a
//     torn file. What we do instead, with only that API:
//       write(name): if the current file is complete XML and differs, it is copied to <name>.bak FIRST, then the main
//         file is written and read back (one retry). At every moment at least one of the two is a complete file.
//         The first save by a new client build also keeps <name>.pre-update.bak (the file as the previous build left it).
//       load(name): the main file, else <name>.bak, else <name>.pre-update.bak, else the shared copy, else the action
//         bar's <name>_backup.xml - the first that parses with real content. A main file that does not parse is kept
//         as <name>.corrupt (never overwritten with an empty file, as the jar did).
//   * PER SERVER: character ids restart at 50000 on every server and the folder is keyed by the character id only, so
//     two servers' first characters shared one action bar / layout / key file (the second server's exit save overwrote
//     the first's). The launcher runs every server from its own play folder ...\Library\servers\<server id>\game, so
//     the files go to a sub folder srv-<server id>\ of the character folder; the plain file (the "shared copy") is
//     still written too, so an older client and a first visit to a new server read the latest settings, as before.
//   * plain files (java.io, e.g. a tool's prefs in the install folder): writeFile = temp file + rename, previous kept as
//     .bak; readFile falls back to the .bak.
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import javax.xml.parsers.SAXParserFactory;
import org.xml.sax.helpers.DefaultHandler;

public final class DfPrefsIO {
    public static final String BAK = ".bak";
    public static final String PRE_UPDATE = ".pre-update.bak";
    public static final String CORRUPT = ".corrupt";
    public static final String PRESERVED = ".preserved";
    static final String BUILD_FILE = "dfprefs_build.txt";

    /** the parser of one store (fbp: enq into an lkq tree); throws when the bytes are not a usable file */
    public interface Parser {
        Object parse(byte[] data) throws Exception;
    }

    public static final class Loaded {
        public final Object tree;
        public final String from;     // the file name it came from (main, a backup, the shared copy)
        public final byte[] bytes;

        Loaded(Object tree, String from, byte[] bytes) {
            this.tree = tree;
            this.from = from;
            this.bytes = bytes;
        }
    }

    /** the native store; tests replace it (DfPrefsIOTest) */
    interface Store {
        byte[] read(String name);
        boolean write(String name, byte[] data);
    }

    static Store store = new Store() {
        public byte[] read(String name) {
            try {
                return cze.ams().readConfigurationFile(name);
            } catch (Throwable t) {
                return null;
            }
        }

        public boolean write(String name, byte[] data) {
            try {
                return cze.ams().writeConfigurationFile(name, false, data);
            } catch (Throwable t) {
                log(4, "native write of " + name + " failed: " + t);
                return false;
            }
        }
    };

    private static String ns;                                  // "" or "srv-<id>\"
    private static final Set preUpdateDone = new HashSet();     // names whose pre-update copy is decided this session
    private static final Set tainted = new HashSet();           // names whose load threw in persistentPersist
    private static final Map loadedFrom = new HashMap();        // name -> where the last load came from
    private static String buildAtStart;                         // dfprefs_build.txt as found (null = not read yet)
    private static boolean buildWritten;
    static String buildId;                                      // this client build (tests set it)

    private DfPrefsIO() {
    }

    static void log(int level, String msg) {
        try {
            dkh.c(level, "DfPrefs", msg);
        } catch (Throwable t) {
            System.out.println("DfPrefs: " + msg);
        }
    }

    // ---------------------------------------------------------------------------------------------- per server
    /** "" (dev tree, zip install) or "srv-<server id>\" (launcher library play folder ...\servers\<id>\game) */
    public static synchronized String namespace() {
        if (ns == null) ns = namespaceFor(System.getProperty("dfi.prefsNamespace"), System.getProperty("user.dir", "."));
        return ns;
    }

    static String namespaceFor(String forced, String userDir) {
        String id = forced;
        if (id == null) {
            id = "";
            try {
                File d = new File(userDir).getAbsoluteFile();
                File sdir = d.getParentFile();
                File servers = sdir == null ? null : sdir.getParentFile();
                if (d.getName().equalsIgnoreCase("game") && servers != null && servers.getName().equalsIgnoreCase("servers")) {
                    id = sdir.getName();
                }
            } catch (Throwable t) {
                id = "";
            }
        }
        StringBuffer b = new StringBuffer();
        String l = id.toLowerCase();
        for (int i = 0; i < l.length() && b.length() < 80; i++) {
            char c = l.charAt(i);
            b.append((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '.' || c == '_' || c == '-' ? c : '_');
        }
        return b.length() == 0 ? "" : "srv-" + b + "\\";
    }

    // ---------------------------------------------------------------------------------------------- load
    /** the main file or its newest good backup; null when nothing parses. Never writes, except a .corrupt copy. */
    public static Loaded load(String name, Parser parser) {
        synchronized (DfPrefsIO.class) {
            preUpdateDone.remove(name);
            tainted.remove(name);
            buildAtStart = null;           // a new character session may have begun (another folder)
            buildWritten = false;
        }
        String n = namespace();
        String[] cand = candidates(name, n);
        Loaded empty = null;
        boolean mainMissing = false;
        for (int i = 0; i < cand.length; i++) {
            byte[] b = store.read(cand[i]);
            if (b == null || b.length == 0) {
                if (i == 0) mainMissing = true;
                continue;
            }
            Object tree;
            try {
                tree = parser.parse(b);
            } catch (Throwable t) {
                log(4, "settings file " + cand[i] + " is unreadable (" + t + ")" + (i == 0 ? "; kept as " + cand[i] + CORRUPT : ""));
                if (i == 0 || (n.length() > 0 && cand[i].equals(name))) store.write(cand[i] + CORRUPT, b);
                continue;
            }
            Loaded l = new Loaded(tree, cand[i], b);
            if (tree instanceof java.util.List && ((java.util.List)tree).isEmpty()) {
                if (empty == null) empty = l;      // a stub (root only): keep looking for a backup with content
                continue;
            }
            if (i > 0 && !(mainMissing && n.length() > 0 && cand[i].equals(name))) {
                log(4, "settings: " + cand[0] + " missing or unreadable, restored from " + cand[i]);
            } else if (i > 0) {
                log(3, "settings: first use of " + cand[0] + " on this server, taken from the shared " + name);
            }
            synchronized (DfPrefsIO.class) {
                loadedFrom.put(name, cand[i]);
            }
            return l;
        }
        if (empty != null) {
            synchronized (DfPrefsIO.class) {
                loadedFrom.put(name, empty.from);
            }
        }
        return empty;
    }

    /** load order: per-server main, .bak, pre-update; the shared main, .bak, pre-update; the action bar's _backup */
    static String[] candidates(String name, String n) {
        String base = name.endsWith(".xml") ? name.substring(0, name.length() - 4) : name;
        if (n.length() == 0) {
            return new String[] {name, name + BAK, name + PRE_UPDATE, base + "_backup.xml"};
        }
        return new String[] {n + name, n + name + BAK, n + name + PRE_UPDATE, name, name + BAK, name + PRE_UPDATE,
            base + "_backup.xml"};
    }

    /** fbp: persistentPersist threw while reading `name` - the file is kept as <name>.preserved before the next save */
    public static synchronized void loadThrew(String name, Throwable t) {
        tainted.add(name);
        log(4, "settings: applying " + name + " failed (" + t + "); the file is kept as " + name + PRESERVED);
    }

    // ---------------------------------------------------------------------------------------------- write
    /** save `name`: per server (rotating the previous good file to .bak) and the shared copy. True if the per-server
     *  file (or, without a namespace, the file) holds exactly `data` afterwards. */
    public static boolean write(String name, byte[] data) {
        if (data == null || data.length == 0) return false;
        String n = namespace();
        boolean taint;
        synchronized (DfPrefsIO.class) {
            taint = tainted.remove(name);
        }
        if (taint) {
            byte[] cur = store.read(n + name);
            if (cur != null && cur.length > 0) store.write(n + name + PRESERVED, cur);
        }
        preUpdateCopy(n, name);
        boolean ok = writeOne(n + name, data);
        if (n.length() > 0) {
            if (!writeOne(name, data)) log(4, "settings: the shared copy " + name + " was not written");
        }
        if (ok) markBuild();
        return ok;
    }

    static boolean writeOne(String file, byte[] data) {
        byte[] cur = store.read(file);
        if (cur != null && Arrays.equals(cur, data)) return true;
        if (cur != null && cur.length > 0 && complete(cur)) {
            if (!store.write(file + BAK, cur)) log(4, "settings: backup " + file + BAK + " not written");
        }
        for (int attempt = 0; attempt < 2; attempt++) {
            if (store.write(file, data)) {
                byte[] back = store.read(file);
                if (back != null && Arrays.equals(back, data)) return true;
            }
            log(4, "settings: " + file + " did not read back as written" + (attempt == 0 ? ", writing again" : ""));
        }
        return false;
    }

    /** the first save of `name` by a build other than the one that saved last: keep the old file(s) */
    private static void preUpdateCopy(String n, String name) {
        synchronized (DfPrefsIO.class) {
            if (preUpdateDone.contains(name)) return;
            preUpdateDone.add(name);
            if (buildAtStart == null) {
                byte[] b = store.read(n + BUILD_FILE);
                buildAtStart = b == null ? "" : new String(b).trim();
            }
            if (buildAtStart.equals(build())) return;
        }
        String[] files = n.length() == 0 ? new String[] {name} : new String[] {n + name, name};
        for (int i = 0; i < files.length; i++) {
            byte[] cur = store.read(files[i]);
            if (cur != null && cur.length > 0 && complete(cur)) {
                store.write(files[i] + PRE_UPDATE, cur);
                log(3, "settings: first save by this client build; the previous " + files[i] + " is kept as " + files[i] + PRE_UPDATE);
            }
        }
    }

    private static void markBuild() {
        synchronized (DfPrefsIO.class) {
            if (buildWritten) return;
            buildWritten = true;
        }
        store.write(namespace() + BUILD_FILE, build().getBytes());
    }

    /** this client build: the install's class files' time (changes with every update of the New UI) */
    static synchronized String build() {
        if (buildId == null) {
            String id = "unknown";
            try {
                java.net.URL u = DfPrefsIO.class.getResource("DfPrefsIO.class");
                if (u != null) id = "c" + u.openConnection().getLastModified();
            } catch (Throwable t) {
                // keep "unknown"
            }
            buildId = id;
        }
        return buildId;
    }

    /** a file worth keeping as a backup: XML must be complete (a torn file's root element is not closed); other formats
     *  cannot be checked here and count as complete when not empty (use a self-checking format, as dfcrosshair.xml does) */
    static boolean complete(byte[] data) {
        if (data == null || data.length == 0) return false;
        int i = 0;
        if (data.length >= 3 && (data[0] & 0xff) == 0xef && (data[1] & 0xff) == 0xbb && (data[2] & 0xff) == 0xbf) i = 3;
        while (i < data.length && data[i] >= 0 && data[i] <= 32) i++;         // BOM / whitespace before the first tag
        return i >= data.length || data[i] != '<' || wellFormed(data);
    }

    /** complete XML (a torn file fails: its root element is not closed) */
    public static boolean wellFormed(byte[] data) {
        if (data == null || data.length == 0) return false;
        try {
            SAXParserFactory f = SAXParserFactory.newInstance();
            f.setNamespaceAware(false);
            f.setValidating(false);
            f.newSAXParser().parse(new ByteArrayInputStream(data), new DefaultHandler());
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /** where the last load of `name` came from (diagnostics, tests) */
    public static synchronized String loadedFrom(String name) {
        return (String)loadedFrom.get(name);
    }

    // ---------------------------------------------------------------------------------------------- plain files
    /** write a plain file atomically: <f>.tmp, flushed to disk, then the old file -> <f>.bak and <f>.tmp -> <f> */
    public static boolean writeFile(File f, byte[] data) {
        File tmp = new File(f.getPath() + ".tmp");
        File bak = new File(f.getPath() + BAK);
        try {
            File dir = f.getAbsoluteFile().getParentFile();
            if (dir != null) dir.mkdirs();
            FileOutputStream o = new FileOutputStream(tmp);
            try {
                o.write(data);
                o.flush();
                o.getFD().sync();
            } finally {
                o.close();
            }
            if (f.exists()) {
                if (bak.exists() && !bak.delete()) return false;
                if (!f.renameTo(bak)) return false;
            }
            if (!tmp.renameTo(f)) {
                bak.renameTo(f);                // put the old one back
                return false;
            }
            return true;
        } catch (Throwable t) {
            log(4, "settings: writing " + f + " failed: " + t);
            tmp.delete();
            return false;
        }
    }

    /** read a plain file written by writeFile; the .bak when the file is missing (a crash between the two renames) */
    public static byte[] readFile(File f) {
        byte[] b = readAll(f);
        if (b == null) b = readAll(new File(f.getPath() + BAK));
        return b;
    }

    static byte[] readAll(File f) {
        if (!f.isFile()) return null;
        try {
            InputStream in = new FileInputStream(f);
            try {
                java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) o.write(buf, 0, n);
                return o.toByteArray();
            } finally {
                in.close();
            }
        } catch (Throwable t) {
            return null;
        }
    }
}
