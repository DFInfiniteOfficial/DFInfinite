// override_ui (crosshair, 2026-10-23, Source/notes/crosshair.md): the crosshair on screen. Sits in the game's
// crosshair layer (fdb, a 1024 x 600 layer the game keeps centred on the screen at every resolution) in place of the
// game's own crosshair sprite, and shows whatever DfCrosshair.prefs say for the weapon in hand.
//
// Every frame (cheap: a few int compares unless something changed):
//   * first frame of a login: DfCrosshair loads this character's settings;
//   * which crosshair: one for all weapons, or (Each weapon) melee / bow / magic from the weapon mode the movement
//     handler reports (DfAim.mover(): bwm 2 combat + the weapon's skill is not melee = bow, 3 spell = magic, the rest
//     melee) - read every 6th frame;
//   * spread while moving: the player's horizontal speed from its position change (smoothed, 0.1 s), 0.5..6 m/s opens
//     the arms by up to 3 + size / 4 px;
//   * screen height (Grow with screen resolution);
//   * a pending save is written (0.8 s after the last change).
// Shown when the game shows its crosshair (fdb.aNg: game mode, not GUI mode).
import spenefett.util.SFPoint;
import spenefett.util.SFSize;
import spenefett.util.SFVector3;

final class DfCrosshairHud
extends alc {
    static final int SIZE = 288;               // even: the centre pixel is SIZE / 2 = the screen centre pixel
    private final bcs ud;
    private final att original;                // the game's own sprite (kept hidden; shown only if ours fails)
    private DfCrosshairView view;
    private boolean hooked;
    private boolean wanted;                    // the game wants a crosshair now (game mode)
    private int frame;
    private int seenVersion = -1, seenSlot = -1, seenH = -1, seenSpread = -1;
    private int slot = DfCrosshairPrefs.ALL;
    private double speedAvg;
    private double spreadNow;
    private float lastX, lastZ;               // the previous position (perf: no SFVector3 copy per frame)
    private boolean hasLast;
    private long lastNs;
    private boolean failed;
    private final hcz tick = new hcz() {
        public void w() {
            DfCrosshairHud.this.frame();
        }
    };

    DfCrosshairHud(bcs ud, SFPoint centre, att original) {
        super(ud, null, new SFPoint(centre.X - SIZE / 2, centre.Y - SIZE / 2), new SFSize(SIZE, SIZE));
        this.ud = ud;
        this.original = original;
        this.view = new DfCrosshairView(ud, SFPoint.ZERO, new SFSize(SIZE, SIZE));
        this.c(this.view);
        DfCrosshair.newSession();
    }

    @Override
    protected boolean e(int x, int y) {
        return false;
    }

    @Override
    protected void A() {
        super.A();
        if (!this.hooked) {
            this.hooked = true;
            this.ud.JP.aun().a(true, this.tick);
        }
        this.seenVersion = -1;
    }

    @Override
    protected void B() {
        if (this.hooked) {
            this.hooked = false;
            try {
                this.ud.JP.aun().a(false, this.tick);
            } catch (Throwable t) {
                // the GUI is going away
            }
        }
        DfCrosshair.flush();
        super.B();
    }

    /** fdb.aNg: the game shows / hides its crosshair (game mode vs GUI mode) */
    void gameMode(boolean on) {
        this.wanted = on;
        if (this.failed) {
            this.original.ht(on);
            this.ht(false);
        } else {
            this.original.ht(false);
            this.ht(on);
        }
    }

    private void frame() {
        if (this.failed) return;
        try {
            DfCrosshair.ensureLoaded();
            long now = System.currentTimeMillis();
            DfCrosshair.tick(now);
            DfCrosshairPrefs p = DfCrosshair.prefs;
            this.frame++;
            if (p.perWeapon) {
                if (this.frame % 6 == 0 || this.seenSlot < 0) this.slot = weaponSlot();
            } else {
                this.slot = DfCrosshairPrefs.ALL;
            }
            DfCrosshairProfile prof = p.profiles[this.slot];
            int spreadPx = prof.spread && prof.style != DfCrosshairProfile.CLASSIC ? this.spread(prof) : 0;
            int h = this.ud.iqK.getHeight();
            if (DfCrosshair.version == this.seenVersion && this.slot == this.seenSlot && spreadPx == this.seenSpread
                    && (h == this.seenH || !p.scaleRes)) return;
            this.seenVersion = DfCrosshair.version;
            this.seenSlot = this.slot;
            this.seenSpread = spreadPx;
            this.seenH = h;
            this.view.show(prof, DfCrosshairPrefs.resolutionScale(h, p.scaleRes), spreadPx);
        } catch (Throwable t) {
            this.failed = true;
            dkh.c(4, "DfCrosshair", "the New UI crosshair failed, showing the game's own: " + t);
            this.gameMode(this.wanted);
        }
    }

    /** MELEE / BOW / MAGIC from the weapon in hand */
    private int weaponSlot() {
        try {
            maa m = DfAim.mover();
            if (m == null) return DfCrosshairPrefs.MELEE;
            keb k = m.LI();
            dll d = m.dy();
            if (k == null) return DfCrosshairPrefs.MELEE;
            int wm = k.bXK();
            boolean melee = d == null || d.atA() == null || d.atA().bGl();
            int s = DfCrosshairPrefs.slotFor(wm, melee);
            DfCrosshair.liveSlot = s;
            return s;
        } catch (Throwable t) {
            return DfCrosshairPrefs.MELEE;
        }
    }

    /** the arms' push in px for the current speed (smoothed both ways) */
    private int spread(DfCrosshairProfile prof) {
        long ns = System.nanoTime();
        double dt = this.lastNs == 0L ? 0.016 : Math.min(0.25, Math.max(0.001, (ns - this.lastNs) / 1e9));
        this.lastNs = ns;
        double speed = 0.0;
        try {
            SFVector3 pos = this.ud.cN().aHN.getPosition();
            if (pos != null) {
                if (this.hasLast) {
                    double dx = pos.x - this.lastX, dz = pos.z - this.lastZ;
                    speed = Math.sqrt(dx * dx + dz * dz) / dt;
                    if (speed > 40.0) speed = 0.0;          // a teleport / recall: not movement
                }
                this.lastX = pos.x;
                this.lastZ = pos.z;
                this.hasLast = true;
            }
        } catch (Throwable t) {
            speed = 0.0;
        }
        double k = 1.0 - Math.exp(-dt / 0.1);
        this.speedAvg += (speed - this.speedAvg) * k;
        double target = Math.max(0.0, Math.min(1.0, (this.speedAvg - 0.5) / 5.5));
        this.spreadNow += (target - this.spreadNow) * (1.0 - Math.exp(-dt / 0.08));
        int max = 3 + prof.size / 4;
        return (int) Math.round(this.spreadNow * max);
    }
}
