package dev.minecome.terrain.mixin;

import net.minecraft.entity.projectile.ProjectileEntity;
import net.minecraft.entity.ProjectileDeflection;
import net.minecraft.util.hit.HitResult;
import org.spongepowered.asm.mixin.gen.Invoker;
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
    // Yarn 1.21.1+build.3 PersistentProjectileEntity.tick 469..475 invokes
    // ProjectileEntity.hitOrDeflect on the retained collision before movement.
    @Invoker("hitOrDeflect") ProjectileDeflection minecome$hitOrDeflect(HitResult hit);
}
