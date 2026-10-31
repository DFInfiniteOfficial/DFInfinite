// override_ui (over-the-shoulder camera, 2026-10-23, Source/notes/third_person_aim.md section 9): while the camera is
// third person AND a bow / spell is readied with its Third-person option on, the camera slides to the chosen shoulder
// (DfAim.shoulderLeft, DfAim.shoulderAmount), a little up and closer, blended in / out in ~0.2 s. Normal third person
// is untouched (offset 0 = the game's own pivot, re-sent once when leaving).
//
// How: the game's own third-person controller modify request (2052 hnx, flag 8 = Offset hnx.wq, flag 0x800 = arm
// length hnx.itd; native FUN_01312880 copies them into the live controller, the same request the mouse-wheel zoom
// uses with flag 0x2000). The Offset is world space, so it is re-sent every tick while shifted (it follows the yaw).
//
// Walls: the native controller already pulls the camera in along its arm (pivot -> camera sweep with the collision
// mask 2040030). Sideways it cannot know, so two line-sweep sensors (518 fpk, the same kind the game's crosshair
// sensor is, attached to the camera, 1.6 m to the camera's local -X and +X, the own body excluded) report what is
// beside the camera; each hit's lateral distance (its position projected on the camera's right vector) limits the
// offset on that side (DfShoulderMath.target, 0.35 m margin), so the camera slides back in instead of into the wall.
//
// The crosshair ray (DfAim.aim) is taken from the real camera every shot, so the aim stays exact at any offset.
import spenefett.response.SFResponseBase;
import spenefett.util.SFGUID;
import spenefett.util.SFVector3;

public final class DfShoulderCam extends esw {
    private static DfShoulderCam instance;
    private static maa boundTo;

    private static final float SENSOR_LEN = 1.6f;

    private double side = 0.0;          // current lateral offset, + = right
    private boolean shifted = false;    // the controller holds a non-base offset / arm
    private long lastNanos = 0;
    private SFGUID sensorA;             // camera-local +X
    private SFGUID sensorB;             // camera-local -X
    private boolean sensorsMade = false;
    private double clearRight = Double.POSITIVE_INFINITY;
    private double clearLeft = Double.POSITIVE_INFINITY;
    private long clearAtA = 0, clearAtB = 0;
    private double rightA = Double.POSITIVE_INFINITY, leftA = Double.POSITIVE_INFINITY;
    private double rightB = Double.POSITIVE_INFINITY, leftB = Double.POSITIVE_INFINITY;
    private int logged = 0;
    private boolean ringB = false;

    /** yg.doTick (every frame for the local player) */
    static void tick() {
        try {
            maa m = DfAim.mover();
            if (m == null || m.getMessageDelegator() == null) return;
            if (instance == null || boundTo != m) {
                instance = new DfShoulderCam();
                instance.setMessageDelegator(m.getMessageDelegator());
                instance.setGUID(m.getMessageDelegator().DT());
                m.getMessageDelegator().a(instance);
                boundTo = m;
            }
            instance.step();
        } catch (Throwable t) {
            dkh.c(4, "DfAim", "shoulder camera tick failed: " + t);
        }
    }

    private void step() {
        long now = System.nanoTime();
        if (this.lastNanos != 0 && now - this.lastNanos < 2000000L) return;   // once per frame, whoever calls
        double dt = this.lastNanos == 0 ? 0.0 : Math.min(0.1, (now - this.lastNanos) / 1e9);
        this.lastNanos = now;
        lit cam = DfAim.cameraManager();
        boolean third = DfAim.cameraThirdPerson();
        if (!third || cam == null) {
            // another controller (first person, mount, death...) was made from the game's own values: start again at 0
            this.side = 0.0;
            this.shifted = false;
            return;
        }
        boolean active = DfAim.aimingNow();
        double amount = DfShoulderMath.amount(DfAim.shoulderAmount);
        if (active && amount > 0 && !this.sensorsMade) this.makeSensors();
        this.combineClearance(now);
        double target = DfShoulderMath.target(active, DfAim.shoulderLeft, amount, this.side, this.clearRight, this.clearLeft);
        double before = this.side;
        this.side = DfShoulderMath.blend(this.side, target, dt);
        if (this.side == 0.0 && target == 0.0) {
            if (this.shifted) {
                this.send(cam, 0.0, 0.0);   // back to the game's own pivot and arm, once
                this.shifted = false;
                this.log("shoulder view OFF");
            }
            return;
        }
        double w = DfShoulderMath.weight(this.side, amount > 0 ? amount : Math.abs(this.side));
        this.send(cam, this.side, w);   // every tick while shifted: the world offset follows the yaw
        if (!this.shifted) this.log("shoulder view ON: " + (DfAim.shoulderLeft ? "left" : "right") + " " + amount + " m");
        this.shifted = true;
        if (before != 0.0 && Math.abs(target) + 0.01 < Math.abs(before) && active) {
            this.log("shoulder view pulled in by a wall: target " + Math.round(target * 100) / 100.0 + " m (clear right " + this.clearRight + ", left " + this.clearLeft + ")");
        }
    }

    private void send(lit cam, double side, double w) {
        gqz camera = this.cameraObject();
        if (camera == null) return;
        SFVector3 b = ltp.cqN().cqQ();
        double[] base = b == null ? new double[]{0, 1.6, 0} : new double[]{b.x, b.y, b.z};
        jei r = camera.getRotation();
        SFVector3 f = r == null ? new SFVector3(0.0f, 0.0f, 1.0f) : r.cx(new SFVector3(0.0f, 0.0f, 1.0f));
        double[] o = DfShoulderMath.offset(base, new double[]{f.x, f.y, f.z}, side, w);
        hnx h = (hnx) this.MessageDelegator.ef(2052);
        h.isX = 8 | 0x800;
        h.ada = cam.getGUID();
        h.anu = camera.getGUID();
        h.wp = bvd.cWY;
        h.wq = new SFVector3((float) o[0], (float) o[1], (float) o[2]);
        h.itd = (float) DfShoulderMath.arm(w);
        this.MessageDelegator.a(h);
    }

    private gqz cameraObject() {
        try {
            return (gqz) this.MessageDelegator.aKm().bkz().br(bvd.cyr);
        } catch (Throwable t) {
            return null;
        }
    }

    private void makeSensors() {
        this.sensorsMade = true;
        try {
            maa m = DfAim.mover();
            dll d = m == null ? null : m.dy();
            SFGUID body = d == null || d.bu() == null ? null : d.bu().getGUID();
            this.sensorA = this.makeSensor(1.0f, body);
            this.sensorB = this.makeSensor(-1.0f, body);
            this.log("shoulder wall sensors created (camera-local +X / -X, " + SENSOR_LEN + " m)");
        } catch (Throwable t) {
            dkh.c(4, "DfAim", "shoulder wall sensors failed: " + t + " (no sideways wall check)");
        }
    }

    private SFGUID makeSensor(float x, SFGUID body) {
        fpk f = (fpk) this.MessageDelegator.ef(518);
        SFGUID id = this.MessageDelegator.DT();
        f.ada = this.GUID;
        f.awP = true;
        f.ab = id;
        f.glQ = 65;
        f.glR = 0;
        f.glT = 0;
        f.Length = SENSOR_LEN;
        if (body != null) {
            f.glQ |= 8;
            f.glU = new SFGUID[]{body};
        }
        f.StartDirection = new SFVector3(x, 0.0f, 0.0f);
        f.glV = true;
        f.glS = 2;
        f.bT = bvd.cyr;
        f.DeltaPos = new SFVector3();
        f.dee = new SFVector3();
        this.MessageDelegator.a(f);
        return id;
    }

    @Override
    public void receiveResponse(SFResponseBase r) {
        switch (r.azW()) {
            case 512: {
                if (((fwe) r).getResult() != 0) dkh.c(4, "DfAim", "a shoulder wall sensor could not be created");
                return;
            }
            case 517: {
                this.hits((bxg) r);
                return;
            }
        }
        super.receiveResponse(r);
    }

    /** lateral distance of every hit to the right (+) / left (-) of the camera, nearest per side */
    private void hits(bxg b) {
        double right = Double.POSITIVE_INFINITY;
        double left = Double.POSITIVE_INFINITY;
        gqz camera = this.cameraObject();
        if (camera != null && b.ddH != null) {
            SFVector3 p = camera.getPosition();
            jei rot = camera.getRotation();
            SFVector3 f = rot == null ? new SFVector3(0.0f, 0.0f, 1.0f) : rot.cx(new SFVector3(0.0f, 0.0f, 1.0f));
            double[] rv = DfShoulderMath.right(new double[]{f.x, f.y, f.z});
            for (int i = 0; i < b.ddH.length; i++) {
                cyv c = b.ddH[i];
                if (c == null || c.Position == null || p == null) continue;
                double lat = (c.Position.x - p.x) * rv[0] + (c.Position.z - p.z) * rv[2];
                if (lat >= 0) right = Math.min(right, lat);
                else left = Math.min(left, -lat);
            }
        }
        long now = System.nanoTime();
        // which sensor answered: the response carries the sensor GUID (ckF) or the request GUID (pt) [I]
        boolean fromA = this.sensorA != null && (this.sensorA.equals(b.ckF) || this.sensorA.equals(b.pt));
        boolean fromB = this.sensorB != null && (this.sensorB.equals(b.ckF) || this.sensorB.equals(b.pt));
        if (!fromA && !fromB) {
            fromB = this.ringB;   // not identifiable: alternate, so the two latest reports are both kept
            this.ringB = !this.ringB;
        }
        if (fromB) {
            this.rightB = right;
            this.leftB = left;
            this.clearAtB = now;
        } else {
            this.rightA = right;
            this.leftA = left;
            this.clearAtA = now;
        }
    }

    private void combineClearance(long now) {
        // the latest report of each sensor stands until it reports again (sensors report when their hits change)
        boolean a = this.clearAtA != 0;
        boolean b = this.clearAtB != 0;
        this.clearRight = Math.min(a ? this.rightA : Double.POSITIVE_INFINITY, b ? this.rightB : Double.POSITIVE_INFINITY);
        this.clearLeft = Math.min(a ? this.leftA : Double.POSITIVE_INFINITY, b ? this.leftB : Double.POSITIVE_INFINITY);
    }

    private void log(String s) {
        if (this.logged < 20) {
            this.logged++;
            dkh.c(4, "DfAim", s);
        }
    }
}
