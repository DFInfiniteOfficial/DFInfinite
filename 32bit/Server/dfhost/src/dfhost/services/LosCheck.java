package dfhost.services;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * [ai review 2026-10-23, notes/ai_review_2026-10-23.md] TEST ONLY: re-casts the 2823 line-of-sight lines a combat-tap
 * log recorded ("gmb los from [o] dir [d] len L -> BLOCKED|clear") that end near a given point (the player) against the
 * static world, and prints what each blocked line hit (object, distance, normal) and whether the line's start is inside
 * geometry (a hit within 0.3 m behind the start too).
 *   java -cp ... dfhost.services.LosCheck <log> x,y,z [max]     (cwd data/dev)
 */
public final class LosCheck {
    public static void main(String[] a) throws Exception {
        String[] p = a[1].split(",");
        float px = Float.parseFloat(p[0]), py = Float.parseFloat(p[1]), pz = Float.parseFloat(p[2]);
        int max = a.length > 2 ? Integer.parseInt(a[2]) : 60;
        Pattern P = Pattern.compile("gmb los from \\[([-\\d.E]+),([-\\d.E]+),([-\\d.E]+)\\] dir \\[([-\\d.E]+),([-\\d.E]+),([-\\d.E]+)\\] len ([\\d.]+) -> (\\w+)");
        BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(new File(a[0])), "UTF-8"));
        String line;
        int n = 0, blocked = 0, clear = 0, startInside = 0;
        java.util.Map<String, Integer> byObject = new java.util.TreeMap<String, Integer>();
        while ((line = r.readLine()) != null) {
            Matcher m = P.matcher(line);
            if (!m.find()) continue;
            float ox = Float.parseFloat(m.group(1)), oy = Float.parseFloat(m.group(2)), oz = Float.parseFloat(m.group(3));
            float dx = Float.parseFloat(m.group(4)), dy = Float.parseFloat(m.group(5)), dz = Float.parseFloat(m.group(6));
            float len = Float.parseFloat(m.group(7));
            float ex = ox + dx * len, ey = oy + dy * len, ez = oz + dz * len;
            if (Math.hypot(ex - px, ez - pz) > 2.5 || Math.abs(ey - py) > 3) continue;
            if (!"BLOCKED".equals(m.group(8))) { clear++; continue; }
            blocked++;
            dfhost.terrain.StaticWorld.Hit h = Ground.staticRay(ox, oy, oz, dx, dy, dz, len, 3000L);
            dfhost.terrain.StaticWorld.Hit back = Ground.staticRay(ox, oy, oz, -dx, -dy, -dz, 0.3f, 3000L);
            if (back != null) startInside++;
            String obj = h == null ? "(no static hit now)" : h.object;
            Integer c = byObject.get(obj); byObject.put(obj, c == null ? 1 : c + 1);
            if (n++ < max) System.out.println(String.format("from [%.1f,%.1f,%.1f] len %.1f -> %s%s", ox, oy, oz, len, h, back != null ? "  START INSIDE (" + back.object + " t=" + back.t + ")" : ""));
        }
        System.out.println("blocked " + blocked + " clear " + clear + " startInside " + startInside + " byObject " + byObject);
        System.exit(0);
    }
}
