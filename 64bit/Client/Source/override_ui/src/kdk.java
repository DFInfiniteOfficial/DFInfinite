// override_ui (crafting window round 2, 2026-11-01, Research/Notes/CRAFTING_UI_DESIGN.md): kdk = the game's crafting window
// controller (Research/Decompiles/java_1048debug/kdk.java, CFR 0.152). Change: a station offering several crafting skills no longer
// opens the "Select Crafting Skill" chooser (btt) first - the crafting window (eba) opens at once with the skill used last at this
// station (this client), else the first one the character has; the window's tabs switch skills. Only when the character has none
// of the station's skills the game's chooser opens as before. The server's session rules are unchanged.
public class kdk {
    public static final xr bK = xr.Xf;
    private final hcz kkL = new djk(this);
    private final bcs Ud;
    private boolean Initialized;
    private bie kkM;
    private aur bwQ;

    public kdk(bcs bcs2) {
        this.Ud = bcs2;
        this.Initialized = true;
        this.d(true);
    }

    public final void dispose() {
        assert (this.Initialized);
        this.d(false);
        this.Initialized = false;
    }

    public final void e(bie bie2) {
        assert (this.Initialized);
        assert (bie2 != null);
        this.kkM = bie2;
        if (this.Ud.bzO.aGQ()) this.Ud.bzO.aGT();
        this.Ud.bzM.aGS();
    }

    public final bie bXl() {
        assert (this.Initialized);
        return this.kkM;
    }

    public final aur Iu() {
        assert (this.Initialized);
        return this.bwQ;
    }

    public final void bXm() {
        if (this.Ud.cN().aHJ.Is()) {
            if (this.Ud.bzM.aGQ()) {
                this.Ud.bzM.aGT();
            }
            if (this.Ud.bzO.aGQ()) {
                this.Ud.bzO.aGT();
            }
            bie[] bieArray = this.Ud.cN().aHJ.It();
            this.bwQ = this.Ud.cN().aHJ.Iu();
            bie pick = DfUiCraft.defaultSkill(bieArray, this.bwQ);
            if (pick != null) {
                this.kkM = pick;
                DfUiCraftWindow.opening(pick);
                this.Ud.bzM.aGS();
            } else {
                this.Ud.bzO.aGS();
            }
        } else {
            this.Ud.bzM.hA(false);
            this.Ud.bzO.hA(false);
        }
    }

    private void d(boolean bl2) {
        this.Ud.cN().aHJ.Iw().a(bl2, this.kkL);
    }
}
