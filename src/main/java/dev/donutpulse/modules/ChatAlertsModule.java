package dev.donutpulse.modules;

import dev.donutpulse.core.Category;
import dev.donutpulse.core.Chat;
import dev.donutpulse.core.ClientModule;
import dev.donutpulse.core.Session;
import dev.donutpulse.core.Settings;
import dev.donutpulse.discord.DiscordService;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.sounds.SoundEvents;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * Modul 6: Chat Alerts (Standard AUS).
 * Erkennt private Nachrichten, Erwaehnungen des eigenen Namens, eigene Schluesselwoerter sowie Kauf-/Verkaufs-/
 * Handelsmeldungen (nur wenn eindeutig erkannt) und meldet sie per Discord und/oder Minecraft-Sound.
 */
public final class ChatAlertsModule extends ClientModule {
    private final Settings.BoolSetting detectDm = bool("detectDm", "Private Nachrichten erkennen", true);
    private final Settings.BoolSetting detectMention = bool("detectMention", "Erwaehnung meines Namens erkennen", true);
    private final Settings.BoolSetting detectKeywords = bool("detectKeywords", "Schluesselwoerter erkennen", true);
    private final Settings.BoolSetting detectTrade = bool("detectTrade", "Kauf/Verkauf/Handel erkennen", true);
    private final Settings.ListSetting keywords = list("keywords", "Schluesselwoerter");
    private final Settings.BoolSetting ignoreCase = bool("ignoreCase", "Gross-/Kleinschreibung ignorieren", true);
    private final Settings.BoolSetting discord = bool("discord", "Discord-Meldung", true);
    private final Settings.BoolSetting sound = bool("sound", "Minecraft-Sound", true);
    private final Settings.IntSetting minGap = integer("minGap", "Mindestabstand gleiche Meldung", 10, 0, 3600, "s");
    private final Settings.ListSetting ignoreMessages = list("ignoreMessages", "Ignorierliste: Nachrichten (Teiltext)");
    private final Settings.ListSetting ignorePlayers = list("ignorePlayers", "Ignorierliste: Spieler");
    private final Settings.StrSetting dmRegex = str("dmRegex", "Regex: private Nachricht",
            "(?i)^\\W*(?:\\[?\\s*([A-Za-z0-9_.]{3,17})\\s*(?:->|→|»)\\s*(?:you|me)\\s*\\]?|from\\s+([A-Za-z0-9_.]{3,17})\\s*[:»>]|\\[(?:pm|msg|dm)\\]|([A-Za-z0-9_.]{3,17})\\s+whispers(?: to you)?)");
    private final Settings.StrSetting tradeRegex = str("tradeRegex", "Regex: Kauf/Verkauf/Handel",
            "(?i)^\\W*(?:you\\s+(?:bought|sold|purchased)\\b|[A-Za-z0-9_.]{3,17}\\s+(?:bought|purchased|sold)\\b.*\\bfrom you\\b|[A-Za-z0-9_.]{3,17}\\s+(?:has\\s+)?(?:sent you a trade request|wants to trade)|trade request from\\b)");

    private final Map<String, Long> lastSeen = new HashMap<>();
    private Pattern dmP;
    private Pattern tradeP;
    private String patSrcDm = "";
    private String patSrcTrade = "";

    public ChatAlertsModule() {
        super("chatalerts", "Chat Alerts",
                "Meldet private Nachrichten, Erwaehnungen, Schluesselwoerter und Handel per Discord und/oder Sound.",
                Category.UTILITY, false);
        dmRegex.withHint("Muss auf die ganze Zeile passen koennen; wird bei Treffer als PN gewertet");
        tradeRegex.withHint("Nur eindeutige Treffer loesen eine Meldung aus");
    }

    @Override
    public void onDisable() {
        lastSeen.clear();
    }

    @Override
    public void onChat(String text) {
        String line = text.trim();
        if (line.isEmpty()) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        String me = mc.getUser().getName();

        // Ignorierlisten
        for (String s : ignoreMessages.get()) {
            if (!s.isBlank() && line.toLowerCase(Locale.ROOT).contains(s.toLowerCase(Locale.ROOT))) {
                return;
            }
        }
        for (String p : ignorePlayers.get()) {
            if (!p.isBlank() && startsWithAuthor(line, p)) {
                return;
            }
        }
        // Eigene Nachrichten nie melden
        if (startsWithAuthor(line, me)) {
            return;
        }

        String type = null;
        if (detectDm.get() && compile(true).matcher(line).find()) {
            type = "Private Nachricht";
        } else if (detectTrade.get() && compile(false).matcher(line).find()) {
            type = "Kauf / Verkauf / Handel";
        } else if (detectMention.get() && containsWord(line, me, ignoreCase.get())) {
            type = "Erwaehnung";
        } else if (detectKeywords.get()) {
            for (String k : keywords.get()) {
                if (!k.isBlank() && containsWord(line, k, ignoreCase.get())) {
                    type = "Schluesselwort: " + k;
                    break;
                }
            }
        }
        if (type == null) {
            return;
        }

        // Mindestabstand gleicher Meldungen
        long now = System.currentTimeMillis();
        String key = type + "|" + line.toLowerCase(Locale.ROOT);
        Long prev = lastSeen.get(key);
        if (prev != null && now - prev < minGap.get() * 1000L) {
            return;
        }
        lastSeen.put(key, now);
        if (lastSeen.size() > 200) {
            lastSeen.values().removeIf(t -> now - t > 3_600_000L);
        }

        if (sound.get()) {
            playSound(mc);
        }
        if (discord.get()) {
            DiscordService.send(DiscordService.embed("💬 Chat Alert: " + type)
                    .color(DiscordService.BLUE)
                    .field("Server", Session.server, true)
                    .field("Nachricht", line, false));
        }
    }

    private static void playSound(Minecraft mc) {
        try {
            mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.EXPERIENCE_ORB_PICKUP, 1.0F));
        } catch (Throwable ignored) {
        }
    }

    /** true, wenn die Zeile mit "Name:" / "<Name>" / "[... Name ...]" als Autor beginnt. */
    private static boolean startsWithAuthor(String line, String name) {
        if (name == null || name.isBlank()) {
            return false;
        }
        Pattern p = Pattern.compile("(?i)^\\W*(?:\\[[^\\]]*\\]\\s*)*<?" + Pattern.quote(name.trim()) + ">?\\s*(?::|»|>|->)");
        return p.matcher(line).find();
    }

    private static boolean containsWord(String line, String word, boolean ic) {
        if (word == null || word.isBlank()) {
            return false;
        }
        int flags = ic ? Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE : 0;
        return Pattern.compile("(?<![A-Za-z0-9_])" + Pattern.quote(word.trim()) + "(?![A-Za-z0-9_])", flags).matcher(line).find();
    }

    private Pattern compile(boolean dm) {
        try {
            if (dm) {
                String src = dmRegex.get();
                if (dmP == null || !src.equals(patSrcDm)) {
                    dmP = Pattern.compile(src);
                    patSrcDm = src;
                }
                return dmP;
            }
            String src = tradeRegex.get();
            if (tradeP == null || !src.equals(patSrcTrade)) {
                tradeP = Pattern.compile(src);
                patSrcTrade = src;
            }
            return tradeP;
        } catch (PatternSyntaxException e) {
            Chat.warn("Chat Alerts: ungueltige Regex (" + e.getDescription() + ") - wird ignoriert.");
            return Pattern.compile("(?!)"); // matcht nie
        }
    }

    @Override
    public List<String> infoLines() {
        return List.of("Erkannt wird nur, was zu den Mustern passt (Regex in den Einstellungen anpassbar).");
    }
}
