package dev.falloutforecast.mc.client.ui;

import dev.falloutforecast.mc.client.FfSession;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * Base for every Fallout Forecast screen: keeps the session running each frame and follows the server from
 * connect → lobby → run → results by swapping screens on tick. Built from vanilla widgets, so menus look,
 * sound and navigate like Minecraft's own.
 */
public abstract class FfScreen extends Screen {
    protected final FfSession s;

    protected FfScreen(FfSession s, Component title) {
        super(title);
        this.s = s;
    }

    public abstract FfSession.Kind kind();

    /** For player-opened menus: the session state they belong to. */
    public FfSession.Kind home() {
        return kind();
    }

    /** Advance the session (network, simulation, audio). Run screens override to feed gameplay input. */
    protected void sessionFrame() {
        s.frame(null);
    }

    @Override public void render(GuiGraphics g, int mx, int my, float pt) {
        sessionFrame();
        super.render(g, mx, my, pt);
        renderForeground(g, mx, my, pt);
    }

    /** Text and decorations drawn on top of the widgets. */
    protected void renderForeground(GuiGraphics g, int mx, int my, float pt) {}

    @Override public void tick() {
        super.tick();
        Screen next = s.route(this);
        if (next != null) Minecraft.getInstance().setScreen(next);
    }

    @Override public boolean isPauseScreen() {
        return false;
    }

    protected int center() {
        return width / 2;
    }
}
