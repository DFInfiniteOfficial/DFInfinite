/*
 * [combat fluidity 2026-10-23, Source/notes/combat_fluidity.md] Build-time bytecode patch of djw (SFSkillFunctions).
 *
 * djw.al(Lkor;)F is the skill function "sf_Spell Timer Casting" (1291): the attack time of every spell, a constant 0.75 s
 * (release -> end of the cast; the spell fires at a fraction of it, Synchronized_StateChange SFOffsetStart, 0.2 for most
 * spells, and nothing else can start until it ends). This replaces its   ldc 0.75f   with
 *   aload_0; invokestatic <holder>.spellCastSeconds(Lkor;)F
 * (the holder answers the new time only for skills of a PLAYER - server beo / client dll - and 0.75 s for everything else,
 * so monsters (AI node) keep the original cast rhythm). And in djw.ak (the skill function "sf_Spell Timer Blocking", the
 * restart / blocking time of ~29 spells, which ADDS the casting time) its one   djw.c(kor, 1291)   call becomes the original
 * constant (pop2; ldc 0.75f), so those spells' cooldowns do not change. Nothing else in the class changes; exactly one constant in al() or the tool fails. Uses the ASM copy inside the JDK 8
 * rt.jar (javac -XDignore.symbol.file); the output is a plain Java 6 class.
 *   java -cp out PatchDjwCastTime <test1048.jar> <output dir> <holder class>    -> <output dir>/djw.class
 * holder: DfCombatTuning (server, -Ddfhost.combat.spellCastMs) or DfUiCombatTuning (client, a constant).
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

public final class PatchDjwCastTime {
    static int patched, patchedAk;

    public static void main(String[] a) throws Exception {
        final String holder = a[2];
        ZipFile jar = new ZipFile(a[0]);
        ZipEntry e = jar.getEntry("djw.class");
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
                if ("ak".equals(name) && "(Lkor;)F".equals(desc)) {
                    return new MethodVisitor(Opcodes.ASM5, mv) {
                        @Override
                        public void visitMethodInsn(int op, String owner, String m, String d, boolean itf) {
                            if (op == Opcodes.INVOKESTATIC && "djw".equals(owner) && "c".equals(m) && "(Lkor;I)F".equals(d)) {
                                super.visitInsn(Opcodes.POP);      // the function id (1291)
                                super.visitInsn(Opcodes.POP);      // the skill
                                super.visitLdcInsn(Float.valueOf(0.75f));
                                patchedAk++;
                                System.out.println("patched djw.ak(Lkor;)F: djw.c(kor, 1291) -> 0.75f (blocking timers unchanged)");
                                return;
                            }
                            super.visitMethodInsn(op, owner, m, d, itf);
                        }
                    };
                }
                if (!("al".equals(name) && "(Lkor;)F".equals(desc))) return mv;
                return new MethodVisitor(Opcodes.ASM5, mv) {
                    @Override
                    public void visitLdcInsn(Object cst) {
                        if (cst instanceof Float && ((Float) cst).floatValue() == 0.75f) {
                            super.visitVarInsn(Opcodes.ALOAD, 0);
                            super.visitMethodInsn(Opcodes.INVOKESTATIC, holder, "spellCastSeconds", "(Lkor;)F", false);
                            patched++;
                            System.out.println("patched djw.al(Lkor;)F: ldc 0.75f -> aload_0; " + holder + ".spellCastSeconds(Lkor;)F");
                            return;
                        }
                        super.visitLdcInsn(cst);
                    }
                };
            }
        }, 0);
        if (patched != 1) throw new IllegalStateException("expected 1 ldc 0.75f in djw.al, patched " + patched);
        if (patchedAk != 1) throw new IllegalStateException("expected 1 djw.c(Lkor;I)F call in djw.ak, patched " + patchedAk);
        File out = new File(a[1], "djw.class");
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
