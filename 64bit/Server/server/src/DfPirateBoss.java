/*
 * [pirate boss 2026-10-31, Research\Notes\PIRATE_BOSS_ABILITIES.md] The pirate captain as a boss (GameLogic node, default package).
 * DfPirateShips owns the ship, the crew and the captain's session; this class adds the boss behaviour on top of the captain's own
 * monster AI (his template's melee and spells keep running all the time):
 *   phases     helm (crew alive, invulnerable) -> duelist (100-60 %: heavy melee, his AI is fed the top damage dealer) ->
 *              "All hands!" (<= 60 %: crew reinforcements board from the water) -> enraged (<= 30 %: harder + faster melee,
 *              Reaper's Toll opens the phase and repeats every 60-90 s, once a grog heal that damage interrupts);
 *   specials   Chains of the Deep (#13), Reaper's Toll (#14), Raise the Drowned (#15), Powder Bomb (#19): each a shout + wind-up
 *              (the telegraph), its own cooldown, one at a time, every specialGapMin..Max s;
 *   effects    damage = the player's health attribute (352) lowered directly (the game's own minimum handling knocks him down);
 *              knockback / pull = the game's own force impulse (4622 bla to the impulse service, exactly as a Begone / Seize hit);
 *   events     "[pb] ..." machine chat lines (NOTIFICATION_GENERIC) to every player near the ship: the client event contract;
 *   tether     specials only while he stands on his deck (the AI node keeps every crew walker on the deck); nobody near him for
 *              resetAfter s -> full health, phases reset;
 *   credit     jzj (the effect FO) reports every effect on the captain / from the captain (afterEffect): damage per player for the
 *              duelist target and the death announcement; the captain's melee on players gets the phase multiplier there.
 * Every number is a boss.* key of pirate_ships.properties (re-read with the rest of the file every 10 s).
 * knockback every push (reaper / bomb / drowned knockback + knock-up, chains pull) x boss.knockbackScale (default 1); the GM's
 *           live tuner !pirates boss knockback <mult> overrides it until "knockback off" or a restart (not written to the file).
 * GM: !pirates boss [status | knockback [<mult> | off] | spot <m> | cast <chains|reaper|drowned|bomb|allhands|grog> | hp <pct> | hurt <pct> | poke | healme | reset]
 */
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import spenefett.gamelogic.framework.object.chat.SFChatConstants$ChatNotificationType;
import spenefett.util.SFGUID;
import spenefett.util.SFVector3;

public final class DfPirateBoss {
    private DfPirateBoss() { }

    // ------------------------------------------------------------------ configuration (boss.* in pirate_ships.properties)

    static final class Cfg {
        boolean enabled = true;
        float eventRadius = 300f, announceRadius = 1500f, engageRadius = 45f, resetAfter = 180f, tickHz = 10f;
        float specialGapMin = 10f, specialGapMax = 16f, damageScale = 1f, knockbackScale = 1f;
        float phase2At = 0.60f, phase3At = 0.30f;
        float duelistMelee = 1.25f, enragedMelee = 1.5f, enragedMeleeSpeed = 0.3f;
        boolean focusTopDamage = true;
        // #13 Chains of the Deep
        int chainsMinPhase = 1; float chainsCooldown = 25f, chainsWindup = 1.8f, chainsMinRange = 8f, chainsMaxRange = 35f, chainsBreakRange = 45f,
                chainsDamage = 35f, chainsPullPerMetre = 1.2f, chainsPullMax = 40f, chainsPullUp = 4f;
        String chainsShout = "Chains of the deep, come here!";
        // #14 Reaper's Toll
        int reaperMinPhase = 3; float reaperWindup = 2.5f, reaperRadius = 15f, reaperHeight = 6f, reaperDamage = 110f, reaperKnockback = 24f,
                reaperKnockUp = 8f, reaperCooldownMin = 60f, reaperCooldownMax = 90f;
        String reaperShout = "The reaper takes his toll!";
        // #15 Raise the Drowned
        int drownedMinPhase = 2; float drownedCooldown = 45f, drownedWindup = 2f, drownedSpawnRadius = 5f, drownedContactRadius = 1.8f,
                drownedExplodeRadius = 4f, drownedDamage = 45f, drownedKnockback = 10f, drownedKnockUp = 4f, drownedLifetime = 30f;
        int drownedMin = 3, drownedMax = 6;
        String drowned = "r_Drowned Crewman", drownedShout = "Rise, my drowned lads!";
        // #19 Powder Bomb
        int bombMinPhase = 1; float bombCooldown = 20f, bombWindup = 1.5f, bombMinRange = 6f, bombMaxRange = 40f, bombSpeed = 18f, bombRadius = 5f,
                bombDamage = 70f, bombEdgeDamage = 0.5f, bombKnockback = 40f, bombKnockUp = 14f;
        String bombShout = "Powder keg, lads - duck!";
        // "All hands!"
        float allhandsWindup = 2.5f; int allhandsMin = 4, allhandsMax = 6; String[] allhandsCrew = null;
        String allhandsShout = "All hands! Repel the boarders!";
        // grog
        float grogAt = 0.20f, grogWindup = 3f, grogHeal = 0.10f, grogInterrupt = 0.02f;
        String grogShout = "Grog! Bring me grog!";
        // loot hook
        String[] uniqueLoot = new String[0]; float uniqueLootChance = 1f;
    }

    static Cfg cfg = new Cfg();

    static void readConfig(Properties p) {
        Cfg c = new Cfg();
        if (p != null) {
            c.enabled = DfPirateShips.bool(p, "boss.enabled", c.enabled);
            c.eventRadius = n(p, "boss.eventRadius", c.eventRadius); c.announceRadius = n(p, "boss.announceRadius", c.announceRadius);
            c.engageRadius = n(p, "boss.engageRadius", c.engageRadius); c.resetAfter = n(p, "boss.resetAfter", c.resetAfter);
            c.tickHz = Math.max(2f, n(p, "boss.tickHz", c.tickHz)); c.damageScale = Math.max(0f, n(p, "boss.damageScale", c.damageScale));
            c.knockbackScale = Math.max(0f, n(p, "boss.knockbackScale", c.knockbackScale));
            c.specialGapMin = n(p, "boss.specialGapMin", c.specialGapMin); c.specialGapMax = Math.max(c.specialGapMin, n(p, "boss.specialGapMax", c.specialGapMax));
            c.phase2At = n(p, "boss.phase2At", c.phase2At); c.phase3At = n(p, "boss.phase3At", c.phase3At);
            c.duelistMelee = n(p, "boss.duelist.meleeMultiplier", c.duelistMelee); c.focusTopDamage = DfPirateShips.bool(p, "boss.duelist.focusTopDamage", c.focusTopDamage);
            c.enragedMelee = n(p, "boss.enraged.meleeMultiplier", c.enragedMelee); c.enragedMeleeSpeed = n(p, "boss.enraged.meleeSpeedBonus", c.enragedMeleeSpeed);
            c.chainsMinPhase = (int) n(p, "boss.chains.minPhase", c.chainsMinPhase); c.chainsCooldown = n(p, "boss.chains.cooldown", c.chainsCooldown);
            c.chainsWindup = n(p, "boss.chains.windup", c.chainsWindup); c.chainsMinRange = n(p, "boss.chains.minRange", c.chainsMinRange);
            c.chainsMaxRange = n(p, "boss.chains.maxRange", c.chainsMaxRange); c.chainsBreakRange = n(p, "boss.chains.breakRange", c.chainsBreakRange);
            c.chainsDamage = n(p, "boss.chains.damage", c.chainsDamage); c.chainsPullPerMetre = n(p, "boss.chains.pullPerMetre", c.chainsPullPerMetre);
            c.chainsPullMax = n(p, "boss.chains.pullMax", c.chainsPullMax); c.chainsPullUp = n(p, "boss.chains.pullUp", c.chainsPullUp);
            c.chainsShout = s(p, "boss.chains.shout", c.chainsShout);
            c.reaperMinPhase = (int) n(p, "boss.reaper.minPhase", c.reaperMinPhase); c.reaperWindup = n(p, "boss.reaper.windup", c.reaperWindup);
            c.reaperRadius = n(p, "boss.reaper.radius", c.reaperRadius); c.reaperHeight = n(p, "boss.reaper.height", c.reaperHeight);
            c.reaperDamage = n(p, "boss.reaper.damage", c.reaperDamage); c.reaperKnockback = n(p, "boss.reaper.knockback", c.reaperKnockback);
            c.reaperKnockUp = n(p, "boss.reaper.knockUp", c.reaperKnockUp); c.reaperCooldownMin = n(p, "boss.reaper.cooldownMin", c.reaperCooldownMin);
            c.reaperCooldownMax = Math.max(c.reaperCooldownMin, n(p, "boss.reaper.cooldownMax", c.reaperCooldownMax)); c.reaperShout = s(p, "boss.reaper.shout", c.reaperShout);
            c.drownedMinPhase = (int) n(p, "boss.drowned.minPhase", c.drownedMinPhase); c.drownedCooldown = n(p, "boss.drowned.cooldown", c.drownedCooldown);
            c.drownedWindup = n(p, "boss.drowned.windup", c.drownedWindup); c.drownedSpawnRadius = n(p, "boss.drowned.spawnRadius", c.drownedSpawnRadius);
            c.drownedContactRadius = n(p, "boss.drowned.contactRadius", c.drownedContactRadius); c.drownedExplodeRadius = n(p, "boss.drowned.explodeRadius", c.drownedExplodeRadius);
            c.drownedDamage = n(p, "boss.drowned.damage", c.drownedDamage); c.drownedKnockback = n(p, "boss.drowned.knockback", c.drownedKnockback);
            c.drownedKnockUp = n(p, "boss.drowned.knockUp", c.drownedKnockUp); c.drownedLifetime = n(p, "boss.drowned.lifetime", c.drownedLifetime);
            c.drownedMin = Math.max(1, (int) n(p, "boss.drowned.countMin", c.drownedMin)); c.drownedMax = Math.min(12, Math.max(c.drownedMin, (int) n(p, "boss.drowned.countMax", c.drownedMax)));
            c.drowned = s(p, "boss.drowned", c.drowned); c.drownedShout = s(p, "boss.drowned.shout", c.drownedShout);
            c.bombMinPhase = (int) n(p, "boss.bomb.minPhase", c.bombMinPhase); c.bombCooldown = n(p, "boss.bomb.cooldown", c.bombCooldown);
            c.bombWindup = n(p, "boss.bomb.windup", c.bombWindup); c.bombMinRange = n(p, "boss.bomb.minRange", c.bombMinRange);
            c.bombMaxRange = n(p, "boss.bomb.maxRange", c.bombMaxRange); c.bombSpeed = Math.max(1f, n(p, "boss.bomb.speed", c.bombSpeed));
            c.bombRadius = n(p, "boss.bomb.radius", c.bombRadius); c.bombDamage = n(p, "boss.bomb.damage", c.bombDamage);
            c.bombEdgeDamage = n(p, "boss.bomb.edgeDamage", c.bombEdgeDamage); c.bombKnockback = n(p, "boss.bomb.knockback", c.bombKnockback);
            c.bombKnockUp = n(p, "boss.bomb.knockUp", c.bombKnockUp); c.bombShout = s(p, "boss.bomb.shout", c.bombShout);
            c.allhandsWindup = n(p, "boss.allhands.windup", c.allhandsWindup); c.allhandsMin = Math.max(0, (int) n(p, "boss.allhands.countMin", c.allhandsMin));
            c.allhandsMax = Math.min(16, Math.max(c.allhandsMin, (int) n(p, "boss.allhands.countMax", c.allhandsMax)));
            c.allhandsCrew = DfPirateShips.list(p, "boss.allhands.crew", null); c.allhandsShout = s(p, "boss.allhands.shout", c.allhandsShout);
            c.grogAt = n(p, "boss.grog.atHealth", c.grogAt); c.grogWindup = n(p, "boss.grog.windup", c.grogWindup);
            c.grogHeal = n(p, "boss.grog.heal", c.grogHeal); c.grogInterrupt = n(p, "boss.grog.interruptDamage", c.grogInterrupt);
            c.grogShout = s(p, "boss.grog.shout", c.grogShout);
            String ul = p.getProperty("boss.uniqueLoot", "").trim();
            c.uniqueLoot = ul.length() == 0 ? new String[0] : ul.split("\\s*;\\s*");
            c.uniqueLootChance = n(p, "boss.uniqueLootChance", c.uniqueLootChance);
        }
        cfg = c;
        DfPirateShips.log("boss config: enabled=" + c.enabled + " phases " + c.phase2At + "/" + c.phase3At + " drowned=" + c.drowned + " chains " + c.chainsDamage
                + " reaper " + c.reaperDamage + "@" + c.reaperRadius + "m bomb " + c.bombDamage + "@" + c.bombRadius + "m kb " + c.bombKnockback + " eventRadius " + c.eventRadius);
    }

    static float n(Properties p, String k, float d) { return DfPirateShips.num(p, k, d); }
    static String s(Properties p, String k, String d) { String v = p.getProperty(k); return v == null ? d : v.trim(); }

    // ------------------------------------------------------------------ state of one boss (one per pirate ship)

    static final int HELM = 0, DUELIST = 1, ALLHANDS = 2, ENRAGED = 3;
    static final String[] PHASE = {"helm", "duelist", "allhands", "enraged"};
    static int castSeq = 0;

    static final class Cast {
        int id; String ability; double start, impactAt; float[] at, from; float radius; beo target; long targetGuid;
        float hpAtStart; List<float[]> spots = new ArrayList<float[]>();
    }

    static final class Drowned {
        drx mo; SFGUID guid; double born; boolean done;
        String hitBy;   // a player's effect landed on him (jzj -> afterEffect): he dies without the blast
    }

    static final class Boss {
        final DfPirateShips.Pirate p;
        int phase = HELM;
        boolean appeared, allHandsDone, grogDone, speedApplied, deathSent, endSent;
        double nextTick, nextSpecial, nextChains, nextBomb, nextDrowned, nextReaper = Double.MAX_VALUE, lastEngaged = -1, raiseScanUntil, nextDuel;
        float speedAdded = 0f;
        Cast cur;
        final Map<Long, Float> dmg = new HashMap<Long, Float>();
        final Map<Long, String> names = new HashMap<Long, String>();
        final List<Drowned> drowned = new ArrayList<Drowned>();
        final Set<SFGUID> knownDrowned = new HashSet<SFGUID>();
        final Set<Long> informed = new HashSet<Long>();
        long duelGuid = 0;
        int lastRaise;
        int casts, impacts, explosions, fizzles;
        boolean offDeckLogged;
        Boss(DfPirateShips.Pirate p) { this.p = p; }
    }

    static Boss of(DfPirateShips.Pirate p) {
        if (p.boss == null) p.boss = new Boss(p);
        return p.boss;
    }

    // ------------------------------------------------------------------ hooks from DfPirateShips

    /** census found the captain at the helm */
    static void appear(DfPirateShips.Pirate p) {
        if (!cfg.enabled || p.captain == null) return;
        Boss b = of(p);
        if (b.appeared) return;
        b.appeared = true;
        float[] c = pos(p.captain);
        event(b, "appear", "name=" + enc(DfPirateShips.cfg.captainName) + " at=" + v(c));
        announce(p, cfg.announceRadius, DfPirateShips.cfg.captainName + " has taken the helm of a pirate warship near [" + (int) p.x + ", " + (int) p.z + "]!");
    }

    /** the captain died (corpse / session gone) */
    static void died(DfPirateShips.Pirate p) {
        Boss b = p.boss;
        if (b == null || b.deathSent) return;
        b.deathSent = true;
        if (b.cur != null) { event(b, "cancel", "ability=" + b.cur.ability + " id=" + b.cur.id + " reason=boss_dead"); b.cur = null; }
        for (Drowned d : b.drowned) if (!d.done) { d.done = true; kill(d.mo); event(b, "fizzle", "guid=" + g(d.guid) + " at=" + v(pos(d.mo)) + " reason=boss_dead"); }
        List<Long> order = new ArrayList<Long>(b.dmg.keySet());
        final Map<Long, Float> dm = b.dmg;
        Collections.sort(order, new Comparator<Long>() { public int compare(Long x, Long y) { return Float.compare(dm.get(y), dm.get(x)); } });
        StringBuilder k = new StringBuilder(), plain = new StringBuilder();
        for (int i = 0; i < order.size(); i++) {
            String nm = b.names.get(order.get(i));
            if (nm == null) continue;
            k.append(k.length() > 0 ? "," : "").append(enc(nm));
            if (i < 5) plain.append(plain.length() > 0 ? (i == Math.min(4, order.size() - 1) ? " and " : ", ") : "").append(nm);
        }
        String top = order.isEmpty() ? null : b.names.get(order.get(0));
        event(b, "death", "at=" + v(p.captain == null ? new float[] {p.x, DfPirateShips.SEA, p.z} : pos(p.captain)) + " killers=" + (k.length() == 0 ? "-" : k.toString()) + " top=" + (top == null ? "-" : enc(top)));
        announce(p, cfg.announceRadius, DfPirateShips.cfg.captainName + " has been slain" + (plain.length() > 0 ? " by " + plain : "") + "!");
        DfPirateShips.log("ship " + p.id + ": boss dead, damage " + describeDamage(b));
    }

    /** the ship is gone without the captain's death (sunk, removed, cleared) */
    static void end(DfPirateShips.Pirate p, String reason) {
        Boss b = p.boss;
        if (b == null || b.deathSent || b.endSent || !b.appeared) return;
        b.endSent = true;
        event(b, "end", "reason=" + reason);
    }

    /** the captain's corpse: the unique loot hook (boss.uniqueLoot, ';' separated resources, each with boss.uniqueLootChance) */
    static void loot(List items, List<String> got) {
        for (String r : cfg.uniqueLoot) if (r.length() > 0 && DfPirateShips.rnd.nextFloat() < cfg.uniqueLootChance) DfPirateShips.add(items, r, 1, got);
    }

    /** DfPirateShips.step for every ship with a crew aboard */
    static void tick(DfPirateShips.Pirate p, double t) {
        if (!cfg.enabled || p.captain == null || p.captainDead) return;
        Boss b = of(p);
        if (t < b.nextTick) return;
        b.nextTick = t + 1.0 / cfg.tickHz;
        if (!b.appeared) appear(p);
        sync(b);
        if (p.state != DfPirateShips.FIGHT) return;
        float hp = hpFrac(p.captain);
        if (hp <= 0f) return;
        if (b.phase == HELM) {
            setPhase(b, DUELIST, hp);
            b.nextSpecial = t + cfg.specialGapMin;
            b.nextChains = t + 6; b.nextBomb = t + 10; b.nextDrowned = t; b.lastEngaged = t;
        }
        float[] cp = pos(p.captain);
        List<beo> near = players(cp, cfg.engageRadius);
        if (near.isEmpty()) {
            if (b.lastEngaged > 0 && t - b.lastEngaged > cfg.resetAfter && (hp < 0.999f || b.phase > DUELIST)) reset(b, t, "nobody near him for " + (int) cfg.resetAfter + " s");
        } else b.lastEngaged = t;
        drownedTick(b, t);
        duelist(b, t);
        if (b.cur != null) { castTick(b, t, hp); return; }
        boolean onDeck = DfPirateShips.onDeck(p, p.captain.bu().getPosition(), 1.5f);
        if (!onDeck) {
            if (!b.offDeckLogged) { b.offDeckLogged = true; DfPirateShips.log("ship " + p.id + ": captain off his deck at " + v(cp) + " - specials paused"); }
            return;
        }
        b.offDeckLogged = false;
        if (near.isEmpty()) return;
        // phase changes (a phase change that brings a cast waits for the running wind-up)
        if (b.phase < ALLHANDS && hp <= cfg.phase2At) {
            setPhase(b, ALLHANDS, hp);
            if (!b.allHandsDone) { b.allHandsDone = true; start(b, t, "allhands", null); return; }
        }
        if (b.phase < ENRAGED && hp <= cfg.phase3At) {
            setPhase(b, ENRAGED, hp);
            enrage(b, true);
            start(b, t, "reaper", null);
            return;
        }
        if (b.phase == ENRAGED && !b.grogDone && hp <= cfg.grogAt) { b.grogDone = true; start(b, t, "grog", null); return; }
        if (t < b.nextSpecial) return;
        // the next special: the ultimate when it is due, else one of the ready ones at random
        if (b.phase >= cfg.reaperMinPhase && t >= b.nextReaper) { start(b, t, "reaper", null); return; }
        List<String> ready = new ArrayList<String>();
        if (b.phase >= cfg.chainsMinPhase && t >= b.nextChains && chainsTarget(cp) != null) ready.add("chains");
        if (b.phase >= cfg.bombMinPhase && t >= b.nextBomb && bombTarget(cp) != null) ready.add("bomb");
        if (b.phase >= cfg.drownedMinPhase && t >= b.nextDrowned && alive(b.drowned) == 0) ready.add("drowned");
        if (ready.isEmpty()) { b.nextSpecial = t + 2; return; }
        start(b, t, ready.get(DfPirateShips.rnd.nextInt(ready.size())), null);
    }

    static int alive(List<Drowned> l) { int n = 0; for (Drowned d : l) if (!d.done) n++; return n; }

    static void setPhase(Boss b, int ph, float hp) {
        if (b.phase == ph) return;
        DfPirateShips.log("ship " + b.p.id + ": boss phase " + PHASE[b.phase] + " -> " + PHASE[ph] + " at " + (int) (hp * 100) + "%");
        b.phase = ph;
        event(b, "phase", "phase=" + PHASE[ph] + " hp=" + (int) Math.ceil(hp * 100));
        if (ph == ENRAGED) announce(b.p, cfg.eventRadius, DfPirateShips.cfg.captainName + " is enraged!");
    }

    /** enraged: melee speed modifier (attribute 896) + boss.enraged.meleeSpeedBonus; off again on a reset */
    static void enrage(Boss b, boolean on) {
        try {
            efr a = b.p.captain.aup().jt(896);
            if (a == null) { DfPirateShips.log("ship " + b.p.id + ": captain has no Melee Speed Modifier (896): enraged speed skipped"); return; }
            if (on && !b.speedApplied) { b.speedAdded = cfg.enragedMeleeSpeed; a.cL(a.OX() + b.speedAdded); b.speedApplied = true; }
            else if (!on && b.speedApplied) { a.cL(a.OX() - b.speedAdded); b.speedApplied = false; }
            DfPirateShips.log("ship " + b.p.id + ": captain melee speed modifier now " + a.OX());
        } catch (Throwable e) { DfPirateShips.log("enrage speed failed: " + e); }
    }

    static void reset(Boss b, double t, String why) {
        DfPirateShips.log("ship " + b.p.id + ": boss RESET (" + why + ")");
        if (b.cur != null) { event(b, "cancel", "ability=" + b.cur.ability + " id=" + b.cur.id + " reason=reset"); b.cur = null; }
        enrage(b, false);
        try { efr h = b.p.captain.aup().jt(352); if (h instanceof cbw) h.cL(((cbw) h).abn()); } catch (Throwable e) { }
        b.allHandsDone = false; b.grogDone = false; b.dmg.clear(); b.names.clear(); b.duelGuid = 0;
        b.nextReaper = Double.MAX_VALUE; b.lastEngaged = -1;
        b.phase = DUELIST;
        event(b, "phase", "phase=duelist hp=100");
    }

    // ------------------------------------------------------------------ casts

    /** starts a special: shout, "[pb] cast" with the telegraph; forced = the GM's target (or null) */
    static boolean start(Boss b, double t, String ability, beo forced) {
        float[] cp = pos(b.p.captain);
        Cast c = new Cast();
        c.id = ++castSeq; c.ability = ability; c.start = t; c.from = new float[] {cp[0], cp[1] + 1.6f, cp[2]};
        c.hpAtStart = hp(b.p.captain);
        String shout, extra = "";
        float windup;
        if (ability.equals("chains")) {
            beo tg = forced != null ? forced : chainsTarget(cp);
            if (tg == null) return false;
            c.target = tg; c.targetGuid = tg.getGUID().getGUID(); c.at = pos(tg); c.radius = 0f;
            windup = cfg.chainsWindup; shout = cfg.chainsShout; b.nextChains = t + cfg.chainsCooldown;
            c.from = new float[] {cp[0], cp[1] + 1f, cp[2]};
        } else if (ability.equals("reaper")) {
            c.at = cp; c.from = cp; c.radius = cfg.reaperRadius;
            windup = cfg.reaperWindup; shout = cfg.reaperShout;
            b.nextReaper = t + cfg.reaperCooldownMin + DfPirateShips.rnd.nextFloat() * (cfg.reaperCooldownMax - cfg.reaperCooldownMin);
        } else if (ability.equals("bomb")) {
            beo tg = forced != null ? forced : bombTarget(cp);
            if (tg == null) return false;
            c.target = tg; c.targetGuid = tg.getGUID().getGUID(); c.at = pos(tg); c.radius = cfg.bombRadius;
            float d = dist3(c.from, c.at);
            float flight = Math.max(0.4f, Math.min(3f, d / cfg.bombSpeed));
            windup = cfg.bombWindup; shout = cfg.bombShout; b.nextBomb = t + cfg.bombCooldown;
            extra = " flight=" + (int) (flight * 1000);
            c.impactAt = t + windup + flight;
        } else if (ability.equals("drowned")) {
            int n = cfg.drownedMin + DfPirateShips.rnd.nextInt(cfg.drownedMax - cfg.drownedMin + 1);
            float a0 = DfPirateShips.rnd.nextFloat() * 6.283f;
            for (int i = 0; i < n; i++) {
                double a = a0 + i * 2 * Math.PI / n;
                c.spots.add(deckSpot(b.p, cp[0] + (float) (cfg.drownedSpawnRadius * Math.sin(a)), cp[1], cp[2] + (float) (cfg.drownedSpawnRadius * Math.cos(a)), 1.5f));
            }
            c.at = cp; c.radius = cfg.drownedSpawnRadius;
            windup = cfg.drownedWindup; shout = cfg.drownedShout; b.nextDrowned = t + cfg.drownedCooldown;
            extra = " count=" + n;
        } else if (ability.equals("allhands")) {
            int n = cfg.allhandsMin + DfPirateShips.rnd.nextInt(cfg.allhandsMax - cfg.allhandsMin + 1);
            float[] box = b.p.box();
            for (int i = 0; i < n; i++) {
                float lx = box == null ? 0f : (i % 2 == 0 ? box[0] + 1.5f : box[1] - 1.5f);
                float lz = box == null ? 0f : box[2] + 4f + DfPirateShips.rnd.nextFloat() * Math.max(1f, box[3] - box[2] - 8f);
                float[] w = dfhost.services.PirateDecks.toWorld(b.p.x, b.p.z, b.p.yaw, lx, lz);
                c.spots.add(new float[] {w[0], cp[1], w[1]});
            }
            c.at = cp; c.radius = 0f;
            windup = cfg.allhandsWindup; shout = cfg.allhandsShout;
            extra = " count=" + n;
        } else if (ability.equals("grog")) {
            c.at = cp; c.radius = 0f; windup = cfg.grogWindup; shout = cfg.grogShout;
        } else return false;
        if (c.impactAt == 0) c.impactAt = t + windup;
        b.cur = c;
        b.casts++;
        String fx = ability.equals("chains") ? "13" : ability.equals("reaper") ? "14" : ability.equals("drowned") ? "15" : ability.equals("bomb") ? "19" : "-";
        String at = c.spots.isEmpty() ? v(c.at) : vs(c.spots);
        event(b, "cast", "ability=" + ability + " fx=" + fx + " id=" + c.id + " caster=" + g(b.p.captain.getGUID()) + " target=" + (c.target == null ? "-" : g(c.target.getGUID()))
                + " from=" + v(c.from) + " at=" + at + " radius=" + f0(c.radius) + " windup=" + (int) (windup * 1000) + " impact=" + (int) ((c.impactAt - t) * 1000) + extra + " shout=" + enc(shout));
        shout(b.p, shout);
        DfPirateShips.log("ship " + b.p.id + ": boss cast #" + c.id + " " + ability + (c.target == null ? "" : " at " + name(c.target)) + ", impact in " + f0((float) (c.impactAt - t)) + " s");
        return true;
    }

    static void castTick(Boss b, double t, float hp) {
        Cast c = b.cur;
        if (c.ability.equals("grog")) {
            float mx = maxHp(b.p.captain);
            if (mx > 0 && c.hpAtStart - hp(b.p.captain) >= cfg.grogInterrupt * mx) {
                event(b, "cancel", "ability=grog id=" + c.id + " reason=interrupted");
                shout(b.p, "Argh! Me grog!");
                DfPirateShips.log("ship " + b.p.id + ": grog interrupted");
                b.cur = null; b.nextSpecial = t + gap();
                return;
            }
        }
        if (t < c.impactAt) return;
        b.cur = null;
        b.nextSpecial = t + gap();
        b.impacts++;
        if (c.ability.equals("chains")) chains(b, c);
        else if (c.ability.equals("reaper")) reaper(b, c);
        else if (c.ability.equals("bomb")) bomb(b, c);
        else if (c.ability.equals("drowned")) raise(b, c, t);
        else if (c.ability.equals("allhands")) allhands(b, c);
        else if (c.ability.equals("grog")) grog(b, c);
    }

    static float gap() { return cfg.specialGapMin + DfPirateShips.rnd.nextFloat() * (cfg.specialGapMax - cfg.specialGapMin); }

    static void chains(Boss b, Cast c) {
        beo tg = c.target;
        float[] cp = pos(b.p.captain), tp = tg == null ? null : pos(tg);
        if (tg == null || !alive(tg) || tp == null || hdist(cp, tp) > cfg.chainsBreakRange) {
            event(b, "cancel", "ability=chains id=" + c.id + " reason=target_lost");
            DfPirateShips.log("ship " + b.p.id + ": chains #" + c.id + " target lost (target " + (tg != null) + ", alive " + (tg != null && alive(tg)) + ", at " + v(tp) + ", " + (tp == null ? "-" : f0(hdist(cp, tp))) + " m from the captain)");
            return;
        }
        if (!sees(cp, tp)) {   // [on-ship mobs] the target went behind the hull / below the deck during the wind-up
            event(b, "cancel", "ability=chains id=" + c.id + " reason=target_lost why=no_sight");
            return;
        }
        float d = hdist(cp, tp);
        hurt(b, tg, cfg.chainsDamage);
        float pull = Math.min(cfg.chainsPullMax, cfg.chainsPullPerMetre * Math.max(0f, d - 1.5f));
        float[] dir = flat(cp[0] - tp[0], cp[2] - tp[2]);
        push(tg, dir[0] * pull, cfg.chainsPullUp, dir[1] * pull);
        event(b, "impact", "ability=chains id=" + c.id + " at=" + v(tp) + " radius=0 hits=1 victims=" + g(tg.getGUID()));
    }

    static void reaper(Boss b, Cast c) {
        List<beo> hit = new ArrayList<beo>();
        for (beo pl : players(c.at, cfg.reaperRadius + 2f)) {
            float[] q = pos(pl);
            if (hdist(c.at, q) > cfg.reaperRadius || Math.abs(q[1] - c.at[1]) > cfg.reaperHeight) continue;   // outside the ring: nothing
            if (!sees(c.at, q)) continue;   // [on-ship mobs] another deck level / behind a wall: the scythe does not cut through the deck
            hurt(b, pl, cfg.reaperDamage);
            float[] dir = flat(q[0] - c.at[0], q[2] - c.at[2]);
            push(pl, dir[0] * cfg.reaperKnockback, cfg.reaperKnockUp, dir[1] * cfg.reaperKnockback);
            hit.add(pl);
        }
        event(b, "impact", "ability=reaper id=" + c.id + " at=" + v(c.at) + " radius=" + f0(cfg.reaperRadius) + " hits=" + hit.size() + " victims=" + guids(hit));
    }

    static void bomb(Boss b, Cast c) {
        List<beo> hit = new ArrayList<beo>();
        for (beo pl : players(c.at, cfg.bombRadius + 2f)) {
            float[] q = pos(pl);
            float d = dist3(c.at, new float[] {q[0], q[1] + 0.9f, q[2]});
            if (d > cfg.bombRadius + 0.9f) continue;
            if (!sees(c.at, q)) continue;   // [on-ship mobs] the blast does not go through a deck / the hull wall
            float fr = Math.min(1f, d / Math.max(0.1f, cfg.bombRadius));
            hurt(b, pl, cfg.bombDamage * (1f - fr * (1f - cfg.bombEdgeDamage)));
            float[] dir = flat(q[0] - c.at[0], q[2] - c.at[2]);
            push(pl, dir[0] * cfg.bombKnockback, cfg.bombKnockUp, dir[1] * cfg.bombKnockback);
            hit.add(pl);
        }
        event(b, "impact", "ability=bomb id=" + c.id + " at=" + v(c.at) + " radius=" + f0(cfg.bombRadius) + " hits=" + hit.size() + " victims=" + guids(hit));
    }

    /** the drowned crewman's monster: boss.drowned, or the old undead mutineer when this server's data does not know it */
    static String drownedRes() {
        if (hsj.bvJ().getType(cfg.drowned) > 0) return cfg.drowned;
        if (!warnedDrowned) { warnedDrowned = true; DfPirateShips.log("boss.drowned '" + cfg.drowned + "' unknown in this server's data: r_Bonecrew Mutineer raised instead"); }
        return "r_Bonecrew Mutineer";
    }

    static boolean warnedDrowned;

    static void raise(Boss b, Cast c, double t) {
        int i = 0;
        String res = drownedRes();
        for (float[] s : c.spots) DfPirateShips.cvqAt(DfPirateShips.mgr(), b.p, res, 1000 + (c.id % 100) * 16 + (i++), s);
        b.raiseScanUntil = t + 15;
        event(b, "impact", "ability=drowned id=" + c.id + " at=" + vs(c.spots) + " radius=" + f0(cfg.drownedSpawnRadius) + " hits=0 victims=-");
        b.lastRaise = c.id;
    }

    static void allhands(Boss b, Cast c) {
        String[] crew = cfg.allhandsCrew != null ? cfg.allhandsCrew : DfPirateShips.cfg.crew;
        int i = 0;
        for (float[] s : c.spots) { DfPirateShips.cvqAt(DfPirateShips.mgr(), b.p, crew[i % crew.length], 500 + (c.id % 100) * 16 + i, s); i++; }
        event(b, "impact", "ability=allhands id=" + c.id + " at=" + vs(c.spots) + " radius=0 hits=0 victims=-");
    }

    static void grog(Boss b, Cast c) {
        try {
            efr h = b.p.captain.aup().jt(352);
            float mx = maxHp(b.p.captain), before = h.OX();
            h.cL(Math.min(mx, before + cfg.grogHeal * mx));
            DfPirateShips.log("ship " + b.p.id + ": grog heals " + (int) before + " -> " + (int) h.OX());
        } catch (Throwable e) { DfPirateShips.log("grog failed: " + e); }
        event(b, "impact", "ability=grog id=" + c.id + " at=" + v(pos(b.p.captain)) + " radius=0 hits=0 victims=-");
    }

    // ------------------------------------------------------------------ drowned crewmen

    static void drownedTick(Boss b, double t) {
        if (t < b.raiseScanUntil) scanDrowned(b, t);
        for (Drowned d : b.drowned) {
            if (d.done) continue;
            float hp = hp(d.mo);
            float[] q = pos(d.mo);
            if (hp <= 0f) { d.done = true; b.fizzles++; event(b, "fizzle", "guid=" + g(d.guid) + " at=" + v(q) + " reason=killed"); continue; }
            if (d.hitBy != null) { d.done = true; b.fizzles++; kill(d.mo); event(b, "fizzle", "guid=" + g(d.guid) + " at=" + v(q) + " reason=hit"); DfPirateShips.log("ship " + b.p.id + ": drowned " + d.guid + " hit by " + d.hitBy + " before contact: dies, no blast"); continue; }
            if (t - d.born > cfg.drownedLifetime) { d.done = true; b.fizzles++; kill(d.mo); event(b, "fizzle", "guid=" + g(d.guid) + " at=" + v(q) + " reason=timeout"); continue; }
            beo touch = null;
            for (beo pl : players(q, cfg.drownedContactRadius + 1f)) { float[] pq = pos(pl); if (dist3(q, pq) <= cfg.drownedContactRadius) { touch = pl; break; } }
            if (touch == null) continue;
            d.done = true; b.explosions++;
            List<beo> hit = new ArrayList<beo>();
            for (beo pl : players(q, cfg.drownedExplodeRadius + 1f)) {
                float[] pq = pos(pl);
                if (dist3(q, pq) > cfg.drownedExplodeRadius) continue;
                hurt(b, pl, cfg.drownedDamage);
                float[] dir = flat(pq[0] - q[0], pq[2] - q[2]);
                push(pl, dir[0] * cfg.drownedKnockback, cfg.drownedKnockUp, dir[1] * cfg.drownedKnockback);
                hit.add(pl);
            }
            kill(d.mo);
            event(b, "explode", "guid=" + g(d.guid) + " at=" + v(q) + " radius=" + f0(cfg.drownedExplodeRadius) + " hits=" + hit.size() + " victims=" + guids(hit));
            DfPirateShips.log("ship " + b.p.id + ": drowned " + d.guid + " explodes on " + name(touch) + ", " + hit.size() + " hit");
        }
    }

    static void scanDrowned(Boss b, double t) {
        int type = hsj.bvJ().getType(drownedRes());
        if (type <= 0) return;
        for (kls s : DfPirateShips.sessions()) {
            drx mo = s.dfMonster();
            if (mo == null || mo.bu() == null || mo.br() != type || hp(mo) <= 0f) continue;
            if (b.knownDrowned.contains(mo.getGUID())) continue;
            if (!DfPirateShips.onDeck(b.p, mo.bu().getPosition(), 2f)) continue;
            Drowned d = new Drowned();
            d.mo = mo; d.guid = mo.getGUID(); d.born = t;
            b.knownDrowned.add(d.guid);
            b.drowned.add(d);
            event(b, "minion", "id=" + b.lastRaise + " guid=" + g(d.guid) + " at=" + v(pos(mo)));
        }
    }

    static void kill(drx mo) { try { if (hp(mo) > 0f) mo.aup().jt(352).cL(-1f); } catch (Throwable e) { } }

    // ------------------------------------------------------------------ duelist: the top damage dealer as his remembered attacker (AI node)

    static void duelist(Boss b, double t) {
        if (t < b.nextDuel) return;
        b.nextDuel = t + 1.0;
        long best = 0; float bd = 0f;
        if (cfg.focusTopDamage && b.phase >= DUELIST) {
            float[] cp = pos(b.p.captain);
            for (beo pl : players(cp, 60f)) {
                Float d = b.dmg.get(pl.getGUID().getGUID());
                if (d != null && d > bd) { bd = d; best = pl.getGUID().getGUID(); }
            }
        }
        if (best != b.duelGuid) DfPirateShips.log("ship " + b.p.id + ": duelist target " + (best == 0 ? "none" : b.names.get(best) + " (" + (int) bd + " damage)"));
        b.duelGuid = best;
    }

    /** jzj (the effect FO), around every 9227 effect: credit on the captain, the phase multiplier on the captain's own melee */
    public static void afterEffect(Object target, Object msg, float hpBefore) {
        try {
            if (pirates().isEmpty() || !(target instanceof gcu) || !(msg instanceof ayz)) return;
            ayz m = (ayz) msg;
            for (DfPirateShips.Pirate p : pirates()) {
                if (p.captain == null || p.boss == null) continue;
                Boss b = p.boss;
                for (Drowned d : b.drowned) {
                    if (d.done || target != d.mo) continue;
                    beo src = playerOf(m.SourceObjectGUID, m.IW);   // only a PLAYER's hit defuses him (not the crew's / the captain's / a fall)
                    if (src != null) d.hitBy = name(src);
                    return;
                }
                if (target == p.captain) {
                    float lost = hpBefore - hp(p.captain);
                    if (lost <= 0f) return;
                    beo src = playerOf(m.SourceObjectGUID, m.IW);
                    if (src == null) return;
                    credit(b, src, lost);
                    return;
                }
                if (target instanceof beo && p.captain.getGUID().equals(m.SourceObjectGUID) && p.state == DfPirateShips.FIGHT) {
                    float mult = b.phase == ENRAGED ? cfg.enragedMelee : cfg.duelistMelee;
                    float lost = hpBefore - hp((beo) target);
                    if (lost > 0f && mult > 1f) hurtRaw((beo) target, lost * (mult - 1f));
                    return;
                }
            }
        } catch (Throwable e) { }
    }

    public static float hpOf(Object o) { return o instanceof drx ? hp((drx) o) : -1f; }

    static void credit(Boss b, beo src, float lost) {
        long k = src.getGUID().getGUID();
        Float d = b.dmg.get(k);
        b.dmg.put(k, (d == null ? 0f : d) + lost);
        b.names.put(k, name(src));
    }

    static beo playerOf(SFGUID a, SFGUID c) {
        for (beo pl : DfSkillExt.onlineBodies()) { SFGUID g = pl.getGUID(); if (g.equals(a) || g.equals(c)) return pl; }
        return null;
    }

    static List<DfPirateShips.Pirate> pirates() { return DfPirateShips.pirates; }

    // ------------------------------------------------------------------ effects on players

    static void hurt(Boss b, beo pl, float dmg) { hurtRaw(pl, dmg * cfg.damageScale); }

    static void hurtRaw(beo pl, float dmg) {
        if (dmg <= 0f || !alive(pl)) return;
        try {
            efr h = pl.aup().jt(352);
            float before = h.OX();
            h.cL(before - dmg);
            DfPirateShips.log("boss hits " + name(pl) + " for " + (int) dmg + " (" + (int) before + " -> " + (int) h.OX() + ")" + (h.OX() >= before ? " - his health is blocked (" + block(pl) + ": godmode / protection)" : ""));
        } catch (Throwable e) { DfPirateShips.log("hurt failed: " + e); }
    }

    /** the game's own force impulse: 4622 bla (target, direction, force) to the impulse service htx, which finds the controlling node
     *  and sends it 4623 kzk with direction x force x 4 (the client applies it, exactly like a Begone / Seize Sword hit) */
    /** [GM test 2026-10-31] !pirates boss knockback <mult>: live override of boss.knockbackScale (NaN = the file's value) */
    static float knockbackLive = Float.NaN;
    static float knockbackScale() { return Float.isNaN(knockbackLive) ? cfg.knockbackScale : knockbackLive; }

    static void push(beo pl, float x, float y, float z) {
        float ks = knockbackScale();
        x *= ks; y *= ks; z *= ks;
        float len = (float) Math.sqrt(x * x + y * y + z * z);
        if (len < 0.01f) return;
        try {
            dog m = DfPirateShips.mgr();
            bla k = (bla) m.getMessageDelegator().a(4622, m.getGUID(), bvd.cXy);
            k.bp = pl.getGUID();
            k.Direction = new SFVector3(x / len, y / len, z / len);
            k.cCz = len / 4f;
            m.getMessageDelegator().w(k);
            pushes++;
        } catch (Throwable e) { DfPirateShips.log("push failed: " + e); }
    }

    static int pushes;

    // ------------------------------------------------------------------ targets

    static List<beo> players(float[] c, float r) {
        List<beo> l = new ArrayList<beo>();
        if (c == null) return l;
        for (beo pl : DfSkillExt.onlineBodies()) {
            float[] q = pos(pl);
            if (q == null || !alive(pl)) continue;
            if (hdist(c, q) <= r && Math.abs(q[1] - c[1]) < Math.max(10f, r)) l.add(pl);
        }
        return l;
    }

    /** a player 8-35 m away (ranged players / casters stand back): one of the two farthest */
    static beo chainsTarget(float[] cp) {
        List<beo> l = new ArrayList<beo>();
        for (beo pl : players(cp, cfg.chainsMaxRange)) if (hdist(cp, pos(pl)) >= cfg.chainsMinRange && sees(cp, pos(pl))) l.add(pl);
        if (l.isEmpty()) return null;
        final float[] c = cp;
        Collections.sort(l, new Comparator<beo>() { public int compare(beo a, beo bb) { return Float.compare(hdist(c, pos(bb)), hdist(c, pos(a))); } });
        return l.get(DfPirateShips.rnd.nextInt(Math.min(2, l.size())));
    }

    static beo bombTarget(float[] cp) {
        List<beo> l = new ArrayList<beo>();
        for (beo pl : players(cp, cfg.bombMaxRange)) if (hdist(cp, pos(pl)) >= cfg.bombMinRange && sees(cp, pos(pl))) l.add(pl);
        return l.isEmpty() ? null : l.get(DfPirateShips.rnd.nextInt(l.size()));
    }

    /** [on-ship mobs 2026-11-01] a clear line between two bodies / points past the pirate hulls' decks and walls (the same rule as the
     *  game's own target lines, dfhost.services.PirateDecks): no special through the hull or the deck between two levels */
    static boolean sees(float[] a, float[] b) {
        if (a == null || b == null) return true;
        boolean ok = !dfhost.services.PirateDecks.bodiesBlocked(a[0], a[1], a[2], b[0], b[1], b[2]);
        if (!ok) noSight++;
        return ok;
    }
    static int noSight;

    /** a world point pulled onto the deck footprint (hull-local box minus margin) */
    static float[] deckSpot(DfPirateShips.Pirate p, float x, float y, float z, float margin) {
        float[] box = p.box();
        if (box == null) return new float[] {x, y, z};
        float[] l = dfhost.services.PirateDecks.toLocal(p.x, p.z, p.yaw, x, z);
        float lx = Math.max(box[0] + margin, Math.min(box[1] - margin, l[0])), lz = Math.max(box[2] + margin + 1.5f, Math.min(box[3] - margin - 1.5f, l[1]));
        float[] w = dfhost.services.PirateDecks.toWorld(p.x, p.z, p.yaw, lx, lz);
        return new float[] {w[0], y, w[1]};
    }

    // ------------------------------------------------------------------ events ([pb] machine lines) and shouts

    static void event(Boss b, String ev, String rest) {
        String line = "[pb] " + ev + " ship=" + b.p.id + " boss=" + (b.p.captain == null ? "-" : g(b.p.captain.getGUID())) + " t=" + String.format(Locale.ROOT, "%.3f", DfPirateShips.now()) + " " + rest;
        int n = 0;
        for (beo pl : DfSkillExt.onlineBodies()) {
            float[] q = pos(pl);
            if (q == null || Math.hypot(q[0] - b.p.x, q[2] - b.p.z) > cfg.eventRadius) continue;
            jis pso = pl.Kw();
            if (pso == null) continue;
            machine(pso, line);
            b.informed.add(pl.getGUID().getGUID());
            n++;
        }
        events++;
        dfhost.HostBridge.hostLog("pirates: " + line + " (to " + n + ")");
    }

    static int events;

    /** late joiners: one "[pb] state" line to a player who comes into range during a fight; players out of range are forgotten */
    static void sync(Boss b) {
        String st = b.p.state == DfPirateShips.FIGHT ? PHASE[Math.max(DUELIST, b.phase)] : "helm";
        Set<Long> in = new HashSet<Long>();
        for (beo pl : DfSkillExt.onlineBodies()) {
            float[] q = pos(pl);
            if (q == null || Math.hypot(q[0] - b.p.x, q[2] - b.p.z) > cfg.eventRadius) continue;
            long k = pl.getGUID().getGUID();
            in.add(k);
            if (b.informed.contains(k)) continue;
            jis pso = pl.Kw();
            if (pso == null) continue;
            machine(pso, "[pb] state ship=" + b.p.id + " boss=" + g(b.p.captain.getGUID()) + " t=" + String.format(Locale.ROOT, "%.3f", DfPirateShips.now())
                    + " phase=" + st + " hp=" + (int) Math.ceil(hpFrac(b.p.captain) * 100) + " at=" + v(pos(b.p.captain)));
        }
        b.informed.retainAll(in);
        b.informed.addAll(in);
    }

    static void machine(jis pso, String line) {
        try { pso.g(SFChatConstants$ChatNotificationType.NOTIFICATION_GENERIC, new hbe[] {new lns(line)}); } catch (Throwable e) { }
    }

    static void shout(DfPirateShips.Pirate p, String text) {
        if (text == null || text.length() == 0) return;
        DfPirateShips.tell(p, cfg.eventRadius, DfPirateShips.cfg.captainName + ": " + text);
    }

    static void announce(DfPirateShips.Pirate p, float r, String text) { DfPirateShips.tell(p, r, text); }

    // ------------------------------------------------------------------ helpers

    static float[] pos(Object o) {
        try {
            SFVector3 q = o instanceof drx ? ((drx) o).bu().getPosition() : null;
            return q == null ? null : new float[] {q.x, q.y, q.z};
        } catch (Throwable e) { return null; }
    }

    static float hp(drx mo) { try { efr h = mo.aup().jt(352); return h == null ? -1f : h.OX(); } catch (Throwable e) { return -1f; } }
    static float maxHp(drx mo) { try { efr h = mo.aup().jt(352); return h instanceof cbw ? ((cbw) h).abn() : -1f; } catch (Throwable e) { return -1f; } }
    static float hpFrac(drx mo) { float m = maxHp(mo); return m <= 0 ? 0f : hp(mo) / m; }

    static boolean alive(beo pl) {
        try { keb s = pl.iH() == null ? null : pl.iH().LI(); if (s != null && !s.isAlive()) return false; } catch (Throwable e) { }
        return hp(pl) > 0f;
    }

    static String block(beo pl) { try { efr h = pl.aup().jt(352); return h instanceof bka ? String.valueOf(((bka) h).OW()) : "-"; } catch (Throwable e) { return "?"; } }

    static String name(beo pl) { try { jis j = pl.Kw(); return j == null ? "?" : j.kQ(); } catch (Throwable e) { return "?"; } }

    static float hdist(float[] a, float[] b) { return a == null || b == null ? Float.MAX_VALUE : (float) Math.hypot(a[0] - b[0], a[2] - b[2]); }
    static float dist3(float[] a, float[] b) { float dx = a[0] - b[0], dy = a[1] - b[1], dz = a[2] - b[2]; return (float) Math.sqrt(dx * dx + dy * dy + dz * dz); }
    static float[] flat(float x, float z) {
        float l = (float) Math.hypot(x, z);
        if (l < 0.05f) { double a = DfPirateShips.rnd.nextDouble() * Math.PI * 2; return new float[] {(float) Math.sin(a), (float) Math.cos(a)}; }
        return new float[] {x / l, z / l};
    }

    static String g(SFGUID x) { return x == null ? "-" : String.format(Locale.ROOT, "0x%016x", x.getGUID()); }
    static String guids(List<beo> l) { if (l.isEmpty()) return "-"; StringBuilder s = new StringBuilder(); for (beo pl : l) s.append(s.length() > 0 ? "," : "").append(g(pl.getGUID())); return s.toString(); }
    static String v(float[] p) { return p == null ? "-" : String.format(Locale.ROOT, "%.2f,%.2f,%.2f", p[0], p[1], p[2]); }
    static String vs(List<float[]> l) { StringBuilder s = new StringBuilder(); for (float[] p : l) s.append(s.length() > 0 ? ";" : "").append(v(p)); return s.length() == 0 ? "-" : s.toString(); }
    static String f0(float x) { return String.format(Locale.ROOT, "%.1f", x); }

    /** percent-encoding of the contract's free-text values */
    static String enc(String s) {
        if (s == null) return "-";
        StringBuilder b = new StringBuilder();
        for (char ch : s.toCharArray()) {
            if (ch == '%' || ch == ' ' || ch == ',' || ch == '=' || ch == ';' || ch == '|') b.append(String.format("%%%02X", (int) ch));
            else b.append(ch);
        }
        return b.toString();
    }

    static String describeDamage(Boss b) {
        StringBuilder s = new StringBuilder();
        for (Map.Entry<Long, Float> e : b.dmg.entrySet()) s.append(s.length() > 0 ? ", " : "").append(b.names.get(e.getKey())).append(" ").append((int) (float) e.getValue());
        return s.length() == 0 ? "none credited" : s.toString();
    }

    // ------------------------------------------------------------------ GM (!pirates boss ...)

    static void command(DfChatCommands.Ctx c, DfPirateShips.Pirate near) {
        String sub = c.args.length > 1 ? c.args[1].toLowerCase(Locale.ROOT) : "status";
        if (sub.equals("knockback") || sub.equals("kb")) {   // [GM test 2026-10-31] works without a ship: a live multiplier on every boss push
            if (c.args.length > 2) {
                String a = c.args[2].toLowerCase(Locale.ROOT);
                if (a.equals("off") || a.equals("file")) knockbackLive = Float.NaN;
                else {
                    float v;
                    try { v = Float.parseFloat(a.endsWith("x") ? a.substring(0, a.length() - 1) : a); } catch (NumberFormatException e) { v = Float.NaN; }
                    if (Float.isNaN(v) || v < 0f || v > 10f) { DfChatCommands.say(c.pso, "pirates boss: knockback <0..10 | off>.", true); return; }
                    knockbackLive = v;
                }
                DfPirateShips.log("boss knockback x" + knockbackScale() + (Float.isNaN(knockbackLive) ? " (file)" : " (GM " + c.pso.kQ() + ")"));
            }
            DfChatCommands.say(c.pso, String.format(Locale.ROOT, "pirates boss: knockback x%.2f (%s); reaper %.0f up %.0f, bomb %.0f up %.0f, drowned %.0f up %.0f, chains pull max %.0f."
                    + " Keys: boss.knockbackScale, boss.reaper.knockback/knockUp, boss.bomb.knockback/knockUp, boss.drowned.knockback/knockUp, boss.chains.pullMax/pullUp.",
                    knockbackScale(), Float.isNaN(knockbackLive) ? "boss.knockbackScale in the file" : "GM live, 'knockback off' = file",
                    cfg.reaperKnockback, cfg.reaperKnockUp, cfg.bombKnockback, cfg.bombKnockUp, cfg.drownedKnockback, cfg.drownedKnockUp, cfg.chainsPullMax), false);
            return;
        }
        if (near == null || near.captain == null) { DfChatCommands.say(c.pso, "pirates boss: no pirate ship with a captain.", true); return; }
        Boss b = of(near);
        beo me = DfChatCommands.body(c.pso);
        double t = DfPirateShips.now();
        try {
            if (sub.equals("sight")) {   // [on-ship mobs 2026-11-01] does the captain see me past the hull / decks? + my deck surface
                float[] cp = pos(near.captain), mp = pos(me);
                boolean blocked = dfhost.services.PirateDecks.bodiesBlocked(cp[0], cp[1], cp[2], mp[0], mp[1], mp[2]);
                float dk = dfhost.services.PirateDecks.deckUnder(mp[0], mp[1] + 0.2f, mp[2], 2.7f), ck = dfhost.services.PirateDecks.deckUnder(cp[0], cp[1] + 0.2f, cp[2], 2.7f);
                DfChatCommands.say(c.pso, String.format(Locale.ROOT, "pirates boss sight: %s (captain %s on deck %.2f, you %s on deck %.2f, %.1f m apart); blocked lines so far %d",
                        blocked ? "BLOCKED by the hull" : "clear", v(cp), ck, v(mp), dk, dist3(cp, mp), noSight), false);
                return;
            }
            if (sub.equals("tpbelow") || sub.equals("tpsame")) {   // [on-ship mobs] GM test: onto the deck level under the captain (or his own level, 6 m off)
                float[] cp = pos(near.captain);
                float[] w = dfhost.services.PirateDecks.spotOnLevel(near.res, near.x, DfPirateShips.SEA, near.z, near.yaw, cp[0], cp[1], cp[2], sub.equals("tpbelow"));
                if (w == null) { DfChatCommands.say(c.pso, "pirates boss: no deck spot " + (sub.equals("tpbelow") ? "below the captain." : "on his level."), true); return; }
                String err = DfPirateShips.teleport(me, w);
                DfChatCommands.say(c.pso, String.format(Locale.ROOT, "pirates boss %s: %s [%.2f, %.2f, %.2f], captain at %s", sub, err == null ? "teleported to" : "teleport failed (" + err + ")", w[0], w[1], w[2], v(cp)), err != null);
                return;
            }
            if (sub.equals("spot")) {
                // a deck point at <m> metres from the captain towards the bow (or the stern when the bow is too near): for teleport tests
                float dist = c.args.length > 2 ? Float.parseFloat(c.args[2]) : 5f;
                float[] cp = pos(near.captain);
                float[] l = dfhost.services.PirateDecks.toLocal(near.x, near.z, near.yaw, cp[0], cp[2]);
                float[] box = near.box();
                float lz = l[1] + dist;
                if (box != null && lz > box[3] - 3f) lz = l[1] - dist;
                float[] w = dfhost.services.PirateDecks.toWorld(near.x, near.z, near.yaw, l[0], lz);
                DfChatCommands.say(c.pso, String.format(Locale.ROOT, "pirates boss spot %.2f,%.2f,%.2f (%.1f m from the captain)", w[0], cp[1] + 0.3f, w[1], hdist(cp, new float[] {w[0], 0, w[1]})), false);
                return;
            }
            if (sub.equals("cast")) {
                String ab = c.args.length > 2 ? c.args[2].toLowerCase(Locale.ROOT) : "";
                if (b.cur != null) { DfChatCommands.say(c.pso, "pirates boss: a cast is running (" + b.cur.ability + ").", true); return; }
                if (near.state != DfPirateShips.FIGHT) { DfChatCommands.say(c.pso, "pirates boss: the fight has not started (killcrew first).", true); return; }
                boolean ok = start(b, t, ab, ab.equals("chains") || ab.equals("bomb") ? me : null);
                DfChatCommands.say(c.pso, "pirates boss: cast " + ab + (ok ? " started." : " refused."), !ok);
                return;
            }
            if (sub.equals("hp") || sub.equals("hurt")) {
                float pct = Float.parseFloat(c.args[2]) / 100f;
                efr h = near.captain.aup().jt(352);
                float mx = maxHp(near.captain), before = h.OX();
                float nv = sub.equals("hp") ? Math.max(1f, pct * mx) : Math.max(1f, before - pct * mx);
                h.cL(nv);
                if (me != null && before > h.OX()) credit(b, me, before - h.OX());
                DfChatCommands.say(c.pso, "pirates boss: captain health " + (int) before + " -> " + (int) h.OX() + " of " + (int) mx + " (" + (int) (hpFrac(near.captain) * 100) + "%).", false);
                return;
            }
            if (sub.equals("poke")) {
                int n = 0;
                for (Drowned d : b.drowned) if (!d.done && hp(d.mo) > 1f) { d.mo.aup().jt(352).cL(hp(d.mo) - 1f); d.hitBy = name(me) + " (GM poke)"; n++; break; }
                DfChatCommands.say(c.pso, "pirates boss: poked " + n + " drowned crewman.", false);
                return;
            }
            if (sub.equals("healme")) {
                if (me != null) { efr h = me.aup().jt(352); if (h instanceof cbw) h.cL(((cbw) h).abn()); }
                DfChatCommands.say(c.pso, "pirates boss: healed (" + (int) hp(me) + ").", false);
                return;
            }
            if (sub.equals("mortal")) {   // test helper: the GM's health takes changes again (godmode / protection blocking off)
                efr h = me == null ? null : me.aup().jt(352);
                String was = h instanceof bka ? String.valueOf(((bka) h).OW()) : "-";
                if (h instanceof bka) ((bka) h).a(spenefett.gamelogic.framework.attribute.SFAttributeTypes$AttributeBlockingTypes.BLOCK_NOTHING);
                DfChatCommands.say(c.pso, "pirates boss: your health blocking " + was + " -> " + block(me) + ".", false);
                return;
            }
            if (sub.equals("reset")) { reset(b, t, "GM"); DfChatCommands.say(c.pso, "pirates boss: reset.", false); return; }
        } catch (Throwable e) { DfChatCommands.say(c.pso, "pirates boss: " + e, true); return; }
        float[] cp = pos(near.captain);
        boolean onDeck = DfPirateShips.onDeck(near, near.captain.bu().getPosition(), 1.5f);
        float[] l = cp == null ? null : dfhost.services.PirateDecks.toLocal(near.x, near.z, near.yaw, cp[0], cp[2]);
        DfChatCommands.say(c.pso, String.format(Locale.ROOT, "pirates boss: ship %d %s phase %s kb x%.2f hp %d%% (%d/%d) at %s local %.1f,%.1f onDeck=%s cast=%s drowned %d/%d (explosions %d fizzles %d) duel=%s casts %d impacts %d events %d pushes %d myhp %d myblock %s mypos %s",
                near.id, DfPirateShips.STATE[near.state], PHASE[b.phase], knockbackScale(), (int) (hpFrac(near.captain) * 100), (int) hp(near.captain), (int) maxHp(near.captain), v(cp),
                l == null ? 0f : l[0], l == null ? 0f : l[1], onDeck, b.cur == null ? "-" : b.cur.ability, alive(b.drowned), b.drowned.size(), b.explosions, b.fizzles,
                b.duelGuid == 0 ? "-" : b.names.get(b.duelGuid), b.casts, b.impacts, events, pushes, (int) hp(me), block(me), v(pos(me))), false);
        DfChatCommands.say(c.pso, "pirates boss damage: " + describeDamage(b), false);
    }
}
