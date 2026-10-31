/*
 * [bow draw enforcement 2026-10-24, Source/notes/combat_fluidity.md 10] Build-time bytecode patch, SERVER only.
 *
 * loa.b(Les;)V (SFActiveSkill.handleStateChangeMessage) gets at its entry
 *     aload_0; aload_1; invokestatic DfBowDraw.defer(Lloa;Les;)Z; ifeq L; return; L:
 * (a client's early PRE_ATTACK / PERFORMING while the server's draw is still running is held back), and
 * nu.doTick(Lspenefett/util/SFGameTime;)V (SFSkillChargingManager) gets   invokestatic DfBowDraw.tick()V   at its entry
 * (held messages are delivered once the draw has run out). Exactly one method each or the tool fails. ASM from the JDK 8
 * rt.jar (javac -XDignore.symbol.file); the classes stay Java 6 (no frames needed: the jar's classes are version 50 and
 * the inserted branch target is the original first instruction).
 *   java -cp out PatchLoaBowDraw <test1048.jar> <output dir>     -> <output dir>/loa.class, nu.class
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
import jdk.internal.org.objectweb.asm.Label;
import jdk.internal.org.objectweb.asm.MethodVisitor;
import jdk.internal.org.objectweb.asm.Opcodes;

public final class PatchLoaBowDraw {
    static int patched;

    static byte[] read(ZipFile jar, String name) throws Exception {
        InputStream in = jar.getInputStream(jar.getEntry(name));
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] buf = new byte[65536];
        int n;
        while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
        in.close();
        return bo.toByteArray();
    }

    static void write(File dir, String name, byte[] b) throws Exception {
        File out = new File(dir, name);
        out.getParentFile().mkdirs();
        FileOutputStream fo = new FileOutputStream(out);
        fo.write(b);
        fo.close();
        System.out.println("wrote " + out + " (" + out.length() + " bytes)");
    }

    public static void main(String[] a) throws Exception {
        ZipFile jar = new ZipFile(a[0]);
        byte[] loa = read(jar, "loa.class");
        byte[] nu = read(jar, "nu.class");
        jar.close();

        ClassReader cr = new ClassReader(loa);
        if (cr.readShort(6) > 50) throw new IllegalStateException("loa.class is newer than Java 6 - frames would be needed");
        ClassWriter cw = new ClassWriter(cr, ClassWriter.COMPUTE_MAXS);
        patched = 0;
        cr.accept(new ClassVisitor(Opcodes.ASM5, cw) {
            @Override
            public MethodVisitor visitMethod(int access, String name, String desc, String sig, String[] ex) {
                MethodVisitor mv = super.visitMethod(access, name, desc, sig, ex);
                if (!("b".equals(name) && "(Les;)V".equals(desc))) return mv;
                return new MethodVisitor(Opcodes.ASM5, mv) {
                    @Override
                    public void visitCode() {
                        super.visitCode();
                        Label go = new Label();
                        super.visitVarInsn(Opcodes.ALOAD, 0);
                        super.visitVarInsn(Opcodes.ALOAD, 1);
                        super.visitMethodInsn(Opcodes.INVOKESTATIC, "DfBowDraw", "defer", "(Lloa;Les;)Z", false);
                        super.visitJumpInsn(Opcodes.IFEQ, go);
                        super.visitInsn(Opcodes.RETURN);
                        super.visitLabel(go);
                        patched++;
                        System.out.println("patched loa.b(Les;)V: entry -> DfBowDraw.defer(loa, es)");
                    }
                };
            }
        }, 0);
        if (patched != 1) throw new IllegalStateException("expected 1 loa.b(es), patched " + patched);
        File dir = new File(a[1]);
        write(dir, "loa.class", cw.toByteArray());

        cr = new ClassReader(nu);
        if (cr.readShort(6) > 50) throw new IllegalStateException("nu.class is newer than Java 6");
        cw = new ClassWriter(cr, ClassWriter.COMPUTE_MAXS);
        patched = 0;
        cr.accept(new ClassVisitor(Opcodes.ASM5, cw) {
            @Override
            public MethodVisitor visitMethod(int access, String name, String desc, String sig, String[] ex) {
                MethodVisitor mv = super.visitMethod(access, name, desc, sig, ex);
                if (!("doTick".equals(name) && "(Lspenefett/util/SFGameTime;)V".equals(desc))) return mv;
                return new MethodVisitor(Opcodes.ASM5, mv) {
                    @Override
                    public void visitCode() {
                        super.visitCode();
                        super.visitMethodInsn(Opcodes.INVOKESTATIC, "DfBowDraw", "tick", "()V", false);
                        patched++;
                        System.out.println("patched nu.doTick(SFGameTime): entry -> DfBowDraw.tick()");
                    }
                };
            }
        }, 0);
        if (patched != 1) throw new IllegalStateException("expected 1 nu.doTick, patched " + patched);
        write(dir, "nu.class", cw.toByteArray());
    }
}
