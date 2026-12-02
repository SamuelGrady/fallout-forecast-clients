package dev.falloutforecast.mc.client.audio;

import dev.falloutforecast.mc.core.game.Ents;
import dev.falloutforecast.mc.core.game.GameEvent;
import dev.falloutforecast.mc.core.game.Run;
import dev.falloutforecast.mc.core.math.Vec3;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;

import java.util.HashMap;
import java.util.Map;

/**
 * Plays the game's cues and adaptive score through Minecraft's sound engine (so the vanilla volume
 * sliders apply). Spatial cues are head-relative sources in camera space: +X right, +Y up, -Z forward.
 */
public final class FfAudio {
    public static final String NS = "falloutforecast";

    private final Map<String, Loop> loops = new HashMap<>();
    private double heartbeatTimer, beepTimer;

    private static ResourceLocation id(String cue) {
        return ResourceLocation.fromNamespaceAndPath(NS, cue);
    }

    private static SoundManager sm() {
        return Minecraft.getInstance().getSoundManager();
    }

    private static SoundSource sourceFor(String cue) {
        if (cue.startsWith("gun_") || cue.startsWith("shot_") || cue.startsWith("reload") || cue.endsWith("_reload")
                || cue.startsWith("explosion")) return SoundSource.PLAYERS;
        if (cue.startsWith("ui_") || cue.startsWith("ping_") || cue.startsWith("vcr_") || cue.startsWith("storm_")
                || cue.equals("pickup") || cue.equals("kill_confirm") || cue.equals("headshot") || cue.equals("hit_enemy"))
            return SoundSource.MASTER;
        if (cue.startsWith("step_") || cue.startsWith("splash_") || cue.startsWith("casing_")) return SoundSource.PLAYERS;
        if (cue.equals("thunder") || cue.equals("rain") || cue.equals("downpour") || cue.equals("storm_wind")) return SoundSource.WEATHER;
        return SoundSource.HOSTILE;
    }

    /** Plays one game event. {@code eye/yaw/pitch} describe the camera for spatial cues. */
    public void play(GameEvent.Sound s, Vec3 eye, double yaw, double pitch) {
        String cue = s.cue();
        float vol = (float) Math.max(0, Math.min(2, s.volume()));
        float pitchMul = (float) s.pitch();
        SoundInstance inst;
        if (s.at() == null || eye == null) {
            inst = new SimpleSoundInstance(id(cue), sourceFor(cue), vol, pitchMul, SoundInstance.createUnseededRandom(),
                    false, 0, SoundInstance.Attenuation.NONE, 0, 0, 0, true);
        } else {
            Vec3 local = s.at().sub(eye).rotateY(-yaw);
            // undo pitch: rotate about X by -pitch
            double cp = Math.cos(-pitch), sp = Math.sin(-pitch);
            double y = local.y() * cp - local.z() * sp, z = local.y() * sp + local.z() * cp;
            inst = new SimpleSoundInstance(id(cue), sourceFor(cue), vol, pitchMul, SoundInstance.createUnseededRandom(),
                    false, 0, SoundInstance.Attenuation.LINEAR, local.x(), y, z, true);
        }
        try {
            sm().play(inst);
        } catch (RuntimeException ignored) {
            // a missing cue must never break the frame
        }
    }

    /** Music layers and weather beds (sound.gd): call every frame while a run is up. */
    public void update(Run run, double dt) {
        if (run == null) {
            for (Loop l : loops.values()) l.target = 0;
            return;
        }
        boolean combat = !run.enemies.isEmpty() || run.boss != null;
        boolean boss = run.boss != null && run.boss.alive;
        boolean storm = run.phase == 2 || run.phase == 3;
        loop("forecast_theme", SoundSource.MUSIC).target = boss ? 0 : (combat ? 0.35f : 0.8f);
        loop("forecast_pulse", SoundSource.MUSIC).target = boss ? 0.3f : (combat ? 0.75f : 0.1f);
        loop("forecast_storm", SoundSource.MUSIC).target = boss ? 0.4f : (float) Math.min(0.85, run.intensity * (storm ? 1.0 : 0.4));
        loop("forecast_boss", SoundSource.MUSIC).target = boss ? 0.95f : 0;
        float rain = run.raining() ? (float) Math.min(1, run.intensity * 1.3) : 0;
        loop("rain", SoundSource.WEATHER).target = rain * (run.me.sheltered ? 0.45f : 0.9f);
        loop("storm_wind", SoundSource.WEATHER).target = (float) Math.max(0, run.intensity - 0.3) * 0.8f;
        boolean bait = false;
        for (Ents.Effect e : run.effects.values()) if (e.deployed && "bait_radio".equals(e.id)) bait = true;
        loop("gun_bait_loop", SoundSource.HOSTILE).target = bait ? 0.5f : 0;

        Ents.Player self = run.self();
        if (self != null) {
            heartbeatTimer -= dt;
            if ((self.hp < 30 && "ok".equals(self.state) || "downed".equals(self.state)) && heartbeatTimer <= 0) {
                heartbeatTimer = "downed".equals(self.state) ? 0.7 : 0.9;
                play(GameEvent.Sound.ui("heartbeat"), null, 0, 0);
            }
            beepTimer -= dt;
            boolean exposed = run.raining() && (!run.me.sheltered || run.me.inPuddle);
            if (exposed && self.suit < 35 && "ok".equals(self.state) && beepTimer <= 0) {
                beepTimer = self.suit < 15 ? 0.45 : 1.0;
                play(GameEvent.Sound.ui("suit_beep"), null, 0, 0);
            }
        }
    }

    private Loop loop(String cue, SoundSource src) {
        Loop l = loops.get(cue);
        if (l == null || l.isStopped() || !sm().isActive(l)) {
            l = new Loop(SoundEvent.createVariableRangeEvent(id(cue)), src);
            loops.put(cue, l);
            try {
                sm().play(l);
            } catch (RuntimeException ignored) {
            }
        }
        return l;
    }

    public void stopAll() {
        for (Loop l : loops.values()) {
            try {
                sm().stop(l);
            } catch (RuntimeException ignored) {
            }
        }
        loops.clear();
    }

    /** A looping bed whose volume eases toward {@link #target}. */
    static final class Loop extends AbstractTickableSoundInstance {
        float target;

        Loop(SoundEvent ev, SoundSource src) {
            super(ev, src, SoundInstance.createUnseededRandom());
            this.looping = true;
            this.delay = 0;
            this.volume = 0.0f;
            this.relative = true;
            this.attenuation = SoundInstance.Attenuation.NONE;
            this.x = 0;
            this.y = 0;
            this.z = 0;
        }

        @Override public boolean canStartSilent() {
            return true;
        }

        @Override public void tick() {
            volume += (target - volume) * 0.15f;
            if (Math.abs(target - volume) < 0.002f) volume = target;
        }
    }
}
