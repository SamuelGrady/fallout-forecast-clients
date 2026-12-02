package dev.falloutforecast.mc.core.game;

import dev.falloutforecast.mc.core.data.GameData;
import dev.falloutforecast.mc.core.data.MapData;
import dev.falloutforecast.mc.core.math.Vec3;
import dev.falloutforecast.mc.core.net.V;
import dev.falloutforecast.mc.core.sim.LocalPlayer;
import dev.falloutforecast.mc.core.sim.PhysicsWorld;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** All state of one run (from {@code Net._start_run} to {@code GameManager._finish}). */
public final class Run {
    public final String mapId;
    public final MapData map;
    public final PhysicsWorld world;
    public final LocalPlayer me;
    public final long myId;

    /** Run id from {@code RunLoot._snapshot}; -1 until known. */
    public long runId = -1;
    public boolean reportedIn, confirmed, finished;
    public double clock;

    public final Map<Long, Ents.Player> players = new LinkedHashMap<>();
    public final Map<Integer, Ents.Enemy> enemies = new LinkedHashMap<>();
    public final List<Ents.DeadEnemy> dead = new ArrayList<>();
    public Ents.Boss boss;
    public final Map<Long, Ents.Pickup> pickups = new LinkedHashMap<>();
    public final Map<Integer, Ents.Effect> effects = new LinkedHashMap<>();
    public final Map<Integer, Ents.Spore> spores = new HashMap<>();
    public final Map<Integer, Ents.Cloud> clouds = new HashMap<>();
    public final List<Ents.Tracer> tracers = new ArrayList<>();
    public final List<Ents.Blast> blasts = new ArrayList<>();
    public final List<Ents.Arc> arcs = new ArrayList<>();
    public final List<Ents.Ping> pings = new ArrayList<>();
    public final List<Ents.DamageNumber> damageNumbers = new ArrayList<>();
    public final List<Ents.Strike> strikes = new ArrayList<>();
    public final List<Vec3> groupWarnings = new ArrayList<>();
    public final Map<String, Ents.Cabinet> cabinets = new LinkedHashMap<>();
    public Ents.Airdrop airdrop;
    public boolean airdropAnnounced;
    public final Map<String, Double> deconSpray = new HashMap<>();

    // ---------------------------------------------------------------- weather (client-responsibilities §10)
    public int phase = 0, wave = 1;
    public double phaseTimeLeft, intensity, override = -1;
    public double draftHoldUntil = -1;
    public int deconCharges;
    public final Map<String, Double> puddleGrowth = new LinkedHashMap<>();
    private double puddleTimer;
    public double lightningFlash;

    // ---------------------------------------------------------------- wave progress
    public int progWave, progLeft, progTotal, score;
    public double recovery;
    public int readyCount, readyNeeded;

    // ---------------------------------------------------------------- inventory (host-authoritative)
    public long invRev = -1;
    public final Ents.Item[] slots = new Ents.Item[5];
    public final Map<String, Integer> stash = new LinkedHashMap<>();
    public int slot;
    public String pouch = "";
    public int scrap, frags, shieldDomes;
    public double reloadLeft, reloadTotal, jamLeft, cooldown;
    public boolean starterChosen, starterAccepted;
    public double starterRetry;
    public boolean hasTarp;
    public final List<String> found = new ArrayList<>();

    // ---------------------------------------------------------------- mutations / draft / tape / pause
    public String draftEnemy = "";
    public final List<String> draftDealt = new ArrayList<>();
    public final List<Integer> draftVotes = new ArrayList<>();
    public int myDraftVote = -1;
    public boolean draftOpen;
    public double draftResultShown = -1;
    public int draftPick = -1;
    public final List<String> enemyMutations = new ArrayList<>();
    public final List<String> playerMutations = new ArrayList<>();
    public boolean tapeChoice, tapeEndless, tapeLocked;
    public boolean paused;
    public String pausedBy = "";
    public double minibossHp = -1, minibossMax = -1;
    public int minibossId = -1;

    // ---------------------------------------------------------------- local presentation
    public double hurtFlash, hurtYaw;
    public final List<double[]> hurtFrom = new ArrayList<>();
    public double hitMarker, hitMarkerKill, hitMarkerCrit;
    public double recoil, kick, viewPunch;
    public double lastShotAt = -1;
    public boolean exposureSent;
    public boolean lastSheltered, lastPuddle;

    Run(String mapId, MapData map, PhysicsWorld world, GameData.Player pdata, long myId) {
        this.mapId = mapId;
        this.map = map;
        this.world = world;
        this.myId = myId;
        MapData.Marker spawn = map.spawnFor(0);
        this.me = new LocalPlayer(pdata, spawn.pos(), spawn.yaw());
        for (MapData.Puddle p : map.puddles) puddleGrowth.put(p.syncKey(), 0.0);
        for (MapData.Vending v : map.vending) cabinets.put(v.key(), new Ents.Cabinet(v.key()));
    }

    public Ents.Player self() {
        return players.get(myId);
    }

    /** Players sorted by ascending peer id, as the host orders spawns. */
    public void syncRoster(Map<Long, Ents.RosterEntry> roster) {
        List<Long> ids = new ArrayList<>(roster.keySet());
        ids.sort(Long::compare);
        players.keySet().removeIf(id -> !roster.containsKey(id));
        for (int i = 0; i < ids.size(); i++) {
            long id = ids.get(i);
            Ents.RosterEntry r = roster.get(id);
            Ents.Player p = players.get(id);
            if (p == null) {
                MapData.Marker sp = map.spawnFor(i);
                p = new Ents.Player(id, sp.pos(), sp.yaw());
                p.local = id == myId;
                players.put(id, p);
                if (p.local) me.teleport(sp.pos(), sp.yaw());
            }
            p.name = r.name;
            p.color = r.color;
            p.skin = r.skin;
        }
    }

    // ---------------------------------------------------------------- weather helpers

    public boolean raining() {
        if (override > 0.001) return true;
        return intensity > 0.02 && (phase == 2 || phase == 3);
    }

    public double targetIntensity() {
        if (override >= 0) return override;
        return switch (phase) {
            case 2 -> 0.3;
            case 3 -> wave >= 5 ? 1.0 : 0.7;
            default -> 0.0;
        };
    }

    public boolean floodWave() {
        if (wave == 3) return true;
        if (wave > 5) return (wave - 6) % 4 == 1; // endless: Heavy Weather → Flood → Blackout → Swarm
        return false;
    }

    public String waveModifier(GameData data) {
        List<String> mods = data.weather.waveModifiers();
        if (wave >= 1 && wave <= 5 && wave - 1 < mods.size()) {
            String m = mods.get(wave - 1);
            return m.isEmpty() ? "" : m;
        }
        List<String> endless = data.weather.endlessModifiers();
        if (wave > 5 && !endless.isEmpty()) return endless.get((wave - 6) % endless.size());
        return "";
    }

    public String phaseName() {
        return switch (phase) {
            case 0 -> "CALM";
            case 2 -> "DRIZZLE";
            case 3 -> wave >= 5 ? "ACID STORM" : "DOWNPOUR";
            case 4 -> "CLEARING";
            default -> "";
        };
    }

    /** Active puddles as {x, y, z, radius}. */
    public List<double[]> activePuddles() {
        List<double[]> out = new ArrayList<>();
        for (MapData.Puddle p : map.puddles) {
            double g = puddleGrowth.getOrDefault(p.syncKey(), 0.0);
            double r = p.maxRadius() * g;
            if (r > 0.25) out.add(new double[] {p.pos().x(), p.pos().y(), p.pos().z(), r});
        }
        return out;
    }

    public double puddleRadius(MapData.Puddle p) {
        return p.maxRadius() * puddleGrowth.getOrDefault(p.syncKey(), 0.0);
    }

    void updateWeather(double dt) {
        boolean held = draftOpen || (draftHoldUntil >= 0 && clock < draftHoldUntil);
        if (!(phase == 0 && held) && !paused) phaseTimeLeft = Math.max(0, phaseTimeLeft - dt);
        double target = targetIntensity();
        double step = 0.1 * dt;
        if (Math.abs(target - intensity) <= step) intensity = target;
        else intensity += Math.signum(target - intensity) * step;
        puddleTimer += dt;
        while (puddleTimer >= 0.1) {
            puddleTimer -= 0.1;
            boolean rain = raining();
            double rate = floodWave() ? 3 : 1;
            for (MapData.Puddle p : map.puddles) {
                double g = puddleGrowth.getOrDefault(p.syncKey(), 0.0);
                if (rain) g = Math.min(1, g + intensity * rate * 0.1 / p.growTime());
                else g = Math.max(0, g - 0.1 / p.dryTime());
                puddleGrowth.put(p.syncKey(), g);
            }
        }
        lightningFlash = Math.max(0, lightningFlash - dt * 2.6);
    }

    // ---------------------------------------------------------------- per-frame presentation update

    void updateEntities(double dt) {
        double blend = 1 - Math.exp(-14 * dt);
        for (Ents.Player p : players.values()) {
            p.hurtPulse = Math.max(0, p.hurtPulse - dt * 4);
            p.fireKick = Math.max(0, p.fireKick - dt * 6);
            if (p.local) {
                p.pos = me.pos;
                p.vel = me.vel;
                p.yaw = me.yaw;
                p.pitch = me.pitch;
            } else if (p.hasTarget) {
                p.targetAge += dt;
                Vec3 goal = p.target.add(p.targetVel.mul(Math.min(p.targetAge, 0.1)));
                if (p.pos.distance(goal) > 4) p.pos = goal;
                else p.pos = p.pos.lerp(goal, blend);
                p.vel = p.targetVel;
                p.yaw = lerpAngle(p.yaw, p.targetYaw, blend);
                p.pitch += (p.targetPitch - p.pitch) * blend;
            }
            p.animClock += dt * (1 + p.vel.horizontalLength() * 1.6);
        }
        for (Ents.Enemy e : enemies.values()) {
            e.age += dt;
            e.targetAge += dt;
            Vec3 goal = e.target.add(e.vel.mul(Math.min(e.targetAge, 0.1)));
            if (e.pos.distance(goal) > 6) e.pos = goal;
            else e.pos = e.pos.lerp(goal, blend);
            e.yaw = lerpAngle(e.yaw, e.targetYaw, blend);
            e.hurt = Math.max(0, e.hurt - dt * 5);
            e.headKick = Math.max(0, e.headKick - dt * 4);
            e.anticipation = Math.max(0, e.anticipation - dt * 2);
            e.attack = Math.max(0, e.attack - dt * 3);
            e.molt = Math.max(0, e.molt - dt);
            e.flash = Math.max(0, e.flash - dt * 6);
            if (e.tellLeft > 0) {
                e.tellLeft -= dt;
                e.anticipation = Math.max(e.anticipation, 1);
                if (e.tellLeft <= 0) e.attack = 1;
            }
        }
        for (Iterator<Ents.DeadEnemy> it = dead.iterator(); it.hasNext(); ) {
            Ents.DeadEnemy d = it.next();
            d.age += dt;
            if (d.age > 2.5) it.remove();
        }
        if (boss != null) {
            boss.clock += dt;
            boss.bodyRot += 0.15 * dt;
            boss.crownOuter -= 1.15 * dt;
            boss.crownInner += 1.55 * dt;
            if (boss.target != null) boss.pos = boss.pos.lerp(boss.target, blend);
            boss.orbit += (0.55 + 0.22 * (3 - boss.sacs)) * dt;
            double diff = wrapAngle(boss.orbitTarget - boss.orbit);
            if (Math.abs(diff) > 0.6) boss.orbit = boss.orbitTarget;
            else boss.orbit += diff * blend;
            boss.orbitTarget += (0.55 + 0.22 * (3 - boss.sacs)) * dt;
            if (!boss.alive) {
                boss.deathAge += dt;
                if (boss.deathAge > 2.0) boss = null;
            }
        }
        for (Ents.Pickup p : pickups.values()) {
            p.age += dt;
            if (p.claimLeft > 0) p.claimLeft -= dt;
        }
        for (Ents.Effect e : effects.values()) {
            e.age += dt;
            if (!e.deployed) {
                e.pos = e.pos.add(e.vel.mul(dt));
                e.vel = e.vel.add(0, -9.8 * e.gravity * dt, 0);
                e.spin += dt * 9;
            } else if (e.lifeLeft > 0) {
                e.lifeLeft -= dt;
            }
        }
        for (Iterator<Ents.Spore> it = spores.values().iterator(); it.hasNext(); ) {
            Ents.Spore s = it.next();
            s.t += dt;
            if (s.t > s.flight + 0.2) it.remove();
        }
        for (Iterator<Ents.Cloud> it = clouds.values().iterator(); it.hasNext(); ) {
            Ents.Cloud c = it.next();
            c.age += dt;
            if (c.dispersing) {
                c.fade -= dt * 1.5;
                if (c.fade <= 0) it.remove();
            }
        }
        age(tracers, dt, t -> t.age += dt, t -> t.age > t.life);
        age(blasts, dt, b -> b.age += dt, b -> b.age > b.life);
        age(arcs, dt, a -> a.age += dt, a -> a.age > a.life);
        age(pings, dt, p -> p.age += dt, p -> p.age > p.life);
        age(damageNumbers, dt, d -> d.age += dt, d -> d.age > d.life);
        age(strikes, dt, s -> s.age += dt, s -> s.age > s.life);
        if (groupWarnings.size() > 8) groupWarnings.subList(0, groupWarnings.size() - 8).clear();
        if (airdrop != null && airdrop.descentLeft > 0) {
            airdrop.descentLeft = Math.max(0, airdrop.descentLeft - dt);
        }
        for (Map.Entry<String, Double> e : deconSpray.entrySet()) e.setValue(Math.max(0, e.getValue() - dt));
        for (Ents.Cabinet c : cabinets.values()) c.doorOpen = Math.max(0, c.doorOpen - dt);
        hurtFlash = Math.max(0, hurtFlash - dt * 2.5);
        for (Iterator<double[]> it = hurtFrom.iterator(); it.hasNext(); ) {
            double[] h = it.next();
            h[1] -= dt;
            if (h[1] <= 0) it.remove();
        }
        hitMarker = Math.max(0, hitMarker - dt * 5);
        hitMarkerKill = Math.max(0, hitMarkerKill - dt * 3);
        hitMarkerCrit = Math.max(0, hitMarkerCrit - dt * 4);
        recoil = Math.max(0, recoil - dt * 2.8);
        kick = Math.max(0, kick - dt * 6);
        viewPunch = Math.max(0, viewPunch - dt * 8);
        reloadLeft = Math.max(0, reloadLeft - dt);
        jamLeft = Math.max(0, jamLeft - dt);
        cooldown = Math.max(0, cooldown - dt);
        for (Ents.Player p : players.values()) if (!p.local) p.reloadLeft = Math.max(0, p.reloadLeft - dt);
    }

    private static <T> void age(List<T> list, double dt, java.util.function.Consumer<T> tick, java.util.function.Predicate<T> dead) {
        for (Iterator<T> it = list.iterator(); it.hasNext(); ) {
            T t = it.next();
            tick.accept(t);
            if (dead.test(t)) it.remove();
        }
    }

    static double wrapAngle(double a) {
        a = (a + Math.PI) % (2 * Math.PI);
        if (a < 0) a += 2 * Math.PI;
        return a - Math.PI;
    }

    static double lerpAngle(double from, double to, double t) {
        return from + wrapAngle(to - from) * t;
    }

    // ---------------------------------------------------------------- queries used by input/UI

    public Ents.Item held() {
        return slot >= 0 && slot < 5 ? slots[slot] : null;
    }

    public int reserveFor(GameData data, Ents.Item it) {
        if (it == null) return 0;
        GameData.Item def = data.item(it.id());
        if (def == null || def.ammoType().isEmpty()) return 0;
        return stash.getOrDefault(def.ammoType(), 0);
    }

    public boolean voting() {
        return draftOpen;
    }

    public boolean blocked() {
        return draftOpen || paused || tapeChoice;
    }

    /** Puddle growth as the native client counts it, for the HUD (0..1 of the largest). */
    public double maxPuddle() {
        double m = 0;
        for (double v : puddleGrowth.values()) m = Math.max(m, v);
        return m;
    }

    public static V.Color hexColor(String hex) {
        try {
            return V.Color.hex(hex);
        } catch (RuntimeException e) {
            return new V.Color(1, 1, 1, 1);
        }
    }
}
