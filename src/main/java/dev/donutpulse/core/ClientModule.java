package dev.donutpulse.core;

import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Basisklasse aller Module.
 * <p>
 * Ein neues Modul = eine Unterklasse (Settings im Konstruktor anlegen, benoetigte Hooks ueberschreiben)
 * plus eine Zeile in {@code DonutPulseClient#registerModules()}.
 * <p>
 * Alle Hooks werden vom {@link ModuleManager} nur aufgerufen, wenn das Modul eingeschaltet ist,
 * und jeweils in try/catch (Throwable) gekapselt.
 */
public abstract class ClientModule {
    public final String id;
    public final String name;
    public final String description;
    public final Category category;

    private final boolean defaultEnabled;
    private boolean enabled;
    private final List<Setting<?>> settings = new ArrayList<>();

    private int defaultHotkey = GLFW.GLFW_KEY_UNKNOWN;
    private boolean hasHotkey;
    /** Wird beim Start von DonutPulseClient gesetzt, falls das Modul einen Hotkey deklariert. */
    private KeyMapping hotkeyMapping;

    public final void setHotkeyMapping(KeyMapping km) {
        this.hotkeyMapping = km;
    }

    protected ClientModule(String id, String name, String description, Category category, boolean defaultEnabled) {
        this.id = id;
        this.name = name;
        this.description = description;
        this.category = category;
        this.defaultEnabled = defaultEnabled;
        this.enabled = defaultEnabled;
    }

    // ------------------------------------------------------------------ Zustand
    public final boolean isEnabled() {
        return enabled;
    }

    final void setEnabledRaw(boolean on) {
        this.enabled = on;
    }

    public final boolean defaultEnabled() {
        return defaultEnabled;
    }

    public final List<Setting<?>> settings() {
        return Collections.unmodifiableList(settings);
    }

    // ------------------------------------------------------------------ Hotkey
    /** Deklariert einen eigenen Hotkey (aenderbar unter Optionen > Steuerung > DonutPulse). */
    protected final void hotkey(int defaultKey) {
        this.hasHotkey = true;
        this.defaultHotkey = defaultKey;
    }

    public final boolean hasHotkey() {
        return hasHotkey;
    }

    public final int defaultHotkey() {
        return defaultHotkey;
    }

    public final KeyMapping hotkeyMapping() {
        return hotkeyMapping;
    }

    /** Standard: Hotkey schaltet das Modul um. Module koennen das ueberschreiben (z. B. Auto Pay = nur Stopp). */
    public void onHotkey() {
        ModuleManager.get().toggle(this);
    }

    // ------------------------------------------------------------------ Settings-Helfer
    protected final <S extends Setting<?>> S add(S s) {
        settings.add(s);
        return s;
    }

    protected final Settings.BoolSetting bool(String key, String label, boolean def) {
        return add(new Settings.BoolSetting(key, label, def));
    }

    protected final Settings.IntSetting integer(String key, String label, int def, int min, int max, String unit) {
        return add(new Settings.IntSetting(key, label, def, min, max, false, unit));
    }

    /** Regler 0-100 % in 5%-Schritten. */
    protected final Settings.IntSetting percent(String key, String label, int def) {
        return add(new Settings.IntSetting(key, label, def, 0, 100, true, "%"));
    }

    protected final Settings.StrSetting str(String key, String label, String def) {
        return add(new Settings.StrSetting(key, label, def, false));
    }

    protected final Settings.ChoiceSetting choice(String key, String label, String def, String... options) {
        return add(new Settings.ChoiceSetting(key, label, def, List.of(options)));
    }

    protected final Settings.ListSetting list(String key, String label, String... defaults) {
        return add(new Settings.ListSetting(key, label, List.of(defaults)));
    }

    protected final Settings.ActionSetting action(String key, String label, Runnable r) {
        return add(new Settings.ActionSetting(key, label, false, r));
    }

    protected final Settings.ActionSetting dangerAction(String key, String label, Runnable r) {
        return add(new Settings.ActionSetting(key, label, true, r));
    }

    // ------------------------------------------------------------------ Hooks
    public void onEnable() {
    }

    public void onDisable() {
    }

    /** Jeden Client-Tick (auch im Hauptmenue; Module pruefen selbst auf mc.player/mc.level). */
    public void onTick(Minecraft mc) {
    }

    /** Eingehende Chat-/Systemnachricht (Klartext, ohne Formatierungscodes). */
    public void onChat(String text) {
    }

    public void onJoin(Minecraft mc) {
    }

    public void onDisconnect(Minecraft mc) {
    }

    /** Das Spiel wird beendet (letzte Chance fuer ausstehende Meldungen). */
    public void onShutdown(Minecraft mc) {
    }

    /** Eine Einstellung wurde in der GUI geaendert. */
    public void onConfigChanged(String settingKey) {
    }

    /** Zusatzzeilen fuer die GUI (Statusanzeigen, Zaehler). Wird pro Frame abgefragt - schnell halten. */
    public List<String> infoLines() {
        return List.of();
    }

    protected static Minecraft mc() {
        return Minecraft.getInstance();
    }
}
