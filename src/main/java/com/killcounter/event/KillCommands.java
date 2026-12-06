package com.killcounter.event;

import com.killcounter.KillCounterMod;
import com.killcounter.data.KillData;
import com.killcounter.data.KillTeam;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * /kills join flame|ice   — вступить в команду
 * /kills leave            — выйти из команды
 * /kills assign <игрок> flame|ice  — назначить игрока (операторы)
 * /kills top              — счёт в чате
 * /kills reset            — обнулить счёт (операторы)
 */
@Mod.EventBusSubscriber(modid = KillCounterMod.MODID)
public class KillCommands {

    @SubscribeEvent
    public static void onRegister(RegisterCommandsEvent event) {
        LiteralArgumentBuilder<CommandSourceStack> root = Commands.literal("kills");

        root.then(Commands.literal("top").executes(ctx -> top(ctx.getSource())));

        LiteralArgumentBuilder<CommandSourceStack> join = Commands.literal("join");
        for (KillTeam team : KillTeam.values()) {
            join.then(Commands.literal(team.key).executes(ctx ->
                    setTeam(ctx.getSource(), ctx.getSource().getPlayerOrException(), team)));
        }
        root.then(join);

        root.then(Commands.literal("leave").executes(ctx ->
                setTeam(ctx.getSource(), ctx.getSource().getPlayerOrException(), null)));

        LiteralArgumentBuilder<CommandSourceStack> assign = Commands.literal("assign")
                .requires(s -> s.hasPermission(2));
        for (KillTeam team : KillTeam.values()) {
            assign.then(Commands.argument("player", EntityArgument.player())
                    .then(Commands.literal(team.key).executes(ctx ->
                            setTeam(ctx.getSource(), EntityArgument.getPlayer(ctx, "player"), team))));
        }
        root.then(assign);

        root.then(Commands.literal("reset")
                .requires(s -> s.hasPermission(2))
                .executes(ctx -> reset(ctx.getSource())));

        event.getDispatcher().register(root);
    }

    private static int setTeam(CommandSourceStack src, ServerPlayer player, KillTeam team) {
        KillData data = KillData.get(src.getServer());
        String name = player.getGameProfile().getName();
        data.setTeam(player.getUUID(), name, team == null ? -1 : team.ordinal());
        ServerEvents.broadcast(src.getServer(), "");

        Component msg;
        if (team == null) {
            msg = Component.literal(name + " вышел из команды").withStyle(ChatFormatting.GRAY);
        } else {
            msg = Component.literal(name + " вступил в команду ").withStyle(ChatFormatting.YELLOW)
                    .append(Component.literal(team.title).withStyle(team.format, ChatFormatting.BOLD));
        }
        src.getServer().getPlayerList().broadcastSystemMessage(msg, false);
        return 1;
    }

    private static int top(CommandSourceStack src) {
        KillData data = KillData.get(src.getServer());
        int[] tk = data.teamKills();
        KillTeam a = KillTeam.values()[0];
        KillTeam b = KillTeam.values()[1];

        Component score = Component.literal(a.title + " " + tk[0]).withStyle(a.format, ChatFormatting.BOLD)
                .append(Component.literal("  :  ").withStyle(ChatFormatting.GRAY))
                .append(Component.literal(tk[1] + " " + b.title).withStyle(b.format, ChatFormatting.BOLD));
        src.sendSuccess(() -> score, false);

        List<Map.Entry<UUID, KillData.Stat>> list = new ArrayList<>(data.all().entrySet());
        list.sort(Comparator.comparingInt((Map.Entry<UUID, KillData.Stat> e) -> e.getValue().kills).reversed());

        int rank = 1;
        for (Map.Entry<UUID, KillData.Stat> e : list) {
            KillData.Stat s = e.getValue();
            KillTeam t = KillTeam.byId(s.team);
            ChatFormatting color = t != null ? t.format : ChatFormatting.GRAY;
            String line = rank + ". " + s.name + " — " + s.kills + " (смертей: " + s.deaths + ")";
            src.sendSuccess(() -> Component.literal(line).withStyle(color), false);
            rank++;
        }
        return 1;
    }

    private static int reset(CommandSourceStack src) {
        KillData.get(src.getServer()).reset();
        ServerEvents.broadcast(src.getServer(), "");
        src.sendSuccess(() -> Component.literal("Счёт обнулён, команды остались прежними."), true);
        return 1;
    }
}
