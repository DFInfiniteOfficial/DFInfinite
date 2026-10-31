/*
 * [figurine placement 2026-10-24, Source/notes/figurine_placement.md] Spawn point of a mount / ship from a figurine. Called by
 * the yr override (SFUseObjectFunction) right before it asks the mount manager (14593 ink) / boat manager (3073 fja) to spawn.
 * The original game passed the client's View_Data eye point straight through (the mount / ship appeared on the player);
 * dfhost.services.DeployProbe picks the aim point instead and checks ships for open water. GameLogic node only.
 */
import spenefett.gamelogic.framework.object.chat.SFChatConstants$ChatNotificationType;
import spenefett.util.SFVector3;

public final class DfFigurinePlacement {
    private DfFigurinePlacement() { }

    static final boolean ON = !"false".equalsIgnoreCase(System.getProperty("dfhost.deploy", "true"));
    static int mounts, ships, refused, kept, failed;

    /** Result: position + yaw-only rotation, or null = refused (the player was told; the figurine stays). */
    static final class Spot { SFVector3 pos; jei rot; }

    /**
     * eye / view = the request's View_Data (ghu.TargetPosition / hoC), body = the player's server position (ghu.aCl),
     * ship = boat figurine, res = the vehicle's resource type, player = the user (for the refusal text).
     */
    static Spot place(boolean ship, int res, SFVector3 eye, jei view, SFVector3 body, Object player) {
        Spot s = new Spot();
        s.pos = eye; s.rot = view;
        if (!ON || eye == null) return s;
        try {
            float qx = view == null ? 0f : view.x, qy = view == null ? 0f : view.y, qz = view == null ? 0f : view.z, qw = view == null ? 1f : view.jxk;
            float[] f = dfhost.services.DeployProbe.forward(qx, qy, qz, qw);
            float hl = (float) Math.sqrt(f[0] * f[0] + f[2] * f[2]);
            float yfx = hl > 1e-4f ? f[0] / hl : 0f, yfz = hl > 1e-4f ? f[2] / hl : 1f;
            float yaw = (float) Math.atan2(yfx, yfz);
            s.rot = new jei(0f, (float) Math.sin(yaw / 2f), 0f, (float) Math.cos(yaw / 2f));
            float ox = eye.x, oy = eye.y, oz = eye.z;
            if (body != null) {   // the eye point is the client's word: keep it near the body (2 m eye height, 4 m around)
                float dx = ox - body.x, dz = oz - body.z, dy = oy - body.y;
                if (dx * dx + dz * dz > 16f || dy < -1f || dy > 4f) { ox = body.x; oy = body.y + 1.7f; oz = body.z; }
            }
            String name = hsj.bvJ().getName(res);
            dfhost.services.DeployProbe.Result r = ship
                    ? dfhost.services.DeployProbe.ship(name, ox, oy, oz, f[0], f[1], f[2], yfx, yfz, dfhost.services.DeployProbe.SHIP_MAX)
                    : dfhost.services.DeployProbe.mount(ox, oy, oz, f[0], f[1], f[2], yfx, yfz, dfhost.services.DeployProbe.MOUNT_MAX);
            dkh.c(4, "DfFigurinePlacement", "[deploy] " + name + " eye=(" + ox + ", " + oy + ", " + oz + "): " + (r.ok ? "OK " : r.refusal != null ? "REFUSED " : "KEPT ") + r.note);
            if (r.ok) {
                s.pos = new SFVector3(r.x, r.y, r.z);
                if (ship) ships++; else mounts++;
                return s;
            }
            if (r.refusal != null) {
                refused++;
                say(player, r.refusal);
                return null;
            }
            kept++;
            return s;   // a mount with no free spot in front: the old position
        } catch (Throwable e) {
            failed++;
            dkh.c(5, "DfFigurinePlacement", "[deploy] placement failed, old position used: " + e);
            return s;
        }
    }

    private static boolean noToken;

    /** The tester token's use hook (DfTesterToken.onUse) when that class is installed (main), else the message unchanged. */
    static ayz testerToken(yr fo, int n, ayz msg) {
        if (noToken) return msg;
        try {
            return DfTesterToken.onUse(fo, n, msg);
        } catch (LinkageError e) {
            noToken = true;
            dkh.c(4, "DfFigurinePlacement", "no tester token on this server (" + e + ")");
            return msg;
        }
    }

    static void say(Object player, String text) {
        try {
            if (!(player instanceof beo)) return;
            jis pso = ((beo) player).Kw();
            if (pso != null) pso.g(SFChatConstants$ChatNotificationType.NOTIFICATION_GENERIC, new hbe[]{new lns(text)});
        } catch (Throwable e) {
            dkh.c(5, "DfFigurinePlacement", "say: " + e);
        }
    }

    public static String report() {
        return "figurine placement: mounts=" + mounts + " ships=" + ships + " refused=" + refused + " kept=" + kept + " failed=" + failed;
    }
}
