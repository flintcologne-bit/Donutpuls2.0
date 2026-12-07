package dev.donutpulse.modules;

import dev.donutpulse.core.Category;
import dev.donutpulse.core.ClientModule;
import dev.donutpulse.core.Settings;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.world.phys.HitResult;

import java.util.List;

/**
 * Modul 4: Mining Mode (Standard AUS) - REINE Statusanzeige.
 * <p>
 * Zeigt (GUI, optional HUD), ob der Spieler gerade MANUELL abbaut: Angriffstaste gedrueckt und Blick auf einen Block.
 * Das Modul liest nur den Zustand. Keine automatische Fortsetzung, keine Abbauaktionen, keine kuenstlichen Klicks
 * oder Tastendruecke.
 */
public final class MiningModule extends ClientModule {
    public static MiningModule INSTANCE;

    private final Settings.BoolSetting showHud = bool("showHud", "Im HUD anzeigen", false);

    private volatile boolean mining;

    public MiningModule() {
        super("mining", "Mining Mode",
                "Reine Statusanzeige: zeigt, ob du gerade manuell abbaust. Fuehrt selbst nichts aus.",
                Category.PERFORMANCE, false);
        INSTANCE = this;
    }

    @Override
    public void onTick(Minecraft mc) {
        boolean m = false;
        if (mc.player != null && mc.level != null && mc.screen == null) {
            boolean attack = mc.options.keyAttack.isDown();
            HitResult hit = mc.hitResult;
            m = attack && hit != null && hit.getType() == HitResult.Type.BLOCK;
        }
        mining = m;
    }

    @Override
    public void onDisable() {
        mining = false;
    }

    /** HUD-Zeichnung (wird vom HUD-Callback aufgerufen). */
    public void renderHud(GuiGraphics g) {
        if (!isEnabled() || !showHud.get()) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.options.hideGui) {
            return;
        }
        String text = mining ? "Mining: AKTIV" : "Mining: -";
        int w = mc.font.width(text) + 10;
        g.fill(6, 6, 6 + w, 20, 0xAA101018);
        g.fill(6, 6, 8, 20, mining ? 0xFF7C5CFF : 0xFF44445A);
        g.drawString(mc.font, text, 12, 9, mining ? 0xFFFFFFFF : 0xFF9A9AB0, false);
    }

    @Override
    public List<String> infoLines() {
        return List.of(mining ? "Status: baut gerade manuell ab" : "Status: baut nicht ab");
    }
}
