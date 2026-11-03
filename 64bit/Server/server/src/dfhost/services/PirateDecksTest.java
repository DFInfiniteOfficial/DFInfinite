package dfhost.services;

/**
 * [pirate ships 2026-10-28] Decision tests of the AI-side deck logic (PirateDecks) and the GameLogic aim math (DfPirateShips, reflection):
 *   java -Ddfhost.dataRoot=<dfdata> -cp classes;test1048.jar dfhost.services.PirateDecksTest
 */
public final class PirateDecksTest {
    static int ok, bad;

    static void check(String what, boolean c) {
        if (c) ok++; else { bad++; System.out.println("FAIL " + what); }
    }

    static boolean near(float a, float b, float e) { return Math.abs(a - b) <= e; }

    public static void main(String[] a) throws Exception {
        // 1. hull frame: toWorld / toLocal are inverse; bow (+z local) points along the yaw
        for (float yaw = -3f; yaw <= 3f; yaw += 0.7f) {
            float[] w = PirateDecks.toWorld(100f, -50f, yaw, 3f, 20f);
            float[] l = PirateDecks.toLocal(100f, -50f, yaw, w[0], w[1]);
            check("inverse yaw " + yaw, near(l[0], 3f, 1e-3f) && near(l[1], 20f, 1e-3f));
            float[] bow = PirateDecks.toWorld(0f, 0f, yaw, 0f, 10f);
            check("bow along yaw " + yaw, near(bow[0], 10f * (float) Math.sin(yaw), 1e-3f) && near(bow[1], 10f * (float) Math.cos(yaw), 1e-3f));
        }
        // 2. deck models from the real collision: every warship has a deck above the water and inside the footprint
        String[] ships = {"r_Warship_01", "r_Warship_02", "r_Warship_03", "r_Warship_04"};
        for (String s : ships) {
            PirateDecks.Model m = PirateDecks.modelOf(s);
            int n = 0; for (float v : m.h) if (!Float.isNaN(v)) n++;
            check(s + " deck cells > 60%", n > m.h.length * 0.6);
            check(s + " main deck 3..16 m above water", m.mainDeck > 3f && m.mainDeck < 16f);
            check(s + " no deck outside the footprint", Float.isNaN(m.hAt(m.x1 + 2f, 0f)) && Float.isNaN(m.hAt(0f, m.z1 + 2f)));
        }
        // 3. frames: encode -> onFrame -> deck registered with that pose; spot / centre on the deck
        byte[] fr = PirateDecks.encode(77, PirateDecks.SAILING, 0, 12345, 1000f, 214.84f, 2000f, 0.5f, 0f, 0f, 0f, 0f, 9f, -30f);
        PirateDecks.onFrame(fr);
        PirateDecks.Deck d = PirateDecks.deck(77);
        check("frame registered", d != null && d.state == PirateDecks.SAILING && near(d.x, 1000f, 1e-3f) && d.captainType == 12345);
        d.resName = "r_Warship_04"; d.model = null;
        float[] c = PirateDecks.centre(77);
        check("centre near the hull", c != null && Math.hypot(c[0] - 1000f, c[2] - 2000f) < 10f);
        for (int slot = 0; slot < 6; slot++) {
            float[] sp = PirateDecks.spot(77, slot);
            float[] l = new float[3];
            check("spot " + slot + " on the deck", sp != null && PirateDecks.deckAt(sp[0], sp[1], sp[2], l) == d);
            float[] again = PirateDecks.spot(77, slot);
            check("spot " + slot + " stable", again[0] == sp[0] && again[2] == sp[2]);
        }
        // multi-deck crew: the Man-o-War spreads 25 crew over more than one deck level
        PirateDecks.Model mw = PirateDecks.modelOf("r_Warship_04");
        System.out.println(mw);
        check("Man-o-War has 2+ deck levels", mw.levels.length >= 2);
        int[] per = PirateDecks.perLevel(77, 25);
        int used = 0; for (int v : per) if (v > 0) used++;
        System.out.println("25 crew spots per deck level: " + java.util.Arrays.toString(per));
        check("25 crew spread over 2+ deck levels", used >= 2);
        float[] helm = PirateDecks.spot(77, -1);
        check("helm spot on deck", PirateDecks.deckAt(helm[0], helm[1], helm[2], null) == d);
        // 4. walking: a step on the deck stays on the deck surface; a step over the rail is refused; the captain is held while SAILING
        float[] s0 = PirateDecks.spot(77, 0);
        float[] st = PirateDecks.step(999, s0[0], s0[1], s0[2], s0[0] + 0.3f, s0[2]);
        check("deck step", st != null && st.length == 3 && Math.abs(st[1] - s0[1]) < 1.5f);
        float[] railOut = PirateDecks.toWorld(1000f, 2000f, 0.5f, 30f, 0f);   // 30 m to starboard: over the side
        float[] sOut = PirateDecks.step(999, s0[0], s0[1], s0[2], railOut[0], railOut[1]);
        check("step off the deck refused", sOut == PirateDecks.REFUSE);
        check("captain held at the helm", PirateDecks.step(12345, helm[0], helm[1], helm[2], helm[0] + 0.3f, helm[2]) == PirateDecks.REFUSE);
        check("off-deck walker untouched", PirateDecks.step(999, 1500f, 214f, 2500f, 1500.3f, 2500f) == null);
        // 5. FIGHT: the captain walks again
        PirateDecks.onFrame(PirateDecks.encode(77, PirateDecks.FIGHT, 0, 12345, 1000f, 214.84f, 2000f, 0.5f, 0f, 0f, 0f, 0f, 9f, -30f));
        float[] cs = PirateDecks.step(12345, helm[0], helm[1], helm[2], helm[0] + 0.3f, helm[2]);
        check("captain released in FIGHT", cs != null && cs.length == 3);
        // 6. carry plan: the moving hull (SAILING, 4 m/s north-east) gives an old -> new pose
        PirateDecks.onFrame(PirateDecks.encode(77, PirateDecks.SAILING, 0, 12345, 1000f, 214.84f, 2000f, 0.5f, 2f, 3f, 0.05f, 0f, 9f, -30f));
        PirateDecks.carryPlan();
        Thread.sleep(200);
        java.util.List<float[]> plan = PirateDecks.carryPlan();
        float[] p = plan.isEmpty() ? null : plan.get(0);
        check("carry plan moves with the velocity", p != null && p[5] > p[1] && p[7] > p[3] && p[8] > p[4] && p[14] == 1f);
        // 7. deck navmesh at the pose
        NavMesh nm = PirateDecks.mesh("pirate_deck_77");
        check("deck navmesh built", nm != null && nm.triCount > 100);
        check("deck navmesh locates the spot", nm != null && nm.locate(s0[0], s0[1], s0[2], 3) != null);
        // 7b. [on-ship mobs 2026-11-01] every warship: one navmesh over all decks (paths between levels by the stairs), exact deck
        //     contact, walls, line of sight through the decks, keep-out boxes of the parts, the helm spot outside the wheel
        int sid = 90;
        for (String s : ships) {
            sid++;
            PirateDecks.onFrame(PirateDecks.encode(sid, PirateDecks.FIGHT, 0, 12345, 3000f + 300f * sid, 214.84f, 2000f, 0.9f, 0f, 0f, 0f, 0f, 9f, -20f, 0L, 0, new float[0][]));
            PirateDecks.Deck dk = PirateDecks.deck(sid);
            dk.resName = s; dk.model = null;
            PirateDecks.Model m = PirateDecks.model(dk);
            float px = dk.x, pz = dk.z, yaw = dk.yaw;
            NavMesh mm = PirateDecks.mesh("pirate_deck_" + sid);
            check(s + " one-mesh navmesh built", mm != null && mm.triCount > 200);
            // lowest and highest deck level: a path between a spawn candidate of each
            float[] lo = null, hi = null;
            for (float[] cnd : m.cand) { if (cnd[3] == 0 && lo == null) lo = cnd; if (cnd[3] == m.levels.length - 1) hi = cnd; }
            int reached = 0, tried = 0;
            java.util.Random rnd = new java.util.Random(5);
            for (int k = 0; k < 40 && mm != null; k++) {
                float[] A = m.cand.get(rnd.nextInt(m.cand.size())), B = m.cand.get(rnd.nextInt(m.cand.size()));
                if (A[3] == B[3]) continue;
                float[] wa = PirateDecks.toWorld(px, pz, yaw, A[0], A[2]), wb = PirateDecks.toWorld(px, pz, yaw, B[0], B[2]);
                NavMesh.PathResult pr = mm.path(new float[] {wa[0], 214.84f + A[1], wa[1]}, new float[] {wb[0], 214.84f + B[1], wb[1]}, false, rnd);
                tried++;
                if (pr.points() > 0) reached++;
            }
            System.out.println(s + ": paths between two different deck levels " + reached + "/" + tried);
            check(s + " paths between deck levels (stairs) >= 60%", tried > 0 && reached >= tried * 0.6);
            // exact contact: a walker standing on a candidate gets the triangle height (not a cell centre) within 2 cm of the surface
            float[] c0 = m.cand.get(m.cand.size() / 2);
            float g = m.exactGround(c0[0] + 0.13f, c0[2] - 0.11f, c0[1], 0.65f, 0.75f);
            check(s + " exact ground near the candidate", !Float.isNaN(g) && Math.abs(g - c0[1]) < 0.35f);
            // line of sight: straight down through the deck between two levels is blocked; along an open deck it is clear
            int blockedV = 0, testedV = 0, clearH = 0, testedH = 0;
            for (float[] cnd : m.cand) {
                if (cnd[3] != m.levels.length - 1) continue;
                float below = m.exactGround(cnd[0], cnd[2], cnd[1] - 2.5f, 1.0f, 4f);
                if (Float.isNaN(below) || below > cnd[1] - 1.8f) continue;
                float[] w = PirateDecks.toWorld(px, pz, yaw, cnd[0], cnd[2]);
                testedV++;
                if (!Float.isNaN(PirateDecks.hullHit(w[0], 214.84f + cnd[1] + 1.2f, w[1], w[0] + 0.5f, 214.84f + below + 1.2f, w[1], 0.3f))) blockedV++;
                if (testedV >= 30) break;
            }
            for (int k = 0; k < 400 && testedH < 30; k++) {
                float[] A = m.cand.get(rnd.nextInt(m.cand.size()));
                float bx = A[0] + 2f, bz = A[2];
                float gb = m.exactGround(bx, bz, A[1], 0.05f, 0.05f);
                if (Float.isNaN(gb) || PirateDecks.wallBetween(m, A[0], A[1], A[2], bx, gb, bz, 0f)) continue;
                boolean open = true;   // nothing above either end within 3 m (open deck)
                for (float f = 0f; f <= 1f && open; f += 0.25f) open = Float.isNaN(m.exactGround(A[0] + 2f * f, A[2], A[1] + 2.2f, 1.0f, 0.0f));
                if (!open) continue;
                float[] wa = PirateDecks.toWorld(px, pz, yaw, A[0], A[2]), wb = PirateDecks.toWorld(px, pz, yaw, bx, bz);
                testedH++;
                if (!PirateDecks.bodiesBlocked(wa[0], 214.84f + A[1], wa[1], wb[0], 214.84f + gb, wb[1])) clearH++;
            }
            System.out.println(s + ": line of sight through the deck above blocked " + blockedV + "/" + testedV + ", open deck 2 m apart clear " + clearH + "/" + testedH);
            check(s + " LOS blocked through the deck", testedV > 0 && blockedV == testedV);
            check(s + " LOS clear on the open deck", testedH > 0 && clearH >= testedH * 0.9);
            // walls: from a candidate straight over the side (40 m to port) is refused
            float[] w0 = PirateDecks.toWorld(px, pz, yaw, c0[0], c0[2]);
            float[] out = PirateDecks.toWorld(px, pz, yaw, m.x0 - 1f, c0[2]);
            float[] st0 = PirateDecks.step(999, w0[0], 214.84f + c0[1], w0[1], out[0], out[1]);
            check(s + " step over the side refused", st0 == PirateDecks.REFUSE);
            // keep-out: a 1.2 m box 1 m ahead of the candidate: the step into it is refused, a walker inside it may step out
            float[][] keep = {{c0[0] - 0.6f, c0[0] + 0.6f, c0[2] + 0.4f, c0[2] + 1.6f, c0[1] - 0.2f, c0[1] + 2.5f}};
            PirateDecks.onFrame(PirateDecks.encode(sid, PirateDecks.FIGHT, 0, 12345, px, 214.84f, pz, yaw, 0f, 0f, 0f, c0[0], c0[1], c0[2] + 1f, 0L, 0, keep));
            check(s + " keep-out received", dk.keep.length == 1);
            float[] into = PirateDecks.toWorld(px, pz, yaw, c0[0], c0[2] + 0.3f);
            float g1 = m.exactGround(c0[0], c0[2] + 0.3f, c0[1], 0.65f, 0.75f);
            if (!Float.isNaN(g1) && Math.abs(g1 - c0[1]) < 0.3f) check(s + " step into a part refused", PirateDecks.step(999, w0[0], 214.84f + c0[1], w0[1], into[0], into[1]) == PirateDecks.REFUSE);
            float[] inside = PirateDecks.toWorld(px, pz, yaw, c0[0], c0[2] + 1f), outw = PirateDecks.toWorld(px, pz, yaw, c0[0], c0[2] + 0.8f);
            float[] stOut = PirateDecks.step(999, inside[0], 214.84f + c0[1], inside[1], outw[0], outw[1]);
            check(s + " walker inside a part steps out", stOut != null && stOut.length == 3 || stOut == PirateDecks.REFUSE && PirateDecks.refusedWall > 0);
            PirateDecks.pin(dk, m);
            check(s + " helm spot moved out of the wheel's box", PirateDecks.keepDepth(dk, dk.pinX, dk.pinY, dk.pinZ, PirateDecks.BODY_R) == 0f);
            NavMesh mk = PirateDecks.mesh("pirate_deck_" + sid);
            check(s + " navmesh rebuilt for the keep-out", mk != null && mk != mm);
            System.out.println(s + ": " + PirateDecks.report());
        }
        // 8. GONE
        PirateDecks.onFrame(PirateDecks.encode(77, PirateDecks.GONE, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0));
        check("gone", PirateDecks.state(77) == PirateDecks.GONE && PirateDecks.deckAt(s0[0], s0[1], s0[2], null) == null);
        // 9. GameLogic cannon aim (DfPirateShips.aim / rot): the aimed quaternion turns +z into (sin yaw cos p, sin p, cos yaw cos p)
        try {
            Class<?> ps = Class.forName("DfPirateShips");
            java.lang.reflect.Method aim = ps.getDeclaredMethod("aim", float.class, float.class), rot = ps.getDeclaredMethod("rot", Class.forName("jei"), float.class, float.class, float.class);
            aim.setAccessible(true); rot.setAccessible(true);
            for (float yaw = -2.5f; yaw < 3f; yaw += 0.9f) for (float pitch = -0.2f; pitch < 0.4f; pitch += 0.15f) {
                Object q = aim.invoke(null, yaw, pitch);
                float[] f = (float[]) rot.invoke(null, q, 0f, 0f, 1f);
                check("aim yaw " + yaw + " pitch " + pitch, near(f[0], (float) (Math.sin(yaw) * Math.cos(pitch)), 1e-3f) && near(f[1], (float) Math.sin(pitch), 1e-3f)
                        && near(f[2], (float) (Math.cos(yaw) * Math.cos(pitch)), 1e-3f));
            }
            java.lang.reflect.Method wrap = ps.getDeclaredMethod("wrap", float.class);
            wrap.setAccessible(true);
            check("wrap", near((Float) wrap.invoke(null, 7f), 7f - (float) (2 * Math.PI), 1e-4f) && near((Float) wrap.invoke(null, -4f), -4f + (float) (2 * Math.PI), 1e-4f));
            // 10. [smooth hull 2026-10-29] the hull pose advances in equal physics steps (0.04 s): 4 m/s = 0.16 m per stream sample,
            //     whatever the GameLogic tick timing (the live stream had 0.09 / 0.18 m alternating = the ship skipping under the riders)
            Class<?> pc = Class.forName("DfPirateShips$Pirate");
            java.lang.reflect.Constructor<?> ctor = pc.getDeclaredConstructor(int.class); ctor.setAccessible(true);
            Object pir = ctor.newInstance(1);
            java.lang.reflect.Field fs = pc.getDeclaredField("speed"), fx = pc.getDeclaredField("x"), fz = pc.getDeclaredField("z"), fy = pc.getDeclaredField("yaw");
            fs.setAccessible(true); fx.setAccessible(true); fz.setAccessible(true); fy.setAccessible(true);
            fs.setFloat(pir, 4f); fy.setFloat(pir, 0.7f);
            java.lang.reflect.Method integ = ps.getDeclaredMethod("integrate", pc, float.class, float.class, float.class);
            integ.setAccessible(true);
            float lx = 0, lz = 0, worst = 0;
            for (int i = 0; i < 250; i++) {
                integ.invoke(null, pir, 0.04f, 4f, 0.7f);
                float x = fx.getFloat(pir), z = fz.getFloat(pir);
                if (i > 0) worst = Math.max(worst, Math.abs((float) Math.hypot(x - lx, z - lz) - 0.16f));
                lx = x; lz = z;
            }
            check("hull steps are equal (0.16 m per 0.04 s step at 4 m/s, worst error " + worst + ")", worst < 1e-3f);
        } catch (ClassNotFoundException e) {
            System.out.println("(DfPirateShips not on the class path: aim tests skipped)");
        }
        System.out.println("PirateDecksTest: " + ok + " passed, " + bad + " failed");
        System.exit(bad == 0 ? 0 : 1);
    }
}
