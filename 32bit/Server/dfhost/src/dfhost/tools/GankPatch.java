package dfhost.tools;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * [gank timer 2026-10-22, notes/gank_mode.md] Binary patch of the game class hnd (SFSessionObjectPlayer, server side):
 * the release delay of the knocked-down state. hnd cannot be recompiled from the decompile (a member literally named
 * "if"), so this rewrites four bytes of hnd.D(D)V:
 * <pre>
 *   98: ldc2_w #(Double 30.0)   ; dadd            (hui = TotalTime + 30.0)
 *   98: dload_1 ; invokestatic DfGank.releaseAt(DD)D   (hui = DfGank.releaseAt(TotalTime, gankDuration))
 * </pre>
 * Same length, same stack effect (TotalTime on the stack -> one double), no branch target inside, so the
 * StackMapTable stays valid. Six constant-pool entries are appended (Utf8/Class DfGank, Utf8 releaseAt, Utf8 (DD)D,
 * NameAndType, Methodref); existing indexes do not move.
 *
 *   java -cp classes;test1048.jar dfhost.tools.GankPatch <test1048.jar> <out dir>     writes <out dir>/hnd.class
 *   java -cp classes dfhost.tools.GankPatch --check <hnd.class>                          exit 0 = patched
 */
public final class GankPatch {
    static final String CLASS = "hnd";
    static final String METHOD = "D", DESC = "(D)V";
    static final String TARGET_CLASS = "DfGank", TARGET_NAME = "releaseAt", TARGET_DESC = "(DD)D";

    public static void main(String[] args) throws Exception {
        if (args.length == 2 && args[0].equals("--check")) {
            byte[] b = readFile(new File(args[1]));
            Result r = analyse(b);
            System.out.println("GankPatch check " + args[1] + ": " + r.state);
            System.exit(r.state.equals("patched") ? 0 : 1);
        }
        if (args.length != 2) {
            System.err.println("usage: GankPatch <test1048.jar> <out dir> | --check <hnd.class>");
            System.exit(2);
        }
        byte[] orig = readFromJar(new File(args[0]), CLASS + ".class");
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
        Result r = analyse(out);
        System.out.println("GankPatch: wrote " + f + " (" + out.length + " bytes, was " + orig.length + "), " + r.state);
        if (!r.state.equals("patched")) System.exit(1);
    }

    // ---- class file model (only what is needed) ---------------------------------------------------------------------

    static final class Result {
        String state = "?";      // original | patched | unknown
        int codeStart = -1;      // absolute offset of the code bytes of hnd.D(D)V
        int codeLen;
        int site = -1;           // absolute offset of the 4 patched / to-be-patched bytes
        int cpCount;
        int cpEnd;               // absolute offset just after the constant pool
        Object[] cp;             // String for Utf8, Double, int[] {tag, a, b} for refs
    }

    static Result analyse(byte[] b) {
        Result r = new Result();
        if (u4(b, 0) != 0xCAFEBABEL) throw new IllegalArgumentException("not a class file");
        int n = u2(b, 8);
        r.cpCount = n;
        Object[] cp = new Object[n];
        int p = 10;
        for (int i = 1; i < n; i++) {
            int tag = b[p] & 0xff;
            switch (tag) {
                case 1: { int len = u2(b, p + 1); cp[i] = utf(b, p + 3, len); p += 3 + len; break; }
                case 3: case 4: p += 5; break;
                case 5: p += 9; i++; break;
                case 6: cp[i] = Double.longBitsToDouble(((long)u4(b, p + 1) << 32) | u4(b, p + 5)); p += 9; i++; break;
                case 7: case 8: case 16: cp[i] = new int[] {tag, u2(b, p + 1), 0}; p += 3; break;
                case 9: case 10: case 11: case 12: case 18: cp[i] = new int[] {tag, u2(b, p + 1), u2(b, p + 3)}; p += 5; break;
                case 15: p += 4; break;
                default: throw new IllegalArgumentException("constant pool tag " + tag + " at " + p);
            }
        }
        r.cp = cp;
        r.cpEnd = p;
        p += 6;                                   // access, this, super
        p += 2 + 2 * u2(b, p);                    // interfaces
        int fields = u2(b, p); p += 2;
        for (int i = 0; i < fields; i++) p = skipMember(b, p);
        int methods = u2(b, p); p += 2;
        for (int i = 0; i < methods; i++) {
            String name = (String)cp[u2(b, p + 2)], desc = (String)cp[u2(b, p + 4)];
            int ac = u2(b, p + 6);
            int q = p + 8;
            for (int a = 0; a < ac; a++) {
                String an = (String)cp[u2(b, q)];
                int len = (int)u4(b, q + 2);
                if (METHOD.equals(name) && DESC.equals(desc) && "Code".equals(an)) {
                    r.codeLen = (int)u4(b, q + 10);
                    r.codeStart = q + 14;
                }
                q += 6 + len;
            }
            p = q;
        }
        if (r.codeStart < 0) { r.state = "unknown (no " + METHOD + DESC + ")"; return r; }
        int origSites = 0, patchedSites = 0;
        for (int i = r.codeStart; i + 3 < r.codeStart + r.codeLen; i++) {
            int op = b[i] & 0xff;
            if (op == 0x14 && (b[i + 3] & 0xff) == 0x63) {                // ldc2_w idx ; dadd
                Object c = cp[u2(b, i + 1)];
                if (c instanceof Double && ((Double)c).doubleValue() == 30.0) { origSites++; r.site = i; }
            } else if (op == 0x27 && (b[i + 1] & 0xff) == 0xB8) {         // dload_1 ; invokestatic idx
                if (isTargetRef(cp, u2(b, i + 2))) { patchedSites++; r.site = i; }
            }
        }
        if (origSites == 1 && patchedSites == 0) r.state = "original";
        else if (origSites == 0 && patchedSites == 1) r.state = "patched";
        else r.state = "unknown (" + origSites + " original / " + patchedSites + " patched sites)";
        return r;
    }

    static boolean isTargetRef(Object[] cp, int idx) {
        if (idx <= 0 || idx >= cp.length || !(cp[idx] instanceof int[])) return false;
        int[] m = (int[])cp[idx];
        if (m[0] != 10) return false;
        int[] cl = (int[])cp[m[1]], nt = (int[])cp[m[2]];
        return TARGET_CLASS.equals(cp[cl[1]]) && TARGET_NAME.equals(cp[nt[1]]) && TARGET_DESC.equals(cp[nt[2]]);
    }

    static byte[] patch(byte[] b) throws IOException {
        Result r = analyse(b);
        if (r.state.equals("patched")) return b;
        if (!r.state.equals("original")) throw new IllegalStateException("hnd.D(D)V is not the expected code: " + r.state);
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
        byte[] out = new byte[b.length + add.length];
        System.arraycopy(b, 0, out, 0, r.cpEnd);
        System.arraycopy(add, 0, out, r.cpEnd, add.length);
        System.arraycopy(b, r.cpEnd, out, r.cpEnd + add.length, b.length - r.cpEnd);
        int newCount = n + 6;
        out[8] = (byte)(newCount >> 8); out[9] = (byte)newCount;
        int s = r.site + add.length;
        out[s] = 0x27;                          // dload_1 (the gank duration argument of D(D)V)
        out[s + 1] = (byte)0xB8;                // invokestatic
        out[s + 2] = (byte)(iRef >> 8);
        out[s + 3] = (byte)iRef;
        return out;
    }

    // ---- bytes -------------------------------------------------------------------------------------------------------

    static int skipMember(byte[] b, int p) {
        int ac = u2(b, p + 6);
        int q = p + 8;
        for (int a = 0; a < ac; a++) q += 6 + (int)u4(b, q + 2);
        return q;
    }

    static int u2(byte[] b, int p) {
        return ((b[p] & 0xff) << 8) | (b[p + 1] & 0xff);
    }

    static long u4(byte[] b, int p) {
        return ((long)(b[p] & 0xff) << 24) | ((b[p + 1] & 0xff) << 16) | ((b[p + 2] & 0xff) << 8) | (b[p + 3] & 0xff);
    }

    static String utf(byte[] b, int p, int len) {
        try {
            byte[] x = new byte[len + 2];
            x[0] = (byte)(len >> 8); x[1] = (byte)len;
            System.arraycopy(b, p, x, 2, len);
            return new java.io.DataInputStream(new java.io.ByteArrayInputStream(x)).readUTF();
        } catch (IOException e) {
            return "";
        }
    }

    static byte[] readFromJar(File jar, String entry) throws IOException {
        ZipFile z = new ZipFile(jar);
        try {
            ZipEntry e = z.getEntry(entry);
            if (e == null) throw new IOException(entry + " not in " + jar);
            return readAll(z.getInputStream(e));
        } finally {
            z.close();
        }
    }

    static byte[] readFile(File f) throws IOException {
        return readAll(new java.io.FileInputStream(f));
    }

    static byte[] readAll(InputStream in) throws IOException {
        try {
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            byte[] buf = new byte[65536];
            int k;
            while ((k = in.read(buf)) > 0) o.write(buf, 0, k);
            return o.toByteArray();
        } finally {
            in.close();
        }
    }
}
