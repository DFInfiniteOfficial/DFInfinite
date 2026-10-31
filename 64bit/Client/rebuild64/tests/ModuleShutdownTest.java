import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.ConcurrentModificationException;
import java.util.List;
import java.util.Map;
import spenefett.util.SFGameTime;

/** Runs the actual original jtq/iex shutdown code, without the game or natives. */
public final class ModuleShutdownTest {
    static int next, checks;
    static final List<iex> cleaned = new ArrayList<iex>();
    static Map<?, ?> registry;
    static void check(boolean ok, String why) {
        checks++;
        if (!ok) throw new AssertionError(why);
    }
    static final class Module extends iex {
        protected void Me() { iNC = new jcb(); iNC.setName("shutdown-fixture-" + (++next)); }
        public void a(List values, int mode) {}
        public void n(SFGameTime time) {}
        public void cleanUp() {
            check(!registry.containsValue(this), "original remove-before-cleanup order");
            check(!cleaned.contains(this), "module cleaned once");
            cleaned.add(this);
        }
    }
    static void populate() { for (int i = 0; i < 4; i++) new Module(); }
    static void reset(jtq manager) throws Exception {
        registry.clear(); cleaned.clear();
        for (String name : new String[] {"jQC", "jQE"}) {
            Field field = jtq.class.getDeclaredField(name); field.setAccessible(true); field.setInt(manager, 0);
        }
        Field field = jtq.class.getDeclaredField("aGe"); field.setAccessible(true); field.setBoolean(manager, false);
    }
    public static void main(String[] args) throws Exception {
        jtq manager = jtq.bUz();
        Field field = jtq.class.getDeclaredField("jQB"); field.setAccessible(true);
        registry = (Map<?, ?>)field.get(manager);
        reset(manager); populate();
        List<?> originalOrder = new ArrayList<Object>(registry.values());
        if (Boolean.getBoolean("df64.expectOriginalFailure")) {
            try { manager.cleanUp(); throw new AssertionError("original failure control did not fail"); }
            catch (ConcurrentModificationException expected) {
                check(cleaned.size() == 1 && registry.size() == 3, "original aborts after first cleanup");
                System.out.println("PASS original control: real jtq.cleanUp throws ConcurrentModificationException after first removal");
                return;
            }
        }
        manager.cleanUp();
        check(registry.isEmpty(), "all original modules removed");
        check(cleaned.equals(originalOrder), "original HashMap iteration order preserved");
        manager.cleanUp(); check(cleaned.size() == 4, "empty cleanup makes no extra callbacks");
        reset(manager); populate(); originalOrder = new ArrayList<Object>(registry.values());
        check(!manager.bUA() && cleaned.isEmpty(), "original preparation phase remains separate");
        check(manager.bUA(), "original destruction completes");
        check(registry.isEmpty() && cleaned.equals(originalOrder), "actual bUA final cleanup preserves every callback/order");
        System.out.println(checks + " original module shutdown checks passed, including actual jtq.cleanUp and bUA");
    }
}
