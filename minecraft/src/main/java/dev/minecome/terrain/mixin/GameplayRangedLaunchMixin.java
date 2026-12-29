package dev.minecome.terrain.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.minecome.gameplay.GameplayProjectiles;
import net.minecraft.entity.Entity;
import net.minecraft.entity.projectile.ProjectileEntity;
import net.minecraft.item.RangedWeaponItem;
import net.minecraft.server.world.ServerWorld;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Yarn 1.21.1+build.3 RangedWeaponItem.shootAll
 * 155 sets velocity. 161 inserts the individual arrow or rocket. */
@Mixin(RangedWeaponItem.class)
public abstract class GameplayRangedLaunchMixin {
    @WrapOperation(method="shootAll",at=@At(value="INVOKE",
            target="Lnet/minecraft/server/world/ServerWorld;spawnEntity(Lnet/minecraft/entity/Entity;)Z"))
    private boolean minecome$launch(ServerWorld world,Entity shot,Operation<Boolean> original){
        boolean spawned=original.call(world,shot);
        if(spawned&&shot instanceof ProjectileEntity projectile)GameplayProjectiles.launched(projectile);
        return spawned;
    }
}
