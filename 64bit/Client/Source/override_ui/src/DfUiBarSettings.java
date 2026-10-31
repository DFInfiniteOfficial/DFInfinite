// override_ui (Action Bar Settings, 2026-10-22; owner: "the Action Bar needs its own Settings UI ... a gear cog ... that
// really lets the user get into customizing it ... intuitive ... hints or discreet tooltips"; Source/notes/ui_overhaul.md
// section 5g, mock-ups Source/override_ui/actionbar_mockups/settings_*.png).
//
// One window, three pages on a left rail:
//   Bar   - bars shown 1-3, shape (10x1 .. 1x10), slot size, which set each bar shows, lock, click sound, key labels,
//           cooldown seconds, weapon slots draw (master switch), Parry: Hold / Toggle (2026-10-23, DfUiBarParry).
//           Drives the open bar (DfUiHotbar setters).
//   Keys  - a picture of a set's 10 slots: click one, "Set key..." and press any key / mouse button (DfUiBindMode with
//           this window as the target), "Clear key"; what keys fire the slot, and how keys work.
//   Slots - the same picture: click a slot to edit what it does (entries, when pressed, cast type + equip first, after
//           use, weapon draw on press), "Reset this slot". This page replaces the step 6 slot options window
//           (DfUiSlotOptions, removed): Shift+click on a bar slot opens this page on that slot.
// Every non-obvious setting has a "?" with a hover tooltip that carries an example (also shown in the rail's message box
// when the "?" is clicked); hovering the control itself shows the same text. "Reset to defaults" (click twice) puts the
// bar-wide settings back to a new character's; slots and keys stay.
//
// Drag and drop (2026-10-22, owner: "drag a spell from the Spells window directly into the slots on the Action Bar
// Settings UI"; "all of the spell and skill icons accessible right within the Action Bar Settings UI"):
//   * the slot picture of Keys / Slots / Spells & skills is a real bar grid (hlw, one set, 44 px): the game's drag
//     sources (spells / skills windows, backpack, bar slots) drop only onto hlw, so a drop replaces, Ctrl+drop adds an
//     entry, slots swap by dragging inside the picture and a slot dragged out onto the world clears - all the grid's own
//     code; a click selects the slot here (hlw.dfPick, lto.eK) instead of firing it;
//   * page "Spells & skills": every skill and spell the character has (the player's own skill objects, gft, the same
//     ones the Spells / Skills windows show as known), in collapsible groups (2026-10-22, ui_overhaul.md 5i: spells by
//     magic school, skills by type - DfUiAbilityGroups), a scrolling list (wheel / scrollbar) instead of pages, Expand
//     all / Collapse all, searchable (a search opens every group with a match); the open groups are remembered
//     (gui_persistence.xml, the bar's scope, key AbOpen; the filter All / Spells / Skills as AbFilter); each icon is the game's
//     draggable skill icon (cew) - onto a slot here or onto the real bar; clicking a row puts it into the selected slot
//     (an empty slot takes it, a filled one gets it as another entry).
// The window is rebuilt on every change (the slot options pattern): close + open at the same place. Changes made
// elsewhere (drag / drop on the bar, the Options key bindings, Shift+1..0) mark it dirty and it is rebuilt on the next
// frame. Not part of the binary check (new class); the game classes it uses are the ones DfUiSlotOptions used.
// 2026-10-23 (Source/notes/actionbar_pairs_parry.md): every change is written to disk within ~1.5 s (DfUiBarSave); a
// weapon pair slot (fic.MODE_PAIR) shows Weapon / Off-hand with x to split instead of the entry list and When pressed.
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedList;
import java.util.List;
import java.util.Set;
import spenefett.gui.framework.components.controls.SFControlButton$Mode;
import spenefett.input.framework.winmsg.SFKeyModifier;
import spenefett.util.SFDimension;
import spenefett.util.SFPoint;
import spenefett.util.SFRectangle;
import spenefett.util.SFSize;

public final class DfUiBarSettings
extends eqn
implements DfUiBindTarget, DfUiSlotPick {
    static final int G = 8;
    static final int W = 880;
    static final int CLIENT_H = 640;
    static final int RAIL_W = 180;
    static final int KEY_ESC = 27;
    static final int PIC = 44;                 // slot size in the bar picture
    static final int PIC_GAP = 6;
    public static final int PAGE_BAR = 0, PAGE_KEYS = 1, PAGE_SLOTS = 2, PAGE_ABILITIES = 3, PAGE_IMPORT = 4;
    static final int AB_ROW = 40;              // one ability row in the browser (3 per line)
    static final int AB_HEAD = 30;             // a group's header (click: open / close)
    static final int AB_GAP = 6;               // space under a group
    static final int VP_CHROME = 34;           // the list viewport's border (2 x 8) + vertical scrollbar (18), as in /admin
    static final lzk CHEV_CLOSED = DfAdminSkin.sprite("sb_arrow_right_normal");
    static final lzk CHEV_OPEN = DfAdminSkin.sprite("sb_arrow_down_normal");
    static final eig TGL_ON = new eig(40, 20, "gui/dfui/hud/tgl_on_normal.dds", "gui/dfui/hud/tgl_on_pressed.dds");
    static final eig TGL_OFF = new eig(40, 20, "gui/dfui/hud/tgl_off_normal.dds", "gui/dfui/hud/tgl_off_pressed.dds");
    static final String[] PAGES = {"Bar", "Keys", "Slots", "Spells & skills", "Bind Importer"};
    static final String[] PAGE_SUBS = {"layout, size, behaviour", "which key fires a slot", "what each slot does", "drag them onto slots", "import bars + key binds"};

    // ---- texts (plain language; every hint carries an example) -------------------------------------------------------
    static final String[] H_BARS = {"Bars shown",
        "How many bars of 10 slots are on screen.",
        "Bar 1 always shows the active set; bars 2 and 3 each",
        "show the set you pick under Sets on the bars -",
        "e.g. potions and food always in view on bar 2."};
    static final String[] H_SHAPE = {"Shape",
        "Slots per row: 10 x 1 is one long row, 5 x 2 two rows",
        "of five, 1 x 10 a column - e.g. 2 x 5 at the screen edge.",
        "Dragging the corner grip of the bar does the same."};
    static final String[] H_SIZE = {"Slot size",
        "32 to 64 pixels, in steps of 4.",
        "The corner grip of the bar changes it too."};
    static final String[] H_SETS = {"Sets on the bars",
        "You have 10 sets of 10 slots. Bar 1 shows the active set:",
        "Shift+1..0 or the arrows on the bar switch it -",
        "e.g. set 1 for the sword, set 2 for spells.",
        "Bars 2 and 3 always show the set chosen here."};
    static final String[] H_LOCK = {"Lock the slots",
        "Locked: slots cannot be dragged off the bar or swapped",
        "by accident, and the corner grip is hidden.",
        "Using the slots works as always."};
    static final String[] H_SOUND = {"Click sound",
        "A short click when a slot fires, so you hear that the",
        "key was taken even when nothing happens on screen."};
    static final String[] H_LABELS = {"Key labels",
        "The key of each slot in its top corner (Q, S+E, M4...).",
        "Turn off for a cleaner bar once you know your keys."};
    static final String[] H_SECS = {"Cooldown seconds",
        "The dark sweep always shows a cooldown; this adds the",
        "seconds left in the middle of the slot - e.g. 12, then 3.5."};
    static final String[] H_WEAPON = {"Weapon slots: in your hands and drawn",
        "On: one press equips the weapon and draws it -",
        "e.g. press your bow slot while holding a sword:",
        "the bow comes out ready to shoot.",
        "Off: the game's way (equip, then press R)."};
    static final String[] H_PARRY = {"Parry: Hold or Toggle",
        "Hold: parry is up while you hold the parry key (V).",
        "Toggle: tap once to raise it, tap again to lower it -",
        "e.g. keep your shield up while you move and look around.",
        "Toggle drops by itself when the game ends parry",
        "(stamina out, death); the next tap raises it again.",
        "A Parry slot on the bar works the same way."};
    static final String[] H_PAIR = {"Weapon pair",
        "One press puts the weapon in your hands, the off-hand",
        "item on and draws - e.g. sword + shield on key 1.",
        "Make one: drop a shield onto a one-handed weapon slot",
        "(or the weapon onto a shield slot). Drop another",
        "weapon or shield on it to swap that half; x splits it."};
    static final String[] H_PAIR_PARRY = {"Parry with this key",
        "Tap: weapon and shield out together, drawn.",
        "Hold: the same, then you parry while you hold it.",
        "Already out: every press parries until you let go -",
        "e.g. sword + shield on 3: tap to arm, hold 3 to block.",
        "No separate parry key needed (V still works).",
        "Auto parry (Weapon card) is the other way: stays up."};
    static final String[] H_AUTOPARRY = {"Auto parry",
        "Once this weapon (or weapon + shield) is out and drawn,",
        "parry goes up by itself and stays up - e.g. one press",
        "on your sword + shield slot and you are blocking.",
        "It drops when the game ends parry (attack, stamina)",
        "or when you press the parry key. Overrides hold-to-parry."};
    static final String[] H_ROA = {"Bind Importer",
        "Copies another Darkfall character's action bar (all 10 sets,",
        "its weapon bar into set 10) and key binds into yours - e.g.",
        "your old Q, F1..F5 and Shift+ keys work here at once.",
        "Things Darkfall 1.0 does not have are skipped (listed).",
        "The old files are only read. Undo import puts yours back."};
    static final String[] H_RESET = {"Reset to defaults",
        "The Bar page goes back to a new character's bar:",
        "one bar of 10, 32 px, sets 1-3, unlocked; sound, key labels,",
        "seconds and weapon draw on, parry Hold. Slots and keys stay.",
        "Click twice to be sure."};
    static final String[] H_KEYSET = {"Sets",
        "Each set has its own 10 slots and each slot can have its",
        "own key. Pick a set with < > to see and change its keys."};
    static final String[] H_OWNKEY = {"A slot's own key",
        "fires that slot even when another set is active -",
        "e.g. Q always drinks your healing potion,",
        "whatever set the bar shows.",
        "Backspace or Delete while setting clears it; Esc cancels."};
    static final String[] H_ENTRIES = {"Entries",
        "A slot can hold up to 10 skills, spells or items.",
        "When pressed decides which one a press uses -",
        "e.g. three healing potions, best first."};
    static final String[] H_MODE = {"When pressed",
        "Normal: always the selected entry.",
        "Cycle: the next entry each press - e.g. three",
        "bolts in turn on one key.",
        "Priority: the first one you still have and can use -",
        "e.g. best healing potion first."};
    static final String[] H_CAST = {"Cast",
        "Normal: the key readies it; aim and click to use it.",
        "Quick: hold the key to aim or charge, let go to fire.",
        "Auto: the key readies it and fires it at once.",
        "Release: the key readies it, letting go fires it."};
    static final String[] H_EQUIP = {"Equip first",
        "The skill waits until that weapon is in your hands and",
        "drawn - e.g. Power Shot with your bow: one press swaps",
        "from the sword to the bow and shoots.",
        "Hold the weapon, then press Weapon in hand."};
    static final String[] H_AFTER = {"After it is used",
        "Switch the whole bar to another set once this slot has",
        "fired - e.g. a Bow slot that then shows your archery set.",
        "'stay' keeps the set you are on."};
    static final String[] H_DRAW = {"Draw on press",
        "On: one press puts this weapon in your hands, drawn.",
        "Off: the game's plain equip (then press R to draw)."};
    static final String[] H_PICTURE = {"The slots of this set",
        "Click a slot to pick it. Drag spells, skills or items",
        "onto it from here, the Spells / Skills windows or",
        "your backpack - e.g. Ctrl+drop a second potion to",
        "add it as another entry. Drag a slot out to clear it."};
    static final String[] H_BROWSER = {"Spells and skills",
        "Everything your character knows, in groups: spells by",
        "magic school, skills by type. Click a group to open or",
        "close it; the wheel scrolls. Drag an icon onto a slot",
        "here or on the bar, or click a row to put it into the",
        "selected slot - e.g. pick slot 6, open Fire Magic, click",
        "Fireball. A search opens every group with a match."};
    /** the "How it works" card (title bar "?"): the core actions, in the order a new player needs them */
    static final String[] HELP = {
        "Drag a spell, skill or item onto a slot - here or on your bar.",
        "Hold Ctrl while dropping to add it as another entry of that slot.",
        "Drag a slot off the bar to clear it.",
        "1 .. 0 fire the slots of the active set; Shift+1 .. 0 or < > switch sets.",
        "Keys page: click a slot, then Set key... and press a key.",
        "Shift+click a slot on your bar: Slots page. Ctrl+click: its entries."};
    static final String[] H_HELP = {"How it works",
        "The six things to know about the action bar.",
        "Shown once on your first visit; this ? opens it again."};
    static final String[] H_CLOSE = {"Close", "Esc closes it too. Changes are already saved."};
    static final String[] H_GROUP_TIP = {"Click to open or close this group.",
        "Your open groups are remembered."};
    static final String[] H_RESET_SLOT = {"Reset this slot",
        "When pressed, cast, equip first, after use and draw",
        "go back to normal. The entries stay."};
    static final String[] MODE_HELP = {"Uses the selected entry.", "Uses the next entry each time.",
        "Uses the first entry you still have."};
    static final String[] CAST_HELP = {"The key readies it; aim and click.", "Hold the key to aim, let go to fire.",
        "The key readies it and fires at once.", "The key readies it, letting go fires."};

    // ---- state kept between openings ---------------------------------------------------------------------------------
    private static DfUiBarSettings instance;
    private static int page = PAGE_BAR;
    private static int set = 0;              // set shown in the picture (Keys / Slots)
    private static int slot = 0;             // slot picked in the picture (row of the model)
    private static String msg = "";
    private static boolean msgWarn;
    private static long resetArmed;
    private static String search = "";
    private static int abGroup = 0;           // 0 all, 1 spells, 2 skills (persisted: AbFilter)
    private static final Set abOpen = new HashSet();     // open group keys (DfUiAbilityGroups.key; persisted: AbOpen)
    private static final Set abHidden = new HashSet();   // while searching: groups closed for this search
    private static int abScroll = 0;                     // the list's scroll offset, kept across window rebuilds
    private static boolean helpOpen;                     // the "How it works" card is shown
    static boolean helpSeen;                             // shown once per character (persisted: HelpSeen)

    private final DfAdminSkin sk;
    private Win win;
    private hfa root;
    private boolean capturing;
    private boolean rebuilding;
    private boolean acting;
    private boolean dirty;
    private final List hints = new ArrayList();     // {eqi, String[]} pairs, flattened
    private final kii escCb = new kii() {
        public boolean cO() {
            if (DfUiBarSettings.this.aGQ()) DfUiBarSettings.this.hA(false);
            return true;
        }
    };
    private final hcz onExternal = new hcz() {
        public void w() {
            DfUiBarSettings.this.markDirty();
        }
    };
    private final hcz onFrame = new hcz() {
        public void w() {
            DfUiBarSettings.this.frame();
        }
    };
    private boolean frameHooked;
    private bpb searchEdit;
    private cvv results;                      // the scrolling list (viewport) of the Spells & skills page
    private int resX, resY, resW, resH;
    private int panelH;
    private int pendingScroll = -1;           // applied on the next frame (the new viewport is laid out by then)
    private boolean refillPending;
    private String shownSearch = "";
    private final hcz onPoll = new hcz() {
        public void w() {
            DfUiBarSettings.this.poll();
        }
    };
    private boolean polling;

    private DfUiBarSettings(bcs ud) {
        super(ud, null, "DFUI_BAR_SETTINGS", 276, null);
        this.sk = new DfAdminSkin(ud);
    }

    private static DfUiBarSettings get(bcs ud) {
        if (instance == null || instance.Ud != ud) instance = new DfUiBarSettings(ud);
        return instance;
    }

    /** the gear on the bar: open (on the last page, or pg if >= 0); a second press closes */
    static void open(bcs ud, int pg) {
        try {
            DfUiBarSettings s = get(ud);
            if (pg < 0 && s.aGQ()) {
                s.hA(false);
                return;
            }
            if (pg >= 0) page = pg;
            if (!helpSeen) {                                     // first visit: the core actions, once
                helpSeen = true;
                helpOpen = true;
            }
            s.show();
        } catch (Throwable t) {
            dkh.c(4, "DfUiBarSettings", "open: " + t);
        }
    }

    /** Shift+click on a bar slot: the Slots page on that slot */
    static void openSlot(bcs ud, int row, int col) {
        try {
            DfUiBarSettings s = get(ud);
            page = PAGE_SLOTS;
            set = col;
            slot = row;
            s.show();
        } catch (Throwable t) {
            dkh.c(4, "DfUiBarSettings", "openSlot: " + t);
        }
    }

    private void show() {
        if (this.aGQ()) {
            this.rebuild();
        } else {
            this.hA(true);
        }
    }

    private lxf model() {
        return this.Ud.cN().aHP;
    }

    private fic picked() {
        return this.model().dfSlot(slot, set);
    }

    private String slotName(int row) {
        return String.valueOf((row + 1) % 10);
    }

    // ---- window ------------------------------------------------------------------------------------------------------

    final class Win
    extends egc {
        Win(SFPoint pos, SFSize size) {
            super(DfUiBarSettings.this.Ud, (String)null, pos, size, DfUiBarSettings.this.sk.windowFrame);
        }

        @Override
        protected void A() {
            super.A();
            DfUiBarSettings.this.hook(true);
            DfUiBarSettings.this.pollHook(page == PAGE_ABILITIES);
        }

        @Override
        protected void B() {
            DfUiBarSettings.this.pollHook(false);
            DfUiBarSettings.this.hook(false);
            super.B();
        }

        /** hover: the hint of the "?" or control under the pointer */
        @Override
        protected void cK() {
            SFPoint p = this.aFW();
            boolean inList = DfUiBarSettings.this.inList(this, p);   // rows scrolled out of view never answer
            List ic = inList ? DfUiBarSettings.this.abIcons : new ArrayList();
            for (int i = 0; i < ic.size(); i++) {               // a browser icon: the game's own skill tooltip
                eqi c = (eqi)ic.get(i);
                try {
                    if (c.isInitialized() && c.contains(c.b(this, p))) {
                        super.cK();
                        return;
                    }
                } catch (Throwable t) {
                    // removed
                }
            }
            List h = new ArrayList(DfUiBarSettings.this.hints);
            if (inList) h.addAll(0, DfUiBarSettings.this.abHints);
            for (int i = 0; i + 1 < h.size(); i += 2) {
                eqi c = (eqi)h.get(i);
                boolean hit;
                try {
                    hit = c.isInitialized() && c.contains(c.b(this, p));   // any depth (alc.a asserts a direct child)
                } catch (Throwable t) {
                    hit = false;
                }
                if (hit) {
                    String[] lines = (String[])h.get(i + 1);
                    LinkedList l = new LinkedList();
                    for (int k = 0; k < lines.length; k++) l.add(new az(((bcs)this.fvt).dED, lines[k]));
                    this.fvt.a(null, l);
                    return;
                }
            }
            super.cK();
        }
    }

    protected egc jT() {
        this.hints.clear();
        this.abIcons.clear();
        this.abHints.clear();
        this.searchEdit = null;
        this.results = null;
        this.helpPanel = null;
        int e = DfAdminSkinData.WINDOW_EDGE, barH = DfAdminSkinData.TITLE_BAR_H;
        int sw = this.Ud.iqK.getWidth(), sh = this.Ud.iqK.getHeight();
        SFSize size = new SFSize(W, Math.min(CLIENT_H + barH + e, sh - 16));
        SFPoint pos = this.Ud.e(new SFPoint(Math.max(0, (sw - W) / 2), Math.max(8, (sh - size.H) / 3)), size);
        this.win = new Win(pos, size);
        this.label(this.win, e + G, 0, W - 2 * e - 48, barH, this.sk.title, "Action Bar Settings");
        jat close = this.icon(this.win, W - e - G - 24, (barH - 24) / 2, this.sk.iconClose, new Act(0, 0));
        this.hint(close, H_CLOSE);
        bua help = this.button(this.win, W - e - G - 24 - 8 - HELP_BTN_W, (barH - 28) / 2, HELP_BTN_W, 28, helpOpen ? this.sk.btnPrimaryCard : this.sk.btnSecondaryCard, "? How it works", new Act(70, 0));
        this.hint(help, H_HELP);
        SFSize client = this.win.bWC();
        this.root = new hfa(this.Ud, null, SFPoint.ZERO, client, this.sk.panelWindow);
        this.win.y(this.root);
        try {
            this.buildRail(client.H);
            int x = RAIL_W + G * 2, cw = client.W - x - G * 2;
            if (page == PAGE_BAR) this.pageBar(x, cw);
            else if (page == PAGE_KEYS) this.pageKeys(x, cw);
            else if (page == PAGE_SLOTS) this.pageSlots(x, cw, client.H);
            else if (page == PAGE_IMPORT) this.pageImport(x, cw);
            else this.pageAbilities(x, cw, client.H);
            if (helpOpen) this.helpCard(client.W);
        } catch (Throwable t) {
            dkh.c(4, "DfUiBarSettings", "build page " + page + ": " + t);
            this.label(this.root, RAIL_W + G * 2, G * 2, 400, 22, this.sk.errText, "Could not build this page: " + t);
        }
        this.win.a(true, this.escCb, KEY_ESC, SFKeyModifier.SetOfNone);
        this.root.a(true, this.escCb, KEY_ESC, SFKeyModifier.SetOfNone);
        return this.win;
    }

    /** the "How it works" card: on top of the page's right side, accent border, closes with Got it or the ? again */
    static final int HELP_W = 470, HELP_LINE = 24, HELP_BTN_W = 136;

    private ids helpPanel;
    private int helpClientW;

    private void helpCard(int clientW) {
        this.helpClientW = clientW;
        int h = 48 + HELP.length * HELP_LINE + 46;
        int x = clientW - G * 2 - HELP_W, y = G;
        ids c = new ids(this.Ud, null, new SFPoint(x, y), new SFSize(HELP_W, h), this.sk.flatCard);
        c.c(new kkb(this.Ud, null, SFPoint.ZERO, new SFSize(HELP_W, h), this.sk.cardHiBorder));
        this.root.c(c);
        this.helpPanel = c;
        this.label(c, 16, 10, HELP_W - 32, 26, this.sk.subheading, "How the action bar works");
        for (int i = 0; i < HELP.length; i++) {
            int ly = 46 + i * HELP_LINE;
            this.label(c, 16, ly, 20, 20, this.sk.accentText, String.valueOf(i + 1));
            this.label(c, 38, ly, HELP_W - 54, 20, this.sk.bodyDim, HELP[i]);
        }
        this.button(c, HELP_W - 16 - 96, h - 40, 96, 30, this.sk.btnPrimaryCard, "Got it", new Act(70, 0));
    }

    // ---- left rail ---------------------------------------------------------------------------------------------------

    private void buildRail(int h) {
        ids rail = new ids(this.Ud, null, SFPoint.ZERO, new SFSize(RAIL_W, h), this.sk.flatRail);
        this.root.c(rail);
        int y = G * 2;
        for (int i = 0; i < PAGES.length; i++) {
            boolean on = i == page;
            this.button(rail, G, y, RAIL_W - G * 2, 48, on ? this.sk.btnNavActive : this.sk.btnNav, "", new Act(1, i));
            this.text(rail, G + 14, y + 4, RAIL_W - G * 2 - 20, 22, on ? this.sk.navActiveText : this.sk.navText, PAGES[i]);
            this.text(rail, G + 14, y + 25, RAIL_W - G * 2 - 20, 18, this.sk.small, PAGE_SUBS[i]);
            y += 56;
        }
        // message box: what the last action did, or the text of a clicked "?"
        int my = h - G * 2 - 32 - 22 - 132;
        if (msg.length() > 0) {
            ids box = new ids(this.Ud, null, new SFPoint(G, my), new SFSize(RAIL_W - G * 2, 126), this.sk.flatCard);
            box.c(new kkb(this.Ud, null, SFPoint.ZERO, new SFSize(RAIL_W - G * 2, 126), msgWarn ? this.sk.cardHiBorder : this.sk.cardBorder));
            rail.c(box);
            Txt t = new Txt(this.Ud, new SFPoint(G, 6), new SFSize(RAIL_W - G * 4, 114), this.sk.smallWrap, msg);
            box.c(t);
        }
        this.text(rail, G * 2, h - G * 2 - 32 - 22, RAIL_W - G * 4, 18, this.sk.small, "Changes apply at once");
        boolean armed = System.currentTimeMillis() - resetArmed < 5000L;
        // 2026-10-23: the button spans the rail (8 px margins) so "Reset defaults" has room in the game's real font
        bua r = this.button(rail, G, h - G * 2 - 32, RAIL_W - G * 2 - 30, 32, armed ? this.sk.btnDangerCard : this.sk.btnSecondaryCard,
                armed ? "Click again" : "Reset defaults", new Act(2, 0));
        this.hint(r, H_RESET);
        this.q(rail, RAIL_W - G - 22, h - G * 2 - 27, H_RESET);
    }

    // ---- Bar page ----------------------------------------------------------------------------------------------------

    private void pageBar(int x, int cw) {
        DfUiHotbar bar = DfUiHotbar.activeBar();
        int y = G * 2;
        int lx = 16, cx = 170;
        if (bar == null) {
            ids c = this.card(x, y, cw, 76);
            this.label(c, lx, 10, cw - 32, 22, this.sk.subheading, "The action bar is closed");
            this.label(c, lx, 40, cw - 32, 20, this.sk.bodyDim, "Open it from the menu bar to change its layout and sets here.");
            y += 76 + G * 2;
        } else {
            // layout
            ids c = this.card(x, y, cw, 150);
            this.label(c, lx, 8, 200, 24, this.sk.subheading, "Layout");
            this.label(c, lx, 40, 150, 28, this.sk.label, "Bars shown");
            for (int i = 1; i <= DfUiHotbar.MAX_BARS; i++) {
                bua b = this.button(c, cx + (i - 1) * 48, 40, 44, 28, bar.bars() == i ? this.sk.btnPrimaryCard : this.sk.btnSecondaryCard, String.valueOf(i), new Act(10, i));
                this.hint(b, H_BARS);
            }
            this.q(c, cx + 3 * 48 + 4, 43, H_BARS);
            this.label(c, lx, 78, 150, 28, this.sk.label, "Shape");
            for (int i = 0; i < DfUiHotbarLayout.WRAPS.length; i++) {
                int p = DfUiHotbarLayout.WRAPS[i];
                String t = p + " x " + DfUiHotbarLayout.rows(p);
                bua b = this.button(c, cx + i * 76, 78, 72, 28, bar.wrapPerRow() == p ? this.sk.btnPrimaryCard : this.sk.btnSecondaryCard, t, new Act(11, p));
                this.hint(b, H_SHAPE);
            }
            this.q(c, cx + 5 * 76 + 4, 81, H_SHAPE);
            this.label(c, lx, 114, 150, 28, this.sk.label, "Slot size");
            bua m = this.button(c, cx, 114, 32, 28, this.sk.btnSecondaryCard, "-", new Act(12, -DfUiHotbarLayout.STEP));
            this.label(c, cx + 40, 114, 64, 28, this.sk.bodyBold, bar.slotPx() + " px");
            bua pl = this.button(c, cx + 104, 114, 32, 28, this.sk.btnSecondaryCard, "+", new Act(12, DfUiHotbarLayout.STEP));
            this.hint(m, H_SIZE);
            this.hint(pl, H_SIZE);
            this.label(c, cx + 150, 114, cw - cx - 170, 28, this.sk.small, "or drag the corner grip of the bar");
            y += 150 + G * 2;

            // sets
            int rows = bar.bars();
            int ch = 44 + rows * 36;
            c = this.card(x, y, cw, ch);
            this.label(c, lx, 8, 220, 24, this.sk.subheading, "Sets on the bars");
            this.q(c, lx + 150, 11, H_SETS);
            for (int i = 0; i < rows; i++) {
                int ry = 42 + i * 36;
                int s = bar.barSet(i);
                this.label(c, lx, ry, 150, 28, this.sk.label, "Bar " + (i + 1));
                bua a = this.button(c, cx, ry, 32, 28, this.sk.btnSecondaryCard, "<", new Act(13, i * 100 + ((s + 9) % 10)));
                this.label(c, cx + 40, ry, 64, 28, this.sk.bodyBold, "Set " + (s + 1));
                bua b = this.button(c, cx + 104, ry, 32, 28, this.sk.btnSecondaryCard, ">", new Act(13, i * 100 + ((s + 1) % 10)));
                this.hint(a, H_SETS);
                this.hint(b, H_SETS);
                this.label(c, cx + 150, ry, cw - cx - 170, 28, this.sk.small,
                        i == 0 ? "the active set - Shift+1..0 and the arrows change it too" : "always shows this set");
            }
            y += ch + G * 2;
        }

        // behaviour (the switches work with the bar closed too)
        ids c = this.card(x, y, cw, 44 + 6 * 34);
        this.label(c, lx, 8, 220, 24, this.sk.subheading, "Behaviour");
        int ry = 42;
        if (bar != null) {
            this.toggle(c, lx, ry, bar.lockedBar(), "Lock the slots (no dragging out by accident)", new Act(14, 0), H_LOCK);
        } else {
            this.label(c, lx, ry, cw - 32, 28, this.sk.bodyDim, "Lock: open the action bar first");
        }
        ry += 34;
        this.toggle(c, lx, ry, DfUiSlotFx.isSoundOn(), "Click sound when a slot fires", new Act(15, 0), H_SOUND);
        ry += 34;
        this.toggle(c, lx, ry, DfUiBarPrefs.keyLabels, "Show key labels on the slots", new Act(16, 0), H_LABELS);
        ry += 34;
        this.toggle(c, lx, ry, DfUiBarPrefs.cdSeconds, "Show cooldown seconds", new Act(17, 0), H_SECS);
        ry += 34;
        this.toggle(c, lx, ry, DfUiBarPrefs.weaponDraw, "Weapon slots: in your hands and drawn in one press", new Act(18, 0), H_WEAPON);
        ry += 34;
        // Parry: Hold / Toggle (DfUiBarParry; the parry key a_Parry and a Parry slot on the bar)
        this.label(c, lx, ry, 150, 28, this.sk.label, "Parry");
        boolean tg = DfUiBarPrefs.parryToggle;
        bua ph = this.button(c, cx, ry, 72, 28, tg ? this.sk.btnSecondaryCard : this.sk.btnPrimaryCard, "Hold", new Act(19, 0));
        bua pt = this.button(c, cx + 76, ry, 72, 28, tg ? this.sk.btnPrimaryCard : this.sk.btnSecondaryCard, "Toggle", new Act(19, 1));
        this.hint(ph, H_PARRY);
        this.hint(pt, H_PARRY);
        this.q(c, cx + 156, ry + 3, H_PARRY);
        this.label(c, cx + 186, ry, cw - cx - 202, 28, this.sk.small, tg ? "tap to raise, tap to lower" : "up while the key is held");
    }

    // ---- Keys page ---------------------------------------------------------------------------------------------------

    private void pageKeys(int x, int cw) {
        int y = G * 2;
        int lx = 16;
        ids c = this.card(x, y, cw, 150);
        this.setPicker(c, lx, 8, H_KEYSET);
        this.picture(c, lx, 44, true);
        this.label(c, lx, 118, cw - 32, 20, this.sk.small, "Click a slot, then Set key... and press the key or mouse button you want (Shift / Ctrl / Alt work too).");
        y += 150 + G * 2;

        fic f = this.picked();
        List l = f.dfList();
        String what = l.isEmpty() ? "empty" : DfUiSlotList.name(l.get(Math.min(f.dfCurrent(), l.size() - 1)));
        c = this.card(x, y, cw, 136);
        this.label(c, lx, 8, cw - 32, 24, this.sk.subheading, "Set " + (set + 1) + ", slot " + this.slotName(slot) + ": " + this.fit(what, cw - 220));
        this.label(c, lx, 42, 130, 22, this.sk.label, "Keys that fire it");
        String own = DfUiKeys.label(hlw.binding(this.Ud, fti.gSw[set][slot]));
        String rowKey = DfUiKeys.label(hlw.binding(this.Ud, fti.gSv[slot]));
        boolean active = set == this.model().lAA.getValue();
        this.label(c, 150, 42, 60, 22, own.length() > 0 ? this.sk.accentText : this.sk.bodyDim, own.length() > 0 ? own : "none");
        this.label(c, 214, 42, cw - 240, 22, this.sk.small, own.length() > 0 ? "its own key, fires it from any set" : "no key of its own yet");
        this.label(c, 150, 66, 60, 22, this.sk.bodyBold, rowKey.length() > 0 ? rowKey : "-");
        this.label(c, 214, 66, cw - 240, 22, this.sk.small, "slot " + this.slotName(slot) + " of the active set" + (active ? " (this set is active)" : " (when set " + (set + 1) + " is active)"));
        bua sk1 = this.button(c, lx, 96, 170, 30, this.capturing ? this.sk.btnDangerCard : this.sk.btnPrimaryCard,
                this.capturing ? "Press a key... (Esc)" : "Set key...", new Act(20, 0));
        bua sk2 = this.button(c, lx + 178, 96, 110, 30, this.sk.btnSecondaryCard, "Clear key", new Act(21, 0));
        this.hint(sk1, H_OWNKEY);
        this.hint(sk2, H_OWNKEY);
        this.q(c, lx + 296, 100, H_OWNKEY);
        y += 136 + G * 2;

        c = this.card(x, y, cw, 160);
        this.label(c, lx, 8, cw - 32, 24, this.sk.subheading, "How keys work");
        String[] lines = {"1 .. 0 fire the slots of the active set.  Shift+1 .. 0 switch sets.",
            "A slot can also have its own key: it fires that slot from any set.",
            "Taking a key that does something else moves it here and tells you which action lost it.",
            "Never taken: GUI mode, chat, attack (left mouse), movement - change those in Options.",
            "Shortcut on the bar: the key button, then point at a slot and press a key (Esc ends)."};
        for (int i = 0; i < lines.length; i++) {
            this.label(c, lx, 40 + i * 22, cw - 32, 20, i < 2 ? this.sk.body : this.sk.small, lines[i]);
        }
    }

    // ---- Slots page --------------------------------------------------------------------------------------------------

    private void pageSlots(int x, int cw, int h) {
        int y = G * 2;
        int lx = 16;
        ids c = this.card(x, y, cw, 128);
        this.setPicker(c, lx, 8, H_KEYSET);
        this.wrap(c, lx + 170, 4, cw - lx - 190, 36, "Click a slot to change it; drop spells, skills or items on it. Shift+click on the bar opens this page.");
        this.picture(c, lx, 44, false);
        y += 128 + G * 2;

        fic f = this.picked();
        List l = f.dfList();
        if (l.isEmpty()) {
            c = this.card(x, y, cw, 104);
            this.label(c, lx, 8, cw - 32, 24, this.sk.subheading, "Set " + (set + 1) + ", slot " + this.slotName(slot) + " is empty");
            this.label(c, lx, 42, cw - 32, 20, this.sk.body, "Drag a skill, spell or item from its window onto this slot of your bar.");
            this.label(c, lx, 66, cw - 32, 20, this.sk.small, "Hold Ctrl while dropping to add more to a slot that already has one (up to " + fic.MAX_ENTRIES + ").");
            return;
        }

        if (f.dfIsPair()) {
            this.pageSlotsPair(f, x, y, cw);
            return;
        }

        // left: entries
        int lw = 268;                                   // 2026-10-23: 300 left the four Cast buttons too narrow for their text
        int eh = 44 + l.size() * 32 + 28 + 70;
        c = this.card(x, y, lw, eh);
        this.label(c, lx, 8, 200, 24, this.sk.subheading, "Entries  " + l.size() + " / " + fic.MAX_ENTRIES);
        this.q(c, lx + 150, 11, H_ENTRIES);
        for (int i = 0; i < l.size(); i++) {
            int ry = 42 + i * 32;
            boolean cur = i == f.dfCurrent();
            int nw = lw - 16 - 3 * 30 - 12;
            this.button(c, 8, ry, nw, 28, cur ? this.sk.btnPrimaryCard : this.sk.btnSecondaryCard, this.fit(DfUiSlotList.name(l.get(i)), nw - 16), new Act(30, i));
            if (l.size() > 1) {
                this.button(c, 8 + nw + 4, ry + 1, 26, 26, this.sk.btnPickCard, "^", new Act(31, i));
                this.button(c, 8 + nw + 34, ry + 1, 26, 26, this.sk.btnPickCard, "v", new Act(32, i));
            }
            this.button(c, 8 + nw + 64, ry + 1, 26, 26, this.sk.btnDangerCard, "x", new Act(33, i));
        }
        int fy = 42 + l.size() * 32;
        this.label(c, lx, fy, lw - 32, 20, this.sk.small, l.size() > 1 ? "Click an entry to use it next." : "One entry. Add more to switch between them.");
        ids add = new ids(this.Ud, null, new SFPoint(8, fy + 26), new SFSize(lw - 16, 64), this.sk.flatInput);
        add.c(new kkb(this.Ud, null, SFPoint.ZERO, new SFSize(lw - 16, 64), this.sk.cardBorder));
        c.c(add);
        this.label(add, 10, 4, lw - 36, 18, this.sk.bodyBold, "Add more:");
        this.label(add, 10, 22, lw - 36, 18, this.sk.small, "Hold Ctrl and drag a skill, spell or item");
        this.label(add, 10, 40, lw - 36, 18, this.sk.small, "onto this slot on your bar. Up to " + fic.MAX_ENTRIES + ".");

        // right: settings
        int rx = x + lw + 12, rw = cw - lw - 12;
        int ry = y;
        c = this.card(rx, ry, rw, 96);
        this.label(c, lx, 8, 200, 24, this.sk.subheading, "When pressed");
        this.q(c, lx + 130, 11, H_MODE);
        String[] modes = {"Normal", "Cycle", "Priority"};
        int bw = (rw - 32 - 8) / 3;
        for (int i = 0; i < 3; i++) {
            bua b = this.button(c, lx + i * (bw + 4), 40, bw, 28, f.dfMode() == i ? this.sk.btnPrimaryCard : this.sk.btnSecondaryCard, modes[i], new Act(34, i));
            this.hint(b, H_MODE);
        }
        this.label(c, lx, 72, rw - 32, 18, this.sk.small, MODE_HELP[f.dfMode()]);
        ry += 96 + G;

        if (this.hasSkill(l)) {
            c = this.card(rx, ry, rw, 152);
            this.label(c, lx, 8, 200, 24, this.sk.subheading, "Cast");
            this.q(c, lx + 50, 11, H_CAST);
            int cbw = (rw - 32 - 12) / 4;
            for (int i = 0; i < 4; i++) {
                bua b = this.button(c, lx + i * (cbw + 4), 40, cbw, 28, f.dfCast() == i ? this.sk.btnPrimaryCard : this.sk.btnSecondaryCard, fic.CAST_NAMES[i], new Act(35, i));
                this.hint(b, H_CAST);
            }
            this.label(c, lx, 72, rw - 32, 18, this.sk.small, CAST_HELP[f.dfCast()]);
            inm wpn = f.dfWeapon();
            this.label(c, lx, 96, 90, 22, this.sk.label, "Equip first:");
            this.q(c, lx + 92, 97, H_EQUIP);
            this.label(c, lx + 122, 96, rw - lx - 140, 22, wpn == null ? this.sk.bodyDim : this.sk.body, wpn == null ? "nothing" : this.fit(DfUiSlotList.name(wpn), rw - lx - 140));
            bua b1 = this.button(c, lx, 120, 140, 26, this.sk.btnSecondaryCard, "Weapon in hand", new Act(36, 0));
            bua b2 = this.button(c, lx + 146, 120, 70, 26, this.sk.btnSecondaryCard, "Clear", new Act(36, 1));
            this.hint(b1, H_EQUIP);
            this.hint(b2, H_EQUIP);
            ry += 152 + G;
        }

        c = this.card(rx, ry, rw, 82);
        this.label(c, lx, 8, 200, 24, this.sk.subheading, "After it is used");
        this.q(c, lx + 140, 11, H_AFTER);
        this.label(c, lx, 44, 130, 28, this.sk.label, "Switch the bar to");
        int sw = f.dfSwitchSet();                               // -1 stay, 0..9
        bua a = this.button(c, lx + 136, 44, 32, 28, this.sk.btnSecondaryCard, "<", new Act(37, sw <= -1 ? 9 : sw - 1));
        this.label(c, lx + 176, 44, 64, 28, this.sk.bodyBold, sw < 0 ? "stay" : "Set " + (sw + 1));
        bua b = this.button(c, lx + 240, 44, 32, 28, this.sk.btnSecondaryCard, ">", new Act(37, sw >= 9 ? -1 : sw + 1));
        this.hint(a, H_AFTER);
        this.hint(b, H_AFTER);
        ry += 82 + G;

        if (this.hasWeapon(l)) {
            c = this.card(rx, ry, rw, 116);
            this.label(c, lx, 8, 200, 24, this.sk.subheading, "Weapon");
            this.toggle(c, lx, 44, f.dfDrawWeapon(), "Draw on press", new Act(38, 0), H_DRAW);
            if (!DfUiBarPrefs.weaponDraw) {
                this.label(c, lx + 180, 44, rw - lx - 196, 28, this.sk.warnText, "off for every slot (Bar page)");
            }
            this.toggle(c, lx, 78, f.dfAutoParry(), "Auto parry", new Act(43, 0), H_AUTOPARRY);
            ry += 116 + G;
        }

        bua rs = this.button(this.root, x + cw - 170, ry, 170, 30, this.sk.btnSecondaryCard, "Reset this slot", new Act(39, 0));
        this.hint(rs, H_RESET_SLOT);
    }

    /** Slots page for a weapon pair: Weapon / Off-hand (x splits), what a press does, after use, draw on press */
    private void pageSlotsPair(fic f, int x, int y, int cw) {
        int lx = 16;
        int lw = 268;
        ids c = this.card(x, y, lw, 44 + 2 * 32 + 70);
        this.label(c, lx, 8, 200, 24, this.sk.subheading, "Weapon pair");
        this.q(c, lx + 116, 11, H_PAIR);
        String[] what = {"Weapon", "Off-hand"};
        inm[] it = {f.dfPairMain(), f.dfPairOff()};
        for (int i = 0; i < 2; i++) {
            int ry = 42 + i * 32;
            this.label(c, lx, ry, 70, 28, this.sk.label, what[i]);
            int nw = lw - 16 - 70 - 34;
            this.label(c, lx + 72, ry, nw - 8, 28, this.sk.body, this.fit(DfUiSlotList.name(it[i]), nw - 8));
            bua b = this.button(c, lw - 8 - 26, ry + 1, 26, 26, this.sk.btnDangerCard, "x", new Act(33, i));
            this.hint(b, new String[]{"Split the pair", "Removes the " + what[i].toLowerCase() + "; the other item stays on the slot."});
        }
        this.label(c, lx, 42 + 64 + 4, lw - 32, 18, this.sk.small, "Drop another weapon or shield on the");
        this.label(c, lx, 42 + 64 + 24, lw - 32, 18, this.sk.small, "slot to swap that half. x splits it.");

        int rx = x + lw + 12, rw = cw - lw - 12;
        int ry = y;
        c = this.card(rx, ry, rw, 176);
        this.label(c, lx, 8, 200, 24, this.sk.subheading, "When pressed");
        this.label(c, lx, 40, rw - 32, 20, this.sk.body, "Weapon in your hands, off-hand on,");
        this.label(c, lx, 62, rw - 32, 20, this.sk.body, (f.dfDrawWeapon() && DfUiBarPrefs.weaponDraw) ? "then drawn - in one press." : "not drawn (press R to draw).");
        this.toggle(c, lx, 92, f.dfPairParry() && !f.dfAutoParry(), "Parry with this key", new Act(42, 0), H_PAIR_PARRY);
        String[] how = f.dfAutoParry() ? new String[]{"Off: Auto parry (Weapon card) is on - parry goes",
                "up by itself after each press and stays up."}
            : f.dfPairParry() ? new String[]{"Tap: both out. Hold: both out, then parry while held.",
                "Already out: every press parries until you let go."}
            : new String[]{"Each press only brings both out (V parries).", ""};
        this.label(c, lx, 126, rw - 32, 18, this.sk.small, how[0]);
        this.label(c, lx, 146, rw - 32, 18, this.sk.small, how[1]);
        ry += 176 + G;

        c = this.card(rx, ry, rw, 82);
        this.label(c, lx, 8, 200, 24, this.sk.subheading, "After it is used");
        this.q(c, lx + 140, 11, H_AFTER);
        this.label(c, lx, 44, 130, 28, this.sk.label, "Switch the bar to");
        int sw = f.dfSwitchSet();
        bua a = this.button(c, lx + 136, 44, 32, 28, this.sk.btnSecondaryCard, "<", new Act(37, sw <= -1 ? 9 : sw - 1));
        this.label(c, lx + 176, 44, 64, 28, this.sk.bodyBold, sw < 0 ? "stay" : "Set " + (sw + 1));
        bua b = this.button(c, lx + 240, 44, 32, 28, this.sk.btnSecondaryCard, ">", new Act(37, sw >= 9 ? -1 : sw + 1));
        this.hint(a, H_AFTER);
        this.hint(b, H_AFTER);
        ry += 82 + G;

        c = this.card(rx, ry, rw, 116);
        this.label(c, lx, 8, 200, 24, this.sk.subheading, "Weapon");
        this.toggle(c, lx, 44, f.dfDrawWeapon(), "Draw on press", new Act(38, 0), H_DRAW);
        if (!DfUiBarPrefs.weaponDraw) {
            this.label(c, lx + 180, 44, rw - lx - 196, 28, this.sk.warnText, "off for every slot (Bar page)");
        }
        this.toggle(c, lx, 78, f.dfAutoParry(), "Auto parry", new Act(43, 0), H_AUTOPARRY);
    }

    // ---- Rise of Agon import page (DfUiRoaImport) ---------------------------------------------------------------------------

    private static List roaChars;                 // found characters (listed once per opening of the page)
    private static int roaPick = -1;
    private static DfUiRoaImport.Plan roaPlan;
    private static String roaErr;

    private void pageImport(int x, int cw) {
        int y = G * 2, lx = 16;
        lzf table = this.Ud.bAv;
        DfUiRoaImport.Known k = DfUiRoaImport.live(table);
        if (roaChars == null) {
            roaChars = DfUiRoaImport.characters(DfUiRoaImport.defaultRoot(), k);
            roaPick = -1;
            roaPlan = null;
        }
        int n = Math.min(5, roaChars.size());
        int ch = 74 + Math.max(1, n) * 40;
        ids c = this.card(x, y, cw, ch);
        this.label(c, lx, 8, cw - 32, 24, this.sk.subheading, "Characters found on this PC");
        this.q(c, lx + 290, 11, H_ROA);
        this.label(c, lx, 36, cw - 32, 20, this.sk.small, "Read only - pick one to see what would be imported.");
        if (roaChars.isEmpty()) {
            this.label(c, lx, 66, cw - 32, 22, this.sk.bodyDim, "None found on this PC.");
        }
        java.text.SimpleDateFormat df = new java.text.SimpleDateFormat("d MMM yyyy");
        for (int i = 0; i < n; i++) {
            DfUiRoaImport.Char r = (DfUiRoaImport.Char)roaChars.get(i);
            int ry = 62 + i * 40;
            this.button(c, lx, ry, 250, 34, i == roaPick ? this.sk.btnPrimaryCard : this.sk.btnSecondaryCard,
                    "Character " + r.id + "  (" + r.filled + " slots)", new Act(80, i));
            this.label(c, lx + 262, ry, cw - lx - 280, 18, this.sk.small, "saved " + df.format(new java.util.Date(r.modified)) + ", account folder " + r.account);
            this.label(c, lx + 262, ry + 17, cw - lx - 280, 18, this.sk.small, this.fit(r.hint, cw - lx - 300));
        }
        y += ch + G * 2;
        if (DfUiRoaImport.canUndo()) {
            bua u = this.button(this.root, x, y, 170, 32, this.sk.btnSecondaryCard, "Undo import", new Act(82, 0));
            this.hint(u, new String[]{"Undo import", "Puts back the bar and key binds you had before the import."});
            y += 32 + G * 2;
        }
        if (roaErr != null) {
            this.label(this.root, x, y, cw, 22, this.sk.errText, roaErr);
            return;
        }
        if (roaPlan == null) return;
        DfUiRoaImport.Plan p = roaPlan;
        int lines = Math.min(8, p.skipped.size());
        int h2 = 150 + lines * 20 + (p.skipped.size() > lines ? 20 : 0);
        c = this.card(x, y, cw, h2);
        this.label(c, lx, 8, cw - 32, 24, this.sk.subheading, "Import character " + p.who.id);
        this.label(c, lx, 40, cw - 32, 20, this.sk.body, p.slots + " slots (" + p.entries + " entries) replace all 10 sets of your bar; "
                + p.weaponSlots + " weapon bar entries go to set 10.");
        this.label(c, lx, 62, cw - 32, 20, this.sk.body, p.binds.size() + " key binds; " + p.skipped.size() + " things skipped"
                + (p.skipped.isEmpty() ? "." : ":"));
        for (int i = 0; i < lines; i++) {
            this.label(c, lx + 8, 86 + i * 20, cw - 40, 18, this.sk.small, this.fit((String)p.skipped.get(i), cw - 48));
        }
        int by = 86 + lines * 20;
        if (p.skipped.size() > lines) {
            this.label(c, lx + 8, by, cw - 40, 18, this.sk.small, "... and " + (p.skipped.size() - lines) + " more (all listed in the client log, tag DfUiRoaImport).");
            by += 20;
        }
        this.label(c, lx, by + 8, cw - 220, 20, this.sk.small, "Your current bar and keys are kept for Undo.");
        bua go = this.button(c, cw - 16 - 170, by + 2, 170, 34, this.sk.btnPrimaryCard, "Import", new Act(81, 0));
        this.hint(go, H_ROA);
    }

    // ---- Spells & skills page ------------------------------------------------------------------------------------------

    static final class Ability {
        gft inst;
        bie cls;
        String name, group, key;
        boolean spell;
        float level;
    }

    private final List abList = new ArrayList();      // the filtered list of the page shown (index = Act 60 argument)
    private final List abIcons = new ArrayList();     // their icons: hovering one shows the game's skill tooltip
    private final List abHints = new ArrayList();     // hints of the list's rows / headers (only inside the viewport)
    private final List abGroupKeys = new ArrayList(); // group key of each header (index = Act 63 argument)

    static final int SEARCH_W = 176;
    static final int FILTER_X = 184;              // All / Spells / Skills
    static final int FILTER_W = 64;
    static final int ALL_W = 108;                 // Expand all / Collapse all

    private void pageAbilities(int x, int cw, int h) {
        int y = G * 2;
        int lx = 16;
        ids c = this.card(x, y, cw, 118);
        this.setPicker(c, lx, 8, H_KEYSET);
        this.wrap(c, lx + 170, 6, cw - lx - 190, 40, "Drag an icon from the list below onto a slot - here or on your bar. Ctrl+drop adds it as another entry.");
        this.picture(c, lx, 50, false);
        y += 118 + 12;
        // top row: search, All / Spells / Skills, "?", then Expand all / Collapse all at the right (no pages any more)
        // a magnifier left of the field instead of a placeholder (the edit box drew over the placeholder in game)
        att mag = new att(this.Ud, null, new SFPoint(x, y + 3), null, this.sk.iconSearch.qw(0));
        this.root.c(mag);
        this.searchEdit = new bpb(this.Ud, null, new SFPoint(x + 28, y), new SFSize(SEARCH_W - 28, 30), this.sk.editCard, 40);
        this.searchEdit.Uy().iJ(search);
        this.searchEdit.a(true, this.escCb, KEY_ESC, SFKeyModifier.SetOfNone);
        this.root.c(this.searchEdit);
        this.hint(this.searchEdit, new String[]{"Search", "Type part of a name or a group (fire, sword, heal).", "Every group with a match opens."});
        this.shownSearch = search;
        String[] gn = {"All", "Spells", "Skills"};
        for (int i = 0; i < 3; i++) {
            this.button(this.root, x + FILTER_X + i * (FILTER_W + 4), y + 1, FILTER_W, 28, abGroup == i ? this.sk.btnPrimaryCard : this.sk.btnSecondaryCard, gn[i], new Act(61, i));
        }
        this.q(this.root, x + FILTER_X + 3 * (FILTER_W + 4), y + 4, H_BROWSER);
        bua ex = this.button(this.root, x + cw - 2 * ALL_W - 6, y + 1, ALL_W, 28, this.sk.btnSecondaryCard, "Expand all", new Act(64, 1));
        bua co = this.button(this.root, x + cw - ALL_W, y + 1, ALL_W, 28, this.sk.btnSecondaryCard, "Collapse all", new Act(64, 0));
        this.hint(ex, new String[]{"Expand all", "Open every group in the list."});
        this.hint(co, new String[]{"Collapse all", "Close every group: one line per school or type."});
        this.resX = x;
        this.resY = y + 42;
        this.resW = cw;
        this.resH = h - this.resY - 46;
        this.results = null;
        this.fillResults();
        this.label(this.root, x, h - 36, cw, 20, this.sk.small, "Click a row to put it into the selected slot (set " + (set + 1) + ", slot " + this.slotName(slot)
                + "). Only what your character knows is listed.");
    }

    /** the character's skills and spells (its own skill objects - what the Spells / Skills windows show as known) */
    private List abilities() {
        List out = new ArrayList();
        try {
            Collection all = eoq.a(this.Ud.cN().aHN.kNU.arS(), gft.class);
            for (Iterator it = all.iterator(); it.hasNext();) {
                gft g = (gft)it.next();
                if (!(g.hWb instanceof bie)) continue;
                bie b = (bie)g.hWb;
                if (!b.kT()) continue;                           // only what can sit on the bar
                Ability a = new Ability();
                a.inst = g;
                a.cls = b;
                a.name = DfUiSlotList.name(b);
                a.spell = isSpell(b.Type);
                a.group = school(b.Type, a.spell);
                a.key = DfUiAbilityGroups.key(a.group, a.spell);
                try {
                    a.level = g.getLevel();
                } catch (Throwable t) {
                    a.level = 0f;
                }
                out.add(a);
            }
        } catch (Throwable t) {
            dkh.c(4, "DfUiBarSettings", "abilities: " + t);
        }
        Collections.sort(out, new Comparator() {
            public int compare(Object p, Object q) {
                Ability a = (Ability)p, b = (Ability)q;
                if (a.spell != b.spell) return a.spell ? -1 : 1;
                int c = a.group.compareToIgnoreCase(b.group);
                return c != 0 ? c : a.name.compareToIgnoreCase(b.name);
            }
        });
        return out;
    }

    static boolean isSpell(int type) {
        try {
            return hsj.bvK().isDescendant(type, arc.aSL);
        } catch (Throwable t) {
            return false;
        }
    }

    /** the group: magic school for spells, type for skills, from the skill tree (DfUiAbilityGroups.group) */
    static String school(int type, boolean spell) {
        try {
            dux t = hsj.bvK();
            List up = new ArrayList();
            up.add(t.getName(type));
            int p = t.ph(type);
            for (int k = 0; k < 16 && p > 0; k++) {
                up.add(t.getName(p));
                p = t.ph(p);
            }
            return DfUiAbilityGroups.group((String[])up.toArray(new String[up.size()]), spell);
        } catch (Throwable e) {
            return spell ? "Spells" : "Skills";        // no tree: the top group
        }
    }

    /** "s_Air Magic_Spells" -> "Air Magic", "s_Combat Skills" -> "Combat Skills" */
    static String cleanGroup(String n) {
        return DfUiAbilityGroups.clean(n);
    }

    /** the pointer (window point p) is over the visible part of the list */
    final boolean inList(eqi win, SFPoint p) {
        cvv v = this.results;
        if (v == null) return false;
        try {
            return v.isInitialized() && v.contains(v.b(win, p));
        } catch (Throwable t) {
            return false;
        }
    }

    /** the list's scroll offset now (the remembered one if there is no laid-out list) */
    private int scrollNow() {
        cvv v = this.results;
        if (v == null) return abScroll;
        try {
            if (v.isInitialized()) return ((esa)v.akR().bPe()).i(SFDimension.VERTICAL);
        } catch (Throwable t) {
            // no viewport offset: the remembered one
        }
        return abScroll;
    }

    /**
     * The list: one header per group (chevron, name, "12 spells"; click = open / close) and, under an open group, its
     * rows in 3 columns, in a scrolling viewport (wheel, scrollbar). Rebuilt in place on a search, a toggle or Expand /
     * Collapse all (no window rebuild, the search box keeps the focus); the scroll position is kept.
     */
    private void fillResults() {
        int keep = this.results == null ? abScroll : this.scrollNow();
        if (this.results != null) {
            try {
                this.results.remove();
            } catch (Throwable t) {
                // gone already
            }
            this.results = null;
        }
        this.abList.clear();
        this.abIcons.clear();
        this.abHints.clear();
        this.abGroupKeys.clear();
        String q = search.trim().toLowerCase();
        boolean searching = q.length() > 0;
        List all = this.abilities();
        for (int i = 0; i < all.size(); i++) {
            Ability a = (Ability)all.get(i);
            if (abGroup == 1 && !a.spell || abGroup == 2 && a.spell) continue;
            if (searching && a.name.toLowerCase().indexOf(q) < 0 && a.group.toLowerCase().indexOf(q) < 0) continue;
            this.abList.add(a);
        }
        int pw = this.resW - VP_CHROME;
        int colw = (pw - 8 - 2 * 8) / 3;
        String[] keys = new String[this.abList.size()];
        for (int i = 0; i < keys.length; i++) keys[i] = ((Ability)this.abList.get(i)).key;
        List rows = DfUiAbilityGroups.layout(keys, abOpen, searching, abHidden, 3, AB_HEAD, AB_ROW, AB_GAP);
        int total = ((int[])rows.get(rows.size() - 1))[3];
        this.panelH = Math.max(total + 4, 40);
        hfa panel = new hfa(this.Ud, null, SFPoint.ZERO, new SFSize(pw, this.panelH), this.sk.panelTransparent);
        if (this.abList.isEmpty()) {
            this.label(panel, 8, 8, pw - 16, 22, this.sk.bodyDim, searching ? "Nothing matches \"" + this.fitW(search, 300, 13, 400) + "\"." : "No spells or skills found for this character yet.");
        }
        evp nameStyle = DfAdminSkin.text(13, 700, DfUiTheme.TEXT_ACCENT, false);
        evp countStyle = DfAdminSkin.text(12, 600, DfUiTheme.TEXT_DIM, false);
        evp rowName = DfAdminSkin.text(12, 700, DfUiTheme.TEXT, false);
        evp rowSub = DfAdminSkin.text(11, 400, DfUiTheme.TEXT_DIM, false);
        for (int r = 0; r + 1 < rows.size(); r++) {
            int[] row = (int[])rows.get(r);
            Ability a = (Ability)this.abList.get(row[1]);
            int y = row[3];
            if (row[0] == DfUiAbilityGroups.ROW_HEAD) {
                int gi = this.abGroupKeys.size();
                this.abGroupKeys.add(a.key);
                boolean open = DfUiAbilityGroups.shownOpen(a.key, abOpen, searching, abHidden);
                bua head = this.button(panel, 4, y, pw - 8, AB_HEAD - 2, this.sk.btnSecondaryCard, "", new Act(63, gi));
                this.abHints.add(head);
                this.abHints.add(new String[]{a.group + (a.spell ? " spells" : " skills"), H_GROUP_TIP[0], H_GROUP_TIP[1]});
                panel.c(new DfUiOverlay(this.Ud, new SFPoint(12, y + (AB_HEAD - 2 - 16) / 2), new SFSize(16, 16), open ? CHEV_OPEN : CHEV_CLOSED));
                String count = DfUiAbilityGroups.countText(row[2], a.spell);
                int cwid = this.textW(count, 12, 600) + 4;
                int nameW = pw - 8 - 36 - cwid - 20;
                this.text(panel, 36, y, nameW, AB_HEAD - 2, nameStyle, this.fitW(a.group, nameW - 4, 13, 700));
                this.text(panel, pw - 4 - 12 - cwid, y, cwid + 2, AB_HEAD - 2, countStyle, count);
                continue;
            }
            int rx = 4 + row[2] * (colw + 8);
            int i = row[1];
            bua b = this.button(panel, rx, y, colw, AB_ROW - 6, this.sk.btnSecondaryCard, "", new Act(60, i));
            this.abHints.add(b);
            this.abHints.add(new String[]{a.name, a.group + (a.spell ? " spell" : " skill") + (a.level > 0f ? " - your level " + (int)a.level : ""),
                "Click: put it into set " + (set + 1) + ", slot " + this.slotName(slot) + ".", "Or drag the icon onto a slot - here or on your bar."});
            try {
                DfUiAbilityIcon icon = new DfUiAbilityIcon(this.Ud, new SFPoint(rx + 4, y + 3), AB_ROW - 12, a.cls, a.inst);
                panel.c(icon);
                this.abIcons.add(icon);
            } catch (Throwable t) {
                // no icon: the row still works
            }
            int tw = colw - AB_ROW - 6;
            this.text(panel, rx + AB_ROW, y + 1, tw, 18, rowName, this.fitW(a.name, tw - 4, 12, 700));
            this.text(panel, rx + AB_ROW, y + 17, tw, 16, rowSub, a.level > 0f ? "level " + (int)a.level : "not trained yet");
        }
        this.results = new cvv(this.Ud, null, new SFPoint(this.resX, this.resY), new SFSize(this.resW, this.resH), this.sk.viewport);
        this.results.akR().bPe().a(panel);
        this.root.c(this.results);
        if (this.helpPanel != null && helpOpen) {                // the "How it works" card stays on top of the list
            try {
                this.helpPanel.remove();
            } catch (Throwable t) {
                // gone already
            }
            this.helpCard(this.helpClientW);
        }
        this.pendingScroll = Math.max(0, Math.min(keep, this.panelH - this.resH + 16));
        abScroll = this.pendingScroll;
        this.wantFrame();
    }

    /** a header was clicked: open / close that group (while searching: only for this search) */
    private void toggleGroup(int gi) {
        if (gi < 0 || gi >= this.abGroupKeys.size()) return;
        String k = (String)this.abGroupKeys.get(gi);
        Set s = search.trim().length() > 0 ? abHidden : abOpen;
        if (!s.remove(k)) s.add(k);
    }

    /** Expand all / Collapse all over the groups of the list shown (filter and search applied) */
    private void openAll(boolean open) {
        boolean searching = search.trim().length() > 0;
        for (int i = 0; i < this.abGroupKeys.size(); i++) {
            String k = (String)this.abGroupKeys.get(i);
            if (searching) {
                if (open) abHidden.remove(k); else abHidden.add(k);
            } else {
                if (open) abOpen.add(k); else abOpen.remove(k);
            }
        }
    }

    // ---- persisted list state (DfUiHotbar.persistentPersist: AbOpen, AbFilter in the bar's scope) ---------------------

    static String openState() {
        return DfUiAbilityGroups.encode(abOpen);
    }

    static int filterState() {
        return abGroup;
    }

    static void restoreState(String open, int filter) {
        DfUiAbilityGroups.decode(open, abOpen);
        abGroup = filter >= 0 && filter <= 2 ? filter : 0;
    }

    private int textW(String t, int size, int weight) {
        return t.length() == 0 ? 0 : this.Ud.b(DfAdminSkin.font(size, weight), t).W;
    }

    /** cut a text to a width in the font it is drawn with ("Dragon Lightning Bre...") */
    private String fitW(String text, int w, int size, int weight) {
        if (this.textW(text, size, weight) <= w) return text;
        String t = text;
        while (t.length() > 1 && this.textW(t + "...", size, weight) > w) t = t.substring(0, t.length() - 1);
        return t + "...";
    }

    /** a click on a browser row: an empty slot takes it, a filled one gets it as another entry */
    private void addAbility(int i) {
        if (i < 0 || i >= this.abList.size()) return;
        Ability a = (Ability)this.abList.get(i);
        lxf m = this.model();
        fic f = this.picked();
        String where = "set " + (set + 1) + ", slot " + this.slotName(slot);
        if (f.aOX() == null) {
            m.a(slot, set, a.inst);
            this.say(a.name + " is now in " + where + ".", false);
            return;
        }
        List l = f.dfList();
        for (int k = 0; k < l.size(); k++) {
            if (l.get(k) == a.cls) {
                this.say(a.name + " is already in " + where + ".", true);
                return;
            }
        }
        if (m.dfAppend(slot, set, a.inst)) {
            this.say(a.name + " added to " + where + " (" + f.dfCount() + " entries - When pressed decides which one fires).", false);
        } else {
            this.say(where + " already holds " + fic.MAX_ENTRIES + " entries.", true);
        }
    }

    private void pollHook(boolean on) {
        if (on == this.polling) return;
        this.polling = on;
        try {
            this.Ud.JP.aun().a(on, this.onPoll);
        } catch (Throwable t) {
            this.polling = false;
        }
    }

    private long nextPoll;

    /** the search box (every 250 ms): a changed text refills the results without rebuilding the window (focus stays) */
    private void poll() {
        long now = System.currentTimeMillis();
        if (now < this.nextPoll || this.searchEdit == null) return;
        this.nextPoll = now + 250L;
        String t;
        try {
            t = this.searchEdit.Uy().Dq();
        } catch (Throwable e) {
            return;
        }
        if (t == null) t = "";
        if (!t.equals(this.shownSearch)) {
            this.shownSearch = t;
            search = t;
            abHidden.clear();                      // a new search: every group with a match opens
            this.fillResults();
        }
    }

    // ---- the bar picture (Keys / Slots) --------------------------------------------------------------------------------

    private void setPicker(alc c, int x, int y, String[] hint) {
        bua a = this.button(c, x, y, 32, 28, this.sk.btnSecondaryCard, "<", new Act(40, (set + 9) % 10));
        this.label(c, x + 40, y, 64, 28, this.sk.subheading, "Set " + (set + 1));
        bua b = this.button(c, x + 104, y, 32, 28, this.sk.btnSecondaryCard, ">", new Act(40, (set + 1) % 10));
        this.hint(a, hint);
        this.hint(b, hint);
        this.q(c, x + 142, y + 3, hint);
    }

    /**
     * The 10 slots of the shown set as a real bar grid (hlw): the game's drags drop onto it (replace, Ctrl+drop adds an
     * entry, slots swap inside it, a slot dragged out onto the world clears), its slots show icons, keys, counts and
     * cooldowns like the bar; a click selects the slot here (dfPick). The selected slot gets the bind outline.
     */
    private void picture(alc c, int x, int y, boolean keysPage) {
        hlw g = new hlw(this.Ud, null, new SFPoint(x, y), new int[]{set}, PIC, 10, false);
        g.dfPick = this;
        c.c(g);
        this.q(c, x + 10 * (PIC + 2) + 14, y + (PIC - 22) / 2, H_PICTURE);
        // empty slots: a faint "+" (drop here); click-through, so drops still land on the grid
        for (int r = 0; r < 10; r++) {
            if (this.model().ct(r, set) != null) continue;
            SFPoint e = g.q(new SFPoint(set, r));
            this.text(c, x + e.X, y + e.Y, PIC, PIC, EMPTY_PLUS, "+");
        }
        this.activeNote(c, x + 10 * (PIC + 2) + 44, y, 108);
        SFPoint at = g.q(new SFPoint(set, slot));
        int bi = Math.max(0, Math.min(lto.BIND.length - 1, (PIC - 32) / 4));
        DfUiOverlay sel = new DfUiOverlay(this.Ud, new SFPoint(x + at.X, y + at.Y), new SFSize(PIC, PIC), lto.BIND[bi]);
        c.c(sel);
        if (keysPage && this.capturing) {
            this.text(c, x + at.X - 20, y + PIC + 2, PIC + 40, 18, this.sk.accentText, "press a key", true);
        }
    }

    static final evp EMPTY_PLUS = DfAdminSkin.text(20, 400, DfUiTheme.TEXT_MUTED, true);

    /** right of a picture: is the shown set the active one (fired by 1..0), and how to switch to it */
    private void activeNote(alc c, int x, int y, int w) {
        int active = this.model().lAA.getValue();

        if (set == active) {
            this.text(c, x, y + 2, w, 20, this.sk.okText, "Active set");
            this.text(c, x, y + 22, w, 18, this.sk.small, "keys 1..0 fire it");
        } else {
            String k = DfUiKeys.label(hlw.binding(this.Ud, fti.gSu[set]));
            this.text(c, x, y + 2, w, 20, this.sk.label, "Not active");
            this.text(c, x, y + 22, w, 18, this.sk.small, k.length() > 0 ? "press " + k + " for it" : "bar arrows switch");
        }
    }

    // ---- DfUiSlotPick (the picture's slots) ----------------------------------------------------------------------------

    public final void picked(int row, int col) {
        slot = row;
        set = col;
        this.stopCapture();
        this.markDirty();
    }

    public final void gridSays(String text, boolean warn) {
        this.say(text, warn);
        this.markDirty();
    }

    private void slotIcon(alc parent, int x, int y, int side, Object o) {
        if (!(o instanceof inm)) return;
        try {
            inm c = (inm)o;
            lzk sprite = c.kS();
            if (sprite == null) return;
            SFRectangle rect = c instanceof bie ? c.kV() : c.kW();
            SFSize size = new SFSize(side, side);
            IconBox box = new IconBox(this.Ud, new SFPoint(x, y), size);   // the icon's frame, like er around its sprite
            DfUiOverlay ic = new DfUiOverlay(this.Ud, SFPoint.ZERO, null, sprite);
            DfUiSlotIcon.fit(ic, rect, size);
            box.c(ic);
            parent.c(box);
        } catch (Throwable t) {
            // no icon for this one: the slot stays a plain square
        }
    }

    // ---- actions -----------------------------------------------------------------------------------------------------

    void act(int kind, int arg) {
        DfUiHotbar bar = DfUiHotbar.activeBar();
        lxf m = this.model();
        fic f = this.picked();
        boolean slotChanged = false;
        switch (kind) {
            case 0:
                if (this.aGQ()) this.hA(false);
                return;
            case 1:
                if (arg == PAGE_IMPORT && page != PAGE_IMPORT) roaChars = null;   // list the RoA characters afresh
                page = arg;
                this.stopCapture();
                break;
            case 2:
                if (System.currentTimeMillis() - resetArmed < 5000L) {
                    resetArmed = 0L;
                    if (bar != null) {
                        bar.resetDefaults();
                    } else {
                        DfUiSlotFx.setSoundOn(true);
                        DfUiBarPrefs.reset();
                    }
                    this.say("Bar settings are back to the defaults. Slots and keys are unchanged.", false);
                } else {
                    resetArmed = System.currentTimeMillis();
                    this.say("Click Reset defaults again within 5 seconds to reset the Bar page settings.", true);
                }
                break;
            case 10: if (bar != null) bar.setBars(arg); break;
            case 11: if (bar != null) bar.setWrap(arg); break;
            case 12: if (bar != null) bar.setSlotPx(bar.slotPx() + arg); break;
            case 13: if (bar != null) bar.setBarSet(arg / 100, arg % 100); break;
            case 14: if (bar != null) bar.setLocked(!bar.lockedBar()); break;
            case 15: DfUiSlotFx.setSoundOn(!DfUiSlotFx.isSoundOn()); break;
            case 16:
                DfUiBarPrefs.keyLabels = !DfUiBarPrefs.keyLabels;
                if (bar != null) bar.prefsChanged();
                break;
            case 17:
                DfUiBarPrefs.cdSeconds = !DfUiBarPrefs.cdSeconds;
                break;
            case 18:
                DfUiBarPrefs.weaponDraw = !DfUiBarPrefs.weaponDraw;
                this.say(DfUiBarPrefs.weaponDraw ? "Weapon slots equip and draw in one press." : "Weapon slots only equip (press R to draw).", false);
                break;
            case 19:
                DfUiBarPrefs.parryToggle = arg == 1;
                this.say(arg == 1 ? "Parry: Toggle - tap the parry key to raise it, tap again to lower it." : "Parry: Hold - parry is up while you hold the parry key.", false);
                break;
            case 20:
                if (this.capturing) {
                    DfUiBindMode.exit();
                    return;
                }
                if (DfUiBindMode.enter(this, this.Ud.cN(), "Press the key or mouse button for set " + (set + 1) + ", slot " + this.slotName(slot) + " (Esc cancels, Backspace clears).")) {
                    this.capturing = true;
                }
                break;
            case 21:
                this.stopCapture();
                this.say(DfUiBindMode.apply(this.Ud.bAv, set, slot, null), false);
                break;
            case 30: f.dfSelect(m, arg); slotChanged = true; break;
            case 31: f.dfMove(arg, -1); slotChanged = true; break;
            case 32: f.dfMove(arg, 1); slotChanged = true; break;
            case 33:
                if (f.dfIsPair()) {
                    String gone = DfUiSlotList.name(arg == 0 ? f.dfPairMain() : f.dfPairOff());
                    f.dfRemove(arg, m);
                    this.say("Weapon pair split: " + gone + " removed, " + DfUiSlotList.name(f.aOX()) + " stays on the slot.", false);
                } else {
                    f.dfRemove(arg, m);
                }
                slotChanged = true;
                break;
            case 34: f.dfSetMode(arg); slotChanged = true; break;
            case 35: f.dfSetCast(arg); slotChanged = true; break;
            case 36:
                if (arg == 1) {
                    f.dfSetWeapon(null, false);
                } else {
                    clk hand = m.dfPlayer().chR();
                    if (hand == null) {
                        this.say("Hold the weapon first (equip it), then press Weapon in hand.", true);
                        break;
                    }
                    f.dfSetWeapon(hand.agc(), false);
                    this.say("This skill now puts " + DfUiSlotList.name(hand.agc()) + " in your hands first.", false);
                }
                slotChanged = true;
                break;
            case 37: f.dfSetSwitchSet(arg); slotChanged = true; break;
            case 38: f.dfSetDrawWeapon(!f.dfDrawWeapon()); slotChanged = true; break;
            case 39:
                f.dfSetAutoParry(false);
                f.dfSetMode(fic.MODE_NORMAL);
                f.dfSetCast(fic.CAST_NORMAL);
                f.dfSetSwitchSet(-1);
                f.dfSetWeapon(null, false);
                f.dfSetDrawWeapon(true);
                slotChanged = true;
                this.say("Set " + (set + 1) + ", slot " + this.slotName(slot) + ": options back to normal, entries kept.", false);
                break;
            case 42:                                     // "Parry with this key" and Auto parry exclude each other
                if (f.dfAutoParry()) { f.dfSetAutoParry(false); f.dfSetPairParry(true); }
                else f.dfSetPairParry(!f.dfPairParry());
                slotChanged = true;
                break;
            case 43:
                f.dfSetAutoParry(!f.dfAutoParry());
                if (f.dfIsPair()) f.dfSetPairParry(!f.dfAutoParry());      // one or the other on a pair
                slotChanged = true;
                break;
            case 80:                                     // RoA character picked: build the preview
                roaPick = arg;
                roaErr = null;
                roaPlan = null;
                try {
                    roaPlan = DfUiRoaImport.plan((DfUiRoaImport.Char)roaChars.get(arg), DfUiRoaImport.live(this.Ud.bAv));
                } catch (Throwable t) {
                    roaErr = "Cannot read that character's files: " + t;
                }
                break;
            case 81:
                if (roaPlan == null) break;
                try {
                    this.say(DfUiRoaImport.apply(m, this.Ud.bAv, this.Ud.cN().baK, roaPlan), false);
                } catch (Throwable t) {
                    dkh.c(4, "DfUiRoaImport", "import failed: " + t);
                    this.say("Import failed: " + t, true);
                }
                roaPlan = null;
                roaPick = -1;
                break;
            case 82:
                this.say(DfUiRoaImport.undo(m, this.Ud.bAv), false);
                break;
            case 40: set = arg; this.stopCapture(); break;
            case 41: slot = arg; this.stopCapture(); break;
            case 60: this.addAbility(arg); break;
            case 61: abGroup = arg; abScroll = 0; break;
            case 63: this.toggleGroup(arg); this.refillSoon(); return;      // in place: no window rebuild
            case 64: this.openAll(arg != 0); this.refillSoon(); return;
            case 70: helpOpen = !helpOpen; break;                // the "How it works" card
            case 50:                                             // a "?" was clicked: its text into the message box
                this.say(this.joinHint(arg), false);
                break;
            default:
                return;
        }
        if (slotChanged) m.dfChanged(slot, set);
        DfUiBarSave.request();                                    // every change is on disk within ~1.5 s
        this.rebuild();
    }

    private void stopCapture() {
        if (this.capturing && DfUiBindMode.ownedBy(this)) DfUiBindMode.exit();
        this.capturing = false;
    }

    private void say(String text, boolean warn) {
        msg = text == null ? "" : text;
        msgWarn = warn;
    }

    // ---- DfUiBindTarget (Keys page "Set key...") ---------------------------------------------------------------------

    public final void bindStatus(String text, boolean warn) {
        this.say(text, warn);
        this.markDirty();
    }

    public final void bindKey(lmh key) {
        String r = DfUiBindMode.apply(this.Ud.bAv, set, slot, key);
        this.say(r, r.indexOf("Options") >= 0 || r.indexOf("no key") >= 0);
        DfUiBindMode.exit();                                     // one key and done -> bindEnded
    }

    public final void bindEnded() {
        this.capturing = false;
        this.markDirty();
    }

    // ---- rebuild / outside changes -----------------------------------------------------------------------------------

    private void rebuild() {
        if (!this.aGQ()) return;
        this.rebuilding = true;
        abScroll = this.scrollNow();
        try {
            SFPoint keep = this.win.aFX();
            this.hA(false);
            this.hA(true);
            if (this.win != null) this.win.x(keep);
        } finally {
            this.rebuilding = false;
        }
    }

    private void hook(boolean on) {
        try {
            lxf m = this.model();
            m.crO().a(on, this.onExternal);
            m.lAA.gO().a(on, this.onExternal);
            this.Ud.bAv.gO().a(on, this.onExternal);
        } catch (Throwable t) {
            dkh.c(4, "DfUiBarSettings", "listeners: " + t);
        }
        if (!on) {
            if (this.frameHooked) {
                this.frameHooked = false;
                this.Ud.JP.aun().a(false, this.onFrame);
            }
            if (!this.rebuilding) {
                this.stopCapture();
            }
        }
    }

    /** something changed outside (or the bind capture ended): rebuild on the next frame, once */
    private void markDirty() {
        if (this.rebuilding || this.acting || !this.aGQ()) return;
        this.dirty = true;
        if (!this.frameHooked) {
            this.frameHooked = true;
            this.Ud.JP.aun().a(true, this.onFrame);
        }
    }

    /** hook the next frame (list refill / scroll restore), whatever else is going on */
    private void wantFrame() {
        if (!this.frameHooked) {
            this.frameHooked = true;
            this.Ud.JP.aun().a(true, this.onFrame);
        }
    }

    /** refill the list on the next frame (not from inside the click of one of its own rows / headers) */
    private void refillSoon() {
        this.refillPending = true;
        this.wantFrame();
    }

    private void frame() {
        if (this.frameHooked) {
            this.frameHooked = false;
            this.Ud.JP.aun().a(false, this.onFrame);
        }
        if (this.refillPending && !this.dirty) {
            this.refillPending = false;
            try {
                if (page == PAGE_ABILITIES && this.aGQ()) this.fillResults();   // hooks the next frame for the scroll
            } catch (Throwable t) {
                dkh.c(4, "DfUiBarSettings", "list: " + t);
            }
            return;
        }
        this.refillPending = false;
        if (this.pendingScroll >= 0 && !this.dirty) {
            int sc = this.pendingScroll;
            this.pendingScroll = -1;
            try {
                if (this.results != null && this.results.isInitialized() && sc > 0) ((esa)this.results.akR().bPe()).g(SFDimension.VERTICAL, sc);
            } catch (Throwable t) {
                // the list stays at the top
            }
        }
        if (this.dirty) {
            this.dirty = false;
            try {
                this.rebuild();
            } catch (Throwable t) {
                dkh.c(4, "DfUiBarSettings", "rebuild: " + t);
            }
        }
    }

    final class Act
    implements hcz {
        private final int kind, arg;

        Act(int kind, int arg) {
            this.kind = kind;
            this.arg = arg;
        }

        public void w() {
            DfUiBarSettings.this.acting = true;
            try {
                DfUiBarSettings.this.act(this.kind, this.arg);
            } catch (Throwable t) {
                dkh.c(4, "DfUiBarSettings", "action " + this.kind + ": " + t);
            } finally {
                DfUiBarSettings.this.acting = false;
            }
        }
    }

    // ---- helpers -----------------------------------------------------------------------------------------------------

    private boolean hasSkill(List l) {
        for (int i = 0; i < l.size(); i++) if (l.get(i) instanceof bie) return true;
        return false;
    }

    private boolean hasWeapon(List l) {
        for (int i = 0; i < l.size(); i++) {
            Object o = l.get(i);
            try {
                if (o instanceof aur && ((aur)o).c(aur.biP)) return true;
            } catch (Throwable t) {
                // unknown class: not a weapon
            }
        }
        return false;
    }

    /** register a hover hint for a control */
    private void hint(eqi c, String[] lines) {
        this.hints.add(c);
        this.hints.add(lines);
    }

    private static final List HINT_TABLE = new ArrayList();

    /** a small "?" button: hover shows the hint, a click puts it into the rail's message box */
    private void q(alc parent, int x, int y, String[] lines) {
        int id = HINT_TABLE.indexOf(lines);
        if (id < 0) {
            HINT_TABLE.add(lines);
            id = HINT_TABLE.size() - 1;
        }
        bua b = this.button(parent, x, y, 22, 22, this.sk.btnPickCard, "?", new Act(50, id));
        this.hint(b, lines);
    }

    private String joinHint(int id) {
        if (id < 0 || id >= HINT_TABLE.size()) return "";
        String[] l = (String[])HINT_TABLE.get(id);
        StringBuilder sb = new StringBuilder(l[0]).append(": ");
        for (int i = 1; i < l.length; i++) sb.append(i > 1 ? " " : "").append(l[i]);
        return sb.toString();
    }

    /** an On / Off switch (blue track, knob right = on) with its label (and "?" when there is a hint) */
    private void toggle(alc parent, int x, int y, boolean on, String text, Act act, String[] hint) {
        jat b = this.icon(parent, x, y + 4, on ? TGL_ON : TGL_OFF, act);
        dhe f = DfAdminSkin.font(14, 400);
        int tw = this.Ud.b(f, text).W;
        this.label(parent, x + 50, y, tw + 8, 28, this.sk.body, text);
        if (hint != null) {
            this.hint(b, hint);
            this.q(parent, x + 50 + tw + 10, y + 3, hint);
        }
    }

    /** cut a name to a width in the body font ("Staff of the Arc...") */
    private String fit(String text, int w) {
        dhe f = DfAdminSkin.font(14, 400);
        if (this.Ud.b(f, text).W <= w) return text;
        String t = text;
        while (t.length() > 1 && this.Ud.b(f, t + "...").W > w) t = t.substring(0, t.length() - 1);
        return t + "...";
    }

    /** the frame of a picture icon (er's layout: the sprite placed inside a side x side box); never takes the mouse, so
     *  the slot button under it gets the click */
    static final class IconBox
    extends alc {
        IconBox(bcs ud, SFPoint pos, SFSize size) {
            super(ud, null, pos, size);
        }

        @Override
        protected boolean e(int x, int y) {
            return false;
        }
    }

    /** a label that never takes the mouse (on top of buttons: the nav rail, the picture) */
    static final class Txt
    extends dck {
        Txt(bcs ud, SFPoint pos, SFSize size, evp style, String text) {
            super(ud, null, pos, size, style, text == null ? "" : text);
        }

        @Override
        protected boolean e(int x, int y) {
            return false;
        }
    }

    /** a wrapped small text (two lines in the room right of a set picker; one line of 12 px did not fit) */
    private Txt wrap(alc parent, int x, int y, int w, int h, String text) {
        return this.text(parent, x, y, w, h, this.sk.smallWrap, text);
    }

    private Txt text(alc parent, int x, int y, int w, int h, evp style, String text) {
        Txt t = new Txt(this.Ud, new SFPoint(x, y), new SFSize(w, h), style, text);
        parent.c(t);
        return t;
    }

    /** centred click-through text (the key under a picture slot) */
    private void text(alc parent, int x, int y, int w, int h, evp style, String text, boolean centred) {
        if (text == null || text.length() == 0) return;
        dhe f = DfAdminSkin.font(14, 700);        // the widest style used here (accentText)
        int tw = Math.min(w, this.Ud.b(f, text).W + 2);
        this.text(parent, x + (w - tw) / 2, y, tw + 4, h, style, text);
    }

    // ---- control factories (as in the /admin window) ------------------------------------------------------------------

    private dck label(alc parent, int x, int y, int w, int h, evp style, String text) {
        dck l = new dck(this.Ud, null, new SFPoint(x, y), new SFSize(w, h), style, text == null ? "" : text);
        parent.c(l);
        return l;
    }

    private bua button(alc parent, int x, int y, int w, int h, duq style, String text, hcz cb) {
        bua b = new bua(this.Ud, null, new SFPoint(x, y), new SFSize(w, h), SFControlButton$Mode.Click, style, text);
        if (cb != null) b.eB().a(true, cb);
        parent.c(b);
        return b;
    }

    private jat icon(alc parent, int x, int y, eig sprite, hcz cb) {
        jat b = new jat(this.Ud, null, new SFPoint(x, y), null, SFControlButton$Mode.Click, this.sk.control, sprite);
        if (cb != null) b.eB().a(true, cb);
        parent.c(b);
        return b;
    }

    private ids card(int x, int y, int w, int h) {
        ids c = new ids(this.Ud, null, new SFPoint(x, y), new SFSize(w, h), this.sk.flatCard);
        kkb border = new kkb(this.Ud, null, SFPoint.ZERO, new SFSize(w, h), this.sk.cardBorder);
        c.c(border);
        this.root.c(c);
        return c;
    }
}
