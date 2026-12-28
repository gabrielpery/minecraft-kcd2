package dev.minecome.terrain.mixin;

import net.minecraft.entity.projectile.ProjectileEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import java.util.UUID;

/**
 * Pinned Yarn 1.21.1+build.3 ProjectileEntity.readCustomDataFromNbt sets
 * ownerUuid before getOwner can resolve it in an attaching ServerWorld.
 * Read only, to hold a local player's outbound trident across load/save.
 */
@Mixin(ProjectileEntity.class)
public interface ProjectileOwnerAccessor {
    @Accessor("ownerUuid") UUID minecome$storedOwner();
}
