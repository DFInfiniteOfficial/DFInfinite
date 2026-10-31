// override_ui (arena spectate, 2026-10-24, Source/notes/game_mode_protocol.md 9.7): the free camera of a spectator.
// Server: "[mode] spectate on <x> <z> <r> <y0> <y1>" / "[mode] spectate off [reason]"; client: "!mode spectate on|off".
//
// The game already has a detached free camera (its "camera hack" developer keys F8 a_Toggle_Camera_Relation and F7
// a_Toggle_Move_Camera, java_1048debug jhk 460-493 / lit 994-1018): with the camera detached from the character (lit relation
// off) and the movement state's "move camera" flag on (imb.iWc), jhk.bQd sends every movement key to the CAMERA (lit.b: 6
// directions incl. up / down, sprint / walk speeds) instead of the character, and the mouse turns the camera. Spectate switches
// exactly that on (without the GM check those keys have) and off again; the character stands still on the Lobby.
// While on: jhk lets through only movement (-> camera), mouse look and a screenshot; every skill / attack / use / test action
// is dropped, F (a_Use) and Esc end spectating; the action bar does not fire (lxf). The camera is kept inside the server's
// cylinder every frame (clamped back when it leaves). Off: camera re-attached, the flag restored, movement keys released.
import spenefett.util.SFVector3;

public final class DfUiSpectate {
    private DfUiSpectate() {
    }

    public static volatile boolean on;
    public static float cx, cz, cr = 100f, y0 = 0f, y1 = 10000f;
    static boolean detachedByUs, iwcWas;
    static jhk handler;
    static long startedAt;
    static String lastReason = "";

    // ---- pure -----------------------------------------------------------------------------------------------------------------

    /** a point kept inside the cylinder (centre cx/cz, radius cr, heights y0..y1); null = already inside */
    public static float[] clamp(float x, float y, float z, float cx, float cz, float cr, float y0, float y1) {
        float dx = x - cx, dz = z - cz;
        float d = (float)Math.sqrt(dx * dx + dz * dz);
        boolean out = d > cr || y < y0 || y > y1;
        if (!out) return null;
        if (d > cr) {
            float k = cr / d;
            dx *= k;
            dz *= k;
        }
        return new float[]{cx + dx, Math.max(y0, Math.min(y1, y)), cz + dz};
    }

    /** "spectate on|off ..." (the verb's words) */
    static void onLine(String[] w, long now) {
        if (w.length >= 2 && w[1].equals("on")) {
            if (w.length >= 7) {
                cx = DfUiMode.parseFloat(w[2]);
                cz = DfUiMode.parseFloat(w[3]);
                cr = Math.max(5f, DfUiMode.parseFloat(w[4]));
                y0 = DfUiMode.parseFloat(w[5]);
                y1 = Math.max(y0 + 2f, DfUiMode.parseFloat(w[6]));
            }
            pending = 1;
        } else if (w.length >= 2 && w[1].equals("off")) {
            lastReason = w.length > 2 ? w[2] : "stopped";
            pending = -1;
        }
    }

    /** 1 = start, -1 = stop on the next frame (the game's camera is touched only from the GUI frame) */
    static int pending;

    public static String hudText() {
        int n = DfUiMode.num(DfUiMode.state, "spectators", 0);
        return "Spectating" + (n > 1 ? " (" + n + " watching)" : "") + " - F or Esc to return";
    }

    // ---- game glue ----------------------------------------------------------------------------------------------------------

    static void frame(long now) {
        if (pending == 1) {
            pending = 0;
            start(now);
        } else if (pending == -1) {
            pending = 0;
            stop("server: " + lastReason);
        }
        if (!on) return;
        if (!DfUiMode.active || jhk.dfLast != handler) {
            stop(DfUiMode.active ? "new session" : "mode off");
            return;
        }
        try {                                                   // keep the camera inside the cylinder
            gqz cam = camera();
            if (cam != null) {
                SFVector3 p = cam.getPosition();
                float[] c = clamp(p.x, p.y, p.z, cx, cz, cr, y0, y1);
                if (c != null) cam.setPosition(new SFVector3(c[0], c[1], c[2]));
            }
        } catch (Throwable t) {
            // the camera object is not reachable this frame
        }
    }

    static gqz camera() throws Exception {
        java.lang.reflect.Field f = lit.class.getDeclaredField("acF");
        f.setAccessible(true);
        return (gqz)f.get(handler.bPV());
    }

    static void start(long now) {
        if (on) return;
        try {
            handler = jhk.dfLast;
            if (handler == null) {
                dkh.c(4, "DfUiSpectate", "no action handler: spectate not started");
                return;
            }
            imb m = handler.bPX();
            lit cam = handler.bPV();
            for (int i = 0; i < m.aYJ.length; i++) m.aYJ[i] = false;   // the character stops where it stands
            iwcWas = m.iWc;
            m.iWc = true;
            detachedByUs = false;
            if (cam.cmg()) {                                    // attached to the character: detach (= the game's F8)
                fdk f = new fdk();
                f.setType(crm.dWH);
                cam.a(f);
                detachedByUs = true;
            }
            on = true;
            startedAt = now;
            DfUiModeWindow.close("*");                         // the team pick window and its cursor go away: mouse look flies
            escape(true);
            dkh.c(3, "DfUiSpectate", "free camera on: cylinder " + cx + "," + cz + " r " + cr + " y " + y0 + ".." + y1 + ", detached " + detachedByUs);
        } catch (Throwable t) {
            dkh.c(4, "DfUiSpectate", "start: " + t);
            on = false;
        }
    }

    static void stop(String why) {
        if (!on) return;
        on = false;
        try {
            imb m = handler.bPX();
            lit cam = handler.bPV();
            for (int i = 0; i < m.aYJ.length; i++) m.aYJ[i] = false;
            m.iWc = iwcWas;
            if (!cam.cmg()) {                                   // back on the character (= the game's F8 again)
                fdk f = new fdk();
                f.setType(crm.dWH);
                cam.a(f);
            }
        } catch (Throwable t) {
            dkh.c(4, "DfUiSpectate", "stop: " + t);
        }
        escape(false);
        dkh.c(3, "DfUiSpectate", "free camera off (" + why + ")");
    }

    /** the player ends it (F, Esc, the Exit button): back at once, and tell the server */
    static void exitByPlayer() {
        if (!on) return;
        stop("player");
        DfUiMode.request("spectate off");
    }

    // ---- jhk gate (called first in jhk.h for every action) ------------------------------------------------------------------

    /** true = the action is dropped while spectating (moveOrLook: a movement or rotation action, pressed: key down) */
    static boolean blocks(int type, boolean moveOrLook, boolean pressed) {
        if (!on) return false;
        if (type == crm.dXo) {                                 // F (a_Use): end spectating
            if (pressed) exitByPlayer();
            return true;
        }
        if (moveOrLook) return false;                           // movement -> the camera (imb.iWc), mouse look
        return type != crm.dWB;                                 // a screenshot is fine; skills, attacks, use, tests are not
    }

    // ---- Esc ----------------------------------------------------------------------------------------------------------------

    private static bcs escOn;
    private static final kii ESC = new kii() {
        public boolean cO() {
            if (!on) return false;
            exitByPlayer();
            return true;
        }
    };

    static void escape(boolean add) {
        try {
            if (add) {
                bcs ui = amh.aHw.cM();
                if (ui == null) return;
                ui.iqK.a(true, ESC, 27, spenefett.input.framework.winmsg.SFKeyModifier.SetOfNone);
                escOn = ui;
            } else if (escOn != null) {
                escOn.iqK.a(false, ESC, 27, spenefett.input.framework.winmsg.SFKeyModifier.SetOfNone);
                escOn = null;
            }
        } catch (Throwable t) {
            dkh.c(4, "DfUiSpectate", "Esc key: " + t);
        }
    }
}
