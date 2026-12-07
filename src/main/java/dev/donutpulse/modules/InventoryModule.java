package dev.donutpulse.modules;

import dev.donutpulse.core.Category;
import dev.donutpulse.core.Chat;
import dev.donutpulse.core.ClientModule;
import dev.donutpulse.core.Session;
import dev.donutpulse.core.Settings;
import dev.donutpulse.discord.DiscordService;
import net.minecraft.client.Minecraft;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Modul 7: Inventory Monitor (Standard AUS).
 * Ueberwacht das eigene Inventar clientseitig anhand der tatsaechlichen Stacks.
 * Listeneintraege: {@code minecraft:diamond} oder {@code minecraft:diamond=64} (Mindestbestand).
 */
public final class InventoryModule extends ClientModule {
    private final Settings.ListSetting watched = list("watched", "Ueberwachte Items (id oder id=min)");
    private final Settings.IntSetting defaultMin = integer("defaultMin", "Standard-Mindestbestand", 0, 0, 100000, "");
    private final Settings.BoolSetting warnFull = bool("warnFull", "Warnung bei vollem Inventar", true);
    private final Settings.BoolSetting notifyAppear = bool("notifyAppear", "Melden, wenn Item hinzukommt/verschwindet", true);
    private final Settings.BoolSetting notifyEvery = bool("notifyEvery", "Melden bei jeder Aenderung", false);
    private final Settings.BoolSetting chatWarn = bool("chatWarn", "Warnungen im Chat", true);
    private final Settings.BoolSetting discord = bool("discord", "Discord-Meldung", true);
    private final Settings.IntSetting interval = integer("interval", "Pruefintervall", 5, 1, 600, "s");

    private long nextCheck;
    private final Map<String, Integer> counts = new LinkedHashMap<>();
    private final Map<String, Integer> previous = new HashMap<>();
    private final Set<String> lowWarned = new HashSet<>();
    private boolean fullWarned;
    private boolean firstScan = true;
    private volatile List<String> info = List.of("Keine Items ueberwacht");

    public InventoryModule() {
        super("inventory", "Inventory Monitor",
                "Zaehlt ausgewaehlte Items, warnt bei zu wenig Bestand oder vollem Inventar.",
                Category.UTILITY, false);
        watched.withHint("Beispiel: minecraft:diamond=64");
    }

    @Override
    public void onEnable() {
        firstScan = true;
        nextCheck = 0;
        lowWarned.clear();
        fullWarned = false;
    }

    @Override
    public void onJoin(Minecraft mc) {
        firstScan = true;
        lowWarned.clear();
        fullWarned = false;
    }

    @Override
    public void onTick(Minecraft mc) {
        if (mc.player == null) {
            return;
        }
        long now = System.currentTimeMillis();
        if (now < nextCheck) {
            return;
        }
        nextCheck = now + interval.get() * 1000L;
        scan(mc);
    }

    private static String normalize(String id) {
        String s = id.trim().toLowerCase();
        return s.contains(":") ? s : "minecraft:" + s;
    }

    private void scan(Minecraft mc) {
        Inventory inv = mc.player.getInventory();

        // Alle Items zaehlen (Hotbar, Inventar, Ruestung, Zweithand) und Slots 0-35 auf "voll" pruefen.
        Map<String, Integer> all = new HashMap<>();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack st = inv.getItem(i);
            if (!st.isEmpty()) {
                all.merge(BuiltInRegistries.ITEM.getKey(st.getItem()).toString(), st.getCount(), Integer::sum);
            }
        }
        boolean full = true;
        for (int i = 0; i < 36 && i < inv.getContainerSize(); i++) {
            if (inv.getItem(i).isEmpty()) {
                full = false;
                break;
            }
        }

        counts.clear();
        List<String> lines = new ArrayList<>();
        for (String entry : watched.get()) {
            String idPart = entry;
            int min = defaultMin.get();
            int eq = entry.indexOf('=');
            if (eq > 0) {
                idPart = entry.substring(0, eq);
                try {
                    min = Integer.parseInt(entry.substring(eq + 1).trim());
                } catch (NumberFormatException ignored) {
                }
            }
            String id = normalize(idPart);
            int have = all.getOrDefault(id, 0);
            counts.put(id, have);
            lines.add(id.replace("minecraft:", "") + ": " + have + (min > 0 ? " (min " + min + ")" : ""));

            if (!firstScan) {
                int before = previous.getOrDefault(id, 0);
                if (have != before) {
                    if (notifyEvery.get()) {
                        report("Inventar-Aenderung", id + ": " + before + " -> " + have, DiscordService.BLUE, false);
                    } else if (notifyAppear.get() && before == 0 && have > 0) {
                        report("Item hinzugekommen", id + " (x" + have + ")", DiscordService.GREEN, false);
                    } else if (notifyAppear.get() && before > 0 && have == 0) {
                        report("Item verschwunden", id, DiscordService.ORANGE, false);
                    }
                }
            }
            // Mindestbestand: einmal warnen, wieder scharf sobald der Bestand wieder erreicht ist
            if (min > 0) {
                if (have < min) {
                    if (lowWarned.add(id)) {
                        report("Bestand niedrig", id + ": " + have + " (Minimum " + min + ")", DiscordService.RED, true);
                    }
                } else {
                    lowWarned.remove(id);
                }
            }
        }
        previous.clear();
        previous.putAll(counts);

        if (warnFull.get()) {
            if (full && !fullWarned) {
                fullWarned = true;
                report("Inventar voll", "Alle 36 Slots sind belegt.", DiscordService.RED, true);
            } else if (!full) {
                fullWarned = false;
            }
        }
        lines.add(full ? "Inventar: VOLL" : "Inventar: Platz vorhanden");
        info = lines.size() == 1 && watched.get().isEmpty() ? List.of("Keine Items ueberwacht", lines.get(0)) : lines;
        firstScan = false;
    }

    private void report(String title, String detail, int color, boolean warning) {
        if (chatWarn.get() && (warning || notifyAppear.get() || notifyEvery.get())) {
            if (warning) {
                Chat.warn("Inventory Monitor: " + title + " - " + detail);
            } else {
                Chat.info("Inventory Monitor: " + title + " - " + detail);
            }
        }
        if (discord.get()) {
            DiscordService.send(DiscordService.embed("🎒 " + title)
                    .color(color)
                    .field("Server", Session.server, true)
                    .field("Details", detail, false));
        }
    }

    @Override
    public List<String> infoLines() {
        return info;
    }
}
