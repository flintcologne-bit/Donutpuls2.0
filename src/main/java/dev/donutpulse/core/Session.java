package dev.donutpulse.core;

import net.minecraft.client.Minecraft;

/**
 * Verbindungs-Zustand, der von Worker-Threads gelesen werden darf (alles volatile).
 * Wird ausschliesslich auf dem Client-Thread geschrieben.
 */
public final class Session {
    private Session() {
    }

    public static volatile boolean connected;
    /** Minecraft-Accountname (steht in JEDER Discord-Nachricht). */
    public static volatile String account = "unbekannt";
    public static volatile String server = "-";
    public static volatile long joinTimeMs;

    /** Merkt sich den Accountnamen (jeden Tick billig aufrufbar). */
    public static void capture(Minecraft mc) {
        try {
            String n = mc.getUser().getName();
            if (n != null && !n.isEmpty()) {
                account = n;
            }
        } catch (Throwable ignored) {
        }
    }

    public static void joined(Minecraft mc) {
        capture(mc);
        String s = "Singleplayer / LAN";
        try {
            if (mc.getCurrentServer() != null && mc.getCurrentServer().ip != null) {
                s = mc.getCurrentServer().ip;
            }
        } catch (Throwable ignored) {
        }
        server = s;
        joinTimeMs = System.currentTimeMillis();
        connected = true;
    }

    public static void left() {
        connected = false;
    }
}
