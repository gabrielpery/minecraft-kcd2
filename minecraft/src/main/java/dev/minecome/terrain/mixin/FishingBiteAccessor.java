package dev.minecome.terrain.mixin;

import net.minecraft.entity.projectile.FishingBobberEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Read-only observation for the isolated fishing scenario.
 * Yarn 1.21.1+build.3 FishingBobberEntity.tickFishingLogic 539 sets
 * the window checked by use(ItemStack) at 91 before loot generation. */
@Mixin(FishingBobberEntity.class)
public interface FishingBiteAccessor {
    @Accessor("hookCountdown") int minecome$hookCountdown();
}
