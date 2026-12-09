package com.killcounter.network;

import com.killcounter.client.ClientStatus;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

/** Пакет сервер -> клиент: короткая надпись про захват для правого угла экрана. */
public record StatusPacket(String text, int rgb, int percent) {

    public static void encode(StatusPacket p, FriendlyByteBuf buf) {
        buf.writeUtf(p.text(), 120);
        buf.writeInt(p.rgb());
        buf.writeByte(p.percent());
    }

    public static StatusPacket decode(FriendlyByteBuf buf) {
        String text = buf.readUtf(120);
        int rgb = buf.readInt();
        int percent = buf.readByte();
        return new StatusPacket(text, rgb, percent);
    }

    public static void handle(StatusPacket p, Supplier<NetworkEvent.Context> ctx) {
        ctx.get().enqueueWork(() ->
                DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> ClientStatus.set(p)));
        ctx.get().setPacketHandled(true);
    }
}
