/*
 * [tester token 2026-10-24, Source/notes/tester_token.md] Build-time bytecode patch of yr (the USE_OBJECT function object that runs an
 * item's double-click: s_Use Item -> ldl -> 9239 ghu -> yr.a(int, ayz)), SERVER only.
 *
 * At the entry of yr.a(ILayz;)V:
 *   aload_0; iload_1; aload_2; invokestatic DfTesterToken.onUse(Lyr;ILayz;)Layz; astore_2
 * DfTesterToken.onUse returns the message unchanged for every item that is not a Tester's Token (the original code runs as before), or
 * null when it handled the use; the original code then takes its own first branch ("ayz2 == null -> aAC(); return"), which ends the
 * function object. No branch is added (no stack map frame changes). Exactly one method or the tool fails. ASM from the JDK 8 rt.jar
 * (javac -XDignore.symbol.file); output = a plain Java 6 class.
 *   java -cp out PatchYrTesterToken <test1048.jar> <output dir>     -> <output dir>/yr.class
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

public final class PatchYrTesterToken {
    static int patched;

    public static void main(String[] a) throws Exception {
        ZipFile jar = new ZipFile(a[0]);
        ZipEntry e = jar.getEntry("yr.class");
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
                if (!("a".equals(name) && "(ILayz;)V".equals(desc))) return mv;
                return new MethodVisitor(Opcodes.ASM5, mv) {
                    @Override
                    public void visitCode() {
                        super.visitCode();
                        super.visitVarInsn(Opcodes.ALOAD, 0);
                        super.visitVarInsn(Opcodes.ILOAD, 1);
                        super.visitVarInsn(Opcodes.ALOAD, 2);
                        super.visitMethodInsn(Opcodes.INVOKESTATIC, "DfTesterToken", "onUse", "(Lyr;ILayz;)Layz;", false);
                        super.visitVarInsn(Opcodes.ASTORE, 2);
                        patched++;
                        System.out.println("patched yr.a(ILayz;)V: entry -> DfTesterToken.onUse(yr, int, ayz)");
                    }
                };
            }
        }, 0);
        if (patched != 1) throw new IllegalStateException("expected 1 method yr.a(ILayz;)V, patched " + patched);
        File out = new File(a[1], "yr.class");
        out.getParentFile().mkdirs();
        FileOutputStream fo = new FileOutputStream(out);
        fo.write(cw.toByteArray());
        fo.close();
        System.out.println("wrote " + out + " (" + out.length() + " bytes)");
    }
}
