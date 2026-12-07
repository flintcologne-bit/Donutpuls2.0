package dev.donutpulse.economy;

import dev.donutpulse.core.Chat;
import dev.donutpulse.core.Nums;
import dev.donutpulse.core.Session;
import dev.donutpulse.core.Workers;
import net.minecraft.client.Minecraft;

import java.util.List;
import java.util.OptionalLong;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.BooleanSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Liest den Kontostand - entweder aus der Scoreboard-Sidebar oder per Befehl (/bal) aus der Chat-Antwort.
 * <ul>
 *   <li>Nur Werte ab {@link #MIN_VALID} (100.000) zaehlen; kleinere gelten als Fehllesung und werden wiederholt.</li>
 *   <li>Abfragen laufen nacheinander (Lock), damit sich Status-Update und Auto Pay nicht in die Quere kommen.</li>
 *   <li>Blockierend - nur von Worker-Threads aufrufen.</li>
 * </ul>
 */
public final class BalanceService {
    private BalanceService() {
    }

    public static final long MIN_VALID = 100_000L;

    public enum Mode {SCOREBOARD, COMMAND}

    public record Reading(long value, long timeMs, String source) {
    }

    public record Result(Long value, String error) {
        public boolean ok() {
            return value != null;
        }
    }

    /**
     * @param command         Befehl ohne Slash, z. B. "bal"
     * @param sidebarPattern  Regex fuer Sidebar-Zeilen (Gruppe 1 = Zahl, sonst ganzer Treffer)
     * @param responsePattern Regex fuer die Chat-Antwort (Gruppe 1 = Zahl, sonst ganzer Treffer)
     * @param allowCache      true: eine Messung juenger als minGapMs wiederverwenden (Status-Update); false: immer frisch (Auto Pay)
     */
    public record Config(String command, Pattern sidebarPattern, Pattern responsePattern, int retries,
                         long timeoutMs, long minGapMs, boolean allowCache) {
    }

    /** Letzte erfolgreiche Messung (fuer die GUI). */
    public static volatile Reading last;
    public static volatile String lastError;
    public static volatile long lastErrorAt;

    private static final ReentrantLock LOCK = new ReentrantLock();

    // ------------------------------------------------------------------ Chat-Eingang
    private static final class Pending {
        final Pattern pattern;
        final CompletableFuture<Long> future = new CompletableFuture<>();

        Pending(Pattern p) {
            this.pattern = p;
        }
    }

    private static volatile Pending pending;

    /** Wird vom ModuleManager fuer jede Chatzeile aufgerufen (Client-Thread). */
    public static void onChat(String text) {
        Pending p = pending;
        if (p == null || p.future.isDone()) {
            return;
        }
        OptionalLong v = extract(p.pattern, text);
        if (v.isPresent()) {
            p.future.complete(v.getAsLong());
        }
    }

    private static OptionalLong extract(Pattern pattern, String text) {
        Matcher m = pattern.matcher(text);
        while (m.find()) {
            String g = m.groupCount() >= 1 && m.group(1) != null ? m.group(1) : m.group();
            OptionalLong v = Nums.parse(g);
            if (v.isPresent()) {
                return v;
            }
        }
        return OptionalLong.empty();
    }

    // ------------------------------------------------------------------ Lesen
    public static Result read(Mode mode, Config c, BooleanSupplier cancelled) {
        if (!Session.connected) {
            return fail("Nicht mit einem Server verbunden");
        }
        Reading cached = last;
        if (c.allowCache() && cached != null && System.currentTimeMillis() - cached.timeMs() < c.minGapMs()) {
            return new Result(cached.value(), null);
        }
        try {
            if (!LOCK.tryLock(40, TimeUnit.SECONDS)) {
                return fail("Eine andere Kontostandabfrage blockiert");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return fail("Abgebrochen");
        }
        try {
            String lastErr = "unbekannter Fehler";
            int tries = Math.max(0, c.retries()) + 1;
            for (int i = 0; i < tries; i++) {
                if (cancelled.getAsBoolean()) {
                    return fail("Abgebrochen");
                }
                if (!Session.connected) {
                    return fail("Verbindung getrennt");
                }
                Object[] r = mode == Mode.SCOREBOARD ? tryScoreboard(c) : tryCommand(c, cancelled);
                if (r[0] != null) {
                    long v = (Long) r[0];
                    last = new Reading(v, System.currentTimeMillis(), mode == Mode.SCOREBOARD ? "Scoreboard" : "/" + c.command());
                    lastError = null;
                    return new Result(v, null);
                }
                lastErr = (String) r[1];
                if (i < tries - 1 && !Workers.sleep(1500, cancelled)) {
                    return fail("Abgebrochen");
                }
            }
            return fail(lastErr + (tries > 1 ? " (nach " + tries + " Versuchen)" : ""));
        } finally {
            LOCK.unlock();
        }
    }

    private static Result fail(String msg) {
        lastError = msg;
        lastErrorAt = System.currentTimeMillis();
        return new Result(null, msg);
    }

    /** @return {Long wert | null, String fehler} */
    private static Object[] tryScoreboard(Config c) {
        try {
            Minecraft mc = Minecraft.getInstance();
            List<String> lines = Chat.onClient(() -> ScoreboardReader.lines(mc), 3000);
            if (lines.isEmpty()) {
                return new Object[]{null, "Keine Scoreboard-Sidebar sichtbar"};
            }
            long tooSmall = -1;
            for (String line : lines) {
                OptionalLong v = extract(c.sidebarPattern(), line);
                if (v.isPresent()) {
                    if (v.getAsLong() >= MIN_VALID) {
                        return new Object[]{v.getAsLong(), null};
                    }
                    tooSmall = v.getAsLong();
                }
            }
            if (tooSmall >= 0) {
                return new Object[]{null, "Wert " + Nums.grouped(tooSmall) + " liegt unter " + Nums.grouped(MIN_VALID) + " (Fehllesung)"};
            }
            return new Object[]{null, "Kein Kontostand in der Sidebar gefunden (" + lines.size() + " Zeilen, Regex pruefen)"};
        } catch (Throwable t) {
            return new Object[]{null, "Sidebar nicht lesbar: " + t.getClass().getSimpleName()};
        }
    }

    private static Object[] tryCommand(Config c, BooleanSupplier cancelled) {
        Pending p = new Pending(c.responsePattern());
        pending = p;
        try {
            Minecraft mc = Minecraft.getInstance();
            String cmd = c.command().trim();
            if (cmd.startsWith("/")) {
                cmd = cmd.substring(1);
            }
            if (cmd.isEmpty()) {
                return new Object[]{null, "Kein Befehl fuer die Kontostandabfrage eingestellt"};
            }
            final String command = cmd;
            Boolean sent = Chat.onClient(() -> {
                if (mc.player == null || mc.player.connection == null) {
                    return false;
                }
                mc.player.connection.sendCommand(command);
                return true;
            }, 3000);
            if (!sent) {
                return new Object[]{null, "Spieler nicht bereit"};
            }
            long deadline = System.currentTimeMillis() + c.timeoutMs();
            while (true) {
                if (cancelled.getAsBoolean()) {
                    return new Object[]{null, "Abgebrochen"};
                }
                long left = deadline - System.currentTimeMillis();
                if (left <= 0) {
                    throw new TimeoutException();
                }
                try {
                    long v = p.future.get(Math.min(left, 250), TimeUnit.MILLISECONDS);
                    if (v >= MIN_VALID) {
                        return new Object[]{v, null};
                    }
                    return new Object[]{null, "Wert " + Nums.grouped(v) + " liegt unter " + Nums.grouped(MIN_VALID) + " (Fehllesung)"};
                } catch (TimeoutException slice) {
                    // weiter warten bis zum Gesamt-Timeout
                }
            }
        } catch (TimeoutException e) {
            return new Object[]{null, "Keine /" + c.command().replaceFirst("^/", "") + "-Antwort innerhalb von " + (c.timeoutMs() / 1000) + " s"};
        } catch (Throwable t) {
            return new Object[]{null, "Abfrage fehlgeschlagen: " + t.getClass().getSimpleName()};
        } finally {
            pending = null;
        }
    }
}
