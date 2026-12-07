package dev.donutpulse.mixin;

import dev.donutpulse.core.SharedSettings;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.item.PrimedTnt;
import net.minecraft.world.entity.player.Player;

/** Entscheidungslogik der Render-Mixins (bewusst ausserhalb der Mixin-Klassen, damit sie testbar bleibt). */
public final class RenderFilter {
    private RenderFilter() {
    }

    /** Basis fuer "100 %" bei Entities und Block-Entities (Bloecke). */
    private static final double BASE_DISTANCE = 64.0;

    /** true = Entity wird NICHT gerendert. Spieler werden nie ausgeblendet. */
    public static boolean hideEntity(Entity e, double camX, double camY, double camZ) {
        if (e instanceof Player) {
            return false;
        }
        if (SharedSettings.hideTnt && e instanceof PrimedTnt) {
            return true;
        }
        if (SharedSettings.hideItems && e instanceof ItemEntity) {
            return true;
        }
        if (SharedSettings.hideXp && e instanceof ExperienceOrb) {
            return true;
        }
        if (SharedSettings.hideMobs && e instanceof Mob) {
            return true;
        }
        int pct = SharedSettings.entityDistancePct;
        if (pct < 100) {
            double max = BASE_DISTANCE * pct / 100.0;
            return e.distanceToSqr(camX, camY, camZ) > max * max;
        }
        return false;
    }

    /** true = Block-Entity ist ausserhalb der eingestellten Distanz und wird nicht gerendert. */
    public static boolean hideBlockEntity(net.minecraft.world.level.block.entity.BlockEntity be) {
        int pct = SharedSettings.blockEntityDistancePct;
        if (pct >= 100) {
            return false;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) {
            return false;
        }
        double max = BASE_DISTANCE * pct / 100.0;
        return be.getBlockPos().distToCenterSqr(mc.player.getX(), mc.player.getY(), mc.player.getZ()) > max * max;
    }
}
