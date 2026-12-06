package com.killcounter.client;

import com.killcounter.KillCounterMod;
import com.killcounter.data.KillTeam;
import com.killcounter.network.SyncPacket;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.PlayerFaceRenderer;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.resources.DefaultPlayerSkin;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.RegisterGuiOverlaysEvent;
import net.minecraftforge.client.gui.overlay.ForgeGui;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Панель боя в левом верхнем углу: счёт двух команд с полосой перевеса,
 * ниже — топ игроков с головами, цветом команды и анимацией при убийстве.
 */
public class KillHud {

    private static final int W = 156;
    private static final int HEAD = 20;
    private static final int TEAM_H = 42;
    private static final int ROW = 16;
    private static final int FOOT = 15;
    private static final int MAX_ROWS = 5;
    private static final long FLASH_MS = 1300L;

    public static void render(ForgeGui gui, GuiGraphics g, float partialTick, int screenW, int screenH) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.options.renderDebug) return;

        Font font = mc.font;
        long now = System.currentTimeMillis();
        UUID me = mc.player.getUUID();
        List<SyncPacket.Entry> all = ClientKillData.entries;

        // Кого показываем: топ-N, а если мы ниже — добавляем себя отдельной строкой.
        List<SyncPacket.Entry> rows = new ArrayList<>(all.subList(0, Math.min(MAX_ROWS, all.size())));
        SyncPacket.Entry mine = null;
        int myIndex = -1;
        for (int i = 0; i < all.size(); i++) {
            if (all.get(i).id().equals(me)) {
                mine = all.get(i);
                myIndex = i;
                break;
            }
        }
        boolean extra = mine != null && myIndex >= MAX_ROWS;

        int bodyH = rows.isEmpty() ? 18 : rows.size() * ROW + (extra ? ROW + 4 : 0);
        int h = HEAD + 3 + TEAM_H + 3 + bodyH + FOOT;
        int x = 6;
        int y = 6;

        // Тень, фон, акцентная полоса.
        g.fill(x - 1, y - 1, x + W + 1, y + h + 1, 0x55000000);
        g.fillGradient(x, y, x + W, y + h, 0xE81A1A28, 0xE80B0B13);
        g.fillGradient(x, y, x + 2, y + h, 0xFFFFC83C, 0xFFE0451F);

        // Шапка.
        g.fillGradient(x + 2, y, x + W, y + HEAD, 0xFF8E2A1B, 0xFF4A1510);
        g.fill(x + 2, y + HEAD - 1, x + W, y + HEAD, 0x44FFC83C);
        drawSwords(g, x + 8, y + 5);
        g.drawString(font, Component.literal("БИТВА КОМАНД").withStyle(ChatFormatting.BOLD),
                x + 24, y + 6, 0xFFFFE9A8, true);

        // Счёт команд.
        int teamTop = y + HEAD + 3;
        drawTeams(g, font, x, teamTop, now);

        // Игроки.
        int rowY = teamTop + TEAM_H + 3;
        if (rows.isEmpty()) {
            g.drawString(font, "Пока никого нет", x + 10, rowY + 5, 0xFF8A8F98, false);
        }
        for (int i = 0; i < rows.size(); i++) {
            drawRow(g, mc, font, rows.get(i), i + 1, x, rowY + i * ROW, me, now);
        }
        if (extra) {
            int ey = rowY + rows.size() * ROW + 2;
            g.fill(x + 8, ey - 1, x + W - 8, ey, 0x22FFFFFF);
            drawRow(g, mc, font, mine, myIndex + 1, x, ey + 2, me, now);
        }

        // Подвал: свои цифры или подсказка, как вступить в команду.
        int fy = y + h - FOOT;
        g.fill(x + 8, fy, x + W - 8, fy + 1, 0x33FFFFFF);
        if (mine != null && mine.team() >= 0) {
            String text = "Ты: " + mine.kills() + "   Серия: x" + mine.streak();
            int color = mine.streak() >= 3 ? 0xFFFFC83C : 0xFFB8BCC6;
            g.drawString(font, text, x + 10, fy + 4, color, true);
        } else {
            g.drawString(font, "Вступи: /kills join flame", x + 10, fy + 4, 0xFF8A8F98, true);
        }
    }

    /** Два блока с названиями и счётом, под ними полоса, показывающая кто впереди. */
    private static void drawTeams(GuiGraphics g, Font font, int x, int top, long now) {
        int[] sc = ClientKillData.teamKills;
        int left = x + 2;
        int mid = left + (W - 2) / 2;
        int right = x + W;
        int blockH = TEAM_H - 10;

        for (int i = 0; i < 2; i++) {
            KillTeam t = KillTeam.values()[i];
            int l = i == 0 ? left : mid;
            int r = i == 0 ? mid : right;
            int cx = (l + r) / 2;

            // Лёгкая заливка цветом команды.
            g.fillGradient(l, top, r, top + blockH, (0x38 << 24) | t.color, 0x08000000 | t.color);

            // Вспышка при очке команды.
            float tt = 0f;
            long ft = ClientKillData.teamFlash[i];
            if (ft > 0 && now - ft < FLASH_MS) {
                tt = 1f - (now - ft) / (float) FLASH_MS;
                g.fill(l, top, r, top + blockH, ((int) (tt * 110f) << 24) | t.color);
            }

            // Название.
            String title = t.title.toUpperCase(Locale.ROOT);
            g.drawString(font, title, cx - font.width(title) / 2, top + 3, 0xFF000000 | t.color, true);

            // Крупный счёт, при очке "подпрыгивает".
            String s = String.valueOf(sc[i]);
            float scale = 2f * (1f + 0.3f * tt * tt);
            PoseStack pose = g.pose();
            pose.pushPose();
            pose.translate(cx, top + 14, 0);
            pose.scale(scale, scale, 1f);
            pose.translate(-font.width(s) / 2f, 0, 0);
            g.drawString(font, s, 0, 0, 0xFFFFFFFF, true);
            pose.popPose();
        }
        g.fill(mid, top + 3, mid + 1, top + blockH - 3, 0x22FFFFFF);

        // Полоса перевеса.
        int barY = top + TEAM_H - 8;
        int x0 = x + 6;
        int x1 = x + W - 6;
        int total = sc[0] + sc[1];
        float frac = total == 0 ? 0.5f : sc[0] / (float) total;
        int split = x0 + Math.round((x1 - x0) * frac);
        g.fill(x0 - 1, barY - 1, x1 + 1, barY + 5, 0x66000000);
        g.fill(x0, barY, split, barY + 4, 0xFF000000 | KillTeam.values()[0].color);
        g.fill(split, barY, x1, barY + 4, 0xFF000000 | KillTeam.values()[1].color);
        g.fill(split - 1, barY - 1, split + 1, barY + 5, 0xFFFFFFFF);
    }

    private static void drawRow(GuiGraphics g, Minecraft mc, Font font, SyncPacket.Entry e, int rank,
                                int x, int ry, UUID me, long now) {
        boolean isMe = e.id().equals(me);

        // Подсветка своей строки.
        if (isMe) {
            g.fill(x + 4, ry, x + W - 3, ry + ROW - 1, 0x2EFFFFFF);
        }

        // Вспышка при новом убийстве.
        float t = 0f;
        Long ft = ClientKillData.flash.get(e.id());
        if (ft != null) {
            long dt = now - ft;
            if (dt < FLASH_MS) {
                t = 1f - dt / (float) FLASH_MS;
                int alpha = (int) (t * 120f);
                g.fill(x + 4, ry, x + W - 3, ry + ROW - 1, (alpha << 24) | 0xFFC83C);
            }
        }

        // Цветная полоска команды слева.
        KillTeam team = KillTeam.byId(e.team());
        if (team != null) {
            g.fill(x + 3, ry + 1, x + 5, ry + ROW - 2, 0xFF000000 | team.color);
        }

        // Место.
        int rankColor = switch (rank) {
            case 1 -> 0xFFFFD34E;
            case 2 -> 0xFFD2D8E0;
            case 3 -> 0xFFD9884E;
            default -> 0xFF7E838D;
        };
        g.drawString(font, String.valueOf(rank), x + 9, ry + 4, rankColor, true);

        // Голова игрока (онлайн — настоящий скин, иначе стандартный).
        PlayerInfo info = mc.getConnection() != null ? mc.getConnection().getPlayerInfo(e.id()) : null;
        ResourceLocation skin = info != null ? info.getSkinLocation() : DefaultPlayerSkin.getDefaultSkin(e.id());
        PlayerFaceRenderer.draw(g, skin, x + 21, ry + 2, 11);

        // Имя: цвет команды, если игрок онлайн; серый, если нет.
        int nameColor;
        if (info == null) {
            nameColor = 0xFF7E838D;
        } else if (team != null) {
            nameColor = 0xFF000000 | brighten(team.color);
        } else {
            nameColor = isMe ? 0xFFFFFFFF : 0xFFE6E8EC;
        }
        String name = font.plainSubstrByWidth(e.name().isEmpty() ? "???" : e.name(), 70);
        g.drawString(font, name, x + 36, ry + 4, nameColor, true);

        // Число убийств, при вспышке "подпрыгивает".
        String ks = String.valueOf(e.kills());
        int w = font.width(ks);
        float scale = 1f + 0.7f * t * t;
        int countColor = t > 0f ? 0xFFFFE27A : (rank == 1 && e.kills() > 0 ? 0xFFFFD34E : 0xFFFFFFFF);
        PoseStack pose = g.pose();
        pose.pushPose();
        pose.translate(x + W - 7, ry + ROW / 2f - 0.5f, 0);
        pose.scale(scale, scale, 1f);
        pose.translate(-w, -font.lineHeight / 2f, 0);
        g.drawString(font, ks, 0, 0, countColor, true);
        pose.popPose();
    }

    /** Чуть осветляет цвет, чтобы имя читалось на тёмном фоне. */
    private static int brighten(int rgb) {
        int r = Math.min(255, ((rgb >> 16) & 0xFF) + 40);
        int gr = Math.min(255, ((rgb >> 8) & 0xFF) + 40);
        int b = Math.min(255, (rgb & 0xFF) + 40);
        return (r << 16) | (gr << 8) | b;
    }

    /** Маленькие скрещённые мечи, нарисованные пикселями. */
    private static void drawSwords(GuiGraphics g, int x, int y) {
        int blade = 0xFFE8ECF2;
        int guard = 0xFFFFC83C;
        for (int i = 0; i < 9; i++) {
            g.fill(x + i, y + i, x + i + 2, y + i + 1, blade);
            g.fill(x + 8 - i, y + i, x + 10 - i, y + i + 1, blade);
        }
        g.fill(x + 1, y + 6, x + 4, y + 7, guard);
        g.fill(x + 5, y + 6, x + 8, y + 7, guard);
    }

    @Mod.EventBusSubscriber(modid = KillCounterMod.MODID, bus = Mod.EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
    public static class ModBus {
        @SubscribeEvent
        public static void onRegisterOverlays(RegisterGuiOverlaysEvent event) {
            event.registerAboveAll("kill_hud", KillHud::render);
        }
    }

    @Mod.EventBusSubscriber(modid = KillCounterMod.MODID, value = Dist.CLIENT)
    public static class ForgeBus {
        @SubscribeEvent
        public static void onLogout(ClientPlayerNetworkEvent.LoggingOut event) {
            ClientKillData.clear();
        }
    }
}
