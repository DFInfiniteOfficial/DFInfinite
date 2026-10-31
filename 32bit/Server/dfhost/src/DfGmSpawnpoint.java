/*
 * [gm-spawn 2026-10-21, notes/spawning_and_gm_spawn.md] One-shot spawnpoint for a GM `/spawn_monster`, created on the
 * AI node by DfGmSpawn from the cvq the GameLogic's dcg override forwards. It is a real eal (SFAISpawnpoint), so the
 * monster it spawns is a real lzi (SFAICombatController) with the spawnpoint's target bookkeeping, sensor, navmesh
 * and loot path - exactly what a world spawnpoint produces. Differences from a template spawnpoint:
 *   - ayz() returns the GM's position (the player's position +2.5 m), not a navmesh spawn-table point;
 *   - doTick() holds hpf.iue (ENABLE_GLOBAL_SPAWNING) true until the monster exists, so the spawn does not wait for
 *     the sensor to report the player (GM semantics: spawn now);
 *   - the name contains "dungeon" (eal.fbR), which skips the time-of-day gate of eal.a(gyh) (eal.java:1500);
 *   - respawn delay is "never" (1e6 minutes) and the spawnpoint retires itself (selfDestruct + releaseGUID, the same
 *     pair eal uses) once its monster has died, or after a timeout if nothing could be spawned (cap, resources).
 * Default package on purpose: eal and its helpers (gyh, lzi) live in the unnamed package and cannot be imported from
 * a named one. Loaded through DfGmSpawn, which dfhost.GmSpawnRelay reaches by reflection.
 */
import java.util.Iterator;
import spenefett.util.SFGameTime;
import spenefett.util.SFVector3;

public class DfGmSpawnpoint
extends eal {
    private final SFVector3 at;
    private final String label;
    private boolean spawned = false;
    private boolean retired = false;
    private int ticks = 0;
    private SFGameTime lastTime;
    /** ticks to wait for the first monster before giving up (50 Hz); -Ddfhost.gmSpawnTimeoutTicks */
    private static final int TIMEOUT_TICKS = Integer.getInteger("dfhost.gmSpawnTimeoutTicks", 50 * 180).intValue();

    public DfGmSpawnpoint(SFVector3 position, String label) {
        this.at = position.createCopy();
        this.label = label;
    }

    /** The monster's spawn position: beside the GM, not a spawn-table point. */
    @Override
    public SFVector3 ayz() {
        return this.at.createCopy();
    }

    @Override
    public void doTick(SFGameTime sFGameTime) {
        this.lastTime = sFGameTime;
        if (this.retired) {
            return;
        }
        ++this.ticks;
        boolean prev = hpf.iue;
        if (!this.spawned) {
            hpf.iue = true;
        }
        try {
            super.doTick(sFGameTime);
        }
        catch (RuntimeException e) {
            // [dragons 2026-10-30] a GM monster whose AI throws on every tick turned into an error storm that stopped the whole AI
            // node (host error policy: > 20 errors/s for 10 s). Remove it and retire this one-shot spawnpoint instead.
            dkh.c(5, "DfGmSpawnpoint", "[GM-SPAWN] " + this.label + ": the monster's AI failed (" + e + "), removing it and retiring spawnpoint " + this.getGUID());
            if (this.fbN != null) {
                Iterator it = this.fbN.values().iterator();
                while (it.hasNext()) {
                    lzi m = ((gyh) it.next()).blM();
                    if (m != null && !m.isTerminated()) { try { m.selfDestruct(); } catch (RuntimeException ignored) { } }
                }
            }
            this.retire();
            return;
        }
        finally {
            hpf.iue = prev;
        }
        boolean any = false;
        boolean live = false;
        if (this.fbN != null) {
            Iterator iterator = this.fbN.values().iterator();
            while (iterator.hasNext()) {
                gyh gyh2 = (gyh)iterator.next();
                lzi lzi2 = gyh2.blM();
                if (lzi2 == null) continue;
                any = true;
                if (!lzi2.isTerminated()) {
                    live = true;
                    dfhost.CombatProbe.sample(lzi2, this.label);   // TEST ONLY, no-op unless -Ddfhost.combatProbe=true
                }
                if (!this.spawned) {
                    dkh.c(4, "DfGmSpawnpoint", "[GM-SPAWN] " + this.label + ": monster AI " + lzi2.getGUID() + " created at " + this.at + " (spawnpoint " + this.getGUID() + ", live monsters world-wide: cap " + glo.hsr + ")");
                }
            }
        }
        if (any) {
            this.spawned = true;
        }
        if (this.spawned && !any) {
            dkh.c(4, "DfGmSpawnpoint", "[GM-SPAWN] " + this.label + ": monster gone (terminated), retiring spawnpoint " + this.getGUID());
            this.retire();
            return;
        }
        if (!this.spawned && this.ticks > TIMEOUT_TICKS) {
            dkh.c(5, "DfGmSpawnpoint", "[GM-SPAWN] " + this.label + ": nothing spawned after " + this.ticks + " ticks (navmesh/cap/resource problem?), retiring spawnpoint " + this.getGUID());
            this.retire();
        }
    }

    private void retire() {
        if (this.retired) {
            return;
        }
        this.retired = true;
        this.selfDestruct();
        this.MessageDelegator.gA(this.GUID);
    }

    @Override
    public String toString() {
        return "GM spawnpoint " + this.label + " at " + this.at + " spawned=" + this.spawned + " retired=" + this.retired;
    }
}
