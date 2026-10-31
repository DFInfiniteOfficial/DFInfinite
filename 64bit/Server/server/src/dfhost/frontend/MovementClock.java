package dfhost.frontend;

import java.util.HashMap;
import java.util.Map;

/** Converts independently started physics clocks to the receiving client's 25 Hz timeline.
 * Initial subscription snapshots can be arbitrarily old; they must not anchor a live stream. */
final class MovementClock {
    private final int receiverStepOffset;
    MovementClock() {
        this(Boolean.getBoolean("dfhost.movementClock.normalizeReceiverStep"),
                Integer.getInteger("dfhost.movementClock.receiverStepOffset", 100).intValue());
    }
    MovementClock(boolean normalizeReceiverStep, int sensorOffset) {
        // The offset is only used (and only validated) with normalization on: the default-off legacy path must never
        // throw, whatever dfhost.movementClock.receiverStepOffset holds.
        if (normalizeReceiverStep && (sensorOffset < 0 || sensorOffset > 4096)) throw new IllegalArgumentException("receiver sensor offset");
        receiverStepOffset = normalizeReceiverStep ? sensorOffset : 0;
    }
    private int clientStep;
    private long clientNs;
    private boolean known;
    private static final class Stream { int source, target, last; int lastMapped = -1; }
    private final Map<Long, Stream> streams = new HashMap<Long, Stream>();

    synchronized void observe(int step, long ns) {
        if (step < 0) return;
        // Original ijh.aJg=100 is a reporting lead, not the receiver's playback
        // clock. Normalize only here; producer spacing and native stamps stay intact.
        step = Math.max(0, step - receiverStepOffset);
        if (known && step < clientStep) return; // delayed/reordered client sample
        clientStep = step; clientNs = ns; known = true;
    }

    private int estimate(long ns) {
        return known ? clientStep + (int)(Math.max(0L, ns - clientNs) / 40000000L) : 0;
    }

    synchronized int snapshot(long destination, long ns) {
        // A snapshot is current state, even when its cached mq was produced minutes ago.
        streams.remove(destination);
        return Math.max(0, estimate(ns) - 2);
    }

    synchronized int live(long destination, int step, long ns) {
        if (!known) return 0; // never seed the native buffer with another process's uptime
        Stream s = streams.get(destination);
        if (s == null || step < s.last) {
            Stream old = s;
            s = new Stream(); s.source = step; s.target = Math.max(0, estimate(ns) - 2);
            if (old != null) s.lastMapped = old.lastMapped;   // the client step sequence continues across a producer restart
            streams.put(destination, s);
        }
        int previous = s.last;
        s.last = step;
        int mapped = s.target + step - s.source;
        int current = estimate(ns);
        // A client may pause/stall independently of the AI. Do not accumulate a future
        // playback queue or keep replaying samples several seconds behind its clock.
        if (mapped > current || mapped < current - 10) {
            s.source = step; s.target = Math.max(0, current - 2); mapped = s.target;
        }
        // [smoothness 2026-10-21] a new sample (source step advanced) must never share a client step with the previous
        // one - the client keys its interpolation on the step; the identical sample (same source step) keeps its mapping.
        if (step != previous && s.lastMapped >= 0 && mapped <= s.lastMapped && s.lastMapped + 1 <= current) mapped = s.lastMapped + 1;
        s.lastMapped = mapped;
        return mapped;
    }

    synchronized void remove(long destination) { streams.remove(destination); }
}
