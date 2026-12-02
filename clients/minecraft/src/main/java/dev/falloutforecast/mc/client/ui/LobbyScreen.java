package dev.falloutforecast.mc.client.ui;

import dev.falloutforecast.mc.client.FfSession;
import dev.falloutforecast.mc.core.data.GameData;
import dev.falloutforecast.mc.core.game.ClientGame;
import dev.falloutforecast.mc.core.game.Ents;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.TextColor;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.List;

/** Squad lobby: roster, map vote, suit, starter kit, ready / force start and lobby chat. */
public final class LobbyScreen extends FfScreen {
    private final List<Button> mapButtons = new ArrayList<>();
    private final List<String> mapIds = new ArrayList<>();
    private Button ready;
    private EditBox chat;

    public LobbyScreen(FfSession s) {
        super(s, Component.literal("Squad Lobby"));
    }

    @Override public FfSession.Kind kind() {
        return FfSession.Kind.LOBBY;
    }

    private int left() {
        return center() - 155;
    }

    @Override protected void init() {
        ClientGame game = s.game;
        GameData data = game.data;
        int lx = left(), rx = center() + 5, top = 28;
        // map vote (right column)
        mapButtons.clear();
        mapIds.clear();
        List<String[]> maps = new ArrayList<>(game.maps);
        maps.add(new String[] {"random", "Random"});
        int y = top + 12;
        for (String[] m : maps) {
            String id = m[0];
            Button b = addRenderableWidget(Button.builder(Component.literal(m[1]), btn -> game.lobbyVote(id)).bounds(rx, y, 150, 20).build());
            mapButtons.add(b);
            mapIds.add(id);
            y += 22;
        }
        // suit + kit (left column under the roster)
        int cy = top + 98;
        List<Integer> colors = new ArrayList<>();
        for (GameData.Cosmetic c : data.colors) colors.add(c.index());
        if (colors.isEmpty()) colors.add(0);
        addRenderableWidget(CycleButton.<Integer>builder(i -> colorName(data, i))
                .withValues(colors).withInitialValue(colors.contains(s.cfg.color) ? s.cfg.color : colors.get(0))
                .displayOnlyValue().create(lx, cy, 74, 20, Component.literal("Suit"), (b, v) -> {
                    s.cfg.color = v;
                    game.setCosmetic(s.cfg.color, s.cfg.skin);
                    s.cfg.save();
                }));
        List<Integer> skins = new ArrayList<>();
        for (int i = 0; i < Math.max(1, data.skins.size()); i++) skins.add(i);
        addRenderableWidget(CycleButton.<Integer>builder(i -> Component.literal(data.skins.isEmpty() ? "Standard" : title(data.skins.get(i))))
                .withValues(skins).withInitialValue(Math.floorMod(s.cfg.skin, skins.size()))
                .displayOnlyValue().create(lx + 76, cy, 74, 20, Component.literal("Skin"), (b, v) -> {
                    s.cfg.skin = v;
                    game.setCosmetic(s.cfg.color, s.cfg.skin);
                    s.cfg.save();
                }));
        addRenderableWidget(CycleButton.<Integer>builder(LobbyScreen::kitName).withValues(-1, 0, 1, 2)
                .withInitialValue(s.cfg.autoStarter)
                .create(lx, cy + 22, 150, 20, Component.literal("Kit"), (b, v) -> {
                    s.cfg.autoStarter = v;
                    game.autoStarter = v;
                    s.cfg.save();
                }));
        // ready / force start
        ready = addRenderableWidget(Button.builder(Component.literal("Ready"), b -> game.lobbyReady(!game.myReady()))
                .bounds(rx, y + 2, 74, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Force Start"), b -> game.lobbyForceStart()).bounds(rx + 76, y + 2, 74, 20).build());
        // chat
        int chatY = height - 48;
        chat = new EditBox(font, lx, chatY, 254, 20, Component.literal("Chat"));
        chat.setMaxLength(100);
        chat.setHint(Component.literal("Say something to the squad…").withStyle(ChatFormatting.DARK_GRAY));
        addRenderableWidget(chat);
        addRenderableWidget(Button.builder(Component.literal("Send"), b -> sendChat()).bounds(lx + 256, chatY, 54, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Settings…"), b -> minecraft.setScreen(new SettingsScreen(s, this, kind())))
                .bounds(center() - 155, height - 24, 150, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Leave Squad"), b -> onClose()).bounds(center() + 5, height - 24, 150, 20).build());
    }

    static Component kitName(int v) {
        return Component.literal(switch (v) {
            case 0 -> "Pump Shotgun";
            case 1 -> "Nail Driver";
            case 2 -> "Service Revolver";
            default -> "Choose in run";
        });
    }

    static Component colorName(GameData data, int index) {
        for (GameData.Cosmetic c : data.colors) {
            if (c.index() == index) {
                int rgb = Integer.parseInt(c.hex().substring(1, 7), 16);
                return Component.literal(title(c.name())).withStyle(st -> st.withColor(TextColor.fromRgb(rgb)));
            }
        }
        return Component.literal("Suit " + index);
    }

    static String title(String upper) {
        StringBuilder sb = new StringBuilder();
        for (String w : upper.toLowerCase().split("[ _]")) {
            if (w.isEmpty()) continue;
            if (sb.length() > 0) sb.append(' ');
            sb.append(Character.toUpperCase(w.charAt(0))).append(w.substring(1));
        }
        return sb.toString();
    }

    private void sendChat() {
        s.game.chat(chat.getValue());
        chat.setValue("");
    }

    @Override public boolean keyPressed(int key, int scan, int mods) {
        if ((key == 257 || key == 335) && chat.isFocused()) {
            sendChat();
            return true;
        }
        return super.keyPressed(key, scan, mods);
    }

    @Override public void onClose() {
        s.leave();
    }

    @Override protected void renderForeground(GuiGraphics g, int mx, int my, float pt) {
        ClientGame game = s.game;
        GameData data = game.data;
        int lx = left(), rx = center() + 5, top = 28;
        g.drawCenteredString(font, Component.literal("Squad Lobby").withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD), center(), 8, 0xFFFFFF);
        // roster
        g.drawString(font, "Squad", lx, top, 0xA0A0A0);
        g.fill(lx, top + 11, lx + 150, top + 95, 0x80000000);
        int i = 0;
        for (Ents.RosterEntry r : game.roster.values()) {
            int yy = top + 14 + i * 20;
            int col = 0xFF000000 | Integer.parseInt(suitHex(data, r.color).substring(1, 7), 16);
            g.fill(lx + 4, yy, lx + 14, yy + 10, col);
            g.drawString(font, r.name + (r.id == game.you ? " (you)" : ""), lx + 18, yy + 1, r.id == game.you ? 0xFFFF55 : 0xFFFFFF);
            g.drawString(font, r.ready ? "Ready" : "Not ready", lx + 18, yy + 10, r.ready ? 0x55FF55 : 0x808080);
            i++;
        }
        for (; i < 4; i++) g.drawString(font, Component.literal("Open slot").withStyle(ChatFormatting.DARK_GRAY), lx + 18, top + 15 + i * 20, 0xFFFFFF);
        // map vote labels
        g.drawString(font, "Vote a district", rx, top, 0xA0A0A0);
        for (int k = 0; k < mapButtons.size(); k++) {
            String id = mapIds.get(k);
            int votes = game.voteCounts.getOrDefault(id, 0);
            String name = id.equals("random") ? "Random" : mapName(game, id);
            String label = (k < 3 && !id.equals("random") ? "CH 0" + (k + 1) + " · " : "") + name + (votes > 0 ? " (" + votes + ")" : "");
            boolean mine = id.equals(game.myVote);
            mapButtons.get(k).setMessage(mine ? Component.literal("> " + label + " <").withStyle(ChatFormatting.YELLOW) : Component.literal(label));
        }
        // selected map preview
        String preview = !game.myVote.isEmpty() && !"random".equals(game.myVote) ? game.myVote : game.defaultMap;
        if (height >= 320 && (preview.equals("pinecrest") || preview.equals("harbor") || preview.equals("maple_hollow"))) {
            ResourceLocation tex = ResourceLocation.fromNamespaceAndPath("falloutforecast", "textures/ui/" + preview + ".png");
            int py = top + 12 + mapButtons.size() * 22 + 26, pw = 150, ph = Math.min(84, height - py - 56);
            if (ph > 20) {
                int tw = preview.equals("pinecrest") ? 960 : 384, th = preview.equals("pinecrest") ? 720 : 192;
                int rh = Math.min(th, tw * ph / pw); // crop to the preview's aspect, centred vertically
                g.blit(tex, rx, py, pw, ph, 0, (th - rh) / 2f, tw, rh, tw, th);
                g.renderOutline(rx - 1, py - 1, pw + 2, ph + 2, 0xFF000000);
            }
        }
        boolean r = game.myReady();
        ready.setMessage(r ? Component.literal("Ready ✔").withStyle(ChatFormatting.GREEN) : Component.literal("Ready"));
        // chat log
        int chatY = height - 48;
        int lines = Math.max(1, (chatY - (top + 146)) / 10);
        List<Ents.ChatLine> log = game.chat;
        int start = Math.max(0, log.size() - lines);
        for (int c = start, row = 0; c < log.size(); c++, row++) {
            Ents.ChatLine l = log.get(c);
            g.drawString(font, "<" + l.sender() + "> " + l.text(), lx, chatY - 10 * (log.size() - c), 0xFFFFFF);
        }
        if (!game.status.isEmpty()) g.drawCenteredString(font, game.status, center(), 18, 0xFF5555);
    }

    static String suitHex(GameData data, int index) {
        for (GameData.Cosmetic c : data.colors) if (c.index() == index) return c.hex();
        return "#ffffff";
    }

    static String mapName(ClientGame game, String id) {
        GameData.MapInfo info = game.data.maps.get(id);
        if (info != null) return title(info.name());
        for (String[] m : game.maps) if (m[0].equals(id)) return title(m[1]);
        return id;
    }
}
