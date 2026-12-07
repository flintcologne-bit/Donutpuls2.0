package dev.donutpulse.core;

import dev.donutpulse.discord.DiscordService;

import java.util.List;

/** Allgemeine Einstellungen (Seite "Settings" in der GUI): Discord-Anbindung. */
public final class GeneralSettings {
    private GeneralSettings() {
    }

    public static final String DEFAULT_USER_ID = "1327373440298123286";

    public static final Settings.StrSetting WEBHOOK =
            new Settings.StrSetting("webhookUrl", "Webhook-URL", "", true);
    public static final Settings.StrSetting USER_ID =
            new Settings.StrSetting("discordUserId", "Discord-User-ID", DEFAULT_USER_ID, false);
    public static final Settings.BoolSetting PING =
            new Settings.BoolSetting("ping", "Mich anpingen (<@id>)", true);
    public static final Settings.BoolSetting ERRORS_IN_CHAT =
            new Settings.BoolSetting("discordErrorsInChat", "Discord-Fehler im Chat melden", true);
    public static final Settings.ActionSetting TEST =
            new Settings.ActionSetting("discordTest", "Test-Nachricht senden", false, DiscordService::sendTest);

    public static final List<Setting<?>> ALL = List.of(WEBHOOK, USER_ID, PING, ERRORS_IN_CHAT, TEST);
}
