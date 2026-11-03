/*
 * [house taxes 2026-11-01, Research/Notes/SIEGE_HOUSING_TEST_2026-11-01.md] GM tool "!housetax" for the game's own house upkeep
 * (lqn SFHouseTaxServer, one per house fxj.gYg; default package, GameLogic). The tax itself is the original 1.0 Java, unchanged:
 *   lrn  wall-clock ms of the last payment (claim = paid); paid for 3 days (lrh 259,200,000 ms), then owing 720 + 11 per overdue hour,
 *        a reminder every game hour (lrm, 3600 s), the house is lost 13 days after the payment (lri 1,123,200,000 ms, fxj.aXQ)
 *   PAY_HOUSE_TAXES on the house (23823 guu -> 7981 gold from the payer) -> 23824 bbc, lrn = now
 * "age" moves ONE house's last payment back by that many hours and makes the hourly check due now - what waiting that long would
 * have done; the game's own doTick then decides (flag, reminder, owed amount, loss). Admin only (a test / support tool).
 *
 *   !housetax                       every owned house of this GameLogic: owner, flag, paid ago, owed, time left before loss
 *   !housetax age <hours> [all]     the nearest owned house within 40 m (or every owned house): last payment <hours> earlier
 */
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import spenefett.util.SFVector3;

public final class DfHouseTax {
    private DfHouseTax() { }

    static final String[] DETAILS = {
        "/housetax                    owned houses: owner, tax flag, paid how long ago, gold owed, time left before the house is lost",
        "/housetax age <hours> [all]  TEST TOOL: the nearest owned house (40 m) or all: last payment <hours> earlier, hourly check due now",
        "Original 1.0 rule: paid 3 days at the claim, then 720 gold + 11 per overdue hour; the house is lost 13 days after the last payment."};

    public static void register() {
        DfChatCommands.register("housetax", "[age <hours> [all]]", "house taxes status / test time skip (Admin)", DETAILS, DfChatCommands.ADMIN,
                new DfChatCommands.Handler() {
                    public void run(DfChatCommands.Ctx c) throws Exception {
                        if (c.args.length > 0 && c.args[0].equalsIgnoreCase("age")) age(c);
                        else status(c);
                    }
                });
    }

    /** every built (owned or lost) house of this GameLogic's villages (byk.dpi = ajh, aCK = houses) */
    static List<fxj> houses() throws Exception {
        List<fxj> out = new ArrayList<fxj>();
        Map villages = DfHouses.villagesRef;
        if (villages == null) return out;
        for (Object v : villages.values().toArray()) {
            if (!(v instanceof byk)) continue;
            Object mgr = DfConquest.get(v, "dpi");
            if (mgr == null) continue;
            for (String name : new String[]{"aCK", "aCJ"}) {
                Map m = (Map) DfConquest.get(mgr, name);
                if (m != null) for (Object o : m.values().toArray()) if (o instanceof fxj && !out.contains(o)) out.add((fxj) o);
            }
        }
        return out;
    }

    static int owed(lqn t) {
        try {
            java.lang.reflect.Method m = lqn.class.getDeclaredMethod("cpr");
            m.setAccessible(true);
            return ((Integer) m.invoke(t)).intValue();
        } catch (Exception e) { return -1; }
    }

    static String hours(long ms) {
        return String.format(java.util.Locale.ROOT, "%.1f h", ms / 3600000.0);
    }

    static void status(DfChatCommands.Ctx c) throws Exception {
        int n = 0;
        long now = System.currentTimeMillis();
        for (fxj h : houses()) {
            fhh owner = h.aYd();
            if (owner == null) continue;
            lqn t = (lqn) DfConquest.get(h, "gYg");
            if (t == null) continue;
            n++;
            long paid = t.cps();
            String flag = DfConquest.get(t, "lrq") != null ? "Tax Paid" : DfConquest.get(t, "lrr") != null ? "Tax Unpaid" : "no flag";
            SFVector3 p = h.bu() != null ? h.bu().getPosition() : null;
            c.say("[housetax] " + owner.us() + " " + owner.ut() + " at " + (p == null ? "?" : (int) p.x + "," + (int) p.z) + ": flag " + flag
                    + ", paid " + hours(now - paid) + " ago, owes " + owed(t) + " gold, lost in " + hours(paid + 1123200000L - now));
        }
        c.say("[housetax] " + n + " owned house(s) on this GameLogic.");
    }

    static void age(DfChatCommands.Ctx c) throws Exception {
        double h;
        try { h = Double.parseDouble(c.args.length > 1 ? c.args[1] : ""); } catch (NumberFormatException e) { c.error("usage: /housetax age <hours> [all]"); return; }
        if (h <= 0 || h > 24 * 30) { c.error("hours must be 0..720"); return; }
        boolean all = c.args.length > 2 && c.args[2].equalsIgnoreCase("all");
        SFVector3 me = c.pso.bQR() != null && c.pso.bQR().bu() != null ? c.pso.bQR().bu().getPosition() : null;
        List<fxj> pick = new ArrayList<fxj>();
        fxj best = null; float bestD = 40f;
        for (fxj x : houses()) {
            if (x.aYd() == null || DfConquest.get(x, "gYg") == null) continue;
            if (all) { pick.add(x); continue; }
            if (me == null || x.bu() == null || x.bu().getPosition() == null) continue;
            SFVector3 p = x.bu().getPosition();
            float d = (float) Math.sqrt((p.x - me.x) * (p.x - me.x) + (p.z - me.z) * (p.z - me.z));
            if (d < bestD) { bestD = d; best = x; }
        }
        if (best != null) pick.add(best);
        if (pick.isEmpty()) { c.error(all ? "no owned house on this GameLogic" : "no owned house within 40 m"); return; }
        for (fxj x : pick) {
            lqn t = (lqn) DfConquest.get(x, "gYg");
            DfConquest.set(t, "lrn", Long.valueOf(t.cps() - (long) (h * 3600000.0)));
            DfConquest.set(t, "lrm", Double.valueOf(DfConquest.now(t) - 3601.0));   // the hourly check (cpq) runs on the next tick
            DfChatCommands.audit(c.pso.kQ() + " /housetax age " + h + " h: house of " + x.aYd().us() + " " + x.aYd().ut());
            c.say("[housetax] house of " + x.aYd().us() + " " + x.aYd().ut() + ": last payment moved " + h + " h back; the hourly check runs now.");
        }
    }
}
