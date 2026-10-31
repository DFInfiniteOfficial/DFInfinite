// override_ui [2026-10-28, Double Jump diagnosis]: a rate-limited trace of the Java side of the game's Double Jump (skill
// extension DOUBLE_JUMP), polled every frame from DfUiSkillExt.frame. The game's chain (Source/java_1048debug): jump key in
// FlyingMode Jumping (jhk.K, keb.bXX) -> imb.c(4): the wielded weapon's extensions hold DOUBLE_JUMP (dll.atA().d) -> gyw.S:
// >= 0.5 s since the last trigger, not mounted (keb.bXY), 3 s cooldown -> maa.cuA -> drx.atJ -> fei.atJ (walk controller
// 0x2000 CanDoubleJump) -> the physics air jump. This class only READS that state and prints what it sees:
//   - every FlyingMode change (Grounded / Jumping / Falling ...), with the gates as they stand at that moment;
//   - every gyw trigger (gyw.hOo changes = the game accepted the second press and told the physics).
// The physics side (pulse, decision, impulse, landing reset) is logged by the 64-bit native (DoubleJump lines in
// sfmiddleware64_client.log). Output: System.out ("[DF64 jump] ..."), at most 20 lines per 10 s.
// On by default only in a 64-bit JVM (the x64 client); -Ddf.jumptrace=true / false forces it on / off.
import java.lang.reflect.Field;
import java.util.Iterator;
import spenefett.gamelogic.framework.object.skill.util.SFSkillExtension$ExtensionType;

final class DfJumpTrace {
    private DfJumpTrace() {
    }

    static final boolean ON;
    static {
        String p = System.getProperty("df.jumptrace");
        ON = p != null ? "true".equalsIgnoreCase(p) : "64".equals(System.getProperty("sun.arch.data.model"));
    }
    static final String[] FLY = {"Undefined", "Falling", "Flying", "Grounded", "InWater", "Jumping"};

    static int lastFly = -1;
    static double lastTrigger = Double.NaN, lastSide = Double.NaN;
    static Field fLast, fReady, fSideLast, fSideDir;
    static boolean broken;
    static long windowStart;
    static int inWindow, suppressed, total;

    static void frame() {
        if (!ON || broken) return;
        try {
            maa m = DfAim.mover();
            if (m == null) return;
            keb k = m.LI();
            imb i = m.bPX();
            if (k == null || i == null || i.iWg == null) return;
            gyw g = i.iWg;
            if (fLast == null) {
                fLast = gyw.class.getDeclaredField("hOo");
                fReady = gyw.class.getDeclaredField("aaR");
                fLast.setAccessible(true);
                fReady.setAccessible(true);
                fSideLast = zu.class.getDeclaredField("aaQ");   // [2026-10-28 review] Side Step: last trigger time / direction
                fSideDir = zu.class.getDeclaredField("aaS");
                fSideLast.setAccessible(true);
                fSideDir.setAccessible(true);
            }
            if (i.iWh != null) {
                double side = fSideLast.getDouble(i.iWh);
                if (Double.isNaN(lastSide)) lastSide = side;
                if (side != lastSide) {
                    lastSide = side;
                    out("SIDE STEP triggered at t=" + t(side) + " direction " + fSideDir.getInt(i.iWh) + " (0 fwd 1 back 2 right 3 left): zu accepted the double tap; "
                            + "drx.oC -> walk controller 0x4000 -> physics 6 m/s dash | " + skillSet(m));
                }
            }
            double last = fLast.getDouble(g), ready = fReady.getDouble(g);
            int fly = k.bXH();
            if (fly != lastFly) {
                if (lastFly >= 0) {
                    out("flying " + fly(lastFly) + " -> " + fly(fly) + (fly == 5 ? " (a second jump press now asks for the double jump)" : "")
                            + " | DoubleJump on weapon " + yes(hasDoubleJump(m)) + ", weapon mode " + k.bXK() + ", mounted " + yes(k.bXY())
                            + ", last trigger t=" + t(last) + ", cooldown until t=" + t(ready)
                            + (fly == 5 ? " | " + skillSet(m) : ""));
                }
                lastFly = fly;
            }
            if (Double.isNaN(lastTrigger)) lastTrigger = last;
            if (last != lastTrigger) {
                lastTrigger = last;
                out("TRIGGERED at t=" + t(last) + ": gyw accepted the second press; CanDoubleJump goes to the physics (next allowed t=" + t(ready) + ")");
            }
        } catch (Throwable e) {
            broken = true;
            out("trace off: " + e);
        }
    }

    static boolean hasDoubleJump(maa m) {
        try {
            dll d = m.dy();
            return d != null && d.atA() != null && d.atA().d(SFSkillExtension$ExtensionType.DOUBLE_JUMP);
        } catch (Throwable e) {
            return false;
        }
    }

    /** [2026-10-28] the client's own skill extensions (kcf.bWS) and the weapon in hand's set: "skill set: s_Melee Skills
     *  [Double Jump]; weapon in hand s_Greatswords ext [Double Jump]" - the mirror (DfUiSkillExt.syncLocal) fills it */
    static String skillSet(maa m) {
        try {
            drx d = m.dy();
            if (d == null || d.aty() == null) return "skill set: no player";
            StringBuilder b = new StringBuilder("skill set:");
            dux tree = hsj.bvK();
            int n = 0;
            for (Iterator it = d.aty().bWS().values().iterator(); it.hasNext();) {
                efc e = (efc) it.next();
                if (e == null || e.fil == null) continue;
                b.append(n++ > 0 ? ";" : "").append(' ').append(tree.getName(e.SkillType)).append(' ').append(types(e.fil));
            }
            if (n == 0) b.append(" EMPTY");
            imm w = d.atA();
            if (w != null && w.bGo()) b.append(" | weapon in hand ").append(tree.getName(w.fmA)).append(" ext ").append(w.iXp == null ? "[]" : exts(w.iXp));
            else b.append(" | no weapon in hand");
            return b.toString();
        } catch (Throwable e) {
            return "skill set: " + e;
        }
    }

    static String types(SFSkillExtension$ExtensionType[] a) {
        StringBuilder b = new StringBuilder("[");
        for (int i = 0; i < a.length; i++) b.append(i > 0 ? ", " : "").append(a[i] == null ? "?" : DfUiSkillExt.name(a[i].ordinal()));
        return b.append("]").toString();
    }

    static String exts(jgj[] a) {
        StringBuilder b = new StringBuilder("[");
        for (int i = 0; i < a.length; i++) b.append(i > 0 ? ", " : "").append(a[i] == null || a[i].fmD == null ? "?" : DfUiSkillExt.name(a[i].fmD.ordinal()));
        return b.append("]").toString();
    }

    static String fly(int f) {
        return f >= 0 && f < FLY.length ? FLY[f] : String.valueOf(f);
    }

    static String yes(boolean b) {
        return b ? "yes" : "NO";
    }

    static String t(double d) {
        return String.valueOf(Math.round(d * 100.0) / 100.0);
    }

    static void out(String s) {
        long now = System.currentTimeMillis();
        if (now - windowStart > 10000L) {
            if (suppressed > 0) System.out.println("[DF64 jump] (" + suppressed + " lines suppressed)");
            windowStart = now;
            inWindow = 0;
            suppressed = 0;
        }
        if (total >= 2000) return;
        if (inWindow >= 20) {
            suppressed++;
            return;
        }
        inWindow++;
        total++;
        System.out.println("[DF64 jump] " + s);
    }
}
