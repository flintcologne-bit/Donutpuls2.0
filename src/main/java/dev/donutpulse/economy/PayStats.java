package dev.donutpulse.economy;

import com.google.gson.JsonObject;
import dev.donutpulse.core.ModuleManager;

import java.time.LocalDate;

/** Zaehler fuer per Auto Pay BESTAETIGT gesendetes Geld (insgesamt und pro Tag). Dauerhaft gespeichert. */
public final class PayStats {
    private PayStats() {
    }

    private static long total;
    private static long today;
    private static String todayDate = LocalDate.now().toString();

    public static synchronized void load() {
        try {
            JsonObject s = ModuleManager.get().state("economy");
            total = s.has("totalSent") ? s.get("totalSent").getAsLong() : 0L;
            today = s.has("todaySent") ? s.get("todaySent").getAsLong() : 0L;
            todayDate = s.has("todayDate") ? s.get("todayDate").getAsString() : LocalDate.now().toString();
        } catch (Throwable t) {
            total = 0;
            today = 0;
            todayDate = LocalDate.now().toString();
        }
        rollDay();
    }

    private static void rollDay() {
        String now = LocalDate.now().toString();
        if (!now.equals(todayDate)) {
            todayDate = now;
            today = 0;
        }
    }

    public static synchronized long total() {
        return total;
    }

    public static synchronized long today() {
        rollDay();
        return today;
    }

    /** Nur nach einer BESTAETIGTEN Zahlung aufrufen. */
    public static synchronized void addConfirmed(long amount) {
        rollDay();
        total += amount;
        today += amount;
        JsonObject s = ModuleManager.get().state("economy");
        s.addProperty("totalSent", total);
        s.addProperty("todaySent", today);
        s.addProperty("todayDate", todayDate);
        ModuleManager.get().save();
    }
}
