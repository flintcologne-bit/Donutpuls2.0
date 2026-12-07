package dev.donutpulse.core;

import dev.donutpulse.DonutPulseClient;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Gemeinsamer Thread-Pool fuer alle asynchronen Aufgaben (Netzwerk, Wartezeiten). Daemon-Threads. */
public final class Workers {
    private Workers() {
    }

    private static final ExecutorService POOL = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "donutpulse-worker");
        t.setDaemon(true);
        return t;
    });

    /** Fuehrt {@code r} im Hintergrund aus; Fehler werden geloggt und nie weitergereicht. */
    public static void run(String what, Runnable r) {
        POOL.execute(() -> {
            try {
                r.run();
            } catch (Throwable t) {
                DonutPulseClient.LOG.error("[DonutPulse] Fehler im Hintergrundthread ({})", what, t);
            }
        });
    }

    /** Schlaeft in kleinen Scheiben, bricht ab sobald {@code stop} true liefert. Gibt false zurueck, wenn abgebrochen. */
    public static boolean sleep(long ms, java.util.function.BooleanSupplier stop) {
        long end = System.currentTimeMillis() + ms;
        while (System.currentTimeMillis() < end) {
            if (stop != null && stop.getAsBoolean()) {
                return false;
            }
            try {
                Thread.sleep(Math.min(100, Math.max(1, end - System.currentTimeMillis())));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return stop == null || !stop.getAsBoolean();
    }
}
