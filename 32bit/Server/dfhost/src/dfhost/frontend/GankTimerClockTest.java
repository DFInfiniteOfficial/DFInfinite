package dfhost.frontend;

import java.util.Arrays;
import dfhost.proxy.ProxyCodec;
import dfhost.proxy.ProxyTable;

/** [audit3 W2-B 2026-10-27] legacy 30 s checks kept (explicit releaseSeconds=30) + the patched-hnd 3 s rule + property reading. */
public final class GankTimerClockTest {
    private static int checks;
    private static void check(boolean ok,String why) { ++checks;if(!ok)throw new AssertionError(why); }
    private static boolean near(double a,double b) { return Math.abs(a-b)<1e-9; }
    public static void main(String[] args) throws Exception {
        System.clearProperty(GankTimerClock.PROPERTY);check(!GankTimerClock.enabled(),"absent flag preserves legacy");
        System.setProperty(GankTimerClock.PROPERTY,"true");check(GankTimerClock.enabled(),"private opt-in");
        // legacy: original jar hnd.D, hui = now + 30
        for(double uptime:new double[]{0,1,1000,100000})for(double client:new double[]{0,2,400})for(double duration:new double[]{31,120,300}) {
            double[] mapped=GankTimerClock.map(uptime+duration,uptime+30,client,30);
            check(mapped!=null&&near(mapped[0],client+duration),"legacy expiry duration preserved");
            check(near(mapped[1],client+30),"legacy 30 s release preserved");
            check(near(mapped[0]-mapped[1],duration-30),"legacy deadline spacing preserved");
        }
        // patched hnd (GankPatch -> DfGank.releaseAt): hui = now + 3, huh = now + duration
        for(double uptime:new double[]{0,1,1000,100000})for(double client:new double[]{0,2,400})for(double duration:new double[]{15,30,120,300}) {
            double[] mapped=GankTimerClock.map(uptime+duration,uptime+3,client,3);
            check(mapped!=null&&near(mapped[0],client+duration),"3 s: expiry = client now + duration (not +27)");
            check(near(mapped[1],client+3),"3 s: release = client now + 3 (not +30)");
        }
        // the 27 s shift the audit found (L4-03): patched hui read with the old fixed 30 s
        double[] wrong=GankTimerClock.map(1300,1003,10,30);
        check(wrong!=null&&near(wrong[1],40)&&near(wrong[0],337),"documented failure mode: fixed 30 s gives release +30 / expiry +327");
        // DfGank.releaseDelay clamp: a knockdown of 1 s -> delay 0.5 s (gap 0.5 -> unclamped branch keeps wanted only when wanted fits)
        check(near(GankTimerClock.publishedDelay(3,0.4),0.4),"clamped short knockdown: delay = gap");
        check(near(GankTimerClock.publishedDelay(0,10),0.1),"0 s wanted: floored at 0.1 like DfGank");
        check(near(GankTimerClock.publishedDelay(3,297),3),"normal: delay = wanted");
        for(double bad:new double[]{Double.NaN,Double.POSITIVE_INFINITY,-1,0})check(GankTimerClock.map(bad,1030,1,30)==null,"bad expiry rejected");
        check(GankTimerClock.map(1000,0,1,30)==null,"inactive timer untouched");check(GankTimerClock.map(1000,20,1,30)==null,"impossible fresh server stamp rejected");
        check(GankTimerClock.map(1000,2,1,3)==null,"impossible fresh server stamp rejected (3 s)");
        check(GankTimerClock.map(1000,1030,-1,30)==null,"negative client clock rejected");
        check(GankTimerClock.map(1000,1030,1,30)==null,"zero expiry duration rejected");
        check(GankTimerClock.map(1000,1000,1,3)==null,"expiry at release rejected");
        // property reading
        System.clearProperty(GankTimerClock.RELEASE_PROPERTY);System.clearProperty(GankTimerClock.GL_RELEASE_PROPERTY);
        check(near(GankTimerClock.releaseSecondsFromProperties(),3),"absent: DfGank default 3 s");
        System.setProperty(GankTimerClock.GL_RELEASE_PROPERTY,"7");check(near(GankTimerClock.releaseSecondsFromProperties(),7),"GL property name accepted");
        System.setProperty(GankTimerClock.RELEASE_PROPERTY,"30");check(near(GankTimerClock.releaseSecondsFromProperties(),30),"Frontend property wins");
        System.setProperty(GankTimerClock.RELEASE_PROPERTY,"junk");check(near(GankTimerClock.releaseSecondsFromProperties(),3),"bad value -> default");
        System.setProperty(GankTimerClock.RELEASE_PROPERTY,"99999");check(near(GankTimerClock.releaseSecondsFromProperties(),3600),"clamped to 3600");
        System.clearProperty(GankTimerClock.RELEASE_PROPERTY);System.clearProperty(GankTimerClock.GL_RELEASE_PROPERTY);
        // actual proxy 418 gmw codec, 3 s rule: hui 5003 huh 5300 at client now 14 -> 17 / 314
        Msgs msgs=new Msgs(new ProxyCodec(ProxyTable.loadDefault()));
        Object original=msgs.create(418,123,456);msgs.set(original,"huh",Double.valueOf(5300));msgs.set(original,"hui",Double.valueOf(5003));msgs.set(original,"jse",Boolean.TRUE);
        byte[] wire=msgs.toFrame(original).payload;
        Object copy=msgs.decode(418,wire,123,456);double[] mapped=GankTimerClock.map(((Number)msgs.get(copy,"huh")).doubleValue(),((Number)msgs.get(copy,"hui")).doubleValue(),14,3);
        msgs.set(copy,"huh",Double.valueOf(mapped[0]));msgs.set(copy,"hui",Double.valueOf(mapped[1]));
        Object decoded=msgs.decode(418,msgs.toFrame(copy).payload,123,456);
        check(((Number)msgs.get(decoded,"huh")).doubleValue()==314,"actual gmw codec translated expiry (+300)");
        check(((Number)msgs.get(decoded,"hui")).doubleValue()==17,"actual gmw codec translated release (+3)");
        check(Boolean.TRUE.equals(msgs.get(decoded,"jse")),"receipt/header flags preserved");
        check(Arrays.equals(wire,msgs.toFrame(original).payload),"multicast source not mutated");
        check(GankTimerClock.map(5300,5003,99,3)[1]==102,"each receiver has independent deadline");
        System.clearProperty(GankTimerClock.PROPERTY);
        System.out.println("GANK TIMER CLOCK PASSED: "+checks+" checks (release delay in this JVM: "+GankTimerClock.RELEASE_DELAY+" s)");
    }
}
