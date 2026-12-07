package dev.donutpulse.core;

import com.google.gson.JsonObject;

import java.util.Objects;

/**
 * Basisklasse fuer eine einzelne Einstellung eines Moduls.
 * Konkrete Typen (Bool, Int, Str, Choice, Liste, Aktion) stehen in {@link Settings}.
 */
public abstract class Setting<T> {
    public final String key;
    public final String label;
    public final T defaultValue;
    protected T value;
    private Runnable listener;
    private String hint = "";

    protected Setting(String key, String label, T defaultValue) {
        this.key = key;
        this.label = label;
        this.defaultValue = defaultValue;
        this.value = defaultValue;
    }

    public T get() {
        return value;
    }

    /** Setzt den Wert (validiert) und benachrichtigt den Listener, falls sich etwas geaendert hat. */
    public void set(T v) {
        T n = sanitize(v);
        if (!Objects.equals(n, value)) {
            value = n;
            fireChanged();
        }
    }

    protected T sanitize(T v) {
        return v;
    }

    public void setListener(Runnable r) {
        this.listener = r;
    }

    protected void fireChanged() {
        Runnable l = listener;
        if (l != null) {
            try {
                l.run();
            } catch (Throwable t) {
                dev.donutpulse.DonutPulseClient.LOG.error("[DonutPulse] Fehler im Settings-Listener ({})", key, t);
            }
        }
    }

    public String hint() {
        return hint;
    }

    public Setting<T> withHint(String h) {
        this.hint = h == null ? "" : h;
        return this;
    }

    /** Schreibt den Wert in das JSON-Objekt (unter {@link #key}). */
    public abstract void save(JsonObject out);

    /** Liest den Wert aus dem JSON-Objekt (ohne Listener auszuloesen). */
    public abstract void load(JsonObject in);
}
