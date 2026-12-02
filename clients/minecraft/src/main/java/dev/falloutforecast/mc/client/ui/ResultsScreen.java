package dev.falloutforecast.mc.client.ui;

import dev.falloutforecast.mc.client.FfSession;
import dev.falloutforecast.mc.core.game.ClientGame;
import dev.falloutforecast.mc.core.game.Ents;
import dev.falloutforecast.mc.core.net.V;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;

import java.util.List;
import java.util.Map;

/** End-of-run tape: outcome, waves, endless score, squad mutations and each survivor's stats. */
public final class ResultsScreen extends FfScreen {
    public ResultsScreen(FfSession s) {
        super(s, Component.literal("Results"));
    }

    @Override public FfSession.Kind kind() {
        return FfSession.Kind.RESULTS;
    }

    @Override protected void init() {
        addRenderableWidget(Button.builder(Component.literal("Back to Lobby"), b -> s.game.backToLobby()).bounds(center() - 102, height - 32, 204, 20).build());
    }

    @Override public void onClose() {
        s.game.backToLobby();
    }

    @Override protected void renderForeground(GuiGraphics g, int mx, int my, float pt) {
        ClientGame game = s.game;
        Map<String, Object> r = game.results;
        int cx = center(), y = 24;
        MutableTitle.draw(g, font, game.resultsWon ? Component.literal("Storm Broken!").withStyle(ChatFormatting.GREEN)
                : Component.literal("Signal Lost").withStyle(ChatFormatting.RED), cx, y);
        String map = LobbyScreen.mapName(game, V.asString(r.get("map_id")));
        int secs = V.asInt(r.get("seconds"));
        g.drawCenteredString(font, map + " · Waves survived " + V.asInt(r.get("waves")) + " (reached " + V.asInt(r.get("wave_reached")) + ") · "
                + String.format("%d:%02d", secs / 60, secs % 60), cx, y + 30, 0xFFFFFF);
        if (V.asBool(r.get("endless"))) g.drawCenteredString(font, Component.literal("Endless score " + V.asInt(r.get("endless_score"))).withStyle(ChatFormatting.GOLD), cx, y + 42, 0xFFFFFF);
        List<String> muts = V.asStringList(r.get("squad_mutations"));
        if (!muts.isEmpty()) g.drawCenteredString(font, Component.literal("Mutations: " + String.join(", ", muts)).withStyle(ChatFormatting.GREEN), cx, y + 54, 0xFFFFFF);
        int ty = y + 72, x0 = cx - 160, x1 = cx + 160;
        g.fill(x0, ty, x1, ty + 14 + game.resultRows.size() * 12, 0x80000000);
        int[] cols = {x0 + 4, x0 + 120, x0 + 160, x0 + 205, x0 + 245, x0 + 270};
        String[] head = {"Survivor", "Kills", "Revives", "Turned", "Cursed", "Weapon"};
        for (int i = 0; i < head.length; i++) g.drawString(font, head[i], cols[i], ty + 3, 0xAAAAAA);
        int row = 0;
        for (Ents.ResultRow rr : game.resultRows) {
            int yy = ty + 15 + row * 12;
            g.drawString(font, rr.name(), cols[0], yy, rr.peer() == game.you ? 0xFFFF55 : 0xFFFFFF);
            g.drawString(font, String.valueOf(rr.kills()), cols[1], yy, 0xFFFFFF);
            g.drawString(font, String.valueOf(rr.revives()), cols[2], yy, 0xFFFFFF);
            g.drawString(font, String.valueOf(rr.turned()), cols[3], yy, 0xFFFFFF);
            g.drawString(font, String.valueOf(rr.cursed()), cols[4], yy, 0xFFFFFF);
            g.drawString(font, rr.weapon().isEmpty() ? "-" : game.data.itemName(rr.weapon()), cols[5], yy, 0xFFFFFF);
            row++;
        }
    }

    /** Big centred title at scale 2. */
    static final class MutableTitle {
        static void draw(GuiGraphics g, net.minecraft.client.gui.Font font, Component c, int cx, int y) {
            g.pose().pushPose();
            g.pose().translate(cx, y, 0);
            g.pose().scale(2f, 2f, 2f);
            g.drawString(font, c, -font.width(c) / 2, 0, 0xFFFFFF, true);
            g.pose().popPose();
        }
    }
}
