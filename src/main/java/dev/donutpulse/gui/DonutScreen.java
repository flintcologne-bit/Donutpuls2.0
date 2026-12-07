package dev.donutpulse.gui;

import com.google.gson.JsonObject;
import dev.donutpulse.DonutPulseClient;
import dev.donutpulse.core.Category;
import dev.donutpulse.core.ClientModule;
import dev.donutpulse.core.GeneralSettings;
import dev.donutpulse.core.ModuleManager;
import dev.donutpulse.core.Setting;
import dev.donutpulse.core.Settings;
import dev.donutpulse.modules.AutoPayModule;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Die gemeinsame Oberflaeche aller Module (dunkles Fenster, abgerundet, violetter Akzent).
 * <p>
 * Aufbau: links Seitenleiste (Kategorien + Allgemein), rechts Kopfzeile mit Suche und Ansichtswechsel,
 * darunter immer sichtbare Schnellschalter (AFK Mode, Auto Pay, NOT-AUS) und die scrollbare Moduleliste.
 * <p>
 * Technik: "Immediate Mode" - Layout und Klickflaechen werden pro Frame neu berechnet. Eingabe-Methoden
 * tragen bewusst kein {@code @Override}: weicht die Signatur in einer MC-Version ab, kompiliert der Code
 * weiterhin (und der Fehler zeigt sich dann als nicht reagierende Eingabe statt als Build-Abbruch).
 */
public final class DonutScreen extends Screen {

    // ------------------------------------------------------------------ Seiten
    private enum Page {
        STATUS("Status", Category.STATUS),
        ECONOMY("Economy", Category.ECONOMY),
        PERFORMANCE("Performance", Category.PERFORMANCE),
        UTILITY("Utility", Category.UTILITY),
        SETTINGS("Settings", null),
        KEYBINDS("Keybinds", null);

        final String label;
        final Category category;

        Page(String label, Category category) {
            this.label = label;
            this.category = category;
        }
    }

    // Zustand, der zwischen Oeffnungen erhalten bleibt
    private static Page lastPage = Page.STATUS;
    private static boolean tiles;
    private static final Set<String> expanded = new HashSet<>();
    private static boolean uiStateLoaded;

    private Page page = lastPage;
    private String search = "";
    private float scroll;
    private int contentH;
    private String pendingScrollTo;
    private final Map<String, Integer> rowOffsets = new HashMap<>();

    // Klickflaechen des letzten Frames
    private interface Click {
        void run(int button, boolean shift);
    }

    private interface Wheel {
        boolean run(double dy);
    }

    private record Hit(int x1, int y1, int x2, int y2, Click click, Wheel wheel) {
    }

    private final List<Hit> hits = new ArrayList<>();
    private int lvx1, lvy1, lvx2, lvy2; // sichtbarer Bereich der Liste
    private Font f;

    // Texteingabe
    private static final Object SEARCH = new Object();

    private static final class Edit {
        Object owner;
        StringBuilder buf = new StringBuilder();
        boolean digits;
        boolean commitOnBlur;
        boolean keepOnEnter;
        int maxLen = 600;
        Consumer<String> onEnter;
    }

    private Edit edit;
    private boolean fieldHit;

    public DonutScreen() {
        super(Component.literal("DonutPulse"));
        loadUiState();
    }

    // ------------------------------------------------------------------ UI-Zustand
    private static void loadUiState() {
        if (uiStateLoaded) {
            return;
        }
        uiStateLoaded = true;
        try {
            JsonObject s = ModuleManager.get().state("gui");
            if (s.has("tiles")) {
                tiles = s.get("tiles").getAsBoolean();
            }
            if (s.has("page")) {
                lastPage = Page.valueOf(s.get("page").getAsString());
            }
        } catch (Throwable ignored) {
        }
    }

    private void persist() {
        try {
            lastPage = page;
            JsonObject s = ModuleManager.get().state("gui");
            s.addProperty("tiles", tiles);
            s.addProperty("page", page.name());
        } catch (Throwable ignored) {
        }
        ModuleManager.get().save();
    }

    public boolean isPauseScreen() {
        return false;
    }

    public void onClose() {
        endEdit(true);
        persist();
        super.onClose();
    }

    /** Wird bei JEDEM Schliessen aufgerufen (auch bei Disconnect o. ae.): Eingabe uebernehmen und speichern. */
    public void removed() {
        endEdit(true);
        persist();
    }

    // ------------------------------------------------------------------ Hilfen
    private ClientModule module(String id) {
        return ModuleManager.get().byId(id);
    }

    private List<ClientModule> visibleModules() {
        List<ClientModule> out = new ArrayList<>();
        String q = search.trim().toLowerCase();
        if (!q.isEmpty()) {
            for (ClientModule m : ModuleManager.get().modules()) {
                if (m.name.toLowerCase().contains(q) || m.description.toLowerCase().contains(q) || m.id.contains(q)) {
                    out.add(m);
                }
            }
        } else if (page.category != null) {
            out.addAll(ModuleManager.get().in(page.category));
        }
        return out;
    }

    private void hit(int x1, int y1, int x2, int y2, boolean clip, Click click, Wheel wheel) {
        if (clip) {
            y1 = Math.max(y1, lvy1);
            y2 = Math.min(y2, lvy2);
            x1 = Math.max(x1, lvx1);
            x2 = Math.min(x2, lvx2);
        }
        if (x2 <= x1 || y2 <= y1) {
            return;
        }
        hits.add(new Hit(x1, y1, x2, y2, click, wheel));
    }

    private void saveNow() {
        ModuleManager.get().save();
    }

    // ------------------------------------------------------------------ Rendering
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        try {
            doRender(g, mouseX, mouseY);
        } catch (Throwable t) {
            DonutPulseClient.LOG.error("[DonutPulse] GUI-Renderfehler", t);
        }
    }

    private void doRender(GuiGraphics g, int mx, int my) {
        f = Minecraft.getInstance().font;
        hits.clear();
        rowOffsets.clear();

        int W = Math.min(width - 16, 640);
        int H = Math.min(height - 16, 380);
        int x0 = (width - W) / 2;
        int y0 = (height - H) / 2;

        g.fill(0, 0, width, height, Ui.DIM);
        Ui.rrect(g, x0, y0, x0 + W, y0 + H, 10, Ui.WINDOW, Ui.WINDOW_EDGE);

        int sbW = W < 460 ? 112 : 142;
        renderSidebar(g, x0 + 8, y0 + 8, sbW, H - 16, mx, my);

        int mainX1 = x0 + 8 + sbW + 12;
        int mainX2 = x0 + W - 14;
        renderHeader(g, mainX1, mainX2, y0 + 12, mx, my);
        renderQuickBar(g, mainX1, mainX2, y0 + 46, mx, my);

        lvx1 = mainX1;
        lvx2 = mainX2 - 8;
        lvy1 = y0 + 72;
        lvy2 = y0 + H - 12;
        renderContent(g, mx, my);
    }

    // ---- Seitenleiste
    private void renderSidebar(GuiGraphics g, int x, int y, int w, int h, int mx, int my) {
        Ui.rrect(g, x, y, x + w, y + h, 8, Ui.PANEL);
        int tx = x + 12;
        Ui.bold(g, f, "Donut", tx, y + 12, Ui.TEXT);
        Ui.italic(g, f, "Pulse", tx + Ui.boldWidth(f, "Donut"), y + 12, Ui.ACCENT);
        Ui.text(g, f, "v" + DonutPulseClient.VERSION + " · client", tx, y + 24, Ui.FAINT);

        int cy = y + 46;
        Ui.text(g, f, "MODULES", tx, cy, Ui.FAINT);
        cy += 12;
        for (Page p : new Page[]{Page.STATUS, Page.ECONOMY, Page.PERFORMANCE, Page.UTILITY}) {
            int count = ModuleManager.get().in(p.category).size();
            sideItem(g, x + 6, cy, w - 12, p, String.valueOf(count), mx, my);
            cy += 22;
        }
        cy += 6;
        g.fill(x + 12, cy, x + w - 12, cy + 1, Ui.WINDOW_EDGE);
        cy += 10;
        Ui.text(g, f, "GENERAL", tx, cy, Ui.FAINT);
        cy += 12;
        sideItem(g, x + 6, cy, w - 12, Page.SETTINGS, "", mx, my);
        cy += 22;
        int keys = 1;
        for (ClientModule m : ModuleManager.get().modules()) {
            if (m.hasHotkey()) {
                keys++;
            }
        }
        sideItem(g, x + 6, cy, w - 12, Page.KEYBINDS, String.valueOf(keys), mx, my);
    }

    private void sideItem(GuiGraphics g, int x, int y, int w, Page p, String count, int mx, int my) {
        boolean active = page == p && search.isEmpty();
        boolean hover = Ui.in(mx, my, x, y, x + w, y + 20);
        if (active) {
            Ui.rrect(g, x, y, x + w, y + 20, 6, Ui.ACCENT_BG);
        } else if (hover) {
            Ui.rrect(g, x, y, x + w, y + 20, 6, Ui.ROW);
        }
        Ui.rrect(g, x + 7, y + 6, x + 15, y + 14, 3, active ? Ui.ACCENT : Ui.FAINT);
        Ui.text(g, f, p.label, x + 22, y + 6, active ? Ui.TEXT : Ui.MUTED);
        if (!count.isEmpty()) {
            Ui.text(g, f, count, x + w - 8 - f.width(count), y + 6, active ? Ui.ACCENT : Ui.FAINT);
        }
        hit(x, y, x + w, y + 20, false, (b, s) -> {
            endEdit(true);
            page = p;
            search = "";
            scroll = 0;
        }, null);
    }

    // ---- Kopfzeile
    private void renderHeader(GuiGraphics g, int x1, int x2, int y, int mx, int my) {
        boolean searching = !search.trim().isEmpty();
        String word = searching ? "Search" : page.label;
        Ui.italic(g, f, word, x1, y, Ui.ACCENT);
        int wordW = f.width(Ui.styled(word, net.minecraft.ChatFormatting.ITALIC));
        boolean modulePage = searching || page.category != null;
        if (modulePage) {
            Ui.bold(g, f, " Modules", x1 + wordW, y, Ui.TEXT);
        }

        String sub;
        if (page == Page.SETTINGS && !searching) {
            sub = "Discord-Anbindung, gilt fuer alle Module";
        } else if (page == Page.KEYBINDS && !searching) {
            sub = "Alle Hotkeys im Ueberblick";
        } else {
            List<ClientModule> vis = visibleModules();
            int on = 0;
            for (ClientModule m : vis) {
                if (m.isEnabled()) {
                    on++;
                }
            }
            sub = vis.size() + " Module, " + on + " aktiv";
        }
        Ui.text(g, f, sub, x1, y + 13, Ui.MUTED);

        // Ansichtswechsel (Liste / Kacheln)
        int bx2 = x2;
        int gridX = bx2 - 20;
        int listX = gridX - 22;
        viewButton(g, listX, y - 2, false, mx, my);
        viewButton(g, gridX, y - 2, true, mx, my);

        // Suchfeld
        int sx2 = listX - 8;
        int sx1 = Math.max(x1 + 150, sx2 - 150);
        searchField(g, sx1, y - 2, sx2, mx, my);
    }

    private void viewButton(GuiGraphics g, int x, int y, boolean grid, int mx, int my) {
        boolean active = tiles == grid;
        boolean hover = Ui.in(mx, my, x, y, x + 20, y + 20);
        Ui.rrect(g, x, y, x + 20, y + 20, 5, active ? Ui.ACCENT_BG : hover ? Ui.ROW_HOVER : Ui.ROW);
        int c = active ? Ui.ACCENT : Ui.MUTED;
        if (grid) {
            g.fill(x + 5, y + 5, x + 9, y + 9, c);
            g.fill(x + 11, y + 5, x + 15, y + 9, c);
            g.fill(x + 5, y + 11, x + 9, y + 15, c);
            g.fill(x + 11, y + 11, x + 15, y + 15, c);
        } else {
            g.fill(x + 5, y + 5, x + 15, y + 7, c);
            g.fill(x + 5, y + 9, x + 15, y + 11, c);
            g.fill(x + 5, y + 13, x + 15, y + 15, c);
        }
        hit(x, y, x + 20, y + 20, false, (b, s) -> {
            tiles = grid;
            scroll = 0;
            persist();
        }, null);
    }

    private void searchField(GuiGraphics g, int x1, int y, int x2, int mx, int my) {
        boolean focused = edit != null && edit.owner == SEARCH;
        Ui.rrect(g, x1, y, x2, y + 20, 5, Ui.FIELD, focused ? Ui.ACCENT : Ui.FIELD_EDGE);
        // Lupe
        Ui.rrect(g, x1 + 7, y + 5, x1 + 14, y + 12, 3, Ui.FAINT);
        Ui.rrect(g, x1 + 8, y + 6, x1 + 13, y + 11, 2, Ui.FIELD);
        g.fill(x1 + 13, y + 12, x1 + 15, y + 14, Ui.FAINT);
        int tx = x1 + 20;
        int tw = x2 - tx - 6;
        if (focused || !search.isEmpty()) {
            String shown = Ui.fitTail(f, search, tw - 4);
            Ui.text(g, f, shown, tx, y + 6, Ui.TEXT);
            if (focused && (System.currentTimeMillis() / 500) % 2 == 0) {
                g.fill(tx + f.width(shown) + 1, y + 5, tx + f.width(shown) + 2, y + 15, Ui.ACCENT);
            }
        } else {
            Ui.text(g, f, "Module suchen", tx, y + 6, Ui.FAINT);
        }
        hit(x1, y, x2, y + 20, false, (b, s) -> {
            fieldHit = true;
            if (edit == null || edit.owner != SEARCH) {
                endEdit(true);
                Edit e = new Edit();
                e.owner = SEARCH;
                e.buf.append(search);
                e.maxLen = 40;
                e.onEnter = t -> {
                };
                edit = e;
            }
        }, null);
    }

    // ---- Schnellschalter (immer erreichbar)
    private void renderQuickBar(GuiGraphics g, int x1, int x2, int y, int mx, int my) {
        int x = x1;
        ClientModule afk = module("afk");
        ClientModule pay = module("autopay");
        if (afk != null) {
            x += quickChip(g, x, y, afk, mx, my) + 6;
        }
        if (pay != null) {
            x += quickChip(g, x, y, pay, mx, my) + 6;
            // NOT-AUS
            String label = "NOT-AUS";
            int w = f.width(label) + 24;
            boolean hover = Ui.in(mx, my, x, y, x + w, y + 22);
            Ui.rrect(g, x, y, x + w, y + 22, 6, hover ? 0xFF55202C : Ui.DANGER_BG, Ui.DANGER);
            Ui.centered(g, f, label, x + w / 2, y + 7, Ui.DANGER);
            hit(x, y, x + w, y + 22, false, (b, s) -> {
                AutoPayModule.INSTANCE.emergencyStop();
            }, null);
        }
    }

    private int quickChip(GuiGraphics g, int x, int y, ClientModule m, int mx, int my) {
        String label = m.name;
        int w = f.width(label) + 14 + 34 + 12;
        boolean hover = Ui.in(mx, my, x, y, x + w, y + 22);
        Ui.rrect(g, x, y, x + w, y + 22, 6, hover ? Ui.ROW_HOVER : Ui.ROW, m.isEnabled() ? Ui.ACCENT_DIM : Ui.FIELD_EDGE);
        Ui.text(g, f, label, x + 8, y + 7, Ui.TEXT);
        Ui.toggle(g, x + w - 34 - 6, y + 3, m.isEnabled());
        hit(x, y, x + w, y + 22, false, (b, s) -> ModuleManager.get().toggle(m), null);
        return w;
    }

    // ---- Inhalt
    private void renderContent(GuiGraphics g, int mx, int my) {
        int viewH = lvy2 - lvy1;
        g.enableScissor(lvx1 - 2, lvy1, lvx2 + 8, lvy2);
        int y = lvy1 - Math.round(scroll);
        int startY = y;
        try {
            if (page == Page.SETTINGS && search.trim().isEmpty()) {
                y = renderGeneral(g, y, mx, my);
            } else if (page == Page.KEYBINDS && search.trim().isEmpty()) {
                y = renderKeybinds(g, y);
            } else {
                List<ClientModule> list = visibleModules();
                if (list.isEmpty()) {
                    Ui.text(g, f, "Keine Module gefunden.", lvx1 + 4, y + 6, Ui.MUTED);
                    y += 20;
                } else if (tiles) {
                    y = renderTiles(g, list, y, mx, my);
                } else {
                    for (ClientModule m : list) {
                        rowOffsets.put(m.id, y - startY);
                        y += drawModuleRow(g, m, y, mx, my);
                    }
                }
            }
        } finally {
            g.disableScissor();
        }
        contentH = y - startY;

        // zu einem Modul springen ("Einstellungen" in der Kachelansicht)
        if (pendingScrollTo != null && rowOffsets.containsKey(pendingScrollTo)) {
            scroll = rowOffsets.get(pendingScrollTo);
            pendingScrollTo = null;
        }
        float max = Math.max(0, contentH - viewH);
        scroll = Math.max(0, Math.min(max, scroll));

        // Scrollbalken
        if (max > 0) {
            int trackX = lvx2 + 4;
            g.fill(trackX, lvy1, trackX + 3, lvy2, Ui.PANEL);
            int barH = Math.max(18, (int) (viewH * (viewH / (float) contentH)));
            int barY = lvy1 + (int) ((viewH - barH) * (scroll / max));
            Ui.rrect(g, trackX, barY, trackX + 3, barY + barH, 1, Ui.ACCENT_DIM);
        }
    }

    // ---- Modulzeile (Listenansicht)
    private static final int ROW_H = 38;

    private int drawModuleRow(GuiGraphics g, ClientModule m, int y, int mx, int my) {
        int x1 = lvx1;
        int x2 = lvx2;
        boolean open = expanded.contains(m.id);
        boolean hover = Ui.in(mx, my, x1, y, x2, y + ROW_H) && Ui.in(mx, my, lvx1, lvy1, lvx2, lvy2);

        Ui.rrect(g, x1, y, x2, y + ROW_H, 7, hover ? Ui.ROW_HOVER : Ui.ROW, open ? Ui.ACCENT_DIM : Ui.ROW);
        int toggleX = x2 - 12 - 34;
        int textW = toggleX - 34 - (x1 + 12);
        Ui.bold(g, f, Ui.fit(f, m.name, textW), x1 + 12, y + 7, Ui.TEXT);
        Ui.text(g, f, Ui.fit(f, m.description, textW), x1 + 12, y + 20, Ui.MUTED);
        Ui.chevron(g, toggleX - 16, y + ROW_H / 2, open, open ? Ui.ACCENT : Ui.MUTED);
        Ui.toggle(g, toggleX, y + ROW_H / 2 - 8, m.isEnabled());

        // zuerst die ganze Zeile (aufklappen), danach der Schalter (hat Vorrang)
        hit(x1, y, x2, y + ROW_H, true, (b, s) -> {
            endEdit(true);
            if (!expanded.remove(m.id)) {
                expanded.add(m.id);
            }
        }, null);
        hit(toggleX - 3, y + 4, toggleX + 37, y + ROW_H - 4, true, (b, s) -> {
            ModuleManager.get().toggle(m);
        }, null);

        int used = ROW_H;
        if (open) {
            used += drawSettingsPanel(g, m.infoLines(), m.settings(), x1, x2, y + ROW_H + 2, mx, my);
        }
        return used + 5;
    }

    /** Aufgeklappter Bereich: Infozeilen + Einstellungen. Gibt die verbrauchte Hoehe zurueck. */
    private int drawSettingsPanel(GuiGraphics g, List<String> info, List<Setting<?>> settings, int x1, int x2, int y, int mx, int my) {
        int pad = 10;
        int inner1 = x1 + pad;
        int inner2 = x2 - pad;
        int h = pad;
        h += info.size() * 12 + (info.isEmpty() ? 0 : 4);
        for (Setting<?> s : settings) {
            h += settingHeight(s);
        }
        h += pad - 2;
        Ui.rrect(g, x1, y, x2, y + h, 7, Ui.ROW_OPEN);

        int cy = y + pad;
        for (int i = 0; i < info.size(); i++) {
            String line = info.get(i);
            int color = line.startsWith("⚠") || line.startsWith("⏸") ? Ui.WARN : (i == 0 ? Ui.ACCENT : Ui.MUTED);
            Ui.text(g, f, Ui.fit(f, line, inner2 - inner1), inner1, cy, color);
            cy += 12;
        }
        if (!info.isEmpty()) {
            cy += 4;
        }
        for (Setting<?> s : settings) {
            cy += drawSetting(g, s, inner1, inner2, cy, mx, my);
        }
        return h + 2;
    }

    // ---- Kachelansicht
    private int renderTiles(GuiGraphics g, List<ClientModule> list, int y, int mx, int my) {
        int gap = 8;
        int total = lvx2 - lvx1;
        int cols = Math.max(1, (total + gap) / (170 + gap));
        int tw = (total - gap * (cols - 1)) / cols;
        int th = 84;
        int row = 0;
        for (int i = 0; i < list.size(); i++) {
            ClientModule m = list.get(i);
            int col = i % cols;
            row = i / cols;
            int x = lvx1 + col * (tw + gap);
            int ty = y + row * (th + gap);
            boolean hover = Ui.in(mx, my, x, ty, x + tw, ty + th) && Ui.in(mx, my, lvx1, lvy1, lvx2, lvy2);
            Ui.rrect(g, x, ty, x + tw, ty + th, 8, hover ? Ui.ROW_HOVER : Ui.ROW, m.isEnabled() ? Ui.ACCENT_DIM : Ui.ROW);
            Ui.bold(g, f, Ui.fit(f, m.name, tw - 20), x + 10, ty + 8, Ui.TEXT);
            List<String> lines = Ui.wrap(f, m.description, tw - 20, 3);
            for (int l = 0; l < lines.size(); l++) {
                Ui.text(g, f, lines.get(l), x + 10, ty + 22 + l * 10, Ui.MUTED);
            }
            int by = ty + th - 22;
            Ui.toggle(g, x + tw - 10 - 34, by, m.isEnabled());
            Ui.text(g, f, "Einstellungen", x + 10, by + 4, Ui.ACCENT);
            hit(x + 6, by - 2, x + 10 + f.width("Einstellungen") + 4, by + 18, true, (b, s) -> {
                tiles = false;
                expanded.add(m.id);
                pendingScrollTo = m.id;
                persist();
            }, null);
            hit(x + tw - 10 - 38, by - 2, x + tw - 6, by + 18, true, (b, s) -> ModuleManager.get().toggle(m), null);
        }
        int rows = (list.size() + cols - 1) / cols;
        return y + rows * (th + gap);
    }

    // ---- Seite: Settings (Discord)
    private int renderGeneral(GuiGraphics g, int y, int mx, int my) {
        int x1 = lvx1;
        int x2 = lvx2;
        List<String> info = new ArrayList<>();
        info.addAll(Ui.wrap(f, "Alle Module senden ueber diesen Service. In jeder Nachricht steht dein Minecraft-Accountname.", x2 - x1 - 20, 3));
        info.addAll(Ui.wrap(f, "Webhook: Discord > Servereinstellungen > Integrationen > Webhooks > URL kopieren.", x2 - x1 - 20, 3));
        int infoH = info.size() * 12 + 4;
        int h = 10 + infoH;
        for (Setting<?> s : GeneralSettings.ALL) {
            h += settingHeight(s);
        }
        h += 8;
        Ui.rrect(g, x1, y, x2, y + h, 7, Ui.ROW_OPEN, Ui.FIELD_EDGE);
        int cy = y + 10;
        for (String line : info) {
            Ui.text(g, f, line, x1 + 10, cy, Ui.MUTED);
            cy += 12;
        }
        cy += 4;
        for (Setting<?> s : GeneralSettings.ALL) {
            cy += drawSetting(g, s, x1 + 10, x2 - 10, cy, mx, my);
        }
        return y + h + 6;
    }

    // ---- Seite: Keybinds
    private int renderKeybinds(GuiGraphics g, int y) {
        int x1 = lvx1;
        int x2 = lvx2;
        List<String[]> rows = new ArrayList<>();
        rows.add(new String[]{"GUI oeffnen", keyName(DonutPulseClient.openGuiKey())});
        for (ClientModule m : ModuleManager.get().modules()) {
            if (m.hasHotkey()) {
                String what = m.id.equals("autopay") ? m.name + " (Not-Aus)" : m.name + " (an/aus)";
                rows.add(new String[]{what, keyName(m.hotkeyMapping())});
            }
        }
        for (String[] r : rows) {
            Ui.rrect(g, x1, y, x2, y + 28, 7, Ui.ROW);
            Ui.bold(g, f, r[0], x1 + 12, y + 10, Ui.TEXT);
            int kw = f.width(r[1]) + 16;
            Ui.rrect(g, x2 - 12 - kw, y + 5, x2 - 12, y + 23, 5, Ui.ACCENT_BG, Ui.ACCENT_DIM);
            Ui.centered(g, f, r[1], x2 - 12 - kw / 2, y + 10, Ui.ACCENT);
            y += 33;
        }
        y += 4;
        for (String part : Ui.wrap(f, "Tasten aendern: Optionen > Steuerung > Tastenbelegung > Kategorie \"DonutPulse\".", x2 - x1 - 8, 3)) {
            Ui.text(g, f, part, x1 + 4, y, Ui.MUTED);
            y += 12;
        }
        return y + 4;
    }

    private static String keyName(KeyMapping km) {
        try {
            return km == null ? "-" : km.getTranslatedKeyMessage().getString();
        } catch (Throwable t) {
            return "?";
        }
    }

    // ------------------------------------------------------------------ Einstellungs-Controls
    private int settingHeight(Setting<?> s) {
        int h = 24;
        if (!s.hint().isEmpty()) {
            h += 11;
        }
        if (s instanceof Settings.ListSetting l) {
            h += l.get().size() * 16 + 2;
        }
        return h;
    }

    /** Zeichnet eine Einstellung und registriert ihre Klickflaechen. Gibt die Hoehe zurueck. */
    private int drawSetting(GuiGraphics g, Setting<?> s, int x1, int x2, int y, int mx, int my) {
        int total = settingHeight(s);
        int ctrlW = Math.max(110, Math.min(210, (x2 - x1) * 55 / 100));
        int cx1 = x2 - ctrlW;
        int ly = y + 6;

        if (s instanceof Settings.ActionSetting a) {
            boolean hover = Ui.in(mx, my, cx1, y + 1, x2, y + 21);
            int bg = a.danger ? (hover ? 0xFF55202C : Ui.DANGER_BG) : (hover ? Ui.ACCENT_DIM : Ui.ACCENT_BG);
            int ed = a.danger ? Ui.DANGER : Ui.ACCENT_DIM;
            Ui.rrect(g, cx1, y + 1, x2, y + 21, 5, bg, ed);
            Ui.centered(g, f, Ui.fit(f, a.label, ctrlW - 8), cx1 + ctrlW / 2, ly, a.danger ? Ui.DANGER : Ui.TEXT);
            hit(cx1, y + 1, x2, y + 21, true, (b, sh) -> a.run(), null);
        } else {
            Ui.text(g, f, Ui.fit(f, s.label, cx1 - x1 - 8), x1, ly, Ui.TEXT);
            if (s instanceof Settings.BoolSetting b) {
                Ui.toggle(g, x2 - 34, y + 4, b.get());
                hit(x2 - 38, y + 1, x2, y + 21, true, (bt, sh) -> {
                    b.set(!b.get());
                    saveNow();
                }, null);
            } else if (s instanceof Settings.IntSetting i) {
                if (i.percent) {
                    drawPercent(g, i, cx1, y + 2, ctrlW, mx, my);
                } else {
                    drawStepper(g, i, x2, y + 2);
                }
            } else if (s instanceof Settings.StrSetting st) {
                drawTextField(g, st, cx1, y + 2, ctrlW);
            } else if (s instanceof Settings.ChoiceSetting c) {
                drawChoice(g, c, cx1, y + 2, ctrlW, mx, my);
            } else if (s instanceof Settings.ListSetting l) {
                drawList(g, l, x1, x2, cx1, y, ctrlW);
            }
        }
        if (!s.hint().isEmpty()) {
            Ui.text(g, f, Ui.fit(f, s.hint(), x2 - x1), x1, y + 24, Ui.FAINT);
        }
        return total;
    }

    private void drawPercent(GuiGraphics g, Settings.IntSetting i, int x, int y, int w, int mx, int my) {
        boolean hover = Ui.in(mx, my, x, y, x + w, y + 20);
        Ui.rrect(g, x, y, x + w, y + 20, 5, hover ? Ui.ROW_HOVER : Ui.FIELD, Ui.FIELD_EDGE);
        int fillW = (int) ((w - 4) * (i.get() / 100.0));
        if (fillW > 0) {
            Ui.rrect(g, x + 2, y + 2, x + 2 + fillW, y + 18, 4, Ui.ACCENT_DIM);
        }
        Ui.centered(g, f, i.get() + " %", x + w / 2, y + 6, Ui.TEXT);
        // Klick +5, Shift-Klick -5 (jeweils mit Umlauf), Mausrad +/-5
        hit(x, y, x + w, y + 20, true, (b, sh) -> {
            stepPercent(i, sh || b == 1 ? -5 : 5, true);
        }, dy -> {
            stepPercent(i, dy > 0 ? 5 : -5, false);
            return true;
        });
    }

    private void stepPercent(Settings.IntSetting i, int delta, boolean wrap) {
        int v = i.get() + delta;
        if (wrap) {
            if (v > 100) {
                v = 0;
            } else if (v < 0) {
                v = 100;
            }
        }
        i.set(v);
        saveNow();
    }

    private void drawStepper(GuiGraphics g, Settings.IntSetting i, int x2, int y) {
        int fieldW = 60;
        int plusX = x2 - 18;
        int fieldX = plusX - 4 - fieldW;
        int minusX = fieldX - 4 - 18;
        stepButton(g, minusX, y, "-", () -> {
            i.set(i.get() - 1);
            saveNow();
        });
        stepButton(g, plusX, y, "+", () -> {
            i.set(i.get() + 1);
            saveNow();
        });
        boolean focused = edit != null && edit.owner == i;
        Ui.rrect(g, fieldX, y, fieldX + fieldW, y + 20, 5, Ui.FIELD, focused ? Ui.ACCENT : Ui.FIELD_EDGE);
        String shown = focused ? edit.buf.toString() : String.valueOf(i.get());
        Ui.centered(g, f, shown, fieldX + fieldW / 2 - (focused ? 1 : 0), y + 6, Ui.TEXT);
        if (focused && (System.currentTimeMillis() / 500) % 2 == 0) {
            int cx = fieldX + fieldW / 2 + f.width(shown) / 2 + 1;
            g.fill(cx, y + 5, cx + 1, y + 15, Ui.ACCENT);
        }
        if (!i.unit.isEmpty()) {
            Ui.text(g, f, i.unit, minusX - 6 - f.width(i.unit), y + 6, Ui.FAINT);
        }
        hit(fieldX, y, fieldX + fieldW, y + 20, true, (b, sh) -> {
            fieldHit = true;
            if (edit != null && edit.owner == i) {
                return;
            }
            endEdit(true);
            beginEdit(i, String.valueOf(i.get()), true, true, false, 9, t -> {
                try {
                    i.set(Integer.parseInt(t.trim()));
                } catch (NumberFormatException ignored) {
                }
                saveNow();
            });
        }, dy -> {
            i.set(i.get() + (dy > 0 ? 1 : -1));
            saveNow();
            return true;
        });
    }

    private void stepButton(GuiGraphics g, int x, int y, String label, Runnable action) {
        Ui.rrect(g, x, y, x + 18, y + 20, 5, Ui.ACCENT_BG, Ui.ACCENT_DIM);
        Ui.centered(g, f, label, x + 9, y + 6, Ui.TEXT);
        hit(x, y, x + 18, y + 20, true, (b, sh) -> action.run(), null);
    }

    private void drawTextField(GuiGraphics g, Settings.StrSetting s, int x, int y, int w) {
        boolean focused = edit != null && edit.owner == s;
        Ui.rrect(g, x, y, x + w, y + 20, 5, Ui.FIELD, focused ? Ui.ACCENT : Ui.FIELD_EDGE);
        int tw = w - 12;
        if (focused) {
            String shown = Ui.fitTail(f, edit.buf.toString(), tw);
            Ui.text(g, f, shown, x + 6, y + 6, Ui.TEXT);
            if ((System.currentTimeMillis() / 500) % 2 == 0) {
                int cx = x + 6 + f.width(shown) + 1;
                g.fill(cx, y + 5, cx + 1, y + 15, Ui.ACCENT);
            }
        } else {
            String v = s.get();
            if (v.isEmpty()) {
                Ui.text(g, f, "(leer - klicken zum Eingeben)", x + 6, y + 6, Ui.FAINT);
            } else {
                Ui.text(g, f, Ui.fit(f, s.secret ? Ui.mask(v) : v, tw), x + 6, y + 6, Ui.MUTED);
            }
        }
        hit(x, y, x + w, y + 20, true, (b, sh) -> {
            fieldHit = true;
            if (edit != null && edit.owner == s) {
                return;
            }
            endEdit(true);
            beginEdit(s, s.get(), false, true, false, 600, t -> {
                s.set(t.trim());
                saveNow();
            });
        }, null);
    }

    private void drawChoice(GuiGraphics g, Settings.ChoiceSetting c, int x, int y, int w, int mx, int my) {
        boolean hover = Ui.in(mx, my, x, y, x + w, y + 20);
        Ui.rrect(g, x, y, x + w, y + 20, 5, hover ? Ui.ROW_HOVER : Ui.FIELD, Ui.FIELD_EDGE);
        Ui.centered(g, f, Ui.fit(f, c.get(), w - 28), x + w / 2, y + 6, Ui.TEXT);
        Ui.text(g, f, "<", x + 7, y + 6, Ui.FAINT);
        Ui.text(g, f, ">", x + w - 7 - f.width(">"), y + 6, Ui.FAINT);
        // Klick = naechste Option, Shift-Klick = vorherige, Mausrad ebenfalls
        hit(x, y, x + w, y + 20, true, (b, sh) -> stepChoice(c, sh || b == 1 ? -1 : 1), dy -> {
            stepChoice(c, dy > 0 ? -1 : 1);
            return true;
        });
    }

    private void stepChoice(Settings.ChoiceSetting c, int dir) {
        int n = c.options.size();
        int idx = ((c.index() + dir) % n + n) % n;
        c.set(c.options.get(idx));
        saveNow();
    }

    private void drawList(GuiGraphics g, Settings.ListSetting l, int x1, int x2, int cx1, int y, int ctrlW) {
        // Eingabezeile: Feld + "+"
        int addW = 20;
        int fx2 = x2 - addW - 4;
        int fy = y + 2;
        boolean focused = edit != null && edit.owner == l;
        Ui.rrect(g, cx1, fy, fx2, fy + 20, 5, Ui.FIELD, focused ? Ui.ACCENT : Ui.FIELD_EDGE);
        if (focused) {
            String shown = Ui.fitTail(f, edit.buf.toString(), fx2 - cx1 - 12);
            Ui.text(g, f, shown, cx1 + 6, fy + 6, Ui.TEXT);
            if ((System.currentTimeMillis() / 500) % 2 == 0) {
                int cx = cx1 + 6 + f.width(shown) + 1;
                g.fill(cx, fy + 5, cx + 1, fy + 15, Ui.ACCENT);
            }
        } else {
            Ui.text(g, f, "Eintrag hinzufuegen", cx1 + 6, fy + 6, Ui.FAINT);
        }
        Ui.rrect(g, fx2 + 4, fy, x2, fy + 20, 5, Ui.ACCENT_BG, Ui.ACCENT_DIM);
        Ui.centered(g, f, "+", fx2 + 4 + addW / 2, fy + 6, Ui.TEXT);

        Consumer<String> add = t -> {
            l.add(t);
            saveNow();
        };
        hit(cx1, fy, fx2, fy + 20, true, (b, sh) -> {
            fieldHit = true;
            if (edit != null && edit.owner == l) {
                return;
            }
            endEdit(true);
            beginEdit(l, "", false, false, true, 120, add);
        }, null);
        hit(fx2 + 4, fy, x2, fy + 20, true, (b, sh) -> {
            fieldHit = true;
            if (edit != null && edit.owner == l) {
                add.accept(edit.buf.toString());
                edit.buf.setLength(0);
            }
        }, null);

        // Eintraege mit Entfernen-Knopf
        int ey = y + 24 + (l.hint().isEmpty() ? 0 : 11);
        List<String> entries = l.get();
        for (int i = 0; i < entries.size(); i++) {
            final int idx = i;
            Ui.rrect(g, x1, ey, x2, ey + 14, 4, Ui.FIELD);
            Ui.text(g, f, Ui.fit(f, entries.get(i), x2 - x1 - 30), x1 + 8, ey + 3, Ui.MUTED);
            Ui.text(g, f, "x", x2 - 12, ey + 3, Ui.DANGER);
            hit(x2 - 20, ey, x2, ey + 14, true, (b, sh) -> {
                l.remove(idx);
                saveNow();
            }, null);
            ey += 16;
        }
    }

    // ------------------------------------------------------------------ Texteingabe
    private void beginEdit(Object owner, String init, boolean digits, boolean commitOnBlur, boolean keepOnEnter, int maxLen, Consumer<String> onEnter) {
        Edit e = new Edit();
        e.owner = owner;
        e.buf.append(init);
        e.digits = digits;
        e.commitOnBlur = commitOnBlur;
        e.keepOnEnter = keepOnEnter;
        e.maxLen = maxLen;
        e.onEnter = onEnter;
        edit = e;
    }

    private void endEdit(boolean commit) {
        Edit e = edit;
        edit = null;
        if (e != null && commit && e.commitOnBlur) {
            try {
                e.onEnter.accept(e.buf.toString());
            } catch (Throwable t) {
                DonutPulseClient.LOG.error("[DonutPulse] Fehler beim Uebernehmen der Eingabe", t);
            }
        }
    }

    private void typed(String s) {
        Edit e = edit;
        if (e == null) {
            return;
        }
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < 32 || c == 127) {
                continue;
            }
            if (e.digits && (c < '0' || c > '9')) {
                continue;
            }
            if (e.buf.length() >= e.maxLen) {
                break;
            }
            e.buf.append(c);
        }
        afterEdit(e);
    }

    private void afterEdit(Edit e) {
        if (e.owner == SEARCH) {
            search = e.buf.toString();
            scroll = 0;
        }
    }

    // ------------------------------------------------------------------ Eingabe (ohne @Override, siehe Klassenkommentar)
    /** Mausklick (MC 1.21.9+: MouseButtonEvent). */
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        try {
            double mx = event.x();
            double my = event.y();
            int button = event.button();
            boolean shift = (event.modifiers() & GLFW.GLFW_MOD_SHIFT) != 0;
            fieldHit = false;
            boolean handled = false;
            for (int i = hits.size() - 1; i >= 0; i--) {
                Hit h = hits.get(i);
                if (h.click() != null && mx >= h.x1() && mx < h.x2() && my >= h.y1() && my < h.y2()) {
                    h.click().run(button, shift);
                    handled = true;
                    break;
                }
            }
            if (!fieldHit && edit != null) {
                endEdit(true);
            }
            if (handled) {
                saveNow();
            }
            return true;
        } catch (Throwable t) {
            DonutPulseClient.LOG.error("[DonutPulse] GUI-Klickfehler", t);
            return true;
        }
    }

    public boolean mouseScrolled(double mx, double my, double scrollX, double scrollY) {
        try {
            for (int i = hits.size() - 1; i >= 0; i--) {
                Hit h = hits.get(i);
                if (h.wheel() != null && mx >= h.x1() && mx < h.x2() && my >= h.y1() && my < h.y2()) {
                    if (h.wheel().run(scrollY)) {
                        return true;
                    }
                }
            }
            if (Ui.in(mx, my, lvx1, lvy1, lvx2 + 8, lvy2)) {
                scroll -= (float) (scrollY * 22);
                float max = Math.max(0, contentH - (lvy2 - lvy1));
                scroll = Math.max(0, Math.min(max, scroll));
            }
        } catch (Throwable t) {
            DonutPulseClient.LOG.error("[DonutPulse] GUI-Scrollfehler", t);
        }
        return true;
    }

    /** Taste (MC 1.21.9+: KeyEvent). */
    public boolean keyPressed(KeyEvent event) {
        try {
            int key = event.key();
            int mods = event.modifiers();
            Edit e = edit;
            if (e != null) {
                switch (key) {
                    case GLFW.GLFW_KEY_ESCAPE -> endEdit(false);
                    case GLFW.GLFW_KEY_ENTER, GLFW.GLFW_KEY_KP_ENTER -> {
                        e.onEnter.accept(e.buf.toString());
                        saveNow();
                        if (e.keepOnEnter) {
                            e.buf.setLength(0);
                        } else {
                            edit = null;
                        }
                    }
                    case GLFW.GLFW_KEY_BACKSPACE -> {
                        if ((mods & (GLFW.GLFW_MOD_CONTROL | GLFW.GLFW_MOD_SUPER)) != 0) {
                            e.buf.setLength(0);
                        } else if (e.buf.length() > 0) {
                            e.buf.setLength(e.buf.length() - 1);
                        }
                        afterEdit(e);
                    }
                    case GLFW.GLFW_KEY_V -> {
                        if ((mods & (GLFW.GLFW_MOD_CONTROL | GLFW.GLFW_MOD_SUPER)) != 0) {
                            String clip = Minecraft.getInstance().keyboardHandler.getClipboard();
                            if (clip != null) {
                                typed(clip.replace("\r", "").replace("\n", "").trim());
                            }
                        }
                    }
                    default -> {
                    }
                }
                return true;
            }
            if (key == GLFW.GLFW_KEY_ESCAPE) {
                onClose();
                return true;
            }
        } catch (Throwable t) {
            DonutPulseClient.LOG.error("[DonutPulse] GUI-Tastenfehler", t);
        }
        return true;
    }

    /** Zeicheneingabe (MC 1.21.9+: CharacterEvent). */
    public boolean charTyped(CharacterEvent event) {
        try {
            if (edit != null) {
                typed(new String(Character.toChars(event.codepoint())));
            }
        } catch (Throwable t) {
            DonutPulseClient.LOG.error("[DonutPulse] GUI-Zeichenfehler", t);
        }
        return true;
    }
}
