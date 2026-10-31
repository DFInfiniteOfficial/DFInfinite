package dfhost.quests;

import java.lang.reflect.Field;
import java.util.HashSet;
import java.util.Set;

import dfhost.HostBridge;
import dfhost.frontend.Guid;
import spenefett.gamelogic.message.SFMessageBase;
import spenefett.util.SFGUID;

/**
 * [quest chains 2026-10-22] TEST ONLY main for a GameLogic host: runs dfhost.Main unchanged and, once NativeServices has
 * installed its HostBridge observer, wraps it with a read-only tap that writes every quest message the GL's Java
 * sends (PSO <-> vendor quest server, both on the GL) to the host log as one line:
 * <pre>quest-tap: out 10243 kqp src=(300,15067,11386) dst=(300,50000,10409) csA=1 csy=(300,8,123) aaC=(...)</pre>
 * dfhost.quests.QuestChainWalk reads these lines to learn what the real client never needs to know: the active
 * complex quest's GUID (10244 cuu ComplexQuestGUID), the kill targets the vendor registered at the PSO (10248 bhn
 * type 1) and the turn-in / talk target (10243 kqp type 1 aaC). Nothing here changes behaviour; the live stacks
 * never use this main class.
 */
public final class QuestTapMain {
    /** java message ids of the quest flow (fqt constants / proxy catalog). */
    static final Set<Integer> IDS = new HashSet<Integer>();
    static {
        int[] ids = {10241, 10242, 10243, 10244, 10245, 10246, 10247, 10248, 10249, 10253, 10255, 10257, 10266, 10267,
                     7964, 9222, 9223, 11785, 11786, 11787, 11788, 3593};
        for (int i : ids) IDS.add(i);
    }
    private static int lines;
    private static final int MAX = Integer.getInteger("dfhost.questTapLines", 20000);

    private QuestTapMain() {
    }

    public static void main(String[] args) throws Exception {
        Thread t = new Thread("quest-tap-installer") {
            @Override public void run() {
                long end = System.currentTimeMillis() + 120000;
                while (HostBridge.observer == null && System.currentTimeMillis() < end) {
                    try { Thread.sleep(50); } catch (InterruptedException e) { return; }
                }
                final HostBridge.Observer inner = HostBridge.observer;
                HostBridge.observer = new HostBridge.Observer() {
                    public void onDelivered(Object o) { tap("in", o); if (inner != null) inner.onDelivered(o); }
                    public void onSent(Object o) { tap("out", o); if (inner != null) inner.onSent(o); }
                    public void onMCPosUpdate(long d, int c, float x, float y, float z) { if (inner != null) inner.onMCPosUpdate(d, c, x, y, z); }
                    public void onRemoteMove(long g, float x, float y, float z, float a, float b, float c, float w) { if (inner != null) inner.onRemoteMove(g, x, y, z, a, b, c, w); }
                    public void onRemoteState(long g, byte[] p) { if (inner != null) inner.onRemoteState(g, p); }
                };
                HostBridge.hostLog("quest-tap: installed (wrapping " + (inner == null ? "no observer" : inner.getClass().getName()) + ")");
            }
        };
        t.setDaemon(true);
        t.start();
        Thread st = new Thread("quest-state-dumper") {
            @Override public void run() {
                String last = "";
                while (true) {
                    try { Thread.sleep(500); } catch (InterruptedException e) { return; }
                    try {
                        String now = stateLines();
                        if (!now.equals(last)) {
                            for (String l : now.split("\n")) if (l.length() > 0) HostBridge.hostLog(l);
                            last = now;
                        }
                    } catch (Throwable e) {
                        // the object spaces are not up yet, or a map changed under us: try again
                    }
                }
            }
        };
        st.setDaemon(true);
        st.start();
        dfhost.Main.main(args);
    }

    /**
     * One line per persistent session object (jis) with quests: the SFQuestPersistentInfo (fiu) maps the GL keeps for the
     * character - gew active complex quest GUID -> quest id, gev complex GUID -> vendor quest server, geu talk / turn-in
     * target -> (complex GUID, vendor), gey kill target resource type -> (complex GUID, vendor). Read only.
     */
    static String stateLines() throws Exception {
        Object mgrs = Class.forName("jtq").getMethod("bUz").invoke(null);
        java.util.Map<?, ?> modules = (java.util.Map<?, ?>) get(mgrs, "jQB");
        Object osm = modules.get(Class.forName("jtq").getField("jQv").get(null));
        if (osm == null) {
            Object olm = modules.get(Class.forName("jtq").getField("jQs").get(null));
            if (olm != null) osm = get(olm, "gcl");
        }
        if (osm == null) return "";
        StringBuilder sb = new StringBuilder();
        for (Object guv : new java.util.ArrayList<Object>(((java.util.Map<?, ?>) get(osm, "aFv")).values())) {
            java.util.Map<?, ?> objs = (java.util.Map<?, ?>) get(guv, "hJm");
            for (Object o : new java.util.ArrayList<Object>(objs.values())) {
                if (!"jis".equals(o.getClass().getName())) continue;
                Object fiu = get(o, "jBP");
                java.util.Map<?, ?> gew = (java.util.Map<?, ?>) get(fiu, "gew");
                Object pso = o.getClass().getMethod("getGUID").invoke(o);
                Object chr = o.getClass().getMethod("cD").invoke(o);
                sb.append("quest-state: pso=").append(fmt(pso)).append(" char=").append(fmt(chr))
                  .append(" active=").append(map(gew)).append(" vendors=").append(map((java.util.Map<?, ?>) get(fiu, "gev")))
                  .append(" talk=").append(map((java.util.Map<?, ?>) get(fiu, "geu")))
                  .append(" kill=").append(map((java.util.Map<?, ?>) get(fiu, "gey")))
                  // [quest targets 2026-10-23] use-skill registrations (fiu.gez): skill type -> target resource @ complex quest GUID
                  .append(" skill=").append(map((java.util.Map<?, ?>) get(fiu, "gez"))).append('\n');
            }
        }
        return sb.toString();
    }

    private static Object get(Object o, String field) throws Exception {
        for (Class<?> c = o.getClass(); c != null; c = c.getSuperclass()) {
            try {
                Field f = c.getDeclaredField(field);
                f.setAccessible(true);
                return f.get(o);
            } catch (NoSuchFieldException e) {
                // try the superclass
            }
        }
        throw new NoSuchFieldException(field);
    }

    private static String map(java.util.Map<?, ?> m) {
        StringBuilder sb = new StringBuilder("{");
        for (java.util.Map.Entry<?, ?> e : new java.util.ArrayList<java.util.Map.Entry<?, ?>>(
                new java.util.LinkedHashMap<Object, Object>(m).entrySet())) {
            if (sb.length() > 1) sb.append(';');
            sb.append(fmt(e.getKey())).append('=').append(val(e.getValue()));
        }
        return sb.append('}').toString();
    }

    private static String val(Object v) {
        if (v instanceof java.util.Collection) {
            StringBuilder sb = new StringBuilder();
            for (Object x : (java.util.Collection<?>) v) sb.append(sb.length() == 0 ? "" : "|").append(val(x));
            return sb.toString();
        }
        if (v != null && ("gms".equals(v.getClass().getName()) || "hir".equals(v.getClass().getName()))) {
            try { return fmt(get(v, "fGI")) + "@" + fmt(get(v, "fGJ")); } catch (Exception e) { return String.valueOf(v); }
        }
        return fmt(v);
    }

    static void tap(String dir, Object o) {
        if (!(o instanceof SFMessageBase) || lines >= MAX) return;
        int id;
        try { id = ((SFMessageBase) o).caC(); } catch (Throwable e) { return; }
        if (!IDS.contains(id)) return;
        StringBuilder sb = new StringBuilder("quest-tap: ").append(dir).append(' ').append(id).append(' ').append(o.getClass().getName());
        for (Class<?> c = o.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field f : c.getDeclaredFields()) {
                if (java.lang.reflect.Modifier.isStatic(f.getModifiers())) continue;
                try {
                    f.setAccessible(true);
                    sb.append(' ').append(f.getName()).append('=').append(fmt(f.get(o)));
                } catch (Throwable ignored) { }
            }
        }
        synchronized (QuestTapMain.class) { lines++; }
        HostBridge.hostLog(sb.toString());
    }

    static String fmt(Object v) {
        if (v == null) return "null";
        if (v instanceof SFGUID) return Guid.str(((SFGUID) v).getGUID());
        if (v instanceof int[]) return java.util.Arrays.toString((int[]) v).replace(" ", "");
        if (v instanceof Object[]) {
            Object[] a = (Object[]) v;
            StringBuilder sb = new StringBuilder("[");
            for (int i = 0; i < a.length && i < 20; i++) sb.append(i == 0 ? "" : ",").append(fmt(a[i]));
            return sb.append(']').toString();
        }
        String s = String.valueOf(v).replace('\n', ' ').replace('\r', ' ');
        if (s.length() > 120) s = s.substring(0, 120) + "..";
        return s.indexOf(' ') >= 0 ? "'" + s + "'" : s;
    }
}
