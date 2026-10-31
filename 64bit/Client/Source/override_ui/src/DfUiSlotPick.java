// override_ui (Action Bar Settings, drag and drop, 2026-10-22): a bar grid (hlw) used as a picture in the settings window
// hands slot clicks to the window (select the slot) instead of firing the slot. Drops, Ctrl+drops, swaps and drag-out stay
// the grid's own (the game's drag sources only drop onto hlw).
public interface DfUiSlotPick {
    /** slot (row) of set (col) was clicked in the picture */
    void picked(int row, int col);

    /** a message from the grid (drops: "Added to set 1, slot 3 ...") */
    void gridSays(String text, boolean warn);
}
