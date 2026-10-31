// override_ui (Action Bar Settings, 2026-10-22, Source/notes/ui_overhaul.md 5g): the bar-wide switches the settings
// window adds. Pure Java (the simulator reads the defaults). Persisted by DfUiHotbar.persistentPersist in the bar
// window's scope of gui_persistence.xml (keys KeyLabels, CdSeconds, WeaponDraw, ParryToggle; files without them read the
// defaults). Every change is saved within ~1.5 s (DfUiBarSave), not only on a clean exit.
public final class DfUiBarPrefs {
    private DfUiBarPrefs() {
    }

    public static final boolean DEF_KEY_LABELS = true;
    public static final boolean DEF_CD_SECONDS = true;
    public static final boolean DEF_WEAPON_DRAW = true;
    /** parry: false = Hold (the game's own behaviour: up while the key is held), true = Toggle (tap up, tap down) */
    public static final boolean DEF_PARRY_TOGGLE = false;

    /** key badges on the slots (hlw.badgeText) */
    public static boolean keyLabels = DEF_KEY_LABELS;
    /** seconds left over a cooling slot (lto tick); the sweep stays either way */
    public static boolean cdSeconds = DEF_CD_SECONDS;
    /** master switch of DfUiWeaponChain for weapon slots (each slot also has its own "draw on press") */
    public static boolean weaponDraw = DEF_WEAPON_DRAW;
    /** Parry: Hold / Toggle (Source/notes/actionbar_pairs_parry.md); read by jhk on the game-logic side, hence volatile */
    public static volatile boolean parryToggle = DEF_PARRY_TOGGLE;

    public static void reset() {
        keyLabels = DEF_KEY_LABELS;
        cdSeconds = DEF_CD_SECONDS;
        weaponDraw = DEF_WEAPON_DRAW;
        parryToggle = DEF_PARRY_TOGGLE;
    }
}
