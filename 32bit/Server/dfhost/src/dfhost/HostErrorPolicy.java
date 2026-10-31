package dfhost;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.HashMap;
import java.util.Map;

/**
 * [host error policy 2026-10-23, notes/host_error_policy.md] What the host does with a Throwable that escapes one game tick
 * (HostBridge.run's main loop: stub.tick, which includes the game's message dispatch, plus the relays that run beside it).
 *
 * Before: ANY exception was "FATAL in run" -> rc=3 -> the whole host (usually the GameLogic) exited. Two outages on 2026-10-22/23
 * came from single game-logic exceptions (NoClassDefFoundError kjr$1, ClassCastException in ewt during a revive).
 *
 * Now: log once with the full stack trace, count, continue with the next tick. Repeats of the same error (exception class + top
 * stack frame) are counted and summarised at most once per dfhost.errors.summarySeconds. Fatal only for
 * <ul>
 * <li>OutOfMemoryError (also InternalError / UnknownError; StackOverflowError only with dfhost.errors.fatalOnStackOverflow=true,
 *     because by the time it is caught the stack has already unwound) -> exit at once, rc 4 (the stack/systemd restarts the host);</li>
 * <li>an error storm: more than dfhost.errors.stormPerSecond (20) errors in each of dfhost.errors.stormSeconds (10) consecutive
 *     seconds -> save if possible (HostBridge), then exit, rc 5.</li>
 * </ul>
 * dfhost.errors.policy=fatal restores the old behaviour (every exception is fatal, rc 3). Never silent: every error is counted
 * and either logged in full (first time), summarised (repeats) or, past dfhost.errors.maxDistinct distinct keys, counted in an
 * "other errors" summary line.
 */
public final class HostErrorPolicy {
    public enum Verdict { CONTINUE, EXIT_FATAL, EXIT_STORM }

    /** Where lines go (HostBridge.hostLog in the host; a collector in tests). */
    public interface Sink { void log(String line); }

    public static final HostErrorPolicy INSTANCE = new HostErrorPolicy(new Sink() {
        public void log(String line) { HostBridge.hostLog(line); }
    });

    public final boolean continueOnError = !"fatal".equalsIgnoreCase(System.getProperty("dfhost.errors.policy", "continue"));
    public final int stormPerSecond = Integer.getInteger("dfhost.errors.stormPerSecond", 20);
    public final int stormSeconds = Integer.getInteger("dfhost.errors.stormSeconds", 10);
    public final int summarySeconds = Integer.getInteger("dfhost.errors.summarySeconds", 60);
    public final int maxDistinct = Integer.getInteger("dfhost.errors.maxDistinct", 200);
    public final boolean fatalOnStackOverflow = Boolean.getBoolean("dfhost.errors.fatalOnStackOverflow");

    private static final class Entry {
        String key;
        long total, sinceSummary, firstMs, lastMs;
        String sample;
    }

    private final Sink sink;
    private final Map<String, Entry> entries = new HashMap<String, Entry>();
    private long total = 0, overflowTotal = 0, overflowSince = 0;
    private long nextSummaryMs = 0;
    private long curSec = Long.MIN_VALUE, curCount = 0, stormRun = 0;
    private String fatalReason = null;

    public HostErrorPolicy(Sink sink) { this.sink = sink; }

    /** Fatal class of throwable, or null if the host should carry on. Walks the cause chain. */
    public String fatalKind(Throwable t) {
        for (int i = 0; t != null && i < 10; i++, t = t.getCause()) {
            if (t instanceof OutOfMemoryError) return "OutOfMemoryError";
            if (t instanceof InternalError) return "InternalError";
            if (t instanceof UnknownError) return "UnknownError";
            if (fatalOnStackOverflow && t instanceof StackOverflowError) return "StackOverflowError";
        }
        return null;
    }

    /** One error escaped a tick. ctx = short context (mode, tick, last message batch). Logs; returns what the host must do. */
    public synchronized Verdict onError(Throwable t, String ctx, long nowMs) {
        total++;
        if (!continueOnError) {
            sink.log("FATAL (dfhost.errors.policy=fatal) " + ctx + ": " + t + "\n" + trace(t));
            fatalReason = "policy=fatal";
            return Verdict.EXIT_FATAL;
        }
        String fk = fatalKind(t);
        if (fk != null) {
            fatalReason = fk;
            // one short line only: the JVM is in trouble
            sink.log("FATAL " + fk + " " + ctx + ": " + t + " - exiting so the stack restarts the host (error " + total + ")");
            return Verdict.EXIT_FATAL;
        }
        String key = key(t);
        Entry e = entries.get(key);
        if (e == null && entries.size() >= maxDistinct) {
            overflowTotal++;
            overflowSince++;
            if (overflowTotal == 1) sink.log("ERROR #" + total + " " + ctx + ": " + t + " (more than " + maxDistinct
                    + " distinct error sites - further new ones are only counted, see the summary lines)");
        } else if (e == null) {
            e = new Entry();
            e.key = key;
            e.firstMs = nowMs;
            e.sample = String.valueOf(t);
            entries.put(key, e);
            sink.log("ERROR #" + total + " (new: " + key + ") " + ctx + " - the host keeps running; repeats are summarised every "
                    + summarySeconds + " s\n" + trace(t));
        }
        if (e != null) { e.total++; e.sinceSummary++; e.lastMs = nowMs; }
        if (nextSummaryMs == 0) nextSummaryMs = nowMs + summarySeconds * 1000L;
        if (storm(nowMs)) {
            fatalReason = "error storm";
            sink.log("FATAL error storm: more than " + stormPerSecond + " errors/s in each of the last " + stormSeconds
                    + " s (" + total + " errors in total, " + entries.size() + " distinct) " + ctx + " - saving and exiting");
            return Verdict.EXIT_STORM;
        }
        return Verdict.CONTINUE;
    }

    /** True after stormSeconds consecutive complete seconds with more than stormPerSecond errors each. */
    private boolean storm(long nowMs) {
        long sec = nowMs / 1000L;
        if (curSec == Long.MIN_VALUE) { curSec = sec; curCount = 0; }
        if (sec != curSec) {
            // the second that just ended
            if (curCount > stormPerSecond) stormRun++; else stormRun = 0;
            if (sec - curSec > 1) stormRun = 0;   // an error-free second in between
            curSec = sec;
            curCount = 0;
            if (stormRun >= stormSeconds) return true;
        }
        curCount++;
        return false;
    }

    /** Call every tick (cheap): prints the per-key summaries once per summarySeconds. */
    public synchronized void flush(long nowMs) {
        if (nextSummaryMs == 0 || nowMs < nextSummaryMs) return;
        nextSummaryMs = nowMs + summarySeconds * 1000L;
        for (Entry e : entries.values()) {
            if (e.sinceSummary == 0) continue;
            sink.log("error summary: " + e.sinceSummary + " x " + e.key + " in the last ~" + summarySeconds + " s (total " + e.total
                    + ", first " + ((nowMs - e.firstMs) / 1000L) + " s ago) " + e.sample);
            e.sinceSummary = 0;
        }
        if (overflowSince > 0) {
            sink.log("error summary: " + overflowSince + " x other errors beyond the " + maxDistinct + " tracked sites (total " + overflowTotal + ")");
            overflowSince = 0;
        }
    }

    public synchronized long total() { return total; }
    public synchronized int distinct() { return entries.size(); }
    public synchronized String fatalReason() { return fatalReason; }

    /** For the periodic "alive" line and the shutdown report. */
    public synchronized String report() {
        return "errors=" + total + " distinct=" + (entries.size() + (overflowTotal > 0 ? 1 : 0));
    }

    /** Exception class + throwing frame: the identity used for throttling. */
    static String key(Throwable t) {
        StackTraceElement[] st = t.getStackTrace();
        return t.getClass().getName() + " @ " + (st != null && st.length > 0 ? st[0].toString() : "(no stack)");
    }

    static String trace(Throwable t) {
        StringWriter sw = new StringWriter();
        PrintWriter pw = new PrintWriter(sw);
        t.printStackTrace(pw);
        pw.flush();
        return sw.toString().trim();
    }
}
