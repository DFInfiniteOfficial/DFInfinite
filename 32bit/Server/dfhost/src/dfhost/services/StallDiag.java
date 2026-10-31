package dfhost.services;

import java.util.List;
import java.util.Map;

/**
 * [ai review 2026-10-23, item "AI start stall at 241 spawn-position answers"] TEST ONLY (-Ddfhost.stallDiag=true): every
 * 5 s for the first dfhost.stallDiag.seconds (240) of the host, one line with the request counters (hbt navmesh loads,
 * dki spawn-position tables), the HostBridge queue sizes (what the Java has not collected yet) and the age of the last
 * request; when dki has not moved for 20 s while fewer dki than hbt were answered, the stacks of the Java game threads
 * (3 dumps, 5 s apart).
 */
final class StallDiag {
    static final boolean ON = Boolean.getBoolean("dfhost.stallDiag");
    static volatile long lastRequestMs;

    static void start(final NativeServices s) {
        if (!ON) return;
        Thread t = new Thread("dfhost-stall-diag") {
            @Override public void run() {
                long t0 = System.currentTimeMillis();
                long limit = Long.getLong("dfhost.stallDiag.seconds", 240L).longValue() * 1000L;
                int lastDki = -1; long dkiSince = t0; int dumps = 0;
                while (System.currentTimeMillis() - t0 < limit) {
                    try { Thread.sleep(5000L); } catch (InterruptedException e) { return; }
                    int hbt = seen(s, "hbt"), dki = seen(s, "dki");
                    long now = System.currentTimeMillis();
                    if (dki != lastDki) { lastDki = dki; dkiSince = now; }
                    NativeServices.log(String.format("stall-diag: t=%d s hbt=%d dki=%d (unchanged %d s) total=%d lastRequest=%d ms ago | queues %s",
                            (now - t0) / 1000, hbt, dki, (now - dkiSince) / 1000, total(s), lastRequestMs == 0 ? -1 : now - lastRequestMs, queues()));
                    if (hbt > 0 && dki < hbt - 4 && now - dkiSince >= 20000L && dumps < 3) {
                        dumps++;
                        StringBuilder b = new StringBuilder("stall-diag: STALL dump " + dumps + " (dki " + dki + " of hbt " + hbt + ", unchanged " + (now - dkiSince) / 1000 + " s)");
                        for (Map.Entry<Thread, StackTraceElement[]> e : Thread.getAllStackTraces().entrySet()) {
                            Thread th = e.getKey();
                            if (th == this) continue;
                            StackTraceElement[] st = e.getValue();
                            String n = th.getName();
                            boolean game = n.equals("main") || n.contains("dfhost-tick") || n.contains("sensor") || st.length > 0 && String.valueOf(st[st.length - 1]).contains("dfhost.Main");
                            if (!game) continue;
                            b.append("\n  thread ").append(n).append(" state ").append(th.getState());
                            for (int i = 0; i < Math.min(st.length, 40); i++) b.append("\n    at ").append(st[i]);
                        }
                        NativeServices.log(b.toString());
                    }
                }
            }
        };
        t.setDaemon(true);
        t.start();
    }

    static int seen(NativeServices s, String cls) {
        synchronized (s) {
            NativeServices.Stat st = s.statIfAny(cls);
            return st == null ? 0 : st.seen;
        }
    }

    static int total(NativeServices s) { return s.totalSeen(); }

    static String queues() {
        StringBuilder b = new StringBuilder();
        for (String f : new String[] { "qMessages", "qMiddleware", "qResponses", "qOther", "qResourceResponses", "qAIResponses" }) {
            try {
                java.lang.reflect.Field fl = dfhost.HostBridge.class.getDeclaredField(f);
                fl.setAccessible(true);
                Object v = fl.get(null);
                b.append(f).append('=').append(v instanceof List ? ((List<?>) v).size() : -1).append(' ');
            } catch (Throwable e) { b.append(f).append("=? "); }
        }
        return b.toString().trim();
    }
}
