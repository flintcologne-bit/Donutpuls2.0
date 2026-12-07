package dev.donutpulse;

import dev.donutpulse.compat.Compat;
import dev.donutpulse.core.ClientModule;
import dev.donutpulse.core.ModuleManager;
import dev.donutpulse.core.Session;
import dev.donutpulse.economy.PayStats;
import dev.donutpulse.gui.DonutScreen;
import dev.donutpulse.modules.AfkModule;
import dev.donutpulse.modules.AutoPayModule;
import dev.donutpulse.modules.ChatAlertsModule;
import dev.donutpulse.modules.FarmModule;
import dev.donutpulse.modules.InventoryModule;
import dev.donutpulse.modules.MiningModule;
import dev.donutpulse.modules.StatusModule;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import org.lwjgl.glfw.GLFW;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Einstiegspunkt (rein clientseitig). Registriert Module, Hotkeys und Events.
 * Neues Modul = eine Klasse + eine Zeile in {@link #registerModules()}.
 */
public final class DonutPulseClient implements ClientModInitializer {
    public static final String MOD_ID = "donutpulse";
    public static final String VERSION = "2.0.0";
    public static final Logger LOG = LoggerFactory.getLogger("DonutPulse");

    private static KeyMapping openGuiKey;

    @Override
    public void onInitializeClient() {
        ModuleManager mm = ModuleManager.get();
        step("Module registrieren", this::registerModules);
        step("Config laden", () -> {
            mm.load();
            PayStats.load();
        });
        step("Hotkeys", this::registerKeys);
        step("Events", this::registerEvents);
        step("HUD", () -> Compat.hud("mining_status", g -> {
            if (MiningModule.INSTANCE != null) {
                MiningModule.INSTANCE.renderHud(g);
            }
        }));
        step("Module starten", mm::startEnabledModules);
        LOG.info("[DonutPulse] {} geladen ({} Module)", VERSION, mm.modules().size());
    }

    private static void step(String what, Runnable r) {
        try {
            r.run();
        } catch (Throwable t) {
            LOG.error("[DonutPulse] Fehler beim Schritt '{}' - der Rest laeuft weiter", what, t);
        }
    }

    // ------------------------------------------------------------------ Module (neues Modul = hier eine Zeile)
    private void registerModules() {
        ModuleManager mm = ModuleManager.get();
        mm.register(new StatusModule());
        mm.register(new AutoPayModule());
        mm.register(new FarmModule());
        mm.register(new MiningModule());
        mm.register(new AfkModule());
        mm.register(new ChatAlertsModule());
        mm.register(new InventoryModule());
    }

    // ------------------------------------------------------------------ Hotkeys
    private void registerKeys() {
        openGuiKey = KeyBindingHelper.registerKeyBinding(Compat.key("key.donutpulse.open_gui", GLFW.GLFW_KEY_RIGHT_SHIFT));
        for (ClientModule m : ModuleManager.get().modules()) {
            if (m.hasHotkey()) {
                m.setHotkeyMapping(KeyBindingHelper.registerKeyBinding(Compat.key("key.donutpulse." + m.id, m.defaultHotkey())));
            }
        }
    }

    public static KeyMapping openGuiKey() {
        return openGuiKey;
    }

    // ------------------------------------------------------------------ Events
    private void registerEvents() {
        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            try {
                Session.capture(mc);
                if (openGuiKey != null) {
                    while (openGuiKey.consumeClick()) {
                        if (mc.screen == null) {
                            mc.setScreen(new DonutScreen());
                        }
                    }
                }
                for (ClientModule m : ModuleManager.get().modules()) {
                    KeyMapping km = m.hotkeyMapping();
                    if (km != null) {
                        while (km.consumeClick()) {
                            ModuleManager.safe(m.id + ".onHotkey", m::onHotkey);
                        }
                    }
                }
                ModuleManager.get().tick(mc);
            } catch (Throwable t) {
                LOG.error("[DonutPulse] Fehler im Tick", t);
            }
        });

        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> {
            try {
                Session.joined(client);
                ModuleManager.get().join(client);
            } catch (Throwable t) {
                LOG.error("[DonutPulse] Fehler beim Beitritt", t);
            }
        });
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            try {
                ModuleManager.get().disconnect(client); // Module brauchen noch die Session-Daten
            } catch (Throwable t) {
                LOG.error("[DonutPulse] Fehler beim Disconnect", t);
            } finally {
                Session.left();
            }
        });
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> {
            try {
                ModuleManager.get().shutdown(client);
            } catch (Throwable t) {
                LOG.error("[DonutPulse] Fehler beim Beenden", t);
            }
        });

        // Systemnachrichten (z. B. /bal-Antwort, Serverhinweise) und Spielerchat.
        ClientReceiveMessageEvents.GAME.register((message, overlay) -> {
            if (!overlay) {
                forwardChat(message.getString());
            }
        });
        ClientReceiveMessageEvents.CHAT.register((message, signed, sender, params, receivedAt) ->
                forwardChat(message.getString()));
    }

    private static void forwardChat(String text) {
        try {
            ModuleManager.get().chat(text);
        } catch (Throwable t) {
            LOG.error("[DonutPulse] Fehler im Chat-Hook", t);
        }
    }

    /** Fuer die GUI: Minecraft-Instanz. */
    public static Minecraft mc() {
        return Minecraft.getInstance();
    }
}
