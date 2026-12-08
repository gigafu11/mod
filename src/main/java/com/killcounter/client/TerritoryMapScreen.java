package com.killcounter.client;

import com.killcounter.data.ChunkKey;
import com.killcounter.data.KillTeam;
import com.killcounter.network.SyncPacket;
import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.material.MapColor;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Стратегическая карта Territory War (клавиша M).
 *
 * Управление:
 * - правая кнопка мыши (зажать и тянуть) — двигать карту;
 * - левая кнопка — поставить метку, клик по метке — убрать её;
 * - C — вернуться к себе;
 * - M или Esc — закрыть.
 *
 * Рядом с каждой меткой показано расстояние в метрах от тебя. Рельеф рисуется для чанков,
 * которые игра уже загрузила; когда ты уходишь дальше, они остаются на карте.
 * Север сверху.
 */
public class TerritoryMapScreen extends Screen {

    /** Радиус обзора в чанках: на экране видно (2*R+1) x (2*R+1) чанков. */
    private static final int R = 10;
    private static final int N = R * 2 + 1;
    /** В текстуре на чанк больше с каждой стороны, чтобы карту можно было плавно двигать. */
    private static final int RT = R + 1;
    private static final int NT = RT * 2 + 1;
    /** Пикселей текстуры на чанк (2 блока на пиксель). */
    private static final int PX = 8;
    private static final int TEX = NT * PX;
    private static final int PANEL_W = 124;
    private static final long REFRESH_MS = 1000L;
    private static final int MAX_MARKERS = 30;

    private static final int NEUTRAL_RGB = 0x808890;
    private static final int MARK_RGB = 0xFFB030;
    private static final int YELLOW = 0xFFFFE27A;
    private static final int UNKNOWN_ABGR = 0xFF1C140F;

    /** Запомненный рельеф чанков (на время игры в этом мире). */
    private static final Map<Long, int[]> TERRAIN = new HashMap<>();
    private static ClientLevel terrainLevel;
    /** Метки игрока: {x, z} в блоках. */
    private static final List<double[]> MARKERS = new ArrayList<>();

    private DynamicTexture texture;
    private ResourceLocation textureId;
    private long lastBuild;
    private int lastCx = Integer.MIN_VALUE;
    private int lastCz = Integer.MIN_VALUE;

    /** Центр карты в блоках. */
    private double viewX;
    private double viewZ;
    private boolean centered;

    // Раскладка последнего кадра (нужна для мыши).
    private int x0;
    private int y0;
    private int size = 200;
    private int cs = 10;
    private int mapCx;
    private int mapCy;

    public TerritoryMapScreen() {
        super(Component.literal("Territory War"));
    }

    /** Вызывается при выходе из мира: метки и запомненный рельеф относятся к тому миру. */
    public static void clearSession() {
        MARKERS.clear();
        TERRAIN.clear();
        terrainLevel = null;
    }

    @Override
    protected void init() {
        if (texture == null) {
            texture = new DynamicTexture(TEX, TEX, false);
            textureId = Minecraft.getInstance().getTextureManager().register("killcounter_map", texture);
            lastCx = Integer.MIN_VALUE;
        }
        if (!centered) {
            centerOnPlayer();
            centered = true;
        }
    }

    @Override
    public void removed() {
        if (texture != null) {
            Minecraft.getInstance().getTextureManager().release(textureId);
            texture = null;
            textureId = null;
        }
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    private void centerOnPlayer() {
        LocalPlayer me = Minecraft.getInstance().player;
        if (me != null) {
            viewX = me.getX();
            viewZ = me.getZ();
        }
    }

    // ---------- Ввод ----------

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (MapKeys.TOGGLE.matches(keyCode, scanCode)) {
            onClose();
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_C) {
            centerOnPlayer();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (button == 0 && inMap(mx, my)) {
            // Клик по существующей метке убирает её.
            for (int i = 0; i < MARKERS.size(); i++) {
                double[] m = MARKERS.get(i);
                double dx = markerX(m) - mx;
                double dy = markerY(m) - my;
                if (dx * dx + dy * dy <= 36.0) {
                    MARKERS.remove(i);
                    return true;
                }
            }
            if (MARKERS.size() < MAX_MARKERS) {
                MARKERS.add(new double[]{worldX(mx), worldZ(my)});
            }
            return true;
        }
        return super.mouseClicked(mx, my, button);
    }

    @Override
    public boolean mouseDragged(double mx, double my, int button, double dragX, double dragY) {
        if (button == 1) {
            viewX -= dragX * 16.0 / cs;
            viewZ -= dragY * 16.0 / cs;
            return true;
        }
        return super.mouseDragged(mx, my, button, dragX, dragY);
    }

    private boolean inMap(double mx, double my) {
        return mx >= x0 && mx < x0 + size && my >= y0 && my < y0 + size;
    }

    // ---------- Перевод координат ----------

    private int sx(double wx) {
        return mapCx + (int) Math.round((wx - viewX) * cs / 16.0);
    }

    private int sy(double wz) {
        return mapCy + (int) Math.round((wz - viewZ) * cs / 16.0);
    }

    private double worldX(double mx) {
        return viewX + (mx - mapCx) * 16.0 / cs;
    }

    private double worldZ(double my) {
        return viewZ + (my - mapCy) * 16.0 / cs;
    }

    /** Положение метки на экране; если она за краем карты, прижимается к краю. */
    private int markerX(double[] m) {
        return Math.max(x0 + 5, Math.min(x0 + size - 5, sx(m[0])));
    }

    private int markerY(double[] m) {
        return Math.max(y0 + 5, Math.min(y0 + size - 5, sy(m[1])));
    }

    private static String formatDistance(double d) {
        if (d >= 1000.0) {
            return String.format(Locale.ROOT, "%.1f км", d / 1000.0);
        }
        return Math.round(d) + " м";
    }

    // ---------- Рисование ----------

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        this.renderBackground(g);

        Minecraft mc = Minecraft.getInstance();
        LocalPlayer me = mc.player;
        ClientLevel level = mc.level;
        if (me == null || level == null || texture == null) return;

        // Раскладка.
        cs = Math.max(5, Math.min(14, Math.min((height - 56) / N, (width - PANEL_W - 24) / N)));
        size = N * cs;
        int totalW = size + 8 + PANEL_W;
        x0 = (width - totalW) / 2;
        y0 = (height - size) / 2 + 6;
        mapCx = x0 + size / 2;
        mapCy = y0 + size / 2;

        // Рельеф обновляем, когда центр карты сменил чанк или раз в секунду.
        if (terrainLevel != level) {
            TERRAIN.clear();
            terrainLevel = level;
            lastCx = Integer.MIN_VALUE;
        }
        int ccx = (int) Math.floor(viewX) >> 4;
        int ccz = (int) Math.floor(viewZ) >> 4;
        long now = System.currentTimeMillis();
        if (ccx != lastCx || ccz != lastCz || now - lastBuild > REFRESH_MS) {
            rebuild(level, ccx, ccz);
            lastCx = ccx;
            lastCz = ccz;
            lastBuild = now;
        }

        boolean overworld = level.dimension().equals(Level.OVERWORLD);

        // Рамка и заголовок.
        g.fill(x0 - 4, y0 - 18, x0 + totalW + 4, y0 + size + 4, 0xE6101018);
        g.fill(x0 - 4, y0 - 18, x0 + totalW + 4, y0 - 17, 0xFFFFC83C);
        g.drawString(font, "TERRITORY WAR", x0, y0 - 13, 0xFFFFE9A8, true);
        String north = "север сверху";
        g.drawString(font, north, x0 + size - font.width(north), y0 - 13, 0xFF8A8F98, true);

        // Всё, что внутри карты, обрезается по её рамке.
        g.fill(x0, y0, x0 + size, y0 + size, 0xFF0C0C12);
        g.enableScissor(x0, y0, x0 + size, y0 + size);

        int tx0 = sx((ccx - RT) * 16.0);
        int ty0 = sy((ccz - RT) * 16.0);
        int tx1 = sx((ccx + RT + 1) * 16.0);
        int ty1 = sy((ccz + RT + 1) * 16.0);
        g.blit(textureId, tx0, ty0, tx1 - tx0, ty1 - ty0, 0f, 0f, TEX, TEX, TEX, TEX);

        // Сетка чанков.
        for (int c = ccx - RT; c <= ccx + RT + 1; c++) {
            int x = sx(c * 16.0);
            g.fill(x, y0, x + 1, y0 + size, 0x18FFFFFF);
        }
        for (int c = ccz - RT; c <= ccz + RT + 1; c++) {
            int y = sy(c * 16.0);
            g.fill(x0, y, x0 + size, y + 1, 0x18FFFFFF);
        }

        if (overworld) {
            drawTerritories(g, ccx, ccz);
            drawBases(g);
        }
        drawMarkers(g, me);
        drawPlayers(g, level, me);

        g.disableScissor();

        if (!overworld) {
            String notice = "Территории работают только в Overworld";
            g.fill(x0, y0 + size / 2 - 8, x0 + size, y0 + size / 2 + 8, 0xCC000000);
            g.drawString(font, notice, x0 + (size - font.width(notice)) / 2, y0 + size / 2 - 4, YELLOW, true);
        }

        drawPanel(g, x0 + size + 8, me);

        // Подсказка у курсора: расстояние до точки под ним.
        if (inMap(mouseX, mouseY)) {
            double wx = worldX(mouseX);
            double wz = worldZ(mouseY);
            String dist = formatDistance(Math.hypot(wx - me.getX(), wz - me.getZ()));
            String coords = Math.round(wx) + ", " + Math.round(wz);
            int bw = Math.max(font.width(dist), font.width(coords)) + 6;
            int bx = Math.min(mouseX + 10, width - bw - 2);
            int by = Math.max(2, mouseY - 24);
            g.fill(bx, by, bx + bw, by + 22, 0xDD000000);
            g.drawString(font, dist, bx + 3, by + 3, 0xFFFFE9A8, false);
            g.drawString(font, coords, bx + 3, by + 12, 0xFF8A8F98, false);
        }

        super.render(g, mouseX, mouseY, partialTick);
    }

    private void drawTerritories(GuiGraphics g, int ccx, int ccz) {
        int bw = cs >= 9 ? 2 : 1;
        for (int cz = ccz - RT; cz <= ccz + RT; cz++) {
            for (int cx = ccx - RT; cx <= ccx + RT; cx++) {
                int rx = sx(cx * 16.0);
                int rx1 = sx((cx + 1) * 16.0);
                int rz = sy(cz * 16.0);
                int rz1 = sy((cz + 1) * 16.0);
                if (rx1 < x0 || rx > x0 + size || rz1 < y0 || rz > y0 + size) continue;

                long key = ChunkKey.of(cx, cz);
                int owner = ClientTerritory.owner(key);
                KillTeam t = KillTeam.byId(owner);
                if (t == null) {
                    // Нейтральная территория — серым.
                    g.fill(rx, rz, rx1, rz1, (0x55 << 24) | NEUTRAL_RGB);
                } else {
                    g.fill(rx, rz, rx1, rz1, (0x70 << 24) | t.color);
                    // Граница команды: рисуем сторону, у которой сосед принадлежит другим.
                    int line = 0xFF000000 | t.color;
                    if (ClientTerritory.owner(ChunkKey.of(cx, cz - 1)) != owner) {
                        g.fill(rx, rz, rx1, rz + bw, line);
                    }
                    if (ClientTerritory.owner(ChunkKey.of(cx, cz + 1)) != owner) {
                        g.fill(rx, rz1 - bw, rx1, rz1, line);
                    }
                    if (ClientTerritory.owner(ChunkKey.of(cx - 1, cz)) != owner) {
                        g.fill(rx, rz, rx + bw, rz1, line);
                    }
                    if (ClientTerritory.owner(ChunkKey.of(cx + 1, cz)) != owner) {
                        g.fill(rx1 - bw, rz, rx1, rz1, line);
                    }
                }

                // Идущий захват: заливка снизу вверх и жёлтая рамка.
                int[] pr = ClientTerritory.progress.get(key);
                if (pr != null) {
                    KillTeam pt = KillTeam.byId(pr[0]);
                    if (pt != null) {
                        int hh = Math.max(1, (rz1 - rz) * pr[1] / 100);
                        g.fill(rx, rz1 - hh, rx1, rz1, (0xB0 << 24) | pt.color);
                    }
                    g.fill(rx, rz, rx1, rz + 1, YELLOW);
                    g.fill(rx, rz1 - 1, rx1, rz1, YELLOW);
                    g.fill(rx, rz, rx + 1, rz1, YELLOW);
                    g.fill(rx1 - 1, rz, rx1, rz1, YELLOW);
                }
            }
        }
    }

    private void drawBases(GuiGraphics g) {
        for (Map.Entry<Long, Integer> e : ClientTerritory.bases.entrySet()) {
            long key = e.getKey();
            KillTeam bt = KillTeam.byId(e.getValue());
            // База активна, пока чанк принадлежит её команде; иначе она нейтральная (серая).
            boolean active = bt != null && ClientTerritory.owner(key) == e.getValue();
            int rgb = active ? bt.color : 0x9AA0A8;

            int cx = sx((ChunkKey.x(key) + 0.5) * 16.0);
            int cy = sy((ChunkKey.z(key) + 0.5) * 16.0);
            if (cx < x0 - 10 || cx > x0 + size + 10 || cy < y0 - 10 || cy > y0 + size + 10) continue;
            marker(g, cx, cy, Math.max(2, cs / 4), rgb);
            g.fill(cx, cy, cx + 1, cy + 1, 0xFFFFFFFF);
        }
    }

    private void drawMarkers(GuiGraphics g, LocalPlayer me) {
        int mex = sx(me.getX());
        int mey = sy(me.getZ());
        for (double[] m : MARKERS) {
            // Пунктир от тебя до метки (за краем карты обрезается).
            dotted(g, mex, mey, sx(m[0]), sy(m[1]));
        }
        for (double[] m : MARKERS) {
            int cx = markerX(m);
            int cy = markerY(m);
            marker(g, cx, cy, 2, MARK_RGB);

            String label = formatDistance(Math.hypot(m[0] - me.getX(), m[1] - me.getZ()));
            int lw = font.width(label);
            int lx = cx + 6 + lw > x0 + size ? cx - 6 - lw : cx + 6;
            g.fill(lx - 1, cy - 5, lx + lw + 1, cy + 4, 0xAA000000);
            g.drawString(font, label, lx, cy - 4, 0xFFFFE9A8, false);
        }
    }

    private static void dotted(GuiGraphics g, int ax, int ay, int bx, int by) {
        double dx = bx - ax;
        double dy = by - ay;
        double len = Math.sqrt(dx * dx + dy * dy);
        if (len < 6 || len > 3000) return;
        int steps = (int) (len / 5);
        for (int i = 1; i < steps; i++) {
            int px = ax + (int) Math.round(dx * i / steps);
            int py = ay + (int) Math.round(dy * i / steps);
            g.fill(px, py, px + 1, py + 1, 0xCCFFE27A);
        }
    }

    private void drawPlayers(GuiGraphics g, ClientLevel level, LocalPlayer me) {
        // Союзники.
        int myTeam = teamOf(me.getUUID());
        KillTeam mt = KillTeam.byId(myTeam);
        if (mt != null) {
            for (AbstractClientPlayer p : level.players()) {
                if (p == me) continue;
                if (teamOf(p.getUUID()) != myTeam) continue;
                marker(g, sx(p.getX()), sy(p.getZ()), 2, mt.color);
            }
        }

        // Ты.
        int mx = sx(me.getX());
        int my = sy(me.getZ());
        marker(g, mx, my, 2, 0xFFFFFF);
        double rad = Math.toRadians(me.getYRot());
        int tx = mx + (int) Math.round(-Math.sin(rad) * 6);
        int ty = my + (int) Math.round(Math.cos(rad) * 6);
        g.fill(tx - 1, ty - 1, tx + 1, ty + 1, YELLOW);
    }

    private void drawPanel(GuiGraphics g, int px, LocalPlayer me) {
        g.fill(px, y0, px + PANEL_W, y0 + size, 0xCC14141E);
        int tx = px + 7;
        int ty = y0 + 6;

        g.drawString(font, "Чанки", tx, ty, 0xFFFFE9A8, true);
        ty += 11;
        ty = scoreRow(g, tx, ty, KillTeam.GUARD);
        ty = scoreRow(g, tx, ty, KillTeam.LEGION);

        int guard = ClientTerritory.count(KillTeam.GUARD.ordinal());
        int legion = ClientTerritory.count(KillTeam.LEGION.ordinal());
        ty += 2;
        if (guard == legion) {
            g.drawString(font, "Пока ничья", tx, ty, 0xFFB8BCC6, true);
        } else {
            KillTeam lead = guard > legion ? KillTeam.GUARD : KillTeam.LEGION;
            g.drawString(font, "Лидирует: " + lead.title, tx, ty, 0xFF000000 | lead.color, true);
        }
        ty += 14;

        g.fill(px + 6, ty - 4, px + PANEL_W - 6, ty - 3, 0x33FFFFFF);
        g.drawString(font, "Обозначения", tx, ty, 0xFFFFE9A8, true);
        ty += 11;

        legendRow(g, tx, ty, 0xFF000000 | KillTeam.GUARD.color, KillTeam.GUARD.title);
        ty += 10;
        legendRow(g, tx, ty, 0xFF000000 | KillTeam.LEGION.color, KillTeam.LEGION.title);
        ty += 10;
        legendRow(g, tx, ty, 0xFF000000 | NEUTRAL_RGB, "Нейтральные");
        ty += 10;

        // Захват.
        g.fill(tx, ty, tx + 8, ty + 8, YELLOW);
        g.fill(tx + 1, ty + 1, tx + 7, ty + 7, 0xFF202028);
        g.fill(tx + 1, ty + 4, tx + 7, ty + 7, 0xFFB0B0B0);
        g.drawString(font, "Захват", tx + 12, ty, 0xFFE6E8EC, true);
        ty += 10;

        // База.
        g.fill(tx, ty, tx + 8, ty + 8, 0xFF000000);
        g.fill(tx + 1, ty + 1, tx + 7, ty + 7, 0xFFC8CCD4);
        g.fill(tx + 3, ty + 3, tx + 5, ty + 5, 0xFFFFFFFF);
        g.drawString(font, "База", tx + 12, ty, 0xFFE6E8EC, true);
        ty += 10;

        legendRow(g, tx, ty, 0xFF000000 | MARK_RGB, "Метка");
        ty += 10;
        legendRow(g, tx, ty, 0xFFFFFFFF, "Ты");
        ty += 10;
        KillTeam mt = KillTeam.byId(teamOf(me.getUUID()));
        legendRow(g, tx, ty, mt != null ? 0xFF000000 | mt.color : 0xFF808890, "Союзник");

        // Подсказки по управлению внизу панели.
        int hy = y0 + size - 42;
        g.drawString(font, "ЛКМ — метка", tx, hy, 0xFF8A8F98, true);
        g.drawString(font, "ПКМ — двигать", tx, hy + 10, 0xFF8A8F98, true);
        g.drawString(font, "C — к себе", tx, hy + 20, 0xFF8A8F98, true);
        g.drawString(font, "M — закрыть", tx, hy + 30, 0xFF8A8F98, true);
    }

    private int scoreRow(GuiGraphics g, int x, int y, KillTeam t) {
        legendRow(g, x, y, 0xFF000000 | t.color, t.title + ": " + ClientTerritory.count(t.ordinal()));
        return y + 10;
    }

    private void legendRow(GuiGraphics g, int x, int y, int argb, String text) {
        g.fill(x, y, x + 8, y + 8, 0xFF000000);
        g.fill(x + 1, y + 1, x + 7, y + 7, argb);
        g.drawString(font, text, x + 12, y, 0xFFE6E8EC, true);
    }

    private static void marker(GuiGraphics g, int cx, int cy, int half, int rgb) {
        g.fill(cx - half - 1, cy - half - 1, cx + half + 2, cy + half + 2, 0xFF000000);
        g.fill(cx - half, cy - half, cx + half + 1, cy + half + 1, 0xFF000000 | rgb);
    }

    private static int teamOf(UUID id) {
        for (SyncPacket.Entry e : ClientKillData.entries) {
            if (e.id().equals(id)) return e.team();
        }
        return -1;
    }

    // ---------- Рельеф ----------

    /** Перерисовывает рельеф: загруженные чанки обновляются, остальные берутся из памяти. */
    private void rebuild(ClientLevel level, int ccx, int ccz) {
        NativeImage img = texture.getPixels();
        if (img == null) return;

        for (int j = 0; j < NT; j++) {
            for (int i = 0; i < NT; i++) {
                int cx = ccx - RT + i;
                int cz = ccz - RT + j;
                long key = ChunkKey.of(cx, cz);

                ChunkAccess ca = level.getChunkSource().getChunk(cx, cz, ChunkStatus.FULL, false);
                int[] data;
                if (ca != null) {
                    data = sampleChunk(ca, cx, cz);
                    TERRAIN.put(key, data);
                } else {
                    data = TERRAIN.get(key);
                }

                for (int py = 0; py < PX; py++) {
                    for (int px = 0; px < PX; px++) {
                        int abgr = data != null ? data[py * PX + px] : UNKNOWN_ABGR;
                        img.setPixelRGBA(i * PX + px, j * PX + py, abgr);
                    }
                }
            }
        }
        texture.upload();
    }

    /** Цвет верхнего блока каждые 2 блока чанка, с лёгкой подсветкой склонов. */
    private static int[] sampleChunk(ChunkAccess ca, int cx, int cz) {
        int[] out = new int[PX * PX];
        int step = 16 / PX;
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        int[] prevY = new int[PX];
        Arrays.fill(prevY, Integer.MIN_VALUE);

        for (int py = 0; py < PX; py++) {
            for (int px = 0; px < PX; px++) {
                int wx = cx * 16 + px * step;
                int wz = cz * 16 + py * step;

                int abgr = UNKNOWN_ABGR;
                int topY = Integer.MIN_VALUE;

                int y = ca.getHeight(Heightmap.Types.WORLD_SURFACE, wx & 15, wz & 15);
                pos.set(wx, y, wz);
                BlockState state = ca.getBlockState(pos);
                if (state.isAir()) {
                    y--;
                    pos.set(wx, y, wz);
                    state = ca.getBlockState(pos);
                }
                if (y >= ca.getMinBuildHeight() && !state.isAir()) {
                    MapColor color = state.getMapColor(ca, pos);
                    int rgb = color.col;
                    if (rgb != 0) {
                        double shade = 1.0;
                        if (prevY[px] != Integer.MIN_VALUE) {
                            int d = y - prevY[px];
                            shade = d > 0 ? 1.15 : (d < 0 ? 0.8 : 1.0);
                        }
                        int r = Math.min(255, (int) (((rgb >> 16) & 255) * shade));
                        int gr = Math.min(255, (int) (((rgb >> 8) & 255) * shade));
                        int b = Math.min(255, (int) ((rgb & 255) * shade));
                        abgr = 0xFF000000 | (b << 16) | (gr << 8) | r;
                    }
                    topY = y;
                }

                prevY[px] = topY;
                out[py * PX + px] = abgr;
            }
        }
        return out;
    }
}
