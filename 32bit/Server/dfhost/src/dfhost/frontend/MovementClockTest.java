package dfhost.frontend;

public final class MovementClockTest {
    static int checks;
    static void check(boolean value, String why) { if (!value) throw new AssertionError(why); checks++; }
    public static void main(String[] args) {
        MovementClock a = new MovementClock(false,100), b = new MovementClock(false,100);
        long t = 1000000000L;
        check(a.live(1, 7564, t) == 0, "unknown client clock cannot inherit server uptime");
        a.observe(4759, t); b.observe(100, t);
        check(a.snapshot(1,t) == 4757, "initial stale snapshot uses client time");
        check(a.live(1,7564,t) == 4757, "112 second clock offset removed");
        check(b.live(1,7564,t) == 98, "each client has independent timeline");
        check(a.live(1,7566,t+80000000L) == 4759, "source spacing preserved");
        check(a.live(1,7566,t+80000000L) == 4759, "duplicates do not advance clock");
        check(a.live(2,200,t+80000000L) == 4759, "different producer clocks isolated by object");
        check(a.snapshot(3,t+80000000L) == 4759, "old stopped snapshot is current state");
        check(a.live(3,9900,t+80000000L) == 4759, "snapshot did not anchor old producer time");
        a.observe(4761,t+80000000L);
        a.observe(4000,t+90000000L);
        check(a.snapshot(4,t+120000000L) == 4760, "out of order client report ignored");
        check(a.live(1,12,t+120000000L) == 4760, "producer restart reanchors");
        check(a.live(1,1012,t+160000000L) == 4761, "future playback bounded");
        check(a.live(1,1013,t+2000000000L) == 4807, "client drift does not accumulate visual lag");
        a.remove(1);
        check(a.live(1,50,t+2000000000L) == 4807, "removed object can reuse identifier");
        // [smoothness 2026-10-21] an AI producer at ~16 Hz: source steps advance by 1 or 2 per 62 ms, occasionally repeat
        // a step with a new position; the client must still see strictly increasing steps, never ahead of its clock
        MovementClock c = new MovementClock(false,100);
        long t2 = 5000000000L;
        c.observe(1000, t2);
        int[] src = { 500, 501, 503, 504, 504, 506, 507, 509, 509, 510, 512 };
        int prev = -1; boolean strictly = true, bounded = true;
        for (int i = 0; i < src.length; i++) {
            long ns = t2 + 62000000L * i;
            c.observe(1000 + (int) ((ns - t2) / 40000000L), ns);            // the client's own exx keeps its clock known
            int m = c.live(9, src[i], ns);
            if (i > 0 && src[i] != src[i - 1] && m <= prev) strictly = false;
            if (i > 0 && src[i] == src[i - 1] && m != prev) strictly = false;  // the identical sample keeps its mapping
            if (m > 1000 + (int) ((ns - t2) / 40000000L)) bounded = false;
            prev = m;
        }
        check(strictly, "irregular producer -> strictly increasing client steps (identical sample unchanged)");
        check(bounded, "client steps never ahead of the client's clock");
        // a re-anchor (producer restart) that would land on the previous client step is pushed one step forward
        MovementClock d = new MovementClock(false,100);
        d.observe(100, t2);
        int m1 = d.live(1, 50, t2);                      // -> 98
        int m2 = d.live(1, 7, t2 + 1000000L);            // restart: re-anchored to estimate-2 = 98 again -> must become 99
        check(m1 == 98 && m2 == 99, "re-anchor on the same client step is advanced by one");
        // Same stamped report, same producer, switchable legacy versus normalized receiver timeline.
        MovementClock legacy = new MovementClock(false,100), fixed = new MovementClock(true,100);
        legacy.observe(1100,t); fixed.observe(1100,t);
        check(legacy.snapshot(1,t)-1000 == 98, "legacy mode reproduces measured ~4 second future lead");
        check(fixed.snapshot(1,t)-1000 == -2, "normalized snapshot uses local physics clock minus margin");
        check(fixed.live(1,8000,t)==998, "normalized producer starts two receiver steps behind");
        check(fixed.live(1,8002,t+80000000L)==1000, "normalized producer spacing preserved");
        check(fixed.live(1,8002,t+80000000L)==1000, "normalized duplicate does not advance");
        fixed.observe(1102,t+80000000L);fixed.observe(1090,t+90000000L);
        check(fixed.snapshot(3,t+120000000L)==1001, "normalized reordered receiver report ignored");
        check(fixed.live(1,2,t+120000000L)==1001, "normalized producer restart reanchors");
        check(fixed.live(1,2002,t+160000000L)==1002, "normalized future producer jump reanchors");
        check(fixed.live(1,2003,t+2000000000L)==1048, "normalized stall recovery preserves margin");
        fixed.remove(1);check(fixed.live(1,9,t+2000000000L)==1048, "normalized removal allows reuse");
        MovementClock early = new MovementClock(true,100);
        early.observe(50,t);check(early.snapshot(1,t)==0, "early uptime clamps at zero");
        early.observe(-1,t+1000000000L);check(early.snapshot(2,t+40000000L)==0, "negative stamp ignored");
        MovementClock configured = new MovementClock(true,25);configured.observe(1025,t);
        check(configured.snapshot(1,t)==998, "configured sensor lead is removed once");
        int[] producer={500,501,503,504,504,506,507,509,509,510,512};int last=-1;
        MovementClock normalizedIrregular=new MovementClock(true,100);
        for(int i=0;i<producer.length;i++){
            long ns=t+62000000L*i;int local=1000+(int)((ns-t)/40000000L);
            normalizedIrregular.observe(local+100,ns);int mapped=normalizedIrregular.live(8,producer[i],ns);
            check(mapped<=local, "normalized sample not ahead of receiver");
            if(i>0)check(producer[i]==producer[i-1]?mapped==last:mapped>last, "normalized irregular source ordering");
            last=mapped;
        }
        System.setProperty("dfhost.movementClock.normalizeReceiverStep","false");
        MovementClock defaultLegacy=new MovementClock();defaultLegacy.observe(1100,t);
        check(defaultLegacy.snapshot(1,t)==1098, "property false retains old mapping");
        System.setProperty("dfhost.movementClock.normalizeReceiverStep","true");
        System.setProperty("dfhost.movementClock.receiverStepOffset","100");
        MovementClock defaultFixed=new MovementClock();defaultFixed.observe(1100,t);
        check(defaultFixed.snapshot(1,t)==998, "property true selects corrected mapping");
        System.clearProperty("dfhost.movementClock.normalizeReceiverStep");System.clearProperty("dfhost.movementClock.receiverStepOffset");
        // Default-off legacy must never throw, whatever the (unused) offset property says.
        MovementClock legacyBadOffset=new MovementClock(false,5000);legacyBadOffset.observe(1100,t);
        check(legacyBadOffset.snapshot(1,t)==1098, "disabled normalization ignores an out-of-range offset");
        new MovementClock(false,-1);
        System.setProperty("dfhost.movementClock.receiverStepOffset","5000");
        check(new MovementClock().snapshot(1,t)==0, "default (off) clock builds with an out-of-range offset property");
        System.clearProperty("dfhost.movementClock.receiverStepOffset");
        boolean rejected=false;try{new MovementClock(true,5000);}catch(IllegalArgumentException e){rejected=true;}
        check(rejected, "enabled normalization still rejects an out-of-range offset");
        System.out.println("MOVEMENT CLOCK TEST PASSED: " + checks + " checks");
    }
}
