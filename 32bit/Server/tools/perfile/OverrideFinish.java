// Makes recompiled override classes binary compatible with the original jar, and says when they are not.
//
// Decompiled source has no compiler-generated members, but the jar's other classes still call them:
//   * bridge methods (bet.compareTo(Object) -> bet.d(bet) after the obfuscator renamed compareTo),
//   * synthetic accessors (access$000 renamed a/b/c...) that the former inner classes, now top-level
//     classes in the jar, call on their outer class,
//   * synthetic fields.
// Without them the game fails at run time with AbstractMethodError / NoSuchMethodError (seen on the first
// all-classes boot: fti -> Collections.sort -> bet.compareTo(Object)).
// This tool copies every SYNTHETIC/BRIDGE method or field that the jar's class has and the recompiled class
// lacks, byte for byte (jar bytecode, its own stack map frames), into the recompiled class file, and fails a
// class when a NON-synthetic jar member is missing, has a different static-ness, or the class lost a
// superclass/interface. A member whose access is narrower than the jar's (CFR drops an explicit public
// no-arg constructor of a package class) is widened to the jar's visibility.
//
// Build (JDK 8):  javac -XDignore.symbol.file -d Source/tools/perfile Source/tools/perfile/OverrideFinish.java
// Run   (JDK 8):  java -cp Source/tools/perfile OverrideFinish <jar> <classDir> [report.tsv] [class names...]
//   no class names = every .class under classDir. A name covers its inner classes (euz -> euz, euz$1, ...).
// Exit code 0 = every class OK or PATCHED, 1 = at least one FAIL.
import jdk.internal.org.objectweb.asm.*;
import jdk.internal.org.objectweb.asm.tree.*;
import java.io.*;
import java.util.*;
import java.util.zip.*;

public class OverrideFinish {
    static int rank(int acc) {
        if ((acc & Opcodes.ACC_PUBLIC) != 0) return 3;
        if ((acc & Opcodes.ACC_PROTECTED) != 0) return 2;
        if ((acc & Opcodes.ACC_PRIVATE) != 0) return 0;
        return 1;
    }

    /** Gives a recompiled member the jar's (wider) visibility; widening can never break a caller. */
    static int widen(int mine, int jar) {
        int vis = Opcodes.ACC_PUBLIC | Opcodes.ACC_PROTECTED | Opcodes.ACC_PRIVATE;
        return (mine & ~vis) | (jar & vis);
    }

    static ClassNode read(byte[] b) {
        ClassNode n = new ClassNode();
        new ClassReader(b).accept(n, 0);
        return n;
    }

    static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        byte[] buf = new byte[65536]; int k;
        while ((k = in.read(buf)) > 0) o.write(buf, 0, k);
        in.close();
        return o.toByteArray();
    }

    static void collect(File dir, String prefix, List<String> out) {
        File[] k = dir.listFiles();
        if (k == null) return;
        for (File f : k) {
            if (f.isDirectory()) collect(f, prefix + f.getName() + "/", out);
            else if (f.getName().endsWith(".class")) out.add(prefix + f.getName());
        }
    }

    public static void main(String[] a) throws Exception {
        ZipFile jar = new ZipFile(a[0]);
        File dir = new File(a[1]);
        String report = a.length > 2 && !a[2].equals("-") ? a[2] : null;
        List<String> all = new ArrayList<String>();
        collect(dir, "", all);
        List<String> pick = new ArrayList<String>();
        if (a.length > 3) {
            for (int i = 3; i < a.length; i++) {
                String base = a[i].replace('.', '/');
                for (String p : all) {
                    String c = p.substring(0, p.length() - 6);
                    if (c.equals(base) || c.startsWith(base + "$")) pick.add(p);
                }
            }
        } else pick = all;
        Collections.sort(pick);
        int ok = 0, patched = 0, fail = 0, fresh = 0;
        StringBuilder rep = new StringBuilder();
        for (String p : pick) {
            String cls = p.substring(0, p.length() - 6);
            ZipEntry e = jar.getEntry(p);
            if (e == null) { fresh++; rep.append(cls).append("\tNEW\tnot in the jar (new class, or a keyword-renamed name the game never loads)\n"); continue; }
            ClassNode orig = read(readAll(jar.getInputStream(e)));
            File f = new File(dir, p);
            ClassNode mine = read(readAll(new FileInputStream(f)));
            List<String> problems = new ArrayList<String>();
            List<String> added = new ArrayList<String>();
            if (!String.valueOf(orig.superName).equals(String.valueOf(mine.superName)))
                problems.add("superclass " + mine.superName + " != jar " + orig.superName);
            for (Object o : orig.interfaces)
                if (!mine.interfaces.contains(o)) problems.add("lost interface " + o);
            if ((orig.access & Opcodes.ACC_INTERFACE) != (mine.access & Opcodes.ACC_INTERFACE)) problems.add("interface flag differs");
            Map<String, MethodNode> mm = new HashMap<String, MethodNode>();
            for (Object o : mine.methods) { MethodNode m = (MethodNode) o; mm.put(m.name + m.desc, m); }
            for (Object o : orig.methods) {
                MethodNode m = (MethodNode) o;
                MethodNode x = mm.get(m.name + m.desc);
                if (x == null) {
                    if ((m.access & (Opcodes.ACC_SYNTHETIC | Opcodes.ACC_BRIDGE)) != 0) {
                        mine.methods.add(m); added.add(m.name + m.desc);
                    } else problems.add("missing method " + m.name + m.desc);
                    continue;
                }
                if ((m.access & Opcodes.ACC_STATIC) != (x.access & Opcodes.ACC_STATIC)) problems.add("static differs " + m.name + m.desc);
                if (rank(x.access) < rank(m.access)) { x.access = widen(x.access, m.access); added.add("access of " + m.name + m.desc); }
            }
            Map<String, FieldNode> fm = new HashMap<String, FieldNode>();
            for (Object o : mine.fields) { FieldNode fl = (FieldNode) o; fm.put(fl.name + ":" + fl.desc, fl); }
            for (Object o : orig.fields) {
                FieldNode fl = (FieldNode) o;
                FieldNode x = fm.get(fl.name + ":" + fl.desc);
                if (x == null) {
                    if ((fl.access & Opcodes.ACC_SYNTHETIC) != 0) { mine.fields.add(fl); added.add(fl.name + ":" + fl.desc); }
                    else problems.add("missing field " + fl.name + ":" + fl.desc);
                    continue;
                }
                if ((fl.access & Opcodes.ACC_STATIC) != (x.access & Opcodes.ACC_STATIC)) problems.add("static differs " + fl.name);
                if (rank(x.access) < rank(fl.access)) { x.access = widen(x.access, fl.access); added.add("access of " + fl.name); }
            }
            if (!problems.isEmpty()) {
                fail++;
                rep.append(cls).append("\tFAIL\t").append(join(problems)).append('\n');
                continue;
            }
            if (!added.isEmpty()) {
                ClassWriter w = new ClassWriter(0);   // keep every max/frame exactly as read (jar methods carry their own)
                mine.accept(w);
                FileOutputStream os = new FileOutputStream(f);
                os.write(w.toByteArray()); os.close();
                patched++;
                rep.append(cls).append("\tPATCHED\tfrom jar: ").append(join(added)).append('\n');
            } else {
                ok++;
                rep.append(cls).append("\tOK\t\n");
            }
        }
        String sum = "classes=" + pick.size() + " ok=" + ok + " patched=" + patched + " fail=" + fail + " new=" + fresh;
        if (report != null) {
            Writer w = new OutputStreamWriter(new FileOutputStream(report), "UTF-8");
            w.write(rep.toString()); w.close();
        } else System.out.print(rep);
        System.out.println(sum);
        System.exit(fail > 0 ? 1 : 0);
    }

    static String join(List<String> l) {
        StringBuilder b = new StringBuilder();
        for (String s : l) { if (b.length() > 0) b.append("; "); b.append(s); }
        return b.toString();
    }
}
