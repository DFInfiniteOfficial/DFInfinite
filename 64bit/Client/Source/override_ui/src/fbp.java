// override_ui (settings persistence 2026-10-23, Source/notes/settings_persistence.md): the game's reader / writer of the
// per-character settings files - gui_persistence.xml (windows, chat, the action bar window's switches, FOV / aim / map
// options), gui_manager_persistence.xml (action bar slots, video / audio / engine options) and input_persistence.xml
// (key bindings). Every load and save of those three goes through fbp.a. Changes from the jar's class:
//   * LOAD: the main file, then its backups (DfPrefsIO.load: <name>.bak, the pre-update copy, the shared copy, the
//     action bar's <name>_backup.xml). The jar wrote an EMPTY file over a file it could not parse (e() -> y()), i.e. a
//     torn or corrupt file wiped every setting at the next login; now nothing is ever written on a load, a corrupt main
//     file is kept as <name>.corrupt and the newest good backup is used.
//   * SAVE: DfPrefsIO.write - per server, the previous good file rotated to <name>.bak first, read back and compared
//     (the native writer truncates in place: fopen "wb", no temp file).
//   * every store that loaded is registered with DfPrefsSave, which saves it again soon after a change (not only on a
//     clean exit).
import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.io.PrintStream;
import org.w3c.dom.Attr;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import spenefett.util.SFPersistence;
import spenefett.util.SFPersistentStore$Direction;

public class fbp
extends dmn {
    protected static final djs Out = djs.esX;
    private lkq aOD = new lkq();

    public static boolean a(djv djv2, SFPersistentStore$Direction sFPersistentStore$Direction, String string, String string2, boolean bl2) {
        fbp fbp2 = new fbp();
        boolean bl3 = true;
        boolean input = sFPersistentStore$Direction == SFPersistentStore$Direction.INPUT;
        if (input) {
            bl3 &= fbp2.e(string, string2, true);
        }
        SFPersistence sFPersistence = fbp2.c(sFPersistentStore$Direction);
        if (bl2) {
            sFPersistence = new dol(sFPersistence);
        }
        if (input) {
            try {
                djv2.persistentPersist(sFPersistence);
            } catch (RuntimeException ex) {
                DfPrefsIO.loadThrew(string, ex);
                throw ex;
            } catch (Error ex) {
                DfPrefsIO.loadThrew(string, ex);
                throw ex;
            }
            DfPrefsSave.loaded(djv2, string, string2, bl2, fbp2.aOD);
        } else {
            djv2.persistentPersist(sFPersistence);
            bl3 &= fbp2.y(string, string2);
            DfPrefsSave.saved(djv2, string, fbp2.aOD);
        }
        return bl3;
    }

    /** DfPrefsSave: the tree a store would save now (nothing is written) */
    static lkq dfCollect(djv djv2, boolean bl2) {
        fbp fbp2 = new fbp();
        SFPersistence sFPersistence = fbp2.c(SFPersistentStore$Direction.OUTPUT);
        if (bl2) {
            sFPersistence = new dol(sFPersistence);
        }
        djv2.persistentPersist(sFPersistence);
        return fbp2.aOD;
    }

    /** DfPrefsSave: write a collected tree the way an exit save does */
    static boolean dfWrite(lkq tree, String string, String string2) {
        fbp fbp2 = new fbp();
        fbp2.aOD = tree;
        return fbp2.y(string, string2);
    }

    @Override
    protected SFPersistence d(SFPersistentStore$Direction sFPersistentStore$Direction) {
        switch (sFPersistentStore$Direction) {
            case INPUT: {
                return new aqe(this.aOD);
            }
            case OUTPUT: {
                return new lte(this.aOD);
            }
        }
        assert (false);
        return null;
    }

    @Override
    protected boolean a(SFPersistence sFPersistence) {
        if (sFPersistence instanceof aqe) {
            aqe aqe2 = (aqe)sFPersistence;
            this.aOD = (lkq)aqe2.aOD.arB();
            assert (this.aOD.arC() == aqe2.aOD.arC());
            return true;
        }
        if (sFPersistence.isWriting()) {
            fbp.a(sFPersistence, this.aOD);
            return false;
        }
        assert (false) : sFPersistence;
        return false;
    }

    public String toString() {
        return null;
    }

    /** load: the main file or its newest good backup; never writes (the jar wrote an empty file here on a failure) */
    private boolean e(String string, final String string2, boolean bl2) {
        try {
            DfPrefsIO.Loaded got = DfPrefsIO.load(string, new DfPrefsIO.Parser() {
                public Object parse(byte[] data) throws Exception {
                    lkq t = new lkq();
                    new enq().a(data, string2, t);
                    return t;
                }
            });
            if (got == null) {
                Out.j(bl2 ? 4 : 5, "loading '" + string + "' failed: no readable file or backup");
                return false;
            }
            this.aOD = (lkq)got.tree;
            return true;
        }
        catch (Throwable throwable) {
            Out.j(bl2 ? 4 : 5, "loading '" + string + "' failed: " + throwable.toString());
            return false;
        }
    }

    public boolean y(String string, String string2) {
        try {
            cuj cuj2 = new cuj();
            Document document = cuj2.ajB();
            hhc hhc2 = new hhc(0, 1, 0);
            Element element = cuj2.a(document, string2, hhc2);
            document.appendChild(element);
            for (Object o : this.aOD) {
                this.a((lkq)o, element, document);
            }
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            PrintStream printStream = new PrintStream((OutputStream)bytes);
            if (!gbw.a(document, printStream)) {
                throw new iyg("Error writing " + string);
            }
            printStream.flush();
            bytes.flush();
            if (!DfPrefsIO.write(string, bytes.toByteArray())) {
                throw new iyg("Error writing " + string);
            }
        }
        catch (Exception exception) {
            dkh.c(4, "DfPrefs", "saving " + string + " failed: " + exception);
            return false;
        }
        return true;
    }

    private void a(lkq lkq2, Node node, Document document) {
        assert (eoq.ij(lkq2.bD));
        if (lkq2.isLeaf()) {
            return;
        }
        Element element = document.createElement(lkq2.bD);
        node.appendChild(element);
        if (lkq2.size() == 1 && ((lkq)lkq2.get(0)).isLeaf()) {
            Attr attr = document.createAttribute("Value");
            attr.setNodeValue(((lkq)lkq2.get((int)0)).bD);
            element.setAttributeNode(attr);
        } else {
            for (Object o : lkq2) {
                this.a((lkq)o, element, document);
            }
        }
    }

    private static void a(SFPersistence sFPersistence, lkq lkq2) {
        for (Object o : lkq2) {
            lkq lkq3 = (lkq)o;
            if (lkq3.size() == 1 && ((lkq)lkq3.get(0)).size() == 0) {
                lkq object = (lkq)lkq3.get(0);
                String string = object.bD;
                String string2 = sFPersistence.persist(lkq3.bD, string);
                assert (string2.equals(string));
                continue;
            }
            SFPersistence scope = sFPersistence.newScope(lkq3.bD);
            fbp.a(scope, lkq3);
        }
    }
}
