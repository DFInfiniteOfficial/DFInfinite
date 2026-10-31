package dfhost.services;

import java.util.Locale;

/**
 * [ai review 2026-10-23, notes/ai_review_2026-10-23.md] TEST ONLY: what the server walker (SensorService.walk:
 * Ground.walkStep wall rays, ground window, ledge limit) lets a monster do at a point. For each point (x,y,z args), walks
 * 1 m in 16 directions in 0.2 m steps and prints per direction: ok / wall (object, distance) / no ground / ledge, and
 * the floor under the start.
 *   java -cp ... dfhost.services.WalkCheck x,y,z [x,y,z ...]      (cwd data/dev)
 */
public final class WalkCheck {
    public static void main(String[] a) throws Exception {
        for (String s : a) {
            String[] p = s.split(",");
            float x0 = Float.parseFloat(p[0]), y0 = Float.parseFloat(p[1]), z0 = Float.parseFloat(p[2]);
            dfhost.terrain.StaticWorld w = Ground.world();
            for (int t = 0; w != null && !w.prefetchReady(x0, y0, z0, 50f) && t < 200; t++) Thread.sleep(50);
            float g0 = Ground.heightAt(x0, z0, y0 + 2f, 8f, y0 + Ground.STEP_UP);
            StringBuilder sb = new StringBuilder(String.format(Locale.ROOT, "(%.1f, %.1f, %.1f) floor %.2f:", x0, y0, z0, g0));
            int free = 0;
            for (int k = 0; k < 16; k++) {
                double ang = k * Math.PI / 8;
                float ux = (float) Math.cos(ang), uz = (float) Math.sin(ang);
                float x = x0, y = Float.isNaN(g0) ? y0 : g0, z = z0;
                String res = "ok";
                for (int i = 0; i < 5; i++) {
                    float nx = x + ux * 0.2f, nz = z + uz * 0.2f;
                    float[] f = Ground.walkStep(x, y, z, nx, nz);
                    if (f == null) {
                        dfhost.terrain.StaticWorld.Hit h = w == null ? null : w.raycast(x, y + 0.5f, z, ux, 0, uz, 1.0f, -2f, Ground.WALL_NY, 0L);
                        if (h == null && w != null) h = w.raycast(x, y + 1.4f, z, ux, 0, uz, 1.0f, -2f, Ground.WALL_NY, 0L);
                        res = String.format(Locale.ROOT, "wall@%.1f(%s)", i * 0.2f, h == null ? "?" : h.object.replace(".sfm", "")); break;
                    }
                    float gy = Ground.heightAt(f[0], f[1], y + 2f, 8f, y + Ground.STEP_UP);
                    if (Float.isNaN(gy)) { res = String.format(Locale.ROOT, "noground@%.1f", i * 0.2f); break; }
                    if (y - gy > Ground.MAX_DROP) { res = String.format(Locale.ROOT, "ledge@%.1f(-%.1f)", i * 0.2f, y - gy); break; }
                    x = f[0]; z = f[1]; y = gy;
                }
                if (res.equals("ok")) free++;
                sb.append(String.format(Locale.ROOT, " %d:%s", k * 22, res));
            }
            System.out.println(sb.append("  free ").append(free).append("/16"));
        }
        System.exit(0);
    }
}
