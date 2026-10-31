/*
 * [audit 3 W1-G / L1-15, 2026-10-27] Build-time bytecode patch of jua (SFInventoryPlayerServer), server only.
 *
 * jua.a(Lips;)V is the sale to an NPC vendor. Items worth 0 are skipped (kept), the sold total f3 is summed, and then the gold
 * is paid: no gold stack in the backpack -> a ft with ResourceType r_Gold and quantity (int)f3 is created. With f3 == 0 the
 * equipment creator turns quantity 0 into the resource default r_Gold SFQuantity = 2000, so selling an unsellable item
 * (the starting Leafblade) with an empty gold slot paid 2000 gold.
 * Patch: right after the "f3 < 0 -> 2.14748365E9f" clamp, before the gold lookup  this.kBh.sL(lft.las):
 *     if (f3 <= 0.0f) { this.a(ips, false, 0.0f); return; }       (the same failed reply the method sends for a bad sale)
 * Input = ANY jua.class that still has the original a(Lips;)V (the original of test1048.jar, the auto-ammo patched one, or the
 * arena one): the patch only touches that method. The tool fails unless exactly one site is found.
 *
 *   javac -XDignore.symbol.file -d out PatchJuaZeroSale.java
 *   java -cp out PatchJuaZeroSale <jua.class in> <jua.class out>
 * Source/tools/classpatch/build_jua_zerosale.sh does both. Uses the ASM copy inside the JDK 8 rt.jar (build time only).
 */
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;

import jdk.internal.org.objectweb.asm.ClassReader;
import jdk.internal.org.objectweb.asm.ClassWriter;
import jdk.internal.org.objectweb.asm.Opcodes;
import jdk.internal.org.objectweb.asm.tree.AbstractInsnNode;
import jdk.internal.org.objectweb.asm.tree.ClassNode;
import jdk.internal.org.objectweb.asm.tree.FieldInsnNode;
import jdk.internal.org.objectweb.asm.tree.FrameNode;
import jdk.internal.org.objectweb.asm.tree.InsnList;
import jdk.internal.org.objectweb.asm.tree.InsnNode;
import jdk.internal.org.objectweb.asm.tree.JumpInsnNode;
import jdk.internal.org.objectweb.asm.tree.LabelNode;
import jdk.internal.org.objectweb.asm.tree.MethodInsnNode;
import jdk.internal.org.objectweb.asm.tree.MethodNode;
import jdk.internal.org.objectweb.asm.tree.VarInsnNode;

public final class PatchJuaZeroSale {
    public static void main(String[] a) throws Exception {
        FileInputStream in = new FileInputStream(a[0]);
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] buf = new byte[65536];
        int n;
        while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
        in.close();
        ClassReader cr = new ClassReader(bo.toByteArray());
        ClassNode cn = new ClassNode();
        cr.accept(cn, 0);
        MethodNode mn = null;
        for (Object o : cn.methods) {
            MethodNode m = (MethodNode) o;
            if (m.name.equals("a") && m.desc.equals("(Lips;)V")) mn = m;
        }
        if (mn == null) throw new IllegalStateException("jua.a(Lips;)V not found");
        int found = 0;
        for (AbstractInsnNode i = mn.instructions.getFirst(); i != null; i = i.getNext()) {
            if (i.getOpcode() != Opcodes.GETFIELD) continue;
            FieldInsnNode f = (FieldInsnNode) i;
            if (!f.owner.equals("jua") || !f.name.equals("kBh")) continue;
            // the gold lookup: aload_0; getfield kBh; getstatic lft.las; invokevirtual fec.sL(I)Lbuk;
            AbstractInsnNode g = f.getNext();
            if (g == null || g.getOpcode() != Opcodes.GETSTATIC || !((FieldInsnNode) g).name.equals("las")) continue;
            AbstractInsnNode aload = f.getPrevious();
            while (aload != null && aload.getOpcode() < 0) aload = aload.getPrevious();
            if (aload == null || aload.getOpcode() != Opcodes.ALOAD || ((VarInsnNode) aload).var != 0) continue;
            // the f3 local: the FSTORE just before, in the clamp (ldc 2.14748365E9f; fstore N)
            int f3 = -1;
            for (AbstractInsnNode p = aload.getPrevious(); p != null; p = p.getPrevious())
                if (p.getOpcode() == Opcodes.FSTORE) { f3 = ((VarInsnNode) p).var; break; }
            if (f3 < 0) throw new IllegalStateException("total local not found");
            LabelNode ok = new LabelNode();
            InsnList l = new InsnList();
            l.add(new VarInsnNode(Opcodes.FLOAD, f3));
            l.add(new InsnNode(Opcodes.FCONST_0));
            l.add(new InsnNode(Opcodes.FCMPG));
            l.add(new JumpInsnNode(Opcodes.IFGT, ok));        // total > 0: pay as before (NaN compares as 1 -> pays, as before)
            l.add(new VarInsnNode(Opcodes.ALOAD, 0));
            l.add(new VarInsnNode(Opcodes.ALOAD, 1));
            l.add(new InsnNode(Opcodes.ICONST_0));
            l.add(new InsnNode(Opcodes.FCONST_0));
            l.add(new MethodInsnNode(Opcodes.INVOKESPECIAL, "jua", "a", "(Lips;ZF)V", false));
            l.add(new InsnNode(Opcodes.RETURN));
            l.add(ok);
            l.add(new FrameNode(Opcodes.F_SAME, 0, null, 0, null));   // same locals as the frame at the clamp's join point, empty stack
            mn.instructions.insertBefore(aload, l);
            System.out.println("jua.a(Lips;)V: zero-total guard inserted before the gold lookup (total local " + f3 + ")");
            found++;
        }
        if (found != 1) throw new IllegalStateException("expected 1 gold lookup in jua.a(Lips;)V, found " + found);
        mn.maxStack = Math.max(mn.maxStack, 4);
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        cn.accept(cw);
        File out = new File(a[1]);
        if (out.getParentFile() != null) out.getParentFile().mkdirs();
        FileOutputStream fo = new FileOutputStream(out);
        fo.write(cw.toByteArray());
        fo.close();
        System.out.println("wrote " + out + " (" + out.length() + " bytes)");
    }
}
