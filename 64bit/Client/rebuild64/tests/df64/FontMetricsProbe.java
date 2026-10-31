package df64;
import spenefett.util.SFSize;
import spenefett.util.jni.SFJNIUtils;

/** Deterministic measurements for comparison to the copied original x86 DLL. */
public final class FontMetricsProbe {
    static String size(SFSize s) { return s == null ? "null" : s.W + "x" + s.H; }
    public static void main(String[] args) {
        SFJNIUtils u = SFJNIUtils.lsb;
        String[] fonts = {"Arial", "Times New Roman", "Tahoma"};
        String[] texts = {"Darkfall Infinite", "", "A&B", "Line one\nLine two", "\u00c9lf \u03a9 \u4e16\u754c"};
        int id = 0;
        for (String f : fonts) for (int pt : new int[] {10, 12, 18}) for (String s : texts) {
            System.out.println("METRIC " + id++ + " " + size(u.getSinglelineTextSize(f, pt, 400, false, s)));
            System.out.println("METRIC " + id++ + " " + size(u.getSinglelineTextSize(f, pt, 700, true, s)));
            System.out.println("METRIC " + id++ + " " + size(u.getMultilineTextSize(f, pt, 400, false, s, 70, 0x410)));
        }
    }
}
