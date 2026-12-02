package dev.falloutforecast.mc.client.render;

import dev.falloutforecast.mc.core.game.Run;
import dev.falloutforecast.mc.core.json.Json;
import dev.falloutforecast.mc.core.net.V;

import java.util.Map;

/**
 * Per-frame lighting/fog/sky values: the map's {@code environment} block (sky, ambient, sun, fog curves,
 * per-weather-phase tables) blended by the run's storm intensity and phase, plus lightning flashes.
 */
public final class Environment {
    public float[] skyTop = {0.1f, 0.1f, 0.2f}, skyHorizon = {0.8f, 0.4f, 0.4f}, ground = {0.1f, 0.1f, 0.15f}, groundHorizon = {0.4f, 0.25f, 0.3f};
    public float skyCurve = 0.12f, skyEnergy = 1;
    public float[] ambient = {0.5f, 0.45f, 0.55f};
    public float[] sunDir = {0.765f, -0.469f, -0.441f};
    public float[] sunColor = {1f, 0.7f, 0.5f};
    public float[] fogColor = {0.4f, 0.38f, 0.5f}, fogSrgb = {0.4f, 0.38f, 0.5f};
    public float fogBegin = 200, fogEnd = 260, fogMax = 1;
    public float[] rainColor = {0.42f, 0.92f, 0.36f, 0.42f};
    public float flash;
    public boolean acid;
    public float exposure = 1;

    public void update(Map<String, Object> env, Run run, float lightningFlash) {
        if (env == null || env.isEmpty()) return;
        Map<String, Object> sky = Json.obj(env, "sky");
        skyTop = rgb(Json.str(sky, "sky_top_color", "#1c1638"));
        skyHorizon = rgb(Json.str(sky, "sky_horizon_color", "#d9586b"));
        ground = rgb(Json.str(sky, "ground_bottom_color", "#1a1426"));
        groundHorizon = rgb(Json.str(sky, "ground_horizon_color", "#6b3a55"));
        skyCurve = (float) Json.num(sky, "sky_curve", 0.12);
        Map<String, Object> amb = Json.obj(env, "ambient");
        float[] ambC = lin(rgb(Json.str(amb, "color", "#9e80a8")));
        Map<String, Object> sun = Json.obj(env, "sun");
        float[] sunC = lin(rgb(Json.str(sun, "color", "#ffa885")));
        float[] dir = Json.floats(sun.get("direction"));
        if (dir.length == 3) sunDir = dir;
        exposure = (float) Json.num(Json.obj(env, "tonemap"), "exposure", 1);

        Map<String, Object> phases = Json.obj(env, "phases");
        double intensity = run != null ? run.intensity : 0;
        int phase = run != null ? run.phase : 0;
        acid = run != null && run.wave >= 5 && phase == 3;
        // keyframes by intensity: calm 0, drizzle .3, downpour .7, acid_storm 1.0; clearing uses its own table
        Map<String, Object> a, b;
        double t;
        if (phase == 4 && intensity < 0.3) {
            a = Json.obj(phases, "clearing");
            b = a;
            t = 0;
        } else if (intensity <= 0.3) {
            a = Json.obj(phases, "calm");
            b = Json.obj(phases, "drizzle");
            t = intensity / 0.3;
        } else if (intensity <= 0.7) {
            a = Json.obj(phases, "drizzle");
            b = Json.obj(phases, "downpour");
            t = (intensity - 0.3) / 0.4;
        } else {
            a = Json.obj(phases, "downpour");
            b = Json.obj(phases, acid ? "acid_storm" : "downpour");
            t = (intensity - 0.7) / 0.3;
        }
        float ft = (float) Math.max(0, Math.min(1, t));
        fogBegin = lerp(a, b, "fog_depth_begin_gles2", 200, ft);
        fogEnd = lerp(a, b, "fog_depth_end_gles2", 260, ft);
        fogColor = mix(rgb(Json.str(a, "fog_color", "#6b6185")), rgb(Json.str(b, "fog_color", "#6b6185")), ft);
        skyEnergy = lerp(a, b, "sky_energy", 1, ft);
        float ambE = lerp(a, b, "ambient_energy", 0.9, ft);
        float sunE = lerp(a, b, "sun_energy", 1.1, ft);
        V.Color rc = V.Color.hex(Json.str(b, "rain_color", "#6beb5c6b"));
        rainColor = new float[] {(float) rc.r(), (float) rc.g(), (float) rc.b(), (float) Math.max(0.25, rc.a())};
        Map<String, Object> flashCfg = Json.obj(env, "lightning_flash");
        flash = lightningFlash;
        float ambBoost = (float) Json.num(flashCfg, "ambient_boost", 0.4) * flash;
        float sunBoost = (float) Json.num(flashCfg, "sun_boost", 0.5) * flash;
        ambient = scale(ambC, ambE + ambBoost);
        sunColor = scale(sunC, sunE + sunBoost);
        skyEnergy += (float) Json.num(flashCfg, "sky_boost", 0.85) * flash;
        fogMax = fogEnd >= 255 ? 0.0f : 1.0f;
        fogSrgb = fogColor;
        fogColor = lin(fogColor);
    }

    private static float lerp(Map<String, Object> a, Map<String, Object> b, String key, double def, float t) {
        double x = Json.num(a, key, def), y = Json.num(b, key, def);
        return (float) (x + (y - x) * t);
    }

    static float[] rgb(String hex) {
        V.Color c = V.Color.hex(hex);
        return new float[] {(float) c.r(), (float) c.g(), (float) c.b()};
    }

    static float[] lin(float[] c) {
        return new float[] {(float) Math.pow(c[0], 2.2), (float) Math.pow(c[1], 2.2), (float) Math.pow(c[2], 2.2)};
    }

    static float[] scale(float[] c, float k) {
        return new float[] {c[0] * k, c[1] * k, c[2] * k};
    }

    static float[] mix(float[] a, float[] b, float t) {
        return new float[] {a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t, a[2] + (b[2] - a[2]) * t};
    }
}
