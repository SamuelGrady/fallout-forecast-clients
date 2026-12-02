package dev.falloutforecast.mc.core.data;

import dev.falloutforecast.mc.core.json.Json;
import dev.falloutforecast.mc.core.net.V;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Typed view of {@code game-data.json} (game protocol constants, items, enemies, mutations, cosmetics). */
public final class GameData {
    public final int gameProtocol;
    public final Player player;
    public final Map<String, Item> items = new LinkedHashMap<>();
    public final List<EnemyKind> enemyKinds = new ArrayList<>();
    public final Map<String, Mutation> playerMutations = new LinkedHashMap<>();
    public final Map<String, Mutation> enemyMutations = new LinkedHashMap<>();
    public final List<Cosmetic> colors = new ArrayList<>();
    public final List<String> skins = new ArrayList<>();
    public final Map<String, MapInfo> maps = new LinkedHashMap<>();
    public final Weather weather;
    public final Map<String, Object> raw;

    public record Player(double walkSpeed, double sprintSpeed, double crouchSpeed, double crawlSpeed, double turnedSpeed,
                         double groundAccel, double airAccel, double jumpVelocity, double gravity, double coyoteTime,
                         double jumpBuffer, double capsuleRadius, double standHeight, double crouchHeight,
                         double downedHeight, double eyeBelowTop, double maxPitchDeg, double crouchTransitionSpeed,
                         double meleeCooldown, double meleeRange, double maxHealth, double roofFromFeet,
                         double roofLength) {}

    public record Weapon(String fireKind, boolean automatic, double fireInterval, int magSize, double reloadTime,
                         boolean shellReload, double chargeTime, double projectileGravity, double projectileSpeed,
                         double maxRange, double adsFov, String tracerColor, String shotSound, double effectRadius,
                         double effectTime, double fuse, String mechanic, int pellets, double spreadDegrees) {}

    public record Item(String id, String name, String kind, String ammoType, int reserveCap, int stackCap,
                       int pouchCap, boolean cursed, boolean legendary, Weapon weapon) {
        public boolean isGun() { return "gun".equals(kind); }
    }

    public record EnemyKind(int kind, String id, String name, double maxHealth, double moveSpeed, double attackRange) {}

    public record Mutation(String id, String name, String desc, String color) {}

    public record Cosmetic(int index, String name, String hex) {}

    public record MapInfo(String id, String name, String accent, String blurb) {}

    public record Weather(double intensityRamp, double[] stormIntensity, int finalWave, List<String> waveModifiers,
                          List<String> endlessModifiers) {}

    public GameData(Map<String, Object> j) {
        this.raw = j;
        gameProtocol = Json.integer(j, "game_protocol", 20);
        Map<String, Object> p = Json.obj(j, "player");
        Map<String, Object> roof = Json.asObj(p.get("roof_ray"));
        player = new Player(d(p, "walk_speed", 5), d(p, "sprint_speed", 8), d(p, "crouch_speed", 2.5),
                d(p, "crawl_speed", 1), d(p, "turned_speed", 5.5), d(p, "ground_accel", 60), d(p, "air_accel", 12),
                d(p, "jump_velocity", 4.8), d(p, "gravity", 9.8), d(p, "coyote_time", 0.12), d(p, "jump_buffer", 0.12),
                d(p, "capsule_radius", 0.4), d(p, "stand_height", 1.8), d(p, "crouch_height", 1.1),
                d(p, "downed_height", 0.7), d(p, "eye_height_below_top", 0.15), d(p, "max_pitch_degrees", 88),
                d(p, "crouch_transition_speed", 8), d(p, "melee_cooldown", 0.9), d(p, "melee_range", 2.2),
                d(p, "max_health", 100), Json.num(roof, "from_feet", 1.0), Json.num(roof, "length", 40));
        for (Object o : Json.list(j, "items")) {
            Map<String, Object> it = Json.asObj(o);
            Weapon w = null;
            if (it.get("weapon") instanceof Map<?, ?>) {
                Map<String, Object> wj = Json.asObj(it.get("weapon"));
                w = new Weapon(Json.str(wj, "fire_kind", "hitscan"), Json.bool(wj, "automatic", false),
                        d(wj, "fire_interval", 0.3), Json.integer(wj, "mag_size", 0), d(wj, "reload_time", 1),
                        Json.bool(wj, "shell_reload", false), d(wj, "charge_time", 0), d(wj, "projectile_gravity", 1),
                        d(wj, "projectile_speed", 30), d(wj, "max_range", 50), d(wj, "ads_fov", 60),
                        Json.str(wj, "tracer_color", "#ffffff"), Json.str(wj, "shot_sound", ""),
                        d(wj, "effect_radius", 0), d(wj, "effect_time", 0), d(wj, "fuse", 0),
                        Json.str(wj, "mechanic", ""), Json.integer(wj, "pellets", 1), d(wj, "spread_degrees", 0));
            }
            Item item = new Item(Json.str(it, "id", ""), Json.str(it, "name", ""), Json.str(it, "kind", ""),
                    Json.str(it, "ammo_type", ""), Json.integer(it, "reserve_cap", 0), Json.integer(it, "stack_cap", 1),
                    Json.integer(it, "pouch_cap", 0), Json.bool(it, "cursed", false), Json.bool(it, "legendary", false), w);
            items.put(item.id(), item);
        }
        for (Object o : Json.list(j, "enemy_kinds")) {
            Map<String, Object> e = Json.asObj(o);
            enemyKinds.add(new EnemyKind(Json.integer(e, "kind", 0), Json.str(e, "id", "drip"), Json.str(e, "name", ""),
                    d(e, "max_health", 60), d(e, "move_speed", 2.5), d(e, "attack_range", 1.6)));
        }
        for (Object o : Json.list(j, "player_mutations")) {
            Map<String, Object> m = Json.asObj(o);
            playerMutations.put(Json.str(m, "id", ""), new Mutation(Json.str(m, "id", ""), Json.str(m, "name", ""),
                    Json.str(m, "desc", ""), Json.str(m, "color", "#ffffff")));
        }
        for (Object o : Json.list(j, "enemy_mutations")) {
            Map<String, Object> m = Json.asObj(o);
            enemyMutations.put(Json.str(m, "id", ""), new Mutation(Json.str(m, "id", ""), Json.str(m, "name", ""),
                    Json.str(m, "desc", ""), Json.str(m, "color", "#ff6b6b")));
        }
        Map<String, Object> cos = Json.obj(j, "cosmetics");
        for (Object o : Json.list(cos, "colors")) {
            Map<String, Object> c = Json.asObj(o);
            colors.add(new Cosmetic(Json.integer(c, "index", 0), Json.str(c, "name", ""), Json.str(c, "hex", "#ffffff")));
        }
        for (Object o : Json.list(cos, "skins")) skins.add(Json.str(Json.asObj(o), "name", "STANDARD"));
        for (Object o : Json.list(j, "maps")) {
            Map<String, Object> m = Json.asObj(o);
            maps.put(Json.str(m, "id", ""), new MapInfo(Json.str(m, "id", ""), Json.str(m, "name", ""),
                    Json.str(m, "accent", "#ffffff"), Json.str(m, "blurb", "")));
        }
        Map<String, Object> w = Json.obj(j, "weather");
        weather = new Weather(Json.num(w, "intensity_ramp_per_second", 0.1), Json.doubles(w.get("storm_intensity")),
                Json.integer(w, "final_wave", 5), stringList(w.get("wave_modifiers")), stringList(w.get("endless_modifiers")));
    }

    private static List<String> stringList(Object o) {
        List<String> out = new ArrayList<>();
        for (Object x : Json.asList(o)) out.add(String.valueOf(x));
        return out;
    }

    private static double d(Map<String, Object> m, String k, double def) {
        return Json.num(m, k, def);
    }

    public static GameData load(AssetSource src) {
        return new GameData(Json.parseObject(src.readText("protocol/game-data.json")));
    }

    public Item item(String id) {
        return items.get(id);
    }

    public String itemName(String id) {
        Item i = items.get(id);
        return i != null ? i.name() : id.replace('_', ' ').toUpperCase();
    }

    public EnemyKind enemyKind(int kind) {
        for (EnemyKind k : enemyKinds) if (k.kind() == kind) return k;
        return enemyKinds.isEmpty() ? new EnemyKind(kind, "drip", "Drip", 60, 2.5, 1.6) : enemyKinds.get(0);
    }

    public V.Color suitColor(int index) {
        for (Cosmetic c : colors) if (c.index() == index) return V.Color.hex(c.hex());
        return V.Color.hex("#ffd933");
    }

    /** Asset-pack color key ({@code hazmat_yellow}, …) for a color index. */
    public String colorKey(int index) {
        for (Cosmetic c : colors) if (c.index() == index) return c.name().toLowerCase().replace(' ', '_');
        return "hazmat_yellow";
    }

    public String skinKey(int index) {
        int i = Math.floorMod(index, Math.max(1, skins.size()));
        return skins.isEmpty() ? "standard" : skins.get(i).toLowerCase().replace(' ', '_').replace('-', '_');
    }

    public String mutationName(String id) {
        Mutation m = playerMutations.get(id);
        if (m == null) m = enemyMutations.get(id);
        return m != null ? m.name() : id.replace('_', ' ').toUpperCase();
    }
}
