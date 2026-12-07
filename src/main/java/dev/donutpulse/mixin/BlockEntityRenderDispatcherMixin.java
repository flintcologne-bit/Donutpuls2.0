package dev.donutpulse.mixin;

import net.minecraft.world.level.block.entity.BlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * "Weicher" Mixin (require = 0) fuer die Block-Entity-Distanz (Farm). Der dritte Parameter wird per @Coerce als
 * Object gefuehrt, damit die Signatur nicht an einer konkreten Zusatzklasse haengt.
 * Liefert die Methode null als Render-State, wird das Block-Entity uebersprungen.
 */
@Mixin(targets = "net.minecraft.client.renderer.blockentity.BlockEntityRenderDispatcher")
public abstract class BlockEntityRenderDispatcherMixin {
    @SuppressWarnings({"rawtypes", "unchecked"})
    @Inject(method = "tryExtractRenderState", at = @At("HEAD"), cancellable = true, require = 0)
    private void donutpulse$extract(BlockEntity blockEntity, float partialTick, @Coerce Object overlay,
                                    CallbackInfoReturnable cir) {
        try {
            if (RenderFilter.hideBlockEntity(blockEntity)) {
                cir.setReturnValue(null);
            }
        } catch (Throwable ignored) {
            // Ein Fehler hier darf das Rendering nie beeintraechtigen.
        }
    }
}
