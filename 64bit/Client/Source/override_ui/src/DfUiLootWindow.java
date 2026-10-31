// override_ui [bank tabs 2026-10-31, Research/Notes/BANK_TABS_DESIGN.md]: a small "Loot all" bar on top of an open loot window (a
// corpse, a monster's loot, a lootable strong box). Loot all moves every item into the backpack with the game's own move request,
// one every 120 ms (DfUiQuick.lootAll), so the server's loot rules (ownership, criminal flags, weight) apply to each item as usual.
// Double-click or shift+click an item in a loot window loots that one (hgi -> DfUiQuick).
import spenefett.gui.framework.components.controls.SFControlButton$Mode;
import spenefett.util.SFPoint;
import spenefett.util.SFSize;

public final class DfUiLootWindow
extends eqn {
    static final int W = 190, H = 46;
    private static DfUiLootWindow instance;
    private final DfAdminSkin sk;
    private egc win;
    private eio loot;
    private SFPoint anchor;

    private DfUiLootWindow(bcs ud) {
        super(ud, null, "DFUI_LOOTALL", 277, null);
        this.sk = new DfAdminSkin(ud);
    }

    /** every frame: shown above the first open loot window, hidden when there is none */
    static void poll(bcs ud) {
        try {
            eio l = DfUiQuick.find(false, true, false, null);
            if (l == null) {
                if (instance != null && instance.aGQ()) instance.hA(false);
                return;
            }
            if (ud == null) return;
            if (instance == null || instance.Ud != ud) instance = new DfUiLootWindow(ud);
            SFPoint at = place(l);
            if (!instance.aGQ() || instance.loot != l) {
                instance.loot = l;
                instance.anchor = at;
                if (instance.aGQ()) instance.hA(false);
                instance.hA(true);
                return;
            }
            if (at != null && instance.win != null && !at.equals(instance.anchor)) {
                instance.anchor = at;
                instance.win.x(at);
            }
        } catch (Throwable t) {
            dkh.c(4, "DfBank", "loot bar: " + t);
        }
    }

    static SFPoint place(eio l) {
        eqi w = l;
        for (int i = 0; i < 12 && w != null && !(w instanceof egc); i++) w = w.aFV();
        if (!(w instanceof egc)) return null;
        SFPoint p = w.aFX();
        return new SFPoint(Math.max(0, p.X + w.getWidth() - W), Math.max(0, p.Y - H - 2));
    }

    protected egc jT() {
        SFPoint pos = this.anchor != null ? this.anchor : new SFPoint(40, 40);
        this.win = new egc(this.Ud, (String) null, pos, new SFSize(W, H), this.sk.windowFrame);
        SFSize client = this.win.bWC();
        hfa root = new hfa(this.Ud, null, SFPoint.ZERO, client, this.sk.panelWindow);
        this.win.y(root);
        bua b = new bua(this.Ud, null, new SFPoint(4, Math.max(0, (client.H - 30) / 2)), new SFSize(client.W - 8, 30), SFControlButton$Mode.Click, this.sk.btnPrimaryCard, "Loot all");
        b.eB().a(true, new hcz() {
            public void w() {
                try {
                    if (DfUiLootWindow.this.loot != null) DfUiQuick.lootAll(DfUiLootWindow.this.loot);
                } catch (Throwable t) {
                    dkh.c(4, "DfBank", "loot all: " + t);
                }
            }
        });
        root.c(b);
        return this.win;
    }
}
