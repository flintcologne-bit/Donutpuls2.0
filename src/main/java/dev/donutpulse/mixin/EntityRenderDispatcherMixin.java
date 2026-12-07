package dev.donutpulse.mixin;

import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * "Weicher" Mixin (require = 0): Passt die Zielmethode in einer Minecraft-Version nicht, passiert einfach nichts.
 * Blendet TNT/Items/XP/Mobs aus und begrenzt die Entity-Distanz (Farm / AFK Mode).
 */
@Mixin(targets = "net.minecraft.client.renderer.entity.EntityRenderDispatcher")
public abstract class EntityRenderDispatcherMixin {
    @Inject(method = "shouldRender", at = @At("HEAD"), cancellable = true, require = 0)
    private void donutpulse$shouldRender(Entity entity, Frustum frustum, double camX, double camY, double camZ,
                                         CallbackInfoReturnable<Boolean> cir) {
        try {
            if (RenderFilter.hideEntity(entity, camX, camY, camZ)) {
                cir.setReturnValue(false);
            }
        } catch (Throwable ignored) {
            // Ein Fehler hier darf das Rendering nie beeintraechtigen.
        }
    }
}
