package dfhost.tools;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;

/**
 * [city build rights 2026-10-23, notes/holdings_impl.md 9] Binary patch of the game class kfi (SFCityServer, server side).
 * kfi does not recompile from the decompile (30-44 javac errors), so like GankPatch this edits the jar's bytes:
 * <ol>
 * <li>the body of {@code private boolean a(SFGUID clan, SFGUID player, SFClanAccessLevelType rank, int op)} (the game's
 *     "owner clan AND (General+ OR mayor)" test, 46 bytes, 2 stack map frames) is replaced by
 *     {@code aload_0 aload_1 aload_2 aload_3 iload 4 invokestatic DfCityRights.check(Lkfi;..;I)Z ireturn}
 *     (a new Code attribute: max_stack 5, max_locals 5, no branches so no StackMapTable);</li>
 * <li>its call sites are tagged by their int argument (iconst_1 -> another iconst, same length, same stack effect):
 *     the stone menu's BUILD_CITY test in a(fpg) 1 -> 3 (MENU) and the structure list a(auh) 1 -> 4 (LIST); the build
 *     request a(ecj) keeps 1 (BUILD) and the menu's BIND_TO_CITY keeps 2 (BIND).</li>
 * </ol>
 * Six constant-pool entries are appended; no existing index moves.
 * <pre>
 *   java -cp classes;test1048.jar dfhost.tools.CityRightsPatch &lt;test1048.jar&gt; &lt;out dir&gt;   writes &lt;out dir&gt;/kfi.class
 *   java -cp classes dfhost.tools.CityRightsPatch --check &lt;kfi.class&gt;                         exit 0 = patched
 * </pre>
 * Rerun after a wipe of Source/server_host/classes (javac never writes kfi.class).
 */
public final class CityRightsPatch {
    static final String CLASS = "kfi";
    static final String CHECK_NAME = "a";
    static final String CHECK_DESC = "(Lspenefett/util/SFGUID;Lspenefett/util/SFGUID;Lspenefett/gamelogic/framework/object/clan/SFClanAccessLevelType;I)Z";
    static final String TARGET_CLASS = "DfCityRights", TARGET_NAME = "check",
            TARGET_DESC = "(Lkfi;Lspenefett/util/SFGUID;Lspenefett/util/SFGUID;Lspenefett/gamelogic/framework/object/clan/SFClanAccessLevelType;I)Z";
    static final String ORIGINAL_CALL = "canPerformCityOperation";
    static final int OP_MENU = 3, OP_LIST = 4;

    public static void main(String[] args) throws Exception {
        if (args.length == 2 && args[0].equals("--check")) {
            Info r = analyse(GankPatch.readFile(new File(args[1])));
            System.out.println("CityRightsPatch check " + args[1] + ": " + r.state);
            System.exit(r.state.equals("patched") ? 0 : 1);
        }
        if (args.length != 2) {
            System.err.println("usage: CityRightsPatch <test1048.jar> <out dir> | --check <kfi.class>");
            System.exit(2);
        }
        byte[] orig = GankPatch.readFromJar(new File(args[0]), CLASS + ".class");
        byte[] out = patch(orig);
        File dir = new File(args[1]);
        dir.mkdirs();
        File f = new File(dir, CLASS + ".class");
        FileOutputStream fo = new FileOutputStream(f);
        try {
            fo.write(out);
        } finally {
            fo.close();
        }
        Info r = analyse(out);
        System.out.println("CityRightsPatch: wrote " + f + " (" + out.length + " bytes, was " + orig.length + "), " + r.state);
        if (!r.state.equals("patched")) System.exit(1);
    }

    static final class Info {
        String state = "?";
        Object[] cp;
        int cpCount, cpEnd;
        int checkAttrStart = -1, checkAttrEnd, checkCodeStart, checkCodeLen;   // the Code attribute of kfi.a(..)Z
        int fpgCodeStart = -1, fpgCodeLen, auhCodeStart = -1, auhCodeLen, ecjCodeStart = -1, ecjCodeLen;
        int checkRef = -1;          // Methodref index of kfi.a(..)Z
        int[] fpgSites = new int[0], auhSites = new int[0], ecjSites = new int[0];   // absolute offsets of the iconst before invokespecial
    }

    static Info analyse(byte[] b) {
        Info r = new Info();
        GankPatch.Result base = GankPatch.analyse(b);   // constant pool parse (strings + refs), the hnd parts stay unused
        r.cp = base.cp;
        r.cpCount = base.cpCount;
        r.cpEnd = base.cpEnd;
        Object[] cp = r.cp;
        for (int i = 1; i < cp.length; i++) {
            if (isRef(cp, i, 10, CLASS, CHECK_NAME, CHECK_DESC)) r.checkRef = i;
        }
        int p = r.cpEnd + 6;
        p += 2 + 2 * GankPatch.u2(b, p);
        int fields = GankPatch.u2(b, p);
        p += 2;
        for (int i = 0; i < fields; i++) p = GankPatch.skipMember(b, p);
        int methods = GankPatch.u2(b, p);
        p += 2;
        for (int i = 0; i < methods; i++) {
            String name = (String) cp[GankPatch.u2(b, p + 2)], desc = (String) cp[GankPatch.u2(b, p + 4)];
            int ac = GankPatch.u2(b, p + 6);
            int q = p + 8;
            for (int a = 0; a < ac; a++) {
                String an = (String) cp[GankPatch.u2(b, q)];
                int len = (int) GankPatch.u4(b, q + 2);
                if ("Code".equals(an) && "a".equals(name)) {
                    int cs = q + 14, cl = (int) GankPatch.u4(b, q + 10);
                    if (CHECK_DESC.equals(desc)) { r.checkAttrStart = q; r.checkAttrEnd = q + 6 + len; r.checkCodeStart = cs; r.checkCodeLen = cl; }
                    else if ("(Lfpg;)V".equals(desc)) { r.fpgCodeStart = cs; r.fpgCodeLen = cl; }
                    else if ("(Lauh;)V".equals(desc)) { r.auhCodeStart = cs; r.auhCodeLen = cl; }
                    else if ("(Lecj;)V".equals(desc)) { r.ecjCodeStart = cs; r.ecjCodeLen = cl; }
                }
                q += 6 + len;
            }
            p = q;
        }
        if (r.checkAttrStart < 0 || r.checkRef < 0 || r.fpgCodeStart < 0 || r.auhCodeStart < 0 || r.ecjCodeStart < 0) {
            r.state = "unknown (kfi.a / call sites not found)";
            return r;
        }
        r.fpgSites = sites(b, r.fpgCodeStart, r.fpgCodeLen, r.checkRef);
        r.auhSites = sites(b, r.auhCodeStart, r.auhCodeLen, r.checkRef);
        r.ecjSites = sites(b, r.ecjCodeStart, r.ecjCodeLen, r.checkRef);
        boolean callsOriginal = false, callsTarget = false;
        for (int i = r.checkCodeStart; i + 2 < r.checkCodeStart + r.checkCodeLen; i++) {
            int op = b[i] & 0xff;
            if (op == 0xB6 && isNamed(cp, GankPatch.u2(b, i + 1), ORIGINAL_CALL)) callsOriginal = true;
            if (op == 0xB8 && isRef(cp, GankPatch.u2(b, i + 1), 10, TARGET_CLASS, TARGET_NAME, TARGET_DESC)) callsTarget = true;
        }
        String fpgArgs = args(b, r.fpgSites), auhArgs = args(b, r.auhSites), ecjArgs = args(b, r.ecjSites);
        String sitesDesc = "fpg " + fpgArgs + ", auh " + auhArgs + ", ecj " + ecjArgs;
        if (callsOriginal && !callsTarget && fpgArgs.equals("[1,2]") && auhArgs.equals("[1]") && ecjArgs.equals("[1]")) r.state = "original";
        else if (callsTarget && !callsOriginal && fpgArgs.equals("[" + OP_MENU + ",2]") && auhArgs.equals("[" + OP_LIST + "]") && ecjArgs.equals("[1]")) r.state = "patched";
        else r.state = "unknown (body original=" + callsOriginal + " target=" + callsTarget + "; " + sitesDesc + ")";
        return r;
    }

    /** offsets of "iconst_n ; invokespecial #checkRef" in a code range */
    static int[] sites(byte[] b, int start, int len, int ref) {
        int[] tmp = new int[8];
        int n = 0;
        for (int i = start; i + 3 < start + len; i++) {
            int op = b[i] & 0xff;
            if (op >= 0x03 && op <= 0x08 && (b[i + 1] & 0xff) == 0xB7 && GankPatch.u2(b, i + 2) == ref && n < tmp.length) tmp[n++] = i;
        }
        int[] out = new int[n];
        System.arraycopy(tmp, 0, out, 0, n);
        return out;
    }

    static String args(byte[] b, int[] sites) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < sites.length; i++) sb.append(i > 0 ? "," : "").append((b[sites[i]] & 0xff) - 0x03);
        return sb.append(']').toString();
    }

    static boolean isNamed(Object[] cp, int idx, String name) {
        if (idx <= 0 || idx >= cp.length || !(cp[idx] instanceof int[])) return false;
        int[] m = (int[]) cp[idx];
        if (m[0] != 10 || !(cp[m[2]] instanceof int[])) return false;
        return name.equals(cp[((int[]) cp[m[2]])[1]]);
    }

    static boolean isRef(Object[] cp, int idx, int tag, String cls, String name, String desc) {
        if (idx <= 0 || idx >= cp.length || !(cp[idx] instanceof int[])) return false;
        int[] m = (int[]) cp[idx];
        if (m[0] != tag || !(cp[m[1]] instanceof int[]) || !(cp[m[2]] instanceof int[])) return false;
        int[] cl = (int[]) cp[m[1]], nt = (int[]) cp[m[2]];
        return cls.equals(cp[cl[1]]) && name.equals(cp[nt[1]]) && desc.equals(cp[nt[2]]);
    }

    static byte[] patch(byte[] in) throws IOException {
        Info r = analyse(in);
        if (r.state.equals("patched")) return in;
        if (!r.state.equals("original")) throw new IllegalStateException("kfi is not the expected code: " + r.state);
        byte[] b = in.clone();
        b[r.fpgSites[0]] = (byte) (0x03 + OP_MENU);   // iconst_3: BUILD_CITY menu entry = MENU
        b[r.auhSites[0]] = (byte) (0x03 + OP_LIST);   // iconst_4: structure list = LIST
        int n = r.cpCount;
        int iClassName = n, iClass = n + 1, iName = n + 2, iDesc = n + 3, iNat = n + 4, iRef = n + 5;
        ByteArrayOutputStream extra = new ByteArrayOutputStream();
        DataOutputStream d = new DataOutputStream(extra);
        d.writeByte(1); d.writeUTF(TARGET_CLASS);
        d.writeByte(7); d.writeShort(iClassName);
        d.writeByte(1); d.writeUTF(TARGET_NAME);
        d.writeByte(1); d.writeUTF(TARGET_DESC);
        d.writeByte(12); d.writeShort(iName); d.writeShort(iDesc);
        d.writeByte(10); d.writeShort(iClass); d.writeShort(iNat);
        d.flush();
        byte[] add = extra.toByteArray();
        // the new Code attribute of kfi.a(..)Z
        byte[] code = {0x2A, 0x2B, 0x2C, 0x2D, 0x15, 0x04, (byte) 0xB8, (byte) (iRef >> 8), (byte) iRef, (byte) 0xAC};
        ByteArrayOutputStream ca = new ByteArrayOutputStream();
        DataOutputStream c = new DataOutputStream(ca);
        c.writeShort(GankPatch.u2(b, r.checkAttrStart));   // "Code" name index
        c.writeInt(2 + 2 + 4 + code.length + 2 + 2);
        c.writeShort(5);                                    // max_stack
        c.writeShort(5);                                    // max_locals: this, clan, player, rank, op
        c.writeInt(code.length);
        c.write(code);
        c.writeShort(0);                                    // exception table
        c.writeShort(0);                                    // attributes (no LineNumberTable / StackMapTable)
        c.flush();
        byte[] newAttr = ca.toByteArray();
        ByteArrayOutputStream out = new ByteArrayOutputStream(b.length + add.length + newAttr.length);
        out.write(b, 0, r.cpEnd);
        out.write(add);
        out.write(b, r.cpEnd, r.checkAttrStart - r.cpEnd);
        out.write(newAttr);
        out.write(b, r.checkAttrEnd, b.length - r.checkAttrEnd);
        byte[] o = out.toByteArray();
        int newCount = n + 6;
        o[8] = (byte) (newCount >> 8);
        o[9] = (byte) newCount;
        return o;
    }
}
