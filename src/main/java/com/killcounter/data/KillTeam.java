package com.killcounter.data;

import net.minecraft.ChatFormatting;

/**
 * Две команды. Чтобы переименовать — поменяй title и full (и key, если хочешь другое слово в командах).
 * color — RGB цвета команды в интерфейсе, format — цвет в чате.
 */
public enum KillTeam {
    /** Восточный блок: короткое название. */
    PACT("rubezh", "Рубеж", "Восточный союз «Рубеж»", 0xFF5A36, ChatFormatting.RED),
    /** Западный блок. */
    ALLIANCE("egida", "Эгида", "Западный союз «Эгида»", 0x3CC8FF, ChatFormatting.AQUA);

    public final String key;
    public final String title;
    /** Полное название для чата и итогов. */
    public final String full;
    public final int color;
    public final ChatFormatting format;

    KillTeam(String key, String title, String full, int color, ChatFormatting format) {
        this.key = key;
        this.title = title;
        this.full = full;
        this.color = color;
        this.format = format;
    }

    /** Команда по номеру или null, если игрок вне команд (-1). */
    public static KillTeam byId(int id) {
        KillTeam[] all = values();
        return id >= 0 && id < all.length ? all[id] : null;
    }
}
