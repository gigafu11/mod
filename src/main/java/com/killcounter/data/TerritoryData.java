package com.killcounter.data;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Территории (Territory War): кому принадлежит каждый чанк Overworld, где стоят базы
 * и как идёт захват. Всё хранится в папке мира и переживает перезапуск сервера.
 *
 * База команды — это чанк с точкой возрождения (кровать или /spawnpoint) любого её игрока.
 * Кроме того, оператор может поставить базу вручную командой /kills base set.
 */
public class TerritoryData extends SavedData {
    private static final String NAME = "killcounter_territory";

    /** Незавершённый захват чанка: какая команда его ведёт и сколько секунд набрано. */
    public static class Progress {
        public int team = -1;
        public int value;
    }

    /** Точка возрождения игрока: в каком чанке и за какую команду он стоит. */
    public static class SpawnBase {
        public long key;
        public int team = -1;
    }

    /** Чанк -> номер команды-владельца. Чанков без записи не принадлежат никому. */
    private final Map<Long, Integer> owners = new HashMap<>();
    /** Базы, поставленные оператором вручную: чанк -> команда. */
    private final Map<Long, Integer> bases = new HashMap<>();
    /** Базы из точек возрождения: игрок -> чанк и команда. */
    private final Map<UUID, SpawnBase> spawnBases = new HashMap<>();
    private final Map<Long, Progress> progress = new HashMap<>();

    public static TerritoryData get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(TerritoryData::load, TerritoryData::new, NAME);
    }

    public Map<Long, Integer> owners() {
        return owners;
    }

    public Map<Long, Integer> bases() {
        return bases;
    }

    public Map<Long, Progress> progress() {
        return progress;
    }

    /** Номер команды-владельца или -1, если чанк ничей. */
    public int owner(long key) {
        Integer o = owners.get(key);
        return o == null ? -1 : o;
    }

    /** Номер команды, которой принадлежит база на чанке, или -1, если базы нет. */
    public int base(long key) {
        Integer manual = bases.get(key);
        if (manual != null) return manual;
        int found = -1;
        for (SpawnBase sb : spawnBases.values()) {
            if (sb.key != key) continue;
            if (sb.team == owner(key)) return sb.team;
            if (found < 0) found = sb.team;
        }
        return found;
    }

    /** Все базы (ручные и из точек возрождения): чанк -> команда. */
    public Map<Long, Integer> allBases() {
        Set<Long> keys = new HashSet<>(bases.keySet());
        for (SpawnBase sb : spawnBases.values()) {
            keys.add(sb.key);
        }
        Map<Long, Integer> out = new HashMap<>();
        for (long k : keys) {
            out.put(k, base(k));
        }
        return out;
    }

    /**
     * Обновляет точку возрождения игрока. key == null или team < 0 убирает его базу.
     * Если чанк с точкой возрождения ничей, он становится территорией команды.
     * Возвращает true, если что-то изменилось.
     */
    public boolean updateSpawnBase(UUID id, int team, Long key) {
        SpawnBase cur = spawnBases.get(id);
        if (key == null || team < 0) {
            if (cur != null) {
                spawnBases.remove(id);
                setDirty();
                return true;
            }
            return false;
        }
        if (cur != null && cur.key == key.longValue() && cur.team == team) {
            return false;
        }
        SpawnBase nb = new SpawnBase();
        nb.key = key;
        nb.team = team;
        spawnBases.put(id, nb);
        if (owner(key) < 0) {
            owners.put(key, team);
        }
        setDirty();
        return true;
    }

    public void setOwner(long key, int team) {
        owners.put(key, team);
        setDirty();
    }

    /** Ставит базу команды на чанк вручную; чанк сразу становится её территорией. */
    public void setBase(long key, int team) {
        bases.put(key, team);
        owners.put(key, team);
        progress.remove(key);
        setDirty();
    }

    public boolean removeBase(long key) {
        boolean existed = bases.remove(key) != null;
        if (existed) setDirty();
        return existed;
    }

    public int count(int team) {
        int c = 0;
        for (int v : owners.values()) {
            if (v == team) c++;
        }
        return c;
    }

    /** Граничит ли чанк с территорией команды (общей стороной, по диагонали не считается). */
    public boolean touches(long key, int team) {
        int x = ChunkKey.x(key);
        int z = ChunkKey.z(key);
        return owner(ChunkKey.of(x + 1, z)) == team
                || owner(ChunkKey.of(x - 1, z)) == team
                || owner(ChunkKey.of(x, z + 1)) == team
                || owner(ChunkKey.of(x, z - 1)) == team;
    }

    /** Новый раунд: все чанки ничьи, кроме баз, которые возвращаются своим командам. */
    public void reset() {
        owners.clear();
        progress.clear();
        for (Map.Entry<Long, Integer> e : allBases().entrySet()) {
            owners.put(e.getKey(), e.getValue());
        }
        setDirty();
    }

    public static TerritoryData load(CompoundTag tag) {
        TerritoryData data = new TerritoryData();

        long[] keys = tag.getLongArray("keys");
        byte[] vals = tag.getByteArray("owners");
        int n = Math.min(keys.length, vals.length);
        for (int i = 0; i < n; i++) {
            data.owners.put(keys[i], (int) vals[i]);
        }

        long[] bKeys = tag.getLongArray("baseKeys");
        byte[] bVals = tag.getByteArray("baseTeams");
        n = Math.min(bKeys.length, bVals.length);
        for (int i = 0; i < n; i++) {
            data.bases.put(bKeys[i], (int) bVals[i]);
        }

        long[] hi = tag.getLongArray("spawnHi");
        long[] lo = tag.getLongArray("spawnLo");
        long[] sKeys = tag.getLongArray("spawnKeys");
        byte[] sTeams = tag.getByteArray("spawnTeams");
        n = Math.min(Math.min(hi.length, lo.length), Math.min(sKeys.length, sTeams.length));
        for (int i = 0; i < n; i++) {
            SpawnBase sb = new SpawnBase();
            sb.key = sKeys[i];
            sb.team = sTeams[i];
            data.spawnBases.put(new UUID(hi[i], lo[i]), sb);
        }

        long[] pKeys = tag.getLongArray("progKeys");
        byte[] pTeams = tag.getByteArray("progTeams");
        int[] pVals = tag.getIntArray("progVals");
        n = Math.min(pKeys.length, Math.min(pTeams.length, pVals.length));
        for (int i = 0; i < n; i++) {
            Progress p = new Progress();
            p.team = pTeams[i];
            p.value = pVals[i];
            data.progress.put(pKeys[i], p);
        }
        return data;
    }

    @Override
    public CompoundTag save(CompoundTag tag) {
        long[] keys = new long[owners.size()];
        byte[] vals = new byte[owners.size()];
        int i = 0;
        for (Map.Entry<Long, Integer> e : owners.entrySet()) {
            keys[i] = e.getKey();
            vals[i] = e.getValue().byteValue();
            i++;
        }
        tag.putLongArray("keys", keys);
        tag.putByteArray("owners", vals);

        long[] bKeys = new long[bases.size()];
        byte[] bVals = new byte[bases.size()];
        i = 0;
        for (Map.Entry<Long, Integer> e : bases.entrySet()) {
            bKeys[i] = e.getKey();
            bVals[i] = e.getValue().byteValue();
            i++;
        }
        tag.putLongArray("baseKeys", bKeys);
        tag.putByteArray("baseTeams", bVals);

        int sn = spawnBases.size();
        long[] hi = new long[sn];
        long[] lo = new long[sn];
        long[] sKeys = new long[sn];
        byte[] sTeams = new byte[sn];
        i = 0;
        for (Map.Entry<UUID, SpawnBase> e : spawnBases.entrySet()) {
            hi[i] = e.getKey().getMostSignificantBits();
            lo[i] = e.getKey().getLeastSignificantBits();
            sKeys[i] = e.getValue().key;
            sTeams[i] = (byte) e.getValue().team;
            i++;
        }
        tag.putLongArray("spawnHi", hi);
        tag.putLongArray("spawnLo", lo);
        tag.putLongArray("spawnKeys", sKeys);
        tag.putByteArray("spawnTeams", sTeams);

        long[] pKeys = new long[progress.size()];
        byte[] pTeams = new byte[progress.size()];
        int[] pVals = new int[progress.size()];
        i = 0;
        for (Map.Entry<Long, Progress> e : progress.entrySet()) {
            pKeys[i] = e.getKey();
            pTeams[i] = (byte) e.getValue().team;
            pVals[i] = e.getValue().value;
            i++;
        }
        tag.putLongArray("progKeys", pKeys);
        tag.putByteArray("progTeams", pTeams);
        tag.putIntArray("progVals", pVals);
        return tag;
    }
}
