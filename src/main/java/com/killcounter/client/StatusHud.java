package com.killcounter.client;

import com.killcounter.KillCounterMod;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.RegisterGuiOverlaysEvent;
import net.minecraftforge.client.gui.overlay.ForgeGui;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/**
 * Маленькая надпись про захват в правом верхнем углу экрана
 * («Захват сектора 45%», «Сектор оспаривается» и так далее).
 * Чтобы сделать шрифт ещё меньше или больше — поменяй SCALE.
 */
public class StatusHud {

    private static final float SCALE = 0.75f;

    public static void render(ForgeGui gui, GuiGraphics g, float partialTick, int screenW, int screenH) {
        long left = ClientStatus.until - System.currentTimeMillis();
        String raw = ClientStatus.text;
        if (left <= 0 || raw.isEmpty()) return;

        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.options.hideGui) return;
        Font font = mc.font;

        int pct = ClientStatus.percent;
        String text = pct >= 0 ? raw + " " + pct + "%" : raw;
        int rgb = ClientStatus.rgb;

        // Плавно гаснет в последние 0,4 секунды.
        float fade = Math.min(1f, left / 400f);
        int alpha = Math.max(8, (int) (255 * fade));

        int tw = (int) Math.ceil(font.width(text) * SCALE);
        int w = tw + 12;
        int h = pct >= 0 ? 15 : 11;
        int x = screenW - w - 4;
        int y = 2 + effectsOffset(mc);

        g.fill(x - 1, y - 1, x + w + 1, y + h + 1, ((int) (0x55 * fade) << 24));
        g.fill(x, y, x + w, y + h, ((int) (0xCC * fade) << 24) | 0x0E0E16);
        g.fill(x, y, x + 2, y + h, (alpha << 24) | rgb);

        PoseStack pose = g.pose();
        pose.pushPose();
        pose.translate(x + 6, y + 3, 0);
        pose.scale(SCALE, SCALE, 1f);
        g.drawString(font, text, 0, 0, (alpha << 24) | rgb, true);
        pose.popPose();

        if (pct >= 0) {
            int bx0 = x + 6;
            int bx1 = x + w - 4;
            int by = y + h - 4;
            g.fill(bx0, by, bx1, by + 2, ((int) (0x44 * fade) << 24) | 0xFFFFFF);
            g.fill(bx0, by, bx0 + (bx1 - bx0) * Math.min(100, pct) / 100, by + 2, (alpha << 24) | rgb);
        }
    }

    /** Если у игрока есть эффекты зелий, их иконки занимают правый угол: опускаем надпись ниже. */
    private static int effectsOffset(Minecraft mc) {
        boolean good = false;
        boolean bad = false;
        for (MobEffectInstance e : mc.player.getActiveEffects()) {
            if (e.getEffect().isBeneficial()) {
                good = true;
            } else {
                bad = true;
            }
        }
        return (good ? 26 : 0) + (bad ? 26 : 0);
    }

    @Mod.EventBusSubscriber(modid = KillCounterMod.MODID, bus = Mod.EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
    public static class ModBus {
        @SubscribeEvent
        public static void onRegisterStatusHud(RegisterGuiOverlaysEvent event) {
            event.registerAboveAll("territory_status", StatusHud::render);
        }
    }

    @Mod.EventBusSubscriber(modid = KillCounterMod.MODID, value = Dist.CLIENT)
    public static class ForgeBus {
        @SubscribeEvent
        public static void onStatusHudLogout(ClientPlayerNetworkEvent.LoggingOut event) {
            ClientStatus.clear();
        }
    }
}
