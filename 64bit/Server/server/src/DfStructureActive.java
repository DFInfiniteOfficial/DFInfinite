import java.util.HashMap;
import java.util.Map;

/**
 * [2026-11-01 leftovers, audit A3] jfm.mU (SFStructure.setActiveFlag) logs "Could NOT get active attribute!" without saying which
 * structure. This names it: one line per resource type (first GUID, structure class, physical object class), then a count line
 * for every 25th repeat of that type.
 */
final class DfStructureActive {
    private DfStructureActive() { }

    private static final Map<String, Integer> SEEN = new HashMap<String, Integer>();

    static void missing(Object structure, Object physical) {
        try {
            String res = name(physical);
            if (res == null) res = name(structure);
            Integer n;
            synchronized (SEEN) { n = SEEN.get(res); n = n == null ? 1 : n + 1; SEEN.put(res, n); }
            if (n == 1)
                dkh.c(3, "DfStructureActive", "no active attribute (1280): " + res + " guid " + guid(structure) + " structure " + structure.getClass().getName()
                        + " physical " + (physical == null ? "null" : physical.getClass().getName() + " " + name(physical) + " " + guid(physical)));
            else if (n % 25 == 0)
                dkh.c(3, "DfStructureActive", "no active attribute (1280): " + res + " x" + n);
        } catch (Throwable t) {
            dkh.c(3, "DfStructureActive", "naming failed: " + t);
        }
    }

    private static String name(Object o) {
        if (o == null) return null;
        try { Object r = o.getClass().getMethod("getResourceName").invoke(o); return r == null ? null : r.toString(); } catch (Throwable t) { return null; }
    }

    private static String guid(Object o) {
        if (o == null) return "-";
        try { return String.valueOf(o.getClass().getMethod("getGUID").invoke(o)); } catch (Throwable t) { return "?"; }
    }
}
