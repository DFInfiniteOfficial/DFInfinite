// Compiles every listed .java file ALONE against the original jar (no other source on the path) and
// reports per-file error counts. This is the exact "can I override this one class" test: the jar
// provides every other class, so only the file's own text decides.
//
// Build (JDK 8):  javac -d Source/tools/perfile Source/tools/perfile/PerFileCompile.java
// Run   (JDK 8):  java -cp Source/tools/perfile PerFileCompile <list.txt> <out.tsv> <threads> <classpath> [outDir|-] [javac.log]
//   list.txt   one source path per line (relative paths resolve against the current directory)
//   out.tsv    path <TAB> errors <TAB> first error (line: message)
//   classpath  javac class path (the jar first, then the Bin library jars)
//   outDir     write the class files of the files that compile clean there ("-" or absent = discard)
//   javac.log  also write every error in javac's command-line layout (path:line: error: msg / source line /
//              caret / detail lines) so Source/tools/apply_generic_fixes.py and override_autofix.py can read it
// Options used: -source 1.6 -target 1.6 -bootclasspath <root>/jre/lib/rt.jar -encoding UTF-8 -nowarn
//               -implicit:none -proc:none, an empty -sourcepath, class files are discarded (never written).
import javax.tools.*;
import java.io.*;
import java.net.URI;
import java.nio.charset.Charset;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

public class PerFileCompile {
    static final String ROOT = workspaceRoot() + "/32bit/Client/Game";   // game install root (jre)
    /** Workspace root: -Ddfi.root=<dir>, else the first folder at or above the working folder that holds dfi_layout.tsv. */
    static String workspaceRoot() {
        String p = System.getProperty("dfi.root");
        if (p != null && p.length() > 0) return p.replace('\\', '/');
        for (java.io.File d = new java.io.File("").getAbsoluteFile(); d != null; d = d.getParentFile())
            if (new java.io.File(d, "dfi_layout.tsv").isFile()) return d.getPath().replace('\\', '/');
        throw new IllegalStateException("workspace root not found (no dfi_layout.tsv at or above " + new java.io.File("").getAbsolutePath()
            + "): run inside the workspace or pass -Ddfi.root=<dir>");
    }

    /** Swallows every class file javac produces. */
    static final class NullOut extends SimpleJavaFileObject {
        NullOut(String name, Kind kind) { super(URI.create("mem:///" + name.replace('.', '/') + kind.extension), kind); }
        @Override public OutputStream openOutputStream() { return new ByteArrayOutputStream(); }
    }

    static final class Discard extends ForwardingJavaFileManager<StandardJavaFileManager> {
        Discard(StandardJavaFileManager m) { super(m); }
        @Override public JavaFileObject getJavaFileForOutput(Location l, String className, JavaFileObject.Kind k, FileObject sibling) {
            return new NullOut(className, k);
        }
    }

    public static void main(String[] a) throws Exception {
        final List<String> files = new ArrayList<String>();
        BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(a[0]), "UTF-8"));
        for (String s; (s = r.readLine()) != null; ) { s = s.trim(); if (s.length() > 0) files.add(s); }
        r.close();
        final String out = a[1];
        int threads = Integer.parseInt(a[2]);
        final String cp = a[3];
        final File outDir = a.length > 4 && !a[4].equals("-") ? new File(a[4]) : null;
        if (outDir != null) outDir.mkdirs();
        final String[] logs = a.length > 5 ? new String[files.size()] : null;
        final File emptySp = new File(System.getProperty("java.io.tmpdir"), "perfile_empty_sourcepath");
        emptySp.mkdirs();
        final JavaCompiler jc = ToolProvider.getSystemJavaCompiler();
        if (jc == null) throw new IllegalStateException("run this with a JDK (javax.tools compiler missing)");
        final String[] result = new String[files.size()];
        final AtomicInteger next = new AtomicInteger(), done = new AtomicInteger(), clean = new AtomicInteger();
        final long t0 = System.currentTimeMillis();
        ExecutorService ex = Executors.newFixedThreadPool(threads);
        for (int t = 0; t < threads; t++) {
            ex.submit(new Callable<Void>() {
                public Void call() throws Exception {
                    StandardJavaFileManager std = jc.getStandardFileManager(null, Locale.ROOT, Charset.forName("UTF-8"));
                    JavaFileManager discard = new Discard(std);
                    File scratch = null;
                    if (outDir != null) {   // compile into a private dir, copy to outDir only when the file is clean
                        scratch = new File(System.getProperty("java.io.tmpdir"), "perfile_" + Thread.currentThread().getId() + "_" + System.nanoTime());
                    }
                    List<String> opts = Arrays.asList("-source", "1.6", "-target", "1.6", "-nowarn", "-encoding", "UTF-8",
                            "-implicit:none", "-proc:none", "-Xlint:none", "-XDsuppressNotes",
                            "-bootclasspath", ROOT + "/jre/lib/rt.jar", "-cp", cp, "-sourcepath", emptySp.getPath());
                    int i;
                    while ((i = next.getAndIncrement()) < files.size()) {
                        String f = files.get(i);
                        DiagnosticCollector<JavaFileObject> dc = new DiagnosticCollector<JavaFileObject>();
                        int errs = 0; String first = "";
                        StringBuilder lg = new StringBuilder();
                        try {
                            Iterable<? extends JavaFileObject> units = std.getJavaFileObjects(new File(f));
                            JavaFileManager fm = discard;
                            List<String> o = opts;
                            if (scratch != null) {
                                deleteTree(scratch); scratch.mkdirs();
                                fm = std; o = new ArrayList<String>(opts); o.add("-d"); o.add(scratch.getPath());
                            }
                            jc.getTask(new StringWriter(), fm, dc, o, null, units).call();
                            for (Diagnostic<? extends JavaFileObject> d : dc.getDiagnostics()) {
                                if (d.getKind() != Diagnostic.Kind.ERROR) continue;
                                String[] msg = d.getMessage(Locale.ROOT).split("\n");
                                if (errs++ == 0) first = d.getLineNumber() + ": " + msg[0];
                                if (logs != null) {
                                    // javac's command line prints java.lang.Object as Object; the fixers expect that layout
                                    String m0 = msg[0].replace("java.lang.Object", "Object");
                                    lg.append(f).append(':').append(d.getLineNumber()).append(": error: ").append(m0).append('\n');
                                    lg.append(sourceLine(f, d.getLineNumber())).append('\n');
                                    lg.append("    ^").append('\n');
                                    for (int k = 1; k < msg.length; k++) lg.append(msg[k]).append('\n');
                                }
                            }
                            if (scratch != null && errs == 0) synchronized (PerFileCompile.class) { copyTree(scratch, outDir); }
                        } catch (Throwable e) { errs = Math.max(errs, 1); first = "javac crashed: " + e; }
                        if (logs != null) logs[i] = lg.toString();
                        if (errs == 0) clean.incrementAndGet();
                        result[i] = f + "\t" + errs + "\t" + first.replace('\t', ' ');
                        int d = done.incrementAndGet();
                        if (d % 500 == 0) System.out.println(d + "/" + files.size() + " clean=" + clean.get() + " " + (System.currentTimeMillis() - t0) / 1000 + "s");
                    }
                    if (scratch != null) deleteTree(scratch);
                    std.close();
                    return null;
                }
            });
        }
        ex.shutdown();
        ex.awaitTermination(7, TimeUnit.DAYS);
        PrintWriter w = new PrintWriter(new OutputStreamWriter(new FileOutputStream(out), "UTF-8"));
        for (String s : result) w.println(s);
        w.close();
        if (logs != null) {
            Writer lw = new OutputStreamWriter(new FileOutputStream(a[5]), "UTF-8");
            for (String s : logs) if (s != null) lw.write(s);
            lw.close();
        }
        System.out.println("files=" + files.size() + " clean=" + clean.get() + " seconds=" + (System.currentTimeMillis() - t0) / 1000);
    }

    static String sourceLine(String f, long n) {
        try {
            BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(f), "UTF-8"));
            String s; long k = 0;
            while ((s = r.readLine()) != null) if (++k == n) { r.close(); return s; }
            r.close();
        } catch (IOException e) { }
        return "";
    }

    static void deleteTree(File f) {
        File[] k = f.listFiles();
        if (k != null) for (File c : k) deleteTree(c);
        f.delete();
    }

    static void copyTree(File from, File to) throws IOException {
        File[] k = from.listFiles();
        if (k == null) return;
        for (File c : k) {
            File d = new File(to, c.getName());
            if (c.isDirectory()) { d.mkdirs(); copyTree(c, d); continue; }
            InputStream in = new FileInputStream(c); OutputStream os = new FileOutputStream(d);
            byte[] buf = new byte[65536]; int n;
            while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
            in.close(); os.close();
        }
    }
}
