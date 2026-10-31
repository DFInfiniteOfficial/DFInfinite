package df64;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Map;
/** Original module cleanup removes entries from this map. Preserve its current
 * iteration order while allowing those original removal/cleanup callbacks. */
public final class ModuleShutdownSnapshot {
    private ModuleShutdownSnapshot() {}
    public static Collection<?> values(Map<?, ?> modules) {
        return new ArrayList<Object>(modules.values());
    }
}
