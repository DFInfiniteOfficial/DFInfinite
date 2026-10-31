// override_ui (Action Bar Settings): who owns DfUiBindMode's capture - the bar (hover-to-bind: the slot under the
// pointer) or the settings window (the slot picked in its picture, one key and done).
public interface DfUiBindTarget {
    /** a message for the player (warn = amber) */
    void bindStatus(String text, boolean warn);

    /** a key was pressed (null = Backspace / Delete: clear) */
    void bindKey(lmh key);

    /** the mode ended (Esc, the key button, the window closed, or another owner took over) */
    void bindEnded();
}
