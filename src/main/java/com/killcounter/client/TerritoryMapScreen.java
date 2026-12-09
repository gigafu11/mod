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
 * - колесо мыши — приблизить и отдалить карту (приближение идёт к курсору);
 * - правая кнопка мыши (зажать и тянуть) — двигать карту;
 * - левая кнопка — поставить метку, клик по метке — убрать её;
 * - C — вернуться к себе;
 * - M или Esc — закрыть.
 *
 * У каждого обозначения своя иконка: щит — Гвардия, череп — Легион,
 * пунктирный круг — нейтральные земли, песочные часы — идёт захват, замок — база,
 * булавка — метка, стрелки — ты и союзники.
 *
 * Рядом с каждой меткой показано расстояние в метрах от тебя. Рельеф рисуется для чанков,
 * которые игра уже загрузила; когда ты уходишь дальше, они остаются на карте. Север сверху.
 */
public class TerritoryMapScreen extends Screen {

    /** Радиус рельефа в чанках вокруг центра карты. */
    private static final int RT = 20;
    private static final int NT = RT * 2 + 1;
    /** Пикселей текстуры на чанк (2 блока на пиксель). */
    private static final int PX = 8;
    private static final int TEX = NT * PX;
    private static final int PANEL_W = 124;
    private static final long REFRESH_MS = 1000L;
    private static final int MAX_MARKERS = 30;
    /** Во сколько раз за один щелчок колеса меняется масштаб. */
    private static final double ZOOM_STEP = 1.2;
    /** Максимум пикселей на чанк (самое сильное приближение). */
    private static final double MAX_SCALE = 44.0;

    private static final int NEUTRAL_RGB = 0x808890;
    private static final int MARK_RGB = 0xFFB030;
    private static final int YELLOW = 0xFFFFE27A;
    private static final int UNKNOWN_ABGR = 0xFF1C140F;
    private static final int TEXT = 0xFFE6E8EC;
    private static final int DIM = 0xFF8A8F98;

    // ---------- Иконки (пиксельные, 7x7; # — цвет, w — белый, o — тёмный, y — акцент) ----------

    private static final String[] SHIELD = {
            "#######",
            "#w###.#",
            "#w#####",
            "#######",
            ".#####.",
            "..###..",
            "...#..."
    };
    private static final String[] SKULL = {
            ".#####.",
            "#######",
            "#oo#oo#",
            "#oo#oo#",
            ".##o##.",
            ".#####.",
            ".#.#.#."
    };
    private static final String[] NEUTRAL = {
            "..###..",
            ".#...#.",
            "#.....#",
            "#..w..#",
            "#.....#",
            ".#...#.",
            "..###.."
    };
    private static final String[] HOURGLASS = {
            "#######",
            ".#www#.",
            "..#w#..",
            "...#...",
            "..#w#..",
            ".#www#.",
            "#######"
    };
    private static final String[] CASTLE = {
            "#.#.#.#",
            "#######",
            ".#####.",
            ".#####.",
            ".##o##.",
            ".##o##.",
            ".#####."
    };
    private static final String[] PIN = {
            ".#####.",
            "#######",
            "###o###",
            "#######",
            ".#####.",
            "..###..",
            "...#..."
    };
    private static final int[][] OUTLINE = {{-1, 0}, {1, 0}, {0, -1}, {0, 1}};

    /** Запомненный рельеф чанков (на время игры в этом мире). */
    private static final Map<Long, int[]> TERRAIN = new HashMap<>();
    private static ClientLevel terrainLevel;
    /** Метки игрока: {x, z} в блоках. */
    private static final List<double[]> MARKERS = new ArrayList<>();
    /** Масштаб карты в пикселях на чанк (0 — выбрать автоматически при первом открытии). */
    private static double scale = 0.0;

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
        scale = 0.0;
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

    // ---------- Масштаб ----------

    private double minScale() {
        // Рельеф есть на (2*RT-1) чанков, дальше карта пустая — не даём отдалиться больше.
        return size / (2.0 * RT - 2.0);
    }

    private void clampScale() {
        scale = Math.max(minScale(), Math.min(MAX_SCALE, scale));
    }

    /** Меняет масштаб так, чтобы точка под (mx, my) осталась на месте. */
    private void zoomAt(double mx, double my, double factor) {
        double wx = worldX(mx);
        double wz = worldZ(my);
        scale *= factor;
        clampScale();
        viewX = wx - (mx - mapCx) * 16.0 / scale;
        viewZ = wz - (my - mapCy) * 16.0 / scale;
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
        if (keyCode == GLFW.GLFW_KEY_EQUAL || keyCode == GLFW.GLFW_KEY_KP_ADD) {
            zoomAt(mapCx, mapCy, ZOOM_STEP);
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_MINUS || keyCode == GLFW.GLFW_KEY_KP_SUBTRACT) {
            zoomAt(mapCx, mapCy, 1.0 / ZOOM_STEP);
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double delta) {
        if (delta == 0.0) return false;
        double factor = delta > 0 ? ZOOM_STEP : 1.0 / ZOOM_STEP;
        if (inMap(mx, my)) {
            zoomAt(mx, my, factor);
        } else {
            zoomAt(mapCx, mapCy, factor);
        }
        return true;
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (button == 0 && inMap(mx, my)) {
            // Клик по существующей метке убирает её (центр иконки-булавки чуть выше точки).
            for (int i = 0; i < MARKERS.size(); i++) {
                double[] m = MARKERS.get(i);
                double dx = markerX(m) - mx;
                double dy = markerY(m) - 4 - my;
                if (dx * dx + dy * dy <= 49.0) {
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
            viewX -= dragX * 16.0 / scale;
            viewZ -= dragY * 16.0 / scale;
            return true;
        }
        return super.mouseDragged(mx, my, button, dragX, dragY);
    }

    private boolean inMap(double mx, double my) {
        return mx >= x0 && mx < x0 + size && my >= y0 && my < y0 + size;
    }

    // ---------- Перевод координат ----------

    private int sx(double wx) {
        return mapCx + (int) Math.round((wx - viewX) * scale / 16.0);
    }

    private int sy(double wz) {
        return mapCy + (int) Math.round((wz - viewZ) * scale / 16.0);
    }

    private double worldX(double mx) {
        return viewX + (mx - mapCx) * 16.0 / scale;
    }

    private double worldZ(double my) {
        return viewZ + (my - mapCy) * 16.0 / scale;
    }

    /** Положение метки на экране; если она за краем карты, прижимается к краю. */
    private int markerX(double[] m) {
        return Math.max(x0 + 5, Math.min(x0 + size - 5, sx(m[0])));
    }

    private int markerY(double[] m) {
        return Math.max(y0 + 9, Math.min(y0 + size - 3, sy(m[1])));
    }

    /** Площадь в квадратных метрах: один чанк 16x16 — это 256 м². */
    private static String formatArea(int chunks) {
        long m2 = chunks * 256L;
        String digits = Long.toString(m2);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < digits.length(); i++) {
            if (i > 0 && (digits.length() - i) % 3 == 0) {
                sb.append(' ');
            }
            sb.append(digits.charAt(i));
        }
        return sb + " м²";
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
        size = Math.max(120, Math.min(300, Math.min(height - 56, width - PANEL_W - 24)));
        int totalW = size + 8 + PANEL_W;
        x0 = (width - totalW) / 2;
        y0 = (height - size) / 2 + 6;
        mapCx = x0 + size / 2;
        mapCy = y0 + size / 2;
        if (scale <= 0.0) {
            scale = size / 21.0;
        }
        clampScale();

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
        icon(g, x0, y0 - 14, CASTLE, 0xFFC83C, 0);
        g.drawString(font, "TERRITORY WAR", x0 + 11, y0 - 13, 0xFFFFE9A8, true);
        String info = "север сверху  ·  обзор " + Math.round(size * 16.0 / scale) + " м";
        g.drawString(font, info, x0 + size - font.width(info), y0 - 13, DIM, true);

        // Всё, что внутри карты, обрезается по её рамке.
        g.fill(x0, y0, x0 + size, y0 + size, 0xFF0C0C12);
        g.enableScissor(x0, y0, x0 + size, y0 + size);

        int tx0 = sx((ccx - RT) * 16.0);
        int ty0 = sy((ccz - RT) * 16.0);
        int tx1 = sx((ccx + RT + 1) * 16.0);
        int ty1 = sy((ccz + RT + 1) * 16.0);
        g.blit(textureId, tx0, ty0, tx1 - tx0, ty1 - ty0, 0f, 0f, TEX, TEX, TEX, TEX);

        // Видимые чанки.
        int cxMin = (int) Math.floor(worldX(x0) / 16.0) - 1;
        int cxMax = (int) Math.floor(worldX(x0 + size) / 16.0) + 1;
        int czMin = (int) Math.floor(worldZ(y0) / 16.0) - 1;
        int czMax = (int) Math.floor(worldZ(y0 + size) / 16.0) + 1;

        // Сетка чанков.
        for (int c = cxMin; c <= cxMax + 1; c++) {
            int x = sx(c * 16.0);
            g.fill(x, y0, x + 1, y0 + size, 0x18FFFFFF);
        }
        for (int c = czMin; c <= czMax + 1; c++) {
            int y = sy(c * 16.0);
            g.fill(x0, y, x0 + size, y + 1, 0x18FFFFFF);
        }

        if (overworld) {
            drawTerritories(g, cxMin, cxMax, czMin, czMax);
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
            g.drawString(font, coords, bx + 3, by + 12, DIM, false);
        }

        super.render(g, mouseX, mouseY, partialTick);
    }

    private void drawTerritories(GuiGraphics g, int cxMin, int cxMax, int czMin, int czMax) {
        int bw = scale >= 14 ? 2 : 1;
        for (int cz = czMin; cz <= czMax; cz++) {
            for (int cx = cxMin; cx <= cxMax; cx++) {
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

                // Идущий захват: заливка снизу вверх, жёлтая рамка, песочные часы и процент.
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
                    if (scale >= 12) {
                        icon(g, rx1 - 10, rz + 3, HOURGLASS, 0xFFE27A, 0);
                    }
                    if (scale >= 28) {
                        g.drawString(font, pr[1] + "%", rx + 4, rz + 4, 0xFFFFFFFF, true);
                    }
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
            icon(g, cx - 3, cy - 3, CASTLE, rgb, 0);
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
            icon(g, cx - 3, cy - 7, PIN, MARK_RGB, 0);

            String label = formatDistance(Math.hypot(m[0] - me.getX(), m[1] - me.getZ()));
            int lw = font.width(label);
            int lx = cx + 7 + lw > x0 + size ? cx - 7 - lw : cx + 7;
            g.fill(lx - 1, cy - 8, lx + lw + 1, cy + 1, 0xAA000000);
            g.drawString(font, label, lx, cy - 7, 0xFFFFE9A8, false);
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
        // Союзники — стрелки цвета команды.
        int myTeam = teamOf(me.getUUID());
        KillTeam mt = KillTeam.byId(myTeam);
        if (mt != null) {
            for (AbstractClientPlayer p : level.players()) {
                if (p == me) continue;
                if (teamOf(p.getUUID()) != myTeam) continue;
                arrow(g, sx(p.getX()), sy(p.getZ()), p.getYRot(), 4.0, mt.color);
            }
        }

        // Ты — большая белая стрелка по направлению взгляда.
        arrow(g, sx(me.getX()), sy(me.getZ()), me.getYRot(), 5.5, 0xFFFFFF);
    }

    // ---------- Панель справа ----------

    private void drawPanel(GuiGraphics g, int px, LocalPlayer me) {
        g.fill(px, y0, px + PANEL_W, y0 + size, 0xCC14141E);
        int tx = px + 7;
        int right = px + PANEL_W - 7;
        int ty = y0 + 6;

        // Счёт чанков.
        g.drawString(font, "ЗАХВАЧЕНО", tx, ty, 0xFFFFE9A8, true);
        ty += 11;
        int guard = ClientTerritory.count(KillTeam.GUARD.ordinal());
        int legion = ClientTerritory.count(KillTeam.LEGION.ordinal());
        ty = scoreRow(g, tx, right, ty, KillTeam.GUARD, guard);
        ty = scoreRow(g, tx, right, ty, KillTeam.LEGION, legion);

        // Полоска соотношения.
        int bw = right - tx;
        int total = guard + legion;
        g.fill(tx, ty, right, ty + 4, 0xFF000000);
        g.fill(tx + 1, ty + 1, right - 1, ty + 3, 0xFF2A2D36);
        if (total > 0) {
            int gw = (bw - 2) * guard / total;
            g.fill(tx + 1, ty + 1, tx + 1 + gw, ty + 3, 0xFF000000 | KillTeam.GUARD.color);
            g.fill(tx + 1 + gw, ty + 1, right - 1, ty + 3, 0xFF000000 | KillTeam.LEGION.color);
        }
        ty += 7;
        if (guard == legion) {
            g.drawString(font, "Пока ничья", tx, ty, 0xFFB8BCC6, true);
        } else {
            KillTeam lead = guard > legion ? KillTeam.GUARD : KillTeam.LEGION;
            g.drawString(font, "Лидирует: " + lead.title, tx, ty, 0xFF000000 | lead.color, true);
        }
        ty += 14;

        // Обозначения.
        g.fill(px + 6, ty - 4, px + PANEL_W - 6, ty - 3, 0x33FFFFFF);
        g.drawString(font, "ОБОЗНАЧЕНИЯ", tx, ty, 0xFFFFE9A8, true);
        ty += 11;

        KillTeam mt = KillTeam.byId(teamOf(me.getUUID()));
        legendIcon(g, tx, ty, SHIELD, KillTeam.GUARD.color, KillTeam.GUARD.title);
        ty += 10;
        legendIcon(g, tx, ty, SKULL, KillTeam.LEGION.color, KillTeam.LEGION.title);
        ty += 10;
        legendIcon(g, tx, ty, NEUTRAL, NEUTRAL_RGB, "Нейтральные");
        ty += 10;
        legendIcon(g, tx, ty, HOURGLASS, 0xFFE27A, "Идёт захват");
        ty += 10;
        legendIcon(g, tx, ty, CASTLE, 0xC8CCD4, "База");
        ty += 10;
        legendIcon(g, tx, ty, PIN, MARK_RGB, "Метка");
        ty += 10;
        arrow(g, tx + 3, ty + 4, 180.0, 4.5, 0xFFFFFF);
        g.drawString(font, "Ты", tx + 12, ty, TEXT, true);
        ty += 10;
        arrow(g, tx + 3, ty + 4, 180.0, 3.5, mt != null ? mt.color : NEUTRAL_RGB);
        g.drawString(font, "Союзник", tx + 12, ty, TEXT, true);

        // Управление внизу панели.
        int hy = y0 + size - 54;
        g.fill(px + 6, hy - 4, px + PANEL_W - 6, hy - 3, 0x33FFFFFF);
        keyHint(g, tx, hy, "ЛКМ", "метка");
        keyHint(g, tx, hy + 10, "ПКМ", "двигать");
        keyHint(g, tx, hy + 20, "Колесо", "масштаб");
        keyHint(g, tx, hy + 30, "C", "к себе");
        keyHint(g, tx, hy + 40, "M", "закрыть");
    }

    private int scoreRow(GuiGraphics g, int x, int right, int y, KillTeam t, int count) {
        icon(g, x, y, t == KillTeam.GUARD ? SHIELD : SKULL, t.color, 0);
        g.drawString(font, t.title, x + 12, y, 0xFF000000 | t.color, true);
        String c = formatArea(count);
        g.drawString(font, c, right - font.width(c), y, 0xFFFFFFFF, true);
        return y + 11;
    }

    private void legendIcon(GuiGraphics g, int x, int y, String[] pat, int rgb, String text) {
        icon(g, x, y, pat, rgb, 0);
        g.drawString(font, text, x + 12, y, TEXT, true);
    }

    private void keyHint(GuiGraphics g, int x, int y, String key, String desc) {
        int w = font.width(key) + 6;
        g.fill(x, y, x + w, y + 10, 0xFF000000);
        g.fill(x + 1, y + 1, x + w - 1, y + 9, 0xFF3A3F4C);
        g.fill(x + 1, y + 8, x + w - 1, y + 9, 0xFF23262F);
        g.drawString(font, key, x + 3, y + 1, 0xFFFFFFFF, false);
        g.drawString(font, desc, x + w + 4, y + 1, 0xFF9AA0AC, true);
    }

    // ---------- Рисование иконок ----------

    /** Рисует пиксельную иконку 7x7 с тёмной обводкой; (x, y) — левый верхний угол. */
    private static void icon(GuiGraphics g, int x, int y, String[] pat, int rgb, int accent) {
        for (int[] d : OUTLINE) {
            iconPass(g, x + d[0], y + d[1], pat, rgb, accent, true);
        }
        iconPass(g, x, y, pat, rgb, accent, false);
    }

    private static void iconPass(GuiGraphics g, int x, int y, String[] pat, int rgb, int accent, boolean outline) {
        for (int r = 0; r < pat.length; r++) {
            String row = pat[r];
            int c = 0;
            while (c < row.length()) {
                char ch = row.charAt(c);
                if (ch == '.') {
                    c++;
                    continue;
                }
                int e = c;
                while (e < row.length() && row.charAt(e) == ch) {
                    e++;
                }
                int col = outline ? 0xFF000000 : iconColor(ch, rgb, accent);
                g.fill(x + c, y + r, x + e, y + r + 1, col);
                c = e;
            }
        }
    }

    private static int iconColor(char ch, int rgb, int accent) {
        switch (ch) {
            case 'w':
                return 0xFFFFFFFF;
            case 'o':
                return 0xFF14141C;
            case 'y':
                return 0xFF000000 | accent;
            default:
                return 0xFF000000 | rgb;
        }
    }

    /** Стрелка-указатель, повёрнутая по направлению взгляда (yaw Minecraft: 0 — на юг, карта: север сверху). */
    private static void arrow(GuiGraphics g, int cx, int cy, double yawDeg, double len, int rgb) {
        double rad = Math.toRadians(yawDeg);
        double dx = -Math.sin(rad);
        double dy = Math.cos(rad);
        triangle(g, cx, cy, dx, dy, len + 1.5, 0xFF000000);
        triangle(g, cx, cy, dx, dy, len, 0xFF000000 | rgb);
    }

    private static void triangle(GuiGraphics g, int cx, int cy, double dx, double dy, double len, int argb) {
        double tipX = cx + dx * len;
        double tipY = cy + dy * len;
        double baseX = cx - dx * len * 0.7;
        double baseY = cy - dy * len * 0.7;
        double hw = len * 0.75;
        double ax = baseX - dy * hw;
        double ay = baseY + dx * hw;
        double bx = baseX + dy * hw;
        double by = baseY - dx * hw;
        int r = (int) Math.ceil(len * 1.3) + 1;
        for (int y = -r; y <= r; y++) {
            for (int x = -r; x <= r; x++) {
                double px = cx + x + 0.5;
                double py = cy + y + 0.5;
                if (inTriangle(px, py, tipX, tipY, ax, ay, bx, by)) {
                    g.fill(cx + x, cy + y, cx + x + 1, cy + y + 1, argb);
                }
            }
        }
    }

    private static boolean inTriangle(double px, double py, double x1, double y1, double x2, double y2,
                                      double x3, double y3) {
        double d1 = (px - x2) * (y1 - y2) - (x1 - x2) * (py - y2);
        double d2 = (px - x3) * (y2 - y3) - (x2 - x3) * (py - y3);
        double d3 = (px - x1) * (y3 - y1) - (x3 - x1) * (py - y1);
        boolean neg = d1 < 0 || d2 < 0 || d3 < 0;
        boolean pos = d1 > 0 || d2 > 0 || d3 > 0;
        return !(neg && pos);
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
