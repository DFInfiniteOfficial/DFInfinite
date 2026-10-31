import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * One client, one set of Java files (2026-10-31): every class exists in exactly ONE class FOLDER of the launcher classpath
 * (tools/launch_client64.ps1 -ClassPathOnly -OverrideUi). A class in two folders means the first one silently shadows the
 * other (the auction hooks in Source\override_ui never ran because out\admin_tools4_ocean held older copies). Jar entries
 * (test1048.jar) are the original game and are overridden on purpose; they are not compared.
 *   java -cp out\java ClassPathDuplicateTest "<classpath>"   (exit 1 + the list when a class is in two folders)
 */
public final class ClassPathDuplicateTest {
    public static void main(String[] args) throws Exception {
        if (args.length != 1) throw new IllegalArgumentException("usage: ClassPathDuplicateTest <classpath>");
        Map<String, String> owner = new HashMap<String, String>();
        List<String> dups = new ArrayList<String>();
        int folders = 0;
        for (String e : args[0].split(File.pathSeparator)) {
            File d = new File(e.trim());
            if (e.trim().length() == 0 || !d.isDirectory()) continue;     // jars: the original game, overridden on purpose
            folders++;
            walk(d, d, owner, dups);
        }
        if (folders == 0) throw new AssertionError("no class folder on the classpath: " + args[0]);
        if (!dups.isEmpty()) {
            for (String s : dups) System.out.println("DUPLICATE " + s);
            System.out.println("FAIL " + dups.size() + " class file(s) in two classpath folders");
            System.exit(1);
        }
        System.out.println("PASS " + owner.size() + " class files in " + folders + " classpath folders, each exactly once");
    }

    static void walk(File root, File dir, Map<String, String> owner, List<String> dups) {
        File[] l = dir.listFiles();
        if (l == null) return;
        for (File f : l) {
            if (f.isDirectory()) {
                walk(root, f, owner, dups);
            } else if (f.getName().endsWith(".class")) {
                String rel = f.getPath().substring(root.getPath().length() + 1).replace('\\', '/');
                String prev = owner.put(rel, root.getPath());
                if (prev != null) dups.add(rel + " in " + prev + " and " + root.getPath());
            }
        }
    }
}
