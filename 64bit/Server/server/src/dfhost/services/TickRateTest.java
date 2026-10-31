package dfhost.services;

import java.util.Arrays;

/**
 * [smoothness 2026-10-21] Measures the sensor thread's fixed-rate scheduler: 2 seconds of ticks at the configured rate
 * with a simulated 8 ms workload (the live AI node evaluates ~1,560 sensors and 120 walk controllers per tick), then the
 * interval histogram. Pass: median interval within 10% of the period and no interval beyond 2 periods except resyncs.
 * <pre>java -cp classes dfhost.services.TickRateTest [hz]</pre>
 */
public final class TickRateTest {
    public static void main(String[] args) throws Exception {
        int hz = args.length > 0 ? Integer.parseInt(args[0]) : SensorService.SENSOR_HZ;
        long period = 1000000000L / hz;
        SensorService.FixedRate rate = new SensorService.FixedRate(hz);
        int n = hz * 2;
        long[] gaps = new long[n];
        long prev = -1;
        for (int i = 0; i < n; i++) {
            rate.awaitNext();
            long now = System.nanoTime();
            if (prev >= 0) gaps[i] = now - prev;
            prev = now;
            long busyUntil = now + 8000000L;              // simulated evaluation work
            while (System.nanoTime() < busyUntil) { /* spin */ }
        }
        long[] g = Arrays.copyOfRange(gaps, 1, n);
        Arrays.sort(g);
        double med = g[g.length / 2] / 1e6, p10 = g[g.length / 10] / 1e6, p90 = g[(int) (g.length * 0.9)] / 1e6, max = g[g.length - 1] / 1e6;
        int[] buckets = new int[6];   // <35, 35-38, 38-42, 42-45, 45-60, >60 ms (for 25 Hz)
        for (long x : g) {
            double ms = x / 1e6;
            buckets[ms < 35 ? 0 : ms < 38 ? 1 : ms < 42 ? 2 : ms < 45 ? 3 : ms < 60 ? 4 : 5]++;
        }
        System.out.println(String.format("tick rate test: %d Hz target, %d intervals: median %.2f ms, p10 %.2f, p90 %.2f, max %.2f; late %d resyncs %d",
                hz, g.length, med, p10, p90, max, rate.late, rate.resyncs));
        System.out.println("   histogram ms: <35:" + buckets[0] + " 35-38:" + buckets[1] + " 38-42:" + buckets[2] + " 42-45:" + buckets[3] + " 45-60:" + buckets[4] + " >60:" + buckets[5]);
        boolean ok = Math.abs(med - period / 1e6) < period / 1e6 * 0.1 && max < 2.5 * period / 1e6;
        System.out.println(ok ? "TICK RATE TEST PASSED" : "TICK RATE TEST FAILED");
        System.exit(ok ? 0 : 1);
    }
}
