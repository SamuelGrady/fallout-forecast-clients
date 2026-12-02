package dev.falloutforecast.mc.client.ui;

import dev.falloutforecast.mc.client.FfSession;
import dev.falloutforecast.mc.core.data.GameData;
import dev.falloutforecast.mc.core.game.Ents;
import dev.falloutforecast.mc.core.game.Run;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;

import java.util.Map;

/** Loadout (Tab): select, reorder and drop the five slots; reserves and pouches. */
public final class LoadoutScreen extends FfScreen {
    public LoadoutScreen(FfSession s) {
        super(s, Component.literal("Loadout"));
    }

    @Override public FfSession.Kind kind() {
        return FfSession.Kind.OTHER;
    }

    @Override public FfSession.Kind home() {
        return FfSession.Kind.RUN;
    }

    @Override public void renderBackground(GuiGraphics g, int mx, int my, float pt) {
        RunView.draw(s, g, width, height, false);
        renderTransparentBackground(g);
    }

    private int rowY(int i) {
        return height / 2 - 64 + i * 24;
    }

    @Override protected void init() {
        int cx = center();
        for (int i = 0; i < 5; i++) {
            int slot = i, y = rowY(i);
            addRenderableWidget(Button.builder(Component.literal("Hold"), b -> s.game.selectSlot(slot)).bounds(cx + 20, y, 44, 20).build());
            addRenderableWidget(Button.builder(Component.literal("▲"), b -> s.game.swapSlots(slot, slot - 1)).bounds(cx + 66, y, 20, 20).build()).active = i > 0;
            addRenderableWidget(Button.builder(Component.literal("▼"), b -> s.game.swapSlots(slot, slot + 1)).bounds(cx + 88, y, 20, 20).build()).active = i < 4;
            addRenderableWidget(Button.builder(Component.literal("Drop"), b -> s.game.dropSlot(slot)).bounds(cx + 110, y, 44, 20).build());
        }
        addRenderableWidget(Button.builder(Component.translatable("gui.done"), b -> onClose()).bounds(cx - 100, rowY(5) + 30, 200, 20).build());
    }

    @Override public boolean keyPressed(int key, int scan, int mods) {
        if (dev.falloutforecast.mc.client.Binds.matches("loadout", key)) {
            onClose();
            return true;
        }
        return super.keyPressed(key, scan, mods);
    }

    @Override public void onClose() {
        minecraft.setScreen(new RunScreen(s));
    }

    @Override protected void renderForeground(GuiGraphics g, int mx, int my, float pt) {
        Run run = s.game.run;
        if (run == null) return;
        GameData data = s.game.data;
        int cx = center();
        g.drawCenteredString(font, title, cx, rowY(0) - 22, 0xFFFFFF);
        for (int i = 0; i < 5; i++) {
            int y = rowY(i);
            Ents.Item it = run.slots[i];
            int x = cx - 156;
            g.fill(x, y, x + 20, y + 20, 0x80000000);
            if (i == run.slot && run.pouch.isEmpty()) g.renderOutline(x - 1, y - 1, 22, 22, 0xFFFFFFFF);
            g.drawString(font, String.valueOf(i + 1), x - 8, y + 6, 0xAAAAAA);
            if (it == null) {
                g.drawString(font, Component.literal("Empty").withStyle(ChatFormatting.DARK_GRAY), x + 26, y + 6, 0xFFFFFF);
                continue;
            }
            g.blit(McHud.itemIcon(it.id()), x + 2, y + 2, 16, 16, 0, 0, 64, 64, 64, 64);
            GameData.Item def = data.item(it.id());
            ChatFormatting col = it.tier() == 2 ? ChatFormatting.LIGHT_PURPLE : it.tier() == 1 ? ChatFormatting.AQUA : ChatFormatting.WHITE;
            String name = (it.tier() > 0 ? LobbyScreen.title(it.tierName()) + " " : "") + data.itemName(it.id());
            g.drawString(font, Component.literal(name).withStyle(col), x + 26, y + 2, 0xFFFFFF);
            String sub = def != null && def.isGun() ? it.count() + " loaded · " + run.reserveFor(data, it) + " reserve" : "x" + it.count();
            if (def != null && def.cursed()) sub += " · Cursed";
            g.drawString(font, Component.literal(sub).withStyle(ChatFormatting.GRAY), x + 26, y + 11, 0xFFFFFF);
        }
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, Integer> e : run.stash.entrySet()) sb.append(LobbyScreen.title(e.getKey())).append(' ').append(e.getValue()).append("   ");
        g.drawCenteredString(font, Component.literal(sb.toString().trim()).withStyle(ChatFormatting.GOLD), cx, rowY(5) + 2, 0xFFFFFF);
        g.drawCenteredString(font, "Frags " + run.frags + "   Shield domes " + run.shieldDomes + "   Scrap " + run.scrap, cx, rowY(5) + 14, 0xFFFFFF);
    }
}
