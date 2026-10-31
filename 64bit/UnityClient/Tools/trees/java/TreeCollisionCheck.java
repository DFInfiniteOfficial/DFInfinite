
import dfhost.terrain.MeshFiles;
import java.io.File;
/** Reads each .sfc with the 64-bit server's own MeshFiles.readCollision and casts 8 horizontal rays at y=h from 30 m
 *  out toward (cx, cz) at height h: prints file, flags, own tris, mean hit distance from the centre. args: file cx cz h ... */
public class TreeCollisionCheck {
    public static void main(String[] a) throws Exception {
        for (int i = 0; i + 3 < a.length; i += 4) {
            MeshFiles.Collision c = MeshFiles.readCollision(new File(a[i]));
            float cx = Float.parseFloat(a[i + 1]), cz = Float.parseFloat(a[i + 2]), hy = Float.parseFloat(a[i + 3]);
            MeshFiles.Soup s = c.own; double sum = 0; int hits = 0;
            for (int k = 0; k < 8; k++) {
                double an = Math.PI * 2 * k / 8 + 0.1, dx = -Math.cos(an), dz = -Math.sin(an);
                double ox = cx - 30 * dx, oy = hy, oz = cz - 30 * dz, best = 1e9;
                for (int t = 0; s != null && t < s.idx.length; t += 3) {
                    double[] p0 = v(s, s.idx[t]), p1 = v(s, s.idx[t + 1]), p2 = v(s, s.idx[t + 2]);
                    double[] e1 = sub(p1, p0), e2 = sub(p2, p0), d = {dx, 0, dz}, h = cross(d, e2);
                    double det = dot(e1, h); if (Math.abs(det) < 1e-12) continue;
                    double[] q = {ox - p0[0], oy - p0[1], oz - p0[2]};
                    double u = dot(q, h) / det; if (u < 0 || u > 1) continue;
                    double[] qq = cross(q, e1); double w = dot(d, qq) / det; if (w < 0 || u + w > 1) continue;
                    double tt = dot(e2, qq) / det;
                    double[] n = cross(e1, e2);
                    if (tt > 0 && tt < best && dot(n, d) < 0) best = tt;   // front face only (outward winding)
                }
                if (best < 1e9) { sum += 30 - best; hits++; }
            }
            System.out.println(a[i] + "|" + Integer.toHexString(c.flags) + "|" + (s == null ? -1 : s.tris()) + "|" + c.items.length + "|" + hits + "|" + (hits > 0 ? sum / hits : -1));
        }
    }
    static double[] v(MeshFiles.Soup s, int i) { return new double[]{s.v[3 * i], s.v[3 * i + 1], s.v[3 * i + 2]}; }
    static double[] sub(double[] a, double[] b) { return new double[]{a[0] - b[0], a[1] - b[1], a[2] - b[2]}; }
    static double dot(double[] a, double[] b) { return a[0] * b[0] + a[1] * b[1] + a[2] * b[2]; }
    static double[] cross(double[] a, double[] b) { return new double[]{a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]}; }
}
