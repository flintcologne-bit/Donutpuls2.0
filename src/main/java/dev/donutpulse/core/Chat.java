package dev.donutpulse.core;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/** Kleine Helfer: Chat-Hinweise (rein lokal) und Ausfuehrung auf dem Client-Thread. */
public final class Chat {
    private Chat() {
    }

    private static Component prefix(ChatFormatting color, String text) {
        return Component.literal("[DonutPulse] ").withStyle(ChatFormatting.LIGHT_PURPLE)
                .append(Component.literal(text).withStyle(color));
    }

    private static void show(ChatFormatting color, String text) {
        Minecraft mc = Minecraft.getInstance();
        mc.execute(() -> {
            try {
                if (mc.player != null) {
                    mc.player.displayClientMessage(prefix(color, text), false);
                }
            } catch (Throwable ignored) {
            }
        });
    }

    public static void info(String text) {
        show(ChatFormatting.GRAY, text);
    }

    public static void good(String text) {
        show(ChatFormatting.GREEN, text);
    }

    public static void warn(String text) {
        show(ChatFormatting.RED, text);
    }

    /** Fuehrt {@code c} auf dem Client-Thread aus und wartet (nur von Worker-Threads aufrufen!). */
    public static <T> T onClient(Callable<T> c, long timeoutMs) throws Exception {
        CompletableFuture<T> f = new CompletableFuture<>();
        Minecraft.getInstance().execute(() -> {
            try {
                f.complete(c.call());
            } catch (Throwable t) {
                f.completeExceptionally(t);
            }
        });
        return f.get(timeoutMs, TimeUnit.MILLISECONDS);
    }
}
