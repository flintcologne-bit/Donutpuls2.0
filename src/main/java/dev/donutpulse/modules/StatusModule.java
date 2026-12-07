package dev.donutpulse.modules;

import dev.donutpulse.core.Category;
import dev.donutpulse.core.Chat;
import dev.donutpulse.core.ClientModule;
import dev.donutpulse.core.ModuleManager;
import dev.donutpulse.core.Nums;
import dev.donutpulse.core.Session;
import dev.donutpulse.core.Settings;
import dev.donutpulse.core.Workers;
import dev.donutpulse.discord.DiscordService;
import dev.donutpulse.economy.BalanceService;
import dev.donutpulse.economy.PayStats;
import net.minecraft.client.Minecraft;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * Modul 1: Status-Update (Standard AN) inkl. Session-Meldungen.
 * <p>
 * Teil A: regelmaessige Discord-Nachricht (Status, Server, Kontostand, Aenderung, Gewinn/h, Gewinn seit Start).
 * Teil B: Session-Meldungen "DM beim Beitritt" / "DM beim Ausloggen". Eine eingeschaltete Session-Meldung ersetzt
 * die normale Beitritts- bzw. Offline-Meldung, damit nichts doppelt kommt.
 * <p>
 * "Gewinn" ist immer ANGEPASST: Kontostand + per Auto Pay gesendetes Geld. Dadurch zaehlen Zahlungen nicht als Verlust.
 */
public final class StatusModule extends ClientModule {
    public static StatusModule INSTANCE;

    static final String DEFAULT_SIDEBAR_REGEX = "(?i)(?:money|balance|bal|coins|cash)[^0-9]{0,12}([0-9][0-9.,]*\\s*[KMBT]?)(?![A-Za-z])";
    static final String DEFAULT_BAL_REGEX = "(?i)(?:balance|bal|money|coins|cash|you have)[^0-9]{0,20}([0-9][0-9.,]*\\s*[KMBT]?)(?![A-Za-z])";

    private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneId.systemDefault());
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm:ss").withZone(ZoneId.systemDefault());

    // ------------------------------------------------------------------ Einstellungen
    private final Settings.IntSetting intervalMin = integer("intervalMin", "Update-Intervall", 30, 1, 1440, "min");
    private final Settings.ChoiceSetting source = choice("source", "Kontostand-Quelle", "Scoreboard", "Scoreboard", "/bal");
    private final Settings.StrSetting sidebarRegex = str("sidebarRegex", "Sidebar-Regex", DEFAULT_SIDEBAR_REGEX);
    private final Settings.StrSetting balCommand = str("balCommand", "Kontostand-Befehl", "bal");
    private final Settings.StrSetting balRegex = str("balRegex", "Antwort-Regex (/bal)", DEFAULT_BAL_REGEX);
    private final Settings.IntSetting minGap = integer("minGap", "Mindestabstand Abfragen", 30, 0, 3600, "s");
    private final Settings.IntSetting balTimeout = integer("balTimeout", "Timeout /bal-Antwort", 6, 2, 60, "s");
    private final Settings.IntSetting retries = integer("retries", "Wiederholungen", 3, 0, 10, "");
    private final Settings.ChoiceSetting period = choice("period", "Messzeitraum Gewinn", "Seit letztem Update",
            "Seit letztem Update", "Letzte Stunde", "Letzter Tag", "Seit Start");
    private final Settings.BoolSetting msgPeriodic = bool("msgPeriodic", "Regelmaessiges Update senden", true);
    private final Settings.BoolSetting msgJoin = bool("msgJoin", "Normale Beitrittsmeldung (online)", true);
    private final Settings.BoolSetting msgOffline = bool("msgOffline", "Normale Offline-Meldung", true);
    private final Settings.BoolSetting sessionJoin = bool("sessionJoin", "DM beim Beitritt (Session)", true);
    private final Settings.BoolSetting sessionLeave = bool("sessionLeave", "DM beim Ausloggen (Session)", true);

    // ------------------------------------------------------------------ Zustand
    private record Sample(long timeMs, long balance, long adjusted) {
    }

    private final Deque<Sample> history = new ArrayDeque<>();
    private Sample firstSample;      // Basis fuer "seit Start"
    private Sample lastReport;       // Basis fuer "seit letztem Update"
    private long lastReportSent;     // PayStats.total() zum Zeitpunkt der letzten Meldung

    private volatile long nextUpdateAt;
    private volatile boolean sending;
    private volatile boolean sessionOpen;
    private volatile long sessionStartBalance = -1;
    private volatile long sessionStartSent;
    private volatile long generation;

    public StatusModule() {
        super("status", "Status-Update",
                "Sendet regelmaessig Status, Kontostand und Gewinn per Discord. Inklusive Beitritts-/Ausloggen-Meldungen.",
                Category.STATUS, true);
        INSTANCE = this;
        sidebarRegex.withHint("Gruppe 1 = Zahl (z. B. 1.5M, 2,500,000)");
        balRegex.withHint("Gilt auch fuer Auto Pay");
        balCommand.withHint("Ohne Slash. Gilt auch fuer Auto Pay");
        minGap.withHint("Innerhalb dieser Zeit wird die letzte Messung wiederverwendet");
        action("test", "Test senden", () -> sendNow(true));
        action("resetStart", "Start-Messung zuruecksetzen", () -> {
            synchronized (history) {
                history.clear();
                firstSample = null;
                lastReport = null;
            }
            Chat.info("Status-Update: Start-Messung zurueckgesetzt.");
        });
    }

    // ------------------------------------------------------------------ Konfiguration fuer andere Module
    /** Gemeinsame Konfiguration fuer Kontostandabfragen (auch von Auto Pay genutzt). */
    public BalanceService.Config balanceConfig(boolean allowCache, int retriesOverride) throws PatternSyntaxException {
        Pattern sb = Pattern.compile(sidebarRegex.get());
        Pattern bal = Pattern.compile(balRegex.get());
        return new BalanceService.Config(balCommand.get(), sb, bal,
                retriesOverride >= 0 ? retriesOverride : retries.get(),
                balTimeout.get() * 1000L, minGap.get() * 1000L, allowCache);
    }

    private BalanceService.Result measure() {
        try {
            BalanceService.Mode mode = source.get().equals("/bal") ? BalanceService.Mode.COMMAND : BalanceService.Mode.SCOREBOARD;
            long gen = generation;
            return BalanceService.read(mode, balanceConfig(true, -1), () -> gen != generation || !isEnabled());
        } catch (PatternSyntaxException e) {
            return new BalanceService.Result(null, "Ungueltige Regex: " + e.getDescription());
        }
    }

    // ------------------------------------------------------------------ Hooks
    @Override
    public void onEnable() {
        generation++;
        nextUpdateAt = System.currentTimeMillis() + intervalMin.get() * 60_000L;
    }

    @Override
    public void onDisable() {
        generation++;
    }

    @Override
    public void onConfigChanged(String key) {
        if (key.equals("intervalMin")) {
            nextUpdateAt = System.currentTimeMillis() + intervalMin.get() * 60_000L;
        }
    }

    @Override
    public void onJoin(Minecraft mc) {
        long gen = ++generation;
        sessionOpen = true;
        sessionStartBalance = -1;
        sessionStartSent = PayStats.total();
        nextUpdateAt = System.currentTimeMillis() + intervalMin.get() * 60_000L;
        if (!sessionJoin.get() && !msgJoin.get()) {
            return;
        }
        Workers.run("status-join", () -> {
            // Scoreboard/Server brauchen nach dem Beitritt einen Moment.
            if (!Workers.sleep(8000, () -> gen != generation || !Session.connected)) {
                return;
            }
            BalanceService.Result r = measure();
            if (r.ok()) {
                recordSample(r.value());
                sessionStartBalance = r.value();
            }
            if (gen != generation) {
                return;
            }
            if (sessionJoin.get()) {
                DiscordService.Embed e = DiscordService.embed("🟢 Beitritt")
                        .color(DiscordService.GREEN)
                        .field("Account", Session.account, true)
                        .field("Server", Session.server, true)
                        .field("Beitrittszeit", STAMP.format(Instant.ofEpochMilli(Session.joinTimeMs)), false);
                if (r.ok()) {
                    e.field("Kontostand", Nums.moneyFull(r.value()), false);
                } else {
                    e.field("Kontostand", "nicht lesbar: " + r.error(), false);
                }
                DiscordService.send(e);
            } else if (msgJoin.get()) {
                DiscordService.Embed e = DiscordService.embed("🟢 Status: Online")
                        .color(DiscordService.GREEN)
                        .field("Server", Session.server, true);
                if (!autoPayOn()) {
                    e.field("Kontostand", r.ok() ? Nums.moneyFull(r.value()) : "nicht lesbar: " + r.error(), false);
                }
                DiscordService.send(e);
            }
        });
    }

    @Override
    public void onTick(Minecraft mc) {
        if (!Session.connected || !msgPeriodic.get() || sending) {
            return;
        }
        long now = System.currentTimeMillis();
        if (now >= nextUpdateAt) {
            nextUpdateAt = now + intervalMin.get() * 60_000L;
            sendNow(false);
        }
    }

    @Override
    public void onDisconnect(Minecraft mc) {
        generation++;
        if (!sessionOpen) {
            return;
        }
        sessionOpen = false;
        DiscordService.Embed e = buildLeaveEmbed();
        if (e != null) {
            DiscordService.send(e);
        }
    }

    @Override
    public void onShutdown(Minecraft mc) {
        if (!sessionOpen) {
            return;
        }
        sessionOpen = false;
        DiscordService.Embed e = buildLeaveEmbed();
        if (e != null) {
            DiscordService.sendBlocking(e, 5000);
        }
    }

    /** Baut die Ausloggen-/Offline-Meldung gemaess den Schaltern; null = keine Meldung gewuenscht. */
    private DiscordService.Embed buildLeaveEmbed() {
        long now = System.currentTimeMillis();
        long dur = now - Session.joinTimeMs;
        BalanceService.Reading last = BalanceService.last;
        if (sessionLeave.get()) {
            long sent = PayStats.total() - sessionStartSent;
            DiscordService.Embed e = DiscordService.embed("🔴 Ausgeloggt")
                    .color(DiscordService.RED)
                    .field("Account", Session.account, true)
                    .field("Server", Session.server, true)
                    .field("Sitzungsdauer", Nums.duration(dur), false);
            if (last != null && sessionStartBalance >= 0) {
                long gain = last.value() - sessionStartBalance + sent;
                e.field("Geld in der Sitzung", Nums.signedMoney(gain) + (sent > 0 ? " (inkl. gesendetes Geld)" : ""), false);
            } else {
                e.field("Geld in der Sitzung", "unbekannt (keine Messung)", false);
            }
            e.field("Per Auto Pay gesendet", Nums.moneyFull(sent), false);
            return e;
        }
        if (msgOffline.get()) {
            return DiscordService.embed("🔴 Status: Offline")
                    .color(DiscordService.RED)
                    .field("Server", Session.server, true)
                    .field("Sitzungsdauer", Nums.duration(dur), true);
        }
        return null;
    }

    // ------------------------------------------------------------------ Senden
    private static boolean autoPayOn() {
        ClientModule m = ModuleManager.get().byId("autopay");
        return m != null && m.isEnabled();
    }

    /** Misst und sendet die Status-Nachricht (asynchron). */
    public void sendNow(boolean manual) {
        if (!Session.connected) {
            if (manual) {
                Chat.warn("Status-Update: nicht mit einem Server verbunden.");
            }
            return;
        }
        if (sending) {
            if (manual) {
                Chat.info("Status-Update: eine Nachricht wird gerade vorbereitet.");
            }
            return;
        }
        sending = true;
        long gen = generation;
        Workers.run("status-update", () -> {
            try {
                BalanceService.Result r = measure();
                if (gen != generation && !manual) {
                    return;
                }
                long now = System.currentTimeMillis();
                DiscordService.Embed e = r.ok() ? buildStatusEmbed(r.value(), now) : buildErrorEmbed(r.error());
                DiscordService.send(e, manual ? () -> Chat.good("Status-Test gesendet.") : null);
                if (r.ok()) {
                    synchronized (history) {
                        lastReport = history.peekLast();
                        lastReportSent = PayStats.total();
                    }
                }
            } finally {
                sending = false;
            }
        });
    }

    private DiscordService.Embed buildErrorEmbed(String cause) {
        DiscordService.Embed e = DiscordService.embed("⚠ Status: Fehler")
                .color(DiscordService.ORANGE)
                .field("Server", Session.server, true)
                .field("Ursache", cause, false);
        BalanceService.Reading last = BalanceService.last;
        if (last != null && !autoPayOn()) {
            e.field("Letzte erfolgreiche Messung", Nums.moneyFull(last.value()) + " um " + CLOCK.format(Instant.ofEpochMilli(last.timeMs())), false);
        }
        return e;
    }

    private DiscordService.Embed buildStatusEmbed(long balance, long now) {
        Sample cur = recordSample(balance);
        Sample first;
        Sample lastRep;
        long sentSinceReport;
        synchronized (history) {
            first = firstSample;
            lastRep = lastReport;
            sentSinceReport = PayStats.total() - lastReportSent;
        }
        Sample base = baseForPeriod(cur, lastRep, first);
        String perHour = "-";
        if (base != null && cur.timeMs() - base.timeMs() >= 60_000L) {
            double hours = (cur.timeMs() - base.timeMs()) / 3_600_000.0;
            perHour = Nums.signedMoney(Math.round((cur.adjusted() - base.adjusted()) / hours)) + " / h";
        }

        if (autoPayOn()) {
            // Auto Pay AN: nur Status, Server, Gewinn seit letzter Meldung, Gewinn/h, gesendetes Geld.
            Sample ref = lastRep != null ? lastRep : first;
            String profit = ref != null && ref != cur ? Nums.signedMoney(cur.adjusted() - ref.adjusted()) : "-";
            return DiscordService.embed("🟢 Status: Online")
                    .color(DiscordService.GREEN)
                    .field("Server", Session.server, true)
                    .field("Gewinn seit letzter Meldung", profit, true)
                    .field("Gewinn pro Stunde", perHour, true)
                    .field("Gesendet seit letzter Meldung", Nums.moneyFull(sentSinceReport), true)
                    .field("Gesendet insgesamt", Nums.moneyFull(PayStats.total()), true);
        }
        String change = lastRep != null && lastRep != cur ? Nums.signedMoney(cur.balance() - lastRep.balance()) : "-";
        String sinceStart = first != null && first != cur ? Nums.signedMoney(cur.adjusted() - first.adjusted()) : "-";
        return DiscordService.embed("🟢 Status: Online")
                .color(DiscordService.GREEN)
                .field("Server", Session.server, true)
                .field("Kontostand", Nums.moneyFull(cur.balance()), true)
                .field("Aenderung seit letztem Update", change, true)
                .field("Gewinn pro Stunde", perHour, true)
                .field("Gewinn seit Start", sinceStart, true);
    }

    private Sample baseForPeriod(Sample cur, Sample lastRep, Sample first) {
        String p = period.get();
        if (p.equals("Seit Start")) {
            return first;
        }
        if (p.equals("Seit letztem Update")) {
            return lastRep != null ? lastRep : first;
        }
        long window = p.equals("Letzte Stunde") ? 3_600_000L : 86_400_000L;
        long target = cur.timeMs() - window;
        synchronized (history) {
            Sample best = null;
            for (Sample s : history) {
                if (s.timeMs() <= target) {
                    best = s; // juengste Messung, die noch ausserhalb/an der Fenstergrenze liegt
                } else {
                    break;
                }
            }
            if (best == null) {
                best = history.peekFirst(); // Fenster noch nicht voll: aelteste Messung
            }
            return best;
        }
    }

    private Sample recordSample(long balance) {
        long now = System.currentTimeMillis();
        Sample s = new Sample(now, balance, balance + PayStats.total());
        synchronized (history) {
            history.addLast(s);
            if (firstSample == null) {
                firstSample = s;
            }
            long cutoff = now - 26L * 3_600_000L;
            while (history.size() > 2 && history.peekFirst().timeMs() < cutoff) {
                history.pollFirst();
            }
        }
        return s;
    }

    // ------------------------------------------------------------------ GUI-Infos
    @Override
    public List<String> infoLines() {
        List<String> out = new ArrayList<>();
        BalanceService.Reading r = BalanceService.last;
        String err = BalanceService.lastError;
        if (r != null) {
            out.add("Letzte Messung: " + Nums.money(r.value()) + " um " + CLOCK.format(Instant.ofEpochMilli(r.timeMs())) + " (" + r.source() + ")");
        } else {
            out.add("Noch keine erfolgreiche Messung");
        }
        if (err != null) {
            out.add("⚠ Fehler: " + err);
        }
        if (Session.connected && msgPeriodic.get()) {
            long left = Math.max(0, nextUpdateAt - System.currentTimeMillis());
            out.add("Naechstes Update in " + Nums.duration(left));
        }
        return out;
    }
}
