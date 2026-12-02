package dev.falloutforecast.mc.client.ui;

import dev.falloutforecast.mc.client.FfSession;
import dev.falloutforecast.mc.core.game.ClientGame;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;

/** "Fallout Forecast" server screen, laid out like Minecraft's Direct Connect / Edit Server screens. */
public final class ConnectScreen extends FfScreen {
    private EditBox server, code, callsign;
    private Button connect;

    public ConnectScreen(FfSession s) {
        super(s, Component.literal("Fallout Forecast"));
    }

    @Override public FfSession.Kind kind() {
        return FfSession.Kind.CONNECT;
    }

    @Override protected void init() {
        int cx = center(), y = Math.max(40, height / 2 - 92);
        server = new EditBox(font, cx - 100, y + 16, 200, 20, Component.literal("Server"));
        server.setMaxLength(200);
        server.setValue(s.cfg.endpoint);
        server.setHint(Component.literal("wss://host/  ws://host:7780/  tcp://host:7781").withStyle(ChatFormatting.DARK_GRAY));
        addRenderableWidget(server);
        callsign = new EditBox(font, cx - 100, y + 56, 98, 20, Component.literal("Callsign"));
        callsign.setMaxLength(18);
        String name = s.cfg.name.isBlank() ? Minecraft.getInstance().getUser().getName() : s.cfg.name;
        callsign.setValue(name.length() > 18 ? name.substring(0, 18) : name);
        addRenderableWidget(callsign);
        code = new EditBox(font, cx + 2, y + 56, 98, 20, Component.literal("Join code"));
        code.setMaxLength(64);
        code.setValue(s.cfg.joinCode);
        code.setHint(Component.literal("optional").withStyle(ChatFormatting.DARK_GRAY));
        addRenderableWidget(code);
        addRenderableWidget(CycleButton.<Boolean>builder(b -> Component.literal(b ? "Binary" : "JSON"))
                .withValues(true, false).withInitialValue(s.cfg.binary)
                .create(cx - 100, y + 84, 98, 20, Component.literal("Encoding"), (btn, v) -> s.cfg.binary = v));
        addRenderableWidget(Button.builder(Component.literal("Settings…"), b -> minecraft.setScreen(new SettingsScreen(s, this, kind())))
                .bounds(cx + 2, y + 84, 98, 20).build());
        Button drew = Button.builder(Component.literal("Public server"), b -> server.setValue("wss://fallout-open.drew.place/"))
                .bounds(cx - 100, y + 108, 98, 20).build();
        drew.setTooltip(Tooltip.create(Component.literal("wss://fallout-open.drew.place/")));
        addRenderableWidget(drew);
        Button local = Button.builder(Component.literal("Local server"), b -> server.setValue("ws://127.0.0.1:7780/"))
                .bounds(cx + 2, y + 108, 98, 20).build();
        local.setTooltip(Tooltip.create(Component.literal("A dedicated server on this computer (port 7780)")));
        addRenderableWidget(local);
        connect = addRenderableWidget(Button.builder(Component.literal("Join Squad"), b -> join())
                .bounds(cx - 100, y + 140, 98, 20).build());
        Button roam = addRenderableWidget(Button.builder(Component.literal("Free Roam"), b -> freeRoam()).bounds(cx + 2, y + 140, 98, 20).build());
        roam.setTooltip(Tooltip.create(Component.literal("Walk a district offline to learn the shelter spots (no server, no infected)")));
        addRenderableWidget(Button.builder(Component.translatable("gui.back"), b -> onClose()).bounds(cx - 100, y + 164, 200, 20).build());
        setInitialFocus(server);
    }

    private int roamMap;

    private void freeRoam() {
        s.cfg.name = callsign.getValue().trim();
        s.game.name = s.cfg.name.isBlank() ? "SURVIVOR" : s.cfg.name;
        s.game.color = s.cfg.color;
        s.game.skin = s.cfg.skin;
        String[] maps = {"pinecrest", "harbor", "maple_hollow"};
        s.game.startFreeRoam(maps[roamMap++ % maps.length], 2, 0.45);
    }

    private void join() {
        s.cfg.endpoint = server.getValue().trim();
        s.cfg.joinCode = code.getValue();
        s.cfg.name = callsign.getValue().trim();
        s.cfg.save();
        s.connect();
    }

    @Override public boolean keyPressed(int key, int scan, int mods) {
        if ((key == 257 || key == 335) && connect.active) { // Enter
            join();
            return true;
        }
        return super.keyPressed(key, scan, mods);
    }

    @Override public void onClose() {
        if (s.game.phase == ClientGame.Phase.CONNECTING || s.game.phase == ClientGame.Phase.HANDSHAKE) {
            s.leave();
            return;
        }
        s.cfg.save();
        minecraft.setScreen(s.exitTo);
    }

    @Override protected void renderForeground(GuiGraphics g, int mx, int my, float pt) {
        int cx = center(), y = Math.max(40, height / 2 - 92);
        g.drawCenteredString(font, Component.literal("Fallout Forecast").withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD), cx, y - 34, 0xFFFFFF);
        g.drawCenteredString(font, Component.literal("A plague falls with the rain").withStyle(ChatFormatting.GRAY, ChatFormatting.ITALIC), cx, y - 22, 0xFFFFFF);
        g.drawString(font, "Server Address", cx - 100, y + 5, 0xA0A0A0);
        g.drawString(font, "Callsign", cx - 100, y + 45, 0xA0A0A0);
        g.drawString(font, "Join Code", cx + 2, y + 45, 0xA0A0A0);
        ClientGame game = s.game;
        boolean busy = game.phase == ClientGame.Phase.CONNECTING || game.phase == ClientGame.Phase.HANDSHAKE;
        connect.active = !busy && !server.getValue().isBlank();
        connect.setMessage(Component.literal(busy ? "Connecting…" : "Join Squad"));
        String status = game.status;
        if (!status.isEmpty()) {
            int col = game.phase == ClientGame.Phase.CLOSED ? 0xFF5555 : 0xAAAAAA;
            g.drawCenteredString(font, status, cx, y + 190, col);
        }
    }
}
