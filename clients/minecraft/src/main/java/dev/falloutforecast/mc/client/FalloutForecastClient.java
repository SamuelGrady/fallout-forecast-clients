package dev.falloutforecast.mc.client;

import dev.falloutforecast.mc.client.render.SceneRenderer;
import dev.falloutforecast.mc.client.ui.ConnectScreen;
import dev.falloutforecast.mc.core.data.AssetSource;
import dev.falloutforecast.mc.core.data.GameData;
import dev.falloutforecast.mc.core.game.ClientGame;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen;
import net.minecraft.network.chat.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Fabric entrypoint. Adds a "Fallout Forecast" button to the title and multiplayer screens; the game itself
 * runs in a set of vanilla-style screens ({@link FfSession}) and talks to Fallout Forecast servers over the Open Protocol Full tier.
 */
public final class FalloutForecastClient implements ClientModInitializer {
    public static final Logger LOG = LoggerFactory.getLogger("falloutforecast");
    private static FalloutForecastClient instance;

    public FfConfig config;
    public final AssetSource assets = AssetSource.classpath(FalloutForecastClient.class, "/assets/falloutforecast/ff/");
    private GameData data;
    private SceneRenderer scene;
    private FfSession session;
    private boolean autoOpened;

    public static FalloutForecastClient get() {
        return instance;
    }

    @Override public void onInitializeClient() {
        instance = this;
        config = FfConfig.load();
        Binds.register();
        ScreenEvents.AFTER_INIT.register((client, screen, w, h) -> {
            if (screen instanceof TitleScreen && "connect".equals(System.getProperty("ffmc.open")) && !autoOpened) {
                autoOpened = true;
                client.execute(() -> open(screen));
            }
            if (screen instanceof TitleScreen && "lobby".equals(System.getProperty("ffmc.open")) && !autoOpened) {
                autoOpened = true; // dev: a fake lobby to check the layout
                FfSession s = session();
                s.exitTo = screen;
                s.game.debugLobby();
                client.execute(() -> client.setScreen(new dev.falloutforecast.mc.client.ui.LobbyScreen(s)));
            }
            if (screen instanceof TitleScreen && System.getProperty("ffmc.freeroam") != null && !autoOpened) {
                autoOpened = true;
                FfSession s = session();
                s.exitTo = screen;
                String[] arg = System.getProperty("ffmc.freeroam").split(",");
                s.game.startFreeRoam(arg[0], arg.length > 1 ? Integer.parseInt(arg[1]) : 2, arg.length > 2 ? Double.parseDouble(arg[2]) : 0.45);
                if (arg.length >= 7) { // dev: map,phase,intensity,x,z,yawDeg,pitchDeg
                    var me = s.game.run.me;
                    me.teleport(new dev.falloutforecast.mc.core.math.Vec3(Double.parseDouble(arg[3]), 3, Double.parseDouble(arg[4])), Math.toRadians(Double.parseDouble(arg[5])));
                    me.pitch = Math.toRadians(Double.parseDouble(arg[6]));
                }
                if (Boolean.getBoolean("ffmc.starter")) s.game.run.starterChosen = false; // dev: show the kit picker
                client.execute(() -> client.setScreen(new dev.falloutforecast.mc.client.ui.RunScreen(s)));
            }
            if (screen instanceof TitleScreen) {
                Screens.getButtons(screen).add(Button.builder(Component.translatable("menu.falloutforecast.play"),
                        b -> open(screen)).bounds(w / 2 - 100, h / 4 + 48 - 24, 200, 20).build());
            } else if (screen instanceof JoinMultiplayerScreen) {
                Screens.getButtons(screen).add(Button.builder(Component.translatable("menu.falloutforecast.play"),
                        b -> open(screen)).bounds(6, 6, 110, 20).build());
            }
        });
        // keep the connection drained while a vanilla screen (Options, Controls…) is open over ours
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (session != null && session.game.connected()) session.tickFallback();
        });
        LOG.info("Fallout Forecast client ready (game protocol {})", gameData().gameProtocol);
    }

    private void open(net.minecraft.client.gui.screens.Screen parent) {
        try {
            FfSession s = session();
            s.exitTo = parent;
            Minecraft.getInstance().setScreen(new ConnectScreen(s)); // routes to lobby/run if already connected
        } catch (RuntimeException e) {
            LOG.error("Could not open Fallout Forecast", e);
        }
    }

    public GameData gameData() {
        if (data == null) data = GameData.load(assets);
        return data;
    }

    public ClientGame newGame() {
        return new ClientGame(gameData(), assets);
    }

    /** The session lives as long as the client, so leaving to the title screen and back keeps the squad. */
    public FfSession session() {
        if (session == null) session = new FfSession(config, newGame(), scene());
        return session;
    }

    /** One renderer for the session (GPU resources and model cache survive between runs). */
    public SceneRenderer scene() {
        if (scene == null) scene = new SceneRenderer(assets, gameData());
        return scene;
    }
}
