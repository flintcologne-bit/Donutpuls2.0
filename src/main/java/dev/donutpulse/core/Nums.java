package dev.donutpulse.core;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.util.Locale;
import java.util.OptionalLong;

/** Zahlen-Parser und -Formatierer (K/M/B/T-Suffixe, Geldbetraege, Dauer). */
public final class Nums {
    private Nums() {
    }

    /**
     * Liest Zahlen wie "1,234,567", "1.5M", "$2.3B", "750K". Komma = Tausendertrenner,
     * ausser bei "1,5M" (ein Komma, max. 2 Nachkommastellen, mit Suffix) - dann Dezimalkomma.
     */
    public static OptionalLong parse(String raw) {
        if (raw == null) {
            return OptionalLong.empty();
        }
        String s = raw.trim().replace("$", "").replace(" ", "").replace(" ", "");
        if (s.isEmpty()) {
            return OptionalLong.empty();
        }
        long mult = 1;
        char last = Character.toUpperCase(s.charAt(s.length() - 1));
        switch (last) {
            case 'K' -> mult = 1_000L;
            case 'M' -> mult = 1_000_000L;
            case 'B' -> mult = 1_000_000_000L;
            case 'T' -> mult = 1_000_000_000_000L;
            default -> {
            }
        }
        if (mult > 1) {
            s = s.substring(0, s.length() - 1);
            int c = s.indexOf(',');
            if (c >= 0 && c == s.lastIndexOf(',') && s.indexOf('.') < 0 && s.length() - c - 1 <= 2) {
                s = s.replace(',', '.');
            }
        }
        s = s.replace(",", "");
        if (s.indexOf('.') != s.lastIndexOf('.')) {
            s = s.replace(".", "");
        }
        try {
            BigDecimal bd = new BigDecimal(s).multiply(BigDecimal.valueOf(mult));
            return OptionalLong.of(bd.setScale(0, RoundingMode.DOWN).longValueExact());
        } catch (Exception e) {
            return OptionalLong.empty();
        }
    }

    /** "1,234,567" */
    public static String grouped(long v) {
        return String.format(Locale.US, "%,d", v);
    }

    /** "$1,234,567" */
    public static String money(long v) {
        return (v < 0 ? "-$" : "$") + grouped(Math.abs(v));
    }

    /** "1.23M" */
    public static String compact(long v) {
        long a = Math.abs(v);
        String sign = v < 0 ? "-" : "";
        if (a >= 1_000_000_000_000L) {
            return sign + String.format(Locale.US, "%.2fT", a / 1e12);
        }
        if (a >= 1_000_000_000L) {
            return sign + String.format(Locale.US, "%.2fB", a / 1e9);
        }
        if (a >= 1_000_000L) {
            return sign + String.format(Locale.US, "%.2fM", a / 1e6);
        }
        if (a >= 1_000L) {
            return sign + String.format(Locale.US, "%.1fK", a / 1e3);
        }
        return sign + a;
    }

    /** "$1,234,567 (1.23M)" */
    public static String moneyFull(long v) {
        return money(v) + " (" + compact(v) + ")";
    }

    /** Vorzeichenbehafteter Betrag fuer Gewinne: "+$1,000 (+1.0K)" */
    public static String signedMoney(long v) {
        String sign = v > 0 ? "+" : "";
        return sign + money(v) + " (" + (v > 0 ? "+" : "") + compact(v) + ")";
    }

    /** "2 h 05 min 10 s" */
    public static String duration(long ms) {
        Duration d = Duration.ofMillis(Math.max(0, ms));
        long h = d.toHours();
        long m = d.toMinutesPart();
        long s = d.toSecondsPart();
        if (h > 0) {
            return String.format(Locale.ROOT, "%d h %02d min %02d s", h, m, s);
        }
        if (m > 0) {
            return String.format(Locale.ROOT, "%d min %02d s", m, s);
        }
        return s + " s";
    }
}
