// override_ui (2026-10-23, owner report: "a letter bound to an action fires while I type in the chat box and pulls me out
// of it"; Source/notes/text_focus_keys.md): is the player typing into a text field right now?
//
// The input router (gze) keeps keys away from the game's actions while a text field has focus, but it only learns that
// from the GUI's text-focus flag (hnf.bsS() -> bcs.Jj -> blq.cO -> message gqh -> gze.cDK). That flag is a single slot that
// any text component's focus-lost path clears (hnf.a(false, x) sets it to null whatever it held), and it reaches the router
// a message later. This class asks the GUI directly instead: the registered text focus, OR the live focus chain from the
// GUI root (hnf.iqK -> alc.ym() -> ...) passing through a focused text component - the game's text inputs eqs / ins / gwg
// (chat input, search boxes, every edit field) and the embedded browser cnu. Any focused text component counts, not only
// the chat. Called by gze on every key; never throws (false when the GUI is not up).
public final class DfTextFocus {
    private DfTextFocus() {
    }

    /** true while a text field (or the browser) owns the keyboard */
    public static boolean active() {
        try {
            amh a = amh.aHw;
            if (a == null) return false;
            bcs gui = a.cM();
            if (gui == null || !gui.isConstructed()) return false;
            if (gui.bsS() != null) return true;
            eqi c = gui.iqK;
            for (int depth = 0; c != null && depth < 64; depth++) {
                if (isText(c) && c.isInitialized() && c.isFocusOwner()) return true;
                if (!(c instanceof alc)) break;
                c = ((alc) c).ym();
            }
        } catch (Throwable e) {
            // the GUI is being built or torn down: no text focus
        }
        return false;
    }

    /** the game's text input components (and the embedded browser, which takes typed text too) */
    public static boolean isText(Object c) {
        return c instanceof eqs || c instanceof ins || c instanceof gwg || c instanceof cnu;
    }
}
