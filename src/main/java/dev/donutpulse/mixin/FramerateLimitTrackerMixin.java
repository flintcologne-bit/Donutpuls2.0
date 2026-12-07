package dev.donutpulse.mixin;

import dev.donutpulse.core.SharedSettings;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * "Weicher" Mixin (require = 0) fuer das FPS-Limit (Farm / AFK Mode).
 * <p>
 * Minecraft fragt das aktuelle Limit ueber {@code FramerateLimitTracker#getFramerateLimit()} ab. Dieser Mixin
 * senkt den Rueckgabewert auf den von den Modulen beanspruchten Wert - er erhoeht ihn nie. Die gespeicherte
 * Spieler-Option "Max. Framerate" wird dadurch GAR NICHT veraendert; beim Abschalten gilt sofort wieder der
 * normale Wert. Dadurch sind auch 5 und 15 FPS moeglich (der Optionen-Regler kann nur 10er-Schritte).
 * <p>
 * Das Ziel wird als String angegeben, damit ein Umbenennen der Klasse nie einen Build-Fehler ausloest.
 * Greift der Mixin nicht, weicht {@link SharedSettings} automatisch auf die Spieler-Option aus.
 */
@Mixin(targets = "com.mojang.blaze3d.platform.FramerateLimitTracker")
public abstract class FramerateLimitTrackerMixin {
    @Inject(method = "getFramerateLimit", at = @At("RETURN"), cancellable = true, require = 0)
    private void donutpulse$limit(CallbackInfoReturnable<Integer> cir) {
        try {
            SharedSettings.fpsHookSeen = true; // Beleg, dass der Mixin aktiv ist
            int want = SharedSettings.fpsOverride;
            Integer current = cir.getReturnValue();
            if (want > 0 && current != null && want < current) {
                cir.setReturnValue(want);
            }
        } catch (Throwable ignored) {
            // Ein Fehler hier darf das Rendering nie beeintraechtigen.
        }
    }
}
