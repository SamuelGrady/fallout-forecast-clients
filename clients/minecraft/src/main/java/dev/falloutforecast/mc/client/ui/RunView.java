package dev.falloutforecast.mc.client.ui;

import dev.falloutforecast.mc.client.FfSession;
import dev.falloutforecast.mc.core.data.GameData;
import dev.falloutforecast.mc.core.game.Ents;
import dev.falloutforecast.mc.core.game.Run;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

/** Draws the live run (3D scene + HUD) behind any screen; shared by the run screen and its menus. */
public final class RunView {
    private RunView() {}

    /** Returns false if there is nothing 3D to show yet (map still loading). */
    public static boolean draw(FfSession s, GuiGraphics g, int width, int height, boolean hud) {
        Run run = s.game.run;
        Minecraft mc = Minecraft.getInstance();
        if (run == null || !s.scene.mapReady(run.mapId)) {
            g.fill(0, 0, width, height, 0xFF000000);
            String map = run != null ? run.mapId : s.game.pendingMap;
            GameData.MapInfo info = map == null ? null : s.game.data.maps.get(map);
            String name = info != null ? LobbyScreen.title(info.name()) : "the district";
            g.drawCenteredString(mc.font, Component.literal("Tuning in to " + name + "…").withStyle(ChatFormatting.GOLD), width / 2, height / 2 - 10, 0xFFFFFF);
            if (info != null) g.drawCenteredString(mc.font, Component.literal(info.blurb()).withStyle(ChatFormatting.GRAY), width / 2, height / 2 + 4, 0xFFFFFF);
            return false;
        }
        Ents.Player self = run.self();
        s.scene.aim += ((run.me.aiming ? 1 : 0) - s.scene.aim) * (1 - Math.exp(-12 * s.dt));
        double downGlitch = self != null && "downed".equals(self.state) ? 0.25 : 0;
        s.scene.glitch = Math.min(1, s.glitch + downGlitch + run.lightningFlash * 0.4);
        s.scene.shake = s.shake;
        s.scene.retro = s.cfg.retro;
        s.scene.widescreen = !s.cfg.fourByThree;
        s.scene.mcFov = s.cfg.useMinecraftFov ? mc.options.fov().get() : s.cfg.fov;
        g.flush();
        s.scene.render(s.game, s.dt);
        // letterbox bars for 4:3 framing
        double gs = mc.getWindow().getGuiScale();
        int x0 = (int) Math.floor(s.scene.rectX / gs), x1 = (int) Math.ceil((s.scene.rectX + s.scene.rectW) / gs);
        if (x0 > 0) {
            g.fill(0, 0, x0, height, 0xFF000000);
            g.fill(x1, 0, width, height, 0xFF000000);
        }
        int yTop = height - (int) Math.ceil((s.scene.rectY + s.scene.rectH) / gs);
        if (yTop > 0) {
            g.fill(0, 0, width, yTop, 0xFF000000);
            g.fill(0, height - yTop, width, height, 0xFF000000);
        }
        if (hud) s.hud().draw(g, width, height, s.dt);
        // Flush the batched HUD text and clear depth (as vanilla does before drawing a screen), so a menu's
        // dimming and buttons draw over the HUD instead of shadowed text poking through them.
        g.flush();
        com.mojang.blaze3d.systems.RenderSystem.clear(org.lwjgl.opengl.GL11.GL_DEPTH_BUFFER_BIT, Minecraft.ON_OSX);
        return true;
    }
}
