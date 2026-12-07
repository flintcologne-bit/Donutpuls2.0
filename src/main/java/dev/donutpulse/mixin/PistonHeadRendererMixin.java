package dev.donutpulse.mixin;

import dev.donutpulse.core.SharedSettings;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * "Weicher" Mixin (require = 0): unterdrueckt die Piston-Animation (Farm). Bewegte Bloecke und Kolbenkopf werden
 * waehrend der Bewegung nicht gezeichnet. Die Argumente der Zielmethode werden bewusst nicht erfasst
 * (Kurzform nur mit CallbackInfo), damit sie versionsunabhaengig bleibt.
 */
@Mixin(targets = "net.minecraft.client.renderer.blockentity.PistonHeadRenderer")
public abstract class PistonHeadRendererMixin {
    @Inject(method = {"render", "submit"}, at = @At("HEAD"), cancellable = true, require = 0)
    private void donutpulse$noAnim(CallbackInfo ci) {
        try {
            if (SharedSettings.noPistonAnim) {
                ci.cancel();
            }
        } catch (Throwable ignored) {
            // Ein Fehler hier darf das Rendering nie beeintraechtigen.
        }
    }
}
