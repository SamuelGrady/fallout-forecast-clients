package dev.falloutforecast.mc.core.game;

import dev.falloutforecast.mc.core.math.Vec3;
import dev.falloutforecast.mc.core.net.V;

/** One-shot presentation events the game emits for the platform layer (audio, banners, screen effects). */
public sealed interface GameEvent {
    /** Play a cue from {@code audio/sound_map.json}. {@code at == null} means non-spatial. */
    record Sound(String cue, Vec3 at, double volume, double pitch) implements GameEvent {
        public static Sound ui(String cue) { return new Sound(cue, null, 1, 1); }
        public static Sound at(String cue, Vec3 at) { return new Sound(cue, at, 1, 1); }
    }

    record Banner(String text, V.Color color, double seconds) implements GameEvent {}

    /** Short toast in the corner (feats, unlocks, reveals). */
    record Toast(String text, V.Color color) implements GameEvent {}

    /** One small line in the pickup feed (scrap and supply pickups, pouch full, jams): frequent and minor. */
    record Notice(String text, V.Color color) implements GameEvent {}

    /** Camera shake / VHS glitch. */
    record Shake(double amount) implements GameEvent {}

    record Glitch(double amount) implements GameEvent {}

    record Flash(double amount) implements GameEvent {}

    /** Status line for menus (connection errors etc.). */
    record Status(String text) implements GameEvent {}
}
