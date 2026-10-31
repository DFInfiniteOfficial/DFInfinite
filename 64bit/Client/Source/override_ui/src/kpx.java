/*
 * override_ui (knocked down, gank 2, 2026-10-23, Source/notes/gank_mode.md 6): kpx = the Space key handler every focused
 * SFControlButton (gh) binds (gh.java:196). Source: Source/java_merged/kpx.java (CFR 0.152), one change: while the player is
 * knocked down Space never presses a button (it pressed ACCEPT of "Do you accept revival" = stood the player up); it
 * releases instead (DfUiDowned.spaceOnButton).
 */
class kpx
implements kii {
    static final /* synthetic */ boolean s;
    final /* synthetic */ gh kGs;

    kpx(gh gh2) {
        this.kGs = gh2;
    }

    @Override
    public final boolean cO() {
        if (DfUiDowned.spaceOnButton()) {
            return true;
        }
        if (!s && !gh.d(this.kGs)) {
            throw new AssertionError();
        }
        this.kGs.eK();
        return true;
    }

    static {
        s = !gh.class.desiredAssertionStatus();
    }
}

