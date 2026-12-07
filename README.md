# DonutPulse 2.0

Rein clientseitiger Fabric-Mod (ein Mod, sieben Module, eine gemeinsame GUI), gedacht für DonutSMP.

- Minecraft 1.21.11, Fabric Loader ≥ 0.18.1, Fabric API 0.139.5+1.21.11, Java 21
- Gebaut mit Gradle + Fabric Loom (Mojang-Mappings)
- Konfiguration: `config/donutpulse.json` (wird beim Ändern und Schließen der GUI gespeichert)

## Installation

1. Fabric Loader für 1.21.11 installieren, Fabric API in den `mods`-Ordner legen.
2. `DonutPulse-2.0.0.jar` in den `mods`-Ordner legen.
3. Spiel starten, **Rechts-Shift** drückt die GUI auf (Taste änderbar unter *Optionen → Steuerung → Tastenbelegung → DonutPulse*).

## JAR bauen

**Lokal** (JDK 21 nötig, Internet für den ersten Lauf):

```bash
./gradlew build          # Windows: gradlew.bat build
```

Die fertige Mod-Datei liegt danach in `build/libs/DonutPulse-2.0.0.jar` (die Datei **ohne** `-sources`).

**Ohne lokale Installation (GitHub Actions):**

1. Projektordner als neues GitHub-Repository hochladen (inkl. `.github/workflows/build.yml`).
2. Reiter *Actions* → Workflow *Build DonutPulse* läuft bei jedem Push (oder manuell über *Run workflow*).
3. Im fertigen Lauf unter *Artifacts* die Datei `donutpulse-jar` herunterladen und entpacken.

## Discord-Webhook einrichten

1. Discord: Servereinstellungen → Integrationen → Webhooks → *Neuer Webhook* → Kanal wählen → *Webhook-URL kopieren*.
2. In der GUI: **Settings** → *Webhook-URL* einfügen (Strg+V). Die Discord-User-ID steht standardmäßig auf `1327373440298123286` und kann dort geändert werden.
3. *Test-Nachricht senden* drücken. Die Nachricht pingt nur diese eine ID (`allowed_mentions`), und in jedem Embed steht dein Minecraft-Accountname als Author.

Fehler beim Senden erscheinen als Chat-Hinweis und im Log.

## Bedienung der GUI

- Links Kategorien mit Modulanzahl, oben Suche (filtert live) und „X Module, Y aktiv“, rechts Umschalter Listen-/Kachelansicht.
- Zeile anklicken klappt die Einstellungen auf, der Schalter rechts schaltet das Modul ein/aus.
- Direkt unter der Kopfzeile liegen immer sichtbar die Schnellschalter **AFK Mode**, **Auto Pay** und **NOT-AUS**.
- Eingabefelder: anklicken, tippen, Enter oder Wegklicken übernimmt, Esc verwirft. Listen: Eintrag tippen, Enter oder „+“.
- Prozent-Regler (5 %-Schritte): Klick = +5, Shift-Klick oder Rechtsklick = −5, Mausrad = ±5.
- *Keybinds* zeigt alle Hotkeys. Alles wird beim Schließen (und bei jeder Änderung) gespeichert.

## Module

| Modul | Standard | Kurzbeschreibung |
|---|---|---|
| Status-Update | AN | Regelmäßige Discord-Meldung (Status, Server, Kontostand, Änderung, Gewinn/h, Gewinn seit Start) plus Session-Meldungen beim Beitritt und Ausloggen |
| Auto Pay | AUS | `/bal` lesen → `/pay <Spieler> <Betrag>` → Bestätigung abwarten; mit Limits, Auto-Pause und Not-Aus |
| Farm / Performance Saver | AUS | Weniger Rendering, eigene FPS-Limits, kein Pause-Menü |
| Mining Mode | AUS | Reine Statusanzeige (manuelles Abbauen), optional im HUD |
| AFK Mode | AUS | Kein Pause-Menü, Verbindung bleibt, im Hintergrund weniger Leistung; Hotkey (Standard F8) |
| Chat Alerts | AUS | PN, Namens-Erwähnung, Schlüsselwörter, Handel → Discord und/oder Sound |
| Inventory Monitor | AUS | Item-Zähler, Mindestbestand, volles Inventar → Chat/Discord |

### Status-Update (inkl. Session-Meldungen)

- Kontostand per **Scoreboard** (Regex einstellbar, Gruppe 1 = Zahl mit K/M/B/T) oder per **/bal** (Befehl und Antwort-Regex einstellbar).
- Nur Werte ab **100.000** zählen; kleinere gelten als Fehllesung und lösen eine Wiederholung aus.
- „Gewinn“ rechnet per Auto Pay gesendetes Geld mit ein, damit Zahlungen nicht als Verlust zählen.
- Eine eingeschaltete Session-Meldung („DM beim Beitritt“ / „DM beim Ausloggen“) ersetzt die normale Online-/Offline-Meldung, damit nichts doppelt kommt.
- Ist der Kontostand nicht lesbar, zeigen GUI und Discord einen Fehlerstatus mit Ursache.
- Ist Auto Pay AN, zeigt die Status-Nachricht nur Status, Server, Gewinn seit letzter Meldung, Gewinn/h und gesendetes Geld (Kontostand und Umsatz entfallen).

### Auto Pay

- Eine Zahlung wird **nur** als erfolgreich gemeldet und gezählt, wenn der Server sie bestätigt (Bestätigungs-Regex, Zeile muss den Empfängernamen enthalten). Ohne Bestätigung gilt sie als Fehlschlag.
- Not-Aus: GUI-Button, Schnellschalter oder Hotkey (standardmäßig ungebunden, in den Steuerungsoptionen belegbar). Der Hotkey kann Auto Pay nur **stoppen**, nie starten.
- Nach N Fehlschlägen pausiert Auto Pay mit Meldung; „Fortsetzen“ in den Einstellungen.
- **Bitte einmal prüfen:** Die Standard-Regex für Bestätigung/Fehler (`You paid …`) ist eine Annahme. Kommt die Serverantwort anders, passt die Regex in den Einstellungen an, sonst meldet Auto Pay Fehlschläge. Teste zuerst mit kleinem Betrag.

### Farm / AFK – gemeinsame Werte

FPS-Limit, Render Distance, Partikel und „No Pause“ laufen über eine zentrale Stelle (`SharedSettings`):

- Der Originalwert wird einmal gemerkt und erst zurückgesetzt, wenn **kein** Modul ihn mehr beansprucht.
- Bei mehreren Ansprüchen gilt der restriktivste Wert; es wird nie mehr FPS/Render Distance erzwungen, als du eingestellt hattest.
- Beide Module greifen nur bei bestehender Serververbindung; beim Ausschalten und Disconnect gelten sofort wieder die Originalwerte.
- FPS-Limit: wirkt über einen Mixin auf den Framerate-Limiter, ohne deine Option „Max. Framerate“ zu ändern (so sind auch 5 und 15 FPS möglich). Greift der Mixin in einer anderen MC-Version nicht, weicht der Mod automatisch auf die Option aus (nur 10er-Schritte, mindestens 10).
- „Piston-Animationen aus“ blendet bewegte Blöcke/Kolbenkopf während der Bewegung aus.
- Entity/Block-Entity-Distanz: 100 % = unverändert (Basis 64 Blöcke). Spieler werden nie ausgeblendet.
- Partikel: ab 67 % „Alle“, ab 34 % „Reduziert“, darunter „Minimal“.
- Render Distance im Hintergrund zu senken verkleinert auch den vom Server gesendeten Chunk-Radius; beim Zurückwechseln lädt das Spiel Chunks nach.
- **No Pause:** Beim Fokusverlust gibt das Betriebssystem gedrückte Tasten frei. Sneak daher als **Toggle** einstellen.
- AFK Mode und Mining Mode bewegen nie den Spieler und erzeugen keine Klicks, Tastendrücke oder Abbauaktionen.

## Neues Modul hinzufügen

1. Klasse in `src/main/java/dev/donutpulse/modules/` anlegen, von `ClientModule` erben:

   ```java
   public final class BeispielModule extends ClientModule {
       private final Settings.BoolSetting laut = bool("laut", "Laut sein", true);

       public BeispielModule() {
           super("beispiel", "Beispiel", "Kurzbeschreibung", Category.UTILITY, false);
       }

       @Override public void onTick(Minecraft mc) { /* nur aktiv, wenn eingeschaltet */ }
   }
   ```

2. In `DonutPulseClient#registerModules()` eine Zeile ergänzen: `mm.register(new BeispielModule());`

Verfügbare Hooks: `onEnable`, `onDisable`, `onTick`, `onChat`, `onJoin`, `onDisconnect`, `onConfigChanged` (plus `onShutdown`, `onHotkey`, `infoLines`). Setting-Typen: `bool`, `integer`, `percent`, `str`, `choice`, `list`, `action`. Discord-Nachrichten immer über `DiscordService.send(DiscordService.embed("Titel")…)`, geteilte Spielwerte über `SharedSettings.claim(...)`.

## Sicherheit und Robustheit

- Jeder Hook läuft in `try/catch (Throwable)`; ein Fehler in einem Modul trifft weder andere Module noch Minecraft.
- Alle Netzwerkzugriffe laufen asynchron (eigener Discord-Thread, Worker-Pool).
- Mixins sind „weich“ (`require = 0`, Konfiguration `required: false`): Passt eine Stelle nicht, passiert nichts.

## Dateien

```
build.gradle / gradle.properties / settings.gradle / gradlew(.bat) / gradle/wrapper
.github/workflows/build.yml        GitHub-Actions-Build
src/main/resources/fabric.mod.json, donutpulse.mixins.json, assets/donutpulse/lang
src/main/java/dev/donutpulse/
  DonutPulseClient.java            Einstiegspunkt, Module/Hotkeys/Events
  core/                            ClientModule, ModuleManager, Settings, SharedSettings, Session, Chat, Nums, Workers
  discord/DiscordService.java      zentraler Webhook-Versand
  economy/                         Kontostand lesen (Scoreboard, /bal), Zahlungsstatistik
  modules/                         die sieben Module
  gui/                             DonutScreen (GUI), Ui (Zeichenhelfer)
  mixin/                           weiche Render-/FPS-Mixins
  compat/Compat.java               versionsempfindliche APIs (Tastenkategorie, HUD) an einer Stelle
```
