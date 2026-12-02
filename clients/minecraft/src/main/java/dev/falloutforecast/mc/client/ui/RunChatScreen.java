package dev.falloutforecast.mc.client.ui;

import dev.falloutforecast.mc.client.FfSession;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;

/** In-run squad chat, like Minecraft's chat box. */
public final class RunChatScreen extends FfScreen {
    private EditBox input;

    public RunChatScreen(FfSession s) {
        super(s, Component.literal("Chat"));
    }

    @Override public FfSession.Kind kind() {
        return FfSession.Kind.OTHER;
    }

    @Override public FfSession.Kind home() {
        return FfSession.Kind.RUN;
    }

    @Override public void renderBackground(GuiGraphics g, int mx, int my, float pt) {
        RunView.draw(s, g, width, height, true);
    }

    @Override protected void init() {
        input = new EditBox(font, 4, height - 12, width - 8, 12, Component.literal("Chat"));
        input.setMaxLength(100);
        input.setBordered(false);
        addRenderableWidget(input);
        setInitialFocus(input);
    }

    @Override public void render(GuiGraphics g, int mx, int my, float pt) {
        sessionFrame();
        renderBackground(g, mx, my, pt);
        g.fill(2, height - 14, width - 2, height - 2, 0x80000000);
        input.render(g, mx, my, pt);
    }

    @Override public boolean keyPressed(int key, int scan, int mods) {
        if (key == 257 || key == 335) {
            s.game.chat(input.getValue());
            onClose();
            return true;
        }
        return super.keyPressed(key, scan, mods);
    }

    @Override public void onClose() {
        minecraft.setScreen(new RunScreen(s));
    }
}
