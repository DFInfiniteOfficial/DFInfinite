/*
 * [auto ammo 2026-10-23, Source/notes/auto_ammo.md] Build-time bytecode patch of jua (SFInventoryPlayerServer), server only.
 *
 * Starting from the ORIGINAL jua.class of test1048.jar (nothing else in the class changes):
 *  1. jua implements DfAutoAmmoHost; new method  public boolean dfAutoAmmoSheathe(buk,Z,Z,Z)  = invokespecial jua.a(Lbuk;ZZZ)Z
 *     (the private sheathe), so DfAutoAmmo can run the original sheathe.
 *  2. h(Lbuk;Z)Z (unsheatheInventoryItem) entry:     DfAutoAmmo.beforeUnsheathe(this, buk)
 *  3. a(Ldao;)V and a(Lchw;)V before every return:    DfAutoAmmo.afterMove(this, msg)
 *  4. b(Lbuk;ZZ)Z (detachInventoryItem): the SECOND call of jua.a(Lbuk;ZZZ)Z (= the bow sheathe when the ammunition leaves
 *     the slot) becomes  invokestatic DfAutoAmmo.sheatheForAmmoDetach(Ljua;Lbuk;ZZZ)Z  (same stack shape).
 *  5. iw(Lspenefett/util/SFGUID;)V before its return: DfAutoAmmo.afterRemoved(this, guid)
 * The tool fails unless every site was found exactly as expected (1 + 1 + 2 methods + 1 + 1).
 * Uses the ASM copy inside the JDK 8 rt.jar (javac -XDignore.symbol.file), build time only; the output is a Java 6 class.
 *
 *   javac -XDignore.symbol.file -d out PatchJuaAutoAmmo.java
 *   java -cp out PatchJuaAutoAmmo <test1048.jar> <output dir>        -> <output dir>/jua.class
 * Source/tools/classpatch/build_jua.sh does both.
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

public final class PatchJuaAutoAmmo {
    static int hEntry, moveReturns, moveMethods, sheatheCalls, sheatheReplaced, iwHooks, bridge;

    public static void main(String[] a) throws Exception {
        ZipFile jar = new ZipFile(a[0]);
        ZipEntry e = jar.getEntry("jua.class");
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
            public void visit(int version, int access, String name, String sig, String sup, String[] itfs) {
                String[] more = new String[itfs == null ? 1 : itfs.length + 1];
                for (int i = 0; itfs != null && i < itfs.length; i++) more[i] = itfs[i];
                more[more.length - 1] = "DfAutoAmmoHost";
                super.visit(version, access, name, sig, sup, more);
            }

            @Override
            public MethodVisitor visitMethod(int access, final String name, final String desc, String sig, String[] ex) {
                MethodVisitor mv = super.visitMethod(access, name, desc, sig, ex);
                if ("h".equals(name) && "(Lbuk;Z)Z".equals(desc)) {
                    return new MethodVisitor(Opcodes.ASM5, mv) {
                        @Override
                        public void visitCode() {
                            super.visitCode();
                            super.visitVarInsn(Opcodes.ALOAD, 0);
                            super.visitVarInsn(Opcodes.ALOAD, 1);
                            super.visitMethodInsn(Opcodes.INVOKESTATIC, "DfAutoAmmo", "beforeUnsheathe", "(Ljua;Lbuk;)V", false);
                            hEntry++;
                        }
                    };
                }
                if ("a".equals(name) && ("(Ldao;)V".equals(desc) || "(Lchw;)V".equals(desc))) {
                    moveMethods++;
                    return new MethodVisitor(Opcodes.ASM5, mv) {
                        @Override
                        public void visitInsn(int op) {
                            if (op == Opcodes.RETURN) {
                                super.visitVarInsn(Opcodes.ALOAD, 0);
                                super.visitVarInsn(Opcodes.ALOAD, 1);
                                super.visitMethodInsn(Opcodes.INVOKESTATIC, "DfAutoAmmo", "afterMove", "(Ljua;Ljava/lang/Object;)V", false);
                                moveReturns++;
                            }
                            super.visitInsn(op);
                        }
                    };
                }
                if ("b".equals(name) && "(Lbuk;ZZ)Z".equals(desc)) {
                    return new MethodVisitor(Opcodes.ASM5, mv) {
                        @Override
                        public void visitMethodInsn(int op, String owner, String m, String d, boolean itf) {
                            if (op == Opcodes.INVOKESPECIAL && "jua".equals(owner) && "a".equals(m) && "(Lbuk;ZZZ)Z".equals(d)) {
                                sheatheCalls++;
                                if (sheatheCalls == 2) {
                                    super.visitMethodInsn(Opcodes.INVOKESTATIC, "DfAutoAmmo", "sheatheForAmmoDetach", "(Ljua;Lbuk;ZZZ)Z", false);
                                    sheatheReplaced++;
                                    return;
                                }
                            }
                            super.visitMethodInsn(op, owner, m, d, itf);
                        }
                    };
                }
                if ("iw".equals(name) && "(Lspenefett/util/SFGUID;)V".equals(desc)) {
                    return new MethodVisitor(Opcodes.ASM5, mv) {
                        @Override
                        public void visitInsn(int op) {
                            if (op == Opcodes.RETURN) {
                                super.visitVarInsn(Opcodes.ALOAD, 0);
                                super.visitVarInsn(Opcodes.ALOAD, 1);
                                super.visitMethodInsn(Opcodes.INVOKESTATIC, "DfAutoAmmo", "afterRemoved", "(Ljua;Lspenefett/util/SFGUID;)V", false);
                                iwHooks++;
                            }
                            super.visitInsn(op);
                        }
                    };
                }
                return mv;
            }

            @Override
            public void visitEnd() {
                MethodVisitor mv = super.visitMethod(Opcodes.ACC_PUBLIC, "dfAutoAmmoSheathe", "(Lbuk;ZZZ)Z", null, null);
                mv.visitCode();
                mv.visitVarInsn(Opcodes.ALOAD, 0);
                mv.visitVarInsn(Opcodes.ALOAD, 1);
                mv.visitVarInsn(Opcodes.ILOAD, 2);
                mv.visitVarInsn(Opcodes.ILOAD, 3);
                mv.visitVarInsn(Opcodes.ILOAD, 4);
                mv.visitMethodInsn(Opcodes.INVOKESPECIAL, "jua", "a", "(Lbuk;ZZZ)Z", false);
                mv.visitInsn(Opcodes.IRETURN);
                mv.visitMaxs(0, 0);
                mv.visitEnd();
                bridge++;
                super.visitEnd();
            }
        }, 0);
        String r = "h entry " + hEntry + ", move methods " + moveMethods + " (returns " + moveReturns + "), sheathe calls in b " + sheatheCalls
                + " (replaced " + sheatheReplaced + "), iw hooks " + iwHooks + ", bridge " + bridge;
        System.out.println(r);
        if (hEntry != 1 || moveMethods != 2 || moveReturns < 2 || sheatheCalls != 2 || sheatheReplaced != 1 || iwHooks != 1 || bridge != 1)
            throw new IllegalStateException("unexpected patch sites: " + r);
        File out = new File(a[1], "jua.class");
        out.getParentFile().mkdirs();
        FileOutputStream fo = new FileOutputStream(out);
        fo.write(cw.toByteArray());
        fo.close();
        System.out.println("wrote " + out + " (" + out.length() + " bytes)");
    }
}
