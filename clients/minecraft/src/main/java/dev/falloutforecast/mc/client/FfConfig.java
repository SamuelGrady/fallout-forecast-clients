package dev.falloutforecast.mc.client;

import dev.falloutforecast.mc.core.json.Json;
import net.fabricmc.loader.api.FabricLoader;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** {@code config/falloutforecast.json}: server, profile and presentation settings. */
public final class FfConfig {
    public String endpoint = "wss://fallout-open.drew.place/";
    public boolean binary = true;
    public String joinCode = "";
    public String name = "";
    public int color = 0, skin = 0;
    public List<Integer> unlockedColors = new ArrayList<>();
    public boolean retro = true;
    /** Letterbox the run to the game's 4:3 broadcast framing (default: fill the window like Minecraft). */
    public boolean fourByThree = false;
    /** Multiplies the game's 0.0025 rad/pixel mouse sensitivity (Minecraft's slider also applies). */
    public double sensitivity = 1.0;
    public boolean useMinecraftFov = false;
    public double fov = 75;
    /** -1 = choose the starter kit by hand; 0 shotgun, 1 nail driver, 2 revolver. */
    public int autoStarter = -1;
    public boolean showFps = false;

    private static Path file() {
        return FabricLoader.getInstance().getConfigDir().resolve("falloutforecast.json");
    }

    public static FfConfig load() {
        FfConfig c = new FfConfig();
        try {
            Path f = file();
            if (Files.exists(f)) {
                Map<String, Object> j = Json.parseObject(Files.readString(f, StandardCharsets.UTF_8));
                c.endpoint = Json.str(j, "endpoint", c.endpoint);
                c.binary = Json.bool(j, "binary", c.binary);
                c.joinCode = Json.str(j, "join_code", c.joinCode);
                c.name = Json.str(j, "name", c.name);
                c.color = Json.integer(j, "color", c.color);
                c.skin = Json.integer(j, "skin", c.skin);
                for (Object o : Json.list(j, "unlocked_colors")) c.unlockedColors.add(((Number) o).intValue());
                c.retro = Json.bool(j, "retro", c.retro);
                c.fourByThree = Json.bool(j, "four_by_three", c.fourByThree);
                c.sensitivity = Json.num(j, "sensitivity", c.sensitivity);
                c.useMinecraftFov = Json.bool(j, "use_minecraft_fov", c.useMinecraftFov);
                c.fov = Json.num(j, "fov", c.fov);
                c.autoStarter = Json.integer(j, "auto_starter", c.autoStarter);
                c.showFps = Json.bool(j, "show_fps", c.showFps);
            }
        } catch (Exception e) {
            FalloutForecastClient.LOG.warn("Could not read falloutforecast.json: {}", e.toString());
        }
        return c;
    }

    public void save() {
        Map<String, Object> j = new LinkedHashMap<>();
        j.put("endpoint", endpoint);
        j.put("binary", binary);
        j.put("join_code", joinCode);
        j.put("name", name);
        j.put("color", (long) color);
        j.put("skin", (long) skin);
        List<Object> cols = new ArrayList<>();
        for (int c : unlockedColors) cols.add((long) c);
        j.put("unlocked_colors", cols);
        j.put("retro", retro);
        j.put("four_by_three", fourByThree);
        j.put("sensitivity", sensitivity);
        j.put("use_minecraft_fov", useMinecraftFov);
        j.put("fov", fov);
        j.put("auto_starter", (long) autoStarter);
        j.put("show_fps", showFps);
        try {
            Files.writeString(file(), Json.write(j), StandardCharsets.UTF_8);
        } catch (Exception e) {
            FalloutForecastClient.LOG.warn("Could not save falloutforecast.json: {}", e.toString());
        }
    }
}
