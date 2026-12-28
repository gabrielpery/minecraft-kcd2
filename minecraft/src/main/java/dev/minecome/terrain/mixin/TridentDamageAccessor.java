package dev.minecome.terrain.mixin;

import net.minecraft.entity.projectile.TridentEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Yarn 1.21.1+build.3 TridentEntity.onEntityHit sets dealtDamage at
 * bytecode 73, before Entity.damage. getEntityCollision then refuses all
 * further targets, even after this flag is read back from the chunk. */
@Mixin(TridentEntity.class)
public interface TridentDamageAccessor {
    @Accessor("dealtDamage") boolean minecome$hasStruck();
}
