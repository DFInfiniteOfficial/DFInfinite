package dfhost.tools;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;

/**
 * [slash commands 2026-10-23, notes/chat_commands.md "Command permission table"] Binary patch of the game enum
 * spenefett.gamelogic.framework.clientcontrol.SFPlayerAccessLevelType (the SERVER's per-command access gates). Like GankPatch /
 * CityRightsPatch it edits the jar's bytes, because the class refers to default-package game classes and cannot be recompiled from source.
 * Two gate methods get a new body that calls the default-package class DfAccessGate (which reads command_levels.txt):
 * <ul>
 * <li>{@code hasCommandGameMasterAccess(gnw)Z}: {@code aload_0 aload_1 invokestatic DfAccessGate.gnw(Enum, gnw)Z ireturn}
 *     (the game's "isGM()" for every GameMaster command message: teleports, lookups, god mode, kick/ban ...)</li>
 * <li>{@code hasCommandActionAccess(lgn)Z}: the same with DfAccessGate.action(Enum, lgn)Z (the game's "ADMIN" for ACTION_* commands: revive ...)</li>
 * </ul>
 * Every other gate (payload table 4624..10757, equipment MASTER, config / property / admin ADMIN) stays the game's. Twelve constant-pool
 * entries are appended; no existing index moves. New Code attributes: max_stack 2, max_locals 2, no branches (no StackMapTable).
 * <pre>
 *   java -cp classes;test1048.jar dfhost.tools.AccessGatePatch &lt;test1048.jar&gt; &lt;out dir&gt;   writes &lt;out dir&gt;/spenefett/.../SFPlayerAccessLevelType.class
 *   java -cp classes dfhost.tools.AccessGatePatch --check &lt;class file&gt;                         exit 0 = patched
 * </pre>
 * Rerun after a wipe of Source/server_host/classes (javac never writes this class).
 */
public final class AccessGatePatch {
    static final String ENTRY = "spenefett/gamelogic/framework/clientcontrol/SFPlayerAccessLevelType.class";
    static final String TARGET_CLASS = "DfAccessGate";
    static final String[][] METHODS = {
        {"hasCommandGameMasterAccess", "(Lgnw;)Z", "gnw", "(Ljava/lang/Enum;Lgnw;)Z"},
        {"hasCommandActionAccess", "(Llgn;)Z", "action", "(Ljava/lang/Enum;Llgn;)Z"}};

    public static void main(String[] args) throws Exception {
        if (args.length == 2 && args[0].equals("--check")) {
            String s = state(GankPatch.readFile(new File(args[1])));
            System.out.println("AccessGatePatch check " + args[1] + ": " + s);
            System.exit(s.equals("patched") ? 0 : 1);
        }
        if (args.length != 2) {
            System.err.println("usage: AccessGatePatch <test1048.jar> <out dir> | --check <class file>");
            System.exit(2);
        }
        byte[] orig = GankPatch.readFromJar(new File(args[0]), ENTRY);
        byte[] out = patch(orig);
        File f = new File(new File(args[1]), ENTRY);
        f.getParentFile().mkdirs();
        FileOutputStream fo = new FileOutputStream(f);
        try {
            fo.write(out);
        } finally {
            fo.close();
        }
        String s = state(out);
        System.out.println("AccessGatePatch: wrote " + f + " (" + out.length + " bytes, was " + orig.length + "), " + s);
        if (!s.equals("patched")) System.exit(1);
    }

    /** "original" | "patched" | "unknown (...)" for both methods together */
    static String state(byte[] b) {
        int orig = 0, patched = 0;
        StringBuilder why = new StringBuilder();
        for (int i = 0; i < METHODS.length; i++) {
            int[] loc = find(b, METHODS[i][0], METHODS[i][1]);
            if (loc == null) {
                why.append(" no ").append(METHODS[i][0]);
                continue;
            }
            if (callsTarget(b, loc, METHODS[i][2], METHODS[i][3])) patched++;
            else orig++;
        }
        if (why.length() > 0) return "unknown (" + why.toString().trim() + ")";
        if (patched == METHODS.length) return "patched";
        if (orig == METHODS.length) return "original";
        return "unknown (" + patched + " of " + METHODS.length + " patched)";
    }

    /** {attrStart, attrEnd, codeStart, codeLen, cpEnd, cpCount} of the Code attribute of a method, or null */
    static int[] find(byte[] b, String name, String desc) {
        GankPatch.Result base = GankPatch.analyse(b);
        Object[] cp = base.cp;
        int p = base.cpEnd + 6;
        p += 2 + 2 * GankPatch.u2(b, p);
        int fields = GankPatch.u2(b, p);
        p += 2;
        for (int i = 0; i < fields; i++) p = GankPatch.skipMember(b, p);
        int methods = GankPatch.u2(b, p);
        p += 2;
        for (int i = 0; i < methods; i++) {
            String n = (String) cp[GankPatch.u2(b, p + 2)], d = (String) cp[GankPatch.u2(b, p + 4)];
            int ac = GankPatch.u2(b, p + 6);
            int q = p + 8;
            for (int a = 0; a < ac; a++) {
                String an = (String) cp[GankPatch.u2(b, q)];
                int len = (int) GankPatch.u4(b, q + 2);
                if ("Code".equals(an) && name.equals(n) && desc.equals(d)) {
                    return new int[] {q, q + 6 + len, q + 14, (int) GankPatch.u4(b, q + 10), base.cpEnd, base.cpCount};
                }
                q += 6 + len;
            }
            p = q;
        }
        return null;
    }

    static boolean callsTarget(byte[] b, int[] loc, String tName, String tDesc) {
        Object[] cp = GankPatch.analyse(b).cp;
        for (int i = loc[2]; i + 2 < loc[2] + loc[3]; i++) {
            if ((b[i] & 0xff) == 0xB8 && CityRightsPatch.isRef(cp, GankPatch.u2(b, i + 1), 10, TARGET_CLASS, tName, tDesc)) return true;
        }
        return false;
    }

    static byte[] patch(byte[] in) throws IOException {
        String s = state(in);
        if (s.equals("patched")) return in;
        if (!s.equals("original")) throw new IllegalStateException("SFPlayerAccessLevelType is not the expected code: " + s);
        byte[] b = in;
        for (int i = 0; i < METHODS.length; i++) b = replace(b, METHODS[i][0], METHODS[i][1], METHODS[i][2], METHODS[i][3]);
        return b;
    }

    static byte[] replace(byte[] b, String mName, String mDesc, String tName, String tDesc) throws IOException {
        int[] loc = find(b, mName, mDesc);
        int n = loc[5];
        int iClassName = n, iClass = n + 1, iName = n + 2, iDesc = n + 3, iNat = n + 4, iRef = n + 5;
        ByteArrayOutputStream extra = new ByteArrayOutputStream();
        DataOutputStream d = new DataOutputStream(extra);
        d.writeByte(1); d.writeUTF(TARGET_CLASS);
        d.writeByte(7); d.writeShort(iClassName);
        d.writeByte(1); d.writeUTF(tName);
        d.writeByte(1); d.writeUTF(tDesc);
        d.writeByte(12); d.writeShort(iName); d.writeShort(iDesc);
        d.writeByte(10); d.writeShort(iClass); d.writeShort(iNat);
        d.flush();
        byte[] add = extra.toByteArray();
        byte[] code = {0x2A, 0x2B, (byte) 0xB8, (byte) (iRef >> 8), (byte) iRef, (byte) 0xAC};   // aload_0 aload_1 invokestatic ireturn
        ByteArrayOutputStream ca = new ByteArrayOutputStream();
        DataOutputStream c = new DataOutputStream(ca);
        c.writeShort(GankPatch.u2(b, loc[0]));   // "Code" name index
        c.writeInt(2 + 2 + 4 + code.length + 2 + 2);
        c.writeShort(2);                          // max_stack
        c.writeShort(2);                          // max_locals: this, the message
        c.writeInt(code.length);
        c.write(code);
        c.writeShort(0);                          // exception table
        c.writeShort(0);                          // attributes
        c.flush();
        byte[] newAttr = ca.toByteArray();
        ByteArrayOutputStream out = new ByteArrayOutputStream(b.length + add.length + newAttr.length);
        out.write(b, 0, loc[4]);
        out.write(add);
        out.write(b, loc[4], loc[0] - loc[4]);
        out.write(newAttr);
        out.write(b, loc[1], b.length - loc[1]);
        byte[] o = out.toByteArray();
        int newCount = n + 6;
        o[8] = (byte) (newCount >> 8);
        o[9] = (byte) newCount;
        return o;
    }
}
