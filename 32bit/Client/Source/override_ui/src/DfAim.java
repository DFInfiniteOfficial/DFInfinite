// override_ui (third-person aim, 2026-10-22, Source/notes/third_person_aim.md): "Third-person bow" and
// "Third-person magic" (Options > Input). Both default OFF = the original game (a readied bow or spell forces the
// first-person camera, SFPlayerMovementHandler maa.I / maa.cuC).
//
// ON: maa keeps the third-person camera for that weapon mode, the first-person hands overlay is hidden while the
// camera is third person (yg), and SFClientSkill (evf) sends the skill's view rotation as the direction from the
// character's launch point to the point under the crosshair (DfAimMath) instead of the camera's own rotation, so the
// shot goes where the crosshair points. Same message (4620 es, Position + Rotation) the game always sends; the
// server (missile objects, ShooterService, line harvesters) needs no change.
//
// Persisted per character in gui_persistence.xml, scope DfLayout, keys ThirdPersonBow / ThirdPersonMagic
// (DfUiLayout.persist; files without them read OFF).
import java.lang.reflect.Field;
import spenefett.util.SFVector3;

public final class DfAim {
    private DfAim() {
    }

    /** weapon modes (bwm): 1 unarmed, 2 combat, 3 spell, 4 tool */
    public static final int WM_COMBAT = 2;
    public static final int WM_SPELL = 3;

    public static boolean bow = false;
    public static boolean magic = false;
    /** over-the-shoulder view while aiming (DfShoulderCam): false = right shoulder (default), true = left */
    public static boolean shoulderLeft = false;
    /** DfShoulderMath.AMOUNT_M index: 0 Off, 1 Small, 2 Medium (default), 3 Large */
    public static int shoulderAmount = 2;

    private static maa mover;     // SFPlayerMovementHandler (one per session; the latest wins)
    private static lit camera;    // SFCameraManager
    private static Field hitsField;
    private static boolean hitsFieldTried;
    private static int logged;
    private static final int LOG_MAX = 12;

    /** maa's constructor */
    static void bind(maa m, lit l) {
        mover = m;
        camera = l;
    }

    /** the camera manager bound by maa (field of view, DfFov, uses it to reach the camera object) */
    /** the movement handler bound by maa (DfShoulderCam reaches the object space through it) */
    static maa mover() {
        return mover;
    }

    /** a bow / spell is readied with its Third-person option on and the camera is third person */
    static boolean aimingNow() {
        try {
            return activeNow();
        } catch (Throwable t) {
            return false;
        }
    }

    static lit cameraManager() {
        return camera;
    }

    /** is the camera the third-person controller right now (not mount / boat / death / first person) */
    public static boolean cameraThirdPerson() {
        try {
            return camera != null && camera.cmk();
        } catch (Throwable t) {
            return false;
        }
    }

    /** the option that applies to this weapon mode (melee = the combat weapon's skill is a melee skill) */
    public static boolean wantsThirdPerson(int weaponMode, boolean melee) {
        if (weaponMode == WM_SPELL) return magic;
        if (weaponMode == WM_COMBAT && !melee) return bow;
        return false;
    }

    private static boolean activeNow() {
        maa m = mover;
        if (m == null || !cameraThirdPerson()) return false;
        keb k = m.LI();
        dll d = m.dy();
        if (k == null || d == null) return false;
        int wm = k.bXK();
        boolean melee = d.atA() != null && d.atA().bGl();
        return wantsThirdPerson(wm, melee);
    }

    /**
     * evf (SFClientSkill), PERFORMING with view data: the rotation to send. The original (the camera's rotation)
     * unless an option is on for the current weapon mode and the camera is third person.
     */
    static jei aim(SFVector3 launch, jei original) {
        if (launch == null || (!bow && !magic)) return original;
        try {
            if (!activeNow()) return original;
            lit cam = camera;
            SFVector3 cp = cam.getCameraPosition();
            jei cr = cam.bgT();
            if (cp == null || cr == null) return original;
            SFVector3 fv = cr.cx(new SFVector3(0.0f, 0.0f, 1.0f));
            double[] c = {cp.x, cp.y, cp.z};
            double[] f = DfAimMath.norm(new double[]{fv.x, fv.y, fv.z});
            double[] l = {launch.x, launch.y, launch.z};
            double[] hits = hitDistances();
            double[] t = DfAimMath.target(c, f, l, hits);
            double[] dir = DfAimMath.direction(l, t, f);
            jei q = jei.cy(new SFVector3((float) dir[0], (float) dir[1], (float) dir[2]));
            if (logged < LOG_MAX) {
                logged++;
                dkh.c(4, "DfAim", "third-person aim: camera=" + fmt(c) + " fwd=" + fmt(f) + " launch=" + fmt(l)
                        + " hits=" + (hits == null ? 0 : hits.length) + " target=" + fmt(t) + " dir=" + fmt(dir)
                        + " (camera-parallel would be off by " + Math.round(DfAimMath.angleDeg(dir, f) * 10) / 10.0 + " deg)"
                        + firstHitCheck(c, f));
            }
            return q;
        } catch (Throwable th) {
            dkh.c(4, "DfAim", "aim failed, original rotation sent: " + th);
            return original;
        }
    }

    /** the crosshair sensor's hits (atl.bcq, distances from the camera along the ray); null when none / unknown */
    private static double[] hitDistances() {
        try {
            maa m = mover;
            if (m == null) return null;
            hiv h = (hiv) m.getMessageDelegator().aKm().bkz().br(bvd.cWV);
            if (h == null) return null;
            atl a = h.bqN();
            if (a == null) return null;
            if (!hitsFieldTried) {
                hitsFieldTried = true;
                try {
                    hitsField = atl.class.getDeclaredField("bcq");
                    hitsField.setAccessible(true);
                } catch (Throwable t) {
                    hitsField = null;
                    dkh.c(4, "DfAim", "crosshair hit list not readable (" + t + "); using the first hit only");
                }
            }
            cyv[] all = hitsField != null ? (cyv[]) hitsField.get(a) : null;
            if (all != null && all.length > 0) {
                double[] d = new double[all.length];
                for (int i = 0; i < all.length; i++) d[i] = all[i] == null ? -1 : all[i].lB;
                return d;
            }
            if (a.getPosition() != null && a.DJ() > 0) return new double[]{a.DJ()};
        } catch (Throwable t) {
            // no sensor yet (loading) - the far point is used
        }
        return null;
    }

    /**
     * log helper: the sensor's first hit Position projected on the ray vs its distance - they should agree if the
     * hit distances are measured from the camera along the ray (the assumption DfAimMath relies on)
     */
    private static String firstHitCheck(double[] c, double[] f) {
        try {
            hiv h = (hiv) mover.getMessageDelegator().aKm().bkz().br(bvd.cWV);
            atl a = h == null ? null : h.bqN();
            if (a == null || a.getPosition() == null) return "";
            SFVector3 p = a.getPosition();
            double along = DfAimMath.dot(DfAimMath.sub(new double[]{p.x, p.y, p.z}, c), f);
            return " firstHit: distance=" + Math.round(a.DJ() * 100) / 100.0 + " position-along-ray=" + Math.round(along * 100) / 100.0;
        } catch (Throwable t) {
            return "";
        }
    }

    /** Options > Apply: switch the camera now if a bow / spell is out */
    static void set(boolean newBow, boolean newMagic) {
        boolean changed = newBow != bow || newMagic != magic;
        bow = newBow;
        magic = newMagic;
        if (changed) reapply();
    }

    /** re-run the game's own camera choice for the current weapon mode (maa.I = notifyWeaponModeChanged) */
    static void reapply() {
        try {
            maa m = mover;
            if (m == null) return;
            keb k = m.LI();
            if (k == null || !k.isAlive()) return;
            int wm = k.bXK();
            if (wm == WM_COMBAT || wm == WM_SPELL) m.I(wm);
        } catch (Throwable t) {
            dkh.c(4, "DfAim", "camera re-apply failed: " + t);
        }
    }

    private static String fmt(double[] v) {
        return "[" + Math.round(v[0] * 100) / 100.0 + "," + Math.round(v[1] * 100) / 100.0 + "," + Math.round(v[2] * 100) / 100.0 + "]";
    }
}
