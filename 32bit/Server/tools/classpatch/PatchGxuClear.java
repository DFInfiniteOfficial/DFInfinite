/*
 * [inventory clear 2026-10-22, Source/notes/inventory_clear_fix.md] Build-time bytecode patch of gxu (SFInventoryServer).
 *
 * In gxu.kU(Z) and gxu.kV(Z) every   invokestatic lft.Km(I)Z   becomes   iload_1; invokestatic DfInventoryRules.keep(IZ)Z
 * (iload_1 = the method's boolean argument). Nothing else in the class changes; the result is checked: exactly 3 call
 * sites (1 in kU, 2 in kV) or the tool fails. Uses the ASM copy inside the JDK 8 rt.jar (jdk.internal.org.objectweb.asm),
 * so it needs a full JDK 8 (javac -XDignore.symbol.file) - only at build time; the output is a plain Java 6 class.
 *
 *   javac -XDignore.symbol.file -d out PatchGxuClear.java
 *   java -cp out PatchGxuClear <test1048.jar> <output dir>        -> <output dir>/gxu.class
 * Source/tools/classpatch/build_gxu.sh does both.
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

public final class PatchGxuClear {
    static int patched;

    public static void main(String[] a) throws Exception {
        ZipFile jar = new ZipFile(a[0]);
        ZipEntry e = jar.getEntry("gxu.class");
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
                if (!("(Z)[Lng;".equals(desc) && ("kU".equals(name) || "kV".equals(name)))) return mv;
                return new MethodVisitor(Opcodes.ASM5, mv) {
                    @Override
                    public void visitMethodInsn(int op, String owner, String m, String d, boolean itf) {
                        if (op == Opcodes.INVOKESTATIC && "lft".equals(owner) && "Km".equals(m) && "(I)Z".equals(d)) {
                            super.visitVarInsn(Opcodes.ILOAD, 1);
                            super.visitMethodInsn(Opcodes.INVOKESTATIC, "DfInventoryRules", "keep", "(IZ)Z", false);
                            patched++;
                            System.out.println("patched gxu." + name + desc + ": lft.Km(I)Z -> DfInventoryRules.keep(IZ)Z");
                            return;
                        }
                        super.visitMethodInsn(op, owner, m, d, itf);
                    }
                };
            }
        }, 0);
        if (patched != 3) throw new IllegalStateException("expected 3 lft.Km call sites in gxu.kU/kV, patched " + patched);
        File out = new File(a[1], "gxu.class");
        out.getParentFile().mkdirs();
        FileOutputStream fo = new FileOutputStream(out);
        fo.write(cw.toByteArray());
        fo.close();
        System.out.println("wrote " + out + " (" + out.length() + " bytes)");
    }
}
