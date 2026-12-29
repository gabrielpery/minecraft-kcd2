package dev.minecome.terrain.mixin;

import net.minecraft.entity.projectile.FireworkRocketEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/** Yarn 1.21.1+build.3 FireworkRocketEntity.explodeAndRemove 0..29
 * sends status 17, emits the game event, applies vanilla damage and removes. */
@Mixin(FireworkRocketEntity.class)
public interface RocketBurstInvoker {
    @Invoker("explodeAndRemove") void minecome$burst();
}
