/*
 * [combat fluidity 2026-10-23, Source/notes/combat_fluidity.md] Build-time bytecode patch of kcf (SFSkillManager), SERVER only.
 *
 * kcf.d(Lcgs;)V (handleSkillStartMessage) answers a skill start the server refuses (the skill is on its own cooldown, another
 * skill still blocks it, it is not idle, it is disabled) with 4628 ikw only: the client cancels its charge and the player
 * sees nothing at all. Its one   invokeinterface exv.w(SFMessageBase)V   (the send of that ikw) becomes
 *   aload_0; aload_1; invokestatic DfCombatTuning.skillRefused(Lexv;Lspenefett/gamelogic/message/SFMessageBase;Lkcf;Lcgs;)V
 * which sends the ikw exactly as before and then (players only, at most one per skill per 1.5 s) the game's own chat
 * notification NOTIFICATION_SKILL_NOT_STARTED with the skill's name ("Skill X could not be started."). Exactly one call site
 * or the tool fails. ASM from the JDK 8 rt.jar (javac -XDignore.symbol.file); output = a plain Java 6 class.
 * [jump while casting 2026-10-24, combat_fluidity.md 11] Also kcf.Gr(I)Z: its one  invokevirtual hcm.a(ILkcf;)Z  becomes
 *   invokestatic DfCombatTuning.blocks(Lhcm;ILkcf;)Z   (= hcm.a, except a spell / bow no longer blocks s_Jump). Exactly one.
 *   java -cp out PatchKcfRefusal <test1048.jar> <output dir>     -> <output dir>/kcf.class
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

public final class PatchKcfRefusal {
    static int patched, patchedGr;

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
                if ("Gr".equals(name) && "(I)Z".equals(desc)) {
                    return new MethodVisitor(Opcodes.ASM5, mv) {
                        @Override
                        public void visitMethodInsn(int op, String owner, String m, String d, boolean itf) {
                            if (op == Opcodes.INVOKEVIRTUAL && "hcm".equals(owner) && "a".equals(m) && "(ILkcf;)Z".equals(d)) {
                                super.visitMethodInsn(Opcodes.INVOKESTATIC, "DfCombatTuning", "blocks", "(Lhcm;ILkcf;)Z", false);
                                patchedGr++;
                                System.out.println("patched kcf.Gr(I)Z: hcm.a(ILkcf;)Z -> DfCombatTuning.blocks(Lhcm;ILkcf;)Z");
                                return;
                            }
                            super.visitMethodInsn(op, owner, m, d, itf);
                        }
                    };
                }
                if (!("d".equals(name) && "(Lcgs;)V".equals(desc))) return mv;
                return new MethodVisitor(Opcodes.ASM5, mv) {
                    @Override
                    public void visitMethodInsn(int op, String owner, String m, String d, boolean itf) {
                        if (op == Opcodes.INVOKEINTERFACE && "exv".equals(owner) && "w".equals(m)
                                && "(Lspenefett/gamelogic/message/SFMessageBase;)V".equals(d)) {
                            super.visitVarInsn(Opcodes.ALOAD, 0);
                            super.visitVarInsn(Opcodes.ALOAD, 1);
                            super.visitMethodInsn(Opcodes.INVOKESTATIC, "DfCombatTuning", "skillRefused",
                                    "(Lexv;Lspenefett/gamelogic/message/SFMessageBase;Lkcf;Lcgs;)V", false);
                            patched++;
                            System.out.println("patched kcf.d(Lcgs;)V: exv.w(ikw) -> DfCombatTuning.skillRefused(exv, ikw, kcf, cgs)");
                            return;
                        }
                        super.visitMethodInsn(op, owner, m, d, itf);
                    }
                };
            }
        }, 0);
        if (patched != 1) throw new IllegalStateException("expected 1 exv.w call in kcf.d(cgs), patched " + patched);
        if (patchedGr != 1) throw new IllegalStateException("expected 1 hcm.a call in kcf.Gr, patched " + patchedGr);
        File out = new File(a[1], "kcf.class");
        out.getParentFile().mkdirs();
        FileOutputStream fo = new FileOutputStream(out);
        fo.write(cw.toByteArray());
        fo.close();
        System.out.println("wrote " + out + " (" + out.length() + " bytes)");
    }
}
