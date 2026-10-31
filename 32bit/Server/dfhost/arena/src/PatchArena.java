/*
 * [arena mode 2026-10-23, map lab notes, ARENA_MODE.md] Build-time bytecode patches for the arena rules (lab only).
 *
 *   java -cp out PatchArena server <test1048.jar> <jua.class in> <out dir> [HookClass]   -> gty.class, jua.class, bib.class
 *   java -cp out PatchArena client <test1048.jar> <out dir> [HookClass]                 -> gty.class
 *
 * gty (SFResourceConstraint, from the ORIGINAL jar): at the entry of o()Z, aLC()Z, P()V, bjz()V one call
 *     <Hook>.prime(Lgty;)V   (sets the game's own "free resource" flags hFU / hFV for a player's skill; no branch added)
 * jua (server; input = the auto-ammo patched jua.class): in h(Lbuk;Z)Z after the GETFIELD kgb.kqF that feeds the
 *     IFNONNULL of the bow's ammunition check:  aload_0; invokestatic <Hook>.ammo(Ljava/lang/Object;Ljua;)Ljava/lang/Object;
 * bib (server, ORIGINAL jar): in Nk()I every  ICONST_M1; IRETURN  becomes  aload_0; invokestatic <Hook>.missile(Lbib;)I; IRETURN
 * Fails unless every site is found exactly as expected. Uses the ASM copy inside the JDK 8 rt.jar (build time only);
 * the output keeps the input's class version (Java 6), frames untouched (no new branch targets; stack shapes unchanged).
 */
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ListIterator;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import jdk.internal.org.objectweb.asm.ClassReader;
import jdk.internal.org.objectweb.asm.ClassWriter;
import jdk.internal.org.objectweb.asm.Opcodes;
import jdk.internal.org.objectweb.asm.tree.AbstractInsnNode;
import jdk.internal.org.objectweb.asm.tree.ClassNode;
import jdk.internal.org.objectweb.asm.tree.FieldInsnNode;
import jdk.internal.org.objectweb.asm.tree.InsnList;
import jdk.internal.org.objectweb.asm.tree.InsnNode;
import jdk.internal.org.objectweb.asm.tree.MethodInsnNode;
import jdk.internal.org.objectweb.asm.tree.MethodNode;
import jdk.internal.org.objectweb.asm.tree.VarInsnNode;

public final class PatchArena {
    static byte[] read(InputStream in) throws Exception {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] buf = new byte[65536];
        int n;
        while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
        in.close();
        return bo.toByteArray();
    }

    static byte[] fromJar(String jar, String cls) throws Exception {
        ZipFile z = new ZipFile(jar);
        try {
            ZipEntry e = z.getEntry(cls + ".class");
            return read(z.getInputStream(e));
        } finally {
            z.close();
        }
    }

    static ClassNode node(byte[] b) {
        ClassNode cn = new ClassNode();
        new ClassReader(b).accept(cn, 0);
        return cn;
    }

    static void write(ClassNode cn, File out) throws Exception {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        cn.accept(cw);
        writeAtomic(out, cw.toByteArray());
        System.out.println("wrote " + out);
    }

    /** L2-22: the live client lazily loads classes from this folder, so never truncate-write one in place: write a
     *  sibling temp file (not *.class, so nothing loads or cleans it), then rename it over the old class atomically. */
    static void writeAtomic(File out, byte[] data) throws Exception {
        File tmp = new File(out.getParentFile(), out.getName() + ".new" + System.nanoTime());
        FileOutputStream fo = new FileOutputStream(tmp);
        try { fo.write(data); fo.getFD().sync(); } finally { fo.close(); }
        try {
            java.nio.file.Files.move(tmp.toPath(), out.toPath(), java.nio.file.StandardCopyOption.ATOMIC_MOVE, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        } catch (Exception e) {
            tmp.delete();
            throw e;
        }
    }

    static MethodNode method(ClassNode cn, String name, String desc) {
        for (Object o : cn.methods) {
            MethodNode m = (MethodNode) o;
            if (m.name.equals(name) && m.desc.equals(desc)) return m;
        }
        throw new IllegalStateException("no method " + cn.name + "." + name + desc);
    }

    static void gty(String jar, File dir, String hook) throws Exception {
        ClassNode cn = node(fromJar(jar, "gty"));
        String[][] ms = {{"o", "()Z"}, {"aLC", "()Z"}, {"P", "()V"}, {"bjz", "()V"}};
        for (String[] m : ms) {
            MethodNode mn = method(cn, m[0], m[1]);
            InsnList l = new InsnList();
            l.add(new VarInsnNode(Opcodes.ALOAD, 0));
            l.add(new MethodInsnNode(Opcodes.INVOKESTATIC, hook, "prime", "(Lgty;)V", false));
            mn.instructions.insert(l);
            System.out.println("gty." + m[0] + m[1] + ": entry -> " + hook + ".prime");
        }
        write(cn, new File(dir, "gty.class"));
    }

    static void jua(File in, File dir, String hook) throws Exception {
        ClassNode cn = node(read(new FileInputStream(in)));
        MethodNode mn = method(cn, "h", "(Lbuk;Z)Z");
        int found = 0;
        for (ListIterator it = mn.instructions.iterator(); it.hasNext();) {
            AbstractInsnNode n = (AbstractInsnNode) it.next();
            if (n.getOpcode() == Opcodes.GETFIELD && ((FieldInsnNode) n).owner.equals("kgb") && ((FieldInsnNode) n).name.equals("kqF")) {
                AbstractInsnNode next = n.getNext();
                while (next != null && next.getOpcode() < 0) next = next.getNext();
                if (next == null || next.getOpcode() != Opcodes.IFNONNULL) continue;
                InsnList l = new InsnList();
                l.add(new VarInsnNode(Opcodes.ALOAD, 0));
                l.add(new MethodInsnNode(Opcodes.INVOKESTATIC, hook, "ammo", "(Ljava/lang/Object;Ljua;)Ljava/lang/Object;", false));
                mn.instructions.insert(n, l);
                found++;
            }
        }
        if (found != 1) throw new IllegalStateException("jua.h: expected 1 ammunition check, found " + found);
        System.out.println("jua.h(Lbuk;Z)Z: ammunition check -> " + hook + ".ammo");
        write(cn, new File(dir, "jua.class"));
    }

    static void bib(String jar, File dir, String hook) throws Exception {
        ClassNode cn = node(fromJar(jar, "bib"));
        MethodNode mn = method(cn, "Nk", "()I");
        int found = 0;
        for (AbstractInsnNode n = mn.instructions.getFirst(); n != null; n = n.getNext()) {
            if (n.getOpcode() != Opcodes.ICONST_M1) continue;
            AbstractInsnNode next = n.getNext();
            if (next == null || next.getOpcode() != Opcodes.IRETURN) continue;
            InsnList l = new InsnList();
            l.add(new VarInsnNode(Opcodes.ALOAD, 0));
            l.add(new MethodInsnNode(Opcodes.INVOKESTATIC, hook, "missile", "(Lbib;)I", false));
            AbstractInsnNode prev = n.getPrevious();
            mn.instructions.remove(n);
            if (prev == null) mn.instructions.insert(l);
            else mn.instructions.insert(prev, l);
            n = next;
            found++;
        }
        if (found != 2) throw new IllegalStateException("bib.Nk: expected 2 'return -1', found " + found);
        System.out.println("bib.Nk()I: " + found + " x return -1 -> " + hook + ".missile");
        write(cn, new File(dir, "bib.class"));
    }

    public static void main(String[] a) throws Exception {
        if (a.length >= 4 && a[0].equals("server")) {
            File dir = new File(a[3]);
            dir.mkdirs();
            String hook = a.length > 4 ? a[4] : "DfArenaRules";
            gty(a[1], dir, hook);
            jua(new File(a[2]), dir, hook);
            bib(a[1], dir, hook);
        } else if (a.length >= 3 && a[0].equals("client")) {
            File dir = new File(a[2]);
            dir.mkdirs();
            gty(a[1], dir, a.length > 3 ? a[3] : "DfUiArenaRules");
        } else {
            System.err.println("usage: PatchArena server <jar> <jua.class> <outdir> [Hook] | client <jar> <outdir> [Hook]");
            System.exit(2);
        }
    }
}
