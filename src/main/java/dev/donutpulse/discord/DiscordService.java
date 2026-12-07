package dev.donutpulse.discord;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.donutpulse.DonutPulseClient;
import dev.donutpulse.core.Chat;
import dev.donutpulse.core.GeneralSettings;
import dev.donutpulse.core.Session;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/**
 * Zentraler Discord-Service: ALLE Module senden darüber.
 * <ul>
 *   <li>Nachrichten sind Embeds (Titel, Farbe, Felder, Footer).</li>
 *   <li>In jedem Embed steht der Minecraft-Accountname als Author.</li>
 *   <li>Versand laeuft asynchron in einem eigenen Single-Thread (Reihenfolge bleibt erhalten).</li>
 *   <li>Ping als {@code <@id>} mit allowed_mentions - nur diese eine ID kann gepingt werden.</li>
 * </ul>
 */
public final class DiscordService {
    private DiscordService() {
    }

    public static final int GREEN = 0x57F287;
    public static final int RED = 0xED4245;
    public static final int ORANGE = 0xFAA61A;
    public static final int BLUE = 0x5865F2;
    public static final int PURPLE = 0x8B6CFF;
    public static final int GRAY = 0x99AAB5;

    private static final Pattern WEBHOOK = Pattern.compile(
            "^https://(?:(?:ptb|canary)\\.)?discord(?:app)?\\.com/api/(?:v\\d+/)?webhooks/\\d+/[\\w-]+/?(?:\\?.*)?$");
    private static final Pattern USER_ID = Pattern.compile("^\\d{5,25}$");
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm:ss").withZone(ZoneId.systemDefault());

    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    private static final ExecutorService QUEUE = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "donutpulse-discord");
        t.setDaemon(true);
        return t;
    });

    private static volatile long lastErrorChatAt;

    // ------------------------------------------------------------------ Embed
    public static final class Embed {
        private String title = "";
        private String description = "";
        private int color = PURPLE;
        private final List<String[]> fields = new ArrayList<>();
        private String footer = "";
        private boolean ping = true;

        public Embed title(String t) {
            this.title = t == null ? "" : t;
            return this;
        }

        public Embed description(String d) {
            this.description = d == null ? "" : d;
            return this;
        }

        public Embed color(int c) {
            this.color = c;
            return this;
        }

        public Embed field(String name, String value, boolean inline) {
            fields.add(new String[]{name, value == null || value.isEmpty() ? "-" : value, inline ? "1" : "0"});
            return this;
        }

        public Embed footer(String f) {
            this.footer = f == null ? "" : f;
            return this;
        }

        /** Soll diese Nachricht den Nutzer anpingen? (Standard ja, sofern in den Einstellungen aktiv.) */
        public Embed ping(boolean p) {
            this.ping = p;
            return this;
        }
    }

    public static Embed embed(String title) {
        return new Embed().title(title);
    }

    // ------------------------------------------------------------------ Senden
    /** Asynchron senden. Fehler gehen als Chat-Hinweis und ins Log. */
    public static void send(Embed e) {
        send(e, null);
    }

    public static void send(Embed e, Runnable onSuccess) {
        final String json;
        final String url;
        try {
            url = GeneralSettings.WEBHOOK.get().trim();
            String problem = validate(url);
            if (problem != null) {
                fail(problem);
                return;
            }
            json = buildJson(e);
        } catch (Throwable t) {
            fail("Nachricht konnte nicht erstellt werden: " + t);
            return;
        }
        QUEUE.execute(() -> {
            try {
                String err = post(url, json);
                if (err == null) {
                    if (onSuccess != null) {
                        onSuccess.run();
                    }
                } else {
                    fail(err);
                }
            } catch (Throwable t) {
                fail("Versand fehlgeschlagen: " + t);
            }
        });
    }

    /** Blockierend senden (nur fuer das Beenden des Spiels, nie auf dem Render-Thread im Normalbetrieb). */
    public static void sendBlocking(Embed e, long timeoutMs) {
        CompletableFuture<Void> done = new CompletableFuture<>();
        try {
            String url = GeneralSettings.WEBHOOK.get().trim();
            if (validate(url) != null) {
                return;
            }
            String json = buildJson(e);
            QUEUE.execute(() -> {
                try {
                    post(url, json);
                } catch (Throwable ignored) {
                }
                done.complete(null);
            });
            done.get(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (Throwable ignored) {
        }
    }

    /** Test-Nachricht aus den Einstellungen. */
    public static void sendTest() {
        Embed e = embed("DonutPulse - Test")
                .color(PURPLE)
                .description("Die Verbindung zum Webhook funktioniert.")
                .field("Version", "DonutPulse " + DonutPulseClient.VERSION, true)
                .field("Server", Session.connected ? Session.server : "nicht verbunden", true)
                .field("Zeit", TIME.format(Instant.now()), false);
        send(e, () -> Chat.good("Discord-Test gesendet."));
    }

    // ------------------------------------------------------------------ Intern
    private static String validate(String url) {
        if (url == null || url.isBlank()) {
            return "Keine Webhook-URL eingestellt (Settings > Webhook-URL).";
        }
        if (!WEBHOOK.matcher(url).matches()) {
            return "Die Webhook-URL sieht nicht wie eine Discord-Webhook-URL aus.";
        }
        return null;
    }

    private static String buildJson(Embed e) {
        JsonObject root = new JsonObject();
        String id = GeneralSettings.USER_ID.get().trim();
        boolean idOk = USER_ID.matcher(id).matches();
        boolean ping = GeneralSettings.PING.get() && e.ping && idOk;
        JsonObject allowed = new JsonObject();
        JsonArray parse = new JsonArray();
        allowed.add("parse", parse); // nichts automatisch erlauben
        if (ping) {
            root.addProperty("content", "<@" + id + ">");
            JsonArray users = new JsonArray();
            users.add(id);
            allowed.add("users", users);
        }
        root.add("allowed_mentions", allowed);
        root.addProperty("username", "DonutPulse");

        JsonObject em = new JsonObject();
        em.addProperty("title", cut(e.title, 256));
        if (!e.description.isEmpty()) {
            em.addProperty("description", cut(e.description, 4000));
        }
        em.addProperty("color", e.color & 0xFFFFFF);
        // Accountname in JEDER Nachricht
        JsonObject author = new JsonObject();
        author.addProperty("name", cut(Session.account, 256));
        em.add("author", author);
        JsonArray fs = new JsonArray();
        for (String[] f : e.fields) {
            if (fs.size() >= 25) {
                break;
            }
            JsonObject fo = new JsonObject();
            fo.addProperty("name", cut(f[0], 256));
            fo.addProperty("value", cut(f[1], 1024));
            fo.addProperty("inline", "1".equals(f[2]));
            fs.add(fo);
        }
        if (!fs.isEmpty()) {
            em.add("fields", fs);
        }
        JsonObject foot = new JsonObject();
        String ft = e.footer.isEmpty() ? "DonutPulse " + DonutPulseClient.VERSION : e.footer;
        foot.addProperty("text", cut(ft, 2000));
        em.add("footer", foot);
        em.addProperty("timestamp", Instant.now().toString());
        JsonArray embeds = new JsonArray();
        embeds.add(em);
        root.add("embeds", embeds);
        return root.toString();
    }

    private static String cut(String s, int max) {
        if (s == null) {
            return "";
        }
        return s.length() <= max ? s : s.substring(0, max - 1) + "…";
    }

    /** @return null bei Erfolg, sonst eine Fehlerbeschreibung. */
    private static String post(String url, String json) throws Exception {
        for (int attempt = 0; attempt < 3; attempt++) {
            HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(15))
                    .header("Content-Type", "application/json")
                    .header("User-Agent", "DonutPulse/" + DonutPulseClient.VERSION)
                    .POST(HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8))
                    .build();
            HttpResponse<String> resp = HTTP.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            int code = resp.statusCode();
            if (code >= 200 && code < 300) {
                return null;
            }
            if (code == 429) {
                double wait = 2.0;
                try {
                    wait = JsonParser.parseString(resp.body()).getAsJsonObject().get("retry_after").getAsDouble();
                } catch (Throwable ignored) {
                }
                Thread.sleep((long) (Math.min(wait, 15.0) * 1000) + 200);
                continue;
            }
            String body = resp.body() == null ? "" : resp.body();
            return "Discord antwortete mit HTTP " + code + (body.isEmpty() ? "" : " - " + cut(body, 160));
        }
        return "Discord-Ratelimit: Nachricht verworfen.";
    }

    private static void fail(String msg) {
        DonutPulseClient.LOG.warn("[DonutPulse] Discord: {}", msg);
        long now = System.currentTimeMillis();
        if (GeneralSettings.ERRORS_IN_CHAT.get() && now - lastErrorChatAt > 20_000) {
            lastErrorChatAt = now;
            Chat.warn("Discord: " + msg);
        }
    }
}
