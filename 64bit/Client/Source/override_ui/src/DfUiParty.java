// override_ui (party leader, 2026-10-23, Source/notes/party_impl.md 8): marks the party leader on the party member frames
// (the jar's lpx "Partymember0..9" windows, caption = the member's name). The server (DfPartyCommands) sends every member the
// machine line "[party] leader <First Last>" (on every change of members or leader, and once more 3 s later) or "[party] none";
// em.a reads it here and never shows it. The leader's frame caption becomes "<name> (Leader)", or "<name> (L)" when that does
// not fit the caption room (egc.dfTitleRoom, measured in the caption font kCZ.aqM like DfUiMinimapWindow.fitTitle), else just the
// name; every other frame shows the plain name. Commands: /partykick, /partyleader (DfUiSlash -> "!partykick ...").
import java.util.List;

public final class DfUiParty {
    static String leader = null;

    private DfUiParty() {
    }

    /** the machine part of a chat text ("[party] leader ...") or null */
    public static String machine(String text) {
        if (text == null) return null;
        int p = text.indexOf("[party] ");
        if (p < 0) return null;
        return text.substring(p + 8).trim();
    }

    static boolean fromChat(avz e, boolean history) {
        if (e.blZ == null) return false;
        String m = machine(e.bD);
        if (m == null) m = machine(e.blY);
        if (m == null && e.bma != null) {
            for (int i = 0; i < e.bma.length && m == null; i++) m = machine(e.bma[i]);
        }
        if (m == null) return false;
        if (!history) onLine(m);
        return true;
    }

    /** "leader First Last" | "none" */
    public static void onLine(String line) {
        if (line.startsWith("leader ")) leader = line.substring(7).trim();
        else if (line.equals("none")) leader = null;
        else return;
        apply();
    }

    /** the caption for a member name: pure, for the simulator (room in px, width of a text in px) */
    public static String caption(String name, boolean isLeader, int room, Measure m) {
        if (!isLeader) return name;
        String[] c = {name + " (Leader)", name + " (L)"};
        for (int i = 0; i < c.length; i++) if (m.width(c[i]) <= room) return c[i];
        return name;
    }

    public interface Measure {
        int width(String text);
    }

    static void apply() {
        try {
            if (amh.aHw == null) return;
            final bcs ui = amh.aHw.cM();
            if (ui == null) return;
            final dhe f = ui.kCZ.aqM;
            List frames = ui.IV();
            for (int i = 0; i < frames.size(); i++) {
                lpx p = (lpx)frames.get(i);
                avf a = p.cpf();
                if (a == null || a.bkj == null) continue;
                egc w;
                try {
                    w = p.aGP();
                } catch (Throwable notBuilt) {
                    continue;
                }
                if (w == null) continue;
                String name = a.bkj.h();
                boolean lead = leader != null && name != null && leader.equalsIgnoreCase(name.trim());
                String cap = caption(name, lead, w.dfTitleRoom(), new Measure() {
                    public int width(String text) {
                        return ui.b(f, text).W;
                    }
                });
                w.e(new lns(cap));
            }
        } catch (Throwable e) {
            dkh.c(4, "DfUiParty", "apply: " + e);
        }
    }
}
