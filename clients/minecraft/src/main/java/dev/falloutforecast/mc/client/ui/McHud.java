package dev.falloutforecast.mc.client.ui;

import dev.falloutforecast.mc.client.FfSession;
import dev.falloutforecast.mc.client.render.Gl;
import dev.falloutforecast.mc.client.render.SceneRenderer;
import dev.falloutforecast.mc.core.data.GameData;
import dev.falloutforecast.mc.core.data.MapData;
import dev.falloutforecast.mc.core.game.ClientGame;
import dev.falloutforecast.mc.core.game.Ents;
import dev.falloutforecast.mc.core.game.Run;
import dev.falloutforecast.mc.core.math.Vec3;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.List;

/**
 * The run HUD drawn with Minecraft's own GUI sprites and font: hotbar (5 slots + frag/dome pouches as
 * off-hand slots), hearts for health, armor icons for the hazmat suit, the XP bar as the storm clock with the
 * wave as the level, boss bars for the forecast and for Cloudburst / Cumulus, a scoreboard sidebar for the
 * squad and mutations, action-bar prompts, titles and chat.
 */
public final class McHud {
    private static ResourceLocation mc(String path) {
        return ResourceLocation.withDefaultNamespace(path);
    }

    private static final ResourceLocation HOTBAR = mc("hud/hotbar"), SELECTION = mc("hud/hotbar_selection"),
            OFFHAND = mc("hud/hotbar_offhand_left"), CROSSHAIR = mc("hud/crosshair"),
            HEART_BG = mc("hud/heart/container"), HEART_BG_BLINK = mc("hud/heart/container_blinking"),
            HEART_FULL = mc("hud/heart/full"), HEART_HALF = mc("hud/heart/half"),
            HEART_POISON_FULL = mc("hud/heart/poisoned_full"), HEART_POISON_HALF = mc("hud/heart/poisoned_half"),
            HEART_WITHER_FULL = mc("hud/heart/withered_full"), HEART_WITHER_HALF = mc("hud/heart/withered_half"),
            ARMOR_FULL = mc("hud/armor_full"), ARMOR_HALF = mc("hud/armor_half"), ARMOR_EMPTY = mc("hud/armor_empty"),
            AIR = mc("hud/air"), AIR_POP = mc("hud/air_bursting"),
            XP_BG = mc("hud/experience_bar_background"), XP = mc("hud/experience_bar_progress");

    private final FfSession s;
    private double phaseTotal = 1;
    private int lastPhase = -1, lastWave = -1;
    private double heldNameTimer;
    private String lastHeld = "";

    public McHud(FfSession s) {
        this.s = s;
    }

    public static ResourceLocation itemIcon(String id) {
        return ResourceLocation.fromNamespaceAndPath("falloutforecast", "textures/items/" + id + ".png");
    }

    private static ResourceLocation bossBg(String color) {
        return mc("boss_bar/" + color + "_background");
    }

    private static ResourceLocation bossFg(String color) {
        return mc("boss_bar/" + color + "_progress");
    }

    public void draw(GuiGraphics g, int width, int height, double dt) {
        ClientGame game = s.game;
        Run run = game.run;
        if (run == null) return;
        Font font = Minecraft.getInstance().font;
        GameData data = game.data;
        Ents.Player self = run.self();
        double gs = Minecraft.getInstance().getWindow().getGuiScale();

        worldMarkers(g, font, run, game, gs);
        bossBars(g, font, run, data, width);
        sidebar(g, font, run, game, width, height);

        if (self == null) return;
        int cx = width / 2, hb = height - 22;
        // ---- states that replace the normal HUD
        switch (self.state) {
            case "downed" -> {
                g.fillGradient(0, 0, width, height, 0x40500000, 0x90803030);
                title(g, font, Component.literal("You're downed!"), Component.literal(
                        game.roster.size() > 1 ? "Hold on — a teammate can revive you (" + (int) Math.ceil(self.bleed) + "s)"
                                : "Hold [Interact] to revive yourself (" + (int) Math.ceil(self.bleed) + "s)"), width, height);
            }
            case "turned" -> title(g, font, Component.literal("Turned").withStyle(ChatFormatting.DARK_GREEN),
                    Component.literal("Hunt your squad until Clearing"), width, height);
            case "out" -> title(g, font, Component.literal("Out").withStyle(ChatFormatting.GRAY),
                    Component.literal("You come back at Clearing"), width, height);
            default -> {}
        }
        // ---- crosshair + hit marker
        if ("ok".equals(self.state) || "turned".equals(self.state)) {
            g.blitSprite(CROSSHAIR, cx - 7, height / 2 - 7, 15, 15);
            if (run.hitMarker > 0) {
                int c = run.hitMarkerKill > 0 ? 0xFF5555 : run.hitMarkerCrit > 0 ? 0xFFAA00 : 0xFFFFFF;
                c = ((int) (run.hitMarker * 255) << 24) | c;
                for (int i = 5; i <= 8; i++) {
                    int y = height / 2;
                    g.fill(cx - i, y - i, cx - i + 1, y - i + 1, c);
                    g.fill(cx + i, y - i, cx + i + 1, y - i + 1, c);
                    g.fill(cx - i, y + i, cx - i + 1, y + i + 1, c);
                    g.fill(cx + i, y + i, cx + i + 1, y + i + 1, c);
                }
            }
            for (double[] h : run.hurtFrom) {
                double rel = h[0] - run.me.yaw;
                int px = cx + (int) Math.round(-Math.sin(rel) * 30), py = height / 2 + (int) Math.round(-Math.cos(rel) * 30);
                g.fill(px - 2, py - 2, px + 2, py + 2, ((int) (h[1] * 220) << 24) | 0xFF3030);
            }
        }
        // ---- hotbar: 5 slots
        int hx = cx - 51; // 5 slots = 101 px wide + 1 px cap
        g.blitSprite(HOTBAR, 182, 22, 0, 0, hx, hb, 101, 22);
        g.blitSprite(HOTBAR, 182, 22, 181, 0, hx + 101, hb, 1, 22);
        for (int i = 0; i < 5; i++) {
            Ents.Item it = run.slots[i];
            int sx = hx + 3 + i * 20, sy = hb + 3;
            if (it != null) slotItem(g, font, it, data, run, sx, sy, i == run.slot && run.pouch.isEmpty());
        }
        if (run.pouch.isEmpty()) g.blitSprite(SELECTION, hx - 1 + run.slot * 20, hb - 1, 24, 23);
        // ---- pouches as off-hand slots: frag, shield dome
        String[] pouch = {"frag", "shield_dome"};
        int[] counts = {run.frags, run.shieldDomes};
        for (int i = 0; i < 2; i++) {
            int ox = hx - 29 - (1 - i) * 26 - 4, oy = hb - 1;
            g.blitSprite(OFFHAND, ox, oy, 29, 24);
            g.blit(itemIcon(pouch[i]), ox + 3, oy + 4, 16, 16, 0, 0, 64, 64, 64, 64);
            String n = String.valueOf(counts[i]);
            g.drawString(font, n, ox + 20 - font.width(n), oy + 13, counts[i] > 0 ? 0xFFFFFF : 0xFF5555, true);
            if (pouch[i].equals(run.pouch)) g.blitSprite(SELECTION, ox + 1, oy, 24, 23);
        }
        // ---- XP bar = storm clock, level = wave
        if (run.phase != lastPhase || run.wave != lastWave) {
            phaseTotal = Math.max(1, run.phaseTimeLeft);
            lastPhase = run.phase;
            lastWave = run.wave;
        }
        phaseTotal = Math.max(phaseTotal, run.phaseTimeLeft);
        int xpX = cx - 91, xpY = height - 29;
        g.blitSprite(XP_BG, xpX, xpY, 182, 5);
        int fill = (int) Math.round(182 * Math.max(0, Math.min(1, run.phaseTimeLeft / phaseTotal)));
        if (fill > 0) g.blitSprite(XP, 182, 5, 0, 0, xpX, xpY, fill, 5);
        String lvl = String.valueOf(run.wave);
        int lx = cx - font.width(lvl) / 2, ly = height - 35;
        g.drawString(font, lvl, lx + 1, ly, 0x000000, false);
        g.drawString(font, lvl, lx - 1, ly, 0x000000, false);
        g.drawString(font, lvl, lx, ly + 1, 0x000000, false);
        g.drawString(font, lvl, lx, ly - 1, 0x000000, false);
        g.drawString(font, lvl, lx, ly, 0x80FF20, false);
        // ---- hearts (health) and armor (hazmat suit), vanilla positions
        int left = cx - 91, heartsY = height - 39;
        int hearts = (int) Math.ceil(Math.max(self.maxHp, 1) / 10.0);
        int halfs = (int) Math.ceil(Math.max(0, self.hp) / 5.0);
        boolean blink = run.hurtFlash > 0.3 && ((int) (s.clock * 8)) % 2 == 0;
        boolean exposedNow = run.raining() && (!run.me.sheltered || run.me.inPuddle);
        int rows = (hearts + 9) / 10;
        for (int i = hearts - 1; i >= 0; i--) {
            int row = i / 10, col = i % 10;
            int x = left + col * 8, y = heartsY - row * 10;
            if (self.hp <= 20 && "ok".equals(self.state)) y += (int) (Math.sin(s.clock * 30 + i) * 1.5);
            g.blitSprite(blink ? HEART_BG_BLINK : HEART_BG, x, y, 9, 9);
            boolean full = i * 2 + 1 < halfs, half = i * 2 + 1 == halfs;
            ResourceLocation f = "turned".equals(self.state) ? HEART_WITHER_FULL : self.suit <= 0 && exposedNow ? HEART_POISON_FULL : HEART_FULL;
            ResourceLocation h = "turned".equals(self.state) ? HEART_WITHER_HALF : self.suit <= 0 && exposedNow ? HEART_POISON_HALF : HEART_HALF;
            if (full) g.blitSprite(f, x, y, 9, 9);
            else if (half) g.blitSprite(h, x, y, 9, 9);
        }
        int armorY = heartsY - rows * 10;
        int suitHalfs = (int) Math.ceil(Math.max(0, self.suit) / 5.0);
        for (int i = 0; i < 10; i++) {
            int x = left + i * 8;
            ResourceLocation a = i * 2 + 1 < suitHalfs ? ARMOR_FULL : i * 2 + 1 == suitHalfs ? ARMOR_HALF : ARMOR_EMPTY;
            g.blitSprite(a, x, armorY, 9, 9);
        }
        // ---- right side (hunger row): rain exposure as air bubbles + status text
        int right = cx + 91;
        if (run.raining()) {
            int bubbles = run.me.inPuddle ? 0 : !run.me.sheltered ? (int) Math.ceil(Math.max(0, self.suit) / 10.0) : 10;
            for (int i = 0; i < 10; i++) {
                int x = right - i * 8 - 9;
                if (i < bubbles) g.blitSprite(AIR, x, heartsY, 9, 9);
                else if (i == bubbles && exposedNow) g.blitSprite(AIR_POP, x, heartsY, 9, 9);
            }
        }
        String status;
        int statusCol;
        if (!run.raining()) {
            status = "Dry";
            statusCol = 0xAAAAAA;
        } else if (run.me.inPuddle) {
            status = "In a puddle!";
            statusCol = 0x55FF55;
        } else if (run.me.sheltered) {
            status = "Sheltered";
            statusCol = 0x55FFFF;
        } else {
            status = "Exposed to acid rain";
            statusCol = ((int) (s.clock * 3)) % 2 == 0 ? 0xFF5555 : 0xFFAA00;
        }
        if (run.hasTarp) status += run.me.tarpRaised ? " · Tarp up" : " · Tarp [T]";
        g.drawString(font, status, right - font.width(status), heartsY - 10, statusCol, true);
        // ---- held item name + ammo (vanilla "selected item" tooltip position)
        heldLine(g, font, run, data, cx, height, dt);
        // ---- action bar: interaction prompt
        if (!game.interactPrompt.isEmpty()) {
            Component p = Component.literal(prettyPrompt(game.interactPrompt)).withStyle(ChatFormatting.YELLOW);
            int w = font.width(p);
            g.drawString(font, p, cx - w / 2, height - 72, 0xFFFFFF, true);
            if (game.interactProgress > 0) {
                g.fill(cx - 40, height - 62, cx + 40, height - 60, 0x80000000);
                g.fill(cx - 40, height - 62, cx - 40 + (int) (80 * game.interactProgress), height - 60, 0xFF55FFFF);
            }
        }
        // ---- titles (server banners)
        if (!s.banners.isEmpty()) {
            FfSession.Banner b = s.banners.get(s.banners.size() - 1);
            title(g, font, Component.literal(b.text()).withStyle(st -> st.withColor(b.color() & 0xFFFFFF)), null, width, height);
        }
        if (run.paused) {
            title(g, font, Component.literal("Squad paused").withStyle(ChatFormatting.GOLD),
                    Component.literal((run.pausedBy.isEmpty() ? "" : "by " + run.pausedBy + " · ") + "Esc → Unpause Squad"), width, height);
        }
        chat(g, font, game, height);
        pickupFeed(g, font, width, height);
    }

    /** Small right-aligned lines in the bottom-right corner, newest at the bottom, fading out. */
    private void pickupFeed(GuiGraphics g, Font font, int width, int height) {
        int y = height - 12;
        for (int i = s.notices.size() - 1; i >= 0; i--) {
            FfSession.Notice n = s.notices.get(i);
            double left = n.until() - s.clock;
            int alpha = (int) (255 * Math.max(0, Math.min(1, left / 0.6)));
            if (alpha < 8) continue;
            String line = n.count() > 1 ? n.text() + " ×" + n.count() : n.text();
            int w = font.width(line);
            g.fill(width - w - 6, y - 2, width - 2, y + 9, (alpha / 3) << 24);
            g.drawString(font, line, width - w - 4, y, (alpha << 24) | n.color(), true);
            y -= 12;
        }
    }

    private static String prettyPrompt(String upper) {
        // "HOLD [E] REVIVE SAM" → "Hold [E] revive SAM"-ish sentence case for the Minecraft font
        if (upper.isEmpty()) return upper;
        String low = upper.toLowerCase();
        return Character.toUpperCase(low.charAt(0)) + low.substring(1).replace("[e]", "[E]");
    }

    private void slotItem(GuiGraphics g, Font font, Ents.Item it, GameData data, Run run, int x, int y, boolean held) {
        g.blit(itemIcon(it.id()), x, y, 16, 16, 0, 0, 64, 64, 64, 64);
        GameData.Item def = data.item(it.id());
        if (def != null && def.isGun() && def.weapon() != null && def.weapon().magSize() > 0) {
            // magazine as a durability bar
            double frac = Math.max(0, Math.min(1, it.count() / (double) def.weapon().magSize()));
            int w = (int) Math.round(13 * frac);
            int col = 0xFF000000 | hsvToRgb((float) (frac / 3.0), 1f, 1f);
            g.fill(x + 2, y + 13, x + 15, y + 15, 0xFF000000);
            g.fill(x + 2, y + 13, x + 2 + w, y + 14, col);
            if (held && run.reloadLeft > 0 && run.reloadTotal > 0) {
                int h = (int) Math.round(16 * run.reloadLeft / run.reloadTotal);
                g.fill(x, y + 16 - h, x + 16, y + 16, 0x7FFFFFFF);
            }
        } else if (it.count() > 1) {
            String n = String.valueOf(it.count());
            g.drawString(font, n, x + 17 - font.width(n), y + 9, 0xFFFFFF, true);
        }
        if (it.tier() > 0) g.fill(x, y, x + 2, y + 2, it.tier() == 1 ? 0xFF55FFFF : 0xFFFF55FF);
    }

    private static int hsvToRgb(float h, float s, float v) {
        return net.minecraft.util.Mth.hsvToRgb(h, s, v) & 0xFFFFFF;
    }

    private void heldLine(GuiGraphics g, Font font, Run run, GameData data, int cx, int height, double dt) {
        String key;
        Component line;
        if (!run.pouch.isEmpty()) {
            key = "pouch:" + run.pouch;
            line = Component.literal(data.itemName(run.pouch) + " ready — Fire to throw").withStyle(ChatFormatting.YELLOW);
        } else {
            Ents.Item held = run.held();
            if (held == null) return;
            key = held.id() + held.tier();
            GameData.Item def = data.item(held.id());
            ChatFormatting tierCol = held.tier() == 2 ? ChatFormatting.LIGHT_PURPLE : held.tier() == 1 ? ChatFormatting.AQUA : ChatFormatting.WHITE;
            String name = (held.tier() > 0 ? LobbyScreen.title(held.tierName()) + " " : "") + data.itemName(held.id());
            String ammo = "";
            if (def != null && def.isGun()) {
                if (run.jamLeft > 0) ammo = " · Jammed! [R]";
                else if (run.reloadLeft > 0) ammo = " · Reloading…";
                else ammo = " · " + held.count() + " / " + run.reserveFor(data, held);
            }
            line = Component.literal(name).withStyle(tierCol).append(Component.literal(ammo).withStyle(
                    run.jamLeft > 0 || (def != null && def.isGun() && held.count() == 0) ? ChatFormatting.RED : ChatFormatting.GRAY));
        }
        if (!key.equals(lastHeld)) {
            lastHeld = key;
            heldNameTimer = 4;
        }
        heldNameTimer -= dt;
        boolean always = run.reloadLeft > 0 || run.jamLeft > 0 || !run.pouch.isEmpty();
        if (heldNameTimer <= 0 && !always) return;
        int alpha = always ? 255 : (int) Math.min(255, heldNameTimer * 255);
        if (alpha < 8) return;
        int w = font.width(line);
        g.drawString(font, line, cx - w / 2, height - 59, (alpha << 24) | 0xFFFFFF, true);
    }

    private void bossBars(GuiGraphics g, Font font, Run run, GameData data, int width) {
        int cx = width / 2, y = 12;
        // forecast bar (like a raid bar)
        String mod = run.waveModifier(data);
        String phase = phaseName(run);
        String label = "Wave " + run.wave + (mod.isEmpty() ? "" : " · " + LobbyScreen.title(mod)) + " · " + phase + " " + clock(run.phaseTimeLeft);
        double frac;
        String color;
        if (run.progTotal > 0 && (run.phase == 2 || run.phase == 3)) {
            label += " · Infected " + run.progLeft + "/" + run.progTotal;
            frac = run.progLeft / (double) run.progTotal;
            color = run.wave >= 5 && run.phase == 3 ? "green" : "red";
        } else {
            frac = Math.max(0, Math.min(1, run.phaseTimeLeft / Math.max(1, phaseTotal)));
            color = run.phase == 0 ? "blue" : run.phase == 4 ? "white" : "yellow";
            if (run.readyNeeded > 0 && (run.phase == 0 || run.phase == 4)) label += " · Ready " + run.readyCount + "/" + run.readyNeeded + " [H]";
        }
        if (run.score > 0) label += " · Score " + run.score;
        bar(g, font, cx, y, label, frac, color);
        y += 19;
        if (run.boss != null && run.boss.alive) {
            bar(g, font, cx, y, run.boss.sacs > 0 ? "Cumulus · " + run.boss.sacs + " sacs" : "Cumulus · Core exposed", run.boss.sacs > 0 ? run.boss.sacs / 3.0 : 0.15, "green");
        } else if (run.minibossHp > 0 && run.minibossMax > 0) {
            bar(g, font, cx, y, "Cloudburst", run.minibossHp / run.minibossMax, "pink");
        }
    }

    private void bar(GuiGraphics g, Font font, int cx, int y, String label, double frac, String color) {
        int x = cx - 91;
        g.blitSprite(bossBg(color), 182, 5, 0, 0, x, y, 182, 5);
        int w = (int) Math.round(182 * Math.max(0, Math.min(1, frac)));
        if (w > 0) g.blitSprite(bossFg(color), 182, 5, 0, 0, x, y, w, 5);
        g.drawString(font, label, cx - font.width(label) / 2, y - 9, 0xFFFFFF, true);
    }

    private static String phaseName(Run run) {
        return LobbyScreen.title(run.phaseName());
    }

    private static String clock(double secs) {
        int t = (int) Math.ceil(Math.max(0, secs));
        return String.format("%d:%02d", t / 60, t % 60);
    }

    /** Scoreboard-style sidebar: squad health, decon charges, scrap, active mutations. */
    private void sidebar(GuiGraphics g, Font font, Run run, ClientGame game, int width, int height) {
        List<String[]> rows = new ArrayList<>();
        for (Ents.Player p : run.players.values()) {
            String st = switch (p.state) {
                case "downed" -> "§cDOWN";
                case "turned" -> "§2TURNED";
                case "out" -> "§8OUT";
                default -> "§c" + (int) Math.ceil(p.hp);
            };
            rows.add(new String[] {(p.local ? "§e" : "§f") + p.name, st});
        }
        rows.add(new String[] {"§bDecon charges", "§c" + run.deconCharges});
        rows.add(new String[] {"§6Scrap", "§c" + run.scrap});
        for (String m : run.playerMutations) rows.add(new String[] {"§a" + LobbyScreen.title(game.data.mutationName(m)), ""});
        for (String m : run.enemyMutations) rows.add(new String[] {"§c" + LobbyScreen.title(game.data.mutationName(m)), "§c!"});
        String title = "§e§lFallout Forecast";
        int w = font.width(title); // Font.width understands § codes, including bold
        for (String[] r : rows) w = Math.max(w, font.width(r[0]) + font.width(" " + r[1]) + 6);
        int lh = 9;
        int h = rows.size() * lh;
        int x1 = width - 3, x0 = x1 - w - 4;
        int y0 = height / 2 - h / 2;
        g.fill(x0, y0 - lh - 1, x1, y0 - 1, 0x66000000);
        g.fill(x0, y0 - 1, x1, y0 + h, 0x4C000000);
        g.drawString(font, title, x0 + (x1 - x0) / 2 - font.width(title) / 2, y0 - lh, 0xFFFFFF, false);
        for (int i = 0; i < rows.size(); i++) {
            int yy = y0 + i * lh;
            g.drawString(font, rows.get(i)[0], x0 + 2, yy, 0xFFFFFF, false);
            String v = rows.get(i)[1];
            g.drawString(font, v, x1 - 1 - font.width(v), yy, 0xFFFFFF, false);
        }
    }

    private static String strip(String s) {
        return s.replaceAll("§.", "");
    }

    private void worldMarkers(GuiGraphics g, Font font, Run run, ClientGame game, double gs) {
        SceneRenderer scene = s.scene;
        // squad nameplates (vanilla-style dark backing)
        for (Ents.Player p : run.players.values()) {
            if (p.local || "out".equals(p.state)) continue;
            double[] q = gui(scene, p.pos.add(0, 2.15, 0), gs);
            if (q == null) continue;
            String name = p.name + ("downed".equals(p.state) ? " (downed)" : "turned".equals(p.state) ? " (turned)" : "");
            int w = font.width(name);
            int x = (int) q[0] - w / 2, y = (int) q[1];
            g.fill(x - 1, y - 1, x + w + 1, y + 9, 0x40000000);
            g.drawString(font, name, x, y, "downed".equals(p.state) ? 0xFF5555 : "turned".equals(p.state) ? 0x55FF55 : 0xFFFFFF, false);
        }
        // pings
        for (Ents.Ping p : run.pings) {
            Vec3 at = p.pos;
            if ("enemy".equals(p.kind)) {
                Ents.Enemy e = run.enemies.get(p.enemyId);
                if (e != null) at = e.pos;
            }
            double[] q = gui(scene, at.add(0, 1.3, 0), gs);
            if (q == null) continue;
            int col = switch (p.kind) {
                case "enemy", "danger" -> 0xFF5555;
                case "revive" -> 0xFF55FF;
                case "shelter" -> 0x55FFFF;
                case "go" -> 0x55FF55;
                default -> 0xFFFF55;
            };
            int a = (int) (255 * Math.max(0, Math.min(1, (p.life - p.age))));
            if (a < 8) continue;
            Ents.RosterEntry who = game.roster.get(p.peer);
            String txt = "◆ " + LobbyScreen.title(p.kind) + " " + (int) Math.round(run.me.pos.distance(at)) + "m";
            int x = (int) q[0], y = (int) q[1];
            g.drawCenteredString(font, txt, x, y, (a << 24) | col);
            if (who != null) g.drawCenteredString(font, who.name, x, y - 10, (a << 24) | 0xAAAAAA);
        }
        // damage numbers
        for (Ents.DamageNumber d : run.damageNumbers) {
            double[] q = gui(scene, d.pos.add(0, 1.4 + d.age * 0.8, 0), gs);
            if (q == null) continue;
            int a = (int) (255 * (1 - d.age / d.life));
            if (a < 8) continue;
            int col = d.killed ? 0xFF5555 : d.critical ? 0xFFAA00 : 0xFFFFFF;
            g.drawCenteredString(font, String.valueOf(d.damage), (int) q[0], (int) q[1], (a << 24) | col);
        }
        // nearby decon showers when the suit is low
        Ents.Player self = run.self();
        if (self != null && self.suit < 40 && run.deconCharges > 0) {
            for (MapData.Decon d : run.map.decon) {
                double[] q = gui(scene, d.interactPos().add(0, 1.6, 0), gs);
                if (q != null) g.drawCenteredString(font, "Decon " + (int) run.me.pos.distance(d.pos()) + "m", (int) q[0], (int) q[1], 0x55FFFF);
            }
        }
    }

    private static double[] gui(SceneRenderer scene, Vec3 p, double gs) {
        double[] w = scene.project(p);
        if (w == null) return null;
        double x = w[0], y = w[1];
        if (x < scene.rectX || x > scene.rectX + scene.rectW || y < Gl.windowHeight() - scene.rectY - scene.rectH || y > Gl.windowHeight() - scene.rectY) return null;
        return new double[] {x / gs, y / gs};
    }

    /** Vanilla /title layout: big title at scale 4, subtitle at scale 2. */
    /**
     * Banner text in the style of vanilla /title, but smaller and above the crosshair so it never covers what
     * the player is aiming at: 2× title (shrunk to fit the width) with a 1× subtitle under it.
     */
    static void title(GuiGraphics g, Font font, Component title, Component subtitle, int width, int height) {
        int top = height / 2 - 52;
        float scale = Math.min(2f, (width - 20) / (float) Math.max(1, font.width(title)));
        g.pose().pushPose();
        g.pose().translate(width / 2f, top, 0);
        g.pose().scale(scale, scale, 1f);
        g.drawString(font, title, -font.width(title) / 2, 0, 0xFFFFFF, true);
        g.pose().popPose();
        if (subtitle != null) {
            g.drawString(font, subtitle, width / 2 - font.width(subtitle) / 2, top + (int) (9 * scale) + 4, 0xFFFFFF, true);
        }
    }

    private void chat(GuiGraphics g, Font font, ClientGame game, int height) {
        List<Ents.ChatLine> log = game.chat;
        int y = height - 48;
        int shown = 0;
        for (int i = log.size() - 1; i >= 0 && shown < 8; i--) {
            Ents.ChatLine l = log.get(i);
            double age = game.clock - l.time();
            if (age > 10) break;
            int a = (int) (255 * Math.min(1, (10 - age)));
            String txt = "<" + l.sender() + "> " + l.text();
            y -= 9;
            g.fill(2, y, 2 + Math.max(160, font.width(txt) + 4), y + 9, (a / 2 << 24));
            g.drawString(font, txt, 4, y + 1, (a << 24) | 0xFFFFFF, false);
            shown++;
        }
    }
}
