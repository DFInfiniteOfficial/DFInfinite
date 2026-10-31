// override_ui (field of view, 2026-10-23, Source/notes/fov.md): the player's Field of View (Options > Video, top row).
//
// The engine has one FOV per camera: the player camera bvd.cyr (an SFCamera gqz, created by kjn.alm with 0.7853982 rad
// = 45 degrees VERTICAL; the projection is D3DXMatrixPerspectiveFovLH(fovY, viewport W/H)). It can be changed at any
// time with the game's own camera-modify request 2054 (cxg, flag 16 = FieldOfView; native SFCameraRequestManager ->
// FUN_103c2b80, the projection is rebuilt on the next frame) - the same message the worldbuilder's "Camera
// Parameters" dialog (bwq) sends. So no native patch: the option is Java only.
//
// hfov = 0 means "original": nothing is ever sent (the game exactly as before). Otherwise hfov is the HORIZONTAL angle
// in degrees, converted with the camera's own viewport aspect (DfFovMath). The value is also written into the Java
// camera object (gqz.ct) so a re-created camera and the event-camera copy (hll.biu) keep it.
//
// Every first-person / third-person / mount / boat / siege / death camera is a controller moving the SAME camera
// object, so the FOV holds for all of them; the game has no zoom that changes the FOV (no bow zoom). The first-person
// hands are drawn in a second pass with the same FOV (near plane 0.01), so they get smaller at a wide FOV - see the note.
//
// Persisted per character in gui_persistence.xml, scope DfLayout, key FieldOfView (DfUiLayout.persist; absent = 0).
public final class DfFov {
    private DfFov() {
    }

    /** the committed setting: 0 = original, else horizontal degrees */
    public static int hfov = 0;
    /** while the Options > Video slider is being dragged: the previewed setting, else -1 */
    private static int preview = -1;

    // what the camera has now (to re-send only when something changed)
    private static Object appliedCamera;
    private static int appliedSetting = 0;
    private static int appliedW, appliedH;
    private static long lastCheck;
    private static int logged;

    /** the setting that should be on screen now */
    static int wanted() {
        return preview >= 0 ? preview : hfov;
    }

    /** Options > Video > Apply / OK */
    static void set(int stored) {
        hfov = DfFovMath.sanitize(stored);
        preview = -1;
        applyNow();
    }

    /** the slider moved (before Apply): show it at once */
    static void preview(int stored) {
        preview = DfFovMath.sanitize(stored);
        applyNow();
    }

    /** Cancel / the window closed without Apply */
    static void endPreview() {
        if (preview < 0) return;
        preview = -1;
        applyNow();
    }

    /** read from the persistence file (login) */
    static void loaded(int stored) {
        hfov = DfFovMath.sanitize(stored);
        preview = -1;
        applyNow();
    }

    /** the camera's viewport aspect (what the engine projects with); 16:9 until the camera exists */
    static double aspect() {
        gqz c = cameraObject();
        if (c != null && c.Op() > 0 && c.Oq() > 0) return DfFovMath.aspect(c.Op(), c.Oq());
        return DfFovMath.aspect(hip.idk, hip.idl);
    }

    private static gqz cameraObject() {
        try {
            lit l = DfAim.cameraManager();
            if (l == null || l.getMessageDelegator() == null) return null;
            kof o = l.getMessageDelegator().br(bvd.cyr);
            return o instanceof gqz ? (gqz) o : null;
        } catch (Throwable t) {
            return null;
        }
    }

    /** yg.doTick (every frame while in the world): re-send after a new camera object or viewport, twice a second */
    static void tick() {
        long now = System.currentTimeMillis();
        if (now - lastCheck < 500) return;
        lastCheck = now;
        applyIfChanged(false);
    }

    static void applyNow() {
        applyIfChanged(true);
    }

    private static void applyIfChanged(boolean force) {
        try {
            lit l = DfAim.cameraManager();
            gqz cam = cameraObject();
            if (l == null || cam == null) return;
            int want = wanted();
            int w = cam.Op(), h = cam.Oq();
            if (cam != appliedCamera) {
                // a new camera object is created with the game's own 45 degrees (kjn.alm)
                appliedCamera = cam;
                appliedSetting = 0;
            }
            boolean resize = w != appliedW || h != appliedH;
            appliedW = w;
            appliedH = h;
            if (want == appliedSetting && (want == 0 || !resize)) return;   // original = never sent; same angle
            double a = DfFovMath.aspect(w, h);
            float v = DfFovMath.verticalFor(want, a);
            exv md = l.getMessageDelegator();
            cxg m = (cxg) md.ef(2054);   // SFCameraModifyRequest
            m.ba(bvd.cyr);
            m.i(l.getGUID());
            m.mL(16);                    // FieldOfView only
            m.ct(v);
            md.a(m);
            cam.ct(v);                   // keep the Java camera object in step (re-creation, event cameras)
            appliedSetting = want;
            if (logged < 6) {
                logged++;
                dkh.c(4, "DfFov", "field of view: setting=" + (want == 0 ? "original" : want + " deg horizontal")
                        + " camera viewport=" + w + "x" + h + " (" + DfFovMath.aspectName(a) + ") render=" + hip.idk + "x" + hip.idl
                        + " -> vertical " + Math.round(Math.toDegrees(v) * 100) / 100.0 + " deg = horizontal "
                        + Math.round(DfFovMath.horizontalDeg(v, a) * 100) / 100.0 + " deg" + (force ? "" : " (re-sent)"));
            }
        } catch (Throwable t) {
            dkh.c(4, "DfFov", "field of view not applied: " + t);
        }
    }
}
