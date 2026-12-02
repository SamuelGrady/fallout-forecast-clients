package dev.falloutforecast.mc.client.ui;

import dev.falloutforecast.mc.client.FfSession;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** Fallout Forecast video/input settings, in Minecraft's options-screen style. */
public final class SettingsScreen extends FfScreen {
    private final Screen parent;
    private final FfSession.Kind home;

    public SettingsScreen(FfSession s, Screen parent, FfSession.Kind home) {
        super(s, Component.literal("Fallout Forecast Settings"));
        this.parent = parent;
        this.home = home;
    }

    @Override public FfSession.Kind kind() {
        return FfSession.Kind.OTHER;
    }

    @Override public FfSession.Kind home() {
        return home;
    }

    @Override public void renderBackground(GuiGraphics g, int mx, int my, float pt) {
        if (home == FfSession.Kind.RUN) {
            RunView.draw(s, g, width, height, false);
            renderTransparentBackground(g);
        } else {
            super.renderBackground(g, mx, my, pt);
        }
    }

    @Override protected void init() {
        int cx = center(), y = height / 6;
        addRenderableWidget(CycleButton.onOffBuilder(s.cfg.retro).create(cx - 155, y, 150, 20, Component.literal("VHS / PS1 Look"), (b, v) -> s.cfg.retro = v));
        addRenderableWidget(CycleButton.<Boolean>builder(v -> Component.literal(v ? "4:3 Broadcast" : "Fill Window")).withValues(false, true)
                .withInitialValue(s.cfg.fourByThree).create(cx + 5, y, 150, 20, Component.literal("Framing"), (b, v) -> s.cfg.fourByThree = v));
        addRenderableWidget(CycleButton.onOffBuilder(s.cfg.useMinecraftFov).create(cx - 155, y + 24, 150, 20, Component.literal("Use Minecraft FOV"), (b, v) -> s.cfg.useMinecraftFov = v));
        addRenderableWidget(new Slider(cx + 5, y + 24, "FOV", 60, 110, s.cfg.fov, v -> s.cfg.fov = v, v -> String.valueOf((int) Math.round(v))));
        addRenderableWidget(new Slider(cx - 155, y + 48, "Mouse Sensitivity", 0.2, 3.0, s.cfg.sensitivity, v -> s.cfg.sensitivity = v, v -> String.format("%.0f%%", v * 100)));
        addRenderableWidget(CycleButton.onOffBuilder(s.cfg.showFps).create(cx + 5, y + 48, 150, 20, Component.literal("Show FPS"), (b, v) -> s.cfg.showFps = v));
        addRenderableWidget(Button.builder(Component.literal("Controls…"), b -> minecraft.setScreen(
                new net.minecraft.client.gui.screens.options.controls.KeyBindsScreen(this, minecraft.options))).bounds(cx - 155, y + 72, 150, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Music & Sounds…"), b -> minecraft.setScreen(
                new net.minecraft.client.gui.screens.options.SoundOptionsScreen(this, minecraft.options))).bounds(cx + 5, y + 72, 150, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.done"), b -> onClose()).bounds(cx - 100, height - 27, 200, 20).build());
    }

    @Override public void onClose() {
        s.cfg.save();
        minecraft.setScreen(parent);
    }

    @Override protected void renderForeground(GuiGraphics g, int mx, int my, float pt) {
        g.drawCenteredString(font, title, center(), 15, 0xFFFFFF);
    }

    /** A vanilla slider over [min, max]. */
    static final class Slider extends AbstractSliderButton {
        private final String label;
        private final double min, max;
        private final java.util.function.DoubleConsumer set;
        private final java.util.function.DoubleFunction<String> fmt;

        Slider(int x, int y, String label, double min, double max, double value, java.util.function.DoubleConsumer set,
               java.util.function.DoubleFunction<String> fmt) {
            super(x, y, 150, 20, Component.empty(), (value - min) / (max - min));
            this.label = label;
            this.min = min;
            this.max = max;
            this.set = set;
            this.fmt = fmt;
            updateMessage();
        }

        private double current() {
            return min + (max - min) * value;
        }

        @Override protected void updateMessage() {
            setMessage(Component.literal(label + ": " + fmt.apply(current())));
        }

        @Override protected void applyValue() {
            set.accept(current());
        }
    }
}
