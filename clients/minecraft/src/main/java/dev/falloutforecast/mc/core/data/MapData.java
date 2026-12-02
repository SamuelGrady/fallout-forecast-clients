package dev.falloutforecast.mc.core.data;

import dev.falloutforecast.mc.core.json.Json;
import dev.falloutforecast.mc.core.math.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Everything a Full client needs about one map: protocol markers ({@code level-markers.json}, authoritative
 * for positions and server NodePaths) plus presentation data from the asset sidecar ({@code maps/<id>.json}).
 */
public final class MapData {
    public final String id;
    public final String name;
    public final List<Marker> playerSpawns = new ArrayList<>();
    public final List<Marker> enemySpawns = new ArrayList<>();
    public final List<Marker> drainSpawns = new ArrayList<>();
    public final List<Marker> crateSpawns = new ArrayList<>();
    public final List<Vending> vending = new ArrayList<>();
    public final List<Decon> decon = new ArrayList<>();
    public final List<Shelter> shelters = new ArrayList<>();
    public final List<Puddle> puddles = new ArrayList<>();
    public final List<Light> lights = new ArrayList<>();
    public Vec3 bossAnchor = new Vec3(0, 18, 0);
    public final Map<String, Object> environment;

    public record Marker(String name, String path, Vec3 pos, double yaw) {}

    public record Vending(String key, String serverPath, Vec3 pos, double yaw) {}

    public record Decon(String name, String interactPath, Vec3 pos, Vec3 interactPos, double radius, double holdTime) {
        /** Absolute NodePath argument for {@code GameManager._request_interact}. */
        public String absoluteInteractPath() { return "/root/" + interactPath; }
    }

    /** A shelter volume. {@code box}: half extents in {@code size/2}; {@code cylinder}: {@code radius}/{@code height}. */
    public record Shelter(String name, String shape, Vec3 center, double yaw, Vec3 size, double radius, double height) {
        public boolean contains(Vec3 p) {
            Vec3 d = p.sub(center);
            if ("cylinder".equals(shape)) {
                return Math.abs(d.y()) <= height / 2 && d.x() * d.x() + d.z() * d.z() <= radius * radius;
            }
            Vec3 local = d.rotateY(-yaw);
            return Math.abs(local.x()) <= size.x() / 2 && Math.abs(local.y()) <= size.y() / 2
                    && Math.abs(local.z()) <= size.z() / 2;
        }
    }

    public record Puddle(String name, String syncKey, Vec3 pos, double floorY, double maxRadius, double growTime,
                         double dryTime, String color, String acidColor) {}

    public record Light(String type, Vec3 pos, String color, double energy, double range) {}

    public MapData(String id, Map<String, Object> markers, Map<String, Object> sidecar) {
        this.id = id;
        this.name = Json.str(markers, "name", Json.str(sidecar, "name", id.toUpperCase()));
        for (Object o : Json.list(markers, "player_spawn")) playerSpawns.add(marker(o));
        for (Object o : Json.list(markers, "enemy_spawn")) enemySpawns.add(marker(o));
        for (Object o : Json.list(markers, "drain_spawn")) drainSpawns.add(marker(o));
        for (Object o : Json.list(markers, "crate_spawn")) crateSpawns.add(marker(o));
        for (Object o : Json.list(markers, "boss_anchor")) bossAnchor = marker(o).pos();
        for (Object o : Json.list(markers, "vending_stations")) {
            Map<String, Object> m = Json.asObj(o);
            vending.add(new Vending(Json.str(m, "key", ""), Json.str(m, "server_path", ""), vec(m.get("pos")), Json.num(m, "yaw", 0)));
        }
        for (Object o : Json.list(markers, "decon_showers")) {
            Map<String, Object> m = Json.asObj(o);
            decon.add(new Decon(Json.str(m, "name", ""), Json.str(m, "interact_path", ""), vec(m.get("pos")),
                    vec(m.get("interact_pos")), Json.num(m, "radius", 2.2), Json.num(m, "hold_time", 1.0)));
        }
        for (Object o : Json.list(markers, "shelter_areas")) {
            Map<String, Object> m = Json.asObj(o);
            List<Object> size = Json.list(m, "size");
            shelters.add(new Shelter(Json.str(m, "name", ""), Json.str(m, "shape", "box"), vec(m.get("pos")),
                    Json.num(m, "yaw", 0), size.isEmpty() ? Vec3.ZERO : vec(size), Json.num(m, "radius", 0),
                    Json.num(m, "height", 0)));
        }
        // floor_y and colours come from the sidecar; positions and timings from the protocol markers.
        List<Object> sidePuddles = Json.list(sidecar, "puddles");
        for (Object o : Json.list(markers, "puddles")) {
            Map<String, Object> m = Json.asObj(o);
            String name = Json.str(m, "name", "");
            Map<String, Object> side = Map.of();
            for (Object s : sidePuddles) if (name.equals(Json.str(s, "name", ""))) side = Json.asObj(s);
            Vec3 pos = vec(m.get("pos"));
            puddles.add(new Puddle(name, Json.str(m, "sync_key", "/root/Main/Level/Puddles/" + name), pos,
                    Json.num(side, "floor_y", pos.y()), Json.num(m, "max_radius", 2), Json.num(m, "grow_time", 45),
                    Json.num(m, "dry_time", 25), Json.str(side, "color", "#4d9e45b3"),
                    Json.str(side, "acid_color", "#6be033d1")));
        }
        for (Object o : Json.list(sidecar, "lights")) {
            Map<String, Object> m = Json.asObj(o);
            lights.add(new Light(Json.str(m, "type", "omni"), vec(m.get("pos")), Json.str(m, "color", "#ffffff"),
                    Json.num(m, "energy", 1), Json.num(m, "range", 5)));
        }
        this.environment = Json.asObj(sidecar.get("environment"));
    }

    private static Marker marker(Object o) {
        Map<String, Object> m = Json.asObj(o);
        return new Marker(Json.str(m, "name", ""), Json.str(m, "path", ""), vec(m.get("pos")), Json.num(m, "yaw", 0));
    }

    static Vec3 vec(Object o) {
        double[] d = Json.doubles(o);
        return d.length >= 3 ? new Vec3(d[0], d[1], d[2]) : Vec3.ZERO;
    }

    public static MapData load(AssetSource src, String mapId) {
        Map<String, Object> all = Json.parseObject(src.readText("protocol/level-markers.json"));
        Map<String, Object> markers = Json.asObj(Json.obj(all, "maps").get(mapId));
        Map<String, Object> sidecar = src.exists("maps/" + mapId + ".json")
                ? Json.parseObject(src.readText("maps/" + mapId + ".json")) : Map.of();
        if (sidecar.get("environment") == null && src.exists("maps/environments.json")) {
            Map<String, Object> envs = Json.parseObject(src.readText("maps/environments.json"));
            Map<String, Object> copy = new java.util.LinkedHashMap<>(sidecar);
            copy.put("environment", envs.get(mapId));
            sidecar = copy;
        }
        return new MapData(mapId, markers, sidecar);
    }

    public Marker spawnFor(int index) {
        if (playerSpawns.isEmpty()) return new Marker("P", "", Vec3.ZERO, 0);
        return playerSpawns.get(Math.floorMod(index, playerSpawns.size()));
    }

    public Decon deconByPath(String path) {
        for (Decon d : decon) if (path.endsWith(d.interactPath()) || path.endsWith(d.name())) return d;
        return null;
    }
}
