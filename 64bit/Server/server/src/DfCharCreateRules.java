/*
 * [character creation rework 2026-10-31, Research/Notes/CHARACTER_CREATION_DESIGN.md "the server validates everything"]
 * SERVER-SIDE checks of a new character's sheet (the 262 evo XML the client's creator sends), called by kfm.y() before the
 * original parser (jcl.pk) runs, and the optional starter bindstone used by kfm.bZk().
 *
 * The original server checked only the name and the character count: race 0 was stored, race 7+ threw inside jcl.pk, the
 * gender was never checked and any resource name was accepted as an appearance feature. Now:
 *   - Race must be 1..6 (1 alfar, 2 dwarf, 3 human, 4 mahirim, 5 mirdain, 6 ork) and Gender 1..2 (1 male, 2 female);
 *   - every Feature name must be one of the choices of that race and gender's feature set, the same file the client's creator
 *     offers: <dfhost.dataRoot>/xml-files/client/cc_config/cc_feature_set_<race>_<male|female>.xml (every SFString Value inside
 *     a ResourceList). When that file cannot be read the feature check is skipped (logged once) so a server without the client
 *     data still creates characters; race and gender are always checked.
 *   - at most 32 features.
 * [2026-10-31] Start bindstone = the race's capital (bindstone(race, sheet)); the client no longer offers a village.
 * Starter bindstone: -Ddfhost.starterBindstone=<bindstone name> makes every new character start at that bindstone instead of the
 * village the player picked (for the starter island). Not set or empty = off = the picked village, as before.
 */
import java.io.ByteArrayInputStream;
import java.io.File;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

public final class DfCharCreateRules {
    private static final String[] RACE = {null, "alfar", "dwarf", "human", "mahirim", "mirdain", "ork"};
    private static final String[] GENDER = {null, "male", "female"};
    private static final int MAX_FEATURES = 32;
    /** "<race>_<gender>" -> allowed feature names; a missing key = not loaded yet; an entry with null = file unreadable */
    private static final Map<String, Set<String>> SETS = new HashMap<String, Set<String>>();

    private DfCharCreateRules() {
    }

    /** null = the sheet is valid; else the reason (logged by kfm, the player sees "Invalid character data"). */
    public static String check(String xml) {
        if (xml == null) return "no sheet";
        Document d;
        try {
            d = parse(xml.getBytes("UTF-8"));
        } catch (Exception e) {
            return "sheet is not XML (" + e.getClass().getSimpleName() + ")";
        }
        int race = intOf(d, "Race");
        int gender = intOf(d, "Gender");
        if (race < 1 || race > 6) return "race " + race + " is not 1..6";
        if (gender < 1 || gender > 2) return "gender " + gender + " is not 1..2";
        NodeList fs = d.getElementsByTagName("Feature");
        if (fs.getLength() > MAX_FEATURES) return fs.getLength() + " features (at most " + MAX_FEATURES + ")";
        Set<String> allowed = featureSet(race, gender);
        if (allowed == null) return null;
        for (int i = 0; i < fs.getLength(); i++) {
            String name = childText((Element) fs.item(i), "Name");
            if (name == null || name.length() == 0 || !allowed.contains(name)) {
                return "feature '" + name + "' is not a " + RACE[race] + " " + GENDER[gender] + " choice";
            }
        }
        return null;
    }

    /** the bindstone a new character starts at (the client cannot choose it):
     *  1. -Ddfhost.starterBindstone when set (the future starter island), else
     *  2. the capital greater bindstone of the character's race: -Ddfhost.start.capital.<race> (alfar, dwarf, human, mahirim,
     *     mirdain, ork), default the recall capital of DfRecall.CAPITALS (-Ddfhost.recall.capital.<race>), unless
     *     -Ddfhost.start.capital=false, else
     *  3. the one from the sheet (the original village choice). */
    public static String bindstone(int race, String fromSheet) {
        String s = System.getProperty("dfhost.starterBindstone");
        if (s != null && s.trim().length() > 0) return s.trim();
        if (!"false".equalsIgnoreCase(System.getProperty("dfhost.start.capital", "true")) && race >= 1 && race <= 6) {
            String c = System.getProperty("dfhost.start.capital." + RACE[race]);
            if (c == null || c.trim().length() == 0) {
                Object[] v = spenefett.gamelogic.darkfall.SFDarkfallConstants$Races.class.getEnumConstants();
                Object cap = race < v.length ? DfRecall.CAPITALS.get(v[race].toString()) : null;
                c = cap == null ? null : cap.toString();
            }
            if (c != null && c.trim().length() > 0) return c.trim();
        }
        return fromSheet;
    }

    /** the old one-argument form (no race known): the starter override or the sheet's bindstone */
    public static String bindstone(String fromSheet) {
        String s = System.getProperty("dfhost.starterBindstone");
        if (s != null && s.trim().length() > 0) return s.trim();
        return fromSheet;
    }

    static synchronized Set<String> featureSet(int race, int gender) {
        String key = RACE[race] + "_" + GENDER[gender];
        if (SETS.containsKey(key)) return SETS.get(key);
        Set<String> set = null;
        String root = System.getProperty("dfhost.dataRoot", "dfdata");
        File f = new File(root, "xml-files/client/cc_config/cc_feature_set_" + key + ".xml");
        try {
            Document d = parse(readAll(f));
            set = new HashSet<String>();
            NodeList lists = d.getElementsByTagName("ResourceList");
            for (int i = 0; i < lists.getLength(); i++) {
                NodeList vals = ((Element) lists.item(i)).getElementsByTagName("SFString");
                for (int j = 0; j < vals.getLength(); j++) {
                    String v = ((Element) vals.item(j)).getAttribute("Value");
                    if (v != null && v.length() > 0) set.add(v);
                }
            }
        } catch (Throwable t) {
            set = null;
            log(4, "feature set " + f + " unreadable (" + t + "): appearance features of " + key + " are not checked");
        }
        SETS.put(key, set);
        return set;
    }

    private static byte[] readAll(File f) throws java.io.IOException {
        java.io.FileInputStream in = new java.io.FileInputStream(f);
        try {
            java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[65536];
            int k;
            while ((k = in.read(buf)) > 0) o.write(buf, 0, k);
            return o.toByteArray();
        } finally {
            in.close();
        }
    }

    private static Document parse(byte[] b) throws Exception {
        DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
        try {
            f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        } catch (Throwable ignored) {
        }
        f.setExpandEntityReferences(false);
        DocumentBuilder db = f.newDocumentBuilder();
        return db.parse(new ByteArrayInputStream(b));
    }

    private static int intOf(Document d, String tag) {
        NodeList l = d.getElementsByTagName(tag);
        if (l.getLength() != 1) return -1;
        try {
            return Integer.parseInt(l.item(0).getTextContent().trim());
        } catch (Exception e) {
            return -1;
        }
    }

    private static String childText(Element e, String tag) {
        for (Node c = e.getFirstChild(); c != null; c = c.getNextSibling()) {
            if (c instanceof Element && tag.equals(((Element) c).getTagName())) return c.getTextContent().trim();
        }
        return null;
    }

    private static void log(int level, String s) {
        try {
            dkh.c(level, "DfCharCreateRules", s);
        } catch (Throwable t) {
            System.err.println("DfCharCreateRules: " + s);
        }
    }

    /** self test: java -cp <classes>;<jar> DfCharCreateRules  (needs -Ddfhost.dataRoot for the feature part) */
    public static void main(String[] a) {
        String ok = sheet(3, 1, "r_hair_01");
        int fail = 0;
        fail += expect("valid human male", check(ok), true);
        fail += expect("race 0", check(sheet(0, 1, null)), false);
        fail += expect("race 7", check(sheet(7, 1, null)), false);
        fail += expect("gender 3", check(sheet(3, 3, null)), false);
        fail += expect("foreign feature", check(sheet(3, 1, "r_armor studded torso")), featureSet(3, 1) == null);
        fail += expect("not xml", check("<CharacterSheet>"), false);
        System.out.println(fail == 0 ? "DfCharCreateRules: all OK" : "DfCharCreateRules: " + fail + " FAILED");
        System.exit(fail == 0 ? 0 : 1);
    }

    private static String sheet(int race, int gender, String feature) {
        return "<CharacterSheet><FirstName>Abc</FirstName><LastName>Def</LastName><Race>" + race + "</Race><Gender>" + gender
            + "</Gender><Features>" + (feature == null ? "" : "<Feature><Name>" + feature + "</Name></Feature>")
            + "</Features><BindstoneName>Monkfield</BindstoneName><SkinToneValue>0.0</SkinToneValue><HairColorValue>0.0</HairColorValue></CharacterSheet>";
    }

    private static int expect(String what, String result, boolean valid) {
        boolean good = valid ? result == null : result != null;
        System.out.println((good ? "OK   " : "FAIL ") + what + " -> " + (result == null ? "valid" : result));
        return good ? 0 : 1;
    }
}
