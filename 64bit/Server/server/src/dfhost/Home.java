package dfhost;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.List;

/**
 * [audit3 W2-D 2026-10-28] The install root that every hard-coded default path of the dfhost sources hangs off.
 * <pre>
 *   -Ddfhost.home=&lt;folder&gt;   the game install root (data, Build, jre); an old-layout root such as the VPS /opt/dfi-arena
 *                               (with Source/server_host inside) is used exactly as given
 * </pre>
 * Without the property the root is found from where the classes are loaded: the workspace root is the first parent
 * folder holding dfi_layout.tsv, and the game root is its 64bit/Client (this is the 64-bit server's own copy of the source).
 * The old-layout relative paths the sources use are mapped to the 64-bit folders (Source/server_host -> 64bit/Server/server,
 * Source/catalog -> 64bit/Server/catalog), so path("Source/server_host/news.json") is &lt;workspace&gt;/64bit/Server/server/news.json. Outside a workspace (no
 * dfi_layout.tsv above the classes or the working folder) the root is the working folder.
 * Only DEFAULTS use it: an explicit property / argument (dfhost.log, dfhost.dataRoot, accounts=, ...) still wins exactly as
 * before. The 64-bit private stack (64bit/Server/server/private_stack.ps1) passes -Ddfhost.home=&lt;its live folder&gt;/UNSET_DEFAULT,
 * so a default it forgot to override lands in that quarantine folder instead of the main build.
 */
public final class Home {
    public static final String PROPERTY = "dfhost.home";
    /** the workspace root (forward slashes) when the classes run from inside one, else null */
    public static final String WORKSPACE = findWorkspace();
    /** the root with forward slashes and no trailing separator */
    public static final String ROOT = root(System.getProperty(PROPERTY));
    private static final List<String[]> LAYOUT = WORKSPACE == null ? new ArrayList<String[]>() : layout64();

    private Home() {
    }

    static String root(String v) {
        if (v == null || v.trim().length() == 0) return defaultRoot();
        String r = v.trim().replace('\\', '/');
        while (r.length() > 1 && r.endsWith("/") && !r.endsWith(":/")) r = r.substring(0, r.length() - 1);
        return r;
    }

    /** the root used when dfhost.home is not set: &lt;workspace&gt;/64bit/Client, else the working folder */
    static String defaultRoot() {
        if (WORKSPACE != null) return WORKSPACE + "/64bit/Client";
        return root(new File(System.getProperty("user.dir", ".")).getAbsolutePath());
    }

    /** ROOT + "/" + rel (rel with forward slashes), e.g. path("data/frontend_host.log") = &lt;game root&gt;/data/frontend_host.log */
    public static String path(String rel) {
        String r = rel.replace('\\', '/');
        String mapped = mapLegacy(r);
        return mapped != null ? mapped : ROOT + "/" + r;
    }

    /** the backslash form of path(rel): win("data\\dev\\dfdata") = &lt;game root&gt;\data\dev\dfdata; win(null) = the root */
    public static String win(String rel) {
        return (rel == null ? ROOT : path(rel)).replace('/', '\\');
    }

    /**
     * An old-layout relative path that left the game root in the workspace (Source/server_host/x -> 64bit/Server/server/x).
     * Null when there is no workspace, when the path still exists under ROOT (an old-layout root such as the VPS), or when
     * dfi_layout.tsv keeps the path inside the game root.
     */
    static String mapLegacy(String rel) {
        if (WORKSPACE == null || LAYOUT.isEmpty()) return null;
        if (new File(ROOT, "Source/server_host").isDirectory()) return null;   // an old-layout root (e.g. the VPS): used as given
        String key = "@32/" + rel;
        for (String[] m : LAYOUT) {
            String old = m[0].endsWith("*") ? m[0].substring(0, m[0].length() - 1) : m[0];
            boolean hit = m[0].endsWith("*") ? key.regionMatches(true, 0, old, 0, old.length())
                    : key.equalsIgnoreCase(old) || key.regionMatches(true, 0, old + "/", 0, old.length() + 1);
            if (!hit) continue;
            if (old.equals("@32")) return null;
            return WORKSPACE + "/" + m[1] + key.substring(old.length());
        }
        return null;
    }

    /** first folder holding dfi_layout.tsv above the class location, else above the working folder; null when none */
    static String findWorkspace() {
        List<File> starts = new ArrayList<File>();
        try {
            starts.add(new File(Home.class.getProtectionDomain().getCodeSource().getLocation().toURI()));
        } catch (Throwable t) {
            // no code source (custom loader): the working folder alone decides
        }
        starts.add(new File(System.getProperty("user.dir", ".")));
        for (File s : starts) {
            for (File d = s.getAbsoluteFile(); d != null; d = d.getParentFile()) {
                if (new File(d, "dfi_layout.tsv").isFile()) return d.getAbsolutePath().replace('\\', '/');
            }
        }
        return null;
    }

    /** the old-layout folders of this 64-bit server copy (never the 32-bit tree), longest old path first */
    static List<String[]> layout64() {
        List<String[]> out = new ArrayList<String[]>();
        out.add(new String[] {"@32/Source/server_host", "64bit/Server/server"});
        out.add(new String[] {"@32/Source/catalog", "64bit/Server/catalog"});
        return out;
    }

    /** dfi_layout.tsv entries of the 32-bit block (@32...), longest old path first (unused by the 64-bit server) */
    static List<String[]> readLayout(File f) {
        List<String[]> out = new ArrayList<String[]>();
        try {
            BufferedReader in = new BufferedReader(new InputStreamReader(new FileInputStream(f), "UTF-8"));
            try {
                for (String l; (l = in.readLine()) != null; ) {
                    if (l.length() == 0 || l.startsWith("#") || !l.startsWith("@32")) continue;
                    String[] a = l.split("\t");
                    if (a.length >= 2) out.add(new String[] {a[0], a[1]});
                }
            } finally {
                in.close();
            }
        } catch (Exception e) {
            return out;
        }
        for (int i = 1; i < out.size(); i++) {
            for (int j = i; j > 0 && out.get(j)[0].length() > out.get(j - 1)[0].length(); j--) {
                String[] t = out.get(j);
                out.set(j, out.get(j - 1));
                out.set(j - 1, t);
            }
        }
        return out;
    }
}
