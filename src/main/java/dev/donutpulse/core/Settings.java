package dev.donutpulse.core;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Die konkreten Setting-Typen: Bool, Int (min/max), Str, Choice, Liste und Aktions-Button. */
public final class Settings {
    private Settings() {
    }

    private static boolean prim(JsonObject o, String k) {
        return o.has(k) && o.get(k).isJsonPrimitive();
    }

    // ------------------------------------------------------------------ Bool
    public static final class BoolSetting extends Setting<Boolean> {
        public BoolSetting(String key, String label, boolean def) {
            super(key, label, def);
        }

        @Override
        public void save(JsonObject out) {
            out.addProperty(key, value);
        }

        @Override
        public void load(JsonObject in) {
            if (prim(in, key)) {
                try {
                    value = in.get(key).getAsBoolean();
                } catch (Exception ignored) {
                }
            }
        }
    }

    // ------------------------------------------------------------------- Int
    public static final class IntSetting extends Setting<Integer> {
        public final int min;
        public final int max;
        /** Prozent-Regler 0-100 in 5er-Schritten (GUI zeigt einen Regler statt eines Eingabefeldes). */
        public final boolean percent;
        public final String unit;

        public IntSetting(String key, String label, int def, int min, int max, boolean percent, String unit) {
            super(key, label, def);
            this.min = min;
            this.max = max;
            this.percent = percent;
            this.unit = unit == null ? "" : unit;
            this.value = clamp(def);
        }

        private int clamp(int v) {
            if (percent) {
                v = Math.round(v / 5f) * 5;
            }
            return Math.max(min, Math.min(max, v));
        }

        @Override
        protected Integer sanitize(Integer v) {
            return clamp(v == null ? defaultValue : v);
        }

        @Override
        public void save(JsonObject out) {
            out.addProperty(key, value);
        }

        @Override
        public void load(JsonObject in) {
            if (prim(in, key)) {
                try {
                    value = clamp(in.get(key).getAsInt());
                } catch (Exception ignored) {
                }
            }
        }
    }

    // ------------------------------------------------------------------- Str
    public static final class StrSetting extends Setting<String> {
        /** Geheime Werte (z. B. Webhook-URL) werden in der GUI maskiert. */
        public final boolean secret;

        public StrSetting(String key, String label, String def, boolean secret) {
            super(key, label, def);
            this.secret = secret;
        }

        @Override
        protected String sanitize(String v) {
            if (v == null) {
                return "";
            }
            return v.length() > 600 ? v.substring(0, 600) : v;
        }

        @Override
        public void save(JsonObject out) {
            out.addProperty(key, value);
        }

        @Override
        public void load(JsonObject in) {
            if (prim(in, key)) {
                value = sanitize(in.get(key).getAsString());
            }
        }
    }

    // ---------------------------------------------------------------- Choice
    public static final class ChoiceSetting extends Setting<String> {
        public final List<String> options;

        public ChoiceSetting(String key, String label, String def, List<String> options) {
            super(key, label, def);
            this.options = List.copyOf(options);
        }

        @Override
        protected String sanitize(String v) {
            return v != null && options.contains(v) ? v : defaultValue;
        }

        public int index() {
            return Math.max(0, options.indexOf(value));
        }

        @Override
        public void save(JsonObject out) {
            out.addProperty(key, value);
        }

        @Override
        public void load(JsonObject in) {
            if (prim(in, key)) {
                value = sanitize(in.get(key).getAsString());
            }
        }
    }

    // ----------------------------------------------------------------- Liste
    public static final class ListSetting extends Setting<List<String>> {
        public ListSetting(String key, String label, List<String> def) {
            super(key, label, List.copyOf(def));
        }

        @Override
        protected List<String> sanitize(List<String> v) {
            return v == null ? List.of() : Collections.unmodifiableList(new ArrayList<>(v));
        }

        public void add(String entry) {
            if (entry == null || entry.isBlank()) {
                return;
            }
            List<String> n = new ArrayList<>(value);
            if (!n.contains(entry.trim())) {
                n.add(entry.trim());
                set(n);
            }
        }

        public void remove(int index) {
            if (index >= 0 && index < value.size()) {
                List<String> n = new ArrayList<>(value);
                n.remove(index);
                set(n);
            }
        }

        @Override
        public void save(JsonObject out) {
            JsonArray a = new JsonArray();
            for (String s : value) {
                a.add(s);
            }
            out.add(key, a);
        }

        @Override
        public void load(JsonObject in) {
            if (in.has(key) && in.get(key).isJsonArray()) {
                List<String> n = new ArrayList<>();
                for (JsonElement e : in.getAsJsonArray(key)) {
                    if (e.isJsonPrimitive()) {
                        n.add(e.getAsString());
                    }
                }
                value = Collections.unmodifiableList(n);
            }
        }
    }

    // ---------------------------------------------------------------- Aktion
    /** Button ohne Wert. {@code danger=true} faerbt ihn rot (z. B. Not-Aus). */
    public static final class ActionSetting extends Setting<Void> {
        public final Runnable action;
        public final boolean danger;

        public ActionSetting(String key, String label, boolean danger, Runnable action) {
            super(key, label, null);
            this.action = action;
            this.danger = danger;
        }

        public void run() {
            try {
                action.run();
            } catch (Throwable t) {
                dev.donutpulse.DonutPulseClient.LOG.error("[DonutPulse] Fehler in Aktion {}", key, t);
            }
        }

        @Override
        public void save(JsonObject out) {
        }

        @Override
        public void load(JsonObject in) {
        }
    }
}
