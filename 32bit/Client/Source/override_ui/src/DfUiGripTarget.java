// override_ui: what a corner resize grip (DfUiHotbarGrip) drives. Implemented by the action bar (DfUiHotbar) and the
// browser windows (DfUiBrowserWindow: JOURNAL, CLANS, HELP, BOARDS). Source/notes/ui_overhaul.md sections 5 and 6.
public interface DfUiGripTarget {
    /** true = the grip is hidden and inert (its corner then behaves as background) */
    boolean gripLocked();

    /** the grip is dragged: (w, h) = where the bottom-right corner of the grip's PARENT should be, in its coordinates */
    void gripTo(int w, int h);

    /** release / capture loss */
    void gripDone();
}
