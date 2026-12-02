package dev.falloutforecast.mc.client.ui;

import dev.falloutforecast.mc.client.FfSession;
import dev.falloutforecast.mc.core.data.GameData;
import dev.falloutforecast.mc.core.game.Run;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.TextColor;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.List;

/** Modal picks the server waits on: the field-kit starter, the mutation draft, and the endless-tape choice. */
public final class ChoiceScreen extends FfScreen {
    public enum Mode { STARTER, DRAFT, TAPE }

    private static final String[] KITS = {"pump_shotgun", "nail_driver", "service_revolver"};
    private final Mode mode;
    private final List<Button> buttons = new ArrayList<>();
    private double requestedAt = -1;
    private int requested = -1;

    public ChoiceScreen(FfSession s, Mode mode) {
        super(s, Component.literal(switch (mode) {
            case STARTER -> "Choose Your Field Kit";
            case DRAFT -> "Mutation Draft";
            case TAPE -> "Cumulus Is Down";
        }));
        this.mode = mode;
    }

    @Override public FfSession.Kind kind() {
        return switch (mode) {
            case STARTER -> FfSession.Kind.STARTER;
            case DRAFT -> FfSession.Kind.DRAFT;
            case TAPE -> FfSession.Kind.TAPE;
        };
    }

    @Override public void renderBackground(GuiGraphics g, int mx, int my, float pt) {
        RunView.draw(s, g, width, height, true);
        renderTransparentBackground(g);
    }

    @Override protected void init() {
        buttons.clear();
        int cx = center(), y = height / 2 - 10;
        GameData data = s.game.data;
        switch (mode) {
            case STARTER -> {
                for (int i = 0; i < 3; i++) {
                    int idx = i;
                    Button b = addRenderableWidget(Button.builder(Component.literal((i + 1) + ". " + data.itemName(KITS[i])), btn -> pickStarter(idx))
                            .bounds(cx - 155 + i * 105, y + 34, 100, 20).build());
                    b.setTooltip(Tooltip.create(Component.literal("Plus two frag grenades and a shield dome")));
                    buttons.add(b);
                }
            }
            case DRAFT -> {
                Run run = s.game.run;
                List<String> dealt = run != null ? run.draftDealt : List.of();
                for (int i = 0; i < 3 && i < dealt.size(); i++) {
                    int idx = i;
                    String id = dealt.get(i);
                    GameData.Mutation m = data.playerMutations.get(id);
                    Button b = addRenderableWidget(Button.builder(Component.literal(LobbyScreen.title(data.mutationName(id))), btn -> s.game.draftVote(idx))
                            .bounds(cx - 155 + i * 105, y + 34, 100, 20).build());
                    if (m != null) b.setTooltip(Tooltip.create(Component.literal(m.desc())));
                    buttons.add(b);
                }
            }
            case TAPE -> {
                buttons.add(addRenderableWidget(Button.builder(Component.literal("Keep Rolling (Endless)"), b -> s.game.tapeChoice(true))
                        .bounds(cx - 155, y + 34, 150, 20).build()));
                buttons.add(addRenderableWidget(Button.builder(Component.literal("Eject Tape (Victory)"), b -> s.game.tapeChoice(false))
                        .bounds(cx + 5, y + 34, 150, 20).build()));
            }
        }
    }

    private void pickStarter(int i) {
        requested = i;
        requestedAt = s.clock;
        s.game.requestStarter(i);
    }

    @Override public boolean keyPressed(int key, int scan, int mods) {
        int idx = key - 49; // '1'..'3'
        if (idx >= 0 && idx <= 2) {
            switch (mode) {
                case STARTER -> pickStarter(idx);
                case DRAFT -> s.game.draftVote(idx);
                default -> {}
            }
            return true;
        }
        return super.keyPressed(key, scan, mods);
    }

    @Override public boolean shouldCloseOnEsc() {
        return false; // the server is waiting on this choice
    }

    @Override protected void renderForeground(GuiGraphics g, int mx, int my, float pt) {
        int cx = center(), y = height / 2 - 10;
        Run run = s.game.run;
        GameData data = s.game.data;
        g.drawCenteredString(font, title.copy().withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD), cx, y - 40, 0xFFFFFF);
        switch (mode) {
            case STARTER -> {
                g.drawCenteredString(font, Component.literal("Pick your sidearm before the storm hits (1 / 2 / 3)").withStyle(ChatFormatting.GRAY), cx, y - 26, 0xFFFFFF);
                for (int i = 0; i < 3; i++) icon(g, KITS[i], cx - 155 + i * 105 + 50 - 12, y + 6, 24);
                for (int i = 0; i < 3; i++) buttons.get(i).active = requested < 0 || s.clock - requestedAt > 2.0;
                if (requested >= 0) {
                    g.drawCenteredString(font, Component.literal("Requesting " + data.itemName(KITS[requested]) + "…").withStyle(ChatFormatting.GRAY), cx, y + 64, 0xFFFFFF);
                }
            }
            case DRAFT -> {
                if (run != null && !run.draftEnemy.isEmpty()) {
                    GameData.Mutation em = data.enemyMutations.get(run.draftEnemy);
                    g.drawCenteredString(font, Component.literal("Forecast: " + LobbyScreen.title(data.mutationName(run.draftEnemy))
                            + (em != null ? " — " + em.desc() : "")).withStyle(ChatFormatting.RED), cx, y - 26, 0xFFFFFF);
                }
                for (int i = 0; run != null && i < buttons.size(); i++) {
                    String id = run.draftDealt.get(i);
                    GameData.Mutation m = data.playerMutations.get(id);
                    int votes = i < run.draftVotes.size() ? run.draftVotes.get(i) : 0;
                    int bx = cx - 155 + i * 105;
                    if (m != null) {
                        int rgb = Integer.parseInt(m.color().substring(1, 7), 16);
                        g.drawWordWrap(font, Component.literal(m.desc()).withStyle(st -> st.withColor(TextColor.fromRgb(rgb))), bx, y - 6, 100, 0xFFFFFF);
                    }
                    String v = votes + (votes == 1 ? " vote" : " votes") + (run.myDraftVote == i ? " ✔" : "");
                    g.drawCenteredString(font, v, bx + 50, y + 58, run.myDraftVote == i ? 0x55FF55 : 0xAAAAAA);
                }
                g.drawCenteredString(font, Component.literal("Vote with 1 / 2 / 3 — the squad's pick applies to everyone").withStyle(ChatFormatting.GRAY), cx, y + 74, 0xFFFFFF);
            }
            case TAPE -> g.drawCenteredString(font, Component.literal("Keep the tape rolling into endless waves, or eject it and take the win?").withStyle(ChatFormatting.GRAY), cx, y - 20, 0xFFFFFF);
        }
    }

    private void icon(GuiGraphics g, String id, int x, int y, int size) {
        ResourceLocation tex = McHud.itemIcon(id);
        g.blit(tex, x, y, size, size, 0, 0, 64, 64, 64, 64);
    }
}
