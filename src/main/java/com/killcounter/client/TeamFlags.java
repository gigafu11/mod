package com.killcounter.client;

import com.killcounter.data.KillTeam;
import net.minecraft.client.gui.GuiGraphics;

/**
 * Флаги команд, нарисованные кодом (без картинок).
 * Эгида — синее полотнище с белым скандинавским крестом, Рубеж — красное с золотой звездой.
 */
public final class TeamFlags {

    private static final int WHITE = 0xFFFFFFFF;
    private static final int GOLD = 0xFFFFD34E;
    private static final int POLE = 0xFFD8DCE4;
    private static final String[] STAR = {
            "..#..",
            "#####",
            ".###.",
            ".#.#.",
            "#...#"
    };

    private TeamFlags() {
    }

    /** Ширина занятого места: полотнище w плюс древко и рамка. */
    public static int footprintW(int w) {
        return w + 3;
    }

    /** Высота занятого места: полотнище h плюс рамка. */
    public static int footprintH(int h) {
        return h + 2;
    }

    /** Рисует флаг; (x, y) — левый верхний угол, w x h — размер самого полотнища (не меньше 7 x 5). */
    public static void draw(GuiGraphics g, int x, int y, KillTeam team, int w, int h) {
        int fx = x + 2;
        int fy = y + 1;
        // Тёмная рамка и древко.
        g.fill(x, y, x + w + 3, y + h + 2, 0xFF000000);
        g.fill(x + 1, fy, x + 2, fy + h, POLE);

        // Полотнище с лёгким объёмом.
        g.fill(fx, fy, fx + w, fy + h, 0xFF000000 | team.color);
        g.fillGradient(fx, fy, fx + w, fy + h, 0x33FFFFFF, 0x33000000);

        if (team == KillTeam.ALLIANCE) {
            int t = h >= 8 ? 2 : 1;
            int vx = fx + Math.max(1, w * 3 / 8 - t / 2);
            int hy = fy + (h - t) / 2;
            g.fill(vx, fy, vx + t, fy + h, WHITE);
            g.fill(fx, hy, fx + w, hy + t, WHITE);
        } else {
            if (w >= 11 && h >= 7) {
                int sx = fx + (w - 5) / 2;
                int sy = fy + (h - 5) / 2;
                for (int r = 0; r < STAR.length; r++) {
                    for (int c = 0; c < STAR[r].length(); c++) {
                        if (STAR[r].charAt(c) == '#') {
                            g.fill(sx + c, sy + r, sx + c + 1, sy + r + 1, GOLD);
                        }
                    }
                }
            } else {
                int sx = fx + (w - 3) / 2;
                int sy = fy + (h - 3) / 2;
                g.fill(sx, sy + 1, sx + 3, sy + 2, GOLD);
                g.fill(sx + 1, sy, sx + 2, sy + 3, GOLD);
            }
        }
    }
}
