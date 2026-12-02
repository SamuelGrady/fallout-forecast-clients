package dev.falloutforecast.mc.client.ui;

import dev.falloutforecast.mc.client.FfSession;
import dev.falloutforecast.mc.core.game.Run;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.network.chat.Component;

/**
 * Esc menu during a run, laid out like Minecraft's Game Menu. Opening it does NOT pause the squad (in a
 * session a pause stops the game for everyone); that is an explicit, clearly labelled toggle.
 */
public final class RunMenuScreen extends FfScreen {
    private Button pause;

    public RunMenuScreen(FfSession s) {
        super(s, Component.literal("Game Menu"));
    }

    @Override public FfSession.Kind kind() {
        return FfSession.Kind.OTHER;
    }

    @Override public FfSession.Kind home() {
        return FfSession.Kind.RUN;
    }

    @Override public void renderBackground(GuiGraphics g, int mx, int my, float pt) {
        RunView.draw(s, g, width, height, true);
        renderTransparentBackground(g);
    }

    @Override protected void init() {
        int cx = center(), y = height / 4 + 8;
        addRenderableWidget(Button.builder(Component.translatable("menu.returnToGame"), b -> onClose()).bounds(cx - 102, y, 204, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Loadout"), b -> minecraft.setScreen(new LoadoutScreen(s))).bounds(cx - 102, y + 24, 98, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Squad Chat"), b -> minecraft.setScreen(new RunChatScreen(s))).bounds(cx + 4, y + 24, 98, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Ping Danger"), b -> {
            s.game.ping("danger");
            onClose();
        }).bounds(cx - 102, y + 48, 98, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Ping Shelter"), b -> {
            s.game.ping("shelter");
            onClose();
        }).bounds(cx + 4, y + 48, 98, 20).build());
        pause = addRenderableWidget(Button.builder(Component.literal("Pause Squad"), b -> s.game.togglePause()).bounds(cx - 102, y + 72, 204, 20).build());
        pause.setTooltip(Tooltip.create(Component.literal("Stops the game for every player on the server until someone unpauses.")));
        addRenderableWidget(Button.builder(Component.literal("Settings…"), b -> minecraft.setScreen(new SettingsScreen(s, this, FfSession.Kind.RUN)))
                .bounds(cx - 102, y + 96, 98, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Controls…"), b -> minecraft.setScreen(
                new net.minecraft.client.gui.screens.options.controls.KeyBindsScreen(this, minecraft.options))).bounds(cx + 4, y + 96, 98, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Leave Squad"), b -> minecraft.setScreen(new ConfirmScreen(yes -> {
            if (yes) {
                // ConfirmScreen is a vanilla screen, so nothing routes away from it on its own: go straight
                // back to the connect menu instead of leaving the dialog up over a dead session.
                s.leave();
                minecraft.setScreen(new ConnectScreen(s));
            } else {
                minecraft.setScreen(this);
            }
        }, Component.literal("Leave the squad?"), Component.literal("You will drop out of the run in progress."))))
                .bounds(cx - 102, y + 120, 204, 20).build());
    }

    @Override public void onClose() {
        minecraft.setScreen(new RunScreen(s));
    }

    @Override protected void renderForeground(GuiGraphics g, int mx, int my, float pt) {
        g.drawCenteredString(font, title, center(), 40, 0xFFFFFF);
        Run run = s.game.run;
        boolean paused = run != null && run.paused;
        pause.setMessage(paused ? Component.literal("Unpause Squad").withStyle(ChatFormatting.GOLD) : Component.literal("Pause Squad"));
        if (paused) g.drawCenteredString(font, Component.literal("The squad is paused" + (run.pausedBy.isEmpty() ? "" : " by " + run.pausedBy)).withStyle(ChatFormatting.GOLD), center(), 54, 0xFFFFFF);
    }
}
