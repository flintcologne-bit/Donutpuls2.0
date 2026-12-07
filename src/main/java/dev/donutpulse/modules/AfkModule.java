package dev.donutpulse.modules;

import dev.donutpulse.core.Category;
import dev.donutpulse.core.ClientModule;
import dev.donutpulse.core.Session;
import dev.donutpulse.core.Settings;
import dev.donutpulse.core.SharedSettings;
import net.minecraft.client.Minecraft;
import org.lwjgl.glfw.GLFW;

import java.util.List;

/**
 * Modul 5: AFK Mode (Standard AUS) - unabhaengiger Hauptschalter.
 * <p>
 * Das Modul bewegt den Spieler NICHT, erzeugt KEINE Tastendruecke, Klicks oder Abbauaktionen. Es verhindert nur
 * das automatische Pause-Menue beim Fokusverlust (die Serververbindung bleibt dadurch bestehen) und spart im
 * Hintergrund Leistung (FPS-Limit, Render Distance, Partikel, Entity-Rendering). Sobald das Fenster wieder
 * Fokus hat, gelten die normalen Werte.
 */
public final class AfkModule extends ClientModule {
    private final Settings.ChoiceSetting bgFps = choice("bgFps", "Hintergrund-FPS", "10", "5", "10", "15", "20", "30");
    private final Settings.IntSetting bgRenderDistance = integer("bgRenderDistance", "Hintergrund-Render-Distance", 4, 2, 32, "Chunks");
    private final Settings.IntSetting bgParticles = percent("bgParticles", "Hintergrund-Partikel", 0);
    private final Settings.IntSetting bgEntities = percent("bgEntities", "Hintergrund-Entity-Rendering", 25);
    private final Settings.BoolSetting noPause = bool("noPause", "No Pause (kein Pause-Menue bei Fokusverlust)", true);
    private final Settings.BoolSetting reduceFps = bool("reduceFps", "Im Hintergrund: FPS begrenzen", true);
    private final Settings.BoolSetting reduceRd = bool("reduceRd", "Im Hintergrund: Render Distance senken", true);
    private final Settings.BoolSetting reduceParticles = bool("reduceParticles", "Im Hintergrund: Partikel reduzieren", true);
    private final Settings.BoolSetting reduceEntities = bool("reduceEntities", "Im Hintergrund: Entity-Rendering reduzieren", true);

    private volatile boolean background;

    public AfkModule() {
        super("afk", "AFK Mode",
                "Spiel laeuft bei Fokusverlust weiter, kein Pause-Menue, Verbindung bleibt. Spart im Hintergrund Leistung.",
                Category.PERFORMANCE, false);
        hotkey(GLFW.GLFW_KEY_F8); // aenderbar unter Optionen > Steuerung > DonutPulse
        noPause.withHint("Sneak per Toggle nutzen - Tasten werden bei Fokusverlust freigegeben");
    }

    @Override
    public void onEnable() {
        apply(Minecraft.getInstance());
    }

    @Override
    public void onTick(Minecraft mc) {
        apply(mc);
    }

    @Override
    public void onConfigChanged(String key) {
        apply(Minecraft.getInstance());
    }

    private void apply(Minecraft mc) {
        if (!Session.connected) {
            // Ohne Serververbindung greift das Modul nicht: alles bleibt/ist auf den Originalwerten.
            SharedSettings.releaseAll(id);
            background = false;
            return;
        }
        SharedSettings.claimFlag(id, SharedSettings.Key.NO_PAUSE, noPause.get());
        background = !mc.isWindowActive();
        boolean bg = background;
        // Nur im Hintergrund; mit Fokus werden die Anspruche freigegeben -> normale Werte.
        toggleClaim(SharedSettings.Key.FPS_LIMIT, bg && reduceFps.get(), parse(bgFps.get(), 10));
        toggleClaim(SharedSettings.Key.RENDER_DISTANCE, bg && reduceRd.get(), bgRenderDistance.get());
        toggleClaim(SharedSettings.Key.PARTICLE_PERCENT, bg && reduceParticles.get(), bgParticles.get());
        toggleClaim(SharedSettings.Key.ENTITY_DISTANCE_PCT, bg && reduceEntities.get() && bgEntities.get() < 100, bgEntities.get());
    }

    private void toggleClaim(SharedSettings.Key key, boolean on, int value) {
        if (on) {
            SharedSettings.claim(id, key, value);
        } else {
            SharedSettings.release(id, key);
        }
    }

    private static int parse(String s, int def) {
        try {
            return Integer.parseInt(s);
        } catch (NumberFormatException e) {
            return def;
        }
    }

    @Override
    public List<String> infoLines() {
        return List.of(background ? "Fenster ohne Fokus: Spar-Werte aktiv" : "Fenster hat Fokus: normale Werte");
    }
}
