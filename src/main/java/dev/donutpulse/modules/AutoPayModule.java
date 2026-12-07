package dev.donutpulse.modules;

import dev.donutpulse.DonutPulseClient;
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
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;
import java.util.OptionalLong;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * Modul 2: Auto Pay (Standard AUS).
 * <p>
 * Ablauf pro Zahlung: /bal ausfuehren und Kontostand aus der Chat-Antwort lesen (nur Werte ab 100.000, mit
 * Wiederholungen) -> Betrag berechnen (feste Summe oder 95 % des frisch gelesenen Kontostands) -> Sicherheitsgrenzen
 * pruefen -> /pay -> auf Bestaetigung in der Serverantwort warten. OHNE Bestaetigung wird nichts als erfolgreich
 * gemeldet oder gezaehlt.
 * <p>
 * Sicherheit: eigener Not-Aus (sofortiger Stopp), Hotkey nur zum STOPPEN (nie zum Starten), automatische Pause nach
 * N Fehlschlaegen.
 */
public final class AutoPayModule extends ClientModule {
    public static AutoPayModule INSTANCE;

    private static final Pattern NAME = Pattern.compile("^[.A-Za-z0-9_]{3,17}$");

    // ------------------------------------------------------------------ Einstellungen
    private final Settings.StrSetting recipient = str("recipient", "Empfaenger", "");
    private final Settings.ChoiceSetting mode = choice("mode", "Modus", "Feste Summe", "Feste Summe", "95% vom Geld");
    private final Settings.StrSetting amount = str("amount", "Betrag (Feste Summe)", "1M");
    private final Settings.IntSetting intervalMin = integer("intervalMin", "Zahlungsintervall", 60, 1, 10080, "min");
    private final Settings.StrSetting minBalance = str("minBalance", "Mindestkontostand", "100K");
    private final Settings.StrSetting maxPerPayment = str("maxPerPayment", "Max. Betrag pro Zahlung", "1B");
    private final Settings.StrSetting maxPerDay = str("maxPerDay", "Max. Betrag pro Tag", "10B");
    private final Settings.IntSetting balRetries = integer("balRetries", "/bal-Wiederholungen", 3, 0, 10, "");
    private final Settings.IntSetting confirmTimeout = integer("confirmTimeout", "Bestaetigungs-Timeout", 10, 3, 60, "s");
    private final Settings.IntSetting maxFailures = integer("maxFailures", "Pause nach Fehlschlaegen", 3, 1, 20, "");
    private final Settings.StrSetting confirmRegex = str("confirmRegex", "Bestaetigungs-Regex", "(?i)^\\W*you\\b.*\\b(?:paid|sent)\\b");
    private final Settings.StrSetting failRegex = str("failRegex", "Fehler-Regex",
            "(?i)(?:not enough|insufficient|cannot afford|can't afford|invalid|unknown player|not online|offline|not found|must be|too (?:low|small))");
    private final Settings.BoolSetting discord = bool("discord", "Discord-Meldung pro Zahlung", true);
    private final Settings.BoolSetting chatNotify = bool("chatNotify", "Chat-Meldung", false);

    // ------------------------------------------------------------------ Zustand
    private volatile long gen;
    private volatile boolean busy;
    private volatile boolean paused;
    private volatile String pauseReason = "";
    private volatile long nextPayAt;
    private volatile String lastResult = "Noch keine Zahlung";
    private int failures;

    private static final class Confirm {
        final String recipient;
        final Pattern ok;
        final Pattern fail;
        final CompletableFuture<String> future = new CompletableFuture<>(); // null = OK, sonst Fehlertext

        Confirm(String recipient, Pattern ok, Pattern fail) {
            this.recipient = recipient.toLowerCase();
            this.ok = ok;
            this.fail = fail;
        }
    }

    private volatile Confirm confirm;

    public AutoPayModule() {
        super("autopay", "Auto Pay",
                "Zahlt per /pay regelmaessig an einen Empfaenger. Mit Not-Aus, Limits und Bestaetigungspruefung.",
                Category.ECONOMY, false);
        INSTANCE = this;
        hotkey(GLFW.GLFW_KEY_UNKNOWN); // Not-Aus-Hotkey, standardmaessig ungebunden (Optionen > Steuerung)
        amount.withHint("z. B. 500K, 1.5M, 2B");
        minBalance.withHint("Darunter wird nicht gezahlt");
        maxPerPayment.withHint("Wird bei Ueberschreitung gekappt");
        maxPerDay.withHint("Summe bestaetigter Zahlungen pro Kalendertag");
        confirmRegex.withHint("Zeile muss auch den Empfaengernamen enthalten");
        dangerAction("stop", "NOT-AUS", this::emergencyStop);
        action("resume", "Fortsetzen (nach Pause)", this::resume);
    }

    // ------------------------------------------------------------------ Not-Aus / Pause
    /** Sofortiger Stopp: Modul aus, laufende Zahlung abgebrochen. Jederzeit aufrufbar (auch aus der GUI). */
    public void emergencyStop() {
        gen++;
        Confirm c = confirm;
        if (c != null) {
            c.future.complete("Not-Aus");
        }
        boolean was = isEnabled();
        ModuleManager.get().setEnabled(this, false);
        Chat.warn(was ? "Auto Pay: NOT-AUS - gestoppt." : "Auto Pay ist bereits aus.");
    }

    /** Hotkey: darf Auto Pay nur STOPPEN, nie einschalten. */
    @Override
    public void onHotkey() {
        if (isEnabled()) {
            emergencyStop();
        } else {
            Chat.info("Auto Pay ist aus (der Hotkey dient nur als Not-Aus).");
        }
    }

    private void resume() {
        if (!isEnabled()) {
            Chat.info("Auto Pay ist aus - zuerst einschalten.");
            return;
        }
        paused = false;
        failures = 0;
        nextPayAt = System.currentTimeMillis() + intervalMin.get() * 60_000L;
        Chat.good("Auto Pay fortgesetzt.");
    }

    // ------------------------------------------------------------------ Hooks
    @Override
    public void onEnable() {
        gen++;
        paused = false;
        failures = 0;
        busy = false;
        nextPayAt = System.currentTimeMillis() + intervalMin.get() * 60_000L;
    }

    @Override
    public void onDisable() {
        gen++;
        Confirm c = confirm;
        if (c != null) {
            c.future.complete("Modul ausgeschaltet");
        }
    }

    @Override
    public void onConfigChanged(String key) {
        if (key.equals("intervalMin")) {
            nextPayAt = System.currentTimeMillis() + intervalMin.get() * 60_000L;
        }
    }

    @Override
    public void onJoin(Minecraft mc) {
        // Dem Server nach dem Beitritt etwas Zeit lassen.
        nextPayAt = Math.max(nextPayAt, System.currentTimeMillis() + 30_000L);
    }

    @Override
    public void onDisconnect(Minecraft mc) {
        gen++; // laufenden Zyklus abbrechen
        busy = false;
    }

    @Override
    public void onTick(Minecraft mc) {
        if (!Session.connected || paused || busy) {
            return;
        }
        if (System.currentTimeMillis() < nextPayAt) {
            return;
        }
        busy = true;
        long myGen = gen;
        Workers.run("autopay", () -> cycle(myGen));
    }

    @Override
    public void onChat(String text) {
        Confirm c = confirm;
        if (c == null || c.future.isDone()) {
            return;
        }
        if (!text.toLowerCase().contains(c.recipient)) {
            return;
        }
        if (c.fail.matcher(text).find()) {
            c.future.complete("Server meldet: " + (text.length() > 100 ? text.substring(0, 100) : text));
        } else if (c.ok.matcher(text).find()) {
            c.future.complete(null);
        }
    }

    // ------------------------------------------------------------------ Zahlungszyklus (Worker-Thread)
    private void cycle(long myGen) {
        try {
            // --- Einstellungen pruefen
            String rec = recipient.get().trim();
            if (!NAME.matcher(rec).matches()) {
                pause("Empfaengername fehlt oder ist ungueltig", false);
                return;
            }
            OptionalLong minB = Nums.parse(minBalance.get());
            OptionalLong maxPay = Nums.parse(maxPerPayment.get());
            OptionalLong maxDay = Nums.parse(maxPerDay.get());
            boolean percent = mode.get().startsWith("95");
            OptionalLong fixed = Nums.parse(amount.get());
            if (minB.isEmpty() || maxPay.isEmpty() || maxDay.isEmpty() || (!percent && fixed.isEmpty())) {
                pause("Ungueltiger Betrag in den Einstellungen (Betrag/Limits)", false);
                return;
            }
            Pattern okP;
            Pattern failP;
            BalanceService.Config cfg;
            try {
                okP = Pattern.compile(confirmRegex.get());
                failP = Pattern.compile(failRegex.get());
                cfg = StatusModule.INSTANCE.balanceConfig(false, balRetries.get());
            } catch (PatternSyntaxException e) {
                pause("Ungueltige Regex: " + e.getDescription(), false);
                return;
            }

            // --- Kontostand frisch per Befehl lesen (vor JEDER Zahlung)
            BalanceService.Result r = BalanceService.read(BalanceService.Mode.COMMAND, cfg, () -> gen != myGen);
            if (gen != myGen) {
                return;
            }
            if (!r.ok()) {
                failure(myGen, "Kontostand nicht lesbar: " + r.error());
                return;
            }
            long bal = r.value();

            // --- Betrag und Sicherheitsgrenzen
            if (bal < minB.getAsLong()) {
                lastResult = "Uebersprungen: Kontostand " + Nums.money(bal) + " unter Mindestkontostand";
                return;
            }
            long amt = percent ? bal / 100 * 95 + (bal % 100) * 95 / 100 : fixed.getAsLong();
            amt = Math.min(amt, maxPay.getAsLong());
            long remainingToday = maxDay.getAsLong() - PayStats.today();
            if (remainingToday <= 0) {
                lastResult = "Uebersprungen: Tageslimit erreicht";
                return;
            }
            amt = Math.min(amt, remainingToday);
            if (amt <= 0) {
                lastResult = "Uebersprungen: Betrag ist 0";
                return;
            }
            if (amt > bal) {
                lastResult = "Uebersprungen: Kontostand " + Nums.money(bal) + " reicht nicht fuer " + Nums.money(amt);
                return;
            }

            // --- Zahlung ausloesen
            Confirm c = new Confirm(rec, okP, failP);
            confirm = c;
            final String cmd = "pay " + rec + " " + amt;
            Minecraft mc = Minecraft.getInstance();
            boolean sent;
            try {
                sent = Chat.onClient(() -> {
                    if (gen != myGen || mc.player == null || mc.player.connection == null) {
                        return false;
                    }
                    mc.player.connection.sendCommand(cmd);
                    return true;
                }, 3000);
            } catch (Exception e) {
                failure(myGen, "Befehl konnte nicht gesendet werden");
                return;
            }
            if (!sent) {
                return; // abgebrochen / getrennt
            }

            // --- Bestaetigung abwarten
            String problem;
            try {
                problem = c.future.get(confirmTimeout.get(), TimeUnit.SECONDS);
            } catch (java.util.concurrent.TimeoutException te) {
                problem = "Keine Zahlungsbestaetigung vom Server innerhalb von " + confirmTimeout.get() + " s";
            }
            if (gen != myGen) {
                return;
            }
            if (problem != null) {
                failure(myGen, problem);
                return;
            }
            // BESTAETIGT: erst jetzt zaehlen und melden.
            failures = 0;
            PayStats.addConfirmed(amt);
            lastResult = "OK: " + Nums.money(amt) + " an " + rec;
            notifyPaid(rec, amt, bal, percent);
        } catch (Throwable t) {
            DonutPulseClient.LOG.error("[DonutPulse] Auto Pay: unerwarteter Fehler", t);
            failure(myGen, "Interner Fehler: " + t.getClass().getSimpleName());
        } finally {
            confirm = null;
            busy = false;
            if (gen == myGen) {
                nextPayAt = System.currentTimeMillis() + intervalMin.get() * 60_000L;
            }
        }
    }

    private void failure(long myGen, String reason) {
        if (gen != myGen) {
            return;
        }
        failures++;
        lastResult = "Fehlgeschlagen: " + reason;
        DonutPulseClient.LOG.warn("[DonutPulse] Auto Pay Fehlschlag {}/{}: {}", failures, maxFailures.get(), reason);
        Chat.warn("Auto Pay: " + reason + " (" + failures + "/" + maxFailures.get() + ")");
        if (discord.get()) {
            DiscordService.send(DiscordService.embed("⚠ Auto Pay: Zahlung fehlgeschlagen")
                    .color(DiscordService.ORANGE)
                    .field("Server", Session.server, true)
                    .field("Ursache", reason, false)
                    .field("Fehlschlaege", failures + " / " + maxFailures.get(), true));
        }
        if (failures >= maxFailures.get()) {
            pause(failures + " Fehlschlaege in Folge: " + reason, true);
        }
    }

    private void pause(String reason, boolean afterFailures) {
        paused = true;
        pauseReason = reason;
        Chat.warn("Auto Pay PAUSIERT: " + reason + " - in der GUI 'Fortsetzen' druecken.");
        if (discord.get()) {
            DiscordService.send(DiscordService.embed("⏸ Auto Pay pausiert")
                    .color(DiscordService.RED)
                    .field("Server", Session.server, true)
                    .field("Grund", reason, false));
        }
    }

    private void notifyPaid(String rec, long amt, long balBefore, boolean percent) {
        if (chatNotify.get()) {
            Chat.good("Auto Pay: " + Nums.money(amt) + " an " + rec + " gesendet (bestaetigt).");
        }
        if (discord.get()) {
            DiscordService.send(DiscordService.embed("💸 Zahlung bestaetigt")
                    .color(DiscordService.GREEN)
                    .field("Empfaenger", rec, true)
                    .field("Betrag", Nums.moneyFull(amt), true)
                    .field("Modus", percent ? "95% vom Geld" : "Feste Summe", true)
                    .field("Kontostand vorher", Nums.moneyFull(balBefore), false)
                    .field("Heute gesendet", Nums.moneyFull(PayStats.today()), true)
                    .field("Insgesamt gesendet", Nums.moneyFull(PayStats.total()), true));
        }
    }

    // ------------------------------------------------------------------ GUI-Infos
    @Override
    public List<String> infoLines() {
        List<String> out = new ArrayList<>();
        if (paused) {
            out.add("⏸ PAUSIERT: " + pauseReason);
        } else if (busy) {
            out.add("Zahlung laeuft ...");
        } else if (Session.connected) {
            out.add("Naechste Zahlung in " + Nums.duration(Math.max(0, nextPayAt - System.currentTimeMillis())));
        } else {
            out.add("Nicht verbunden");
        }
        out.add("Letztes Ergebnis: " + lastResult);
        out.add("Heute gesendet: " + Nums.money(PayStats.today()) + " | Insgesamt: " + Nums.money(PayStats.total()));
        return out;
    }
}
