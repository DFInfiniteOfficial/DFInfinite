// Pirate boss effects hand-over (DfMirrorBossFx): javac -cp tools/compile_jar/test1048_compile.jar;out/java_client -d <dir> tests/MirrorBossFxTest.java,
// then java -Xverify:all -cp <dir>;out/java_client;../Build/All/test1048.jar MirrorBossFxTest (without DF64_UNITY_MIRROR set).
import java.util.Map;
public class MirrorBossFxTest {
    static int fail = 0;
    static void check(boolean ok, String what) { System.out.println((ok ? "PASS " : "FAIL ") + what); if (!ok) fail++; }
    public static void main(String[] a) throws Exception {
        String cast = "[pb] cast ship=1 boss=0x01900452000c0001 t=915.020 ability=chains fx=13 id=7 caster=0x01900452000c0001 target=0x84010003acc00002 from=1.00,2.00,3.00 at=4.00,5.00,6.00 radius=0 windup=1800 impact=1800 shout=x";
        Map<Long, Long> m = DfMirrorBossFx.newMap();
        check(DfMirrorBossFx.envelope(cast, 123L, m).equals("DFPB1 123 " + cast), "no known objects: line unchanged behind the envelope");
        m.put(Long.valueOf(0x01900452000c0001L), Long.valueOf(0x1a2bL));
        m.put(Long.valueOf(0x84010003acc00002L), Long.valueOf(-1L));
        String e = DfMirrorBossFx.envelope(cast, 5L, m);
        check(e.endsWith(" caster_actor=0x1a2b target_actor=0xffffffffffffffff boss_actor=0x1a2b"), "actor keys (high-bit guid too): " + e);
        check(DfMirrorBossFx.machine("Pirate: [pb] death ship=1") .equals("[pb] death ship=1"), "machine() keeps the [pb] prefix");
        check(DfMirrorBossFx.machine("[ah] list") == null && DfMirrorBossFx.machine(null) == null, "other lines are not ours");
        check(DfMirrorBossFx.value(cast, "windup").equals("1800") && DfMirrorBossFx.value(cast, "nope") == null, "value()");
        check(DfMirrorBossFx.file().getName().matches("DF64BossFx_[0-9]+[.]log"), "file name " + DfMirrorBossFx.file());
        avz n = new avz(); n.blZ = spenefett.gamelogic.framework.object.chat.SFChatConstants$ChatNotificationType.values()[0]; n.bD = "[pb] cast id=1 ability=reaper";
        check(DfMirrorBossFx.fromChat(n, false) && DfMirrorBossFx.fromChat(n, true), "a server notification with [pb] is consumed (live and history)");
        avz p = new avz(); p.bD = "[pb] cast id=1"; check(!DfMirrorBossFx.fromChat(p, false), "a player's chat line is never consumed");
        avz o = new avz(); o.blZ = n.blZ; o.bD = "Pirate Captain: Rise!"; check(!DfMirrorBossFx.fromChat(o, false), "the captain's shout stays in chat");
        check(!DfMirrorBossFx.ON, "off without DF64_UNITY_MIRROR=1");
        System.out.println(fail == 0 ? "mirror boss fx test: all passed" : "mirror boss fx test: " + fail + " FAILED");
        System.exit(fail == 0 ? 0 : 1);
    }
}


