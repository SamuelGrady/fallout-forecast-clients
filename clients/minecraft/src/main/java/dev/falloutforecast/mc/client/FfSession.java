package dev.falloutforecast.mc.client;

import dev.falloutforecast.mc.client.audio.FfAudio;
import dev.falloutforecast.mc.client.render.SceneRenderer;
import dev.falloutforecast.mc.client.ui.ChoiceScreen;
import dev.falloutforecast.mc.client.ui.ConnectScreen;
import dev.falloutforecast.mc.client.ui.FfScreen;
import dev.falloutforecast.mc.client.ui.LobbyScreen;
import dev.falloutforecast.mc.client.ui.ResultsScreen;
import dev.falloutforecast.mc.client.ui.RunScreen;
import dev.falloutforecast.mc.core.game.ClientGame;
import dev.falloutforecast.mc.core.game.GameEvent;
import dev.falloutforecast.mc.core.game.Run;
import dev.falloutforecast.mc.core.net.Connection;
import dev.falloutforecast.mc.core.sim.LocalPlayer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.toasts.SystemToast;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.TextColor;

import java.util.ArrayList;
import java.util.List;

/**
 * One Fallout Forecast session, shared by all the mod's screens: the connection and game state, the
 * renderer, audio and controls. Screens call {@link #frame} every rendered frame and {@link #route} every tick
 * to move between the connect panel, lobby, run and results as the server drives the session.
 */
public final class FfSession {
    public final FfConfig cfg;
    public final ClientGame game;
    public final SceneRenderer scene;
    public final FfAudio audio = new FfAudio();
    public final Binds binds = new Binds();
    private dev.falloutforecast.mc.client.ui.McHud hud;
    /** Where to return when the player leaves Fallout Forecast. */
    public Screen exitTo;

    private long lastNanos = System.nanoTime();
    public double clock, dt;
    public double glitch, shake;
    public final List<Banner> banners = new ArrayList<>();
    public String loadedMap;

    public record Banner(String text, int color, double until) {}

    /** Pickup-feed line; repeats of the same text merge into one line with a count. */
    public record Notice(String text, int color, int count, double until) {}

    public final List<Notice> notices = new ArrayList<>();

    public FfSession(FfConfig cfg, ClientGame game, SceneRenderer scene) {
        this.cfg = cfg;
        this.game = game;
        this.scene = scene;
    }

    public dev.falloutforecast.mc.client.ui.McHud hud() {
        if (hud == null) hud = new dev.falloutforecast.mc.client.ui.McHud(this);
        return hud;
    }

    // =================================================================== per frame

    /**
     * Advances the session one rendered frame. {@code controls} is non-null only on the run screen while the
     * mouse is captured; every other screen passes null so the avatar stands still.
     */
    public void frame(LocalPlayer.Controls controls) {
        long now = System.nanoTime();
        dt = Math.min(0.1, (now - lastNanos) / 1e9);
        if (dt <= 0) return;
        lastNanos = now;
        clock += dt;
        if (controls == null) {
            game.fireHeld = false;
            game.aimHeld = false;
            game.interactHeld = false;
        }
        game.update(dt, controls);
        drainEvents();
        audio.update(game.run, dt);
        if (game.run != null) Minecraft.getInstance().getMusicManager().stopPlaying();
        glitch = Math.max(0, glitch - dt * 1.5);
        shake = Math.max(0, shake - dt * 2.5);
        banners.removeIf(b -> clock > b.until());
        notices.removeIf(n -> clock > n.until());
        Run run = game.run;
        if (run != null && !run.mapId.equals(loadedMap)) {
            if (loadedMap != null) scene.forget(loadedMap);
            loadedMap = run.mapId;
            scene.prefetch(run.mapId);
        }
    }

    /** Fallback when none of our screens rendered recently (e.g. vanilla Options is open): keep the socket drained. */
    public void tickFallback() {
        if ((System.nanoTime() - lastNanos) / 1e9 > 0.15) frame(null);
    }

    private void drainEvents() {
        Run run = game.run;
        GameEvent e;
        while ((e = game.events.poll()) != null) {
            switch (e) {
                case GameEvent.Sound s -> {
                    if (run != null) audio.play(s, run.me.eye(), run.me.yaw, run.me.pitch);
                    else audio.play(new GameEvent.Sound(s.cue(), null, s.volume(), s.pitch()), null, 0, 0);
                }
                case GameEvent.Banner b -> banners.add(new Banner(b.text(), b.color().argb() | 0xFF000000, clock + Math.max(1.5, b.seconds())));
                case GameEvent.Toast t -> toast(t.text(), t.color().argb());
                case GameEvent.Notice n -> notice(n.text(), n.color().argb());
                case GameEvent.Shake s -> shake = Math.max(shake, s.amount());
                case GameEvent.Glitch gl -> glitch = Math.max(glitch, gl.amount());
                case GameEvent.Flash f -> {}
                case GameEvent.Status st -> {}
            }
        }
    }

    private void notice(String text, int rgb) {
        int count = 1;
        for (int i = 0; i < notices.size(); i++) {
            if (notices.get(i).text().equals(text)) {
                count += notices.remove(i).count();
                break;
            }
        }
        notices.add(new Notice(text, rgb & 0xFFFFFF, count, clock + 3.0));
        while (notices.size() > 4) notices.remove(0);
    }

    /** A vanilla-style toast in the corner, for rare milestones (feats, unlocks, discoveries). */
    public void toast(String text, int rgb) {
        Minecraft mc = Minecraft.getInstance();
        Component title = Component.literal("Fallout Forecast").withStyle(st -> st.withColor(TextColor.fromRgb(0xFFD966)));
        Component msg = Component.literal(text).withStyle(st -> st.withColor(TextColor.fromRgb(rgb & 0xFFFFFF)));
        mc.getToasts().addToast(SystemToast.multiline(mc, new SystemToast.SystemToastId(3000L), title, msg));
    }

    // =================================================================== connection

    public void connect() {
        game.name = cfg.name.isBlank() ? "SURVIVOR" : cfg.name.trim();
        game.color = cfg.color;
        game.skin = cfg.skin;
        game.unlockedColors = new ArrayList<>(cfg.unlockedColors);
        game.autoStarter = cfg.autoStarter;
        game.connect(cfg.endpoint.trim(), cfg.binary ? Connection.Enc.BIN : Connection.Enc.JSON, cfg.joinCode);
    }

    public void leave() {
        game.disconnect();
        audio.stopAll();
        if (loadedMap != null) scene.forget(loadedMap);
        loadedMap = null;
    }

    // =================================================================== routing

    public enum Kind { CONNECT, LOBBY, RUN, STARTER, DRAFT, TAPE, RESULTS, OTHER }

    /** The screen the session needs right now, given the current one (null = keep it). */
    public Screen route(FfScreen current) {
        Kind want = wantedKind();
        // Player-opened menus (settings, pause, loadout, chat) stay up while the session is still where they
        // were opened from; a modal choice or a phase change replaces them.
        if (current.kind() == Kind.OTHER && want == current.home()) return null;
        if (want == current.kind()) return null;
        return switch (want) {
            case CONNECT -> new ConnectScreen(this);
            case LOBBY -> new LobbyScreen(this);
            case RUN -> new RunScreen(this);
            case STARTER -> new ChoiceScreen(this, ChoiceScreen.Mode.STARTER);
            case DRAFT -> new ChoiceScreen(this, ChoiceScreen.Mode.DRAFT);
            case TAPE -> new ChoiceScreen(this, ChoiceScreen.Mode.TAPE);
            case RESULTS -> new ResultsScreen(this);
            default -> null;
        };
    }

    private Kind wantedKind() {
        switch (game.phase) {
            case OFFLINE, CLOSED, CONNECTING, HANDSHAKE -> {
                return Kind.CONNECT;
            }
            case LOBBY -> {
                return Kind.LOBBY;
            }
            case RESULTS -> {
                return Kind.RESULTS;
            }
            default -> {
                Run run = game.run;
                if (run == null) return Kind.LOBBY;
                // Modal choices come first and replace any menu the player opened.
                if (run.confirmed && run.draftOpen) return Kind.DRAFT;
                if (run.confirmed && run.tapeChoice && game.amFirstPeer()) return Kind.TAPE;
                if (run.confirmed && !run.starterChosen && cfg.autoStarter < 0) return Kind.STARTER;
                return Kind.RUN;
            }
        }
    }
}
