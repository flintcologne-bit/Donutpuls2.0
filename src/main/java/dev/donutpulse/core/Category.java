package dev.donutpulse.core;

/** Kategorien der Seitenleiste (Bereich "Modules"). */
public enum Category {
    STATUS("Status"),
    ECONOMY("Economy"),
    PERFORMANCE("Performance"),
    UTILITY("Utility");

    public final String label;

    Category(String label) {
        this.label = label;
    }
}
