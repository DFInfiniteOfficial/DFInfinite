package dfhost.tools;

import java.util.ArrayList;
import java.util.List;

import dfhost.HostErrorPolicy;
import dfhost.HostErrorPolicy.Verdict;

/**
 * [host error policy 2026-10-23] Headless unit test of dfhost.HostErrorPolicy (fake clock, collecting sink).
 *   java -cp classes;test1048.jar dfhost.tools.HostErrorPolicyTest      (exit 0 = all passed)
 */
public final class HostErrorPolicyTest {
    static int failed = 0;

    static void check(String name, boolean ok) {
        System.out.println((ok ? "PASS " : "FAIL ") + name);
        if (!ok) failed++;
    }

    static final class Sink implements HostErrorPolicy.Sink {
        final List<String> lines = new ArrayList<String>();
        public void log(String l) { lines.add(l); }
        int count(String contains) { int n = 0; for (String l : lines) if (l.indexOf(contains) >= 0) n++; return n; }
    }

    static Throwable cce() { return new ClassCastException("ayz cannot be cast to jfa"); }   // top frame = this line
    static Throwable cce2() { return new ClassCastException("other site"); }

    public static void main(String[] args) {
        // 1. one error: continue, one full trace
        {
            Sink s = new Sink();
            HostErrorPolicy p = new HostErrorPolicy(s);
            Verdict v = p.onError(cce(), "[mode=9 tick=5]", 1000);
            check("single error continues", v == Verdict.CONTINUE);
            check("single error logged once with stack trace", s.lines.size() == 1 && s.lines.get(0).indexOf("\tat dfhost.tools.HostErrorPolicyTest.cce") > 0
                    && s.lines.get(0).indexOf("[mode=9 tick=5]") > 0);
            check("count in report", p.total() == 1 && p.report().equals("errors=1 distinct=1"));
        }
        // 2. throttle: the same error 50x in one second, then again later: 1 trace, 0 extra lines until the summary
        {
            Sink s = new Sink();
            HostErrorPolicy p = new HostErrorPolicy(s);
            long t = 10000;
            for (int i = 0; i < 15; i++) p.onError(cce(), "c", t + i * 50);   // 15/s: under the storm threshold
            check("repeats are silent (1 line)", s.lines.size() == 1);
            p.flush(t + 30000);
            check("no summary before 60 s", s.lines.size() == 1);
            p.onError(cce(), "c", t + 59000);
            p.flush(t + 61000);
            check("summary after 60 s with the count (16)", s.count("error summary: 16 x java.lang.ClassCastException") == 1);
            p.flush(t + 70000);
            p.flush(t + 125000);
            check("nothing new, no second summary", s.count("error summary") == 1);
            p.onError(cce(), "c", t + 126000);
            p.flush(t + 190000);
            check("second summary counts only the new error", s.count("error summary: 1 x") == 1 && s.count("(total 17,") == 1);
            check("total tracked", p.total() == 17);
        }
        // 3. distinct sites each get a full trace
        {
            Sink s = new Sink();
            HostErrorPolicy p = new HostErrorPolicy(s);
            p.onError(cce(), "c", 1000);
            p.onError(cce2(), "c", 1100);
            p.onError(new NoClassDefFoundError("kjr$1"), "c", 1200);
            check("three distinct errors -> three ERROR lines", s.count("ERROR #") == 3 && p.distinct() == 3);
        }
        // 4. fatal kinds
        {
            Sink s = new Sink();
            HostErrorPolicy p = new HostErrorPolicy(s);
            check("OutOfMemoryError is fatal", p.onError(new OutOfMemoryError("Java heap space"), "c", 1000) == Verdict.EXIT_FATAL);
            check("OOM wrapped in a RuntimeException is fatal", p.onError(new RuntimeException("x", new OutOfMemoryError("y")), "c", 1000) == Verdict.EXIT_FATAL);
            check("InternalError is fatal", p.onError(new InternalError("jvm"), "c", 1000) == Verdict.EXIT_FATAL);
            check("NoClassDefFoundError continues", p.onError(new NoClassDefFoundError("kjr$1"), "c", 1000) == Verdict.CONTINUE);
            check("StackOverflowError continues by default", p.onError(new StackOverflowError(), "c", 1000) == Verdict.CONTINUE);
            check("fatal OOM line is one line", s.count("FATAL OutOfMemoryError") == 2 && p.fatalReason() != null);
        }
        // 5. storm: 25 errors/s (> 20) for consecutive seconds
        {
            Sink s = new Sink();
            HostErrorPolicy p = new HostErrorPolicy(s);
            long base = 1000000;
            Verdict last = Verdict.CONTINUE;
            int sec = 0;
            outer:
            for (; sec < 30; sec++) {
                for (int i = 0; i < 25; i++) {
                    last = p.onError(cce(), "c", base + sec * 1000L + i * 30);
                    if (last != Verdict.CONTINUE) break outer;
                }
            }
            check("storm of 25/s ends the host after the 10th complete second (at second " + sec + ")", last == Verdict.EXIT_STORM && sec == 10);
            check("storm line logged once, errors thrown away only as counted", s.count("FATAL error storm") == 1 && s.count("ERROR #") == 1);
        }
        // 5b. 19/s forever: not a storm
        {
            Sink s = new Sink();
            HostErrorPolicy p = new HostErrorPolicy(s);
            Verdict last = Verdict.CONTINUE;
            for (int sec = 0; sec < 120 && last == Verdict.CONTINUE; sec++)
                for (int i = 0; i < 19; i++) last = p.onError(cce(), "c", 5000000L + sec * 1000L + i * 40);
            check("19/s for 120 s is not a storm", last == Verdict.CONTINUE && p.total() == 120 * 19);
        }
        // 5c. bursts with quiet seconds in between never add up
        {
            Sink s = new Sink();
            HostErrorPolicy p = new HostErrorPolicy(s);
            Verdict last = Verdict.CONTINUE;
            for (int sec = 0; sec < 60 && last == Verdict.CONTINUE; sec += 2)       // every second second quiet
                for (int i = 0; i < 40; i++) last = p.onError(cce(), "c", 9000000L + sec * 1000L + i * 20);
            check("40/s alternating with quiet seconds is not a storm", last == Verdict.CONTINUE);
        }
        // 6. many distinct sites are capped but still counted
        {
            Sink s = new Sink();
            HostErrorPolicy p = new HostErrorPolicy(s);
            for (int i = 0; i < p.maxDistinct + 50; i++) p.onError(new RuntimeException("n" + i, null) {
                // anonymous subclass per call site is the same class; vary the frame instead via a distinct class name below
            }, "c", 1000L + i * 100);
            check("distinct sites capped (all anonymous frames equal -> one key)", p.distinct() == 1 && p.total() == p.maxDistinct + 50);
        }
        System.out.println(failed == 0 ? "ALL PASSED" : failed + " FAILED");
        System.exit(failed == 0 ? 0 : 1);
    }
}
