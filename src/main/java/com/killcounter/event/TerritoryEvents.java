package com.killcounter.event;

import com.killcounter.KillCounterMod;
import com.killcounter.data.ChunkKey;
import com.killcounter.data.KillData;
import com.killcounter.data.KillTeam;
import com.killcounter.data.TerritoryData;
import com.killcounter.network.Network;
import com.killcounter.network.ProgressPacket;
import com.killcounter.network.StatusPacket;
import com.killcounter.network.TerritoryPacket;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.server.ServerLifecycleHooks;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Territory War: захват чанков 16x16 в Overworld.
 *
 * Правила:
 * - база команды — чанк с точкой возрождения (кровать или /spawnpoint) её игрока;
 * - захватывать можно только чанк, который граничит со своей территорией;
 * - если в чанке стоят игроки только одной команды, идёт захват (2 минуты);
 * - если в чанке обе команды, захват замирает;
 * - когда все ушли, прогресс сохраняется и продолжится с того же процента;
 * - если защитники стоят в своём чанке, они сбивают прогресс врага;
 * - потерянная база становится нейтральной, пока её чанк не вернут.
 *
 * Короткие надписи («Захват сектора 45%») уходят игроку в правый верхний угол экрана.
 * Чтобы сделать захват быстрее или медленнее — поменяй CAPTURE_SECONDS.
 */
@Mod.EventBusSubscriber(modid = KillCounterMod.MODID)
public class TerritoryEvents {

    /** Сколько секунд длится захват чанка. */
    public static final int CAPTURE_SECONDS = 120;

    private static final int COLOR_WARN = 0xFFE27A;
    private static final int COLOR_INFO = 0xA0A6B0;

    /** Где игрок стоял в прошлую секунду (чтобы подсказку показывать один раз при входе в чанк). */
    private static final Map<UUID, Long> LAST_CHUNK = new HashMap<>();

    @SubscribeEvent
    public static void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
        if (server == null || server.getTickCount() % 20 != 0) return;

        KillData kd = KillData.get(server);
        TerritoryData td = TerritoryData.get(server);

        boolean ownersChanged = false;

        // Базы: чанк с точкой возрождения каждого игрока в команде.
        for (ServerPlayer p : server.getPlayerList().getPlayers()) {
            int t = teamOf(kd, p);
            Long spawnKey = null;
            BlockPos rp = p.getRespawnPosition();
            if (t >= 0 && rp != null && Level.OVERWORLD.equals(p.getRespawnDimension())) {
                spawnKey = ChunkKey.of(rp.getX() >> 4, rp.getZ() >> 4);
            }
            if (td.updateSpawnBase(p.getUUID(), t, spawnKey)) {
                ownersChanged = true;
            }
        }

        // Кто в каком чанке стоит (только живые игроки в командах, в Overworld).
        Map<Long, List<ServerPlayer>> inChunk = new HashMap<>();
        Map<UUID, Long> nowChunk = new HashMap<>();
        for (ServerPlayer p : server.getPlayerList().getPlayers()) {
            if (!p.isAlive() || p.isSpectator()) continue;
            if (!p.level().dimension().equals(Level.OVERWORLD)) continue;
            if (teamOf(kd, p) < 0) continue;
            long key = ChunkKey.of(p.blockPosition().getX() >> 4, p.blockPosition().getZ() >> 4);
            List<ServerPlayer> list = inChunk.get(key);
            if (list == null) {
                list = new ArrayList<>();
                inChunk.put(key, list);
            }
            list.add(p);
            nowChunk.put(p.getUUID(), key);
        }

        boolean progressChanged = false;

        for (Map.Entry<Long, List<ServerPlayer>> e : inChunk.entrySet()) {
            long key = e.getKey();
            List<ServerPlayer> list = e.getValue();

            int[] n = new int[2];
            for (ServerPlayer p : list) {
                int t = teamOf(kd, p);
                if (t >= 0 && t < 2) n[t]++;
            }

            // Обе команды в чанке: захват остановлен.
            if (n[0] > 0 && n[1] > 0) {
                for (ServerPlayer p : list) {
                    status(p, "Сектор оспаривается", COLOR_WARN, -1);
                }
                continue;
            }

            int team = n[0] > 0 ? 0 : 1;
            KillTeam kt = KillTeam.values()[team];
            int owner = td.owner(key);
            TerritoryData.Progress pr = td.progress().get(key);

            // Свой чанк: защитники сбивают захват врага.
            if (owner == team) {
                if (pr != null) {
                    pr.value--;
                    progressChanged = true;
                    if (pr.value <= 0) {
                        td.progress().remove(key);
                        for (ServerPlayer p : list) {
                            status(p, "Захват отбит", kt.color, -1);
                        }
                    } else {
                        for (ServerPlayer p : list) {
                            status(p, "Захват врага", kt.color, percent(pr));
                        }
                    }
                }
                continue;
            }

            // Захватывать можно только то, что граничит со своей территорией.
            if (!td.touches(key, team)) {
                for (ServerPlayer p : list) {
                    Long last = LAST_CHUNK.get(p.getUUID());
                    if (last == null || last.longValue() != key) {
                        if (td.count(team) == 0) {
                            status(p, "Нет базы: нужна точка возрождения", COLOR_INFO, -1);
                        } else {
                            status(p, "Не граничит с вашей территорией", COLOR_INFO, -1);
                        }
                    }
                }
                continue;
            }

            if (pr == null) {
                pr = new TerritoryData.Progress();
                pr.team = team;
                td.progress().put(key, pr);
            }

            if (pr.team != team) {
                // Раньше чанк захватывала другая команда: сначала сбиваем её прогресс.
                pr.value--;
                progressChanged = true;
                if (pr.value <= 0) {
                    pr.team = team;
                    pr.value = 0;
                }
                for (ServerPlayer p : list) {
                    status(p, "Сбиваем чужой захват", kt.color, percent(pr));
                }
                continue;
            }

            pr.value++;
            progressChanged = true;

            if (pr.value >= CAPTURE_SECONDS) {
                td.progress().remove(key);
                td.setOwner(key, team);
                ownersChanged = true;
                for (ServerPlayer p : list) {
                    status(p, "Сектор захвачен", kt.color, 100);
                }
                announceCapture(server, td, key, team, owner);
            } else {
                for (ServerPlayer p : list) {
                    status(p, "Захват сектора", kt.color, percent(pr));
                }
            }
        }

        LAST_CHUNK.clear();
        LAST_CHUNK.putAll(nowChunk);

        if (ownersChanged) {
            sendAll(server);
        }
        if (progressChanged) {
            td.setDirty();
            sendProgress(server);
        }
    }

    @SubscribeEvent
    public static void onLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        MinecraftServer server = player.getServer();
        if (server == null) return;
        TerritoryData td = TerritoryData.get(server);
        Network.CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), buildTerritory(td));
        Network.CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), buildProgress(td));
    }

    /** Отправляет всем игрокам карту владения и баз. */
    public static void sendAll(MinecraftServer server) {
        Network.CHANNEL.send(PacketDistributor.ALL.noArg(), buildTerritory(TerritoryData.get(server)));
    }

    /** Отправляет всем игрокам, какие чанки сейчас захватываются. */
    public static void sendProgress(MinecraftServer server) {
        Network.CHANNEL.send(PacketDistributor.ALL.noArg(), buildProgress(TerritoryData.get(server)));
    }

    private static void announceCapture(MinecraftServer server, TerritoryData td, long key, int team, int prevOwner) {
        KillTeam kt = KillTeam.values()[team];
        int baseTeam = td.base(key);
        if (baseTeam >= 0) {
            KillTeam bt = KillTeam.byId(baseTeam);
            if (bt == null) return;
            if (baseTeam == team) {
                broadcast(server, Component.literal("База «" + bt.title + "» возвращена!")
                        .withStyle(bt.format, ChatFormatting.BOLD));
            } else {
                broadcast(server, Component.literal("База «" + bt.title + "» потеряна — чанк захватил ")
                        .withStyle(ChatFormatting.YELLOW)
                        .append(Component.literal(kt.title).withStyle(kt.format, ChatFormatting.BOLD)));
            }
            return;
        }
        KillTeam prev = KillTeam.byId(prevOwner);
        if (prev != null) {
            broadcast(server, Component.literal(kt.title).withStyle(kt.format, ChatFormatting.BOLD)
                    .append(Component.literal(" отбил чанк у ").withStyle(ChatFormatting.YELLOW))
                    .append(Component.literal(prev.title).withStyle(prev.format, ChatFormatting.BOLD)));
        }
    }

    private static TerritoryPacket buildTerritory(TerritoryData td) {
        int size = td.owners().size();
        long[] keys = new long[size];
        byte[] vals = new byte[size];
        int i = 0;
        for (Map.Entry<Long, Integer> e : td.owners().entrySet()) {
            keys[i] = e.getKey();
            vals[i] = e.getValue().byteValue();
            i++;
        }
        Map<Long, Integer> allBases = td.allBases();
        int bs = allBases.size();
        long[] bKeys = new long[bs];
        byte[] bVals = new byte[bs];
        i = 0;
        for (Map.Entry<Long, Integer> e : allBases.entrySet()) {
            bKeys[i] = e.getKey();
            bVals[i] = e.getValue().byteValue();
            i++;
        }
        return new TerritoryPacket(keys, vals, bKeys, bVals);
    }

    private static ProgressPacket buildProgress(TerritoryData td) {
        int size = td.progress().size();
        long[] keys = new long[size];
        byte[] teams = new byte[size];
        byte[] pcts = new byte[size];
        int i = 0;
        for (Map.Entry<Long, TerritoryData.Progress> e : td.progress().entrySet()) {
            keys[i] = e.getKey();
            teams[i] = (byte) e.getValue().team;
            pcts[i] = (byte) Math.min(100, percent(e.getValue()));
            i++;
        }
        return new ProgressPacket(keys, teams, pcts);
    }

    private static int percent(TerritoryData.Progress pr) {
        return Math.max(0, pr.value) * 100 / CAPTURE_SECONDS;
    }

    private static int teamOf(KillData kd, ServerPlayer p) {
        KillData.Stat s = kd.all().get(p.getUUID());
        return s == null ? -1 : s.team;
    }

    /** Короткая надпись в правом верхнем углу экрана игрока. percent < 0 — без полоски. */
    private static void status(ServerPlayer p, String text, int rgb, int percent) {
        Network.CHANNEL.send(PacketDistributor.PLAYER.with(() -> p), new StatusPacket(text, rgb, percent));
    }

    private static void broadcast(MinecraftServer server, Component message) {
        server.getPlayerList().broadcastSystemMessage(message, false);
    }
}
