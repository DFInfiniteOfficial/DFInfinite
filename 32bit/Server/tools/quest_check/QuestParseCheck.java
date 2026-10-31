// Headless check of the 1048 quest loader's parse step (data repair 2026-10-21).
// Mirrors lin.wZ() + lin.rH() (Source/java_1048debug/lin.java:30-40, 61-78): the same XStream
// (the copy bundled in test1048.jar), the same six configureAliases calls, fromXML on the file text.
// Then mirrors bhy.MT() (bhy.java:15-92): walks questindex.xml and parses every ComplexQuest /
// SimpleQuest file, printing what the game would swallow in its catch (Exception) block.
// Usage: java -cp <test1048.jar>;. QuestParseCheck <dfdata root> [questindex path relative to root]
import com.thoughtworks.xstream.XStream;
import com.thoughtworks.xstream.annotations.Annotations;
import com.thoughtworks.xstream.io.xml.DomDriver;
import com.thoughtworks.xstream.core.JVM;
import java.io.*;
import java.util.*;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.*;
import spenefett.gamelogic.framework.quest.definition.*;

public class QuestParseCheck {
    static String firstLine(String m) throws IOException { String l = new BufferedReader(new StringReader(m)).readLine(); return l == null ? m : l.trim(); }
    static String read(File f) throws IOException {
        InputStreamReader r = new InputStreamReader(new FileInputStream(f), "UTF-8");
        StringBuilder sb = new StringBuilder(); char[] buf = new char[65536]; int n;
        while ((n = r.read(buf)) > 0) sb.append(buf, 0, n);
        r.close(); return sb.toString();
    }
    public static void main(String[] args) throws Exception {
        String root = args[0];
        String index = args.length > 1 ? args[1] : "xml-files/server/quests/questindex.xml";
        System.out.println("jvm: " + System.getProperty("java.vm.vendor") + " " + System.getProperty("java.version") + "  xstream reflection provider: " + new JVM().bestReflectionProvider().getClass().getName());
        XStream xs = new XStream(new DomDriver());              // lin.java:33
        Annotations.configureAliases(xs, SFQuestDefinition.class);                       // lin.java:35-40
        Annotations.configureAliases(xs, SFComplexQuestDefinitionNew.class);
        Annotations.configureAliases(xs, SFSimpleQuestDefinitionNew.class);
        Annotations.configureAliases(xs, SFQuestDefinition$SFResourceAndQuantity.class);
        Annotations.configureAliases(xs, SFComplexQuestDefinitionNew$SFSkillRequirement.class);
        Annotations.configureAliases(xs, SFQuestDefinition$SFRewards.class);
        Document doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(new File(root, index));
        int ok = 0, bad = 0; Map<String,Integer> reasons = new TreeMap<String,Integer>();
        Map<Integer,String> ids = new HashMap<Integer,String>(); int dup = 0;
        Set<Integer> simpleIds = new HashSet<Integer>(); List<SFComplexQuestDefinitionNew> complex = new ArrayList<SFComplexQuestDefinitionNew>();
        String[][] kinds = {{"ComplexQuest","complex"},{"SimpleQuest","simple"}};
        for (String[] k : kinds) {
            NodeList nl = doc.getElementsByTagName(k[0]);
            for (int i = 0; i < nl.getLength(); i++) {
                String fn = ((Element) nl.item(i)).getAttribute("Filename");
                File f = new File(root, "xml-files/server/quests/" + k[1] + "/" + fn);
                try {
                    Object o = xs.fromXML(read(f));                   // lin.java:75
                    if (!(o instanceof SFQuestDefinition)) throw new RuntimeException("not a SFQuestDefinition: " + o.getClass());
                    SFQuestDefinition q = (SFQuestDefinition) o;
                    if (ids.containsKey(q.ID)) { dup++; System.out.println("DUPLICATE ID " + q.ID + ": " + fn + " and " + ids.get(q.ID)); }
                    ids.put(q.ID, fn);
                    if (q instanceof SFSimpleQuestDefinitionNew) {
                        simpleIds.add(q.ID);
                        SFSimpleQuestDefinitionNew s = (SFSimpleQuestDefinitionNew) q;
                        if (s.QuestDiaryText == null || s.QuestDiaryText.trim().length() == 0)
                            System.out.println("NO QuestDiaryText (fbr.java checkSimpleQuestBasicStructure rejects): " + fn);
                        if (s.Markers != null) for (SFQuestMarkerUtil m : s.Markers) if (m.getMarkerTargetType() == null) System.out.println("MARKER without MarkerTargetType: " + fn);
                    } else complex.add((SFComplexQuestDefinitionNew) q);
                    ok++;
                } catch (Throwable t) {
                    bad++;
                    String key = t.getClass().getSimpleName() + ": " + firstLine(String.valueOf(t.getMessage()));
                    if (key.length() > 160) key = key.substring(0, 160);
                    Integer c = reasons.get(key); reasons.put(key, c == null ? 1 : c + 1);
                    if (bad <= 3) { System.out.println("FAIL " + k[1] + "/" + fn); t.printStackTrace(System.out); }
                }
            }
        }
        int missingSub = 0;
        for (SFComplexQuestDefinitionNew c : complex) for (int id : c.SubQuestIDs) if (!simpleIds.contains(id)) { missingSub++; System.out.println("complex " + c.Filename + " needs simple quest " + id + " which did not load"); }
        System.out.println("parsed OK: " + ok + "  failed: " + bad + "  duplicate ids: " + dup + "  complex->missing sub quests: " + missingSub);
        for (Map.Entry<String,Integer> e : reasons.entrySet()) System.out.println("  " + e.getValue() + " x " + e.getKey());
        System.exit(bad == 0 && missingSub == 0 ? 0 : 1);
    }
}
