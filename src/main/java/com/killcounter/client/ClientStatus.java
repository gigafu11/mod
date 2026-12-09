package com.killcounter.client;

import com.killcounter.network.StatusPacket;

/** Последняя надпись про захват на стороне клиента. Показывается 2,5 секунды. */
public class ClientStatus {
    public static volatile String text = "";
    public static volatile int rgb = 0xFFFFFF;
    /** Процент захвата или -1, если полоски не нужно. */
    public static volatile int percent = -1;
    public static volatile long until = 0L;

    public static void set(StatusPacket p) {
        text = p.text();
        rgb = p.rgb();
        percent = p.percent();
        until = System.currentTimeMillis() + 2500L;
    }

    public static void clear() {
        text = "";
        until = 0L;
    }
}
