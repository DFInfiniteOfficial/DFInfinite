/*
 * [combat fluidity 2026-10-24, Source/notes/combat_fluidity.md 8] Build-time bytecode patch of kcf (SFSkillManager), CLIENT.
 *
 * kcf.Gr(I)Z ("is skill n blocked by a running skill's session blocking?") asks each item  hcm.a(ILkcf;)Z . Its one
 *   invokevirtual hcm.a(ILkcf;)Z   becomes   invokestatic DfUiCombatTuning.blocks(Lhcm;ILkcf;)Z
 * which answers exactly as hcm.a except that a player's spell that has already fired (POST_ATTACK) and started its attack
 * DfUiCombatTuning.SPELL_LOCK_S ago no longer blocks OTHER skills - the next spell can start while the original 0.75 s
 * fire animation finishes. Exactly one call site or the tool fails. ASM from the JDK 8 rt.jar (javac -XDignore.symbol.file).
 *   java -cp out PatchKcfRelease <test1048.jar> <output dir>     -> <output dir>/kcf.class
 */
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import jdk.internal.org.objectweb.asm.ClassReader;
import jdk.internal.org.objectweb.asm.ClassVisitor;
import jdk.internal.org.objectweb.asm.ClassWriter;
import jdk.internal.org.objectweb.asm.MethodVisitor;
import jdk.internal.org.objectweb.asm.Opcodes;

public final class PatchKcfRelease {
    static int patched;

    public static void main(String[] a) throws Exception {
        ZipFile jar = new ZipFile(a[0]);
        ZipEntry e = jar.getEntry("kcf.class");
        InputStream in = jar.getInputStream(e);
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] buf = new byte[65536];
        int n;
        while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
        in.close();
        jar.close();
        ClassReader cr = new ClassReader(bo.toByteArray());
        ClassWriter cw = new ClassWriter(cr, ClassWriter.COMPUTE_MAXS);
        cr.accept(new ClassVisitor(Opcodes.ASM5, cw) {
            @Override
            public MethodVisitor visitMethod(int access, final String name, final String desc, String sig, String[] ex) {
                MethodVisitor mv = super.visitMethod(access, name, desc, sig, ex);
                if (!("Gr".equals(name) && "(I)Z".equals(desc))) return mv;
                return new MethodVisitor(Opcodes.ASM5, mv) {
                    @Override
                    public void visitMethodInsn(int op, String owner, String m, String d, boolean itf) {
                        if (op == Opcodes.INVOKEVIRTUAL && "hcm".equals(owner) && "a".equals(m) && "(ILkcf;)Z".equals(d)) {
                            super.visitMethodInsn(Opcodes.INVOKESTATIC, "DfUiCombatTuning", "blocks", "(Lhcm;ILkcf;)Z", false);
                            patched++;
                            System.out.println("patched kcf.Gr(I)Z: hcm.a(ILkcf;)Z -> DfUiCombatTuning.blocks(Lhcm;ILkcf;)Z");
                            return;
                        }
                        super.visitMethodInsn(op, owner, m, d, itf);
                    }
                };
            }
        }, 0);
        if (patched != 1) throw new IllegalStateException("expected 1 hcm.a call in kcf.Gr, patched " + patched);
        File out = new File(a[1], "kcf.class");
        out.getParentFile().mkdirs();
        writeAtomic(out, cw.toByteArray());
        System.out.println("wrote " + out + " (" + out.length() + " bytes)");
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
}
