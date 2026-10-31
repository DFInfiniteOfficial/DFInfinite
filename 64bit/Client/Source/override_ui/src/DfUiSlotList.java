// override_ui (action bar step 4): text helpers for multi-item slots (mode names, the tooltip line listing a slot's
// entries). Names come from the game's own class names (inm.aDl()).
import java.util.List;

public final class DfUiSlotList {
    private DfUiSlotList() {
    }

    public static String modeName(int mode) {
        return mode == fic.MODE_CYCLE ? "cycle" : mode == fic.MODE_FIRST ? "priority" : mode == fic.MODE_PAIR ? "weapon pair" : "normal";
    }

    public static String name(Object c) {
        try {
            return ((inm)c).aDl().h();
        } catch (Throwable t) {
            return "?";
        }
    }

    /** "Cycle: Fireball > Ice Bolt > Heal (next: Ice Bolt)" / "Priority: Greater Healing, Healing (uses: Healing)" */
    public static String describe(fic f) {
        if (f.dfIsPair()) {
            return "Weapon pair: " + name(f.dfPairMain()) + " + " + name(f.dfPairOff()) + " (one press equips both)";
        }
        List l = f.dfList();
        StringBuilder sb = new StringBuilder();
        int mode = f.dfMode();
        sb.append(mode == fic.MODE_CYCLE ? "Cycle: " : mode == fic.MODE_FIRST ? "Priority: " : "List (normal, uses the current): ");
        for (int i = 0; i < l.size(); i++) {
            if (i > 0) sb.append(mode == fic.MODE_CYCLE ? " > " : ", ");
            sb.append(name(l.get(i)));
        }
        if (!l.isEmpty()) {
            sb.append(mode == fic.MODE_CYCLE ? " (next: " : " (uses: ").append(name(l.get(Math.min(f.dfCurrent(), l.size() - 1)))).append(")");
        }
        return sb.toString();
    }
}
