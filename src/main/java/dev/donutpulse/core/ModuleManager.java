package dev.donutpulse.core;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.donutpulse.DonutPulseClient;
import dev.donutpulse.economy.BalanceService;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Registriert Module, laedt/speichert config/donutpulse.json und reicht Events weiter.
 * Jeder Hook-Aufruf laeuft in try/catch (Throwable): ein Fehler in einem Modul trifft nie andere Module oder Minecraft.
 */
public final class ModuleManager {
    private static final ModuleManager INSTANCE = new ModuleManager();
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    public static ModuleManager get() {
        return INSTANCE;
    }

    private final List<ClientModule> modules = new ArrayList<>();
    private final Map<String, ClientModule> byId = new HashMap<>();
    private final Path configPath = FabricLoader.getInstance().getConfigDir().resolve("donutpulse.json");
    private JsonObject root = new JsonObject();

    private ModuleManager() {
    }

    // ------------------------------------------------------------------ Registrierung
    public void register(ClientModule m) {
        if (byId.containsKey(m.id)) {
            throw new IllegalStateException("Doppelte Modul-ID: " + m.id);
        }
        modules.add(m);
        byId.put(m.id, m);
        for (Setting<?> s : m.settings()) {
            s.setListener(() -> safe(m.id + ".onConfigChanged", () -> {
                if (m.isEnabled()) {
                    m.onConfigChanged(s.key);
                }
            }));
        }
    }

    public List<ClientModule> modules() {
        return modules;
    }

    public ClientModule byId(String id) {
        return byId.get(id);
    }

    public List<ClientModule> in(Category c) {
        List<ClientModule> r = new ArrayList<>();
        for (ClientModule m : modules) {
            if (m.category == c) {
                r.add(m);
            }
        }
        return r;
    }

    public int enabledCount() {
        int n = 0;
        for (ClientModule m : modules) {
            if (m.isEnabled()) {
                n++;
            }
        }
        return n;
    }

    // ------------------------------------------------------------------ Config
    public synchronized void load() {
        root = new JsonObject();
        try {
            if (Files.exists(configPath)) {
                try (Reader r = Files.newBufferedReader(configPath, StandardCharsets.UTF_8)) {
                    JsonElement e = JsonParser.parseReader(r);
                    if (e.isJsonObject()) {
                        root = e.getAsJsonObject();
                    }
                }
            }
        } catch (Throwable t) {
            DonutPulseClient.LOG.error("[DonutPulse] Config konnte nicht gelesen werden - nutze Standardwerte", t);
            root = new JsonObject();
        }

        JsonObject general = obj(root, "general");
        for (Setting<?> s : GeneralSettings.ALL) {
            safe("load general " + s.key, () -> s.load(general));
        }
        JsonObject mods = obj(root, "modules");
        for (ClientModule m : modules) {
            JsonObject mo = obj(mods, m.id);
            boolean en = mo.has("enabled") && mo.get("enabled").isJsonPrimitive()
                    ? mo.get("enabled").getAsBoolean() : m.defaultEnabled();
            m.setEnabledRaw(en);
            JsonObject so = obj(mo, "settings");
            for (Setting<?> s : m.settings()) {
                safe("load " + m.id + "." + s.key, () -> s.load(so));
            }
        }
    }

    public synchronized void save() {
        try {
            JsonObject general = new JsonObject();
            for (Setting<?> s : GeneralSettings.ALL) {
                s.save(general);
            }
            root.add("general", general);

            JsonObject mods = new JsonObject();
            for (ClientModule m : modules) {
                JsonObject mo = new JsonObject();
                mo.addProperty("enabled", m.isEnabled());
                JsonObject so = new JsonObject();
                for (Setting<?> s : m.settings()) {
                    s.save(so);
                }
                mo.add("settings", so);
                mods.add(m.id, mo);
            }
            root.add("modules", mods);

            Files.createDirectories(configPath.getParent());
            Path tmp = configPath.resolveSibling("donutpulse.json.tmp");
            Files.writeString(tmp, GSON.toJson(root), StandardCharsets.UTF_8);
            try {
                Files.move(tmp, configPath, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException atomicFail) {
                Files.move(tmp, configPath, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (Throwable t) {
            DonutPulseClient.LOG.error("[DonutPulse] Config konnte nicht gespeichert werden", t);
        }
    }

    /** Persistenter Zustand eines Teilsystems (z. B. "economy"); wird mit {@link #save()} geschrieben. */
    public synchronized JsonObject state(String name) {
        return obj(obj(root, "state"), name);
    }

    private static JsonObject obj(JsonObject parent, String key) {
        JsonElement e = parent.get(key);
        if (e != null && e.isJsonObject()) {
            return e.getAsJsonObject();
        }
        JsonObject n = new JsonObject();
        parent.add(key, n);
        return n;
    }

    // ------------------------------------------------------------------ Ein/Aus
    public void setEnabled(ClientModule m, boolean on) {
        if (m.isEnabled() == on) {
            return;
        }
        m.setEnabledRaw(on);
        safe(m.id + (on ? ".onEnable" : ".onDisable"), () -> {
            if (on) {
                m.onEnable();
            } else {
                m.onDisable();
            }
        });
        if (!on) {
            // Ein abgeschaltetes Modul darf keine geteilten Werte mehr beanspruchen.
            SharedSettings.releaseAll(m.id);
        }
        save();
    }

    public void toggle(ClientModule m) {
        setEnabled(m, !m.isEnabled());
    }

    /** Nach dem Laden der Config: onEnable fuer alle bereits eingeschalteten Module. */
    public void startEnabledModules() {
        for (ClientModule m : modules) {
            if (m.isEnabled()) {
                safe(m.id + ".onEnable", m::onEnable);
            }
        }
    }

    // ------------------------------------------------------------------ Event-Weiterleitung
    public void tick(Minecraft mc) {
        for (ClientModule m : modules) {
            if (m.isEnabled()) {
                safe(m.id + ".onTick", () -> m.onTick(mc));
            }
        }
        safe("SharedSettings.tick", () -> SharedSettings.tick(mc));
    }

    public void chat(String text) {
        if (text == null || text.isEmpty()) {
            return;
        }
        safe("BalanceService.onChat", () -> BalanceService.onChat(text));
        for (ClientModule m : modules) {
            if (m.isEnabled()) {
                safe(m.id + ".onChat", () -> m.onChat(text));
            }
        }
    }

    public void join(Minecraft mc) {
        for (ClientModule m : modules) {
            if (m.isEnabled()) {
                safe(m.id + ".onJoin", () -> m.onJoin(mc));
            }
        }
    }

    public void disconnect(Minecraft mc) {
        for (ClientModule m : modules) {
            if (m.isEnabled()) {
                safe(m.id + ".onDisconnect", () -> m.onDisconnect(mc));
            }
            // Beim Disconnect werden alle geteilten Werte freigegeben (Module beanspruchen sie beim naechsten Join neu).
            SharedSettings.releaseAll(m.id);
        }
        safe("SharedSettings.tick", () -> SharedSettings.tick(mc));
    }

    public void shutdown(Minecraft mc) {
        for (ClientModule m : modules) {
            if (m.isEnabled()) {
                safe(m.id + ".onShutdown", () -> m.onShutdown(mc));
            }
        }
        safe("SharedSettings.restoreAll", () -> SharedSettings.restoreAll(mc));
        save();
    }

    // ------------------------------------------------------------------ Absicherung
    public static void safe(String what, Runnable r) {
        try {
            r.run();
        } catch (Throwable t) {
            DonutPulseClient.LOG.error("[DonutPulse] Fehler in {}", what, t);
        }
    }
}
