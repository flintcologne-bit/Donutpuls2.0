package dev.donutpulse.modules;

import dev.donutpulse.core.Category;
import dev.donutpulse.core.ClientModule;
import dev.donutpulse.core.Session;
import dev.donutpulse.core.Settings;
import dev.donutpulse.core.SharedSettings;
import net.minecraft.client.Minecraft;

import java.util.List;

/**
 * Modul 3: Farm / Performance Saver (Standard AUS).
 * <p>
 * Alle Spielwerte laufen ueber {@link SharedSettings}: Der Originalwert wird einmal gemerkt und erst
 * zurueckgesetzt, wenn KEIN Modul ihn mehr beansprucht (auch nicht AFK Mode).
 * <p>
 * Hinweis zu "No Pause": Beim Fokusverlust gibt das Betriebssystem gedrueckte Tasten frei. Wer sneaken
 * will, muss Sneak daher als Toggle (Umschalten) einstellen.
 */
public final class FarmModule extends ClientModule {
    private final Settings.BoolSetting noPistons = bool("noPistons", "Piston-Animationen aus", false);
    private final Settings.BoolSetting hideTnt = bool("hideTnt", "TNT nicht rendern", false);
    private final Settings.BoolSetting hideItems = bool("hideItems", "Item-Rendering aus", false);
    private final Settings.BoolSetting hideXp = bool("hideXp", "XP-Orbs nicht rendern", false);
    private final Settings.BoolSetting hideMobs = bool("hideMobs", "Mobs nicht rendern", false);
    private final Settings.IntSetting entityDistance = percent("entityDistance", "Entity Distance", 100);
    private final Settings.IntSetting blockEntityDistance = percent("blockEntityDistance", "Block Entity Distance", 100);
    private final Settings.IntSetting particles = percent("particles", "Partikelintensitaet", 100);
    private final Settings.IntSetting fpsNormal = integer("fpsNormal", "FPS-Limit (normal)", 60, 10, 260, "FPS");
    private final Settings.IntSetting fpsBackground = integer("fpsBackground", "FPS-Limit (Hintergrund)", 20, 1, 260, "FPS");
    private final Settings.BoolSetting noPause = bool("noPause", "No Pause (kein Pause-Menue bei Fokusverlust)", true);

    public FarmModule() {
        super("farm", "Farm / Performance Saver",
                "Spart Leistung beim Farmen: weniger Rendering, eigene FPS-Limits, kein Pause-Menue bei Fokusverlust.",
                Category.PERFORMANCE, false);
        entityDistance.withHint("100 % = unveraendert (Basis: 64 Bloecke)");
        blockEntityDistance.withHint("100 % = unveraendert (Basis: 64 Bloecke)");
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
            return;
        }
        SharedSettings.claimFlag(id, SharedSettings.Key.NO_PISTON_ANIM, noPistons.get());
        SharedSettings.claimFlag(id, SharedSettings.Key.HIDE_TNT, hideTnt.get());
        SharedSettings.claimFlag(id, SharedSettings.Key.HIDE_ITEMS, hideItems.get());
        SharedSettings.claimFlag(id, SharedSettings.Key.HIDE_XP, hideXp.get());
        SharedSettings.claimFlag(id, SharedSettings.Key.HIDE_MOBS, hideMobs.get());
        SharedSettings.claimFlag(id, SharedSettings.Key.NO_PAUSE, noPause.get());
        claimPct(SharedSettings.Key.ENTITY_DISTANCE_PCT, entityDistance.get());
        claimPct(SharedSettings.Key.BLOCK_ENTITY_DISTANCE_PCT, blockEntityDistance.get());
        claimPct(SharedSettings.Key.PARTICLE_PERCENT, particles.get());
        boolean focused = mc.isWindowActive();
        SharedSettings.claim(id, SharedSettings.Key.FPS_LIMIT, focused ? fpsNormal.get() : fpsBackground.get());
    }

    /** 100 % bedeutet "nicht veraendern" und wird nicht beansprucht. */
    private void claimPct(SharedSettings.Key key, int pct) {
        if (pct >= 100) {
            SharedSettings.release(id, key);
        } else {
            SharedSettings.claim(id, key, pct);
        }
    }

    @Override
    public List<String> infoLines() {
        return List.of(Session.connected ? "Aktiv: Aenderungen werden beim Ausschalten und Disconnect zurueckgesetzt."
                : "Wird nach dem Beitritt zu einem Server aktiv.");
    }
}
