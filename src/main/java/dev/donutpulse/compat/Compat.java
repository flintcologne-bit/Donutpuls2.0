package dev.donutpulse.compat;

import com.mojang.blaze3d.platform.InputConstants;
import dev.donutpulse.DonutPulseClient;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.Identifier;

/**
 * ALLES, was zwischen Minecraft-Versionen am haeufigsten bricht (Tastenkategorien, HUD-Registrierung,
 * Ressourcen-IDs), ist hier gebuendelt. Fehlt eine API oder wurde sie umbenannt, steht der Fix an genau
 * einer Stelle.
 * <p>
 * Stand: Minecraft 1.21.11 (Mojang-Mappings). Dort heisst die ID-Klasse {@code Identifier}
 * (bis 1.21.10: {@code ResourceLocation}), und Tasten brauchen eine {@code KeyMapping.Category}.
 */
public final class Compat {
    private Compat() {
    }

    /** Zeichenfunktion fuer HUD-Elemente. */
    public interface HudDraw {
        void draw(GuiGraphics g);
    }

    private static KeyMapping.Category category;

    private static Identifier id(String path) {
        return Identifier.fromNamespaceAndPath(DonutPulseClient.MOD_ID, path);
    }

    /** Tastenkategorie "DonutPulse" (Lang-Key: key.category.donutpulse.main). */
    public static synchronized KeyMapping.Category category() {
        if (category == null) {
            category = KeyMapping.Category.register(id("main"));
        }
        return category;
    }

    public static KeyMapping key(String translationKey, int glfwKey) {
        return new KeyMapping(translationKey, InputConstants.Type.KEYSYM, glfwKey, category());
    }

    /** Registriert ein HUD-Element (am Ende der HUD-Reihenfolge). Schlaegt still fehl, wenn die API fehlt. */
    public static void hud(String path, HudDraw draw) {
        try {
            HudElementRegistry.addLast(id(path), (graphics, tickCounter) -> {
                try {
                    draw.draw(graphics);
                } catch (Throwable ignored) {
                    // HUD-Fehler duerfen das Spiel nie beeintraechtigen.
                }
            });
        } catch (Throwable t) {
            DonutPulseClient.LOG.warn("[DonutPulse] HUD-Element '{}' konnte nicht registriert werden", path, t);
        }
    }
}
