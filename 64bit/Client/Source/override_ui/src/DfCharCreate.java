// override_ui [character creation rework 2026-10-31, Research/Notes/CHARACTER_CREATION_DESIGN.md]: the line-up of the character
// creator (ewh): where the models stand, where the camera goes, the walks and the camera glides. Pure maths plus a little state;
// ewh sends the messages.
//
// Round 2 (owner's live test on hdrp10):
//  * the 64-bit client never played the creator's animated camera path (rebuild64 mw_camera.cpp: "first key used"), so the camera
//    stayed on the first race camera for the whole creator (only two models in view, the gender / appearance models off screen).
//    The camera is now driven from here: every glide is eased in Java and sent as the camera's position + rotation (fhv 2049, the
//    message the game's own camera object uses), so it works on the DX11 and the HDRP mirror client alike (Unity mirrors it).
//  * walks play the race's own walk animation (normal_walk_forward / _backward / _left / _right of the animation states, sent as
//    7425 animation start like wildlife does) and go STRAIGHT: forward to the camera, back, or sideways; the model always faces
//    the camera; normal_idle when it stops.
//  * DATA-DRIVEN: every position comes from dfdata/xml-files/client/cc_config/cc_lineup.properties when that file exists (keys and
//    defaults in DEF), so the stage can move without a client build.
//
// Frame: the line-up centre C (center.x / center.z, floor), the camera heading (degrees; the cameras look along
// u = (sin h, cos h), the models face -u), right r = (cos h, -sin h). pos(a, b, h) = C + r * a - u * b + up * h.
//   line(race)       pos((index - 2.5) * spacing, 0)   the six males, button order Human Dwarf Alfar Mahirim Mirdain Ork
//   overview camera  pos(0, overview.distance, overview.height) aiming at overview.aim over the line's centre
//   race camera      leans focus.lean of the way towards the chosen model, focus.distance away
//   gender row       the chosen male walks gender.forward straight forward; the female walks in from gender.enter to his right
//                    and stops gender.gap beside him; the gender camera gender.cam.distance in front of the pair
//   appearance spot  appearance.forward further straight forward; body camera body.distance in front, body.side to the right
//                    (the options panel is on the right); face camera face.distance in front, at the head
// Head heights per race and gender come from the original face cameras of cc_setup.xml (their height over the model).
import java.io.File;
import java.io.FileInputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import spenefett.util.SFVector3;

public final class DfCharCreate {
    /** race ids in button order: Human, Dwarf, Alfar, Mahirim, Mirdain, Ork (1 alfar, 2 dwarf, 3 human, 4 mahirim, 5 mirdain, 6 ork) */
    public static final int[] ORDER = {3, 2, 1, 4, 5, 6};
    public static final String[] NAMES = {"Human", "Dwarf", "Alfar", "Mahirim", "Mirdain", "Ork"};
    public static final int TO_GENDER = 1, TO_APPEARANCE = 2, TO_RACE = 3;
    public static final String FILE = "dfdata/xml-files/client/cc_config/cc_lineup.properties";
    static final String[][] DEF = {
        {"center.x", "-1872"}, {"center.z", "1872"}, {"floor", "219.40"}, {"heading", "0"},
        {"spacing", "1.6"}, {"hide.depth", "50"},
        {"overview.distance", "8.4"}, {"overview.height", "1.45"}, {"overview.aim", "1.20"},
        {"focus.distance", "7.2"}, {"focus.lean", "0.30"}, {"focus.height", "1.45"}, {"focus.aim", "1.20"},
        {"gender.forward", "2.2"}, {"gender.gap", "1.0"}, {"gender.enter", "2.6"}, {"gender.range", "1.6"},
        {"gender.cam.distance", "3.6"}, {"gender.cam.height", "1.35"}, {"gender.cam.aim", "1.05"}, {"gender.lean", "0.15"},
        {"appearance.forward", "1.4"},
        {"body.distance", "2.9"}, {"body.side", "0.55"}, {"body.height", "1.15"}, {"body.aim", "0.95"},
        {"face.distance", "0.95"}, {"face.side", "0.16"},
        {"name.distance", "4.6"}, {"name.height", "1.25"}, {"name.aim", "0.50"},
        {"walk.speed", "1.45"}, {"glide.speed", "2.4"}, {"glide.min", "0.9"}, {"glide.max", "2.6"},
        {"zoom.step", "0.14"}, {"zoom.seconds", "0.28"},
        {"fov.vertical", "0.785398"}};

    /** true while a creator runs with the line-up (the race / gender screens then send the direct-pick actions) */
    public static volatile boolean active = false;
    /** the current creator (the gender screen reads the projection from it) */
    public static volatile DfCharCreate current = null;

    final Properties p = new Properties();
    double cx, cz, floor, heading, ux, uz, rx, rz;
    /** head height over the floor per race (1..6) and gender (1..2), from the original face cameras */
    final double[][] head = new double[7][3];
    public final List moves = new ArrayList();
    /** the screen to show when the walks end (TO_*), 0 = none */
    public int next = 0;
    /** the race whose gender row / appearance spot is in use */
    public int chosen = 3;
    // camera glide
    public Cam camNow = null, camFrom = null, camTo = null;
    long camT0;
    double camSeconds;
    /** set when a glide ends (ewh then sends the game's "camera arrived" UI update) */
    public boolean camArrived = false;

    public DfCharCreate() {
        for (int i = 0; i < DEF.length; i++) this.p.setProperty(DEF[i][0], DEF[i][1]);
        File f = new File(FILE);
        if (f.isFile()) {
            try {
                FileInputStream in = new FileInputStream(f);
                try {
                    this.p.load(in);
                } finally {
                    in.close();
                }
            } catch (Exception e) {
                // keep the defaults
            }
        }
        this.cx = d("center.x");
        this.cz = d("center.z");
        this.floor = d("floor");
        this.heading = Math.toRadians(d("heading"));
        this.ux = Math.sin(this.heading);
        this.uz = Math.cos(this.heading);
        this.rx = Math.cos(this.heading);
        this.rz = -Math.sin(this.heading);
        for (int r = 0; r < 7; r++) {
            this.head[r][1] = 1.75;
            this.head[r][2] = 1.65;
        }
    }

    double d(String key) {
        try {
            return Double.parseDouble(this.p.getProperty(key).trim());
        } catch (Exception e) {
            for (int i = 0; i < DEF.length; i++) if (DEF[i][0].equals(key)) return Double.parseDouble(DEF[i][1]);
            return 0.0;
        }
    }

    /** index of a race id in ORDER, -1 = unknown */
    public static int index(int race) {
        for (int i = 0; i < ORDER.length; i++) if (ORDER[i] == race) return i;
        return -1;
    }

    SFVector3 pos(double a, double b, double h) {
        return new SFVector3(this.cx + this.rx * a - this.ux * b, this.floor + h, this.cz + this.rz * a - this.uz * b);
    }

    /** model yaw facing the cameras */
    public double faceYaw() {
        return this.heading;
    }

    double lineA(int race) {
        return (index(race) - 2.5) * d("spacing");
    }

    /** the gender row stays within gender.range of the centre: the outer races walk in towards the middle of the dais (clear
     *  of the braziers at the sides) */
    double rowA(int gender) {
        double r = d("gender.range"), gap = d("gender.gap");
        double a = Math.max(-r, Math.min(r - gap, lineA(this.chosen)));
        return a + (gender == 2 ? gap : 0.0);
    }

    public SFVector3 line(int race) {
        return pos(lineA(race), 0, 0);
    }

    public SFVector3 hidden(int race, int gender) {
        SFVector3 v = pos(lineA(race) + (gender == 2 ? 0.4 : 0.0), 0, 0);
        return new SFVector3(v.x, this.floor - d("hide.depth"), v.z);
    }

    /** the gender row of the chosen race: the male straight in front of his line spot, the female to his right */
    public SFVector3 genderSpot(int gender) {
        return pos(rowA(gender), d("gender.forward"), 0);
    }

    /** where the female walks in from (further to the right, out of the gender shot) */
    public SFVector3 femaleEntry() {
        return pos(rowA(2) + d("gender.enter"), d("gender.forward"), 0);
    }

    public SFVector3 appearanceSpot(int gender) {
        return pos(rowA(gender), d("gender.forward") + d("appearance.forward"), 0);
    }

    // ---------------------------------------------------------------- cameras

    public Cam overview() {
        return look(pos(0, d("overview.distance"), d("overview.height")), pos(0, 0, d("overview.aim")));
    }

    public Cam focus(int race) {
        double a = lineA(race) * d("focus.lean");
        return look(pos(a, d("focus.distance"), d("focus.height")), pos(a * 0.8, 0, d("focus.aim")));
    }

    /** gender camera; lean -1 = towards the male, 0 = centre, +1 = towards the female */
    public Cam gender(int lean) {
        double a = rowA(1) + d("gender.gap") * 0.5 + lean * d("gender.gap") * d("gender.lean");
        double b = d("gender.forward");
        return look(pos(a, b + d("gender.cam.distance"), d("gender.cam.height")), pos(a, b, d("gender.cam.aim")));
    }

    public Cam body(int gender) {
        double a = rowA(gender) + d("body.side");
        double b = d("gender.forward") + d("appearance.forward");
        double k = this.head[this.chosen][gender] - 1.75;   // taller races: the camera a little higher
        return look(pos(a, b + d("body.distance"), d("body.height") + k * 0.4), pos(a, b, d("body.aim") + k * 0.45));
    }

    /** the name step: the whole character centred, aimed low so it stands above the name panel at the bottom */
    public Cam nameCam(int gender) {
        double a = rowA(gender);
        double b = d("gender.forward") + d("appearance.forward");
        double k = this.head[this.chosen][gender] - 1.75;
        return look(pos(a, b + d("name.distance"), d("name.height") + k * 0.4), pos(a, b, d("name.aim") + k * 0.4));
    }

    public Cam face(int gender) {
        double a = rowA(gender);
        double b = d("gender.forward") + d("appearance.forward");
        double h = this.head[this.chosen][gender];
        return look(pos(a + d("face.side"), b + d("face.distance"), h - 0.10), pos(a + d("face.side") * 0.4, b, h - 0.16));
    }

    /** a camera at eye looking at target; the rotation as the native camera expects it (D3DX yaw then pitch, +Z forward) */
    static Cam look(SFVector3 eye, SFVector3 target) {
        double dx = target.x - eye.x, dy = target.y - eye.y, dz = target.z - eye.z;
        double len = Math.sqrt(dx * dx + dy * dy + dz * dz);
        double yaw = Math.atan2(dx, dz), pitch = len > 1e-6 ? -Math.asin(Math.max(-1, Math.min(1, dy / len))) : 0;
        double cy = Math.cos(yaw * 0.5), sy = Math.sin(yaw * 0.5), cp = Math.cos(pitch * 0.5), sp = Math.sin(pitch * 0.5);
        Cam c = new Cam();
        c.pos = eye;
        c.q = new double[]{cy * sp, sy * cp, -sy * sp, cy * cp};
        c.yaw = yaw;
        c.pitch = pitch;
        return c;
    }

    /** starts a glide from wherever the camera is now (a snap when it has no position yet) */
    public void glide(Cam to) {
        if (to == null) return;
        this.camT0 = System.nanoTime();
        this.camTo = to;
        if (this.camNow == null) {
            this.camFrom = to;
            this.camSeconds = 0;
            return;
        }
        this.camFrom = this.camNow;
        double dx = to.pos.x - this.camNow.pos.x, dy = to.pos.y - this.camNow.pos.y, dz = to.pos.z - this.camNow.pos.z;
        double dist = Math.sqrt(dx * dx + dy * dy + dz * dz);
        double ang = Math.abs(to.yaw - this.camNow.yaw) + Math.abs(to.pitch - this.camNow.pitch);
        this.camSeconds = Math.max(d("glide.min"), Math.min(d("glide.max"), Math.max(dist / d("glide.speed"), ang * 1.5)));
    }

    /** advances the glide; the pose to send this tick, null when the camera is not moving */
    public Cam camTick() {
        if (this.camFrom == null || this.camTo == null) return null;
        double t = this.camSeconds <= 0 ? 1.0 : Math.min(1.0, (System.nanoTime() - this.camT0) / 1e9 / this.camSeconds);
        double s = t * t * t * (t * (t * 6 - 15) + 10);   // smootherstep: gentle start and landing
        Cam c = new Cam();
        SFVector3 a = this.camFrom.pos, b = this.camTo.pos;
        c.pos = new SFVector3(a.x + (b.x - a.x) * s, a.y + (b.y - a.y) * s, a.z + (b.z - a.z) * s);
        c.q = slerp(this.camFrom.q, this.camTo.q, s);
        c.yaw = this.camFrom.yaw + (this.camTo.yaw - this.camFrom.yaw) * s;
        c.pitch = this.camFrom.pitch + (this.camTo.pitch - this.camFrom.pitch) * s;
        this.camNow = c;
        if (t >= 1.0) {
            this.camFrom = null;
            this.camArrived = true;
        }
        return c;
    }

    static double[] slerp(double[] a, double[] b, double t) {
        double dot = a[0] * b[0] + a[1] * b[1] + a[2] * b[2] + a[3] * b[3];
        double[] bb = b.clone();
        if (dot < 0) {
            dot = -dot;
            for (int i = 0; i < 4; i++) bb[i] = -bb[i];
        }
        double[] r = new double[4];
        if (dot > 0.9995) {
            for (int i = 0; i < 4; i++) r[i] = a[i] + (bb[i] - a[i]) * t;
        } else {
            double th = Math.acos(dot), st = Math.sin(th);
            double wa = Math.sin((1 - t) * th) / st, wb = Math.sin(t * th) / st;
            for (int i = 0; i < 4; i++) r[i] = a[i] * wa + bb[i] * wb;
        }
        double n = Math.sqrt(r[0] * r[0] + r[1] * r[1] + r[2] * r[2] + r[3] * r[3]);
        for (int i = 0; i < 4; i++) r[i] /= n;
        return r;
    }

    /** screen position (pixels) of a world point seen from a camera pose, null = behind it */
    public int[] project(Cam c, SFVector3 w, int scrW, int scrH) {
        if (c == null) return null;
        double dx = w.x - c.pos.x, dy = w.y - c.pos.y, dz = w.z - c.pos.z;
        double cyw = Math.cos(c.yaw), syw = Math.sin(c.yaw), cp = Math.cos(c.pitch), sp = Math.sin(c.pitch);
        double fx = syw * cp, fy = -sp, fz = cyw * cp;          // forward (pitch > 0 looks down)
        double rxx = cyw, rzz = -syw;                           // right (no roll)
        double upx = syw * sp, upy = cp, upz = cyw * sp;        // up
        double depth = dx * fx + dy * fy + dz * fz;
        if (depth < 0.05) return null;
        double sx = dx * rxx + dz * rzz, sy = dx * upx + dy * upy + dz * upz;
        double tv = Math.tan(d("fov.vertical") / 2), th = tv * scrW / (double) Math.max(1, scrH);
        int px = (int) Math.round(scrW / 2.0 + sx / depth / th * scrW / 2.0);
        int py = (int) Math.round(scrH / 2.0 - sy / depth / tv * scrH / 2.0);
        return new int[]{px, py};
    }

    /** a little above the head of the chosen race's model of this gender on its gender spot (Male / Female buttons) */
    public SFVector3 genderHead(int gender) {
        SFVector3 s = genderSpot(gender);
        return new SFVector3(s.x, s.y + this.head[this.chosen][gender] + 0.30, s.z);
    }

    /** rewrites the loaded race configs (dqn -> gcz per race) so the models are created in the line-up; false = original ring */
    public boolean apply(Map races) {
        try {
            gcz[] g = new gcz[7];
            for (int r = 1; r <= 6; r++) {
                g[r] = (gcz) races.get(igs.Cq(r));
                if (g[r] == null) return false;
                if (g[r].bbA() == null || g[r].bbC() == null || g[r].bbq() == null || g[r].bbs() == null) return false;
            }
            SFVector3 face = new SFVector3(0.0, faceYaw(), 0.0);
            for (int r = 1; r <= 6; r++) {
                gcz c = g[r];
                // head height = the original face camera's height over its model (+ a little: that camera sat at the eyes)
                this.head[r][1] = clampHead(c.bbs().y - c.bbC().y + 0.10);
                this.head[r][2] = clampHead(c.bbq().y - c.bbA().y + 0.10);
                c.bH(line(r));
                c.bG(new SFVector3(face));
                c.bF(hidden(r, 2));
                c.bI(new SFVector3(face));
            }
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    static double clampHead(double h) {
        return Math.max(1.3, Math.min(2.4, h));
    }

    // ---------------------------------------------------------------- appearance step: mouse spin and wheel zoom

    /** the appearance step is showing (the drag pad and the wheel act on the model / camera) */
    public volatile boolean appearance = false;
    /** the model's spin (radians, drag) and the shown spin (eased towards it every tick) */
    public volatile double spin = 0.0;
    public double spinShown = 0.0;
    /** zoom 0 = the body shot .. 1 = the face close-up (wheel) */
    public double zoom = 0.0;
    /** the gender of the model in the appearance step */
    public int gender = 1;

    /** drag: dx pixels turn the model (a full turn for about 900 px) */
    public void spinBy(int dx) {
        if (!this.appearance) return;
        this.spin += dx * (2 * Math.PI / 900.0);
    }

    /** wheel: notches > 0 zoom in towards the face, < 0 out to the body; clamped to the two framings */
    public void zoomBy(int notches) {
        if (!this.appearance || notches == 0) return;
        double z = Math.max(0.0, Math.min(1.0, this.zoom + notches * d("zoom.step")));
        if (z == this.zoom) return;
        this.zoom = z;
        glideFast(zoomCam());
    }

    /** the camera between the body shot and the face close-up */
    public Cam zoomCam() {
        Cam a = body(this.gender), b = face(this.gender);
        double s = this.zoom;
        Cam c = new Cam();
        c.pos = new SFVector3(a.pos.x + (b.pos.x - a.pos.x) * s, a.pos.y + (b.pos.y - a.pos.y) * s, a.pos.z + (b.pos.z - a.pos.z) * s);
        c.q = slerp(a.q, b.q, s);
        c.yaw = a.yaw + (b.yaw - a.yaw) * s;
        c.pitch = a.pitch + (b.pitch - a.pitch) * s;
        return c;
    }

    /** sets the zoom (Body = 0, Face = 1, a feature edit = 1) and glides there */
    public void zoomTo(double z) {
        this.zoom = Math.max(0.0, Math.min(1.0, z));
        glide(zoomCam());
    }

    /** a short glide (wheel zoom) */
    public void glideFast(Cam to) {
        if (this.camNow == null) {
            glide(to);
            return;
        }
        this.camT0 = System.nanoTime();
        this.camFrom = this.camNow;
        this.camTo = to;
        this.camSeconds = d("zoom.seconds");
    }

    /** leaving / entering the appearance step: the model turns back to face the camera, the zoom is the body shot again */
    public void resetView() {
        this.spin = 0.0;
        this.zoom = 0.0;
    }

    // ---------------------------------------------------------------- walks

    /** walk (with the walk animation) from -> to, straight, facing the camera, after delay seconds */
    public void walk(int race, int gender, SFVector3 from, SFVector3 to, double delay) {
        this.moves.add(new Move(this, race, gender, from, to, delay, true));
    }

    /** walk out of the shot, then vanish (under the floor) */
    public void walkOut(int race, int gender, SFVector3 from, SFVector3 to, double delay) {
        Move m = new Move(this, race, gender, from, to, delay, true);
        m.hideAtEnd = hidden(race, gender);
        this.moves.add(m);
    }

    /** put a model somewhere at once (no animation) after delay seconds */
    public void place(int race, int gender, SFVector3 at, double delay) {
        this.moves.add(new Move(this, race, gender, at, at, delay, false));
    }

    public void after(int screen) {
        this.next = screen;
    }

    public boolean busy() {
        return !this.moves.isEmpty() || this.next != 0;
    }

    public static final class Cam {
        public SFVector3 pos;
        public double[] q;
        public double yaw, pitch;
    }

    public static final class Move {
        public final int race, gender;
        final SFVector3 from, to;
        final long t0;
        final double delay, seconds;
        public final boolean walk;
        /** animation state name while walking */
        public final String anim;
        public boolean started = false, idleSent = false;
        /** where to put the model when the walk ends (null = stays) */
        public SFVector3 hideAtEnd = null;
        /** facing: the camera, and (for a walk that is not straight to / from the camera) the way it walks */
        final double faceYaw, walkYaw, turnIn, turnOut;

        Move(DfCharCreate cc, int race, int gender, SFVector3 from, SFVector3 to, double delay, boolean walk) {
            this.race = race;
            this.gender = gender;
            this.from = new SFVector3(from);
            this.to = new SFVector3(to);
            this.delay = delay;
            this.t0 = System.nanoTime();
            this.faceYaw = cc.faceYaw();
            double dx = to.x - from.x, dz = to.z - from.z;
            double dist = Math.sqrt(dx * dx + dz * dz);
            this.walk = walk && dist > 0.05;
            this.seconds = this.walk ? Math.max(0.5, dist / cc.d("walk.speed")) : 0.0;
            // in the model's own frame: it faces -u (the camera); its own right is -r (screen left)
            double towardCam = -(dx * cc.ux + dz * cc.uz), side = dx * cc.rx + dz * cc.rz;
            if (!this.walk || Math.abs(towardCam) >= 2.5 * Math.abs(side)) {
                // straight to / from the camera: walk forwards or backwards, always facing the camera
                this.anim = towardCam >= 0 ? "normal_walk_forward" : "normal_walk_backward";
                this.walkYaw = this.faceYaw;
                this.turnIn = 0;
                this.turnOut = 0;
            } else {
                // any other way: turn towards it, walk, turn back to the camera (as a person would)
                this.anim = "normal_walk_forward";
                this.walkYaw = Math.atan2(-dx, -dz);   // a model with yaw t faces -(sin t, cos t)
                double turn = Math.abs(wrap(this.walkYaw - this.faceYaw));
                this.turnIn = 0.12 + 0.18 * turn / Math.PI;
                this.turnOut = 0.18 + 0.22 * turn / Math.PI;
            }
        }

        static double wrap(double a) {
            while (a > Math.PI) a -= 2 * Math.PI;
            while (a < -Math.PI) a += 2 * Math.PI;
            return a;
        }

        double elapsed() {
            return (System.nanoTime() - this.t0) / 1e9 - this.delay;
        }

        /** -1 = not started yet, else 0..1 over the whole move (turns included) */
        public double progress() {
            double e = elapsed();
            if (e < 0) return -1;
            double total = this.turnIn + this.seconds + this.turnOut;
            return total <= 0 ? 1.0 : Math.min(1.0, e / total);
        }

        /** the walk itself runs (between the turns): the walk animation plays */
        public boolean walking() {
            double e = elapsed();
            return this.walk && e >= this.turnIn && e < this.turnIn + this.seconds;
        }

        /** the walk is over (the turn back may still run): idle */
        public boolean walked() {
            return this.walk && elapsed() >= this.turnIn + this.seconds;
        }

        public SFVector3 pos() {
            double t = this.seconds <= 0 ? 1.0 : Math.max(0.0, Math.min(1.0, (elapsed() - this.turnIn) / this.seconds));
            double e = 0.12, s;   // an even pace with a short ease at both ends (the walk animation runs at a steady speed)
            if (t < e) s = t * t / (2 * e * (1 - e));
            else if (t > 1 - e) s = 1 - (1 - t) * (1 - t) / (2 * e * (1 - e));
            else s = (t - e / 2) / (1 - e);
            return new SFVector3(from.x + (to.x - from.x) * s, from.y + (to.y - from.y) * s, from.z + (to.z - from.z) * s);
        }

        public double yaw() {
            double e = elapsed();
            if (this.turnIn <= 0 && this.turnOut <= 0) return this.faceYaw;
            if (e < this.turnIn) return this.faceYaw + wrap(this.walkYaw - this.faceYaw) * ease(e / this.turnIn);
            if (e < this.turnIn + this.seconds) return this.walkYaw;
            double k = this.turnOut <= 0 ? 1.0 : Math.min(1.0, (e - this.turnIn - this.seconds) / this.turnOut);
            return this.walkYaw + wrap(this.faceYaw - this.walkYaw) * ease(k);
        }

        static double ease(double t) {
            t = Math.max(0, Math.min(1, t));
            return t * t * (3 - 2 * t);
        }
    }
}
