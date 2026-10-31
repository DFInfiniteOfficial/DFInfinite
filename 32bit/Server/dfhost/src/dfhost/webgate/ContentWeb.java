package dfhost.webgate;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.security.MessageDigest;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.sun.net.httpserver.HttpExchange;

import dfhost.frontend.AccountStore;

/**
 * [delivery 2026-10-22] SERVER CONTENT PUBLISHING + the signed official files, on the web gate (Windows and Linux alike).
 *
 * A server dev puts data files into the content folder ({@code content=}, stack.ps1 / stack.sh: Source/server_host/server_content),
 * laid out like the game install ({@code data/dev/dfdata/xml-files/...}, {@code data/dev/dfdata/texture/...}). No manual step:
 * on start, and whenever the file {@code RELOAD} in that folder is created or touched (the admin panel or a script can do it),
 * the gate re-hashes only the files whose size or modification time changed (cache: {@code contentCache=}, default
 * data/content_cache.tsv) and publishes
 * <pre>
 *   GET /content/manifest.json      {"ok":true,"format":"dfi-content-1","version":"c-..","base":{"version","sha256"}|null,
 *                                    "file_count":N,"total_size":N,"generated":"..","files":{"data/dev/dfdata/..":{"size","sha256"}}}
 *   GET|HEAD /content/files/PATH    only the paths listed in that manifest (one Range, like /patch/files)
 * </pre>
 * The launcher syncs every player to (signed official base of this server) + (this content) before it starts the game.
 * PLAYER SAFETY: only DATA is published - the same allowlist the launcher enforces (Source/patcher/dfi_content.py): files
 * below data/dev/dfdata/{xml-files (not config/, shaders/), mesh, texture, collision, audio, level, bitmap, veg, xml,
 * pathgraphs} with a data extension; XML without DOCTYPE/ENTITY and without Java class names other than the game's own.
 * Anything else (code, executables, path tricks, links leaving the folder) is REFUSED, logged ("content: REFUSED ...") and
 * not published. "base" = the version + SHA-256 of this server's own patch root manifest (patchRoot=), whose signature the
 * launcher checks against the owner's key.
 *
 * Also served here (official, signed by the owner - the gate only passes the files through):
 * <pre>
 *   GET /patch/manifest.sig.json, /patch/history/manifest_V.json, /patch/history/manifest_V.sig.json
 *   GET /patch/launcher/manifest.json, /patch/launcher/manifest.sig.json, /patch/launcher/files/PATH (listed paths only)
 * </pre>
 */
public final class ContentWeb {

    static final String FORMAT = "dfi-content-1";
    static final long MAX_FILE = 256L * 1024 * 1024, MAX_TOTAL = 8L * 1024 * 1024 * 1024, MAX_XML = 32L * 1024 * 1024;
    static final int MAX_FILES = 50000;
    static final String DATA_ROOT = "data/dev/dfdata/";
    static final Set<String> DATA_DIRS = new HashSet<String>(Arrays.asList("xml-files", "mesh", "texture", "collision", "audio",
            "level", "bitmap", "veg", "xml", "pathgraphs"));
    static final String[] DENIED = {"data/dev/dfdata/xml-files/config/", "data/dev/dfdata/xml-files/shaders/"};
    static final Set<String> EXTENSIONS = new HashSet<String>(Arrays.asList("xml", "txt", "csv", "json", "dds", "tga", "bmp", "png",
            "jpg", "jpeg", "wav", "ogg", "mp3", "sfm", "sfc", "sfv", "sfvm", "sftm", "sfam", "sfas", "sfk", "lvl", "ter", "teq", "x"));
    static final Set<String> DEVICES = new HashSet<String>(Arrays.asList("con", "prn", "aux", "nul", "com1", "com2", "com3", "com4",
            "com5", "com6", "com7", "com8", "com9", "lpt1", "lpt2", "lpt3", "lpt4", "lpt5", "lpt6", "lpt7", "lpt8", "lpt9"));

    private final File contentDir;
    private final File cacheFile;
    private final File patchRoot;
    private final AccountStore.Log log;
    private final int scanSeconds;

    private volatile byte[] manifestBytes;
    /** [server identity] this server's signature of manifestBytes (content/manifest.sig.json), null without a key */
    private volatile byte[] manifestSig;
    private volatile ServerKey key;
    private long baseStamp = Long.MIN_VALUE;
    private volatile Set<String> listed = new HashSet<String>();
    private volatile String version = "";
    private long triggerStamp = Long.MIN_VALUE;
    private long launcherStamp = Long.MIN_VALUE;
    private Set<String> launcherFiles = new HashSet<String>();
    private int scans, lastHashed, lastRefused;

    public ContentWeb(File contentDir, File cacheFile, File patchRoot, int scanSeconds, AccountStore.Log log) {
        this.contentDir = contentDir;
        this.cacheFile = cacheFile;
        this.patchRoot = patchRoot;
        this.scanSeconds = scanSeconds;
        this.log = log;
    }

    /** [server identity] sign the content manifest with this server's own key (set before start()). */
    public ContentWeb setKey(ServerKey k) {
        this.key = k;
        return this;
    }

    long baseStamp() {
        File mf = patchRoot == null ? null : new File(patchRoot, "manifest.json");
        return mf != null && mf.isFile() ? mf.lastModified() * 31 + mf.length() : Long.MIN_VALUE;
    }

    /** Scans once now and starts the watcher thread (RELOAD trigger, optional periodic scan). */
    public ContentWeb start() {
        rescan("start");
        File trig = trigger();
        triggerStamp = trig.isFile() ? trig.lastModified() : Long.MIN_VALUE;
        Thread t = new Thread("content-watch") {
            public void run() {
                long last = System.currentTimeMillis();
                while (true) {
                    try {
                        Thread.sleep(2000);
                    } catch (InterruptedException e) {
                        return;
                    }
                    File tf = trigger();
                    long m = tf.isFile() ? tf.lastModified() : Long.MIN_VALUE;
                    boolean periodic = scanSeconds > 0 && System.currentTimeMillis() - last >= scanSeconds * 1000L;
                    if (m != triggerStamp && m != Long.MIN_VALUE) {
                        triggerStamp = m;
                        last = System.currentTimeMillis();
                        rescan("RELOAD");
                    } else if (periodic) {
                        last = System.currentTimeMillis();
                        rescan("periodic");
                    } else if (baseStamp() != baseStamp) {
                        // [server identity] the signed content manifest names the exact base: re-sign when the base changes
                        last = System.currentTimeMillis();
                        rescan("base changed");
                    }
                }
            }
        };
        t.setDaemon(true);
        t.start();
        return this;
    }

    File trigger() {
        return new File(contentDir, "RELOAD");
    }

    public String report() {
        return "content " + version + " (" + listed.size() + " files, scans " + scans + ")";
    }

    // ------------------------------------------------------------------ rules (same as Source/patcher/dfi_content.py)

    /** "" when a server may publish this relative path (forward slashes), else the reason. */
    static String overlayProblem(String rel) {
        if (rel == null || rel.length() == 0) {
            return "empty path";
        }
        if (rel.length() > 240) {
            return "path longer than 240 characters";
        }
        if (rel.startsWith("/") || (rel.length() > 1 && rel.charAt(1) == ':')) {
            return "absolute path";
        }
        for (int i = 0; i < rel.length(); i++) {
            char c = rel.charAt(i);
            if (c < 0x20 || c == 0x7f || c == '\\' || c == ':' || c == '*' || c == '?' || c == '"' || c == '<' || c == '>' || c == '|') {
                return "forbidden character";
            }
        }
        for (String part : rel.split("/", -1)) {
            if (part.length() == 0 || part.equals(".") || part.equals("..")) {
                return "'..', '.' or an empty path part";
            }
            if (part.length() > 255 || part.endsWith(".") || part.endsWith(" ") || part.startsWith(" ")) {
                return "bad name '" + part + "'";
            }
            if (DEVICES.contains(part.split("\\.")[0].toLowerCase(Locale.ROOT))) {
                return "a Windows device name";
            }
        }
        String low = rel.toLowerCase(Locale.ROOT);
        if (!low.startsWith(DATA_ROOT)) {
            return "outside the data folders (only data/dev/dfdata/<xml-files|mesh|texture|...>/ is published; code never is)";
        }
        String rest = low.substring(DATA_ROOT.length());
        int slash = rest.indexOf('/');
        if (slash < 0 || !DATA_DIRS.contains(rest.substring(0, slash))) {
            return "not in an allowed data folder " + DATA_DIRS;
        }
        for (String d : DENIED) {
            if (low.startsWith(d)) {
                return "client configuration and shader folders are not published";
            }
        }
        String name = low.substring(low.lastIndexOf('/') + 1);
        int dot = name.lastIndexOf('.');
        String ext = dot < 0 ? "" : name.substring(dot + 1);
        if (!EXTENSIONS.contains(ext)) {
            return ext.length() == 0 ? "a file without an extension" : "file type '." + ext + "' is not an accepted data type";
        }
        return "";
    }

    static final Pattern TAG = Pattern.compile("<([A-Za-z_][A-Za-z0-9_.$:-]*)");
    static final Pattern CLASS_ATTR = Pattern.compile("\\sclass\\s*=\\s*[\"']([^\"']*)[\"']");
    static final Pattern XSTREAM_ATTR = Pattern.compile("\\s(resolves-to|defined-in|serialization)\\s*=");
    static final Set<String> BAD_TAGS = new HashSet<String>(Arrays.asList("dynamic-proxy", "java-class", "java-method", "java-field",
            "jdk-proxy"));

    /** "" when this XML is plain game data (a text scan; the launcher additionally parses it). */
    static String xmlProblem(byte[] data) {
        String s = new String(data, java.nio.charset.Charset.forName("ISO-8859-1"));
        String low = s.toLowerCase(Locale.ROOT);
        if (low.contains("<!doctype") || low.contains("<!entity")) {
            return "XML with a DOCTYPE / ENTITY declaration";
        }
        Matcher m = TAG.matcher(s);
        while (m.find()) {
            String tag = m.group(1);
            int colon = tag.indexOf(':');
            if (colon >= 0) {
                tag = tag.substring(colon + 1);
            }
            if (BAD_TAGS.contains(tag)) {
                return "XML element <" + tag + "> (would create a Java object)";
            }
            if (tag.indexOf('.') >= 0 && !tag.startsWith("spenefett.")) {
                return "XML element <" + tag + "> names a non-game Java class";
            }
        }
        m = CLASS_ATTR.matcher(s);
        while (m.find()) {
            if (m.group(1).indexOf('.') >= 0 && !m.group(1).startsWith("spenefett.")) {
                return "XML attribute class=\"" + m.group(1) + "\" names a non-game Java class";
            }
        }
        if (XSTREAM_ATTR.matcher(s).find()) {
            return "XML attribute resolves-to / defined-in / serialization (XStream class control)";
        }
        return "";
    }

    // ------------------------------------------------------------------ scanning

    static final class Entry {
        long size, mtime;
        String sha, verdict;
    }

    synchronized void rescan(String why) {
        long t0 = System.currentTimeMillis();
        Map<String, Entry> cache = loadCache();
        Map<String, Entry> now = new TreeMap<String, Entry>();
        List<String> refused = new ArrayList<String>();
        int hashed = 0;
        String canon;
        try {
            canon = contentDir.getCanonicalPath();
        } catch (IOException e) {
            canon = contentDir.getAbsolutePath();
        }
        List<File> files = new ArrayList<File>();
        if (contentDir.isDirectory()) {
            walk(contentDir, files);
        }
        Map<String, String> lowSeen = new HashMap<String, String>();
        long total = 0;
        for (File f : files) {
            String rel = relative(contentDir, f);
            if (rel == null || rel.equals("RELOAD") || rel.startsWith(".") || rel.contains("/.") || rel.equalsIgnoreCase("README.txt")
                    || rel.equals(BASE_FILES)) {
                continue;                       // the trigger, hidden files (.git, .DS_Store) and the folder's own readme
            }
            String why2 = overlayProblem(rel);
            if (why2.length() == 0) {
                try {
                    String c = f.getCanonicalPath();
                    if (!c.startsWith(canon + File.separator)) {
                        why2 = "a link that leaves the content folder";
                    }
                } catch (IOException e) {
                    why2 = "unreadable (" + e + ")";
                }
            }
            if (why2.length() == 0 && f.length() > MAX_FILE) {
                why2 = "larger than 256 MB";
            }
            String low = rel.toLowerCase(Locale.ROOT);
            if (why2.length() == 0 && lowSeen.containsKey(low)) {
                why2 = "differs only by case from " + lowSeen.get(low);
            }
            if (why2.length() == 0 && now.size() >= MAX_FILES) {
                why2 = "more than " + MAX_FILES + " files";
            }
            Entry e = null;
            if (why2.length() == 0) {
                Entry c = cache.get(rel);
                if (c != null && c.size == f.length() && c.mtime == f.lastModified()) {
                    e = c;
                } else {
                    try {
                        e = hash(f, low.endsWith(".xml"));
                        hashed++;
                    } catch (IOException ex) {
                        why2 = "unreadable (" + ex + ")";
                    }
                }
                if (e != null && e.verdict.length() > 0) {
                    why2 = e.verdict;
                    now.put(rel, e);            // keep the verdict cached (not re-read until it changes), not published
                }
            }
            if (why2.length() > 0) {
                refused.add(rel + ": " + why2);
                continue;
            }
            if (total + e.size > MAX_TOTAL) {
                refused.add(rel + ": the content would be larger than 8 GB");
                continue;
            }
            total += e.size;
            lowSeen.put(low, rel);
            now.put(rel, e);
        }
        Map<String, Object> filesJson = new LinkedHashMap<String, Object>();
        StringBuilder vsrc = new StringBuilder();
        Set<String> pub = new HashSet<String>();
        for (Map.Entry<String, Entry> me : now.entrySet()) {
            Entry e = me.getValue();
            if (e.verdict.length() > 0) {
                continue;
            }
            filesJson.put(me.getKey(), Json.obj("size", Long.valueOf(e.size), "sha256", e.sha));
            vsrc.append(me.getKey()).append('\t').append(e.sha).append('\n');
            pub.add(me.getKey());
        }
        String v;
        try {
            v = "c-" + ClanWebHost.sha256Hex(vsrc.toString().getBytes("UTF-8")).substring(0, 16).toLowerCase(Locale.ROOT);
        } catch (Exception ex) {
            v = "c-?";
        }
        Map<String, Object> base = baseRef();
        SimpleDateFormat iso = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.ROOT);
        iso.setTimeZone(TimeZone.getTimeZone("UTC"));
        Map<String, Object> m = Json.obj("ok", Boolean.TRUE, "format", FORMAT, "version", v, "base", base,
                "file_count", Long.valueOf(pub.size()), "total_size", Long.valueOf(total), "generated", iso.format(new Date()),
                "files", filesJson);
        Map<String, Object> bf = baseFiles();
        if (bf != null) {
            m.put("base_files", bf);        // [delivery v2] which official base files this server's players need (launcher 1.1.7)
        }
        baseStamp = baseStamp();
        byte[] mb;
        try {
            mb = Json.write(m).getBytes("UTF-8");
        } catch (IOException ex) {
            mb = new byte[0];
        }
        byte[] sb = null;
        ServerKey k = key;
        if (k != null) {
            try {
                sb = Json.write(k.sign(mb, "content-manifest", v)).getBytes("UTF-8");
            } catch (Exception ex) {
                log.log("content: manifest NOT signed: " + ex);
            }
        }
        manifestSig = null;           // (a reader between these lines gets no signature and retries, never a wrong pair)
        manifestBytes = mb;
        manifestSig = sb;
        listed = pub;
        version = v;
        saveCache(now);
        scans++;
        lastHashed = hashed;
        lastRefused = refused.size();
        log.log("content: " + why + " scan of " + contentDir + ": " + pub.size() + " file(s) published (" + hashed + " re-hashed, "
                + refused.size() + " refused), version " + v + ", base " + (base == null ? "none" : base.get("version"))
                + ", " + (System.currentTimeMillis() - t0) + " ms");
        for (int i = 0; i < refused.size() && i < 50; i++) {
            log.log("content: REFUSED " + refused.get(i));
        }
        if (refused.size() > 50) {
            log.log("content: ... and " + (refused.size() - 50) + " more refused");
        }
    }

    int lastHashed() {
        return lastHashed;
    }

    int lastRefused() {
        return lastRefused;
    }

    private static void walk(File dir, List<File> out) {
        File[] fs = dir.listFiles();
        if (fs == null) {
            return;
        }
        Arrays.sort(fs);
        for (File f : fs) {
            if (f.isDirectory()) {
                walk(f, out);
            } else if (f.isFile()) {
                out.add(f);
            }
        }
    }

    static String relative(File root, File f) {
        String r = root.getAbsolutePath(), p = f.getAbsolutePath();
        if (!p.startsWith(r + File.separator)) {
            return null;
        }
        return p.substring(r.length() + 1).replace(File.separatorChar, '/');
    }

    static Entry hash(File f, boolean xml) throws IOException {
        Entry e = new Entry();
        e.size = f.length();
        e.mtime = f.lastModified();
        MessageDigest md;
        try {
            md = MessageDigest.getInstance("SHA-256");
        } catch (Exception ex) {
            throw new IOException(ex.toString());
        }
        java.io.ByteArrayOutputStream keep = xml && e.size <= MAX_XML ? new java.io.ByteArrayOutputStream((int) e.size) : null;
        InputStream in = new FileInputStream(f);
        try {
            byte[] buf = new byte[1 << 16];
            int n;
            while ((n = in.read(buf)) > 0) {
                md.update(buf, 0, n);
                if (keep != null) {
                    keep.write(buf, 0, n);
                }
            }
        } finally {
            in.close();
        }
        StringBuilder sb = new StringBuilder();
        for (byte b : md.digest()) {
            sb.append(String.format("%02x", b & 0xff));
        }
        e.sha = sb.toString();
        e.verdict = xml ? (keep == null ? "XML larger than 32 MB" : xmlProblem(keep.toByteArray())) : "";
        return e;
    }

    /** {"version", "sha256"} of the patch root's manifest.json (the official base this server runs), or null. */
    Map<String, Object> baseRef() {
        if (patchRoot == null) {
            return null;
        }
        File mf = new File(patchRoot, "manifest.json");
        if (!mf.isFile()) {
            return null;
        }
        try {
            byte[] b = AccountWeb.readAll(mf);
            String sha = ClanWebHost.sha256Hex(b).toLowerCase(Locale.ROOT);
            String text = new String(b, "UTF-8");
            Matcher m = Pattern.compile("\"version\"\\s*:\\s*\"([^\"]{1,100})\"").matcher(text);
            String v = null;
            while (m.find()) {
                v = m.group(1);       // sorted keys: the top-level "version" is the last one
            }
            return Json.obj("version", v, "sha256", sha);
        } catch (Exception e) {
            return null;
        }
    }

    private Map<String, Entry> loadCache() {
        Map<String, Entry> c = new HashMap<String, Entry>();
        if (cacheFile == null || !cacheFile.isFile()) {
            return c;
        }
        try {
            BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(cacheFile), "UTF-8"));
            try {
                String line;
                while ((line = r.readLine()) != null) {
                    String[] p = line.split("\t", -1);
                    if (p.length == 5 && p[3].matches("[0-9a-f]{64}")) {
                        Entry e = new Entry();
                        e.size = Long.parseLong(p[1]);
                        e.mtime = Long.parseLong(p[2]);
                        e.sha = p[3];
                        e.verdict = p[4];
                        c.put(p[0], e);
                    }
                }
            } finally {
                r.close();
            }
        } catch (Exception e) {
            log.log("content: cache " + cacheFile + " unreadable (" + e + ") - hashing everything");
        }
        return c;
    }

    private void saveCache(Map<String, Entry> now) {
        if (cacheFile == null) {
            return;
        }
        try {
            File dir = cacheFile.getAbsoluteFile().getParentFile();
            if (dir != null) {
                dir.mkdirs();
            }
            File tmp = new File(cacheFile.getPath() + ".tmp");
            PrintWriter w = new PrintWriter(new OutputStreamWriter(new FileOutputStream(tmp), "UTF-8"));
            try {
                for (Map.Entry<String, Entry> me : now.entrySet()) {
                    Entry e = me.getValue();
                    w.print(me.getKey() + "\t" + e.size + "\t" + e.mtime + "\t" + e.sha + "\t" + e.verdict.replace('\t', ' ') + "\n");
                }
            } finally {
                w.close();
            }
            cacheFile.delete();
            if (!tmp.renameTo(cacheFile)) {
                log.log("content: cannot write " + cacheFile);
            }
        } catch (IOException e) {
            log.log("content: cannot write " + cacheFile + ": " + e);
        }
    }

    // ------------------------------------------------------------------ HTTP

    static boolean handles(String path) {
        return path.startsWith("/content/") || path.equals("/patch/manifest.sig.json") || path.startsWith("/patch/history/")
                || path.startsWith("/patch/launcher/");
    }

    /**
     * [delivery v2, Source/notes/delivery_v2.md "Per-server file lists"] server_content/BASE_FILES.json: the files of the official
     * base this server's players need, {"format":1,"mode":"exclude"|"include","paths":["data/dev/dfdata/mesh/terrain_a01.ter",
     * "data/dev/dfdata/collision/partial/", ...]} (an entry ending in "/" is a folder). Launchers apply it ONLY below
     * data/dev/dfdata/ (code, jre, the New UI, client configs always come) and still verify every file against the signed base;
     * a file this list leaves out is simply not downloaded into this server's play folder. Written by
     * Source/patcher/base_files.py. Re-read at every scan (RELOAD). Bad file = no list (= the whole base, as before).
     */
    static final String BASE_FILES = "BASE_FILES.json";
    static final int MAX_BASE_FILE_ENTRIES = 200000;

    Map<String, Object> baseFiles() {
        File f = new File(contentDir, BASE_FILES);
        if (!f.isFile()) {
            return null;
        }
        try {
            if (f.length() > 32L * 1024 * 1024) {
                throw new IllegalArgumentException("larger than 32 MB");
            }
            Object j = Json.parse(new String(AccountWeb.readAll(f), "UTF-8"));
            if (!(j instanceof Map)) {
                throw new IllegalArgumentException("not a JSON object");
            }
            Map<?, ?> in = (Map<?, ?>) j;
            Object mode = in.get("mode");
            Object paths = in.get("paths");
            if (!"exclude".equals(mode) && !"include".equals(mode)) {
                throw new IllegalArgumentException("mode must be exclude or include");
            }
            if (!(paths instanceof List) || ((List<?>) paths).size() > MAX_BASE_FILE_ENTRIES) {
                throw new IllegalArgumentException("paths must be a list of at most " + MAX_BASE_FILE_ENTRIES);
            }
            List<Object> out = new ArrayList<Object>();
            for (Object o : (List<?>) paths) {
                String r = String.valueOf(o);
                if (!r.startsWith(DATA_ROOT) || r.contains("..") || r.contains("\\") || r.contains(":") || r.length() > 400) {
                    throw new IllegalArgumentException("bad path " + r);
                }
                out.add(r);
            }
            Map<String, Object> r = Json.obj("format", Long.valueOf(1), "mode", mode, "paths", out);
            if (in.get("note") != null) {
                r.put("note", AccountWeb.clip(String.valueOf(in.get("note")), 500));
            }
            if (in.get("base") != null) {
                r.put("base", AccountWeb.clip(String.valueOf(in.get("base")), 100));
            }
            return r;
        } catch (Exception e) {
            log.log("content: " + BASE_FILES + " ignored (players get the whole base): " + e.getMessage());
            return null;
        }
    }

    static final Pattern HISTORY = Pattern.compile("manifest_[A-Za-z0-9._-]{1,80}?(\\.sig)?\\.json");

    void serve(HttpExchange x) throws IOException {
        String path = x.getRequestURI().getPath();
        String ip = x.getRemoteAddress().getAddress().getHostAddress();
        String method = x.getRequestMethod();
        if (!method.equals("GET") && !method.equals("HEAD")) {
            reply(x, 405, "use GET or HEAD");
            return;
        }
        boolean head = method.equals("HEAD");
        File f = null;
        boolean json = false;
        boolean big = false;              // [delivery v2] content / launcher files take a download slot (per-IP limit, stall watch)
        if (path.equals("/content/manifest.json") || path.equals("/content/manifest.sig.json")) {
            byte[] b = path.endsWith(".sig.json") ? manifestSig : manifestBytes;
            if (b == null) {
                reply(x, 404, "not signed");
                return;
            }
            x.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
            x.getResponseHeaders().set("Cache-Control", "no-cache");
            x.sendResponseHeaders(200, head ? -1 : b.length);
            if (!head) {
                x.getResponseBody().write(b);
            }
            x.close();
            return;
        } else if (path.startsWith("/content/files/")) {
            String rel = path.substring("/content/files/".length());
            f = listed.contains(rel) ? AccountWeb.safeResolve(contentDir, rel) : null;
            big = true;
        } else if (patchRoot != null && path.equals("/patch/manifest.sig.json")) {
            f = new File(patchRoot, "manifest.sig.json");
            json = true;
        } else if (patchRoot != null && path.startsWith("/patch/history/")) {
            String n = path.substring("/patch/history/".length());
            f = HISTORY.matcher(n).matches() ? new File(new File(patchRoot, "history"), n) : null;
            json = true;
        } else if (patchRoot != null && (path.equals("/patch/launcher/manifest.json") || path.equals("/patch/launcher/manifest.sig.json"))) {
            f = new File(new File(patchRoot, "launcher"), path.substring("/patch/launcher/".length()));
            json = true;
        } else if (patchRoot != null && path.startsWith("/patch/launcher/files/")) {
            String rel = path.substring("/patch/launcher/files/".length());
            f = launcherListed(rel) ? AccountWeb.safeResolve(new File(new File(patchRoot, "launcher"), "files"), rel) : null;
            big = true;
        }
        if (f == null || !f.isFile()) {
            reply(x, 404, "not found");
            return;
        }
        DownloadGate g = AccountWeb.gate;
        if (!big || head || g == null) {
            AccountWeb.sendFile(x, f, json, head);
            return;
        }
        DownloadGate.Ticket t = g.acquire(ip, x);
        if (t == null) {
            DownloadGate.busy(x);
            return;
        }
        try {
            AccountWeb.sendFile(x, f, json, false, t);
        } finally {
            t.release();
        }
    }

    /** The launcher manifest's file list (re-read when the manifest changes). */
    synchronized boolean launcherListed(String rel) {
        File mf = new File(new File(patchRoot, "launcher"), "manifest.json");
        long st = mf.isFile() ? mf.lastModified() ^ mf.length() : Long.MIN_VALUE;
        if (st != launcherStamp) {
            launcherStamp = st;
            Set<String> s = new HashSet<String>();
            try {
                Object j = Json.parse(new String(AccountWeb.readAll(mf), "UTF-8"));
                Object files = j instanceof Map ? ((Map<?, ?>) j).get("files") : null;
                if (files instanceof Map) {
                    for (Object k : ((Map<?, ?>) files).keySet()) {
                        s.add(String.valueOf(k));
                    }
                }
            } catch (Exception e) {
                // no / unreadable launcher manifest: nothing listed
            }
            launcherFiles = s;
        }
        return launcherFiles.contains(rel);
    }

    private static void reply(HttpExchange x, int code, String text) throws IOException {
        byte[] b = text.getBytes("UTF-8");
        x.getResponseHeaders().set("Content-Type", "text/plain; charset=utf-8");
        x.sendResponseHeaders(code, b.length);
        x.getResponseBody().write(b);
        x.close();
    }
}
